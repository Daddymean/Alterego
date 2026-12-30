/*
 * Clean-room port adapted from scottli139/beecord (Apache-2.0).
 * Upstream: https://github.com/scottli139/beecord
 * Commit: f407dca5dfd3ce852f2738ce5d2544540c113ec1
 * SPDX-License-Identifier: Apache-2.0
 */
#include "buzz_proto.h"

#include <string.h>

#include "buzz_crc16.h"

static void put_le16(uint8_t *p, uint16_t v)
{
    p[0] = (uint8_t)(v & 0xFFu);
    p[1] = (uint8_t)((v >> 8) & 0xFFu);
}

static uint16_t get_le16(const uint8_t *p)
{
    return (uint16_t)((uint16_t)p[0] | ((uint16_t)p[1] << 8));
}

int buzz_frame_encode(uint8_t type, uint8_t session, uint8_t flags, uint16_t channel,
                      const uint8_t *payload, uint16_t payload_len,
                      uint8_t *out, size_t out_cap)
{
    if (out == NULL || (payload_len > 0u && payload == NULL)) {
        return BUZZ_ERR_NULL;
    }
    if (payload_len > BUZZ_FRAME_MAX_PAYLOAD || (flags & ~BUZZ_FLAG_FRAG) != 0u) {
        return BUZZ_ERR_ARG;
    }
    size_t total = BUZZ_FRAME_HEADER_LEN + (size_t)payload_len + BUZZ_FRAME_CRC_LEN;
    if (out_cap < total) {
        return BUZZ_ERR_SIZE;
    }

    out[0] = BUZZ_MAGIC0;
    out[1] = BUZZ_MAGIC1;
    out[2] = BUZZ_VERSION_1;
    out[3] = type;
    out[4] = session;
    out[5] = flags;
    put_le16(out + 6, channel);
    put_le16(out + 8, payload_len);
    if (payload_len > 0u) {
        memcpy(out + BUZZ_FRAME_HEADER_LEN, payload, payload_len);
    }
    uint16_t crc = buzz_crc16(out + 2, (BUZZ_FRAME_HEADER_LEN - 2u) + (size_t)payload_len);
    put_le16(out + BUZZ_FRAME_HEADER_LEN + payload_len, crc);
    return (int)total;
}

void buzz_rx_init(buzz_rx_parser_t *p)
{
    if (p == NULL) return;
    memset(p, 0, sizeof(*p));
}

static void drop_prefix(buzz_rx_parser_t *p, size_t count)
{
    if (count >= p->len) {
        p->len = 0u;
        return;
    }
    memmove(p->buf, p->buf + count, p->len - count);
    p->len -= count;
}

buzz_err_t buzz_rx_feed(buzz_rx_parser_t *p, const uint8_t *data, size_t len,
                        bool link_secured, buzz_frame_cb_t cb, void *ctx)
{
    if (p == NULL || (len > 0u && data == NULL)) return BUZZ_ERR_NULL;
    if (!link_secured) {
        p->len = 0u;
        p->unsecured_drops++;
        return BUZZ_ERR_UNSECURED;
    }

    buzz_err_t status = BUZZ_OK;
    for (size_t i = 0u; i < len; i++) {
        if (p->len >= sizeof(p->buf)) {
            drop_prefix(p, 1u);
        }
        p->buf[p->len++] = data[i];

        while (p->len > 0u) {
            if (p->buf[0] != BUZZ_MAGIC0) {
                drop_prefix(p, 1u);
                continue;
            }
            if (p->len < 2u) break;
            if (p->buf[1] != BUZZ_MAGIC1) {
                drop_prefix(p, 1u);
                continue;
            }
            if (p->len < BUZZ_FRAME_HEADER_LEN) break;

            uint8_t ver = p->buf[2];
            uint8_t flags = p->buf[5];
            uint16_t payload_len = get_le16(p->buf + 8);
            if (ver != BUZZ_VERSION_1 || (flags & ~BUZZ_FLAG_FRAG) != 0u ||
                payload_len > BUZZ_FRAME_MAX_PAYLOAD) {
                drop_prefix(p, 2u);
                continue;
            }

            size_t total = BUZZ_FRAME_HEADER_LEN + (size_t)payload_len + BUZZ_FRAME_CRC_LEN;
            if (p->len < total) break;

            uint16_t expected_crc = get_le16(p->buf + BUZZ_FRAME_HEADER_LEN + payload_len);
            uint16_t actual_crc = buzz_crc16(p->buf + 2, (BUZZ_FRAME_HEADER_LEN - 2u) + (size_t)payload_len);
            if (actual_crc != expected_crc) {
                p->crc_errors++;
                status = BUZZ_ERR_CRC;
                drop_prefix(p, 2u);
                continue;
            }

            buzz_frame_t frame = {
                .version = ver,
                .type = p->buf[3],
                .session = p->buf[4],
                .flags = flags,
                .channel = get_le16(p->buf + 6),
                .length = payload_len,
                .payload = payload_len > 0u ? (p->buf + BUZZ_FRAME_HEADER_LEN) : NULL,
            };
            p->frames_ok++;
            if (cb != NULL) {
                cb(&frame, ctx);
            }
            drop_prefix(p, total);
        }
    }
    return status;
}

void buzz_reasm_init(buzz_reasm_t *r)
{
    if (r == NULL) return;
    memset(r, 0, sizeof(*r));
}

int buzz_reasm_feed(buzz_reasm_t *r, const buzz_frame_t *frame)
{
    if (r == NULL || frame == NULL) return BUZZ_ERR_NULL;

    if ((frame->flags & BUZZ_FLAG_FRAG) == 0u) {
        if (frame->length > BUZZ_REASM_MAX_BYTES) return BUZZ_ERR_SIZE;
        buzz_reasm_init(r);
        r->type = frame->type;
        r->session = frame->session;
        r->channel = frame->channel;
        if (frame->length > 0u && frame->payload != NULL) {
            memcpy(r->data, frame->payload, frame->length);
        }
        r->len = frame->length;
        return 1;
    }

    if (frame->length < BUZZ_FRAG_HEADER_LEN || frame->payload == NULL) {
        buzz_reasm_init(r);
        return BUZZ_ERR_FRAG;
    }

    uint16_t frag_idx = get_le16(frame->payload);
    uint16_t frag_count = get_le16(frame->payload + 2);
    const uint8_t *chunk = frame->payload + BUZZ_FRAG_HEADER_LEN;
    size_t chunk_len = (size_t)frame->length - BUZZ_FRAG_HEADER_LEN;

    if (frag_count == 0u || frag_idx >= frag_count) {
        buzz_reasm_init(r);
        return BUZZ_ERR_FRAG;
    }

    if (frag_idx == 0u) {
        buzz_reasm_init(r);
        r->active = true;
        r->type = frame->type;
        r->session = frame->session;
        r->channel = frame->channel;
        r->expected_count = frag_count;
        r->next_index = 0u;
    }

    if (!r->active || frame->type != r->type || frame->session != r->session ||
        frame->channel != r->channel || frag_count != r->expected_count ||
        frag_idx != r->next_index) {
        buzz_reasm_init(r);
        return BUZZ_ERR_FRAG;
    }

    if (r->len + chunk_len > BUZZ_REASM_MAX_BYTES) {
        buzz_reasm_init(r);
        return BUZZ_ERR_SIZE;
    }

    if (chunk_len > 0u) {
        memcpy(r->data + r->len, chunk, chunk_len);
        r->len += chunk_len;
    }
    r->next_index++;
    if (r->next_index == r->expected_count) {
        r->active = false;
        return 1;
    }
    return 0;
}
