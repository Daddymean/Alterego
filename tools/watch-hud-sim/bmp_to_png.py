#!/usr/bin/env python3
"""Pure-stdlib 24-bit bottom-up BMP to PNG converter & IHDR validator (Linux CI, replaces macOS sips).

SPDX-License-Identifier: Apache-2.0
"""

from __future__ import annotations

import struct
import sys
import zlib
from pathlib import Path


def png_chunk(chunk_type: bytes, data: bytes) -> bytes:
    crc = zlib.crc32(chunk_type + data) & 0xFFFFFFFF
    return struct.pack(">I", len(data)) + chunk_type + data + struct.pack(">I", crc)


def convert_bmp_to_png(bmp_path: Path, png_path: Path) -> tuple[int, int]:
    raw = bmp_path.read_bytes()
    if len(raw) < 54 or raw[:2] != b"BM":
        raise ValueError(f"{bmp_path}: invalid BMP header")
    offset = struct.unpack_from("<I", raw, 10)[0]
    w, h = struct.unpack_from("<ii", raw, 18)
    bpp = struct.unpack_from("<H", raw, 28)[0]
    if bpp != 24 or w <= 0 or h <= 0:
        raise ValueError(f"{bmp_path}: unsupported BMP format ({w}x{h}, {bpp}bpp)")

    bmp_stride = (w * 3 + 3) & ~3
    scanlines = bytearray()
    for y in range(h):
        # BMP is bottom-up; PNG is top-down.
        src_row = offset + (h - 1 - y) * bmp_stride
        row_bgr = raw[src_row : src_row + w * 3]
        scanlines.append(0)  # filter type None
        for x in range(w):
            b = row_bgr[x * 3 + 0]
            g = row_bgr[x * 3 + 1]
            r = row_bgr[x * 3 + 2]
            scanlines.extend((r, g, b))

    ihdr = struct.pack(">IIBBBBB", w, h, 8, 2, 0, 0, 0)
    png = b"\x89PNG\r\n\x1a\n" + png_chunk(b"IHDR", ihdr) + png_chunk(b"IDAT", zlib.compress(bytes(scanlines), 6)) + png_chunk(b"IEND", b"")
    png_path.write_bytes(png)
    return w, h


def verify_png(png_path: Path) -> tuple[int, int]:
    data = png_path.read_bytes()
    if data[:8] != b"\x89PNG\r\n\x1a\n" or data[12:16] != b"IHDR":
        raise ValueError(f"{png_path}: invalid PNG signature/IHDR")
    w, h = struct.unpack_from(">II", data, 16)
    return w, h


def main(argv: list[str]) -> int:
    target_dir = Path(argv[1] if len(argv) > 1 else "screenshots")
    bmps = sorted(target_dir.glob("*.bmp"))
    if not bmps:
        print(f"FAIL no BMP files in {target_dir}", file=sys.stderr)
        return 1
    for bmp in bmps:
        png = bmp.with_suffix(".png")
        w, h = convert_bmp_to_png(bmp, png)
        vw, vh = verify_png(png)
        if (w, h) != (vw, vh):
            print(f"FAIL dimension mismatch for {png.name}", file=sys.stderr)
            return 1
        print(f"PNG  {png.name}: {vw}x{vh} ({png.stat().st_size} B)")
    print(f"Converted and verified {len(bmps)} PNG screenshots (zero sips dependency)")
    return 0


if __name__ == "__main__":
    raise SystemExit(main(sys.argv))
