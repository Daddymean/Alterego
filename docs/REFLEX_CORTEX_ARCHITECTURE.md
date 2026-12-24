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
