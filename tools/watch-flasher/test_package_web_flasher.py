#!/usr/bin/env python3
"""Unit tests for package_web_flasher.py."""

from __future__ import annotations

import hashlib
import json
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import package_web_flasher as pwf  # noqa: E402


class PackageWebFlasherTest(unittest.TestCase):
    def test_merges_segments_with_ff_padding_and_writes_manifest(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            base = Path(td)
            bld = base / "build"
            out = base / "dist"
            (bld / "bootloader").mkdir(parents=True)
            (bld / "partition_table").mkdir(parents=True)
            boot = b"\xE9\x00BOOTLOADER"
            part = b"\xAA\x50\x01PARTTABLE"
            app = b"\xE9\x01COMPANION_APP"
            (bld / "bootloader/bootloader.bin").write_bytes(boot)
            (bld / "partition_table/partition-table.bin").write_bytes(part)
            (bld / "companion_watch.bin").write_bytes(app)

            manifest = pwf.package_factory_image(bld, out, version="0.4.0-test")
            factory = (out / pwf.FACTORY_FILENAME).read_bytes()
            self.assertEqual(boot, factory[: len(boot)])
            self.assertEqual(b"\xFF" * (pwf.PARTITION_TABLE_OFFSET - len(boot)), factory[len(boot) : pwf.PARTITION_TABLE_OFFSET])
            self.assertEqual(part, factory[pwf.PARTITION_TABLE_OFFSET : pwf.PARTITION_TABLE_OFFSET + len(part)])
            self.assertEqual(app, factory[pwf.APP_OFFSET : pwf.APP_OFFSET + len(app)])
            self.assertEqual(hashlib.sha256(factory).hexdigest(), manifest["sha256"])

            loaded = json.loads((out / "manifest.json").read_text(encoding="utf-8"))
            self.assertEqual("ESP32-S3", loaded["chipFamily"])
            self.assertEqual(0, loaded["builds"][0]["parts"][0]["offset"])
            self.assertIn(manifest["sha256"], (out / "SHA256SUMS").read_text(encoding="utf-8"))

    def test_rejects_overlapping_or_empty_segments(self) -> None:
        with self.assertRaises(ValueError):
            pwf.merge_esp32_segments([(0x0, b"123456"), (0x4, b"ABCD")])
        with self.assertRaises(ValueError):
            pwf.merge_esp32_segments([(0x0, b"")])
        with self.assertRaises(ValueError):
            pwf.merge_esp32_segments([])


if __name__ == "__main__":
    unittest.main()
