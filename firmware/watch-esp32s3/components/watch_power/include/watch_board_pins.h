/*
 * Verified Waveshare ESP32-S3-Touch-AMOLED-2.06 pinouts & I2C addresses.
 * Do not modify without hardware schematic verification.
 * SPDX-License-Identifier: Apache-2.0
 */
#ifndef WATCH_BOARD_PINS_H
#define WATCH_BOARD_PINS_H

/* Display: CO5300 AMOLED 410x502 QSPI */
#define WATCH_LCD_W           410
#define WATCH_LCD_H           502
#define WATCH_PIN_LCD_SCK     11
#define WATCH_PIN_LCD_D0      4
#define WATCH_PIN_LCD_D1      5
#define WATCH_PIN_LCD_D2      6
#define WATCH_PIN_LCD_D3      7
#define WATCH_PIN_LCD_CS      12
#define WATCH_PIN_LCD_RST     8

/* Shared I2C bus (I2C_NUM_1) */
#define WATCH_PIN_I2C_SDA     15
#define WATCH_PIN_I2C_SCL     14
#define WATCH_I2C_ADDR_PCF85063 0x51u
#define WATCH_I2C_ADDR_AXP2101  0x34u
#define WATCH_I2C_ADDR_QMI8658  0x6Bu
#define WATCH_I2C_ADDR_ES8311   0x18u
#define WATCH_I2C_ADDR_ES7210   0x40u

/* Touch (FT3168/FT5x06 0x38 or CST816S 0x15) */
#define WATCH_PIN_TOUCH_INT   38
#define WATCH_PIN_TOUCH_RST   9

/* I2S Audio (ES8311 playback + ES7210 dual mic capture + NS4150B PA) */
#define WATCH_PIN_I2S_MCLK    16
#define WATCH_PIN_I2S_BCLK    41
#define WATCH_PIN_I2S_LRCK    45
#define WATCH_PIN_I2S_DOUT    40
#define WATCH_PIN_I2S_DIN     42
#define WATCH_PIN_PA_EN       46

/* Side buttons */
#define WATCH_PIN_BTN_BOOT    0   /* active low */
#define WATCH_PIN_BTN_PWR     10  /* active high */

#endif /* WATCH_BOARD_PINS_H */
