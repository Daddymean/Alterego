/*
 * Slate encrypted BLE downlink transport (7b6a0003, magic 0xC2) and Kconfig-gated
 * Wi-Fi direct stub. Default watch transport is encrypted BLE only (Decision 1).
 *
 * Adapted from mateuszsikora/slate (MIT).
 * Upstream: https://github.com/mateuszsikora/slate
 * Commit: df92781b02f48c96a5254f47443eecc3285672a5
 * SPDX-License-Identifier: MIT
 */
#include "slate_ble_transport.h"
#include "slate_json_internal.h"

#ifdef ESP_PLATFORM
#include "sdkconfig.h"
#endif

#include <string.h>

void slate_runtime_init(slate_runtime_t *rt)
{
    if (rt == NULL) {
        return;
    }
    memset(rt, 0, sizeof(*rt));
    slate_state_init(&rt->state);
}

void slate_runtime_reset(slate_runtime_t *rt)
{
    slate_runtime_init(rt);
}

size_t slate_ble_chunk_payload(const uint8_t *payload, size_t payload_len,
                               uint8_t frame_id, size_t max_packet_len,
                               uint8_t *out_packets, size_t out_stride,
                               size_t max_chunks, size_t *out_lens)
{
    if (payload == NULL || out_packets == NULL || out_lens == NULL ||
        payload_len == 0u || payload_len > SLATE_BLE_MAX_PAYLOAD ||
        max_packet_len <= SLATE_BLE_HEADER_BYTES || out_stride < max_packet_len) {
        return 0u;
    }
    size_t chunk_cap = max_packet_len - SLATE_BLE_HEADER_BYTES;
    size_t total = (payload_len + chunk_cap - 1u) / chunk_cap;
    if (total == 0u || total > max_chunks || total > SLATE_BLE_MAX_CHUNKS) {
        return 0u;
    }
    size_t offset = 0u;
    for (size_t i = 0u; i < total; i++) {
        size_t take = payload_len - offset;
        if (take > chunk_cap) {
            take = chunk_cap;
        }
        uint8_t *dst = out_packets + i * out_stride;
        dst[0] = SLATE_BLE_FRAME_MAGIC;
        dst[1] = frame_id;
        dst[2] = (uint8_t)i;
        dst[3] = (uint8_t)total;
        memcpy(dst + SLATE_BLE_HEADER_BYTES, payload + offset, take);
        out_lens[i] = SLATE_BLE_HEADER_BYTES + take;
        offset += take;
    }
    return total;
}

static slate_ble_status_t handle_state_object(slate_runtime_t *rt, const char *json, size_t len)
{
    slate_json_t j = { .s = json, .len = len, .pos = 0u };
    char provider[SLATE_PROVIDER_MAX];
    char resource[SLATE_RESOURCE_MAX];
    slate_val_t val;
    memset(provider, 0, sizeof(provider));
    memset(resource, 0, sizeof(resource));
    memset(&val, 0, sizeof(val));

    sj_skip_ws(&j);
    if (j.pos >= j.len || j.s[j.pos++] != '{') return SLATE_BLE_ERR_JSON;
    sj_skip_ws(&j);
    if (j.pos < j.len && j.s[j.pos] == '}') return SLATE_BLE_ERR_JSON;

    for (;;) {
        char key[32];
        if (!sj_parse_string(&j, key, sizeof(key))) return SLATE_BLE_ERR_JSON;
        sj_skip_ws(&j);
        if (j.pos >= j.len || j.s[j.pos++] != ':') return SLATE_BLE_ERR_JSON;

        if (strcmp(key, "provider") == 0) {
            if (!sj_parse_string(&j, provider, sizeof(provider))) return SLATE_BLE_ERR_JSON;
        } else if (strcmp(key, "resource") == 0) {
            if (!sj_parse_string(&j, resource, sizeof(resource))) return SLATE_BLE_ERR_JSON;
        } else if (strcmp(key, "on") == 0) {
            if (!sj_parse_bool(&j, &val.bool_val)) return SLATE_BLE_ERR_JSON;
            if (val.kind == SLATE_VAL_NONE) val.kind = SLATE_VAL_BOOL;
        } else if (strcmp(key, "level") == 0) {
            uint32_t lv = 0u;
            if (!sj_parse_uint(&j, &lv) || lv > 100u) return SLATE_BLE_ERR_JSON;
            val.has_level = true;
            val.level_pct = (uint8_t)lv;
        } else if (strcmp(key, "num") == 0) {
            if (!sj_parse_number(&j, &val.num_val)) return SLATE_BLE_ERR_JSON;
            val.kind = SLATE_VAL_NUMBER;
        } else if (strcmp(key, "unit") == 0) {
            if (!sj_parse_string(&j, val.unit, sizeof(val.unit))) return SLATE_BLE_ERR_JSON;
        } else if (strcmp(key, "text") == 0) {
            if (!sj_parse_string(&j, val.text, sizeof(val.text))) return SLATE_BLE_ERR_JSON;
            val.kind = SLATE_VAL_TEXT;
        } else {
            if (!sj_skip_value(&j)) return SLATE_BLE_ERR_JSON;
        }

        sj_skip_ws(&j);
        if (j.pos >= j.len) return SLATE_BLE_ERR_JSON;
        char sep = j.s[j.pos++];
        if (sep == '}') break;
        if (sep != ',') return SLATE_BLE_ERR_JSON;
    }

    if (provider[0] == '\0' || resource[0] == '\0' || val.kind == SLATE_VAL_NONE) {
        return SLATE_BLE_ERR_STATE;
    }
    return slate_state_publish(&rt->state, provider, resource, &val) == SLATE_STATE_OK
               ? SLATE_BLE_OK
               : SLATE_BLE_ERR_STATE;
}

static slate_ble_status_t dispatch_json(slate_runtime_t *rt, const char *json, size_t len)
{
    slate_json_t j = { .s = json, .len = len, .pos = 0u };
    char op[20];
    char provider[SLATE_PROVIDER_MAX];
    char status_str[16];
    char page_id[SLATE_ID_MAX];
    const char *cfg_ptr = NULL;
    size_t cfg_len = 0u;
    memset(op, 0, sizeof(op));
    memset(provider, 0, sizeof(provider));
    memset(status_str, 0, sizeof(status_str));
    memset(page_id, 0, sizeof(page_id));

    sj_skip_ws(&j);
    if (j.pos >= j.len || j.s[j.pos++] != '{') return SLATE_BLE_ERR_JSON;
    sj_skip_ws(&j);
    if (j.pos < j.len && j.s[j.pos] == '}') return SLATE_BLE_ERR_JSON;

    for (;;) {
        char key[32];
        if (!sj_parse_string(&j, key, sizeof(key))) return SLATE_BLE_ERR_JSON;
        sj_skip_ws(&j);
        if (j.pos >= j.len || j.s[j.pos++] != ':') return SLATE_BLE_ERR_JSON;

        if (strcmp(key, "op") == 0) {
            if (!sj_parse_string(&j, op, sizeof(op))) return SLATE_BLE_ERR_JSON;
        } else if (strcmp(key, "config") == 0) {
            if (!sj_slice_value(&j, &cfg_ptr, &cfg_len)) return SLATE_BLE_ERR_JSON;
        } else if (strcmp(key, "provider") == 0) {
            if (!sj_parse_string(&j, provider, sizeof(provider))) return SLATE_BLE_ERR_JSON;
        } else if (strcmp(key, "status") == 0) {
            if (!sj_parse_string(&j, status_str, sizeof(status_str))) return SLATE_BLE_ERR_JSON;
        } else if (strcmp(key, "page") == 0) {
            if (!sj_parse_string(&j, page_id, sizeof(page_id))) return SLATE_BLE_ERR_JSON;
        } else {
            if (!sj_skip_value(&j)) return SLATE_BLE_ERR_JSON;
        }

        sj_skip_ws(&j);
        if (j.pos >= j.len) return SLATE_BLE_ERR_JSON;
        char sep = j.s[j.pos++];
        if (sep == '}') break;
        if (sep != ',') return SLATE_BLE_ERR_JSON;
    }

    if (strcmp(op, "config") == 0) {
        if (cfg_ptr == NULL || cfg_len == 0u) return SLATE_BLE_ERR_CONFIG;
        slate_config_t parsed;
        if (slate_config_parse(cfg_ptr, cfg_len, &parsed) != SLATE_CFG_OK) {
            return SLATE_BLE_ERR_CONFIG;
        }
        char prev_page[SLATE_ID_MAX];
        prev_page[0] = '\0';
        if (rt->has_config && rt->active_page < rt->config.page_count) {
            (void)strncpy(prev_page, rt->config.pages[rt->active_page].id, sizeof(prev_page) - 1u);
            prev_page[sizeof(prev_page) - 1u] = '\0';
        }
        if (slate_state_bind(&rt->state, &parsed) != SLATE_STATE_OK) {
            return SLATE_BLE_ERR_STATE;
        }
        rt->config = parsed;
        rt->has_config = true;
        int keep = (prev_page[0] != '\0') ? slate_config_find_page(&rt->config, prev_page) : -1;
        if (keep < 0) {
            keep = slate_config_find_page(&rt->config, rt->config.home_page);
        }
        rt->active_page = (keep >= 0) ? (uint8_t)keep : 0u;
        return SLATE_BLE_OK;
    }
    if (strcmp(op, "state") == 0) {
        return handle_state_object(rt, json, len);
    }
    if (strcmp(op, "provider") == 0) {
        slate_prov_status_t ps = SLATE_PROV_UNKNOWN;
        if (strcmp(status_str, "online") == 0) ps = SLATE_PROV_ONLINE;
        else if (strcmp(status_str, "degraded") == 0) ps = SLATE_PROV_DEGRADED;
        else if (strcmp(status_str, "offline") == 0) ps = SLATE_PROV_OFFLINE;
        else return SLATE_BLE_ERR_STATE;
        return slate_state_set_provider_status(&rt->state, provider, ps) == SLATE_STATE_OK
                   ? SLATE_BLE_OK
                   : SLATE_BLE_ERR_STATE;
    }
    if (strcmp(op, "page") == 0) {
        if (!rt->has_config || page_id[0] == '\0') return SLATE_BLE_ERR_PAGE;
        int idx = slate_config_find_page(&rt->config, page_id);
        if (idx < 0) return SLATE_BLE_ERR_PAGE;
        rt->active_page = (uint8_t)idx;
        return SLATE_BLE_OK;
    }
    return SLATE_BLE_ERR_OP;
}

slate_ble_status_t slate_ble_on_downlink(slate_runtime_t *rt,
                                         const uint8_t *packet, size_t len,
                                         bool link_secured)
{
    if (rt == NULL || packet == NULL) {
        return SLATE_BLE_ERR_NULL;
    }
    if (!link_secured) {
        rt->dropped++;
        return SLATE_BLE_ERR_UNSECURED;
    }
    if (len <= SLATE_BLE_HEADER_BYTES || packet[0] != SLATE_BLE_FRAME_MAGIC) {
        rt->dropped++;
        return SLATE_BLE_ERR_FRAME;
    }
    uint8_t fid = packet[1];
    uint8_t idx = packet[2];
    uint8_t total = packet[3];
    size_t chunk_len = len - SLATE_BLE_HEADER_BYTES;
    if (total == 0u || total > SLATE_BLE_MAX_CHUNKS || idx >= total) {
        rt->asm_rx.active = false;
        rt->dropped++;
        return SLATE_BLE_ERR_FRAME;
    }
    if (idx == 0u) {
        rt->asm_rx.active = true;
        rt->asm_rx.frame_id = fid;
        rt->asm_rx.expected_total = total;
        rt->asm_rx.next_index = 0u;
        rt->asm_rx.buffered = 0u;
    } else if (!rt->asm_rx.active || fid != rt->asm_rx.frame_id ||
               total != rt->asm_rx.expected_total || idx != rt->asm_rx.next_index) {
        rt->asm_rx.active = false;
        rt->dropped++;
        return SLATE_BLE_ERR_FRAME;
    }
    if (rt->asm_rx.buffered + chunk_len > SLATE_BLE_MAX_PAYLOAD) {
        rt->asm_rx.active = false;
        rt->dropped++;
        return SLATE_BLE_ERR_OVERSIZE;
    }
    memcpy(rt->asm_rx.buf + rt->asm_rx.buffered, packet + SLATE_BLE_HEADER_BYTES, chunk_len);
    rt->asm_rx.buffered += chunk_len;
    rt->asm_rx.next_index = (uint8_t)(idx + 1u);

    if (rt->asm_rx.next_index < rt->asm_rx.expected_total) {
        return SLATE_BLE_INCOMPLETE;
    }
    size_t total_len = rt->asm_rx.buffered;
    rt->asm_rx.buf[total_len] = '\0';
    rt->asm_rx.active = false;

    slate_ble_status_t st = dispatch_json(rt, (const char *)rt->asm_rx.buf, total_len);
    if (st == SLATE_BLE_OK) {
        rt->accepted++;
    } else {
        rt->dropped++;
    }
    return st;
}

slate_ble_status_t slate_direct_on_http_state(slate_runtime_t *rt,
                                              const char *json, size_t len)
{
#if defined(CONFIG_COMPANION_SLATE_WIFI_DIRECT) && CONFIG_COMPANION_SLATE_WIFI_DIRECT
    if (rt == NULL || json == NULL || len == 0u) {
        return SLATE_BLE_ERR_NULL;
    }
    slate_ble_status_t st = handle_state_object(rt, json, len);
    if (st == SLATE_BLE_OK) {
        rt->accepted++;
    } else {
        rt->dropped++;
    }
    return st;
#else
    (void)rt;
    (void)json;
    (void)len;
    return SLATE_DIRECT_ERR_DISABLED;
#endif
}
