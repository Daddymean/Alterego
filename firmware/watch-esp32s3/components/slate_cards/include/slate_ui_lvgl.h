/*
 * Slate declarative LVGL 9 watch renderer (410x502 AMOLED).
 * Compiled by tools/watch-hud-sim (LVGL 9.5.0); uses bundled lv_font_unscii_16.
 * SPDX-License-Identifier: MIT
 */
#ifndef SLATE_UI_LVGL_H
#define SLATE_UI_LVGL_H

#include <stdbool.h>

#include "lvgl.h"
#include "slate_ble_transport.h"

#ifdef __cplusplus
extern "C" {
#endif

bool slate_ui_render_page(lv_obj_t *screen, const slate_runtime_t *rt);

#ifdef __cplusplus
}
#endif

#endif /* SLATE_UI_LVGL_H */
