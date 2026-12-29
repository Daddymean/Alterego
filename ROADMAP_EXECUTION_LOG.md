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

## Windows-Host Verification Checklist (Decision 4)

- [ ] Physical Pixel 10 Pro ADB / ARTEMIS live smoke runs (Wave 1 scripts; `/review`, `/memory off`, `/stats`).
- [ ] Physical Pixel 10 Pro on-device Tensor G5 (`laguna`) LiteRT / Bellbird Ming 3.0 `.bbpack` voice checks (Wave 2).
- [ ] Physical Waveshare ESP32-S3-Touch-AMOLED-2.06 bench checks (do not flash without explicit approval; Wave 3).
- [ ] Local Windows/ZFS Sovereign Soul (`pdfctx`) verification (Wave 4 blueprint).
