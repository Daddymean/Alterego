/*
 * Host test of firmware main.c (compiled against stub ESP-IDF/FreeRTOS headers in stubs/).
 * Verifies companion_watch_send() releases its mutex on every error path, including
 * cp_chunker_init() failure (forced through --wrap=cp_chunker_init).
 * SPDX-License-Identifier: Apache-2.0
 */
#include <setjmp.h>
#include <stdarg.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include "companion_watch.h"
#include "freertos/FreeRTOS.h"
#include "freertos/semphr.h"
#include "nvs.h"
#include "driver/gpio.h"

void host_log_stub(const char *fmt, ...) { (void)fmt; }
static int g_checks, g_failures;
#define CHECK(c) do { g_checks++; if (!(c)) { g_failures++; printf("FAIL %s:%d: %s\n", __FILE__, __LINE__, #c); } } while (0)

/* ---- mutex model: counts outstanding holds per handle ---- */
static int s_mutex_count;
static int s_held[8];
static int s_double_take;
static int s_give_unowned;

SemaphoreHandle_t xSemaphoreCreateMutex(void) { return (void *)(intptr_t)(++s_mutex_count); }
BaseType_t xSemaphoreTake(SemaphoreHandle_t s, TickType_t t)
{
    (void)t;
    int i = (int)(intptr_t)s;
    if (s_held[i]) s_double_take++; /* non-recursive mutex: would deadlock on target */
    s_held[i]++;
    return pdTRUE;
}
BaseType_t xSemaphoreGive(SemaphoreHandle_t s)
{
    int i = (int)(intptr_t)s;
    if (!s_held[i]) s_give_unowned++;
    else s_held[i]--;
    return pdTRUE;
}
static int total_held(void) { int n = 0; for (int i = 0; i < 8; i++) n += s_held[i]; return n; }

void *xQueueCreate(unsigned n, unsigned size) { (void)n; (void)size; return (void *)1; }
BaseType_t xQueueSend(void *q, const void *i, TickType_t t) { (void)q; (void)i; (void)t; return 1; }
BaseType_t xQueueReceive(void *q, void *i, TickType_t t) { (void)q; (void)i; (void)t; return 0; }
BaseType_t xTaskCreate(void (*f)(void *), const char *n, unsigned s, void *a, unsigned p, void *h)
{ (void)f; (void)n; (void)s; (void)a; (void)p; (void)h; return pdPASS; }
static jmp_buf s_task_exit;
static int s_in_task;
void vTaskDelay(TickType_t t) { (void)t; if (s_in_task) longjmp(s_task_exit, 1); }
void vTaskDelete(void *t) { (void)t; }

const char *esp_err_to_name(esp_err_t e) { (void)e; return "stub"; }
int64_t esp_timer_get_time(void) { return 1000000; }
uint32_t esp_random(void) { return 7; }
static esp_err_t s_init_error, s_open_error, s_id_read_error = ESP_ERR_NVS_NOT_FOUND;
static esp_err_t s_epoch_read_error = ESP_ERR_NVS_NOT_FOUND, s_id_write_error, s_epoch_write_error, s_commit_error;
static bool s_existing_id;
static esp_err_t s_pending_read_error = ESP_ERR_NVS_NOT_FOUND;
static uint32_t s_pending_value;
static int s_pending_writes, s_downlink_resets, s_commit_calls, s_commit_fail_at;
static bool s_fail_marker_clear;
static int s_init_calls, s_erase_calls, s_id_writes, s_epoch_writes, s_ble_starts;
esp_err_t nvs_flash_init(void) { return ++s_init_calls == 1 ? s_init_error : ESP_OK; }
esp_err_t nvs_flash_erase(void) { s_erase_calls++; return ESP_OK; }
esp_err_t nvs_open(const char *ns, int m, nvs_handle_t *h) { (void)ns; (void)m; *h = 1; return s_open_error; }
esp_err_t nvs_get_str(nvs_handle_t h, const char *k, char *o, size_t *l) { (void)h; (void)k; (void)l; if (s_id_read_error == ESP_OK) strcpy(o, s_existing_id ? "existing123" : "invalid!"); return s_id_read_error; }
esp_err_t nvs_set_str(nvs_handle_t h, const char *k, const char *v) { (void)h; (void)k; (void)v; s_id_writes++; return s_id_write_error; }
esp_err_t nvs_get_u32(nvs_handle_t h, const char *k, uint32_t *o) { (void)h; if (!strcmp(k, "scope_pending")) { if (s_pending_read_error == ESP_OK) *o = s_pending_value; return s_pending_read_error; } if (s_epoch_read_error == ESP_OK) *o = 7; return s_epoch_read_error; }
esp_err_t nvs_set_u32(nvs_handle_t h, const char *k, uint32_t v) { (void)h; if (!strcmp(k, "scope_pending")) { s_pending_writes++; if (v == 0 && s_fail_marker_clear) return ESP_FAIL; s_pending_value = v; return ESP_OK; } s_epoch_writes++; return s_epoch_write_error; }
esp_err_t nvs_commit(nvs_handle_t h) { (void)h; s_commit_calls++; return s_commit_calls == s_commit_fail_at ? ESP_FAIL : s_commit_error; }
esp_err_t gpio_config(const gpio_config_t *c) { (void)c; return ESP_OK; }
int gpio_get_level(int p) { (void)p; return 1; }

/* ---- BLE stubs ---- */
static bool s_link_ready = true;
static int s_notify_fail, s_clear_fail, s_clear_calls;
bool companion_ble_link_ready(void) { return s_link_ready; }
uint16_t companion_ble_link_mtu(void) { return 247; }
int companion_ble_notify(const uint8_t *p, uint16_t l) { (void)p; (void)l; return s_notify_fail ? -1 : 0; }
int companion_ble_start(void) { s_ble_starts++; return 0; }
void companion_ble_set_pairing_cb(companion_pairing_cb_t cb) { (void)cb; }
int companion_ble_clear_bond(void) { s_clear_calls++; return s_clear_fail ? -1 : 0; }
int companion_wake_word_start(companion_wake_cb_t cb) { (void)cb; return 0; }
const char *companion_wake_word_backend_name(void) { return "null"; }
void companion_downlink_init(void) {}
void companion_downlink_reset(void) { s_downlink_resets++; }

/* ---- force cp_chunker_init failure ---- */
static int s_force_chunker_fail;
cp_status_t __real_cp_chunker_init(cp_chunker_t *c, const uint8_t *p, size_t n, uint8_t id, uint16_t mtu);
cp_status_t __wrap_cp_chunker_init(cp_chunker_t *c, const uint8_t *p, size_t n, uint8_t id, uint16_t mtu)
{
    if (s_force_chunker_fail) return CP_ERR_CHUNK_BUDGET;
    return __real_cp_chunker_init(c, p, n, id, mtu);
}

void app_main(void);

static int boot_failure(const char *scenario)
{
    if (!strcmp(scenario, "full")) s_init_error = ESP_ERR_NVS_NO_FREE_PAGES;
    else if (!strcmp(scenario, "new-version")) s_init_error = ESP_ERR_NVS_NEW_VERSION_FOUND;
    else if (!strcmp(scenario, "init")) s_init_error = ESP_FAIL;
    else if (!strcmp(scenario, "open")) s_open_error = ESP_FAIL;
    else if (!strcmp(scenario, "read-id")) s_id_read_error = ESP_FAIL;
    else if (!strcmp(scenario, "invalid-id")) s_id_read_error = ESP_OK;
    else if (!strcmp(scenario, "write-id")) s_id_write_error = ESP_FAIL;
    else if (!strcmp(scenario, "read-epoch")) s_epoch_read_error = ESP_FAIL;
    else if (!strcmp(scenario, "write-epoch")) s_epoch_write_error = ESP_FAIL;
    else if (!strcmp(scenario, "commit")) s_commit_error = ESP_FAIL;
    else if (!strcmp(scenario, "pending")) { s_pending_read_error = ESP_OK; s_pending_value = 1; }
    else if (!strcmp(scenario, "read-pending")) s_pending_read_error = ESP_FAIL;
    else return 2;
    app_main();
    CHECK(s_erase_calls == 0);
    CHECK(s_ble_starts == 0);
    CHECK(s_mutex_count == 0);
    CHECK(s_init_calls == 1);
    if (!strcmp(scenario, "read-id") || !strcmp(scenario, "invalid-id") ||
        !strcmp(scenario, "read-epoch")) {
        CHECK(s_id_writes == 0);
        CHECK(s_epoch_writes == 0);
    }
    printf("%s: boot %s: %d checks, %d failures\n",
           g_failures ? "FAILED" : "PASSED", scenario, g_checks, g_failures);
    return g_failures ? 1 : 0;
}
static int pair_test(const char *scenario)
{
    s_existing_id = true;
    s_id_read_error = ESP_OK;
    s_epoch_read_error = ESP_OK;
    app_main();
    CHECK(s_ble_starts == 1);
    CHECK(companion_watch_send(CP_ACTION_TAP, NULL, 0));
    bool success = !strcmp(scenario, "pair-ok");
    bool clear_failure = !strcmp(scenario, "pair-clear-fail");
    if (!strcmp(scenario, "pair-epoch")) s_epoch_write_error = ESP_FAIL;
    else if (!strcmp(scenario, "pair-id")) s_id_write_error = ESP_FAIL;
    else if (!strcmp(scenario, "pair-commit")) s_commit_fail_at = s_commit_calls + 2;
    else if (!strcmp(scenario, "pair-marker-clear")) s_fail_marker_clear = true;
    else if (clear_failure) s_clear_fail = 1;
    else if (!success) return 2;
    if (clear_failure) {
        CHECK(companion_watch_clear_bond() != 0);
        CHECK(s_clear_calls == 1);
        CHECK(s_id_writes == 0);
        CHECK(s_epoch_writes == 1);
    } else companion_watch_on_new_pairing();
    char id[CP_MAX_DEVICE_ID_LEN + 1] = {0};
    companion_watch_device_id(id);
    CHECK(s_erase_calls == 0);
    CHECK(total_held() == 0);
    CHECK(s_downlink_resets == 1);
    if (success) {
        CHECK(s_pending_writes == 2);
        CHECK(s_pending_value == 0);
        CHECK(strcmp(id, "existing123") != 0);
        CHECK(cp_is_valid_device_id(id));
        CHECK(companion_watch_send(CP_ACTION_TAP, NULL, 0));
    } else {
        CHECK(s_pending_writes == (!strcmp(scenario, "pair-marker-clear") ? 2 : 1));
        CHECK(s_pending_value == 1);
        CHECK(id[0] == '\0');
        CHECK(!companion_watch_send(CP_ACTION_TAP, NULL, 0));
        /* A second callback is not authorization to recover a failed scope. */
        s_epoch_write_error = s_id_write_error = s_commit_error = ESP_OK;
        companion_watch_on_new_pairing();
        CHECK(!companion_watch_send(CP_ACTION_TAP, NULL, 0));
        CHECK(s_pending_value == 1);
    }
    CHECK(total_held() == 0);
    printf("%s: %s: %d checks, %d failures\n", g_failures ? "FAILED" : "PASSED", scenario, g_checks, g_failures);
    return g_failures ? 1 : 0;
}
int main(int argc, char **argv)
{
    if (argc == 2 && !strcmp(argv[1], "existing")) {
        s_existing_id = true;
        s_id_read_error = ESP_OK;
        s_epoch_read_error = ESP_OK;
        app_main();
        char id[CP_MAX_DEVICE_ID_LEN + 1];
        companion_watch_device_id(id);
        CHECK(!strcmp(id, "existing123"));
        CHECK(s_id_writes == 0);
        CHECK(s_epoch_writes == 1);
        CHECK(s_erase_calls == 0);
        CHECK(s_ble_starts == 1);
        CHECK(companion_watch_send(CP_ACTION_TAP, "reply", 0));
        printf("%s: existing identity: %d checks, %d failures\n", g_failures ? "FAILED" : "PASSED", g_checks, g_failures);
        return g_failures ? 1 : 0;
    }
    if (argc == 2 && !strncmp(argv[1], "pair-", 5)) return pair_test(argv[1]);
    if (argc == 2) return boot_failure(argv[1]);
    app_main();
    CHECK(s_ble_starts == 1);
    CHECK(s_erase_calls == 0);
    CHECK(s_mutex_count >= 1);

    /* Normal send succeeds and leaves no mutex held. */
    CHECK(companion_watch_send(CP_ACTION_TAP, "reply", 0));
    CHECK(total_held() == 0);

    /* cp_chunker_init failure: returns false AND releases the mutex. */
    s_force_chunker_fail = 1;
    CHECK(!companion_watch_send(CP_ACTION_TAP, "reply", 0));
    CHECK(total_held() == 0);
    s_force_chunker_fail = 0;

    /* The mutex is usable afterwards (a leaked mutex would show as a double take). */
    CHECK(companion_watch_send(CP_ACTION_CANCEL, NULL, 0));
    CHECK(total_held() == 0);

    /* Other error paths also release the mutex. */
    s_link_ready = false;
    CHECK(!companion_watch_send(CP_ACTION_TAP, NULL, 0));
    CHECK(total_held() == 0);
    s_link_ready = true;

    s_notify_fail = 1;
    CHECK(!companion_watch_send(CP_ACTION_ACK, NULL, 1));
    CHECK(total_held() == 0);
    s_notify_fail = 0;

    CHECK(!companion_watch_send(CP_ACTION_TAP, "bad target!", 0)); /* encode failure */
    CHECK(total_held() == 0);

    CHECK(companion_watch_send(CP_ACTION_TAP, NULL, 0));
    CHECK(total_held() == 0);
    CHECK(s_double_take == 0);
    CHECK(s_give_unowned == 0);

    printf("%s: main.c host tests: %d checks, %d failures\n", g_failures ? "FAILED" : "PASSED", g_checks, g_failures);
    return g_failures ? 1 : 0;
}
