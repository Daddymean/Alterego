/*
 * Portable ES7210/ES8311 capture lifecycle, gain rounding, 20ms Opus frame slicer,
 * and audio meter for Waveshare ESP32-S3-Touch-AMOLED-2.06.
 *
 * Clean-room port adapted from scottli139/beecord buzz_audio.c (Apache-2.0).
 * Upstream: https://github.com/scottli139/beecord
 * Commit: f407dca5dfd3ce852f2738ce5d2544540c113ec1
 * SPDX-License-Identifier: Apache-2.0
 */
#ifndef BUZZ_AUDIO_WATCH_H
#define BUZZ_AUDIO_WATCH_H

#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

#define BUZZ_AUDIO_SAMPLE_RATE    16000u
#define BUZZ_AUDIO_FRAME_SAMPLES  320u /* 20 ms at 16 kHz */
#define BUZZ_MIC_GAIN_MIN_DB      0.0f
#define BUZZ_MIC_GAIN_MAX_DB      37.5f
#define BUZZ_MIC_GAIN_STEP_DB     3.0f
#define BUZZ_MIC_GAIN_DEFAULT_DB  33.0f

typedef struct {
    bool hw_open;
    bool was_idle_closed;
    uint32_t hold_cnt;
    float gain_db;
    uint32_t idle_closes;
    uint32_t idle_reopens;
    uint32_t frames_sliced;
    int16_t frame_buf[BUZZ_AUDIO_FRAME_SAMPLES];
    size_t frame_fill;
} buzz_audio_fsm_t;

typedef void (*buzz_pcm_frame_cb_t)(const int16_t pcm[BUZZ_AUDIO_FRAME_SAMPLES], void *ctx);

void buzz_audio_fsm_init(buzz_audio_fsm_t *fsm);
bool buzz_audio_set_gain_db(buzz_audio_fsm_t *fsm, float db);
void buzz_audio_acquire_for_start(buzz_audio_fsm_t *fsm);
void buzz_audio_release_after_start(buzz_audio_fsm_t *fsm);
/* Returns true if hardware open/close state changed. */
bool buzz_audio_policy_mic_sync(buzz_audio_fsm_t *fsm, bool allow_idle_close,
                                bool reopen_closed, bool beep_busy);
size_t buzz_audio_push_pcm(buzz_audio_fsm_t *fsm, const int16_t *pcm, size_t count,
                           buzz_pcm_frame_cb_t cb, void *ctx);
uint8_t buzz_audio_meter_level(const int16_t *pcm, size_t count);

#ifdef __cplusplus
}
#endif

#endif /* BUZZ_AUDIO_WATCH_H */
