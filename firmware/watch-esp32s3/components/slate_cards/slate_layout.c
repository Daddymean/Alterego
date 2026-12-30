/*
 * Slate 410x502 AMOLED watch tile geometry calculations.
 *
 * Adapted from mateuszsikora/slate (MIT).
 * Upstream: https://github.com/mateuszsikora/slate
 * Commit: df92781b02f48c96a5254f47443eecc3285672a5
 * SPDX-License-Identifier: MIT
 */
#include "slate_layout.h"

#include <stddef.h>

bool slate_layout_tile_rect(const slate_tile_t *tile, slate_rect_t *out)
{
    if (tile == NULL || out == NULL) {
        return false;
    }
    if (tile->w == 0u || tile->h == 0u ||
        (uint32_t)tile->col + (uint32_t)tile->w > SLATE_GRID_COLS ||
        (uint32_t)tile->row + (uint32_t)tile->h > SLATE_GRID_ROWS) {
        return false;
    }
    int32_t x = SLATE_GRID_X0 + (int32_t)tile->col * (SLATE_CELL_W + SLATE_GRID_GAP);
    int32_t y = SLATE_GRID_Y0 + (int32_t)tile->row * (SLATE_CELL_H + SLATE_GRID_GAP);
    int32_t w = (int32_t)tile->w * SLATE_CELL_W + ((int32_t)tile->w - 1) * SLATE_GRID_GAP;
    int32_t h = (int32_t)tile->h * SLATE_CELL_H + ((int32_t)tile->h - 1) * SLATE_GRID_GAP;
    if (x < 0 || y < 0 || x + w > WATCH_LCD_W || y + h > SLATE_PAGER_Y) {
        return false;
    }
    out->x = x;
    out->y = y;
    out->w = w;
    out->h = h;
    return true;
}
