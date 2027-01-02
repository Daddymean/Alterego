/*
 * Slate — provider-neutral state store implementation (zero dynamic allocation).
 *
 * Adapted from mateuszsikora/slate firmware/components/slate_state (MIT).
 * Upstream: https://github.com/mateuszsikora/slate
 * Commit: df92781b02f48c96a5254f47443eecc3285672a5
 * SPDX-License-Identifier: MIT
 */
#include "slate_state.h"

#include <string.h>

void slate_state_init(slate_state_store_t *st)
{
    if (st == NULL) {
        return;
    }
    memset(st, 0, sizeof(*st));
}

static int find_entry(const slate_state_store_t *st, const char *provider, const char *resource)
{
    for (size_t i = 0u; i < st->entry_count; i++) {
        if (strcmp(st->entries[i].provider, provider) == 0 &&
            strcmp(st->entries[i].resource, resource) == 0) {
            return (int)i;
        }
    }
    return -1;
}

static int find_provider(const slate_state_store_t *st, const char *provider)
{
    for (size_t i = 0u; i < st->provider_count; i++) {
        if (strcmp(st->providers[i].provider, provider) == 0) {
            return (int)i;
        }
    }
    return -1;
}

slate_state_status_t slate_state_bind(slate_state_store_t *st, const slate_config_t *cfg)
{
    if (st == NULL || cfg == NULL) {
        return SLATE_STATE_ERR_NULL;
    }
    slate_state_store_t next;
    memset(&next, 0, sizeof(next));
    next.generation = st->generation + 1u;

    for (uint8_t p = 0u; p < cfg->page_count; p++) {
        const slate_page_t *pg = &cfg->pages[p];
        for (uint8_t t = 0u; t < pg->tile_count; t++) {
            const slate_tile_t *tile = &pg->tiles[t];
            if (!tile->has_binding) {
                continue;
            }
            if (find_entry(&next, tile->provider, tile->resource) >= 0) {
                continue;
            }
            if (next.entry_count >= SLATE_MAX_BINDINGS) {
                return SLATE_STATE_ERR_CAPACITY;
            }
            slate_state_entry_t *e = &next.entries[next.entry_count++];
            (void)strncpy(e->provider, tile->provider, sizeof(e->provider) - 1u);
            (void)strncpy(e->resource, tile->resource, sizeof(e->resource) - 1u);
            e->component = tile->component;
            e->stale = false;
            e->has_value = false;
        }
    }
    *st = next;
    return SLATE_STATE_OK;
}

slate_state_status_t slate_state_publish(slate_state_store_t *st, const char *provider,
                                         const char *resource, const slate_val_t *val)
{
    if (st == NULL || provider == NULL || resource == NULL || val == NULL) {
        return SLATE_STATE_ERR_NULL;
    }
    int idx = find_entry(st, provider, resource);
    if (idx < 0) {
        return SLATE_STATE_ERR_UNBOUND;
    }
    slate_state_entry_t *e = &st->entries[idx];
    e->val = *val;
    e->has_value = true;
    e->stale = false;
    st->generation++;
    e->generation = st->generation;
    return SLATE_STATE_OK;
}

slate_state_status_t slate_state_set_provider_status(slate_state_store_t *st,
                                                     const char *provider,
                                                     slate_prov_status_t status)
{
    if (st == NULL || provider == NULL || provider[0] == '\0') {
        return SLATE_STATE_ERR_NULL;
    }
    int pidx = find_provider(st, provider);
    if (pidx < 0) {
        if (st->provider_count >= SLATE_MAX_PROVIDERS) {
            return SLATE_STATE_ERR_CAPACITY;
        }
        pidx = (int)st->provider_count++;
        (void)strncpy(st->providers[pidx].provider, provider,
                      sizeof(st->providers[pidx].provider) - 1u);
    }
    st->providers[pidx].status = status;

    /* Per Slate §5.2: offline marks bound entries stale; degraded keeps them fresh. */
    bool mark_stale = (status == SLATE_PROV_OFFLINE);
    for (size_t i = 0u; i < st->entry_count; i++) {
        if (strcmp(st->entries[i].provider, provider) == 0) {
            st->entries[i].stale = mark_stale;
        }
    }
    st->generation++;
    return SLATE_STATE_OK;
}

const slate_state_entry_t *slate_state_get(const slate_state_store_t *st,
                                           const char *provider,
                                           const char *resource)
{
    if (st == NULL || provider == NULL || resource == NULL) {
        return NULL;
    }
    int idx = find_entry(st, provider, resource);
    return (idx >= 0) ? &st->entries[idx] : NULL;
}
