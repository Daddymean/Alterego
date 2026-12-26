# Companion Protocol Phase 2 — Waveshare ESP32-S3 watch firmware scaffold

Target board: **Waveshare ESP32-S3-Touch-AMOLED-2.06** (ESP32-S3R8, 8 MB octal PSRAM, 32 MB flash).
Phone: Pixel 10 Pro running Alterego (Companion Protocol Phase 1, PR #35).
Protocol: [`docs/COMPANION_PROTOCOL.md`](../../docs/COMPANION_PROTOCOL.md).

Status: **scaffold**. It builds for ESP32-S3 and its protocol core is host-tested and
cross-checked against the phone's Kotlin codec. It has **not** been flashed or tested on a
real watch or paired with a Pixel yet.

## Scope cuts

- **No Lua VM on the watch.**
- **No copyleft (GPL/AGPL/FUTO) code or dependencies.** Only Apache-2.0 / MIT components
  are linked (ESP-IDF and its bundled NimBLE, both Apache-2.0).
- **No ESP-Skainet / esp-sr code, libraries or model weights are vendored or declared as a
  dependency**, because of the license finding below.
- No Wi-Fi, no cloud endpoints, no secrets. Audio never leaves the watch.

## Layout

| Path | Purpose |
| --- | --- |
| `CMakeLists.txt`, `sdkconfig.defaults` | ESP-IDF v5.x project; BLE-only NimBLE peripheral, LE Secure Connections, legacy pairing off, bonds in NVS, preferred MTU 247 |
| `main/idf_component.yml` | Managed-component manifest (IDF only; esp-sr intentionally absent) |
| `main/main.c` | Boot, NVS-backed epoch/device id, input queue, event send path |
| `main/ble_gatt_server.c` | NimBLE GATT **peripheral**: advertises the companion service, LE SC bonding, encrypted notify |
| `main/wake_word_engine.c` | Wake-word interface: `null` backend (default) or optional esp-sr backend (off, license hold) |
| `components/companion_protocol/` | Portable C11 core: v1 JSON encoder, 4-byte frame chunking, epoch/seq/frame-id state, UUID constants |
| `host_test/` | Host unit tests and byte-for-byte cross-check against the Kotlin Phase 1 code |

## BLE roles

`docs/COMPANION_PROTOCOL.md` section 9 says: *"The Waveshare ESP32-S3 watch acts as the GATT
peripheral; the Pixel 10 Pro acts as the GATT central/client."* So the watch **advertises**
`7b6a0001-4f2d-4c8a-9e31-8b2d5a4c1001` and the phone connects, negotiates MTU and subscribes.
The "BLE GATT client" wording in the task refers to the phone side of the link.

| Characteristic | UUID | Watch behaviour |
| --- | --- | --- |
| Watch → Phone event | `7b6a0002-4f2d-4c8a-9e31-8b2d5a4c1001` | `NOTIFY`; CCCD writes require encryption (`NOTIFY_INDICATE_ENC`) |
| Phone → Watch | `7b6a0003-4f2d-4c8a-9e31-8b2d5a4c1001` | `WRITE`, encrypted only; framed `state` / `reply` / `supersede` messages (docs/COMPANION_PROTOCOL.md section 15) |

Security: LE Secure Connections bonding (`sm_sc=1`, legacy pairing disabled), Just Works
(`sm_mitm=0`) because no display/keypad UI is wired yet. Notifications are sent only while
the link is encrypted **and** bonded and the phone is subscribed. Numeric comparison or
passkey pairing is a follow-up once the watch UI exists.

### Bond protection (review fixes on PR #36)

- **One bond, never evicted.** The watch keeps at most one bond (the owner's phone). The
  default NimBLE callback `ble_store_util_status_rr` lets a full store proceed and, on
  overflow, unpairs the oldest peer, so a nearby stranger could pair with Just Works and
  replace the owner's bond. It is replaced by `store_status()`, which refuses
  `BLE_STORE_EVENT_FULL` / `BLE_STORE_EVENT_OVERFLOW` for bond key records whenever a bond is
  stored. The new pairing fails and the stored bond is untouched. Non-bond records (CCCD)
  are simply not persisted on overflow; no bond is deleted for them.
- **Repeat pairing is ignored.** `BLE_GAP_EVENT_REPEAT_PAIRING` returns
  `BLE_GAP_REPEAT_PAIRING_IGNORE`. The stored bond is never deleted there, so a peer that
  presents the bonded address (possibly spoofed) cannot wipe the owner's bond.
- **No pairing invitation while bonded.** On connect the watch asks for security only while
  no bond is stored. While bonded it waits for the bonded phone to restore encryption.
- **Explicit clear only.** Holding the BOOT button (GPIO0) for 5 seconds calls
  `companion_watch_clear_bond()`, which disconnects, clears the bond store, starts a new
  epoch and rotates the device id. After that a new pairing is allowed. This is the only
  path that deletes the bond.
- **Connection-slot timeout.** A link that is not bonded and encrypted within 15 seconds is
  dropped, so a central cannot hold the single connection slot.
- **Epoch on pair.** When a new bond is stored (detected on the encryption change after
  NimBLE persists the keys), the watch starts a new epoch and rotates the pairing-scoped
  device id, matching section 2 ("incremented by the watch on pair or restart").
- Just Works still has no MITM protection, and the first pairing is open to whoever pairs
  first. That remains a follow-up.
- The policy decisions live in the portable core (`cp_bond_*`) and are covered by host tests.
  The NimBLE integration has not been tested on hardware yet; confirm it during the section 13
  checks on the watch and Pixel.

## Wire format

Matches sections 2, 3 and 10 exactly:

- 4-byte header `[0xC1, frameId, chunkIndex, totalChunks]`, 1..512 byte payload, at most 32 chunks.
- Chunk data = `min(MTU, 517) - 3 - 4`: 16 bytes at MTU 23, 240 bytes at MTU 247.
- Compact JSON, same key order as `CompanionWireCodec.encode`:
  `{"v":1,"dev":"watch-01","ep":1,"seq":1,"ts":1766000000000,"ttl_ms":5000,"type":"tap","body":{"target":"reply"}}`
- Epoch: stored in NVS and incremented on every boot (section 2: "incremented by the watch on
  pair or restart"). `seq` starts at 1 in each epoch and never wraps (fails closed).
- `ts` is the watch wall clock in epoch ms, or `0` until time is set. The phone only rejects
  timestamps more than 2 s in the future, so `0` is accepted.

## Board pinout (from Waveshare documentation)

| Function | Pins |
| --- | --- |
| Shared I2C (touch FT3168/FT5x06, AXP2101, QMI8658C, PCF85063, ES8311, ES7210) | SDA GPIO15, SCL GPIO14 |
| I2S MCLK (ES8311 + ES7210) | GPIO16 |
| I2S BCLK / LRCK | GPIO41 / GPIO45 |
| I2S playback data → ES8311 | GPIO40 |
| I2S mic data ← ES7210 (dual mic ADC) | GPIO42 |
| Speaker amp enable (NS4150B) | GPIO46 |
| AMOLED CO5300 QSPI | SCK GPIO11, D0–D3 GPIO4–7, CS GPIO12, RESET GPIO8 |
| Touch interrupt | GPIO38 |
| Buttons | BOOT GPIO0, PWR GPIO10 |

The ES7210 microphone capture path is **not** wired in this scaffold.

## Build and flash

Requires ESP-IDF v5.3–v5.5 (built and verified with **v5.5.2**).

```bash
cd firmware/watch-esp32s3
. $IDF_PATH/export.sh
idf.py set-target esp32s3
idf.py build
# Physical flash is a separate, explicitly approved bench step.
# Do not flash a merged/factory image or erase the existing watch.
```

A boot NVS initialization/open/read/write/commit failure now stops the companion
before BLE starts; it never erases the shared NVS partition or replaces an unreadable
stored identity. A valid existing device identity is retained. This is a boot-only
guard, not proof of safe partition replacement, pairing-time persistence, or live
hardware migration. Check the exact flash map and preserve the existing board data
before any hardware test.

### Pairing scope storage hold

Scope rotation now holds inbound and outbound message processing while the
watch commits a pending marker, the next epoch, and the rotated identity.
Only after the completion marker is committed is normal traffic enabled.
If a write fails, no retry or automatic erase can reopen the current scope.
An existing nonzero or unreadable marker stops boot before BLE; a verified
backup and explicit recovery plan are required. A failed explicit bond clear
also leaves the scope held, rather than reporting successful rotation.

This is a limited storage-failure guard, not a complete pairing transaction:
the new-bond callback runs after NimBLE has stored keys, so interruption before
the marker becomes durable remains an open gate. The fault tests model
read/write/commit failures and do not establish physical NVS power-loss
atomicity or authenticated pairing. Do not flash this HOLD candidate.

## Host tests

```bash
firmware/watch-esp32s3/host_test/run_host_tests.sh
```

Compiles the portable core with `gcc -std=c11 -Wall -Wextra -Werror -fsanitize=address,undefined`
and runs unit tests (JSON encoding for tap/cancel/ack, validation rejects, chunking at MTU 23,
24, 26, 100, 185, 247, 517 and 600, 512-byte boundary = 32 chunks, epoch/seq monotonicity and
exhaustion, frame-id wrap, UUID byte order). If `kotlinc` is available it then compiles the
phone's `CompanionEvent.kt`, `CompanionBleProtocol.kt` and `CompanionWireCodec.kt` from the
repo and checks every C vector byte-for-byte against `CompanionWireCodec.encode` and
`CompanionFrameCodec.chunk`, decodes the C JSON with `CompanionWireCodec.decode`, and feeds
every C frame sequence into `CompanionFrameAssembler`.

## License check (done before writing any firmware)

| Component | License | Verdict |
| --- | --- | --- |
| ESP-IDF (v5.5.2 checked) | Apache-2.0 | OK |
| NimBLE (bundled in ESP-IDF `components/bt/host/nimble/nimble`, upstream Apache Mynewt NimBLE) | Apache-2.0 | OK |
| ESP-Skainet (`espressif/esp-skainet` master, `97885d4`) | **"ESPRESSIF MIT License"** | **Not plain MIT** |
| esp-sr (`espressif/esp-sr`, provides WakeNet/MultiNet; registry lists license as **"Custom"** for 2.5.x–3.0.0-beta.4) | **"ESPRESSIF MIT License"** | **Not plain MIT** |
| esp-sr deps: esp-dl 3.3.17, dl_fft, cjson | MIT | OK |

The ESPRESSIF MIT License text says: *"Permission is hereby granted for use on all ESPRESSIF
SYSTEMS products, in which case, it is free of charge, to any person obtaining a copy..."*
— i.e. the grant is limited to use on Espressif chips/products. That is a field-of-use
restriction, so it is not OSI MIT and does not meet a strict "MIT / Apache-2.0 only" rule
without Keith's decision. In addition, esp-sr's WakeNet/MultiNet engines ship as **prebuilt
static libraries** (`lib/esp32s3/libwakenet.a`, `libmultinet.a`, ...) and the model weights are
binary blobs (`model/wakenet_model/...`), with no separate model license file.

Decision in this PR: nothing from ESP-Skainet or esp-sr is vendored, downloaded or declared.
The wake-word engine sits behind `companion_wake_word_start()`; the default `null` backend does
nothing. The optional esp-sr backend compiles only with `CONFIG_COMPANION_WAKE_WORD_ESP_SR=y`
**and** a manually added `espressif/esp-sr` dependency, and even then it returns "unavailable"
until ES7210 capture is wired. **Keith needs to decide** whether the ESPRESSIF MIT License is
acceptable for this project (the watch is an ESP32-S3, an Espressif product, which is the use
the license grants).

### Phone → watch receiver

`components/companion_protocol/companion_downlink.c` reassembles, strictly decodes and validates
phone → watch messages and dispatches them to a sink (display state, reply text, supersede, and an
optional haptic cue on a final reply). `main/companion_downlink_app.c` wires it to the GATT write
handler; the display and haptic actuator are stubs until those drivers are wired. Host tests:
`host_test/run_host_tests.sh` (includes `main.c` compiled against stub ESP-IDF headers to check
that `companion_watch_send()` releases its mutex on `cp_chunker_init()` failure).
