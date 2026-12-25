/*
 * Companion Protocol v1 — portable watch-side protocol core (Phase 2 scaffold).
 * See include/companion_protocol.h and docs/COMPANION_PROTOCOL.md.
 *
 * SPDX-License-Identifier: Apache-2.0
 */
#include "companion_protocol.h"

#include <stdio.h>
#include <string.h>

/* "7b6a000X-4f2d-4c8a-9e31-8b2d5a4c1001" reversed into little-endian bytes. */
#define CP_UUID_TAIL 0x01, 0x10, 0x4c, 0x5a, 0x2d, 0x8b, 0x31, 0x9e, 0x8a, 0x4c, 0x2d, 0x4f
const uint8_t CP_SERVICE_UUID128_LE[16] = {CP_UUID_TAIL, 0x01, 0x00, 0x6a, 0x7b};
const uint8_t CP_EVENT_CHAR_UUID128_LE[16] = {CP_UUID_TAIL, 0x02, 0x00, 0x6a, 0x7b};
const uint8_t CP_PHONE_CHAR_UUID128_LE[16] = {CP_UUID_TAIL, 0x03, 0x00, 0x6a, 0x7b};

const char *cp_status_str(cp_status_t status)
{
    switch (status) {
    case CP_OK: return "ok";
    case CP_ERR_NULL: return "null argument";
    case CP_ERR_BUFFER_TOO_SMALL: return "buffer too small";
    case CP_ERR_INVALID_DEVICE_ID: return "invalid device id";
    case CP_ERR_INVALID_TARGET: return "invalid tap target";
    case CP_ERR_INVALID_TTL: return "invalid ttl";
    case CP_ERR_INVALID_TIMESTAMP: return "invalid timestamp";
    case CP_ERR_INVALID_NUMBER: return "number out of u32 range";
    case CP_ERR_EMPTY_PAYLOAD: return "empty payload";
    case CP_ERR_OVERSIZE_PAYLOAD: return "payload too large";
    case CP_ERR_FRAME_ID: return "invalid frame id";
    case CP_ERR_CHUNK_BUDGET: return "too many chunks for MTU";
    case CP_ERR_SEQ_EXHAUSTED: return "sequence exhausted";
    case CP_ERR_EPOCH_EXHAUSTED: return "epoch exhausted";
    }
    return "unknown";
}

static bool is_alnum(char ch)
{
    return (ch >= 'A' && ch <= 'Z') || (ch >= 'a' && ch <= 'z') || (ch >= '0' && ch <= '9');
}

static bool matches_token(const char *s, size_t max_len, bool target_charset)
{
    if (s == NULL) {
        return false;
    }
    size_t n = 0;
    for (; s[n] != '\0'; n++) {
        if (n >= max_len) {
            return false;
        }
        char ch = s[n];
        if (is_alnum(ch) || ch == '_' || ch == '-') {
            continue;
        }
        if (target_charset && ch == '.') {
            continue;
        }
        return false;
    }
    return n >= 1;
}

bool cp_is_valid_device_id(const char *device_id)
{
    return matches_token(device_id, CP_MAX_DEVICE_ID_LEN, false);
}

bool cp_is_valid_target(const char *target)
{
    return matches_token(target, CP_MAX_TARGET_LEN, true);
}

/* Appends to a bounded buffer; sets *overflow when it does not fit (keeps room for NUL). */
typedef struct {
    uint8_t *buf;
    size_t cap;
    size_t len;
    bool overflow;
} cp_writer_t;

static void put_bytes(cp_writer_t *w, const char *s, size_t n)
{
    if (w->overflow) {
        return;
    }
    if (w->len + n + 1 > w->cap) {
        w->overflow = true;
        return;
    }
    memcpy(w->buf + w->len, s, n);
    w->len += n;
}

static void put_str(cp_writer_t *w, const char *s)
{
    put_bytes(w, s, strlen(s));
}

static void put_u64(cp_writer_t *w, uint64_t v)
{
    char tmp[24];
    int n = snprintf(tmp, sizeof(tmp), "%llu", (unsigned long long)v);
    if (n > 0) {
        put_bytes(w, tmp, (size_t)n);
    }
}

cp_status_t cp_encode_envelope(const cp_envelope_t *env, uint8_t *out, size_t out_cap, size_t *out_len)
{
    if (env == NULL || out == NULL || out_len == NULL) {
        return CP_ERR_NULL;
    }
    *out_len = 0;
    if (!cp_is_valid_device_id(env->device_id)) {
        return CP_ERR_INVALID_DEVICE_ID;
    }
    if (env->timestamp_ms < 0) {
        return CP_ERR_INVALID_TIMESTAMP;
    }
    if (env->ttl_ms < 1u || env->ttl_ms > CP_MAX_TTL_MS) {
        return CP_ERR_INVALID_TTL;
    }
    switch (env->type) {
    case CP_ACTION_TAP:
        if (env->tap_target != NULL && !cp_is_valid_target(env->tap_target)) {
            return CP_ERR_INVALID_TARGET;
        }
        break;
    case CP_ACTION_CANCEL:
        if (env->cancel_has_turn && (env->cancel_turn < 0 || env->cancel_turn > (int64_t)CP_UINT32_MAX)) {
            return CP_ERR_INVALID_NUMBER;
        }
        break;
    case CP_ACTION_ACK:
        if (env->ack_acked_seq < 0 || env->ack_acked_seq > (int64_t)CP_UINT32_MAX) {
            return CP_ERR_INVALID_NUMBER;
        }
        break;
    default:
        return CP_ERR_INVALID_NUMBER;
    }

    cp_writer_t w = {.buf = out, .cap = out_cap, .len = 0, .overflow = false};
    put_str(&w, "{\"v\":1,\"dev\":\"");
    put_str(&w, env->device_id);
    put_str(&w, "\",\"ep\":");
    put_u64(&w, env->epoch);
    put_str(&w, ",\"seq\":");
    put_u64(&w, env->seq);
    put_str(&w, ",\"ts\":");
    put_u64(&w, (uint64_t)env->timestamp_ms);
    put_str(&w, ",\"ttl_ms\":");
    put_u64(&w, env->ttl_ms);
    switch (env->type) {
    case CP_ACTION_TAP:
        put_str(&w, ",\"type\":\"tap\"");
        if (env->tap_target != NULL) {
            put_str(&w, ",\"body\":{\"target\":\"");
            put_str(&w, env->tap_target);
            put_str(&w, "\"}");
        }
        break;
    case CP_ACTION_CANCEL:
        put_str(&w, ",\"type\":\"cancel\"");
        if (env->cancel_has_turn) {
            put_str(&w, ",\"body\":{\"turn\":");
            put_u64(&w, (uint64_t)env->cancel_turn);
            put_str(&w, "}");
        }
        break;
    case CP_ACTION_ACK:
        put_str(&w, ",\"type\":\"ack\",\"body\":{\"acked_seq\":");
        put_u64(&w, (uint64_t)env->ack_acked_seq);
        put_str(&w, "}");
        break;
    default:
        break;
    }
    put_str(&w, "}");
    if (w.overflow) {
        return CP_ERR_BUFFER_TOO_SMALL;
    }
    if (w.len > CP_MAX_ENVELOPE_BYTES) {
        return CP_ERR_OVERSIZE_PAYLOAD;
    }
    out[w.len] = '\0';
    *out_len = w.len;
    return CP_OK;
}

size_t cp_chunk_data_capacity(uint16_t att_mtu)
{
    uint32_t mtu = att_mtu;
    if (mtu < CP_BLE_MIN_MTU) {
        mtu = CP_BLE_MIN_MTU;
    }
    if (mtu > CP_BLE_MAX_MTU) {
        mtu = CP_BLE_MAX_MTU;
    }
    return (size_t)(mtu - CP_ATT_HEADER_BYTES - CP_FRAME_HEADER_BYTES);
}

size_t cp_chunk_count(size_t payload_len, uint16_t att_mtu)
{
    if (payload_len == 0 || payload_len > CP_MAX_ENVELOPE_BYTES) {
        return 0;
    }
    size_t cap = cp_chunk_data_capacity(att_mtu);
    size_t n = (payload_len + cap - 1) / cap;
    return n > CP_MAX_CHUNKS ? 0 : n;
}

cp_status_t cp_chunker_init(cp_chunker_t *c, const uint8_t *payload, size_t payload_len,
                            uint8_t frame_id, uint16_t att_mtu)
{
    if (c == NULL || payload == NULL) {
        return CP_ERR_NULL;
    }
    memset(c, 0, sizeof(*c));
    if (payload_len == 0) {
        return CP_ERR_EMPTY_PAYLOAD;
    }
    if (payload_len > CP_MAX_ENVELOPE_BYTES) {
        return CP_ERR_OVERSIZE_PAYLOAD;
    }
    (void)frame_id;
    size_t n = cp_chunk_count(payload_len, att_mtu);
    if (n == 0) {
        return CP_ERR_CHUNK_BUDGET;
    }
    c->payload = payload;
    c->payload_len = payload_len;
    c->frame_id = frame_id;
    c->chunk_data = cp_chunk_data_capacity(att_mtu);
    c->total_chunks = (uint8_t)n;
    c->next_index = 0;
    return CP_OK;
}

cp_status_t cp_chunker_next(cp_chunker_t *c, uint8_t *out, size_t out_cap, size_t *out_len)
{
    if (c == NULL || out == NULL || out_len == NULL) {
        return CP_ERR_NULL;
    }
    *out_len = 0;
    if (c->payload == NULL || c->next_index >= c->total_chunks) {
        return CP_ERR_EMPTY_PAYLOAD;
    }
    size_t offset = (size_t)c->next_index * c->chunk_data;
    size_t len = c->payload_len - offset;
    if (len > c->chunk_data) {
        len = c->chunk_data;
    }
    if (out_cap < CP_FRAME_HEADER_BYTES + len) {
        return CP_ERR_BUFFER_TOO_SMALL;
    }
    out[0] = (uint8_t)CP_FRAME_MAGIC_V1;
    out[1] = c->frame_id;
    out[2] = c->next_index;
    out[3] = c->total_chunks;
    memcpy(out + CP_FRAME_HEADER_BYTES, c->payload + offset, len);
    c->next_index++;
    *out_len = CP_FRAME_HEADER_BYTES + len;
    return CP_OK;
}

cp_status_t cp_watch_state_boot(cp_watch_state_t *s, const char *device_id, uint32_t persisted_epoch)
{
    if (s == NULL) {
        return CP_ERR_NULL;
    }
    memset(s, 0, sizeof(*s));
    if (!cp_is_valid_device_id(device_id)) {
        return CP_ERR_INVALID_DEVICE_ID;
    }
    strcpy(s->device_id, device_id);
    if (persisted_epoch >= CP_UINT32_MAX) {
        return CP_ERR_EPOCH_EXHAUSTED;
    }
    s->epoch = persisted_epoch + 1u;
    s->last_seq = 0;
    s->next_frame_id = 0;
    return CP_OK;
}

cp_status_t cp_watch_state_new_epoch(cp_watch_state_t *s)
{
    if (s == NULL) {
        return CP_ERR_NULL;
    }
    if (s->epoch >= CP_UINT32_MAX) {
        return CP_ERR_EPOCH_EXHAUSTED;
    }
    s->epoch++;
    s->last_seq = 0;
    return CP_OK;
}

cp_status_t cp_watch_state_next_seq(cp_watch_state_t *s, uint32_t *out_seq)
{
    if (s == NULL || out_seq == NULL) {
        return CP_ERR_NULL;
    }
    if (s->last_seq >= CP_UINT32_MAX) {
        return CP_ERR_SEQ_EXHAUSTED;
    }
    s->last_seq++;
    *out_seq = s->last_seq;
    return CP_OK;
}

uint8_t cp_watch_state_next_frame_id(cp_watch_state_t *s)
{
    uint8_t id = s->next_frame_id;
    s->next_frame_id = (uint8_t)(s->next_frame_id + 1u);
    return id;
}

bool cp_bond_pairing_allowed(bool bond_stored)
{
    return !bond_stored;
}

cp_store_decision_t cp_bond_store_decision(bool bond_stored, cp_store_event_t event, cp_store_obj_t obj)
{
    if (obj == CP_STORE_OBJ_SEC) {
        /* A stored bond is never evicted to make room for another peer. */
        return bond_stored ? CP_STORE_REFUSE : CP_STORE_ALLOW;
    }
    if (event == CP_STORE_EVENT_OVERFLOW) {
        /* CCCD/other records: room may be made without touching bonds. */
        return CP_STORE_MAKE_ROOM;
    }
    return CP_STORE_ALLOW;
}

bool cp_bond_allow_repeat_pairing(void)
{
    return false;
}

cp_pair_result_t cp_bond_pairing_complete(bool was_bonded_before, bool success, bool bonded_now)
{
    if (!success || !bonded_now) {
        return CP_PAIR_RESULT_NONE;
    }
    if (was_bonded_before) {
        /* Should be unreachable: pairing is refused while bonded. Fail closed. */
        return CP_PAIR_RESULT_REJECT;
    }
    return CP_PAIR_RESULT_NEW_BOND;
}

bool cp_bond_records_present(bool peer_ok, int peer_count, bool our_ok, int our_count)
{
    if (!peer_ok || !our_ok) {
        return true;
    }
    return peer_count > 0 || our_count > 0;
}
