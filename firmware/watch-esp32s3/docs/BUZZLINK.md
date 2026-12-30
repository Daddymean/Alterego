# BuzzLink Protocol (Alterego Encrypted-BLE Adaptation)

Clean-room summary adapted from `scottli139/beecord` (`f407dca5dfd3ce852f2738ce5d2544540c113ec1`, `Apache-2.0`).

## Transport & Security Override (Decision 1)
Upstream BuzzLink v1 does not enforce link encryption at P0. On **Alterego**, all BuzzLink frames MUST ride over `watch-esp32s3`'s single-bond LE Secure Connections encrypted BLE link (`link_secured == true`). Unencrypted writes are dropped immediately (`BUZZ_ERR_UNSECURED`).

## Frame Layout (Little-Endian)
`magic(2) = 0xBE 0xEC | version(1) = 0x01 | type(1) | session(1) | flags(1) | channel(2) | length(2) | payload(0..232) | crc16(2)`

- **CRC-16/CCITT-FALSE** (poly `0x1021`, init `0xFFFF`, no reflection, xorout `0x0000`) over bytes `2 .. 10+length`.
- **Flags:** bit0 (`0x01`) = `BUZZ_FLAG_FRAG`; payload begins with `fragIndex(u16) fragCount(u16) data...`.
- **Channels:** `0x0000` Link (`PING`/`PONG`), `0x0001` Control (JSON), `0x0002` File (Ogg/Opus sync), `0x0003` Firmware.
- **Audio Codec:** Fixed-point 16 kHz mono 20 ms (`320` samples) Opus via **Apache-2.0 `esphome/micro-opus`** (`^0.3.6`). Never links `espressif/esp_audio_codec`.

## Verified Test Vectors
- `crc16("123456789") == 0x29B1`
- `crc16("Beecord") == 0x5D1E`
- V1 PING (`type=0x01, session=0x2A, channel=0x0000, payload=b""`): `beec01012a0000000000867d`

## Offline CLI Check
```bash
python3 firmware/watch-esp32s3/tools/ble_smoke.py --self-test
```
