#define _POSIX_C_SOURCE 200809L
/*
 * Host tests for phone-to-watch receive path (companion_downlink.c) and the bond record check.
 * SPDX-License-Identifier: Apache-2.0
 */
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include "companion_downlink.h"

static int g_checks, g_failures;
#define CHECK(c) do { g_checks++; if (!(c)) { g_failures++; printf("FAIL %s:%d: %s\n", __FILE__, __LINE__, #c); } } while (0)

static char g_scratch[CP_DOWN_MAX_TEXT_BYTES];

static cp_down_status_t dec(const char *json, cp_down_msg_t *m)
{
    return cp_down_decode((const uint8_t *)json, strlen(json), g_scratch, sizeof(g_scratch), m);
}

/* sink recording */
static int s_states, s_replies, s_supers, s_haptics;
static cp_phone_state_t s_last_state;
static char s_last_text[CP_DOWN_MAX_TEXT_BYTES + 1];
static uint32_t s_last_turn;
static bool s_last_final;
static void on_state(void *c, cp_phone_state_t s) { (void)c; s_states++; s_last_state = s; }
static void on_reply(void *c, uint32_t turn, const char *t, uint16_t len, bool f)
{ (void)c; s_replies++; s_last_turn = turn; memcpy(s_last_text, t, len); s_last_text[len] = 0; s_last_final = f; }
static void on_super(void *c, uint32_t turn) { (void)c; (void)turn; s_supers++; }
static void on_haptic(void *c, cp_down_type_t k) { (void)c; (void)k; s_haptics++; }
static int epoch_resets;
static void on_epoch_reset(void *ctx) {
    (void)ctx;
    epoch_resets++;
    memset(s_last_text, 0, sizeof(s_last_text));
    s_last_turn = 0;
    s_last_final = false;
    s_last_state = CP_PHONE_IDLE;
}
static const cp_down_sink_t sink = {
    .set_state = on_state, .show_reply = on_reply, .supersede = on_super,
    .haptic = on_haptic, .ctx = NULL, .reset_epoch = on_epoch_reset,
};

static size_t frame(uint8_t *out, uint8_t id, uint8_t idx, uint8_t total, const uint8_t *d, size_t n)
{
    out[0] = 0xC1; out[1] = id; out[2] = idx; out[3] = total;
    memcpy(out + 4, d, n);
    return n + 4;
}

static void test_bond_records(void)
{
    CHECK(!cp_bond_records_present(true, 0, true, 0));
    CHECK(cp_bond_records_present(true, 1, true, 0));  /* only peer key left */
    CHECK(cp_bond_records_present(true, 0, true, 1));  /* only our key left */
    CHECK(cp_bond_records_present(true, 1, true, 1));
    CHECK(cp_bond_records_present(false, 0, true, 0)); /* unreadable -> fail closed */
    CHECK(cp_bond_records_present(true, 0, false, 0));
    CHECK(cp_bond_records_present(false, 0, false, 0));
}

static void test_decode(void)
{
    cp_down_msg_t m;
    CHECK(dec("{\"v\":1,\"dev\":\"watch-01\",\"ep\":1,\"seq\":1,\"ts\":100,\"ttl_ms\":5000,\"type\":\"state\",\"body\":{\"state\":\"thinking\"}}", &m) == CP_DOWN_OK);
    CHECK(m.type == CP_DOWN_STATE && m.state == CP_PHONE_THINKING && strcmp(m.device_id, "watch-01") == 0);
    CHECK(m.epoch == 1 && m.seq == 1 && m.timestamp_ms == 100 && m.ttl_ms == 5000);
    CHECK(dec("{\"v\":1,\"dev\":\"w\",\"ep\":2,\"seq\":3,\"ts\":0,\"ttl_ms\":1,\"type\":\"state\",\"body\":{\"state\":\"idle\"}}", &m) == CP_DOWN_OK && m.state == CP_PHONE_IDLE);
    CHECK(dec("{\"v\":1,\"dev\":\"w\",\"ep\":2,\"seq\":3,\"ts\":0,\"ttl_ms\":1,\"type\":\"state\",\"body\":{\"state\":\"ready\"}}", &m) == CP_DOWN_OK && m.state == CP_PHONE_READY);
    CHECK(dec("{\"v\":1,\"dev\":\"w\",\"ep\":2,\"seq\":3,\"ts\":0,\"ttl_ms\":1,\"type\":\"state\",\"body\":{\"state\":\"busy\"}}", &m) == CP_DOWN_ERR_RANGE);
    CHECK(dec("{\"v\":1,\"dev\":\"w\",\"ep\":2,\"seq\":3,\"ts\":0,\"ttl_ms\":1,\"type\":\"state\",\"body\":{}}", &m) == CP_DOWN_ERR_MISSING_FIELD);
    CHECK(dec("{\"v\":1,\"dev\":\"w\",\"ep\":2,\"seq\":3,\"ts\":0,\"ttl_ms\":1,\"type\":\"state\",\"body\":{\"state\":\"idle\",\"x\":1}}", &m) == CP_DOWN_ERR_UNKNOWN_FIELD);
    CHECK(dec("{\"v\":1,\"dev\":\"w\",\"ep\":2,\"seq\":3,\"ts\":0,\"ttl_ms\":1,\"type\":\"state\",\"body\":{\"state\":1}}", &m) == CP_DOWN_ERR_TYPE);

    CHECK(dec("{\"v\":1,\"dev\":\"w\",\"ep\":1,\"seq\":1,\"ts\":0,\"ttl_ms\":5,\"type\":\"reply\",\"body\":{\"turn\":7,\"text\":\"Hi \\\"q\\\" \\\\ \\u00e9\\n\\ud83d\\ude00\",\"final\":true}}", &m) == CP_DOWN_OK);
    CHECK(m.type == CP_DOWN_REPLY && m.turn == 7 && m.final);
    CHECK(m.text_len == strlen("Hi \"q\" \\ \xc3\xa9\n\xf0\x9f\x98\x80") && memcmp(m.text, "Hi \"q\" \\ \xc3\xa9\n\xf0\x9f\x98\x80", m.text_len) == 0);
    CHECK(m.text_codepoints == 12);
    CHECK(dec("{\"v\":1,\"dev\":\"w\",\"ep\":1,\"seq\":1,\"ts\":0,\"ttl_ms\":5,\"type\":\"reply\",\"body\":{\"turn\":7,\"text\":\"\",\"final\":false}}", &m) == CP_DOWN_OK && m.text_len == 0 && !m.final);
    CHECK(dec("{\"v\":1,\"dev\":\"w\",\"ep\":1,\"seq\":1,\"ts\":0,\"ttl_ms\":5,\"type\":\"reply\",\"body\":{\"turn\":7,\"text\":\"x\"}}", &m) == CP_DOWN_ERR_MISSING_FIELD);
    CHECK(dec("{\"v\":1,\"dev\":\"w\",\"ep\":1,\"seq\":1,\"ts\":0,\"ttl_ms\":5,\"type\":\"reply\",\"body\":{\"turn\":7,\"text\":\"x\",\"final\":1}}", &m) == CP_DOWN_ERR_TYPE);
    CHECK(dec("{\"v\":1,\"dev\":\"w\",\"ep\":1,\"seq\":1,\"ts\":0,\"ttl_ms\":5,\"type\":\"reply\",\"body\":{\"turn\":-1,\"text\":\"x\",\"final\":true}}", &m) == CP_DOWN_ERR_RANGE);
    CHECK(dec("{\"v\":1,\"dev\":\"w\",\"ep\":1,\"seq\":1,\"ts\":0,\"ttl_ms\":5,\"type\":\"reply\",\"body\":{\"turn\":4294967296,\"text\":\"x\",\"final\":true}}", &m) == CP_DOWN_ERR_RANGE);
    CHECK(dec("{\"v\":1,\"dev\":\"w\",\"ep\":1,\"seq\":1,\"ts\":0,\"ttl_ms\":5,\"type\":\"reply\",\"body\":{\"turn\":1,\"text\":\"x\",\"final\":true,\"haptic\":1}}", &m) == CP_DOWN_ERR_UNKNOWN_FIELD);
    CHECK(dec("{\"v\":1,\"dev\":\"w\",\"ep\":1,\"seq\":1,\"ts\":0,\"ttl_ms\":5,\"type\":\"reply\",\"body\":{\"turn\":1,\"text\":\"x\",\"text\":\"y\",\"final\":true}}", &m) == CP_DOWN_ERR_DUPLICATE_FIELD);

    /* 280 code points ok, 281 rejected (multi-byte counted as one) */
    char buf[2048];
    char text[1200];
    text[0] = 0;
    for (int i = 0; i < 280; i++) strcat(text, "a");
    snprintf(buf, sizeof(buf), "{\"v\":1,\"dev\":\"w\",\"ep\":1,\"seq\":1,\"ts\":0,\"ttl_ms\":5,\"type\":\"reply\",\"body\":{\"turn\":1,\"text\":\"%s\",\"final\":true}}", text);
    CHECK(dec(buf, &m) == CP_DOWN_OK && m.text_codepoints == 280 && m.text_len == 280);
    strcat(text, "a");
    snprintf(buf, sizeof(buf), "{\"v\":1,\"dev\":\"w\",\"ep\":1,\"seq\":1,\"ts\":0,\"ttl_ms\":5,\"type\":\"reply\",\"body\":{\"turn\":1,\"text\":\"%s\",\"final\":true}}", text);
    CHECK(dec(buf, &m) == CP_DOWN_ERR_TEXT_TOO_LONG);

    CHECK(dec("{\"v\":1,\"dev\":\"w\",\"ep\":1,\"seq\":1,\"ts\":0,\"ttl_ms\":5,\"type\":\"supersede\",\"body\":{\"turn\":9}}", &m) == CP_DOWN_OK && m.type == CP_DOWN_SUPERSEDE && m.turn == 9);
    CHECK(dec("{\"v\":1,\"dev\":\"w\",\"ep\":1,\"seq\":1,\"ts\":0,\"ttl_ms\":5,\"type\":\"supersede\",\"body\":{}}", &m) == CP_DOWN_ERR_MISSING_FIELD);
    CHECK(dec("{\"v\":1,\"dev\":\"w\",\"ep\":1,\"seq\":1,\"ts\":0,\"ttl_ms\":5,\"type\":\"supersede\",\"body\":{\"turn\":\"9\"}}", &m) == CP_DOWN_ERR_TYPE);

    /* malformed / structural */
    CHECK(dec("", &m) == CP_DOWN_ERR_JSON);
    CHECK(dec("{", &m) == CP_DOWN_ERR_JSON);
    CHECK(dec("{\"v\":1,\"dev\":\"w\",\"ep\":1,\"seq\":1,\"ts\":0,\"ttl_ms\":5,\"type\":\"state\",\"body\":{\"state\":\"idle\"}} x", &m) == CP_DOWN_ERR_JSON);
    CHECK(dec("{\"v\":1,\"dev\":\"w\",\"ep\":01,\"seq\":1,\"ts\":0,\"ttl_ms\":5,\"type\":\"state\",\"body\":{\"state\":\"idle\"}}", &m) == CP_DOWN_ERR_JSON);
    CHECK(dec("{\"v\":1.0,\"dev\":\"w\",\"ep\":1,\"seq\":1,\"ts\":0,\"ttl_ms\":5,\"type\":\"state\",\"body\":{\"state\":\"idle\"}}", &m) == CP_DOWN_ERR_TYPE);
    CHECK(dec("{\"v\":1,\"dev\":\"w\",\"ep\":1,\"seq\":1,\"ts\":0,\"ttl_ms\":5,\"type\":\"state\",\"body\":[1]}", &m) == CP_DOWN_ERR_TYPE);
    CHECK(dec("{\"v\":1,\"dev\":\"w\",\"ep\":1,\"seq\":1,\"ts\":0,\"ttl_ms\":5,\"type\":\"state\",\"body\":{\"state\":\"idle\"},\"extra\":1}", &m) == CP_DOWN_ERR_UNKNOWN_FIELD);
    CHECK(dec("{\"v\":1,\"v\":1,\"dev\":\"w\",\"ep\":1,\"seq\":1,\"ts\":0,\"ttl_ms\":5,\"type\":\"state\",\"body\":{\"state\":\"idle\"}}", &m) == CP_DOWN_ERR_DUPLICATE_FIELD);
    CHECK(dec("{\"v\":1,\"dev\":\"w\",\"ep\":1,\"seq\":1,\"ts\":0,\"type\":\"state\",\"body\":{\"state\":\"idle\"}}", &m) == CP_DOWN_ERR_MISSING_FIELD);
    CHECK(dec("{\"v\":2,\"dev\":\"w\",\"ep\":1,\"seq\":1,\"ts\":0,\"ttl_ms\":5,\"type\":\"state\",\"body\":{\"state\":\"idle\"}}", &m) == CP_DOWN_ERR_RANGE);
    CHECK(dec("{\"v\":1,\"dev\":\"bad id\",\"ep\":1,\"seq\":1,\"ts\":0,\"ttl_ms\":5,\"type\":\"state\",\"body\":{\"state\":\"idle\"}}", &m) == CP_DOWN_ERR_RANGE);
    CHECK(dec("{\"v\":1,\"dev\":\"w\",\"ep\":1,\"seq\":1,\"ts\":-1,\"ttl_ms\":5,\"type\":\"state\",\"body\":{\"state\":\"idle\"}}", &m) == CP_DOWN_ERR_RANGE);
    CHECK(dec("{\"v\":1,\"dev\":\"w\",\"ep\":1,\"seq\":1,\"ts\":0,\"ttl_ms\":0,\"type\":\"state\",\"body\":{\"state\":\"idle\"}}", &m) == CP_DOWN_ERR_RANGE);
    CHECK(dec("{\"v\":1,\"dev\":\"w\",\"ep\":1,\"seq\":1,\"ts\":0,\"ttl_ms\":65536,\"type\":\"state\",\"body\":{\"state\":\"idle\"}}", &m) == CP_DOWN_ERR_RANGE);
    CHECK(dec("{\"v\":1,\"dev\":\"w\",\"ep\":4294967296,\"seq\":1,\"ts\":0,\"ttl_ms\":5,\"type\":\"state\",\"body\":{\"state\":\"idle\"}}", &m) == CP_DOWN_ERR_RANGE);
    CHECK(dec("{\"v\":1,\"dev\":\"w\",\"ep\":1,\"seq\":1,\"ts\":0,\"ttl_ms\":5,\"type\":\"haptic\",\"body\":{\"turn\":1}}", &m) == CP_DOWN_ERR_UNKNOWN_TYPE);
    CHECK(dec("{\"v\":1,\"dev\":\"w\",\"ep\":1,\"seq\":1,\"ts\":0,\"ttl_ms\":5,\"type\":\"tap\",\"body\":{}}", &m) == CP_DOWN_ERR_UNKNOWN_TYPE);
    CHECK(dec("{\"v\":1,\"dev\":\"w\",\"ep\":1,\"seq\":1,\"ts\":0,\"ttl_ms\":5,\"type\":\"state\",\"body\":{\"state\":\"idle\",\"state\":\"idle\"}}", &m) == CP_DOWN_ERR_DUPLICATE_FIELD);
    CHECK(dec("{\"v\":1,\"dev\":\"w\",\"ep\":1,\"seq\":1,\"ts\":0,\"ttl_ms\":5,\"type\":\"state\",\"body\":{\"state\":\"id\\qle\"}}", &m) == CP_DOWN_ERR_JSON);
    CHECK(dec("{\"v\":1,\"dev\":\"w\",\"ep\":1,\"seq\":1,\"ts\":0,\"ttl_ms\":5,\"type\":\"state\",\"body\":{\"state\":{\"a\":{\"b\":1}}}}", &m) == CP_DOWN_ERR_JSON);
    /* invalid UTF-8 */
    const uint8_t bad[] = "{\"v\":1,\"dev\":\"w\",\"ep\":1,\"seq\":1,\"ts\":0,\"ttl_ms\":5,\"type\":\"reply\",\"body\":{\"turn\":1,\"text\":\"\xff\",\"final\":true}}";
    CHECK(cp_down_decode(bad, sizeof(bad) - 1, g_scratch, sizeof(g_scratch), &m) == CP_DOWN_ERR_UTF8);
    /* oversize */
    uint8_t big[600];
    memset(big, ' ', sizeof(big));
    CHECK(cp_down_decode(big, sizeof(big), g_scratch, sizeof(g_scratch), &m) == CP_DOWN_ERR_OVERSIZE);
    /* whitespace tolerated like the Kotlin parser */
    CHECK(dec(" { \"v\" : 1 , \"dev\" : \"w\" , \"ep\" : 1 , \"seq\" : 1 , \"ts\" : 0 , \"ttl_ms\" : 5 , \"type\" : \"state\" , \"body\" : { \"state\" : \"idle\" } } ", &m) == CP_DOWN_OK);
    /* escaped key spelling a known key */
    CHECK(dec("{\"\\u0076\":1,\"dev\":\"w\",\"ep\":1,\"seq\":1,\"ts\":0,\"ttl_ms\":5,\"type\":\"state\",\"body\":{\"state\":\"idle\"}}", &m) == CP_DOWN_OK);
}

static cp_down_decision_t send_json(cp_rx_assembler_t *a, cp_down_rx_state_t *rx, cp_watch_status_t *st,
                                    const char *json, bool secured, int64_t now, int64_t wall, uint8_t id)
{
    uint8_t pkt[600];
    size_t n = frame(pkt, id, 0, 1, (const uint8_t *)json, strlen(json));
    bool done;
    cp_down_status_t ds;
    return cp_down_on_write(a, rx, st, &sink, pkt, n, "watch-01", secured, now, wall, &ds, &done);
}

static void test_rx(void)
{
    cp_rx_assembler_t a;
    cp_down_rx_state_t rx;
    cp_watch_status_t st;
    cp_rx_assembler_init(&a);
    cp_down_rx_init(&rx);
    cp_watch_status_init(&st);
    s_states = s_replies = s_supers = s_haptics = 0;

    const char *thinking = "{\"v\":1,\"dev\":\"watch-01\",\"ep\":1,\"seq\":1,\"ts\":0,\"ttl_ms\":5000,\"type\":\"state\",\"body\":{\"state\":\"thinking\"}}";
    CHECK(send_json(&a, &rx, &st, thinking, true, 1000, 0, 1) == CP_DOWN_ACCEPT);
    CHECK(s_states == 1 && s_last_state == CP_PHONE_THINKING && st.state == CP_PHONE_THINKING);

    /* duplicate seq */
    CHECK(send_json(&a, &rx, &st, thinking, true, 1001, 0, 2) == CP_DOWN_DROP_DUPLICATE);
    CHECK(s_states == 1);
    /* out of order */
    CHECK(send_json(&a, &rx, &st, "{\"v\":1,\"dev\":\"watch-01\",\"ep\":1,\"seq\":0,\"ts\":0,\"ttl_ms\":5000,\"type\":\"state\",\"body\":{\"state\":\"idle\"}}", true, 1002, 0, 3) == CP_DOWN_DROP_OUT_OF_ORDER);

    /* reply (partial), then final -> haptic cue on final only */
    CHECK(send_json(&a, &rx, &st, "{\"v\":1,\"dev\":\"watch-01\",\"ep\":1,\"seq\":2,\"ts\":0,\"ttl_ms\":5000,\"type\":\"reply\",\"body\":{\"turn\":4,\"text\":\"Hel\",\"final\":false}}", true, 1010, 0, 4) == CP_DOWN_ACCEPT);
    CHECK(s_replies == 1 && strcmp(s_last_text, "Hel") == 0 && !s_last_final && s_haptics == 0);
    CHECK(send_json(&a, &rx, &st, "{\"v\":1,\"dev\":\"watch-01\",\"ep\":1,\"seq\":3,\"ts\":0,\"ttl_ms\":5000,\"type\":\"reply\",\"body\":{\"turn\":4,\"text\":\"Hello\",\"final\":true}}", true, 1020, 0, 5) == CP_DOWN_ACCEPT);
    CHECK(s_replies == 2 && strcmp(s_last_text, "Hello") == 0 && s_last_final && s_haptics == 1 && s_last_turn == 4);

    /* older turn reply ignored */
    CHECK(send_json(&a, &rx, &st, "{\"v\":1,\"dev\":\"watch-01\",\"ep\":1,\"seq\":4,\"ts\":0,\"ttl_ms\":5000,\"type\":\"reply\",\"body\":{\"turn\":3,\"text\":\"old\",\"final\":true}}", true, 1030, 0, 6) == CP_DOWN_ACCEPT);
    CHECK(s_replies == 2 && strcmp(s_last_text, "Hello") == 0);

    /* supersede current turn clears reply; later reply for same turn ignored */
    CHECK(send_json(&a, &rx, &st, "{\"v\":1,\"dev\":\"watch-01\",\"ep\":1,\"seq\":5,\"ts\":0,\"ttl_ms\":5000,\"type\":\"supersede\",\"body\":{\"turn\":4}}", true, 1040, 0, 7) == CP_DOWN_ACCEPT);
    CHECK(s_supers == 1 && !st.has_reply);
    CHECK(send_json(&a, &rx, &st, "{\"v\":1,\"dev\":\"watch-01\",\"ep\":1,\"seq\":6,\"ts\":0,\"ttl_ms\":5000,\"type\":\"reply\",\"body\":{\"turn\":4,\"text\":\"late\",\"final\":true}}", true, 1050, 0, 8) == CP_DOWN_ACCEPT);
    CHECK(s_replies == 2);
    CHECK(send_json(&a, &rx, &st, "{\"v\":1,\"dev\":\"watch-01\",\"ep\":1,\"seq\":7,\"ts\":0,\"ttl_ms\":5000,\"type\":\"reply\",\"body\":{\"turn\":5,\"text\":\"new\",\"final\":true}}", true, 1060, 0, 9) == CP_DOWN_ACCEPT);
    CHECK(s_replies == 3 && strcmp(s_last_text, "new") == 0);

    /* wrong device */
    CHECK(send_json(&a, &rx, &st, "{\"v\":1,\"dev\":\"other\",\"ep\":1,\"seq\":8,\"ts\":0,\"ttl_ms\":5000,\"type\":\"state\",\"body\":{\"state\":\"ready\"}}", true, 1070, 0, 10) == CP_DOWN_DROP_DEVICE);
    /* unencrypted / unbonded link */
    int before = s_states;
    CHECK(send_json(&a, &rx, &st, "{\"v\":1,\"dev\":\"watch-01\",\"ep\":1,\"seq\":8,\"ts\":0,\"ttl_ms\":5000,\"type\":\"state\",\"body\":{\"state\":\"ready\"}}", false, 1071, 0, 11) == CP_DOWN_DROP_UNSECURED);
    CHECK(s_states == before);
    /* malformed */
    CHECK(send_json(&a, &rx, &st, "{\"v\":1,\"dev\":", true, 1072, 0, 12) == CP_DOWN_DROP_FRAME);
    /* old epoch */
    int resets_before = epoch_resets;
    uint32_t accepted_before = st.accepted;
    CHECK(send_json(&a, &rx, &st, "{\"v\":1,\"dev\":\"watch-01\",\"ep\":5,\"seq\":1,\"ts\":0,\"ttl_ms\":5000,\"type\":\"state\",\"body\":{\"state\":\"ready\"}}", true, 1080, 0, 13) == CP_DOWN_ACCEPT);
    CHECK(send_json(&a, &rx, &st, "{\"v\":1,\"dev\":\"watch-01\",\"ep\":4,\"seq\":99,\"ts\":0,\"ttl_ms\":5000,\"type\":\"state\",\"body\":{\"state\":\"idle\"}}", true, 1081, 0, 14) == CP_DOWN_DROP_OLD_EPOCH);
    CHECK(!st.has_reply && !st.has_superseded);
    CHECK(epoch_resets == resets_before + 1 && s_last_text[0] == 0);
    CHECK(st.accepted == accepted_before + 1);
    CHECK(st.state == CP_PHONE_READY);
    CHECK(send_json(&a, &rx, &st, "{\"v\":1,\"dev\":\"watch-01\",\"ep\":5,\"seq\":2,\"ts\":0,\"ttl_ms\":5000,\"type\":\"reply\",\"body\":{\"turn\":1,\"text\":\"LAB OK\",\"final\":true}}", true, 1081, 0, 35) == CP_DOWN_ACCEPT);
    CHECK(st.has_reply && st.reply_turn == 1 && st.reply_final);
    CHECK(strcmp(s_last_text, "LAB OK") == 0);
    /* Fresh epoch for existing future-skew case. */
    CHECK(send_json(&a, &rx, &st, "{\"v\":1,\"dev\":\"watch-01\",\"ep\":6,\"seq\":1,\"ts\":0,\"ttl_ms\":5000,\"type\":\"state\",\"body\":{\"state\":\"idle\"}}", true, 1081, 0, 36) == CP_DOWN_ACCEPT);
    /* future skew only when clock set */
    CHECK(send_json(&a, &rx, &st, "{\"v\":1,\"dev\":\"watch-01\",\"ep\":6,\"seq\":2,\"ts\":100000,\"ttl_ms\":5000,\"type\":\"state\",\"body\":{\"state\":\"idle\"}}", true, 1082, 0, 15) == CP_DOWN_ACCEPT);
    CHECK(send_json(&a, &rx, &st, "{\"v\":1,\"dev\":\"watch-01\",\"ep\":6,\"seq\":3,\"ts\":100000,\"ttl_ms\":5000,\"type\":\"state\",\"body\":{\"state\":\"idle\"}}", true, 1083, 90000, 16) == CP_DOWN_DROP_FUTURE);
    CHECK(send_json(&a, &rx, &st, "{\"v\":1,\"dev\":\"watch-01\",\"ep\":6,\"seq\":3,\"ts\":92000,\"ttl_ms\":5000,\"type\":\"state\",\"body\":{\"state\":\"idle\"}}", true, 1084, 90000, 17) == CP_DOWN_ACCEPT);

    /* oversized write packet */
    uint8_t big[CP_MAX_PACKET_BYTES + 8];
    memset(big, 0x41, sizeof(big));
    big[0] = 0xC1; big[1] = 1; big[2] = 0; big[3] = 1;
    bool done; cp_down_status_t ds;
    CHECK(cp_down_on_write(&a, &rx, &st, &sink, big, sizeof(big), "watch-01", true, 1090, 0, &ds, &done) == CP_DOWN_DROP_FRAME);
    /* bad magic / short */
    uint8_t pkt[600];
    size_t n = frame(pkt, 1, 0, 1, (const uint8_t *)thinking, strlen(thinking));
    pkt[0] = 0xC2;
    CHECK(cp_down_on_write(&a, &rx, &st, &sink, pkt, n, "watch-01", true, 1091, 0, &ds, &done) == CP_DOWN_DROP_FRAME);
    CHECK(cp_down_on_write(&a, &rx, &st, &sink, pkt, 4, "watch-01", true, 1091, 0, &ds, &done) == CP_DOWN_DROP_FRAME);

    /* multi-chunk reassembly at MTU 23 (16 data bytes) */
    const char *rep = "{\"v\":1,\"dev\":\"watch-01\",\"ep\":7,\"seq\":1,\"ts\":0,\"ttl_ms\":5000,\"type\":\"reply\",\"body\":{\"turn\":8,\"text\":\"chunked reply text here\",\"final\":true}}";
    size_t rl = strlen(rep);
    size_t off = 0;
    uint8_t total = (uint8_t)((rl + 15) / 16);
    int replies_before = s_replies;
    for (uint8_t i = 0; i < total; i++) {
        size_t len = rl - off < 16 ? rl - off : 16;
        n = frame(pkt, 20, i, total, (const uint8_t *)rep + off, len);
        cp_down_decision_t d = cp_down_on_write(&a, &rx, &st, &sink, pkt, n, "watch-01", true, 2000 + i, 0, &ds, &done);
        CHECK(i + 1 < total ? d == CP_DOWN_INCOMPLETE : d == CP_DOWN_ACCEPT);
        off += len;
    }
    CHECK(s_replies == replies_before + 1 && strcmp(s_last_text, "chunked reply text here") == 0);

    /* out-of-order chunk */
    off = 0;
    n = frame(pkt, 21, 0, total, (const uint8_t *)rep + off, 16);
    CHECK(cp_down_on_write(&a, &rx, &st, &sink, pkt, n, "watch-01", true, 3000, 0, &ds, &done) == CP_DOWN_INCOMPLETE);
    n = frame(pkt, 21, 2, total, (const uint8_t *)rep + 32, 16);
    CHECK(cp_down_on_write(&a, &rx, &st, &sink, pkt, n, "watch-01", true, 3001, 0, &ds, &done) == CP_DOWN_DROP_FRAME);

    /* frame timeout: continuation after 2000 ms is rejected */
    n = frame(pkt, 22, 0, total, (const uint8_t *)rep, 16);
    CHECK(cp_down_on_write(&a, &rx, &st, &sink, pkt, n, "watch-01", true, 4000, 0, &ds, &done) == CP_DOWN_INCOMPLETE);
    n = frame(pkt, 22, 1, total, (const uint8_t *)rep + 16, 16);
    CHECK(cp_down_on_write(&a, &rx, &st, &sink, pkt, n, "watch-01", true, 6001, 0, &ds, &done) == CP_DOWN_DROP_FRAME);

    /* TTL expiry measured from first chunk receipt */
    cp_down_rx_init(&rx);
    off = 0;
    const char *rep2 = "{\"v\":1,\"dev\":\"watch-01\",\"ep\":1,\"seq\":1,\"ts\":0,\"ttl_ms\":10,\"type\":\"reply\",\"body\":{\"turn\":1,\"text\":\"chunked reply text here\",\"final\":true}}";
    rl = strlen(rep2);
    total = (uint8_t)((rl + 15) / 16);
    cp_down_decision_t last = CP_DOWN_ACCEPT;
    for (uint8_t i = 0; i < total; i++) {
        size_t len = rl - off < 16 ? rl - off : 16;
        n = frame(pkt, 23, i, total, (const uint8_t *)rep2 + off, len);
        last = cp_down_on_write(&a, &rx, &st, &sink, pkt, n, "watch-01", true, 7000 + (int64_t)i * 5, 0, &ds, &done);
        off += len;
    }
    CHECK(last == CP_DOWN_DROP_EXPIRED);
    /* expired message did not advance ordering: same seq accepted later if fresh */
    CHECK(send_json(&a, &rx, &st, "{\"v\":1,\"dev\":\"watch-01\",\"ep\":1,\"seq\":1,\"ts\":0,\"ttl_ms\":10,\"type\":\"state\",\"body\":{\"state\":\"idle\"}}", true, 7100, 0, 24) == CP_DOWN_ACCEPT);

    /* reset clears ordering */
    cp_down_rx_reset(&rx);
    CHECK(send_json(&a, &rx, &st, "{\"v\":1,\"dev\":\"watch-01\",\"ep\":1,\"seq\":1,\"ts\":0,\"ttl_ms\":10,\"type\":\"state\",\"body\":{\"state\":\"idle\"}}", true, 7200, 0, 25) == CP_DOWN_ACCEPT);
}

/* ---- vector mode for the Kotlin cross-check ----
 * Input lines:  D|<name>|<hex payload>
 *               W|<name>|<secured 0/1>|<now>|<pkt hex>[,<pkt hex>...]
 * Output lines: same prefix, result fields. */
static int hexval_(char c)
{
    if (c >= '0' && c <= '9') return c - '0';
    if (c >= 'a' && c <= 'f') return c - 'a' + 10;
    return -1;
}
static size_t unhex(const char *s, uint8_t *out, size_t cap)
{
    size_t n = 0;
    if (strcmp(s, "-") == 0) return 0;
    while (s[0] && s[1] && n < cap) {
        out[n++] = (uint8_t)(hexval_(s[0]) * 16 + hexval_(s[1]));
        s += 2;
    }
    return n;
}
static void print_hex(const char *s, size_t n) { for (size_t i = 0; i < n; i++) printf("%02x", (unsigned char)s[i]); }

static int vector_mode(const char *path)
{
    FILE *f = fopen(path, "r");
    if (!f) return 2;
    char *line = NULL;
    size_t cap = 0;
    ssize_t len;
    static cp_rx_assembler_t a;
    static cp_down_rx_state_t rx;
    static cp_watch_status_t st;
    char cur_w[64] = "";
    while ((len = getline(&line, &cap, f)) > 0) {
        while (len > 0 && (line[len - 1] == '\n' || line[len - 1] == '\r')) line[--len] = 0;
        if (len == 0) continue;
        char *save = NULL;
        char *kind = strtok_r(line, "|", &save);
        char *name = strtok_r(NULL, "|", &save);
        if (strcmp(kind, "D") == 0) {
            char *hx = strtok_r(NULL, "|", &save);
            uint8_t buf[1024];
            size_t n = unhex(hx ? hx : "-", buf, sizeof(buf));
            cp_down_msg_t m;
            cp_down_status_t s = cp_down_decode(buf, n, g_scratch, sizeof(g_scratch), &m);
            if (s != CP_DOWN_OK) { printf("D|%s|ERR:%d\n", name, (int)s); continue; }
            printf("D|%s|OK|%s|%u|%u|%lld|%u|", name, m.device_id, m.epoch, m.seq, (long long)m.timestamp_ms, m.ttl_ms);
            if (m.type == CP_DOWN_STATE) printf("state|%d\n", (int)m.state);
            else if (m.type == CP_DOWN_SUPERSEDE) printf("supersede|%u\n", m.turn);
            else { printf("reply|%u|", m.turn); print_hex(m.text, m.text_len); printf("|%d|%u\n", m.final ? 1 : 0, m.text_codepoints); }
        } else if (strcmp(kind, "W") == 0) {
            char *sec = strtok_r(NULL, "|", &save);
            char *now = strtok_r(NULL, "|", &save);
            char *pkts = strtok_r(NULL, "|", &save);
            if (strcmp(cur_w, name) != 0) {
                /* new scenario name resets state */
                cp_rx_assembler_init(&a);
                cp_down_rx_init(&rx);
                cp_watch_status_init(&st);
                snprintf(cur_w, sizeof(cur_w), "%s", name);
            }
            cp_down_decision_t d = CP_DOWN_INCOMPLETE;
            bool done = false;
            cp_down_status_t ds;
            char *ps = NULL;
            for (char *p = strtok_r(pkts, ",", &ps); p; p = strtok_r(NULL, ",", &ps)) {
                uint8_t buf[1024];
                size_t n = unhex(p, buf, sizeof(buf));
                d = cp_down_on_write(&a, &rx, &st, &sink, buf, n, "watch-01", atoi(sec) != 0, atoll(now), 0, &ds, &done);
            }
            printf("W|%s|%d|%d|%u|%u|%d|%u|%d\n", name, (int)d, done ? 1 : 0, st.accepted, (unsigned)st.state,
                   st.has_reply ? (int)st.reply_turn : -1, st.dropped, s_replies);
        }
    }
    free(line);
    fclose(f);
    return 0;
}


/* ---- PR #40 review fixes ---- */
static void test_review_fixes(void)
{
    cp_down_msg_t m;
    /* Embedded NUL via \u0000 must not let a prefix match type/state/keys. */
    CHECK(dec("{\"v\":1,\"dev\":\"w\",\"ep\":1,\"seq\":1,\"ts\":0,\"ttl_ms\":5,\"type\":\"reply\\u0000x\",\"body\":{\"turn\":1,\"text\":\"a\",\"final\":true}}", &m) != CP_DOWN_OK);
    CHECK(dec("{\"v\":1,\"dev\":\"w\",\"ep\":1,\"seq\":1,\"ts\":0,\"ttl_ms\":5,\"type\":\"state\\u0000\",\"body\":{\"state\":\"idle\"}}", &m) != CP_DOWN_OK);
    CHECK(dec("{\"v\":1,\"dev\":\"w\",\"ep\":1,\"seq\":1,\"ts\":0,\"ttl_ms\":5,\"type\":\"state\",\"body\":{\"state\":\"idle\\u0000x\"}}", &m) != CP_DOWN_OK);
    CHECK(dec("{\"v\":1,\"dev\":\"w\\u0000\",\"ep\":1,\"seq\":1,\"ts\":0,\"ttl_ms\":5,\"type\":\"state\",\"body\":{\"state\":\"idle\"}}", &m) != CP_DOWN_OK);
    CHECK(dec("{\"v\":1,\"dev\":\"w\",\"ep\":1,\"seq\":1,\"ts\":0,\"ttl_ms\":5,\"type\":\"reply\",\"body\":{\"turn\":1,\"text\":\"a\\u0000b\",\"final\":true}}", &m) != CP_DOWN_OK);
    CHECK(dec("{\"v\\u0000\":1,\"dev\":\"w\",\"ep\":1,\"seq\":1,\"ts\":0,\"ttl_ms\":5,\"type\":\"state\",\"body\":{\"state\":\"idle\"}}", &m) != CP_DOWN_OK);
    CHECK(dec("{\"v\":1,\"dev\":\"w\",\"ep\":1,\"seq\":1,\"ts\":0,\"ttl_ms\":5,\"\\u0000type\":\"state\",\"type\":\"state\",\"body\":{\"state\":\"idle\"}}", &m) != CP_DOWN_OK);
    /* Unpaired surrogates rejected. */
    CHECK(dec("{\"v\":1,\"dev\":\"w\",\"ep\":1,\"seq\":1,\"ts\":0,\"ttl_ms\":5,\"type\":\"reply\",\"body\":{\"turn\":1,\"text\":\"\\ud800\",\"final\":true}}", &m) != CP_DOWN_OK);
    CHECK(dec("{\"v\":1,\"dev\":\"w\",\"ep\":1,\"seq\":1,\"ts\":0,\"ttl_ms\":5,\"type\":\"reply\",\"body\":{\"turn\":1,\"text\":\"\\udc00\",\"final\":true}}", &m) != CP_DOWN_OK);
    CHECK(dec("{\"v\":1,\"dev\":\"w\",\"ep\":1,\"seq\":1,\"ts\":0,\"ttl_ms\":5,\"type\":\"reply\",\"body\":{\"turn\":1,\"text\":\"\\ud800\\u0041\",\"final\":true}}", &m) != CP_DOWN_OK);
    /* Valid surrogate pair still accepted. */
    CHECK(dec("{\"v\":1,\"dev\":\"w\",\"ep\":1,\"seq\":1,\"ts\":0,\"ttl_ms\":5,\"type\":\"reply\",\"body\":{\"turn\":1,\"text\":\"\\ud83d\\ude00\",\"final\":true}}", &m) == CP_DOWN_OK && m.text_len == 4);

    /* Malformed packets clear a partial frame (chunk0 -> bad packet -> chunk1.. no longer completes). */
    const char *rep = "{\"v\":1,\"dev\":\"watch-01\",\"ep\":1,\"seq\":1,\"ts\":0,\"ttl_ms\":5000,\"type\":\"reply\",\"body\":{\"turn\":1,\"text\":\"chunked reply text here\",\"final\":true}}";
    size_t rl = strlen(rep);
    uint8_t total = (uint8_t)((rl + 15) / 16);
    CHECK(total >= 3);
    for (int kind = 0; kind < 3; kind++) {
        cp_rx_assembler_t a;
        cp_rx_assembler_init(&a);
        uint8_t pkt[64];
        const uint8_t *out; size_t ol;
        size_t n = frame(pkt, 5, 0, total, (const uint8_t *)rep, 16);
        CHECK(cp_rx_assembler_feed(&a, pkt, n, 100, &out, &ol) == CP_RX_INCOMPLETE);
        if (kind == 0) { /* bad magic */
            n = frame(pkt, 9, 0, 1, (const uint8_t *)"x", 1);
            pkt[0] = 0xC2;
            CHECK(cp_rx_assembler_feed(&a, pkt, n, 101, &out, &ol) == CP_RX_ERR_MAGIC);
        } else if (kind == 1) { /* bad chunk header */
            n = frame(pkt, 5, 7, 3, (const uint8_t *)"x", 1);
            CHECK(cp_rx_assembler_feed(&a, pkt, n, 101, &out, &ol) == CP_RX_ERR_CHUNK_HEADER);
        } else { /* too short */
            n = frame(pkt, 5, 1, total, (const uint8_t *)"x", 1);
            CHECK(cp_rx_assembler_feed(&a, pkt, n - 1, 101, &out, &ol) == CP_RX_ERR_TOO_SHORT); /* header only */
        }
        CHECK(a.active_frame_id < 0);
        n = frame(pkt, 5, 1, total, (const uint8_t *)rep + 16, 16);
        CHECK(cp_rx_assembler_feed(&a, pkt, n, 102, &out, &ol) != CP_RX_INCOMPLETE);
        CHECK(cp_rx_assembler_feed(&a, pkt, n, 103, &out, &ol) != CP_RX_COMPLETE);
    }
    /* NULL packet / NULL state are rejected safely and clear the partial frame. */
    {
        cp_rx_assembler_t a;
        cp_rx_assembler_init(&a);
        uint8_t pkt[64];
        const uint8_t *out; size_t ol;
        size_t n = frame(pkt, 5, 0, total, (const uint8_t *)rep, 16);
        CHECK(cp_rx_assembler_feed(&a, pkt, n, 100, &out, &ol) == CP_RX_INCOMPLETE);
        CHECK(cp_rx_assembler_feed(&a, NULL, 10, 101, &out, &ol) == CP_RX_ERR_TOO_SHORT);
        CHECK(a.active_frame_id < 0);

        cp_down_rx_state_t rx;
        cp_watch_status_t st;
        cp_down_rx_init(&rx);
        cp_watch_status_init(&st);
        bool done; cp_down_status_t ds;
        CHECK(cp_down_on_write(&a, &rx, &st, &sink, NULL, 10, "watch-01", true, 100, 0, &ds, &done) == CP_DOWN_DROP_FRAME);
        CHECK(cp_down_on_write(&a, NULL, &st, &sink, pkt, n, "watch-01", true, 100, 0, &ds, &done) == CP_DOWN_DROP_FRAME);
        CHECK(cp_down_on_write(NULL, &rx, &st, &sink, pkt, n, "watch-01", true, 100, 0, &ds, &done) == CP_DOWN_DROP_FRAME);
        CHECK(st.accepted == 0);
    }
    /* Reset (as done on NimBLE host reset / disconnect) clears reassembly and ordering. */
    {
        cp_rx_assembler_t a;
        cp_down_rx_state_t rx;
        cp_watch_status_t st;
        cp_rx_assembler_init(&a);
        cp_down_rx_init(&rx);
        cp_watch_status_init(&st);
        uint8_t pkt[64];
        bool done; cp_down_status_t ds;
        size_t n = frame(pkt, 5, 0, total, (const uint8_t *)rep, 16);
        CHECK(cp_down_on_write(&a, &rx, &st, &sink, pkt, n, "watch-01", true, 100, 0, &ds, &done) == CP_DOWN_INCOMPLETE);
        CHECK(send_json(&a, &rx, &st, "{\"v\":1,\"dev\":\"watch-01\",\"ep\":3,\"seq\":9,\"ts\":0,\"ttl_ms\":5000,\"type\":\"state\",\"body\":{\"state\":\"ready\"}}", true, 110, 0, 1) == CP_DOWN_ACCEPT);
        CHECK(send_json(&a, &rx, &st, "{\"v\":1,\"dev\":\"watch-01\",\"ep\":3,\"seq\":9,\"ts\":0,\"ttl_ms\":5000,\"type\":\"state\",\"body\":{\"state\":\"ready\"}}", true, 111, 0, 1) == CP_DOWN_DROP_DUPLICATE);
        cp_rx_assembler_reset(&a);
        cp_down_rx_reset(&rx);
        cp_watch_status_init(&st);
        CHECK(a.active_frame_id < 0 && !rx.have_epoch && !rx.have_seq);
        CHECK(send_json(&a, &rx, &st, "{\"v\":1,\"dev\":\"watch-01\",\"ep\":3,\"seq\":1,\"ts\":0,\"ttl_ms\":5000,\"type\":\"state\",\"body\":{\"state\":\"ready\"}}", true, 120, 0, 1) == CP_DOWN_ACCEPT);
    }
}

int main(int argc, char **argv)
{
    if (argc > 2 && strcmp(argv[1], "--vectors") == 0) return vector_mode(argv[2]);
    test_bond_records();
    test_decode();
    test_rx();
    test_review_fixes();
    printf("%s: downlink host tests: %d checks, %d failures\n", g_failures ? "FAILED" : "PASSED", g_checks, g_failures);
    return g_failures ? 1 : 0;
}
