/* LVGL 9 view of the somatic HUD at native 410x502. Desktop simulator only. SPDX-License-Identifier: MIT */
#ifndef HUD_VIEW_H
#define HUD_VIEW_H

#include "lvgl.h"
#include "hud_model.h"

#define HUD_W 410
#define HUD_H 502

/* Builds the HUD widget tree on `parent` (normally the active screen). */
void hud_view_create(lv_obj_t * parent);
/* Applies the model to the widgets. `tick` drives the subtle animations (0..). */
void hud_view_update(const hud_model_t * m, uint32_t tick);
/* Shows the rounded AMOLED viewport mask / bezel preview (default on). */
void hud_view_set_bezel(bool on);

#endif
