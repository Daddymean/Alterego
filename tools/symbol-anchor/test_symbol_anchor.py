import json
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

TOOL = Path(__file__).resolve().parent / "symbol_anchor.py"


class SymbolAnchorTest(unittest.TestCase):
    def test_kotlin_and_c11_hash_fresh_and_stale_detection(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            kt_file = root / "Sample.kt"
            kt_file.write_text(
                "package test\n\n"
                "fun helper(x: Int): Int {\n"
                "    return x + 1\n"
                "}\n\n"
                "fun unrelated(): String {\n"
                "    return \"ok\"\n"
                "}\n",
                encoding="utf-8",
            )
            c_file = root / "sample.c"
            c_file.write_text(
                "#include <stdint.h>\n\n"
                "int add_one(int v) {\n"
                "    return v + 1;\n"
                "}\n",
                encoding="utf-8",
            )
            ledger = root / "evidence_ledger.json"
            ledger.write_text(
                json.dumps(
                    {
                        "schema": 1,
                        "anchors": [
                            {"id": "kt-helper", "file": str(kt_file), "symbol": "helper", "kind": "fun", "sha256": ""},
                            {"id": "c-add", "file": str(c_file), "symbol": "add_one", "kind": "c_fn", "sha256": ""},
                        ],
                    }
                ),
                encoding="utf-8",
            )

            stamp = subprocess.run([sys.executable, str(TOOL), "stamp", str(ledger)], capture_output=True, text=True)
            self.assertEqual(stamp.returncode, 0, stamp.stderr + stamp.stdout)

            verify_ok = subprocess.run([sys.executable, str(TOOL), "verify", str(ledger)], capture_output=True, text=True)
            self.assertEqual(verify_ok.returncode, 0, verify_ok.stdout + verify_ok.stderr)
            self.assertIn("FRESH", verify_ok.stdout)

            # Mutate unrelated function only -> kt-helper must remain FRESH.
            kt_file.write_text(
                kt_file.read_text(encoding="utf-8").replace('return "ok"', 'return "changed"'),
                encoding="utf-8",
            )
            verify_unrelated = subprocess.run([sys.executable, str(TOOL), "verify", str(ledger)], capture_output=True, text=True)
            self.assertEqual(verify_unrelated.returncode, 0, verify_unrelated.stdout + verify_unrelated.stderr)

            # Mutate anchored function -> MUST exit 1 and report STALE.
            kt_file.write_text(
                kt_file.read_text(encoding="utf-8").replace("return x + 1", "return x + 2"),
                encoding="utf-8",
            )
            verify_stale = subprocess.run([sys.executable, str(TOOL), "verify", str(ledger)], capture_output=True, text=True)
            self.assertEqual(verify_stale.returncode, 1)
            self.assertIn("STALE", verify_stale.stdout)
            self.assertIn("kt-helper", verify_stale.stdout)


if __name__ == "__main__":
    unittest.main()
