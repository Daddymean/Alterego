/*
 * Slate 410x502 AMOLED watch tile layout geometry.
 *
 * Adapted from mateuszsikora/slate (MIT).
 * Upstream: https://github.com/mateuszsikora/slate
 * Commit: df92781b02f48c96a5254f47443eecc3285672a5
 * SPDX-License-Identifier: MIT
 */
#ifndef SLATE_LAYOUT_H
#define SLATE_LAYOUT_H

#include <stdbool.h>
#include <stdint.h>

#include "slate_config.h"
#include "watch_board_pins.h"

#ifdef __cplusplus
extern "C" {
#endif

#define SLATE_BAR_X      16
#define SLATE_BAR_Y      8
#define SLATE_BAR_W      378
#define SLATE_BAR_H      48

#define SLATE_GRID_X0    16
#define SLATE_GRID_Y0    64
#define SLATE_GRID_GAP   12
#define SLATE_CELL_W     183 /* (378 - 12) / 2 */
#define SLATE_CELL_H     124 /* (396 - 24) / 3 */

#define SLATE_PAGER_Y    468
#define SLATE_PAGER_H    24

typedef struct {
    int32_t x;
    int32_t y;
    int32_t w;
    int32_t h;
} slate_rect_t;

bool slate_layout_tile_rect(const slate_tile_t *tile, slate_rect_t *out);

#ifdef __cplusplus
}
#endif

#endif /* SLATE_LAYOUT_H */
