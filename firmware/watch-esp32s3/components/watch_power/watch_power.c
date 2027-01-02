/*
 * Clean-room port adapted from reynsys/Sylkron (Apache-2.0).
 * Upstream: https://github.com/reynsys/Sylkron
 * Commit: 8ba505ca37228a2c87b1a8ced4711d8cfd62b4a7
 * SPDX-License-Identifier: Apache-2.0
 */
#include "watch_power.h"

#include <math.h>
#include <stddef.h>
#include <string.h>

static uint8_t bcd2bin(uint8_t v)
{
    return (uint8_t)(((v >> 4) * 10u) + (v & 0x0Fu));
}

static uint8_t bin2bcd(int v)
{
    if (v < 0) v = 0;
    if (v > 99) v = 99;
    return (uint8_t)((((unsigned)v / 10u) << 4) | ((unsigned)v % 10u));
}

void watch_power_init(watch_power_fsm_t *fsm, uint64_t now_ms,
                      uint32_t active_timeout_ms, uint32_t dim_timeout_ms)
{
    if (fsm == NULL) return;
    fsm->state = WATCH_DISP_ACTIVE;
    fsm->active_timeout_ms = active_timeout_ms > 0u ? active_timeout_ms : WATCH_DEFAULT_ACTIVE_TIMEOUT_MS;
    fsm->dim_timeout_ms = dim_timeout_ms > 0u ? dim_timeout_ms : WATCH_DEFAULT_DIM_TIMEOUT_MS;
    fsm->last_transition_ms = now_ms;
    fsm->last_wake_source = WATCH_WAKE_BTN_PWR;
}

watch_disp_state_t watch_power_tick(watch_power_fsm_t *fsm, uint64_t now_ms)
{
    if (fsm == NULL) return WATCH_DISP_SLEEP;
    if (now_ms < fsm->last_transition_ms) {
        return fsm->state;
    }
    uint64_t elapsed = now_ms - fsm->last_transition_ms;
    if (fsm->state == WATCH_DISP_ACTIVE && elapsed >= (uint64_t)fsm->active_timeout_ms) {
        fsm->state = WATCH_DISP_DIM_CLOCK;
        fsm->last_transition_ms = now_ms;
    } else if (fsm->state == WATCH_DISP_DIM_CLOCK && elapsed >= (uint64_t)fsm->dim_timeout_ms) {
        fsm->state = WATCH_DISP_SLEEP;
        fsm->last_transition_ms = now_ms;
    }
    return fsm->state;
}

void watch_power_on_wake(watch_power_fsm_t *fsm, watch_wake_source_t source, uint64_t now_ms)
{
    if (fsm == NULL) return;
    fsm->state = WATCH_DISP_ACTIVE;
    fsm->last_transition_ms = now_ms;
    fsm->last_wake_source = source;
}

watch_disp_state_t watch_power_on_pwr_short_press(watch_power_fsm_t *fsm, uint64_t now_ms)
{
    if (fsm == NULL) return WATCH_DISP_SLEEP;
    if (fsm->state == WATCH_DISP_ACTIVE) {
        fsm->state = WATCH_DISP_DIM_CLOCK;
        fsm->last_transition_ms = now_ms;
    } else {
        watch_power_on_wake(fsm, WATCH_WAKE_BTN_PWR, now_ms);
    }
    return fsm->state;
}

uint8_t watch_power_brightness(const watch_power_fsm_t *fsm)
{
    if (fsm == NULL) return WATCH_BRIGHTNESS_SLEEP;
    switch (fsm->state) {
    case WATCH_DISP_ACTIVE:
        return WATCH_BRIGHTNESS_ACTIVE;
    case WATCH_DISP_DIM_CLOCK:
        return WATCH_BRIGHTNESS_DIM_CLOCK;
    case WATCH_DISP_SLEEP:
    default:
        return WATCH_BRIGHTNESS_SLEEP;
    }
}

void watch_wrist_init(watch_wrist_detector_t *det)
{
    if (det == NULL) return;
    memset(det, 0, sizeof(*det));
}

bool watch_wrist_feed(watch_wrist_detector_t *det, float ax_g, float ay_g, float az_g,
                      uint64_t now_ms)
{
    if (det == NULL) return false;
    if (det->has_fired && now_ms >= det->last_fire_ms &&
        (now_ms - det->last_fire_ms) < (uint64_t)WATCH_WRIST_COOLDOWN_MS) {
        det->armed = false;
        return false;
    }

    float abs_xy = fabsf(ax_g) + fabsf(ay_g);
    bool is_wrist_down = (az_g < 0.25f) && (abs_xy > 0.65f);
    bool is_face_up = (az_g >= 0.72f) && (fabsf(ax_g) < 0.45f) && (fabsf(ay_g) < 0.45f);

    if (is_wrist_down) {
        det->armed = true;
        det->armed_at_ms = now_ms;
        return false;
    }

    if (det->armed) {
        if (now_ms < det->armed_at_ms || (now_ms - det->armed_at_ms) > (uint64_t)WATCH_WRIST_WINDOW_MS) {
            det->armed = false;
            return false;
        }
        if (is_face_up) {
            det->armed = false;
            det->has_fired = true;
            det->last_fire_ms = now_ms;
            return true;
        }
    }
    return false;
}

void watch_axp2101_decode(uint8_t stat1, uint8_t stat2, uint8_t pct_reg,
                          const uint8_t vbat_regs[2], watch_batt_t *out)
{
    if (out == NULL) return;
    memset(out, 0, sizeof(*out));
    out->present = (stat1 & (1u << 3)) != 0u;
    out->usb = (stat1 & (1u << 5)) != 0u;
    out->charging = ((stat2 >> 5) & 0x03u) == 0x01u;
    out->full = out->usb && ((stat2 & 0x07u) == 0x04u);
    out->percent = pct_reg > 100u ? 100u : pct_reg;
    if (vbat_regs != NULL) {
        out->mv = (uint16_t)((((uint16_t)vbat_regs[0] & 0x1Fu) << 8) | (uint16_t)vbat_regs[1]);
    }
}

void watch_pcf85063_decode(const uint8_t regs[7], watch_rtc_time_t *out)
{
    if (out == NULL) return;
    memset(out, 0, sizeof(*out));
    if (regs == NULL) return;
    out->valid = (regs[0] & 0x80u) == 0u;
    out->sec = (int)bcd2bin((uint8_t)(regs[0] & 0x7Fu));
    out->min = (int)bcd2bin((uint8_t)(regs[1] & 0x7Fu));
    out->hour = (int)bcd2bin((uint8_t)(regs[2] & 0x3Fu));
    out->day = (int)bcd2bin((uint8_t)(regs[3] & 0x3Fu));
    out->wday = (int)(regs[4] & 0x07u);
    out->month = (int)bcd2bin((uint8_t)(regs[5] & 0x1Fu));
    out->year = 2000 + (int)bcd2bin(regs[6]);
}

void watch_pcf85063_encode(const watch_rtc_time_t *in, uint8_t regs[7])
{
    if (in == NULL || regs == NULL) return;
    regs[0] = (uint8_t)(bin2bcd(in->sec) & 0x7Fu);
    regs[1] = (uint8_t)(bin2bcd(in->min) & 0x7Fu);
    regs[2] = (uint8_t)(bin2bcd(in->hour) & 0x3Fu);
    regs[3] = (uint8_t)(bin2bcd(in->day) & 0x3Fu);
    regs[4] = (uint8_t)(in->wday & 0x07);
    regs[5] = (uint8_t)(bin2bcd(in->month) & 0x1Fu);
    regs[6] = bin2bcd(in->year - 2000);
}

/* Howard Hinnant civil_from_days algorithm (public domain) */
void watch_epoch_to_rtc(int64_t epoch_sec, int32_t tz_offset_min, watch_rtc_time_t *out)
{
    if (out == NULL) return;
    memset(out, 0, sizeof(*out));
    int64_t local_sec = epoch_sec + ((int64_t)tz_offset_min * 60LL);
    int64_t days = local_sec / 86400LL;
    int64_t rem = local_sec % 86400LL;
    if (rem < 0) {
        rem += 86400LL;
        days -= 1;
    }

    int64_t z = days + 719468LL;
    int64_t era = (z >= 0 ? z : z - 146096LL) / 146097LL;
    int64_t doe = z - era * 146097LL;
    int64_t yoe = (doe - doe / 1460LL + doe / 36524LL - doe / 146096LL) / 365LL;
    int64_t y = yoe + era * 400LL;
    int64_t doy = doe - (365LL * yoe + yoe / 4LL - yoe / 100LL);
    int64_t mp = (5LL * doy + 2LL) / 153LL;
    int64_t d = doy - (153LL * mp + 2LL) / 5LL + 1LL;
    int64_t m = mp + (mp < 10LL ? 3LL : -9LL);
    y += (m <= 2LL) ? 1LL : 0LL;

    int64_t wday = (days + 4LL) % 7LL;
    if (wday < 0) wday += 7LL;

    out->year = (int)y;
    out->month = (int)m;
    out->day = (int)d;
    out->wday = (int)wday;
    out->hour = (int)(rem / 3600LL);
    out->min = (int)((rem % 3600LL) / 60LL);
    out->sec = (int)(rem % 60LL);
    out->valid = (out->year >= 2000 && out->year <= 2099);
}
