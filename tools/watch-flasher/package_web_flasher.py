#!/usr/bin/env python3
"""Factory image & Web Serial manifest packager (Daddymean/keithpod-flasher pattern).

Merges ESP32-S3 bootloader (0x0), partition table (0x8000), and companion_watch
application binary (0x10000) with 0xFF NOR-flash gap padding into a single
waveshare_amoled206-factory.bin image + Web Serial manifest.json + SHA256SUMS.
"""

from __future__ import annotations

import argparse
import hashlib
import json
import sys
import tempfile
from pathlib import Path

BOOTLOADER_OFFSET = 0x0
PARTITION_TABLE_OFFSET = 0x8000
APP_OFFSET = 0x10000
FACTORY_FILENAME = "waveshare_amoled206-factory.bin"
BOARD_NAME = "Waveshare ESP32-S3-Touch-AMOLED-2.06"


def merge_esp32_segments(segments: list[tuple[int, bytes]]) -> bytes:
    """Merge (offset, payload) pairs into one NOR-flash image padded with 0xFF."""
    if not segments:
        raise ValueError("At least one flash segment is required.")
    ordered = sorted(segments, key=lambda item: item[0])
    cursor = 0
    total_end = max(off + len(data) for off, data in ordered)
    out = bytearray([0xFF]) * total_end
    for offset, data in ordered:
        if offset < 0:
            raise ValueError(f"Negative flash offset: {offset:#x}")
        if not data:
            raise ValueError(f"Empty flash segment at {offset:#x}")
        if offset < cursor:
            raise ValueError(f"Overlapping flash segment at {offset:#x} (previous end {cursor:#x})")
        out[offset : offset + len(data)] = data
        cursor = offset + len(data)
    return bytes(out)


def _find_first(base: Path, candidates: tuple[str, ...]) -> Path:
    for rel in candidates:
        p = base / rel
        if p.is_file():
            return p
    raise FileNotFoundError(f"None of {candidates} found under {base}")


def package_factory_image(build_dir: Path, out_dir: Path, version: str = "0.4.0-wave4") -> dict:
    boot_path = _find_first(build_dir, ("bootloader/bootloader.bin", "bootloader.bin"))
    part_path = _find_first(build_dir, ("partition_table/partition-table.bin", "partition-table.bin"))
    app_path = _find_first(build_dir, ("companion_watch.bin", "app.bin"))

    boot = boot_path.read_bytes()
    part = part_path.read_bytes()
    app = app_path.read_bytes()
    merged = merge_esp32_segments([
        (BOOTLOADER_OFFSET, boot),
        (PARTITION_TABLE_OFFSET, part),
        (APP_OFFSET, app),
    ])
    digest = hashlib.sha256(merged).hexdigest()

    out_dir.mkdir(parents=True, exist_ok=True)
    factory_path = out_dir / FACTORY_FILENAME
    factory_path.write_bytes(merged)

    manifest = {
        "name": "Alterego Somatic Companion Watch",
        "version": version,
        "board": BOARD_NAME,
        "usbVid": "0x303A",
        "chipFamily": "ESP32-S3",
        "sha256": digest,
        "sizeBytes": len(merged),
        "new_install_prompt_erase": False,
        "builds": [
            {
                "chipFamily": "ESP32-S3",
                "parts": [
                    {
                        "path": FACTORY_FILENAME,
                        "offset": 0,
                    }
                ],
            }
        ],
        "segments": [
            {"name": "bootloader", "offset": BOOTLOADER_OFFSET, "size": len(boot)},
            {"name": "partition_table", "offset": PARTITION_TABLE_OFFSET, "size": len(part)},
            {"name": "companion_watch", "offset": APP_OFFSET, "size": len(app)},
        ],
    }
    (out_dir / "manifest.json").write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf-8")
    (out_dir / "SHA256SUMS").write_text(f"{digest}  {FACTORY_FILENAME}\n", encoding="utf-8")
    return manifest


def run_self_check() -> int:
    with tempfile.TemporaryDirectory() as td:
        base = Path(td)
        bld = base / "build"
        out = base / "dist"
        (bld / "bootloader").mkdir(parents=True)
        (bld / "partition_table").mkdir(parents=True)
        (bld / "bootloader/bootloader.bin").write_bytes(b"\xE9BOOT")
        (bld / "partition_table/partition-table.bin").write_bytes(b"\xAA\x50PART")
        (bld / "companion_watch.bin").write_bytes(b"\xE9APP_WAVE4")
        manifest = package_factory_image(bld, out, version="self-check")
        merged = (out / FACTORY_FILENAME).read_bytes()
        assert merged[:5] == b"\xE9BOOT"
        assert merged[0x5:0x8000] == b"\xFF" * (0x8000 - 5)
        assert merged[0x8000:0x8006] == b"\xAA\x50PART"
        assert merged[0x10000:] == b"\xE9APP_WAVE4"
        assert manifest["sha256"] == hashlib.sha256(merged).hexdigest()
        print(f"SELF-CHECK OK size={len(merged)}B sha256={manifest['sha256'][:12]}")
    return 0


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Package ESP32-S3 factory binary + Web Serial manifest.")
    parser.add_argument("--build-dir", type=Path, help="ESP-IDF build directory containing bootloader/partition/app bins.")
    parser.add_argument("--out-dir", type=Path, default=Path(__file__).resolve().parent / "dist")
    parser.add_argument("--version", default="0.4.0-wave4")
    parser.add_argument("--self-check", action="store_true", help="Run synthetic packaging self-check.")
    args = parser.parse_args(argv)
    if args.self_check or args.build_dir is None:
        return run_self_check()
    manifest = package_factory_image(args.build_dir.resolve(), args.out_dir.resolve(), version=args.version)
    print(f"PACKAGED {FACTORY_FILENAME} ({manifest['sizeBytes']} B) sha256={manifest['sha256']}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
