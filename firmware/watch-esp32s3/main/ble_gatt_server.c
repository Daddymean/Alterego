/*
 * Companion Protocol v1 — BLE GATT peripheral (NimBLE) for the watch. Phase 2 scaffold.
 *
 * Role (docs/COMPANION_PROTOCOL.md section 9): the watch is the GATT peripheral and
 * advertises service 7b6a0001-...; the Pixel 10 Pro is the GATT central/client.
 * "BLE GATT client" in the task shorthand refers to the phone side of this link.
 *
 *   7b6a0002-...  Watch -> Phone event characteristic, NOTIFY, encrypted + bonded only
 *   7b6a0003-...  Phone -> Watch characteristic (WRITE, encrypted + bonded only): framed
 *                 state / reply / supersede messages, handled by companion_downlink.
 *
 * Security: LE Secure Connections bonding. Subscriptions and notifications are only
 * honoured on an encrypted, bonded link. No payload bytes are logged.
 *
 * SPDX-License-Identifier: Apache-2.0
 */
#include <string.h>

#include "esp_log.h"
#include "esp_timer.h"
#include "freertos/FreeRTOS.h"
#include "freertos/semphr.h"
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
static volatile uint16_t s_conn_handle = BLE_HS_CONN_HANDLE_NONE;
static uint16_t s_event_val_handle;
static volatile bool s_subscribed;
static volatile bool s_secure;
static volatile bool s_notify_requested;
static companion_pairing_cb_t s_pairing_cb;
static bool s_bonded_at_connect;
static bool s_new_bond_reported;
static esp_timer_handle_t s_pairing_timer;
static SemaphoreHandle_t s_bond_lock; /* serialises bond checks with the explicit clear */

/* Links that are not bonded + encrypted within this time are dropped, so a central
 * cannot hold the only connection slot (MAX_CONNECTIONS=1) indefinitely. */
#define PAIRING_TIMEOUT_US (15LL * 1000 * 1000)

/* True when a bond is stored, checking BOTH our keys and peer keys. If either count cannot
 * be read, or either record type is present, the bond counts as stored, so a partially
 * written or partially deleted bond still blocks new pairing (fail closed). */
static bool bond_stored(void)
{
    int peer = 0;
    int ours = 0;
    bool peer_ok = ble_store_util_count(BLE_STORE_OBJ_TYPE_PEER_SEC, &peer) == 0;
    bool our_ok = ble_store_util_count(BLE_STORE_OBJ_TYPE_OUR_SEC, &ours) == 0;
    return cp_bond_records_present(peer_ok, peer, our_ok, ours);
}

static bool link_is_bonded_encrypted(uint16_t conn_handle);

static void pairing_timer_stop(void)
{
    if (s_pairing_timer != NULL) {
        esp_timer_stop(s_pairing_timer);
    }
}

static void pairing_timeout(void *arg)
{
    (void)arg;
    uint16_t handle = s_conn_handle;
    if (handle != BLE_HS_CONN_HANDLE_NONE && !link_is_bonded_encrypted(handle)) {
        ESP_LOGW(TAG, "dropping link that did not become bonded and encrypted in time");
        ble_gap_terminate(handle, BLE_ERR_REM_USER_CONN_TERM);
    }
}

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
    /* Static, not on the 4 KiB NimBLE host task stack. Only the host task runs access
     * callbacks, so no concurrent use. */
    static uint8_t packet[CP_MAX_PACKET_BYTES];
    uint16_t len = 0;
    if (OS_MBUF_PKTLEN(ctxt->om) > sizeof(packet)) {
        return BLE_ATT_ERR_INVALID_ATTR_VALUE_LEN;
    }
    if (ble_hs_mbuf_to_flat(ctxt->om, packet, sizeof(packet), &len) != 0) {
        return BLE_ATT_ERR_UNLIKELY;
    }
    bool scope_ready = companion_downlink_on_write(packet, len, link_is_bonded_encrypted(conn_handle));
    memset(packet, 0, sizeof(packet));
    return scope_ready ? 0 : BLE_ATT_ERR_INSUFFICIENT_AUTHEN;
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
            s_bonded_at_connect = bond_stored();
            s_new_bond_reported = false;
            if (s_pairing_timer != NULL) {
                esp_timer_stop(s_pairing_timer);
                esp_timer_start_once(s_pairing_timer, PAIRING_TIMEOUT_US);
            }
            /* Ask the central to start encryption (bonded phone) or, only while no bond
             * is stored, bonding. While a bond exists, a stranger is never invited to pair. */
            if (bond_stored()) {
                ESP_LOGI(TAG, "bond stored: waiting for the bonded phone to encrypt");
            } else {
                int rc = ble_gap_security_initiate(s_conn_handle);
                if (rc != 0) {
                    ESP_LOGW(TAG, "security initiate failed: %d", rc);
                }
            }
        } else {
            advertise();
        }
        return 0;

    case BLE_GAP_EVENT_DISCONNECT:
        pairing_timer_stop();
        drop_link_state();
        companion_downlink_reset();
        advertise();
        return 0;

    case BLE_GAP_EVENT_ENC_CHANGE:
        s_secure = event->enc_change.status == 0 && link_is_bonded_encrypted(event->enc_change.conn_handle);
        if (s_secure && !s_bonded_at_connect && !s_new_bond_reported && bond_stored()) {
            /* The link became bonded although no bond existed when it connected:
             * a new pairing completed and its keys are stored. */
            s_new_bond_reported = true;
            ESP_LOGI(TAG, "new bond stored");
            if (s_pairing_cb != NULL) {
                s_pairing_cb();
            }
        }
        if (s_secure) {
            pairing_timer_stop();
        }
        s_subscribed = s_secure && s_notify_requested;
        if (!s_secure) {
            companion_downlink_reset();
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

    case BLE_GAP_EVENT_REPEAT_PAIRING:
        /* Never delete the stored bond here. This event fires in pairing phase 1, before
         * the new pairing completes, and the peer address can be spoofed, so deleting now
         * would let anyone presenting the bonded address wipe the owner's bond. The bond
         * is removed only by companion_ble_clear_bond() (explicit action on the watch). */
        (void)cp_bond_allow_repeat_pairing();
        ESP_LOGW(TAG, "repeat pairing ignored; clear the bond on the watch to re-pair");
        return BLE_GAP_REPEAT_PAIRING_IGNORE;

    case BLE_GAP_EVENT_PARING_COMPLETE:
        /* Reported for pairing and for encryption failures. A newly stored bond is
         * detected in ENC_CHANGE below, after NimBLE has persisted the keys. */
        if (event->pairing_complete.status != 0) {
            ESP_LOGW(TAG, "pairing/encryption failed: %d", event->pairing_complete.status);
        }
        return 0;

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

/*
 * Store status callback. Unlike ble_store_util_status_rr (which returns 0 on FULL and
 * calls ble_gap_unpair_oldest_peer() on OVERFLOW), this never deletes a bond:
 *  - security records (bond keys): allowed only while no bond is stored; otherwise the
 *    operation fails and the existing bond stays.
 *  - other records (CCCD, ...): on overflow, drop the oldest record of that non-bond type.
 */
static int store_status(struct ble_store_status_event *event, void *arg)
{
    (void)arg;
    cp_store_event_t ev;
    cp_store_obj_t obj;
    int obj_type;

    if (event->event_code == BLE_STORE_EVENT_OVERFLOW) {
        ev = CP_STORE_EVENT_OVERFLOW;
        obj_type = event->overflow.obj_type;
    } else if (event->event_code == BLE_STORE_EVENT_FULL) {
        ev = CP_STORE_EVENT_FULL;
        obj_type = event->full.obj_type;
    } else {
        return BLE_HS_EUNKNOWN;
    }
    obj = (obj_type == BLE_STORE_OBJ_TYPE_OUR_SEC || obj_type == BLE_STORE_OBJ_TYPE_PEER_SEC)
              ? CP_STORE_OBJ_SEC
              : CP_STORE_OBJ_OTHER;

    if (s_bond_lock != NULL) {
        xSemaphoreTake(s_bond_lock, portMAX_DELAY);
    }
    bool stored = bond_stored();
    if (s_bond_lock != NULL) {
        xSemaphoreGive(s_bond_lock);
    }
    switch (cp_bond_store_decision(stored, ev, obj)) {
    case CP_STORE_ALLOW:
        return 0;
    case CP_STORE_MAKE_ROOM:
        /* No bond is touched; the non-bond record simply is not persisted. */
        return BLE_HS_ESTORE_CAP;
    case CP_STORE_REFUSE:
    default:
        ESP_LOGW(TAG, "refusing new bond while a bond is stored");
        return BLE_HS_ESTORE_CAP;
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
    /* A host reset may not deliver a disconnect event; clear reassembly/ordering/screen. */
    companion_downlink_reset();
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
    ble_hs_cfg.store_status_cb = store_status;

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

    s_bond_lock = xSemaphoreCreateMutex();
    const esp_timer_create_args_t timer_args = {
        .callback = pairing_timeout,
        .name = "companion_pair_to",
    };
    if (s_bond_lock == NULL || esp_timer_create(&timer_args, &s_pairing_timer) != ESP_OK) {
        ESP_LOGE(TAG, "bond lock or pairing timer init failed");
        return -1;
    }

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

void companion_ble_set_pairing_cb(companion_pairing_cb_t cb)
{
    s_pairing_cb = cb;
}

bool companion_ble_bond_stored(void)
{
    return bond_stored();
}

int companion_ble_clear_bond(void)
{
    /* Explicit user action only. Serialised with the store-status policy. */
    if (s_bond_lock != NULL) {
        xSemaphoreTake(s_bond_lock, portMAX_DELAY);
    }
    uint16_t handle = s_conn_handle;
    if (handle != BLE_HS_CONN_HANDLE_NONE) {
        ble_gap_terminate(handle, BLE_ERR_REM_USER_CONN_TERM);
    }
    int rc = ble_store_clear();
    if (s_bond_lock != NULL) {
        xSemaphoreGive(s_bond_lock);
    }
    ESP_LOGI(TAG, "bond cleared by explicit user action: %d", rc);
    return rc == 0 ? 0 : -1;
}
