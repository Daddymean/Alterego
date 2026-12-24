/*
 * Companion watch firmware — shared app-level declarations.
 * SPDX-License-Identifier: Apache-2.0
 */
#ifndef COMPANION_WATCH_H
#define COMPANION_WATCH_H

#include <stdbool.h>
#include <stdint.h>

#include "companion_protocol.h"

#ifdef __cplusplus
extern "C" {
#endif

/* Default TTL for watch-originated events (ms). Phone measures TTL on its monotonic clock. */
#define COMPANION_DEFAULT_TTL_MS 5000u

typedef enum {
    COMPANION_INPUT_TAP = 1,    /* user tapped the watch -> TAP (optional target) */
    COMPANION_INPUT_BARGE_IN,   /* user barge-in -> CANCEL */
    COMPANION_INPUT_WAKE_WORD,  /* wake word detected -> TAP with target "wake" */
    COMPANION_INPUT_ACK,        /* automatic ACK confirming final reply / somatic cue */
    COMPANION_INPUT_LOCAL_CMD,  /* zero-radio Tier-0 local reflex */
} companion_input_t;

/**
 * Builds and sends one v1 event to the phone (directly, not queued). Calls are
 * serialised by an internal mutex, so it is safe to call from any task.
 * Returns false if the event could not be encoded or the link is not ready.
 */
bool companion_watch_send(cp_action_type_t type, const char *tap_target, uint32_t acked_seq);

/** Current watch wall clock in epoch ms (0 until RTC or phone sets time). */
int64_t companion_watch_wall_clock_ms(void);

/* ---- BLE GATT peripheral (ble_gatt_server.c) ---- */
int companion_ble_start(void);
/** True when a bonded, encrypted central has subscribed to event notifications. */
bool companion_ble_link_ready(void);
/** Current ATT MTU of the subscribed link (23 when unknown). */
uint16_t companion_ble_link_mtu(void);
/** Sends one notification packet on the event characteristic. */
int companion_ble_notify(const uint8_t *packet, uint16_t len);
/** True when a bond is stored in NimBLE's bond store. */
bool companion_ble_bond_stored(void);
/**
 * Explicit user action on the watch: deletes the stored bond (and CCCD records) so a
 * new pairing is allowed again. Nothing else ever deletes the owner's bond.
 */
int companion_ble_clear_bond(void);
/** Answers an active BLE LE SC Numeric Comparison prompt (true = match / accept). */
int companion_ble_confirm_pairing(uint16_t conn_handle, bool accept);

/** Callback invoked (NimBLE host task) when a new bond has been stored. */
typedef void (*companion_pairing_cb_t)(void);
void companion_ble_set_pairing_cb(companion_pairing_cb_t cb);

/** App callbacks invoked by ble_gatt_server.c */
void companion_watch_on_new_pairing(void);
void companion_watch_on_ble_link_change(bool link_ready);
void companion_watch_on_pairing_prompt(uint16_t conn_handle, uint32_t passkey);
int companion_watch_on_ble_write(const uint8_t *packet,
                                 uint16_t pkt_len,
                                 bool link_secure,
                                 int64_t now_mono_ms);

/** Explicit bond clear: clears the bond, then starts a new epoch and rotates the id. */
int companion_watch_clear_bond(void);

/* ---- Wake word engine (wake_word_engine.c) ---- */
typedef void (*companion_wake_cb_t)(void);
/** Starts the configured wake-word backend. Returns 0 on success, non-zero if unavailable. */
int companion_wake_word_start(companion_wake_cb_t on_wake);
const char *companion_wake_word_backend_name(void);

#ifdef __cplusplus
}
#endif

#endif /* COMPANION_WATCH_H */
