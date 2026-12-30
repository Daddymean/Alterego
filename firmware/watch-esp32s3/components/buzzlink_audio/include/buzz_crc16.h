/*
 * CRC-16/CCITT-FALSE (poly 0x1021, init 0xFFFF, no reflection, xorout 0x0000).
 * Adapted from scottli139/beecord (Apache-2.0, f407dca5dfd3ce852f2738ce5d2544540c113ec1).
 * SPDX-License-Identifier: Apache-2.0
 */
#ifndef BUZZ_CRC16_H
#define BUZZ_CRC16_H

#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

uint16_t buzz_crc16_update(uint16_t crc, const uint8_t *data, size_t len);
uint16_t buzz_crc16(const uint8_t *data, size_t len);

#ifdef __cplusplus
}
#endif

#endif /* BUZZ_CRC16_H */
