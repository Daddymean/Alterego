/*
 * Host unit tests for components/slate_cards (adapted from
 * mateuszsikora/slate, MIT): schema/bounds/overlap validation, 410x502 layout,
 * bound-only state store, offline staleness, encrypted BLE 0xC2 chunked
 * transport, and Kconfig-disabled Wi-Fi direct stub.
 *
 * SPDX-License-Identifier: MIT
 */
#include <stdio.h>
#include <string.h>

#include "slate_ble_transport.h"
#include "slate_config.h"
#include "slate_layout.h"
#include "slate_state.h"

static int g_checks;
static int g_failures;

#define CHECK(cond)                                                          \
    do {                                                                     \
        g_checks++;                                                          \
        if (!(cond)) {                                                       \
            g_failures++;                                                    \
            printf("FAIL line %d: %s\n", __LINE__, #cond);                   \
        }                                                                    \
    } while (0)

static void send_chunked_ble(slate_runtime_t *rt, const char *json, uint8_t fid,
                             size_t max_pkt, bool secured, slate_ble_status_t *last_st)
{
    uint8_t pkts[SLATE_BLE_MAX_CHUNKS][256];
    size_t lens[SLATE_BLE_MAX_CHUNKS];
    size_t n = slate_ble_chunk_payload((const uint8_t *)json, strlen(json), fid,
                                       max_pkt, &pkts[0][0], 256u, SLATE_BLE_MAX_CHUNKS, lens);
    CHECK(n > 0u);
    slate_ble_status_t st = SLATE_BLE_ERR_FRAME;
    for (size_t i = 0u; i < n; i++) {
        st = slate_ble_on_downlink(rt, pkts[i], lens[i], secured);
        if (i + 1u < n && secured) {
            CHECK(st == SLATE_BLE_INCOMPLETE);
        }
    }
    if (last_st != NULL) {
        *last_st = st;
    }
}

int main(void)
{
    static const char valid_cfg[] =
        "{\"schema\":1,\"home_page\":\"home\",\"pages\":["
        "{\"id\":\"home\",\"title\":\"Home\",\"tiles\":["
        "{\"id\":\"t1\",\"type\":\"light\",\"label\":\"Desk\",\"col\":0,\"row\":0,\"w\":1,\"h\":1,\"provider\":\"ble\",\"resource\":\"desk_light\"},"
        "{\"id\":\"t2\",\"type\":\"sensor\",\"label\":\"Temp\",\"col\":1,\"row\":0,\"w\":1,\"h\":1,\"provider\":\"ble\",\"resource\":\"room_temp\"},"
        "{\"id\":\"t3\",\"type\":\"cover\",\"label\":\"Shade\",\"col\":0,\"row\":1,\"w\":2,\"h\":1,\"provider\":\"ble\",\"resource\":\"shade_pos\"},"
        "{\"id\":\"t4\",\"type\":\"scene\",\"label\":\"Focus\",\"col\":0,\"row\":2,\"w\":1,\"h\":1,\"provider\":\"ble\",\"resource\":\"focus_scene\"},"
        "{\"id\":\"t5\",\"type\":\"status\",\"label\":\"Phone\",\"col\":1,\"row\":2,\"w\":1,\"h\":1,\"provider\":\"ble\",\"resource\":\"phone_link\"}"
        "]},"
        "{\"id\":\"sys\",\"title\":\"System\",\"tiles\":["
        "{\"id\":\"s1\",\"type\":\"sensor\",\"label\":\"Batt\",\"col\":0,\"row\":0,\"w\":2,\"h\":1,\"provider\":\"local\",\"resource\":\"battery\"}"
        "]}]}";

    /* 1. Config rejections: schema 0/2, bounds, overlap, dup page, bad home_page */
    slate_config_t cfg;
    const char *s0 = "{\"schema\":0,\"home_page\":\"h\",\"pages\":[{\"id\":\"h\",\"tiles\":[]}]}";
    const char *s2 = "{\"schema\":2,\"home_page\":\"h\",\"pages\":[{\"id\":\"h\",\"tiles\":[]}]}";
    const char *oob = "{\"schema\":1,\"home_page\":\"h\",\"pages\":[{\"id\":\"h\",\"tiles\":[{\"id\":\"a\",\"type\":\"light\",\"col\":1,\"row\":0,\"w\":2,\"h\":1}]}]}";
    const char *ovl = "{\"schema\":1,\"home_page\":\"h\",\"pages\":[{\"id\":\"h\",\"tiles\":["
                      "{\"id\":\"a\",\"type\":\"light\",\"col\":0,\"row\":0,\"w\":2,\"h\":1},"
                      "{\"id\":\"b\",\"type\":\"sensor\",\"col\":1,\"row\":0,\"w\":1,\"h\":1}]}]}";
    const char *dup = "{\"schema\":1,\"home_page\":\"h\",\"pages\":[{\"id\":\"h\",\"tiles\":[]},{\"id\":\"h\",\"tiles\":[]}]}";
    const char *bad_home = "{\"schema\":1,\"home_page\":\"missing\",\"pages\":[{\"id\":\"h\",\"tiles\":[]}]}";
    CHECK(slate_config_parse(s0, strlen(s0), &cfg) == SLATE_CFG_ERR_SCHEMA);
    CHECK(slate_config_parse(s2, strlen(s2), &cfg) == SLATE_CFG_ERR_SCHEMA);
    CHECK(slate_config_parse(oob, strlen(oob), &cfg) == SLATE_CFG_ERR_BOUNDS);
    CHECK(slate_config_parse(ovl, strlen(ovl), &cfg) == SLATE_CFG_ERR_OVERLAP);
    CHECK(slate_config_parse(dup, strlen(dup), &cfg) == SLATE_CFG_ERR_DUP_PAGE);
    CHECK(slate_config_parse(bad_home, strlen(bad_home), &cfg) == SLATE_CFG_ERR_HOME_PAGE);

    /* 2. Valid 2-page parse & 410x502 layout pixel checks */
    CHECK(slate_config_parse(valid_cfg, strlen(valid_cfg), &cfg) == SLATE_CFG_OK);
    CHECK(cfg.page_count == 2u && cfg.pages[0].tile_count == 5u && cfg.pages[1].tile_count == 1u);
    slate_rect_t r0, r2;
    CHECK(slate_layout_tile_rect(&cfg.pages[0].tiles[0], &r0));
    CHECK(r0.x == 16 && r0.y == 64 && r0.w == 183 && r0.h == 124);
    CHECK(slate_layout_tile_rect(&cfg.pages[0].tiles[2], &r2));
    CHECK(r2.x == 16 && r2.y == 200 && r2.w == 378 && r2.h == 124);
    CHECK(r2.x + r2.w <= WATCH_LCD_W && r2.y + r2.h <= SLATE_PAGER_Y);

    /* 3. Unencrypted BLE write MUST be rejected fail-closed */
    slate_runtime_t rt;
    slate_runtime_init(&rt);
    char op_cfg[1200];
    int n = snprintf(op_cfg, sizeof(op_cfg), "{\"op\":\"config\",\"config\":%s}", valid_cfg);
    CHECK(n > 0 && (size_t)n < sizeof(op_cfg));
    slate_ble_status_t st = SLATE_BLE_OK;
    send_chunked_ble(&rt, op_cfg, 1u, 180u, false, &st);
    CHECK(st == SLATE_BLE_ERR_UNSECURED && !rt.has_config && rt.dropped > 0u);

    /* 4. Encrypted multi-chunk config load over 7b6a0003 (0xC2) */
    send_chunked_ble(&rt, op_cfg, 2u, 120u, true, &st);
    CHECK(st == SLATE_BLE_OK && rt.has_config && rt.active_page == 0u);
    CHECK(rt.state.entry_count == 6u);

    /* 5. Bound vs unbound publish */
    const char *unbound = "{\"op\":\"state\",\"provider\":\"ble\",\"resource\":\"unknown_res\",\"on\":true}";
    send_chunked_ble(&rt, unbound, 3u, 180u, true, &st);
    CHECK(st == SLATE_BLE_ERR_STATE);
    const char *bound_light = "{\"op\":\"state\",\"provider\":\"ble\",\"resource\":\"desk_light\",\"on\":true,\"level\":75}";
    send_chunked_ble(&rt, bound_light, 4u, 180u, true, &st);
    CHECK(st == SLATE_BLE_OK);
    const slate_state_entry_t *le = slate_state_get(&rt.state, "ble", "desk_light");
    CHECK(le != NULL && le->has_value && le->val.bool_val && le->val.has_level && le->val.level_pct == 75u && !le->stale);

    const char *bound_temp = "{\"op\":\"state\",\"provider\":\"ble\",\"resource\":\"room_temp\",\"num\":21.5,\"unit\":\"C\"}";
    send_chunked_ble(&rt, bound_temp, 5u, 180u, true, &st);
    CHECK(st == SLATE_BLE_OK);
    const slate_state_entry_t *te = slate_state_get(&rt.state, "ble", "room_temp");
    CHECK(te != NULL && te->val.kind == SLATE_VAL_NUMBER && te->val.num_val > 21.4 && te->val.num_val < 21.6);

    /* 6. Provider degraded stays fresh; offline marks stale */
    const char *deg = "{\"op\":\"provider\",\"provider\":\"ble\",\"status\":\"degraded\"}";
    send_chunked_ble(&rt, deg, 6u, 180u, true, &st);
    CHECK(st == SLATE_BLE_OK && !slate_state_get(&rt.state, "ble", "desk_light")->stale);
    const char *off = "{\"op\":\"provider\",\"provider\":\"ble\",\"status\":\"offline\"}";
    send_chunked_ble(&rt, off, 7u, 180u, true, &st);
    CHECK(st == SLATE_BLE_OK && slate_state_get(&rt.state, "ble", "desk_light")->stale);

    /* 7. Page switching & bad page rejection */
    const char *pg2 = "{\"op\":\"page\",\"page\":\"sys\"}";
    send_chunked_ble(&rt, pg2, 8u, 180u, true, &st);
    CHECK(st == SLATE_BLE_OK && rt.active_page == 1u);
    const char *pg_bad = "{\"op\":\"page\",\"page\":\"nope\"}";
    send_chunked_ble(&rt, pg_bad, 9u, 180u, true, &st);
    CHECK(st == SLATE_BLE_ERR_PAGE && rt.active_page == 1u);

    /* 8. Wi-Fi direct is disabled by default (Decision 1) */
    CHECK(slate_direct_on_http_state(&rt, bound_light, strlen(bound_light)) == SLATE_DIRECT_ERR_DISABLED);

    /* 9. Reset clears config, state, and stats */
    slate_runtime_reset(&rt);
    CHECK(!rt.has_config && rt.state.entry_count == 0u && rt.accepted == 0u);

    printf("%s: slate_cards: %d checks, %d failures\n", g_failures ? "FAILED" : "PASSED", g_checks, g_failures);
    return g_failures ? 1 : 0;
}
