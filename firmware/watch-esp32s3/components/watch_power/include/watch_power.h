/*
 * Portable AMOLED dim-clock power FSM, wrist-raise detector, AXP2101 battery
 * register decoder, and PCF85063 BCD RTC codec.
 *
 * Clean-room port adapted from reynsys/Sylkron (Apache-2.0).
 * Upstream: https://github.com/reynsys/Sylkron
 * Commit: 8ba505ca37228a2c87b1a8ced4711d8cfd62b4a7
 *
 * Zero ESP-IDF dependencies so host unit tests and the Linux LVGL sim link directly.
 * SPDX-License-Identifier: Apache-2.0
 */
#ifndef WATCH_POWER_H
#define WATCH_POWER_H

#include <stdbool.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

#define WATCH_BRIGHTNESS_ACTIVE    0xFFu
#define WATCH_BRIGHTNESS_DIM_CLOCK 0x28u
#define WATCH_BRIGHTNESS_SLEEP     0x00u

#define WATCH_DEFAULT_ACTIVE_TIMEOUT_MS 15000u
#define WATCH_DEFAULT_DIM_TIMEOUT_MS    30000u

#define WATCH_WRIST_WINDOW_MS   1500u
#define WATCH_WRIST_COOLDOWN_MS 2000u

typedef enum {
    WATCH_DISP_ACTIVE = 0,
    WATCH_DISP_DIM_CLOCK = 1,
    WATCH_DISP_SLEEP = 2,
} watch_disp_state_t;

typedef enum {
    WATCH_WAKE_TOUCH_TAP = 1,
    WATCH_WAKE_BTN_PWR = 2,
    WATCH_WAKE_BTN_BOOT = 3,
    WATCH_WAKE_WRIST_RAISE = 4,
    WATCH_WAKE_NOTIFICATION = 5,
} watch_wake_source_t;

typedef struct {
    watch_disp_state_t state;
    uint32_t active_timeout_ms;
    uint32_t dim_timeout_ms;
    uint64_t last_transition_ms;
    watch_wake_source_t last_wake_source;
} watch_power_fsm_t;

typedef struct {
    bool armed;
    uint64_t armed_at_ms;
    bool has_fired;
    uint64_t last_fire_ms;
} watch_wrist_detector_t;

typedef struct {
    uint8_t percent;
    uint16_t mv;
    bool present;
    bool charging;
    bool usb;
    bool full;
} watch_batt_t;

typedef struct {
    int year;
    int month;
    int day;
    int wday;
    int hour;
    int min;
    int sec;
    bool valid;
} watch_rtc_time_t;

void watch_power_init(watch_power_fsm_t *fsm, uint64_t now_ms,
                      uint32_t active_timeout_ms, uint32_t dim_timeout_ms);
watch_disp_state_t watch_power_tick(watch_power_fsm_t *fsm, uint64_t now_ms);
void watch_power_on_wake(watch_power_fsm_t *fsm, watch_wake_source_t source, uint64_t now_ms);
watch_disp_state_t watch_power_on_pwr_short_press(watch_power_fsm_t *fsm, uint64_t now_ms);
uint8_t watch_power_brightness(const watch_power_fsm_t *fsm);

void watch_wrist_init(watch_wrist_detector_t *det);
bool watch_wrist_feed(watch_wrist_detector_t *det, float ax_g, float ay_g, float az_g,
                      uint64_t now_ms);

void watch_axp2101_decode(uint8_t stat1, uint8_t stat2, uint8_t pct_reg,
                          const uint8_t vbat_regs[2], watch_batt_t *out);

void watch_pcf85063_decode(const uint8_t regs[7], watch_rtc_time_t *out);
void watch_pcf85063_encode(const watch_rtc_time_t *in, uint8_t regs[7]);
void watch_epoch_to_rtc(int64_t epoch_sec, int32_t tz_offset_min, watch_rtc_time_t *out);

#ifdef __cplusplus
}
#endif

#endif /* WATCH_POWER_H */
