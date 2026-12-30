# Roadmap Execution Log — Cross-Project Roadmap (Dec 29, 2026)

- **Repository:** `Daddymean/Alterego`
- **Branch:** `roadmap/cross-project-dec29`
- **Base `origin/main` SHA:** `a154a853a9b30ae538c3fb77e0ec22b787400a97`
- **Initialized (UTC):** `2026-12-29T20:38:28Z`

## Pre-Settled Architectural Decisions & Guardrails

1. **Decision 1 — Watch Radio Boundary:** Keep `Alterego/firmware/watch-esp32s3` BLE-only by default (preserving LE SC single-bond + NVS scope-hold guards in `ble_gatt_server.c` and `firmware/watch-esp32s3/README.md`). Gate Wi-Fi/IP features (`openai-live-esp32` WebRTC peer, `slate` HTTP/WS direct push) behind explicit Kconfig flags defaulting to `=n`, and feed `slate` declarative JSON cards over the existing encrypted BLE downlink (`7b6a0003`) as the default watch transport.
2. **Decision 2 — License Boundary:** Strict OSI MIT / Apache-2.0 / BSD-3-Clause only. Do not copy `bellbird/app/` (PolyForm Noncommercial 1.0.0), do not link `espressif/esp_audio_codec` (Espressif Modified MIT field-of-use restriction), skip `Sylkron/wifi_wx.c` (Open-Meteo CC BY 4.0), and verify font licenses (SIL OFL 1.1) before copying any font files.
3. **Decision 3 — Alterego TTS Mode:** Keep offline local TTS as the default zero-cloud voice output engine in `TtsManager.kt` (no automatic cloud Gemini TTS calls in offline/default mode); keep Android `TextToSpeech` fallback behind a clean interface until `.bbpack` Ming 3.0 weights are staged on device.
4. **Decision 4 — VM vs. Windows-Host Scope:** Execute everything buildable/verifiable in this Linux VM (Gradle builds/unit tests, `gcc` host tests, Linux LVGL sim, pinned ESP-IDF `v5.5.2` builds + `idf.py size-components`, Python/Rust CLI hooks, and ARTEMIS script authoring). Do not fake physical Pixel 10 Pro ADB runs, physical Waveshare bench flashing, or local Windows/ZFS Sovereign Soul (`pdfctx`) runs — emit ready-to-run scripts and a Windows verification checklist below.

### Hard Guardrails
- Zero commits, pushes, or force-pushes to `main`/`master`.
- One roadmap item per atomic commit with provenance (`THIRD_PARTY_NOTICES.md` / `NOTICE` + commit message URL, SHA, license).
- One engine per role (one on-device ASR = Parakeet LiteRT NPU; one local TTS = Bellbird Ming 3.0 NPU / system fallback; one SQLite memory engine; one LVGL 9 stack).
- Pure C / ESP-IDF `v5.5.2` + LVGL 9 on Waveshare `ESP32-S3-Touch-AMOLED-2.06` preserving verified pinouts (I2C SDA=15/SCL=14, I2S MCLK=16/BCLK=41/LRCK=45/DOUT=40/DIN=42/PA=46, CO5300 QSPI, FT3168/CST816S touch INT=38/RST=9, BOOT=0, PWR=10; zero Lua VM; zero Home Assistant/ESPHome server).
- No autonomous prompt self-rewriting on Gemini Nano or unattended agent skill self-installation.

## Wave 0 — Workspace, Toolchain & Baseline Verification

### Mounted Repositories
| Repository | Local Path | Status | Branch | Base `origin/main` SHA |
| --- | --- | --- | --- | --- |
| `Daddymean/Alterego` | `/home/antigravity/Daddymean/Alterego` | mounted, writable | `roadmap/cross-project-dec29` | `a154a853a9b30ae538c3fb77e0ec22b787400a97` |
| `Daddymean/Agentickeyboard` | `/home/antigravity/Daddymean/Agentickeyboard` | mounted, writable | `roadmap/cross-project-dec29` | `9a5056fb5517d21227cf03635083866f69a5800d` |
| `Daddymean/keithpod-flasher` | `/home/antigravity/Daddymean/keithpod-flasher` | mounted, writable | `roadmap/cross-project-dec29` | `96ffae29d97112923b37213748d6c36a5e43e402` |
| `Daddymean/Nexus-Bridge` | `/home/antigravity/Daddymean/Nexus-Bridge` | mounted, writable | `roadmap/cross-project-dec29` | `59d11caa884d68f45c32c3c3ca30da6e8b847e63` |

*(Also mounted in workspace, untouched: `Daddymean/Agentickeyboard-lab`, `Daddymean/cross-platform-llm-client`.)*

### Toolchain Audit (Linux VM)
- **Installed & verified:** JDK `21.0.13.0.3`, Android SDK (`/opt/android-sdk`: `platforms;android-34`, `35`, `36`, `36.1`, `37.2`; `build-tools;33.0.2`, `34.0.0`, `35.0.0`, `36.0.0`, `37.0.0`; `platform-tools` `37.0.1`), GCC `13.3.0`, CMake, Ninja, `ccache`, Python `3.12.16`, `uv`, `pytest`, Rust `1.100.0` (`x86_64-unknown-linux-gnu`), Node 22, `gh` (`Daddymean`), `libpng-dev`, ~85 GB free disk.
- **Network reachability verified (HTTP 200):** GitHub, Google Maven (`litert:2.4.2`, `litert-npu-runtime-google-tensor:2.4.2`, `litertlm-android:0.19.1`), Maven Central (small POMs/metadata; see HTTP 429 note below on large Robolectric SDK jars), Gradle distributions, `index.crates.io`, `static.rust-lang.org`, PyPI, Espressif downloads & component registry (`https://components.espressif.com/`).
- **Verified upstream licenses (checked during Wave 0):**
  - `esphome/micro-opus` (`esphome-libs/micro-opus`): **Apache-2.0**
  - `tokensafe-dev/tokensafe` (`211f32ced80a7a8a7f3422f6bdef428242de2740`): **Apache-2.0**
  - `google/artemis` (`351ca8422f7b5b54e80a9c1ce03a222e02415b6b`): **Apache-2.0**
  - `ultrapg/OpenFlow` (`e5a8b3e53c2766a66c6c783e17470693965f8368`): **Apache-2.0**
  - `keanji-x/bellbird` (`d2a389d317dc7f3f4a6c4e63f7033520f82bb60f`): `LICENSE` & `Cargo.toml` workspace **Apache-2.0** (`bellbird/app/` excluded per Decision 2)
  - `getdictus/dictus-android` (`991a2c60f6db7fcf39c83eda9df1f6d9c170858c`): **MIT**
  - `reynsys/Sylkron` (`8ba505ca37228a2c87b1a8ced4711d8cfd62b4a7`): **Apache-2.0** (`Sylkron/wifi_wx.c` excluded per Decision 2)
  - `scottli139/beecord` (`f407dca5dfd3ce852f2738ce5d2544540c113ec1`): **Apache-2.0**
  - `openai/openai-live-esp32` (`4d7aacd963479d09f14b685946e8e4d0c42b8fa2`): **Apache-2.0** (avoid `espressif/esp_audio_codec`)
  - `mateuszsikora/slate` (`df92781b02f48c96a5254f47443eecc3285672a5`): **MIT**
- **Deferred prerequisites (install before later waves):**
  - **Before Wave 2 (`Alterego` Bellbird Rust/C++ NPU):** Android NDK (`ndk;27.2.12479018`) + Rust `aarch64-linux-android` target (`rustup target add aarch64-linux-android`).
  - **Before Wave 3 (`Alterego` ESP32-S3 Watch):** Pinned ESP-IDF `v5.5.2` (commit `30aaf64524299d3bde422ca9a2848090d1bc5d0f`, matching `.github/workflows/watch-hold-verification.yml`) + `esp32s3` toolchain, and `libsdl2-dev` for Linux LVGL desktop/CI simulator (`tools/watch-hud-sim` and `beecord` virtual sim).
- **Non-blocking notes:** `kotlinc` not on `PATH` (optional Kotlin cross-check skipped by `run_host_tests.sh` unless `REQUIRE_KOTLIN=1`); Slack `#agent-board` plugin not connected in this VM; `pio` absent (not required for pure ESP-IDF `v5.5.2`).

### Baseline Verification (`Daddymean/Alterego`)

| UTC Timestamp | Command | Exit Code | Result Summary |
| --- | --- | --- | --- |
| `2026-12-29T20:38:28Z` | `bash firmware/watch-esp32s3/host_test/run_host_tests.sh` | `0` | All C checks passed (`downlink`: 149, `main.c`: 19, boot/pair scenarios: 19, `board_lab_model`: 12, `downlink scope`: 159, `companion_protocol`: 1612); Kotlin cross-check skipped (`kotlinc` absent) |
| `2026-12-29T20:38:28Z` | `python3 -m unittest discover -s tools/eval-gate -v` | `0` | `Ran 12 tests in 0.134s` — `OK` |
| `2026-12-29T20:38:28Z` | `python3 -m unittest discover -s firmware/watch-usb-preflight -v` | `0` | `Ran 16 tests in 2.172s` — `OK` |
| `2026-12-29T20:38:46Z`–`20:45:17Z` | `bash gradlew --no-daemon --console=plain assembleDebug testDebugUnitTest` (attempt 2 tasks) | `-1` (wall timeout during `:app:testDebugUnitTest`) | `:app:assembleDebug` **OK**, `:ghost-link-lab:assembleDebug` **OK**, `:ghost-link-lab:testDebugUnitTest` **OK** (`LinkLabTest`: 1 test, 0 failures, 0 errors, 0 skipped) |
| `2026-12-29T20:48:49Z`–`20:55:28Z` | `bash gradlew --no-daemon --console=plain testDebugUnitTest` | `1` | `:app` `331 tests completed, 4 failed, 9 skipped` (`318 passed`, `0 errors`). Failures: 3× `MainActivityStartupTest` Compose 60s `AppNotIdleException` (passed 4/4 in isolation below) + 1× `CompanionBlePermissionsTest` (Maven Central HTTP 429 on Robolectric SDK 14 jar) |
| `2026-12-29T20:56:34Z`–`20:59:27Z` | `bash gradlew --no-daemon --console=plain :app:testDebugUnitTest --tests 'com.example.MainActivityStartupTest' --rerun-tasks` | `0` | `BUILD SUCCESSFUL in 2m 49s` (4/4 passed) |
| `2026-12-29T21:00:06Z`–`21:07:12Z` | Retry loop (10 attempts, 25s backoff): `:app:testDebugUnitTest --tests 'com.example.data.companion.ble.CompanionBlePermissionsTest'` | `1` | Blocked by external Maven Central HTTP 429 (`Retry-After: 76087`s) |

### External VM Blocker Note — Robolectric SDK 14 Download
- Maven Central (`repo1.maven.org`) is returning `HTTP 429` (`Retry-After: 76087`s, ~21h) on `org.robolectric:android-all-instrumented:14-robolectric-10818077-i7.jar` due to shared cloud egress IP download quota.
- Robolectric SDK 15 (`15-robolectric-13954326-i7.jar`, 192 MB) and SDK 16 (`16-robolectric-13921718-i7.jar`, 204 MB) **are** cached in `~/.m2/repository/org/robolectric/android-all-instrumented/`.
- `maven-central.storage-download.googleapis.com` returns `HTTP 403` (`Forbidden by Agent Access Policy`).
- Exact base SHA `a154a853a9b30ae538c3fb77e0ec22b787400a97` is confirmed green on GitHub Actions (`android-verification.yml`, run `52183257987`). No test `@Config` annotations were modified.

## Wave 2A — P1 Android (Alterego: Tensor TPU LiteRT-LM + Bellbird Offline TTS)

### Approved Toolchains Installed (Linux VM)
- Android NDK `ndk;27.2.12479018` under `/opt/android-sdk`
- Rust `1.100.0` target `aarch64-linux-android`
- `libsdl2-dev` (with `libpng-dev`) for Wave 3 Linux LVGL desktop/CI simulator
- Pinned ESP-IDF `v5.5.2` (`/home/antigravity/esp/esp-idf`, exact commit `30aaf64524299d3bde422ca9a2848090d1bc5d0f`, `IDF_TOOLS_PATH=/home/antigravity/esp/esp-idf-tools`, `esp32s3` toolchain)

### Atomic Commits (`roadmap/cross-project-dec29`)
1. **`bedbc275b4c705c39a5faf5f90094606a5e96cd2`** — `feat(npu): add Tensor TPU LiteRT-LM bridge, AoT cache, and Parakeet recognizer`
   - Upstream: `https://github.com/ultrapg/OpenFlow` @ `e5a8b3e53c2766a66c6c783e17470693965f8368` (`Apache-2.0`)
   - Google Maven `runtimeOnly` deps: `com.google.ai.edge.litert:litert:2.4.2`, `litert-npu-runtime-google-tensor:2.4.2`, `com.google.ai.edge.litertlm:litertlm-android:0.19.1` (`runtimeOnly` avoids Kotlin `2.4.0` `.kotlin_module` metadata clash with Kotlin `2.2.10` while packaging DEX + native `.so` libraries; `minSdk = 24` preserved via `@RequiresApi(26)` guards).
   - Explicitly handles OpenFlow's `SDK_INT >= 37` precompiled `Google_Tensor_G5` (`laguna`) gate with clean Android 16 (SDK 36) fallback to on-device JIT/AoT or GPU/CPU.
   - Stripped Qualcomm QNN/Hexagon download tasks, `ai.desertant:*`, and duplicate ASR engines.
2. **`d176aa1baa750b325ebb62ed8d6ecf49d2fd2d1c`** — `feat(tts): integrate Bellbird Ming 3.0 offline NPU bridge and offline-default TtsManager`
   - Upstream: `https://github.com/keanji-x/bellbird` @ `d2a389d317dc7f3f4a6c4e63f7033520f82bb60f` (`Apache-2.0` — strictly `crates/` + `plugins/voice-plugin-litert/` / `plugins/common/`; zero code inspected or copied from PolyForm `bellbird/app/`).
   - Added clean-room Rust C-ABI/JNI bridge (`native/bellbird-bridge/src/lib.rs`), `QTTS0001` header/CRC32 pack validator, `BellbirdMingTtsEngine`, non-exported offline `AlteregoTextToSpeechService`, and offline-default `TtsManager` routing (`allowCloudGeminiTts = false` by default; zero automatic cloud Gemini TTS calls; Bellbird Ming 3.0 when `.bbpack`/`.qtts` staged, Android `TextToSpeech` local fallback otherwise, cloud Gemini strictly opt-in).

### Verification Log (Wave 2A)

| UTC Timestamp | Command | Exit Code | Result Summary |
| --- | --- | --- | --- |
| `2026-12-30T02:37:46Z`–`02:40:58Z` | `bash gradlew --no-daemon --console=plain assembleDebug :app:testDebugUnitTest --tests 'com.example.data.npu.*'` + `unzip -l app/build/outputs/apk/debug/app-debug.apk \| rg 'libLiteRt\|liblitert'` | `0` | `BUILD SUCCESSFUL in 3m 11s`; `AotCacheManagerTest` `3/3`, `ParakeetLiteRtRecognizerTest` `3/3`, `TensorNpuPolicyTest` `5/5` (incl. `liteRtRuntimeClassesArePresentOnRuntimeClasspath`); APK packages `libLiteRt.so`, `libLiteRtCompilerPlugin_google_tensor.so`, `libLiteRtDispatch_GoogleTensor.so`, `liblitert_jni.so`, `liblitertlm_jni.so` |
| `2026-12-30T02:42:48Z`–`02:43:02Z` | `g++ -std=c++17 -O2 -Wall -Wextra -Werror -Inative/bellbird-bridge/include native/bellbird-bridge/plugins/voice-plugin-litert/test_litert_plugin.cpp -o /tmp/test_litert_plugin && /tmp/test_litert_plugin && rm -f /tmp/test_litert_plugin` | `0` | `[ok] test_litert_plugin passed all assertions.` |
| `2026-12-30T02:42:48Z`–`02:43:02Z` | `cargo test --manifest-path native/bellbird-bridge/Cargo.toml` | `0` | `3 passed; 0 failed` (0 warnings) |
| `2026-12-30T02:42:48Z`–`02:43:02Z` | `bash native/bellbird-bridge/scripts/build_android_arm64.sh && file native/bellbird-bridge/target/aarch64-linux-android/release/libalterego_bellbird_jni.so` | `0` | `ELF 64-bit LSB shared object, ARM aarch64, version 1 (SYSV), dynamically linked, stripped` (`315K`) |
| `2026-12-30T02:42:48Z`–`02:43:02Z` | `bash firmware/watch-esp32s3/host_test/run_host_tests.sh` | `0` | All C host checks passed (`downlink`: 149, `main.c`: 19, boot/pair scenarios: 19, `board_lab_model`: 12, `downlink scope`: 159, `companion_protocol`: 1612); Kotlin cross-check skipped (`kotlinc` absent) |
| `2026-12-30T02:43:09Z`–`02:45:50Z` | `bash gradlew --no-daemon --console=plain assembleDebug :app:testDebugUnitTest --tests 'com.example.data.npu.*' --tests 'com.example.data.tts.*'` | `0` | `BUILD SUCCESSFUL in 2m 40s`; `AotCacheManagerTest` `3/3`, `ParakeetLiteRtRecognizerTest` `3/3`, `TensorNpuPolicyTest` `5/5`, `TtsOfflineRoutingTest` `5/5` (`0 skipped, 0 failures, 0 errors`) |
| `2026-12-30T02:46:00Z`–`02:46:44Z` | `bash gradlew --no-daemon --console=plain :app:testDebugUnitTest --tests 'com.example.ExampleRobolectricTest' --tests 'com.example.MainActivityStartupTest'` | `0` | `BUILD SUCCESSFUL in 44s`; `ExampleRobolectricTest` `24/24`, `MainActivityStartupTest` `4/4` (`0 skipped, 0 failures, 0 errors`) |

*(Deferred per user confirmation `1`: `CompanionBlePermissionsTest` requires Robolectric SDK 14 jar blocked by external Maven Central HTTP 429 in this VM; run on CI or after quota window.)*

## Wave 3 — P1 ESP32-S3 Watch (`firmware/watch-esp32s3/`, `tools/watch-hud-sim/`, `:ghost-link-lab`)

### Atomic Commits (`roadmap/cross-project-dec29`)
1. **`42de26ea1c271b88910461368bcdae9572224b2c`** (+ **`d3a8e2ca547c3b146db739cd492576081ff9cb39`** UBSan unsigned accumulator fix in `atob()`) — `feat(watch): port Sylkron encrypted Gadgetbridge BLE and AMOLED dim-clock power saving`
   - Upstream: `https://github.com/reynsys/Sylkron` @ `8ba505ca37228a2c87b1a8ced4711d8cfd62b4a7` (`Apache-2.0`; skipped `wifi_wx.c` Open-Meteo CC BY 4.0 and all font files).
   - Components: `watch_power/` (verified Waveshare 2.06 pinouts in `watch_board_pins.h`, QMI8658 wrist-raise, AXP2101 battery, PCF85063 BCD RTC, AMOLED active/dim-clock/sleep FSM) and `gadgetbridge_ble/` (gated strictly on `link_secured == true`).
2. **`1bcb3212c6c8893ef6939f2538bc1324ddd3f0ee`** — `feat(watch): port beecord 2.06 audio/Opus, encrypted BuzzLink, and Linux virtual sim`
   - Upstream: `https://github.com/scottli139/beecord` @ `f407dca5dfd3ce852f2738ce5d2544540c113ec1` (`Apache-2.0`) + `esphome/micro-opus` (`^0.3.6`, `Apache-2.0`; zero `espressif/esp_audio_codec`).
   - Components: `buzzlink_audio/` (`CONFIG_OPUS_FLOATING_POINT=n`, scoped `-Wno-error=maybe-uninitialized` on `esphome__micro-opus`), `docs/BUZZLINK.md`, `tools/ble_smoke.py`, and Linux LVGL 9 `tools/watch-hud-sim/virtual_watch_sim.c` + `bmp_to_png.py` (zero macOS `sips`).
3. **`9aab802770d1429add7d26d3d2c9c735c8364401`** — `feat(watch): add Kconfig-gated live_peer WebRTC/Opus transport (default n)`
   - Upstream: `https://github.com/openai/openai-live-esp32` @ `4d7aacd963479d09f14b685946e8e4d0c42b8fa2` (`Apache-2.0`; zero `espressif/esp_audio_codec`, zero 1.8"/1.75" board pins).
   - Components: `live_peer/` (portable C11 RFC 5389 STUN, SDP offer/answer with mandatory SHA-256 fingerprint, RFC 7983 demux, RFC 3550 RTP/Opus 48 kHz packetizer/depacketizer, peer state machine, 2.06 `buzz_audio_fsm_t` bridge). Gated off by default (`CONFIG_COMPANION_WEBRTC_LIVE_PEER=n`, Decision 1).
4. **`2f2c867ee8ffdf2349ffd298781c939197b56f0e`** — `feat(watch): add Slate declarative JSON-to-LVGL cards over encrypted BLE 0xC2`
   - Upstream: `https://github.com/mateuszsikora/slate` @ `df92781b02f48c96a5254f47443eecc3285672a5` (`MIT`; zero HA/ESPHome server, zero external fonts).
   - Components: `slate_cards/` (zero-malloc config parser, provider-neutral bound state store, 410×502 tile layout, encrypted BLE `7b6a0003` magic `0xC2` transport wired into `companion_downlink_app.c` **after** the `dev[0] == '\0'` NVS scope-hold check, and LVGL 9 renderer in `tools/watch-hud-sim/`). Optional Wi-Fi direct provider gated off by default (`CONFIG_COMPANION_SLATE_WIFI_DIRECT=n`, Decision 1).

### Verification Log (Wave 3)

| UTC Timestamp | Command | Exit Code | Result Summary |
| --- | --- | --- | --- |
| `2026-12-30T03:25:32Z` | `bash firmware/watch-esp32s3/host_test/run_host_tests.sh` | `0` | All C11 ASan/UBSan suites passed (`downlink`: 149, `main.c`: 19, boot/pair: 19 scenarios, `board_lab_model`: 12, `downlink scope`: 159, `companion_protocol`: 1612, `sylkron power & gadgetbridge`: 53, `buzzlink & audio`: 47, `live_peer`: 59, `slate_cards`: 44; 0 failures). Kotlin cross-check skipped (`kotlinc` absent). |
| `2026-12-30T03:25:32Z` | `python3 firmware/watch-esp32s3/tools/ble_smoke.py --self-test` | `0` | `PASS  BuzzLink ble_smoke.py --self-test (CRC vectors, PING, round-trip, corruption, frag)` |
| `2026-12-30T03:25:42Z` | `SANITIZE=1 bash tools/watch-hud-sim/run_sim_tests.sh` | `0` | 0 warnings, ASan/UBSan clean; `test_hud_model` `39/39`; 10 somatic HUD + 6 virtual watch scenes (`vsim_01_dim_clock`..`vsim_06_slate_page2_stale`, all pairwise distinct) exported to 410×502 BMP + pure-Python PNG (`16 PNG screenshots`) |
| `2026-12-30T03:28:17Z` | Opt-in check (temp `build_optin_check/`, deleted afterward): `idf.py -B build_optin_check -D IDF_TARGET=esp32s3 -D SDKCONFIG=build_optin_check/sdkconfig -D SDKCONFIG_DEFAULTS="sdkconfig.defaults;/tmp/optin_webrtc_slate.defaults" build` + `size-components` | `0` | `CONFIG_COMPANION_WEBRTC_LIVE_PEER=y`, `CONFIG_COMPANION_SLATE_BLE_CARDS=y`, `CONFIG_COMPANION_SLATE_WIFI_DIRECT=y`; `companion_watch.bin` `0x87d50` bytes (`556368` B, `0x782b0` / `47%` free of `0x100000`); `libmain.a` `16604` B, `libcompanion_protocol.a` `12005` B, `libslate_cards.a` `6288` B |
| `2026-12-30T03:30:10Z`–`03:30:26Z` | Default BLE-only build: `rm -f sdkconfig && idf.py -D IDF_TARGET=esp32s3 build` + `check_sizes.py` + `idf.py size-components` | `0` | `companion_watch.bin` `0x87d50` bytes (`556368` B, `0x782b0` / `47%` free of `0x100000`); bootloader `0x5240` bytes (`0x2dc0` / `36%` free). `libbtdm_app.a` `88016` B, `libbt.a` `76639` B, `libmain.a` `16604` B, `libcompanion_protocol.a` `12005` B, `libslate_cards.a` `6288` B (flash only, 0 B RAM/IRAM). `liblive_peer.a` unlinked in default BLE-only build. |
| `2026-12-30T03:30:26Z` | `sdkconfig` + `dependencies.lock` assertions | `0` | `CONFIG_COMPANION_GADGETBRIDGE_BLE=y`, `CONFIG_COMPANION_AMOLED_DIM_CLOCK=y`, `CONFIG_COMPANION_BUZZLINK_AUDIO=y`, `# CONFIG_COMPANION_WEBRTC_LIVE_PEER is not set`, `CONFIG_COMPANION_SLATE_BLE_CARDS=y`, `# CONFIG_COMPANION_SLATE_WIFI_DIRECT is not set`, `# CONFIG_OPUS_FLOATING_POINT is not set`; `esp_audio_codec` absent from `dependencies.lock`. |
| `2026-12-30T03:26:11Z`–`03:28:09Z` | `bash gradlew --no-daemon --console=plain :ghost-link-lab:testDebugUnitTest :ghost-link-lab:assembleDebug :ghost-link-lab:lintDebug` | `0` | `BUILD SUCCESSFUL in 1m 58s`; `LinkLabTest`: `1` test, `0` skipped, `0` failures, `0` errors; debug APK & lint report built cleanly (`ghost-link-lab/build/` removed afterward because `.gitignore` only ignores root `/build`). |

*(Note: `build/` / `build_optin_check/` verified under pinned ESP-IDF `v5.5.2` commit `30aaf64524299d3bde422ca9a2848090d1bc5d0f`. Zero physical hardware flashed.)*

## Wave 4B — P2 Android Guardrails/WebGL2 Portrait & Watch Voice-Dial/Deskbot Upgrades

- **Atomic Commits:**
  1. `4bbcec2e01a56c95ada83ca29ad9f43833954467` — `feat(guard): add payment/password action guardrails and offline WebGL2 portrait`
     - Upstream: `https://github.com/xisnn/Rurea` @ `4b4c5f298baab9ab82a5c1df35f17967264c5302` (`MIT`; strictly zero `tools/sandbox/` GPL utilities and zero character `.webp`/Live2D artwork copied).
     - Added `app/src/main/java/com/example/data/guard/SensitiveActionGuard.kt` (three-tier `HARD_DENY` / `REQUIRE_CONFIRMATION` / `AUTONOMOUS` policy blocking payment/banking/wallet apps and URLs, password/OTP/CVV fields, security PIN keypads, zero-width/spaced disguised payment triggers, charge-bearing forms, self-UI writes, and unattended approval steps + SHA-256 `ScreenSnapshotGuard` stale-screen binding), `app/src/main/java/com/example/ui/portrait/OfflineWebGl2Portrait.kt`, `app/src/main/assets/portrait/webgl2_portrait.html` (strict `connect-src 'none'` / `default-src 'none'` offline procedural WebGL2 stage), and `SensitiveActionGuardTest.kt`.
  2. `f92d11c4ea0942ab68f9eab8e3e5cbc3386a7757` — `feat(watch): add IMA ADPCM 0xA1 BLE codec and 410x502 radial voice dial`
     - Upstream: `https://github.com/yuheng-66/esp32-voice-dial` @ `6d0e17cd49ae1d8894da49268cd5fd93ab81a9a8` (`MIT`; zero 1.75" board pins and zero `SpaceMonoVlw.h` SIL OFL 1.1 font data copied).
     - Added `firmware/watch-esp32s3/components/voice_dial/` (`0xA1` 160-sample/86-byte IMA ADPCM BLE packet codec, zero-malloc SPSC PCM ring buffer, 410×502 radial touch voice/macro dial with 6.5° hysteresis and encrypted-BLE enforcement, and LVGL 9 renderer) + `test_voice_dial.c` + virtual simulator Scene 7 (`vsim_07_voice_dial_adpcm`).
  3. `faebf9e72777a1368dea129dec474699b37d757b` — `feat(watch): add 410x502 Deskbot animated companion eye/face engine`
     - Upstream: `https://github.com/summer-exe/deskbot` @ `1e1a80a3e0bfbbed5069594fa4bf2205e9b39421` (`Apache-2.0`; zero round-AMOLED/servo pins, zero Arduino glue, zero `narrowfont.h`, and zero Grok Voice / Wi-Fi / ntfy / OTA cloud code copied).
     - Added `firmware/watch-esp32s3/components/deskbot_face/` (8-pose companion eye/face morphing with `easeOutBack` `c=1.7`, smooth cubic Hermite 180 ms blink, deterministic gaze saccades, QMI8658 IMU tilt float, and spherical lens projection mapped to 410×502 + LVGL 9 renderer) + `test_deskbot_face.c` + virtual simulator Scene 8 (`vsim_08_deskbot_face`).

### Verification Log (Wave 4B)

| UTC Timestamp | Command | Exit Code | Result Summary |
| --- | --- | --- | --- |
| `2026-12-30T18:47:41Z`–`18:50:36Z` | `bash gradlew --no-daemon --console=plain :app:assembleDebug :app:testDebugUnitTest --tests 'com.example.data.guard.SensitiveActionGuardTest' --tests 'com.example.data.npu.*' --tests 'com.example.data.tts.*'` | `0` | `BUILD SUCCESSFUL in 2m 54s` (`49 actionable tasks`; `SensitiveActionGuardTest` `6/6` + Wave 2 NPU/TTS tests all green) |
| `2026-12-30T18:57:56Z`–`19:00:03Z` | `bash firmware/watch-esp32s3/host_test/run_host_tests.sh` | `0` | All C11 ASan/UBSan host suites passed (`downlink`: 149, `main.c`: 19, boot/pair: 19 scenarios, `board_lab_model`: 12, `downlink scope`: 159, `companion_protocol`: 1612, `sylkron power & gadgetbridge`: 53, `buzzlink & audio`: 47, `live_peer`: 59, `slate_cards`: 44, `test_voice_dial`: `35/35`, `test_deskbot_face`: `62/62`; 0 failures) |
| `2026-12-30T18:57:56Z`–`19:00:03Z` | `SANITIZE=1 bash tools/watch-hud-sim/run_sim_tests.sh` | `0` | 0 warnings, ASan/UBSan clean; `test_hud_model` `39/39`; 10 somatic HUD + 8 virtual watch scenes (`vsim_01`..`vsim_08_deskbot_face`, all 8 pairwise distinct) exported and verified as 410×502 PNGs (`18 PNG screenshots`, zero `sips` dependency) |
| `2026-12-30T18:57:56Z`–`19:00:03Z` | `idf.py -C firmware/watch-esp32s3 -D IDF_TARGET=esp32s3 build && idf.py -C firmware/watch-esp32s3 size-components` + `sdkconfig`/`dependencies.lock` assertions | `0` | `companion_watch.bin` `0x87d50` bytes (`556368` B, `0x782b0` / `47%` free of `0x100000`, well below 85% ceiling); `# CONFIG_COMPANION_WEBRTC_LIVE_PEER is not set`, `# CONFIG_COMPANION_SLATE_WIFI_DIRECT is not set`, `CONFIG_COMPANION_VOICE_DIAL=y`, `CONFIG_COMPANION_DESKBOT_FACE=y`; zero `esp_audio_codec`. |

## Windows-Host Verification Checklist (Decision 4)

- [ ] Physical Pixel 10 Pro ADB / ARTEMIS live smoke runs (Wave 1 scripts; `/review`, `/memory off`, `/stats`, plus `SensitiveActionGuard` payment/password block verification and `OfflineWebGl2Portrait` WebView render check in airplane mode).
- [ ] Physical Pixel 10 Pro on-device Tensor G5 (`laguna`) LiteRT / Bellbird Ming 3.0 `.bbpack` voice checks (Wave 2):
  1. Run `bash native/bellbird-bridge/scripts/build_android_arm64.sh` and stage `libalterego_bellbird_jni.so` into `app/src/main/jniLibs/arm64-v8a/libalterego_bellbird_jni.so` (alongside device-verified signed Ming 3.0 `.bbpack`/`.qtts` weights in `noBackupFilesDir/bellbird_models/`).
  2. Stage the single quantized Parakeet TDT 0.6B v3 LiteRT model into `noBackupFilesDir` and verify `AotCacheManager` writes/reuses the Tensor G5 AoT cache (`SDK_INT == 36` on-device JIT/AoT or GPU/CPU fallback vs `SDK_INT >= 37` precompiled path).
  3. Confirm airplane-mode / zero-cloud speech playback uses Bellbird Ming 3.0 (or Android `TextToSpeech` fallback when `.bbpack` is absent) and never issues Gemini cloud TTS requests unless explicitly opted in.
- [ ] Physical Waveshare ESP32-S3-Touch-AMOLED-2.06 bench checks (**HOLD — do not flash without Keith's explicit approval**, Waves 3 & 4B):
  1. Verify flash map and back up existing NVS partition before any flash attempt.
  2. After approved flash, verify LE SC single-bond pairing with Pixel 10 Pro `:ghost-link-lab`, unencrypted write rejection, `7b6a0003` `0xC1` Companion + `0xC2` Slate card delivery, `0xA1` IMA ADPCM mic framing / radial voice dial touch sectors, Deskbot 410×502 companion eye poses, and NVS scope-hold behavior on reboot.
  3. Verify CO5300 AMOLED dim-clock brightness, QMI8658 wrist-raise wake, PCF85063 RTC time sync, and ES7210/ES8311/NS4150B pinouts match `watch_board_pins.h` with live audio capture (`esphome/micro-opus` fixed-point).
  4. Leave `CONFIG_COMPANION_WEBRTC_LIVE_PEER=n` and `CONFIG_COMPANION_SLATE_WIFI_DIRECT=n` unless Wi-Fi opt-in bench testing is explicitly requested.
- [ ] Local Windows/ZFS Sovereign Soul (`pdfctx`) verification (Wave 4 blueprint).
