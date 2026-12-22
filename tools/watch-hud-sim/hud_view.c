/* LVGL 9 view of the somatic HUD at native 410x502. Desktop simulator only. SPDX-License-Identifier: MIT */
#include "hud_view.h"

#include <stdio.h>
#include <string.h>

/* Dark AMOLED palette: true black background, one accent per state. */
#define COL_BG        0x000000
#define COL_TEXT      0xF2F4F8
#define COL_DIM       0x7A8290
#define COL_CARD      0x0E1116
#define COL_IDLE      0x3C4656
#define COL_LISTEN    0x2EE6A6
#define COL_THINK     0xF5B942
#define COL_REPLY     0x5AA9FF
#define COL_READY     0xB48CFF
#define COL_HAPTIC    0xFF6B8B
#define COL_BEZEL     0x2A2E36

#define ORB_BARS 9

static lv_obj_t * root, * title, * link_lbl, * ring, * core, * bars[ORB_BARS];
static lv_obj_t * dots[3], * state_lbl, * sub_lbl, * card, * turn_lbl, * reply_lbl;
static lv_obj_t * haptic_box, * hint_lbl, * mask;
static bool bezel_on = true;

static uint32_t accent_for(hud_state_t s)
{
    switch(s) {
        case HUD_LISTENING: return COL_LISTEN;
        case HUD_THINKING: return COL_THINK;
        case HUD_REPLYING: return COL_REPLY;
        case HUD_READY: return COL_READY;
        default: return COL_IDLE;
    }
}

static lv_obj_t * plain(lv_obj_t * parent)
{
    lv_obj_t * o = lv_obj_create(parent);
    lv_obj_remove_style_all(o);
    lv_obj_remove_flag(o, LV_OBJ_FLAG_SCROLLABLE);
    lv_obj_remove_flag(o, LV_OBJ_FLAG_CLICKABLE);
    return o;
}

static lv_obj_t * label(lv_obj_t * parent, const lv_font_t * font, uint32_t color)
{
    lv_obj_t * l = lv_label_create(parent);
    lv_obj_set_style_text_font(l, font, 0);
    lv_obj_set_style_text_color(l, lv_color_hex(color), 0);
    return l;
}

/* unscii-16 (public domain) scaled up with LVGL transforms for large headings. */
static lv_obj_t * scaled_label(lv_obj_t * parent, uint32_t color, int scale)
{
    lv_obj_t * l = label(parent, &lv_font_unscii_16, color);
    lv_obj_set_style_transform_scale(l, scale, 0);
    return l;
}

void hud_view_create(lv_obj_t * parent)
{
    root = parent;
    lv_obj_set_style_bg_color(root, lv_color_hex(COL_BG), 0);
    lv_obj_set_style_bg_opa(root, LV_OPA_COVER, 0);
    lv_obj_remove_flag(root, LV_OBJ_FLAG_SCROLLABLE);

    title = label(root, &lv_font_unscii_16, COL_DIM);
    lv_label_set_text(title, "ALTEREGO");
    lv_obj_set_style_text_letter_space(title, 4, 0);
    lv_obj_align(title, LV_ALIGN_TOP_MID, 0, 44);

    link_lbl = label(root, &lv_font_unscii_16, COL_DIM);
    lv_label_set_text(link_lbl, "SIM");
    lv_obj_align(link_lbl, LV_ALIGN_TOP_MID, 0, 66);

    /* Orb: ring + core, used by idle/listening/thinking/ready. */
    ring = plain(root);
    lv_obj_set_size(ring, 220, 220);
    lv_obj_align(ring, LV_ALIGN_TOP_MID, 0, 96);
    lv_obj_set_style_radius(ring, LV_RADIUS_CIRCLE, 0);
    lv_obj_set_style_border_width(ring, 6, 0);
    lv_obj_set_style_border_color(ring, lv_color_hex(COL_IDLE), 0);
    lv_obj_set_style_border_opa(ring, LV_OPA_COVER, 0);

    core = plain(root);
    lv_obj_set_size(core, 120, 120);
    lv_obj_align(core, LV_ALIGN_TOP_MID, 0, 146);
    lv_obj_set_style_radius(core, LV_RADIUS_CIRCLE, 0);
    lv_obj_set_style_bg_opa(core, LV_OPA_COVER, 0);
    lv_obj_set_style_bg_color(core, lv_color_hex(COL_IDLE), 0);

    for(int i = 0; i < ORB_BARS; i++) {
        bars[i] = plain(root);
        lv_obj_set_size(bars[i], 10, 30);
        lv_obj_set_style_radius(bars[i], 5, 0);
        lv_obj_set_style_bg_opa(bars[i], LV_OPA_COVER, 0);
        lv_obj_set_style_bg_color(bars[i], lv_color_hex(COL_BG), 0);
        lv_obj_align(bars[i], LV_ALIGN_TOP_MID, (i - ORB_BARS / 2) * 16, 191);
    }
    for(int i = 0; i < 3; i++) {
        dots[i] = plain(root);
        lv_obj_set_size(dots[i], 22, 22);
        lv_obj_set_style_radius(dots[i], LV_RADIUS_CIRCLE, 0);
        lv_obj_set_style_bg_opa(dots[i], LV_OPA_COVER, 0);
        lv_obj_set_style_bg_color(dots[i], lv_color_hex(COL_BG), 0);
        lv_obj_align(dots[i], LV_ALIGN_TOP_MID, (i - 1) * 36, 195);
    }

    state_lbl = scaled_label(root, COL_TEXT, 384); /* 1.5x */
    lv_obj_set_style_text_letter_space(state_lbl, 3, 0);
    lv_obj_align(state_lbl, LV_ALIGN_TOP_MID, 0, 338);

    sub_lbl = label(root, &lv_font_unscii_16, COL_DIM);
    lv_obj_set_width(sub_lbl, 340);
    lv_obj_set_style_text_align(sub_lbl, LV_TEXT_ALIGN_CENTER, 0);
    lv_label_set_long_mode(sub_lbl, LV_LABEL_LONG_WRAP);
    lv_obj_align(sub_lbl, LV_ALIGN_TOP_MID, 0, 382);

    /* Reply card. */
    card = plain(root);
    lv_obj_set_size(card, 366, 330);
    lv_obj_align(card, LV_ALIGN_TOP_MID, 0, 72);
    lv_obj_set_style_radius(card, 28, 0);
    lv_obj_set_style_bg_opa(card, LV_OPA_COVER, 0);
    lv_obj_set_style_bg_color(card, lv_color_hex(COL_CARD), 0);
    lv_obj_set_style_border_width(card, 2, 0);
    lv_obj_set_style_border_color(card, lv_color_hex(COL_REPLY), 0);
    lv_obj_set_style_pad_all(card, 18, 0);
    lv_obj_set_style_clip_corner(card, true, 0);

    turn_lbl = label(card, &lv_font_unscii_16, COL_REPLY);
    lv_obj_align(turn_lbl, LV_ALIGN_TOP_LEFT, 0, 0);

    reply_lbl = label(card, &lv_font_unscii_16, COL_TEXT);
    lv_obj_set_width(reply_lbl, 326);
    lv_label_set_long_mode(reply_lbl, LV_LABEL_LONG_WRAP);
    lv_obj_set_style_text_line_space(reply_lbl, 4, 0);
    lv_obj_align(reply_lbl, LV_ALIGN_TOP_LEFT, 0, 30);

    haptic_box = plain(root);
    lv_obj_set_size(haptic_box, 250, 40);
    lv_obj_align(haptic_box, LV_ALIGN_TOP_MID, 0, 414);
    lv_obj_set_style_radius(haptic_box, 20, 0);
    lv_obj_set_style_bg_opa(haptic_box, LV_OPA_COVER, 0);
    lv_obj_set_style_bg_color(haptic_box, lv_color_hex(COL_HAPTIC), 0);
    lv_obj_t * hl = label(haptic_box, &lv_font_unscii_16, COL_BG);
    lv_label_set_text(hl, "HAPTIC PULSE");
    lv_obj_center(hl);

    hint_lbl = label(root, &lv_font_unscii_16, COL_DIM);
    lv_obj_align(hint_lbl, LV_ALIGN_BOTTOM_MID, 0, -26);

    /* Rounded AMOLED viewport mask: a full-size frame whose thick border is the
     * area outside the rounded panel corners, plus a thin bezel outline. */
    mask = plain(root);
    lv_obj_set_size(mask, HUD_W, HUD_H);
    lv_obj_center(mask);
    lv_obj_set_style_radius(mask, 64, 0);
    lv_obj_set_style_border_width(mask, 40, 0);
    lv_obj_set_style_border_color(mask, lv_color_hex(0x1A1C22), 0);
    lv_obj_set_style_border_opa(mask, LV_OPA_COVER, 0);
    lv_obj_set_style_outline_width(mask, 2, 0);
    lv_obj_set_style_outline_color(mask, lv_color_hex(COL_BEZEL), 0);
    lv_obj_set_style_outline_pad(mask, -40, 0);
    lv_obj_set_style_outline_opa(mask, LV_OPA_COVER, 0);
}

void hud_view_set_bezel(bool on)
{
    bezel_on = on;
    if(mask) {
        if(on) lv_obj_remove_flag(mask, LV_OBJ_FLAG_HIDDEN);
        else lv_obj_add_flag(mask, LV_OBJ_FLAG_HIDDEN);
    }
}

static void show(lv_obj_t * o, bool on)
{
    if(on) lv_obj_remove_flag(o, LV_OBJ_FLAG_HIDDEN);
    else lv_obj_add_flag(o, LV_OBJ_FLAG_HIDDEN);
}

void hud_view_update(const hud_model_t * m, uint32_t tick)
{
    const hud_state_t s = m->state;
    const uint32_t accent = accent_for(s);
    const bool reply = (s == HUD_REPLYING) && m->reply_visible;
    char buf[96];

    show(ring, !reply);
    show(core, !reply);
    show(card, reply);
    show(haptic_box, reply && m->haptic);
    for(int i = 0; i < ORB_BARS; i++) show(bars[i], !reply && s == HUD_LISTENING);
    for(int i = 0; i < 3; i++) show(dots[i], !reply && s == HUD_THINKING);

    lv_obj_set_style_border_color(ring, lv_color_hex(accent), 0);
    lv_obj_set_style_bg_color(core, lv_color_hex(accent), 0);

    switch(s) {
        case HUD_IDLE:
            lv_obj_set_style_bg_opa(core, LV_OPA_30, 0);
            lv_obj_set_style_border_opa(ring, LV_OPA_60, 0);
            lv_obj_set_size(core, 96, 96);
            lv_label_set_text(state_lbl, "IDLE");
            lv_label_set_text(sub_lbl, "Say the wake word or tap to talk");
            break;
        case HUD_LISTENING: {
            static const int pattern[ORB_BARS] = { 18, 34, 52, 70, 84, 64, 46, 30, 16 };
            lv_obj_set_style_bg_opa(core, LV_OPA_20, 0);
            lv_obj_set_style_border_opa(ring, LV_OPA_COVER, 0);
            lv_obj_set_size(core, 150, 150);
            for(int i = 0; i < ORB_BARS; i++) {
                int h = pattern[(i + tick) % ORB_BARS];
                lv_obj_set_size(bars[i], 10, h);
                lv_obj_align(bars[i], LV_ALIGN_TOP_MID, (i - ORB_BARS / 2) * 16, 206 - h / 2);
                lv_obj_set_style_bg_color(bars[i], lv_color_hex(COL_LISTEN), 0);
            }
            lv_label_set_text(state_lbl, "LISTENING");
            lv_label_set_text(sub_lbl, "Capturing your voice on the watch");
            break;
        }
        case HUD_THINKING:
            lv_obj_set_style_bg_opa(core, LV_OPA_20, 0);
            lv_obj_set_style_border_opa(ring, LV_OPA_COVER, 0);
            lv_obj_set_size(core, 150, 150);
            for(int i = 0; i < 3; i++) {
                bool active = ((tick % 3) == (uint32_t)i);
                lv_obj_set_style_bg_color(dots[i], lv_color_hex(COL_THINK), 0);
                lv_obj_set_style_bg_opa(dots[i], active ? LV_OPA_COVER : LV_OPA_40, 0);
            }
            lv_label_set_text(state_lbl, "THINKING");
            lv_label_set_text(sub_lbl, "Phone is working on a reply");
            break;
        case HUD_READY:
            lv_obj_set_style_bg_opa(core, LV_OPA_70, 0);
            lv_obj_set_style_border_opa(ring, LV_OPA_COVER, 0);
            lv_obj_set_size(core, 120, 120);
            lv_label_set_text(state_lbl, "READY");
            if(m->have_shown_turn && m->have_superseded && m->last_shown_turn <= m->superseded_through) {
                snprintf(buf, sizeof(buf), "Reply for turn %u cleared", (unsigned)m->last_shown_turn);
                /* only say "cleared" when the last reply was superseded */
                lv_label_set_text(sub_lbl, m->phone_state == HUD_READY ? "Ready for the next turn" : buf);
            }
            else lv_label_set_text(sub_lbl, "Ready for the next turn");
            break;
        case HUD_REPLYING:
        default:
            break;
    }

    if(reply) {
        uint32_t c = m->reply_final ? COL_READY : COL_REPLY;
        lv_obj_set_style_border_color(card, lv_color_hex(c), 0);
        lv_obj_set_style_text_color(turn_lbl, lv_color_hex(c), 0);
        snprintf(buf, sizeof(buf), "TURN %u  -  %s", (unsigned)m->reply_turn, m->reply_final ? "FINAL" : "STREAMING");
        lv_label_set_text(turn_lbl, buf);
        lv_label_set_text(reply_lbl, m->reply_text);
        /* Long replies (up to 280 code points) drop to the smaller font and are clipped to the card. */
        lv_obj_set_style_text_font(reply_lbl, strlen(m->reply_text) > 120 ? &lv_font_unscii_8 : &lv_font_unscii_16, 0);
        lv_obj_set_height(reply_lbl, 326 - 30 - 4);
        lv_label_set_long_mode(reply_lbl, LV_LABEL_LONG_DOT);
        lv_label_set_text(state_lbl, m->reply_final ? "REPLY" : "REPLYING");
        lv_label_set_text(sub_lbl, "");
        lv_obj_align(state_lbl, LV_ALIGN_TOP_MID, 0, m->reply_final ? 462 : 424);
        if(m->reply_final) show(state_lbl, false);
    }
    else {
        show(state_lbl, true);
        lv_obj_align(state_lbl, LV_ALIGN_TOP_MID, 0, 338);
    }
    if(reply && m->reply_final) show(state_lbl, false);

    lv_obj_set_style_text_color(state_lbl, lv_color_hex(accent_for(s)), 0);
    snprintf(buf, sizeof(buf), "phone: %s", hud_state_name(m->phone_state));
    lv_label_set_text(link_lbl, buf);
    lv_label_set_text(hint_lbl, "1 idle  2 listen  3 think  4 reply  5 final  6 supersede  7 ready");
    lv_obj_move_foreground(mask);
    hud_view_set_bezel(bezel_on);
}
