/*
 * Companion Protocol v1 — phone-to-watch messages (receiver side, portable C11).
 * See companion_downlink.h. SPDX-License-Identifier: Apache-2.0
 */
#include "companion_downlink.h"

#include <string.h>

#define CP_RX_FRAME_TIMEOUT_MS 2000
#define CP_KEY_MAX 16

/* ------------------------------------------------------------------ */
/* Strict JSON reader over the raw UTF-8 bytes                          */
/* ------------------------------------------------------------------ */

typedef enum { JV_STR, JV_INT, JV_BOOL, JV_OBJ, JV_OTHER } jv_kind_t;

typedef struct {
    jv_kind_t kind;
    const uint8_t *start; /* STR: first byte inside the quotes; OBJ: first byte of '{' */
    size_t len;           /* STR: raw length; OBJ: span length including braces */
    bool escaped;         /* STR */
    int64_t num;          /* INT */
    bool bval;            /* BOOL */
} jv_t;

typedef struct {
    char key[CP_KEY_MAX]; /* decoded key, NUL-terminated; "" if longer than CP_KEY_MAX-1 */
    jv_t val;
} field_t;

#define CP_MAX_FIELDS 24

/* Parser field arrays live in static storage, not on the NimBLE host task stack (4 KiB).
 * cp_down_decode is not re-entrant; the firmware calls it only from the NimBLE host task
 * under the downlink mutex, and host tests are single-threaded. */
typedef struct {
    field_t top[CP_MAX_FIELDS];
    field_t body[CP_MAX_FIELDS];
    field_t tmp[CP_MAX_FIELDS]; /* jr_value scan of a nested object */
    char text[CP_DOWN_MAX_TEXT_BYTES];
} cp_down_workspace_t;
static cp_down_workspace_t s_ws;

typedef struct {
    const uint8_t *s;
    size_t n;
    size_t p;
    cp_down_status_t err;
} jr_t;

static bool jr_fail(jr_t *r, cp_down_status_t e)
{
    if (r->err == CP_DOWN_OK) r->err = e;
    return false;
}

static void jr_ws(jr_t *r)
{
    while (r->p < r->n) {
        uint8_t c = r->s[r->p];
        if (c == ' ' || c == '\t' || c == '\r' || c == '\n') {
            r->p++;
        } else {
            break;
        }
    }
}

static int jr_peek(const jr_t *r)
{
    return r->p < r->n ? (int)r->s[r->p] : -1;
}

static bool utf8_valid(const uint8_t *s, size_t n)
{
    size_t i = 0;
    while (i < n) {
        uint8_t c = s[i];
        size_t need;
        uint32_t cp;
        if (c < 0x80) {
            i++;
            continue;
        } else if ((c & 0xE0) == 0xC0) {
            need = 1;
            cp = c & 0x1Fu;
            if (c < 0xC2) return false;
        } else if ((c & 0xF0) == 0xE0) {
            need = 2;
            cp = c & 0x0Fu;
        } else if ((c & 0xF8) == 0xF0) {
            need = 3;
            cp = c & 0x07u;
        } else {
            return false;
        }
        if (i + need >= n) return false;
        for (size_t k = 1; k <= need; k++) {
            uint8_t cc = s[i + k];
            if ((cc & 0xC0) != 0x80) return false;
            cp = (cp << 6) | (cc & 0x3Fu);
        }
        if (need == 2 && cp < 0x800) return false;
        if (need == 3 && cp < 0x10000) return false;
        if (cp > 0x10FFFF || (cp >= 0xD800 && cp <= 0xDFFF)) return false;
        i += need + 1;
    }
    return true;
}

static int hexval(uint8_t c)
{
    if (c >= '0' && c <= '9') return c - '0';
    if (c >= 'a' && c <= 'f') return c - 'a' + 10;
    if (c >= 'A' && c <= 'F') return c - 'A' + 10;
    return -1;
}

static bool jr_string(jr_t *r, jv_t *out)
{
    if (jr_peek(r) != '"') return jr_fail(r, CP_DOWN_ERR_JSON);
    r->p++;
    size_t start = r->p;
    bool escaped = false;
    while (r->p < r->n) {
        uint8_t c = r->s[r->p++];
        if (c == '"') {
            out->kind = JV_STR;
            out->start = r->s + start;
            out->len = r->p - 1 - start;
            out->escaped = escaped;
            return true;
        }
        if (c == '\\') {
            escaped = true;
            if (r->p >= r->n) return jr_fail(r, CP_DOWN_ERR_JSON);
            uint8_t e = r->s[r->p++];
            switch (e) {
            case '"': case '\\': case '/': case 'b': case 'f': case 'n': case 'r': case 't':
                break;
            case 'u':
                if (r->p + 4 > r->n) return jr_fail(r, CP_DOWN_ERR_JSON);
                for (int k = 0; k < 4; k++) {
                    if (hexval(r->s[r->p + (size_t)k]) < 0) return jr_fail(r, CP_DOWN_ERR_JSON);
                }
                r->p += 4;
                break;
            default:
                return jr_fail(r, CP_DOWN_ERR_JSON);
            }
        } else if (c < 0x20) {
            return jr_fail(r, CP_DOWN_ERR_JSON);
        }
    }
    return jr_fail(r, CP_DOWN_ERR_JSON);
}

static size_t put_utf8(uint32_t cp, char *buf, size_t cap, size_t o)
{
    if (cp < 0x80) {
        if (o + 1 > cap) return SIZE_MAX;
        buf[o++] = (char)cp;
    } else if (cp < 0x800) {
        if (o + 2 > cap) return SIZE_MAX;
        buf[o++] = (char)(0xC0 | (cp >> 6));
        buf[o++] = (char)(0x80 | (cp & 0x3F));
    } else if (cp < 0x10000) {
        if (o + 3 > cap) return SIZE_MAX;
        buf[o++] = (char)(0xE0 | (cp >> 12));
        buf[o++] = (char)(0x80 | ((cp >> 6) & 0x3F));
        buf[o++] = (char)(0x80 | (cp & 0x3F));
    } else {
        if (o + 4 > cap) return SIZE_MAX;
        buf[o++] = (char)(0xF0 | (cp >> 18));
        buf[o++] = (char)(0x80 | ((cp >> 12) & 0x3F));
        buf[o++] = (char)(0x80 | ((cp >> 6) & 0x3F));
        buf[o++] = (char)(0x80 | (cp & 0x3F));
    }
    return o;
}

/*
 * Decodes a parsed string (escapes resolved) into buf. Returns the byte length, or -1 if it
 * does not fit. *codepoints receives the Unicode code point count; a surrogate pair counts
 * as one code point, and an unpaired surrogate counts as one (it is written as U+FFFD-free
 * raw 3-byte CESU form? no) — unpaired surrogates are written as the UTF-8 encoding of
 * U+FFFD to stay valid UTF-8.
 */
static int decode_string(const jv_t *v, char *buf, size_t cap, uint32_t *codepoints)
{
    size_t o = 0;
    uint32_t cps = 0;
    size_t i = 0;
    while (i < v->len) {
        uint32_t cp;
        uint8_t c = v->start[i];
        if (c != '\\') {
            /* copy one UTF-8 sequence */
            size_t seq = c < 0x80 ? 1 : ((c & 0xE0) == 0xC0 ? 2 : ((c & 0xF0) == 0xE0 ? 3 : 4));
            if (o + seq > cap) return -1;
            if (c == 0) return -2;
            memcpy(buf + o, v->start + i, seq);
            o += seq;
            i += seq;
            cps++;
            continue;
        }
        uint8_t e = v->start[i + 1];
        i += 2;
        switch (e) {
        case 'b': cp = '\b'; break;
        case 'f': cp = '\f'; break;
        case 'n': cp = '\n'; break;
        case 'r': cp = '\r'; break;
        case 't': cp = '\t'; break;
        case 'u': {
            cp = 0;
            for (int k = 0; k < 4; k++) cp = (cp << 4) | (uint32_t)hexval(v->start[i + (size_t)k]);
            i += 4;
            if (cp == 0) return -2; /* \u0000 */
            if (cp >= 0xD800 && cp <= 0xDBFF) {
                if (i + 6 <= v->len && v->start[i] == '\\' && v->start[i + 1] == 'u') {
                    uint32_t lo = 0;
                    bool ok = true;
                    for (int k = 0; k < 4; k++) {
                        int h = hexval(v->start[i + 2 + (size_t)k]);
                        if (h < 0) ok = false;
                        lo = (lo << 4) | (uint32_t)(h < 0 ? 0 : h);
                    }
                    if (ok && lo >= 0xDC00 && lo <= 0xDFFF) {
                        cp = 0x10000 + ((cp - 0xD800) << 10) + (lo - 0xDC00);
                        i += 6;
                    } else {
                        return -2; /* unpaired high surrogate */
                    }
                } else {
                    return -2; /* unpaired high surrogate */
                }
            } else if (cp >= 0xDC00 && cp <= 0xDFFF) {
                return -2; /* unpaired low surrogate */
            }
            break;
        }
        default: cp = e; break; /* " \ / */
        }
        size_t no = put_utf8(cp, buf, cap, o);
        if (no == SIZE_MAX) return -1;
        o = no;
        cps++;
    }
    if (codepoints) *codepoints = cps;
    return (int)o;
}

static bool jr_literal(jr_t *r, const char *lit)
{
    size_t l = strlen(lit);
    if (r->p + l > r->n || memcmp(r->s + r->p, lit, l) != 0) return jr_fail(r, CP_DOWN_ERR_JSON);
    r->p += l;
    return true;
}

static bool jr_value(jr_t *r, int depth, jv_t *out);
static bool jr_object(jr_t *r, int depth, field_t *fields, size_t *count);

static bool is_top_key(const char *k)
{
    static const char *allowed[] = {"v", "dev", "ep", "seq", "ts", "ttl_ms", "type", "body"};
    for (size_t i = 0; i < sizeof(allowed) / sizeof(allowed[0]); i++) {
        if (strcmp(k, allowed[i]) == 0) return true;
    }
    return false;
}

/* depth 0 = root, depth 1 = body. */
static bool jr_object(jr_t *r, int depth, field_t *fields, size_t *count)
{
    if (depth > 1) return jr_fail(r, CP_DOWN_ERR_JSON);
    if (jr_peek(r) != '{') return jr_fail(r, CP_DOWN_ERR_JSON);
    r->p++;
    *count = 0;
    jr_ws(r);
    if (jr_peek(r) == '}') {
        r->p++;
        return true;
    }
    for (;;) {
        jr_ws(r);
        jv_t key;
        if (!jr_string(r, &key)) return false;
        char kbuf[CP_KEY_MAX];
        int klen = decode_string(&key, kbuf, sizeof(kbuf) - 1, NULL);
        if (klen == -2) return jr_fail(r, CP_DOWN_ERR_JSON);
        if (klen < 0) klen = 0, kbuf[0] = '\0'; /* too long to be any known key */
        else kbuf[klen] = '\0';
        /* Embedded NUL in a key cannot match a known key; treat as unknown name. */
        if (memchr(kbuf, '\0', (size_t)klen) != NULL) kbuf[0] = '\0';
        if (depth == 0 && !is_top_key(kbuf)) return jr_fail(r, CP_DOWN_ERR_UNKNOWN_FIELD);
        if (*count >= CP_MAX_FIELDS) return jr_fail(r, CP_DOWN_ERR_UNKNOWN_FIELD);
        strcpy(fields[*count].key, kbuf);
        jr_ws(r);
        if (jr_peek(r) != ':') return jr_fail(r, CP_DOWN_ERR_JSON);
        r->p++;
        jr_ws(r);
        if (!jr_value(r, depth + 1, &fields[*count].val)) return false;
        (*count)++;
        jr_ws(r);
        int c = jr_peek(r);
        if (c == ',') {
            r->p++;
            continue;
        }
        if (c == '}') {
            r->p++;
            return true;
        }
        return jr_fail(r, CP_DOWN_ERR_JSON);
    }
}

static bool jr_value(jr_t *r, int depth, jv_t *out)
{
    int c = jr_peek(r);
    memset(out, 0, sizeof(*out));
    if (c < 0) return jr_fail(r, CP_DOWN_ERR_JSON);
    if (c == '"') return jr_string(r, out);
    if (c == '{') {
        if (depth > 1) return jr_fail(r, CP_DOWN_ERR_JSON);
        size_t count = 0;
        out->kind = JV_OBJ;
        out->start = r->s + r->p;
        if (!jr_object(r, depth, s_ws.tmp, &count)) return false;
        out->len = (size_t)(r->s + r->p - out->start);
        return true;
    }
    if (c == '-' || (c >= '0' && c <= '9')) {
        size_t start = r->p;
        bool neg = c == '-';
        if (neg) r->p++;
        size_t digits = r->p;
        int first = jr_peek(r);
        if (first == '0') {
            r->p++;
            int next = jr_peek(r);
            if (next >= '0' && next <= '9') return jr_fail(r, CP_DOWN_ERR_JSON);
        } else if (first >= '1' && first <= '9') {
            while (r->p < r->n && r->s[r->p] >= '0' && r->s[r->p] <= '9') r->p++;
        } else {
            return jr_fail(r, CP_DOWN_ERR_JSON);
        }
        if (r->p == digits) return jr_fail(r, CP_DOWN_ERR_JSON);
        int after = jr_peek(r);
        if (after == '.' || after == 'e' || after == 'E') return jr_fail(r, CP_DOWN_ERR_TYPE);
        uint64_t acc = 0;
        bool overflow = false;
        for (size_t i = neg ? start + 1 : start; i < r->p; i++) {
            uint64_t d = (uint64_t)(r->s[i] - '0');
            if (acc > (UINT64_MAX - d) / 10) {
                overflow = true;
                break;
            }
            acc = acc * 10 + d;
        }
        if (overflow) return jr_fail(r, CP_DOWN_ERR_TYPE);
        if (neg) {
            if (acc > (uint64_t)INT64_MAX + 1u) return jr_fail(r, CP_DOWN_ERR_TYPE);
            out->num = acc == (uint64_t)INT64_MAX + 1u ? INT64_MIN : -(int64_t)acc;
        } else {
            if (acc > (uint64_t)INT64_MAX) return jr_fail(r, CP_DOWN_ERR_TYPE);
            out->num = (int64_t)acc;
        }
        out->kind = JV_INT;
        return true;
    }
    if (c == 't') {
        if (!jr_literal(r, "true")) return false;
        out->kind = JV_BOOL;
        out->bval = true;
        return true;
    }
    if (c == 'f') {
        if (!jr_literal(r, "false")) return false;
        out->kind = JV_BOOL;
        out->bval = false;
        return true;
    }
    if (c == 'n') {
        if (!jr_literal(r, "null")) return false;
        out->kind = JV_OTHER;
        return true;
    }
    if (c == '[') return jr_fail(r, CP_DOWN_ERR_TYPE);
    return jr_fail(r, CP_DOWN_ERR_JSON);
}

static const field_t *find_field(const field_t *f, size_t n, const char *k)
{
    for (size_t i = 0; i < n; i++) {
        if (strcmp(f[i].key, k) == 0) return &f[i];
    }
    return NULL;
}

static bool has_duplicate(const field_t *f, size_t n)
{
    for (size_t i = 0; i < n; i++) {
        for (size_t j = i + 1; j < n; j++) {
            if (strcmp(f[i].key, f[j].key) == 0 && f[i].key[0] != '\0') return true;
            /* two over-long keys both stored as "" — they are unknown body keys; harmless */
        }
    }
    return false;
}

static bool u32_field(const field_t *f, uint32_t *out)
{
    if (f == NULL || f->val.kind != JV_INT) return false;
    if (f->val.num < 0 || f->val.num > (int64_t)CP_UINT32_MAX) return false;
    *out = (uint32_t)f->val.num;
    return true;
}

cp_down_status_t cp_down_decode(const uint8_t *json, size_t len, char *text_scratch,
                                size_t scratch_cap, cp_down_msg_t *out)
{
    if (json == NULL || out == NULL || text_scratch == NULL) return CP_DOWN_ERR_JSON;
    if (len == 0) return CP_DOWN_ERR_JSON;
    if (len > CP_MAX_ENVELOPE_BYTES) return CP_DOWN_ERR_OVERSIZE;
    if (!utf8_valid(json, len)) return CP_DOWN_ERR_UTF8;
    memset(out, 0, sizeof(*out));

    jr_t r = {.s = json, .n = len, .p = 0, .err = CP_DOWN_OK};
    field_t *top = s_ws.top;
    size_t ntop = 0;
    jr_ws(&r);
    if (!jr_object(&r, 0, top, &ntop)) return r.err;
    jr_ws(&r);
    if (r.p != r.n) return CP_DOWN_ERR_JSON;
    if (has_duplicate(top, ntop)) return CP_DOWN_ERR_DUPLICATE_FIELD;

    const field_t *fv = find_field(top, ntop, "v");
    const field_t *fdev = find_field(top, ntop, "dev");
    const field_t *fep = find_field(top, ntop, "ep");
    const field_t *fseq = find_field(top, ntop, "seq");
    const field_t *fts = find_field(top, ntop, "ts");
    const field_t *fttl = find_field(top, ntop, "ttl_ms");
    const field_t *ftype = find_field(top, ntop, "type");
    const field_t *fbody = find_field(top, ntop, "body");
    if (fv == NULL || fdev == NULL || fep == NULL || fseq == NULL || fts == NULL || fttl == NULL ||
        ftype == NULL || fbody == NULL) {
        return CP_DOWN_ERR_MISSING_FIELD;
    }
    if (fv->val.kind != JV_INT) return CP_DOWN_ERR_TYPE;
    if (fv->val.num != (int64_t)CP_SCHEMA_VERSION) return CP_DOWN_ERR_RANGE;
    if (fdev->val.kind != JV_STR) return CP_DOWN_ERR_TYPE;

    /* dev: must be plain (no escapes needed for the allowed charset) and valid. */
    char dev[CP_MAX_DEVICE_ID_LEN + 2];
    int dlen = decode_string(&fdev->val, dev, sizeof(dev) - 1, NULL);
    if (dlen < 0) return CP_DOWN_ERR_RANGE;
    dev[dlen] = '\0';
    if (memchr(dev, '\0', (size_t)dlen) != NULL || !cp_is_valid_device_id(dev)) return CP_DOWN_ERR_RANGE;
    memcpy(out->device_id_buf, dev, (size_t)dlen + 1);
    out->device_id = out->device_id_buf;
    out->device_id_len = (uint8_t)dlen;

    if (!u32_field(fep, &out->epoch) || !u32_field(fseq, &out->seq)) {
        return (fep->val.kind != JV_INT || fseq->val.kind != JV_INT) ? CP_DOWN_ERR_TYPE : CP_DOWN_ERR_RANGE;
    }
    if (fts->val.kind != JV_INT) return CP_DOWN_ERR_TYPE;
    if (fts->val.num < 0) return CP_DOWN_ERR_RANGE;
    out->timestamp_ms = fts->val.num;
    uint32_t ttl;
    if (fttl->val.kind != JV_INT) return CP_DOWN_ERR_TYPE;
    if (!u32_field(fttl, &ttl) || ttl < 1 || ttl > CP_MAX_TTL_MS) return CP_DOWN_ERR_RANGE;
    out->ttl_ms = ttl;
    if (ftype->val.kind != JV_STR) return CP_DOWN_ERR_TYPE;
    char type[16];
    int tlen = decode_string(&ftype->val, type, sizeof(type) - 1, NULL);
    if (tlen < 0) return CP_DOWN_ERR_UNKNOWN_TYPE;
    type[tlen] = '\0';
    if (strcmp(type, "state") == 0) out->type = CP_DOWN_STATE;
    else if (strcmp(type, "reply") == 0) out->type = CP_DOWN_REPLY;
    else if (strcmp(type, "supersede") == 0) out->type = CP_DOWN_SUPERSEDE;
    else return CP_DOWN_ERR_UNKNOWN_TYPE;

    if (fbody->val.kind != JV_OBJ) return CP_DOWN_ERR_TYPE;
    jr_t b = {.s = fbody->val.start, .n = fbody->val.len, .p = 0, .err = CP_DOWN_OK};
    field_t *body = s_ws.body;
    size_t nbody = 0;
    if (!jr_object(&b, 1, body, &nbody)) return b.err;
    if (has_duplicate(body, nbody)) return CP_DOWN_ERR_DUPLICATE_FIELD;

    if (out->type == CP_DOWN_STATE) {
        for (size_t i = 0; i < nbody; i++) {
            if (strcmp(body[i].key, "state") != 0) return CP_DOWN_ERR_UNKNOWN_FIELD;
        }
        const field_t *fs = find_field(body, nbody, "state");
        if (fs == NULL) return CP_DOWN_ERR_MISSING_FIELD;
        if (fs->val.kind != JV_STR) return CP_DOWN_ERR_TYPE;
        char st[16];
        int sl = decode_string(&fs->val, st, sizeof(st) - 1, NULL);
        if (sl < 0) return CP_DOWN_ERR_RANGE;
        st[sl] = '\0';
        if (strcmp(st, "idle") == 0) out->state = CP_PHONE_IDLE;
        else if (strcmp(st, "thinking") == 0) out->state = CP_PHONE_THINKING;
        else if (strcmp(st, "ready") == 0) out->state = CP_PHONE_READY;
        else return CP_DOWN_ERR_RANGE;
        return CP_DOWN_OK;
    }
    if (out->type == CP_DOWN_SUPERSEDE) {
        for (size_t i = 0; i < nbody; i++) {
            if (strcmp(body[i].key, "turn") != 0) return CP_DOWN_ERR_UNKNOWN_FIELD;
        }
        const field_t *ft = find_field(body, nbody, "turn");
        if (ft == NULL) return CP_DOWN_ERR_MISSING_FIELD;
        if (ft->val.kind != JV_INT) return CP_DOWN_ERR_TYPE;
        if (!u32_field(ft, &out->turn)) return CP_DOWN_ERR_RANGE;
        return CP_DOWN_OK;
    }
    /* reply */
    for (size_t i = 0; i < nbody; i++) {
        const char *k = body[i].key;
        if (strcmp(k, "turn") != 0 && strcmp(k, "text") != 0 && strcmp(k, "final") != 0) {
            return CP_DOWN_ERR_UNKNOWN_FIELD;
        }
    }
    const field_t *ft = find_field(body, nbody, "turn");
    const field_t *fx = find_field(body, nbody, "text");
    const field_t *ff = find_field(body, nbody, "final");
    if (ft == NULL || fx == NULL || ff == NULL) return CP_DOWN_ERR_MISSING_FIELD;
    if (ft->val.kind != JV_INT || fx->val.kind != JV_STR || ff->val.kind != JV_BOOL) return CP_DOWN_ERR_TYPE;
    if (!u32_field(ft, &out->turn)) return CP_DOWN_ERR_RANGE;
    uint32_t cps = 0;
    int xlen = decode_string(&fx->val, text_scratch, scratch_cap, &cps);
    if (xlen < 0) return CP_DOWN_ERR_TEXT_TOO_LONG;
    if (cps > CP_DOWN_MAX_TEXT_CODEPOINTS) return CP_DOWN_ERR_TEXT_TOO_LONG;
    out->text = text_scratch;
    out->text_len = (uint16_t)xlen;
    out->text_codepoints = (uint16_t)cps;
    out->final = ff->val.bval;
    return CP_DOWN_OK;
}

/* ------------------------------------------------------------------ */
/* Reassembly of GATT writes                                           */
/* ------------------------------------------------------------------ */

void cp_rx_assembler_init(cp_rx_assembler_t *a)
{
    cp_rx_assembler_reset(a);
}

void cp_rx_assembler_reset(cp_rx_assembler_t *a)
{
    if (a == NULL) return;
    a->active_frame_id = -1;
    a->expected_total = 0;
    a->next_index = 0;
    a->started_at_ms = 0;
    a->buffered = 0;
}

cp_rx_result_t cp_rx_assembler_feed(cp_rx_assembler_t *a, const uint8_t *packet, size_t len,
                                    int64_t now_mono_ms, const uint8_t **out, size_t *out_len)
{
    if (a == NULL || out == NULL || out_len == NULL) return CP_RX_ERR_TOO_SHORT;
    if (packet == NULL || len <= CP_FRAME_HEADER_BYTES) {
        cp_rx_assembler_reset(a); /* malformed: discard any partial frame */
        return CP_RX_ERR_TOO_SHORT;
    }
    if (len > CP_FRAME_HEADER_BYTES + CP_MAX_ENVELOPE_BYTES) {
        cp_rx_assembler_reset(a);
        return CP_RX_ERR_TOO_LARGE;
    }
    if (packet[0] != CP_FRAME_MAGIC_V1) {
        cp_rx_assembler_reset(a);
        return CP_RX_ERR_MAGIC;
    }
    uint8_t frame_id = packet[1];
    uint8_t idx = packet[2];
    uint8_t total = packet[3];
    size_t data_len = len - CP_FRAME_HEADER_BYTES;
    if (total < 1 || total > CP_MAX_CHUNKS || idx >= total) {
        cp_rx_assembler_reset(a);
        return CP_RX_ERR_CHUNK_HEADER;
    }

    if (a->active_frame_id >= 0 &&
        (now_mono_ms < a->started_at_ms || now_mono_ms - a->started_at_ms > CP_RX_FRAME_TIMEOUT_MS)) {
        cp_rx_assembler_reset(a);
    }

    if (total == 1) {
        cp_rx_assembler_reset(a);
        memcpy(a->buffer, packet + CP_FRAME_HEADER_BYTES, data_len);
        *out = a->buffer;
        *out_len = data_len;
        return CP_RX_COMPLETE;
    }
    if (idx == 0) {
        cp_rx_assembler_reset(a);
        memcpy(a->buffer, packet + CP_FRAME_HEADER_BYTES, data_len);
        a->active_frame_id = frame_id;
        a->expected_total = total;
        a->next_index = 1;
        a->started_at_ms = now_mono_ms;
        a->buffered = data_len;
        return CP_RX_INCOMPLETE;
    }
    if (a->active_frame_id != (int)frame_id || a->expected_total != total) {
        cp_rx_assembler_reset(a);
        return CP_RX_ERR_FRAME_MISMATCH;
    }
    if (idx != a->next_index) {
        cp_rx_assembler_reset(a);
        return CP_RX_ERR_UNEXPECTED_INDEX;
    }
    if (a->buffered + data_len > CP_MAX_ENVELOPE_BYTES) {
        cp_rx_assembler_reset(a);
        return CP_RX_ERR_PAYLOAD_TOO_LARGE;
    }
    memcpy(a->buffer + a->buffered, packet + CP_FRAME_HEADER_BYTES, data_len);
    a->buffered += data_len;
    a->next_index++;
    if (a->next_index == a->expected_total) {
        *out = a->buffer;
        *out_len = a->buffered;
        cp_rx_assembler_reset(a); /* buffer contents stay valid until the next feed */
        return CP_RX_COMPLETE;
    }
    return CP_RX_INCOMPLETE;
}

/* ------------------------------------------------------------------ */
/* Ordering / freshness                                                */
/* ------------------------------------------------------------------ */

#define CP_DOWN_MAX_FUTURE_SKEW_MS 2000

void cp_down_rx_init(cp_down_rx_state_t *s)
{
    cp_down_rx_reset(s);
}

void cp_down_rx_reset(cp_down_rx_state_t *s)
{
    if (s == NULL) return;
    memset(s, 0, sizeof(*s));
}

cp_down_decision_t cp_down_rx_check(cp_down_rx_state_t *s, const cp_down_msg_t *m, const char *watch_device_id,
                                    bool link_secured, int64_t received_mono_ms, int64_t now_mono_ms,
                                    int64_t watch_wall_ms)
{
    if (s == NULL || m == NULL) return CP_DOWN_DROP_DEVICE;
    if (!link_secured) return CP_DOWN_DROP_UNSECURED;
    if (watch_device_id == NULL || strcmp(m->device_id, watch_device_id) != 0) return CP_DOWN_DROP_DEVICE;
    if (s->have_epoch) {
        if (m->epoch < s->epoch) return CP_DOWN_DROP_OLD_EPOCH;
        if (m->epoch == s->epoch && s->have_seq) {
            if (m->seq == s->last_seq) return CP_DOWN_DROP_DUPLICATE;
            if (m->seq < s->last_seq) return CP_DOWN_DROP_OUT_OF_ORDER;
        }
    }
    if (watch_wall_ms > 0 && m->timestamp_ms - watch_wall_ms > CP_DOWN_MAX_FUTURE_SKEW_MS) {
        return CP_DOWN_DROP_FUTURE;
    }
    /* TTL: age from receipt of the first chunk, on the watch monotonic clock; age == ttl is valid. */
    if (now_mono_ms < received_mono_ms) return CP_DOWN_DROP_EXPIRED;
    if (now_mono_ms - received_mono_ms > (int64_t)m->ttl_ms) return CP_DOWN_DROP_EXPIRED;
    /* Accept: a newer epoch restarts sequence tracking. */
    if (!s->have_epoch || m->epoch > s->epoch) {
        s->have_epoch = true;
        s->epoch = m->epoch;
    }
    s->have_seq = true;
    s->last_seq = m->seq;
    return CP_DOWN_ACCEPT;
}

/* ------------------------------------------------------------------ */
/* Status model + dispatch                                             */
/* ------------------------------------------------------------------ */

void cp_watch_status_init(cp_watch_status_t *st)
{
    if (st != NULL) memset(st, 0, sizeof(*st));
}

static void dispatch(cp_watch_status_t *st, const cp_down_sink_t *sink, const cp_down_msg_t *m)
{
    switch (m->type) {
    case CP_DOWN_STATE:
        st->state = m->state;
        if (sink && sink->set_state) sink->set_state(sink->ctx, m->state);
        break;
    case CP_DOWN_REPLY: {
        /* Only show replies for the latest turn; a reply older than the newest seen turn
         * (or one already superseded) is ignored. */
        bool stale_turn = (st->has_reply && m->turn < st->reply_turn) ||
                          (st->has_superseded && m->turn <= st->superseded_turn);
        if (stale_turn) {
            st->dropped++;
            return;
        }
        if (!st->has_reply || m->turn > st->reply_turn) {
            st->has_reply = true;
        }
        st->reply_turn = m->turn;
        st->reply_final = m->final;
        if (sink && sink->show_reply) sink->show_reply(sink->ctx, m->turn, m->text, m->text_len, m->final);
        if (sink && sink->haptic && m->final) sink->haptic(sink->ctx, CP_DOWN_REPLY);
        break;
    }
    case CP_DOWN_SUPERSEDE:
        if (!st->has_superseded || m->turn > st->superseded_turn) {
            st->has_superseded = true;
            st->superseded_turn = m->turn;
        }
        if (st->has_reply && st->reply_turn <= m->turn) {
            st->has_reply = false;
            st->reply_final = false;
        }
        if (st->state == CP_PHONE_READY && (!st->has_reply)) st->state = CP_PHONE_IDLE;
        if (sink && sink->supersede) sink->supersede(sink->ctx, m->turn);
        break;
    }
    st->accepted++;
}

cp_down_decision_t cp_down_on_write(cp_rx_assembler_t *a, cp_down_rx_state_t *rx, cp_watch_status_t *st,
                                    const cp_down_sink_t *sink, const uint8_t *packet, size_t len,
                                    const char *watch_device_id, bool link_secured,
                                    int64_t now_mono_ms, int64_t watch_wall_ms,
                                    cp_down_status_t *out_decode_status, bool *out_frame_done)
{
    if (out_frame_done) *out_frame_done = false;
    if (out_decode_status) *out_decode_status = CP_DOWN_OK;
    if (a == NULL || rx == NULL || packet == NULL) {
        cp_rx_assembler_reset(a);
        if (st) st->dropped++;
        return CP_DOWN_DROP_FRAME;
    }
    if (!link_secured) {
        /* Never buffer data from an unsecured link. */
        cp_rx_assembler_reset(a);
        if (st) st->dropped++;
        return CP_DOWN_DROP_UNSECURED;
    }
    const uint8_t *payload = NULL;
    size_t plen = 0;
    bool starts_frame = len > CP_FRAME_HEADER_BYTES && (packet[3] == 1 || packet[2] == 0);
    cp_rx_result_t rr = cp_rx_assembler_feed(a, packet, len, now_mono_ms, &payload, &plen);
    if (rr == CP_RX_INCOMPLETE) {
        if (starts_frame) rx->pending_started_ms = now_mono_ms;
        return CP_DOWN_INCOMPLETE;
    }
    if (rr != CP_RX_COMPLETE) {
        if (st) st->dropped++;
        if (out_decode_status) *out_decode_status = CP_DOWN_ERR_JSON;
        return CP_DOWN_DROP_FRAME;
    }
    if (out_frame_done) *out_frame_done = true;
    int64_t received = (packet[3] == 1) ? now_mono_ms : rx->pending_started_ms;

    char *scratch = s_ws.text;
    cp_down_msg_t m;
    cp_down_status_t ds = cp_down_decode(payload, plen, scratch, CP_DOWN_MAX_TEXT_BYTES, &m);
    if (out_decode_status) *out_decode_status = ds;
    if (ds != CP_DOWN_OK) {
        if (st) st->dropped++;
        return CP_DOWN_DROP_FRAME;
    }
    bool newer_epoch = rx->have_epoch && m.epoch > rx->epoch;
    cp_down_decision_t d =
        cp_down_rx_check(rx, &m, watch_device_id, link_secured, received, now_mono_ms, watch_wall_ms);
    if (d != CP_DOWN_ACCEPT) {
        if (st) st->dropped++;
        return d;
    }
    if (newer_epoch) {
        /* A rejected future/wrong-device frame never reaches here. Reset the
         * reply/supersede watermark before dispatching the first accepted
         * message of the next phone epoch, retaining diagnostic counters. */
        if (st) {
            uint32_t accepted = st->accepted, dropped = st->dropped;
            cp_watch_status_init(st);
            st->accepted = accepted;
            st->dropped = dropped;
        }
        if (sink && sink->reset_epoch) sink->reset_epoch(sink->ctx);
    }
    if (st) dispatch(st, sink, &m);
    return CP_DOWN_ACCEPT;
}
