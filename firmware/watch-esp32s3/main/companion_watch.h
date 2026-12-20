/*
 * Companion watch firmware — shared app-level declarations (Phase 2 scaffold).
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
    COMPANION_INPUT_TAP = 1,    /* user tapped the watch -> TAP */
    COMPANION_INPUT_BARGE_IN,   /* user barge-in (e.g. long press) -> CANCEL */
    COMPANION_INPUT_WAKE_WORD,  /* wake word detected -> TAP with target "wake" */
} companion_input_t;

/**
 * Builds and queues one v1 event for the phone. Safe to call from any task.
 * Returns false if the event could not be encoded or the link is not ready.
 */
bool companion_watch_send(cp_action_type_t type, const char *tap_target, uint32_t acked_seq);

/* ---- BLE GATT peripheral (ble_gatt_server.c) ---- */
int companion_ble_start(void);
/** True when a bonded, encrypted central has subscribed to event notifications. */
bool companion_ble_link_ready(void);
/** Current ATT MTU of the subscribed link (23 when unknown). */
uint16_t companion_ble_link_mtu(void);
/** Sends one notification packet on the event characteristic. */
int companion_ble_notify(const uint8_t *packet, uint16_t len);

/* ---- Wake word engine (wake_word_engine.c) ---- */
typedef void (*companion_wake_cb_t)(void);
/** Starts the configured wake-word backend. Returns 0 on success, non-zero if unavailable. */
int companion_wake_word_start(companion_wake_cb_t on_wake);
const char *companion_wake_word_backend_name(void);

#ifdef __cplusplus
}
#endif

#endif /* COMPANION_WATCH_H */
