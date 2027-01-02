/*
 * Host unit tests for beecord BuzzLink framing, CRC-16, encrypted-link gate,
 * fragment reassembly, and ES7210/ES8311 capture lifecycle FSM.
 * SPDX-License-Identifier: Apache-2.0
 */
#include <stdio.h>
#include <string.h>

#include "buzz_audio_watch.h"
#include "buzz_crc16.h"
#include "buzz_proto.h"

static int s_checks;
#define CHECK(cond) do { \
    s_checks++; \
    if (!(cond)) { \
        fprintf(stderr, "FAIL line %d: %s\n", __LINE__, #cond); \
        return 1; \
    } \
} while (0)

typedef struct {
    int count;
    uint8_t last_type;
    uint8_t last_session;
    uint16_t last_channel;
    buzz_reasm_t reasm;
    int reasm_done;
} rx_ctx_t;

static void on_frame(const buzz_frame_t *f, void *ctx)
{
    rx_ctx_t *c = (rx_ctx_t *)ctx;
    c->count++;
    c->last_type = f->type;
    c->last_session = f->session;
    c->last_channel = f->channel;
    c->reasm_done = buzz_reasm_feed(&c->reasm, f);
}

static int s_sliced_cb_count;
static void on_pcm_frame(const int16_t pcm[BUZZ_AUDIO_FRAME_SAMPLES], void *ctx)
{
    (void)pcm;
    (void)ctx;
    s_sliced_cb_count++;
}

int main(void)
{
    /* 1. CRC-16/CCITT-FALSE vectors from BUZZLINK.md §3.2 */
    CHECK(buzz_crc16((const uint8_t *)"123456789", 9u) == 0x29B1u);
    CHECK(buzz_crc16((const uint8_t *)"Beecord", 7u) == 0x5D1Eu);

    /* 2. Exact V1 PING vector: beec01012a0000000000867d */
    static const uint8_t k_ping_vec[12] = {
        0xBEu, 0xECu, 0x01u, 0x01u, 0x2Au, 0x00u,
        0x00u, 0x00u, 0x00u, 0x00u, 0x86u, 0x7Du,
    };
    uint8_t frame[BUZZ_FRAME_MAX_BYTES];
    int enc_len = buzz_frame_encode(BUZZ_TYPE_PING, 0x2Au, 0u, BUZZ_CHANNEL_LINK,
                                    NULL, 0u, frame, sizeof(frame));
    CHECK(enc_len == 12);
    CHECK(memcmp(frame, k_ping_vec, sizeof(k_ping_vec)) == 0);

    /* 3. Encrypted BLE link gate */
    buzz_rx_parser_t rx;
    rx_ctx_t ctx;
    buzz_rx_init(&rx);
    memset(&ctx, 0, sizeof(ctx));
    buzz_reasm_init(&ctx.reasm);
    CHECK(buzz_rx_feed(&rx, frame, (size_t)enc_len, false, on_frame, &ctx) == BUZZ_ERR_UNSECURED);
    CHECK(ctx.count == 0 && rx.unsecured_drops == 1u);

    /* 4. Streaming byte-by-byte decode with leading garbage */
    static const uint8_t noise[3] = { 0x00u, 0xBEu, 0x11u };
    CHECK(buzz_rx_feed(&rx, noise, sizeof(noise), true, on_frame, &ctx) == BUZZ_OK);
    for (int i = 0; i < enc_len; i++) {
        CHECK(buzz_rx_feed(&rx, &frame[i], 1u, true, on_frame, &ctx) == BUZZ_OK);
    }
    CHECK(ctx.count == 1 && ctx.last_type == BUZZ_TYPE_PING && ctx.last_session == 0x2Au);

    /* 5. Bad CRC rejected */
    uint8_t bad[12];
    memcpy(bad, k_ping_vec, sizeof(bad));
    bad[11] ^= 0x01u;
    CHECK(buzz_rx_feed(&rx, bad, sizeof(bad), true, on_frame, &ctx) == BUZZ_ERR_CRC);
    CHECK(rx.crc_errors == 1u && ctx.count == 1);

    /* 6. 3-fragment reassembly */
    const uint8_t msg[] = "AlteregoEncryptedBuzzLinkFragmentedPayloadTest";
    const size_t msg_len = sizeof(msg) - 1u;
    const size_t parts = 3u;
    size_t off = 0u;
    ctx.reasm_done = 0;
    for (uint16_t idx = 0u; idx < parts; idx++) {
        size_t chunk_len = (idx == parts - 1u) ? (msg_len - off) : (msg_len / parts);
        uint8_t pl[4 + 64];
        pl[0] = (uint8_t)(idx & 0xFFu);
        pl[1] = 0u;
        pl[2] = (uint8_t)parts;
        pl[3] = 0u;
        memcpy(pl + 4, msg + off, chunk_len);
        off += chunk_len;
        int n = buzz_frame_encode(BUZZ_TYPE_LIST_RESP, 0x05u, BUZZ_FLAG_FRAG,
                                  BUZZ_CHANNEL_CONTROL, pl, (uint16_t)(4u + chunk_len),
                                  frame, sizeof(frame));
        CHECK(n > 0);
        CHECK(buzz_rx_feed(&rx, frame, (size_t)n, true, on_frame, &ctx) == BUZZ_OK);
        if (idx < parts - 1u) CHECK(ctx.reasm_done == 0);
    }
    CHECK(ctx.reasm_done == 1);
    CHECK(ctx.reasm.len == msg_len && memcmp(ctx.reasm.data, msg, msg_len) == 0);

    /* 7. ES7210 PGA gain rounding (0..37.5 dB, 3 dB step) */
    buzz_audio_fsm_t afsm;
    buzz_audio_fsm_init(&afsm);
    CHECK(afsm.gain_db == 33.0f);
    CHECK(!buzz_audio_set_gain_db(&afsm, -1.0f));
    CHECK(!buzz_audio_set_gain_db(&afsm, 40.0f));
    CHECK(buzz_audio_set_gain_db(&afsm, 28.0f) && afsm.gain_db == 27.0f);
    CHECK(buzz_audio_set_gain_db(&afsm, 37.5f) && afsm.gain_db == 37.5f);

    /* 8. acquire_for_start / policy_mic_sync TOCTOU guard */
    buzz_audio_acquire_for_start(&afsm);
    CHECK(afsm.hw_open && afsm.hold_cnt == 1u);
    CHECK(!buzz_audio_policy_mic_sync(&afsm, true, false, false)); /* held -> must stay open */
    buzz_audio_release_after_start(&afsm);
    CHECK(!buzz_audio_policy_mic_sync(&afsm, true, false, true));  /* beep busy -> must stay open */
    CHECK(buzz_audio_policy_mic_sync(&afsm, true, false, false));  /* idle close ok */
    CHECK(!afsm.hw_open && afsm.was_idle_closed && afsm.idle_closes == 1u);
    CHECK(buzz_audio_policy_mic_sync(&afsm, false, true, false));  /* reopen */
    CHECK(afsm.hw_open && afsm.idle_reopens == 1u);

    /* 9. 320-sample (20 ms) Opus frame slicer + audio meter */
    int16_t pcm[700];
    for (int i = 0; i < 700; i++) pcm[i] = (int16_t)((i % 2 == 0) ? 12000 : -12000);
    s_sliced_cb_count = 0;
    size_t emitted = buzz_audio_push_pcm(&afsm, pcm, 700u, on_pcm_frame, NULL);
    CHECK(emitted == 2u && s_sliced_cb_count == 2 && afsm.frame_fill == 60u);
    CHECK(buzz_audio_meter_level(pcm, 320u) > 30u);
    int16_t silence[64] = {0};
    CHECK(buzz_audio_meter_level(silence, 64u) == 0u);

    printf("PASSED: buzzlink & audio host tests: %d checks, 0 failures\n", s_checks);
    return 0;
}
