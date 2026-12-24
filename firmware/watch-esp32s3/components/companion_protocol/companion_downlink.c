/*
 * Companion Protocol v1 — portable phone-to-watch downlink, somatic HUD state
 * machine, and Tier-0 watch offline reflex classifier.
 *
 * Pure C11: strict UTF-8 & JSON validation, zero dynamic allocation, zero
 * copyleft dependencies.
 *
 * SPDX-License-Identifier: Apache-2.0
 */
#include "companion_downlink.h"

#include <ctype.h>
#include <limits.h>
#include <stdlib.h>
#include <string.h>

/* ---- Strict UTF-8 validation & codepoint counting ---- */
static bool validate_utf8(const uint8_t *s, size_t len, size_t *out_codepoints)
{
    size_t i = 0;
    size_t cp = 0;
    while (i < len) {
        uint8_t b0 = s[i];
        if (b0 < 0x80u) {
            i += 1;
        } else if ((b0 & 0xE0u) == 0xC0u) {
            if (i + 1 >= len || (s[i + 1] & 0xC0u) != 0x80u) return false;
            uint32_t v = ((uint32_t)(b0 & 0x1Fu) << 6) | (uint32_t)(s[i + 1] & 0x3Fu);
            if (v < 0x80u) return false;
            i += 2;
        } else if ((b0 & 0xF0u) == 0xE0u) {
            if (i + 2 >= len || (s[i + 1] & 0xC0u) != 0x80u || (s[i + 2] & 0xC0u) != 0x80u) return false;
            uint32_t v = ((uint32_t)(b0 & 0x0Fu) << 12) | ((uint32_t)(s[i + 1] & 0x3Fu) << 6) | (uint32_t)(s[i + 2] & 0x3Fu);
            if (v < 0x800u || (v >= 0xD800u && v <= 0xDFFFu)) return false;
            i += 3;
        } else if ((b0 & 0xF8u) == 0xF0u) {
            if (i + 3 >= len || (s[i + 1] & 0xC0u) != 0x80u || (s[i + 2] & 0xC0u) != 0x80u || (s[i + 3] & 0xC0u) != 0x80u) return false;
            uint32_t v = ((uint32_t)(b0 & 0x07u) << 18) | ((uint32_t)(s[i + 1] & 0x3Fu) << 12) | ((uint32_t)(s[i + 2] & 0x3Fu) << 6) | (uint32_t)(s[i + 3] & 0x3Fu);
            if (v < 0x10000u || v > 0x10FFFFu) return false;
            i += 4;
        } else {
            return false;
        }
        cp++;
    }
    if (out_codepoints != NULL) {
        *out_codepoints = cp;
    }
    return true;
}

/* ---- Tiny strict JSON parser tailored to Companion Downlink v1 ---- */
typedef struct {
    const char *src;
    size_t len;
    size_t pos;
} json_cursor_t;

static void skip_ws(json_cursor_t *c)
{
    while (c->pos < c->len) {
        char ch = c->src[c->pos];
        if (ch == ' ' || ch == '\t' || ch == '\n' || ch == '\r') {
            c->pos++;
        } else {
            break;
        }
    }
}

static bool hex_val(char ch, uint32_t *out)
{
    if (ch >= '0' && ch <= '9') {
        *out = (uint32_t)(ch - '0');
        return true;
    }
    if (ch >= 'a' && ch <= 'f') {
        *out = (uint32_t)(ch - 'a' + 10);
        return true;
    }
    if (ch >= 'A' && ch <= 'F') {
        *out = (uint32_t)(ch - 'A' + 10);
        return true;
    }
    return false;
}

static bool parse_hex4(json_cursor_t *c, uint32_t *out)
{
    if (c->pos + 4 > c->len) return false;
    uint32_t val = 0;
    for (int i = 0; i < 4; i++) {
        uint32_t d = 0;
        if (!hex_val(c->src[c->pos + (size_t)i], &d)) return false;
        val = (val << 4) | d;
    }
    c->pos += 4;
    *out = val;
    return true;
}

static bool append_utf8(char *dst, size_t cap, size_t *len, uint32_t cp)
{
    if (cp <= 0x7Fu) {
        if (*len + 1 >= cap) return false;
        dst[(*len)++] = (char)cp;
    } else if (cp <= 0x7FFu) {
        if (*len + 2 >= cap) return false;
        dst[(*len)++] = (char)(0xC0u | (cp >> 6));
        dst[(*len)++] = (char)(0x80u | (cp & 0x3Fu));
    } else if (cp <= 0xFFFFu) {
        if (*len + 3 >= cap) return false;
        dst[(*len)++] = (char)(0xE0u | (cp >> 12));
        dst[(*len)++] = (char)(0x80u | ((cp >> 6) & 0x3Fu));
        dst[(*len)++] = (char)(0x80u | (cp & 0x3Fu));
    } else if (cp <= 0x10FFFFu) {
        if (*len + 4 >= cap) return false;
        dst[(*len)++] = (char)(0xF0u | (cp >> 18));
        dst[(*len)++] = (char)(0x80u | ((cp >> 12) & 0x3Fu));
        dst[(*len)++] = (char)(0x80u | ((cp >> 6) & 0x3Fu));
        dst[(*len)++] = (char)(0x80u | (cp & 0x3Fu));
    } else {
        return false;
    }
    return true;
}

static cp_downlink_status_t parse_string(json_cursor_t *c, char *out, size_t cap)
{
    skip_ws(c);
    if (c->pos >= c->len || c->src[c->pos] != '"') return CP_DL_ERR_INVALID_TYPE;
    c->pos++;
    size_t n = 0;
    while (c->pos < c->len) {
        unsigned char ch = (unsigned char)c->src[c->pos++];
        if (ch == '"') {
            out[n] = '\0';
            return CP_DL_OK;
        }
        if (ch < 0x20u) return CP_DL_ERR_JSON;
        if (ch == '\\') {
            if (c->pos >= c->len) return CP_DL_ERR_JSON;
            char esc = c->src[c->pos++];
            switch (esc) {
            case '"': if (n + 1 >= cap) return CP_DL_ERR_OVERSIZE; out[n++] = '"'; break;
            case '\\': if (n + 1 >= cap) return CP_DL_ERR_OVERSIZE; out[n++] = '\\'; break;
            case '/': if (n + 1 >= cap) return CP_DL_ERR_OVERSIZE; out[n++] = '/'; break;
            case 'b': if (n + 1 >= cap) return CP_DL_ERR_OVERSIZE; out[n++] = '\b'; break;
            case 'f': if (n + 1 >= cap) return CP_DL_ERR_OVERSIZE; out[n++] = '\f'; break;
            case 'n': if (n + 1 >= cap) return CP_DL_ERR_OVERSIZE; out[n++] = '\n'; break;
            case 'r': if (n + 1 >= cap) return CP_DL_ERR_OVERSIZE; out[n++] = '\r'; break;
            case 't': if (n + 1 >= cap) return CP_DL_ERR_OVERSIZE; out[n++] = '\t'; break;
            case 'u': {
                uint32_t hi = 0;
                if (!parse_hex4(c, &hi)) return CP_DL_ERR_JSON;
                if (hi >= 0xD800u && hi <= 0xDBFFu) {
                    if (c->pos + 2 > c->len || c->src[c->pos] != '\\' || c->src[c->pos + 1] != 'u') {
                        return CP_DL_ERR_JSON;
                    }
                    c->pos += 2;
                    uint32_t lo = 0;
                    if (!parse_hex4(c, &lo) || lo < 0xDC00u || lo > 0xDFFFu) return CP_DL_ERR_JSON;
                    uint32_t cp = 0x10000u + (((hi - 0xD800u) << 10) | (lo - 0xDC00u));
                    if (!append_utf8(out, cap, &n, cp)) return CP_DL_ERR_OVERSIZE;
                } else if (hi >= 0xDC00u && hi <= 0xDFFFu) {
                    return CP_DL_ERR_JSON;
                } else {
                    if (!append_utf8(out, cap, &n, hi)) return CP_DL_ERR_OVERSIZE;
                }
                break;
            }
            default:
                return CP_DL_ERR_JSON;
            }
        } else {
            if (n + 1 >= cap) return CP_DL_ERR_OVERSIZE;
            out[n++] = (char)ch;
        }
    }
    return CP_DL_ERR_JSON;
}

static cp_downlink_status_t parse_nonneg_i64(json_cursor_t *c, int64_t *out)
{
    skip_ws(c);
    if (c->pos >= c->len) return CP_DL_ERR_JSON;
    if (c->src[c->pos] == '-') return CP_DL_ERR_INVALID_VALUE;
    if (c->src[c->pos] < '0' || c->src[c->pos] > '9') return CP_DL_ERR_INVALID_TYPE;
    size_t start = c->pos;
    int64_t val = 0;
    while (c->pos < c->len && c->src[c->pos] >= '0' && c->src[c->pos] <= '9') {
        int digit = c->src[c->pos] - '0';
        if (val > (INT64_MAX - digit) / 10) return CP_DL_ERR_INVALID_VALUE;
        val = val * 10 + digit;
        c->pos++;
    }
    if (c->pos - start > 1 && c->src[start] == '0') return CP_DL_ERR_JSON;
    if (c->pos < c->len && (c->src[c->pos] == '.' || c->src[c->pos] == 'e' || c->src[c->pos] == 'E')) {
        return CP_DL_ERR_INVALID_TYPE;
    }
    *out = val;
    return CP_DL_OK;
}

static cp_downlink_status_t parse_bool(json_cursor_t *c, bool *out)
{
    skip_ws(c);
    if (c->pos + 4 <= c->len && memcmp(c->src + c->pos, "true", 4) == 0) {
        c->pos += 4;
        *out = true;
        return CP_DL_OK;
    }
    if (c->pos + 5 <= c->len && memcmp(c->src + c->pos, "false", 5) == 0) {
        c->pos += 5;
        *out = false;
        return CP_DL_OK;
    }
    return CP_DL_ERR_INVALID_TYPE;
}

static bool is_valid_hex_color(const char *edge)
{
    if (edge == NULL || strlen(edge) != 7 || edge[0] != '#') return false;
    for (int i = 1; i < 7; i++) {
        uint32_t d = 0;
        if (!hex_val(edge[i], &d)) return false;
    }
    return true;
}

static bool parse_body_for_type(json_cursor_t *c, cp_downlink_msg_t *out, cp_downlink_status_t *err)
{
    skip_ws(c);
    if (c->pos >= c->len || c->src[c->pos] != '{') {
        *err = CP_DL_ERR_INVALID_TYPE;
        return false;
    }
    c->pos++;
    bool seen_state = false, seen_turn = false, seen_text = false, seen_final = false;
    bool seen_cue = false, seen_haptic = false, seen_edge = false, seen_label = false;

    skip_ws(c);
    if (c->pos < c->len && c->src[c->pos] == '}') {
        c->pos++;
    } else {
        for (;;) {
            char key[32];
            cp_downlink_status_t st = parse_string(c, key, sizeof(key));
            if (st != CP_DL_OK) { *err = st; return false; }
            skip_ws(c);
            if (c->pos >= c->len || c->src[c->pos] != ':') { *err = CP_DL_ERR_JSON; return false; }
            c->pos++;

            if (out->type == CP_DL_STATE && strcmp(key, "state") == 0) {
                if (seen_state) { *err = CP_DL_ERR_DUPLICATE_FIELD; return false; }
                seen_state = true;
                char val[24];
                st = parse_string(c, val, sizeof(val));
                if (st != CP_DL_OK) { *err = st; return false; }
                if (strcmp(val, "idle") == 0) out->state = CP_HUD_IDLE;
                else if (strcmp(val, "listening") == 0) out->state = CP_HUD_LISTENING;
                else if (strcmp(val, "thinking") == 0) out->state = CP_HUD_THINKING;
                else if (strcmp(val, "ready") == 0) out->state = CP_HUD_READY;
                else { *err = CP_DL_ERR_INVALID_VALUE; return false; }
            } else if ((out->type == CP_DL_REPLY || out->type == CP_DL_SUPERSEDE || out->type == CP_DL_SOMATIC) &&
                       strcmp(key, "turn") == 0) {
                if (seen_turn) { *err = CP_DL_ERR_DUPLICATE_FIELD; return false; }
                seen_turn = true;
                int64_t v = 0;
                st = parse_nonneg_i64(c, &v);
                if (st != CP_DL_OK) { *err = st; return false; }
                if (v > (int64_t)CP_UINT32_MAX) { *err = CP_DL_ERR_INVALID_VALUE; return false; }
                out->turn = (uint32_t)v;
            } else if (out->type == CP_DL_REPLY && strcmp(key, "text") == 0) {
                if (seen_text) { *err = CP_DL_ERR_DUPLICATE_FIELD; return false; }
                seen_text = true;
                st = parse_string(c, out->text, sizeof(out->text));
                if (st != CP_DL_OK) { *err = st; return false; }
                size_t cps = 0;
                if (!validate_utf8((const uint8_t *)out->text, strlen(out->text), &cps) ||
                    cps > CP_DL_MAX_REPLY_CODEPOINTS) {
                    *err = CP_DL_ERR_INVALID_VALUE;
                    return false;
                }
            } else if (out->type == CP_DL_REPLY && strcmp(key, "final") == 0) {
                if (seen_final) { *err = CP_DL_ERR_DUPLICATE_FIELD; return false; }
                seen_final = true;
                st = parse_bool(c, &out->is_final);
                if (st != CP_DL_OK) { *err = st; return false; }
            } else if (out->type == CP_DL_SOMATIC && strcmp(key, "cue") == 0) {
                if (seen_cue) { *err = CP_DL_ERR_DUPLICATE_FIELD; return false; }
                seen_cue = true;
                char val[24];
                st = parse_string(c, val, sizeof(val));
                if (st != CP_DL_OK) { *err = st; return false; }
                if (strcmp(val, "buy") == 0) out->cue = CP_SOMATIC_BUY;
                else if (strcmp(val, "negotiate") == 0) out->cue = CP_SOMATIC_NEGOTIATE;
                else if (strcmp(val, "pass") == 0) out->cue = CP_SOMATIC_PASS;
                else if (strcmp(val, "caution") == 0) out->cue = CP_SOMATIC_CAUTION;
                else { *err = CP_DL_ERR_INVALID_VALUE; return false; }
            } else if (out->type == CP_DL_SOMATIC && strcmp(key, "haptic") == 0) {
                if (seen_haptic) { *err = CP_DL_ERR_DUPLICATE_FIELD; return false; }
                seen_haptic = true;
                int64_t v = 0;
                st = parse_nonneg_i64(c, &v);
                if (st != CP_DL_OK) { *err = st; return false; }
                if (v < 1 || v > 3) { *err = CP_DL_ERR_INVALID_VALUE; return false; }
                out->haptic = (uint8_t)v;
            } else if (out->type == CP_DL_SOMATIC && strcmp(key, "edge") == 0) {
                if (seen_edge) { *err = CP_DL_ERR_DUPLICATE_FIELD; return false; }
                seen_edge = true;
                st = parse_string(c, out->edge, sizeof(out->edge));
                if (st != CP_DL_OK) { *err = st; return false; }
                if (!is_valid_hex_color(out->edge)) { *err = CP_DL_ERR_INVALID_VALUE; return false; }
            } else if (out->type == CP_DL_SOMATIC && strcmp(key, "label") == 0) {
                if (seen_label) { *err = CP_DL_ERR_DUPLICATE_FIELD; return false; }
                seen_label = true;
                st = parse_string(c, out->label, sizeof(out->label));
                if (st != CP_DL_OK) { *err = st; return false; }
                if (out->label[0] == '\0' || strlen(out->label) > CP_DL_MAX_LABEL_LEN) {
                    *err = CP_DL_ERR_INVALID_VALUE;
                    return false;
                }
            } else {
                *err = CP_DL_ERR_UNKNOWN_FIELD;
                return false;
            }

            skip_ws(c);
            if (c->pos >= c->len) { *err = CP_DL_ERR_JSON; return false; }
            if (c->src[c->pos] == '}') {
                c->pos++;
                break;
            }
            if (c->src[c->pos] != ',') { *err = CP_DL_ERR_JSON; return false; }
            c->pos++;
        }
    }

    switch (out->type) {
    case CP_DL_STATE:
        if (!seen_state) { *err = CP_DL_ERR_JSON; return false; }
        break;
    case CP_DL_REPLY:
        if (!seen_turn || !seen_text || !seen_final) { *err = CP_DL_ERR_JSON; return false; }
        break;
    case CP_DL_SUPERSEDE:
        if (!seen_turn) { *err = CP_DL_ERR_JSON; return false; }
        break;
    case CP_DL_SOMATIC:
        if (!seen_turn || !seen_cue || !seen_haptic || !seen_edge || !seen_label) {
            *err = CP_DL_ERR_JSON;
            return false;
        }
        break;
    }
    return true;
}

cp_downlink_status_t cp_downlink_decode(const uint8_t *payload, size_t len, cp_downlink_msg_t *out)
{
    if (payload == NULL || out == NULL) return CP_DL_ERR_JSON;
    if (len == 0 || len > CP_MAX_ENVELOPE_BYTES) return CP_DL_ERR_OVERSIZE;
    if (!validate_utf8(payload, len, NULL)) return CP_DL_ERR_INVALID_UTF8;

    memset(out, 0, sizeof(*out));
    json_cursor_t c = {.src = (const char *)payload, .len = len, .pos = 0};
    skip_ws(&c);
    if (c.pos >= c.len || c.src[c.pos] != '{') return CP_DL_ERR_JSON;
    c.pos++;

    bool seen_v = false, seen_dev = false, seen_ep = false, seen_seq = false;
    bool seen_ts = false, seen_ttl = false, seen_type = false, seen_body = false;
    size_t body_start = 0;

    for (;;) {
        char key[32];
        cp_downlink_status_t st = parse_string(&c, key, sizeof(key));
        if (st != CP_DL_OK) return st;
        skip_ws(&c);
        if (c.pos >= c.len || c.src[c.pos] != ':') return CP_DL_ERR_JSON;
        c.pos++;

        if (strcmp(key, "v") == 0) {
            if (seen_v) return CP_DL_ERR_DUPLICATE_FIELD;
            seen_v = true;
            int64_t v = 0;
            st = parse_nonneg_i64(&c, &v);
            if (st != CP_DL_OK) return st;
            if (v != (int64_t)CP_SCHEMA_VERSION) return CP_DL_ERR_INVALID_VALUE;
        } else if (strcmp(key, "dev") == 0) {
            if (seen_dev) return CP_DL_ERR_DUPLICATE_FIELD;
            seen_dev = true;
            st = parse_string(&c, out->device_id, sizeof(out->device_id));
            if (st != CP_DL_OK) return st;
            if (!cp_is_valid_device_id(out->device_id)) return CP_DL_ERR_INVALID_VALUE;
        } else if (strcmp(key, "ep") == 0) {
            if (seen_ep) return CP_DL_ERR_DUPLICATE_FIELD;
            seen_ep = true;
            int64_t v = 0;
            st = parse_nonneg_i64(&c, &v);
            if (st != CP_DL_OK) return st;
            if (v > (int64_t)CP_UINT32_MAX) return CP_DL_ERR_INVALID_VALUE;
            out->epoch = (uint32_t)v;
        } else if (strcmp(key, "seq") == 0) {
            if (seen_seq) return CP_DL_ERR_DUPLICATE_FIELD;
            seen_seq = true;
            int64_t v = 0;
            st = parse_nonneg_i64(&c, &v);
            if (st != CP_DL_OK) return st;
            if (v > (int64_t)CP_UINT32_MAX) return CP_DL_ERR_INVALID_VALUE;
            out->seq = (uint32_t)v;
        } else if (strcmp(key, "ts") == 0) {
            if (seen_ts) return CP_DL_ERR_DUPLICATE_FIELD;
            seen_ts = true;
            st = parse_nonneg_i64(&c, &out->timestamp_ms);
            if (st != CP_DL_OK) return st;
        } else if (strcmp(key, "ttl_ms") == 0) {
            if (seen_ttl) return CP_DL_ERR_DUPLICATE_FIELD;
            seen_ttl = true;
            int64_t v = 0;
            st = parse_nonneg_i64(&c, &v);
            if (st != CP_DL_OK) return st;
            if (v < 1 || v > (int64_t)CP_MAX_TTL_MS) return CP_DL_ERR_INVALID_VALUE;
            out->ttl_ms = (uint32_t)v;
        } else if (strcmp(key, "type") == 0) {
            if (seen_type) return CP_DL_ERR_DUPLICATE_FIELD;
            seen_type = true;
            char tbuf[24];
            st = parse_string(&c, tbuf, sizeof(tbuf));
            if (st != CP_DL_OK) return st;
            if (strcmp(tbuf, "state") == 0) out->type = CP_DL_STATE;
            else if (strcmp(tbuf, "reply") == 0) out->type = CP_DL_REPLY;
            else if (strcmp(tbuf, "supersede") == 0) out->type = CP_DL_SUPERSEDE;
            else if (strcmp(tbuf, "somatic") == 0) out->type = CP_DL_SOMATIC;
            else return CP_DL_ERR_INVALID_VALUE;
        } else if (strcmp(key, "body") == 0) {
            if (seen_body) return CP_DL_ERR_DUPLICATE_FIELD;
            seen_body = true;
            skip_ws(&c);
            if (c.pos >= c.len || c.src[c.pos] != '{') return CP_DL_ERR_INVALID_TYPE;
            body_start = c.pos;
            /* Skip body object so type can arrive before or after body. */
            int depth = 0;
            bool in_str = false;
            bool esc = false;
            while (c.pos < c.len) {
                char ch = c.src[c.pos++];
                if (in_str) {
                    if (esc) esc = false;
                    else if (ch == '\\') esc = true;
                    else if (ch == '"') in_str = false;
                } else {
                    if (ch == '"') in_str = true;
                    else if (ch == '{') depth++;
                    else if (ch == '}') {
                        depth--;
                        if (depth == 0) break;
                    }
                }
            }
            if (depth != 0) return CP_DL_ERR_JSON;
        } else {
            return CP_DL_ERR_UNKNOWN_FIELD;
        }

        skip_ws(&c);
        if (c.pos >= c.len) return CP_DL_ERR_JSON;
        if (c.src[c.pos] == '}') {
            c.pos++;
            break;
        }
        if (c.src[c.pos] != ',') return CP_DL_ERR_JSON;
        c.pos++;
    }

    skip_ws(&c);
    if (c.pos != c.len) return CP_DL_ERR_JSON;
    if (!seen_v || !seen_dev || !seen_ep || !seen_seq || !seen_ts || !seen_ttl || !seen_type || !seen_body) {
        return CP_DL_ERR_JSON;
    }

    json_cursor_t bc = {.src = (const char *)payload, .len = len, .pos = body_start};
    cp_downlink_status_t berr = CP_DL_OK;
    if (!parse_body_for_type(&bc, out, &berr)) return berr;
    return CP_DL_OK;
}

/* ---- Somatic HUD state machine ---- */
void cp_hud_init(cp_hud_state_t *hud)
{
    if (hud == NULL) return;
    memset(hud, 0, sizeof(*hud));
    hud->screen_state = CP_HUD_IDLE;
}

void cp_hud_reset(cp_hud_state_t *hud)
{
    cp_hud_init(hud);
}

void cp_hud_apply(cp_hud_state_t *hud, const cp_downlink_msg_t *msg)
{
    if (hud == NULL || msg == NULL) return;
    switch (msg->type) {
    case CP_DL_STATE:
        hud->screen_state = msg->state;
        break;
    case CP_DL_SUPERSEDE:
        hud->has_superseded = true;
        if (msg->turn > hud->superseded_turn) hud->superseded_turn = msg->turn;
        if (hud->has_reply && hud->reply_turn == msg->turn) {
            hud->has_reply = false;
            hud->reply_text[0] = '\0';
            hud->reply_final = false;
        }
        if (hud->has_somatic && hud->somatic_turn == msg->turn) {
            hud->has_somatic = false;
            hud->somatic_edge[0] = '\0';
            hud->somatic_label[0] = '\0';
            hud->haptic_pulses = 0;
        }
        break;
    case CP_DL_REPLY:
        if (hud->has_superseded && msg->turn == hud->superseded_turn) {
            return; /* ignore stale superseded turn */
        }
        hud->has_reply = true;
        hud->reply_turn = msg->turn;
        memcpy(hud->reply_text, msg->text, sizeof(hud->reply_text));
        hud->reply_final = msg->is_final;
        if (msg->is_final) {
            hud->haptic_pulses = 1u;
            hud->screen_state = CP_HUD_READY;
        }
        break;
    case CP_DL_SOMATIC:
        if (hud->has_superseded && msg->turn == hud->superseded_turn) {
            return; /* ignore stale superseded turn */
        }
        hud->has_somatic = true;
        hud->somatic_turn = msg->turn;
        hud->somatic_cue = msg->cue;
        memcpy(hud->somatic_edge, msg->edge, sizeof(hud->somatic_edge));
        memcpy(hud->somatic_label, msg->label, sizeof(hud->somatic_label));
        hud->haptic_pulses = msg->haptic;
        hud->screen_state = CP_HUD_READY;
        break;
    }
}

/* ---- Downlink session (security + reassembly + monotonic epoch/seq + TTL) ---- */
static void asm_reset(cp_dl_assembler_t *a)
{
    memset(a, 0, sizeof(*a));
}

void cp_downlink_init(cp_downlink_session_t *s, const char *expected_device_id)
{
    if (s == NULL) return;
    memset(s, 0, sizeof(*s));
    if (expected_device_id != NULL) {
        size_t n = strlen(expected_device_id);
        if (n > CP_MAX_DEVICE_ID_LEN) n = CP_MAX_DEVICE_ID_LEN;
        memcpy(s->expected_device_id, expected_device_id, n);
        s->expected_device_id[n] = '\0';
    }
    cp_hud_init(&s->hud);
}

void cp_downlink_reset(cp_downlink_session_t *s)
{
    if (s == NULL) return;
    s->has_epoch = false;
    s->current_epoch = 0;
    s->last_seq = 0;
    asm_reset(&s->asm_buf);
    cp_hud_reset(&s->hud);
}

cp_downlink_status_t cp_downlink_on_chunk(cp_downlink_session_t *s,
                                          const uint8_t *packet,
                                          size_t packet_len,
                                          bool link_secure,
                                          int64_t now_mono_ms,
                                          int64_t now_wall_ms,
                                          cp_downlink_msg_t *out_msg)
{
    if (s == NULL || packet == NULL || out_msg == NULL) return CP_DL_ERR_FRAME;
    if (!link_secure) {
        asm_reset(&s->asm_buf);
        return CP_DL_ERR_SECURITY;
    }
    if (packet_len <= CP_FRAME_HEADER_BYTES || packet_len > CP_MAX_PACKET_BYTES) {
        asm_reset(&s->asm_buf);
        return CP_DL_ERR_FRAME;
    }
    if (packet[0] != CP_FRAME_MAGIC_V1) {
        asm_reset(&s->asm_buf);
        return CP_DL_ERR_FRAME;
    }
    uint8_t frame_id = packet[1];
    uint8_t idx = packet[2];
    uint8_t total = packet[3];
    size_t data_len = packet_len - CP_FRAME_HEADER_BYTES;
    if (total < 1 || total > CP_MAX_CHUNKS || idx >= total) {
        asm_reset(&s->asm_buf);
        return CP_DL_ERR_FRAME;
    }

    int64_t frame_started_ms = now_mono_ms;
    const uint8_t *complete_payload = NULL;
    size_t complete_len = 0;

    if (s->asm_buf.active && (now_mono_ms < s->asm_buf.started_at_ms ||
                              now_mono_ms - s->asm_buf.started_at_ms > CP_DL_FRAME_TIMEOUT_MS)) {
        asm_reset(&s->asm_buf);
    }

    if (total == 1) {
        if (idx != 0) return CP_DL_ERR_FRAME;
        asm_reset(&s->asm_buf);
        complete_payload = packet + CP_FRAME_HEADER_BYTES;
        complete_len = data_len;
    } else if (idx == 0) {
        asm_reset(&s->asm_buf);
        memcpy(s->asm_buf.buffer, packet + CP_FRAME_HEADER_BYTES, data_len);
        s->asm_buf.active = true;
        s->asm_buf.frame_id = frame_id;
        s->asm_buf.total_chunks = total;
        s->asm_buf.next_index = 1;
        s->asm_buf.started_at_ms = now_mono_ms;
        s->asm_buf.buffered_len = data_len;
        return CP_DL_INCOMPLETE;
    } else {
        if (!s->asm_buf.active || s->asm_buf.frame_id != frame_id ||
            s->asm_buf.total_chunks != total || s->asm_buf.next_index != idx) {
            asm_reset(&s->asm_buf);
            return CP_DL_ERR_FRAME;
        }
        if (s->asm_buf.buffered_len + data_len > CP_MAX_ENVELOPE_BYTES) {
            asm_reset(&s->asm_buf);
            return CP_DL_ERR_OVERSIZE;
        }
        memcpy(s->asm_buf.buffer + s->asm_buf.buffered_len, packet + CP_FRAME_HEADER_BYTES, data_len);
        s->asm_buf.buffered_len += data_len;
        s->asm_buf.next_index++;
        frame_started_ms = s->asm_buf.started_at_ms;
        if (s->asm_buf.next_index < s->asm_buf.total_chunks) {
            return CP_DL_INCOMPLETE;
        }
        complete_payload = s->asm_buf.buffer;
        complete_len = s->asm_buf.buffered_len;
        s->asm_buf.active = false;
    }

    cp_downlink_status_t st = cp_downlink_decode(complete_payload, complete_len, out_msg);
    if (st != CP_DL_OK) return st;

    if (s->expected_device_id[0] != '\0' && strcmp(out_msg->device_id, s->expected_device_id) != 0) {
        return CP_DL_ERR_DEVICE_MISMATCH;
    }
    if (now_wall_ms > 0 && out_msg->timestamp_ms - now_wall_ms > CP_DL_MAX_FUTURE_SKEW_MS) {
        return CP_DL_ERR_FUTURE_SKEW;
    }
    if (now_mono_ms < frame_started_ms || now_mono_ms - frame_started_ms > (int64_t)out_msg->ttl_ms) {
        return CP_DL_ERR_EXPIRED_TTL;
    }
    if (s->has_epoch && out_msg->epoch < s->current_epoch) {
        return CP_DL_ERR_OLD_EPOCH;
    }
    if (s->has_epoch && out_msg->epoch == s->current_epoch) {
        if (out_msg->seq == s->last_seq) return CP_DL_ERR_DUPLICATE;
        if (out_msg->seq < s->last_seq) return CP_DL_ERR_OUT_OF_ORDER;
    }
    s->has_epoch = true;
    s->current_epoch = out_msg->epoch;
    s->last_seq = out_msg->seq;
    cp_hud_apply(&s->hud, out_msg);
    return CP_DL_OK;
}

/* ---- Tier-0 Watch Offline Reflex Classifier ---- */
cp_reflex_kind_t cp_reflex_classify(const char *command, cp_reflex_result_t *out)
{
    if (out != NULL) memset(out, 0, sizeof(*out));
    if (command == NULL) return CP_REFLEX_UNKNOWN;

    while (*command != '\0' && isspace((unsigned char)*command)) command++;
    char norm[40];
    size_t n = 0;
    while (command[n] != '\0' && n + 1 < sizeof(norm)) {
        norm[n] = (char)tolower((unsigned char)command[n]);
        n++;
    }
    while (n > 0 && isspace((unsigned char)norm[n - 1])) n--;
    norm[n] = '\0';
    if (n == 0) return CP_REFLEX_UNKNOWN;

    if (strcmp(norm, "status") == 0 || strcmp(norm, "battery") == 0 || strcmp(norm, "comp.next") == 0) {
        if (out != NULL) {
            out->kind = CP_REFLEX_LOCAL_ONLY;
            strncpy(out->local_cmd, norm, sizeof(out->local_cmd) - 1);
        }
        return CP_REFLEX_LOCAL_ONLY;
    }
    if (strncmp(norm, "timer.", 6) == 0) {
        const char *digits = norm + 6;
        if (*digits == '\0') return CP_REFLEX_UNKNOWN;
        uint32_t sec = 0;
        for (size_t i = 0; digits[i] != '\0'; i++) {
            if (digits[i] < '0' || digits[i] > '9') return CP_REFLEX_UNKNOWN;
            uint32_t d = (uint32_t)(digits[i] - '0');
            if (sec > (36000u - d) / 10u) return CP_REFLEX_UNKNOWN;
            sec = sec * 10u + d;
        }
        if (sec == 0) return CP_REFLEX_UNKNOWN;
        if (out != NULL) {
            out->kind = CP_REFLEX_LOCAL_ONLY;
            strncpy(out->local_cmd, "timer", sizeof(out->local_cmd) - 1);
            out->timer_seconds = sec;
        }
        return CP_REFLEX_LOCAL_ONLY;
    }
    if (strcmp(norm, "bid.current") == 0 || strcmp(norm, "lot.confirm") == 0 ||
        strcmp(norm, "lot.pass") == 0 || strcmp(norm, "wake") == 0) {
        if (out != NULL) {
            out->kind = CP_REFLEX_BLE_TAP;
            strncpy(out->tap_target, norm, sizeof(out->tap_target) - 1);
        }
        return CP_REFLEX_BLE_TAP;
    }
    if (strcmp(norm, "barge_in") == 0 || strcmp(norm, "stop") == 0 || strcmp(norm, "cancel") == 0) {
        if (out != NULL) out->kind = CP_REFLEX_BLE_CANCEL;
        return CP_REFLEX_BLE_CANCEL;
    }
    return CP_REFLEX_UNKNOWN;
}
