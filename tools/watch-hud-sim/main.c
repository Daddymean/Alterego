/*
 * 410x502 LVGL 9 + SDL2 desktop simulator for the Waveshare ESP32-S3-Touch-AMOLED-2.06
 * somatic HUD. Desktop only: never built into the watch firmware.
 *
 * SPDX-License-Identifier: MIT
 */
#include "lvgl.h"
#include "src/drivers/sdl/lv_sdl_keyboard.h"
#include "src/drivers/sdl/lv_sdl_mouse.h"
#include "src/drivers/sdl/lv_sdl_window.h"
#include <SDL2/SDL.h>

#include "hud_model.h"
#include "hud_view.h"

#include <errno.h>
#include <fcntl.h>
#include <stdbool.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <unistd.h>

static hud_model_t model;
static uint32_t anim_tick;
static uint32_t fake_tick;
static uint32_t tick_cb(void) { return fake_tick; }

static const char * SAMPLE_REPLY =
    "Your 3 pm swap meet pickup is confirmed. Bring the coin binder and the receipt folder.";

/* ---------------- payload helpers ---------------- */

static bool view_ready;

static void refresh(void)
{
    if(!view_ready) return; /* --preview-stdin has no display */
    hud_view_update(&model, anim_tick);
}

static bool feed_line(const char * line, size_t len, bool verbose)
{
    while(len && (line[len - 1] == '\n' || line[len - 1] == '\r' || line[len - 1] == ' ')) len--;
    if(len == 0 || line[0] == '#') return true;
    hud_msg_t msg;
    hud_parse_result_t pr = hud_parse_message(line, len, &msg);
    if(pr != HUD_PARSE_OK) {
        fprintf(stderr, "reject: %s: %.*s\n", hud_parse_result_str(pr), (int)len, line);
        return false;
    }
    hud_apply_result_t ar = hud_model_apply(&model, &msg);
    if(verbose) {
        const char * kind = msg.kind == HUD_MSG_STATE ? "state" : msg.kind == HUD_MSG_REPLY ? "reply" : "supersede";
        printf("{\"applied\":\"%s\",\"kind\":\"%s\",\"hud\":\"%s\",\"reply_visible\":%s,\"haptic\":%s}\n",
               ar == HUD_APPLIED ? "yes" : ar == HUD_IGNORED_STALE_TURN ? "ignored-stale-turn" : "ignored-superseded",
               kind, hud_state_name(model.state), model.reply_visible ? "true" : "false",
               model.haptic ? "true" : "false");
        fflush(stdout);
    }
    refresh();
    return true;
}

static void feed(const char * json) { feed_line(json, strlen(json), false); }

static void key_action(int k)
{
    switch(k) {
        case '1': feed("{\"type\":\"state\",\"body\":{\"state\":\"idle\"}}"); break;
        case '2': hud_model_set_listening(&model); refresh(); break;
        case '3': feed("{\"type\":\"state\",\"body\":{\"state\":\"thinking\"}}"); break;
        case '4': feed("{\"type\":\"reply\",\"body\":{\"turn\":7,\"text\":\"Your 3 pm swap meet pickup is confirmed. Bring the\",\"final\":false}}"); break;
        case '5': {
            char buf[256];
            snprintf(buf, sizeof(buf), "{\"type\":\"reply\",\"body\":{\"turn\":7,\"text\":\"%s\",\"final\":true}}", SAMPLE_REPLY);
            feed(buf);
            break;
        }
        case '6': feed("{\"type\":\"supersede\",\"body\":{\"turn\":7}}"); break;
        case '7': feed("{\"type\":\"state\",\"body\":{\"state\":\"ready\"}}"); break;
        case '0': hud_model_reset_link(&model); refresh(); break;
        default: break;
    }
}

/* ---------------- BMP export (24-bit, bottom-up) ---------------- */

static void put32(unsigned char * p, uint32_t v) { p[0] = v & 0xFF; p[1] = (v >> 8) & 0xFF; p[2] = (v >> 16) & 0xFF; p[3] = (v >> 24) & 0xFF; }
static void put16(unsigned char * p, uint16_t v) { p[0] = v & 0xFF; p[1] = (v >> 8) & 0xFF; }

static bool write_bmp(const char * path, const lv_draw_buf_t * db)
{
    const uint32_t w = db->header.w, h = db->header.h, stride = db->header.stride;
    const uint32_t row = w * 3, pad = (4 - (row % 4)) % 4, img = (row + pad) * h;
    unsigned char hdr[54] = {0};
    hdr[0] = 'B'; hdr[1] = 'M';
    put32(hdr + 2, 54 + img); put32(hdr + 10, 54); put32(hdr + 14, 40);
    put32(hdr + 18, w); put32(hdr + 22, h); put16(hdr + 26, 1); put16(hdr + 28, 24); put32(hdr + 34, img);
    FILE * f = fopen(path, "wb");
    if(!f) { perror(path); return false; }
    bool ok = fwrite(hdr, 1, sizeof(hdr), f) == sizeof(hdr);
    unsigned char * line = malloc(row + pad);
    if(!line) { fclose(f); return false; }
    memset(line, 0, row + pad);
    for(int y = (int)h - 1; y >= 0 && ok; y--) {
        const unsigned char * src = db->data + (size_t)y * stride;
        for(uint32_t x = 0; x < w; x++) {
            /* XRGB8888 little endian: B G R X */
            line[x * 3 + 0] = src[x * 4 + 0];
            line[x * 3 + 1] = src[x * 4 + 1];
            line[x * 3 + 2] = src[x * 4 + 2];
        }
        ok = fwrite(line, 1, row + pad, f) == row + pad;
    }
    free(line);
    fclose(f);
    return ok;
}

/* ---------------- headless smoke test ---------------- */

#define MAX_SHOTS 16
typedef struct { char name[64]; uint64_t hash; uint32_t lit; } shot_t;
static shot_t shots[MAX_SHOTS];
static int shot_count;
static int failures;
static lv_display_t * offscreen;

static void check(bool cond, const char * what)
{
    printf("  [%s] %s\n", cond ? "PASS" : "FAIL", what);
    if(!cond) failures++;
}

static bool capture(const char * dir, const char * name, uint32_t expect_w, uint32_t expect_h)
{
    lv_obj_invalidate(lv_screen_active());
    lv_refr_now(offscreen);
    lv_draw_buf_t * snap = lv_snapshot_take(lv_screen_active(), LV_COLOR_FORMAT_XRGB8888);
    if(!snap) { check(false, "snapshot"); return false; }
    char path[512];
    snprintf(path, sizeof(path), "%s/%s.bmp", dir, name);
    bool ok = write_bmp(path, snap);
    shot_t * s = &shots[shot_count++];
    snprintf(s->name, sizeof(s->name), "%s", name);
    uint64_t hsh = 1469598103934665603ull;
    uint32_t lit = 0;
    for(uint32_t y = 0; y < snap->header.h; y++) {
        const unsigned char * p = snap->data + (size_t)y * snap->header.stride;
        for(uint32_t x = 0; x < snap->header.w; x++) {
            for(int c = 0; c < 3; c++) { hsh ^= p[x * 4 + c]; hsh *= 1099511628211ull; }
            if(p[x * 4] > 24 || p[x * 4 + 1] > 24 || p[x * 4 + 2] > 24) lit++;
        }
    }
    s->hash = hsh;
    s->lit = lit;
    char msg[160];
    snprintf(msg, sizeof(msg), "%s: %ux%u, %u lit pixels", name, (unsigned)snap->header.w, (unsigned)snap->header.h, (unsigned)lit);
    check(ok && snap->header.w == expect_w && snap->header.h == expect_h, msg);
    check(lit > 2000, "frame is not blank");
    lv_draw_buf_destroy(snap);
    return ok;
}

static const shot_t * find_shot(const char * name)
{
    for(int i = 0; i < shot_count; i++) if(!strcmp(shots[i].name, name)) return &shots[i];
    return NULL;
}

static void offscreen_flush(lv_display_t * d, const lv_area_t * area, uint8_t * px)
{
    (void)area;
    (void)px;
    lv_display_flush_ready(d);
}

static int run_headless(const char * dir)
{
    if(mkdir(dir, 0755) != 0 && errno != EEXIST) { perror(dir); return 2; }
    lv_tick_set_cb(tick_cb);
    offscreen = lv_display_create(HUD_W, HUD_H);
    static uint8_t buf[HUD_W * HUD_H * 4];
    lv_display_set_buffers(offscreen, buf, NULL, sizeof(buf), LV_DISPLAY_RENDER_MODE_FULL);
    lv_display_set_flush_cb(offscreen, offscreen_flush);
    hud_view_create(lv_screen_active());
    view_ready = true;
    hud_model_init(&model);
    anim_tick = 1;
    refresh();

    printf("headless smoke test: 5 somatic HUD states\n");
    hud_model_init(&model); refresh();
    check(model.state == HUD_IDLE, "boot state is idle");
    capture(dir, "01_state_idle", HUD_W, HUD_H);

    hud_model_set_listening(&model); refresh();
    check(model.state == HUD_LISTENING, "local listening state");
    capture(dir, "02_state_listening", HUD_W, HUD_H);

    feed("{\"v\":1,\"dev\":\"watch-01\",\"ep\":1,\"seq\":1,\"ts\":1766000000000,\"ttl_ms\":5000,\"type\":\"state\",\"body\":{\"state\":\"thinking\"}}");
    check(model.state == HUD_THINKING, "state{thinking} envelope -> thinking");
    capture(dir, "03_state_thinking", HUD_W, HUD_H);

    char b[400];
    snprintf(b, sizeof(b), "{\"type\":\"reply\",\"body\":{\"turn\":7,\"text\":\"%s\",\"final\":false}}", SAMPLE_REPLY);
    feed(b);
    check(model.state == HUD_REPLYING && model.reply_visible && !model.haptic, "reply{final:false} -> replying, no haptic");
    capture(dir, "04_state_replying", HUD_W, HUD_H);

    feed("{\"type\":\"state\",\"body\":{\"state\":\"ready\"}}");
    check(model.state == HUD_READY, "state{ready} -> ready");
    capture(dir, "05_state_ready", HUD_W, HUD_H);

    printf("headless smoke test: state/reply/supersede transitions\n");
    hud_model_reset_link(&model);
    feed("{\"type\":\"state\",\"body\":{\"state\":\"thinking\"}}");
    feed("{\"type\":\"reply\",\"body\":{\"turn\":7,\"text\":\"Your 3 pm swap meet pickup is\",\"final\":false}}");
    check(model.reply_visible && !model.reply_final && !model.haptic, "streaming reply shown without haptic");
    capture(dir, "06_reply_streaming_turn7", HUD_W, HUD_H);

    snprintf(b, sizeof(b), "{\"v\":1,\"dev\":\"watch-01\",\"ep\":1,\"seq\":2,\"ts\":0,\"ttl_ms\":5000,\"type\":\"reply\",\"body\":{\"turn\":7,\"text\":\"%s\",\"final\":true}}", SAMPLE_REPLY);
    feed(b);
    check(model.reply_visible && model.reply_final && model.haptic, "reply{final:true} shows haptic pulse");
    capture(dir, "07_reply_final_turn7_haptic", HUD_W, HUD_H);

    feed("{\"type\":\"reply\",\"body\":{\"turn\":6,\"text\":\"stale older turn\",\"final\":true}}");
    check(model.reply_turn == 7 && !strcmp(model.reply_text, SAMPLE_REPLY), "older turn 6 reply ignored");

    feed("{\"type\":\"supersede\",\"body\":{\"turn\":7}}");
    check(!model.reply_visible && !model.haptic, "supersede{7} clears shown reply and haptic");
    capture(dir, "08_supersede_turn7_cleared", HUD_W, HUD_H);

    feed("{\"type\":\"reply\",\"body\":{\"turn\":7,\"text\":\"late replay of superseded turn\",\"final\":true}}");
    check(!model.reply_visible, "reply for superseded turn 7 ignored");

    feed("{\"type\":\"reply\",\"body\":{\"turn\":8,\"text\":\"Newer answer for turn 8 replaces the superseded one.\",\"final\":true}}");
    check(model.reply_visible && model.reply_turn == 8 && model.haptic, "newer turn 8 reply shown with haptic");
    capture(dir, "09_reply_final_turn8_haptic", HUD_W, HUD_H);

    /* 280 code points is the maximum; 281 must be rejected. */
    char big[HUD_ENVELOPE_MAX_BYTES + 1];
    int n = snprintf(big, sizeof(big), "{\"type\":\"reply\",\"body\":{\"turn\":9,\"text\":\"");
    for(int i = 0; i < 280; i++) big[n++] = (char)('a' + i % 26);
    n += snprintf(big + n, sizeof(big) - n, "\",\"final\":true}}");
    hud_msg_t m;
    check(hud_parse_message(big, (size_t)n, &m) == HUD_PARSE_OK, "reply text of 280 code points accepted");
    feed_line(big, (size_t)n, false);
    check(model.reply_turn == 9, "280-code-point reply shown");
    capture(dir, "10_reply_280_chars_turn9", HUD_W, HUD_H);

    printf("headless smoke test: frames are distinct\n");
    const char * states[] = { "01_state_idle", "02_state_listening", "03_state_thinking", "04_state_replying", "05_state_ready" };
    for(int i = 0; i < 5; i++)
        for(int k = i + 1; k < 5; k++) {
            char msg[128];
            snprintf(msg, sizeof(msg), "%s differs from %s", states[i], states[k]);
            check(find_shot(states[i])->hash != find_shot(states[k])->hash, msg);
        }
    check(find_shot("06_reply_streaming_turn7")->hash != find_shot("07_reply_final_turn7_haptic")->hash, "streaming vs final reply differ");
    check(find_shot("07_reply_final_turn7_haptic")->hash != find_shot("08_supersede_turn7_cleared")->hash, "final reply vs superseded differ");

    printf("headless smoke test: %d screenshots, %d failure(s)\n", shot_count, failures);
    return failures ? 1 : 0;
}

/* ---------------- interactive SDL window ---------------- */

static bool stdin_eof;

static void poll_stdin(void)
{
    static char line[2048];
    static size_t len;
    if(stdin_eof) return;
    for(;;) {
        unsigned char c;
        ssize_t r = read(STDIN_FILENO, &c, 1);
        if(r == 0) { stdin_eof = true; if(len) { feed_line(line, len, true); len = 0; } return; }
        if(r < 0) return; /* EAGAIN */
        if(c == '\n') { feed_line(line, len, true); len = 0; continue; }
        if(len < sizeof(line)) line[len++] = (char)c;
    }
}

static int run_window(bool read_stdin, bool bezel)
{
    lv_display_t * disp = lv_sdl_window_create(HUD_W, HUD_H);
    if(!disp) { fprintf(stderr, "SDL window creation failed\n"); return 2; }
    lv_sdl_window_set_title(disp, "Alterego watch HUD simulator 410x502");
    lv_sdl_mouse_create();
    lv_sdl_keyboard_create();
    hud_view_create(lv_screen_active());
    view_ready = true;
    hud_model_init(&model);
    hud_view_set_bezel(bezel);
    refresh();

    if(read_stdin) {
        int fl = fcntl(STDIN_FILENO, F_GETFL, 0);
        fcntl(STDIN_FILENO, F_SETFL, fl | O_NONBLOCK);
    }
    printf("Keys: 1 idle, 2 listening, 3 thinking, 4 streaming reply, 5 final reply (haptic),\n"
           "      6 supersede, 7 ready, 0 link reset, b toggle bezel. JSON lines on stdin are previewed.\n");

    uint32_t last_anim = SDL_GetTicks();
    bool running = true;
    while(running) {
        SDL_Event e;
        while(SDL_PollEvent(&e)) {
            if(e.type == SDL_QUIT) running = false;
            else if(e.type == SDL_KEYDOWN) {
                SDL_Keycode k = e.key.keysym.sym;
                if(k == SDLK_ESCAPE || k == SDLK_q) running = false;
                else if(k == SDLK_b) { bezel = !bezel; hud_view_set_bezel(bezel); }
                else if(k >= SDLK_0 && k <= SDLK_7) key_action('0' + (int)(k - SDLK_0));
            }
        }
        if(read_stdin) poll_stdin();
        if(SDL_GetTicks() - last_anim >= 250) {
            last_anim = SDL_GetTicks();
            anim_tick++;
            if(model.state == HUD_LISTENING || model.state == HUD_THINKING) refresh();
        }
        uint32_t wait = lv_timer_handler();
        if(wait == LV_NO_TIMER_READY || wait > 20) wait = 20;
        SDL_Delay(wait);
    }
    lv_sdl_quit();
    return 0;
}

/* ---------------- stdin preview without a window ---------------- */

static int run_stdin_preview(void)
{
    hud_model_init(&model);
    char * line = NULL;
    size_t cap = 0;
    ssize_t n;
    int bad = 0;
    while((n = getline(&line, &cap, stdin)) >= 0) {
        if(!feed_line(line, (size_t)n, true)) bad++;
    }
    free(line);
    printf("{\"final_hud\":\"%s\",\"rejected\":%d}\n", hud_state_name(model.state), bad);
    return bad ? 1 : 0;
}

static void usage(const char * argv0)
{
    fprintf(stderr,
            "usage: %s [--stdin] [--no-bezel]\n"
            "       %s --headless --export-dir DIR\n"
            "       %s --preview-stdin\n",
            argv0, argv0, argv0);
}

int main(int argc, char ** argv)
{
    bool headless = false, read_stdin = false, preview = false, bezel = true;
    const char * dir = NULL;
    for(int i = 1; i < argc; i++) {
        if(!strcmp(argv[i], "--headless")) headless = true;
        else if(!strcmp(argv[i], "--export-dir") && i + 1 < argc) dir = argv[++i];
        else if(!strcmp(argv[i], "--stdin")) read_stdin = true;
        else if(!strcmp(argv[i], "--preview-stdin")) preview = true;
        else if(!strcmp(argv[i], "--no-bezel")) bezel = false;
        else { usage(argv[0]); return 2; }
    }
    lv_init();
    if(headless) {
        if(!dir) { usage(argv[0]); return 2; }
        return run_headless(dir);
    }
    if(preview) return run_stdin_preview();
    return run_window(read_stdin || !isatty(STDIN_FILENO), bezel);
}
