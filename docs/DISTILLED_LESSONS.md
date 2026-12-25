# Distilled Cross-Harness Engineering Lessons (`agent-beacon` Pattern)

Actionable invariants distilled from Waves 1–6 across Android (`AlterEgo / Grim`), ESP32-S3 C11 firmware, and host verification harnesses. Every rule links to a live symbol hash in `docs/evidence_ledger.json` and is checked by `tools/stage0-review/stage0_prefilter.py`.

1. **Domain-Separate Every Encrypted Store** [anchor: crypto-domain-seal]
   - Never share an AAD across `GRIMACT1`, `GRIMAUD1`, `GRIMCAT1`, `GRIMSOUL`, or `GRIMSYNC1` files so a ciphertext swap between stores always fails GCM authentication.
2. **Sanitize Endpoints Before Persistence** [anchor: network-audit-sanitize]
   - Always strip query strings, fragments, and userinfo from URLs and redact BLE MACs (`bt:..:EE:FF`) before writing to audit logs or chat replies.
3. **Preserve Multi-Turn User Facts & Two-Call Cap on `/review`** [anchor: review-checkpoint-gate]
   - Never treat an assistant answer as evidence; checkpoint `CRITIQUE` keyed by SHA-256 of `(userTurns, answerUnderReview, memory)` and route final writes through the single-claim delivery gate [anchor: reply-delivery-gate].
4. **Track Sliding-Window Anchors on Bounded Hash Chains** [anchor: sovereign-soul-chain]
   - When trimming old records past `MAX_SOUL_RECORDS`, advance `anchorPrevSha256` to the evicted record's `entrySha256` and validate delta continuity before mutating state [anchor: soul-delta-import].
5. **Validate Threshold & CRC32 Before Recovery** [anchor: shamir-combine]
   - Wipe `CharArray`/`ByteArray` passphrases in `finally`, refuse non-empty restore targets, and pre-verify Sovereign Soul chains before swapping any store.
6. **Guard Unsynced Watch RTCs & Single-Owner Bonds** [anchor: c11-downlink-hud] [anchor: c11-bond-policy]
   - Skip future-skew timestamp rejection only when the watch RTC is unsynced (`now_wall_ms <= 0`) and never evict an existing phone bond; enforce the same monotonic ordering on the phone gate [anchor: companion-gate] and strict closed downlink schemas [anchor: companion-downlink-codec].
7. **Keep Watch Caches Constant-Time & Zero-Heap** [anchor: c11-comp-cache-sha256] [anchor: c11-watch-runtime-downlink] [anchor: c11-somatic-band-rgb565]
   - Verify `0xC2` `/comp export` payloads with constant-time FIPS 180-4 SHA-256 before committing, and share the single 20-row RGB565-BE band renderer between CO5300 DMA and the host simulator.
8. **Block DNS Rebinding & HTTP Redirects on LAN Mesh** [anchor: lan-mesh-cidr-guard]
   - Accept strictly numeric loopback/RFC1918/Tailscale (`100.64.0.0/10`)/private IPv6 literals, never resolve hostnames, and set `instanceFollowRedirects = false`.
9. **Keep Derived Indexes Purely In-Memory** [anchor: cortex-feature-hash]
   - Never persist plaintext FTS4 tables, 128-D feature-hash vectors, or ontology edges to disk; rebuild deterministically from the encrypted `GRIMSOUL` verbatim archive.
10. **Enforce Anti-Bloat Tool Caps** [anchor: onebox-three-tool-cap]
    - Cap cherry-picked OneBox utilities at `ONEBOX_TOOL_CAP = 3` (`/margin`, `/timer`, `/manifest`) instead of bundling redundant utility suites or background daemons.
11. **Gate Local MCP Endpoints With Loopback-Only Capability Tokens** [anchor: loopback-mcp-auth]
    - Default local MCP servers strictly `OFF`, bind only to `127.0.0.1`, require a fresh 128-bit Bearer token verified with constant-time equality on non-health routes, and emit `LOCAL_LAN` audit events for starts, stops, calls, and rejected tokens.
12. **Keep Offline Voice Dictation Strictly HITL** [anchor: transcript-polisher]
    - Prefer on-device recognition (`EXTRA_PREFER_OFFLINE = true`) with a timeout watchdog, apply deterministic filler/unit polishing, and land text only in the editable draft field — never auto-submit or auto-write memory.
