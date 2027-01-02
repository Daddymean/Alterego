/*
 * Fixed-point Opus encoder wrapper using Apache-2.0 esphome/micro-opus.
 * Never links espressif/esp_audio_codec (Decision 2).
 *
 * Adapted from scottli139/beecord opus_enc.h (Apache-2.0).
 * Upstream: https://github.com/scottli139/beecord
 * Commit: f407dca5dfd3ce852f2738ce5d2544540c113ec1
 * SPDX-License-Identifier: Apache-2.0
 */
#ifndef BUZZ_OPUS_ENC_H
#define BUZZ_OPUS_ENC_H

#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

#define BUZZ_OPUS_SAMPLE_RATE       16000
#define BUZZ_OPUS_FRAME_SAMPLES     320
#define BUZZ_OPUS_DEFAULT_BITRATE   32000
#define BUZZ_OPUS_DEFAULT_COMPLEXITY 3
#define BUZZ_OPUS_MAX_PACKET_BYTES  400u

typedef struct buzz_opus_enc buzz_opus_enc_t;

buzz_opus_enc_t *buzz_opus_enc_create(int bitrate, int complexity);
int buzz_opus_enc_encode(buzz_opus_enc_t *enc, const int16_t *pcm320,
                         uint8_t *out, uint32_t cap);
void buzz_opus_enc_destroy(buzz_opus_enc_t *enc);

#ifdef __cplusplus
}
#endif

#endif /* BUZZ_OPUS_ENC_H */
