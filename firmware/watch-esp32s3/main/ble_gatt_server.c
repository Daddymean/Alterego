/*
 * Companion Protocol v1 — BLE GATT peripheral (NimBLE) for the watch. Phase 2 scaffold.
 *
 * Role (docs/COMPANION_PROTOCOL.md section 9): the watch is the GATT peripheral and
 * advertises service 7b6a0001-...; the Pixel 10 Pro is the GATT central/client.
 * "BLE GATT client" in the task shorthand refers to the phone side of this link.
 *
 *   7b6a0002-...  Watch -> Phone event characteristic, NOTIFY, encrypted + bonded only
 *   7b6a0003-...  Phone -> Watch characteristic, reserved (WRITE, encrypted + bonded only);
 *                 writes are accepted and discarded until the phone->watch schema exists.
 *
 * Security: LE Secure Connections bonding. Subscriptions and notifications are only
 * honoured on an encrypted, bonded link. No payload bytes are logged.
 *
 * SPDX-License-Identifier: Apache-2.0
 */
#include <string.h>

#include "esp_log.h"
#include "freertos/FreeRTOS.h"
#include "host/ble_gap.h"
#include "host/ble_gatt.h"
#include "host/ble_hs.h"
#include "host/ble_store.h"
#include "host/ble_uuid.h"
#include "host/util/util.h"
#include "nimble/nimble_port.h"
#include "nimble/nimble_port_freertos.h"
#include "services/gap/ble_svc_gap.h"
#include "services/gatt/ble_svc_gatt.h"

#include "companion_protocol.h"
#include "companion_watch.h"

static const char *TAG = "companion_ble";
static const char *DEVICE_NAME = "Alterego Watch";

static const ble_uuid128_t s_svc_uuid = BLE_UUID128_INIT(
    0x01, 0x10, 0x4c, 0x5a, 0x2d, 0x8b, 0x31, 0x9e, 0x8a, 0x4c, 0x2d, 0x4f, 0x01, 0x00, 0x6a, 0x7b);
static const ble_uuid128_t s_event_uuid = BLE_UUID128_INIT(
    0x01, 0x10, 0x4c, 0x5a, 0x2d, 0x8b, 0x31, 0x9e, 0x8a, 0x4c, 0x2d, 0x4f, 0x02, 0x00, 0x6a, 0x7b);
static const ble_uuid128_t s_phone_uuid = BLE_UUID128_INIT(
    0x01, 0x10, 0x4c, 0x5a, 0x2d, 0x8b, 0x31, 0x9e, 0x8a, 0x4c, 0x2d, 0x4f, 0x03, 0x00, 0x6a, 0x7b);

static uint8_t s_own_addr_type;
static uint16_t s_conn_handle = BLE_HS_CONN_HANDLE_NONE;
static uint16_t s_event_val_handle;
static volatile bool s_subscribed;
static volatile bool s_secure;
static volatile bool s_notify_requested;

void ble_store_config_init(void);

static int gap_event(struct ble_gap_event *event, void *arg);

static bool link_is_bonded_encrypted(uint16_t conn_handle)
{
    struct ble_gap_conn_desc desc;
    if (ble_gap_conn_find(conn_handle, &desc) != 0) {
        return false;
    }
    return desc.sec_state.encrypted && desc.sec_state.bonded;
}

static int event_chr_access(uint16_t conn_handle, uint16_t attr_handle,
                            struct ble_gatt_access_ctxt *ctxt, void *arg)
{
    (void)conn_handle;
    (void)attr_handle;
    (void)arg;
    /* NOTIFY-only characteristic: nothing readable. */
    (void)ctxt;
    return BLE_ATT_ERR_READ_NOT_PERMITTED;
}

static int phone_chr_access(uint16_t conn_handle, uint16_t attr_handle,
                            struct ble_gatt_access_ctxt *ctxt, void *arg)
{
    (void)attr_handle;
    (void)arg;
    if (ctxt->op != BLE_GATT_ACCESS_OP_WRITE_CHR) {
        return BLE_ATT_ERR_UNLIKELY;
    }
    if (!link_is_bonded_encrypted(conn_handle)) {
        return BLE_ATT_ERR_INSUFFICIENT_AUTHEN;
    }
    /* Reserved for phone -> watch messages (state/reply/supersede): schema not defined yet. */
    return 0;
}

static const struct ble_gatt_svc_def s_gatt_svcs[] = {
    {
        .type = BLE_GATT_SVC_TYPE_PRIMARY,
        .uuid = &s_svc_uuid.u,
        .characteristics = (struct ble_gatt_chr_def[]){
            {
                .uuid = &s_event_uuid.u,
                .access_cb = event_chr_access,
                /* CCCD writes require an encrypted link, so Android must pair/encrypt first. */
                .flags = BLE_GATT_CHR_F_NOTIFY | BLE_GATT_CHR_F_NOTIFY_INDICATE_ENC,
                .val_handle = &s_event_val_handle,
            },
            {
                .uuid = &s_phone_uuid.u,
                .access_cb = phone_chr_access,
                .flags = BLE_GATT_CHR_F_WRITE | BLE_GATT_CHR_F_WRITE_ENC,
            },
            {0},
        },
    },
    {0},
};

static void advertise(void)
{
    struct ble_hs_adv_fields fields;
    struct ble_gap_adv_params params;
    memset(&fields, 0, sizeof(fields));
    fields.flags = BLE_HS_ADV_F_DISC_GEN | BLE_HS_ADV_F_BREDR_UNSUP;
    fields.uuids128 = (ble_uuid128_t *)&s_svc_uuid;
    fields.num_uuids128 = 1;
    fields.uuids128_is_complete = 1;
    int rc = ble_gap_adv_set_fields(&fields);
    if (rc != 0) {
        ESP_LOGE(TAG, "adv fields failed: %d", rc);
        return;
    }

    struct ble_hs_adv_fields rsp;
    memset(&rsp, 0, sizeof(rsp));
    rsp.name = (uint8_t *)DEVICE_NAME;
    rsp.name_len = strlen(DEVICE_NAME);
    rsp.name_is_complete = 1;
    rc = ble_gap_adv_rsp_set_fields(&rsp);
    if (rc != 0) {
        ESP_LOGE(TAG, "scan response failed: %d", rc);
    }

    memset(&params, 0, sizeof(params));
    params.conn_mode = BLE_GAP_CONN_MODE_UND;
    params.disc_mode = BLE_GAP_DISC_MODE_GEN;
    rc = ble_gap_adv_start(s_own_addr_type, NULL, BLE_HS_FOREVER, &params, gap_event, NULL);
    if (rc != 0) {
        ESP_LOGE(TAG, "adv start failed: %d", rc);
    }
}

static void drop_link_state(void)
{
    s_conn_handle = BLE_HS_CONN_HANDLE_NONE;
    s_subscribed = false;
    s_notify_requested = false;
    s_secure = false;
}

static int gap_event(struct ble_gap_event *event, void *arg)
{
    (void)arg;
    switch (event->type) {
    case BLE_GAP_EVENT_CONNECT:
        if (event->connect.status == 0) {
            s_conn_handle = event->connect.conn_handle;
            s_subscribed = false;
            s_notify_requested = false;
            s_secure = false;
            /* Ask the central to start encryption/bonding (LE Secure Connections). */
            int rc = ble_gap_security_initiate(s_conn_handle);
            if (rc != 0) {
                ESP_LOGW(TAG, "security initiate failed: %d", rc);
            }
        } else {
            advertise();
        }
        return 0;

    case BLE_GAP_EVENT_DISCONNECT:
        drop_link_state();
        advertise();
        return 0;

    case BLE_GAP_EVENT_ENC_CHANGE:
        s_secure = event->enc_change.status == 0 && link_is_bonded_encrypted(event->enc_change.conn_handle);
        s_subscribed = s_secure && s_notify_requested;
        if (!s_secure) {
            s_notify_requested = false;
        }
        ESP_LOGI(TAG, "encryption change: secure=%d", (int)s_secure);
        return 0;

    case BLE_GAP_EVENT_SUBSCRIBE:
        if (event->subscribe.attr_handle == s_event_val_handle) {
            s_notify_requested = event->subscribe.cur_notify;
            s_secure = link_is_bonded_encrypted(event->subscribe.conn_handle);
            s_subscribed = s_notify_requested && s_secure;
            if (s_notify_requested && !s_secure) {
                ESP_LOGW(TAG, "ignoring subscription on unbonded/unencrypted link");
            }
        }
        return 0;

    case BLE_GAP_EVENT_REPEAT_PAIRING: {
        /* Phone lost its bond: delete ours and let pairing retry. */
        struct ble_gap_conn_desc desc;
        if (ble_gap_conn_find(event->repeat_pairing.conn_handle, &desc) == 0) {
            ble_store_util_delete_peer(&desc.peer_id_addr);
        }
        return BLE_GAP_REPEAT_PAIRING_RETRY;
    }

    case BLE_GAP_EVENT_MTU:
        ESP_LOGI(TAG, "mtu updated: %d", event->mtu.value);
        return 0;

    case BLE_GAP_EVENT_ADV_COMPLETE:
        advertise();
        return 0;

    default:
        return 0;
    }
}

static void on_sync(void)
{
    int rc = ble_hs_util_ensure_addr(0);
    if (rc != 0) {
        ESP_LOGE(TAG, "no BLE address: %d", rc);
        return;
    }
    rc = ble_hs_id_infer_auto(0, &s_own_addr_type);
    if (rc != 0) {
        ESP_LOGE(TAG, "address type failed: %d", rc);
        return;
    }
    ble_att_set_preferred_mtu(CP_BLE_REQUESTED_MTU);
    advertise();
}

static void on_reset(int reason)
{
    ESP_LOGW(TAG, "nimble reset: %d", reason);
    drop_link_state();
}

static void host_task(void *param)
{
    (void)param;
    nimble_port_run();
    nimble_port_freertos_deinit();
}

int companion_ble_start(void)
{
    esp_err_t err = nimble_port_init();
    if (err != ESP_OK) {
        ESP_LOGE(TAG, "nimble init failed: %d", err);
        return -1;
    }

    ble_hs_cfg.reset_cb = on_reset;
    ble_hs_cfg.sync_cb = on_sync;
    ble_hs_cfg.store_status_cb = ble_store_util_status_rr;

    /* LE Secure Connections bonding, no MITM (Just Works) in the scaffold: the watch has
     * no display UI or keypad wired yet. Numeric comparison / passkey is a follow-up. */
    ble_hs_cfg.sm_io_cap = BLE_HS_IO_NO_INPUT_OUTPUT;
    ble_hs_cfg.sm_bonding = 1;
    ble_hs_cfg.sm_mitm = 0;
    ble_hs_cfg.sm_sc = 1;
    ble_hs_cfg.sm_our_key_dist = BLE_SM_PAIR_KEY_DIST_ENC | BLE_SM_PAIR_KEY_DIST_ID;
    ble_hs_cfg.sm_their_key_dist = BLE_SM_PAIR_KEY_DIST_ENC | BLE_SM_PAIR_KEY_DIST_ID;

    ble_svc_gap_init();
    ble_svc_gatt_init();
    int rc = ble_gatts_count_cfg(s_gatt_svcs);
    if (rc == 0) {
        rc = ble_gatts_add_svcs(s_gatt_svcs);
    }
    if (rc != 0) {
        ESP_LOGE(TAG, "gatt registration failed: %d", rc);
        return -1;
    }
    ble_svc_gap_device_name_set(DEVICE_NAME);
    ble_store_config_init();

    nimble_port_freertos_init(host_task);
    return 0;
}

bool companion_ble_link_ready(void)
{
    uint16_t handle = s_conn_handle;
    return handle != BLE_HS_CONN_HANDLE_NONE && s_subscribed && s_secure && link_is_bonded_encrypted(handle);
}

uint16_t companion_ble_link_mtu(void)
{
    uint16_t handle = s_conn_handle;
    if (handle == BLE_HS_CONN_HANDLE_NONE) {
        return CP_BLE_MIN_MTU;
    }
    uint16_t mtu = ble_att_mtu(handle);
    return mtu < CP_BLE_MIN_MTU ? CP_BLE_MIN_MTU : mtu;
}

int companion_ble_notify(const uint8_t *packet, uint16_t len)
{
    uint16_t handle = s_conn_handle;
    if (!companion_ble_link_ready() || packet == NULL || len == 0) {
        return -1;
    }
    struct os_mbuf *om = ble_hs_mbuf_from_flat(packet, len);
    if (om == NULL) {
        return -1;
    }
    int rc = ble_gatts_notify_custom(handle, s_event_val_handle, om);
    return rc == 0 ? 0 : -1;
}
