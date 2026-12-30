/*
 * LVGL 9 renderer for the 410x502 deskbot animated companion face scene.
 * Uses only LVGL built-in objects and unscii_16 font (zero external font copies).
 * SPDX-License-Identifier: Apache-2.0
 */
#include "deskbot_face_ui_lvgl.h"

#include <stdio.h>

static void render_eye_contour(lv_obj_t *screen,
                               const db_point_i16_t pts[DB_EYE_PTS],
                               db_point_i16_t center,
                               int16_t bbox_h,
                               uint32_t color_hex)
{
    int16_t min_x = WATCH_LCD_W, max_x = 0;
    for (uint32_t i = 0u; i < DB_EYE_PTS; i++) {
        if (pts[i].x < min_x) min_x = pts[i].x;
        if (pts[i].x > max_x) max_x = pts[i].x;
    }
    int32_t w = (int32_t)(max_x - min_x);
    int32_t h = (int32_t)bbox_h;
    if (w < 16) w = 16;
    if (h < 6) h = 6;

    /* Core eye capsule aligned to projected spherical-lens bounding box */
    lv_obj_t *core = lv_obj_create(screen);
    lv_obj_remove_style_all(core);
    lv_obj_set_size(core, w, h);
    lv_obj_set_pos(core, (int32_t)center.x - w / 2, (int32_t)center.y - h / 2);
    lv_obj_set_style_radius(core, h / 2, 0);
    lv_obj_set_style_bg_opa(core, LV_OPA_COVER, 0);
    lv_obj_set_style_bg_color(core, lv_color_hex(color_hex), 0);

    /* Vertex glow beads tracing the exact 16-point morphed contour */
    for (uint32_t i = 0u; i < DB_EYE_PTS; i++) {
        lv_obj_t *dot = lv_obj_create(screen);
        lv_obj_remove_style_all(dot);
        lv_obj_set_size(dot, 12, 12);
        lv_obj_set_pos(dot, (int32_t)pts[i].x - 6, (int32_t)pts[i].y - 6);
        lv_obj_set_style_radius(dot, LV_RADIUS_CIRCLE, 0);
        lv_obj_set_style_bg_opa(dot, LV_OPA_COVER, 0);
        lv_obj_set_style_bg_color(dot, lv_color_hex(color_hex), 0);
    }

    /* Specular highlight gleam when open */
    if (h >= 24) {
        lv_obj_t *gleam = lv_obj_create(screen);
        lv_obj_remove_style_all(gleam);
        lv_obj_set_size(gleam, 16, 16);
        lv_obj_set_pos(gleam, (int32_t)center.x - w / 5, (int32_t)center.y - h / 4);
        lv_obj_set_style_radius(gleam, LV_RADIUS_CIRCLE, 0);
        lv_obj_set_style_bg_opa(gleam, LV_OPA_COVER, 0);
        lv_obj_set_style_bg_color(gleam, lv_color_hex(0xFFFFFFu), 0);
    }
}

bool deskbot_face_ui_render(lv_obj_t *screen, const db_face_frame_t *frame)
{
    if (!screen || !frame) return false;

    lv_obj_clean(screen);
    lv_obj_set_style_bg_color(screen, lv_color_hex(0x05070Cu), 0);
    lv_obj_set_style_bg_opa(screen, LV_OPA_COVER, 0);

    uint32_t eye_color = 0xDDF6FFu;
    if (frame->pose == DB_POSE_HAPPY) eye_color = 0x5FF5B8u;
    else if (frame->pose == DB_POSE_THINKING) eye_color = 0xB794FFu;
    else if (frame->pose == DB_POSE_GUARD_ALERT) eye_color = 0xFF758Fu;

    render_eye_contour(screen, frame->left_eye, frame->left_center, frame->left_bbox_h, eye_color);
    render_eye_contour(screen, frame->right_eye, frame->right_center, frame->right_bbox_h, eye_color);

    char badge[64];
    snprintf(badge, sizeof(badge), "COMPANION FACE: %s", db_face_pose_name(frame->pose));
    lv_obj_t *lbl = lv_label_create(screen);
    lv_obj_set_style_text_font(lbl, &lv_font_unscii_16, 0);
    lv_obj_set_style_text_color(lbl, lv_color_hex(0x7C92B0u), 0);
    lv_label_set_text(lbl, badge);
    lv_obj_align(lbl, LV_ALIGN_TOP_MID, 0, 444);

    return true;
}
