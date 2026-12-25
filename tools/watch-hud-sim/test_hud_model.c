/* Host unit tests for the HUD model and the section 15 preview parser. SPDX-License-Identifier: MIT */
#include "hud_model.h"

#include <stdio.h>
#include <string.h>

static int failures, checks;
#define CHECK(c) do { checks++; if(!(c)) { failures++; printf("FAIL %s:%d: %s\n", __FILE__, __LINE__, #c); } } while(0)

static hud_parse_result_t P(const char * s, hud_msg_t * m) { return hud_parse_message(s, strlen(s), m); }

static void test_parser(void)
{
    hud_msg_t m;
    CHECK(P("{\"v\":1,\"dev\":\"watch-01\",\"ep\":1,\"seq\":1,\"ts\":1766000000000,\"ttl_ms\":5000,\"type\":\"reply\",\"body\":{\"turn\":7,\"text\":\"Hello\",\"final\":true}}", &m) == HUD_PARSE_OK);
    CHECK(m.kind == HUD_MSG_REPLY && m.turn == 7 && m.final && !strcmp(m.text, "Hello"));
    CHECK(P("{\"type\":\"state\",\"body\":{\"state\":\"thinking\"}}", &m) == HUD_PARSE_OK && m.wire_state == HUD_THINKING);
    CHECK(P(" { \"body\" : { \"state\" : \"ready\" } , \"type\" : \"state\" } ", &m) == HUD_PARSE_OK && m.wire_state == HUD_READY);
    CHECK(P("{\"type\":\"supersede\",\"body\":{\"turn\":4294967295}}", &m) == HUD_PARSE_OK && m.turn == 4294967295u);
    CHECK(P("{\"type\":\"supersede\",\"body\":{\"turn\":4294967296}}", &m) == HUD_PARSE_ERR_VALUE);
    CHECK(P("{\"type\":\"state\",\"body\":{\"state\":\"listening\"}}", &m) == HUD_PARSE_ERR_VALUE);
    CHECK(P("{\"type\":\"haptic\",\"body\":{\"turn\":1}}", &m) == HUD_PARSE_ERR_SCHEMA);
    CHECK(P("{\"type\":\"reply\",\"body\":{\"turn\":1,\"text\":\"x\"}}", &m) == HUD_PARSE_ERR_SCHEMA);
    CHECK(P("{\"type\":\"reply\",\"body\":{\"turn\":1,\"turn\":2,\"text\":\"x\",\"final\":true}}", &m) == HUD_PARSE_ERR_SCHEMA);
    CHECK(P("{\"type\":\"reply\",\"type\":\"reply\",\"body\":{\"turn\":1,\"text\":\"x\",\"final\":true}}", &m) == HUD_PARSE_ERR_SCHEMA);
    CHECK(P("{\"type\":\"reply\",\"body\":{\"turn\":1.0,\"text\":\"x\",\"final\":true}}", &m) == HUD_PARSE_ERR_SCHEMA);
    CHECK(P("{\"type\":\"reply\",\"body\":{\"turn\":-1,\"text\":\"x\",\"final\":true}}", &m) == HUD_PARSE_ERR_SCHEMA);
    CHECK(P("{\"type\":\"reply\",\"body\":{\"turn\":01,\"text\":\"x\",\"final\":true}}", &m) == HUD_PARSE_ERR_JSON);
    CHECK(P("{\"type\":\"reply\",\"body\":{\"turn\":1,\"text\":\"x\",\"final\":1}}", &m) == HUD_PARSE_ERR_SCHEMA);
    CHECK(P("{\"type\":\"reply\",\"body\":{\"turn\":1,\"text\":\"x\",\"final\":true}} x", &m) == HUD_PARSE_ERR_JSON);
    CHECK(P("{\"type\":\"state\",\"body\":{\"state\":\"id\\u0000le\"}}", &m) == HUD_PARSE_ERR_JSON);
    CHECK(P("{\"type\":\"reply\",\"body\":{\"turn\":1,\"text\":\"\\ud800\",\"final\":true}}", &m) == HUD_PARSE_ERR_JSON);
    CHECK(P("{\"type\":\"reply\",\"body\":{\"turn\":1,\"text\":\"\\ud83d\\ude00\",\"final\":true}}", &m) == HUD_PARSE_OK && m.text_len == 4);
    CHECK(P("{\"v\":2,\"type\":\"state\",\"body\":{\"state\":\"idle\"}}", &m) == HUD_PARSE_ERR_VALUE);
    CHECK(P("{\"type\":\"state\",\"extra\":1,\"body\":{\"state\":\"idle\"}}", &m) == HUD_PARSE_ERR_SCHEMA);
    CHECK(P("{\"type\":\"supersede\",\"body\":{\"turn\":1,\"text\":\"x\"}}", &m) == HUD_PARSE_ERR_SCHEMA);
    const char bad_utf8[] = "{\"type\":\"reply\",\"body\":{\"turn\":1,\"text\":\"\xC3\x28\",\"final\":true}}";
    CHECK(hud_parse_message(bad_utf8, sizeof(bad_utf8) - 1, &m) == HUD_PARSE_ERR_JSON);

    /* 280 vs 281 code points, counting multibyte characters as one. */
    char buf[2048];
    for(int count = 280; count <= 281; count++) {
        int n = snprintf(buf, sizeof(buf), "{\"type\":\"reply\",\"body\":{\"turn\":1,\"text\":\"");
        /* Mix ASCII and 2-byte characters so code points, not bytes, are counted. */
        size_t bytes = 0;
        for(int i = 0; i < count; i++) {
            if(i % 2) { memcpy(buf + n, "\xC3\xA9", 2); n += 2; bytes += 2; }
            else { buf[n++] = 'a'; bytes += 1; }
        }
        n += snprintf(buf + n, sizeof(buf) - n, "\",\"final\":false}}");
        hud_parse_result_t r = hud_parse_message(buf, (size_t)n, &m);
        CHECK(count == 280 ? (r == HUD_PARSE_OK && m.text_len == bytes) : r == HUD_PARSE_ERR_VALUE);
    }
    /* Envelope over 512 bytes. */
    memset(buf, ' ', 600);
    CHECK(hud_parse_message(buf, 513, &m) == HUD_PARSE_ERR_TOO_LARGE);
}

static void apply(hud_model_t * h, const char * s)
{
    hud_msg_t m;
    if(P(s, &m) != HUD_PARSE_OK) { failures++; printf("FAIL parse %s\n", s); return; }
    hud_model_apply(h, &m);
}

static void test_model(void)
{
    hud_model_t h;
    hud_model_init(&h);
    CHECK(h.state == HUD_IDLE);
    hud_model_set_listening(&h);
    CHECK(h.state == HUD_LISTENING);
    apply(&h, "{\"type\":\"state\",\"body\":{\"state\":\"thinking\"}}");
    CHECK(h.state == HUD_THINKING);
    apply(&h, "{\"type\":\"reply\",\"body\":{\"turn\":7,\"text\":\"partial\",\"final\":false}}");
    CHECK(h.state == HUD_REPLYING && h.reply_visible && !h.haptic);
    apply(&h, "{\"type\":\"reply\",\"body\":{\"turn\":7,\"text\":\"complete\",\"final\":true}}");
    CHECK(h.reply_final && h.haptic && h.haptic_count == 1 && !strcmp(h.reply_text, "complete"));
    apply(&h, "{\"type\":\"reply\",\"body\":{\"turn\":6,\"text\":\"old\",\"final\":true}}");
    CHECK(h.reply_turn == 7 && !strcmp(h.reply_text, "complete") && h.haptic_count == 1);
    apply(&h, "{\"type\":\"supersede\",\"body\":{\"turn\":6}}");
    CHECK(h.reply_visible); /* shown turn 7 > 6: not cleared */
    apply(&h, "{\"type\":\"supersede\",\"body\":{\"turn\":7}}");
    CHECK(!h.reply_visible && !h.haptic && h.state == HUD_THINKING);
    apply(&h, "{\"type\":\"reply\",\"body\":{\"turn\":7,\"text\":\"late\",\"final\":true}}");
    CHECK(!h.reply_visible);
    apply(&h, "{\"type\":\"reply\",\"body\":{\"turn\":8,\"text\":\"new\",\"final\":false}}");
    CHECK(h.reply_visible && h.reply_turn == 8);
    apply(&h, "{\"type\":\"state\",\"body\":{\"state\":\"ready\"}}");
    CHECK(h.state == HUD_READY && !h.reply_visible);
    hud_model_reset_link(&h);
    CHECK(h.state == HUD_IDLE && !h.have_superseded && !h.have_shown_turn);
    apply(&h, "{\"type\":\"reply\",\"body\":{\"turn\":1,\"text\":\"after reset\",\"final\":true}}");
    CHECK(h.reply_visible && h.reply_turn == 1);
}

int main(void)
{
    test_parser();
    test_model();
    printf("test_hud_model: %d checks, %d failure(s)\n", checks, failures);
    return failures ? 1 : 0;
}
