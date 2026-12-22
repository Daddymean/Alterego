/* Somatic HUD model + strict preview parser for phone-to-watch messages. SPDX-License-Identifier: MIT */
#include "hud_model.h"

#include <string.h>

void hud_model_init(hud_model_t * m)
{
    memset(m, 0, sizeof(*m));
    m->state = HUD_IDLE;
    m->phone_state = HUD_IDLE;
}

void hud_model_set_listening(hud_model_t * m)
{
    m->state = HUD_LISTENING;
    m->reply_visible = false;
    m->haptic = false;
}

void hud_model_reset_link(hud_model_t * m)
{
    uint32_t haptics = m->haptic_count;
    hud_model_init(m);
    m->haptic_count = haptics;
}

hud_apply_result_t hud_model_apply(hud_model_t * m, const hud_msg_t * msg)
{
    switch(msg->kind) {
        case HUD_MSG_STATE:
            m->phone_state = (hud_state_t)msg->wire_state;
            /* A new phone state replaces whatever reply is on screen. */
            m->reply_visible = false;
            m->haptic = false;
            m->state = m->phone_state;
            return HUD_APPLIED;
        case HUD_MSG_REPLY:
            /* Section 15 display rules: shown only if its turn is not older than the
             * currently shown reply turn and not already superseded. */
            if(m->have_superseded && msg->turn <= m->superseded_through) return HUD_IGNORED_SUPERSEDED;
            if(m->have_shown_turn && msg->turn < m->last_shown_turn) return HUD_IGNORED_STALE_TURN;
            m->reply_visible = true;
            m->reply_turn = msg->turn;
            m->reply_final = msg->final;
            memcpy(m->reply_text, msg->text, msg->text_len);
            m->reply_text[msg->text_len] = '\0';
            m->have_shown_turn = true;
            m->last_shown_turn = msg->turn;
            m->state = HUD_REPLYING;
            if(msg->final) {
                m->haptic = true; /* local haptic cue when a final reply is shown */
                m->haptic_count++;
            }
            else {
                m->haptic = false;
            }
            return HUD_APPLIED;
        case HUD_MSG_SUPERSEDE:
            /* Clears the shown reply when its turn is at most `turn`. */
            if(!m->have_superseded || msg->turn > m->superseded_through) {
                m->have_superseded = true;
                m->superseded_through = msg->turn;
            }
            if(m->reply_visible && m->reply_turn <= msg->turn) {
                m->reply_visible = false;
                m->haptic = false;
                m->state = m->phone_state;
            }
            return HUD_APPLIED;
        default:
            return HUD_APPLIED;
    }
}

const char * hud_state_name(hud_state_t s)
{
    switch(s) {
        case HUD_IDLE: return "idle";
        case HUD_LISTENING: return "listening";
        case HUD_THINKING: return "thinking";
        case HUD_REPLYING: return "replying";
        case HUD_READY: return "ready";
        default: return "?";
    }
}

const char * hud_parse_result_str(hud_parse_result_t r)
{
    switch(r) {
        case HUD_PARSE_OK: return "ok";
        case HUD_PARSE_ERR_JSON: return "invalid JSON";
        case HUD_PARSE_ERR_SCHEMA: return "schema violation";
        case HUD_PARSE_ERR_VALUE: return "invalid value";
        case HUD_PARSE_ERR_TOO_LARGE: return "envelope larger than 512 bytes";
        default: return "?";
    }
}

/* ---------------- strict JSON reader (preview subset) ---------------- */

typedef struct {
    const unsigned char * p;
    size_t n;
    size_t i;
    hud_parse_result_t err;
} jr_t;

static void jr_fail(jr_t * j, hud_parse_result_t e)
{
    if(j->err == HUD_PARSE_OK) j->err = e;
}

static void jr_ws(jr_t * j)
{
    while(j->i < j->n && (j->p[j->i] == ' ' || j->p[j->i] == '\t' || j->p[j->i] == '\n' || j->p[j->i] == '\r')) j->i++;
}

static bool jr_eat(jr_t * j, char c)
{
    jr_ws(j);
    if(j->i < j->n && j->p[j->i] == (unsigned char)c) { j->i++; return true; }
    return false;
}

/* Validate one UTF-8 sequence starting at i; returns its length or 0. */
static size_t utf8_len(const unsigned char * s, size_t avail)
{
    unsigned char c = s[0];
    if(c < 0x80) return 1;
    if(c >= 0xC2 && c <= 0xDF) {
        if(avail >= 2 && (s[1] & 0xC0) == 0x80) return 2;
        return 0;
    }
    if(c >= 0xE0 && c <= 0xEF && avail >= 3 && (s[2] & 0xC0) == 0x80) {
        unsigned char b = s[1];
        bool ok = (c == 0xE0) ? (b >= 0xA0 && b <= 0xBF) :
                  (c == 0xED) ? (b >= 0x80 && b <= 0x9F) : ((b & 0xC0) == 0x80);
        return ok ? 3 : 0;
    }
    if(c >= 0xF0 && c <= 0xF4 && avail >= 4 && (s[2] & 0xC0) == 0x80 && (s[3] & 0xC0) == 0x80) {
        unsigned char b = s[1];
        bool ok = (c == 0xF0) ? (b >= 0x90 && b <= 0xBF) :
                  (c == 0xF4) ? (b >= 0x80 && b <= 0x8F) : ((b & 0xC0) == 0x80);
        return ok ? 4 : 0;
    }
    return 0;
}

static bool valid_utf8(const unsigned char * s, size_t n)
{
    size_t i = 0;
    while(i < n) {
        size_t l = utf8_len(s + i, n - i);
        if(l == 0) return false;
        i += l;
    }
    return true;
}

static int hexval(unsigned char c)
{
    if(c >= '0' && c <= '9') return c - '0';
    if(c >= 'a' && c <= 'f') return c - 'a' + 10;
    if(c >= 'A' && c <= 'F') return c - 'A' + 10;
    return -1;
}

static bool jr_hex4(jr_t * j, uint32_t * out)
{
    if(j->n - j->i < 4) return false;
    uint32_t v = 0;
    for(int k = 0; k < 4; k++) {
        int h = hexval(j->p[j->i + k]);
        if(h < 0) return false;
        v = (v << 4) | (uint32_t)h;
    }
    j->i += 4;
    *out = v;
    return true;
}

static size_t put_cp(char * out, size_t cap, size_t len, uint32_t cp)
{
    unsigned char b[4];
    size_t l;
    if(cp < 0x80) { b[0] = (unsigned char)cp; l = 1; }
    else if(cp < 0x800) { b[0] = 0xC0 | (cp >> 6); b[1] = 0x80 | (cp & 0x3F); l = 2; }
    else if(cp < 0x10000) { b[0] = 0xE0 | (cp >> 12); b[1] = 0x80 | ((cp >> 6) & 0x3F); b[2] = 0x80 | (cp & 0x3F); l = 3; }
    else { b[0] = 0xF0 | (cp >> 18); b[1] = 0x80 | ((cp >> 12) & 0x3F); b[2] = 0x80 | ((cp >> 6) & 0x3F); b[3] = 0x80 | (cp & 0x3F); l = 4; }
    if(out && len + l <= cap) memcpy(out + len, b, l);
    return len + l;
}

/* Reads a JSON string. If out != NULL, decodes into out (capacity cap incl. NUL) and
 * counts code points in *cps. Rejects raw control chars, bad escapes, \u0000 and
 * unpaired surrogates. */
static bool jr_string(jr_t * j, char * out, size_t cap, size_t * out_len, size_t * cps)
{
    jr_ws(j);
    if(j->i >= j->n || j->p[j->i] != '"') { jr_fail(j, HUD_PARSE_ERR_JSON); return false; }
    j->i++;
    size_t len = 0, cp = 0;
    for(;;) {
        if(j->i >= j->n) { jr_fail(j, HUD_PARSE_ERR_JSON); return false; }
        unsigned char c = j->p[j->i];
        if(c == '"') { j->i++; break; }
        if(c < 0x20) { jr_fail(j, HUD_PARSE_ERR_JSON); return false; }
        if(c == '\\') {
            j->i++;
            if(j->i >= j->n) { jr_fail(j, HUD_PARSE_ERR_JSON); return false; }
            unsigned char e = j->p[j->i++];
            char simple = 0;
            switch(e) {
                case '"': simple = '"'; break;
                case '\\': simple = '\\'; break;
                case '/': simple = '/'; break;
                case 'b': simple = '\b'; break;
                case 'f': simple = '\f'; break;
                case 'n': simple = '\n'; break;
                case 'r': simple = '\r'; break;
                case 't': simple = '\t'; break;
                case 'u': {
                    uint32_t u;
                    if(!jr_hex4(j, &u)) { jr_fail(j, HUD_PARSE_ERR_JSON); return false; }
                    if(u == 0) { jr_fail(j, HUD_PARSE_ERR_JSON); return false; } /* escaped NUL */
                    if(u >= 0xD800 && u <= 0xDBFF) {
                        uint32_t lo;
                        if(j->n - j->i < 2 || j->p[j->i] != '\\' || j->p[j->i + 1] != 'u') { jr_fail(j, HUD_PARSE_ERR_JSON); return false; }
                        j->i += 2;
                        if(!jr_hex4(j, &lo) || lo < 0xDC00 || lo > 0xDFFF) { jr_fail(j, HUD_PARSE_ERR_JSON); return false; }
                        u = 0x10000 + ((u - 0xD800) << 10) + (lo - 0xDC00);
                    }
                    else if(u >= 0xDC00 && u <= 0xDFFF) { jr_fail(j, HUD_PARSE_ERR_JSON); return false; }
                    len = put_cp(out, cap ? cap - 1 : 0, len, u);
                    cp++;
                    continue;
                }
                default: jr_fail(j, HUD_PARSE_ERR_JSON); return false;
            }
            if(out && len + 1 < cap) out[len] = simple;
            len++;
            cp++;
            continue;
        }
        size_t l = utf8_len(j->p + j->i, j->n - j->i);
        if(l == 0) { jr_fail(j, HUD_PARSE_ERR_JSON); return false; }
        for(size_t k = 0; k < l; k++) {
            if(out && len + 1 < cap) out[len] = (char)j->p[j->i + k];
            len++;
        }
        j->i += l;
        cp++;
    }
    if(out && cap) out[len < cap ? len : cap - 1] = '\0';
    if(out_len) *out_len = len;
    if(cps) *cps = cp;
    return true;
}

/* Unsigned integer literal: no sign, no fraction, no exponent, no leading zeros. */
static bool jr_uint(jr_t * j, uint64_t * out)
{
    jr_ws(j);
    size_t start = j->i;
    if(j->i >= j->n || j->p[j->i] < '0' || j->p[j->i] > '9') {
        /* floats / negatives are schema-level type errors if they are numbers */
        if(j->i < j->n && (j->p[j->i] == '-' || j->p[j->i] == '+' || j->p[j->i] == '.')) jr_fail(j, HUD_PARSE_ERR_SCHEMA);
        else jr_fail(j, HUD_PARSE_ERR_JSON);
        return false;
    }
    uint64_t v = 0;
    while(j->i < j->n && j->p[j->i] >= '0' && j->p[j->i] <= '9') {
        if(v > (UINT64_MAX - 9) / 10) { jr_fail(j, HUD_PARSE_ERR_VALUE); return false; }
        v = v * 10 + (uint64_t)(j->p[j->i++] - '0');
    }
    if(j->i - start > 1 && j->p[start] == '0') { jr_fail(j, HUD_PARSE_ERR_JSON); return false; }
    if(j->i < j->n && (j->p[j->i] == '.' || j->p[j->i] == 'e' || j->p[j->i] == 'E')) { jr_fail(j, HUD_PARSE_ERR_SCHEMA); return false; }
    *out = v;
    return true;
}

static bool jr_bool(jr_t * j, bool * out)
{
    jr_ws(j);
    if(j->n - j->i >= 4 && memcmp(j->p + j->i, "true", 4) == 0) { j->i += 4; *out = true; return true; }
    if(j->n - j->i >= 5 && memcmp(j->p + j->i, "false", 5) == 0) { j->i += 5; *out = false; return true; }
    jr_fail(j, HUD_PARSE_ERR_SCHEMA);
    return false;
}

/* Skip any JSON value (used to reject unknown envelope keys cleanly is not needed:
 * unknown keys are errors). */

enum { K_V = 1, K_DEV, K_EP, K_SEQ, K_TS, K_TTL, K_TYPE, K_BODY };

static int envelope_key(const char * k)
{
    if(!strcmp(k, "v")) return K_V;
    if(!strcmp(k, "dev")) return K_DEV;
    if(!strcmp(k, "ep")) return K_EP;
    if(!strcmp(k, "seq")) return K_SEQ;
    if(!strcmp(k, "ts")) return K_TS;
    if(!strcmp(k, "ttl_ms")) return K_TTL;
    if(!strcmp(k, "type")) return K_TYPE;
    if(!strcmp(k, "body")) return K_BODY;
    return 0;
}

static bool parse_body(jr_t * j, hud_msg_t * out)
{
    if(!jr_eat(j, '{')) { jr_fail(j, j->err == HUD_PARSE_OK ? HUD_PARSE_ERR_SCHEMA : j->err); return false; }
    unsigned seen = 0;
    bool first = true;
    char key[16];
    for(;;) {
        jr_ws(j);
        if(jr_eat(j, '}')) break;
        if(!first && !jr_eat(j, ',')) { jr_fail(j, HUD_PARSE_ERR_JSON); return false; }
        first = false;
        size_t klen = 0;
        if(!jr_string(j, key, sizeof(key), &klen, NULL)) return false;
        if(klen >= sizeof(key)) key[sizeof(key) - 1] = '\0';
        if(!jr_eat(j, ':')) { jr_fail(j, HUD_PARSE_ERR_JSON); return false; }
        int bit = 0;
        if(out->kind == HUD_MSG_STATE && !strcmp(key, "state")) {
            char v[16]; size_t vl = 0;
            bit = 1;
            if(!jr_string(j, v, sizeof(v), &vl, NULL)) return false;
            if(vl >= sizeof(v)) { jr_fail(j, HUD_PARSE_ERR_VALUE); return false; }
            if(!strcmp(v, "idle")) out->wire_state = HUD_IDLE;
            else if(!strcmp(v, "thinking")) out->wire_state = HUD_THINKING;
            else if(!strcmp(v, "ready")) out->wire_state = HUD_READY;
            else { jr_fail(j, HUD_PARSE_ERR_VALUE); return false; }
        }
        else if(out->kind != HUD_MSG_STATE && !strcmp(key, "turn")) {
            uint64_t t;
            bit = 1;
            if(!jr_uint(j, &t)) return false;
            if(t > 0xFFFFFFFFull) { jr_fail(j, HUD_PARSE_ERR_VALUE); return false; }
            out->turn = (uint32_t)t;
        }
        else if(out->kind == HUD_MSG_REPLY && !strcmp(key, "text")) {
            size_t cps = 0;
            bit = 2;
            if(!jr_string(j, out->text, sizeof(out->text), &out->text_len, &cps)) return false;
            if(cps > HUD_REPLY_MAX_CP || out->text_len > HUD_REPLY_MAX_BYTES) { jr_fail(j, HUD_PARSE_ERR_VALUE); return false; }
        }
        else if(out->kind == HUD_MSG_REPLY && !strcmp(key, "final")) {
            bit = 4;
            if(!jr_bool(j, &out->final)) return false;
        }
        else {
            jr_fail(j, HUD_PARSE_ERR_SCHEMA); /* unknown key for this type */
            return false;
        }
        if(seen & (unsigned)bit) { jr_fail(j, HUD_PARSE_ERR_SCHEMA); return false; }
        seen |= (unsigned)bit;
    }
    unsigned need = out->kind == HUD_MSG_STATE ? 1 : out->kind == HUD_MSG_REPLY ? 7 : 1;
    if(seen != need) { jr_fail(j, HUD_PARSE_ERR_SCHEMA); return false; }
    return true;
}

hud_parse_result_t hud_parse_message(const char * json, size_t len, hud_msg_t * out)
{
    memset(out, 0, sizeof(*out));
    if(len > HUD_ENVELOPE_MAX_BYTES) return HUD_PARSE_ERR_TOO_LARGE;
    jr_t j = { (const unsigned char *)json, len, 0, HUD_PARSE_OK };
    if(!valid_utf8(j.p, j.n)) return HUD_PARSE_ERR_JSON;
    if(!jr_eat(&j, '{')) return HUD_PARSE_ERR_JSON;

    unsigned seen = 0;
    bool first = true;
    char key[16];
    char type[16];
    size_t type_len = 0;
    bool have_type = false, have_body = false;
    size_t body_start = 0;

    for(;;) {
        jr_ws(&j);
        if(jr_eat(&j, '}')) break;
        if(!first && !jr_eat(&j, ',')) return HUD_PARSE_ERR_JSON;
        first = false;
        size_t klen = 0;
        if(!jr_string(&j, key, sizeof(key), &klen, NULL)) return j.err;
        if(klen >= sizeof(key)) return HUD_PARSE_ERR_SCHEMA;
        if(!jr_eat(&j, ':')) return HUD_PARSE_ERR_JSON;
        int k = envelope_key(key);
        if(k == 0) return HUD_PARSE_ERR_SCHEMA;
        if(seen & (1u << k)) return HUD_PARSE_ERR_SCHEMA;
        seen |= 1u << k;
        uint64_t u;
        switch(k) {
            case K_V:
                if(!jr_uint(&j, &u)) return j.err;
                if(u != 1) return HUD_PARSE_ERR_VALUE;
                break;
            case K_DEV: {
                char dev[64];
                if(!jr_string(&j, dev, sizeof(dev), NULL, NULL)) return j.err;
                break;
            }
            case K_EP:
            case K_SEQ:
            case K_TS:
            case K_TTL:
                if(!jr_uint(&j, &u)) return j.err;
                break;
            case K_TYPE:
                if(!jr_string(&j, type, sizeof(type), &type_len, NULL)) return j.err;
                have_type = true;
                break;
            case K_BODY:
                jr_ws(&j);
                body_start = j.i;
                have_body = true;
                /* body is parsed after type is known; skip it structurally by parsing later.
                 * Require body to be the last thing we defer: scan balanced braces. */
                {
                    if(j.i >= j.n || j.p[j.i] != '{') return HUD_PARSE_ERR_SCHEMA;
                    int depth = 0; bool instr = false;
                    for(; j.i < j.n; j.i++) {
                        unsigned char c = j.p[j.i];
                        if(instr) {
                            if(c == '\\') j.i++;
                            else if(c == '"') instr = false;
                            continue;
                        }
                        if(c == '"') instr = true;
                        else if(c == '{' || c == '[') depth++;
                        else if(c == '}' || c == ']') { depth--; if(depth == 0) { j.i++; break; } }
                    }
                    if(depth != 0) return HUD_PARSE_ERR_JSON;
                }
                break;
        }
    }
    jr_ws(&j);
    if(j.i != j.n) return HUD_PARSE_ERR_JSON; /* trailing garbage */
    if(!have_type || !have_body) return HUD_PARSE_ERR_SCHEMA;
    if(type_len >= sizeof(type)) return HUD_PARSE_ERR_SCHEMA;
    if(!strcmp(type, "state")) out->kind = HUD_MSG_STATE;
    else if(!strcmp(type, "reply")) out->kind = HUD_MSG_REPLY;
    else if(!strcmp(type, "supersede")) out->kind = HUD_MSG_SUPERSEDE;
    else return HUD_PARSE_ERR_SCHEMA;

    jr_t b = { j.p, j.n, body_start, HUD_PARSE_OK };
    if(!parse_body(&b, out)) return b.err == HUD_PARSE_OK ? HUD_PARSE_ERR_SCHEMA : b.err;
    jr_ws(&b);
    /* parse_body stops right after its closing brace */
    return HUD_PARSE_OK;
}
