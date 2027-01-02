/*
 * LVGL 9 renderer for the 410x502 radial voice/macro dial scene.
 * Uses only LVGL built-in unscii font (zero external font copies).
 * SPDX-License-Identifier: MIT
 */
#include "voice_dial_ui_lvgl.h"

#include <math.h>
#include <stdio.h>

#define VD_UI_PI 3.14159265358979323846f

bool voice_dial_ui_render(lv_obj_t *screen,
                          const vd_dial_state_t *dial,
                          uint16_t adpcm_packets_sent)
{
    if (!screen || !dial) return false;

    lv_obj_clean(screen);
    lv_obj_set_style_bg_color(screen, lv_color_hex(0x070B12u), 0);
    lv_obj_set_style_bg_opa(screen, LV_OPA_COVER, 0);

    lv_obj_t *hdr = lv_label_create(screen);
    lv_obj_set_style_text_font(hdr, &lv_font_unscii_16, 0);
    lv_obj_set_style_text_color(hdr, lv_color_hex(0x5BE7FFu), 0);
    lv_label_set_text(hdr, "VOICE DIAL  BLE LE-SC");
    lv_obj_align(hdr, LV_ALIGN_TOP_MID, 0, 22);

    /* Outer radial track */
    lv_obj_t *ring = lv_obj_create(screen);
    lv_obj_remove_style_all(ring);
    lv_obj_set_size(ring, 332, 332);
    lv_obj_set_pos(ring, VD_DIAL_CENTER_X - 166, VD_DIAL_CENTER_Y - 166);
    lv_obj_set_style_radius(ring, LV_RADIUS_CIRCLE, 0);
    lv_obj_set_style_border_width(ring, 3, 0);
    lv_obj_set_style_border_color(ring, lv_color_hex(0x1E2D44u), 0);

    for (uint8_t s = 0u; s < VD_DIAL_SECTOR_COUNT; s++) {
        float rad = ((float)s * 45.0f) * (VD_UI_PI / 180.0f);
        int32_t cx = (int32_t)VD_DIAL_CENTER_X + (int32_t)lroundf(sinf(rad) * 128.0f);
        int32_t cy = (int32_t)VD_DIAL_CENTER_Y - (int32_t)lroundf(cosf(rad) * 128.0f);
        bool active = dial->in_ring && (dial->active_sector == s);

        lv_obj_t *pill = lv_obj_create(screen);
        lv_obj_remove_style_all(pill);
        lv_obj_set_size(pill, 78, 36);
        lv_obj_set_pos(pill, cx - 39, cy - 18);
        lv_obj_set_style_radius(pill, 12, 0);
        lv_obj_set_style_bg_opa(pill, LV_OPA_COVER, 0);
        lv_obj_set_style_bg_color(pill, lv_color_hex(active ? 0x17A2C8u : 0x121B28u), 0);
        lv_obj_set_style_border_width(pill, active ? 2 : 1, 0);
        lv_obj_set_style_border_color(pill, lv_color_hex(active ? 0x8CF4FFu : 0x2B3B54u), 0);

        const vd_macro_descriptor_t *desc = vd_macro_describe(s);
        lv_obj_t *lbl = lv_label_create(pill);
        lv_obj_set_style_text_font(lbl, &lv_font_unscii_16, 0);
        lv_obj_set_style_text_color(lbl, lv_color_hex(active ? 0x051018u : 0xC8D4E6u), 0);
        lv_label_set_text(lbl, desc->short_label);
        lv_obj_center(lbl);
    }

    /* Center hub */
    lv_obj_t *hub = lv_obj_create(screen);
    lv_obj_remove_style_all(hub);
    lv_obj_set_size(hub, 108, 108);
    lv_obj_set_pos(hub, VD_DIAL_CENTER_X - 54, VD_DIAL_CENTER_Y - 54);
    lv_obj_set_style_radius(hub, LV_RADIUS_CIRCLE, 0);
    lv_obj_set_style_bg_opa(hub, LV_OPA_COVER, 0);
    lv_obj_set_style_bg_color(hub, lv_color_hex(dial->ptt_latched ? 0x164B3Au : 0x101826u), 0);
    lv_obj_set_style_border_width(hub, 3, 0);
    lv_obj_set_style_border_color(hub, lv_color_hex(dial->ptt_latched ? 0x45F0A8u : 0x3D5474u), 0);

    const vd_macro_descriptor_t *sel = vd_macro_describe(dial->confirmed_sector);
    lv_obj_t *hub_lbl = lv_label_create(hub);
    lv_obj_set_style_text_font(hub_lbl, &lv_font_unscii_16, 0);
    lv_obj_set_style_text_color(hub_lbl, lv_color_hex(0xF0F6FFu), 0);
    lv_label_set_text(hub_lbl, sel->short_label);
    lv_obj_center(hub_lbl);

    char foot[64];
    snprintf(foot, sizeof(foot), "ADPCM 0xA1: %u PKT  86B", (unsigned)adpcm_packets_sent);
    lv_obj_t *ftr = lv_label_create(screen);
    lv_obj_set_style_text_font(ftr, &lv_font_unscii_16, 0);
    lv_obj_set_style_text_color(ftr, lv_color_hex(0x8A9BB5u), 0);
    lv_label_set_text(ftr, foot);
    lv_obj_align(ftr, LV_ALIGN_TOP_MID, 0, 456);

    return true;
}
