/*
 * Zero-cloud Gadgetbridge BLE protocol handlers (notifications, calls, media, time sync).
 * Strictly gated on bonded + encrypted BLE links (Decision 1).
 * Explicitly excludes wifi_wx / Open-Meteo weather (Decision 2).
 *
 * Clean-room port adapted from reynsys/Sylkron ble.c (Apache-2.0).
 * Upstream: https://github.com/reynsys/Sylkron
 * Commit: 8ba505ca37228a2c87b1a8ced4711d8cfd62b4a7
 * SPDX-License-Identifier: Apache-2.0
 */
#ifndef GADGETBRIDGE_BLE_H
#define GADGETBRIDGE_BLE_H

#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>

#include "watch_power.h"

#ifdef __cplusplus
extern "C" {
#endif

#define GB_MAX_NOTIFS 8u
#define GB_STR_SHORT  32u
#define GB_STR_BODY   96u

typedef enum {
    GB_OK = 0,
    GB_ERR_UNSECURED = 1,
    GB_ERR_INVALID = 2,
    GB_IGNORED = 3,
} gb_status_t;

typedef struct {
    int32_t id;
    char src[GB_STR_SHORT];
    char title[GB_STR_SHORT];
    char body[GB_STR_BODY];
    uint8_t hour;
    uint8_t min;
} gb_notif_t;

typedef struct {
    gb_notif_t notifs[GB_MAX_NOTIFS];
    size_t notif_count;
    uint32_t notif_seq;

    bool call_active;
    char call_name[GB_STR_SHORT];
    char call_number[GB_STR_SHORT];
    uint32_t call_seq;

    char music_artist[GB_STR_SHORT];
    char music_track[GB_STR_SHORT];
    bool music_playing;
    uint32_t music_seq;

    bool find_on;
    uint32_t find_seq;

    int64_t last_epoch_sec;
    int32_t tz_offset_min;
    bool rtc_synced;
    watch_rtc_time_t last_rtc;
    uint32_t time_seq;
} gb_state_t;

void gb_state_init(gb_state_t *st);
void gb_state_reset(gb_state_t *st);

bool gb_js_normalize(const char *in, size_t in_len, char *out, size_t out_cap, size_t *out_len);

gb_status_t gb_on_line(gb_state_t *st, const char *line, size_t len, bool link_secured);

size_t gb_encode_music_cmd(const char *cmd, char *out, size_t cap);
size_t gb_encode_call_cmd(const char *cmd, char *out, size_t cap);
size_t gb_encode_notif_dismiss(int32_t id, char *out, size_t cap);
size_t gb_encode_status_battery(const watch_batt_t *batt, char *out, size_t cap);

#ifdef __cplusplus
}
#endif

#endif /* GADGETBRIDGE_BLE_H */
