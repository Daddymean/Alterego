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
 * Builds and sends one v1 event to the phone (directly, not queued). Calls are
 * serialised by an internal mutex, so it is safe to call from any task.
 * Returns false if the event could not be encoded or the link is not ready.
 */
bool companion_watch_send(cp_action_type_t type, const char *tap_target, uint32_t acked_seq);
/** Lab only: return the exact emitted TAP seq, never an inferred counter. */
bool companion_watch_send_lab_tap(uint32_t *seq);

typedef enum {
    COMPANION_LAB_OFFLINE, COMPANION_LAB_TAP, COMPANION_LAB_WAIT, COMPANION_LAB_OK
} companion_lab_view_t;
/** Controller runs only on the board task. Render callback is bounded and must
 * not call into companion code; serialization prevents repaint after reset. */
bool companion_downlink_lab_tap(void);
bool companion_downlink_lab_render(bool (*render)(companion_lab_view_t view, void *ctx), void *ctx);
int companion_board_lab_start(void);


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
/** Callback invoked (NimBLE host task) when a new bond has been stored. */
typedef void (*companion_pairing_cb_t)(void);
void companion_ble_set_pairing_cb(companion_pairing_cb_t cb);

/** Starts a new epoch and rotates the pairing-scoped device id (after a new bond). */
void companion_watch_on_new_pairing(void);
/** Explicit bond clear: clears the bond, then starts a new epoch and rotates the id. */
int companion_watch_clear_bond(void);

/* ---- Phone -> watch receiver (companion_downlink_app.c) ---- */
void companion_downlink_init(void);
/** Clears reassembly, ordering state and the current screen (disconnect, new pairing, bond clear). */
void companion_downlink_reset(void);
/** Handles one GATT write packet on 7b6a0003. */
bool companion_downlink_on_write(const uint8_t *packet, size_t len, bool link_secured);
/** Copies the ready pairing-scoped device id, or an empty string while held. */
void companion_watch_device_id(char out[CP_MAX_DEVICE_ID_LEN + 1]);

/* ---- Wake word engine (wake_word_engine.c) ---- */
typedef void (*companion_wake_cb_t)(void);
/** Starts the configured wake-word backend. Returns 0 on success, non-zero if unavailable. */
int companion_wake_word_start(companion_wake_cb_t on_wake);
const char *companion_wake_word_backend_name(void);

#ifdef __cplusplus
}
#endif

#endif /* COMPANION_WATCH_H */
