/*
 * 410x502 Waveshare CO5300 Somatic HUD pure-C11 framebuffer renderer & BMP writer.
 * Renders true-black AMOLED background, rounded watch corner mask, somatic
 * edge-glow border parsed from #RRGGBB, haptic pulse capsules (1..3), screen
 * state badge, and scaled 5x7 ASCII glyphs for somatic labels and replies.
 *
 * SPDX-License-Identifier: Apache-2.0
 */
#include "somatic_hud_fb.h"

#include <ctype.h>
#include <stdio.h>
#include <string.h>

static uint8_t hex_digit(char ch)
{
    if (ch >= '0' && ch <= '9') return (uint8_t)(ch - '0');
    if (ch >= 'a' && ch <= 'f') return (uint8_t)(ch - 'a' + 10);
    if (ch >= 'A' && ch <= 'F') return (uint8_t)(ch - 'A' + 10);
    return 0u;
}

static void parse_rgb(const char *hex, uint8_t *r, uint8_t *g, uint8_t *b)
{
    if (hex == NULL || strlen(hex) != 7 || hex[0] != '#') {
        *r = 0x22u;
        *g = 0x26u;
        *b = 0x2Eu;
        return;
    }
    *r = (uint8_t)((hex_digit(hex[1]) << 4) | hex_digit(hex[2]));
    *g = (uint8_t)((hex_digit(hex[3]) << 4) | hex_digit(hex[4]));
    *b = (uint8_t)((hex_digit(hex[5]) << 4) | hex_digit(hex[6]));
}

static void put_px(uint8_t *fb, int x, int y, uint8_t r, uint8_t g, uint8_t b)
{
    if (x < 0 || x >= SOMATIC_HUD_WIDTH || y < 0 || y >= SOMATIC_HUD_HEIGHT) return;
    size_t idx = (size_t)((y * SOMATIC_HUD_WIDTH + x) * 3);
    fb[idx] = r;
    fb[idx + 1] = g;
    fb[idx + 2] = b;
}

static void fill_rect(uint8_t *fb, int x0, int y0, int w, int h, uint8_t r, uint8_t g, uint8_t b)
{
    for (int y = y0; y < y0 + h; y++) {
        for (int x = x0; x < x0 + w; x++) {
            put_px(fb, x, y, r, g, b);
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
    default: return 0x0000;
    }
}

static void draw_text(uint8_t *fb, int x, int y, const char *s, int scale,
                      uint8_t r, uint8_t g, uint8_t b)
{
    int cx = x;
    int cy = y;
    for (size_t i = 0; s[i] != '\0'; i++) {
        if (s[i] == '\n' || cx + 4 * scale >= SOMATIC_HUD_WIDTH - 24) {
            cx = x;
            cy += 7 * scale;
            if (cy + 5 * scale >= SOMATIC_HUD_HEIGHT - 28) break;
            if (s[i] == '\n') continue;
        }
        uint16_t bits = glyph_3x5(s[i]);
        for (int row = 0; row < 5; row++) {
            for (int col = 0; col < 3; col++) {
                int bit = row * 3 + col;
                if ((((unsigned int)bits) >> bit) & 1u) {
                    fill_rect(fb, cx + col * scale, cy + row * scale, scale, scale, r, g, b);
                }
            }
        }
        cx += 4 * scale;
    }
}

void somatic_hud_render(const cp_hud_state_t *hud, uint8_t rgb_out[SOMATIC_HUD_FB_BYTES])
{
    memset(rgb_out, 0, SOMATIC_HUD_FB_BYTES);

    uint8_t er = 0x24u, eg = 0x29u, eb = 0x33u;
    if (hud->has_somatic) {
        parse_rgb(hud->somatic_edge, &er, &eg, &eb);
    } else {
        switch (hud->screen_state) {
        case CP_HUD_IDLE: er = 0x24u; eg = 0x29u; eb = 0x33u; break;
        case CP_HUD_LISTENING: er = 0x42u; eg = 0x99u; eb = 0xDCu; break;
        case CP_HUD_THINKING: er = 0xB5u; eg = 0x76u; eb = 0xC3u; break;
        case CP_HUD_READY: er = 0x43u; eg = 0xA9u; eb = 0x6Eu; break;
        }
    }

    /* Draw AMOLED edge-glow border inside rounded 410x502 CO5300 bezel mask. */
    for (int y = 0; y < SOMATIC_HUD_HEIGHT; y++) {
        for (int x = 0; x < SOMATIC_HUD_WIDTH; x++) {
            if (!inside_rounded_screen(x, y, 52)) continue;
            bool outer = (x < 18 || x >= SOMATIC_HUD_WIDTH - 18 || y < 18 || y >= SOMATIC_HUD_HEIGHT - 18);
            if (outer) {
                put_px(rgb_out, x, y, er, eg, eb);
            } else {
                put_px(rgb_out, x, y, 0x05u, 0x06u, 0x08u);
            }
        }
    }

    const char *state_label = "IDLE";
    switch (hud->screen_state) {
    case CP_HUD_IDLE: state_label = "IDLE"; break;
    case CP_HUD_LISTENING: state_label = "LISTENING"; break;
    case CP_HUD_THINKING: state_label = "THINKING"; break;
    case CP_HUD_READY: state_label = "READY"; break;
    }
    fill_rect(rgb_out, 36, 48, 338, 42, 0x10u, 0x14u, 0x1Au);
    draw_text(rgb_out, 52, 60, state_label, 3, er, eg, eb);

    /* Main somatic verdict or reply body (prefer newer turn when both exist) */
    if (hud->has_reply && (!hud->has_somatic || hud->reply_turn > hud->somatic_turn)) {
        fill_rect(rgb_out, 36, 130, 338, 180, 0x10u, 0x14u, 0x1Au);
        draw_text(rgb_out, 54, 152, hud->reply_text, 3, 0xE8u, 0xEEu, 0xF5u);
        if (hud->has_somatic) {
            draw_text(rgb_out, 54, 340, hud->somatic_label, 2, er, eg, eb);
        }
    } else if (hud->has_somatic) {
        fill_rect(rgb_out, 36, 130, 338, 130, (uint8_t)(er / 5u), (uint8_t)(eg / 5u), (uint8_t)(eb / 5u));
        draw_text(rgb_out, 54, 168, hud->somatic_label, 4, 0xFFu, 0xFFu, 0xFFu);
    } else {
        draw_text(rgb_out, 54, 210, "ALTEREGO WATCH", 3, 0x7Au, 0x86u, 0x9Au);
    }

    /* Haptic pulse capsules (1..3 active pills along bottom) */
    uint8_t pulses = hud->haptic_pulses > 3u ? 3u : hud->haptic_pulses;
    for (int i = 0; i < 3; i++) {
        int px = 115 + i * 64;
        if (i < (int)pulses) {
            fill_rect(rgb_out, px, 424, 48, 18, er, eg, eb);
        } else {
            fill_rect(rgb_out, px, 424, 48, 18, 0x1Cu, 0x22u, 0x2Au);
        }
    }
}

int somatic_hud_write_bmp(const char *path, const uint8_t rgb[SOMATIC_HUD_FB_BYTES])
{
    FILE *f = fopen(path, "wb");
    if (f == NULL) return -1;

    uint32_t row_bytes = (uint32_t)(SOMATIC_HUD_WIDTH * 3);
    uint32_t pad_bytes = (4u - (row_bytes % 4u)) % 4u;
    uint32_t stride = row_bytes + pad_bytes;
    uint32_t img_size = stride * (uint32_t)SOMATIC_HUD_HEIGHT;
    uint32_t file_size = 54u + img_size;

    uint8_t hdr[54];
    memset(hdr, 0, sizeof(hdr));
    hdr[0] = 'B';
    hdr[1] = 'M';
    hdr[2] = (uint8_t)(file_size & 0xFFu);
    hdr[3] = (uint8_t)((file_size >> 8) & 0xFFu);
    hdr[4] = (uint8_t)((file_size >> 16) & 0xFFu);
    hdr[5] = (uint8_t)((file_size >> 24) & 0xFFu);
    hdr[10] = 54u;
    hdr[14] = 40u;
    hdr[18] = (uint8_t)((uint32_t)SOMATIC_HUD_WIDTH & 0xFFu);
    hdr[19] = (uint8_t)(((uint32_t)SOMATIC_HUD_WIDTH >> 8) & 0xFFu);
    hdr[22] = (uint8_t)((uint32_t)SOMATIC_HUD_HEIGHT & 0xFFu);
    hdr[23] = (uint8_t)(((uint32_t)SOMATIC_HUD_HEIGHT >> 8) & 0xFFu);
    hdr[26] = 1u;
    hdr[28] = 24u;
    hdr[34] = (uint8_t)(img_size & 0xFFu);
    hdr[35] = (uint8_t)((img_size >> 8) & 0xFFu);
    hdr[36] = (uint8_t)((img_size >> 16) & 0xFFu);
    hdr[37] = (uint8_t)((img_size >> 24) & 0xFFu);

    if (fwrite(hdr, 1, sizeof(hdr), f) != sizeof(hdr)) {
        fclose(f);
        return -1;
    }

    uint8_t row[SOMATIC_HUD_WIDTH * 3 + 4];
    memset(row, 0, sizeof(row));
    for (int y = SOMATIC_HUD_HEIGHT - 1; y >= 0; y--) {
        for (int x = 0; x < SOMATIC_HUD_WIDTH; x++) {
            size_t src = (size_t)((y * SOMATIC_HUD_WIDTH + x) * 3);
            row[x * 3] = rgb[src + 2];     /* B */
            row[x * 3 + 1] = rgb[src + 1]; /* G */
            row[x * 3 + 2] = rgb[src];     /* R */
        }
        if (fwrite(row, 1, stride, f) != stride) {
            fclose(f);
            return -1;
        }
    }
    return fclose(f) == 0 ? 0 : -1;
}
