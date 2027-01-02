/*
 * Host unit tests for components/voice_dial (IMA ADPCM 0xA1 86-byte codec,
 * encrypted-BLE gating, SPSC PCM ring buffer, and 410x502 radial touch dial).
 * SPDX-License-Identifier: MIT
 */
#include "voice_dial.h"

#include <math.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

static int s_tests = 0;
static int s_failed = 0;

static void expect_true(bool cond, const char *msg)
{
    s_tests++;
    if (!cond) {
        fprintf(stderr, "FAIL: %s\n", msg);
        s_failed++;
    }
}

static void test_adpcm_roundtrip_and_encryption_gate(void)
{
    int16_t pcm_in[VD_ADPCM_SAMPLES];
    for (size_t i = 0u; i < VD_ADPCM_SAMPLES; i++) {
        double phase = (double)i * 0.19634954084936207;
        pcm_in[i] = (int16_t)lround(sin(phase) * 14000.0);
    }

    vd_adpcm_state_t enc;
    vd_adpcm_init(&enc);
    uint8_t pkt[VD_ADPCM_PACKET_BYTES];

    expect_true(vd_adpcm_encode_packet(&enc, pcm_in, false, pkt) == VD_ERR_UNENCRYPTED,
                "unencrypted BLE link must refuse ADPCM encode");
    expect_true(vd_adpcm_encode_packet(&enc, pcm_in, true, pkt) == VD_OK,
                "encrypted BLE link encodes 86-byte 0xA1 packet");
    expect_true(pkt[0] == VD_ADPCM_MAGIC, "packet header carries 0xA1 magic");

    uint16_t seq = 99u;
    int16_t pcm_out[VD_ADPCM_SAMPLES];
    expect_true(vd_adpcm_decode_packet(pkt, VD_ADPCM_PACKET_BYTES, false, &seq, pcm_out) == VD_ERR_UNENCRYPTED,
                "unencrypted BLE link must refuse ADPCM decode");
    expect_true(vd_adpcm_decode_packet(pkt, VD_ADPCM_PACKET_BYTES - 1u, true, &seq, pcm_out) == VD_ERR_BAD_PACKET,
                "truncated packet rejected");

    uint8_t corrupt[VD_ADPCM_PACKET_BYTES];
    memcpy(corrupt, pkt, sizeof(corrupt));
    corrupt[3] = 99u; /* invalid step index > 88 */
    expect_true(vd_adpcm_decode_packet(corrupt, VD_ADPCM_PACKET_BYTES, true, &seq, pcm_out) == VD_ERR_BAD_PACKET,
                "out-of-range step_index rejected");

    expect_true(vd_adpcm_decode_packet(pkt, VD_ADPCM_PACKET_BYTES, true, &seq, pcm_out) == VD_OK,
                "valid packet 0 decodes");
    expect_true(seq == 0u, "first sequence number is 0");

    /* Packet 1 (continuous phase, warmed-up step_index from packet 0) verifies steady-state SNR & header state sync */
    int16_t pcm_in2[VD_ADPCM_SAMPLES];
    for (size_t i = 0u; i < VD_ADPCM_SAMPLES; i++) {
        double phase = (double)(VD_ADPCM_SAMPLES + i) * 0.19634954084936207;
        pcm_in2[i] = (int16_t)lround(sin(phase) * 14000.0);
    }
    uint8_t pkt2[VD_ADPCM_PACKET_BYTES];
    expect_true(vd_adpcm_encode_packet(&enc, pcm_in2, true, pkt2) == VD_OK,
                "packet 1 encodes cleanly");
    int16_t pcm_out2[VD_ADPCM_SAMPLES];
    expect_true(vd_adpcm_decode_packet(pkt2, VD_ADPCM_PACKET_BYTES, true, &seq, pcm_out2) == VD_OK && seq == 1u,
                "packet 1 decodes with sequence 1");

    double err_sq = 0.0;
    for (size_t i = 0u; i < VD_ADPCM_SAMPLES; i++) {
        double d = (double)pcm_in2[i] - (double)pcm_out2[i];
        err_sq += d * d;
    }
    double rms_err = sqrt(err_sq / (double)VD_ADPCM_SAMPLES);
    expect_true(rms_err < 600.0, "steady-state IMA ADPCM RMS error < 600 LSB on 14000 amp 500 Hz sine");
    expect_true((int32_t)pcm_out2[VD_ADPCM_SAMPLES - 1u] == enc.predictor,
                "decoder final sample matches encoder predictor bit-for-bit");
}

static void test_pcm_ring_and_frame_drain(void)
{
    vd_pcm_ring_t ring;
    vd_pcm_ring_init(&ring);
    expect_true(vd_pcm_ring_available(&ring) == 0u, "ring starts empty");
    expect_true(vd_pcm_ring_free_space(&ring) == VD_PCM_RING_CAPACITY, "full capacity free");

    vd_adpcm_state_t enc;
    vd_adpcm_init(&enc);
    uint8_t pkt[VD_ADPCM_PACKET_BYTES];
    expect_true(vd_pcm_ring_encode_next(&ring, &enc, true, pkt) == VD_ERR_UNDERFLOW,
                "underflow when <160 samples queued");

    int16_t batch[360];
    for (size_t i = 0u; i < 360u; i++) batch[i] = (int16_t)(i * 17u);
    expect_true(vd_pcm_ring_push(&ring, batch, 360u) == 360u, "pushed 360 samples");
    expect_true(vd_pcm_ring_encode_next(&ring, &enc, true, pkt) == VD_OK, "drained packet 0");
    expect_true(vd_pcm_ring_encode_next(&ring, &enc, true, pkt) == VD_OK, "drained packet 1");
    expect_true(vd_pcm_ring_available(&ring) == 40u, "40 residual samples remain");
    expect_true(vd_pcm_ring_encode_next(&ring, &enc, true, pkt) == VD_ERR_UNDERFLOW,
                "third drain underflows cleanly");

    /* Overflow accounting */
    int16_t huge[VD_PCM_RING_CAPACITY + 50u];
    memset(huge, 0, sizeof(huge));
    size_t written = vd_pcm_ring_push(&ring, huge, VD_PCM_RING_CAPACITY + 50u);
    expect_true(written == VD_PCM_RING_CAPACITY - 40u, "ring caps write at free space");
    expect_true(ring.dropped_samples == 90u, "dropped sample counter tracks exact overflow");
}

static void test_radial_dial_410x502_hysteresis_and_macros(void)
{
    vd_dial_state_t dial;
    vd_dial_init(&dial);

    /* Center tap stays inside deadzone -> not in ring */
    expect_true(!vd_dial_on_touch(&dial, (int16_t)VD_DIAL_CENTER_X, (int16_t)VD_DIAL_CENTER_Y, true),
                "deadzone tap ignored");
    expect_true(!dial.in_ring, "deadzone leaves in_ring false");

    /* 12 o'clock (top) -> sector 0 (PTT) */
    expect_true(vd_dial_on_touch(&dial, (int16_t)VD_DIAL_CENTER_X, (int16_t)(VD_DIAL_CENTER_Y - 120), true),
                "12 o'clock enters sector 0");
    expect_true(dial.in_ring && dial.active_sector == 0u, "sector 0 selected");

    /* Slight jitter just past 22.5 deg boundary (~25 deg) stays in sector 0 due to 6.5 deg hysteresis */
    int16_t jitter_x = (int16_t)(VD_DIAL_CENTER_X + 51);  /* atan2(51, 109) ~= 25.07 deg */
    int16_t jitter_y = (int16_t)(VD_DIAL_CENTER_Y - 109);
    expect_true(!vd_dial_on_touch(&dial, jitter_x, jitter_y, true),
                "boundary jitter suppressed by hysteresis");
    expect_true(dial.active_sector == 0u, "still in sector 0 under jitter");

    /* Deliberate move to 3 o'clock (right) -> sector 2 (PLAY/PAUSE, HID 0x00CD) */
    expect_true(vd_dial_on_touch(&dial, (int16_t)(VD_DIAL_CENTER_X + 125), (int16_t)VD_DIAL_CENTER_Y, true),
                "3 o'clock enters sector 2");
    expect_true(dial.active_sector == 2u, "sector 2 active");

    vd_macro_descriptor_t desc;
    expect_true(vd_dial_commit_macro(&dial, false, &desc) == VD_ERR_UNENCRYPTED,
                "unencrypted BLE link blocks macro commit");
    expect_true(vd_dial_commit_macro(&dial, true, &desc) == VD_OK,
                "encrypted BLE link commits macro");
    expect_true(desc.macro == VD_MACRO_PLAY_PAUSE && desc.hid_usage_consumer == 0x00CDu,
                "sector 2 maps to HID Play/Pause 0x00CD");

    /* Move back to 12 o'clock and toggle PTT latch */
    (void)vd_dial_on_touch(&dial, (int16_t)VD_DIAL_CENTER_X, (int16_t)(VD_DIAL_CENTER_Y - 120), true);
    expect_true(vd_dial_commit_macro(&dial, true, &desc) == VD_OK && dial.ptt_latched,
                "PTT macro latches active");
    expect_true(vd_dial_commit_macro(&dial, true, &desc) == VD_OK && !dial.ptt_latched,
                "second PTT commit unlatches");
}

int main(void)
{
    test_adpcm_roundtrip_and_encryption_gate();
    test_pcm_ring_and_frame_drain();
    test_radial_dial_410x502_hysteresis_and_macros();
    printf("test_voice_dial: %d/%d passed\n", s_tests - s_failed, s_tests);
    return s_failed == 0 ? 0 : 1;
}
