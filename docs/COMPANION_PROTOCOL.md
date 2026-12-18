# Companion Protocol v1 — Phase 0

Status: Phase 0 (spec + pure-Kotlin event contract + receiver gate + unit tests).
Reference design: [Issue #30, P1-B](https://github.com/Daddymean/Alterego/issues/30#issuecomment-7817205906).
Code: `app/src/main/java/com/example/data/companion/`. Tests: `app/src/test/java/com/example/data/companion/`.

Target devices: Pixel 10 Pro (phone, the authority) and the Waveshare
ESP32-S3-Touch-AMOLED-2.06 watch (a thin terminal).

## 1. Overview and non-goals

The watch is a remote control with a small screen. It can ask the phone to do
something, interrupt something, and confirm it showed something. The phone
decides what happens and owns all state.

Phase 0 delivers only:

- this spec,
- the versioned event envelope and the closed action set, with structural validation,
- a deterministic, thread-safe phone-side receiver gate (`CompanionGate`),
- unit tests using synthetic data only.

Non-goals for Phase 0 (explicitly **not** included):

- no BLE, GATT, network, Wi-Fi, radio or other transport code,
- no Lua VM or scripting,
- no pairing, key exchange or cryptography,
- no wiring into Grim, the chat UI, memory stores or chat history,
- no new Android permissions, manifest changes or dependencies,
- no phone-to-watch messages yet (`state`, `reply`, `supersede` from the design are later phases).

## 2. Versioned event envelope

Logical form (compact JSON or CBOR on the wire in a later phase, at most 512 bytes):

| Field | Type | Meaning |
| --- | --- | --- |
| `schemaVersion` (`v`) | int | Must be `1`. Any other value is rejected. |
| `deviceId` (`dev`) | string | Pairing-scoped random id, 1–64 chars of `[A-Za-z0-9_-]`. |
| `epochId` (`ep`) | u32 | Incremented by the watch on pair or restart. Monotonic per device. |
| `seq` | u32 | Strictly increasing per (`deviceId`, `epochId`). Gaps are allowed. |
| `timestampMs` (`ts`) | int64 ≥ 0 | Sender wall-clock timestamp in epoch milliseconds. Used only for the future-skew guard; never used for TTL or receipt age. |
| `ttlMs` (`ttl_ms`) | u16, 1–65535 | How long the event stays valid after the phone receives it. |
| `action` (`type` + `body`) | enum | One of `TAP`, `CANCEL`, `ACK`. |

Structural validation rejects: unsupported `schemaVersion`; blank, oversized,
whitespace, control-character or non-ASCII `deviceId`; `epochId` or `seq`
outside 0..2^32−1; negative `timestampMs`; `ttlMs` outside 1..65535; invalid
action payloads (a TAP `target` that is empty, over 32 chars, or outside
`[A-Za-z0-9_.-]`; a CANCEL `turn` or ACK `ackedSeq` outside 0..2^32−1); and an
estimated encoded size over 512 bytes.

The Kotlin model is a closed type. It has no map of extra fields, so arbitrary
memory, history, audio, sensor, health, location or contact payloads cannot be
represented. A later wire decoder must likewise reject unknown fields and types.

## 3. Watch-to-phone actions (closed set)

| Action | Meaning |
| --- | --- |
| `TAP { target? }` | The user tapped the watch. `target` is an optional short opaque token. |
| `CANCEL { turn? }` | Barge-in: stop the in-flight turn. |
| `ACK { ackedSeq }` | The watch confirms it displayed the reply for a TAP. `ackedSeq` is the `seq` of that TAP (Phase 0 has no phone-to-watch sequence), so the phone can tell which TAP the ACK completes. |

**The watch never reads or writes memory or chat history.** It cannot invoke
`/remember`, `/forget`, `/correct`, `/review`, `/memory`, export or restore, and
no action or field can carry memory or history content. The companion module
has no reference to memory stores or history; it may only ever see text that
the phone has already published to the screen. The watch keeps nothing beyond
its current screen, and a reset clears it.

## 4. Receiver rules (phone-side gate)

Checks run in this order. The first failure decides the outcome, and a
rejected or dropped event never changes gate state.

1. **Structure.** Section 2 validation. Failure → `Rejected(reason)`.
2. **Device isolation.** No device bound → `NO_DEVICE_BOUND`. `deviceId` differs
   from the bound device → `DEVICE_MISMATCH`.
3. **Freshness.** Receipt age and TTL are measured on the phone's own monotonic
   clock (`receivedAtMs`, `nowMs`). The future-skew guard is the only check that
   uses wall-clock time: it compares the sender's epoch-ms `timestampMs` with a
   separate receiver wall-clock value (`nowWallMs`, epoch milliseconds), because
   monotonic time has an unrelated origin and would make real timestamps look
   far in the future.
   - `receivedAtMs < 0` or `nowMs < receivedAtMs` → `INVALID_RECEIPT_TIME`.
   - `timestampMs − nowWallMs > 2000 ms` (future-skew guard) → `FUTURE_TIMESTAMP`.
   - `nowMs − receivedAtMs > ttlMs` → `EXPIRED_TTL`. Age equal to `ttlMs` is still valid.
4. **Epoch and sequence ordering.**
   - `epochId < currentEpochId` → `OLD_EPOCH` (out of order / superseded).
   - Same epoch and `seq == lastAcceptedSeq` → `DUPLICATE`.
   - Same epoch and `seq < lastAcceptedSeq` → `OUT_OF_ORDER`.
   - Same epoch that was cancelled, and the action is not `CANCEL` → `EPOCH_CANCELLED`.
   - Dropped events do not advance the sequence watermark.
5. **ACK applicability.** An `ACK` is accepted only when a TAP is active in the
   same epoch for the bound device. Otherwise → `ACK_WITHOUT_ACTIVE_TAP`. An ACK
   never starts or supersedes an epoch, so a stray ACK cannot cancel work.
   - An `ACK` whose `ackedSeq` differs from the `seq` of the active TAP →
     `ACK_MISMATCH`. This covers a late ACK for a TAP that a newer TAP replaced
     in the same epoch: the newer TAP stays active. A mismatched ACK changes no
     state and does not advance the sequence watermark.
6. **Apply.** Accept and update state.

### Epoch supersession

An event with `epochId > currentEpochId` (the first epoch after binding counts
as new) starts a new epoch when it is a `TAP` or `CANCEL`. It resets the
sequence watermark for the new epoch, clears any active TAP from the prior
epoch (the prior in-flight action is superseded), and reports the superseded
epoch in `Accepted.supersededEpochId`. A new epoch also clears a prior
cancellation, because cancellation is scoped to one epoch.

### Barge-in (`CANCEL`)

An accepted `CANCEL` moves the current epoch to `CANCELLED` and clears the
active TAP. Later `TAP` or `ACK` events for that cancelled epoch are dropped as
`EPOCH_CANCELLED`, even if they carry a higher `seq`. A further `CANCEL` in the
same epoch with a higher `seq` is accepted (idempotent barge-in). Only a newer
epoch lifts the cancellation.

### ACK

An accepted `ACK` completes the active TAP and returns the epoch to `IDLE`.
A second `ACK`, or an `ACK` with no active TAP, is dropped as
`ACK_WITHOUT_ACTIVE_TAP`.

### Phases

`UNBOUND` → (bind) → `IDLE` → (`TAP`) → `ACTIVE` → (`ACK`) → `IDLE`;
`ACTIVE` or `IDLE` → (`CANCEL`) → `CANCELLED`; `CANCELLED` → (newer epoch) →
`ACTIVE`/`CANCELLED`; any phase → (unbind) → `UNBOUND`.

## 5. Device isolation

- At most one companion device is bound at a time. Binding validates the id.
- Every event from an unbound state or a different `deviceId` is dropped
  without touching epoch, sequence or cancellation state.
- Binding or rebinding (same or different device) and unbinding reset all
  epoch, sequence and active-TAP state, so no epoch or sequence state carries
  across pairings or devices.
- The gate keeps state only for the bound device, so there is no cross-device
  epoch/seq contamination.

## 6. Concurrency

Every public gate member is `@Synchronized`. Concurrent callers see one serial
order: for identical events, exactly one is accepted and the rest are dropped
as duplicates. Each call returns an immutable `Decision` with the resulting
`Snapshot`.

## 7. Permission and security boundary

- **Phase 0 adds zero Android permissions.** `AndroidManifest.xml` is unchanged,
  and no BLE, network or radio dependency is added.
- A later phase that adds a real BLE GATT transport will need Android Bluetooth
  permissions (`BLUETOOTH_SCAN`, `BLUETOOTH_CONNECT`, and on older Android
  versions location-related Bluetooth permissions). That is a **new permission**
  and requires **Keith's explicit security sign-off**, two reviewers, and a
  draft PR titled "HOLD for Keith". It is out of scope here.
- Pairing in a later phase should use a per-device key (BLE LE Secure
  Connections). Unknown `deviceId` values are dropped.
- The phone side should rate-limit companion events (design target ≤ 10 events/s)
  when a real transport exists. Phase 0 has no transport, so no rate limiter yet.
- No new data collection: the gate stores only the bound id, epoch, sequence and
  phase in memory, and nothing is persisted or transmitted.

## 8. Acceptance coverage

| Rule | Test |
| --- | --- |
| Envelope validation | `CompanionEnvelopeValidatorTest` |
| TAP / CANCEL / ACK | `CompanionGateTest` action tests |
| TTL expiry and future skew, boundaries | `ttl*` and `futureSkew*` tests |
| Realistic epoch-ms timestamps vs monotonic clock; skew on wall clock | `realisticEpochMs*`, `futureSkewIsJudgedOnWallClockOnly`, `ttlStillUsesMonotonic*`, `injectedWallClock*` |
| Late ACK for a superseded TAP | `lateAckForSupersededTap*`, `ackNamingUnknownTapSeq*` |
| Duplicate and out-of-order `(epochId, seq)` | `duplicate*`, `outOfOrder*`, `oldEpoch*` |
| Epoch supersession | `higherEpoch*` tests |
| Barge-in and late events for a cancelled epoch | `cancel*` tests |
| Device isolation | `unbound*`, `wrongDevice*`, `rebind*`, `unbind*` |
| Unsupported schema version | validator and `unsupportedSchema*` tests |
| Concurrency | `concurrent*` tests |
