/*
 * Waveshare ESP32-S3-Touch-AMOLED-2.06 native board support package.
 * Verified pinout from ESP32-S3-Touch-AMOLED-2.06-Schematic-V1.0.pdf.
 *
 * SPDX-License-Identifier: Apache-2.0
 */
#ifndef BOARD_WAVESHARE_206_H
#define BOARD_WAVESHARE_206_H

#include <stdbool.h>
#include <stdint.h>
#include <time.h>

#include "somatic_hud.h"

#ifdef __cplusplus
extern "C" {
#endif

/* CO5300 410x502 AMOLED over QSPI (SPI2_HOST) */
#define WS206_LCD_CS_GPIO    12
#define WS206_LCD_SCK_GPIO   11
#define WS206_LCD_D0_GPIO    4
#define WS206_LCD_D1_GPIO    5
#define WS206_LCD_D2_GPIO    6
#define WS206_LCD_D3_GPIO    7
#define WS206_LCD_RST_GPIO   8
#define WS206_LCD_X_OFFSET   SOMATIC_HUD_CO5300_X_OFFSET

/* Shared I2C bus (I2C_NUM_0) */
#define WS206_I2C_SDA_GPIO   15
#define WS206_I2C_SCL_GPIO   14
#define WS206_I2C_HZ         100000u

/* Touch (FT3168 @ 0x38 or CST820B @ 0x15) */
#define WS206_TOUCH_INT_GPIO 38
#define WS206_TOUCH_RST_GPIO 9
#define WS206_FT3168_ADDR    0x38u
#define WS206_CST820_ADDR    0x15u

/* PMU, IMU, RTC, optional DRV2605L haptics */
#define WS206_AXP2101_ADDR   0x34u
#define WS206_QMI8658_ADDR0  0x6Bu
#define WS206_QMI8658_ADDR1  0x6Au
#define WS206_PCF85063_ADDR  0x51u
#define WS206_DRV2605_ADDR   0x5Au

/* Onboard vibration motor NPN driver (active-high) */
#define WS206_MOTOR_GPIO     18

typedef struct {
    bool display_ready;
    bool touch_ready;
    bool pmu_ready;
    bool imu_ready;
    bool rtc_ready;
    bool drv2605_ready;
} ws206_caps_t;

void ws206_board_init(ws206_caps_t *caps_out);
void ws206_display_set_sleep(bool sleep);
void ws206_display_set_brightness(uint8_t level);
void ws206_display_flush_view(const somatic_hud_view_t *view);

bool ws206_touch_poll_tap(int *out_x, int *out_y);
bool ws206_pmu_read_battery(uint8_t *out_pct, bool *out_charging);
bool ws206_pmu_take_pwr_short_press(void);
bool ws206_imu_read_accel_mg(int16_t *ax_mg, int16_t *ay_mg, int16_t *az_mg);
bool ws206_rtc_read_utc(time_t *out_epoch_sec);
bool ws206_rtc_write_utc(time_t epoch_sec);
void ws206_haptic_set(bool on);

#ifdef __cplusplus
}
#endif

#endif /* BOARD_WAVESHARE_206_H */
