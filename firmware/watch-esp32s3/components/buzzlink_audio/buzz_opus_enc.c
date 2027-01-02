/*
 * Fixed-point Opus encoder wrapper backed by Apache-2.0 esphome/micro-opus.
 * Adapted from scottli139/beecord opus_enc.c (Apache-2.0).
 * SPDX-License-Identifier: Apache-2.0
 */
#include "buzz_opus_enc.h"

#include <stddef.h>
#include <stdlib.h>

#include <opus.h>

#include "buzz_proto.h"

struct buzz_opus_enc {
    OpusEncoder *enc;
};

buzz_opus_enc_t *buzz_opus_enc_create(int bitrate, int complexity)
{
    int err = OPUS_OK;
    OpusEncoder *e = opus_encoder_create(BUZZ_OPUS_SAMPLE_RATE, 1, OPUS_APPLICATION_AUDIO, &err);
    if (e == NULL || err != OPUS_OK) {
        if (e != NULL) opus_encoder_destroy(e);
        return NULL;
    }
    if (opus_encoder_ctl(e, OPUS_SET_BITRATE(bitrate)) != OPUS_OK ||
        opus_encoder_ctl(e, OPUS_SET_COMPLEXITY(complexity)) != OPUS_OK) {
        opus_encoder_destroy(e);
        return NULL;
    }
    buzz_opus_enc_t *h = (buzz_opus_enc_t *)malloc(sizeof(*h));
    if (h == NULL) {
        opus_encoder_destroy(e);
        return NULL;
    }
    h->enc = e;
    return h;
}

int buzz_opus_enc_encode(buzz_opus_enc_t *enc, const int16_t *pcm320,
                         uint8_t *out, uint32_t cap)
{
    if (enc == NULL || pcm320 == NULL || out == NULL) {
        return BUZZ_ERR_NULL;
    }
    if (cap < BUZZ_OPUS_MAX_PACKET_BYTES) {
        return BUZZ_ERR_SIZE;
    }
    int n = opus_encode(enc->enc, pcm320, BUZZ_OPUS_FRAME_SAMPLES, out, (opus_int32)cap);
    return n < 0 ? BUZZ_ERR_ARG : n;
}

void buzz_opus_enc_destroy(buzz_opus_enc_t *enc)
{
    if (enc == NULL) return;
    opus_encoder_destroy(enc->enc);
    free(enc);
}
