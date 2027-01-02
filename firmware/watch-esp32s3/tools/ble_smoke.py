#!/usr/bin/env python3
"""BuzzLink v1 frame codec and offline/bench BLE smoke CLI.

Adapted from scottli139/beecord tools/ble_smoke.py (Apache-2.0).
Upstream: https://github.com/scottli139/beecord
Commit: f407dca5dfd3ce852f2738ce5d2544540c113ec1

Usage:
    python3 tools/ble_smoke.py --self-test
    python3 tools/ble_smoke.py [--timeout SECONDS] [--name-prefix PREFIX]  # requires bleak
"""

from __future__ import annotations

import argparse
import asyncio
import struct
import sys
from typing import Tuple

SERVICE_UUID = "0E242009-7EF4-4AE0-B3B0-E3A59E58D47C"
CMD_WRITE_UUID = "A2268D42-7024-430F-B059-9A156436973D"
EVENT_NOTIFY_UUID = "C22080F5-0E96-4823-8909-1DD2CE427D2D"

MAGIC = b"\xBE\xEC"
VERSION_1 = 0x01
FLAG_FRAG = 0x01
MAX_PAYLOAD = 232
PING_FRAME = bytes.fromhex("beec01012a0000000000867d")


def crc16_ccitt_false(data: bytes) -> int:
    crc = 0xFFFF
    for byte in data:
        crc ^= byte << 8
        for _ in range(8):
            if crc & 0x8000:
                crc = ((crc << 1) ^ 0x1021) & 0xFFFF
            else:
                crc = (crc << 1) & 0xFFFF
    return crc


def encode_frame(
    msg_type: int,
    session: int,
    channel: int,
    payload: bytes = b"",
    flags: int = 0,
) -> bytes:
    if len(payload) > MAX_PAYLOAD:
        raise ValueError(f"payload too large: {len(payload)} > {MAX_PAYLOAD}")
    if flags & ~FLAG_FRAG:
        raise ValueError(f"unsupported flags: {flags:#x}")
    body = struct.pack("<BBBBHH", VERSION_1, msg_type, session, flags, channel, len(payload)) + payload
    crc = crc16_ccitt_false(body)
    return MAGIC + body + struct.pack("<H", crc)


def decode_frame(raw: bytes) -> Tuple[int, int, int, int, bytes]:
    if len(raw) < 12 or raw[:2] != MAGIC:
        raise ValueError("invalid frame prefix or length")
    ver, msg_type, session, flags, channel, length = struct.unpack_from("<BBBBHH", raw, 2)
    if ver != VERSION_1:
        raise ValueError(f"unsupported version: {ver}")
    if flags & ~FLAG_FRAG:
        raise ValueError(f"unsupported flags: {flags:#x}")
    expected_len = 10 + length + 2
    if len(raw) != expected_len:
        raise ValueError(f"length mismatch: got {len(raw)}, expected {expected_len}")
    actual_crc = crc16_ccitt_false(raw[2 : 10 + length])
    (expected_crc,) = struct.unpack_from("<H", raw, 10 + length)
    if actual_crc != expected_crc:
        raise ValueError(f"CRC mismatch: got {actual_crc:#06x}, expected {expected_crc:#06x}")
    return msg_type, session, flags, channel, raw[10 : 10 + length]


def run_self_test() -> int:
    assert crc16_ccitt_false(b"123456789") == 0x29B1, "CRC vector 123456789 failed"
    assert crc16_ccitt_false(b"Beecord") == 0x5D1E, "CRC vector Beecord failed"

    ping = encode_frame(msg_type=0x01, session=0x2A, channel=0x0000, payload=b"")
    assert ping == PING_FRAME, f"PING vector mismatch: {ping.hex()} != {PING_FRAME.hex()}"
    assert decode_frame(ping) == (0x01, 0x2A, 0x00, 0x0000, b"")

    payload = b'{"status":"ok","opus":true}'
    frame = encode_frame(msg_type=0x03, session=0x07, channel=0x0001, payload=payload)
    assert decode_frame(frame) == (0x03, 0x07, 0x00, 0x0001, payload)

    corrupted = bytearray(frame)
    corrupted[-1] ^= 0x01
    try:
        decode_frame(bytes(corrupted))
        raise AssertionError("corrupted frame should fail CRC")
    except ValueError:
        pass

    frag_data = b"A" * 100
    f0 = encode_frame(0x11, 0x09, 0x0001, struct.pack("<HH", 0, 2) + frag_data[:50], flags=FLAG_FRAG)
    f1 = encode_frame(0x11, 0x09, 0x0001, struct.pack("<HH", 1, 2) + frag_data[50:], flags=FLAG_FRAG)
    assert decode_frame(f0)[2] == FLAG_FRAG and decode_frame(f1)[2] == FLAG_FRAG
    print("PASS  BuzzLink ble_smoke.py --self-test (CRC vectors, PING, round-trip, corruption, frag)")
    return 0


async def run_live(args: argparse.Namespace) -> int:
    try:
        from bleak import BleakClient, BleakScanner
    except ImportError:
        print("FAIL  bleak not installed (pip install bleak) — use --self-test offline", file=sys.stderr)
        return 1

    print(f"scanning for {args.name_prefix}* ({args.timeout:.0f}s) ...")
    adv_map = await BleakScanner.discover(timeout=args.timeout, return_adv=True)
    target = None
    for dev, adv in adv_map.values():
        name = adv.local_name or dev.name or ""
        if name.startswith(args.name_prefix) or SERVICE_UUID.lower() in [u.lower() for u in adv.service_uuids]:
            target = dev
            break
    if target is None:
        print(f"FAIL  no device named {args.name_prefix}* found")
        return 1
    async with BleakClient(target, timeout=args.timeout) as client:
        await client.write_gatt_char(CMD_WRITE_UUID, PING_FRAME, response=False)
        print(f"PASS  wrote V1 PING to {target.address}")
    return 0


def main() -> int:
    parser = argparse.ArgumentParser(description="BuzzLink v1 smoke test CLI")
    parser.add_argument("--self-test", action="store_true", help="Run offline protocol vector tests")
    parser.add_argument("--timeout", type=float, default=10.0)
    parser.add_argument("--name-prefix", default="Alterego")
    args = parser.parse_args()
    if args.self_test:
        return run_self_test()
    return asyncio.run(run_live(args))


if __name__ == "__main__":
    raise SystemExit(main())
