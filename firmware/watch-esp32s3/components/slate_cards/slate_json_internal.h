/*
 * Internal bounded JSON cursor helpers shared between slate_config.c and
 * slate_ble_transport.c. Zero dynamic allocation.
 * SPDX-License-Identifier: MIT
 */
#ifndef SLATE_JSON_INTERNAL_H
#define SLATE_JSON_INTERNAL_H

#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>

typedef struct {
    const char *s;
    size_t len;
    size_t pos;
} slate_json_t;

void sj_skip_ws(slate_json_t *j);
bool sj_parse_string(slate_json_t *j, char *out, size_t cap);
bool sj_parse_bool(slate_json_t *j, bool *out);
bool sj_parse_number(slate_json_t *j, double *out);
bool sj_parse_uint(slate_json_t *j, uint32_t *out);
bool sj_skip_value(slate_json_t *j);
bool sj_slice_value(slate_json_t *j, const char **out_ptr, size_t *out_len);

#endif /* SLATE_JSON_INTERNAL_H */
