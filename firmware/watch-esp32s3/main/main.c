/*
 * Companion Protocol v1 — Phase 2 watch firmware scaffold.
 * Target: Waveshare ESP32-S3-Touch-AMOLED-2.06.
 *
 * The watch is a thin terminal: it sends TAP / CANCEL / ACK events to the phone
 * (the authority) and never reads or writes memory or chat history.
 *
 * Scope cuts: no Lua VM on the watch, no copyleft dependencies, no cloud endpoints.
 *
 * SPDX-License-Identifier: Apache-2.0
 */
#include <string.h>

#include "esp_log.h"
#include "esp_random.h"
#include "esp_timer.h"
#include "freertos/FreeRTOS.h"
#include "freertos/queue.h"
#include "freertos/task.h"
#include "nvs.h"
#include "nvs_flash.h"

#include <sys/time.h>

#include "companion_protocol.h"
#include "companion_watch.h"

static const char *TAG = "companion_main";

#define NVS_NAMESPACE "companion"
#define NVS_KEY_EPOCH "epoch"
#define NVS_KEY_DEVICE "devid"

typedef struct {
    companion_input_t input;
} companion_input_event_t;

static QueueHandle_t s_input_queue;
static cp_watch_state_t s_state;
static nvs_handle_t s_nvs;
static portMUX_TYPE s_state_lock = portMUX_INITIALIZER_UNLOCKED;

/* Loads or creates the pairing-scoped random device id ([A-Za-z0-9], 16 chars). */
static void load_or_create_device_id(char out[CP_MAX_DEVICE_ID_LEN + 1])
{
    static const char alphabet[] = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789";
    size_t len = CP_MAX_DEVICE_ID_LEN + 1;
    if (nvs_get_str(s_nvs, NVS_KEY_DEVICE, out, &len) == ESP_OK && cp_is_valid_device_id(out)) {
        return;
    }
    for (int i = 0; i < 16; i++) {
        out[i] = alphabet[esp_random() % (sizeof(alphabet) - 1)];
    }
    out[16] = '\0';
    nvs_set_str(s_nvs, NVS_KEY_DEVICE, out);
    nvs_commit(s_nvs);
}

static void persist_epoch(uint32_t epoch)
{
    nvs_set_u32(s_nvs, NVS_KEY_EPOCH, epoch);
    nvs_commit(s_nvs);
}

/* Sender wall-clock epoch ms. 0 until the RTC/phone sets time; past timestamps are
 * accepted by the phone, which only rejects timestamps > 2 s in the future. */
static int64_t wall_clock_ms(void)
{
    struct timeval tv;
    gettimeofday(&tv, NULL);
    int64_t ms = (int64_t)tv.tv_sec * 1000 + tv.tv_usec / 1000;
    /* Before time is set the clock starts near 1970; send 0 rather than a stale value. */
    return ms < 1600000000000LL ? 0 : ms;
}

bool companion_watch_send(cp_action_type_t type, const char *tap_target, uint32_t acked_seq)
{
    cp_envelope_t env;
    uint8_t json[CP_MAX_ENCODED_ENVELOPE_BYTES];
    size_t json_len = 0;
    uint8_t frame_id;

    memset(&env, 0, sizeof(env));
    portENTER_CRITICAL(&s_state_lock);
    cp_status_t st = cp_watch_state_next_seq(&s_state, &env.seq);
    frame_id = cp_watch_state_next_frame_id(&s_state);
    env.epoch = s_state.epoch;
    portEXIT_CRITICAL(&s_state_lock);
    if (st != CP_OK) {
        ESP_LOGW(TAG, "sequence unavailable: %s", cp_status_str(st));
        return false;
    }
    env.device_id = s_state.device_id;
    env.timestamp_ms = wall_clock_ms();
    env.ttl_ms = COMPANION_DEFAULT_TTL_MS;
    env.type = type;
    env.tap_target = type == CP_ACTION_TAP ? tap_target : NULL;
    env.ack_acked_seq = acked_seq;

    st = cp_encode_envelope(&env, json, sizeof(json), &json_len);
    if (st != CP_OK) {
        ESP_LOGW(TAG, "encode failed: %s", cp_status_str(st));
        return false;
    }
    if (!companion_ble_link_ready()) {
        ESP_LOGI(TAG, "link not ready; event dropped");
        return false;
    }

    cp_chunker_t chunker;
    st = cp_chunker_init(&chunker, json, json_len, frame_id, companion_ble_link_mtu());
    if (st != CP_OK) {
        ESP_LOGW(TAG, "framing failed: %s", cp_status_str(st));
        return false;
    }
    uint8_t packet[CP_MAX_PACKET_BYTES];
    size_t packet_len = 0;
    while (cp_chunker_next(&chunker, packet, sizeof(packet), &packet_len) == CP_OK) {
        if (companion_ble_notify(packet, (uint16_t)packet_len) != 0) {
            ESP_LOGW(TAG, "notify failed");
            return false;
        }
    }
    return true;
}

static void on_wake_word(void)
{
    companion_input_event_t ev = {.input = COMPANION_INPUT_WAKE_WORD};
    if (s_input_queue != NULL) {
        xQueueSend(s_input_queue, &ev, 0);
    }
}

/* Input task: serialises event creation. Touch/button drivers will post here later. */
static void input_task(void *arg)
{
    (void)arg;
    companion_input_event_t ev;
    for (;;) {
        if (xQueueReceive(s_input_queue, &ev, portMAX_DELAY) != pdTRUE) {
            continue;
        }
        switch (ev.input) {
        case COMPANION_INPUT_TAP:
            companion_watch_send(CP_ACTION_TAP, NULL, 0);
            break;
        case COMPANION_INPUT_BARGE_IN:
            companion_watch_send(CP_ACTION_CANCEL, NULL, 0);
            break;
        case COMPANION_INPUT_WAKE_WORD:
            companion_watch_send(CP_ACTION_TAP, "wake", 0);
            break;
        }
    }
}

void app_main(void)
{
    esp_err_t err = nvs_flash_init();
    if (err == ESP_ERR_NVS_NO_FREE_PAGES || err == ESP_ERR_NVS_NEW_VERSION_FOUND) {
        ESP_ERROR_CHECK(nvs_flash_erase());
        err = nvs_flash_init();
    }
    ESP_ERROR_CHECK(err);
    ESP_ERROR_CHECK(nvs_open(NVS_NAMESPACE, NVS_READWRITE, &s_nvs));

    char device_id[CP_MAX_DEVICE_ID_LEN + 1] = {0};
    load_or_create_device_id(device_id);

    uint32_t persisted_epoch = 0;
    nvs_get_u32(s_nvs, NVS_KEY_EPOCH, &persisted_epoch);
    cp_status_t st = cp_watch_state_boot(&s_state, device_id, persisted_epoch);
    if (st != CP_OK) {
        ESP_LOGE(TAG, "epoch state failed: %s", cp_status_str(st));
        return;
    }
    persist_epoch(s_state.epoch);
    ESP_LOGI(TAG, "companion watch boot, epoch %lu", (unsigned long)s_state.epoch);

    s_input_queue = xQueueCreate(8, sizeof(companion_input_event_t));
    xTaskCreate(input_task, "companion_input", 4096, NULL, 5, NULL);

    if (companion_ble_start() != 0) {
        ESP_LOGE(TAG, "BLE start failed");
    }
    if (companion_wake_word_start(on_wake_word) != 0) {
        ESP_LOGW(TAG, "wake word backend '%s' unavailable", companion_wake_word_backend_name());
    }
}
