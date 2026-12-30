/*
 * Slate declarative LVGL 9 watch renderer (410x502 AMOLED).
 * Uses bundled lv_font_unscii_16 (zero external font files copied).
 *
 * Adapted from mateuszsikora/slate firmware/components/slate_ui (MIT).
 * Upstream: https://github.com/mateuszsikora/slate
 * Commit: df92781b02f48c96a5254f47443eecc3285672a5
 * SPDX-License-Identifier: MIT
 */
#include "slate_ui_lvgl.h"
#include "slate_layout.h"

#include <stdio.h>
#include <string.h>

static uint32_t component_accent(slate_component_type_t comp, bool stale)
{
    if (stale) {
        return 0x4A5260u;
    }
    switch (comp) {
    case SLATE_COMP_LIGHT:  return 0xF5B942u;
    case SLATE_COMP_COVER:  return 0x38BDF8u;
    case SLATE_COMP_SENSOR: return 0x2EE6A6u;
    case SLATE_COMP_SCENE:  return 0xA78BFAu;
    case SLATE_COMP_STATUS: return 0x60A5FAu;
    default:                return 0x64748Bu;
    }
}

static void add_bar(lv_obj_t *parent, int32_t x, int32_t y, int32_t w, int32_t h,
                    uint8_t pct, uint32_t color)
{
    lv_obj_t *bg = lv_obj_create(parent);
    lv_obj_remove_style_all(bg);
    lv_obj_set_pos(bg, x, y);
    lv_obj_set_size(bg, w, h);
    lv_obj_set_style_bg_color(bg, lv_color_hex(0x1E2633u), 0);
    lv_obj_set_style_bg_opa(bg, LV_OPA_COVER, 0);
    lv_obj_set_style_radius(bg, h / 2, 0);

    int32_t fw = (w * (int32_t)(pct > 100u ? 100u : pct)) / 100;
    if (fw > 0) {
        lv_obj_t *fill = lv_obj_create(bg);
        lv_obj_remove_style_all(fill);
        lv_obj_set_pos(fill, 0, 0);
        lv_obj_set_size(fill, fw, h);
        lv_obj_set_style_bg_color(fill, lv_color_hex(color), 0);
        lv_obj_set_style_bg_opa(fill, LV_OPA_COVER, 0);
        lv_obj_set_style_radius(fill, h / 2, 0);
    }
}

bool slate_ui_render_page(lv_obj_t *screen, const slate_runtime_t *rt)
{
    if (screen == NULL || rt == NULL || !rt->has_config ||
        rt->active_page >= rt->config.page_count) {
        return false;
    }
    const slate_page_t *pg = &rt->config.pages[rt->active_page];

    lv_obj_clean(screen);
    lv_obj_set_style_bg_color(screen, lv_color_hex(0x000000u), 0);
    lv_obj_set_style_bg_opa(screen, LV_OPA_COVER, 0);
    lv_obj_remove_flag(screen, LV_OBJ_FLAG_SCROLLABLE);

    /* Top system bar */
    lv_obj_t *bar = lv_obj_create(screen);
    lv_obj_remove_style_all(bar);
    lv_obj_set_pos(bar, SLATE_BAR_X, SLATE_BAR_Y);
    lv_obj_set_size(bar, SLATE_BAR_W, SLATE_BAR_H);
    lv_obj_set_style_bg_color(bar, lv_color_hex(0x0B121Au), 0);
    lv_obj_set_style_bg_opa(bar, LV_OPA_COVER, 0);
    lv_obj_set_style_radius(bar, 14, 0);

    lv_obj_t *title = lv_label_create(bar);
    lv_obj_set_style_text_font(title, &lv_font_unscii_16, 0);
    lv_obj_set_style_text_color(title, lv_color_hex(0xF2F4F8u), 0);
    lv_label_set_text(title, pg->title[0] ? pg->title : pg->id);
    lv_obj_align(title, LV_ALIGN_LEFT_MID, 14, 0);

    lv_obj_t *badge = lv_label_create(bar);
    lv_obj_set_style_text_font(badge, &lv_font_unscii_16, 0);
    lv_obj_set_style_text_color(badge, lv_color_hex(0x2EE6A6u), 0);
    lv_label_set_text(badge, "BLE");
    lv_obj_align(badge, LV_ALIGN_RIGHT_MID, -14, 0);

    /* Tiles */
    for (uint8_t i = 0u; i < pg->tile_count; i++) {
        const slate_tile_t *t = &pg->tiles[i];
        slate_rect_t r;
        if (!slate_layout_tile_rect(t, &r)) {
            continue;
        }
        const slate_state_entry_t *e =
            t->has_binding ? slate_state_get(&rt->state, t->provider, t->resource) : NULL;
        bool stale = (e != NULL && e->stale);
        uint32_t accent = component_accent(t->component, stale);

        lv_obj_t *card = lv_obj_create(screen);
        lv_obj_remove_style_all(card);
        lv_obj_set_pos(card, r.x, r.y);
        lv_obj_set_size(card, r.w, r.h);
        lv_obj_set_style_bg_color(card, lv_color_hex(stale ? 0x101318u : 0x0E1622u), 0);
        lv_obj_set_style_bg_opa(card, LV_OPA_COVER, 0);
        lv_obj_set_style_radius(card, 18, 0);
        lv_obj_set_style_border_width(card, 2, 0);
        lv_obj_set_style_border_color(card, lv_color_hex(accent), 0);

        lv_obj_t *lbl = lv_label_create(card);
        lv_obj_set_style_text_font(lbl, &lv_font_unscii_16, 0);
        lv_obj_set_style_text_color(lbl, lv_color_hex(stale ? 0x7A8290u : 0xE2E8F0u), 0);
        lv_label_set_text(lbl, t->label[0] ? t->label : t->id);
        lv_obj_set_width(lbl, r.w - 24);
        lv_obj_set_pos(lbl, 12, 12);

        char val_txt[64];
        val_txt[0] = '\0';
        uint8_t bar_pct = 0u;
        bool show_bar = false;

        if (e == NULL || !e->has_value) {
            (void)snprintf(val_txt, sizeof(val_txt), "%s",
                           t->component == SLATE_COMP_SCENE ? "TAP" : "--");
        } else if (stale) {
            (void)snprintf(val_txt, sizeof(val_txt), "STALE");
        } else if (e->val.kind == SLATE_VAL_BOOL) {
            (void)snprintf(val_txt, sizeof(val_txt), "%s", e->val.bool_val ? "ON" : "OFF");
            if (e->val.has_level) {
                bar_pct = e->val.level_pct;
                show_bar = true;
            } else {
                bar_pct = e->val.bool_val ? 100u : 0u;
                show_bar = (t->component == SLATE_COMP_LIGHT);
            }
        } else if (e->val.kind == SLATE_VAL_NUMBER) {
            (void)snprintf(val_txt, sizeof(val_txt), "%.1f%s", e->val.num_val, e->val.unit);
            if (e->val.has_level || t->component == SLATE_COMP_COVER) {
                bar_pct = e->val.has_level ? e->val.level_pct
                                           : (uint8_t)(e->val.num_val < 0.0 ? 0.0
                                                       : (e->val.num_val > 100.0 ? 100.0 : e->val.num_val));
                show_bar = true;
            }
        } else if (e->val.kind == SLATE_VAL_TEXT) {
            (void)snprintf(val_txt, sizeof(val_txt), "%s", e->val.text);
        }

        lv_obj_t *vl = lv_label_create(card);
        lv_obj_set_style_text_font(vl, &lv_font_unscii_16, 0);
        lv_obj_set_style_text_color(vl, lv_color_hex(stale ? 0x64748Bu : accent), 0);
        lv_label_set_text(vl, val_txt);
        lv_obj_set_pos(vl, 12, 48);

        if (show_bar) {
            add_bar(card, 12, r.h - 28, r.w - 24, 12, bar_pct, accent);
        }
    }

    /* Bottom page indicator dots */
    int32_t dot_gap = 18;
    int32_t total_w = (int32_t)rt->config.page_count * 10 +
                      ((int32_t)rt->config.page_count - 1) * (dot_gap - 10);
    int32_t start_x = (WATCH_LCD_W - total_w) / 2;
    for (uint8_t p = 0u; p < rt->config.page_count; p++) {
        lv_obj_t *dot = lv_obj_create(screen);
        lv_obj_remove_style_all(dot);
        lv_obj_set_size(dot, 10, 10);
        lv_obj_set_pos(dot, start_x + (int32_t)p * dot_gap, SLATE_PAGER_Y + 7);
        lv_obj_set_style_radius(dot, LV_RADIUS_CIRCLE, 0);
        lv_obj_set_style_bg_color(dot, lv_color_hex(p == rt->active_page ? 0x2EE6A6u : 0x334155u), 0);
        lv_obj_set_style_bg_opa(dot, LV_OPA_COVER, 0);
    }

    return true;
}
