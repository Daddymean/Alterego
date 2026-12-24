/*
 * Host unit tests for portable watch runtime, SHA-256, /comp export offline
 * triage cache, 0xC2 streaming chunk sync, closed-loop ACK/sleep/haptic/timer/
 * pairing coordinator, and QMI8658 wrist-raise detector.
 *
 * SPDX-License-Identifier: Apache-2.0
 */
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include "companion_runtime.h"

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

static int hex_nibble(char ch)
{
    if (ch >= '0' && ch <= '9') return ch - '0';
    if (ch >= 'a' && ch <= 'f') return ch - 'a' + 10;
    if (ch >= 'A' && ch <= 'F') return ch - 'A' + 10;
    return -1;
}

static size_t decode_hex(const char *hex, uint8_t *out, size_t cap)
{
    size_t len = strlen(hex);
    if ((len % 2u) != 0u || (len / 2u) > cap) return 0u;
    for (size_t i = 0; i < len / 2u; i++) {
        int hi = hex_nibble(hex[i * 2u]);
        int lo = hex_nibble(hex[i * 2u + 1u]);
        if (hi < 0 || lo < 0) return 0u;
        out[i] = (uint8_t)((hi << 4) | lo);
    }
    return len / 2u;
}

static void build_comp_json(const char *items_json, uint32_t count, char *out, size_t cap)
{
    char sha[65];
    cp_sha256_hex((const uint8_t *)items_json, strlen(items_json), sha);
    snprintf(out, cap, "{\"schema\":1,\"count\":%u,\"sha256\":\"%s\",\"items\":%s}",
             (unsigned int)count, sha, items_json);
}

static void test_sha256_vectors(void)
{
    char hex[65];
    cp_sha256_hex((const uint8_t *)"", 0u, hex);
    CHECK(strcmp(hex, "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855") == 0);

    cp_sha256_hex((const uint8_t *)"abc", 3u, hex);
    CHECK(strcmp(hex, "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad") == 0);
}

static void test_comp_cache_and_sync(void)
{
    const char *items =
        "[{\"id\":1,\"title\":\"14K Gold Ring Lot 42\",\"net\":\"545.50\",\"buy_max\":\"381.85\"},"
        "{\"id\":2,\"title\":\"Sterling Silver Chain\",\"net\":\"120.00\",\"buy_max\":\"84.00\"}]";
    char json[1024];
    build_comp_json(items, 2u, json, sizeof(json));

    cp_comp_cache_t cache;
    cp_comp_cache_init(&cache);
    CHECK(cp_comp_cache_load_json(&cache, (const uint8_t *)json, strlen(json)) == CP_COMP_OK);
    CHECK(cache.count == 2u);

    /* Tampered SHA-256 MUST fail closed without overwriting existing cache. */
    char bad_json[1024];
    strcpy(bad_json, json);
    char *p = strstr(bad_json, "545.50");
    CHECK(p != NULL);
    if (p != NULL) p[0] = '6';
    CHECK(cp_comp_cache_load_json(&cache, (const uint8_t *)bad_json, strlen(bad_json)) == CP_COMP_ERR_SHA256);
    CHECK(cache.count == 2u);
    CHECK(cache.items[0].net_cents == 54550);

    /* Schema mismatch rejected */
    char bad_schema[1024];
    snprintf(bad_schema, sizeof(bad_schema), "{\"schema\":2,\"count\":0,\"sha256\":\"%s\",\"items\":[]}",
             "4f53cda18c2baa0c0354bb5f9a3ecbe5ed12ab4d8e11ba873c2f11161202b945");
    CHECK(cp_comp_cache_load_json(&cache, (const uint8_t *)bad_schema, strlen(bad_schema)) == CP_COMP_ERR_SCHEMA);

    /* Oversize rejected */
    uint8_t big[CP_MAX_COMP_SNAPSHOT_BYTES + 1u];
    memset(big, ' ', sizeof(big));
    CHECK(cp_comp_cache_load_json(&cache, big, sizeof(big)) == CP_COMP_ERR_OVERSIZE);

    /* Offline lookups */
    cp_comp_verdict_t v;
    CHECK(cp_comp_cache_lookup(&cache, "gold ring", -1, &v) == true);
    CHECK(v.cue == CP_SOMATIC_NEGOTIATE && strcmp(v.label, "BUY <= $381.85") == 0);

    CHECK(cp_comp_cache_lookup(&cache, "gold ring", 35000, &v) == true);
    CHECK(v.cue == CP_SOMATIC_BUY && v.haptic == 2u && strcmp(v.edge, "#43A96E") == 0);

    CHECK(cp_comp_cache_lookup(&cache, "gold ring", 45000, &v) == true);
    CHECK(v.cue == CP_SOMATIC_NEGOTIATE && v.haptic == 1u && strcmp(v.edge, "#D6A11E") == 0);

    CHECK(cp_comp_cache_lookup(&cache, "gold ring", 60000, &v) == true);
    CHECK(v.cue == CP_SOMATIC_PASS && v.haptic == 3u && strcmp(v.edge, "#D64545") == 0);

    CHECK(cp_comp_cache_lookup(&cache, "vintage toaster", 1000, &v) == false);

    /* 0xC2 streaming sync at minimum MTU 23 (multi-chunk) and unencrypted rejection */
    cp_comp_cache_t synced;
    cp_comp_sync_t sync;
    cp_comp_cache_init(&synced);
    cp_comp_sync_reset(&sync);
    size_t json_len = strlen(json);
    size_t chunks = cp_comp_sync_chunk_count(json_len, 23u);
    CHECK(chunks > 10u);

    uint8_t pkt[CP_MAX_PACKET_BYTES];
    size_t pkt_len = 0u;
    CHECK(cp_comp_sync_chunk_at((const uint8_t *)json, json_len, 7u, 23u, 0u, pkt, sizeof(pkt), &pkt_len) == CP_COMP_OK);
    CHECK(cp_comp_sync_on_chunk(&sync, &synced, pkt, pkt_len, false, 1000) == CP_COMP_ERR_SECURITY);

    cp_comp_status_t last = CP_COMP_INCOMPLETE;
    for (size_t i = 0; i < chunks; i++) {
        CHECK(cp_comp_sync_chunk_at((const uint8_t *)json, json_len, 7u, 23u, i, pkt, sizeof(pkt), &pkt_len) == CP_COMP_OK);
        last = cp_comp_sync_on_chunk(&sync, &synced, pkt, pkt_len, true, 1000 + (int64_t)i * 10);
    }
    CHECK(last == CP_COMP_OK);
    CHECK(synced.count == 2u);
    CHECK(strcmp(synced.sha256_hex, cache.sha256_hex) == 0);

    /* Out-of-order chunk drops cleanly */
    CHECK(cp_comp_sync_chunk_at((const uint8_t *)json, json_len, 8u, 23u, 0u, pkt, sizeof(pkt), &pkt_len) == CP_COMP_OK);
    CHECK(cp_comp_sync_on_chunk(&sync, &synced, pkt, pkt_len, true, 2000) == CP_COMP_INCOMPLETE);
    CHECK(cp_comp_sync_chunk_at((const uint8_t *)json, json_len, 8u, 23u, 2u, pkt, sizeof(pkt), &pkt_len) == CP_COMP_OK);
    CHECK(cp_comp_sync_on_chunk(&sync, &synced, pkt, pkt_len, true, 2010) == CP_COMP_ERR_FRAME);

    /* Timeout drops partial stream */
    CHECK(cp_comp_sync_chunk_at((const uint8_t *)json, json_len, 9u, 23u, 0u, pkt, sizeof(pkt), &pkt_len) == CP_COMP_OK);
    CHECK(cp_comp_sync_on_chunk(&sync, &synced, pkt, pkt_len, true, 3000) == CP_COMP_INCOMPLETE);
    CHECK(cp_comp_sync_chunk_at((const uint8_t *)json, json_len, 9u, 23u, 1u, pkt, sizeof(pkt), &pkt_len) == CP_COMP_OK);
    CHECK(cp_comp_sync_on_chunk(&sync, &synced, pkt, pkt_len, true, 3000 + CP_COMP_SYNC_TIMEOUT_MS + 1) == CP_COMP_ERR_TIMEOUT);

    /* Multi-chunk MTU 247 sync (268 B > 240 B/chunk -> 2 chunks) */
    size_t chunks247 = cp_comp_sync_chunk_count(json_len, 247u);
    CHECK(chunks247 == 2u);
    cp_comp_cache_init(&synced);
    cp_comp_sync_reset(&sync);
    cp_comp_status_t last247 = CP_COMP_INCOMPLETE;
    for (size_t i = 0; i < chunks247; i++) {
        CHECK(cp_comp_sync_chunk_at((const uint8_t *)json, json_len, 10u, 247u, i, pkt, sizeof(pkt), &pkt_len) == CP_COMP_OK);
        last247 = cp_comp_sync_on_chunk(&sync, &synced, pkt, pkt_len, true, 9000 + (int64_t)i * 5);
    }
    CHECK(last247 == CP_COMP_OK);
    CHECK(synced.count == 2u);
}

static void send_dl_rt(cp_watch_runtime_t *rt, const char *json, uint8_t fid,
                       int64_t mono, int64_t wall,
                       cp_downlink_msg_t *msg, bool *should_ack, uint32_t *ack_seq)
{
    cp_chunker_t c;
    CHECK(cp_chunker_init(&c, (const uint8_t *)json, strlen(json), fid, 247u) == CP_OK);
    uint8_t pkt[CP_MAX_PACKET_BYTES];
    size_t pkt_len = 0u;
    cp_downlink_status_t st = CP_DL_INCOMPLETE;
    while (cp_chunker_next(&c, pkt, sizeof(pkt), &pkt_len) == CP_OK) {
        st = cp_runtime_on_downlink(rt, pkt, pkt_len, true, mono, wall, msg, should_ack, ack_seq);
    }
    CHECK(st == CP_DL_OK);
}

static void test_runtime_lifecycle_and_sensors(void)
{
    cp_watch_runtime_t rt;
    cp_runtime_init(&rt, "phone-01", 8000u, 0);
    CHECK(rt.screen_awake == true);

    /* TAP -> somatic cue automatically emits ACK(tap_seq) and schedules 2 haptic pulses */
    cp_runtime_note_tap_sent(&rt, 42u, 100);
    cp_downlink_msg_t msg;
    bool should_ack = false;
    uint32_t ack_seq = 0u;
    const char *som =
        "{\"v\":1,\"dev\":\"phone-01\",\"ep\":1,\"seq\":1,\"ts\":1766500000000,\"ttl_ms\":5000,\"type\":\"somatic\",\"body\":{\"turn\":1,\"cue\":\"buy\",\"haptic\":2,\"edge\":\"#43A96E\",\"label\":\"BUY <= $52\"}}";
    send_dl_rt(&rt, som, 1u, 150, 0, &msg, &should_ack, &ack_seq);
    CHECK(should_ack == true && ack_seq == 42u);
    CHECK(rt.has_active_tap == false);
    CHECK(cp_runtime_motor_active(&rt) == true);

    /* Non-blocking haptic pulse schedule: ON(65ms) -> OFF(55ms) -> ON(65ms) -> DONE */
    (void)cp_runtime_tick(&rt, 150 + CP_HAPTIC_ON_MS);
    CHECK(cp_runtime_motor_active(&rt) == false);
    (void)cp_runtime_tick(&rt, 150 + CP_HAPTIC_ON_MS + CP_HAPTIC_OFF_MS);
    CHECK(cp_runtime_motor_active(&rt) == true);
    (void)cp_runtime_tick(&rt, 150 + CP_HAPTIC_ON_MS + CP_HAPTIC_OFF_MS + CP_HAPTIC_ON_MS);
    CHECK(cp_runtime_motor_active(&rt) == false);

    /* 8-second AMOLED sleep */
    (void)cp_runtime_tick(&rt, 150 + 8000);
    CHECK(rt.screen_awake == false);

    /* CANCEL clears active TAP without ACKing */
    cp_runtime_note_tap_sent(&rt, 43u, 9000);
    cp_runtime_note_cancel_sent(&rt, 9050);
    CHECK(rt.has_active_tap == false);
    const char *rep =
        "{\"v\":1,\"dev\":\"phone-01\",\"ep\":1,\"seq\":2,\"ts\":1766500000000,\"ttl_ms\":5000,\"type\":\"reply\",\"body\":{\"turn\":2,\"text\":\"Done\",\"final\":true}}";
    send_dl_rt(&rt, rep, 2u, 9100, 1766500000000LL, &msg, &should_ack, &ack_seq);
    CHECK(should_ack == false);

    /* Pairing prompt keeps AMOLED awake past sleep timeout */
    cp_runtime_start_pairing(&rt, 1u, 123456u, 10000);
    CHECK(rt.screen_awake == true && rt.pairing_active == true && rt.pairing_passkey == 123456u);
    (void)cp_runtime_tick(&rt, 30000);
    CHECK(rt.screen_awake == true);
    cp_runtime_clear_pairing(&rt, 30000);
    (void)cp_runtime_tick(&rt, 38000);
    CHECK(rt.screen_awake == false);

    /* Local Tier-0 timer wakes watch and fires 3 pulses on expiration */
    cp_reflex_result_t r;
    CHECK(cp_reflex_classify("timer.10", &r) == CP_REFLEX_LOCAL_ONLY);
    CHECK(cp_runtime_apply_local_reflex(&rt, &r, 40000) == true);
    CHECK(rt.timer_running == true && rt.screen_awake == true);
    (void)cp_runtime_tick(&rt, 50000);
    CHECK(rt.timer_running == false && rt.timer_expired_alert == true && cp_runtime_motor_active(&rt) == true);
    CHECK(rt.haptic_remaining == 3u);

    /* QMI8658C wrist-raise detector: arm lowered, fire once on raise, enforce cooldown */
    cp_wrist_detector_t det;
    cp_wrist_detect_init(&det);
    CHECK(cp_wrist_detect_step(&det, 0, 0, 980, 1000) == false);     /* not armed yet */
    CHECK(cp_wrist_detect_step(&det, 600, 300, 100, 1100) == false); /* lowered -> armed */
    CHECK(cp_wrist_detect_step(&det, 80, -100, 940, 1300) == true);  /* raised -> wake! */
    CHECK(cp_wrist_detect_step(&det, 80, -100, 940, 1400) == false); /* already disarmed */
    CHECK(cp_wrist_detect_step(&det, 700, 200, 50, 1500) == false);  /* lowered again */
    CHECK(cp_wrist_detect_step(&det, 50, -50, 960, 1800) == false);  /* cooldown active */
    CHECK(cp_wrist_detect_step(&det, 50, -50, 960, 3000) == true);   /* cooldown elapsed */
}

static int verify_comp_file(const char *path)
{
    FILE *f = fopen(path, "r");
    if (f == NULL) {
        printf("FAIL cannot open %s\n", path);
        return 1;
    }
    cp_watch_runtime_t rt;
    cp_runtime_init(&rt, "phone-01", 8000u, 1000);

    char line[2048];
    uint8_t pkt[CP_MAX_PACKET_BYTES];
    int64_t mono = 1000;
    cp_comp_status_t last = CP_COMP_INCOMPLETE;
    while (fgets(line, (int)sizeof(line), f) != NULL) {
        size_t n = strlen(line);
        while (n > 0u && (line[n - 1u] == '\n' || line[n - 1u] == '\r')) line[--n] = '\0';
        if (n == 0u) continue;
        size_t pkt_len = decode_hex(line, pkt, sizeof(pkt));
        if (pkt_len == 0u) {
            fclose(f);
            printf("FAIL invalid hex line\n");
            return 1;
        }
        last = cp_runtime_on_comp_chunk(&rt, pkt, pkt_len, true, mono);
        mono += 5;
    }
    fclose(f);
    if (last != CP_COMP_OK) {
        printf("FAIL comp sync status=%d\n", (int)last);
        return 1;
    }
    cp_comp_verdict_t v;
    if (!cp_comp_cache_lookup(&rt.comp_cache, "Gold Ring", 30000, &v) || v.cue != CP_SOMATIC_BUY) {
        printf("FAIL Gold Ring BUY lookup failed\n");
        return 1;
    }
    if (!cp_comp_cache_lookup(&rt.comp_cache, "Gold Ring", 45000, &v) || v.cue != CP_SOMATIC_NEGOTIATE) {
        printf("FAIL Gold Ring NEGOTIATE lookup failed\n");
        return 1;
    }
    if (!cp_comp_cache_lookup(&rt.comp_cache, "Gold Ring", 70000, &v) || v.cue != CP_SOMATIC_PASS) {
        printf("FAIL Gold Ring PASS lookup failed\n");
        return 1;
    }
    printf("COMP_VERIFIED %u %s\n", (unsigned int)rt.comp_cache.count, rt.comp_cache.sha256_hex);
    return 0;
}

int main(int argc, char **argv)
{
    if (argc >= 3 && strcmp(argv[1], "--verify-comp") == 0) {
        return verify_comp_file(argv[2]);
    }
    test_sha256_vectors();
    test_comp_cache_and_sync();
    test_runtime_lifecycle_and_sensors();
    printf("%s: %d checks, %d failures\n", g_failures == 0 ? "PASSED" : "FAILED", g_checks, g_failures);
    return g_failures == 0 ? 0 : 1;
}
