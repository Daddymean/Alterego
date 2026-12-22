# Watch somatic HUD simulator (desktop only, 410x502, LVGL 9 + SDL2)

A clean, minimal desktop simulator for the somatic HUD of the **Waveshare
ESP32-S3-Touch-AMOLED-2.06** watch (CO5300 AMOLED, native **410x502**). It is the V3-05
replacement for the dropped `charliejgallo/ESP32S3_AmoledOS` port.

**Desktop only.** Nothing in this folder is referenced by `firmware/watch-esp32s3/`
(`CMakeLists.txt`, `main/CMakeLists.txt` and `components/` are unchanged), so the ESP-IDF
watch build compiles and links **0 bytes** of simulator code. The HUD is drawn fresh with
LVGL 9; no firmware UI code exists yet to share.

## The 5 somatic HUD states

No merged document names the "5 somatic HUD states" explicitly. This simulator maps them
onto the phone-to-watch messages of `docs/COMPANION_PROTOCOL.md` section 15 (Alterego PR #40):

| # | HUD state | Entered by |
| --- | --- | --- |
| 1 | **idle** | boot, link reset, or `state{"state":"idle"}` |
| 2 | **listening** | local watch event (wake word / push-to-talk capture); key `2`. Not a wire state. |
| 3 | **thinking** | `state{"state":"thinking"}` |
| 4 | **replying** | `reply{"turn":u32,"text":<=280 code points,"final":bool}` |
| 5 | **ready** | `state{"state":"ready"}` |

Preview rules (section 15 display rules):

- A `reply` is shown only if its `turn` is not older than the currently shown reply turn and
  has not already been superseded.
- `reply{final:true}` shows a **HAPTIC PULSE** indicator (the local haptic cue; there is no
  separate haptic message on the wire).
- `supersede{"turn":u32}` clears the shown reply (and the haptic indicator) when the shown
  reply's turn is at most `turn`, and returns to the last phone state.
- A `state` message replaces a reply on screen. Key `0` simulates disconnect / new pairing /
  bond clear, which resets the screen and ordering state.

## Build

Requirements: CMake >= 3.16, Ninja or Make, a C/C++ compiler, SDL2 development files
(`sudo apt-get install libsdl2-dev`), git and network access at configure time (LVGL is
fetched, not vendored).

```bash
cd tools/watch-hud-sim
cmake -S . -B build -G Ninja
cmake --build build
```

## Run

```bash
# Interactive SDL2 window (410x502)
./build/watch_hud_sim

# Interactive window that also previews JSON lines from stdin
./build/watch_hud_sim --stdin < payloads.jsonl
printf '%s\n' '{"type":"state","body":{"state":"thinking"}}' | ./build/watch_hud_sim --stdin

# Text-only preview: prints one JSON status line per input line, no window
./build/watch_hud_sim --preview-stdin < payloads.jsonl
```

Keyboard shortcuts: `1` idle, `2` listening, `3` thinking, `4` streaming reply (turn 7),
`5` final reply (turn 7, haptic), `6` supersede turn 7, `7` ready, `0` link reset,
`b` toggle the rounded bezel preview, `Esc`/`q` quit.

Accepted JSON is either the full section 15 envelope
`{"v":1,"dev":"watch-01","ep":1,"seq":1,"ts":1766000000000,"ttl_ms":5000,"type":"reply","body":{"turn":7,"text":"Hello","final":true}}`
or the bare `{"type":...,"body":{...}}`. The preview parser applies the strict rules from
section 15: at most 512 bytes, valid UTF-8, no unknown or duplicate keys, no missing fields,
no floats, no trailing garbage, no escaped `\u0000`, no unpaired surrogates, `state` in
`idle|thinking|ready`, `text` at most 280 Unicode code points.

## Headless smoke test and screenshots

```bash
./build/watch_hud_sim --headless --export-dir screenshots
python3 verify_screenshots.py screenshots     # checks size, non-blank, distinct frames; writes PNG copies

# Everything in one go (build with -Werror, unit tests, headless export, stdin preview, verification)
./run_sim_tests.sh build screenshots

# Same with AddressSanitizer + UndefinedBehaviorSanitizer
SANITIZE=1 ./run_sim_tests.sh build-asan screenshots-asan
```

Headless mode uses an offscreen LVGL display and `lv_snapshot_take`, so it needs no SDL
video driver or display server. It renders the 5 somatic states plus `state` / `reply` /
`supersede` transitions (streaming reply, final reply with haptic, supersede clearing,
newer turn, 280-code-point reply) and writes 10 BMP files named `01_...` to `10_...`,
each 410x502.

## Files

| File | Purpose |
| --- | --- |
| `hud_model.c/.h` | Portable C11 HUD model and strict section 15 preview parser (no LVGL/SDL) |
| `hud_view.c/.h` | LVGL 9 drawing of the 5 states, reply card, haptic indicator, rounded AMOLED bezel mask |
| `main.c` | SDL2 window, keyboard shortcuts, stdin JSON preview, headless export |
| `test_hud_model.c` | Host unit tests for the parser and display rules |
| `run_sim_tests.sh`, `verify_screenshots.py` | Test runner and screenshot verification |
| `lv_conf.h` | LVGL configuration for this desktop simulator |

## Licenses

| Component | Version | License |
| --- | --- | --- |
| This simulator's code | this repository | MIT |
| LVGL (fetched by CMake `FetchContent`, pinned) | **v9.5.0**, commit `85aa60d18b3d5e5588d7b247abf90198f07c8a63` | MIT |
| ThorVG (bundled in LVGL, linked by LVGL's CMake) | as bundled in LVGL v9.5.0 | MIT |
| RapidJSON (bundled in LVGL's ThorVG) | as bundled in LVGL v9.5.0 | MIT |
| unscii-8 / unscii-16 fonts (built into LVGL; Montserrat and FontAwesome are disabled because they are SIL OFL 1.1) | as bundled in LVGL v9.5.0 | Public domain |
| SDL2 (system package) | 2.x (tested with 2.32.4) | zlib |

No LVGL source is committed. There is no code from `ESP32S3_AmoledOS`, no GPL/LGPL
emulator code, no Lua or MicroPython, and nothing from ESP-Skainet / esp-sr.
