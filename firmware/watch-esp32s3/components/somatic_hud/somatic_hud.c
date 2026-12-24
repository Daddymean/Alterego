/*
 * 410x502 Waveshare CO5300 shared somatic HUD renderer and touch hit-tester.
 * Single clipped band-surface engine renders either full RGB888 (simulator) or
 * zero-allocation big-endian RGB565 horizontal bands (ESP32-S3 QSPI DMA).
 *
 * SPDX-License-Identifier: Apache-2.0
 */
#include "somatic_hud.h"

#include <ctype.h>
#include <stdio.h>
#include <string.h>

typedef struct {
    uint8_t *buf;
    int y0;
    int y1;
    bool is_rgb565be;
} hud_surface_t;

static uint8_t hex_digit(char ch)
{
    if (ch >= '0' && ch <= '9') return (uint8_t)(ch - '0');
    if (ch >= 'a' && ch <= 'f') return (uint8_t)(ch - 'a' + 10);
    if (ch >= 'A' && ch <= 'F') return (uint8_t)(ch - 'A' + 10);
    return 0u;
}

static void parse_rgb(const char *hex, uint8_t *r, uint8_t *g, uint8_t *b)
{
    if (hex == NULL || strlen(hex) != 7u || hex[0] != '#') {
        *r = 0x22u;
        *g = 0x26u;
        *b = 0x2Eu;
        return;
    }
    *r = (uint8_t)((hex_digit(hex[1]) << 4) | hex_digit(hex[2]));
    *g = (uint8_t)((hex_digit(hex[3]) << 4) | hex_digit(hex[4]));
    *b = (uint8_t)((hex_digit(hex[5]) << 4) | hex_digit(hex[6]));
}

static void put_px(const hud_surface_t *s, int x, int y, uint8_t r, uint8_t g, uint8_t b)
{
    if (x < 0 || x >= SOMATIC_HUD_WIDTH || y < s->y0 || y >= s->y1 || y < 0 || y >= SOMATIC_HUD_HEIGHT) {
        return;
    }
    if (s->is_rgb565be) {
        size_t idx = (size_t)(((y - s->y0) * SOMATIC_HUD_WIDTH + x) * 2);
        uint8_t hi = (uint8_t)((r & 0xF8u) | (g >> 5));
        uint8_t lo = (uint8_t)(((g & 0x1Cu) << 3) | (b >> 3));
        s->buf[idx] = hi;
        s->buf[idx + 1u] = lo;
    } else {
        size_t idx = (size_t)(((y - s->y0) * SOMATIC_HUD_WIDTH + x) * 3);
        s->buf[idx] = r;
        s->buf[idx + 1u] = g;
        s->buf[idx + 2u] = b;
    }
}

static void fill_rect(const hud_surface_t *s, int x0, int y0, int w, int h,
                      uint8_t r, uint8_t g, uint8_t b)
{
    int ry0 = y0 < s->y0 ? s->y0 : y0;
    int ry1 = (y0 + h) > s->y1 ? s->y1 : (y0 + h);
    int rx0 = x0 < 0 ? 0 : x0;
    int rx1 = (x0 + w) > SOMATIC_HUD_WIDTH ? SOMATIC_HUD_WIDTH : (x0 + w);
    for (int y = ry0; y < ry1; y++) {
        for (int x = rx0; x < rx1; x++) {
            put_px(s, x, y, r, g, b);
        }
    }
}

static bool inside_rounded_screen(int x, int y, int rad)
{
    int dx = 0;
    int dy = 0;
    if (x < rad) dx = rad - x;
    else if (x >= SOMATIC_HUD_WIDTH - rad) dx = x - (SOMATIC_HUD_WIDTH - 1 - rad);
    if (y < rad) dy = rad - y;
    else if (y >= SOMATIC_HUD_HEIGHT - rad) dy = y - (SOMATIC_HUD_HEIGHT - 1 - rad);
    return (dx * dx + dy * dy) <= (rad * rad);
}

/* Minimal 3x5 bitmap font covering uppercase A-Z, digits 0-9, and basic punctuation. */
static uint16_t glyph_3x5(char ch)
{
    ch = (char)toupper((unsigned char)ch);
    switch (ch) {
    case 'A': return 0x2FAF; case 'B': return 0x6D6F; case 'C': return 0x724F;
    case 'D': return 0x6B6F; case 'E': return 0x72CF; case 'F': return 0x12CF;
    case 'G': return 0x7B4F; case 'H': return 0x5FAF; case 'I': return 0x7497;
    case 'J': return 0x7B24; case 'K': return 0x5AED; case 'L': return 0x7249;
    case 'M': return 0x5B7F; case 'N': return 0x5B6F; case 'O': return 0x7B6F;
    case 'P': return 0x12EF; case 'Q': return 0x4F6F; case 'R': return 0x5AEF;
    case 'S': return 0x78CF; case 'T': return 0x2497; case 'U': return 0x7B6D;
    case 'V': return 0x2B6D; case 'W': return 0x5F6D; case 'X': return 0x5A5D;
    case 'Y': return 0x24AD; case 'Z': return 0x72A7;
    case '0': return 0x7B6F; case '1': return 0x7493; case '2': return 0x73E7;
    case '3': return 0x79E7; case '4': return 0x49ED; case '5': return 0x79CF;
    case '6': return 0x7BCF; case '7': return 0x2497; case '8': return 0x7BEF;
    case '9': return 0x79EF;
    case '$': return 0x7CCF; case '+': return 0x05D0; case '-': return 0x01C0;
    case '=': return 0x1C38; case '<': return 0x4514; case '>': return 0x1144;
    case '.': return 0x2000; case ':': return 0x0820; case '#': return 0x5F5F;
    case '(': return 0x624A; case ')': return 0x2496; case '/': return 0x12A4;
    case '%': return 0x4545; case '!': return 0x2092;
    default: return 0x0000;
    }
}

static void draw_text(const hud_surface_t *s, int x, int y, const char *txt, int scale,
                      uint8_t r, uint8_t g, uint8_t b)
{
    if (txt == NULL) return;
    int cx = x;
    int cy = y;
    for (size_t i = 0; txt[i] != '\0'; i++) {
        if (txt[i] == '\n' || cx + 4 * scale >= SOMATIC_HUD_WIDTH - 24) {
            cx = x;
            cy += 7 * scale;
            if (cy + 5 * scale >= SOMATIC_HUD_HEIGHT - 28) break;
            if (txt[i] == '\n') continue;
        }
        if (cy + 5 * scale >= s->y0 && cy < s->y1) {
            uint16_t bits = glyph_3x5(txt[i]);
            for (int row = 0; row < 5; row++) {
                for (int col = 0; col < 3; col++) {
                    int bit = row * 3 + col;
                    if ((((unsigned int)bits) >> bit) & 1u) {
                        fill_rect(s, cx + col * scale, cy + row * scale, scale, scale, r, g, b);
                    }
                }
            }
        }
        cx += 4 * scale;
    }
}

static void draw_pill(const hud_surface_t *s, int x, int y, int w, int h,
                      const char *label, uint8_t bg_r, uint8_t bg_g, uint8_t bg_b,
                      uint8_t fg_r, uint8_t fg_g, uint8_t fg_b)
{
    if (y + h < s->y0 || y >= s->y1) return;
    fill_rect(s, x, y, w, h, bg_r, bg_g, bg_b);
    int len = (int)strlen(label);
    int scale = 3;
    int text_w = len > 0 ? (len * 4 - 1) * scale : 0;
    int tx = x + (w - text_w) / 2;
    int ty = y + (h - 5 * scale) / 2;
    draw_text(s, tx, ty, label, scale, fg_r, fg_g, fg_b);
}

static void render_view_surface(const somatic_hud_view_t *view, const hud_surface_t *s)
{
    size_t rows = (size_t)(s->y1 - s->y0);
    size_t stride = (size_t)SOMATIC_HUD_WIDTH * (s->is_rgb565be ? 2u : 3u);
    memset(s->buf, 0, rows * stride);

    uint8_t er = 0x24u, eg = 0x29u, eb = 0x33u;
    if (view->pairing_active) {
        er = 0x42u; eg = 0x99u; eb = 0xDCu;
    } else if (view->timer_expired) {
        er = 0xD6u; eg = 0xA1u; eb = 0x1Eu;
    } else if (view->hud.has_somatic) {
        parse_rgb(view->hud.somatic_edge, &er, &eg, &eb);
    } else {
        switch (view->hud.screen_state) {
        case CP_HUD_IDLE: er = 0x24u; eg = 0x29u; eb = 0x33u; break;
        case CP_HUD_LISTENING: er = 0x42u; eg = 0x99u; eb = 0xDCu; break;
        case CP_HUD_THINKING: er = 0xB5u; eg = 0x76u; eb = 0xC3u; break;
        case CP_HUD_READY: er = 0x43u; eg = 0xA9u; eb = 0x6Eu; break;
        }
    }

    /* Draw AMOLED edge-glow border inside rounded 410x502 CO5300 bezel mask. */
    for (int y = s->y0; y < s->y1; y++) {
        for (int x = 0; x < SOMATIC_HUD_WIDTH; x++) {
            if (!inside_rounded_screen(x, y, SOMATIC_HUD_CORNER_RADIUS)) continue;
            bool outer = (x < 18 || x >= SOMATIC_HUD_WIDTH - 18 || y < 18 || y >= SOMATIC_HUD_HEIGHT - 18);
            if (outer) {
                put_px(s, x, y, er, eg, eb);
            } else {
                put_px(s, x, y, 0x05u, 0x06u, 0x08u);
            }
        }
    }

    /* Header bar */
    const char *state_label = "IDLE";
    if (view->pairing_active) {
        state_label = "PAIR";
    } else if (view->timer_expired) {
        state_label = "TIMER!";
    } else {
        switch (view->hud.screen_state) {
        case CP_HUD_IDLE: state_label = "IDLE"; break;
        case CP_HUD_LISTENING: state_label = "LISTENING"; break;
        case CP_HUD_THINKING: state_label = "THINKING"; break;
        case CP_HUD_READY: state_label = "READY"; break;
        }
    }
    fill_rect(s, 36, 48, 338, 42, 0x10u, 0x14u, 0x1Au);
    draw_text(s, 52, 60, state_label, 3, er, eg, eb);

    /* Right-aligned battery / BLE telemetry in header only when populated */
    if (view->battery_pct <= 100u) {
        char bat[12];
        snprintf(bat, sizeof(bat), "%u%%%s", (unsigned int)view->battery_pct, view->charging ? "+" : "");
        draw_text(s, 294, 62, bat, 2, 0xB8u, 0xC4u, 0xD4u);
    }
    if (view->ble_ready) {
        fill_rect(s, 270, 64, 10, 10, 0x43u, 0xA9u, 0x6Eu);
    }

    /* Main content area */
    if (view->pairing_active) {
        char code[12];
        snprintf(code, sizeof(code), "%06lu", (unsigned long)(view->pairing_passkey % 1000000u));
        fill_rect(s, 36, 130, 338, 170, 0x0Eu, 0x1Au, 0x26u);
        draw_text(s, 54, 152, "MATCH PHONE CODE", 2, 0xB8u, 0xC4u, 0xD4u);
        draw_text(s, 72, 200, code, 6, 0xFFu, 0xFFu, 0xFFu);
    } else if (view->show_comp_card) {
        fill_rect(s, 36, 130, 338, 170, 0x14u, 0x18u, 0x10u);
        draw_text(s, 54, 148, "OFFLINE COMP", 2, 0xD6u, 0xA1u, 0x1Eu);
        draw_text(s, 54, 182, view->comp_title[0] != '\0' ? view->comp_title : "NO COMPS SYNCED",
                  3, 0xE8u, 0xEEu, 0xF5u);
        if (view->comp_ceiling[0] != '\0') {
            draw_text(s, 54, 250, view->comp_ceiling, 3, 0x43u, 0xA9u, 0x6Eu);
        }
    } else if (view->hud.has_reply && (!view->hud.has_somatic || view->hud.reply_turn > view->hud.somatic_turn)) {
        fill_rect(s, 36, 130, 338, 180, 0x10u, 0x14u, 0x1Au);
        draw_text(s, 54, 152, view->hud.reply_text, 3, 0xE8u, 0xEEu, 0xF5u);
        if (view->hud.has_somatic) {
            draw_text(s, 54, 336, view->hud.somatic_label, 2, er, eg, eb);
        }
    } else if (view->hud.has_somatic) {
        fill_rect(s, 36, 130, 338, 130, (uint8_t)(er / 5u), (uint8_t)(eg / 5u), (uint8_t)(eb / 5u));
        draw_text(s, 54, 168, view->hud.somatic_label, 4, 0xFFu, 0xFFu, 0xFFu);
    } else {
        draw_text(s, 54, 210, "ALTEREGO WATCH", 3, 0x7Au, 0x86u, 0x9Au);
        if (view->timer_remaining_sec > 0u) {
            char tbuf[20];
            snprintf(tbuf, sizeof(tbuf), "T-%lus", (unsigned long)view->timer_remaining_sec);
            draw_text(s, 54, 260, tbuf, 4, 0xD6u, 0xA1u, 0x1Eu);
        }
    }

    /* Bottom touch action pills (only shown when interactive telemetry is present) */
    if (view->pairing_active) {
        draw_pill(s, 44, 356, 154, 56, "OK", 0x1Cu, 0x4Du, 0x32u, 0xFFu, 0xFFu, 0xFFu);
        draw_pill(s, 212, 356, 154, 56, "NO", 0x52u, 0x1Cu, 0x1Cu, 0xFFu, 0xFFu, 0xFFu);
    } else if (view->hud.screen_state == CP_HUD_LISTENING || view->hud.screen_state == CP_HUD_THINKING) {
        draw_pill(s, 44, 356, 322, 56, "STOP", 0x52u, 0x1Cu, 0x1Cu, 0xFFu, 0xFFu, 0xFFu);
    } else if (view->hud.has_somatic) {
        draw_pill(s, 44, 356, 154, 56, "DRAFT", 0x1Cu, 0x4Du, 0x32u, 0xFFu, 0xFFu, 0xFFu);
        draw_pill(s, 212, 356, 154, 56, "PASS", 0x26u, 0x2Cu, 0x36u, 0xE8u, 0xEEu, 0xF5u);
    } else {
        draw_pill(s, 44, 356, 154, 56, "BID", 0x18u, 0x24u, 0x32u, 0xE8u, 0xEEu, 0xF5u);
        draw_pill(s, 212, 356, 154, 56, "COMP", 0x18u, 0x24u, 0x32u, 0xE8u, 0xEEu, 0xF5u);
    }

    /* Haptic pulse capsules (1..3 active pills along bottom) */
    uint8_t pulses = view->hud.haptic_pulses > 3u ? 3u : view->hud.haptic_pulses;
    for (int i = 0; i < 3; i++) {
        int px = 115 + i * 64;
        if (i < (int)pulses) {
            fill_rect(s, px, 424, 48, 18, er, eg, eb);
        } else {
            fill_rect(s, px, 424, 48, 18, 0x1Cu, 0x22u, 0x2Au);
        }
    }
}

void somatic_hud_view_from_runtime(const cp_watch_runtime_t *rt,
                                   bool ble_ready,
                                   bool bonded,
                                   uint8_t battery_pct,
                                   bool charging,
                                   int64_t now_ms,
                                   somatic_hud_view_t *out)
{
    if (rt == NULL || out == NULL) return;
    memset(out, 0, sizeof(*out));
    out->hud = rt->downlink.hud;
    out->ble_ready = ble_ready;
    out->bonded = bonded;
    out->battery_pct = battery_pct;
    out->charging = charging;
    out->pairing_active = rt->pairing_active;
    out->pairing_passkey = rt->pairing_passkey;
    out->timer_expired = rt->timer_expired_alert;
    if (rt->timer_running && rt->timer_end_ms > now_ms) {
        out->timer_remaining_sec = (uint32_t)((rt->timer_end_ms - now_ms + 999LL) / 1000LL);
    }
    out->show_comp_card = rt->show_comp_card;
    if (rt->show_comp_card && rt->comp_cache.count > 0u) {
        size_t idx = rt->selected_comp_idx < rt->comp_cache.count ? rt->selected_comp_idx : 0u;
        const cp_comp_item_t *item = &rt->comp_cache.items[idx];
        strncpy(out->comp_title, item->title, sizeof(out->comp_title) - 1u);
        int64_t c = item->buy_max_cents;
        bool neg = c < 0;
        uint64_t ac = neg ? (uint64_t)(-(c + 1LL)) + 1u : (uint64_t)c;
        snprintf(out->comp_ceiling, sizeof(out->comp_ceiling),
                 "BUY <= %s$%llu.%02llu", neg ? "-" : "",
                 (unsigned long long)(ac / 100u), (unsigned long long)(ac % 100u));
    }
}

void somatic_hud_render_view_band_rgb565be(const somatic_hud_view_t *view,
                                           int y0,
                                           int band_h,
                                           uint8_t *rgb565be_out)
{
    if (view == NULL || rgb565be_out == NULL || band_h <= 0) return;
    if (y0 < 0) y0 = 0;
    int y1 = y0 + band_h;
    if (y1 > SOMATIC_HUD_HEIGHT) y1 = SOMATIC_HUD_HEIGHT;
    if (y1 <= y0) return;
    hud_surface_t s = {.buf = rgb565be_out, .y0 = y0, .y1 = y1, .is_rgb565be = true};
    render_view_surface(view, &s);
}

void somatic_hud_render_view_rgb888(const somatic_hud_view_t *view,
                                    uint8_t rgb_out[SOMATIC_HUD_FB_BYTES])
{
    if (view == NULL || rgb_out == NULL) return;
    hud_surface_t s = {.buf = rgb_out, .y0 = 0, .y1 = SOMATIC_HUD_HEIGHT, .is_rgb565be = false};
    render_view_surface(view, &s);
}

void somatic_hud_render(const cp_hud_state_t *hud, uint8_t rgb_out[SOMATIC_HUD_FB_BYTES])
{
    if (hud == NULL || rgb_out == NULL) return;
    somatic_hud_view_t view;
    memset(&view, 0, sizeof(view));
    view.hud = *hud;
    view.battery_pct = 0xFFu;
    somatic_hud_render_view_rgb888(&view, rgb_out);
}

somatic_touch_action_t somatic_hud_hit_test(const somatic_hud_view_t *view, int x, int y)
{
    if (view == NULL) return SOMATIC_TOUCH_NONE;
    if (!inside_rounded_screen(x, y, SOMATIC_HUD_CORNER_RADIUS)) return SOMATIC_TOUCH_NONE;
    if (y < 356 || y > 412) return SOMATIC_TOUCH_NONE;

    if (view->pairing_active) {
        if (x >= 44 && x <= 198) return SOMATIC_TOUCH_PAIR_CONFIRM;
        if (x >= 212 && x <= 366) return SOMATIC_TOUCH_PAIR_REJECT;
        return SOMATIC_TOUCH_NONE;
    }
    if (view->hud.screen_state == CP_HUD_LISTENING || view->hud.screen_state == CP_HUD_THINKING) {
        if (x >= 44 && x <= 366) return SOMATIC_TOUCH_BARGE_IN;
        return SOMATIC_TOUCH_NONE;
    }
    if (view->hud.has_somatic) {
        if (x >= 44 && x <= 198) return SOMATIC_TOUCH_LOT_CONFIRM;
        if (x >= 212 && x <= 366) return SOMATIC_TOUCH_LOT_PASS;
        return SOMATIC_TOUCH_NONE;
    }
    if (x >= 44 && x <= 198) return SOMATIC_TOUCH_BID_CURRENT;
    if (x >= 212 && x <= 366) return SOMATIC_TOUCH_COMP_NEXT;
    return SOMATIC_TOUCH_NONE;
}
