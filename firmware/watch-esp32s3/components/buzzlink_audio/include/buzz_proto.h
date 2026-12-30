/*
 * BuzzLink v1 framing, streaming parser, and fragment reassembler (portable C11).
 * Strictly gated on bonded + encrypted BLE links (Decision 1).
 *
 * Clean-room port adapted from scottli139/beecord (Apache-2.0).
 * Upstream: https://github.com/scottli139/beecord
 * Commit: f407dca5dfd3ce852f2738ce5d2544540c113ec1
 * SPDX-License-Identifier: Apache-2.0
 */
#ifndef BUZZ_PROTO_H
#define BUZZ_PROTO_H

#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

#define BUZZ_MAGIC0 0xBEu
#define BUZZ_MAGIC1 0xECu
#define BUZZ_VERSION_1 0x01u
#define BUZZ_FLAG_FRAG 0x01u

#define BUZZ_FRAME_HEADER_LEN  10u
#define BUZZ_FRAME_CRC_LEN     2u
#define BUZZ_FRAME_MAX_PAYLOAD 232u
#define BUZZ_FRAG_HEADER_LEN   4u
#define BUZZ_FRAG_MAX_DATA     (BUZZ_FRAME_MAX_PAYLOAD - BUZZ_FRAG_HEADER_LEN)
#define BUZZ_FRAME_MAX_BYTES   (BUZZ_FRAME_HEADER_LEN + BUZZ_FRAME_MAX_PAYLOAD + BUZZ_FRAME_CRC_LEN)
#define BUZZ_REASM_MAX_BYTES   4096u

#define BUZZ_CHANNEL_LINK     0x0000u
#define BUZZ_CHANNEL_CONTROL  0x0001u
#define BUZZ_CHANNEL_FILE     0x0002u
#define BUZZ_CHANNEL_FIRMWARE 0x0003u

#define BUZZ_TYPE_PING          0x01u
#define BUZZ_TYPE_PONG          0x02u
#define BUZZ_TYPE_INFO          0x03u
#define BUZZ_TYPE_INFO_GET      0x04u
#define BUZZ_TYPE_LIST_REQ      0x10u
#define BUZZ_TYPE_LIST_RESP     0x11u
#define BUZZ_TYPE_FILE_INFO_REQ 0x20u
#define BUZZ_TYPE_DL_BEGIN_REQ  0x30u
#define BUZZ_TYPE_DL_CHUNK      0x32u
#define BUZZ_TYPE_DL_END_REQ    0x33u
#define BUZZ_TYPE_DL_ABORT      0x35u
#define BUZZ_TYPE_TIME_SET_REQ  0x42u
#define BUZZ_TYPE_ERROR         0x7Fu

typedef enum {
    BUZZ_OK = 0,
    BUZZ_ERR_NULL = -1,
    BUZZ_ERR_SIZE = -2,
    BUZZ_ERR_ARG = -3,
    BUZZ_ERR_UNSECURED = -4,
    BUZZ_ERR_CRC = -5,
    BUZZ_ERR_FRAG = -6,
} buzz_err_t;

typedef struct {
    uint8_t version;
    uint8_t type;
    uint8_t session;
    uint8_t flags;
    uint16_t channel;
    uint16_t length;
    const uint8_t *payload;
} buzz_frame_t;

typedef void (*buzz_frame_cb_t)(const buzz_frame_t *frame, void *ctx);

typedef struct {
    uint8_t buf[BUZZ_FRAME_MAX_BYTES];
    size_t len;
    uint32_t frames_ok;
    uint32_t crc_errors;
    uint32_t unsecured_drops;
} buzz_rx_parser_t;

typedef struct {
    bool active;
    uint8_t type;
    uint8_t session;
    uint16_t channel;
    uint16_t next_index;
    uint16_t expected_count;
    uint8_t data[BUZZ_REASM_MAX_BYTES];
    size_t len;
} buzz_reasm_t;

int buzz_frame_encode(uint8_t type, uint8_t session, uint8_t flags, uint16_t channel,
                      const uint8_t *payload, uint16_t payload_len,
                      uint8_t *out, size_t out_cap);

void buzz_rx_init(buzz_rx_parser_t *p);
buzz_err_t buzz_rx_feed(buzz_rx_parser_t *p, const uint8_t *data, size_t len,
                        bool link_secured, buzz_frame_cb_t cb, void *ctx);

void buzz_reasm_init(buzz_reasm_t *r);
/* Returns 1 when a complete message is ready in r->data[0..r->len], 0 if incomplete, <0 on error. */
int buzz_reasm_feed(buzz_reasm_t *r, const buzz_frame_t *frame);

#ifdef __cplusplus
}
#endif

#endif /* BUZZ_PROTO_H */
