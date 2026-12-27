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
#include "driver/gpio.h"
#include "freertos/FreeRTOS.h"
#include "freertos/queue.h"
#include "freertos/semphr.h"
#include "freertos/task.h"
#include "nvs.h"
#include "nvs_flash.h"

#include <sys/time.h>

#include "companion_protocol.h"
#include "companion_downlink.h"
#include "companion_watch.h"

static const char *TAG = "companion_main";

#define NVS_NAMESPACE "companion"
#define NVS_KEY_EPOCH "epoch"
#define NVS_KEY_DEVICE "devid"
#define NVS_KEY_SCOPE_PENDING "scope_pending"

typedef struct {
    companion_input_t input;
} companion_input_event_t;

static QueueHandle_t s_input_queue;
static cp_watch_state_t s_state;
static nvs_handle_t s_nvs;
static bool s_scope_ready; /* guarded by s_send_lock after boot */
static SemaphoreHandle_t s_send_lock; /* serialises whole sends: seq, chunking, notify */

/* Generates a pairing-scoped random device id ([A-Za-z0-9], 16 chars), without modulo bias. */
static void generate_device_id(char out[CP_MAX_DEVICE_ID_LEN + 1])
{
    static const char alphabet[] = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789";
    const uint32_t n = sizeof(alphabet) - 1;          /* 62 */
    const uint32_t limit = (256u / n) * n;            /* reject bytes that would bias */
    for (int i = 0; i < 16; i++) {
        uint32_t r;
        do {
            r = esp_random() & 0xFFu;
        } while (r >= limit);
        out[i] = alphabet[r % n];
    }
    out[16] = '\0';
}

static bool persist_device_id(const char *id)
{
    esp_err_t err = nvs_set_str(s_nvs, NVS_KEY_DEVICE, id);
    if (err == ESP_OK) {
        err = nvs_commit(s_nvs);
    }
    if (err != ESP_OK) {
        ESP_LOGE(TAG, "persisting device id failed: %s (id will change on next boot)", esp_err_to_name(err));
        return false;
    }
    return true;
}

/* Loads or creates the pairing-scoped random device id. */
static bool load_or_create_device_id(char out[CP_MAX_DEVICE_ID_LEN + 1])
{
    size_t len = CP_MAX_DEVICE_ID_LEN + 1;
    esp_err_t err = nvs_get_str(s_nvs, NVS_KEY_DEVICE, out, &len);
    if (err == ESP_OK) {
        if (cp_is_valid_device_id(out)) {
            return true;
        }
        ESP_LOGE(TAG, "stored device id invalid; companion stopped");
        return false;
    }
    if (err != ESP_ERR_NVS_NOT_FOUND) {
        ESP_LOGE(TAG, "reading device id failed: %s; companion stopped", esp_err_to_name(err));
        return false;
    }
    generate_device_id(out);
    return persist_device_id(out);
}

static bool persist_epoch(uint32_t epoch)
{
    esp_err_t err = nvs_set_u32(s_nvs, NVS_KEY_EPOCH, epoch);
    if (err == ESP_OK) {
        err = nvs_commit(s_nvs);
    }
    if (err != ESP_OK) {
        ESP_LOGE(TAG, "persisting epoch %lu failed: %s (epoch may be reused after reboot)",
                 (unsigned long)epoch, esp_err_to_name(err));
        return false;
    }
    return true;
}

/* Record an interrupted scope transition without erasing NVS. A nonzero or
 * unreadable marker is a boot hold, not permission to recover automatically. */
static bool persist_scope_pending(uint32_t pending)
{
    esp_err_t err = nvs_set_u32(s_nvs, NVS_KEY_SCOPE_PENDING, pending);
    if (err == ESP_OK) err = nvs_commit(s_nvs);
    if (err != ESP_OK) {
        ESP_LOGE(TAG, "scope marker write failed: %s", esp_err_to_name(err));
        return false;
    }
    return true;
}

static bool begin_scope_transition(void)
{
    if (s_send_lock == NULL) return false;
    xSemaphoreTake(s_send_lock, portMAX_DELAY);
    if (!s_scope_ready) {
        xSemaphoreGive(s_send_lock);
        return false;
    }
    s_scope_ready = false;
    bool ok = persist_scope_pending(1);
    xSemaphoreGive(s_send_lock);
    if (!ok) companion_downlink_reset();
    return ok;
}

/* Do not publish a changed identity or permit traffic until both keys and the
 * completion marker are committed. A failed transition remains held in RAM;
 * a durable pending marker also prevents normal boot after interruption. */
static bool finish_scope_transition(const char *why)
{
    xSemaphoreTake(s_send_lock, portMAX_DELAY);
    cp_watch_state_t next = s_state;
    cp_status_t st = cp_watch_state_new_epoch(&next);
    bool ok = false;
    if (st == CP_OK) {
        generate_device_id(next.device_id);
        ok = persist_epoch(next.epoch) && persist_device_id(next.device_id)
             && persist_scope_pending(0);
        if (ok) s_state = next;
    } else {
        ESP_LOGE(TAG, "new epoch failed: %s", cp_status_str(st));
    }
    xSemaphoreGive(s_send_lock);
    /* Do not hold the send mutex across downlink reset. */
    companion_downlink_reset();
    if (ok) {
        xSemaphoreTake(s_send_lock, portMAX_DELAY);
        s_scope_ready = true;
        xSemaphoreGive(s_send_lock);
        ESP_LOGI(TAG, "%s: durable new epoch %lu, device id rotated", why, (unsigned long)next.epoch);
    } else {
        ESP_LOGE(TAG, "scope transition failed; companion stopped");
    }
    return ok;
}

void companion_watch_on_new_pairing(void)
{
    if (begin_scope_transition()) (void)finish_scope_transition("paired");
}

int companion_watch_clear_bond(void)
{
    if (!begin_scope_transition()) return -1;
    int rc = companion_ble_clear_bond();
    if (rc != 0) {
        companion_downlink_reset();
        ESP_LOGE(TAG, "bond clear failed; scope held");
        return rc;
    }
    return finish_scope_transition("bond cleared") ? 0 : -1;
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

static bool send_event(cp_action_type_t type, const char *tap_target, uint32_t acked_seq, uint32_t *sent_seq)
{
    cp_envelope_t env;
    uint8_t json[CP_MAX_ENCODED_ENVELOPE_BYTES];
    size_t json_len = 0;
    uint8_t frame_id;

    bool ok = false;
    if (s_send_lock != NULL) {
        xSemaphoreTake(s_send_lock, portMAX_DELAY);
    }
    memset(&env, 0, sizeof(env));

    /* Check the link before consuming seq/frame id, so disconnected periods do not
     * use up sequence numbers. */
    if (!s_scope_ready || !companion_ble_link_ready()) {
        ESP_LOGI(TAG, "link not ready; event dropped");
        goto out;
    }

    cp_status_t st = cp_watch_state_next_seq(&s_state, &env.seq);
    frame_id = cp_watch_state_next_frame_id(&s_state);
    env.epoch = s_state.epoch;
    if (st != CP_OK) {
        ESP_LOGW(TAG, "sequence unavailable: %s", cp_status_str(st));
        goto out;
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
        goto out;
    }

    cp_chunker_t chunker;
    st = cp_chunker_init(&chunker, json, json_len, frame_id, companion_ble_link_mtu());
    if (st != CP_OK) {
        ESP_LOGW(TAG, "framing failed: %s", cp_status_str(st));
        goto out; /* releases s_send_lock */
    }
    uint8_t packet[CP_MAX_PACKET_BYTES];
    size_t packet_len = 0;
    ok = true;
    while (cp_chunker_next(&chunker, packet, sizeof(packet), &packet_len) == CP_OK) {
        if (companion_ble_notify(packet, (uint16_t)packet_len) != 0) {
            ESP_LOGW(TAG, "notify failed");
            ok = false;
            break;
        }
    }

out:
    if (ok && sent_seq != NULL) *sent_seq = env.seq;
    if (s_send_lock != NULL) {
        xSemaphoreGive(s_send_lock);
    }
    return ok;
}

bool companion_watch_send(cp_action_type_t type, const char *tap_target, uint32_t acked_seq)
{
    return send_event(type, tap_target, acked_seq, NULL);
}
bool companion_watch_send_lab_tap(uint32_t *seq)
{
    return seq != NULL && send_event(CP_ACTION_TAP, "lab", 0, seq);
}

#if !defined(CONFIG_COMPANION_BOARD_LAB) || !CONFIG_COMPANION_BOARD_LAB
static void on_wake_word(void)
{
    companion_input_event_t ev = {.input = COMPANION_INPUT_WAKE_WORD};
    if (s_input_queue != NULL) {
        xQueueSend(s_input_queue, &ev, 0);
    }
}

#endif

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

#if !defined(CONFIG_COMPANION_BOARD_LAB) || !CONFIG_COMPANION_BOARD_LAB
/* Explicit bond clear: hold the BOOT button (GPIO0, active low) for 5 s.
 * This is the only path that deletes the owner's bond. */
#define CLEAR_BOND_GPIO GPIO_NUM_0
#define CLEAR_BOND_HOLD_MS 5000
#define CLEAR_BOND_POLL_MS 50

static void clear_bond_button_task(void *arg)
{
    (void)arg;
    const gpio_config_t cfg = {
        .pin_bit_mask = 1ULL << CLEAR_BOND_GPIO,
        .mode = GPIO_MODE_INPUT,
        .pull_up_en = GPIO_PULLUP_ENABLE,
        .pull_down_en = GPIO_PULLDOWN_DISABLE,
        .intr_type = GPIO_INTR_DISABLE,
    };
    if (gpio_config(&cfg) != ESP_OK) {
        ESP_LOGE(TAG, "BOOT button config failed; bond clear unavailable");
        vTaskDelete(NULL);
        return;
    }
    int held_ms = 0;
    bool fired = false;
    for (;;) {
        if (gpio_get_level(CLEAR_BOND_GPIO) == 0) {
            held_ms += CLEAR_BOND_POLL_MS;
            if (!fired && held_ms >= CLEAR_BOND_HOLD_MS) {
                fired = true;
                ESP_LOGW(TAG, "BOOT held %d ms: clearing bond", held_ms);
                companion_watch_clear_bond();
            }
        } else {
            held_ms = 0;
            fired = false;
        }
        vTaskDelay(pdMS_TO_TICKS(CLEAR_BOND_POLL_MS));
    }
}

#endif

void app_main(void)
{
    esp_err_t err = nvs_flash_init();
    if (err != ESP_OK) {
        /* Never erase the shared NVS partition to recover from an init error:
         * it can also contain bonds or data left by a previous firmware. */
        ESP_LOGE(TAG, "NVS init failed: %s; storage preserved, companion stopped", esp_err_to_name(err));
        return;
    }
    err = nvs_open(NVS_NAMESPACE, NVS_READWRITE, &s_nvs);
    if (err != ESP_OK) {
        ESP_LOGE(TAG, "NVS open failed: %s; companion stopped", esp_err_to_name(err));
        return;
    }

    uint32_t pending = 0;
    err = nvs_get_u32(s_nvs, NVS_KEY_SCOPE_PENDING, &pending);
    if ((err != ESP_OK && err != ESP_ERR_NVS_NOT_FOUND) || pending != 0) {
        ESP_LOGE(TAG, "unresolved scope transition; storage preserved, companion stopped");
        return;
    }

    uint32_t persisted_epoch = 0;
    err = nvs_get_u32(s_nvs, NVS_KEY_EPOCH, &persisted_epoch);
    if (err != ESP_OK && err != ESP_ERR_NVS_NOT_FOUND) {
        /* Fail closed: starting from an unknown epoch could reuse an old one. */
        ESP_LOGE(TAG, "reading epoch failed: %s; companion stopped", esp_err_to_name(err));
        return;
    }
    char device_id[CP_MAX_DEVICE_ID_LEN + 1] = {0};
    if (!load_or_create_device_id(device_id)) {
        return;
    }
    cp_status_t st = cp_watch_state_boot(&s_state, device_id, persisted_epoch);
    if (st != CP_OK) {
        ESP_LOGE(TAG, "epoch state failed: %s", cp_status_str(st));
        return;
    }
    if (!persist_epoch(s_state.epoch)) {
        ESP_LOGE(TAG, "boot epoch not durable; companion stopped");
        return;
    }
    ESP_LOGI(TAG, "companion watch boot, epoch %lu", (unsigned long)s_state.epoch);

    s_send_lock = xSemaphoreCreateMutex();
    if (s_send_lock == NULL) {
        ESP_LOGE(TAG, "send mutex creation failed");
        return;
    }
    companion_ble_set_pairing_cb(companion_watch_on_new_pairing);
    companion_downlink_init();

    s_input_queue = xQueueCreate(8, sizeof(companion_input_event_t));
    if (s_input_queue == NULL) {
        ESP_LOGE(TAG, "input queue creation failed");
        return;
    }
    if (xTaskCreate(input_task, "companion_input", 4096, NULL, 5, NULL) != pdPASS) {
        ESP_LOGE(TAG, "input task creation failed");
        return;
    }

    s_scope_ready = true; /* tasks and mutex are initialized; boot epoch is durable */
    if (companion_ble_start() != 0) {
        ESP_LOGE(TAG, "BLE start failed");
    }
#if defined(CONFIG_COMPANION_BOARD_LAB) && CONFIG_COMPANION_BOARD_LAB
    if (companion_board_lab_start() != 0) ESP_LOGE(TAG, "board lab task unavailable");
#else
    if (xTaskCreate(clear_bond_button_task, "companion_clear", 3072, NULL, 3, NULL) != pdPASS) {
        ESP_LOGE(TAG, "bond-clear button task creation failed");
    }
    if (companion_wake_word_start(on_wake_word) != 0) {
        ESP_LOGW(TAG, "wake word backend '%s' unavailable", companion_wake_word_backend_name());
    }
#endif
}

void companion_watch_device_id(char out[CP_MAX_DEVICE_ID_LEN + 1])
{
    if (s_send_lock != NULL) {
        xSemaphoreTake(s_send_lock, portMAX_DELAY);
    }
    if (s_scope_ready) strcpy(out, s_state.device_id);
    else out[0] = '\0';
    if (s_send_lock != NULL) {
        xSemaphoreGive(s_send_lock);
    }
}
