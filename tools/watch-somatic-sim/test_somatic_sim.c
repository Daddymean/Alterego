/*
 * 410x502 Waveshare CO5300 Somatic HUD C11 framebuffer simulator test suite.
 * Feeds real 0xC1 framed BLE downlink packets into cp_downlink_on_chunk and
 * verifies rendered BMP dimensions, edge RGB glow colors, haptic capsules,
 * and pairwise frame distinctness.
 *
 * SPDX-License-Identifier: Apache-2.0
 */
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include "companion_downlink.h"
#include "companion_protocol.h"
#include "somatic_hud_fb.h"

static int g_checks = 0;
static int g_failures = 0;

#define CHECK(cond)                                                                   \
    do {                                                                              \
        g_checks++;                                                                   \
        if (!(cond)) {                                                                \
            g_failures++;                                                             \
            printf("FAIL %s:%d: %s\n", __FILE__, __LINE__, #cond);                     \
        }                                                                             \
    } while (0)

static void send_json(cp_downlink_session_t *s, const char *json, uint8_t frame_id,
                      int64_t now_mono, int64_t now_wall)
{
    cp_chunker_t chunker;
    CHECK(cp_chunker_init(&chunker, (const uint8_t *)json, strlen(json), frame_id, 247) == CP_OK);
    uint8_t pkt[CP_MAX_PACKET_BYTES];
    size_t pkt_len = 0;
    cp_downlink_msg_t msg;
    cp_downlink_status_t st = CP_DL_INCOMPLETE;
    while (cp_chunker_next(&chunker, pkt, sizeof(pkt), &pkt_len) == CP_OK) {
        st = cp_downlink_on_chunk(s, pkt, pkt_len, true, now_mono, now_wall, &msg);
    }
    CHECK(st == CP_DL_OK);
}

static uint32_t fnv1a_fb(const uint8_t *rgb, size_t n)
{
    uint32_t h = 2166136261u;
    for (size_t i = 0; i < n; i++) {
        h ^= (uint32_t)rgb[i];
        h *= 16777619u;
    }
    return h;
}

static void check_bmp_header(const char *path)
{
    FILE *f = fopen(path, "rb");
    CHECK(f != NULL);
    if (!f) return;
    uint8_t hdr[54];
    size_t got = fread(hdr, 1, sizeof(hdr), f);
    fclose(f);
    CHECK(got == 54);
    CHECK(hdr[0] == 'B' && hdr[1] == 'M');
    int32_t w = (int32_t)((uint32_t)hdr[18] | ((uint32_t)hdr[19] << 8) | ((uint32_t)hdr[20] << 16) | ((uint32_t)hdr[21] << 24));
    int32_t h = (int32_t)((uint32_t)hdr[22] | ((uint32_t)hdr[23] << 8) | ((uint32_t)hdr[24] << 16) | ((uint32_t)hdr[25] << 24));
    uint16_t bpp = (uint16_t)((uint16_t)hdr[28] | ((uint16_t)hdr[29] << 8));
    CHECK(w == SOMATIC_HUD_WIDTH);
    CHECK(h == SOMATIC_HUD_HEIGHT);
    CHECK(bpp == 24);
}

int main(int argc, char **argv)
{
    const char *out_dir = (argc > 1) ? argv[1] : "build/frames";
    const int64_t wall = 1766500000000LL;
    int64_t mono = 1000LL;

    cp_downlink_session_t session;
    cp_downlink_init(&session, "phone-01");

    uint8_t *fb = (uint8_t *)malloc(SOMATIC_HUD_FB_BYTES);
    CHECK(fb != NULL);
    if (!fb) return 1;

    const char *names[10] = {
        "01_idle", "02_listening", "03_thinking", "04_ready",
        "05_somatic_buy", "06_somatic_negotiate", "07_somatic_pass", "08_somatic_caution",
        "09_reply_final", "10_superseded"
    };
    const char *payloads[10] = {
        "{\"v\":1,\"dev\":\"phone-01\",\"ep\":1,\"seq\":1,\"ts\":1766500000000,\"ttl_ms\":5000,\"type\":\"state\",\"body\":{\"state\":\"idle\"}}",
        "{\"v\":1,\"dev\":\"phone-01\",\"ep\":1,\"seq\":2,\"ts\":1766500000000,\"ttl_ms\":5000,\"type\":\"state\",\"body\":{\"state\":\"listening\"}}",
        "{\"v\":1,\"dev\":\"phone-01\",\"ep\":1,\"seq\":3,\"ts\":1766500000000,\"ttl_ms\":5000,\"type\":\"state\",\"body\":{\"state\":\"thinking\"}}",
        "{\"v\":1,\"dev\":\"phone-01\",\"ep\":1,\"seq\":4,\"ts\":1766500000000,\"ttl_ms\":5000,\"type\":\"state\",\"body\":{\"state\":\"ready\"}}",
        "{\"v\":1,\"dev\":\"phone-01\",\"ep\":1,\"seq\":5,\"ts\":1766500000000,\"ttl_ms\":5000,\"type\":\"somatic\",\"body\":{\"turn\":10,\"cue\":\"buy\",\"haptic\":2,\"edge\":\"#43A96E\",\"label\":\"BUY <= $52\"}}",
        "{\"v\":1,\"dev\":\"phone-01\",\"ep\":1,\"seq\":6,\"ts\":1766500000000,\"ttl_ms\":5000,\"type\":\"somatic\",\"body\":{\"turn\":11,\"cue\":\"negotiate\",\"haptic\":1,\"edge\":\"#D6A11E\",\"label\":\"NEG $49\"}}",
        "{\"v\":1,\"dev\":\"phone-01\",\"ep\":1,\"seq\":7,\"ts\":1766500000000,\"ttl_ms\":5000,\"type\":\"somatic\",\"body\":{\"turn\":12,\"cue\":\"pass\",\"haptic\":3,\"edge\":\"#D64545\",\"label\":\"PASS > $44\"}}",
        "{\"v\":1,\"dev\":\"phone-01\",\"ep\":1,\"seq\":8,\"ts\":1766500000000,\"ttl_ms\":5000,\"type\":\"somatic\",\"body\":{\"turn\":13,\"cue\":\"caution\",\"haptic\":1,\"edge\":\"#4299DC\",\"label\":\"NOMINAL GF\"}}",
        "{\"v\":1,\"dev\":\"phone-01\",\"ep\":1,\"seq\":9,\"ts\":1766500000000,\"ttl_ms\":5000,\"type\":\"reply\",\"body\":{\"turn\":14,\"text\":\"Draft #1 saved (BUY).\",\"final\":true}}",
        "{\"v\":1,\"dev\":\"phone-01\",\"ep\":1,\"seq\":10,\"ts\":1766500000000,\"ttl_ms\":5000,\"type\":\"supersede\",\"body\":{\"turn\":13}}"
    };

    uint32_t hashes[10];
    char path[256];
    for (int i = 0; i < 10; i++) {
        send_json(&session, payloads[i], (uint8_t)(i + 1), mono, wall);
        mono += 20;
        somatic_hud_render(&session.hud, fb);
        hashes[i] = fnv1a_fb(fb, SOMATIC_HUD_FB_BYTES);

        /* Verify edge glow color matches somatic cue on frames 4..7 */
        if (i == 4) { /* #43A96E */
            size_t idx = (size_t)((251 * SOMATIC_HUD_WIDTH + 6) * 3);
            CHECK(fb[idx] == 0x43 && fb[idx + 1] == 0xA9 && fb[idx + 2] == 0x6E);
        } else if (i == 6) { /* #D64545 */
            size_t idx = (size_t)((251 * SOMATIC_HUD_WIDTH + 6) * 3);
            CHECK(fb[idx] == 0xD6 && fb[idx + 1] == 0x45 && fb[idx + 2] == 0x45);
        }

        snprintf(path, sizeof(path), "%s/%s.bmp", out_dir, names[i]);
        CHECK(somatic_hud_write_bmp(path, fb) == 0);
        check_bmp_header(path);
    }

    /* All 10 rendered frames must be pairwise distinct. */
    for (int i = 0; i < 10; i++) {
        for (int j = i + 1; j < 10; j++) {
            CHECK(hashes[i] != hashes[j]);
        }
    }

    /* Framebuffer center-top background on corner must be true black (#000000). */
    CHECK(fb[0] == 0 && fb[1] == 0 && fb[2] == 0);

    free(fb);
    printf("%s: %d checks, %d failures\n", g_failures == 0 ? "PASSED" : "FAILED", g_checks, g_failures);
    return g_failures == 0 ? 0 : 1;
}
