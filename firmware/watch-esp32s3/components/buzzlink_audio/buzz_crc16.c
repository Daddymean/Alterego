/*
 * CRC-16/CCITT-FALSE (poly 0x1021, init 0xFFFF, no reflection, xorout 0x0000).
 * Adapted from scottli139/beecord (Apache-2.0, f407dca5dfd3ce852f2738ce5d2544540c113ec1).
 * SPDX-License-Identifier: Apache-2.0
 */
#include "buzz_crc16.h"

uint16_t buzz_crc16_update(uint16_t crc, const uint8_t *data, size_t len)
{
    if (data == NULL) return crc;
    for (size_t i = 0u; i < len; i++) {
        crc = (uint16_t)(crc ^ ((uint16_t)data[i] << 8));
        for (int b = 0; b < 8; b++) {
            uint32_t shifted = ((uint32_t)crc) << 1;
            if ((crc & 0x8000u) != 0u) {
                crc = (uint16_t)(shifted ^ 0x1021u);
            } else {
                crc = (uint16_t)shifted;
            }
        }
    }
    return crc;
}

uint16_t buzz_crc16(const uint8_t *data, size_t len)
{
    return buzz_crc16_update(0xFFFFu, data, len);
}
