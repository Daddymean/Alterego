# QA-ART-02: deterministic emulator baseline (HOLD for real ARTEMIS engine)

This is a testing-only candidate. The existing Nexus-Bridge #14 mock contract is unchanged. No Android app source, BLE, encrypted memory, model settings, signing keys, or production install changes. This runner does not dispatch the Google ARTEMIS engine; it supplies an independent oracle for a subsequent isolated model-driven run. A successful run here verifies only a synthetic local memory command in the older lab build, not real chat inference, encryption migration, cancellation, or Pixel/Waveshare behavior.

## Fixed artifact and scope

- Existing public Alterego CI seed commit `757c964c3fc514de27414ec9a43699e52efcc011`, run `51901362018`, artifact `17893288649` (original CI debug signer, not the separately re-signed seed/upgrade pair).
- Archive SHA-256 `670827d6cbf68379ca268c0069f1c861a0945af510968fde3376634ee51f9fa0`; APK SHA-256 `99e835acf9e53a68a569b36e840b7caf143cb9ab8d932fd0c3005fceeb4410f6`. Verified original archive; x86_64 library present. Requires exact same hash after install. Artifact expiration is a failure, never substitute another build.
- Standard GitHub-hosted Ubuntu runner on the existing public repository, no larger runner, provider key, paid model, or external service. One 20-minute maximum job (including a bounded dependency preparation step); public standard hosted runner compute is free per GitHub documentation. Manual dispatch additionally requires the owner/runner to confirm no-charge capacity; PR execution is limited to this same-repository dedicated branch. No screenshots, raw accessibility tree, APK re-upload or retained device state.
- SDK packages requested by API/ABI, actual component package revisions printed; package revisions are observed, not immutable toolchain inputs. Host and fresh AVD isolation must pass. ADB restricted to exactly `emulator-5554`, AVD name `artemis-lab`, emulator kernel flag, new loopback-only network namespace and empty provider environment. All input uses fixed text and lab-package UI nodes, never a real device. No shared ADB server, `pm clear`, app update, backup, data export or generalized command API. No credential leakage or recording. Emulator process stopped at job exit. If any gate fails, terminate rather than relaxing it.

## First acceptance scenario

1. Fresh install of the exact lab APK; no other third-party apps.
2. Open **Chat with Grim**. `/memory` must report no saved memories.
3. Run `/remember lab = blue teapot`; wait for the exact saved notice.
4. Force-stop only the isolated lab package, verify the process exited, relaunch and run `/memory` again. Match the exact listing `lab = blue teapot` with recall enabled.
5. Confirm no daily app or other third-party package. Emit bounded structured receipt with exact build and assertion names. A failed gate is not a pass; ARTEMIS engine status remains `not_run`; release eligibility always false.

Host tests cover namespace guard, package/device selection, foreground and node validation, exact memory and negative controls, partial receipt and synthetic sequencing. A deliberately wrong restart listing must fail. The UI test needs a real emulator to validate selectors and environmental assumptions. No actual physical-device proof.

## Baseline evidence (December 30, 2026 UTC)

[CI 52687046056](https://github.com/Daddymean/Alterego/actions/runs/52687046056), exact QA head `92665cee8a7e262b505e3761f78398ca6cce2ef7`, job 163054596853: ten host tests and seven live assertions passed. The actual installed lab APK matched the pinned hash, empty memory was checked, synthetic memory saved, process stopped, and the exact value persisted after restart. Daily app absent. Normal Android verification [52687045956](https://github.com/Daddymean/Alterego/actions/runs/52687045956) succeeded. No actual ARTEMIS engine, physical Pixel/Waveshare, encryption migration, or independent Gemini review.

## Narrow ARTEMIS capture primitive trial (separate receipt; not_run until verified)

Pinned Apache-2.0 upstream `351ca8422f7b5b54e80a9c1ce03a222e02415b6b`, lock SHA-256 `2c63863dd5827482d7e206a887219c6438ce61dc494d9cc596f862378decc19a`. Important correction: [mobile_get_device_state](https://github.com/google/artemis/blob/351ca8422f7b5b54e80a9c1ce03a222e02415b6b/mcp_server/tools/device_state.py) calls get_screen_data **before** choosing screenshot vs hierarchy. Its [controller](https://github.com/google/artemis/blob/351ca8422f7b5b54e80a9c1ce03a222e02415b6b/artemis/mcp/adb_server.py) initializes the [screen client](https://github.com/google/artemis/blob/351ca8422f7b5b54e80a9c1ce03a222e02415b6b/artemis/clients/screen_client_factory.py), which can fall back to UIAutomator2 and modify device state. Do not invoke this standard observer or MCP server here.

Instead test the unmodified upstream [AccessibilityClient.get_screenshot](https://github.com/google/artemis/blob/351ca8422f7b5b54e80a9c1ce03a222e02415b6b/artemis/clients/accessibility_client.py) directly; this specific method invokes only ADB screencap and returns a PIL image, with no helper attach or UIAutomator fallback. Import in the existing network namespace, initialize with a rejecting helper manager and provisioning false, never connect, request hierarchy, invoke OCR, start a model/server, or call agents. Use only one exact loopback ADB screencap process; Python audit hook denies other subprocesses and socket operations as an additional tripwire, not a replacement for OS isolation. Do not persist or publish images; report only dimensions and a digest of RGB pixels from the synthetic emulator, with exact upstream revision. Verify exact lab foreground/package before and after even on failure. The observer result is separate from the passed memory oracle and does not establish an ARTEMIS MCP/engine pass.

Dependencies are prepared on the public standard runner before device creation, with sanitized environment, pinned uv binary checksum, source commit and lock digest, no workspace build or source distribution build. Full upstream imports have a broad locked dependency graph; none become Android runtime dependencies. If lock installation/import/capture fails, report not-run/fail rather than relax pins or permit helpers. No dependency cache or artifact/screenshot upload. The local host has no emulator full-engine proof.

Next: independently review exact head and both receipts, then prove a model-free negative control with independent device evidence. Any autonomous ARTEMIS task requires a verified local model and separate bounded implementation. Keep P0 deployment gates separate; no physical device access or release acceptance.
