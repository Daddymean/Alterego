/*
 * Companion Protocol v1 — Waveshare ESP32-S3-Touch-AMOLED-2.06 watch firmware.
 *
 * The watch is a thin sovereign terminal: it sends TAP / CANCEL / ACK events to
 * the phone (the authority), renders somatic edge/haptic verdicts on the 410x502
 * CO5300 AMOLED, caches SHA-256-verified /comp export snapshots in NVS for
 * offline triage, and enforces single-owner LE SC bonding.
 *
 * Scope cuts: no Lua VM on the watch, no copyleft dependencies, no esp-sr blobs,
 * no cloud endpoints.
 *
 * SPDX-License-Identifier: Apache-2.0
 */
#include <string.h>
#include <sys/time.h>
#include <time.h>

#include "sdkconfig.h"
#include "driver/gpio.h"
#include "esp_log.h"
#include "esp_random.h"
#include "esp_timer.h"
#include "freertos/FreeRTOS.h"
#include "freertos/queue.h"
#include "freertos/semphr.h"
#include "freertos/task.h"
#include "nvs.h"
#include "nvs_flash.h"

#include "board_waveshare_206.h"
#include "companion_downlink.h"
#include "companion_protocol.h"
#include "companion_runtime.h"
#include "companion_watch.h"
#include "somatic_hud.h"

#ifndef CONFIG_COMPANION_SCREEN_SLEEP_MS
#define CONFIG_COMPANION_SCREEN_SLEEP_MS CP_DEFAULT_SLEEP_TIMEOUT_MS
#endif

static const char *TAG = "companion_main";

#define NVS_NAMESPACE "companion"
#define NVS_KEY_EPOCH "epoch"
#define NVS_KEY_DEVICE "devid"
#define NVS_KEY_COMPS "comps"

typedef struct {
    companion_input_t input;
    char tap_target[CP_MAX_TARGET_LEN + 1];
    char local_cmd[24];
    uint32_t timer_seconds;
    uint32_t acked_seq;
} companion_input_event_t;

static QueueHandle_t s_input_queue;
static cp_watch_state_t s_state;
static cp_watch_runtime_t s_runtime;
static cp_wrist_detector_t s_wrist;
static nvs_handle_t s_nvs;
static SemaphoreHandle_t s_send_lock;    /* serialises whole sends: seq, chunking, notify */
static SemaphoreHandle_t s_runtime_lock; /* protects s_runtime & s_comp_persist_pending */
static bool s_comp_persist_pending;
static uint8_t s_comp_persist_buf[CP_MAX_COMP_SNAPSHOT_BYTES];
static size_t s_comp_persist_len;
static uint8_t s_battery_pct = 0xFFu;
static bool s_charging;
static bool s_last_display_sleep;

static int64_t monotonic_ms(void)
{
    return esp_timer_get_time() / 1000LL;
}

static void generate_device_id(char out[CP_MAX_DEVICE_ID_LEN + 1])
{
    static const char alphabet[] = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789";
    const uint32_t n = (uint32_t)(sizeof(alphabet) - 1u);
    const uint32_t limit = (256u / n) * n;
    for (int i = 0; i < 16; i++) {
        uint32_t r;
        do {
            r = esp_random() & 0xFFu;
        } while (r >= limit);
        out[i] = alphabet[r % n];
    }
    out[16] = '\0';
}

static bool persist_device_id(const char *id)
{
    esp_err_t err = nvs_set_str(s_nvs, NVS_KEY_DEVICE, id);
    if (err == ESP_OK) {
        err = nvs_commit(s_nvs);
    }
    if (err != ESP_OK) {
        ESP_LOGE(TAG, "persisting device id failed: %s", esp_err_to_name(err));
        return false;
    }
    return true;
}

static void load_or_create_device_id(char out[CP_MAX_DEVICE_ID_LEN + 1])
{
    size_t len = CP_MAX_DEVICE_ID_LEN + 1u;
    esp_err_t err = nvs_get_str(s_nvs, NVS_KEY_DEVICE, out, &len);
    if (err == ESP_OK && cp_is_valid_device_id(out)) {
        return;
    }
    if (err != ESP_OK && err != ESP_ERR_NVS_NOT_FOUND) {
        ESP_LOGW(TAG, "reading device id failed: %s", esp_err_to_name(err));
    }
    generate_device_id(out);
    persist_device_id(out);
}

static bool persist_epoch(uint32_t epoch)
{
    esp_err_t err = nvs_set_u32(s_nvs, NVS_KEY_EPOCH, epoch);
    if (err == ESP_OK) {
        err = nvs_commit(s_nvs);
    }
    if (err != ESP_OK) {
        ESP_LOGE(TAG, "persisting epoch %lu failed: %s",
                 (unsigned long)epoch, esp_err_to_name(err));
        return false;
    }
    return true;
}

static void load_persisted_comps(void)
{
    uint8_t buf[CP_MAX_COMP_SNAPSHOT_BYTES];
    size_t len = sizeof(buf);
    esp_err_t err = nvs_get_blob(s_nvs, NVS_KEY_COMPS, buf, &len);
    if (err == ESP_OK && len > 0u) {
        cp_comp_status_t st = cp_comp_cache_load_json(&s_runtime.comp_cache, buf, len);
        if (st == CP_COMP_OK) {
            ESP_LOGI(TAG, "loaded %u offline comps from NVS", (unsigned int)s_runtime.comp_cache.count);
        } else {
            ESP_LOGW(TAG, "persisted comps failed validation: %d", (int)st);
        }
    }
}

static void start_new_pairing_scope(const char *why)
{
    char new_id[CP_MAX_DEVICE_ID_LEN + 1];
    memset(new_id, 0, sizeof(new_id));
    if (s_send_lock != NULL) {
        xSemaphoreTake(s_send_lock, portMAX_DELAY);
    }
    cp_status_t st = cp_watch_state_new_epoch(&s_state);
    if (st == CP_OK) {
        generate_device_id(new_id);
        strcpy(s_state.device_id, new_id);
    }
    uint32_t epoch = s_state.epoch;
    if (s_send_lock != NULL) {
        xSemaphoreGive(s_send_lock);
    }
    if (s_runtime_lock != NULL) {
        xSemaphoreTake(s_runtime_lock, portMAX_DELAY);
        cp_runtime_on_new_epoch(&s_runtime);
        cp_runtime_clear_pairing(&s_runtime, monotonic_ms());
        xSemaphoreGive(s_runtime_lock);
    }
    if (st != CP_OK) {
        ESP_LOGE(TAG, "new epoch failed: %s", cp_status_str(st));
        return;
    }
    persist_epoch(epoch);
    persist_device_id(new_id);
    ESP_LOGI(TAG, "%s: new epoch %lu, device id rotated", why, (unsigned long)epoch);
}

void companion_watch_on_new_pairing(void)
{
    start_new_pairing_scope("paired");
}

void companion_watch_on_ble_link_change(bool link_ready)
{
    if (s_runtime_lock == NULL) return;
    xSemaphoreTake(s_runtime_lock, portMAX_DELAY);
    cp_runtime_on_link_change(&s_runtime, link_ready, monotonic_ms());
    if (!link_ready) {
        cp_runtime_clear_pairing(&s_runtime, monotonic_ms());
    }
    xSemaphoreGive(s_runtime_lock);
}

void companion_watch_on_pairing_prompt(uint16_t conn_handle, uint32_t passkey)
{
    if (s_runtime_lock == NULL) return;
    xSemaphoreTake(s_runtime_lock, portMAX_DELAY);
    cp_runtime_start_pairing(&s_runtime, conn_handle, passkey, monotonic_ms());
    xSemaphoreGive(s_runtime_lock);
}

int companion_watch_clear_bond(void)
{
    int rc = companion_ble_clear_bond();
    start_new_pairing_scope("bond cleared");
    return rc;
}

int64_t companion_watch_wall_clock_ms(void)
{
    struct timeval tv;
    gettimeofday(&tv, NULL);
    int64_t ms = (int64_t)tv.tv_sec * 1000LL + (int64_t)tv.tv_usec / 1000LL;
    return ms < 1600000000000LL ? 0 : ms;
}

static void sync_wall_clock_if_unset(int64_t phone_ts_ms)
{
    if (phone_ts_ms < 1600000000000LL || companion_watch_wall_clock_ms() > 0) {
        return;
    }
    struct timeval tv;
    tv.tv_sec = (time_t)(phone_ts_ms / 1000LL);
    tv.tv_usec = (suseconds_t)((phone_ts_ms % 1000LL) * 1000LL);
    if (settimeofday(&tv, NULL) == 0) {
        (void)ws206_rtc_write_utc(tv.tv_sec);
        ESP_LOGI(TAG, "wall clock synced from phone");
    }
}

static void enqueue_input_ev(const companion_input_event_t *ev)
{
    if (s_input_queue != NULL && ev != NULL) {
        (void)xQueueSend(s_input_queue, ev, 0);
    }
}

static void enqueue_tap(const char *target)
{
    companion_input_event_t ev;
    memset(&ev, 0, sizeof(ev));
    ev.input = COMPANION_INPUT_TAP;
    if (target != NULL) {
        strncpy(ev.tap_target, target, CP_MAX_TARGET_LEN);
    }
    enqueue_input_ev(&ev);
}

static void enqueue_cancel(void)
{
    companion_input_event_t ev;
    memset(&ev, 0, sizeof(ev));
    ev.input = COMPANION_INPUT_BARGE_IN;
    enqueue_input_ev(&ev);
}

static void enqueue_ack(uint32_t acked_seq)
{
    companion_input_event_t ev;
    memset(&ev, 0, sizeof(ev));
    ev.input = COMPANION_INPUT_ACK;
    ev.acked_seq = acked_seq;
    enqueue_input_ev(&ev);
}

static void enqueue_local_cmd(const char *cmd)
{
    companion_input_event_t ev;
    memset(&ev, 0, sizeof(ev));
    ev.input = COMPANION_INPUT_LOCAL_CMD;
    strncpy(ev.local_cmd, cmd, sizeof(ev.local_cmd) - 1u);
    enqueue_input_ev(&ev);
}

int companion_watch_on_ble_write(const uint8_t *packet,
                                 uint16_t pkt_len,
                                 bool link_secure,
                                 int64_t now_mono_ms)
{
    if (packet == NULL || pkt_len == 0u || s_runtime_lock == NULL) {
        return 0;
    }
    if (!link_secure) {
        return 0x05; /* BLE_ATT_ERR_INSUFFICIENT_AUTHEN */
    }

    if (packet[0] == (uint8_t)CP_COMP_SYNC_MAGIC_V1) {
        xSemaphoreTake(s_runtime_lock, portMAX_DELAY);
        cp_comp_status_t st = cp_runtime_on_comp_chunk(
            &s_runtime, packet, pkt_len, link_secure, now_mono_ms);
        if (st == CP_COMP_OK) {
            memcpy(s_comp_persist_buf, s_runtime.comp_cache.raw_json, s_runtime.comp_cache.raw_len);
            s_comp_persist_len = s_runtime.comp_cache.raw_len;
            s_comp_persist_pending = true;
            ESP_LOGI(TAG, "comp snapshot accepted count=%u",
                     (unsigned int)s_runtime.comp_cache.count);
        } else if (st != CP_COMP_INCOMPLETE) {
            ESP_LOGW(TAG, "comp sync dropped status=%d", (int)st);
        }
        xSemaphoreGive(s_runtime_lock);
        return 0;
    }

    cp_downlink_msg_t msg;
    bool should_ack = false;
    uint32_t ack_seq = 0u;
    int64_t now_wall = companion_watch_wall_clock_ms();

    xSemaphoreTake(s_runtime_lock, portMAX_DELAY);
    cp_downlink_status_t st = cp_runtime_on_downlink(
        &s_runtime, packet, pkt_len, link_secure, now_mono_ms, now_wall,
        &msg, &should_ack, &ack_seq);
    xSemaphoreGive(s_runtime_lock);

    if (st == CP_DL_OK) {
        sync_wall_clock_if_unset(msg.timestamp_ms);
        ESP_LOGI(TAG, "downlink accepted type=%d", (int)msg.type);
        if (should_ack) {
            enqueue_ack(ack_seq);
        }
    } else if (st != CP_DL_INCOMPLETE) {
        ESP_LOGW(TAG, "downlink dropped status=%d", (int)st);
    }
    return 0;
}

static bool watch_send_impl(cp_action_type_t type,
                            const char *tap_target,
                            uint32_t acked_seq,
                            uint32_t *out_seq)
{
    cp_envelope_t env;
    uint8_t json[CP_MAX_ENCODED_ENVELOPE_BYTES];
    size_t json_len = 0u;
    uint8_t frame_id;
    bool ok = false;

    if (out_seq != NULL) *out_seq = 0u;
    if (s_send_lock != NULL) {
        xSemaphoreTake(s_send_lock, portMAX_DELAY);
    }
    memset(&env, 0, sizeof(env));

    if (!companion_ble_link_ready()) {
        ESP_LOGI(TAG, "link not ready; event dropped");
        goto out;
    }

    cp_status_t st = cp_watch_state_next_seq(&s_state, &env.seq);
    frame_id = cp_watch_state_next_frame_id(&s_state);
    env.epoch = s_state.epoch;
    if (st != CP_OK) {
        ESP_LOGW(TAG, "sequence unavailable: %s", cp_status_str(st));
        goto out;
    }
    env.device_id = s_state.device_id;
    env.timestamp_ms = companion_watch_wall_clock_ms();
    env.ttl_ms = COMPANION_DEFAULT_TTL_MS;
    env.type = type;
    env.tap_target = (type == CP_ACTION_TAP && tap_target != NULL && tap_target[0] != '\0')
                         ? tap_target
                         : NULL;
    env.ack_acked_seq = acked_seq;

    st = cp_encode_envelope(&env, json, sizeof(json), &json_len);
    if (st != CP_OK) {
        ESP_LOGW(TAG, "encode failed: %s", cp_status_str(st));
        goto out;
    }

    cp_chunker_t chunker;
    st = cp_chunker_init(&chunker, json, json_len, frame_id, companion_ble_link_mtu());
    if (st != CP_OK) {
        ESP_LOGW(TAG, "framing failed: %s", cp_status_str(st));
        goto out;
    }
    uint8_t packet[CP_MAX_PACKET_BYTES];
    size_t packet_len = 0u;
    ok = true;
    while (cp_chunker_next(&chunker, packet, sizeof(packet), &packet_len) == CP_OK) {
        if (companion_ble_notify(packet, (uint16_t)packet_len) != 0) {
            ESP_LOGW(TAG, "notify failed");
            ok = false;
            break;
        }
    }
    if (ok && out_seq != NULL) {
        *out_seq = env.seq;
    }

out:
    if (s_send_lock != NULL) {
        xSemaphoreGive(s_send_lock);
    }
    return ok;
}

bool companion_watch_send(cp_action_type_t type, const char *tap_target, uint32_t acked_seq)
{
    return watch_send_impl(type, tap_target, acked_seq, NULL);
}

static void on_wake_word(void)
{
    enqueue_tap("wake");
}

static void input_task(void *arg)
{
    (void)arg;
    companion_input_event_t ev;
    for (;;) {
        if (xQueueReceive(s_input_queue, &ev, portMAX_DELAY) != pdTRUE) {
            continue;
        }
        uint32_t sent_seq = 0u;
        switch (ev.input) {
        case COMPANION_INPUT_TAP:
            if (watch_send_impl(CP_ACTION_TAP, ev.tap_target[0] != '\0' ? ev.tap_target : NULL, 0u, &sent_seq)) {
                xSemaphoreTake(s_runtime_lock, portMAX_DELAY);
                cp_runtime_note_tap_sent(&s_runtime, sent_seq, monotonic_ms());
                xSemaphoreGive(s_runtime_lock);
            }
            break;
        case COMPANION_INPUT_BARGE_IN:
            if (watch_send_impl(CP_ACTION_CANCEL, NULL, 0u, NULL)) {
                xSemaphoreTake(s_runtime_lock, portMAX_DELAY);
                cp_runtime_note_cancel_sent(&s_runtime, monotonic_ms());
                xSemaphoreGive(s_runtime_lock);
            }
            break;
        case COMPANION_INPUT_WAKE_WORD:
            if (watch_send_impl(CP_ACTION_TAP, "wake", 0u, &sent_seq)) {
                xSemaphoreTake(s_runtime_lock, portMAX_DELAY);
                cp_runtime_note_tap_sent(&s_runtime, sent_seq, monotonic_ms());
                xSemaphoreGive(s_runtime_lock);
            }
            break;
        case COMPANION_INPUT_ACK:
            (void)watch_send_impl(CP_ACTION_ACK, NULL, ev.acked_seq, NULL);
            break;
        case COMPANION_INPUT_LOCAL_CMD: {
            cp_reflex_result_t reflex;
            if (cp_reflex_classify(ev.local_cmd, &reflex) == CP_REFLEX_LOCAL_ONLY) {
                if (ev.timer_seconds > 0u) reflex.timer_seconds = ev.timer_seconds;
                xSemaphoreTake(s_runtime_lock, portMAX_DELAY);
                (void)cp_runtime_apply_local_reflex(&s_runtime, &reflex, monotonic_ms());
                xSemaphoreGive(s_runtime_lock);
            }
            break;
        }
        }
    }
}

/* BOOT (GPIO0): short press confirms pairing / wakes / queries bid.current;
 * 5 s hold is the ONLY path that deletes the owner's BLE bond. */
#define CLEAR_BOND_GPIO GPIO_NUM_0
#define CLEAR_BOND_HOLD_MS 5000
#define SHORT_PRESS_MAX_MS 1000
#define CLEAR_BOND_POLL_MS 50

static void clear_bond_button_task(void *arg)
{
    (void)arg;
    const gpio_config_t cfg = {
        .pin_bit_mask = 1ULL << CLEAR_BOND_GPIO,
        .mode = GPIO_MODE_INPUT,
        .pull_up_en = GPIO_PULLUP_ENABLE,
        .pull_down_en = GPIO_PULLDOWN_DISABLE,
        .intr_type = GPIO_INTR_DISABLE,
    };
    if (gpio_config(&cfg) != ESP_OK) {
        ESP_LOGE(TAG, "BOOT button config failed; bond clear unavailable");
        vTaskDelete(NULL);
        return;
    }
    int held_ms = 0;
    bool fired_clear = false;
    for (;;) {
        if (gpio_get_level(CLEAR_BOND_GPIO) == 0) {
            held_ms += CLEAR_BOND_POLL_MS;
            if (!fired_clear && held_ms >= CLEAR_BOND_HOLD_MS) {
                fired_clear = true;
                ESP_LOGW(TAG, "BOOT held %d ms: clearing bond", held_ms);
                (void)companion_watch_clear_bond();
            }
        } else {
            if (held_ms > 0 && held_ms < SHORT_PRESS_MAX_MS && !fired_clear) {
                int64_t now = monotonic_ms();
                bool confirm_pair = false;
                uint16_t pair_handle = 0u;
                bool woke_only = false;

                xSemaphoreTake(s_runtime_lock, portMAX_DELAY);
                if (!s_runtime.screen_awake) {
                    cp_runtime_wake(&s_runtime, now);
                    woke_only = true;
                } else if (s_runtime.pairing_active) {
                    confirm_pair = true;
                    pair_handle = s_runtime.pairing_conn_handle;
                    cp_runtime_clear_pairing(&s_runtime, now);
                } else {
                    s_runtime.last_activity_ms = now;
                }
                xSemaphoreGive(s_runtime_lock);

                if (confirm_pair) {
                    (void)companion_ble_confirm_pairing(pair_handle, true);
                } else if (!woke_only) {
                    enqueue_tap("bid.current");
                }
            }
            held_ms = 0;
            fired_clear = false;
        }
        vTaskDelay(pdMS_TO_TICKS(CLEAR_BOND_POLL_MS));
    }
}

static void handle_touch_action(somatic_touch_action_t action, uint16_t pair_handle, int64_t now)
{
    switch (action) {
    case SOMATIC_TOUCH_PAIR_CONFIRM:
        xSemaphoreTake(s_runtime_lock, portMAX_DELAY);
        cp_runtime_clear_pairing(&s_runtime, now);
        xSemaphoreGive(s_runtime_lock);
        (void)companion_ble_confirm_pairing(pair_handle, true);
        break;
    case SOMATIC_TOUCH_PAIR_REJECT:
        xSemaphoreTake(s_runtime_lock, portMAX_DELAY);
        cp_runtime_clear_pairing(&s_runtime, now);
        xSemaphoreGive(s_runtime_lock);
        (void)companion_ble_confirm_pairing(pair_handle, false);
        break;
    case SOMATIC_TOUCH_BARGE_IN:
        enqueue_cancel();
        break;
    case SOMATIC_TOUCH_LOT_CONFIRM:
        enqueue_tap("lot.confirm");
        break;
    case SOMATIC_TOUCH_LOT_PASS:
        enqueue_tap("lot.pass");
        break;
    case SOMATIC_TOUCH_BID_CURRENT:
        enqueue_tap("bid.current");
        break;
    case SOMATIC_TOUCH_COMP_NEXT:
        enqueue_local_cmd("comp.next");
        break;
    case SOMATIC_TOUCH_NONE:
    default:
        break;
    }
}

static void board_ui_task(void *arg)
{
    (void)arg;
    uint32_t tick_idx = 0u;
    somatic_hud_view_t view;

    for (;;) {
        int64_t now = monotonic_ms();

        /* 1. Battery telemetry (1 Hz) */
        if ((tick_idx % 25u) == 0u) {
            uint8_t pct = s_battery_pct;
            bool chg = s_charging;
            if (ws206_pmu_read_battery(&pct, &chg) &&
                (pct != s_battery_pct || chg != s_charging)) {
                s_battery_pct = pct;
                s_charging = chg;
                xSemaphoreTake(s_runtime_lock, portMAX_DELAY);
                s_runtime.dirty = true;
                xSemaphoreGive(s_runtime_lock);
            }
        }

        /* 2. AXP2101 PWR button short press (barge-in if thinking/listening, else toggle sleep) */
        if (ws206_pmu_take_pwr_short_press()) {
            bool do_cancel = false;
            xSemaphoreTake(s_runtime_lock, portMAX_DELAY);
            if (s_runtime.downlink.hud.screen_state == CP_HUD_LISTENING ||
                s_runtime.downlink.hud.screen_state == CP_HUD_THINKING) {
                do_cancel = true;
                cp_runtime_wake(&s_runtime, now);
            } else if (s_runtime.screen_awake) {
                cp_runtime_sleep(&s_runtime);
            } else {
                cp_runtime_wake(&s_runtime, now);
            }
            xSemaphoreGive(s_runtime_lock);
            if (do_cancel) enqueue_cancel();
        }

        /* 3. Capacitive touch polling */
        int tx = 0;
        int ty = 0;
        if (ws206_touch_poll_tap(&tx, &ty)) {
            bool awake = false;
            uint16_t pair_handle = 0u;
            xSemaphoreTake(s_runtime_lock, portMAX_DELAY);
            awake = s_runtime.screen_awake;
            pair_handle = s_runtime.pairing_conn_handle;
            if (!awake) {
                cp_runtime_wake(&s_runtime, now);
            } else {
                s_runtime.last_activity_ms = now;
                somatic_hud_view_from_runtime(
                    &s_runtime, companion_ble_link_ready(), companion_ble_bond_stored(),
                    s_battery_pct, s_charging, now, &view);
            }
            xSemaphoreGive(s_runtime_lock);
            if (awake) {
                handle_touch_action(somatic_hud_hit_test(&view, tx, ty), pair_handle, now);
            }
        }

        /* 4. QMI8658C wrist-raise wake when AMOLED is sleeping */
        if ((tick_idx % 2u) == 0u) {
            bool is_sleeping = false;
            xSemaphoreTake(s_runtime_lock, portMAX_DELAY);
            is_sleeping = !s_runtime.screen_awake;
            xSemaphoreGive(s_runtime_lock);
            if (is_sleeping) {
                int16_t ax = 0, ay = 0, az = 0;
                if (ws206_imu_read_accel_mg(&ax, &ay, &az) &&
                    cp_wrist_detect_step(&s_wrist, ax, ay, az, now)) {
                    xSemaphoreTake(s_runtime_lock, portMAX_DELAY);
                    cp_runtime_wake(&s_runtime, now);
                    xSemaphoreGive(s_runtime_lock);
                }
            }
        }

        /* 5. Runtime tick, haptic output, NVS persistence for synced comps, and display flush */
        bool need_flush = false;
        bool awake = true;
        bool motor_on = false;
        bool persist_now = false;
        size_t persist_len = 0u;

        static uint8_t s_comp_flush_buf[CP_MAX_COMP_SNAPSHOT_BYTES];
        xSemaphoreTake(s_runtime_lock, portMAX_DELAY);
        (void)cp_runtime_tick(&s_runtime, now);
        motor_on = cp_runtime_motor_active(&s_runtime);
        awake = s_runtime.screen_awake;
        if (s_comp_persist_pending) {
            persist_now = true;
            persist_len = s_comp_persist_len;
            memcpy(s_comp_flush_buf, s_comp_persist_buf, persist_len);
            s_comp_persist_pending = false;
        }
        if (cp_runtime_consume_dirty(&s_runtime) && awake) {
            need_flush = true;
            somatic_hud_view_from_runtime(
                &s_runtime, companion_ble_link_ready(), companion_ble_bond_stored(),
                s_battery_pct, s_charging, now, &view);
        }
        xSemaphoreGive(s_runtime_lock);

        ws206_haptic_set(motor_on);

        if (persist_now && persist_len > 0u) {
            esp_err_t err = nvs_set_blob(s_nvs, NVS_KEY_COMPS, s_comp_flush_buf, persist_len);
            if (err == ESP_OK) {
                (void)nvs_commit(s_nvs);
            }
        }

        if (!awake != s_last_display_sleep) {
            ws206_display_set_sleep(!awake);
            s_last_display_sleep = !awake;
        }
        if (need_flush && awake) {
            ws206_display_flush_view(&view);
        }

        tick_idx++;
        vTaskDelay(pdMS_TO_TICKS(40));
    }
}

void app_main(void)
{
    esp_err_t err = nvs_flash_init();
    if (err == ESP_ERR_NVS_NO_FREE_PAGES || err == ESP_ERR_NVS_NEW_VERSION_FOUND) {
        ESP_ERROR_CHECK(nvs_flash_erase());
        err = nvs_flash_init();
    }
    ESP_ERROR_CHECK(err);
    ESP_ERROR_CHECK(nvs_open(NVS_NAMESPACE, NVS_READWRITE, &s_nvs));

    ws206_caps_t caps;
    ws206_board_init(&caps);

    /* Restore UTC wall clock from PCF85063 RTC when battery backup is valid. */
    time_t rtc_epoch = 0;
    if (caps.rtc_ready && ws206_rtc_read_utc(&rtc_epoch)) {
        struct timeval tv = {.tv_sec = rtc_epoch, .tv_usec = 0};
        (void)settimeofday(&tv, NULL);
    }

    char device_id[CP_MAX_DEVICE_ID_LEN + 1] = {0};
    load_or_create_device_id(device_id);

    uint32_t persisted_epoch = 0u;
    err = nvs_get_u32(s_nvs, NVS_KEY_EPOCH, &persisted_epoch);
    if (err != ESP_OK && err != ESP_ERR_NVS_NOT_FOUND) {
        ESP_LOGE(TAG, "reading epoch failed: %s; companion stopped", esp_err_to_name(err));
        return;
    }
    cp_status_t st = cp_watch_state_boot(&s_state, device_id, persisted_epoch);
    if (st != CP_OK) {
        ESP_LOGE(TAG, "epoch state failed: %s", cp_status_str(st));
        return;
    }
    persist_epoch(s_state.epoch);
    ESP_LOGI(TAG, "companion watch boot, epoch %lu", (unsigned long)s_state.epoch);

    s_send_lock = xSemaphoreCreateMutex();
    s_runtime_lock = xSemaphoreCreateMutex();
    if (s_send_lock == NULL || s_runtime_lock == NULL) {
        ESP_LOGE(TAG, "mutex creation failed");
        return;
    }

    cp_runtime_init(&s_runtime, "", (uint32_t)CONFIG_COMPANION_SCREEN_SLEEP_MS, monotonic_ms());
    cp_wrist_detect_init(&s_wrist);
    load_persisted_comps();

    companion_ble_set_pairing_cb(companion_watch_on_new_pairing);

    s_input_queue = xQueueCreate(12, sizeof(companion_input_event_t));
    if (s_input_queue == NULL) {
        ESP_LOGE(TAG, "input queue creation failed");
        return;
    }
    if (xTaskCreate(input_task, "companion_input", 4096, NULL, 5, NULL) != pdPASS) {
        ESP_LOGE(TAG, "input task creation failed");
        return;
    }
    if (xTaskCreate(board_ui_task, "companion_ui", 6144, NULL, 4, NULL) != pdPASS) {
        ESP_LOGE(TAG, "ui task creation failed");
    }

    if (companion_ble_start() != 0) {
        ESP_LOGE(TAG, "BLE start failed");
    }
    if (xTaskCreate(clear_bond_button_task, "companion_clear", 3072, NULL, 3, NULL) != pdPASS) {
        ESP_LOGE(TAG, "bond-clear button task creation failed");
    }
    if (companion_wake_word_start(on_wake_word) != 0) {
        ESP_LOGW(TAG, "wake word backend '%s' unavailable", companion_wake_word_backend_name());
    }
}
