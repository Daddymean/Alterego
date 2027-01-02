# Third-Party Notices

This repository (`Daddymean/Alterego`) incorporates clean-room adaptations and selected permissive upstream components (strictly OSI MIT / Apache-2.0 / BSD-3-Clause only).

## ultrapg/OpenFlow

- **Upstream URL:** https://github.com/ultrapg/OpenFlow
- **Pinned Commit SHA:** `e5a8b3e53c2766a66c6c783e17470693965f8368`
- **License:** Apache License 2.0 (`Apache-2.0`)
- **Adapted Components:**
  - `app/src/main/java/com/example/data/npu/TensorNpuPolicy.kt` — Tensor G5 (`laguna`) / G6 (`malibu`) detection, `SDK_INT >= 37` precompiled encoder gate with clean Android 16 (SDK 36) fallback, and Google Tensor symlink dispatch stager.
  - `app/src/main/java/com/example/data/npu/AotCacheManager.kt` — `noBackupFilesDir` AoT cache directory layout, crash-recovery lock handling, and runtime/SDK fingerprint staleness checks.
  - `app/src/main/java/com/example/data/npu/ParakeetLiteRtRecognizer.kt` — Single on-device Parakeet TDT 0.6B v3 LiteRT 5s/2s sliding-window recognizer and normalized suffix-prefix seam merger.
- **Explicit Exclusions:** All Qualcomm QNN/Hexagon Gradle download tasks, `ai.desertant:*`, Whisper, Canary, Cohere, ONNX Runtime, Nemotron, and Llama-Hexagon code were stripped.

## keanji-x/bellbird

- **Upstream URL:** https://github.com/keanji-x/bellbird
- **Pinned Commit SHA:** `d2a389d317dc7f3f4a6c4e63f7033520f82bb60f`
- **License:** Apache License 2.0 (`Apache-2.0`) — strictly `crates/` and `plugins/voice-plugin-litert/` / `plugins/common/` only.
- **Explicit Exclusion:** Nothing was inspected or copied from `bellbird/app/` (which is PolyForm Noncommercial 1.0.0).
- **Ported / Adapted Components:**
  - `native/bellbird-bridge/include/voice_engine.h` (from `crates/voice-contract/include/voice_engine.h`)
  - `native/bellbird-bridge/include/voice_accel_plugin.h` (from `crates/voice-hal/include/voice_accel_plugin.h`)
  - `native/bellbird-bridge/plugins/common/cache_identity.h`
  - `native/bellbird-bridge/plugins/voice-plugin-litert/{litert_plan.h,voice_plugin_litert.cpp,test_litert_plugin.cpp,build.sh}`
  - `native/bellbird-bridge/src/lib.rs` — clean-room zero-dependency Rust C-ABI/JNI bridge matching `voice_engine.h` and `QTTS0001` header verification (`crates/voice-runtime/src/package.rs`).
  - `app/src/main/java/com/example/data/tts/{LocalTtsBackend.kt,BellbirdPackValidator.kt,BellbirdNativeBridge.kt,BellbirdMingTtsEngine.kt,AlteregoTextToSpeechService.kt}` — clean-room Kotlin wrapper, `QTTS0001` validator, and offline-only `TextToSpeechService`.

## reynsys/Sylkron

- **Upstream URL:** https://github.com/reynsys/Sylkron
- **Pinned Commit SHA:** `8ba505ca37228a2c87b1a8ced4711d8cfd62b4a7`
- **License:** Apache License 2.0 (`Apache-2.0`)
- **Explicit Exclusions:** `wifi_wx.c` (Open-Meteo CC BY 4.0) and all font files (`.ttf` / `font_*.c`) were excluded.
- **Ported / Adapted Components:**
  - `firmware/watch-esp32s3/components/watch_power/` — AMOLED active/dim-clock/sleep power FSM, QMI8658 wrist-raise detector, AXP2101 battery register decoder, PCF85063 BCD RTC codec, and shared I2C HAL (`SDA=15, SCL=14`) preserving verified Waveshare 2.06 pinouts.
  - `firmware/watch-esp32s3/components/gadgetbridge_ble/` — zero-cloud Gadgetbridge notification, call, media, and time-sync handlers gated strictly on bonded+encrypted BLE links.

## scottli139/beecord & esphome/micro-opus

- **Upstream URL:** https://github.com/scottli139/beecord
- **Pinned Commit SHA:** `f407dca5dfd3ce852f2738ce5d2544540c113ec1`
- **License:** Apache License 2.0 (`Apache-2.0`)
- **Opus Dependency:** `esphome/micro-opus` (`^0.3.6`, https://github.com/esphome-libs/micro-opus, `Apache-2.0`). Explicitly does **not** link `espressif/esp_audio_codec` (Espressif Modified MIT).
- **Ported / Adapted Components:**
  - `firmware/watch-esp32s3/components/buzzlink_audio/` — CRC-16/CCITT-FALSE, BuzzLink v1 framing/reassembly (encrypted-BLE gated), ES7210/ES8311 capture lifecycle & I2S/PA wiring, and fixed-point Opus encoder wrapper.
  - `firmware/watch-esp32s3/docs/BUZZLINK.md` and `firmware/watch-esp32s3/tools/ble_smoke.py`.
  - `tools/watch-hud-sim/{virtual_watch_sim.c,bmp_to_png.py}` — Linux-compatible virtual-device LVGL 9 CI simulator replacing macOS `sips`.

## openai/openai-live-esp32

- **Upstream URL:** https://github.com/openai/openai-live-esp32
- **Pinned Commit SHA:** `4d7aacd963479d09f14b685946e8e4d0c42b8fa2`
- **License:** Apache License 2.0 (`Apache-2.0`)
- **Explicit Exclusions:** Does **not** link `espressif/esp_audio_codec` (Espressif Modified MIT field-of-use restriction) and does **not** copy 1.8"/1.75" board examples; 2.06 audio routes strictly through `buzzlink_audio` and `esphome/micro-opus` (`Apache-2.0`). Disabled by default (`CONFIG_COMPANION_WEBRTC_LIVE_PEER=n`).
- **Ported / Adapted Components:**
  - `firmware/watch-esp32s3/components/live_peer/` — bounded portable C11 WebRTC/Opus offerer (RFC 5389 STUN, SDP offer/answer with mandatory SHA-256 fingerprint, RFC 7983 demux, RFC 3550 RTP/Opus 48 kHz packetizer/depacketizer, peer state machine, and 2.06 `buzz_audio_fsm_t` bridge) plus Kconfig-gated ESP-IDF shim.

## mateuszsikora/slate

- **Upstream URL:** https://github.com/mateuszsikora/slate
- **Pinned Commit SHA:** `df92781b02f48c96a5254f47443eecc3285672a5`
- **License:** MIT License (`MIT`)
- **Explicit Exclusions:** Home Assistant/ESPHome server components and external font files were excluded; Wi-Fi HTTP/WS direct provider is gated off by default (`CONFIG_COMPANION_SLATE_WIFI_DIRECT=n`). Default watch transport is Alterego's encrypted BLE downlink (`7b6a0003`, magic `0xC2`).
- **Ported / Adapted Components:**
  - `firmware/watch-esp32s3/components/slate_cards/` — zero-malloc declarative config parser, provider-neutral bound state store, 410×502 tile layout geometry, encrypted BLE `0xC2` chunked transport, and LVGL 9 renderer (`slate_ui_lvgl.c`, built in `tools/watch-hud-sim/`).

## xisnn/Rurea

- **Upstream URL:** https://github.com/xisnn/Rurea
- **Pinned Commit SHA:** `4b4c5f298baab9ab82a5c1df35f17967264c5302`
- **License:** MIT License (`MIT`) — strictly clean-room architectural adaptations of `rurea-mobile/` action safety policy and offline WebGL2 portrait isolation.
- **Explicit Exclusions:** Nothing was inspected or copied from `tools/sandbox/` (which bundles GPL-2.0/GPL-3.0/LGPL-3.0 sandbox utilities), and zero character `.webp`/Live2D rig artwork was copied.
- **Ported / Adapted Components:**
  - `app/src/main/java/com/example/data/guard/SensitiveActionGuard.kt` — three-tier agentic safety policy (`HARD_DENY` in all modes for payment/banking/wallet apps and gateways, password/OTP/CVV fields, security PIN keypads, zero-width/spaced disguised payment triggers, charge-bearing forms, self-UI writes, and unattended approval requests) + SHA-256 `ScreenSnapshotGuard` stale-screen binding.
  - `app/src/main/java/com/example/ui/portrait/OfflineWebGl2Portrait.kt` and `app/src/main/assets/portrait/webgl2_portrait.html` — zero-network procedural WebGL2 companion portrait stage with strict offline CSP (`connect-src 'none'`, `default-src 'none'`) and blocked WebView network loads.

## yuheng-66/esp32-voice-dial

- **Upstream URL:** https://github.com/yuheng-66/esp32-voice-dial
- **Pinned Commit SHA:** `6d0e17cd49ae1d8894da49268cd5fd93ab81a9a8`
- **License:** MIT License (`MIT`)
- **Explicit Exclusions:** Zero 1.75" AMOLED board pinouts or PlatformIO/Arduino glue were copied (uses verified Waveshare 2.06 `watch_board_pins.h` only); `SpaceMonoVlw.h` and `assets/fonts/` (SIL OFL 1.1) were excluded.
- **Ported / Adapted Components:**
  - `firmware/watch-esp32s3/components/voice_dial/` — portable C11 160-sample/86-byte IMA ADPCM BLE mic packet codec (`0xA1` magic), zero-malloc SPSC PCM ring buffer, 410×502 radial touch voice/macro dial model with 6.5° hysteresis and encrypted-BLE link enforcement, and LVGL 9 virtual-watch renderer (`voice_dial_ui_lvgl.c`).

## summer-exe/deskbot

- **Upstream URL:** https://github.com/summer-exe/deskbot
- **Pinned Commit SHA:** `1e1a80a3e0bfbbed5069594fa4bf2205e9b39421`
- **License:** Apache License 2.0 (`Apache-2.0`)
- **Explicit Exclusions:** Zero round-AMOLED/servo pins, zero Arduino `.ino` glue, zero `narrowfont.h` font data, and zero Grok Voice / Wi-Fi / WebSocket / ntfy / OTA cloud code were copied.
- **Ported / Adapted Components:**
  - `firmware/watch-esp32s3/components/deskbot_face/` — portable C11 8-pose companion eye/face morphing (`easeOutBack` `c=1.7`), smooth cubic Hermite blink (`180 ms`), deterministic gaze saccades, QMI8658 IMU tilt float, and spherical lens projection adapted to Waveshare 2.06 (`410×502`) + LVGL 9 renderer (`deskbot_face_ui_lvgl.c`).

## Google LiteRT & LiteRT-LM

- **Artifacts:** `com.google.ai.edge.litert:litert:2.4.2`, `com.google.ai.edge.litert:litert-npu-runtime-google-tensor:2.4.2`, `com.google.ai.edge.litertlm:litertlm-android:0.19.1`
- **License:** Apache License 2.0 (`Apache-2.0`)
- **Source:** Google Maven (`https://dl.google.com/dl/android/maven2/`)

```text
Licensed under the Apache License, Version 2.0 (the "License");
you may not use these files except in compliance with the License.
You may obtain a copy of the License at

    http://www.apache.org/licenses/LICENSE-2.0

Unless required by applicable law or agreed to in writing, software
distributed under the License is distributed on an "AS IS" BASIS,
WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
See the License for the specific language governing permissions and
limitations under the License.
```
