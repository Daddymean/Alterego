/*
 * Linux headless virtual-device CI simulator for Waveshare ESP32-S3-Touch-AMOLED-2.06 (410x502).
 * Links REAL portable C11 firmware components (watch_power, gadgetbridge_ble, buzzlink_audio).
 * Desktop/CI only; never linked into watch-esp32s3 firmware.
 *
 * SPDX-License-Identifier: Apache-2.0
 */
#include "lvgl.h"

#include "buzz_audio_watch.h"
#include "buzz_proto.h"
#include "deskbot_face.h"
#include "deskbot_face_ui_lvgl.h"
#include "gadgetbridge_ble.h"
#include "slate_ble_transport.h"
#include "slate_ui_lvgl.h"
#include "voice_dial.h"
#include "voice_dial_ui_lvgl.h"
#include "watch_board_pins.h"
#include "watch_power.h"

#include <errno.h>
#include <stdbool.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>

#define SIM_W WATCH_LCD_W
#define SIM_H WATCH_LCD_H

static uint32_t s_fake_tick;
static uint32_t tick_cb(void) { return s_fake_tick; }
static lv_display_t *s_disp;
static int s_failures;

static void offscreen_flush(lv_display_t *d, const lv_area_t *area, uint8_t *px)
{
    (void)area;
    (void)px;
    lv_display_flush_ready(d);
}

static void put32(unsigned char *p, uint32_t v)
{
    p[0] = (unsigned char)(v & 0xFFu);
    p[1] = (unsigned char)((v >> 8) & 0xFFu);
    p[2] = (unsigned char)((v >> 16) & 0xFFu);
    p[3] = (unsigned char)((v >> 24) & 0xFFu);
}

static void put16(unsigned char *p, uint16_t v)
{
    p[0] = (unsigned char)(v & 0xFFu);
    p[1] = (unsigned char)((v >> 8) & 0xFFu);
}

static bool write_bmp(const char *path, const lv_draw_buf_t *db)
{
    const uint32_t w = db->header.w;
    const uint32_t h = db->header.h;
    const uint32_t stride = db->header.stride;
    const uint32_t row = w * 3u;
    const uint32_t pad = (4u - (row % 4u)) % 4u;
    const uint32_t img = (row + pad) * h;

    unsigned char hdr[54] = {0};
    hdr[0] = 'B';
    hdr[1] = 'M';
    put32(hdr + 2, 54u + img);
    put32(hdr + 10, 54u);
    put32(hdr + 14, 40u);
    put32(hdr + 18, w);
    put32(hdr + 22, h);
    put16(hdr + 26, 1u);
    put16(hdr + 28, 24u);
    put32(hdr + 34, img);

    FILE *f = fopen(path, "wb");
    if (!f) return false;
    bool ok = fwrite(hdr, 1, sizeof(hdr), f) == sizeof(hdr);
    unsigned char *line = calloc(1, row + pad);
    if (!line) {
        fclose(f);
        return false;
    }
    for (int y = (int)h - 1; y >= 0 && ok; y--) {
        const unsigned char *src = db->data + (size_t)y * stride;
        for (uint32_t x = 0; x < w; x++) {
            line[x * 3u + 0u] = src[x * 4u + 0u];
            line[x * 3u + 1u] = src[x * 4u + 1u];
            line[x * 3u + 2u] = src[x * 4u + 2u];
        }
        ok = fwrite(line, 1, row + pad, f) == (row + pad);
    }
    free(line);
    fclose(f);
    return ok;
}

static void check(bool cond, const char *label)
{
    printf("  [%s] %s\n", cond ? "PASS" : "FAIL", label);
    if (!cond) s_failures++;
}

static uint64_t capture_scene(const char *dir, const char *name)
{
    lv_obj_invalidate(lv_screen_active());
    lv_refr_now(s_disp);
    lv_draw_buf_t *snap = lv_snapshot_take(lv_screen_active(), LV_COLOR_FORMAT_XRGB8888);
    if (!snap) {
        check(false, "snapshot failed");
        return 0;
    }
    char path[512];
    snprintf(path, sizeof(path), "%s/%s.bmp", dir, name);
    bool ok = write_bmp(path, snap);
    uint64_t hsh = 1469598103934665603ull;
    uint32_t lit = 0;
    for (uint32_t y = 0; y < snap->header.h; y++) {
        const unsigned char *p = snap->data + (size_t)y * snap->header.stride;
        for (uint32_t x = 0; x < snap->header.w; x++) {
            for (int c = 0; c < 3; c++) {
                hsh ^= p[x * 4u + (uint32_t)c];
                hsh *= 1099511628211ull;
            }
            if (p[x * 4u] > 20 || p[x * 4u + 1u] > 20 || p[x * 4u + 2u] > 20) lit++;
        }
    }
    char msg[160];
    snprintf(msg, sizeof(msg), "%s: %ux%u, %u lit px", name,
             (unsigned)snap->header.w, (unsigned)snap->header.h, (unsigned)lit);
    check(ok && snap->header.w == SIM_W && snap->header.h == SIM_H && lit > 1500u, msg);
    lv_draw_buf_destroy(snap);
    return hsh;
}

static lv_obj_t *make_label(lv_obj_t *parent, const char *text, uint32_t color, int y)
{
    lv_obj_t *l = lv_label_create(parent);
    lv_obj_set_style_text_font(l, &lv_font_unscii_16, 0);
    lv_obj_set_style_text_color(l, lv_color_hex(color), 0);
    lv_label_set_text(l, text);
    lv_obj_set_width(l, 350);
    lv_obj_set_style_text_align(l, LV_TEXT_ALIGN_CENTER, 0);
    lv_label_set_long_mode(l, LV_LABEL_LONG_WRAP);
    lv_obj_align(l, LV_ALIGN_TOP_MID, 0, y);
    return l;
}

static void clear_screen(uint32_t bg_hex)
{
    lv_obj_t *scr = lv_screen_active();
    lv_obj_clean(scr);
    lv_obj_set_style_bg_color(scr, lv_color_hex(bg_hex), 0);
    lv_obj_set_style_bg_opa(scr, LV_OPA_COVER, 0);
    lv_obj_remove_flag(scr, LV_OBJ_FLAG_SCROLLABLE);
}

int main(int argc, char **argv)
{
    const char *dir = "screenshots";
    for (int i = 1; i < argc - 1; i++) {
        if (strcmp(argv[i], "--export-dir") == 0) dir = argv[i + 1];
    }
    if (mkdir(dir, 0755) != 0 && errno != EEXIST) {
        perror(dir);
        return 2;
    }

    lv_init();
    lv_tick_set_cb(tick_cb);
    s_disp = lv_display_create(SIM_W, SIM_H);
    static uint8_t fb[SIM_W * SIM_H * 4];
    lv_display_set_buffers(s_disp, fb, NULL, sizeof(fb), LV_DISPLAY_RENDER_MODE_FULL);
    lv_display_set_flush_cb(s_disp, offscreen_flush);

    watch_power_fsm_t pwr;
    watch_wrist_detector_t wrist;
    gb_state_t gb;
    buzz_audio_fsm_t audio;
    watch_power_init(&pwr, 0u, 15000u, 30000u);
    watch_wrist_init(&wrist);
    gb_state_init(&gb);
    buzz_audio_fsm_init(&audio);

    printf("virtual watch sim: real firmware component integration\n");
    const char *unsec = "GB({\"t\":\"notify\",\"id\":1,\"title\":\"Blocked\",\"body\":\"Unencrypted\"})";
    check(gb_on_line(&gb, unsec, strlen(unsec), false) == GB_ERR_UNSECURED, "gb rejects unencrypted write");

    const char *ts = "setTime(1767052800);E.setTimeZone(-8.0);";
    check(gb_on_line(&gb, ts, strlen(ts), true) == GB_OK && gb.rtc_synced, "gb syncs RTC via setTime");

    /* Scene 1: AMOLED dim-clock AOD */
    check(watch_power_tick(&pwr, 15000u) == WATCH_DISP_DIM_CLOCK, "ACTIVE -> DIM_CLOCK");
    clear_screen(0x000000u);
    lv_obj_t *ring = lv_obj_create(lv_screen_active());
    lv_obj_remove_style_all(ring);
    lv_obj_set_size(ring, 260, 260);
    lv_obj_align(ring, LV_ALIGN_CENTER, 0, -20);
    lv_obj_set_style_radius(ring, LV_RADIUS_CIRCLE, 0);
    lv_obj_set_style_border_width(ring, 3, 0);
    lv_obj_set_style_border_color(ring, lv_color_hex(0x283240u), 0);
    char clk[32];
    snprintf(clk, sizeof(clk), "%02d:%02d", gb.last_rtc.hour, gb.last_rtc.min);
    lv_obj_t *clk_lbl = make_label(lv_screen_active(), clk, 0x5A6578u, 200);
    lv_obj_set_style_transform_scale(clk_lbl, 512, 0);
    make_label(lv_screen_active(), "AMOLED DIM CLOCK (0x28)", 0x3C4656u, 360);
    make_label(lv_screen_active(), "LE SC BLE ONLY", 0x303846u, 400);
    uint64_t h1 = capture_scene(dir, "vsim_01_dim_clock");

    /* Scene 2: Wrist-raise wake + encrypted Gadgetbridge notification */
    check(!watch_wrist_feed(&wrist, 0.8f, 0.2f, 0.1f, 16000u), "wrist down arms detector");
    check(watch_wrist_feed(&wrist, 0.1f, 0.1f, 0.92f, 16600u), "wrist raise triggers wake");
    watch_power_on_wake(&pwr, WATCH_WAKE_WRIST_RAISE, 16600u);
    const char *notif = "GB({\"t\":\"notify\",\"id\":99,\"src\":\"Alterego\",\"title\":\"Pixel 10 Pro\",\"body\":\"Encrypted BLE notification ready\"})";
    check(gb_on_line(&gb, notif, strlen(notif), true) == GB_OK, "gb accepts encrypted notify");
    clear_screen(0x000000u);
    lv_obj_t *card = lv_obj_create(lv_screen_active());
    lv_obj_remove_style_all(card);
    lv_obj_set_size(card, 360, 260);
    lv_obj_align(card, LV_ALIGN_CENTER, 0, 10);
    lv_obj_set_style_bg_color(card, lv_color_hex(0x0E1620u), 0);
    lv_obj_set_style_bg_opa(card, LV_OPA_COVER, 0);
    lv_obj_set_style_border_width(card, 3, 0);
    lv_obj_set_style_border_color(card, lv_color_hex(0x2EE6A6u), 0);
    lv_obj_set_style_radius(card, 20, 0);
    make_label(lv_screen_active(), "NOTIFICATION", 0x2EE6A6u, 70);
    make_label(lv_screen_active(), gb.notifs[0].title, 0xF2F4F8u, 180);
    make_label(lv_screen_active(), gb.notifs[0].body, 0x9FB2C8u, 240);
    make_label(lv_screen_active(), "WAKE: WRIST RAISE", 0x5A7288u, 410);
    uint64_t h2 = capture_scene(dir, "vsim_02_wake_notif");

    /* Scene 3: BOOT starts ES7210 capture + Opus frame slicer + meter */
    buzz_audio_acquire_for_start(&audio);
    int16_t pcm[960];
    for (int i = 0; i < 960; i++) pcm[i] = (int16_t)((i % 2 == 0) ? 14000 : -14000);
    buzz_audio_push_pcm(&audio, pcm, 960u, NULL, NULL);
    uint8_t level = buzz_audio_meter_level(pcm, 320u);
    check(audio.frames_sliced == 3u && level > 30u, "opus slicer produced 3x20ms frames");
    clear_screen(0x000000u);
    make_label(lv_screen_active(), "ES7210 + MICRO-OPUS", 0xF5B942u, 68);
    make_label(lv_screen_active(), "RECORDING 16 kHz", 0xF2F4F8u, 118);
    for (int i = 0; i < 9; i++) {
        int bh = 28 + (i % 4) * 32 + (int)(level / 4u);
        if (bh > 180) bh = 180;
        lv_obj_t *bar = lv_obj_create(lv_screen_active());
        lv_obj_remove_style_all(bar);
        lv_obj_set_size(bar, 20, bh);
        lv_obj_set_style_bg_color(bar, lv_color_hex(0xF5B942u), 0);
        lv_obj_set_style_bg_opa(bar, LV_OPA_COVER, 0);
        lv_obj_set_style_radius(bar, 8, 0);
        lv_obj_align(bar, LV_ALIGN_CENTER, (i - 4) * 34, 10);
    }
    char stats[64];
    snprintf(stats, sizeof(stats), "FRAMES: %u  METER: %u%%", (unsigned)audio.frames_sliced, (unsigned)level);
    make_label(lv_screen_active(), stats, 0xD8DCE4u, 388);
    make_label(lv_screen_active(), "BUZZLINK ENCRYPTED BLE", 0x7A8290u, 424);
    uint64_t h3 = capture_scene(dir, "vsim_03_recording_opus");
    buzz_audio_release_after_start(&audio);

    /* Scene 4: Encrypted Gadgetbridge incoming call overlay */
    const char *call_in = "GB({\"t\":\"call\",\"cmd\":\"incoming\",\"name\":\"Keith\",\"number\":\"555-0199\"})";
    check(gb_on_line(&gb, call_in, strlen(call_in), true) == GB_OK && gb.call_active, "gb call active");
    clear_screen(0x16090Cu);
    lv_obj_t *cring = lv_obj_create(lv_screen_active());
    lv_obj_remove_style_all(cring);
    lv_obj_set_size(cring, 220, 220);
    lv_obj_align(cring, LV_ALIGN_TOP_MID, 0, 100);
    lv_obj_set_style_radius(cring, LV_RADIUS_CIRCLE, 0);
    lv_obj_set_style_border_width(cring, 8, 0);
    lv_obj_set_style_border_color(cring, lv_color_hex(0xFF6B8Bu), 0);
    make_label(lv_screen_active(), "INCOMING CALL", 0xFF6B8Bu, 56);
    make_label(lv_screen_active(), gb.call_name, 0xF2F4F8u, 196);
    make_label(lv_screen_active(), gb.call_number, 0xB8C0CCu, 352);
    make_label(lv_screen_active(), "PWR: REJECT  TAP: ACCEPT", 0x7A8290u, 416);
    uint64_t h4 = capture_scene(dir, "vsim_04_incoming_call");

    /* Scene 5: Declarative Slate JSON-to-LVGL cards over encrypted BLE 0xC2 */
    slate_runtime_t slate_rt;
    slate_runtime_init(&slate_rt);
    static const char slate_cfg_msg[] =
        "{\"op\":\"config\",\"config\":{\"schema\":1,\"home_page\":\"home\",\"pages\":["
        "{\"id\":\"home\",\"title\":\"Slate Home\",\"tiles\":["
        "{\"id\":\"t1\",\"type\":\"light\",\"label\":\"Desk Lamp\",\"col\":0,\"row\":0,\"w\":1,\"h\":1,\"provider\":\"ble\",\"resource\":\"desk_light\"},"
        "{\"id\":\"t2\",\"type\":\"sensor\",\"label\":\"Studio\",\"col\":1,\"row\":0,\"w\":1,\"h\":1,\"provider\":\"ble\",\"resource\":\"room_temp\"},"
        "{\"id\":\"t3\",\"type\":\"cover\",\"label\":\"Blinds\",\"col\":0,\"row\":1,\"w\":2,\"h\":1,\"provider\":\"ble\",\"resource\":\"shade_pos\"},"
        "{\"id\":\"t4\",\"type\":\"scene\",\"label\":\"Focus\",\"col\":0,\"row\":2,\"w\":1,\"h\":1,\"provider\":\"ble\",\"resource\":\"focus_scene\"},"
        "{\"id\":\"t5\",\"type\":\"status\",\"label\":\"Link\",\"col\":1,\"row\":2,\"w\":1,\"h\":1,\"provider\":\"ble\",\"resource\":\"phone_link\"}"
        "]},"
        "{\"id\":\"sys\",\"title\":\"Watch Health\",\"tiles\":["
        "{\"id\":\"s1\",\"type\":\"sensor\",\"label\":\"Battery\",\"col\":0,\"row\":0,\"w\":2,\"h\":1,\"provider\":\"ble\",\"resource\":\"batt_pct\"},"
        "{\"id\":\"s2\",\"type\":\"status\",\"label\":\"Radio\",\"col\":0,\"row\":1,\"w\":2,\"h\":1,\"provider\":\"ble\",\"resource\":\"radio_mode\"}"
        "]}]}}";
    uint8_t pkts[SLATE_BLE_MAX_CHUNKS][244];
    size_t lens[SLATE_BLE_MAX_CHUNKS];
    const char *slate_msgs[6] = {
        slate_cfg_msg,
        "{\"op\":\"state\",\"provider\":\"ble\",\"resource\":\"desk_light\",\"on\":true,\"level\":78}",
        "{\"op\":\"state\",\"provider\":\"ble\",\"resource\":\"room_temp\",\"num\":21.5,\"unit\":\"C\"}",
        "{\"op\":\"state\",\"provider\":\"ble\",\"resource\":\"shade_pos\",\"num\":60,\"unit\":\"%\"}",
        "{\"op\":\"state\",\"provider\":\"ble\",\"resource\":\"phone_link\",\"text\":\"LE SC\"}",
        "{\"op\":\"state\",\"provider\":\"ble\",\"resource\":\"batt_pct\",\"num\":88,\"unit\":\"%\"}"
    };
    for (size_t m = 0u; m < 6u; m++) {
        size_t n = slate_ble_chunk_payload((const uint8_t *)slate_msgs[m], strlen(slate_msgs[m]),
                                           (uint8_t)(m + 1u), 200u, &pkts[0][0], 244u,
                                           SLATE_BLE_MAX_CHUNKS, lens);
        slate_ble_status_t st = SLATE_BLE_ERR_FRAME;
        for (size_t i = 0u; i < n; i++) {
            st = slate_ble_on_downlink(&slate_rt, pkts[i], lens[i], true);
        }
        check(n > 0u && st == SLATE_BLE_OK, "slate BLE 0xC2 message applied");
    }
    check(slate_ui_render_page(lv_screen_active(), &slate_rt), "slate page 1 rendered");
    uint64_t h5 = capture_scene(dir, "vsim_05_slate_cards_ble");

    /* Scene 6: Slate page 2 switched over BLE + provider offline (stale dim state) */
    const char *page2_msgs[2] = {
        "{\"op\":\"page\",\"page\":\"sys\"}",
        "{\"op\":\"provider\",\"provider\":\"ble\",\"status\":\"offline\"}"
    };
    for (size_t m = 0u; m < 2u; m++) {
        size_t n = slate_ble_chunk_payload((const uint8_t *)page2_msgs[m], strlen(page2_msgs[m]),
                                           (uint8_t)(m + 10u), 200u, &pkts[0][0], 244u,
                                           SLATE_BLE_MAX_CHUNKS, lens);
        slate_ble_status_t st = SLATE_BLE_ERR_FRAME;
        for (size_t i = 0u; i < n; i++) {
            st = slate_ble_on_downlink(&slate_rt, pkts[i], lens[i], true);
        }
        check(n > 0u && st == SLATE_BLE_OK, "slate page2/offline message applied");
    }
    check(slate_ui_render_page(lv_screen_active(), &slate_rt), "slate page 2 stale rendered");
    uint64_t h6 = capture_scene(dir, "vsim_06_slate_page2_stale");

    /* Scene 7: 410x502 radial voice/macro dial + IMA ADPCM 0xA1 BLE packet smoke */
    vd_dial_state_t vdial;
    vd_dial_init(&vdial);
    vd_pcm_ring_t vring;
    vd_pcm_ring_init(&vring);
    vd_adpcm_state_t venc;
    vd_adpcm_init(&venc);
    int16_t tone[320];
    for (size_t i = 0u; i < 320u; i++) tone[i] = (int16_t)((int32_t)(i % 32u) * 380 - 6000);
    check(vd_pcm_ring_push(&vring, tone, 320u) == 320u, "voice dial PCM ring pushed 320 samples");
    uint8_t adpcm_pkt[VD_ADPCM_PACKET_BYTES];
    check(vd_pcm_ring_encode_next(&vring, &venc, true, adpcm_pkt) == VD_OK &&
          vd_pcm_ring_encode_next(&vring, &venc, true, adpcm_pkt) == VD_OK,
          "voice dial drained 2 encrypted 86B 0xA1 ADPCM packets");
    check(vd_dial_on_touch(&vdial, (int16_t)VD_DIAL_CENTER_X, (int16_t)(VD_DIAL_CENTER_Y - 124), true),
          "voice dial 12 o'clock PTT sector selected");
    vd_macro_descriptor_t vdesc;
    check(vd_dial_commit_macro(&vdial, true, &vdesc) == VD_OK && vdial.ptt_latched,
          "voice dial PTT latched over encrypted BLE");
    check(voice_dial_ui_render(lv_screen_active(), &vdial, venc.next_seq), "voice dial 410x502 LVGL rendered");
    uint64_t h7 = capture_scene(dir, "vsim_07_voice_dial_adpcm");

    /* Scene 8: 410x502 Deskbot animated companion eye/face engine (HAPPY pose + IMU tilt) */
    db_face_anim_t db_anim;
    db_face_init(&db_anim, 0xA17E2E60u, 0u);
    db_face_set_pose(&db_anim, DB_POSE_HAPPY, 100u);
    db_face_apply_imu_tilt(&db_anim, 0.35f, -0.20f, 120u);
    db_face_frame_t db_frame;
    db_face_step(&db_anim, 400u, &db_frame);
    check(db_frame.pose == DB_POSE_HAPPY && db_frame.left_bbox_h > 40, "deskbot face settled on HAPPY pose");
    check(deskbot_face_ui_render(lv_screen_active(), &db_frame), "deskbot face 410x502 LVGL rendered");
    uint64_t h8 = capture_scene(dir, "vsim_08_deskbot_face");

    uint64_t hashes[8] = {h1, h2, h3, h4, h5, h6, h7, h8};
    bool all_distinct = true;
    for (int i = 0; i < 8; i++) {
        for (int j = i + 1; j < 8; j++) {
            if (hashes[i] == hashes[j]) all_distinct = false;
        }
    }
    check(all_distinct, "all 8 virtual watch scenes pairwise distinct");

    printf("virtual watch sim: %d failures\n", s_failures);
    return s_failures == 0 ? 0 : 1;
}
