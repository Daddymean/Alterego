# Companion Protocol v1 — Phase 0 & Phase 1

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

---

# Phase 1 — BLE Watch Transport

Status: Phase 1 (draft HOLD for Keith — adds Bluetooth permissions; requires two-reviewer sign-off and Keith's merge).
Code: `app/src/main/java/com/example/data/companion/ble/`.
Tests: `app/src/test/java/com/example/data/companion/ble/`.

## 9. BLE GATT Profile

The Waveshare ESP32-S3 watch acts as the GATT peripheral; the Pixel 10 Pro acts as the GATT central/client.

| Role | UUID | Properties / Notes |
| --- | --- | --- |
| Companion Service | `7b6a0001-4f2d-4c8a-9e31-8b2d5a4c1001` | Dedicated 128-bit service UUID advertised by the watch |
| Watch → Phone Event Characteristic | `7b6a0002-4f2d-4c8a-9e31-8b2d5a4c1001` | `NOTIFY` (watch pushes framed v1 envelopes) |
| CCCD | `00002902-0000-1000-8000-00805f9b34fb` | Standard Bluetooth SIG Client Characteristic Configuration Descriptor |
| Phone → Watch Characteristic (reserved) | `7b6a0003-4f2d-4c8a-9e31-8b2d5a4c1001` | Reserved for Phase 2 (`state`, `reply`, `supersede`); unused in Phase 1 |

## 10. Framing, MTU and Wire JSON Format

### Chunked Frame Header (4 bytes)

BLE ATT MTU defaults to 23 bytes (20-byte notification payload) and Phase 1 requests MTU `247` (clamped to `23..517`). To support envelopes up to `512` bytes even if MTU negotiation stays at 23, every notification carries a 4-byte binary header:

| Offset | Field | Bounds |
| --- | --- | --- |
| 0 | `magic` | Must be `0xC1` (Companion v1 frame) |
| 1 | `frameId` | `0..255` (identifies the message being reassembled) |
| 2 | `chunkIndex` | `0..totalChunks - 1` |
| 3 | `totalChunks` | `1..32` (at 20-byte ATT payload, 32 × 16 = 512 bytes) |
| 4..N | `data` | 1..512 bytes of UTF-8 JSON slice |

`CompanionFrameAssembler` buffers at most one in-flight frame (`<= 512` bytes). Single-chunk frames (`totalChunks == 1`) bypass buffering. Out-of-order chunks, mismatched `frameId`/`totalChunks`, oversized payloads, or stalled partial frames exceeding `2,000 ms` monotonic timeout are discarded immediately and clear the buffer.

### Strict Wire JSON Schema

Compact UTF-8 JSON (`<= 512` bytes):

```json
{"v":1,"dev":"watch-01","ep":1,"seq":1,"ts":1766000000000,"ttl_ms":5000,"type":"tap","body":{"target":"reply"}}
```

- `type` must be one of `"tap"`, `"cancel"`, `"ack"`.
- `body` is optional for `tap` (`{"target":"..."}`) and `cancel` (`{"turn":u32}`), and required for `ack` (`{"acked_seq":u32}`).
- `CompanionWireCodec` rejects invalid UTF-8, unknown keys (top-level or in `body`), duplicate keys, missing required keys, floats/strings where integers are expected, arrays, nesting depth > 2, and trailing garbage before running `CompanionEnvelopeValidator.validate`.

## 11. Security, Device Filtering, Rate Limiting and Lifecycle

- **Allowlist + OS Bonding (`CompanionDeviceAllowlist`):** the phone never connects to arbitrary BLE devices. A candidate is eligible only if its normalized MAC address is in the explicit allowlist **and** Android reports `BluetoothDevice.BOND_BONDED` (BLE LE Secure Connections). An empty allowlist fails closed.
- **Rate Limiting (`CompanionRateLimiter`):** sliding 1,000 ms monotonic window capped at `10` events/s before `CompanionGate`. Rate-limited packets never advance gate state.
- **Two Clock Domains:** `AndroidCompanionBleTransport` supplies `SystemClock.elapsedRealtime()` for receipt age, TTL, frame timeout, rate limiting, and reconnect backoff, and `System.currentTimeMillis()` exclusively for `CompanionGate`'s 2,000 ms future-skew check.
- **Bounded Reconnect & Clean Teardown:** disconnects/errors reset the frame buffer and rate limiter, call `BluetoothGatt.disconnect()` and `BluetoothGatt.close()` (preventing Android GATT client handle leaks), and retry with exponential backoff (`1s -> 2s -> 4s -> ... -> 30s` cap). `stop()` cancels scans/jobs, unregisters the `ACTION_STATE_CHANGED` receiver, closes GATT, and halts retries.
- **Zero Payload Logging & Isolation:** the BLE layer logs no packet bytes, device IDs, or payloads, and holds zero references to Grim, memory stores, or chat history.

## 12. Android Permission Matrix (Phase 1)

| Permission | Manifest Scope | API 31+ (e.g. Pixel 10 Pro) | API 24–30 | Purpose |
| --- | --- | --- | --- | --- |
| `android.permission.BLUETOOTH_SCAN` | `usesPermissionFlags="neverForLocation"` (`targetApi="s"`) | Runtime prompt | Not used | Filtered BLE scan by `COMPANION_SERVICE_UUID` when watch is not immediately reachable via bonded list; `neverForLocation` prevents location derivation |
| `android.permission.BLUETOOTH_CONNECT` | Always declared | Runtime prompt | Not used | Query `bondedDevices`, `connectGatt`, MTU/service discovery, CCCD subscribe |
| `android.permission.BLUETOOTH` | `maxSdkVersion="30"` | Ignored by OS | Install-time | Direct `connectGatt` to already-bonded watch |
| `android.permission.BLUETOOTH_ADMIN` | `maxSdkVersion="30"` | Ignored by OS | Install-time | Legacy Bluetooth management on API 24–30 |
| `ACCESS_FINE_LOCATION` / `ACCESS_COARSE_LOCATION` | **Not declared** | Never requested | Never requested | Not needed: API 31+ uses `neverForLocation`; API 24–30 disables BLE scanning and connects directly to bonded devices |

`<uses-feature android:name="android.hardware.bluetooth_le" android:required="false" />` keeps installation open on non-BLE hardware/emulators; the transport fails closed with `Unavailable(BLE_UNSUPPORTED)`.

## 13. On-Device Verification Checklist (Pixel 10 Pro + Waveshare Watch)

The JVM and Robolectric unit tests verify framing, wire decoding, allowlist/bonding policy, rate limiting, two-clock gate integration, backoff, and fail-closed permission states. Real BLE radio behavior requires on-device testing with the Pixel 10 Pro and Waveshare ESP32-S3-Touch-AMOLED-2.06:

1. **Permission grant/deny:** deny `BLUETOOTH_CONNECT` / `BLUETOOTH_SCAN` → verify transport stays `Unavailable(PERMISSION_DENIED)` without crashing; grant both → verify no location permission is requested.
2. **Bonding & allowlist:** pair the Waveshare watch via Android Bluetooth settings (LE Secure Connections), add its MAC to `CompanionDeviceAllowlist`, verify an unbonded/unknown BLE peripheral advertising `7b6a0001-...` is ignored.
3. **MTU & chunked delivery:** verify MTU negotiation (`247`) and both single-chunk and 20-byte multi-chunk `tap` / `ack` / `cancel` notifications reach `CompanionGate` as `Accepted`.
4. **Adapter & lifecycle resilience:** toggle Bluetooth OFF → verify `Unavailable(ADAPTER_OFF)` and clean GATT `close()`; toggle ON → verify automatic reconnect; move watch out of range and back → verify bounded exponential backoff reconnect without leaking GATT clients; call `stop()` → verify immediate disconnect and zero background retries.

---

# Phase 2 — Watch Firmware Scaffold

Status: scaffold only; not flashed or paired on hardware yet. Because the ESP-Skainet
license needs Keith's decision (below), the PR is a draft.
Code: [`firmware/watch-esp32s3/`](../firmware/watch-esp32s3/) (see its README).
Host tests: `firmware/watch-esp32s3/host_test/run_host_tests.sh`.

## 14. Watch side (Waveshare ESP32-S3-Touch-AMOLED-2.06)

- **Roles (section 9 unchanged):** the watch is the GATT **peripheral**. It advertises
  service `7b6a0001-4f2d-4c8a-9e31-8b2d5a4c1001`. The phone is the central/client.
- **Characteristics:** `7b6a0002-...` NOTIFY, and its CCCD write requires an encrypted link.
  `7b6a0003-...` (phone → watch) is present as an encrypted WRITE and reserved; writes are
  discarded until the `state` / `reply` / `supersede` schema is specified.
- **Security:** NimBLE with LE Secure Connections bonding, legacy pairing disabled, one bond
  persisted in NVS. Pairing is Just Works for now because the watch UI is not wired yet.
  Events are notified only on an encrypted, bonded and subscribed link.
- **Wire format:** the portable C core (`components/companion_protocol`) emits the same
  4-byte frame header and the same compact v1 JSON, byte for byte, as
  `CompanionFrameCodec` and `CompanionWireCodec`. Host tests check this against the Kotlin
  sources, and the C frames reassemble through `CompanionFrameAssembler`.
- **Epoch / seq:** the epoch is stored in NVS and incremented on every boot. `seq` starts at 1
  in each epoch. Neither one wraps; both fail closed when exhausted.
- **Wake word:** there is a backend interface with a default `null` backend. The ESP-Skainet
  WakeNet backend is compiled out and is not a dependency.
- **Scope cuts:** no Lua VM on the watch, no copyleft dependencies, no cloud endpoints.
- **Bond protection:** the watch keeps one bond and never evicts it. While a bond is stored,
  new pairing from any other peer is refused (store FULL/OVERFLOW for bond keys fails), and
  repeat pairing from the bonded peer is ignored, so the stored bond is never deleted by a
  remote peer, even one presenting the bonded address. The bond is removed only by an
  explicit action on the watch: hold BOOT (GPIO0) for 5 s. Links that are not bonded and
  encrypted within 15 s are dropped. A new bond, or an explicit bond clear, starts a new
  epoch and rotates the pairing-scoped device id (section 2). Not yet verified on hardware.

### License findings (checked 2026-12-19)

| Component | License |
| --- | --- |
| ESP-IDF v5.5.2 | Apache-2.0 |
| NimBLE (bundled in ESP-IDF) | Apache-2.0 |
| ESP-Skainet | "ESPRESSIF MIT License" |
| esp-sr (WakeNet / MultiNet; the component registry lists it as "Custom") | "ESPRESSIF MIT License" |
| esp-dl, dl_fft, cjson (esp-sr dependencies) | MIT |

The ESPRESSIF MIT License grants permission "for use on all ESPRESSIF SYSTEMS products".
That field-of-use limit means it is not plain MIT. esp-sr also ships WakeNet/MultiNet as
prebuilt static libraries and binary model weights. Nothing from ESP-Skainet or esp-sr is
vendored or declared in this scaffold. **Keith decides** whether that license is acceptable.

---

# Phase 3 — Phone-to-Watch Downlink, Somatic HUD & Tier-0 Reflex Grammar

Status: Implemented on branch `antigravity/reflex-cortex-fusion` (Android Kotlin + portable C11 watch core + host ASan/UBSan tests).
Code:
- Android: `app/src/main/java/com/example/data/companion/ble/CompanionDownlink.kt`, `app/src/main/java/com/example/data/companion/CompanionReflexRouter.kt`
- Watch C11: `firmware/watch-esp32s3/components/companion_protocol/include/companion_downlink.h`, `firmware/watch-esp32s3/components/companion_protocol/companion_downlink.c`

## 15. Phone-to-Watch Downlink (`7b6a0003-...`)

Writes on `7b6a0003-4f2d-4c8a-9e31-8b2d5a4c1001` require an encrypted, bonded link (`BLE_GATT_CHR_F_WRITE | BLE_GATT_CHR_F_WRITE_ENC`), reuse the 4-byte `0xC1` chunk header (max 512-byte UTF-8 JSON envelope), and reject unknown fields, duplicate keys, invalid UTF-8, floats, future skew `> 2,000 ms`, expired monotonic TTL, wrong `device_id`, and stale/duplicate `(ep, seq)`.

Closed message set:

| `type` | `body` | Watch Behavior |
| --- | --- | --- |
| `"state"` | `{"state":"idle"\|"listening"\|"thinking"\|"ready"}` | Updates screen state indicator |
| `"reply"` | `{"turn":u32,"text":"<=280 code points","final":bool}` | Shows compact reply; `final:true` triggers 1 haptic pulse & `ready` state |
| `"supersede"` | `{"turn":u32}` | Immediately clears matching displayed reply/somatic cue and ignores late frames for that turn |
| `"somatic"` | `{"turn":u32,"cue":"buy"\|"negotiate"\|"pass"\|"caution","haptic":1..3,"edge":"#RRGGBB","label":"1..48 chars"}` | Sub-linguistic AMOLED edge wash + haptic pulse (`buy`=2 `#43A96E`, `negotiate`=1 `#D6A11E`, `pass`=3 `#D64545`, `caution`=1 `#4299DC`) |

Sequential write pacing (`CompanionOutboundQueue`): only one GATT chunk is in flight at a time, advancing on `onCharacteristicWrite`. Enqueueing `supersede(turn)` drops any unsent chunks belonging to that stale turn. Disconnect, pairing change, or explicit bond clear resets both phone and watch downlink state.

### Tier-0 Watch Offline Reflex Classifier (`cp_reflex_classify`)

- **Local-only (`CP_REFLEX_LOCAL_ONLY`, zero radio):** `status`, `battery`, `timer.<seconds>` (e.g., `timer.60`, `timer.300`) execute locally on the watch without waking BLE.
- **BLE Tap (`CP_REFLEX_BLE_TAP`):** `bid.current`, `lot.confirm`, `lot.pass`, `wake` emit a v1 `TAP` envelope with target to the phone (`CompanionReflexRouter`), handled deterministically with **0 LLM calls**.
- **BLE Cancel (`CP_REFLEX_BLE_CANCEL`):** `barge_in`, `stop`, `cancel` emit a v1 `CANCEL` envelope triggering immediate phone-side barge-in.

### Security & Bond Hardening

- `ble_gatt_server.c`: `stored_bond_count()` inspects both `BLE_STORE_OBJ_TYPE_PEER_SEC` and `BLE_STORE_OBJ_TYPE_OUR_SEC` (failing closed on unreadable store).
- `main.c`: `companion_watch_send()` releases `s_send_lock` via `goto out` on `cp_chunker_init()` failure.

---

# Phase 4 — Waveshare ESP32-S3 Hardware Integration & `0xC2` Offline Comp Sync

Status: Implemented and host-verified on branch `antigravity/reflex-cortex-fusion` (ASan/UBSan C11 runtime + 205K-check RGB565-BE band parity + GCC compile gate across all 4 `main/*.c` files + JUnit Kotlin↔C11 cross-check). Not yet flashed on physical hardware.

## 16. `0xC2` Offline `/comp export` Sync (`7b6a0003-...`)

Writes starting with `0xC2` on the encrypted, bonded `7b6a0003-...` characteristic carry bounded `<= 4096 B` `/comp export` JSON snapshots:

| Offset | Field | Bounds |
| --- | --- | --- |
| 0 | `magic` | `0xC2` |
| 1 | `snapshot_id` | `0..255` |
| 2 | `flags` | Bitmask: `0x01` = START, `0x02` = END (`0x03` for single-chunk) |
| 3 | `seq` | Strictly increasing `0..255` (`256 × 16 = 4096 B` even at `MTU = 23`) |
| 4..N | `data` | UTF-8 JSON slice |

The watch validates strict UTF-8, `schema == 1`, `count <= 24`, constant-time FIPS 180-4 SHA-256 over the exact `"items":[...]` slice, and exact integer cent parsing before atomically committing to RAM and NVS (`comps` key). Unsynced watch RTC (`now_wall_ms == 0`) skips the `2,000 ms` future-skew comparison on `0xC1` downlink frames (while retaining strict monotonic TTL, security, device ID, and `(ep, seq)` guards) and syncs the watch/PCF85063 clock on the first valid phone frame.

### Pairing, Sleep & Hardware Controls

- **6-digit BLE LE SC Numeric Comparison** (`CONFIG_COMPANION_BLE_NUMERIC_COMPARISON=y` default): displays the 6-digit code on the AMOLED screen with touch `OK`/`NO` or `BOOT` short-press confirm. Holding `BOOT` (GPIO0) `>= 5 s` remains the sole path to delete the owner's bond.
- **Zero-radio Tier-0 `comp.next` reflex:** cycles cached offline comps on the wrist without waking BLE.
- **AMOLED Sleep & Sensors:** CO5300 QSPI 20-row RGB565-BE band flusher (22-column offset, even alignment, internal DMA SRAM), FT3168/CST820B touch hit-testing, AXP2101 battery/`PWR` short-press (barge-in `CANCEL` or sleep toggle), QMI8658C wrist-raise wake, PCF85063 UTC RTC, and GPIO18/optional DRV2605L non-blocking haptic pulse scheduler (`65 ms` ON / `55 ms` OFF).
