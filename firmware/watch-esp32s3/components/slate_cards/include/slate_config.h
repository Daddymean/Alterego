/*
 * Slate — declarative dashboard configuration (watch adaptation, zero-malloc C11).
 *
 * Adapted from mateuszsikora/slate firmware/components/slate_config (MIT).
 * Upstream: https://github.com/mateuszsikora/slate
 * Commit: df92781b02f48c96a5254f47443eecc3285672a5
 * SPDX-License-Identifier: MIT
 */
#ifndef SLATE_CONFIG_H
#define SLATE_CONFIG_H

#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

#define SLATE_SCHEMA_MIN        1u
#define SLATE_SCHEMA_MAX        1u

#define SLATE_GRID_COLS         2u
#define SLATE_GRID_ROWS         3u
#define SLATE_MAX_PAGES         4u
#define SLATE_MAX_TILES_PER_PAGE 6u

#define SLATE_ID_MAX            24u
#define SLATE_TITLE_MAX         28u
#define SLATE_LABEL_MAX         28u
#define SLATE_PROVIDER_MAX      16u
#define SLATE_RESOURCE_MAX      28u

typedef enum {
    SLATE_COMP_UNKNOWN = 0,
    SLATE_COMP_LIGHT,
    SLATE_COMP_COVER,
    SLATE_COMP_SENSOR,
    SLATE_COMP_SCENE,
    SLATE_COMP_STATUS,
} slate_component_type_t;

typedef enum {
    SLATE_CFG_OK = 0,
    SLATE_CFG_ERR_NULL,
    SLATE_CFG_ERR_JSON,
    SLATE_CFG_ERR_SCHEMA,
    SLATE_CFG_ERR_HOME_PAGE,
    SLATE_CFG_ERR_DUP_PAGE,
    SLATE_CFG_ERR_LIMIT,
    SLATE_CFG_ERR_TYPE,
    SLATE_CFG_ERR_BOUNDS,
    SLATE_CFG_ERR_OVERLAP,
} slate_cfg_status_t;

typedef struct {
    char id[SLATE_ID_MAX];
    char label[SLATE_LABEL_MAX];
    char provider[SLATE_PROVIDER_MAX];
    char resource[SLATE_RESOURCE_MAX];
    slate_component_type_t component;
    uint8_t col;
    uint8_t row;
    uint8_t w;
    uint8_t h;
    bool has_binding;
} slate_tile_t;

typedef struct {
    char id[SLATE_ID_MAX];
    char title[SLATE_TITLE_MAX];
    slate_tile_t tiles[SLATE_MAX_TILES_PER_PAGE];
    uint8_t tile_count;
} slate_page_t;

typedef struct {
    uint32_t schema;
    char home_page[SLATE_ID_MAX];
    slate_page_t pages[SLATE_MAX_PAGES];
    uint8_t page_count;
} slate_config_t;

const char *slate_cfg_status_str(slate_cfg_status_t st);
const char *slate_component_name(slate_component_type_t comp);
slate_cfg_status_t slate_config_parse(const char *json, size_t len, slate_config_t *out);
int slate_config_find_page(const slate_config_t *cfg, const char *page_id);

#ifdef __cplusplus
}
#endif

#endif /* SLATE_CONFIG_H */
