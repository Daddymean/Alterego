// SPDX-License-Identifier: Apache-2.0
#pragma once
#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>
#define LAB_WIDTH 410
#define LAB_HEIGHT 502
typedef struct { bool armed; uint32_t count; } lab_model_t;
bool lab_touch(lab_model_t *state, bool valid, bool pressed, uint16_t x, uint16_t y);
uint16_t lab_pixel(unsigned x, unsigned y, uint32_t count);
bool lab_render_rows(uint16_t *buffer, size_t capacity, unsigned y, unsigned rows, uint32_t count);
