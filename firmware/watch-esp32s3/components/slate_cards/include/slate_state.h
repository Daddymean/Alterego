/*
 * Slate — provider-neutral state store (zero-malloc C11).
 * Holds ONLY resources bound by the active configuration.
 *
 * Adapted from mateuszsikora/slate firmware/components/slate_state (MIT).
 * Upstream: https://github.com/mateuszsikora/slate
 * Commit: df92781b02f48c96a5254f47443eecc3285672a5
 * SPDX-License-Identifier: MIT
 */
#ifndef SLATE_STATE_H
#define SLATE_STATE_H

#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>

#include "slate_config.h"

#ifdef __cplusplus
extern "C" {
#endif

#define SLATE_MAX_BINDINGS   24u
#define SLATE_MAX_PROVIDERS  8u
#define SLATE_UNIT_MAX       12u
#define SLATE_TEXT_MAX       32u

typedef enum {
    SLATE_PROV_UNKNOWN = 0,
    SLATE_PROV_ONLINE,
    SLATE_PROV_DEGRADED,
    SLATE_PROV_OFFLINE,
} slate_prov_status_t;

typedef enum {
    SLATE_VAL_NONE = 0,
    SLATE_VAL_BOOL,
    SLATE_VAL_NUMBER,
    SLATE_VAL_TEXT,
} slate_val_kind_t;

typedef enum {
    SLATE_STATE_OK = 0,
    SLATE_STATE_ERR_NULL,
    SLATE_STATE_ERR_UNBOUND,
    SLATE_STATE_ERR_CAPACITY,
    SLATE_STATE_ERR_TYPE,
} slate_state_status_t;

typedef struct {
    slate_val_kind_t kind;
    bool bool_val;
    bool has_level;
    uint8_t level_pct; /* 0..100 for light brightness / cover position */
    double num_val;
    char unit[SLATE_UNIT_MAX];
    char text[SLATE_TEXT_MAX];
} slate_val_t;

typedef struct {
    char provider[SLATE_PROVIDER_MAX];
    char resource[SLATE_RESOURCE_MAX];
    slate_component_type_t component;
    slate_val_t val;
    bool has_value;
    bool stale;
    uint32_t generation;
} slate_state_entry_t;

typedef struct {
    char provider[SLATE_PROVIDER_MAX];
    slate_prov_status_t status;
} slate_prov_record_t;

typedef struct {
    slate_state_entry_t entries[SLATE_MAX_BINDINGS];
    size_t entry_count;
    slate_prov_record_t providers[SLATE_MAX_PROVIDERS];
    size_t provider_count;
    uint32_t generation;
} slate_state_store_t;

void slate_state_init(slate_state_store_t *st);
slate_state_status_t slate_state_bind(slate_state_store_t *st, const slate_config_t *cfg);
slate_state_status_t slate_state_publish(slate_state_store_t *st, const char *provider,
                                         const char *resource, const slate_val_t *val);
slate_state_status_t slate_state_set_provider_status(slate_state_store_t *st,
                                                     const char *provider,
                                                     slate_prov_status_t status);
const slate_state_entry_t *slate_state_get(const slate_state_store_t *st,
                                           const char *provider,
                                           const char *resource);

#ifdef __cplusplus
}
#endif

#endif /* SLATE_STATE_H */
