# GHOST board lab — HOLD
Standalone display/touch diagnostic for Waveshare ESP32-S3-Touch-AMOLED-2.06
(410×502 CO5300, 32 MB flash). It is separate from Companion Protocol so board
bring-up cannot consume the real chat, BLE bond, or memory paths. No application
NVS initialization, file, radio, audio, motor, or power-management writes. This
does not mean flashing a different bootloader/table is safe: current installed
partition table, security mode, and tested recovery must be verified separately.
**Do not flash this HOLD candidate.**

The display is initialized dark. A successful panel transfer and touch init
allows the first visible RGB bars and blue button. Tapping within the lower
button after a valid release changes it from blue to green or back and updates
eight lamps that encode the low eight bits of the accepted count. The serial
log counts accepted touches, not physical display verification. On error we
stop; a timed-out DMA buffer must never be reused. Touch probe requires exactly
one supported address. Read errors are not release events. CST820B may only
report events after an IRQ; if release cannot be read, the test remains held
rather than accepting repeated presses. Actual panel/touch behavior and
orientation remain **untested**.

The pure host test is independent of ESP-IDF:
```sh
gcc -std=c11 -Wall -Wextra -Werror -fsanitize=address,undefined -I main main/lab_model.c host_test/test_model.c -o /tmp/ghost-board-test
/tmp/ghost-board-test
```
The draft CI builds only the exact ESP32-S3 target and prints the dependency
lock, partition map and binary SHA. No firmware is uploaded/approved here.

## Provenance
Board pins, CO5300 sequence and column gap from
[Waveshare boards v0.3.9](https://github.com/waveshareteam/waveshare_boards/tree/ea1460dd27fbe620810666b599d283141ce2b08b),
specifically the ESP32-S3 2.06 board devices/peripherals and
`include/waveshare_amoled_2_06_display.h`. Modified the sequence to keep
emission dark until a successful initial draw, borrow no unrelated board
hardware configuration. The Apache-2.0 license is included. Drivers pinned
to Waveshare SH8601 2.0.0 and Espressif CST816S 1.1.2, FT5x06 1.1.1, touch
1.2.0 and cmake_utilities 0.5.3; check the resolved lock and full licenses before
distribution. No Wisp32 or Fusion code. This is not the final companion firmware.
