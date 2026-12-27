# Recovery evidence reference model — HOLD

This is a synthetic, transport-free model for the exact GHOST-FW-01 firmware
candidate `7746f05b1b5568ec8b153afd56d076bfeb32d248`. It is not a backup
or flash utility; no hardware access, write or restore API exists. The Android
USB metadata app must first establish the same physical ESP32-S3, correct
32 MiB capacity and clear ROM security, and a future reviewed reader must
capture two independently executed full readbacks from that same attachment.
Do not upload any dump; it may contain credentials, bonds and device data.

The model consumes two local streams in bounded chunks, exact 32 MiB each;
rejects short/long/error/differing reads and absent provenance; compares
the installed sector at 0x8000 against the exact candidate partition table
hash and checks its remaining 1 KiB is erased (official v5.5.2
[gen_esp32part.py](https://github.com/espressif/esp-idf/blob/30aaf64524299d3bde422ca9a2848090d1bc5d0f/components/partition_table/gen_esp32part.py)
produces 0xC00 bytes). Even two matching copies do not prove independence;
the transport must bind both to fresh reads of the same board.
The tests construct the candidate table (NVS 0x9000/24KiB,
PHY 0xf000/4KiB, factory 0x10000/1MiB) and independently match the
exact CI table digest; all other table contents fail closed. The installed
bootloader prefix must match the known 0x5200-byte candidate bootloader
digest and any remaining area before the table must be erased. A different
bootloader does not necessarily mean incompatibility but requires separate
review. A matching table/bootloader still returns HOLD_RECOVERY_REVIEW:
boot selection, existing app, device security, actual readback/recovery and
independent review are separate gates. SHA256SUMS in artifact
[17946654595](https://github.com/Daddymean/Alterego/actions/runs/52038391299/artifacts/17946654595)
is authoritative. No physical offsets/commands to write are emitted.
The model returns only status, booleans and optionally the backup SHA256,
never partition content or device secrets. No CLI accepting private dumps
is intentionally provided until the local transport is reviewed.

Run synthetic tests:
```sh
python3 -m unittest -v
```
