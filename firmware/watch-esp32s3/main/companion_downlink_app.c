/*
 * Companion Protocol v1 — phone-to-watch receiver glue for the watch firmware.
 *
 * Receives framed writes from the BLE GATT server (7b6a0003-...), runs the portable
 * reassembly / decode / validation / dispatch core (companion_downlink.c) and applies the
 * result to the watch status model through a hardware abstraction:
 *   - display sink: stub that records the current screen state (no display driver wired yet)
 *   - haptic actuator: stub (no motor driver wired yet); counts cues for diagnostics
 * Nothing from phone messages is logged (no payload, text or device id).
 *
 * SPDX-License-Identifier: Apache-2.0
 */
#include <string.h>
#include <sys/time.h>

#include "esp_log.h"
#include "esp_timer.h"
#include "freertos/FreeRTOS.h"
#include "freertos/semphr.h"

#include "companion_downlink.h"
#include "companion_watch.h"
#ifdef ESP_PLATFORM
#include "sdkconfig.h"
#endif
#if defined(CONFIG_COMPANION_SLATE_BLE_CARDS) && CONFIG_COMPANION_SLATE_BLE_CARDS
#include "slate_ble_transport.h"
#endif

static const char *TAG = "companion_down";

static SemaphoreHandle_t s_lock;
static cp_rx_assembler_t s_assembler;
static cp_down_rx_state_t s_rx;
static cp_watch_status_t s_status;
#if defined(CONFIG_COMPANION_SLATE_BLE_CARDS) && CONFIG_COMPANION_SLATE_BLE_CARDS
static slate_runtime_t s_slate_rt;
#endif

/* ---- Hardware abstraction: current screen state (stub display) ---- */
static cp_phone_state_t s_screen_state;
static char s_screen_text[CP_DOWN_MAX_TEXT_BYTES + 1];
static uint16_t s_screen_text_len;
static uint32_t s_screen_turn;
static bool s_screen_has_reply;
static uint32_t s_haptic_cues;
static bool s_lab_armed, s_lab_ok;
static uint32_t s_lab_turn;
static void clear_lab_locked(void) { s_lab_armed=false; s_lab_ok=false; s_lab_turn=0; }


static void sink_set_state(void *ctx, cp_phone_state_t state)
{
    (void)ctx;
    s_screen_state = state;
}

static void sink_show_reply(void *ctx, uint32_t turn, const char *text, uint16_t len, bool final)
{
    (void)ctx;
    if (s_lab_armed && turn == s_lab_turn && final) {
        s_lab_ok = len == 6 && memcmp(text, "LAB OK", 6) == 0;
    }
#if defined(CONFIG_COMPANION_BOARD_LAB) && CONFIG_COMPANION_BOARD_LAB
    /* The lab retains only the comparison result; no arbitrary reply bytes. */
    memset(s_screen_text, 0, sizeof(s_screen_text));
    s_screen_text_len = 0;
#else
    if (len > CP_DOWN_MAX_TEXT_BYTES) len = CP_DOWN_MAX_TEXT_BYTES;
    memcpy(s_screen_text, text, len);
    s_screen_text[len] = '\0';
    s_screen_text_len = len;
#endif
    s_screen_turn = turn;
    s_screen_has_reply = true;
}

static void sink_supersede(void *ctx, uint32_t turn)
{
    (void)ctx;
    if (s_lab_armed && s_lab_turn <= turn) clear_lab_locked();
    if (s_screen_has_reply && s_screen_turn <= turn) {
        memset(s_screen_text, 0, sizeof(s_screen_text));
        s_screen_text_len = 0;
        s_screen_has_reply = false;
        s_screen_state = CP_PHONE_IDLE;
    }
}

/* Haptic actuator stub: the motor driver is not wired yet, so only count the cue. */
static void sink_haptic(void *ctx, cp_down_type_t cause)
{
    (void)ctx;
    (void)cause;
    s_haptic_cues++;
}

static void sink_reset_epoch(void *ctx)
{
    (void)ctx;
    clear_lab_locked();
    memset(s_screen_text, 0, sizeof(s_screen_text));
    s_screen_text_len = 0;
    s_screen_has_reply = false;
    s_screen_turn = 0;
    s_screen_state = CP_PHONE_IDLE;
}

static const cp_down_sink_t s_sink = {
    .set_state = sink_set_state,
    .show_reply = sink_show_reply,
    .supersede = sink_supersede,
    .haptic = sink_haptic,
    .ctx = NULL,
    .reset_epoch = sink_reset_epoch,
};

static void clear_screen_locked(void)
{
    sink_reset_epoch(NULL);
    cp_watch_status_init(&s_status);
}

void companion_downlink_init(void)
{
    if (s_lock == NULL) {
        s_lock = xSemaphoreCreateMutex();
    }
    cp_rx_assembler_init(&s_assembler);
    cp_down_rx_init(&s_rx);
#if defined(CONFIG_COMPANION_SLATE_BLE_CARDS) && CONFIG_COMPANION_SLATE_BLE_CARDS
    slate_runtime_init(&s_slate_rt);
#endif
    clear_screen_locked();
}

void companion_downlink_reset(void)
{
    if (s_lock != NULL) xSemaphoreTake(s_lock, portMAX_DELAY);
    cp_rx_assembler_reset(&s_assembler);
    cp_down_rx_reset(&s_rx);
#if defined(CONFIG_COMPANION_SLATE_BLE_CARDS) && CONFIG_COMPANION_SLATE_BLE_CARDS
    slate_runtime_reset(&s_slate_rt);
#endif
    /* The watch keeps nothing beyond the current screen; a reset clears it. */
    clear_screen_locked();
    if (s_lock != NULL) xSemaphoreGive(s_lock);
}

static int64_t wall_clock_ms(void)
{
    struct timeval tv;
    gettimeofday(&tv, NULL);
    int64_t ms = (int64_t)tv.tv_sec * 1000 + tv.tv_usec / 1000;
    return ms < 1600000000000LL ? 0 : ms;
}

bool companion_downlink_on_write(const uint8_t *packet, size_t len, bool link_secured)
{
    char dev[CP_MAX_DEVICE_ID_LEN + 1];
    if (s_lock == NULL) return false;
    xSemaphoreTake(s_lock, portMAX_DELAY);
    /* Fetch identity inside the downlink lock, so packets cannot resurrect a
     * prior screen after a scope transition has reset the receiver. */
    companion_watch_device_id(dev);
    int64_t now = esp_timer_get_time() / 1000;
    if (dev[0] == '\0') {
        xSemaphoreGive(s_lock);
        return false;
    }
#if defined(CONFIG_COMPANION_SLATE_BLE_CARDS) && CONFIG_COMPANION_SLATE_BLE_CARDS
    if (packet != NULL && len >= SLATE_BLE_HEADER_BYTES && packet[0] == SLATE_BLE_FRAME_MAGIC) {
        slate_ble_status_t ss = slate_ble_on_downlink(&s_slate_rt, packet, len, link_secured);
        xSemaphoreGive(s_lock);
        if (ss != SLATE_BLE_OK && ss != SLATE_BLE_INCOMPLETE) {
            ESP_LOGD(TAG, "slate card message dropped (status %d)", (int)ss);
        }
        return true;
    }
#endif
    bool done = false;
    cp_down_status_t ds = CP_DOWN_OK;
    cp_down_decision_t d = cp_down_on_write(&s_assembler, &s_rx, &s_status, &s_sink, packet, len, dev,
                                            link_secured, now, wall_clock_ms(), &ds, &done);
    if (s_lock != NULL) xSemaphoreGive(s_lock);
    if (d != CP_DOWN_ACCEPT && d != CP_DOWN_INCOMPLETE) {
        ESP_LOGD(TAG, "phone message dropped (decision %d, decode %d)", (int)d, (int)ds);
    }
    return true;
}

/* Lock order: downlink -> send; a response cannot race ahead of arming its
 * exact emitted TAP sequence. No private payload is sent to the renderer. */
bool companion_downlink_lab_tap(void)
{
    if (s_lock == NULL) return false;
    xSemaphoreTake(s_lock, portMAX_DELAY);
    clear_lab_locked();
    uint32_t seq;
    bool sent = companion_watch_send_lab_tap(&seq);
    if (sent) { s_lab_turn = seq; s_lab_armed = true; }
    xSemaphoreGive(s_lock);
    return sent;
}
bool companion_downlink_lab_render(bool (*render)(companion_lab_view_t view, void *ctx), void *ctx)
{
    if (s_lock == NULL || render == NULL) return false;
    bool linked = companion_ble_link_ready();
    xSemaphoreTake(s_lock, portMAX_DELAY);
    char dev[CP_MAX_DEVICE_ID_LEN + 1];
    companion_watch_device_id(dev);
    companion_lab_view_t view = COMPANION_LAB_OFFLINE;
    if (dev[0] != '\0' && linked) {
        view = s_lab_ok ? COMPANION_LAB_OK : s_lab_armed ? COMPANION_LAB_WAIT : COMPANION_LAB_TAP;
    } else clear_lab_locked();
    bool ok = render(view, ctx);
    xSemaphoreGive(s_lock);
    return ok;
}
