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
