/*
 * Companion Protocol v1 — portable watch runtime, SHA-256 /comp export offline
 * triage cache, 0xC2 streaming sync protocol, haptic/sleep scheduler, and IMU
 * wrist-raise filter.
 *
 * Pure C11: zero ESP-IDF, FreeRTOS, NimBLE or dynamic allocation dependencies.
 * SPDX-License-Identifier: Apache-2.0
 */
#ifndef COMPANION_RUNTIME_H
#define COMPANION_RUNTIME_H

#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>

#include "companion_downlink.h"
#include "companion_protocol.h"

#ifdef __cplusplus
extern "C" {
#endif

/* ---- 0xC2 Offline /comp export streaming protocol ---- */
#define CP_COMP_SYNC_MAGIC_V1 0xC2u
#define CP_COMP_FLAG_START 0x01u
#define CP_COMP_FLAG_END 0x02u
#define CP_COMP_HEADER_BYTES 4u
#define CP_MAX_COMP_SNAPSHOT_BYTES 4096u
#define CP_MAX_COMP_ITEMS 24u
#define CP_COMP_TITLE_MAX 48u
#define CP_COMP_SYNC_TIMEOUT_MS 5000LL

/* ---- Runtime timing defaults ---- */
#define CP_DEFAULT_SLEEP_TIMEOUT_MS 8000u
#define CP_HAPTIC_ON_MS 65LL
#define CP_HAPTIC_OFF_MS 55LL
#define CP_WRIST_COOLDOWN_MS 1500LL

/* ---- FIPS 180-4 SHA-256 ---- */
void cp_sha256(const uint8_t *data, size_t len, uint8_t out[32]);
void cp_sha256_hex(const uint8_t *data, size_t len, char out_hex[65]);

/* ---- Offline /comp export cache ---- */
typedef enum {
    CP_COMP_OK = 0,
    CP_COMP_INCOMPLETE = 1,
    CP_COMP_ERR_SECURITY = 2,
    CP_COMP_ERR_FRAME = 3,
    CP_COMP_ERR_TIMEOUT = 4,
    CP_COMP_ERR_OVERSIZE = 5,
    CP_COMP_ERR_UTF8 = 6,
    CP_COMP_ERR_JSON = 7,
    CP_COMP_ERR_SCHEMA = 8,
    CP_COMP_ERR_SHA256 = 9,
    CP_COMP_ERR_COUNT = 10,
    CP_COMP_ERR_PRICE = 11,
} cp_comp_status_t;

typedef struct {
    uint32_t id;
    char title[CP_COMP_TITLE_MAX + 1];
    int64_t net_cents;
    int64_t buy_max_cents;
} cp_comp_item_t;

typedef struct {
    size_t count;
    char sha256_hex[65];
    uint8_t raw_json[CP_MAX_COMP_SNAPSHOT_BYTES];
    size_t raw_len;
    cp_comp_item_t items[CP_MAX_COMP_ITEMS];
} cp_comp_cache_t;

typedef struct {
    uint32_t item_id;
    char title[CP_COMP_TITLE_MAX + 1];
    int64_t net_cents;
    int64_t buy_max_cents;
    int64_t ask_cents;
    cp_somatic_cue_t cue;
    uint8_t haptic;
    char edge[8];
    char label[CP_DL_MAX_LABEL_LEN + 1];
} cp_comp_verdict_t;

typedef struct {
    bool active;
    uint8_t snapshot_id;
    uint8_t next_seq;
    int64_t started_at_ms;
    size_t buffered_len;
    uint8_t buffer[CP_MAX_COMP_SNAPSHOT_BYTES];
} cp_comp_sync_t;

void cp_comp_cache_init(cp_comp_cache_t *cache);
cp_comp_status_t cp_comp_cache_load_json(cp_comp_cache_t *cache, const uint8_t *json, size_t len);
bool cp_comp_cache_lookup(const cp_comp_cache_t *cache,
                          const char *query,
                          int64_t ask_cents,
                          cp_comp_verdict_t *out);

void cp_comp_sync_reset(cp_comp_sync_t *sync);
size_t cp_comp_sync_chunk_count(size_t payload_len, uint16_t att_mtu);
cp_comp_status_t cp_comp_sync_chunk_at(const uint8_t *payload,
                                       size_t payload_len,
                                       uint8_t snapshot_id,
                                       uint16_t att_mtu,
                                       size_t index,
                                       uint8_t *out,
                                       size_t out_cap,
                                       size_t *out_len);
cp_comp_status_t cp_comp_sync_on_chunk(cp_comp_sync_t *sync,
                                       cp_comp_cache_t *cache,
                                       const uint8_t *pkt,
                                       size_t pkt_len,
                                       bool link_secure,
                                       int64_t now_mono_ms);

/* ---- Watch runtime coordinator ---- */
typedef struct {
    cp_downlink_session_t downlink;
    cp_comp_cache_t comp_cache;
    cp_comp_sync_t comp_sync;
    size_t selected_comp_idx;
    bool show_comp_card;

    bool has_active_tap;
    uint32_t active_tap_seq;

    bool screen_awake;
    int64_t last_activity_ms;
    uint32_t sleep_timeout_ms;

    uint8_t haptic_remaining;
    bool haptic_on;
    int64_t haptic_deadline_ms;

    bool timer_running;
    int64_t timer_end_ms;
    bool timer_expired_alert;
    uint32_t last_timer_displayed_sec;

    bool pairing_active;
    uint16_t pairing_conn_handle;
    uint32_t pairing_passkey;

    bool dirty;
} cp_watch_runtime_t;

void cp_runtime_init(cp_watch_runtime_t *rt,
                     const char *expected_phone_id,
                     uint32_t sleep_timeout_ms,
                     int64_t now_ms);
void cp_runtime_on_link_change(cp_watch_runtime_t *rt, bool link_ready, int64_t now_ms);
void cp_runtime_on_new_epoch(cp_watch_runtime_t *rt);
void cp_runtime_note_tap_sent(cp_watch_runtime_t *rt, uint32_t tap_seq, int64_t now_ms);
void cp_runtime_note_cancel_sent(cp_watch_runtime_t *rt, int64_t now_ms);
void cp_runtime_wake(cp_watch_runtime_t *rt, int64_t now_ms);
void cp_runtime_sleep(cp_watch_runtime_t *rt);
void cp_runtime_schedule_haptic(cp_watch_runtime_t *rt, uint8_t pulses, int64_t now_ms);
bool cp_runtime_motor_active(const cp_watch_runtime_t *rt);
void cp_runtime_start_pairing(cp_watch_runtime_t *rt,
                              uint16_t conn_handle,
                              uint32_t passkey,
                              int64_t now_ms);
void cp_runtime_clear_pairing(cp_watch_runtime_t *rt, int64_t now_ms);

cp_downlink_status_t cp_runtime_on_downlink(cp_watch_runtime_t *rt,
                                            const uint8_t *pkt,
                                            size_t pkt_len,
                                            bool link_secure,
                                            int64_t now_mono_ms,
                                            int64_t now_wall_ms,
                                            cp_downlink_msg_t *out_msg,
                                            bool *out_should_ack,
                                            uint32_t *out_ack_seq);
cp_comp_status_t cp_runtime_on_comp_chunk(cp_watch_runtime_t *rt,
                                          const uint8_t *pkt,
                                          size_t pkt_len,
                                          bool link_secure,
                                          int64_t now_mono_ms);
bool cp_runtime_apply_local_reflex(cp_watch_runtime_t *rt,
                                   const cp_reflex_result_t *reflex,
                                   int64_t now_ms);
bool cp_runtime_tick(cp_watch_runtime_t *rt, int64_t now_ms);
bool cp_runtime_consume_dirty(cp_watch_runtime_t *rt);

/* ---- QMI8658 wrist-raise gesture filter ---- */
typedef struct {
    bool armed;
    bool has_fired;
    int64_t last_fire_ms;
} cp_wrist_detector_t;

void cp_wrist_detect_init(cp_wrist_detector_t *det);
bool cp_wrist_detect_step(cp_wrist_detector_t *det,
                          int16_t ax_mg,
                          int16_t ay_mg,
                          int16_t az_mg,
                          int64_t now_ms);

#ifdef __cplusplus
}
#endif

#endif /* COMPANION_RUNTIME_H */
