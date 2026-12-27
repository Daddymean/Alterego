/*
 * Companion Protocol v1 — phone-to-watch messages (receiver side, portable C11).
 *
 * Characteristic 7b6a0003-... (phone -> watch), docs/COMPANION_PROTOCOL.md section 9.
 * Message set from the design reference (Issue #30, P1-B):
 *   state{idle|thinking|ready}, reply{turn, text<=280, final}, supersede{turn}.
 *
 * Same 4-byte frame header and the same strict compact-JSON rules as the
 * watch-to-phone direction. No ESP-IDF dependencies, so it is host-testable.
 *
 * SPDX-License-Identifier: Apache-2.0
 */
#ifndef COMPANION_DOWNLINK_H
#define COMPANION_DOWNLINK_H

#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>

#include "companion_protocol.h"

#ifdef __cplusplus
extern "C" {
#endif

#define CP_DOWN_MAX_TEXT_CODEPOINTS 280u
/* Worst case: 280 code points x 4 UTF-8 bytes. */
#define CP_DOWN_MAX_TEXT_BYTES 1120u

typedef enum {
    CP_DOWN_STATE = 1,
    CP_DOWN_REPLY = 2,
    CP_DOWN_SUPERSEDE = 3,
} cp_down_type_t;

typedef enum {
    CP_PHONE_IDLE = 0,
    CP_PHONE_THINKING = 1,
    CP_PHONE_READY = 2,
} cp_phone_state_t;

typedef struct {
    const char *device_id; /* points into device_id_buf */
    char device_id_buf[CP_MAX_DEVICE_ID_LEN + 1];
    uint8_t device_id_len;
    uint32_t epoch;
    uint32_t seq;
    int64_t timestamp_ms;
    uint32_t ttl_ms;
    cp_down_type_t type;
    cp_phone_state_t state;                 /* STATE */
    uint32_t turn;                          /* REPLY, SUPERSEDE */
    const char *text;                       /* REPLY: decoded UTF-8, points into scratch */
    uint16_t text_len;                      /* REPLY: bytes */
    uint16_t text_codepoints;               /* REPLY */
    bool final;                             /* REPLY */
} cp_down_msg_t;

typedef enum {
    CP_DOWN_OK = 0,
    CP_DOWN_ERR_OVERSIZE,
    CP_DOWN_ERR_UTF8,
    CP_DOWN_ERR_JSON,
    CP_DOWN_ERR_UNKNOWN_FIELD,
    CP_DOWN_ERR_DUPLICATE_FIELD,
    CP_DOWN_ERR_MISSING_FIELD,
    CP_DOWN_ERR_TYPE,
    CP_DOWN_ERR_UNKNOWN_TYPE,
    CP_DOWN_ERR_RANGE,
    CP_DOWN_ERR_TEXT_TOO_LONG,
} cp_down_status_t;

/**
 * Strictly decodes one phone-to-watch JSON payload.
 * text_scratch must hold at least CP_DOWN_MAX_TEXT_BYTES bytes; decoded reply text
 * (with escapes resolved) is written there and out->text points into it.
 */
cp_down_status_t cp_down_decode(const uint8_t *json, size_t len, char *text_scratch,
                                size_t scratch_cap, cp_down_msg_t *out);

/* ---- Frame reassembly for GATT writes (mirrors CompanionFrameAssembler) ---- */
typedef enum {
    CP_RX_COMPLETE = 0,
    CP_RX_INCOMPLETE = 1,
    CP_RX_ERR_TOO_SHORT,
    CP_RX_ERR_TOO_LARGE,
    CP_RX_ERR_MAGIC,
    CP_RX_ERR_CHUNK_HEADER,
    CP_RX_ERR_UNEXPECTED_INDEX,
    CP_RX_ERR_FRAME_MISMATCH,
    CP_RX_ERR_PAYLOAD_TOO_LARGE,
} cp_rx_result_t;

typedef struct {
    int active_frame_id;
    uint8_t expected_total;
    uint8_t next_index;
    int64_t started_at_ms;
    uint8_t buffer[CP_MAX_ENVELOPE_BYTES];
    size_t buffered;
} cp_rx_assembler_t;

void cp_rx_assembler_init(cp_rx_assembler_t *a);
void cp_rx_assembler_reset(cp_rx_assembler_t *a);
/** Feeds one write packet. On CP_RX_COMPLETE, *out points into a->buffer with *out_len bytes. */
cp_rx_result_t cp_rx_assembler_feed(cp_rx_assembler_t *a, const uint8_t *packet, size_t len,
                                    int64_t now_mono_ms, const uint8_t **out, size_t *out_len);

/* ---- Receiver ordering / freshness rules ---- */
typedef enum {
    CP_DOWN_ACCEPT = 0,
    CP_DOWN_DROP_UNSECURED,     /* link not encrypted + bonded */
    CP_DOWN_DROP_DEVICE,        /* dev is not this watch's pairing-scoped id */
    CP_DOWN_DROP_OLD_EPOCH,
    CP_DOWN_DROP_DUPLICATE,
    CP_DOWN_DROP_OUT_OF_ORDER,
    CP_DOWN_DROP_EXPIRED,
    CP_DOWN_DROP_FUTURE,
    CP_DOWN_DROP_FRAME,         /* reassembly error or decode error */
    CP_DOWN_INCOMPLETE,         /* chunk buffered, frame not complete yet */
} cp_down_decision_t;

typedef struct {
    bool have_epoch;
    uint32_t epoch;     /* watch epoch, learned from accepted phone messages */
    bool have_seq;
    uint32_t last_seq;
    int64_t pending_started_ms; /* receipt time of chunk 0 of the frame being assembled */
} cp_down_rx_state_t;

void cp_down_rx_init(cp_down_rx_state_t *s);
/** Resets ordering state (new pairing, bond clear, disconnect). */
void cp_down_rx_reset(cp_down_rx_state_t *s);

/**
 * Applies link security, device, epoch/seq ordering and TTL rules. Dropped messages never
 * change state. TTL age is measured from receipt of the first chunk on the watch monotonic clock.
 * Future skew is checked only when watch_wall_ms > 0 (clock set).
 */
cp_down_decision_t cp_down_rx_check(cp_down_rx_state_t *s, const cp_down_msg_t *m, const char *watch_device_id,
                                    bool link_secured, int64_t received_mono_ms, int64_t now_mono_ms, int64_t watch_wall_ms);

/* ---- Watch status model + dispatch (hardware abstracted) ---- */
typedef struct {
    void (*set_state)(void *ctx, cp_phone_state_t state);
    void (*show_reply)(void *ctx, uint32_t turn, const char *text, uint16_t len, bool final);
    void (*supersede)(void *ctx, uint32_t turn);
    /** Optional local haptic cue. May be NULL (stub). */
    void (*haptic)(void *ctx, cp_down_type_t cause);
    void *ctx;
    /** Clear prior visible reply and turn state when a newer phone epoch is accepted. */
    void (*reset_epoch)(void *ctx);
} cp_down_sink_t;

typedef struct {
    cp_phone_state_t state;
    bool has_reply;
    uint32_t reply_turn;
    bool reply_final;
    uint32_t superseded_turn;
    bool has_superseded;
    uint32_t accepted;
    uint32_t dropped;
} cp_watch_status_t;

void cp_watch_status_init(cp_watch_status_t *st);

/**
 * Full receive path for one GATT write on 7b6a0003: reassemble, decode, check, dispatch.
 * Returns the decision for a completed message; CP_DOWN_ACCEPT means dispatched.
 * For incomplete/invalid frames returns a drop decision and counts it.
 * out_frame_status receives the decode status when a frame completed (may be NULL).
 */
cp_down_decision_t cp_down_on_write(cp_rx_assembler_t *a, cp_down_rx_state_t *rx, cp_watch_status_t *st,
                                    const cp_down_sink_t *sink, const uint8_t *packet, size_t len,
                                    const char *watch_device_id, bool link_secured,
                                    int64_t now_mono_ms, int64_t watch_wall_ms,
                                    cp_down_status_t *out_decode_status, bool *out_frame_done);

#ifdef __cplusplus
}
#endif

#endif /* COMPANION_DOWNLINK_H */
