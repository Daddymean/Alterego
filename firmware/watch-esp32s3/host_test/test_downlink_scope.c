/* Host seam test: an unavailable scope never enters the actual downlink parser.
 * SPDX-License-Identifier: Apache-2.0 */
#include <stdio.h>
#include <string.h>
#include "companion_watch.h"
#include "companion_downlink.h"
#include "freertos/semphr.h"

static bool ready;
static int held, parser_calls, errors, checks;
#define CHECK(x) do { checks++; if (!(x)) { errors++; printf("FAIL line %d: %s\n", __LINE__, #x); } } while (0)
void host_log_stub(const char *fmt, ...) { (void)fmt; }
int64_t esp_timer_get_time(void) { return 1000000; }
SemaphoreHandle_t xSemaphoreCreateMutex(void) { return (void *)1; }
BaseType_t xSemaphoreTake(SemaphoreHandle_t s, TickType_t t) { (void)s; (void)t; CHECK(held == 0); held++; return pdTRUE; }
BaseType_t xSemaphoreGive(SemaphoreHandle_t s) { (void)s; CHECK(held == 1); held--; return pdTRUE; }
void companion_watch_device_id(char out[CP_MAX_DEVICE_ID_LEN + 1]) { strcpy(out, ready ? "existing123" : ""); }

cp_down_decision_t __real_cp_down_on_write(cp_rx_assembler_t *, cp_down_rx_state_t *, cp_watch_status_t *,
    const cp_down_sink_t *, const uint8_t *, size_t, const char *, bool, int64_t, int64_t, cp_down_status_t *, bool *);
cp_down_decision_t __wrap_cp_down_on_write(cp_rx_assembler_t *a, cp_down_rx_state_t *rx, cp_watch_status_t *st,
    const cp_down_sink_t *sink, const uint8_t *packet, size_t len, const char *id, bool secured,
    int64_t mono, int64_t wall, cp_down_status_t *status, bool *done)
{
    parser_calls++;
    return __real_cp_down_on_write(a, rx, st, sink, packet, len, id, secured, mono, wall, status, done);
}
int main(void)
{
    static const uint8_t invalid[] = {0};
    companion_downlink_init();
    (void)companion_downlink_on_write(invalid, sizeof(invalid), true);
    CHECK(parser_calls == 0);
    CHECK(held == 0);
    ready = true;
    (void)companion_downlink_on_write(invalid, sizeof(invalid), true);
    CHECK(parser_calls == 1);
    CHECK(held == 0);
    ready = false;
    companion_downlink_reset();
    (void)companion_downlink_on_write(invalid, sizeof(invalid), true);
    CHECK(parser_calls == 1);
    CHECK(held == 0);
    printf("%s: downlink scope: %d checks, %d failures\n", errors ? "FAILED" : "PASSED", checks, errors);
    return errors ? 1 : 0;
}
