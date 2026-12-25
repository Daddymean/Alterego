#!/usr/bin/env python3
"""Verify headless HUD screenshots: 410x502, non-blank, 5 somatic states pairwise distinct.
SPDX-License-Identifier: MIT
"""
import hashlib
import struct
import sys
from pathlib import Path

STATES = ["01_state_idle", "02_state_listening", "03_state_thinking", "04_state_replying", "05_state_ready"]
OTHERS = ["06_reply_streaming_turn7", "07_reply_final_turn7_haptic", "08_supersede_turn7_cleared",
          "09_reply_final_turn8_haptic", "10_reply_280_chars_turn9"]


def read_bmp(path):
    data = path.read_bytes()
    if data[:2] != b"BM":
        raise SystemExit(f"{path}: not a BMP")
    offset = struct.unpack_from("<I", data, 10)[0]
    w, h = struct.unpack_from("<ii", data, 18)
    bpp = struct.unpack_from("<H", data, 28)[0]
    if bpp != 24 or h < 0:
        raise SystemExit(f"{path}: unexpected BMP format bpp={bpp} h={h}")
    stride = (w * 3 + 3) & ~3
    px = data[offset:offset + stride * h]
    lit = 0
    colors = set()
    for y in range(h):
        row = px[y * stride:y * stride + w * 3]
        for x in range(w):
            p = row[x * 3:x * 3 + 3]
            colors.add(p)
            if max(p) > 24:
                lit += 1
    return w, h, lit, len(colors), hashlib.sha256(px).hexdigest()


def main(argv):
    out = Path(argv[1] if len(argv) > 1 else "screenshots")
    failures = 0
    hashes = {}
    for name in STATES + OTHERS:
        p = out / f"{name}.bmp"
        if not p.exists():
            print(f"FAIL missing {p}")
            failures += 1
            continue
        w, h, lit, ncol, digest = read_bmp(p)
        ok = (w, h) == (410, 502) and lit > 2000 and ncol > 8
        failures += 0 if ok else 1
        hashes[name] = digest
        print(f"{'OK  ' if ok else 'FAIL'} {p.name}: {w}x{h}, {lit} lit pixels, {ncol} colors, sha256 {digest[:16]}")
    # 08 is the screen after supersede{7}, which intentionally returns to the last phone
    # state (thinking), so it is expected to equal 03. Every other frame must be unique.
    for group, label in ((STATES, "5 somatic states"),
                         ([n for n in STATES + OTHERS if n != "08_supersede_turn7_cleared"], "state + transition frames (excluding the supersede->thinking restore)")):
        vals = [hashes[n] for n in group if n in hashes]
        if len(set(vals)) != len(group):
            print(f"FAIL {label} are not all distinct")
            failures += 1
        else:
            print(f"OK   {label}: {len(group)} pairwise-distinct frames")
    try:
        from PIL import Image  # optional: independent decoder check + PNG copies
    except ImportError:
        Image = None
    if Image:
        png_dir = out / "png"
        png_dir.mkdir(exist_ok=True)
        for name in STATES + OTHERS:
            im = Image.open(out / f"{name}.bmp")
            im.load()
            if im.size != (410, 502):
                print(f"FAIL PIL size {name}: {im.size}")
                failures += 1
            im.save(png_dir / f"{name}.png")
        print(f"OK   Pillow decoded all frames as 410x502 and wrote PNG copies to {png_dir}")
    if hashes.get("08_supersede_turn7_cleared") == hashes.get("03_state_thinking"):
        print("OK   08 supersede cleared restores the thinking screen")
    else:
        print("FAIL 08 supersede cleared should restore the thinking screen")
        failures += 1
    if hashes.get("07_reply_final_turn7_haptic") == hashes.get("06_reply_streaming_turn7"):
        print("FAIL haptic final reply looks like streaming reply")
        failures += 1
    print(f"verify_screenshots: {failures} failure(s)")
    return 1 if failures else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
