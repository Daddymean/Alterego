/*
 * Companion Protocol v1 — portable phone-to-watch downlink, somatic HUD state
 * machine, and Tier-0 watch offline reflex classifier.
 *
 * Pure C11: no ESP-IDF, FreeRTOS or NimBLE dependencies.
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

#define CP_DL_MAX_REPLY_CODEPOINTS 280u
#define CP_DL_MAX_LABEL_LEN 48u
#define CP_DL_MAX_FUTURE_SKEW_MS 2000LL
#define CP_DL_FRAME_TIMEOUT_MS 2000LL

typedef enum {
    CP_HUD_IDLE = 0,
    CP_HUD_LISTENING = 1,
    CP_HUD_THINKING = 2,
    CP_HUD_READY = 3,
} cp_watch_hud_state_t;

typedef enum {
    CP_SOMATIC_BUY = 1,
    CP_SOMATIC_NEGOTIATE = 2,
    CP_SOMATIC_PASS = 3,
    CP_SOMATIC_CAUTION = 4,
} cp_somatic_cue_t;

typedef enum {
    CP_DL_STATE = 1,
    CP_DL_REPLY = 2,
    CP_DL_SUPERSEDE = 3,
    CP_DL_SOMATIC = 4,
} cp_downlink_type_t;

typedef enum {
    CP_DL_OK = 0,
    CP_DL_INCOMPLETE = 1,
    CP_DL_ERR_SECURITY = 2,
    CP_DL_ERR_FRAME = 3,
    CP_DL_ERR_JSON = 4,
    CP_DL_ERR_UNKNOWN_FIELD = 5,
    CP_DL_ERR_DUPLICATE_FIELD = 6,
    CP_DL_ERR_INVALID_TYPE = 7,
    CP_DL_ERR_INVALID_UTF8 = 8,
    CP_DL_ERR_INVALID_VALUE = 9,
    CP_DL_ERR_OVERSIZE = 10,
    CP_DL_ERR_DEVICE_MISMATCH = 11,
    CP_DL_ERR_FUTURE_SKEW = 12,
    CP_DL_ERR_EXPIRED_TTL = 13,
    CP_DL_ERR_OLD_EPOCH = 14,
    CP_DL_ERR_OUT_OF_ORDER = 15,
    CP_DL_ERR_DUPLICATE = 16,
} cp_downlink_status_t;

typedef struct {
    char device_id[CP_MAX_DEVICE_ID_LEN + 1];
    uint32_t epoch;
    uint32_t seq;
    int64_t timestamp_ms;
    uint32_t ttl_ms;
    cp_downlink_type_t type;
    cp_watch_hud_state_t state;
    uint32_t turn;
    char text[CP_MAX_ENVELOPE_BYTES + 1];
    bool is_final;
    cp_somatic_cue_t cue;
    uint8_t haptic;
    char edge[8]; /* "#RRGGBB\0" */
    char label[CP_DL_MAX_LABEL_LEN + 1];
} cp_downlink_msg_t;

typedef struct {
    cp_watch_hud_state_t screen_state;
    bool has_reply;
    uint32_t reply_turn;
    char reply_text[CP_MAX_ENVELOPE_BYTES + 1];
    bool reply_final;
    bool has_somatic;
    uint32_t somatic_turn;
    cp_somatic_cue_t somatic_cue;
    char somatic_edge[8];
    char somatic_label[CP_DL_MAX_LABEL_LEN + 1];
    uint8_t haptic_pulses;
    bool has_superseded;
    uint32_t superseded_turn;
} cp_hud_state_t;

typedef struct {
    bool active;
    uint8_t frame_id;
    uint8_t total_chunks;
    uint8_t next_index;
    int64_t started_at_ms;
    size_t buffered_len;
    uint8_t buffer[CP_MAX_ENVELOPE_BYTES];
} cp_dl_assembler_t;

typedef struct {
    char expected_device_id[CP_MAX_DEVICE_ID_LEN + 1];
    bool has_epoch;
    uint32_t current_epoch;
    uint32_t last_seq;
    cp_dl_assembler_t asm_buf;
    cp_hud_state_t hud;
} cp_downlink_session_t;

void cp_hud_init(cp_hud_state_t *hud);
void cp_hud_reset(cp_hud_state_t *hud);
void cp_hud_apply(cp_hud_state_t *hud, const cp_downlink_msg_t *msg);

void cp_downlink_init(cp_downlink_session_t *s, const char *expected_device_id);
void cp_downlink_reset(cp_downlink_session_t *s);
cp_downlink_status_t cp_downlink_decode(const uint8_t *payload, size_t len, cp_downlink_msg_t *out);
cp_downlink_status_t cp_downlink_on_chunk(cp_downlink_session_t *s,
                                          const uint8_t *packet,
                                          size_t packet_len,
                                          bool link_secure,
                                          int64_t now_mono_ms,
                                          int64_t now_wall_ms,
                                          cp_downlink_msg_t *out_msg);

/* ---- Tier-0 Watch Offline Reflex Classifier ---- */
typedef enum {
    CP_REFLEX_UNKNOWN = 0,
    CP_REFLEX_LOCAL_ONLY = 1,
    CP_REFLEX_BLE_TAP = 2,
    CP_REFLEX_BLE_CANCEL = 3,
} cp_reflex_kind_t;

typedef struct {
    cp_reflex_kind_t kind;
    char local_cmd[24];
    char tap_target[CP_MAX_TARGET_LEN + 1];
    uint32_t timer_seconds;
} cp_reflex_result_t;

cp_reflex_kind_t cp_reflex_classify(const char *command, cp_reflex_result_t *out);

#ifdef __cplusplus
}
#endif

#endif /* COMPANION_DOWNLINK_H */
