# QA-ART-02: deterministic emulator baseline (HOLD for real ARTEMIS engine)

This is a testing-only candidate. The existing Nexus-Bridge #14 mock contract is unchanged. No Android app source, BLE, encrypted memory, model settings, signing keys, or production install changes. This runner does not dispatch the Google ARTEMIS engine; it supplies an independent oracle for a subsequent isolated model-driven run. A successful run here verifies only a synthetic local memory command in the older lab build, not real chat inference, encryption migration, cancellation, or Pixel/Waveshare behavior.

## Fixed artifact and scope

- Existing public Alterego CI seed commit `757c964c3fc514de27414ec9a43699e52efcc011`, run `51901362018`, artifact `17893288649` (original CI debug signer, not the separately re-signed seed/upgrade pair).
- Archive SHA-256 `670827d6cbf68379ca268c0069f1c861a0945af510968fde3376634ee51f9fa0`; APK SHA-256 `99e835acf9e53a68a569b36e840b7caf143cb9ab8d932fd0c3005fceeb4410f6`. Verified original archive; x86_64 library present. Requires exact same hash after install. Artifact expiration is a failure, never substitute another build.
- Standard GitHub-hosted Ubuntu runner on the existing public repository, no larger runner, provider key, paid model, or external service. One 15-minute maximum job; public standard hosted runner compute is free per GitHub documentation. Manual dispatch additionally requires the owner/runner to confirm no-charge capacity; PR execution is limited to this same-repository dedicated branch. No screenshots, raw accessibility tree, APK re-upload or retained device state.
- SDK packages requested by API/ABI, actual component package revisions printed; not yet proven available or fully reproducible. Host and fresh AVD isolation must pass. ADB restricted to exactly `emulator-5554`, AVD name `artemis-lab`, emulator kernel flag, new loopback-only network namespace and empty provider environment. All input uses fixed text and lab-package UI nodes, never a real device. No shared ADB server, `pm clear`, app update, backup, data export or generalized command API. No credential leakage or recording. Emulator process stopped at job exit. If any gate fails, terminate rather than relaxing it.

## First acceptance scenario

1. Fresh install of the exact lab APK; no other third-party apps.
2. Open **Chat with Grim**. `/memory` must report no saved memories.
3. Run `/remember lab = blue teapot`; wait for the exact saved notice.
4. Force-stop only the isolated lab package, verify the process exited, relaunch and run `/memory` again. Match the exact listing `lab = blue teapot` with recall enabled.
5. Confirm no daily app or other third-party package. Emit bounded structured receipt with exact build and assertion names. A failed gate is not a pass; ARTEMIS engine status remains `not_run`; release eligibility always false.

Host tests cover namespace guard, package/device selection, foreground and node validation, exact memory and negative controls, partial receipt and synthetic sequencing. A deliberately wrong restart listing must fail. The UI test needs a real emulator to validate selectors and environmental assumptions. No actual physical-device proof.

Next: obtain an independent exact-head review of the workflow and evidence, then run on the isolated standard emulator. Once the baseline has real evidence, evaluate the pinned ARTEMIS engine with locally runnable models inside an equivalent no-egress boundary and compare its claimed success with an independent device assertion. Do not promote a model or receipt to release acceptance without this comparison; keep broader P0 deployment gates separate.
