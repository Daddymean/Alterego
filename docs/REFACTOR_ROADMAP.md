# Alterego stabilization roadmap

Baseline: cef2b52023f2c7a0111400cdd1f674f1b9a05fe4

## Phase 1 (candidate)
- Disable destructive Room migration fallback; retain schema v7 and export schemas for future migrations.
- Missing migration paths must fail without deleting the database. Historical schemas/migrations are not reconstructed; test installed versions before release.
- Voice journal capture must not auto-upload merely because a user is authenticated. Explicit cloud backup is still available. Cloud AI processing is separate and still present.
- Fetch only prior conversation turns before inserting current input. Cross-session concurrency still needs a shared coordinator.
- Disable Android automatic backup and device transfer for app-private data; validate OEM behavior.
- Use default debug signing for clean checkouts. Existing debug APKs signed with another key may not support in-place upgrades.

## Phase 2: CI
Build, unit tests, lint and debug APK artifacts. Record exact commit and artifact SHA-256. No production keys in CI.

## Phase 3: domain boundaries
Extract conversation, journal, memory and persona use cases using constructor injection. Serialize conversation turns, make local writes atomic, preserve cancellation. Audit shared local DB across authenticated accounts and isolate data before multi-user releases.

## Phase 4: AI gateway
Typed errors, one cancellable transport, provider abstraction, context budgeting, streaming and explicit cloud-processing consent. Keep privileged credentials out of distributed APKs.

## Phase 5: memory and sync
Stable UUIDs, conflict resolution, tombstones, durable outbox, account isolation, provenance, migration fixtures and encryption. Existing explicit backup is not collision-safe and has limits; do not advertise it as comprehensive backup.

## Phase 6: overlay and evolution
Voice state machine, permission lifecycle, boot/timezone scheduling recovery, evidence-linked persona snapshots and contradiction detection.

## Release gates
CI passes for exact head, schema baseline committed and migration fixtures verified, no sensitive data leakage, local journal save survives no network, duplicate input regression test, Pixel physical overlay/audio tests and upgrade test without uninstalling. Do not claim release readiness based on a source review.
