#!/usr/bin/env python3
"""Unit tests for the deterministic Stage-0 pre-filter."""

from __future__ import annotations

import shutil
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import stage0_prefilter as s0  # noqa: E402


REPO_ROOT = Path(__file__).resolve().parent.parent.parent


class Stage0PrefilterTest(unittest.TestCase):
    def _make_clean_fixture(self, tmp: Path) -> None:
        (tmp / "app/src/main/java/com/example/data/grim").mkdir(parents=True)
        (tmp / "firmware/watch-esp32s3/main").mkdir(parents=True)
        (tmp / "tools").mkdir(parents=True)
        shutil.copy2(REPO_ROOT / "app/src/main/AndroidManifest.xml", tmp / "app/src/main/AndroidManifest.xml")
        (tmp / "firmware/watch-esp32s3/main/idf_component.yml").write_text(
            'dependencies:\n  idf: ">=5.3,<6.0"\n', encoding="utf-8"
        )
        (tmp / "app/src/main/java/com/example/data/grim/Sample.kt").write_text(
            '// doc https://example.com ignored in comment\nval hint = "http://100.64.x.x:11434/api/generate"\n',
            encoding="utf-8",
        )

    def test_repo_passes_all_gates(self) -> None:
        violations = s0.run_all_checks(REPO_ROOT)
        self.assertEqual([], violations, f"Unexpected repo violations: {violations}")

    def test_detects_extra_permission(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            root = Path(td)
            self._make_clean_fixture(root)
            manifest = root / "app/src/main/AndroidManifest.xml"
            text = manifest.read_text(encoding="utf-8").replace(
                "</manifest>",
                '    <uses-permission android:name="android.permission.ACCESS_FINE_LOCATION" />\n</manifest>',
            )
            manifest.write_text(text, encoding="utf-8")
            violations = s0.check_manifest(root)
            self.assertTrue(any("ACCESS_FINE_LOCATION" in v for v in violations))

    def test_detects_esp_sr_dependency_and_copyleft_and_wan_url(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            root = Path(td)
            self._make_clean_fixture(root)
            (root / "firmware/watch-esp32s3/main/idf_component.yml").write_text(
                'dependencies:\n  espressif/esp-sr: "^1.9.0"\n', encoding="utf-8"
            )
            (root / "tools/bad.py").write_text("# SPDX-License-Identifier: AGPL-3.0-only\n", encoding="utf-8")
            (root / "app/src/main/java/com/example/data/grim/Leak.kt").write_text(
                'val url = "https://api.openai.com/v1/chat/completions"\n', encoding="utf-8"
            )
            self.assertTrue(any("esp-sr" in v for v in s0.check_esp_idf_purity(root)))
            self.assertTrue(any("AGPL" in v for v in s0.check_copyleft_spdx(root)))
            self.assertTrue(any("api.openai.com" in v for v in s0.check_zero_wan_endpoints(root)))


if __name__ == "__main__":
    unittest.main()
