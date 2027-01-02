/*
 * Slate — bounded zero-malloc JSON parser and declarative watch dashboard model.
 *
 * Adapted from mateuszsikora/slate firmware/components/slate_config (MIT).
 * Upstream: https://github.com/mateuszsikora/slate
 * Commit: df92781b02f48c96a5254f47443eecc3285672a5
 * SPDX-License-Identifier: MIT
 */
#include "slate_config.h"
#include "slate_json_internal.h"

#include <stdlib.h>
#include <string.h>

void sj_skip_ws(slate_json_t *j)
{
    while (j->pos < j->len) {
        char c = j->s[j->pos];
        if (c == ' ' || c == '\t' || c == '\r' || c == '\n') {
            j->pos++;
        } else {
            break;
        }
    }
}

bool sj_parse_string(slate_json_t *j, char *out, size_t cap)
{
    sj_skip_ws(j);
    if (j->pos >= j->len || j->s[j->pos] != '"' || out == NULL || cap == 0u) {
        return false;
    }
    j->pos++;
    size_t w = 0u;
    while (j->pos < j->len) {
        unsigned char uc = (unsigned char)j->s[j->pos++];
        if (uc == '"') {
            out[w] = '\0';
            return true;
        }
        if (uc < 0x20u) {
            return false;
        }
        char ch = (char)uc;
        if (uc == '\\') {
            if (j->pos >= j->len) {
                return false;
            }
            char esc = j->s[j->pos++];
            switch (esc) {
            case '"':  ch = '"';  break;
            case '\\': ch = '\\'; break;
            case '/':  ch = '/';  break;
            case 'n':  ch = '\n'; break;
            case 'r':  ch = '\r'; break;
            case 't':  ch = '\t'; break;
            default:   return false;
            }
        }
        if (w + 1u >= cap) {
            return false;
        }
        out[w++] = ch;
    }
    return false;
}

bool sj_parse_bool(slate_json_t *j, bool *out)
{
    sj_skip_ws(j);
    if (j->len - j->pos >= 4u && memcmp(j->s + j->pos, "true", 4) == 0) {
        j->pos += 4u;
        *out = true;
        return true;
    }
    if (j->len - j->pos >= 5u && memcmp(j->s + j->pos, "false", 5) == 0) {
        j->pos += 5u;
        *out = false;
        return true;
    }
    return false;
}

bool sj_parse_number(slate_json_t *j, double *out)
{
    sj_skip_ws(j);
    if (j->pos >= j->len || out == NULL) {
        return false;
    }
    char numbuf[40];
    size_t start = j->pos;
    size_t n = 0u;
    while (j->pos < j->len) {
        char c = j->s[j->pos];
        bool ok = (c >= '0' && c <= '9') || c == '-' || c == '+' ||
                  c == '.' || c == 'e' || c == 'E';
        if (!ok) {
            break;
        }
        if (n + 1u >= sizeof(numbuf)) {
            return false;
        }
        numbuf[n++] = c;
        j->pos++;
    }
    if (n == 0u || j->pos == start) {
        return false;
    }
    numbuf[n] = '\0';
    char *endptr = NULL;
    double val = strtod(numbuf, &endptr);
    if (endptr == numbuf || *endptr != '\0') {
        return false;
    }
    *out = val;
    return true;
}

bool sj_parse_uint(slate_json_t *j, uint32_t *out)
{
    sj_skip_ws(j);
    if (j->pos >= j->len || out == NULL) {
        return false;
    }
    if (j->s[j->pos] < '0' || j->s[j->pos] > '9') {
        return false;
    }
    uint64_t acc = 0u;
    while (j->pos < j->len && j->s[j->pos] >= '0' && j->s[j->pos] <= '9') {
        acc = acc * 10u + (uint64_t)(j->s[j->pos++] - '0');
        if (acc > UINT32_MAX) {
            return false;
        }
    }
    *out = (uint32_t)acc;
    return true;
}

static bool skip_value_depth(slate_json_t *j, unsigned depth)
{
    if (depth > 8u) {
        return false;
    }
    sj_skip_ws(j);
    if (j->pos >= j->len) {
        return false;
    }
    char c = j->s[j->pos];
    if (c == '"') {
        j->pos++;
        while (j->pos < j->len) {
            char sc = j->s[j->pos++];
            if (sc == '\\') {
                if (j->pos >= j->len) return false;
                j->pos++;
            } else if (sc == '"') {
                return true;
            }
        }
        return false;
    }
    if (c == '{' || c == '[') {
        char close = (c == '{') ? '}' : ']';
        j->pos++;
        sj_skip_ws(j);
        if (j->pos < j->len && j->s[j->pos] == close) {
            j->pos++;
            return true;
        }
        for (;;) {
            sj_skip_ws(j);
            if (c == '{') {
                char key_tmp[64];
                if (!sj_parse_string(j, key_tmp, sizeof(key_tmp))) return false;
                sj_skip_ws(j);
                if (j->pos >= j->len || j->s[j->pos++] != ':') return false;
            }
            if (!skip_value_depth(j, depth + 1u)) return false;
            sj_skip_ws(j);
            if (j->pos >= j->len) return false;
            char sep = j->s[j->pos++];
            if (sep == close) return true;
            if (sep != ',') return false;
        }
    }
    if (c == 't') {
        bool b = false;
        return sj_parse_bool(j, &b);
    }
    if (c == 'f') {
        bool b = false;
        return sj_parse_bool(j, &b);
    }
    if (c == 'n') {
        if (j->len - j->pos >= 4u && memcmp(j->s + j->pos, "null", 4) == 0) {
            j->pos += 4u;
            return true;
        }
        return false;
    }
    double d = 0.0;
    return sj_parse_number(j, &d);
}

bool sj_skip_value(slate_json_t *j)
{
    return skip_value_depth(j, 0u);
}

bool sj_slice_value(slate_json_t *j, const char **out_ptr, size_t *out_len)
{
    sj_skip_ws(j);
    size_t start = j->pos;
    if (!sj_skip_value(j)) {
        return false;
    }
    *out_ptr = j->s + start;
    *out_len = j->pos - start;
    return true;
}

const char *slate_cfg_status_str(slate_cfg_status_t st)
{
    switch (st) {
    case SLATE_CFG_OK:            return "ok";
    case SLATE_CFG_ERR_NULL:      return "null";
    case SLATE_CFG_ERR_JSON:      return "json";
    case SLATE_CFG_ERR_SCHEMA:    return "schema";
    case SLATE_CFG_ERR_HOME_PAGE: return "home_page";
    case SLATE_CFG_ERR_DUP_PAGE:  return "dup_page";
    case SLATE_CFG_ERR_LIMIT:     return "limit";
    case SLATE_CFG_ERR_TYPE:      return "type";
    case SLATE_CFG_ERR_BOUNDS:    return "bounds";
    case SLATE_CFG_ERR_OVERLAP:   return "overlap";
    default:                      return "unknown";
    }
}

const char *slate_component_name(slate_component_type_t comp)
{
    switch (comp) {
    case SLATE_COMP_LIGHT:  return "light";
    case SLATE_COMP_COVER:  return "cover";
    case SLATE_COMP_SENSOR: return "sensor";
    case SLATE_COMP_SCENE:  return "scene";
    case SLATE_COMP_STATUS: return "status";
    default:                return "unknown";
    }
}

static slate_component_type_t parse_component(const char *name)
{
    if (strcmp(name, "light") == 0)  return SLATE_COMP_LIGHT;
    if (strcmp(name, "cover") == 0)  return SLATE_COMP_COVER;
    if (strcmp(name, "sensor") == 0) return SLATE_COMP_SENSOR;
    if (strcmp(name, "scene") == 0)  return SLATE_COMP_SCENE;
    if (strcmp(name, "status") == 0) return SLATE_COMP_STATUS;
    return SLATE_COMP_UNKNOWN;
}

static slate_cfg_status_t parse_tile(slate_json_t *j, slate_tile_t *t)
{
    memset(t, 0, sizeof(*t));
    sj_skip_ws(j);
    if (j->pos >= j->len || j->s[j->pos++] != '{') {
        return SLATE_CFG_ERR_JSON;
    }
    bool have_id = false;
    bool have_type = false;
    bool have_col = false;
    bool have_row = false;
    bool have_w = false;
    bool have_h = false;

    sj_skip_ws(j);
    if (j->pos < j->len && j->s[j->pos] == '}') {
        j->pos++;
        return SLATE_CFG_ERR_TYPE;
    }

    for (;;) {
        char key[32];
        if (!sj_parse_string(j, key, sizeof(key))) return SLATE_CFG_ERR_JSON;
        sj_skip_ws(j);
        if (j->pos >= j->len || j->s[j->pos++] != ':') return SLATE_CFG_ERR_JSON;

        if (strcmp(key, "id") == 0) {
            if (!sj_parse_string(j, t->id, sizeof(t->id)) || t->id[0] == '\0') return SLATE_CFG_ERR_JSON;
            have_id = true;
        } else if (strcmp(key, "type") == 0) {
            char typ[20];
            if (!sj_parse_string(j, typ, sizeof(typ))) return SLATE_CFG_ERR_JSON;
            t->component = parse_component(typ);
            if (t->component == SLATE_COMP_UNKNOWN) return SLATE_CFG_ERR_TYPE;
            have_type = true;
        } else if (strcmp(key, "label") == 0) {
            if (!sj_parse_string(j, t->label, sizeof(t->label))) return SLATE_CFG_ERR_JSON;
        } else if (strcmp(key, "provider") == 0) {
            if (!sj_parse_string(j, t->provider, sizeof(t->provider))) return SLATE_CFG_ERR_JSON;
        } else if (strcmp(key, "resource") == 0) {
            if (!sj_parse_string(j, t->resource, sizeof(t->resource))) return SLATE_CFG_ERR_JSON;
        } else if (strcmp(key, "col") == 0) {
            uint32_t v = 0u;
            if (!sj_parse_uint(j, &v) || v > 255u) return SLATE_CFG_ERR_BOUNDS;
            t->col = (uint8_t)v;
            have_col = true;
        } else if (strcmp(key, "row") == 0) {
            uint32_t v = 0u;
            if (!sj_parse_uint(j, &v) || v > 255u) return SLATE_CFG_ERR_BOUNDS;
            t->row = (uint8_t)v;
            have_row = true;
        } else if (strcmp(key, "w") == 0) {
            uint32_t v = 0u;
            if (!sj_parse_uint(j, &v) || v > 255u) return SLATE_CFG_ERR_BOUNDS;
            t->w = (uint8_t)v;
            have_w = true;
        } else if (strcmp(key, "h") == 0) {
            uint32_t v = 0u;
            if (!sj_parse_uint(j, &v) || v > 255u) return SLATE_CFG_ERR_BOUNDS;
            t->h = (uint8_t)v;
            have_h = true;
        } else {
            if (!sj_skip_value(j)) return SLATE_CFG_ERR_JSON;
        }

        sj_skip_ws(j);
        if (j->pos >= j->len) return SLATE_CFG_ERR_JSON;
        char sep = j->s[j->pos++];
        if (sep == '}') break;
        if (sep != ',') return SLATE_CFG_ERR_JSON;
    }

    if (!have_id || !have_type || !have_col || !have_row || !have_w || !have_h) {
        return SLATE_CFG_ERR_JSON;
    }
    if (t->w == 0u || t->h == 0u ||
        (uint32_t)t->col + (uint32_t)t->w > SLATE_GRID_COLS ||
        (uint32_t)t->row + (uint32_t)t->h > SLATE_GRID_ROWS) {
        return SLATE_CFG_ERR_BOUNDS;
    }
    t->has_binding = (t->provider[0] != '\0' && t->resource[0] != '\0');
    return SLATE_CFG_OK;
}

static slate_cfg_status_t parse_page(slate_json_t *j, slate_page_t *pg)
{
    memset(pg, 0, sizeof(*pg));
    sj_skip_ws(j);
    if (j->pos >= j->len || j->s[j->pos++] != '{') {
        return SLATE_CFG_ERR_JSON;
    }
    bool have_id = false;
    bool occ[SLATE_GRID_ROWS][SLATE_GRID_COLS];
    memset(occ, 0, sizeof(occ));

    sj_skip_ws(j);
    if (j->pos < j->len && j->s[j->pos] == '}') {
        j->pos++;
        return SLATE_CFG_ERR_JSON;
    }

    for (;;) {
        char key[32];
        if (!sj_parse_string(j, key, sizeof(key))) return SLATE_CFG_ERR_JSON;
        sj_skip_ws(j);
        if (j->pos >= j->len || j->s[j->pos++] != ':') return SLATE_CFG_ERR_JSON;

        if (strcmp(key, "id") == 0) {
            if (!sj_parse_string(j, pg->id, sizeof(pg->id)) || pg->id[0] == '\0') {
                return SLATE_CFG_ERR_JSON;
            }
            have_id = true;
        } else if (strcmp(key, "title") == 0) {
            if (!sj_parse_string(j, pg->title, sizeof(pg->title))) return SLATE_CFG_ERR_JSON;
        } else if (strcmp(key, "tiles") == 0) {
            sj_skip_ws(j);
            if (j->pos >= j->len || j->s[j->pos++] != '[') return SLATE_CFG_ERR_JSON;
            sj_skip_ws(j);
            if (j->pos < j->len && j->s[j->pos] == ']') {
                j->pos++;
            } else {
                for (;;) {
                    if (pg->tile_count >= SLATE_MAX_TILES_PER_PAGE) return SLATE_CFG_ERR_LIMIT;
                    slate_tile_t *t = &pg->tiles[pg->tile_count];
                    slate_cfg_status_t st = parse_tile(j, t);
                    if (st != SLATE_CFG_OK) return st;
                    for (uint8_t r = t->row; r < (uint8_t)(t->row + t->h); r++) {
                        for (uint8_t c = t->col; c < (uint8_t)(t->col + t->w); c++) {
                            if (occ[r][c]) return SLATE_CFG_ERR_OVERLAP;
                            occ[r][c] = true;
                        }
                    }
                    pg->tile_count++;
                    sj_skip_ws(j);
                    if (j->pos >= j->len) return SLATE_CFG_ERR_JSON;
                    char sep = j->s[j->pos++];
                    if (sep == ']') break;
                    if (sep != ',') return SLATE_CFG_ERR_JSON;
                }
            }
        } else {
            if (!sj_skip_value(j)) return SLATE_CFG_ERR_JSON;
        }

        sj_skip_ws(j);
        if (j->pos >= j->len) return SLATE_CFG_ERR_JSON;
        char sep = j->s[j->pos++];
        if (sep == '}') break;
        if (sep != ',') return SLATE_CFG_ERR_JSON;
    }

    return have_id ? SLATE_CFG_OK : SLATE_CFG_ERR_JSON;
}

slate_cfg_status_t slate_config_parse(const char *json, size_t len, slate_config_t *out)
{
    if (json == NULL || out == NULL || len == 0u) {
        return SLATE_CFG_ERR_NULL;
    }
    slate_config_t tmp;
    memset(&tmp, 0, sizeof(tmp));
    slate_json_t j = { .s = json, .len = len, .pos = 0u };
    bool have_schema = false;
    bool have_home = false;
    bool have_pages = false;

    sj_skip_ws(&j);
    if (j.pos >= j.len || j.s[j.pos++] != '{') {
        return SLATE_CFG_ERR_JSON;
    }
    sj_skip_ws(&j);
    if (j.pos < j.len && j.s[j.pos] == '}') {
        return SLATE_CFG_ERR_SCHEMA;
    }

    for (;;) {
        char key[32];
        if (!sj_parse_string(&j, key, sizeof(key))) return SLATE_CFG_ERR_JSON;
        sj_skip_ws(&j);
        if (j.pos >= j.len || j.s[j.pos++] != ':') return SLATE_CFG_ERR_JSON;

        if (strcmp(key, "schema") == 0) {
            if (!sj_parse_uint(&j, &tmp.schema)) return SLATE_CFG_ERR_SCHEMA;
            have_schema = true;
        } else if (strcmp(key, "home_page") == 0) {
            if (!sj_parse_string(&j, tmp.home_page, sizeof(tmp.home_page)) ||
                tmp.home_page[0] == '\0') {
                return SLATE_CFG_ERR_HOME_PAGE;
            }
            have_home = true;
        } else if (strcmp(key, "pages") == 0) {
            sj_skip_ws(&j);
            if (j.pos >= j.len || j.s[j.pos++] != '[') return SLATE_CFG_ERR_JSON;
            sj_skip_ws(&j);
            if (j.pos < j.len && j.s[j.pos] == ']') {
                j.pos++;
            } else {
                for (;;) {
                    if (tmp.page_count >= SLATE_MAX_PAGES) return SLATE_CFG_ERR_LIMIT;
                    slate_page_t *pg = &tmp.pages[tmp.page_count];
                    slate_cfg_status_t st = parse_page(&j, pg);
                    if (st != SLATE_CFG_OK) return st;
                    for (uint8_t i = 0u; i < tmp.page_count; i++) {
                        if (strcmp(tmp.pages[i].id, pg->id) == 0) {
                            return SLATE_CFG_ERR_DUP_PAGE;
                        }
                    }
                    tmp.page_count++;
                    sj_skip_ws(&j);
                    if (j.pos >= j.len) return SLATE_CFG_ERR_JSON;
                    char sep = j.s[j.pos++];
                    if (sep == ']') break;
                    if (sep != ',') return SLATE_CFG_ERR_JSON;
                }
            }
            have_pages = true;
        } else {
            if (!sj_skip_value(&j)) return SLATE_CFG_ERR_JSON;
        }

        sj_skip_ws(&j);
        if (j.pos >= j.len) return SLATE_CFG_ERR_JSON;
        char sep = j.s[j.pos++];
        if (sep == '}') break;
        if (sep != ',') return SLATE_CFG_ERR_JSON;
    }

    if (!have_schema || tmp.schema < SLATE_SCHEMA_MIN || tmp.schema > SLATE_SCHEMA_MAX) {
        return SLATE_CFG_ERR_SCHEMA;
    }
    if (!have_pages || tmp.page_count == 0u) {
        return SLATE_CFG_ERR_HOME_PAGE;
    }
    if (!have_home || slate_config_find_page(&tmp, tmp.home_page) < 0) {
        return SLATE_CFG_ERR_HOME_PAGE;
    }
    *out = tmp;
    return SLATE_CFG_OK;
}

int slate_config_find_page(const slate_config_t *cfg, const char *page_id)
{
    if (cfg == NULL || page_id == NULL) {
        return -1;
    }
    for (uint8_t i = 0u; i < cfg->page_count; i++) {
        if (strcmp(cfg->pages[i].id, page_id) == 0) {
            return (int)i;
        }
    }
    return -1;
}
