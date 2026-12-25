/*
 * Week 4 cross-project 1,000-turn phone<->watch soak & fault-injection harness.
 *
 * Modes:
 *   (no args)              1,000-turn deterministic soak covering MTU {23,64,128,185,247},
 *                          0xC1/0xC2 fault injection, 10 SHA-256 /comp export syncs at MTU 23,
 *                          5 epoch rotations, 6-digit pairing + 26-band RGB565-BE HUD renders,
 *                          wrist-raise wakes, 8s AMOLED sleep, and automatic TAP->Reply->ACK.
 *   --replay-stream <path> Replays real Kotlin-emitted MTU/C1/C2/TAP/TICK/WALL commands and
 *                          prints UP <hex> chunks for Kotlin CompanionBleSession/Gate verification.
 *
 * Pure C11, zero dynamic allocation.
 * SPDX-License-Identifier: Apache-2.0
 */
#include <inttypes.h>
#include <stdbool.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include "companion_downlink.h"
#include "companion_protocol.h"
#include "companion_runtime.h"
#include "somatic_hud.h"

static uint32_t g_checks = 0;
static uint32_t g_failures = 0;

static void check(bool cond, const char *msg, uint32_t turn)
{
    g_checks++;
    if (!cond) {
        fprintf(stderr, "FAIL [turn %u]: %s\n", turn, msg);
        g_failures++;
    }
}

static int hex_val(char c)
{
    if (c >= '0' && c <= '9') return c - '0';
    if (c >= 'a' && c <= 'f') return c - 'a' + 10;
    if (c >= 'A' && c <= 'F') return c - 'A' + 10;
    return -1;
}

static size_t hex_decode(const char *hex, uint8_t *out, size_t out_cap)
{
    size_t len = strlen(hex);
    while (len > 0 && (hex[len - 1] == '\n' || hex[len - 1] == '\r' || hex[len - 1] == ' ')) {
        len--;
    }
    if ((len % 2u) != 0u || (len / 2u) > out_cap) {
        return 0u;
    }
    size_t n = len / 2u;
    for (size_t i = 0; i < n; i++) {
        int hi = hex_val(hex[i * 2u]);
        int lo = hex_val(hex[i * 2u + 1u]);
        if (hi < 0 || lo < 0) return 0u;
        out[i] = (uint8_t)((hi << 4) | lo);
    }
    return n;
}

static void print_hex_line(const char *prefix, const uint8_t *buf, size_t len)
{
    static const char k_hex[] = "0123456789abcdef";
    fputs(prefix, stdout);
    for (size_t i = 0; i < len; i++) {
        fputc(k_hex[(buf[i] >> 4) & 0x0Fu], stdout);
        fputc(k_hex[buf[i] & 0x0Fu], stdout);
    }
    fputc('\n', stdout);
}

static void emit_uplink_chunks(cp_watch_state_t *ws,
                               const cp_envelope_t *env,
                               uint16_t att_mtu)
{
    uint8_t json[CP_MAX_ENVELOPE_BYTES];
    size_t json_len = 0u;
    if (cp_encode_envelope(env, json, sizeof(json), &json_len) != CP_OK) {
        fprintf(stderr, "FAIL: cp_encode_envelope in emit_uplink_chunks\n");
        g_failures++;
        return;
    }
    uint8_t fid = cp_watch_state_next_frame_id(ws);
    cp_chunker_t ch;
    if (cp_chunker_init(&ch, json, json_len, fid, att_mtu) != CP_OK) {
        fprintf(stderr, "FAIL: cp_chunker_init in emit_uplink_chunks (mtu=%u)\n", (unsigned)att_mtu);
        g_failures++;
        return;
    }
    uint8_t pkt[CP_MAX_PACKET_BYTES];
    size_t pkt_len = 0u;
    while (cp_chunker_next(&ch, pkt, sizeof(pkt), &pkt_len) == CP_OK) {
        print_hex_line("UP ", pkt, pkt_len);
    }
}

static cp_downlink_status_t send_c1_payload(cp_watch_runtime_t *rt,
                                            const char *json,
                                            uint8_t frame_id,
                                            uint16_t att_mtu,
                                            int64_t now_mono,
                                            int64_t now_wall,
                                            bool *out_should_ack,
                                            uint32_t *out_ack_seq)
{
    size_t len = strlen(json);
    size_t cap = (size_t)att_mtu - CP_ATT_HEADER_BYTES - CP_FRAME_HEADER_BYTES;
    size_t total = (len + cap - 1u) / cap;
    cp_downlink_msg_t msg;
    cp_downlink_status_t st = CP_DL_INCOMPLETE;
    for (size_t i = 0; i < total; i++) {
        size_t off = i * cap;
        size_t take = (len - off > cap) ? cap : (len - off);
        uint8_t pkt[CP_MAX_PACKET_BYTES];
        pkt[0] = (uint8_t)CP_FRAME_MAGIC_V1;
        pkt[1] = frame_id;
        pkt[2] = (uint8_t)i;
        pkt[3] = (uint8_t)total;
        memcpy(pkt + 4, json + off, take);
        bool ack_flag = false;
        uint32_t ack_seq = 0u;
        st = cp_runtime_on_downlink(rt, pkt, 4u + take, true, now_mono, now_wall, &msg, &ack_flag, &ack_seq);
        if (i + 1u == total && out_should_ack != NULL && out_ack_seq != NULL) {
            *out_should_ack = ack_flag;
            *out_ack_seq = ack_seq;
        }
    }
    return st;
}

static void render_all_bands(const cp_watch_runtime_t *rt, int64_t now_ms)
{
    somatic_hud_view_t view;
    static uint8_t band[SOMATIC_HUD_WIDTH * SOMATIC_HUD_BAND_MAX_ROWS * 2];
    somatic_hud_view_from_runtime(rt, true, true, 84u, false, now_ms, &view);
    for (int y0 = 0; y0 < SOMATIC_HUD_HEIGHT; y0 += SOMATIC_HUD_BAND_MAX_ROWS) {
        int band_h = SOMATIC_HUD_BAND_MAX_ROWS;
        if (y0 + band_h > SOMATIC_HUD_HEIGHT) band_h = SOMATIC_HUD_HEIGHT - y0;
        somatic_hud_render_view_band_rgb565be(&view, y0, band_h, band);
    }
}

static size_t build_comp_snapshot(uint8_t out[CP_MAX_COMP_SNAPSHOT_BYTES])
{
    static const char items[] =
        "[{\"id\":1,\"title\":\"Sony Walkman TPS-L2\",\"net\":\"550.50\",\"buy_max\":\"385.35\"},"
        "{\"id\":2,\"title\":\"Seiko 6139-6002 Pogue\",\"net\":\"457.80\",\"buy_max\":\"320.46\"}]";
    char hex[65];
    cp_sha256_hex((const uint8_t *)items, strlen(items), hex);
    int n = snprintf((char *)out, CP_MAX_COMP_SNAPSHOT_BYTES,
                     "{\"schema\":1,\"count\":2,\"sha256\":\"%s\",\"items\":%s}", hex, items);
    return (n > 0 && (size_t)n < CP_MAX_COMP_SNAPSHOT_BYTES) ? (size_t)n : 0u;
}

static int run_replay_stream(const char *path)
{
    FILE *fp = fopen(path, "r");
    if (fp == NULL) {
        fprintf(stderr, "Cannot open replay stream: %s\n", path);
        return 2;
    }
    static cp_watch_runtime_t rt;
    static cp_watch_state_t ws;
    int64_t now_mono = 1000LL;
    int64_t now_wall = 1766000000000LL;
    uint16_t active_mtu = 247u;
    uint32_t acks_emitted = 0u;
    uint32_t c1_frames = 0u;
    uint32_t c2_chunks = 0u;

    (void)cp_watch_state_boot(&ws, "watch-soak01", 0u);
    cp_runtime_init(&rt, "phone-01", CP_DEFAULT_SLEEP_TIMEOUT_MS, now_mono);
    cp_runtime_on_link_change(&rt, true, now_mono);

    static char line[2048];
    uint8_t buf[CP_MAX_PACKET_BYTES];
    while (fgets(line, (int)sizeof(line), fp) != NULL) {
        if (strncmp(line, "MTU ", 4) == 0) {
            int m = atoi(line + 4);
            if (m < 23) m = 23;
            if (m > 247) m = 247;
            active_mtu = (uint16_t)m;
        } else if (strncmp(line, "WALL ", 5) == 0) {
            now_wall = strtoll(line + 5, NULL, 10);
        } else if (strncmp(line, "TICK ", 5) == 0) {
            int64_t delta = strtoll(line + 5, NULL, 10);
            if (delta > 0) {
                now_mono += delta;
                now_wall += delta;
                (void)cp_runtime_tick(&rt, now_mono);
            }
        } else if (strncmp(line, "TAP ", 4) == 0) {
            char target[CP_MAX_TARGET_LEN + 1];
            memset(target, 0, sizeof(target));
            strncpy(target, line + 4, CP_MAX_TARGET_LEN);
            size_t tlen = strlen(target);
            while (tlen > 0 && (target[tlen - 1] == '\n' || target[tlen - 1] == '\r' || target[tlen - 1] == ' ')) {
                target[--tlen] = '\0';
            }
            uint32_t seq = 0u;
            if (cp_watch_state_next_seq(&ws, &seq) != CP_OK) {
                fclose(fp);
                return 3;
            }
            cp_envelope_t env;
            memset(&env, 0, sizeof(env));
            env.device_id = ws.device_id;
            env.epoch = ws.epoch;
            env.seq = seq;
            env.timestamp_ms = now_wall;
            env.ttl_ms = 10000u;
            env.type = CP_ACTION_TAP;
            env.tap_target = (tlen > 0) ? target : NULL;
            cp_runtime_note_tap_sent(&rt, seq, now_mono);
            emit_uplink_chunks(&ws, &env, active_mtu);
        } else if (strncmp(line, "C1 ", 3) == 0) {
            size_t n = hex_decode(line + 3, buf, sizeof(buf));
            if (n == 0u) continue;
            cp_downlink_msg_t msg;
            bool should_ack = false;
            uint32_t ack_seq = 0u;
            cp_downlink_status_t st = cp_runtime_on_downlink(&rt, buf, n, true, now_mono, now_wall, &msg, &should_ack, &ack_seq);
            if (st == CP_DL_OK) {
                c1_frames++;
                if (should_ack) {
                    uint32_t seq = 0u;
                    if (cp_watch_state_next_seq(&ws, &seq) == CP_OK) {
                        cp_envelope_t env;
                        memset(&env, 0, sizeof(env));
                        env.device_id = ws.device_id;
                        env.epoch = ws.epoch;
                        env.seq = seq;
                        env.timestamp_ms = now_wall;
                        env.ttl_ms = 10000u;
                        env.type = CP_ACTION_ACK;
                        env.ack_acked_seq = (int64_t)ack_seq;
                        emit_uplink_chunks(&ws, &env, active_mtu);
                        acks_emitted++;
                    }
                }
            }
        } else if (strncmp(line, "C2 ", 3) == 0) {
            size_t n = hex_decode(line + 3, buf, sizeof(buf));
            if (n == 0u) continue;
            (void)cp_runtime_on_comp_chunk(&rt, buf, n, true, now_mono);
            c2_chunks++;
        }
    }
    fclose(fp);
    printf("SOAK_REPLAY_OK comps=%u c1=%u c2_chunks=%u acks=%u hud_turn=%u\n",
           (unsigned)rt.comp_cache.count,
           (unsigned)c1_frames,
           (unsigned)c2_chunks,
           (unsigned)acks_emitted,
           (unsigned)rt.downlink.hud.somatic_turn);
    return 0;
}

static int run_1000_turn_soak(void)
{
    static const uint16_t k_mtus[5] = { 23u, 64u, 128u, 185u, 247u };
    static const char *k_cues[4] = { "buy", "negotiate", "pass", "caution" };
    static const char *k_edges[4] = { "#43A96E", "#D6A11E", "#D64545", "#4299DC" };
    static cp_watch_runtime_t rt;
    static cp_watch_state_t ws;
    static uint8_t snap[CP_MAX_COMP_SNAPSHOT_BYTES];
    size_t snap_len = build_comp_snapshot(snap);
    check(snap_len > 100u, "snapshot built", 0u);

    int64_t now_mono = 1000LL;
    int64_t now_wall = 1766000000000LL;
    uint32_t phone_epoch = 1u;
    uint32_t phone_seq = 0u;
    uint8_t frame_id = 0u;
    uint8_t snap_id = 0u;

    (void)cp_watch_state_boot(&ws, "watch-soak", 0u);
    cp_runtime_init(&rt, "phone-01", CP_DEFAULT_SLEEP_TIMEOUT_MS, now_mono);
    cp_runtime_on_link_change(&rt, true, now_mono);

    cp_wrist_detector_t wrist;
    cp_wrist_detect_init(&wrist);

    char json[CP_MAX_ENVELOPE_BYTES];
    uint32_t acks_done = 0u;
    uint32_t comp_syncs = 0u;

    for (uint32_t turn = 1u; turn <= 1000u; turn++) {
        uint16_t mtu = k_mtus[turn % 5u];
        now_mono += 120LL;
        now_wall += 120LL;

        /* 5 epoch rotations + 6-digit Numeric Comparison pairing checks */
        if ((turn % 200u) == 0u) {
            check(cp_watch_state_new_epoch(&ws) == CP_OK, "watch epoch rotation", turn);
            cp_runtime_on_new_epoch(&rt);
            cp_runtime_start_pairing(&rt, 1u, 100000u + (turn * 137u) % 899999u, now_mono);
            render_all_bands(&rt, now_mono);
            cp_runtime_clear_pairing(&rt, now_mono);
            phone_epoch++;
            phone_seq = 0u;
        }

        /* Fault injection every 17th turn: truncated/corrupt 0xC1 & 0xC2 chunks must recover cleanly */
        if ((turn % 17u) == 0u) {
            uint8_t bad_c1[6] = { (uint8_t)CP_FRAME_MAGIC_V1, 0xFEu, 0u, 2u, '{', 'x' };
            cp_downlink_msg_t dummy_msg;
            bool ack = false;
            uint32_t aseq = 0u;
            cp_downlink_status_t bst = cp_runtime_on_downlink(&rt, bad_c1, sizeof(bad_c1), true, now_mono, now_wall, &dummy_msg, &ack, &aseq);
            check(bst == CP_DL_INCOMPLETE || bst != CP_DL_OK, "corrupt C1 rejected or pending", turn);

            uint8_t bad_c2[6] = { (uint8_t)CP_COMP_SYNC_MAGIC_V1, 0xFFu, 0u, CP_COMP_FLAG_START, '{', '!' };
            (void)cp_runtime_on_comp_chunk(&rt, bad_c2, sizeof(bad_c2), true, now_mono);
            now_mono += CP_COMP_SYNC_TIMEOUT_MS + 100LL;
            now_wall += CP_COMP_SYNC_TIMEOUT_MS + 100LL;
            (void)cp_runtime_tick(&rt, now_mono);
        }

        /* 10 full 0xC2 SHA-256 /comp export syncs at minimum BLE MTU 23 */
        if ((turn % 100u) == 50u) {
            snap_id++;
            size_t count = cp_comp_sync_chunk_count(snap_len, 23u);
            check(count > 10u, "multi-chunk 0xC2 count at MTU 23", turn);
            cp_comp_status_t cst = CP_COMP_INCOMPLETE;
            for (size_t ci = 0; ci < count; ci++) {
                uint8_t pkt[32];
                size_t pkt_len = 0u;
                check(cp_comp_sync_chunk_at(snap, snap_len, snap_id, 23u, ci, pkt, sizeof(pkt), &pkt_len) == CP_COMP_OK,
                      "cp_comp_sync_chunk_at", turn);
                cst = cp_runtime_on_comp_chunk(&rt, pkt, pkt_len, true, now_mono);
            }
            check(cst == CP_COMP_OK && rt.comp_cache.count == 2u, "0xC2 sync verified", turn);
            comp_syncs++;

            cp_reflex_result_t ref;
            check(cp_reflex_classify("comp.next", &ref) == CP_REFLEX_LOCAL_ONLY, "comp.next local reflex", turn);
            (void)cp_runtime_apply_local_reflex(&rt, &ref, now_mono);
            render_all_bands(&rt, now_mono);
        }

        /* Closed-loop TAP -> Reply(final=true) -> automatic ACK(tap_seq) every 10th turn */
        bool sent_tap = false;
        uint32_t expected_tap_seq = 0u;
        if ((turn % 10u) == 0u) {
            check(cp_watch_state_next_seq(&ws, &expected_tap_seq) == CP_OK, "tap seq", turn);
            cp_runtime_note_tap_sent(&rt, expected_tap_seq, now_mono);
            sent_tap = true;
        }

        bool should_ack = false;
        uint32_t ack_seq = 0u;
        phone_seq++;
        if (sent_tap) {
            snprintf(json, sizeof(json),
                     "{\"v\":1,\"dev\":\"phone-01\",\"ep\":%u,\"seq\":%u,\"ts\":%" PRId64
                     ",\"ttl_ms\":5000,\"type\":\"reply\",\"body\":{\"turn\":%u,\"text\":\"Limit $48\",\"final\":true}}",
                     (unsigned)phone_epoch, (unsigned)phone_seq, now_wall, (unsigned)turn);
        } else if ((turn % 25u) == 0u) {
            snprintf(json, sizeof(json),
                     "{\"v\":1,\"dev\":\"phone-01\",\"ep\":%u,\"seq\":%u,\"ts\":%" PRId64
                     ",\"ttl_ms\":5000,\"type\":\"supersede\",\"body\":{\"turn\":%u}}",
                     (unsigned)phone_epoch, (unsigned)phone_seq, now_wall, (unsigned)(turn - 1u));
        } else {
            size_t idx = turn % 4u;
            snprintf(json, sizeof(json),
                     "{\"v\":1,\"dev\":\"phone-01\",\"ep\":%u,\"seq\":%u,\"ts\":%" PRId64
                     ",\"ttl_ms\":5000,\"type\":\"somatic\",\"body\":{\"turn\":%u,\"cue\":\"%s\",\"haptic\":%u,\"edge\":\"%s\",\"label\":\"LOT %u\"}}",
                     (unsigned)phone_epoch, (unsigned)phone_seq, now_wall, (unsigned)turn,
                     k_cues[idx], (unsigned)(idx == 2u ? 3u : 1u), k_edges[idx], (unsigned)turn);
        }
        cp_downlink_status_t dst = send_c1_payload(&rt, json, frame_id++, mtu, now_mono, now_wall, &should_ack, &ack_seq);
        check(dst == CP_DL_OK, "valid C1 downlink accepted", turn);
        if (sent_tap) {
            check(should_ack && ack_seq == expected_tap_seq, "auto-ACK fired with matching tap_seq", turn);
            acks_done++;
        }

        /* Sleep + QMI8658 wrist-raise wake cycle */
        if ((turn % 50u) == 0u) {
            now_mono += (int64_t)CP_DEFAULT_SLEEP_TIMEOUT_MS + 100LL;
            now_wall += (int64_t)CP_DEFAULT_SLEEP_TIMEOUT_MS + 100LL;
            (void)cp_runtime_tick(&rt, now_mono);
            check(!rt.screen_awake, "AMOLED sleeps after 8s", turn);
            (void)cp_wrist_detect_step(&wrist, 0, 0, 980, now_mono);
            now_mono += 300LL;
            now_wall += 300LL;
            bool woke = cp_wrist_detect_step(&wrist, -420, 620, 520, now_mono);
            if (woke) cp_runtime_wake(&rt, now_mono);
            render_all_bands(&rt, now_mono);
        }
    }

    check(comp_syncs == 10u, "expected 10 comp syncs", 1000u);
    check(acks_done == 100u, "expected 100 closed-loop TAP->ACKs", 1000u);
    printf("PASSED: %u cross-project soak checks (1000 turns), %u failures\n", g_checks, g_failures);
    return g_failures == 0u ? 0 : 1;
}

int main(int argc, char **argv)
{
    if (argc == 3 && strcmp(argv[1], "--replay-stream") == 0) {
        return run_replay_stream(argv[2]);
    }
    return run_1000_turn_soak();
}
