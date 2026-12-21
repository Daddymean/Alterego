/*
 * Wake-word engine interface for the companion watch (Phase 2 scaffold).
 *
 * Two backends, selected at compile time:
 *
 *  - "null" (default): never detects a wake word. No audio is captured.
 *  - "esp-sr" (CONFIG_COMPANION_WAKE_WORD_ESP_SR=y): ESP-Skainet's WakeNet engine,
 *    provided by the ESP-IDF managed component "espressif/esp-sr".
 *
 * LICENSE NOTE: esp-sr / ESP-Skainet are under the "ESPRESSIF MIT License", which
 * grants permission "for use on all ESPRESSIF SYSTEMS products" — a field-of-use
 * restriction, not plain MIT/Apache-2.0. The WakeNet libraries (libwakenet.a) and
 * model weights are prebuilt binaries. Therefore esp-sr is NOT declared as a
 * dependency of this project and nothing from it is vendored here. Enabling the
 * esp-sr backend requires Keith's license sign-off, then adding the managed
 * component reference manually. See README.md "License check".
 *
 * Privacy: audio is processed on the watch only. No audio leaves the watch; a
 * detection only produces a TAP event. Nothing is recorded or stored.
 *
 * SPDX-License-Identifier: Apache-2.0
 */
#include "sdkconfig.h"

#include "esp_log.h"

#include "companion_watch.h"

static const char *TAG = "companion_wake";

#if defined(CONFIG_COMPANION_WAKE_WORD_ESP_SR)

#include "esp_afe_sr_iface.h"
#include "esp_afe_sr_models.h"
#include "esp_wn_iface.h"
#include "esp_wn_models.h"
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
#include "model_path.h"

/*
 * Board audio capture (ES7210 dual-mic ADC over I2S, see README pinout) is not wired
 * in this scaffold. feed task below is a placeholder that must be connected to the
 * ES7210 capture path before the backend can detect anything.
 */
static companion_wake_cb_t s_cb;

int companion_wake_word_start(companion_wake_cb_t on_wake)
{
    s_cb = on_wake;
    srmodel_list_t *models = esp_srmodel_init("model");
    if (models == NULL) {
        ESP_LOGW(TAG, "no speech models partition found");
        return -1;
    }
    ESP_LOGI(TAG, "esp-sr backend present; microphone capture not wired yet");
    (void)s_cb;
    return -1; /* not functional until ES7210 capture is integrated */
}

const char *companion_wake_word_backend_name(void)
{
    return "esp-sr";
}

#else /* null backend */

int companion_wake_word_start(companion_wake_cb_t on_wake)
{
    (void)on_wake;
    ESP_LOGI(TAG, "wake word disabled (null backend)");
    return 0;
}

const char *companion_wake_word_backend_name(void)
{
    return "null";
}

#endif
