// SPDX-License-Identifier: Apache-2.0
#pragma once
#include "companion_watch.h"
#include <stddef.h>
/* Five consecutive registers starting at touch count 0x02. */
bool board_lab_decode_touch(const uint8_t raw[5], bool *pressed, uint16_t *x, uint16_t *y);
bool board_lab_render_status(companion_lab_view_t view, uint16_t *wire, size_t capacity);
#define BOARD_LAB_STATUS_ROWS 20
