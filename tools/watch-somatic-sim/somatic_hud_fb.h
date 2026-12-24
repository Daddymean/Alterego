/*
 * BMP writer wrapper around the shared firmware/watch-esp32s3/components/somatic_hud
 * renderer so the host simulator and ESP32-S3 firmware render identical pixels.
 *
 * SPDX-License-Identifier: Apache-2.0
 */
#ifndef SOMATIC_HUD_FB_H
#define SOMATIC_HUD_FB_H

#include <stdint.h>

#include "somatic_hud.h"

#ifdef __cplusplus
extern "C" {
#endif

int somatic_hud_write_bmp(const char *path, const uint8_t rgb[SOMATIC_HUD_FB_BYTES]);

#ifdef __cplusplus
}
#endif

#endif /* SOMATIC_HUD_FB_H */
