/*
 * LVGL 9 renderer for the 410x502 radial voice/macro dial scene.
 * Built by tools/watch-hud-sim for desktop/CI virtual-device verification.
 * SPDX-License-Identifier: MIT
 */
#ifndef VOICE_DIAL_UI_LVGL_H
#define VOICE_DIAL_UI_LVGL_H

#include "lvgl.h"
#include "voice_dial.h"

#include <stdbool.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

bool voice_dial_ui_render(lv_obj_t *screen,
                          const vd_dial_state_t *dial,
                          uint16_t adpcm_packets_sent);

#ifdef __cplusplus
}
#endif

#endif /* VOICE_DIAL_UI_LVGL_H */
