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
