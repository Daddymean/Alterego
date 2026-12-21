/*
 * Host unit tests for the portable Companion Protocol v1 watch core.
 * Build/run: firmware/watch-esp32s3/host_test/run_host_tests.sh
 *
 * SPDX-License-Identifier: Apache-2.0
 */
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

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

static void to_hex(const uint8_t *b, size_t n, char *out)
{
    static const char digits[] = "0123456789abcdef";
    for (size_t i = 0; i < n; i++) {
        out[2 * i] = digits[b[i] >> 4];
        out[2 * i + 1] = digits[b[i] & 0xF];
    }
    out[2 * n] = '\0';
}

static cp_envelope_t tap_env(void)
{
    cp_envelope_t e;
    memset(&e, 0, sizeof(e));
    e.device_id = "watch-01";
    e.epoch = 1;
    e.seq = 1;
    e.timestamp_ms = 1766000000000LL;
    e.ttl_ms = 5000;
    e.type = CP_ACTION_TAP;
    e.tap_target = "reply";
    return e;
}

static void test_json(void)
{
    uint8_t out[600];
    size_t len = 0;
    cp_envelope_t e = tap_env();

    CHECK(cp_encode_envelope(&e, out, sizeof(out), &len) == CP_OK);
    CHECK(strcmp((char *)out, "{\"v\":1,\"dev\":\"watch-01\",\"ep\":1,\"seq\":1,\"ts\":1766000000000,\"ttl_ms\":5000,\"type\":\"tap\",\"body\":{\"target\":\"reply\"}}") == 0);
    CHECK(len == strlen((char *)out));

    e.tap_target = NULL;
    CHECK(cp_encode_envelope(&e, out, sizeof(out), &len) == CP_OK);
    CHECK(strcmp((char *)out, "{\"v\":1,\"dev\":\"watch-01\",\"ep\":1,\"seq\":1,\"ts\":1766000000000,\"ttl_ms\":5000,\"type\":\"tap\"}") == 0);

    e.type = CP_ACTION_CANCEL;
    CHECK(cp_encode_envelope(&e, out, sizeof(out), &len) == CP_OK);
    CHECK(strcmp((char *)out, "{\"v\":1,\"dev\":\"watch-01\",\"ep\":1,\"seq\":1,\"ts\":1766000000000,\"ttl_ms\":5000,\"type\":\"cancel\"}") == 0);
    e.cancel_has_turn = true;
    e.cancel_turn = 7;
    CHECK(cp_encode_envelope(&e, out, sizeof(out), &len) == CP_OK);
    CHECK(strcmp((char *)out, "{\"v\":1,\"dev\":\"watch-01\",\"ep\":1,\"seq\":1,\"ts\":1766000000000,\"ttl_ms\":5000,\"type\":\"cancel\",\"body\":{\"turn\":7}}") == 0);

    e.type = CP_ACTION_ACK;
    e.seq = 2;
    e.ack_acked_seq = 1;
    CHECK(cp_encode_envelope(&e, out, sizeof(out), &len) == CP_OK);
    CHECK(strcmp((char *)out, "{\"v\":1,\"dev\":\"watch-01\",\"ep\":1,\"seq\":2,\"ts\":1766000000000,\"ttl_ms\":5000,\"type\":\"ack\",\"body\":{\"acked_seq\":1}}") == 0);

    /* Bounds */
    e = tap_env();
    e.epoch = CP_UINT32_MAX;
    e.seq = CP_UINT32_MAX;
    e.ttl_ms = 65535;
    e.timestamp_ms = 0;
    CHECK(cp_encode_envelope(&e, out, sizeof(out), &len) == CP_OK);
    CHECK(strcmp((char *)out, "{\"v\":1,\"dev\":\"watch-01\",\"ep\":4294967295,\"seq\":4294967295,\"ts\":0,\"ttl_ms\":65535,\"type\":\"tap\",\"body\":{\"target\":\"reply\"}}") == 0);

    /* Rejections */
    e = tap_env(); e.device_id = "";
    CHECK(cp_encode_envelope(&e, out, sizeof(out), &len) == CP_ERR_INVALID_DEVICE_ID);
    e = tap_env(); e.device_id = "bad id";
    CHECK(cp_encode_envelope(&e, out, sizeof(out), &len) == CP_ERR_INVALID_DEVICE_ID);
    e = tap_env(); e.device_id = "watch.01";
    CHECK(cp_encode_envelope(&e, out, sizeof(out), &len) == CP_ERR_INVALID_DEVICE_ID);
    e = tap_env(); e.device_id = "w\xC3\xA9";
    CHECK(cp_encode_envelope(&e, out, sizeof(out), &len) == CP_ERR_INVALID_DEVICE_ID);
    e = tap_env(); e.device_id = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"; /* 65 */
    CHECK(cp_encode_envelope(&e, out, sizeof(out), &len) == CP_ERR_INVALID_DEVICE_ID);
    e = tap_env(); e.tap_target = "";
    CHECK(cp_encode_envelope(&e, out, sizeof(out), &len) == CP_ERR_INVALID_TARGET);
    e = tap_env(); e.tap_target = "a b";
    CHECK(cp_encode_envelope(&e, out, sizeof(out), &len) == CP_ERR_INVALID_TARGET);
    e = tap_env(); e.tap_target = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"; /* 33 */
    CHECK(cp_encode_envelope(&e, out, sizeof(out), &len) == CP_ERR_INVALID_TARGET);
    e = tap_env(); e.tap_target = "reply.v2_ok-1";
    CHECK(cp_encode_envelope(&e, out, sizeof(out), &len) == CP_OK);
    e = tap_env(); e.ttl_ms = 0;
    CHECK(cp_encode_envelope(&e, out, sizeof(out), &len) == CP_ERR_INVALID_TTL);
    e = tap_env(); e.ttl_ms = 65536;
    CHECK(cp_encode_envelope(&e, out, sizeof(out), &len) == CP_ERR_INVALID_TTL);
    e = tap_env(); e.timestamp_ms = -1;
    CHECK(cp_encode_envelope(&e, out, sizeof(out), &len) == CP_ERR_INVALID_TIMESTAMP);
    e = tap_env(); e.type = CP_ACTION_ACK; e.ack_acked_seq = 4294967296LL;
    CHECK(cp_encode_envelope(&e, out, sizeof(out), &len) == CP_ERR_INVALID_NUMBER);
    e = tap_env(); e.type = CP_ACTION_CANCEL; e.cancel_has_turn = true; e.cancel_turn = -1;
    CHECK(cp_encode_envelope(&e, out, sizeof(out), &len) == CP_ERR_INVALID_NUMBER);
    e = tap_env();
    CHECK(cp_encode_envelope(&e, out, 10, &len) == CP_ERR_BUFFER_TOO_SMALL);
    CHECK(cp_encode_envelope(NULL, out, sizeof(out), &len) == CP_ERR_NULL);
}

static void test_chunking(void)
{
    uint8_t payload[CP_MAX_ENVELOPE_BYTES];
    for (size_t i = 0; i < sizeof(payload); i++) {
        payload[i] = (uint8_t)(i * 7 + 3);
    }
    CHECK(cp_chunk_data_capacity(23) == 16);
    CHECK(cp_chunk_data_capacity(247) == 240);
    CHECK(cp_chunk_data_capacity(517) == 510);
    CHECK(cp_chunk_data_capacity(10) == 16);   /* clamped up to 23 */
    CHECK(cp_chunk_data_capacity(1000) == 510); /* clamped down to 517 */

    CHECK(cp_chunk_count(512, 23) == 32);
    CHECK(cp_chunk_count(513, 23) == 0);
    CHECK(cp_chunk_count(0, 23) == 0);
    CHECK(cp_chunk_count(240, 247) == 1);
    CHECK(cp_chunk_count(241, 247) == 2);

    const uint16_t mtus[] = {23, 247, 185, 517};
    const size_t lens[] = {1, 16, 17, 100, 240, 241, 511, 512};
    for (size_t m = 0; m < sizeof(mtus) / sizeof(mtus[0]); m++) {
        for (size_t l = 0; l < sizeof(lens) / sizeof(lens[0]); l++) {
            cp_chunker_t c;
            CHECK(cp_chunker_init(&c, payload, lens[l], 0xAB, mtus[m]) == CP_OK);
            uint8_t rebuilt[CP_MAX_ENVELOPE_BYTES];
            size_t rebuilt_len = 0;
            uint8_t pkt[CP_MAX_PACKET_BYTES];
            size_t pkt_len = 0;
            int count = 0;
            while (cp_chunker_next(&c, pkt, sizeof(pkt), &pkt_len) == CP_OK) {
                CHECK(pkt[0] == 0xC1);
                CHECK(pkt[1] == 0xAB);
                CHECK(pkt[2] == count);
                CHECK(pkt[3] == c.total_chunks);
                CHECK(pkt_len > 4);
                CHECK(pkt_len <= (size_t)(mtus[m] - 3));
                memcpy(rebuilt + rebuilt_len, pkt + 4, pkt_len - 4);
                rebuilt_len += pkt_len - 4;
                count++;
            }
            CHECK(count == c.total_chunks);
            CHECK(count <= 32);
            CHECK(rebuilt_len == lens[l]);
            CHECK(memcmp(rebuilt, payload, lens[l]) == 0);
            /* Done: further calls report empty. */
            CHECK(cp_chunker_next(&c, pkt, sizeof(pkt), &pkt_len) == CP_ERR_EMPTY_PAYLOAD);
        }
    }

    cp_chunker_t c;
    CHECK(cp_chunker_init(&c, payload, 0, 0, 23) == CP_ERR_EMPTY_PAYLOAD);
    CHECK(cp_chunker_init(&c, payload, 513, 0, 23) == CP_ERR_OVERSIZE_PAYLOAD);
    CHECK(cp_chunker_init(&c, payload, 10, 1, 23) == CP_OK);
    uint8_t small[5];
    size_t n = 0;
    CHECK(cp_chunker_next(&c, small, sizeof(small), &n) == CP_ERR_BUFFER_TOO_SMALL);

    /* 512-byte boundary packet at MTU 23: last chunk index 31 of 32. */
    CHECK(cp_chunker_init(&c, payload, 512, 255, 23) == CP_OK);
    uint8_t pkt[CP_MAX_PACKET_BYTES];
    size_t pkt_len = 0;
    int k = 0;
    size_t last_len = 0;
    uint8_t last_idx = 0, last_total = 0, last_fid = 0;
    while (cp_chunker_next(&c, pkt, sizeof(pkt), &pkt_len) == CP_OK) {
        k++;
        last_len = pkt_len;
        last_idx = pkt[2];
        last_total = pkt[3];
        last_fid = pkt[1];
    }
    pkt_len = last_len;
    pkt[1] = last_fid;
    pkt[2] = last_idx;
    pkt[3] = last_total;
    CHECK(k == 32);
    CHECK(pkt[2] == 31 && pkt[3] == 32 && pkt[1] == 255 && pkt_len == 20);
}

static void test_state(void)
{
    cp_watch_state_t s;
    uint32_t seq = 0;
    CHECK(cp_watch_state_boot(&s, "watch-01", 0) == CP_OK);
    CHECK(s.epoch == 1);
    CHECK(cp_watch_state_next_seq(&s, &seq) == CP_OK && seq == 1);
    CHECK(cp_watch_state_next_seq(&s, &seq) == CP_OK && seq == 2);

    /* Restart: persisted epoch incremented, seq restarts. */
    CHECK(cp_watch_state_boot(&s, "watch-01", s.epoch) == CP_OK);
    CHECK(s.epoch == 2);
    CHECK(cp_watch_state_next_seq(&s, &seq) == CP_OK && seq == 1);

    /* Monotonic across many restarts. */
    uint32_t prev = s.epoch;
    for (int i = 0; i < 100; i++) {
        CHECK(cp_watch_state_boot(&s, "watch-01", s.epoch) == CP_OK);
        CHECK(s.epoch == prev + 1);
        prev = s.epoch;
    }

    CHECK(cp_watch_state_new_epoch(&s) == CP_OK && s.epoch == prev + 1 && s.last_seq == 0);

    /* Exhaustion fails closed instead of wrapping. */
    CHECK(cp_watch_state_boot(&s, "watch-01", CP_UINT32_MAX) == CP_ERR_EPOCH_EXHAUSTED);
    CHECK(cp_watch_state_boot(&s, "watch-01", CP_UINT32_MAX - 1) == CP_OK && s.epoch == CP_UINT32_MAX);
    CHECK(cp_watch_state_new_epoch(&s) == CP_ERR_EPOCH_EXHAUSTED);
    s.last_seq = CP_UINT32_MAX - 1;
    CHECK(cp_watch_state_next_seq(&s, &seq) == CP_OK && seq == CP_UINT32_MAX);
    CHECK(cp_watch_state_next_seq(&s, &seq) == CP_ERR_SEQ_EXHAUSTED);

    /* Frame ids wrap 0..255. */
    CHECK(cp_watch_state_boot(&s, "watch-01", 0) == CP_OK);
    for (int i = 0; i < 256; i++) {
        CHECK(cp_watch_state_next_frame_id(&s) == (uint8_t)i);
    }
    CHECK(cp_watch_state_next_frame_id(&s) == 0);

    CHECK(cp_watch_state_boot(&s, "bad id", 0) == CP_ERR_INVALID_DEVICE_ID);
}

static void test_uuids(void)
{
    /* Little-endian: last printed group first... verify against canonical strings. */
    char hex[33];
    const uint8_t *uuids[3] = {CP_SERVICE_UUID128_LE, CP_EVENT_CHAR_UUID128_LE, CP_PHONE_CHAR_UUID128_LE};
    const char *expect[3] = {"01104c5a2d8b319e8a4c2d4f01006a7b", "01104c5a2d8b319e8a4c2d4f02006a7b",
                             "01104c5a2d8b319e8a4c2d4f03006a7b"};
    for (int i = 0; i < 3; i++) {
        to_hex(uuids[i], 16, hex);
        CHECK(strcmp(hex, expect[i]) == 0);
    }
}

/*
 * Cross-check vector dump. Lines:
 *   E|<case>|<json-hex>                          encoded envelope
 *   E|<case>|ERR:<status>                        rejected envelope
 *   F|<case>|<mtu>|<frameId>|<pkt-hex>,<pkt-hex>  framed packets
 * The Kotlin side (KotlinCrossCheck.kt) regenerates the same cases with
 * CompanionWireCodec / CompanionFrameCodec and compares byte-for-byte, and feeds
 * the C packets through CompanionFrameAssembler.
 */
static void dump_env(const char *name, cp_envelope_t *e)
{
    uint8_t out[600];
    size_t len = 0;
    cp_status_t st = cp_encode_envelope(e, out, sizeof(out), &len);
    if (st != CP_OK) {
        printf("E|%s|ERR:%d\n", name, (int)st);
        return;
    }
    char hex[1300];
    to_hex(out, len, hex);
    printf("E|%s|%s\n", name, hex);

    const uint16_t mtus[] = {23, 247, 100, 517};
    for (size_t m = 0; m < 4; m++) {
        cp_chunker_t c;
        uint8_t frame_id = (uint8_t)((unsigned char)name[0] * 7u + (unsigned)m);
        if (cp_chunker_init(&c, out, len, frame_id, mtus[m]) != CP_OK) {
            printf("F|%s|%u|%u|ERR\n", name, mtus[m], frame_id);
            continue;
        }
        printf("F|%s|%u|%u|", name, mtus[m], frame_id);
        uint8_t pkt[CP_MAX_PACKET_BYTES];
        size_t pkt_len = 0;
        int idx = 0;
        while (cp_chunker_next(&c, pkt, sizeof(pkt), &pkt_len) == CP_OK) {
            to_hex(pkt, pkt_len, hex);
            printf("%s%s", idx++ ? "," : "", hex);
        }
        printf("\n");
    }
}

static void dump_raw(const char *name, size_t len, uint8_t frame_id)
{
    uint8_t payload[600];
    for (size_t i = 0; i < len && i < sizeof(payload); i++) {
        payload[i] = (uint8_t)(i * 31 + 17);
    }
    const uint16_t mtus[] = {23, 24, 26, 247, 517, 600};
    char hex[1300];
    for (size_t m = 0; m < 6; m++) {
        cp_chunker_t c;
        cp_status_t st = cp_chunker_init(&c, payload, len, frame_id, mtus[m]);
        if (st != CP_OK) {
            printf("F|%s|%u|%u|ERR:%d\n", name, mtus[m], frame_id, (int)st);
            continue;
        }
        printf("F|%s|%u|%u|", name, mtus[m], frame_id);
        uint8_t pkt[CP_MAX_PACKET_BYTES];
        size_t pkt_len = 0;
        int idx = 0;
        while (cp_chunker_next(&c, pkt, sizeof(pkt), &pkt_len) == CP_OK) {
            to_hex(pkt, pkt_len, hex);
            printf("%s%s", idx++ ? "," : "", hex);
        }
        printf("\n");
    }
}

static void dump_vectors(void)
{
    char dev64[65];
    memset(dev64, 'Z', 64);
    dev64[64] = '\0';
    char tgt32[33];
    memset(tgt32, 't', 32);
    tgt32[32] = '\0';

    cp_envelope_t e = tap_env();
    dump_env("tap_target", &e);
    e.tap_target = NULL;
    dump_env("tap_nobody", &e);
    e = tap_env(); e.type = CP_ACTION_CANCEL;
    dump_env("cancel_nobody", &e);
    e.cancel_has_turn = true; e.cancel_turn = 0;
    dump_env("cancel_turn0", &e);
    e.cancel_turn = 4294967295LL;
    dump_env("cancel_turnmax", &e);
    e = tap_env(); e.type = CP_ACTION_ACK; e.seq = 2; e.ack_acked_seq = 1;
    dump_env("ack", &e);
    e.ack_acked_seq = 4294967295LL;
    dump_env("ack_max", &e);
    e = tap_env(); e.device_id = dev64; e.tap_target = tgt32; e.epoch = 4294967295u;
    e.seq = 4294967295u; e.timestamp_ms = 9223372036854775807LL; e.ttl_ms = 65535;
    dump_env("max_fields", &e);
    e = tap_env(); e.device_id = "A_b-9"; e.tap_target = "reply.v2_ok-1"; e.timestamp_ms = 0; e.ttl_ms = 1;
    dump_env("charset", &e);

    /* Rejected inputs */
    e = tap_env(); e.device_id = "";
    dump_env("bad_dev_empty", &e);
    e = tap_env(); e.tap_target = "a b";
    dump_env("bad_target", &e);
    e = tap_env(); e.ttl_ms = 0;
    dump_env("bad_ttl", &e);

    /* Raw payload boundaries. */
    const size_t lens[] = {1, 15, 16, 17, 32, 239, 240, 241, 480, 496, 511, 512, 513, 0};
    char name[32];
    for (size_t i = 0; i < sizeof(lens) / sizeof(lens[0]); i++) {
        snprintf(name, sizeof(name), "raw%u", (unsigned)lens[i]);
        dump_raw(name, lens[i], (uint8_t)(200 + i));
    }
}


/* ---- Bond protection policy ---- */

/* Minimal model of NimBLE's bond store with MAX_BONDS = 1, driven by the policy.
 * Mirrors ble_store_config_write_*_sec (same peer replaces in place, otherwise
 * ESTORE_CAP -> OVERFLOW event) and ble_sm_chk_store_overflow (FULL event). */
typedef struct {
    bool has_bond;
    int owner; /* which peer owns the stored bond */
    int bonds_deleted;
} model_store_t;

static bool model_pairing_start(model_store_t *m)
{
    /* FULL check before pairing: count >= 1 means no capacity. */
    if (m->has_bond) {
        cp_store_decision_t d = cp_bond_store_decision(true, CP_STORE_EVENT_FULL, CP_STORE_OBJ_SEC);
        if (d != CP_STORE_ALLOW) {
            return false; /* pairing refused, nothing deleted */
        }
        /* Allowed while bonded would mean evicting later. */
    }
    return cp_bond_pairing_allowed(m->has_bond);
}

static bool model_pair(model_store_t *m, int peer, bool same_peer_repeat)
{
    if (same_peer_repeat && m->has_bond && m->owner == peer) {
        /* REPEAT_PAIRING: ignored, bond kept. */
        return cp_bond_allow_repeat_pairing();
    }
    if (!model_pairing_start(m)) {
        return false;
    }
    /* Write keys: if full and different peer -> OVERFLOW. */
    if (m->has_bond && m->owner != peer) {
        cp_store_decision_t d = cp_bond_store_decision(true, CP_STORE_EVENT_OVERFLOW, CP_STORE_OBJ_SEC);
        if (d != CP_STORE_ALLOW) {
            return false;
        }
        m->bonds_deleted++;
    }
    bool was = m->has_bond;
    m->has_bond = true;
    m->owner = peer;
    (void)was;
    return true;
}

static void model_explicit_clear(model_store_t *m)
{
    m->has_bond = false;
    m->owner = -1;
}

static void test_bond_policy(void)
{
    /* Pairing allowed only when no bond is stored. */
    CHECK(cp_bond_pairing_allowed(false));
    CHECK(!cp_bond_pairing_allowed(true));

    /* Security records: refuse FULL/OVERFLOW while bonded, allow when empty. */
    CHECK(cp_bond_store_decision(true, CP_STORE_EVENT_FULL, CP_STORE_OBJ_SEC) == CP_STORE_REFUSE);
    CHECK(cp_bond_store_decision(true, CP_STORE_EVENT_OVERFLOW, CP_STORE_OBJ_SEC) == CP_STORE_REFUSE);
    CHECK(cp_bond_store_decision(false, CP_STORE_EVENT_FULL, CP_STORE_OBJ_SEC) == CP_STORE_ALLOW);
    CHECK(cp_bond_store_decision(false, CP_STORE_EVENT_OVERFLOW, CP_STORE_OBJ_SEC) == CP_STORE_ALLOW);

    /* Non-bond records never cause bond deletion. */
    CHECK(cp_bond_store_decision(true, CP_STORE_EVENT_OVERFLOW, CP_STORE_OBJ_OTHER) == CP_STORE_MAKE_ROOM);
    CHECK(cp_bond_store_decision(true, CP_STORE_EVENT_FULL, CP_STORE_OBJ_OTHER) == CP_STORE_ALLOW);

    /* Repeat pairing is always ignored (never deletes the bond). */
    CHECK(!cp_bond_allow_repeat_pairing());

    /* Pairing completion classification. */
    CHECK(cp_bond_pairing_complete(false, true, true) == CP_PAIR_RESULT_NEW_BOND);
    CHECK(cp_bond_pairing_complete(false, false, false) == CP_PAIR_RESULT_NONE);
    CHECK(cp_bond_pairing_complete(false, true, false) == CP_PAIR_RESULT_NONE);
    CHECK(cp_bond_pairing_complete(true, true, true) == CP_PAIR_RESULT_REJECT);
    CHECK(cp_bond_pairing_complete(true, false, true) == CP_PAIR_RESULT_NONE);

    /* Scenario: owner (peer 1) bonds; strangers (2..6) try to pair and fail; bond stays. */
    model_store_t m = {.has_bond = false, .owner = -1, .bonds_deleted = 0};
    CHECK(model_pair(&m, 1, false));
    CHECK(m.has_bond && m.owner == 1);
    for (int stranger = 2; stranger <= 6; stranger++) {
        CHECK(!model_pair(&m, stranger, false));
        CHECK(m.has_bond && m.owner == 1);
    }
    CHECK(m.bonds_deleted == 0);

    /* Spoofed repeat pairing from the bonded address: ignored, bond kept. */
    CHECK(!model_pair(&m, 1, true));
    CHECK(m.has_bond && m.owner == 1 && m.bonds_deleted == 0);

    /* Explicit clear re-opens pairing; a new peer can then bond. */
    model_explicit_clear(&m);
    CHECK(!m.has_bond);
    CHECK(model_pair(&m, 7, false));
    CHECK(m.has_bond && m.owner == 7);
    CHECK(!model_pair(&m, 8, false));
    CHECK(m.owner == 7 && m.bonds_deleted == 0);

    /* Epoch increments on new pairing / bond clear (section 2). */
    cp_watch_state_t s;
    uint32_t seq = 0;
    CHECK(cp_watch_state_boot(&s, "watch-01", 4) == CP_OK && s.epoch == 5);
    CHECK(cp_watch_state_next_seq(&s, &seq) == CP_OK && seq == 1);
    /* new bond stored -> new epoch, seq restarts */
    CHECK(cp_bond_pairing_complete(false, true, true) == CP_PAIR_RESULT_NEW_BOND);
    CHECK(cp_watch_state_new_epoch(&s) == CP_OK && s.epoch == 6 && s.last_seq == 0);
    CHECK(cp_watch_state_next_seq(&s, &seq) == CP_OK && seq == 1);
    /* explicit bond clear -> new epoch */
    CHECK(cp_watch_state_new_epoch(&s) == CP_OK && s.epoch == 7 && s.last_seq == 0);
    /* monotonic across boot after clear */
    CHECK(cp_watch_state_boot(&s, "watch-02", 7) == CP_OK && s.epoch == 8);
}

int main(int argc, char **argv)
{
    if (argc > 1 && strcmp(argv[1], "--dump") == 0) {
        dump_vectors();
        return 0;
    }
    test_json();
    test_chunking();
    test_state();
    test_uuids();
    test_bond_policy();
    printf("%s: %d checks, %d failures\n", g_failures ? "FAILED" : "PASSED", g_checks, g_failures);
    return g_failures ? 1 : 0;
}
