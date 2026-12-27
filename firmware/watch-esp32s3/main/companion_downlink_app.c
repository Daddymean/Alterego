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

static const char *TAG = "companion_down";

static SemaphoreHandle_t s_lock;
static cp_rx_assembler_t s_assembler;
static cp_down_rx_state_t s_rx;
static cp_watch_status_t s_status;

/* ---- Hardware abstraction: current screen state (stub display) ---- */
static cp_phone_state_t s_screen_state;
static char s_screen_text[CP_DOWN_MAX_TEXT_BYTES + 1];
static uint16_t s_screen_text_len;
static uint32_t s_screen_turn;
static bool s_screen_has_reply;
static uint32_t s_haptic_cues;

static void sink_set_state(void *ctx, cp_phone_state_t state)
{
    (void)ctx;
    s_screen_state = state;
}

static void sink_show_reply(void *ctx, uint32_t turn, const char *text, uint16_t len, bool final)
{
    (void)ctx;
    (void)final;
    if (len > CP_DOWN_MAX_TEXT_BYTES) len = CP_DOWN_MAX_TEXT_BYTES;
    memcpy(s_screen_text, text, len);
    s_screen_text[len] = '\0';
    s_screen_text_len = len;
    s_screen_turn = turn;
    s_screen_has_reply = true;
}

static void sink_supersede(void *ctx, uint32_t turn)
{
    (void)ctx;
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

static const cp_down_sink_t s_sink = {
    .set_state = sink_set_state,
    .show_reply = sink_show_reply,
    .supersede = sink_supersede,
    .haptic = sink_haptic,
    .ctx = NULL,
};

static void clear_screen_locked(void)
{
    memset(s_screen_text, 0, sizeof(s_screen_text));
    s_screen_text_len = 0;
    s_screen_has_reply = false;
    s_screen_turn = 0;
    s_screen_state = CP_PHONE_IDLE;
    cp_watch_status_init(&s_status);
}

void companion_downlink_init(void)
{
    if (s_lock == NULL) {
        s_lock = xSemaphoreCreateMutex();
    }
    cp_rx_assembler_init(&s_assembler);
    cp_down_rx_init(&s_rx);
    clear_screen_locked();
}

void companion_downlink_reset(void)
{
    if (s_lock != NULL) xSemaphoreTake(s_lock, portMAX_DELAY);
    cp_rx_assembler_reset(&s_assembler);
    cp_down_rx_reset(&s_rx);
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
