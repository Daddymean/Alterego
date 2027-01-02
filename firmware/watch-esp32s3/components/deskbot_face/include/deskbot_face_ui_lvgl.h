/*
 * LVGL 9 renderer for the 410x502 deskbot animated companion face scene.
 * Built by tools/watch-hud-sim for desktop/CI virtual-device verification.
 * SPDX-License-Identifier: Apache-2.0
 */
#ifndef DESKBOT_FACE_UI_LVGL_H
#define DESKBOT_FACE_UI_LVGL_H

#include "deskbot_face.h"
#include "lvgl.h"

#include <stdbool.h>

#ifdef __cplusplus
extern "C" {
#endif

bool deskbot_face_ui_render(lv_obj_t *screen, const db_face_frame_t *frame);

#ifdef __cplusplus
}
#endif

#endif /* DESKBOT_FACE_UI_LVGL_H */
