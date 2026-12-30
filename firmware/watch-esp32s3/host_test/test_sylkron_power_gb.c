/*
 * Host unit tests for Sylkron watch_power & gadgetbridge_ble components.
 * SPDX-License-Identifier: Apache-2.0
 */
#include <assert.h>
#include <stdio.h>
#include <string.h>

#include "gadgetbridge_ble.h"
#include "watch_board_pins.h"
#include "watch_power.h"

/* Compile-time verification of Waveshare ESP32-S3-Touch-AMOLED-2.06 pinouts. */
_Static_assert(WATCH_LCD_W == 410 && WATCH_LCD_H == 502, "LCD dims");
_Static_assert(WATCH_PIN_I2C_SDA == 15 && WATCH_PIN_I2C_SCL == 14, "I2C pins");
_Static_assert(WATCH_PIN_I2S_MCLK == 16 && WATCH_PIN_I2S_BCLK == 41 &&
               WATCH_PIN_I2S_LRCK == 45 && WATCH_PIN_I2S_DOUT == 40 &&
               WATCH_PIN_I2S_DIN == 42 && WATCH_PIN_PA_EN == 46, "I2S pins");
_Static_assert(WATCH_PIN_LCD_SCK == 11 && WATCH_PIN_LCD_D0 == 4 &&
               WATCH_PIN_LCD_D1 == 5 && WATCH_PIN_LCD_D2 == 6 &&
               WATCH_PIN_LCD_D3 == 7 && WATCH_PIN_LCD_CS == 12 &&
               WATCH_PIN_LCD_RST == 8, "QSPI pins");
_Static_assert(WATCH_PIN_TOUCH_INT == 38 && WATCH_PIN_TOUCH_RST == 9, "Touch pins");
_Static_assert(WATCH_PIN_BTN_BOOT == 0 && WATCH_PIN_BTN_PWR == 10, "Button pins");

static int s_checks;
#define CHECK(cond) do { \
    s_checks++; \
    if (!(cond)) { \
        fprintf(stderr, "FAIL line %d: %s\n", __LINE__, #cond); \
        return 1; \
    } \
} while (0)

int main(void)
{
    /* 1. Encrypted link gate */
    gb_state_t gb;
    gb_state_init(&gb);
    const char *notif_raw = "GB({\"t\":\"notify\",\"id\":42,\"src\":\"Chat\",\"title\":\"Alice\\x27s\",\"body\":atob(\"SGVsbG8=\")})";
    CHECK(gb_on_line(&gb, notif_raw, strlen(notif_raw), false) == GB_ERR_UNSECURED);
    CHECK(gb.notif_count == 0u);

    /* 2. Time sync (setTime + E.setTimeZone) */
    const char *ts_cmd = "setTime(1767052800);E.setTimeZone(-8.0);";
    CHECK(gb_on_line(&gb, ts_cmd, strlen(ts_cmd), true) == GB_OK);
    CHECK(gb.rtc_synced);
    CHECK(gb.tz_offset_min == -480);
    CHECK(gb.last_rtc.year == 2025 && gb.last_rtc.month == 12 && gb.last_rtc.day == 29);
    CHECK(gb.last_rtc.hour == 16 && gb.last_rtc.min == 0);

    /* 3. Notification with \x27 and atob(), then notify- */
    CHECK(gb_on_line(&gb, notif_raw, strlen(notif_raw), true) == GB_OK);
    CHECK(gb.notif_count == 1u);
    CHECK(gb.notifs[0].id == 42);
    CHECK(strcmp(gb.notifs[0].title, "Alice's") == 0);
    CHECK(strcmp(gb.notifs[0].body, "Hello") == 0);
    CHECK(gb.notifs[0].hour == 16u && gb.notifs[0].min == 0u);

    const char *dismiss = "GB({\"t\":\"notify-\",\"id\":42})";
    CHECK(gb_on_line(&gb, dismiss, strlen(dismiss), true) == GB_OK);
    CHECK(gb.notif_count == 0u);

    /* 4. Call incoming / end */
    const char *call_in = "GB({\"t\":\"call\",\"cmd\":\"incoming\",\"name\":\"Bob\",\"number\":\"5550100\"})";
    CHECK(gb_on_line(&gb, call_in, strlen(call_in), true) == GB_OK);
    CHECK(gb.call_active);
    CHECK(strcmp(gb.call_name, "Bob") == 0);
    const char *call_end = "GB({\"t\":\"call\",\"cmd\":\"end\"})";
    CHECK(gb_on_line(&gb, call_end, strlen(call_end), true) == GB_OK);
    CHECK(!gb.call_active);

    /* 5. Media info + state */
    const char *minfo = "GB({\"t\":\"musicinfo\",\"artist\":\"Artist\",\"track\":\"Track\"})";
    const char *mplay = "GB({\"t\":\"musicstate\",\"state\":\"play\"})";
    CHECK(gb_on_line(&gb, minfo, strlen(minfo), true) == GB_OK);
    CHECK(gb_on_line(&gb, mplay, strlen(mplay), true) == GB_OK);
    CHECK(gb.music_playing);
    CHECK(strcmp(gb.music_artist, "Artist") == 0);
    CHECK(strcmp(gb.music_track, "Track") == 0);

    /* 6. Weather explicitly ignored (Decision 2: zero Open-Meteo / wifi_wx) */
    const char *wx = "GB({\"t\":\"weather\",\"temp\":290})";
    CHECK(gb_on_line(&gb, wx, strlen(wx), true) == GB_IGNORED);

    /* 7. Watch -> phone encoders end with CRLF */
    char enc[128];
    watch_batt_t batt;
    const uint8_t vbat[2] = { 0x0Fu, 0xA0u }; /* 4000 mV */
    watch_axp2101_decode(0x28u, 0x20u, 115u, vbat, &batt);
    CHECK(batt.present && batt.usb && batt.charging && !batt.full);
    CHECK(batt.percent == 100u && batt.mv == 4000u);

    size_t n1 = gb_encode_music_cmd("playpause", enc, sizeof(enc));
    CHECK(n1 > 2u && strcmp(enc + n1 - 2u, "\r\n") == 0);
    size_t n2 = gb_encode_call_cmd("reject", enc, sizeof(enc));
    CHECK(n2 > 2u && strcmp(enc + n2 - 2u, "\r\n") == 0);
    size_t n3 = gb_encode_notif_dismiss(42, enc, sizeof(enc));
    CHECK(n3 > 2u && strcmp(enc + n3 - 2u, "\r\n") == 0);
    size_t n4 = gb_encode_status_battery(&batt, enc, sizeof(enc));
    CHECK(n4 > 2u && strcmp(enc + n4 - 2u, "\r\n") == 0 && strstr(enc, "\"bat\":100") != NULL);

    /* 8. Disconnect clears personal notifications */
    gb_state_reset(&gb);
    CHECK(gb.notif_count == 0u && !gb.call_active && !gb.rtc_synced);

    /* 9. AMOLED power FSM: ACTIVE -> DIM_CLOCK -> SLEEP -> ACTIVE */
    watch_power_fsm_t pwr;
    watch_power_init(&pwr, 1000u, 15000u, 30000u);
    CHECK(pwr.state == WATCH_DISP_ACTIVE && watch_power_brightness(&pwr) == WATCH_BRIGHTNESS_ACTIVE);
    CHECK(watch_power_tick(&pwr, 15999u) == WATCH_DISP_ACTIVE);
    CHECK(watch_power_tick(&pwr, 16000u) == WATCH_DISP_DIM_CLOCK);
    CHECK(watch_power_brightness(&pwr) == WATCH_BRIGHTNESS_DIM_CLOCK);
    CHECK(watch_power_tick(&pwr, 45999u) == WATCH_DISP_DIM_CLOCK);
    CHECK(watch_power_tick(&pwr, 46000u) == WATCH_DISP_SLEEP);
    CHECK(watch_power_brightness(&pwr) == WATCH_BRIGHTNESS_SLEEP);
    watch_power_on_wake(&pwr, WATCH_WAKE_TOUCH_TAP, 47000u);
    CHECK(pwr.state == WATCH_DISP_ACTIVE && pwr.last_wake_source == WATCH_WAKE_TOUCH_TAP);
    CHECK(watch_power_on_pwr_short_press(&pwr, 48000u) == WATCH_DISP_DIM_CLOCK);
    CHECK(watch_power_on_pwr_short_press(&pwr, 49000u) == WATCH_DISP_ACTIVE);
    watch_power_on_wake(&pwr, WATCH_WAKE_BTN_BOOT, 50000u);
    CHECK(pwr.last_wake_source == WATCH_WAKE_BTN_BOOT);

    /* 10. Wrist-raise detector + cooldown + noise rejection */
    watch_wrist_detector_t wrist;
    watch_wrist_init(&wrist);
    CHECK(!watch_wrist_feed(&wrist, 0.0f, 0.0f, 0.95f, 100u)); /* already face-up */
    CHECK(!watch_wrist_feed(&wrist, 0.8f, 0.2f, 0.10f, 500u)); /* wrist down -> arm */
    CHECK(!watch_wrist_feed(&wrist, 0.1f, 0.1f, 0.90f, 2500u)); /* outside 1500ms window */
    CHECK(!watch_wrist_feed(&wrist, 0.8f, 0.2f, 0.10f, 3000u)); /* re-arm */
    CHECK(watch_wrist_feed(&wrist, 0.1f, 0.1f, 0.92f, 3800u)); /* fire */
    CHECK(!watch_wrist_feed(&wrist, 0.8f, 0.2f, 0.10f, 4000u)); /* cooldown */
    CHECK(!watch_wrist_feed(&wrist, 0.1f, 0.1f, 0.92f, 4400u)); /* still cooling down */

    /* 11. PCF85063 BCD round-trip */
    uint8_t regs[7];
    watch_rtc_time_t rt_out;
    watch_pcf85063_encode(&gb.last_rtc, regs);
    watch_rtc_time_t sample = { .year = 2026, .month = 12, .day = 30, .wday = 3,
                                .hour = 19, .min = 45, .sec = 59, .valid = true };
    watch_pcf85063_encode(&sample, regs);
    watch_pcf85063_decode(regs, &rt_out);
    CHECK(rt_out.valid && rt_out.year == 2026 && rt_out.month == 12 && rt_out.day == 30);
    CHECK(rt_out.hour == 19 && rt_out.min == 45 && rt_out.sec == 59 && rt_out.wday == 3);

    printf("PASSED: sylkron power & gadgetbridge host tests: %d checks, 0 failures\n", s_checks);
    return 0;
}
