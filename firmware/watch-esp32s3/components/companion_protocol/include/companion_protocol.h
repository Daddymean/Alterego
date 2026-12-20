/*
 * Companion Protocol v1 — portable watch-side protocol core (Phase 2 scaffold).
 *
 * Pure C11: no ESP-IDF, FreeRTOS or NimBLE dependencies, so the same sources build
 * for the ESP32-S3 firmware and for host unit tests.
 *
 * Wire contract: docs/COMPANION_PROTOCOL.md sections 2, 3, 9 and 10, implemented on
 * the phone by CompanionWireCodec / CompanionFrameCodec / CompanionFrameAssembler
 * (app/src/main/java/com/example/data/companion/ble/).
 *
 * SPDX-License-Identifier: Apache-2.0
 */
#ifndef COMPANION_PROTOCOL_H
#define COMPANION_PROTOCOL_H

#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

/* ---- Limits (mirror CompanionEvent.kt / CompanionBleProtocol.kt) ---- */
#define CP_SCHEMA_VERSION 1u
#define CP_MAX_ENVELOPE_BYTES 512u
#define CP_MAX_DEVICE_ID_LEN 64u
#define CP_MAX_TARGET_LEN 32u
#define CP_MAX_TTL_MS 65535u
#define CP_UINT32_MAX 0xFFFFFFFFu

#define CP_FRAME_HEADER_BYTES 4u
#define CP_FRAME_MAGIC_V1 0xC1u
#define CP_MAX_CHUNKS 32u
#define CP_BLE_MIN_MTU 23u
#define CP_BLE_REQUESTED_MTU 247u
#define CP_BLE_MAX_MTU 517u
#define CP_ATT_HEADER_BYTES 3u
/* Largest notification packet: 4-byte header + 512-byte payload. */
#define CP_MAX_PACKET_BYTES (CP_FRAME_HEADER_BYTES + CP_MAX_ENVELOPE_BYTES)

/* Largest canonical envelope this encoder can emit (validated inputs only). */
#define CP_MAX_ENCODED_ENVELOPE_BYTES 256u

typedef enum {
    CP_OK = 0,
    CP_ERR_NULL,
    CP_ERR_BUFFER_TOO_SMALL,
    CP_ERR_INVALID_DEVICE_ID,
    CP_ERR_INVALID_TARGET,
    CP_ERR_INVALID_TTL,
    CP_ERR_INVALID_TIMESTAMP,
    CP_ERR_INVALID_NUMBER, /* turn / acked_seq outside 0..2^32-1 */
    CP_ERR_EMPTY_PAYLOAD,
    CP_ERR_OVERSIZE_PAYLOAD,
    CP_ERR_FRAME_ID,
    CP_ERR_CHUNK_BUDGET,
    CP_ERR_SEQ_EXHAUSTED,
    CP_ERR_EPOCH_EXHAUSTED,
} cp_status_t;

const char *cp_status_str(cp_status_t status);

/* ---- GATT profile (docs/COMPANION_PROTOCOL.md section 9) ----
 * 128-bit UUIDs in Bluetooth little-endian byte order, as NimBLE stores them. */
extern const uint8_t CP_SERVICE_UUID128_LE[16];      /* 7b6a0001-4f2d-4c8a-9e31-8b2d5a4c1001 */
extern const uint8_t CP_EVENT_CHAR_UUID128_LE[16];   /* 7b6a0002-... watch -> phone NOTIFY */
extern const uint8_t CP_PHONE_CHAR_UUID128_LE[16];   /* 7b6a0003-... phone -> watch (reserved) */

/* ---- v1 JSON envelope ---- */
typedef enum {
    CP_ACTION_TAP = 1,
    CP_ACTION_CANCEL = 2,
    CP_ACTION_ACK = 3,
} cp_action_type_t;

typedef struct {
    const char *device_id;   /* [A-Za-z0-9_-]{1,64} */
    uint32_t epoch;          /* ep */
    uint32_t seq;            /* seq */
    int64_t timestamp_ms;    /* ts, sender wall clock, epoch ms, >= 0 */
    uint32_t ttl_ms;         /* ttl_ms, 1..65535 */
    cp_action_type_t type;
    const char *tap_target;  /* TAP: optional; NULL omits body */
    bool cancel_has_turn;    /* CANCEL: whether body.turn is present */
    int64_t cancel_turn;     /* CANCEL: 0..2^32-1 */
    int64_t ack_acked_seq;   /* ACK: 0..2^32-1, seq of the TAP being confirmed */
} cp_envelope_t;

bool cp_is_valid_device_id(const char *device_id);
bool cp_is_valid_target(const char *target);

/**
 * Encodes a validated envelope as compact UTF-8 JSON, byte-identical to
 * CompanionWireCodec.encode. Output is NUL-terminated; *out_len excludes the NUL.
 */
cp_status_t cp_encode_envelope(const cp_envelope_t *env, uint8_t *out, size_t out_cap, size_t *out_len);

/* ---- 4-byte frame header chunking ---- */

/** Data bytes per chunk for a given ATT MTU: min(mtu,517) - 3 - 4, at least for mtu >= 23. */
size_t cp_chunk_data_capacity(uint16_t att_mtu);

/** Number of chunks needed, or 0 if the payload/MTU cannot be framed within 32 chunks. */
size_t cp_chunk_count(size_t payload_len, uint16_t att_mtu);

typedef struct {
    const uint8_t *payload;
    size_t payload_len;
    uint8_t frame_id;
    size_t chunk_data;
    uint8_t total_chunks;
    uint8_t next_index;
} cp_chunker_t;

/**
 * Prepares chunking of [payload] for notifications on a link with [att_mtu].
 * Chunk data is min(att_mtu - 3, att_mtu clamped to 23..517) minus the 4-byte header.
 */
cp_status_t cp_chunker_init(cp_chunker_t *c, const uint8_t *payload, size_t payload_len,
                            uint8_t frame_id, uint16_t att_mtu);

/**
 * Writes the next notification packet ([magic, frameId, chunkIndex, totalChunks] + data)
 * into out. Returns CP_OK and sets *out_len; returns CP_ERR_EMPTY_PAYLOAD when done.
 */
cp_status_t cp_chunker_next(cp_chunker_t *c, uint8_t *out, size_t out_cap, size_t *out_len);

/* ---- Watch-side epoch / sequence / frame-id state ---- */
typedef struct {
    char device_id[CP_MAX_DEVICE_ID_LEN + 1];
    uint32_t epoch;
    uint32_t last_seq;     /* last seq handed out in this epoch (0 = none yet) */
    uint8_t next_frame_id; /* wraps 0..255 */
} cp_watch_state_t;

/**
 * Starts state for a boot or re-pair. The persisted epoch (0 if never stored) is
 * incremented so every boot/pair yields a strictly newer epoch (section 2).
 */
cp_status_t cp_watch_state_boot(cp_watch_state_t *s, const char *device_id, uint32_t persisted_epoch);

/** Starts a new epoch (e.g. after re-pairing) and resets seq. */
cp_status_t cp_watch_state_new_epoch(cp_watch_state_t *s);

/** Hands out the next strictly increasing seq in the current epoch, starting at 1. */
cp_status_t cp_watch_state_next_seq(cp_watch_state_t *s, uint32_t *out_seq);

/** Hands out the next frame id (0..255, wrapping). */
uint8_t cp_watch_state_next_frame_id(cp_watch_state_t *s);

#ifdef __cplusplus
}
#endif

#endif /* COMPANION_PROTOCOL_H */
