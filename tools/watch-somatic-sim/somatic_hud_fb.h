/*
 * 410x502 Waveshare ESP32-S3-Touch-AMOLED-2.06 (CO5300) pure-C11 somatic HUD
 * framebuffer renderer. Zero external dependencies, zero dynamic allocations.
 *
 * SPDX-License-Identifier: Apache-2.0
 */
#ifndef SOMATIC_HUD_FB_H
#define SOMATIC_HUD_FB_H

#include <stdint.h>

#include "companion_downlink.h"

#ifdef __cplusplus
extern "C" {
#endif

#define SOMATIC_HUD_WIDTH 410
#define SOMATIC_HUD_HEIGHT 502
#define SOMATIC_HUD_FB_BYTES (SOMATIC_HUD_WIDTH * SOMATIC_HUD_HEIGHT * 3)

void somatic_hud_render(const cp_hud_state_t *hud, uint8_t rgb_out[SOMATIC_HUD_FB_BYTES]);
int somatic_hud_write_bmp(const char *path, const uint8_t rgb[SOMATIC_HUD_FB_BYTES]);

#ifdef __cplusplus
}
#endif

#endif /* SOMATIC_HUD_FB_H */
