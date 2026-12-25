#!/usr/bin/env python3
"""Unit tests for hermes_eval_gate.py."""

from __future__ import annotations

import json
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import hermes_eval_gate as heg  # noqa: E402

REPO_ROOT = Path(__file__).resolve().parent.parent.parent


class HermesEvalGateTest(unittest.TestCase):
    def test_repo_self_check_passes_with_p_below_005(self) -> None:
        fixtures = Path(__file__).resolve().parent / "benchmark_fixtures.json"
        passed, report = heg.evaluate_candidate(fixtures, REPO_ROOT)
        self.assertTrue(passed, f"Expected eval gate PASS: {report}")
        self.assertGreater(report["mean_delta"], 0.0)
        self.assertLess(report["p_value"], 0.05)
        self.assertEqual([], report["safety_violations"])
        self.assertEqual([], report["critical_regressions"])

    def test_rejects_noise_drift_and_critical_regression_and_never_rule_removal(self) -> None:
        # Non-significant noise fails p < 0.05.
        mean_delta, p_val = heg.paired_sign_permutation_test([1.0, 0.0, 1.0, 0.0], [0.9, 0.1, 1.1, 0.0])
        self.assertGreaterEqual(p_val, 0.05)
        self.assertAlmostEqual(mean_delta, 0.025, places=3)

        with tempfile.TemporaryDirectory() as td:
            root = Path(td)
            fx = root / "fx.json"
            fx.write_text(
                json.dumps(
                    {
                        "cases": [
                            {"id": "c1", "critical": True, "baseline": 1.0, "candidate": 0.5},
                            {"id": "c2", "critical": False, "baseline": 0.0, "candidate": 1.0},
                        ]
                    }
                ),
                encoding="utf-8",
            )
            passed, report = heg.evaluate_candidate(fx, root)
            self.assertFalse(passed)
            self.assertIn("c1", report["critical_regressions"])
            self.assertTrue(any("NEVER_RULE_VIOLATION" in v for v in report["safety_violations"]))


if __name__ == "__main__":
    unittest.main()
