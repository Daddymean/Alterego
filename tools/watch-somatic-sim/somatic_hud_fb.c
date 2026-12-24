/*
 * 24-bit BMP writer for host visual inspection of the shared somatic_hud renderer.
 * SPDX-License-Identifier: Apache-2.0
 */
#include "somatic_hud_fb.h"

#include <stdio.h>
#include <string.h>

int somatic_hud_write_bmp(const char *path, const uint8_t rgb[SOMATIC_HUD_FB_BYTES])
{
    FILE *f = fopen(path, "wb");
    if (f == NULL) return -1;

    uint32_t row_bytes = (uint32_t)(SOMATIC_HUD_WIDTH * 3);
    uint32_t pad_bytes = (4u - (row_bytes % 4u)) % 4u;
    uint32_t stride = row_bytes + pad_bytes;
    uint32_t img_size = stride * (uint32_t)SOMATIC_HUD_HEIGHT;
    uint32_t file_size = 54u + img_size;

    uint8_t hdr[54];
    memset(hdr, 0, sizeof(hdr));
    hdr[0] = 'B';
    hdr[1] = 'M';
    hdr[2] = (uint8_t)(file_size & 0xFFu);
    hdr[3] = (uint8_t)((file_size >> 8) & 0xFFu);
    hdr[4] = (uint8_t)((file_size >> 16) & 0xFFu);
    hdr[5] = (uint8_t)((file_size >> 24) & 0xFFu);
    hdr[10] = 54u;
    hdr[14] = 40u;
    hdr[18] = (uint8_t)((uint32_t)SOMATIC_HUD_WIDTH & 0xFFu);
    hdr[19] = (uint8_t)(((uint32_t)SOMATIC_HUD_WIDTH >> 8) & 0xFFu);
    hdr[22] = (uint8_t)((uint32_t)SOMATIC_HUD_HEIGHT & 0xFFu);
    hdr[23] = (uint8_t)(((uint32_t)SOMATIC_HUD_HEIGHT >> 8) & 0xFFu);
    hdr[26] = 1u;
    hdr[28] = 24u;
    hdr[34] = (uint8_t)(img_size & 0xFFu);
    hdr[35] = (uint8_t)((img_size >> 8) & 0xFFu);
    hdr[36] = (uint8_t)((img_size >> 16) & 0xFFu);
    hdr[37] = (uint8_t)((img_size >> 24) & 0xFFu);

    if (fwrite(hdr, 1, sizeof(hdr), f) != sizeof(hdr)) {
        fclose(f);
        return -1;
    }

    uint8_t row[SOMATIC_HUD_WIDTH * 3 + 4];
    memset(row, 0, sizeof(row));
    for (int y = SOMATIC_HUD_HEIGHT - 1; y >= 0; y--) {
        for (int x = 0; x < SOMATIC_HUD_WIDTH; x++) {
            size_t src = (size_t)((y * SOMATIC_HUD_WIDTH + x) * 3);
            row[x * 3] = rgb[src + 2];     /* B */
            row[x * 3 + 1] = rgb[src + 1]; /* G */
            row[x * 3 + 2] = rgb[src];     /* R */
        }
        if (fwrite(row, 1, stride, f) != stride) {
            fclose(f);
            return -1;
        }
    }
    return fclose(f) == 0 ? 0 : -1;
}
