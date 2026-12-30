/*
 * Waveshare ESP32-S3-Touch-AMOLED-2.06 I2S duplex & NS4150B PA wiring
 * (ES8311 playback 0x18 + ES7210 dual mic capture 0x40 on shared I2C SDA=15/SCL=14).
 * Zero espressif/esp_audio_codec dependency (Decision 2).
 *
 * SPDX-License-Identifier: Apache-2.0
 */
#include "buzz_audio_watch.h"
#include "watch_board_pins.h"

#include "driver/gpio.h"
#include "driver/i2c_master.h"
#include "driver/i2s_std.h"
#include "esp_check.h"
#include "esp_log.h"

static const char *TAG = "buzz_audio_esp";

static i2s_chan_handle_t s_tx_chan;
static i2s_chan_handle_t s_rx_chan;
static bool s_i2s_ready;

esp_err_t buzz_audio_esp_init_pa(void)
{
    const gpio_config_t cfg = {
        .pin_bit_mask = (1ULL << WATCH_PIN_PA_EN),
        .mode = GPIO_MODE_OUTPUT,
        .pull_up_en = GPIO_PULLUP_DISABLE,
        .pull_down_en = GPIO_PULLDOWN_ENABLE,
        .intr_type = GPIO_INTR_DISABLE,
    };
    ESP_RETURN_ON_ERROR(gpio_config(&cfg), TAG, "pa gpio config");
    /* Keep NS4150B muted by default until playback is explicitly enabled. */
    return gpio_set_level(WATCH_PIN_PA_EN, 0);
}

esp_err_t buzz_audio_esp_set_pa_enabled(bool enabled)
{
    return gpio_set_level(WATCH_PIN_PA_EN, enabled ? 1 : 0);
}

esp_err_t buzz_audio_esp_probe_codecs(i2c_master_bus_handle_t bus, bool *es8311_ok, bool *es7210_ok)
{
    if (bus == NULL) return ESP_ERR_INVALID_ARG;
    esp_err_t r8311 = i2c_master_probe(bus, WATCH_I2C_ADDR_ES8311, 100);
    esp_err_t r7210 = i2c_master_probe(bus, WATCH_I2C_ADDR_ES7210, 100);
    if (es8311_ok != NULL) *es8311_ok = (r8311 == ESP_OK);
    if (es7210_ok != NULL) *es7210_ok = (r7210 == ESP_OK);
    return ESP_OK;
}

esp_err_t buzz_audio_esp_init_i2s_duplex(void)
{
    if (s_i2s_ready) return ESP_OK;
    ESP_RETURN_ON_ERROR(buzz_audio_esp_init_pa(), TAG, "pa init");

    i2s_chan_config_t chan_cfg = I2S_CHANNEL_DEFAULT_CONFIG(I2S_NUM_0, I2S_ROLE_MASTER);
    ESP_RETURN_ON_ERROR(i2s_new_channel(&chan_cfg, &s_tx_chan, &s_rx_chan), TAG, "i2s new channel");

    i2s_std_config_t std_cfg = {
        .clk_cfg = I2S_STD_CLK_DEFAULT_CONFIG(BUZZ_AUDIO_SAMPLE_RATE),
        .slot_cfg = I2S_STD_PHILIPS_SLOT_DEFAULT_CONFIG(I2S_DATA_BIT_WIDTH_16BIT, I2S_SLOT_MODE_MONO),
        .gpio_cfg = {
            .mclk = WATCH_PIN_I2S_MCLK,
            .bclk = WATCH_PIN_I2S_BCLK,
            .ws = WATCH_PIN_I2S_LRCK,
            .dout = WATCH_PIN_I2S_DOUT,
            .din = WATCH_PIN_I2S_DIN,
            .invert_flags = {
                .mclk_inv = false,
                .bclk_inv = false,
                .ws_inv = false,
            },
        },
    };
    ESP_RETURN_ON_ERROR(i2s_channel_init_std_mode(s_tx_chan, &std_cfg), TAG, "i2s tx init");
    ESP_RETURN_ON_ERROR(i2s_channel_init_std_mode(s_rx_chan, &std_cfg), TAG, "i2s rx init");
    s_i2s_ready = true;
    return ESP_OK;
}

esp_err_t buzz_audio_esp_read_pcm(int16_t *out, size_t sample_count, size_t *samples_read, uint32_t timeout_ms)
{
    if (!s_i2s_ready || out == NULL || samples_read == NULL) return ESP_ERR_INVALID_STATE;
    size_t bytes_read = 0;
    esp_err_t err = i2s_channel_read(s_rx_chan, out, sample_count * sizeof(int16_t), &bytes_read, timeout_ms);
    *samples_read = bytes_read / sizeof(int16_t);
    return err;
}
