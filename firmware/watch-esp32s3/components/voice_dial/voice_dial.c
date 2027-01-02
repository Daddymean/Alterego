/*
 * Portable IMA ADPCM BLE mic packet codec, SPSC PCM ring, and 410x502 radial
 * touch voice/macro dial for Waveshare ESP32-S3-Touch-AMOLED-2.06.
 *
 * Clean-room C11 adaptation from yuheng-66/esp32-voice-dial (MIT).
 * Upstream: https://github.com/yuheng-66/esp32-voice-dial
 * Commit: 6d0e17cd49ae1d8894da49268cd5fd93ab81a9a8
 *
 * SPDX-License-Identifier: MIT
 */
#include "voice_dial.h"

#include <math.h>
#include <string.h>

#define VD_PI          3.14159265358979323846f
#define VD_HYST_DEG    6.5f

static const int16_t k_ima_step_table[89] = {
    7, 8, 9, 10, 11, 12, 13, 14, 16, 17, 19, 21, 23, 25, 28, 31,
    34, 37, 41, 45, 50, 55, 60, 66, 73, 80, 88, 97, 107, 118,
    130, 143, 157, 173, 190, 209, 230, 253, 279, 307, 337, 371,
    408, 449, 494, 544, 598, 658, 724, 796, 876, 963, 1060, 1166,
    1282, 1411, 1552, 1707, 1878, 2066, 2272, 2499, 2749, 3024,
    3327, 3660, 4026, 4428, 4871, 5358, 5894, 6484, 7132, 7845,
    8630, 9493, 10442, 11487, 12635, 13899, 15289, 16818, 18500,
    20350, 22385, 24623, 27086, 29794, 32767
};

static const int8_t k_ima_index_adjust[8] = {
    -1, -1, -1, -1, 2, 4, 6, 8
};

static const vd_macro_descriptor_t k_macro_table[VD_DIAL_SECTOR_COUNT] = {
    { VD_MACRO_PUSH_TO_TALK, 0x0000u, "PTT"  },
    { VD_MACRO_MUTE_MIC,     0x00E2u, "MUTE" },
    { VD_MACRO_PLAY_PAUSE,   0x00CDu, "PLAY" },
    { VD_MACRO_NEXT_TRACK,   0x00B5u, "NEXT" },
    { VD_MACRO_VOL_UP,       0x00E9u, "VOL+" },
    { VD_MACRO_BOOKMARK,     0x0000u, "MARK" },
    { VD_MACRO_VOL_DOWN,     0x00EAu, "VOL-" },
    { VD_MACRO_PREV_TRACK,   0x00B6u, "PREV" },
};

static int32_t clamp_i32(int32_t v, int32_t lo, int32_t hi)
{
    return v < lo ? lo : (v > hi ? hi : v);
}

void vd_adpcm_init(vd_adpcm_state_t *st)
{
    if (!st) return;
    st->predictor = 0;
    st->step_index = 0;
    st->next_seq = 0u;
}

uint8_t vd_adpcm_encode_sample(int16_t pcm, vd_adpcm_state_t *st)
{
    if (!st) return 0u;
    int32_t idx = clamp_i32(st->step_index, 0, 88);
    int32_t step = (int32_t)k_ima_step_table[idx];
    int32_t diff = (int32_t)pcm - st->predictor;
    uint8_t code = 0u;
    if (diff < 0) {
        code = 8u;
        diff = -diff;
    }

    int32_t delta = step >> 3;
    if (diff >= step) {
        code = (uint8_t)(code | 4u);
        diff -= step;
        delta += step;
    }
    int32_t half = step >> 1;
    if (diff >= half) {
        code = (uint8_t)(code | 2u);
        diff -= half;
        delta += half;
    }
    int32_t quarter = step >> 2;
    if (diff >= quarter) {
        code = (uint8_t)(code | 1u);
        delta += quarter;
    }

    int32_t next_pred = st->predictor + ((code & 8u) != 0u ? -delta : delta);
    st->predictor = clamp_i32(next_pred, -32768, 32767);
    st->step_index = clamp_i32(idx + (int32_t)k_ima_index_adjust[code & 7u], 0, 88);
    return (uint8_t)(code & 0x0Fu);
}

int16_t vd_adpcm_decode_nibble(uint8_t code, vd_adpcm_state_t *st)
{
    if (!st) return 0;
    int32_t idx = clamp_i32(st->step_index, 0, 88);
    int32_t step = (int32_t)k_ima_step_table[idx];
    int32_t delta = step >> 3;
    if ((code & 4u) != 0u) delta += step;
    if ((code & 2u) != 0u) delta += (step >> 1);
    if ((code & 1u) != 0u) delta += (step >> 2);

    int32_t next_pred = st->predictor + ((code & 8u) != 0u ? -delta : delta);
    st->predictor = clamp_i32(next_pred, -32768, 32767);
    st->step_index = clamp_i32(idx + (int32_t)k_ima_index_adjust[code & 7u], 0, 88);
    return (int16_t)st->predictor;
}

vd_status_t vd_adpcm_encode_packet(vd_adpcm_state_t *st,
                                   const int16_t pcm[VD_ADPCM_SAMPLES],
                                   bool ble_link_encrypted,
                                   uint8_t out_pkt[VD_ADPCM_PACKET_BYTES])
{
    if (!st || !pcm || !out_pkt) return VD_ERR_ARG;
    if (!ble_link_encrypted) return VD_ERR_UNENCRYPTED;

    st->step_index = clamp_i32(st->step_index, 0, 88);
    st->predictor = clamp_i32(st->predictor, -32768, 32767);

    uint16_t seq = st->next_seq;
    st->next_seq = (uint16_t)(seq + 1u);
    uint16_t pred_u16 = (uint16_t)((int16_t)st->predictor);

    out_pkt[0] = VD_ADPCM_MAGIC;
    out_pkt[1] = (uint8_t)(seq & 0xFFu);
    out_pkt[2] = (uint8_t)((seq >> 8) & 0xFFu);
    out_pkt[3] = (uint8_t)st->step_index;
    out_pkt[4] = (uint8_t)(pred_u16 & 0xFFu);
    out_pkt[5] = (uint8_t)((pred_u16 >> 8) & 0xFFu);

    for (size_t i = 0u; i < VD_ADPCM_DATA_BYTES; i++) {
        uint8_t lo = vd_adpcm_encode_sample(pcm[i * 2u], st);
        uint8_t hi = vd_adpcm_encode_sample(pcm[i * 2u + 1u], st);
        out_pkt[VD_ADPCM_HEADER_BYTES + i] = (uint8_t)(((uint32_t)hi << 4u) | ((uint32_t)lo & 0x0Fu));
    }
    return VD_OK;
}

vd_status_t vd_adpcm_decode_packet(const uint8_t pkt[VD_ADPCM_PACKET_BYTES],
                                   size_t pkt_len,
                                   bool ble_link_encrypted,
                                   uint16_t *out_seq,
                                   int16_t out_pcm[VD_ADPCM_SAMPLES])
{
    if (!pkt || !out_pcm) return VD_ERR_ARG;
    if (!ble_link_encrypted) return VD_ERR_UNENCRYPTED;
    if (pkt_len != VD_ADPCM_PACKET_BYTES || pkt[0] != VD_ADPCM_MAGIC || pkt[3] > 88u) {
        return VD_ERR_BAD_PACKET;
    }

    uint16_t seq = (uint16_t)((uint16_t)pkt[1] | (uint16_t)((uint16_t)pkt[2] << 8));
    uint16_t pred_u16 = (uint16_t)((uint16_t)pkt[4] | (uint16_t)((uint16_t)pkt[5] << 8));
    if (out_seq) *out_seq = seq;

    vd_adpcm_state_t dec;
    dec.predictor = (int32_t)((int16_t)pred_u16);
    dec.step_index = (int32_t)pkt[3];
    dec.next_seq = seq;

    for (size_t i = 0u; i < VD_ADPCM_DATA_BYTES; i++) {
        uint8_t packed = pkt[VD_ADPCM_HEADER_BYTES + i];
        out_pcm[i * 2u] = vd_adpcm_decode_nibble((uint8_t)(packed & 0x0Fu), &dec);
        out_pcm[i * 2u + 1u] = vd_adpcm_decode_nibble((uint8_t)((packed >> 4) & 0x0Fu), &dec);
    }
    return VD_OK;
}

void vd_pcm_ring_init(vd_pcm_ring_t *ring)
{
    if (!ring) return;
    memset(ring, 0, sizeof(*ring));
}

size_t vd_pcm_ring_available(const vd_pcm_ring_t *ring)
{
    return ring ? ring->count : 0u;
}

size_t vd_pcm_ring_free_space(const vd_pcm_ring_t *ring)
{
    return ring ? (VD_PCM_RING_CAPACITY - ring->count) : 0u;
}

size_t vd_pcm_ring_push(vd_pcm_ring_t *ring, const int16_t *src, size_t count)
{
    if (!ring || (!src && count > 0u)) return 0u;
    size_t free_n = VD_PCM_RING_CAPACITY - ring->count;
    size_t to_write = count < free_n ? count : free_n;
    if (count > to_write) {
        ring->dropped_samples += (uint32_t)(count - to_write);
    }
    for (size_t i = 0u; i < to_write; i++) {
        ring->samples[ring->head] = src[i];
        ring->head = (ring->head + 1u) & (VD_PCM_RING_CAPACITY - 1u);
    }
    ring->count += to_write;
    return to_write;
}

size_t vd_pcm_ring_pop(vd_pcm_ring_t *ring, int16_t *dst, size_t count)
{
    if (!ring || (!dst && count > 0u)) return 0u;
    size_t to_read = count < ring->count ? count : ring->count;
    for (size_t i = 0u; i < to_read; i++) {
        dst[i] = ring->samples[ring->tail];
        ring->tail = (ring->tail + 1u) & (VD_PCM_RING_CAPACITY - 1u);
    }
    ring->count -= to_read;
    return to_read;
}

vd_status_t vd_pcm_ring_encode_next(vd_pcm_ring_t *ring,
                                    vd_adpcm_state_t *enc,
                                    bool ble_link_encrypted,
                                    uint8_t out_pkt[VD_ADPCM_PACKET_BYTES])
{
    if (!ring || !enc || !out_pkt) return VD_ERR_ARG;
    if (!ble_link_encrypted) return VD_ERR_UNENCRYPTED;
    if (ring->count < VD_ADPCM_SAMPLES) return VD_ERR_UNDERFLOW;

    int16_t frame[VD_ADPCM_SAMPLES];
    (void)vd_pcm_ring_pop(ring, frame, VD_ADPCM_SAMPLES);
    return vd_adpcm_encode_packet(enc, frame, true, out_pkt);
}

void vd_dial_init(vd_dial_state_t *dial)
{
    if (!dial) return;
    memset(dial, 0, sizeof(*dial));
}

static float angular_diff_deg(float a, float b)
{
    float d = fabsf(a - b);
    return d > 180.0f ? (360.0f - d) : d;
}

bool vd_dial_on_touch(vd_dial_state_t *dial, int16_t touch_x, int16_t touch_y, bool pressed)
{
    if (!dial) return false;
    if (!pressed) {
        dial->touching = false;
        return false;
    }

    bool was_in_ring = dial->in_ring;
    uint8_t prev_sector = dial->active_sector;
    dial->touching = true;

    float dx = (float)touch_x - (float)VD_DIAL_CENTER_X;
    float dy = (float)touch_y - (float)VD_DIAL_CENTER_Y;
    float dist = sqrtf(dx * dx + dy * dy);
    if (dist < (float)VD_DIAL_DEADZONE_PX || dist > (float)VD_DIAL_OUTER_PX) {
        dial->in_ring = false;
        return false;
    }

    /* 0 deg at 12 o'clock (dx=0, dy<0), increasing clockwise over [0, 360). */
    float deg = atan2f(dx, -dy) * (180.0f / VD_PI);
    if (deg < 0.0f) deg += 360.0f;
    dial->last_angle_deg = deg;

    float sector_span = 360.0f / (float)VD_DIAL_SECTOR_COUNT; /* 45 deg */
    uint8_t candidate = (uint8_t)(((uint32_t)((deg + sector_span * 0.5f) / sector_span)) % VD_DIAL_SECTOR_COUNT);

    if (was_in_ring && candidate != prev_sector) {
        float prev_center = (float)prev_sector * sector_span;
        float max_stay = sector_span * 0.5f + VD_HYST_DEG;
        if (angular_diff_deg(deg, prev_center) <= max_stay) {
            candidate = prev_sector;
        }
    }

    dial->in_ring = true;
    dial->active_sector = candidate;
    return (!was_in_ring) || (candidate != prev_sector);
}

const vd_macro_descriptor_t *vd_macro_describe(uint8_t sector)
{
    return &k_macro_table[sector % VD_DIAL_SECTOR_COUNT];
}

vd_status_t vd_dial_commit_macro(vd_dial_state_t *dial,
                                 bool ble_link_encrypted,
                                 vd_macro_descriptor_t *out_desc)
{
    if (!dial) return VD_ERR_ARG;
    if (!ble_link_encrypted) return VD_ERR_UNENCRYPTED;
    if (!dial->in_ring) return VD_ERR_ARG;

    uint8_t sec = (uint8_t)(dial->active_sector % VD_DIAL_SECTOR_COUNT);
    dial->confirmed_sector = sec;
    dial->commit_count += 1u;
    if (sec == (uint8_t)VD_MACRO_PUSH_TO_TALK) {
        dial->ptt_latched = !dial->ptt_latched;
    }
    if (out_desc) {
        *out_desc = k_macro_table[sec];
    }
    return VD_OK;
}
