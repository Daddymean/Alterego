/*
 * Slate encrypted BLE downlink (7b6a0003, magic 0xC2) and optional Kconfig-gated
 * Wi-Fi direct state ingestion (CONFIG_COMPANION_SLATE_WIFI_DIRECT=n).
 *
 * Adapted from mateuszsikora/slate (MIT).
 * Upstream: https://github.com/mateuszsikora/slate
 * Commit: df92781b02f48c96a5254f47443eecc3285672a5
 * SPDX-License-Identifier: MIT
 */
#ifndef SLATE_BLE_TRANSPORT_H
#define SLATE_BLE_TRANSPORT_H

#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>

#include "slate_config.h"
#include "slate_state.h"

#ifdef __cplusplus
extern "C" {
#endif

#define SLATE_BLE_FRAME_MAGIC  0xC2u
#define SLATE_BLE_HEADER_BYTES 4u
#define SLATE_BLE_MAX_PAYLOAD  2048u
#define SLATE_BLE_MAX_CHUNKS   16u

typedef enum {
    SLATE_BLE_OK = 0,
    SLATE_BLE_INCOMPLETE,
    SLATE_BLE_ERR_NULL,
    SLATE_BLE_ERR_UNSECURED,
    SLATE_BLE_ERR_FRAME,
    SLATE_BLE_ERR_OVERSIZE,
    SLATE_BLE_ERR_JSON,
    SLATE_BLE_ERR_OP,
    SLATE_BLE_ERR_CONFIG,
    SLATE_BLE_ERR_STATE,
    SLATE_BLE_ERR_PAGE,
    SLATE_DIRECT_ERR_DISABLED,
} slate_ble_status_t;

typedef struct {
    bool active;
    uint8_t frame_id;
    uint8_t expected_total;
    uint8_t next_index;
    size_t buffered;
    uint8_t buf[SLATE_BLE_MAX_PAYLOAD + 1u];
} slate_ble_asm_t;

typedef struct {
    slate_config_t config;
    bool has_config;
    slate_state_store_t state;
    uint8_t active_page;
    slate_ble_asm_t asm_rx;
    uint32_t accepted;
    uint32_t dropped;
} slate_runtime_t;

void slate_runtime_init(slate_runtime_t *rt);
void slate_runtime_reset(slate_runtime_t *rt);

/* Chunks a JSON payload into [0xC2, frame_id, idx, total] BLE packets. */
size_t slate_ble_chunk_payload(const uint8_t *payload, size_t payload_len,
                               uint8_t frame_id, size_t max_packet_len,
                               uint8_t *out_packets, size_t out_stride,
                               size_t max_chunks, size_t *out_lens);

/* Handles one BLE write packet on 7b6a0003. Rejects unencrypted links fail-closed. */
slate_ble_status_t slate_ble_on_downlink(slate_runtime_t *rt,
                                         const uint8_t *packet, size_t len,
                                         bool link_secured);

/* Optional Wi-Fi HTTP/WS direct state injection (CONFIG_COMPANION_SLATE_WIFI_DIRECT=n). */
slate_ble_status_t slate_direct_on_http_state(slate_runtime_t *rt,
                                              const char *json, size_t len);

#ifdef __cplusplus
}
#endif

#endif /* SLATE_BLE_TRANSPORT_H */
