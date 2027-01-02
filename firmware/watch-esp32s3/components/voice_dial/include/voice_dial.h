/*
 * Portable IMA ADPCM BLE mic packet codec (0xA1, 160 samples -> 86 bytes),
 * zero-malloc SPSC PCM ring buffer, and 410x502 radial touch voice/macro dial
 * model for Waveshare ESP32-S3-Touch-AMOLED-2.06.
 *
 * Clean-room C11 adaptation from yuheng-66/esp32-voice-dial (MIT).
 * Upstream: https://github.com/yuheng-66/esp32-voice-dial
 * Commit: 6d0e17cd49ae1d8894da49268cd5fd93ab81a9a8
 *
 * Hardware & license boundaries:
 * - Uses verified Waveshare 2.06 dimensions/pins from watch_board_pins.h only
 *   (410x502 CO5300 QSPI, FT3168/CST816S touch INT=38/RST=9, I2S ES7210/ES8311);
 *   zero 1.75" board pinouts copied.
 * - Excludes SpaceMonoVlw.h / assets/fonts (SIL OFL 1.1).
 * - All BLE mic packets and HID macro emissions require ble_link_encrypted == true.
 *
 * SPDX-License-Identifier: MIT
 */
#ifndef VOICE_DIAL_H
#define VOICE_DIAL_H

#include "watch_board_pins.h"

#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

#define VD_ADPCM_MAGIC        0xA1u
#define VD_ADPCM_SAMPLES      160u  /* 10 ms @ 16 kHz mono */
#define VD_ADPCM_HEADER_BYTES 6u    /* [magic, seq_lo, seq_hi, step_idx, pred_lo, pred_hi] */
#define VD_ADPCM_DATA_BYTES   80u   /* 160 4-bit IMA ADPCM nibbles */
#define VD_ADPCM_PACKET_BYTES 86u

#define VD_PCM_RING_CAPACITY  1024u /* Must be power of two (>= 6 * 160 samples) */
#define VD_DIAL_SECTOR_COUNT  8u

/* Default radial touch geometry centered on Waveshare 2.06 (410x502) */
#define VD_DIAL_CENTER_X      (WATCH_LCD_W / 2)
#define VD_DIAL_CENTER_Y      (WATCH_LCD_H / 2 + 12)
#define VD_DIAL_DEADZONE_PX   46
#define VD_DIAL_OUTER_PX      188

typedef enum {
    VD_OK = 0,
    VD_ERR_ARG = -1,
    VD_ERR_UNENCRYPTED = -2,
    VD_ERR_BAD_PACKET = -3,
    VD_ERR_UNDERFLOW = -4,
} vd_status_t;

typedef enum {
    VD_MACRO_PUSH_TO_TALK = 0,
    VD_MACRO_MUTE_MIC = 1,
    VD_MACRO_PLAY_PAUSE = 2,
    VD_MACRO_NEXT_TRACK = 3,
    VD_MACRO_VOL_UP = 4,
    VD_MACRO_BOOKMARK = 5,
    VD_MACRO_VOL_DOWN = 6,
    VD_MACRO_PREV_TRACK = 7,
} vd_macro_id_t;

typedef struct {
    int32_t predictor;
    int32_t step_index;
    uint16_t next_seq;
} vd_adpcm_state_t;

typedef struct {
    int16_t samples[VD_PCM_RING_CAPACITY];
    size_t head;
    size_t tail;
    size_t count;
    uint32_t dropped_samples;
} vd_pcm_ring_t;

typedef struct {
    bool touching;
    bool in_ring;
    uint8_t active_sector;      /* 0..7 */
    uint8_t confirmed_sector;   /* last committed macro */
    bool ptt_latched;
    uint32_t commit_count;
    float last_angle_deg;       /* [0, 360), 0 = top (12 o'clock), clockwise */
} vd_dial_state_t;

typedef struct {
    vd_macro_id_t macro;
    uint16_t hid_usage_consumer; /* USB HID Consumer Page (0x0C) usage, or 0 for internal watch PTT/bookmark */
    const char *short_label;
} vd_macro_descriptor_t;

void vd_adpcm_init(vd_adpcm_state_t *st);
uint8_t vd_adpcm_encode_sample(int16_t pcm, vd_adpcm_state_t *st);
int16_t vd_adpcm_decode_nibble(uint8_t code, vd_adpcm_state_t *st);

vd_status_t vd_adpcm_encode_packet(vd_adpcm_state_t *st,
                                   const int16_t pcm[VD_ADPCM_SAMPLES],
                                   bool ble_link_encrypted,
                                   uint8_t out_pkt[VD_ADPCM_PACKET_BYTES]);

vd_status_t vd_adpcm_decode_packet(const uint8_t pkt[VD_ADPCM_PACKET_BYTES],
                                   size_t pkt_len,
                                   bool ble_link_encrypted,
                                   uint16_t *out_seq,
                                   int16_t out_pcm[VD_ADPCM_SAMPLES]);

void vd_pcm_ring_init(vd_pcm_ring_t *ring);
size_t vd_pcm_ring_available(const vd_pcm_ring_t *ring);
size_t vd_pcm_ring_free_space(const vd_pcm_ring_t *ring);
size_t vd_pcm_ring_push(vd_pcm_ring_t *ring, const int16_t *src, size_t count);
size_t vd_pcm_ring_pop(vd_pcm_ring_t *ring, int16_t *dst, size_t count);
vd_status_t vd_pcm_ring_encode_next(vd_pcm_ring_t *ring,
                                    vd_adpcm_state_t *enc,
                                    bool ble_link_encrypted,
                                    uint8_t out_pkt[VD_ADPCM_PACKET_BYTES]);

void vd_dial_init(vd_dial_state_t *dial);
bool vd_dial_on_touch(vd_dial_state_t *dial, int16_t touch_x, int16_t touch_y, bool pressed);
vd_status_t vd_dial_commit_macro(vd_dial_state_t *dial,
                                 bool ble_link_encrypted,
                                 vd_macro_descriptor_t *out_desc);
const vd_macro_descriptor_t *vd_macro_describe(uint8_t sector);

#ifdef __cplusplus
}
#endif

#endif /* VOICE_DIAL_H */
