# GHOST USB preflight: HOLD, pure metadata gate

This directory contains a transport-free host reference model, not an APK, a USB
driver, a backup tool, a board-identity proof, or permission to flash. No device
connection or write API exists here. `python3 -m unittest -v` runs synthetic
checks only. `METADATA_ONLY` leaves the physical recovery gate open.

## Source audit

- Android reference: [Dzarda7/esp-flasher-android c6eb19e](https://github.com/Dzarda7/esp-flasher-android/tree/c6eb19e5ce0c9e209d95b4f643b3e78ca536aa7e), MIT. The native connect uploads/executes a RAM stub before inspection; JNI exposes flash, erase and eFuse burn. USB bridge may drop RX on overflow and auto-reconnect by VID/PID, not a single selected device. Do not install its stock flasher for this test.
- [Pinned esp-serial-flasher 24997fe](https://github.com/espressif/esp-serial-flasher/tree/24997fe693ff17e6598d7eb1d37af312752100aa), Apache-2.0, has an actual ROM-only connect and 64-byte ROM read (0x0e). Its security-info calculation uses the parity of key-purpose bytes instead of the raw flash crypt counter (src/esp_loader.c:809–813); its flash-parameter initialization can silently fall back to a default capacity. Neither is acceptable for our gate.
- [Official ESP32-S3 ROM protocol](https://docs.espressif.com/projects/esptool/en/latest/esp32s3/advanced-topics/serial-protocol.html) specifies GET_SECURITY_INFO 0x14, a 20-byte body and four ROM status bytes. [Exact esptool source](https://github.com/espressif/esptool/blob/0c7cc45fb2a35a8e3208f2079c146abe46739767/esptool/cmds.py#L2787-L2797) computes parity of the actual counter. This first-lab model is stricter: stops on any nonzero counter, key purposes or flags, and malformed or unknown responses. It uses the JEDEC capacity mapping of the pinned serial library (0x19 or 0x39 = 32 MiB), but this is not model identity.
- USB native transport is possible using Android USB-host permission and a data-capable OTG cable, but the phone-to-watch ROM path has not been run. A full 32 MiB requires 524,288 ROM commands per pass; two passes require 1,048,576. At USB-UART 115200, transmitting the raw 64 MiB alone takes ~97 min, plus command overhead. Native USB throughput is unknown.

## Smallest future Android implementation

Separate ID, no existing Grim data or signer changes, no INTERNET permission,
allowBackup=false; explicit user USB permission and manual ROM entry; one
selected attachment, abort on detach/overflow/timeout, no reconnect or generic
command surface. Use a minimal bounded SLIP parser and typed SYNC, GET_SECURITY_INFO,
SPI_ATTACH/SET_PARAMS and bounded ROM read. Confirm security before any flash
interaction; confirm capacity with an independently reviewed fixed JEDEC RDID
transaction limited to volatile SPI peripheral registers. No arbitrary WRITE_REG,
flash/erase/eFuse burn, RAM stub or auto-reset/reconnect fallback. Secure or
unknown status stays HOLD. Check real FT device model and partition table before
making a backup. Actual physical USB permission, transport and ROM response
validation require hardware. For a backup, stream into protected app-private
storage; read independently twice, compare size/hash, verify saved copy by
reopening it, and export only on explicit choice to local storage. No upload or
automatic cloud backup; dump may contain keys and private data.

## Laptop fallback, if available

Official [esptool documentation](https://docs.espressif.com/projects/esptool/en/latest/esp32s3/esptool/basic-commands.html) supports ROM-only
inspection and readout. A laptop with esptool, USB data cable, and manually
identified device can simplify testing. Do not invoke erase/write, flash the
factory image, load a stub, or reset through an unverified USB bridge. Before
any readout, manually enter ROM download mode and run ONLY the read-only
metadata inspection:

```text
python -m esptool --chip esp32s3 --port <verified-device-port> --no-stub --before no-reset --after no-reset get-security-info
```

Review the actual security flags and crypt count. Only after clear security
proof, the read-only `flash-id` command may establish capacity (no fallback).
Hold if wrong size, chip mismatch, any security/provisioning status, or a
timeout. Do not run a full flash read based on synthetic metadata here. A later
review will decide the partition and full backup scope. Keep any actual dump
local and private; send only non-sensitive status and digests if requested.
