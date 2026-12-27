# GHOST ROM Metadata Lab — HOLD

Separate no-dependency Android 13+ (API 33+) app, ID `com.ghost.preflight.romlab20261227`.
No INTERNET/storage permissions, app backup disabled; no real chat, journal or
existing Grim data. Only one explicit user-selected USB device, matching native
USB Serial/JTAG descriptors exactly. No auto reset, reconnect or fallback.
Only two fixed SLIP command frames: SYNC 0x08 and GET_SECURITY_INFO 0x14.
No CDC line-state control, line coding, JTAG endpoint use, RAM stub, SPI access,
flash read/write, erase, eFuse commands or arbitrary payload API.

## Evidence and scope
The manufacturer [Waveshare wiki](https://www.waveshare.com/wiki/ESP32-S3-Touch-AMOLED-2.06)
describes direct ESP32-S3 USB Type-C and BOOT held before power-on. Official
[ESP-IDF documentation](https://docs.espressif.com/projects/esp-idf/en/stable/esp32s3/api-guides/usb-serial-jtag-console.html)
describes the fixed-function CDC-ACM portion of USB Serial/JTAG. The
[Espressif OpenOCD captured descriptor](https://github.com/espressif/openocd-esp32/blob/be5f4b89e66f4d56207db0d1be94d5d794256e3e/doc/usb_adapters/esp_usb_jtag/303a_1001_esp_usb_jtag.txt)
documents VID/PID 303a:1001, class 239/2/1, three interfaces. The app claims only
the CDC data interface 1 (bulk OUT 0x01, IN 0x81, max packet 64), never the control
interface 0 or JTAG interface 2. The pinned
[Espressif USB host example](https://github.com/espressif/esp-serial-flasher/blob/24997fe693ff17e6598d7eb1d37af312752100aa/examples/esp32_usb_cdc_acm_example/main/main.c)
states that ESP32-S3 ignores line-coding commands; those and control-line-state
requests are intentionally omitted. Other hardware variants are not supported.

[Official ROM protocol](https://docs.espressif.com/projects/esptool/en/latest/esp32s3/advanced-topics/serial-protocol.html)
specifies response headers and four status bytes. [Upstream esptool source](https://github.com/espressif/esptool/blob/0c7cc45fb2a35a8e3208f2079c146abe46739767/esptool/loader.py)
reads eight SYNC responses and detects a RAM stub from a zero value; our
stricter check requires all eight ROM-style nonzero responses.
[Android USB-host guide](https://developer.android.com/develop/connectivity/usb/host)
specifies explicit USB permission and bulk transfers. This app checks
permission again before open and every read/write, requires manual entry and
explicit second tap after permission, and aborts on detach, lifecycle stop,
short writes, error, malformed SLIP, excess bytes, or timeout.
Metadata flags are summarized, never persisted or logged. The strict pure
gate matches parent #54: S3 chip id 9 only; all nonzero/unknown security flags,
counter or provisioning bytes HOLD. No capacity observed here. A USB
descriptor and ROM chip ID do not prove board model, flash map or safe recovery.

## Test instructions (review before delivery; no physical proof)
1. Install this separate metadata-only lab APK after artifact/signature review.
2. Fully unpower the Waveshare 2.06 first (batteryless kit; if an added battery
   prevents full power-off, stop). Hold BOOT BEFORE attaching the USB data
   cable to the Pixel, release promptly after enumeration. Never hold BOOT
   on an already-running app, which may interpret it as a bond-clear action.
3. Open app, tick manual ROM-entry confirmation, tap Read security metadata.
   Grant explicit USB permission if prompted, then confirm and tap again.
4. Report only the fixed result text. If unsupported, denied, or HOLD, stop.
   Do not flash, export, read flash, erase, or bypass protections. Unplug after
   session; return to normal boot only by disconnecting/reconnecting without BOOT.

Host tests: `javac -d /tmp/ghost-host app/src/main/java/com/ghost/preflight/RomProtocol.java host_test/RomProtocolTest.java && java -cp /tmp/ghost-host com.ghost.preflight.RomProtocolTest`.
Build from repository root: `bash gradlew -p firmware/watch-usb-preflight/android --no-daemon :app:assembleDebug`.
Generated debug signing is disposable and never replaces an existing signer.
This is a metadata-only lab, not a backup/flash tool.
