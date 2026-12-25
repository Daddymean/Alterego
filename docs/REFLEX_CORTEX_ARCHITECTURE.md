# Reflex-Cortex Fusion Architecture (`antigravity/reflex-cortex-fusion`)

This branch integrates the permissive, low-bloat roadmap pillars into one cohesive offline-first runtime across Android (`AlterEgo / Grim`) and the portable C11 watch core (`Waveshare ESP32-S3-Touch-AMOLED-2.06`) while enforcing every Part 4 & Part 7 scope guardrail.

## Architectural Pillars

1. **Verifiable Zero-WAN Privacy Proof (`GrimNetworkAudit.kt`)**
   - Inspired by `Nido007-cmyk/Nido` (`networkAudit.ts`, MIT).
   - Domain-separated AES-GCM helpers (`grimSealDomain` / `grimOpenDomain` in `GrimActiveCrypto.kt`) keep `GRIMACT1` (`grim_active.grimact`), `GRIMAUD1` (`grim_network_audit.grimaud`), and `GRIMCAT1` (`grim_field_sourcing.grimcat`) cryptographically isolated against cross-domain ciphertext transplants.
   - Sanitizes every endpoint before persistence: strips query strings, fragments, and credentials from URLs; redacts BLE MAC addresses (`AA:BB:CC:DD:EE:FF` -> `bt:..:EE:FF`); never stores user prompts or payloads.
   - Exposed via `/audit` and appended to `/stats` (`0 WAN events across N offline turns`). `/stats reset` resets window counters without deleting durable audit entries.

2. **Checkpointed Agent Runtime & Compression (`GrimAgentRuntime.kt`)**
   - Inspired by `JetBrains/koog` (Apache-2.0) implemented natively on Kotlin `2.2.10` / Java `11` with zero Ktor/MCP transitive bloat.
   - `GrimReviewCheckpointStore`: SHA-256 keyed over `(userTurnsOldestFirst, answerUnderReview, memory)` so an interrupted `/review` recovers cleanly at `REVISE` in **1 model call** instead of repeating `CRITIQUE`. Changed history or memory invalidates stale checkpoints automatically.
   - `GrimHistoryCompressor`: two-stage compaction in `GrimBudget` (`compactCandidates`). Preserves numeric/correction user facts (`$`, `%`, `correction`, `fees`, `shipping`, `profit`, `premium`) before falling back to minimal 1-turn compaction.
   - `GrimResponsePolicy`: linear whitespace scanner for ASCII and non-whitespace Unicode letters/digits, safely falling back to regex for Unicode separators/surrogates.

3. **Unified Offline Field-Sourcing Suite (`GrimFieldSourcing.kt`)**
   - Exact `BigDecimal` troy-weight melt math (`/melt`, `/melt lot`) inspired by `Daddymean/Gold-calc` (`31.1034768` g/ozt, `dwt`, `gr`, karat `6K–24K`, `.900`, sterling `.925`, platinum, palladium, nominal `gf` warning, `$0` `gp` warning).
   - Encrypted offline comp catalog & deal grader (`/comp save`, `/comp <query> ask=<price>`) inspired by `nirholas/x402-shop-scout` (Apache-2.0), computing net proceeds after fees/shipping, profit, ROI %, and `BUY` / `NEGOTIATE` / `PASS` verdicts with zero network access.
   - Deterministic local unit converter (`/convert`) covering weights, lengths, and temperatures.
   - Sourcing draft queue (`/draft confirm`, `/draft list`, `/draft clear`) backed by `GRIMCAT1`.
   - `GrimSomaticBridge`: live verdict bus emitting structured cues whenever `/bid`, `/bid correct`, `/melt`, or `/comp` runs.

4. **HITL Working-Memory Hygiene (`GrimWorkingMemoryCurator.kt`)**
   - `/memory hygiene` surfaces unused topics and absolutist mirror-trap framing as editable `/forget` and `/correct` suggestions.
   - Strictly human-in-the-loop: zero autonomous deletion, zero autonomous prompt rewriting on Gemini Nano.

5. **Closed-Loop Somatic Watch Protocol & Tier-0 Reflexes**
   - Android: `CompanionDownlink.kt` (`state`, `reply`, `supersede`, `somatic`), `CompanionOutboundQueue` (sequential chunk writes + stale-turn dropping), `CompanionReflexRouter` (closed loop between `/bid` corrections, watch `TAP` intents, `CANCEL` barge-in, and `LOCAL_BLE` audit logging), and `AndroidCompanionBleTransport.kt` (`7b6a0003` discovery/write pump).
   - Watch C11 (`firmware/watch-esp32s3/`): `companion_downlink.h/.c` implements zero-allocation strict UTF-8 & JSON decoding, somatic HUD state machine (`cp_hud_state_t`), exact-turn supersession, and `cp_reflex_classify` Tier-0 local routing.
   - Fixes `main.c` mutex release on `cp_chunker_init()` failure and checks both `OUR_SEC` and `PEER_SEC` in `ble_gatt_server.c`.

## Guardrails Preserved

- No copyleft (AGPL/GPL/PolyForm) code copied.
- No Lua VM or `esp-sr` binary blobs on the ESP32-S3 watch.
- No Kotlin/Gradle toolchain churn or new Maven runtime dependencies.
- No cloud fallback added to Grim, field sourcing, or the watch link.

## Wave 2 Additions

6. **Sovereign Soul Phase 1 (`GrimSovereignSoul.kt`)**
   - Immutable SHA-256 hash-chained verbatim archive sealed with domain-separated AES-GCM (`GRIMSOUL`, `grim_sovereign_soul.grimsoul`).
   - Zero-plaintext in-memory Android SQLite FTS4 search index (`SQLiteDatabase.create(null)`) rebuildable deterministically via `/soul rebuild`.
   - Commands: `/soul note`, `/soul search`, `/soul verify`, `/soul rebuild`. Auto-captures committed exchanges from `OfflineGrimScreen` and confirmed drafts from `/draft confirm`.

7. **Offline Physical Key Recovery Ceremony (`GrimShamirRecovery.kt`)**
   - Pure-Kotlin GF(2^8) Shamir `k-of-n` secret sharing (irreducible polynomial `0x11B`) with CRC32-checked printable paper/steel share codes (`GRIM1-<K>OF<N>-<IDX>-<HEX>-<CRC32>`).
   - Verified end-to-end restoring a PBKDF2/AES-GCM recovery archive onto a clean store from any `k` shares while `k - 1` shares or single-character corruptions fail closed.

8. **Overnight Charging+Idle Curator (`GrimOvernightCurator.kt`)**
   - Deterministic synthetic regression gate (`/calc`, `/bid` Lot 42, `/melt`, zero-WAN audit, Sovereign Soul hash chain) + FTS4 rebuild + HITL morning approval queue (`/morning`, `/morning run`, `/morning approve <id>`, `/morning dismiss <id>`).
   - Registered `GrimCuratorJobService` (`BIND_JOB_SERVICE`, `exported="false"`, zero new `<uses-permission>` entries) with `setRequiresCharging(true)`, `setRequiresDeviceIdle(true)`, and `NETWORK_TYPE_NONE`.

9. **Live Somatic UI Strip, Watch Barge-In & `/comp export`**
   - `OfflineGrimScreen.kt` displays an OKLab `grim_somatic_banner` with 1-tap `Stage draft` and `Dismiss` controls, binds `GrimCompanionUiBridge` watch `CANCEL` barge-in to `cancelReply()`, and notifies the watch strictly after `GrimReplyGate` saves and publishes.
   - `/comp export` emits a bounded (`<= 4 KB`) SHA-256-digested JSON wrist triage snapshot.

10. **410×502 Watch Somatic HUD Simulator, C11↔Kotlin Parity & Symbol-Hash Ledger**
    - `tools/watch-somatic-sim/`: zero-dependency pure-C11 410×502 CO5300 framebuffer renderer & BMP writer linked directly against `companion_protocol.c` and `companion_downlink.c` under ASan/UBSan.
    - `CompanionC11CrossCheckTest.kt`: executes C11 `--dump` vectors inside JUnit and asserts byte-for-byte parity between C11 and Kotlin uplink/downlink codecs.
    - `tools/symbol-anchor/symbol_anchor.py` + `docs/evidence_ledger.json`: `ClickHouse/loom`-style Kotlin/C11 symbol-hash anchoring detecting refactor staleness on 10 critical invariants.

## Wave 3 Additions (ESP32-S3 Watch Integration)

11. **Shared `somatic_hud` Component & Waveshare ESP32-S3-Touch-AMOLED-2.06 Drivers**
    - `firmware/watch-esp32s3/components/somatic_hud/`: single pure-C11 clipped-band renderer outputting either pre-swapped RGB565-BE 20-row DMA bands for CO5300 QSPI or RGB888 BMP frames for the host simulator (zero duplicated rendering logic, zero heap churn), plus bottom-bar touch hit-testing.
    - `firmware/watch-esp32s3/main/board_waveshare_206.c`: native ESP-IDF v5.5 drivers (`CO5300` QSPI `X_OFFSET=22`, `FT3168`/`CST820B` touch, `AXP2101` battery/`PWR` short-press, `QMI8658C` wrist-raise IMU, `PCF85063` RTC, `GPIO18` + optional `DRV2605L` haptics) with graceful headless fallback.

12. **Closed-Loop Watch Runtime, `0xC2` `/comp export` Sync & Numeric Comparison Pairing**
    - `companion_runtime.h/.c`: FIPS 180-4 SHA-256, constant-time verified `/comp export` cache (`<= 4096 B`, up to 24 items, exact integer cents, persisted in NVS `comps`), `0xC2` streaming sync (`256 × 16 B` at `MTU = 23`), automatic `TAP -> final reply/somatic -> ACK(tap_seq)`, 8 s AMOLED sleep, non-blocking `65/55 ms` haptic scheduler, local countdown timer, `comp.next` zero-radio reflex, and `QMI8658C` wrist-raise filter.
    - `CompanionCompSyncCodec` (`CompanionDownlink.kt`) and `AndroidCompanionBleTransport.sendCompSnapshotToWatch(...)` stream bounded `/comp export` snapshots over encrypted `7b6a0003` writes with `LOCAL_BLE` audit logging.
    - Fixed unsynced watch RTC (`now_wall_ms == 0`) false `CP_DL_ERR_FUTURE_SKEW` rejection in `companion_downlink.c`, enabled 6-digit LE SC Numeric Comparison pairing by default, and added a 26-header `idf_stubs/` GCC compile gate for all 4 `main/*.c` files.

## Wave 4 Additions (Sovereign Sync, Voice HITL, Private Mesh & Stage-0 Verification)

13. **Sliding-Window Sovereign Soul Anchor, `GRIMSYNC1` E2EE Delta Sync & Full-Stack Shamir Recovery (`GrimSovereignSoul.kt`, `GrimSovereignSync.kt`)**
    - Fixed the latent sliding-window hash-chain break past `2,000` records by tracking `anchorPrevSha256` across evictions and persisting a backward-compatible v2 `{ "v": 2, "anchor": ..., "records": [...] }` snapshot inside `GRIMSOUL` (still loading legacy root `JSONArray` files).
    - `GRIMSYNC1`: PBKDF2-HMAC-SHA256 (`210,000` default iterations) + AES-256-GCM (header bound as AAD) exports/imports `seq > sinceSeq` deltas with continuous SHA-256 linkage, idempotent prefix overlap, and fail-closed fork/tamper rejection; exposed via `/soul syncstatus`.
    - `GrimFullStackRecovery`: packs `GrimActiveVault`, `GrimSovereignSoul` (`anchor` + records), and `GrimFieldSourcing` (`comps` + `drafts`) into one `GRIMARC1` archive protected by `k-of-n` CRC32-verified Shamir `GRIM1-...` share codes, restoring atomically onto clean targets.

14. **Voice-Note-to-Structured-Record HITL Pipeline & Floating Overlay Offline Sourcing Bridge (`GrimVoiceCapture.kt`, `OverlayMoodAndIntent.kt`, `PersonaOverlayService.kt`)**
    - `GrimSpokenSourcingParser`: deterministic zero-cloud parser translating natural spoken melt, comp, unit-conversion, and active-bid queries into `/melt`, `/comp`, `/convert`, and `/bid current`.
    - `GrimVoiceNoteStructurer` (`/voice`): clean-room `matthiasn/lotti` HITL pattern archiving verbatim transcripts in `GrimSovereignSoul` while staging comp, preference, and task proposals into `GrimOvernightCurator` (`origin = "voice"`, preserved across overnight hygiene runs) with zero automatic memory/catalog writes.
    - Hardened `PersonaOverlayService.kt` with `THINKING` tap barge-in cancellation (`activeReplyJob`), a 15 s `SpeechRecognizer` watchdog, local sourcing/voice-note fast-paths ahead of cloud Gemini, and `OverlayMoodEmotion.fromSomaticCue`.

15. **Opt-In Private LAN / Tailscale Sovereign Mesh Router (`GrimLanMeshRouter.kt`, `GrimNetworkAudit.kt`)**
    - Clean-room `NVIDIA/Personal-AI-Router` (Apache-2.0) pattern on pure `java.net` (zero Maven/Ktor deps), defaulting strictly to `OFF` (`/mesh [status|off|endpoint <ip-url> [model=<tag>]]`).
    - `isStrictlyPrivateOrTailscaleEndpoint`: accepts only numeric loopback (`127/8`, `::1`), RFC1918 (`10/8`, `172.16/12`, `192.168/16`), Tailscale CGNAT (`100.64/10`), and IPv6 ULA/link-local (`fc00::/7`, `fe80::/10`) literals — rejecting DNS hostnames (anti-DNS-rebinding), public IPv4-mapped IPv6 (`::ffff:8.8.8.8`), `100.128.0.1`, credentials, query/fragments, and HTTP redirects (`instanceFollowRedirects = false`).
    - Audits `LOCAL_LAN` (`LAN_MESH_CALL`, `LAN_MESH_FALLBACK`) and `WAN_GUARD` (`WAN_BLOCKED`) while keeping `0 WAN events` intact; falls back cleanly to on-device `NanoGrimEngine` on any failure.

16. **Deterministic Stage-0 Pre-Filter & Browser Watch Flasher (`tools/stage0-review/`, `tools/watch-flasher/`)**
    - `stage0_prefilter.py` (`alibaba/open-code-review` pattern): enforces exact `<uses-permission>` allowlist + `allowBackup="false"`, zero `esp-sr`/Lua dependencies on ESP32-S3, zero copyleft SPDX markers, zero WAN URL literals in `data/grim` or firmware, and `0 STALE` symbol anchors in `docs/evidence_ledger.json`.
    - `package_web_flasher.py` (`Daddymean/keithpod-flasher` pattern): merges `bootloader.bin` (`0x0`), `partition-table.bin` (`0x8000`), and `companion_watch.bin` (`0x10000`) with `0xFF` padding into `waveshare_amoled206-factory.bin` + `manifest.json` + `SHA256SUMS`.
    - `tools/watch-flasher/index.html`: zero-CDN offline Web Serial flasher & interactive 410×502 CO5300 Somatic HUD + `0xC1`/`0xC2` packet simulator.

## Wave 5 Additions (Hybrid Cortex Index, Production Watch Coordinator, V2-06 OneBox & V2-07 Eval Gate)

17. **Zero-Plaintext Hybrid Vector + SQLite Ontology Graph (`GrimSovereignCortexIndex.kt`, `GrimSovereignSoul.kt`, `GrimFieldSourcing.kt`)**
    - Inspired by `liliang-cn/cortexdb` (MIT) and `alibaba/zvec` (Apache-2.0) with zero native blobs and zero disk writes.
    - `GrimFeatureHashVectorizer`: 128-D signed feature hashing over word unigrams, bigrams, and padded character 3/4-grams (bridging compact model numbers like `TPS-L2` ↔ `tpsl2`).
    - Typed `cortex_edges` SQLite ontology graph (`SOLD_FOR`, `ASKING`, `PURITY`, `HAS_TAG`, `ACTION_TASK`) with 1-hop + 2-hop lookup (`/soul graph <entity>`) and Reciprocal Rank Fusion (`/soul hybrid <query>`). Also upgrades `/comp` lookup with typo-tolerant vector fallback.

18. **Production Pixel-to-Watch BLE Bridge Coordinator (`GrimWatchBridgeCoordinator.kt`, `CompanionReflexRouter.kt`, `OfflineGrimScreen.kt`)**
    - Fail-closed `/watch [status|bind <id> <MAC>|sync|unbind]` coordinator connecting `GrimSomaticBridge`, `OfflineGrimScreen` (`GrimCompanionUiBridge`), `CompanionGate`, `CompanionReflexRouter` (`comp.sync` TAP), and `AndroidCompanionBleTransport`.
    - Emits zero BLE scans or radio traffic when unbound; redacts Bluetooth MACs in all replies and audit records; streams bounded `<= 4096 B` `/comp export` snapshots over `0xC2` chunks.

19. **V2-06 Three-Tool Deterministic OneBox Suite & Natural-Language Fast-Path (`GrimOneBoxTools.kt`, `GrimVoiceCapture.kt`, `OfflineGrimScreen.kt`)**
    - Enforces `ONEBOX_TOOL_CAP = 3`: `/margin` (exact `BigDecimal` fee/net/break-even/ROI + somatic cue), `/timer` (auction countdown + lap splits), and `/manifest` (box-lot tally + top-heavy `CONCENTRATION WARNING`).
    - Extends `GrimSpokenSourcingParser` with margin/timer fast-paths and routes matching natural-language inputs in `OfflineGrimScreen` straight to `grimLocalCommand` with `0` model calls.

20. **V2-07 Paired-Permutation Eval Gate & Distilled Cross-Harness Lessons (`tools/eval-gate/`, `docs/DISTILLED_LESSONS.md`)**
    - `hermes_eval_gate.py` (`NousResearch/hermes-agent-self-evolution` MIT pattern): enforces `NEVER`-rule invariants, zero critical-case regressions, and one-sided paired sign-flip permutation significance (`p < 0.05`) over 18 offline benchmark cases.
    - `docs/DISTILLED_LESSONS.md` (`Asymptote-Labs/agent-beacon` MIT pattern) cross-references `docs/evidence_ledger.json` via `[anchor: <id>]` tags checked by `stage0_prefilter.py` alongside `ONEBOX_TOOL_CAP = 3`.

## Wave 6 Additions (SAF Recovery Ceremony UI, Offline Voice Input, Loopback MCP & 1,000-Turn Soak)

21. **SAF Shamir Full-Stack Vault & `GRIMSYNC1` Delta Sync UI (`GrimActiveArchive.kt`, `OfflineGrimScreen.kt`)**
    - Adds `exportFullStackShamir`, `restoreFullStackShamir`, `exportSoulDeltaToDestination`, and `importSoulDeltaFromDestination` on `GrimUserArchive` and `GrimActiveStores`.
    - `OfflineGrimScreen.kt` adds `GrimRecoveryUiBridge`, `CreateDocument`/`OpenDocument` launchers (`UriGrimDestination`), a `Vault` toolbar action (`offline_grim_vault`), `grim_vault_dialog` for Shamir `k-of-n` archive export/restore and `GRIMSYNC1` delta export/import, and `grim_shamir_shares_dialog` to display printable share codes once after export.

22. **V2-08 Offline Voice Input & Deterministic Transcript Polisher (`GrimTranscriptPolisher.kt`, `OfflineGrimScreen.kt`)**
    - Clean-room `georgernstgraf/polished-recognition` (MIT) pattern: `GrimTranscriptPolisher` trims leading fillers, collapses adjacent duplicate stutters, and normalizes spoken karats (`14k`, `18k`, `.925`), decimals, percentages, and dollar figures with zero telemetry.
    - `AndroidOfflineVoiceDictationBridge` prefers on-device speech recognition (`EXTRA_PREFER_OFFLINE = true`) with a timeout watchdog and feeds polished text solely into the editable draft field (never auto-submitting or auto-writing memory).

23. **Capability-Authenticated Loopback MCP & `/comp seed` Fixture Server (`GrimLoopbackMcpServer.kt`, `GrimFieldSourcing.kt`, `GrimNetworkAudit.kt`)**
    - Defaults strictly `OFF` (zero threads, zero sockets). `/mcp on [port]` binds solely to `127.0.0.1` and generates a fresh 128-bit Bearer token checked via constant-time `MessageDigest.isEqual` on `POST /deal-check` and `POST /mcp` (JSON-RPC 2.0 `initialize`, `tools/list`, `tools/call` for `comp_search`, `deal_check`, `draft_list`, `soul_hybrid_search`).
    - Records `MCP_LOOPBACK_START`, `MCP_LOOPBACK_STOP`, `MCP_LOOPBACK_CALL`, and `MCP_AUTH_REJECT` under `GrimAuditScope.LOCAL_LAN`, keeping `0 WAN events`. `/comp seed` populates 6 idempotent reference comps for local deal checking.

24. **1,000-Turn Cross-Project Phone↔Watch Soak & Fault-Injection Harness (`test_cross_project_soak.c`, `CompanionEndToEndSoakTest.kt`)**
    - `firmware/watch-esp32s3/host_test/test_cross_project_soak.c` runs under ASan/UBSan in `run_host_tests.sh` across MTUs `{23, 64, 128, 185, 247}` with `0xC1`/`0xC2` fault injection, 10 SHA-256 `/comp export` syncs at `MTU = 23`, 5 epoch rotations, 6-digit pairing + 26-band RGB565-BE renders, wrist-raise wakes, 8 s sleep, and closed-loop `TAP -> Reply -> ACK`, plus `--replay-stream <path>` for live Kotlin↔C11 playback.
    - `CompanionEndToEndSoakTest.kt` drives a 250-turn bidirectional Kotlin↔C11 soak through the compiled C11 binary.
