import contextlib
import copy
import io
import json
import tempfile
import unittest
from pathlib import Path

import paired_eval_gate as gate


BASE = "a" * 40
CAND = "b" * 40


class PairedEvalGateTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.base_path = Path(self.temp.name) / "baseline.json"
        self.cand_path = Path(self.temp.name) / "candidate.json"
        self.base = {"schema": 1, "commit": BASE, "suite_sha256": "1" * 64,
                     "environment_sha256": "2" * 64, "run_id": "synthetic-base",
                     "metric": "latency", "unit": "us", "direction": "lower",
                     "cases": [{"id": f"case-{i}", "critical": i == 0,
                                "samples": [100, 110, 120]} for i in range(6)]}
        self.cand = copy.deepcopy(self.base)
        self.cand.update(commit=CAND, run_id="synthetic-candidate")
        for case in self.cand["cases"]:
            case["samples"] = [80, 90, 99]

    def write(self):
        self.base_path.write_text(json.dumps(self.base), encoding="utf-8")
        self.cand_path.write_text(json.dumps(self.cand), encoding="utf-8")

    def compare(self):
        self.write()
        return gate.compare(self.base_path, self.cand_path, BASE, CAND)

    def test_paired_medians_lower_is_better(self):
        result = self.compare()
        self.assertTrue(result["passed"])
        self.assertEqual(20, result["mean_improvement"])
        self.assertEqual(1 / 64, result["p_value"])
        self.assertEqual(6, len(result["cases"]))
        self.assertEqual("supplied_measurements_only_not_merge_approval", result["scope"])
        self.assertEqual(64, len(result["candidate"]["manifest_sha256"]))

    def test_higher_is_better_and_case_order_is_not_significant(self):
        self.base["direction"] = self.cand["direction"] = "higher"
        for case in self.cand["cases"]:
            case["samples"] = [130, 140, 150]
        self.cand["cases"].reverse()
        self.assertTrue(self.compare()["passed"])

    def test_critical_regression_blocks_even_large_improvements(self):
        self.cand["cases"][0]["samples"] = [111, 112, 113]
        result = self.compare()
        self.assertFalse(result["passed"])
        self.assertEqual(["case-0"], result["critical_regressions"])

    def test_equal_results_cannot_pass(self):
        self.cand["cases"] = copy.deepcopy(self.base["cases"])
        result = self.compare()
        self.assertFalse(result["passed"])
        self.assertEqual(1, result["p_value"])

    def test_one_large_improvement_in_insufficient_pairs_cannot_pass(self):
        self.base["cases"] = self.base["cases"][:1]
        self.cand["cases"] = self.cand["cases"][:1]
        self.assertFalse(self.compare()["passed"])

    def test_rejects_mismatched_protocol_environment_metric_and_direction(self):
        for field, bad in [("suite_sha256", "3" * 64), ("environment_sha256", "4" * 64),
                           ("metric", "cpu"), ("unit", "ms"), ("direction", "higher"),
                           ("run_id", self.base["run_id"]), ("commit", "c" * 40)]:
            with self.subTest(field=field):
                previous = self.cand[field]
                self.cand[field] = bad
                with self.assertRaises(ValueError):
                    self.compare()
                self.cand[field] = previous

    def test_rejects_missing_duplicate_or_renamed_cases(self):
        original = copy.deepcopy(self.cand["cases"])
        for modified in (original[:-1], original + original[:1],
                         [dict(original[0], id="other")] + original[1:]):
            with self.subTest(modified=len(modified)):
                self.cand["cases"] = modified
                with self.assertRaises(ValueError):
                    self.compare()

    def test_rejects_changed_critical_flag_or_sample_count(self):
        self.cand["cases"][0]["critical"] = False
        with self.assertRaises(ValueError):
            self.compare()
        self.cand["cases"][0]["critical"] = True
        self.cand["cases"][0]["samples"].append(100)
        with self.assertRaises(ValueError):
            self.compare()

    def test_rejects_invalid_measurements(self):
        for bad in (True, "90", float("nan"), float("inf"), -1, 1e16):
            with self.subTest(bad=bad):
                self.cand["cases"][0]["samples"][0] = bad
                with self.assertRaises(ValueError):
                    self.compare()

    def test_rejects_duplicate_json_keys_and_same_revision(self):
        self.write()
        with self.assertRaises(ValueError):
            gate.compare(self.base_path, self.cand_path, BASE, BASE)
        self.cand_path.write_text('{"schema": 1, "schema": 1}', encoding="utf-8")
        with self.assertRaises(ValueError):
            gate.compare(self.base_path, self.cand_path, BASE, CAND)

    def test_monte_carlo_reproducible_and_all_ties_exact(self):
        a = gate.paired_sign_test([1] * 20)
        self.assertEqual(a, gate.paired_sign_test([1] * 20))
        self.assertEqual("monte_carlo", a[1])
        self.assertLess(a[0], 0.05)
        self.assertEqual((1.0, "exact"), gate.paired_sign_test([0] * 20))

    def test_cli_reports_pass_fail_invalid_with_distinct_exit_codes(self):
        args = ["--baseline", str(self.base_path), "--candidate", str(self.cand_path),
                "--baseline-sha", BASE, "--candidate-sha", CAND]
        for expected in (0, 1, 2):
            if expected == 1:
                self.cand["cases"] = copy.deepcopy(self.base["cases"])
            if expected == 2:
                self.cand["commit"] = "c" * 40
            self.write()
            with contextlib.redirect_stdout(io.StringIO()) as output:
                self.assertEqual(expected, gate.main(args))
            self.assertEqual(expected == 0, json.loads(output.getvalue())["passed"])


if __name__ == "__main__":
    unittest.main()
