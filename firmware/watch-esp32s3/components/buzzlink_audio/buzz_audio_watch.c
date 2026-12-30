/*
 * Clean-room port adapted from scottli139/beecord buzz_audio.c (Apache-2.0).
 * Upstream: https://github.com/scottli139/beecord
 * Commit: f407dca5dfd3ce852f2738ce5d2544540c113ec1
 * SPDX-License-Identifier: Apache-2.0
 */
#include "buzz_audio_watch.h"

#include <math.h>
#include <stdlib.h>
#include <string.h>

void buzz_audio_fsm_init(buzz_audio_fsm_t *fsm)
{
    if (fsm == NULL) return;
    memset(fsm, 0, sizeof(*fsm));
    fsm->gain_db = BUZZ_MIC_GAIN_DEFAULT_DB;
}

bool buzz_audio_set_gain_db(buzz_audio_fsm_t *fsm, float db)
{
    if (fsm == NULL || !isfinite(db) || db < BUZZ_MIC_GAIN_MIN_DB || db > BUZZ_MIC_GAIN_MAX_DB) {
        return false;
    }
    float steps = floorf((db / BUZZ_MIC_GAIN_STEP_DB) + 0.5f);
    float snapped = steps * BUZZ_MIC_GAIN_STEP_DB;
    if (snapped > BUZZ_MIC_GAIN_MAX_DB) {
        snapped = BUZZ_MIC_GAIN_MAX_DB;
    }
    fsm->gain_db = snapped;
    return true;
}

void buzz_audio_acquire_for_start(buzz_audio_fsm_t *fsm)
{
    if (fsm == NULL) return;
    if (!fsm->hw_open) {
        fsm->hw_open = true;
        if (fsm->was_idle_closed) {
            fsm->was_idle_closed = false;
            fsm->idle_reopens++;
        }
    }
    fsm->hold_cnt++;
}

void buzz_audio_release_after_start(buzz_audio_fsm_t *fsm)
{
    if (fsm == NULL || fsm->hold_cnt == 0u) return;
    fsm->hold_cnt--;
}

bool buzz_audio_policy_mic_sync(buzz_audio_fsm_t *fsm, bool allow_idle_close,
                                bool reopen_closed, bool beep_busy)
{
    if (fsm == NULL) return false;
    if (allow_idle_close) {
        if (fsm->hw_open && fsm->hold_cnt == 0u && !beep_busy) {
            fsm->hw_open = false;
            fsm->was_idle_closed = true;
            fsm->idle_closes++;
            return true;
        }
        return false;
    }
    if (reopen_closed && !fsm->hw_open && fsm->was_idle_closed) {
        fsm->hw_open = true;
        fsm->was_idle_closed = false;
        fsm->idle_reopens++;
        return true;
    }
    return false;
}

size_t buzz_audio_push_pcm(buzz_audio_fsm_t *fsm, const int16_t *pcm, size_t count,
                           buzz_pcm_frame_cb_t cb, void *ctx)
{
    if (fsm == NULL || pcm == NULL || count == 0u) return 0u;
    size_t emitted = 0u;
    size_t idx = 0u;
    while (idx < count) {
        size_t space = BUZZ_AUDIO_FRAME_SAMPLES - fsm->frame_fill;
        size_t take = (count - idx) < space ? (count - idx) : space;
        memcpy(&fsm->frame_buf[fsm->frame_fill], &pcm[idx], take * sizeof(int16_t));
        fsm->frame_fill += take;
        idx += take;
        if (fsm->frame_fill == BUZZ_AUDIO_FRAME_SAMPLES) {
            fsm->frames_sliced++;
            emitted++;
            if (cb != NULL) {
                cb(fsm->frame_buf, ctx);
            }
            fsm->frame_fill = 0u;
        }
    }
    return emitted;
}

uint8_t buzz_audio_meter_level(const int16_t *pcm, size_t count)
{
    if (pcm == NULL || count == 0u) return 0u;
    double sum_sq = 0.0;
    int32_t peak = 0;
    for (size_t i = 0u; i < count; i++) {
        int32_t v = (int32_t)pcm[i];
        int32_t a = v < 0 ? -v : v;
        if (a > peak) peak = a;
        double norm = (double)v / 32768.0;
        sum_sq += norm * norm;
    }
    double rms = sqrt(sum_sq / (double)count);
    double peak_n = (double)peak / 32768.0;
    double score = (peak_n * 0.45 + rms * 2.2) * 100.0;
    if (score < 0.0) return 0u;
    if (score > 100.0) return 100u;
    return (uint8_t)(score + 0.5);
}
