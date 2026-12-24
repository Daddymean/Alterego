/*
 * Companion Protocol v1 — portable watch runtime, FIPS 180-4 SHA-256,
 * /comp export offline triage cache, 0xC2 chunked sync, haptic/sleep scheduler,
 * and QMI8658 wrist-raise filter.
 *
 * Pure C11: zero ESP-IDF, FreeRTOS, NimBLE or heap allocation dependencies.
 * SPDX-License-Identifier: Apache-2.0
 */
#include "companion_runtime.h"

#include <ctype.h>
#include <limits.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

/* ---- FIPS 180-4 SHA-256 ---- */
static const uint32_t k_sha256[64] = {
    0x428a2f98u, 0x71374491u, 0xb5c0fbcfu, 0xe9b5dba5u, 0x3956c25bu, 0x59f111f1u, 0x923f82a4u, 0xab1c5ed5u,
    0xd807aa98u, 0x12835b01u, 0x243185beu, 0x550c7dc3u, 0x72be5d74u, 0x80deb1feu, 0x9bdc06a7u, 0xc19bf174u,
    0xe49b69c1u, 0xefbe4786u, 0x0fc19dc6u, 0x240ca1ccu, 0x2de92c6fu, 0x4a7484aau, 0x5cb0a9dcu, 0x76f988dau,
    0x983e5152u, 0xa831c66du, 0xb00327c8u, 0xbf597fc7u, 0xc6e00bf3u, 0xd5a79147u, 0x06ca6351u, 0x14292967u,
    0x27b70a85u, 0x2e1b2138u, 0x4d2c6dfcu, 0x53380d13u, 0x650a7354u, 0x766a0abbu, 0x81c2c92eu, 0x92722c85u,
    0xa2bfe8a1u, 0xa81a664bu, 0xc24b8b70u, 0xc76c51a3u, 0xd192e819u, 0xd6990624u, 0xf40e3585u, 0x106aa070u,
    0x19a4c116u, 0x1e376c08u, 0x2748774cu, 0x34b0bcb5u, 0x391c0cb3u, 0x4ed8aa4au, 0x5b9cca4fu, 0x682e6ff3u,
    0x748f82eeu, 0x78a5636fu, 0x84c87814u, 0x8cc70208u, 0x90befffau, 0xa4506cebu, 0xbef9a3f7u, 0xc67178f2u,
};

static uint32_t rotr32(uint32_t x, unsigned int n)
{
    return (x >> n) | (x << (32u - n));
}

static void sha256_compress(uint32_t h[8], const uint8_t block[64])
{
    uint32_t w[64];
    for (size_t i = 0; i < 16u; i++) {
        w[i] = ((uint32_t)block[i * 4u] << 24) |
               ((uint32_t)block[i * 4u + 1u] << 16) |
               ((uint32_t)block[i * 4u + 2u] << 8) |
               (uint32_t)block[i * 4u + 3u];
    }
    for (size_t i = 16u; i < 64u; i++) {
        uint32_t s0 = rotr32(w[i - 15u], 7u) ^ rotr32(w[i - 15u], 18u) ^ (w[i - 15u] >> 3u);
        uint32_t s1 = rotr32(w[i - 2u], 17u) ^ rotr32(w[i - 2u], 19u) ^ (w[i - 2u] >> 10u);
        w[i] = w[i - 16u] + s0 + w[i - 7u] + s1;
    }

    uint32_t a = h[0], b = h[1], c = h[2], d = h[3];
    uint32_t e = h[4], f = h[5], g = h[6], hh = h[7];

    for (size_t i = 0; i < 64u; i++) {
        uint32_t s1 = rotr32(e, 6u) ^ rotr32(e, 11u) ^ rotr32(e, 25u);
        uint32_t ch = (e & f) ^ ((~e) & g);
        uint32_t temp1 = hh + s1 + ch + k_sha256[i] + w[i];
        uint32_t s0 = rotr32(a, 2u) ^ rotr32(a, 13u) ^ rotr32(a, 22u);
        uint32_t maj = (a & b) ^ (a & c) ^ (b & c);
        uint32_t temp2 = s0 + maj;

        hh = g;
        g = f;
        f = e;
        e = d + temp1;
        d = c;
        c = b;
        b = a;
        a = temp1 + temp2;
    }

    h[0] += a; h[1] += b; h[2] += c; h[3] += d;
    h[4] += e; h[5] += f; h[6] += g; h[7] += hh;
}

void cp_sha256(const uint8_t *data, size_t len, uint8_t out[32])
{
    uint32_t h[8] = {
        0x6a09e667u, 0xbb67ae85u, 0x3c6ef372u, 0xa54ff53au,
        0x510e527fu, 0x9b05688cu, 0x1f83d9abu, 0x5be0cd19u,
    };
    uint8_t block[64];
    size_t offset = 0;

    while (offset + 64u <= len) {
        sha256_compress(h, data + offset);
        offset += 64u;
    }

    size_t rem = len - offset;
    memset(block, 0, sizeof(block));
    if (rem > 0u && data != NULL) {
        memcpy(block, data + offset, rem);
    }
    block[rem] = 0x80u;
    if (rem > 55u) {
        sha256_compress(h, block);
        memset(block, 0, sizeof(block));
    }

    uint64_t bit_len = (uint64_t)len * 8u;
    for (size_t i = 0; i < 8u; i++) {
        block[63u - i] = (uint8_t)((bit_len >> (i * 8u)) & 0xFFu);
    }
    sha256_compress(h, block);

    for (size_t i = 0; i < 8u; i++) {
        out[i * 4u] = (uint8_t)((h[i] >> 24) & 0xFFu);
        out[i * 4u + 1u] = (uint8_t)((h[i] >> 16) & 0xFFu);
        out[i * 4u + 2u] = (uint8_t)((h[i] >> 8) & 0xFFu);
        out[i * 4u + 3u] = (uint8_t)(h[i] & 0xFFu);
    }
}

void cp_sha256_hex(const uint8_t *data, size_t len, char out_hex[65])
{
    static const char hex[] = "0123456789abcdef";
    uint8_t digest[32];
    cp_sha256(data, len, digest);
    for (size_t i = 0; i < 32u; i++) {
        out_hex[i * 2u] = hex[(digest[i] >> 4) & 0x0Fu];
        out_hex[i * 2u + 1u] = hex[digest[i] & 0x0Fu];
    }
    out_hex[64] = '\0';
}

static bool ct_equal_64(const char a[65], const char b[65])
{
    uint8_t diff = 0u;
    for (size_t i = 0; i < 64u; i++) {
        diff |= (uint8_t)((unsigned char)a[i] ^ (unsigned char)b[i]);
    }
    return diff == 0u;
}

/* ---- Strict UTF-8 validation ---- */
static bool rt_validate_utf8(const uint8_t *s, size_t len)
{
    size_t i = 0;
    while (i < len) {
        uint8_t b0 = s[i];
        if (b0 < 0x80u) {
            i += 1u;
        } else if ((b0 & 0xE0u) == 0xC0u) {
            if (i + 1u >= len || (s[i + 1u] & 0xC0u) != 0x80u) return false;
            uint32_t v = ((uint32_t)(b0 & 0x1Fu) << 6) | (uint32_t)(s[i + 1u] & 0x3Fu);
            if (v < 0x80u) return false;
            i += 2u;
        } else if ((b0 & 0xF0u) == 0xE0u) {
            if (i + 2u >= len || (s[i + 1u] & 0xC0u) != 0x80u || (s[i + 2u] & 0xC0u) != 0x80u) return false;
            uint32_t v = ((uint32_t)(b0 & 0x0Fu) << 12) |
                         ((uint32_t)(s[i + 1u] & 0x3Fu) << 6) |
                         (uint32_t)(s[i + 2u] & 0x3Fu);
            if (v < 0x800u || (v >= 0xD800u && v <= 0xDFFFu)) return false;
            i += 3u;
        } else if ((b0 & 0xF8u) == 0xF0u) {
            if (i + 3u >= len || (s[i + 1u] & 0xC0u) != 0x80u ||
                (s[i + 2u] & 0xC0u) != 0x80u || (s[i + 3u] & 0xC0u) != 0x80u) return false;
            uint32_t v = ((uint32_t)(b0 & 0x07u) << 18) |
                         ((uint32_t)(s[i + 1u] & 0x3Fu) << 12) |
                         ((uint32_t)(s[i + 2u] & 0x3Fu) << 6) |
                         (uint32_t)(s[i + 3u] & 0x3Fu);
            if (v < 0x10000u || v > 0x10FFFFu) return false;
            i += 4u;
        } else {
            return false;
        }
    }
    return true;
}

/* ---- Strict JSON helpers for /comp export ---- */
typedef struct {
    const char *src;
    size_t len;
    size_t pos;
} rt_json_t;

static void rt_skip_ws(rt_json_t *c)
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

static bool rt_hex_digit(char ch, uint32_t *out)
{
    if (ch >= '0' && ch <= '9') { *out = (uint32_t)(ch - '0'); return true; }
    if (ch >= 'a' && ch <= 'f') { *out = (uint32_t)(ch - 'a' + 10); return true; }
    if (ch >= 'A' && ch <= 'F') { *out = (uint32_t)(ch - 'A' + 10); return true; }
    return false;
}

static bool rt_parse_hex4(rt_json_t *c, uint32_t *out)
{
    if (c->pos + 4u > c->len) return false;
    uint32_t v = 0u;
    for (size_t i = 0; i < 4u; i++) {
        uint32_t d = 0u;
        if (!rt_hex_digit(c->src[c->pos + i], &d)) return false;
        v = (v << 4) | d;
    }
    c->pos += 4u;
    *out = v;
    return true;
}

static bool rt_append_utf8(char *dst, size_t cap, size_t *len, uint32_t cp)
{
    if (cp <= 0x7Fu) {
        if (*len + 1u >= cap) return false;
        dst[(*len)++] = (char)cp;
    } else if (cp <= 0x7FFu) {
        if (*len + 2u >= cap) return false;
        dst[(*len)++] = (char)(0xC0u | (cp >> 6));
        dst[(*len)++] = (char)(0x80u | (cp & 0x3Fu));
    } else if (cp <= 0xFFFFu) {
        if (*len + 3u >= cap) return false;
        dst[(*len)++] = (char)(0xE0u | (cp >> 12));
        dst[(*len)++] = (char)(0x80u | ((cp >> 6) & 0x3Fu));
        dst[(*len)++] = (char)(0x80u | (cp & 0x3Fu));
    } else if (cp <= 0x10FFFFu) {
        if (*len + 4u >= cap) return false;
        dst[(*len)++] = (char)(0xF0u | (cp >> 18));
        dst[(*len)++] = (char)(0x80u | ((cp >> 12) & 0x3Fu));
        dst[(*len)++] = (char)(0x80u | ((cp >> 6) & 0x3Fu));
        dst[(*len)++] = (char)(0x80u | (cp & 0x3Fu));
    } else {
        return false;
    }
    return true;
}

static bool rt_parse_string(rt_json_t *c, char *out, size_t cap)
{
    rt_skip_ws(c);
    if (c->pos >= c->len || c->src[c->pos] != '"') return false;
    c->pos++;
    size_t n = 0;
    while (c->pos < c->len) {
        unsigned char ch = (unsigned char)c->src[c->pos++];
        if (ch == '"') {
            out[n] = '\0';
            return true;
        }
        if (ch < 0x20u) return false;
        if (ch == '\\') {
            if (c->pos >= c->len) return false;
            char esc = c->src[c->pos++];
            switch (esc) {
            case '"': case '\\': case '/':
                if (n + 1u >= cap) return false;
                out[n++] = esc;
                break;
            case 'b': if (n + 1u >= cap) return false; out[n++] = '\b'; break;
            case 'f': if (n + 1u >= cap) return false; out[n++] = '\f'; break;
            case 'n': if (n + 1u >= cap) return false; out[n++] = '\n'; break;
            case 'r': if (n + 1u >= cap) return false; out[n++] = '\r'; break;
            case 't': if (n + 1u >= cap) return false; out[n++] = '\t'; break;
            case 'u': {
                uint32_t hi = 0u;
                if (!rt_parse_hex4(c, &hi)) return false;
                if (hi >= 0xD800u && hi <= 0xDBFFu) {
                    if (c->pos + 2u > c->len || c->src[c->pos] != '\\' || c->src[c->pos + 1u] != 'u') {
                        return false;
                    }
                    c->pos += 2u;
                    uint32_t lo = 0u;
                    if (!rt_parse_hex4(c, &lo) || lo < 0xDC00u || lo > 0xDFFFu) return false;
                    uint32_t cp = 0x10000u + (((hi - 0xD800u) << 10) | (lo - 0xDC00u));
                    if (!rt_append_utf8(out, cap, &n, cp)) return false;
                } else if (hi >= 0xDC00u && hi <= 0xDFFFu) {
                    return false;
                } else {
                    if (!rt_append_utf8(out, cap, &n, hi)) return false;
                }
                break;
            }
            default:
                return false;
            }
        } else {
            if (n + 1u >= cap) return false;
            out[n++] = (char)ch;
        }
    }
    return false;
}

static bool rt_parse_u32(rt_json_t *c, uint32_t *out)
{
    rt_skip_ws(c);
    if (c->pos >= c->len || c->src[c->pos] < '0' || c->src[c->pos] > '9') return false;
    size_t start = c->pos;
    uint64_t val = 0u;
    while (c->pos < c->len && c->src[c->pos] >= '0' && c->src[c->pos] <= '9') {
        uint64_t d = (uint64_t)(c->src[c->pos] - '0');
        val = val * 10u + d;
        if (val > (uint64_t)CP_UINT32_MAX) return false;
        c->pos++;
    }
    if (c->pos - start > 1u && c->src[start] == '0') return false;
    if (c->pos < c->len && (c->src[c->pos] == '.' || c->src[c->pos] == 'e' || c->src[c->pos] == 'E')) {
        return false;
    }
    *out = (uint32_t)val;
    return true;
}

static bool rt_parse_cents(const char *s, int64_t *out_cents)
{
    if (s == NULL || s[0] == '\0') return false;
    bool neg = false;
    size_t i = 0;
    if (s[i] == '-') {
        neg = true;
        i++;
    }
    if (s[i] < '0' || s[i] > '9') return false;
    int64_t dollars = 0;
    int digits = 0;
    while (s[i] >= '0' && s[i] <= '9') {
        int d = s[i] - '0';
        if (dollars > (INT64_MAX / 100LL - d) / 10LL) return false;
        dollars = dollars * 10LL + d;
        digits++;
        if (digits > 12) return false;
        i++;
    }
    int64_t cents = 0;
    if (s[i] == '.') {
        i++;
        if (s[i] < '0' || s[i] > '9') return false;
        int frac_digits = 0;
        while (s[i] >= '0' && s[i] <= '9') {
            int d = s[i] - '0';
            if (frac_digits == 0) cents += (int64_t)d * 10LL;
            else if (frac_digits == 1) cents += (int64_t)d;
            else if (frac_digits > 2) return false; /* reject sub-cent overflow noise */
            else if (d >= 5) cents += 1LL; /* single 3rd decimal digit rounded half-up */
            frac_digits++;
            i++;
        }
    }
    if (s[i] != '\0') return false;
    int64_t total = dollars * 100LL + cents;
    *out_cents = neg ? -total : total;
    return true;
}

static bool rt_parse_items_array(const char *src, size_t len, cp_comp_item_t *items, size_t *out_count)
{
    rt_json_t c = {.src = src, .len = len, .pos = 0};
    rt_skip_ws(&c);
    if (c.pos >= c.len || c.src[c.pos] != '[') return false;
    c.pos++;
    size_t count = 0;

    rt_skip_ws(&c);
    if (c.pos < c.len && c.src[c.pos] == ']') {
        c.pos++;
        rt_skip_ws(&c);
        if (c.pos != c.len) return false;
        *out_count = 0;
        return true;
    }

    for (;;) {
        if (count >= CP_MAX_COMP_ITEMS) return false;
        rt_skip_ws(&c);
        if (c.pos >= c.len || c.src[c.pos] != '{') return false;
        c.pos++;

        cp_comp_item_t item;
        memset(&item, 0, sizeof(item));
        bool seen_id = false, seen_title = false, seen_net = false, seen_buy = false;

        for (;;) {
            char key[24];
            if (!rt_parse_string(&c, key, sizeof(key))) return false;
            rt_skip_ws(&c);
            if (c.pos >= c.len || c.src[c.pos] != ':') return false;
            c.pos++;

            if (strcmp(key, "id") == 0) {
                if (seen_id || !rt_parse_u32(&c, &item.id)) return false;
                seen_id = true;
            } else if (strcmp(key, "title") == 0) {
                if (seen_title || !rt_parse_string(&c, item.title, sizeof(item.title))) return false;
                seen_title = true;
            } else if (strcmp(key, "net") == 0) {
                char num_str[32];
                if (seen_net || !rt_parse_string(&c, num_str, sizeof(num_str))) return false;
                if (!rt_parse_cents(num_str, &item.net_cents)) return false;
                seen_net = true;
            } else if (strcmp(key, "buy_max") == 0) {
                char num_str[32];
                if (seen_buy || !rt_parse_string(&c, num_str, sizeof(num_str))) return false;
                if (!rt_parse_cents(num_str, &item.buy_max_cents)) return false;
                seen_buy = true;
            } else {
                return false;
            }

            rt_skip_ws(&c);
            if (c.pos >= c.len) return false;
            if (c.src[c.pos] == '}') {
                c.pos++;
                break;
            }
            if (c.src[c.pos] != ',') return false;
            c.pos++;
        }

        if (!seen_id || !seen_title || !seen_net || !seen_buy || item.title[0] == '\0') {
            return false;
        }
        items[count++] = item;

        rt_skip_ws(&c);
        if (c.pos >= c.len) return false;
        if (c.src[c.pos] == ']') {
            c.pos++;
            break;
        }
        if (c.src[c.pos] != ',') return false;
        c.pos++;
    }

    rt_skip_ws(&c);
    if (c.pos != c.len) return false;
    *out_count = count;
    return true;
}

static bool rt_skip_json_array(rt_json_t *c, size_t *out_start, size_t *out_end)
{
    rt_skip_ws(c);
    if (c->pos >= c->len || c->src[c->pos] != '[') return false;
    *out_start = c->pos;
    int depth = 0;
    bool in_str = false;
    bool esc = false;
    while (c->pos < c->len) {
        char ch = c->src[c->pos++];
        if (in_str) {
            if (esc) esc = false;
            else if (ch == '\\') esc = true;
            else if (ch == '"') in_str = false;
        } else {
            if (ch == '"') in_str = true;
            else if (ch == '[') depth++;
            else if (ch == ']') {
                depth--;
                if (depth == 0) {
                    *out_end = c->pos;
                    return true;
                }
            }
        }
    }
    return false;
}

void cp_comp_cache_init(cp_comp_cache_t *cache)
{
    if (cache == NULL) return;
    memset(cache, 0, sizeof(*cache));
}

cp_comp_status_t cp_comp_cache_load_json(cp_comp_cache_t *cache, const uint8_t *json, size_t len)
{
    if (cache == NULL || json == NULL || len == 0u) return CP_COMP_ERR_JSON;
    if (len > CP_MAX_COMP_SNAPSHOT_BYTES) return CP_COMP_ERR_OVERSIZE;
    if (!rt_validate_utf8(json, len)) return CP_COMP_ERR_UTF8;

    rt_json_t c = {.src = (const char *)json, .len = len, .pos = 0};
    rt_skip_ws(&c);
    if (c.pos >= c.len || c.src[c.pos] != '{') return CP_COMP_ERR_JSON;
    c.pos++;

    bool seen_schema = false, seen_count = false, seen_sha = false, seen_items = false;
    uint32_t schema = 0u;
    uint32_t declared_count = 0u;
    char sha_hex[65];
    memset(sha_hex, 0, sizeof(sha_hex));
    size_t items_start = 0u, items_end = 0u;

    for (;;) {
        char key[24];
        if (!rt_parse_string(&c, key, sizeof(key))) return CP_COMP_ERR_JSON;
        rt_skip_ws(&c);
        if (c.pos >= c.len || c.src[c.pos] != ':') return CP_COMP_ERR_JSON;
        c.pos++;

        if (strcmp(key, "schema") == 0) {
            if (seen_schema || !rt_parse_u32(&c, &schema)) return CP_COMP_ERR_JSON;
            seen_schema = true;
        } else if (strcmp(key, "count") == 0) {
            if (seen_count || !rt_parse_u32(&c, &declared_count)) return CP_COMP_ERR_JSON;
            seen_count = true;
        } else if (strcmp(key, "sha256") == 0) {
            if (seen_sha || !rt_parse_string(&c, sha_hex, sizeof(sha_hex))) return CP_COMP_ERR_JSON;
            if (strlen(sha_hex) != 64u) return CP_COMP_ERR_SHA256;
            for (size_t i = 0; i < 64u; i++) {
                char ch = sha_hex[i];
                if (!((ch >= '0' && ch <= '9') || (ch >= 'a' && ch <= 'f'))) {
                    return CP_COMP_ERR_SHA256;
                }
            }
            seen_sha = true;
        } else if (strcmp(key, "items") == 0) {
            if (seen_items || !rt_skip_json_array(&c, &items_start, &items_end)) return CP_COMP_ERR_JSON;
            seen_items = true;
        } else {
            return CP_COMP_ERR_JSON;
        }

        rt_skip_ws(&c);
        if (c.pos >= c.len) return CP_COMP_ERR_JSON;
        if (c.src[c.pos] == '}') {
            c.pos++;
            break;
        }
        if (c.src[c.pos] != ',') return CP_COMP_ERR_JSON;
        c.pos++;
    }

    rt_skip_ws(&c);
    if (c.pos != c.len) return CP_COMP_ERR_JSON;
    if (!seen_schema || !seen_count || !seen_sha || !seen_items) return CP_COMP_ERR_JSON;
    if (schema != 1u) return CP_COMP_ERR_SCHEMA;
    if (declared_count > CP_MAX_COMP_ITEMS) return CP_COMP_ERR_COUNT;

    char computed_hex[65];
    cp_sha256_hex(json + items_start, items_end - items_start, computed_hex);
    if (!ct_equal_64(computed_hex, sha_hex)) return CP_COMP_ERR_SHA256;

    cp_comp_item_t parsed_items[CP_MAX_COMP_ITEMS];
    memset(parsed_items, 0, sizeof(parsed_items));
    size_t parsed_count = 0u;
    if (!rt_parse_items_array((const char *)(json + items_start), items_end - items_start,
                              parsed_items, &parsed_count)) {
        return CP_COMP_ERR_PRICE;
    }
    if (parsed_count != (size_t)declared_count) return CP_COMP_ERR_COUNT;

    /* Atomic commit only after full verification passes. */
    cache->count = parsed_count;
    memcpy(cache->sha256_hex, computed_hex, sizeof(cache->sha256_hex));
    memcpy(cache->raw_json, json, len);
    cache->raw_len = len;
    memset(cache->items, 0, sizeof(cache->items));
    if (parsed_count > 0u) {
        memcpy(cache->items, parsed_items, parsed_count * sizeof(cp_comp_item_t));
    }
    return CP_COMP_OK;
}

static size_t tokenize_words(const char *s, char words[12][20])
{
    size_t wc = 0;
    size_t i = 0;
    while (s[i] != '\0' && wc < 12u) {
        while (s[i] != '\0' && !isalnum((unsigned char)s[i])) i++;
        if (s[i] == '\0') break;
        size_t len = 0;
        while (s[i] != '\0' && isalnum((unsigned char)s[i])) {
            if (len + 1u < 20u) {
                words[wc][len++] = (char)tolower((unsigned char)s[i]);
            }
            i++;
        }
        words[wc][len] = '\0';
        bool dup = false;
        for (size_t k = 0; k < wc; k++) {
            if (strcmp(words[k], words[wc]) == 0) {
                dup = true;
                break;
            }
        }
        if (!dup) wc++;
    }
    return wc;
}

static void format_money(int64_t cents, char *out, size_t cap)
{
    bool neg = cents < 0;
    uint64_t abs_c = neg ? (uint64_t)(-(cents + 1LL)) + 1u : (uint64_t)cents;
    uint64_t dollars = abs_c / 100u;
    uint64_t rem = abs_c % 100u;
    if (rem == 0u) {
        snprintf(out, cap, "%s$%llu", neg ? "-" : "", (unsigned long long)dollars);
    } else {
        snprintf(out, cap, "%s$%llu.%02llu", neg ? "-" : "",
                 (unsigned long long)dollars, (unsigned long long)rem);
    }
}

bool cp_comp_cache_lookup(const cp_comp_cache_t *cache,
                          const char *query,
                          int64_t ask_cents,
                          cp_comp_verdict_t *out)
{
    if (cache == NULL || query == NULL || out == NULL || cache->count == 0u) return false;
    char q_words[12][20];
    size_t q_count = tokenize_words(query, q_words);
    if (q_count == 0u) return false;

    size_t best_idx = 0u;
    size_t best_overlap = 0u;
    for (size_t i = 0; i < cache->count; i++) {
        char d_words[12][20];
        size_t d_count = tokenize_words(cache->items[i].title, d_words);
        size_t overlap = 0u;
        for (size_t q = 0; q < q_count; q++) {
            for (size_t d = 0; d < d_count; d++) {
                if (strcmp(q_words[q], d_words[d]) == 0) {
                    overlap++;
                    break;
                }
            }
        }
        if (overlap > best_overlap) {
            best_overlap = overlap;
            best_idx = i;
        }
    }
    if (best_overlap == 0u) return false;

    const cp_comp_item_t *item = &cache->items[best_idx];
    memset(out, 0, sizeof(*out));
    out->item_id = item->id;
    strncpy(out->title, item->title, CP_COMP_TITLE_MAX);
    out->net_cents = item->net_cents;
    out->buy_max_cents = item->buy_max_cents;
    out->ask_cents = ask_cents;

    char m1[19];
    char m2[19];
    if (ask_cents < 0) {
        format_money(item->buy_max_cents, m1, sizeof(m1));
        out->cue = CP_SOMATIC_NEGOTIATE;
        out->haptic = 1u;
        memcpy(out->edge, "#D6A11E", 8u);
        snprintf(out->label, sizeof(out->label), "BUY <= %s", m1);
    } else if (ask_cents <= item->buy_max_cents) {
        format_money(ask_cents, m1, sizeof(m1));
        format_money(item->net_cents - ask_cents, m2, sizeof(m2));
        out->cue = CP_SOMATIC_BUY;
        out->haptic = 2u;
        memcpy(out->edge, "#43A96E", 8u);
        snprintf(out->label, sizeof(out->label), "BUY %s (+%s)", m1, m2);
    } else if (ask_cents <= item->net_cents) {
        format_money(ask_cents, m1, sizeof(m1));
        format_money(item->net_cents - ask_cents, m2, sizeof(m2));
        out->cue = CP_SOMATIC_NEGOTIATE;
        out->haptic = 1u;
        memcpy(out->edge, "#D6A11E", 8u);
        snprintf(out->label, sizeof(out->label), "NEG %s (+%s)", m1, m2);
    } else {
        format_money(ask_cents, m1, sizeof(m1));
        format_money(item->net_cents - ask_cents, m2, sizeof(m2));
        out->cue = CP_SOMATIC_PASS;
        out->haptic = 3u;
        memcpy(out->edge, "#D64545", 8u);
        snprintf(out->label, sizeof(out->label), "PASS %s (%s)", m1, m2);
    }
    return true;
}

/* ---- 0xC2 streaming chunk protocol ---- */
void cp_comp_sync_reset(cp_comp_sync_t *sync)
{
    if (sync == NULL) return;
    memset(sync, 0, sizeof(*sync));
}

size_t cp_comp_sync_chunk_count(size_t payload_len, uint16_t att_mtu)
{
    if (payload_len == 0u || payload_len > CP_MAX_COMP_SNAPSHOT_BYTES) return 0u;
    size_t data_cap = cp_chunk_data_capacity(att_mtu);
    if (data_cap == 0u) return 0u;
    size_t count = (payload_len + data_cap - 1u) / data_cap;
    return count <= 256u ? count : 0u;
}

cp_comp_status_t cp_comp_sync_chunk_at(const uint8_t *payload,
                                       size_t payload_len,
                                       uint8_t snapshot_id,
                                       uint16_t att_mtu,
                                       size_t index,
                                       uint8_t *out,
                                       size_t out_cap,
                                       size_t *out_len)
{
    if (payload == NULL || out == NULL || out_len == NULL) return CP_COMP_ERR_FRAME;
    size_t data_cap = cp_chunk_data_capacity(att_mtu);
    size_t total = cp_comp_sync_chunk_count(payload_len, att_mtu);
    if (data_cap == 0u || total == 0u || index >= total) return CP_COMP_ERR_FRAME;

    size_t offset = index * data_cap;
    size_t n = payload_len - offset;
    if (n > data_cap) n = data_cap;
    if (out_cap < CP_COMP_HEADER_BYTES + n) return CP_COMP_ERR_FRAME;

    uint8_t flags = 0u;
    if (index == 0u) flags |= (uint8_t)CP_COMP_FLAG_START;
    if (index + 1u == total) flags |= (uint8_t)CP_COMP_FLAG_END;

    out[0] = (uint8_t)CP_COMP_SYNC_MAGIC_V1;
    out[1] = snapshot_id;
    out[2] = flags;
    out[3] = (uint8_t)index;
    memcpy(out + CP_COMP_HEADER_BYTES, payload + offset, n);
    *out_len = CP_COMP_HEADER_BYTES + n;
    return CP_COMP_OK;
}

cp_comp_status_t cp_comp_sync_on_chunk(cp_comp_sync_t *sync,
                                       cp_comp_cache_t *cache,
                                       const uint8_t *pkt,
                                       size_t pkt_len,
                                       bool link_secure,
                                       int64_t now_mono_ms)
{
    if (sync == NULL || cache == NULL || pkt == NULL) return CP_COMP_ERR_FRAME;
    if (!link_secure) {
        cp_comp_sync_reset(sync);
        return CP_COMP_ERR_SECURITY;
    }
    if (pkt_len <= CP_COMP_HEADER_BYTES || pkt[0] != CP_COMP_SYNC_MAGIC_V1) {
        cp_comp_sync_reset(sync);
        return CP_COMP_ERR_FRAME;
    }
    uint8_t snap_id = pkt[1];
    uint8_t flags = pkt[2];
    uint8_t seq = pkt[3];
    size_t data_len = pkt_len - CP_COMP_HEADER_BYTES;
    if ((flags & (uint8_t)(~(CP_COMP_FLAG_START | CP_COMP_FLAG_END))) != 0u) {
        cp_comp_sync_reset(sync);
        return CP_COMP_ERR_FRAME;
    }

    if (sync->active && (now_mono_ms < sync->started_at_ms ||
                         now_mono_ms - sync->started_at_ms > CP_COMP_SYNC_TIMEOUT_MS)) {
        cp_comp_sync_reset(sync);
        if ((flags & CP_COMP_FLAG_START) == 0u) {
            return CP_COMP_ERR_TIMEOUT;
        }
    }

    if ((flags & CP_COMP_FLAG_START) != 0u) {
        if (seq != 0u) {
            cp_comp_sync_reset(sync);
            return CP_COMP_ERR_FRAME;
        }
        cp_comp_sync_reset(sync);
        if (data_len > CP_MAX_COMP_SNAPSHOT_BYTES) {
            return CP_COMP_ERR_OVERSIZE;
        }
        memcpy(sync->buffer, pkt + CP_COMP_HEADER_BYTES, data_len);
        sync->buffered_len = data_len;
        sync->snapshot_id = snap_id;
        sync->next_seq = 1u;
        sync->started_at_ms = now_mono_ms;
        sync->active = true;
    } else {
        if (!sync->active || sync->snapshot_id != snap_id || sync->next_seq != seq) {
            cp_comp_sync_reset(sync);
            return CP_COMP_ERR_FRAME;
        }
        if (sync->buffered_len + data_len > CP_MAX_COMP_SNAPSHOT_BYTES) {
            cp_comp_sync_reset(sync);
            return CP_COMP_ERR_OVERSIZE;
        }
        memcpy(sync->buffer + sync->buffered_len, pkt + CP_COMP_HEADER_BYTES, data_len);
        sync->buffered_len += data_len;
        if (seq == 255u && (flags & CP_COMP_FLAG_END) == 0u) {
            cp_comp_sync_reset(sync);
            return CP_COMP_ERR_OVERSIZE;
        }
        sync->next_seq = (uint8_t)(seq + 1u);
    }

    if ((flags & CP_COMP_FLAG_END) != 0u) {
        size_t total_len = sync->buffered_len;
        cp_comp_status_t st = cp_comp_cache_load_json(cache, sync->buffer, total_len);
        cp_comp_sync_reset(sync);
        return st;
    }
    return CP_COMP_INCOMPLETE;
}

/* ---- Watch runtime coordinator ---- */
void cp_runtime_init(cp_watch_runtime_t *rt,
                     const char *expected_phone_id,
                     uint32_t sleep_timeout_ms,
                     int64_t now_ms)
{
    if (rt == NULL) return;
    memset(rt, 0, sizeof(*rt));
    cp_downlink_init(&rt->downlink, expected_phone_id);
    cp_comp_cache_init(&rt->comp_cache);
    cp_comp_sync_reset(&rt->comp_sync);
    rt->screen_awake = true;
    rt->last_activity_ms = now_ms;
    rt->sleep_timeout_ms = sleep_timeout_ms > 0u ? sleep_timeout_ms : CP_DEFAULT_SLEEP_TIMEOUT_MS;
    rt->dirty = true;
}

void cp_runtime_on_link_change(cp_watch_runtime_t *rt, bool link_ready, int64_t now_ms)
{
    if (rt == NULL) return;
    if (!link_ready) {
        rt->has_active_tap = false;
        rt->active_tap_seq = 0u;
        cp_comp_sync_reset(&rt->comp_sync);
        cp_downlink_reset(&rt->downlink);
    }
    rt->last_activity_ms = now_ms;
    rt->dirty = true;
}

void cp_runtime_on_new_epoch(cp_watch_runtime_t *rt)
{
    if (rt == NULL) return;
    rt->has_active_tap = false;
    rt->active_tap_seq = 0u;
    cp_comp_sync_reset(&rt->comp_sync);
    cp_downlink_reset(&rt->downlink);
    rt->dirty = true;
}

void cp_runtime_note_tap_sent(cp_watch_runtime_t *rt, uint32_t tap_seq, int64_t now_ms)
{
    if (rt == NULL) return;
    rt->has_active_tap = true;
    rt->active_tap_seq = tap_seq;
    rt->show_comp_card = false;
    rt->timer_expired_alert = false;
    cp_runtime_wake(rt, now_ms);
}

void cp_runtime_note_cancel_sent(cp_watch_runtime_t *rt, int64_t now_ms)
{
    if (rt == NULL) return;
    rt->has_active_tap = false;
    rt->active_tap_seq = 0u;
    cp_runtime_wake(rt, now_ms);
}

void cp_runtime_wake(cp_watch_runtime_t *rt, int64_t now_ms)
{
    if (rt == NULL) return;
    if (!rt->screen_awake) {
        rt->screen_awake = true;
        rt->dirty = true;
    }
    rt->last_activity_ms = now_ms;
}

void cp_runtime_sleep(cp_watch_runtime_t *rt)
{
    if (rt == NULL) return;
    if (rt->screen_awake && !rt->pairing_active) {
        rt->screen_awake = false;
        rt->dirty = true;
    }
}

void cp_runtime_schedule_haptic(cp_watch_runtime_t *rt, uint8_t pulses, int64_t now_ms)
{
    if (rt == NULL || pulses == 0u) return;
    uint8_t clamped = pulses > 3u ? 3u : pulses;
    rt->haptic_remaining = clamped;
    rt->haptic_on = true;
    rt->haptic_deadline_ms = now_ms + CP_HAPTIC_ON_MS;
}

bool cp_runtime_motor_active(const cp_watch_runtime_t *rt)
{
    return rt != NULL && rt->haptic_on;
}

void cp_runtime_start_pairing(cp_watch_runtime_t *rt,
                              uint16_t conn_handle,
                              uint32_t passkey,
                              int64_t now_ms)
{
    if (rt == NULL) return;
    rt->pairing_active = true;
    rt->pairing_conn_handle = conn_handle;
    rt->pairing_passkey = passkey % 1000000u;
    rt->show_comp_card = false;
    cp_runtime_wake(rt, now_ms);
    cp_runtime_schedule_haptic(rt, 1u, now_ms);
    rt->dirty = true;
}

void cp_runtime_clear_pairing(cp_watch_runtime_t *rt, int64_t now_ms)
{
    if (rt == NULL) return;
    if (rt->pairing_active) {
        rt->pairing_active = false;
        rt->pairing_conn_handle = 0u;
        rt->pairing_passkey = 0u;
        rt->last_activity_ms = now_ms;
        rt->dirty = true;
    }
}

cp_downlink_status_t cp_runtime_on_downlink(cp_watch_runtime_t *rt,
                                            const uint8_t *pkt,
                                            size_t pkt_len,
                                            bool link_secure,
                                            int64_t now_mono_ms,
                                            int64_t now_wall_ms,
                                            cp_downlink_msg_t *out_msg,
                                            bool *out_should_ack,
                                            uint32_t *out_ack_seq)
{
    if (out_should_ack != NULL) *out_should_ack = false;
    if (out_ack_seq != NULL) *out_ack_seq = 0u;
    if (rt == NULL || out_msg == NULL) return CP_DL_ERR_FRAME;

    cp_downlink_status_t st = cp_downlink_on_chunk(
        &rt->downlink, pkt, pkt_len, link_secure, now_mono_ms, now_wall_ms, out_msg);
    if (st != CP_DL_OK) return st;

    rt->show_comp_card = false;
    rt->timer_expired_alert = false;
    cp_runtime_wake(rt, now_mono_ms);
    rt->dirty = true;

    if (out_msg->type == CP_DL_SOMATIC) {
        cp_runtime_schedule_haptic(rt, out_msg->haptic, now_mono_ms);
        if (rt->has_active_tap) {
            if (out_should_ack != NULL) *out_should_ack = true;
            if (out_ack_seq != NULL) *out_ack_seq = rt->active_tap_seq;
            rt->has_active_tap = false;
            rt->active_tap_seq = 0u;
        }
    } else if (out_msg->type == CP_DL_REPLY && out_msg->is_final) {
        cp_runtime_schedule_haptic(rt, 1u, now_mono_ms);
        if (rt->has_active_tap) {
            if (out_should_ack != NULL) *out_should_ack = true;
            if (out_ack_seq != NULL) *out_ack_seq = rt->active_tap_seq;
            rt->has_active_tap = false;
            rt->active_tap_seq = 0u;
        }
    }
    return CP_DL_OK;
}

cp_comp_status_t cp_runtime_on_comp_chunk(cp_watch_runtime_t *rt,
                                          const uint8_t *pkt,
                                          size_t pkt_len,
                                          bool link_secure,
                                          int64_t now_mono_ms)
{
    if (rt == NULL) return CP_COMP_ERR_FRAME;
    cp_comp_status_t st = cp_comp_sync_on_chunk(&rt->comp_sync, &rt->comp_cache, pkt, pkt_len, link_secure, now_mono_ms);
    if (st == CP_COMP_OK) {
        if (rt->selected_comp_idx >= rt->comp_cache.count) {
            rt->selected_comp_idx = 0u;
        }
        rt->dirty = true;
    }
    return st;
}

bool cp_runtime_apply_local_reflex(cp_watch_runtime_t *rt,
                                   const cp_reflex_result_t *reflex,
                                   int64_t now_ms)
{
    if (rt == NULL || reflex == NULL || reflex->kind != CP_REFLEX_LOCAL_ONLY) return false;
    cp_runtime_wake(rt, now_ms);

    if (strcmp(reflex->local_cmd, "timer") == 0 && reflex->timer_seconds > 0u) {
        rt->timer_running = true;
        rt->timer_expired_alert = false;
        rt->timer_end_ms = now_ms + (int64_t)reflex->timer_seconds * 1000LL;
        rt->last_timer_displayed_sec = reflex->timer_seconds;
        rt->dirty = true;
        return true;
    }
    if (strcmp(reflex->local_cmd, "comp.next") == 0) {
        if (rt->comp_cache.count > 0u) {
            if (rt->show_comp_card) {
                rt->selected_comp_idx = (rt->selected_comp_idx + 1u) % rt->comp_cache.count;
            }
            rt->show_comp_card = true;
        } else {
            rt->show_comp_card = true;
        }
        rt->dirty = true;
        return true;
    }
    if (strcmp(reflex->local_cmd, "status") == 0 || strcmp(reflex->local_cmd, "battery") == 0) {
        rt->show_comp_card = false;
        rt->dirty = true;
        return true;
    }
    return false;
}

bool cp_runtime_tick(cp_watch_runtime_t *rt, int64_t now_ms)
{
    if (rt == NULL) return false;
    bool changed = false;

    /* Non-blocking haptic pulse state machine */
    if (rt->haptic_remaining > 0u && now_ms >= rt->haptic_deadline_ms) {
        if (rt->haptic_on) {
            rt->haptic_on = false;
            rt->haptic_remaining--;
            if (rt->haptic_remaining > 0u) {
                rt->haptic_deadline_ms = now_ms + CP_HAPTIC_OFF_MS;
            }
        } else {
            rt->haptic_on = true;
            rt->haptic_deadline_ms = now_ms + CP_HAPTIC_ON_MS;
        }
    }

    /* Local Tier-0 countdown timer */
    if (rt->timer_running) {
        if (now_ms >= rt->timer_end_ms) {
            rt->timer_running = false;
            rt->timer_expired_alert = true;
            rt->last_timer_displayed_sec = 0u;
            cp_runtime_wake(rt, now_ms);
            cp_runtime_schedule_haptic(rt, 3u, now_ms);
            rt->dirty = true;
            changed = true;
        } else {
            uint32_t rem_sec = (uint32_t)((rt->timer_end_ms - now_ms + 999LL) / 1000LL);
            if (rem_sec != rt->last_timer_displayed_sec) {
                rt->last_timer_displayed_sec = rem_sec;
                if (rt->screen_awake) {
                    rt->dirty = true;
                    changed = true;
                }
            }
        }
    }

    /* 8-second AMOLED sleep discipline (never sleep during pairing prompt) */
    if (rt->screen_awake && !rt->pairing_active &&
        now_ms >= rt->last_activity_ms &&
        (now_ms - rt->last_activity_ms) >= (int64_t)rt->sleep_timeout_ms) {
        rt->screen_awake = false;
        rt->dirty = true;
        changed = true;
    }

    return changed;
}

bool cp_runtime_consume_dirty(cp_watch_runtime_t *rt)
{
    if (rt == NULL) return false;
    bool was = rt->dirty;
    rt->dirty = false;
    return was;
}

/* ---- QMI8658 wrist-raise gesture filter ---- */
static int abs_i16(int16_t v)
{
    return v < 0 ? -(int)v : (int)v;
}

void cp_wrist_detect_init(cp_wrist_detector_t *det)
{
    if (det == NULL) return;
    memset(det, 0, sizeof(*det));
}

bool cp_wrist_detect_step(cp_wrist_detector_t *det,
                          int16_t ax_mg,
                          int16_t ay_mg,
                          int16_t az_mg,
                          int64_t now_ms)
{
    if (det == NULL) return false;
    int abs_x = abs_i16(ax_mg);
    int abs_y = abs_i16(ay_mg);

    /* Arm once watch is lowered / tilted away from viewing posture. */
    if (az_mg < 350 || (abs_x + abs_y) > 750) {
        det->armed = true;
        return false;
    }

    if (det->armed && az_mg >= 620 && abs_x < 550 && abs_y < 650) {
        if (det->has_fired && now_ms >= det->last_fire_ms &&
            (now_ms - det->last_fire_ms) < CP_WRIST_COOLDOWN_MS) {
            return false;
        }
        det->armed = false;
        det->has_fired = true;
        det->last_fire_ms = now_ms;
        return true;
    }
    return false;
}
