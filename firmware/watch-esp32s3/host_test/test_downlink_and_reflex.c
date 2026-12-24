/*
 * Host unit tests for Companion Protocol v1 phone-to-watch downlink,
 * somatic HUD model, and Tier-0 watch offline reflex classifier.
 *
 * SPDX-License-Identifier: Apache-2.0
 */
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include "companion_downlink.h"
#include "companion_protocol.h"

static int g_failures = 0;
static int g_checks = 0;

#define CHECK(cond)                                                                   \
    do {                                                                              \
        g_checks++;                                                                   \
        if (!(cond)) {                                                                \
            g_failures++;                                                             \
            printf("FAIL %s:%d: %s\n", __FILE__, __LINE__, #cond);                     \
        }                                                                             \
    } while (0)

static cp_downlink_status_t send_framed(cp_downlink_session_t *s, const char *json,
                                        uint8_t frame_id, uint16_t mtu,
                                        bool link_secure, int64_t now_mono,
                                        int64_t now_wall, cp_downlink_msg_t *out_msg)
{
    cp_chunker_t chunker;
    size_t len = strlen(json);
    CHECK(cp_chunker_init(&chunker, (const uint8_t *)json, len, frame_id, mtu) == CP_OK);
    uint8_t pkt[CP_MAX_PACKET_BYTES];
    size_t pkt_len = 0;
    cp_downlink_status_t last = CP_DL_INCOMPLETE;
    while (cp_chunker_next(&chunker, pkt, sizeof(pkt), &pkt_len) == CP_OK) {
        last = cp_downlink_on_chunk(s, pkt, pkt_len, link_secure, now_mono, now_wall, out_msg);
    }
    return last;
}

static void test_downlink_and_hud_flow(void)
{
    cp_downlink_session_t s;
    cp_downlink_init(&s, "phone-01");
    cp_downlink_msg_t msg;

    const int64_t wall = 1766000000000LL;
    const int64_t mono = 1000LL;

    /* Exact byte-for-byte Kotlin parity vector: state */
    const char *state_json =
        "{\"v\":1,\"dev\":\"phone-01\",\"ep\":3,\"seq\":1,\"ts\":1766000000000,\"ttl_ms\":5000,\"type\":\"state\",\"body\":{\"state\":\"thinking\"}}";
    CHECK(send_framed(&s, state_json, 1, 247, true, mono, wall, &msg) == CP_DL_OK);
    CHECK(msg.type == CP_DL_STATE);
    CHECK(msg.state == CP_HUD_THINKING);
    CHECK(s.hud.screen_state == CP_HUD_THINKING);

    /* Unencrypted link MUST be rejected without advancing watermark. */
    const char *reply_json =
        "{\"v\":1,\"dev\":\"phone-01\",\"ep\":3,\"seq\":2,\"ts\":1766000000000,\"ttl_ms\":5000,\"type\":\"reply\",\"body\":{\"turn\":9,\"text\":\"Buy \\\"Lot 42\\\"\\nMax $52\",\"final\":true}}";
    CHECK(send_framed(&s, reply_json, 2, 23, false, mono + 5, wall, &msg) == CP_DL_ERR_SECURITY);
    CHECK(s.last_seq == 1);

    /* Same message encrypted at minimum MTU 23 (multi-chunk 0xC1 reassembly). */
    CHECK(send_framed(&s, reply_json, 3, 23, true, mono + 10, wall, &msg) == CP_DL_OK);
    CHECK(msg.type == CP_DL_REPLY);
    CHECK(msg.turn == 9);
    CHECK(msg.is_final == true);
    CHECK(strcmp(msg.text, "Buy \"Lot 42\"\nMax $52") == 0);
    CHECK(s.hud.has_reply == true);
    CHECK(s.hud.reply_turn == 9);
    CHECK(s.hud.haptic_pulses == 1);

    /* Duplicate seq MUST drop. */
    CHECK(send_framed(&s, reply_json, 4, 247, true, mono + 20, wall, &msg) == CP_DL_ERR_DUPLICATE);

    /* Somatic cue updates edge color, haptic pulses, and label. */
    const char *som_json =
        "{\"v\":1,\"dev\":\"phone-01\",\"ep\":3,\"seq\":3,\"ts\":1766000000000,\"ttl_ms\":5000,\"type\":\"somatic\",\"body\":{\"turn\":10,\"cue\":\"buy\",\"haptic\":2,\"edge\":\"#43A96E\",\"label\":\"BUY <= $52 (+$32)\"}}";
    CHECK(send_framed(&s, som_json, 5, 247, true, mono + 30, wall, &msg) == CP_DL_OK);
    CHECK(msg.type == CP_DL_SOMATIC);
    CHECK(msg.cue == CP_SOMATIC_BUY);
    CHECK(msg.haptic == 2);
    CHECK(strcmp(msg.edge, "#43A96E") == 0);
    CHECK(strcmp(msg.label, "BUY <= $52 (+$32)") == 0);
    CHECK(s.hud.has_somatic == true);
    CHECK(s.hud.somatic_turn == 10);
    CHECK(s.hud.haptic_pulses == 2);

    /* Supersede retires turn 10 immediately and clears displayed somatic cue. */
    const char *sup_json =
        "{\"v\":1,\"dev\":\"phone-01\",\"ep\":3,\"seq\":4,\"ts\":1766000000000,\"ttl_ms\":5000,\"type\":\"supersede\",\"body\":{\"turn\":10}}";
    CHECK(send_framed(&s, sup_json, 6, 247, true, mono + 40, wall, &msg) == CP_DL_OK);
    CHECK(msg.type == CP_DL_SUPERSEDE);
    CHECK(s.hud.has_somatic == false);
    CHECK(s.hud.superseded_turn == 10);

    /* Late reply for superseded turn 10 MUST be ignored by HUD. */
    const char *late_json =
        "{\"v\":1,\"dev\":\"phone-01\",\"ep\":3,\"seq\":5,\"ts\":1766000000000,\"ttl_ms\":5000,\"type\":\"reply\",\"body\":{\"turn\":10,\"text\":\"Stale $52\",\"final\":true}}";
    CHECK(send_framed(&s, late_json, 7, 247, true, mono + 50, wall, &msg) == CP_DL_OK);
    CHECK(s.hud.reply_turn == 9);
    CHECK(strcmp(s.hud.reply_text, "Buy \"Lot 42\"\nMax $52") == 0);
}

static void test_strict_validation_and_guards(void)
{
    cp_downlink_session_t s;
    cp_downlink_init(&s, "phone-01");
    cp_downlink_msg_t msg;
    const int64_t wall = 1766000000000LL;

    /* Bad hex color */
    const char *bad_hex =
        "{\"v\":1,\"dev\":\"phone-01\",\"ep\":1,\"seq\":1,\"ts\":1766000000000,\"ttl_ms\":5000,\"type\":\"somatic\",\"body\":{\"turn\":1,\"cue\":\"buy\",\"haptic\":2,\"edge\":\"green\",\"label\":\"BUY\"}}";
    CHECK(send_framed(&s, bad_hex, 1, 247, true, 100, wall, &msg) == CP_DL_ERR_INVALID_VALUE);

    /* Bad haptic range */
    const char *bad_hap =
        "{\"v\":1,\"dev\":\"phone-01\",\"ep\":1,\"seq\":1,\"ts\":1766000000000,\"ttl_ms\":5000,\"type\":\"somatic\",\"body\":{\"turn\":1,\"cue\":\"buy\",\"haptic\":4,\"edge\":\"#43A96E\",\"label\":\"BUY\"}}";
    CHECK(send_framed(&s, bad_hap, 2, 247, true, 100, wall, &msg) == CP_DL_ERR_INVALID_VALUE);

    /* Unknown field */
    const char *unk =
        "{\"v\":1,\"dev\":\"phone-01\",\"ep\":1,\"seq\":1,\"ts\":1766000000000,\"ttl_ms\":5000,\"type\":\"state\",\"body\":{\"state\":\"idle\",\"extra\":1}}";
    CHECK(send_framed(&s, unk, 3, 247, true, 100, wall, &msg) == CP_DL_ERR_UNKNOWN_FIELD);

    /* Duplicate field */
    const char *dup =
        "{\"v\":1,\"v\":1,\"dev\":\"phone-01\",\"ep\":1,\"seq\":1,\"ts\":1766000000000,\"ttl_ms\":5000,\"type\":\"supersede\",\"body\":{\"turn\":1}}";
    CHECK(send_framed(&s, dup, 4, 247, true, 100, wall, &msg) == CP_DL_ERR_DUPLICATE_FIELD);

    /* Wrong device_id */
    const char *wrong_dev =
        "{\"v\":1,\"dev\":\"phone-99\",\"ep\":1,\"seq\":1,\"ts\":1766000000000,\"ttl_ms\":5000,\"type\":\"supersede\",\"body\":{\"turn\":1}}";
    CHECK(send_framed(&s, wrong_dev, 5, 247, true, 100, wall, &msg) == CP_DL_ERR_DEVICE_MISMATCH);

    /* Future skew (> 2000ms) */
    const char *future =
        "{\"v\":1,\"dev\":\"phone-01\",\"ep\":1,\"seq\":1,\"ts\":1766000002001,\"ttl_ms\":5000,\"type\":\"supersede\",\"body\":{\"turn\":1}}";
    CHECK(send_framed(&s, future, 6, 247, true, 100, wall, &msg) == CP_DL_ERR_FUTURE_SKEW);

    /* Expired TTL across chunking */
    cp_chunker_t chunker;
    const char *ok_state =
        "{\"v\":1,\"dev\":\"phone-01\",\"ep\":1,\"seq\":1,\"ts\":1766000000000,\"ttl_ms\":50,\"type\":\"state\",\"body\":{\"state\":\"ready\"}}";
    CHECK(cp_chunker_init(&chunker, (const uint8_t *)ok_state, strlen(ok_state), 7, 23) == CP_OK);
    uint8_t pkt[CP_MAX_PACKET_BYTES];
    size_t pkt_len = 0;
    cp_downlink_status_t last = CP_DL_INCOMPLETE;
    int64_t t = 1000;
    while (cp_chunker_next(&chunker, pkt, sizeof(pkt), &pkt_len) == CP_OK) {
        last = cp_downlink_on_chunk(&s, pkt, pkt_len, true, t, wall, &msg);
        t += 100; /* exceed 50ms ttl before completing */
    }
    CHECK(last == CP_DL_ERR_EXPIRED_TTL);

    /* Epoch rollback & reset */
    const char *ep2 =
        "{\"v\":1,\"dev\":\"phone-01\",\"ep\":2,\"seq\":1,\"ts\":1766000000000,\"ttl_ms\":5000,\"type\":\"state\",\"body\":{\"state\":\"listening\"}}";
    CHECK(send_framed(&s, ep2, 8, 247, true, 2000, wall, &msg) == CP_DL_OK);
    const char *ep1 =
        "{\"v\":1,\"dev\":\"phone-01\",\"ep\":1,\"seq\":9,\"ts\":1766000000000,\"ttl_ms\":5000,\"type\":\"state\",\"body\":{\"state\":\"idle\"}}";
    CHECK(send_framed(&s, ep1, 9, 247, true, 2010, wall, &msg) == CP_DL_ERR_OLD_EPOCH);

    cp_downlink_reset(&s);
    CHECK(s.has_epoch == false);
    CHECK(s.hud.screen_state == CP_HUD_IDLE);

    /* Out-of-bounds invalid UTF-8 sequence in raw payload */
    const char *bad_utf8_json =
        "{\"v\":1,\"dev\":\"phone-01\",\"ep\":1,\"seq\":1,\"ts\":1766000000000,\"ttl_ms\":5000,\"type\":\"reply\",\"body\":{\"turn\":1,\"text\":\"\xFF\xFE\",\"final\":true}}";
    CHECK(cp_downlink_decode((const uint8_t *)bad_utf8_json, strlen(bad_utf8_json), &msg) == CP_DL_ERR_INVALID_UTF8);

    /* Unsynced RTC (now_wall_ms == 0) MUST accept realistic phone epoch-ms ts,
     * while still enforcing monotonic TTL and synced future-skew rejection. */
    cp_downlink_reset(&s);
    const char *real_ts =
        "{\"v\":1,\"dev\":\"phone-01\",\"ep\":5,\"seq\":1,\"ts\":1766500000000,\"ttl_ms\":5000,\"type\":\"state\",\"body\":{\"state\":\"ready\"}}";
    CHECK(send_framed(&s, real_ts, 10, 247, true, 500, 0, &msg) == CP_DL_OK);
    CHECK(s.hud.screen_state == CP_HUD_READY);

    cp_chunker_t ttl_chunker;
    const char *real_ts_short_ttl =
        "{\"v\":1,\"dev\":\"phone-01\",\"ep\":5,\"seq\":2,\"ts\":1766500000000,\"ttl_ms\":40,\"type\":\"state\",\"body\":{\"state\":\"thinking\"}}";
    CHECK(cp_chunker_init(&ttl_chunker, (const uint8_t *)real_ts_short_ttl, strlen(real_ts_short_ttl), 11, 23) == CP_OK);
    int64_t unsync_t = 1000;
    cp_downlink_status_t unsync_last = CP_DL_INCOMPLETE;
    while (cp_chunker_next(&ttl_chunker, pkt, sizeof(pkt), &pkt_len) == CP_OK) {
        unsync_last = cp_downlink_on_chunk(&s, pkt, pkt_len, true, unsync_t, 0, &msg);
        unsync_t += 60;
    }
    CHECK(unsync_last == CP_DL_ERR_EXPIRED_TTL);

    const char *real_ts_future =
        "{\"v\":1,\"dev\":\"phone-01\",\"ep\":5,\"seq\":3,\"ts\":1766500002001,\"ttl_ms\":5000,\"type\":\"state\",\"body\":{\"state\":\"idle\"}}";
    CHECK(send_framed(&s, real_ts_future, 12, 247, true, 2000, 1766500000000LL, &msg) == CP_DL_ERR_FUTURE_SKEW);
}

static void test_tier0_reflex_classifier(void)
{
    cp_reflex_result_t r;

    CHECK(cp_reflex_classify("status", &r) == CP_REFLEX_LOCAL_ONLY);
    CHECK(strcmp(r.local_cmd, "status") == 0);

    CHECK(cp_reflex_classify("  BATTERY  ", &r) == CP_REFLEX_LOCAL_ONLY);
    CHECK(cp_reflex_classify("comp.next", &r) == CP_REFLEX_LOCAL_ONLY);
    CHECK(strcmp(r.local_cmd, "comp.next") == 0);
    CHECK(cp_reflex_classify("timer.60", &r) == CP_REFLEX_LOCAL_ONLY);
    CHECK(r.timer_seconds == 60u);
    CHECK(cp_reflex_classify("timer.300", &r) == CP_REFLEX_LOCAL_ONLY);
    CHECK(r.timer_seconds == 300u);

    CHECK(cp_reflex_classify("bid.current", &r) == CP_REFLEX_BLE_TAP);
    CHECK(strcmp(r.tap_target, "bid.current") == 0);
    CHECK(cp_reflex_classify("lot.confirm", &r) == CP_REFLEX_BLE_TAP);
    CHECK(strcmp(r.tap_target, "lot.confirm") == 0);
    CHECK(cp_reflex_classify("lot.pass", &r) == CP_REFLEX_BLE_TAP);
    CHECK(cp_reflex_classify("wake", &r) == CP_REFLEX_BLE_TAP);

    CHECK(cp_reflex_classify("barge_in", &r) == CP_REFLEX_BLE_CANCEL);
    CHECK(cp_reflex_classify("STOP", &r) == CP_REFLEX_BLE_CANCEL);

    CHECK(cp_reflex_classify("rm -rf /", &r) == CP_REFLEX_UNKNOWN);
    CHECK(cp_reflex_classify("", &r) == CP_REFLEX_UNKNOWN);
}

int main(int argc, char **argv)
{
    if (argc > 1 && strcmp(argv[1], "--dump") == 0) {
        const char *vectors[] = {
            "{\"v\":1,\"dev\":\"phone-01\",\"ep\":3,\"seq\":1,\"ts\":1766000000000,\"ttl_ms\":5000,\"type\":\"state\",\"body\":{\"state\":\"thinking\"}}",
            "{\"v\":1,\"dev\":\"phone-01\",\"ep\":3,\"seq\":2,\"ts\":1766000000000,\"ttl_ms\":5000,\"type\":\"reply\",\"body\":{\"turn\":9,\"text\":\"Buy \\\"Lot 42\\\"\\nMax $52\",\"final\":true}}",
            "{\"v\":1,\"dev\":\"phone-01\",\"ep\":3,\"seq\":3,\"ts\":1766000000000,\"ttl_ms\":5000,\"type\":\"somatic\",\"body\":{\"turn\":10,\"cue\":\"buy\",\"haptic\":2,\"edge\":\"#43A96E\",\"label\":\"BUY <= $52 (+$32)\"}}",
            "{\"v\":1,\"dev\":\"phone-01\",\"ep\":3,\"seq\":4,\"ts\":1766000000000,\"ttl_ms\":5000,\"type\":\"supersede\",\"body\":{\"turn\":10}}"
        };
        cp_downlink_msg_t msg;
        for (size_t i = 0; i < sizeof(vectors) / sizeof(vectors[0]); i++) {
            if (cp_downlink_decode((const uint8_t *)vectors[i], strlen(vectors[i]), &msg) != CP_DL_OK) {
                return 1;
            }
            printf("DL %s\n", vectors[i]);
        }
        return 0;
    }
    test_downlink_and_hud_flow();
    test_strict_validation_and_guards();
    test_tier0_reflex_classifier();
    printf("%s: %d checks, %d failures\n", g_failures == 0 ? "PASSED" : "FAILED", g_checks, g_failures);
    return g_failures == 0 ? 0 : 1;
}
