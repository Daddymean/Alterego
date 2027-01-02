/*
 * ESP-IDF bridge for live_peer on Waveshare ESP32-S3-Touch-AMOLED-2.06.
 * Disabled by default (CONFIG_COMPANION_WEBRTC_LIVE_PEER=n) to preserve the
 * BLE-only watch radio boundary (Decision 1). When enabled, binds live_peer
 * directly to buzzlink_audio + Apache-2.0 esphome/micro-opus (never
 * espressif/esp_audio_codec).
 *
 * SPDX-License-Identifier: Apache-2.0
 */
#include "live_peer.h"

#include "sdkconfig.h"

#if defined(CONFIG_COMPANION_WEBRTC_LIVE_PEER) && CONFIG_COMPANION_WEBRTC_LIVE_PEER

#include <string.h>

#include "buzz_opus_enc.h"
#include "esp_log.h"
#include "watch_board_pins.h"

static const char *TAG = "live_peer";

typedef struct {
    lp_peer_t peer;
    buzz_audio_fsm_t audio;
    buzz_opus_enc_t *opus;
} lp_esp_bridge_t;

static int esp_encode_opus(const int16_t pcm[BUZZ_AUDIO_FRAME_SAMPLES],
                           uint8_t *out, size_t cap, void *user_data)
{
    lp_esp_bridge_t *b = (lp_esp_bridge_t *)user_data;
    if (b == NULL || b->opus == NULL || cap > UINT32_MAX) {
        return -1;
    }
    return buzz_opus_enc_encode(b->opus, pcm, out, (uint32_t)cap);
}

bool lp_esp_is_enabled(void)
{
    return true;
}

lp_status_t lp_esp_bridge_init(lp_esp_bridge_t *b, lp_config_t *cfg)
{
    if (b == NULL || cfg == NULL) {
        return LP_ERR_NULL;
    }
    memset(b, 0, sizeof(*b));
    buzz_audio_fsm_init(&b->audio);
    b->opus = buzz_opus_enc_create(BUZZ_OPUS_DEFAULT_BITRATE, BUZZ_OPUS_DEFAULT_COMPLEXITY);
    if (b->opus == NULL) {
        return LP_ERR_ENCODE;
    }
    cfg->on_encode_opus = esp_encode_opus;
    cfg->user_data = b;
    lp_status_t st = lp_peer_init(&b->peer, cfg);
    if (st != LP_OK) {
        buzz_opus_enc_destroy(b->opus);
        b->opus = NULL;
        return st;
    }
#if defined(CONFIG_COMPANION_WEBRTC_ICE_TRACE) && CONFIG_COMPANION_WEBRTC_ICE_TRACE
    ESP_LOGI(TAG, "opt-in live_peer ready (2.06 I2S DIN=%d DOUT=%d PA=%d, ICE trace on)",
             WATCH_PIN_I2S_DIN, WATCH_PIN_I2S_DOUT, WATCH_PIN_PA_EN);
#else
    ESP_LOGI(TAG, "opt-in live_peer ready (2.06 I2S DIN=%d DOUT=%d PA=%d)",
             WATCH_PIN_I2S_DIN, WATCH_PIN_I2S_DOUT, WATCH_PIN_PA_EN);
#endif
    return LP_OK;
}

void lp_esp_bridge_deinit(lp_esp_bridge_t *b)
{
    if (b == NULL) {
        return;
    }
    lp_peer_close(&b->peer);
    if (b->opus != NULL) {
        buzz_opus_enc_destroy(b->opus);
        b->opus = NULL;
    }
}

#else

bool lp_esp_is_enabled(void)
{
    return false;
}

#endif
