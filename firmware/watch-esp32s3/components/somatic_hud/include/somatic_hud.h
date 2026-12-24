/*
 * 410x502 Waveshare ESP32-S3-Touch-AMOLED-2.06 (CO5300) shared somatic HUD
 * renderer and touch hit-tester.
 *
 * Pure C11: zero ESP-IDF, FreeRTOS, LVGL or dynamic allocation dependencies.
 * The same code drives the ESP32-S3 CO5300 QSPI band flusher (RGB565-BE) and
 * the host BMP simulator (RGB888).
 *
 * SPDX-License-Identifier: Apache-2.0
 */
#ifndef SOMATIC_HUD_H
#define SOMATIC_HUD_H

#include <stdbool.h>
#include <stdint.h>

#include "companion_downlink.h"
#include "companion_runtime.h"

#ifdef __cplusplus
extern "C" {
#endif

#define SOMATIC_HUD_WIDTH 410
#define SOMATIC_HUD_HEIGHT 502
#define SOMATIC_HUD_FB_BYTES (SOMATIC_HUD_WIDTH * SOMATIC_HUD_HEIGHT * 3)
#define SOMATIC_HUD_BAND_MAX_ROWS 20
#define SOMATIC_HUD_CO5300_X_OFFSET 22
#define SOMATIC_HUD_CORNER_RADIUS 52

typedef enum {
    SOMATIC_TOUCH_NONE = 0,
    SOMATIC_TOUCH_PAIR_CONFIRM = 1,
    SOMATIC_TOUCH_PAIR_REJECT = 2,
    SOMATIC_TOUCH_BARGE_IN = 3,
    SOMATIC_TOUCH_LOT_CONFIRM = 4,
    SOMATIC_TOUCH_LOT_PASS = 5,
    SOMATIC_TOUCH_BID_CURRENT = 6,
    SOMATIC_TOUCH_COMP_NEXT = 7,
} somatic_touch_action_t;

typedef struct {
    cp_hud_state_t hud;
    bool ble_ready;
    bool bonded;
    uint8_t battery_pct; /* 0..100, or 0xFF when unknown */
    bool charging;
    bool pairing_active;
    uint32_t pairing_passkey;
    uint32_t timer_remaining_sec;
    bool timer_expired;
    bool show_comp_card;
    char comp_title[28];
    char comp_ceiling[32];
} somatic_hud_view_t;

void somatic_hud_view_from_runtime(const cp_watch_runtime_t *rt,
                                   bool ble_ready,
                                   bool bonded,
                                   uint8_t battery_pct,
                                   bool charging,
                                   int64_t now_ms,
                                   somatic_hud_view_t *out);

void somatic_hud_render_view_band_rgb565be(const somatic_hud_view_t *view,
                                           int y0,
                                           int band_h,
                                           uint8_t *rgb565be_out);

void somatic_hud_render_view_rgb888(const somatic_hud_view_t *view,
                                    uint8_t rgb_out[SOMATIC_HUD_FB_BYTES]);

void somatic_hud_render(const cp_hud_state_t *hud, uint8_t rgb_out[SOMATIC_HUD_FB_BYTES]);

somatic_touch_action_t somatic_hud_hit_test(const somatic_hud_view_t *view, int x, int y);

#ifdef __cplusplus
}
#endif

#endif /* SOMATIC_HUD_H */
