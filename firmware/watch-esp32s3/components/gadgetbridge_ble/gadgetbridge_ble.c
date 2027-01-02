/*
 * Clean-room port adapted from reynsys/Sylkron ble.c (Apache-2.0).
 * Upstream: https://github.com/reynsys/Sylkron
 * Commit: 8ba505ca37228a2c87b1a8ced4711d8cfd62b4a7
 * Zero external JSON library dependencies; zero wifi_wx / Open-Meteo weather.
 * SPDX-License-Identifier: Apache-2.0
 */
#include "gadgetbridge_ble.h"

#include <ctype.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

void gb_state_init(gb_state_t *st)
{
    if (st == NULL) return;
    memset(st, 0, sizeof(*st));
}

void gb_state_reset(gb_state_t *st)
{
    gb_state_init(st);
}

static int b64_val(char c)
{
    if (c >= 'A' && c <= 'Z') return c - 'A';
    if (c >= 'a' && c <= 'z') return c - 'a' + 26;
    if (c >= '0' && c <= '9') return c - '0' + 52;
    if (c == '+') return 62;
    if (c == '/') return 63;
    return -1;
}

static int hex_val(char c)
{
    if (c >= '0' && c <= '9') return c - '0';
    if (c >= 'a' && c <= 'f') return c - 'a' + 10;
    if (c >= 'A' && c <= 'F') return c - 'A' + 10;
    return -1;
}

static bool append_char(char *out, size_t cap, size_t *pos, char ch)
{
    if (*pos + 1u >= cap) return false;
    out[(*pos)++] = ch;
    return true;
}

static bool append_str(char *out, size_t cap, size_t *pos, const char *s)
{
    for (size_t i = 0; s[i] != '\0'; i++) {
        if (!append_char(out, cap, pos, s[i])) return false;
    }
    return true;
}

static bool append_ascii_byte(char *out, size_t cap, size_t *pos, uint8_t b)
{
    if (b == '"' || b == '\\') {
        return append_char(out, cap, pos, '\\') && append_char(out, cap, pos, (char)b);
    }
    if (b >= 0x20u && b < 0x7Fu) {
        return append_char(out, cap, pos, (char)b);
    }
    if (b == '\n' || b == '\r' || b == '\t' || b == 0x0Bu) {
        return append_char(out, cap, pos, ' ');
    }
    return append_char(out, cap, pos, '?');
}

bool gb_js_normalize(const char *in, size_t in_len, char *out, size_t out_cap, size_t *out_len)
{
    if (in == NULL || out == NULL || out_cap == 0u) return false;
    size_t pos = 0u;
    bool in_str = false;

    for (size_t i = 0u; i < in_len; i++) {
        unsigned char c = (unsigned char)in[i];
        if (!in_str && (in_len - i) >= 6u && memcmp(in + i, "atob(\"", 6u) == 0) {
            i += 6u;
            if (!append_char(out, out_cap, &pos, '"')) return false;
            uint32_t acc = 0u;
            int bits = 0;
            while (i < in_len && in[i] != '"') {
                int v = b64_val(in[i]);
                i++;
                if (v < 0) continue;
                acc = (acc << 6) | (uint32_t)v;
                bits += 6;
                if (bits >= 8) {
                    bits -= 8;
                    uint8_t byte = (uint8_t)((acc >> bits) & 0xFFu);
                    acc &= (1u << bits) - 1u;
                    if (!append_ascii_byte(out, out_cap, &pos, byte)) return false;
                }
            }
            if (!append_char(out, out_cap, &pos, '"')) return false;
            if (i + 1u < in_len && in[i + 1u] == ')') i++;
            continue;
        }
        if (c == '"') {
            in_str = !in_str;
            if (!append_char(out, out_cap, &pos, '"')) return false;
            continue;
        }
        if (in_str && c == '\\' && i + 1u < in_len) {
            char e = in[++i];
            if (e == 'x' && i + 2u < in_len) {
                int hi = hex_val(in[i + 1u]);
                int lo = hex_val(in[i + 2u]);
                if (hi >= 0 && lo >= 0) {
                    i += 2u;
                    if (!append_ascii_byte(out, out_cap, &pos, (uint8_t)((hi << 4) | lo))) {
                        return false;
                    }
                    continue;
                }
            } else if (e == 'v') {
                if (!append_char(out, out_cap, &pos, ' ')) return false;
                continue;
            } else if (e == '\'') {
                if (!append_char(out, out_cap, &pos, '\'')) return false;
                continue;
            }
            if (!append_char(out, out_cap, &pos, '\\') || !append_char(out, out_cap, &pos, e)) {
                return false;
            }
            continue;
        }
        if (in_str && c >= 0x80u) {
            uint32_t cp = 0u;
            size_t extra = 0u;
            if ((c & 0xE0u) == 0xC0u) {
                cp = (uint32_t)(c & 0x1Fu);
                extra = 1u;
            } else if ((c & 0xF0u) == 0xE0u) {
                cp = (uint32_t)(c & 0x0Fu);
                extra = 2u;
            } else if ((c & 0xF8u) == 0xF0u) {
                cp = (uint32_t)(c & 0x07u);
                extra = 3u;
            }
            for (size_t k = 0u; k < extra && (i + 1u) < in_len; k++) {
                cp = (cp << 6) | ((uint32_t)(unsigned char)in[++i] & 0x3Fu);
            }
            const char *rep = "";
            if (cp >= 0xC0u && cp <= 0xC5u) rep = "A";
            else if (cp >= 0xE0u && cp <= 0xE5u) rep = "a";
            else if (cp >= 0xC8u && cp <= 0xCBu) rep = "E";
            else if (cp >= 0xE8u && cp <= 0xEBu) rep = "e";
            else if (cp >= 0xCCu && cp <= 0xCFu) rep = "I";
            else if (cp >= 0xECu && cp <= 0xEFu) rep = "i";
            else if (cp >= 0xD2u && cp <= 0xD6u) rep = "O";
            else if (cp >= 0xF2u && cp <= 0xF6u) rep = "o";
            else if (cp >= 0xD9u && cp <= 0xDCu) rep = "U";
            else if (cp >= 0xF9u && cp <= 0xFCu) rep = "u";
            else if (cp == 0x2018u || cp == 0x2019u) rep = "'";
            else if (cp == 0x201Cu || cp == 0x201Du) rep = "\\\"";
            else if (cp == 0x2013u || cp == 0x2014u) rep = "-";
            else if (cp == 0x2026u) rep = "...";
            if (!append_str(out, out_cap, &pos, rep)) return false;
            continue;
        }
        if (!append_char(out, out_cap, &pos, (char)c)) return false;
    }

    out[pos] = '\0';
    if (out_len != NULL) *out_len = pos;
    return true;
}

static const char *find_key_value(const char *json, size_t len, const char *key)
{
    size_t klen = strlen(key);
    bool in_str = false;
    for (size_t i = 0u; i < len; i++) {
        char c = json[i];
        if (c == '\\' && in_str && i + 1u < len) {
            i++;
            continue;
        }
        if (c == '"') {
            if (!in_str) {
                if ((i + 1u + klen + 1u) < len &&
                    memcmp(json + i + 1u, key, klen) == 0 &&
                    json[i + 1u + klen] == '"') {
                    size_t p = i + 2u + klen;
                    while (p < len && (json[p] == ' ' || json[p] == '\t')) p++;
                    if (p < len && json[p] == ':') {
                        p++;
                        while (p < len && (json[p] == ' ' || json[p] == '\t')) p++;
                        return json + p;
                    }
                }
            }
            in_str = !in_str;
        }
    }
    return NULL;
}

static bool extract_string(const char *json, size_t len, const char *key,
                           char *out, size_t out_cap)
{
    if (out == NULL || out_cap == 0u) return false;
    const char *v = find_key_value(json, len, key);
    if (v == NULL || *v != '"') return false;
    v++;
    size_t pos = 0u;
    const char *end = json + len;
    while (v < end && *v != '"') {
        char c = *v++;
        if (c == '\\' && v < end) {
            char e = *v++;
            if (e == '"' || e == '\\' || e == '/') c = e;
            else if (e == 'n' || e == 'r' || e == 't') c = ' ';
            else c = e;
        }
        if (pos + 1u < out_cap) out[pos++] = c;
    }
    out[pos] = '\0';
    return v < end && *v == '"';
}

static bool extract_int(const char *json, size_t len, const char *key, int32_t *out)
{
    const char *v = find_key_value(json, len, key);
    if (v == NULL || out == NULL) return false;
    char *endp = NULL;
    long val = strtol(v, &endp, 10);
    if (endp == v) return false;
    *out = (int32_t)val;
    return true;
}

static bool extract_bool(const char *json, size_t len, const char *key, bool *out)
{
    const char *v = find_key_value(json, len, key);
    if (v == NULL || out == NULL) return false;
    size_t rem = (size_t)((json + len) - v);
    if (rem >= 4u && memcmp(v, "true", 4u) == 0) {
        *out = true;
        return true;
    }
    if (rem >= 5u && memcmp(v, "false", 5u) == 0) {
        *out = false;
        return true;
    }
    if (*v == '1') {
        *out = true;
        return true;
    }
    if (*v == '0') {
        *out = false;
        return true;
    }
    return false;
}

static gb_status_t handle_set_time(gb_state_t *st, const char *line, size_t len)
{
    if (len < 10u || memcmp(line, "setTime(", 8u) != 0) return GB_ERR_INVALID;
    char buf[128];
    size_t copy_n = len < sizeof(buf) - 1u ? len : sizeof(buf) - 1u;
    memcpy(buf, line, copy_n);
    buf[copy_n] = '\0';

    char *endp = NULL;
    long long epoch = strtoll(buf + 8, &endp, 10);
    if (endp == buf + 8 || epoch <= 0) return GB_ERR_INVALID;

    double tz_hours = 0.0;
    const char *tz = strstr(buf, "E.setTimeZone(");
    if (tz != NULL) {
        tz_hours = strtod(tz + 14, NULL);
    }
    int32_t tz_min = (int32_t)(tz_hours * 60.0 + (tz_hours >= 0.0 ? 0.5 : -0.5));
    st->last_epoch_sec = (int64_t)epoch;
    st->tz_offset_min = tz_min;
    watch_epoch_to_rtc(st->last_epoch_sec, st->tz_offset_min, &st->last_rtc);
    st->rtc_synced = st->last_rtc.valid;
    st->time_seq++;
    return GB_OK;
}

gb_status_t gb_on_line(gb_state_t *st, const char *line, size_t len, bool link_secured)
{
    if (st == NULL || line == NULL) return GB_ERR_INVALID;
    if (!link_secured) {
        return GB_ERR_UNSECURED;
    }
    while (len > 0u && (line[0] == ' ' || line[0] == '\t' || line[0] == '\r' || line[0] == '\n')) {
        line++;
        len--;
    }
    while (len > 0u && (line[len - 1u] == ' ' || line[len - 1u] == '\t' ||
                        line[len - 1u] == '\r' || line[len - 1u] == '\n')) {
        len--;
    }
    if (len == 0u) return GB_ERR_INVALID;

    if (len >= 8u && memcmp(line, "setTime(", 8u) == 0) {
        return handle_set_time(st, line, len);
    }

    const char *payload = line;
    size_t plen = len;
    if (len >= 4u && memcmp(line, "GB(", 3u) == 0 && line[len - 1u] == ')') {
        payload = line + 3u;
        plen = len - 4u;
    }
    if (plen < 2u || payload[0] != '{' || payload[plen - 1u] != '}') {
        return GB_ERR_INVALID;
    }

    char norm[768];
    size_t norm_len = 0u;
    if (!gb_js_normalize(payload, plen, norm, sizeof(norm), &norm_len)) {
        return GB_ERR_INVALID;
    }

    char type[24] = {0};
    if (!extract_string(norm, norm_len, "t", type, sizeof(type))) {
        return GB_ERR_INVALID;
    }

    if (strcmp(type, "weather") == 0) {
        /* Decision 2: Open-Meteo / wifi_wx weather explicitly skipped. */
        return GB_IGNORED;
    }

    if (strcmp(type, "notify") == 0) {
        if (st->notif_count == GB_MAX_NOTIFS) {
            st->notif_count--;
        }
        if (st->notif_count > 0u) {
            memmove(&st->notifs[1], &st->notifs[0], sizeof(gb_notif_t) * st->notif_count);
        }
        gb_notif_t *n = &st->notifs[0];
        memset(n, 0, sizeof(*n));
        (void)extract_int(norm, norm_len, "id", &n->id);
        (void)extract_string(norm, norm_len, "src", n->src, sizeof(n->src));
        if (!extract_string(norm, norm_len, "title", n->title, sizeof(n->title)) || n->title[0] == '\0') {
            (void)extract_string(norm, norm_len, "sender", n->title, sizeof(n->title));
        }
        if (!extract_string(norm, norm_len, "body", n->body, sizeof(n->body)) || n->body[0] == '\0') {
            (void)extract_string(norm, norm_len, "subject", n->body, sizeof(n->body));
        }
        if (st->rtc_synced) {
            n->hour = (uint8_t)st->last_rtc.hour;
            n->min = (uint8_t)st->last_rtc.min;
        }
        st->notif_count++;
        st->notif_seq++;
        return GB_OK;
    }

    if (strcmp(type, "notify-") == 0) {
        int32_t target_id = 0;
        if (!extract_int(norm, norm_len, "id", &target_id)) return GB_ERR_INVALID;
        for (size_t i = 0u; i < st->notif_count; i++) {
            if (st->notifs[i].id == target_id) {
                if (i + 1u < st->notif_count) {
                    memmove(&st->notifs[i], &st->notifs[i + 1u],
                            sizeof(gb_notif_t) * (st->notif_count - i - 1u));
                }
                st->notif_count--;
                break;
            }
        }
        return GB_OK;
    }

    if (strcmp(type, "call") == 0) {
        char cmd[24] = {0};
        (void)extract_string(norm, norm_len, "cmd", cmd, sizeof(cmd));
        st->call_active = (strcmp(cmd, "incoming") == 0 ||
                           strcmp(cmd, "outgoing") == 0 ||
                           strcmp(cmd, "start") == 0);
        (void)extract_string(norm, norm_len, "name", st->call_name, sizeof(st->call_name));
        (void)extract_string(norm, norm_len, "number", st->call_number, sizeof(st->call_number));
        st->call_seq++;
        return GB_OK;
    }

    if (strcmp(type, "musicinfo") == 0) {
        (void)extract_string(norm, norm_len, "artist", st->music_artist, sizeof(st->music_artist));
        (void)extract_string(norm, norm_len, "track", st->music_track, sizeof(st->music_track));
        st->music_seq++;
        return GB_OK;
    }

    if (strcmp(type, "musicstate") == 0) {
        char state[16] = {0};
        (void)extract_string(norm, norm_len, "state", state, sizeof(state));
        st->music_playing = (strcmp(state, "play") == 0);
        st->music_seq++;
        return GB_OK;
    }

    if (strcmp(type, "find") == 0) {
        bool on = false;
        if (extract_bool(norm, norm_len, "n", &on)) {
            st->find_on = on;
            st->find_seq++;
        }
        return GB_OK;
    }

    return GB_IGNORED;
}

static size_t format_simple_cmd(const char *t, const char *n, char *out, size_t cap)
{
    if (t == NULL || n == NULL || out == NULL || cap == 0u) return 0u;
    int written = snprintf(out, cap, "{\"t\":\"%s\",\"n\":\"%s\"}\r\n", t, n);
    if (written < 0 || (size_t)written >= cap) return 0u;
    return (size_t)written;
}

size_t gb_encode_music_cmd(const char *cmd, char *out, size_t cap)
{
    return format_simple_cmd("music", cmd, out, cap);
}

size_t gb_encode_call_cmd(const char *cmd, char *out, size_t cap)
{
    return format_simple_cmd("call", cmd, out, cap);
}

size_t gb_encode_notif_dismiss(int32_t id, char *out, size_t cap)
{
    if (out == NULL || cap == 0u) return 0u;
    int written = snprintf(out, cap, "{\"t\":\"notify\",\"n\":\"DISMISS\",\"id\":%ld}\r\n", (long)id);
    if (written < 0 || (size_t)written >= cap) return 0u;
    return (size_t)written;
}

size_t gb_encode_status_battery(const watch_batt_t *batt, char *out, size_t cap)
{
    if (batt == NULL || out == NULL || cap == 0u) return 0u;
    int written = snprintf(out, cap,
                           "{\"t\":\"status\",\"bat\":%u,\"chg\":%u,\"volt\":%.3f}\r\n",
                           (unsigned)batt->percent,
                           batt->charging ? 1u : 0u,
                           (double)batt->mv / 1000.0);
    if (written < 0 || (size_t)written >= cap) return 0u;
    return (size_t)written;
}
