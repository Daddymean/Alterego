/* Host seam test: an unavailable scope never enters the actual downlink parser.
 * SPDX-License-Identifier: Apache-2.0 */
#include <stdio.h>
#include <string.h>
#include "companion_watch.h"
#include "companion_downlink.h"
#include "freertos/semphr.h"

static bool ready, linked, sent;
static uint32_t seq;
static int held, parser_calls, errors, checks;
#define CHECK(x) do { checks++; if (!(x)) { errors++; printf("FAIL line %d: %s\n", __LINE__, #x); } } while (0)
void host_log_stub(const char *fmt, ...) { (void)fmt; }
int64_t esp_timer_get_time(void) { return 1000000; }
SemaphoreHandle_t xSemaphoreCreateMutex(void) { return (void *)1; }
BaseType_t xSemaphoreTake(SemaphoreHandle_t s, TickType_t t) { (void)s; (void)t; CHECK(held == 0); held++; return pdTRUE; }
BaseType_t xSemaphoreGive(SemaphoreHandle_t s) { (void)s; CHECK(held == 1); held--; return pdTRUE; }
void companion_watch_device_id(char out[CP_MAX_DEVICE_ID_LEN + 1]) { strcpy(out, ready ? "existing123" : ""); }

bool companion_ble_link_ready(void) { return linked; }
bool companion_watch_send_lab_tap(uint32_t *out) {
    CHECK(held == 1);
    if (!sent || !ready || !linked) return false;
    *out=++seq; return true;
}
static bool render(companion_lab_view_t view, void *ctx) {
    CHECK(held == 1);
    CHECK(view == *(companion_lab_view_t *)ctx);
    return true;
}
static void expect_view(companion_lab_view_t view) {
    CHECK(companion_downlink_lab_render(render, &view));
    CHECK(held == 0);
}
static void write_reply(unsigned epoch, unsigned wire_seq, unsigned turn, const char *text, bool final) {
    uint8_t packet[CP_MAX_PACKET_BYTES]={0xc1,1,0,1};
    int len=snprintf((char *)packet+4,sizeof(packet)-4,
        "{\"v\":1,\"dev\":\"existing123\",\"ep\":%u,\"seq\":%u,\"ts\":0,\"ttl_ms\":5000,\"type\":\"reply\",\"body\":{\"turn\":%u,\"text\":\"%s\",\"final\":%s}}",
        epoch,wire_seq,turn,text,final?"true":"false");
    CHECK(len>0 && (size_t)len < sizeof(packet)-4);
    (void)companion_downlink_on_write(packet,(size_t)len+4,true);
}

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
    expect_view(COMPANION_LAB_OFFLINE);
    ready=linked=sent=true;
    expect_view(COMPANION_LAB_TAP);
    CHECK(companion_downlink_lab_tap());   /* turn 1 */
    expect_view(COMPANION_LAB_WAIT);
    write_reply(1,1,1,"LAB OK",false);
    expect_view(COMPANION_LAB_WAIT);
    write_reply(1,2,1,"LAB OK",true);
    expect_view(COMPANION_LAB_OK);
    CHECK(companion_downlink_lab_tap());   /* turn 2 */
    write_reply(1,3,1,"LAB OK",true);     /* delayed prior tap */
    expect_view(COMPANION_LAB_WAIT);
    write_reply(1,4,2,"other",true);
    expect_view(COMPANION_LAB_WAIT);
    write_reply(1,5,2,"LAB OK",true);
    expect_view(COMPANION_LAB_OK);
    write_reply(1,5,2,"other",true);      /* duplicate wire seq */
    expect_view(COMPANION_LAB_OK);
    write_reply(2,1,2,"LAB OK",true);     /* newer epoch invalidates prior tap */
    expect_view(COMPANION_LAB_TAP);
    CHECK(companion_downlink_lab_tap());
    write_reply(2,2,3,"LAB OK",true);
    expect_view(COMPANION_LAB_OK);
    linked=false;
    expect_view(COMPANION_LAB_OFFLINE);
    linked=true;
    expect_view(COMPANION_LAB_TAP);
    CHECK(companion_downlink_lab_tap());
    write_reply(2,3,4,"LAB OK",true);
    expect_view(COMPANION_LAB_OK);
    companion_downlink_reset();
    expect_view(COMPANION_LAB_TAP);
    sent=false;
    CHECK(!companion_downlink_lab_tap());
    expect_view(COMPANION_LAB_TAP);
    printf("%s: downlink scope: %d checks, %d failures\n", errors ? "FAILED" : "PASSED", checks, errors);
    return errors ? 1 : 0;
}
