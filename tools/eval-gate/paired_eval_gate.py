#!/usr/bin/env python3
"""Compare revision-pinned, paired benchmark measurements; never run or approve code."""

from __future__ import annotations

import argparse
import hashlib
import itertools
import json
import math
import random
import re
import statistics
from pathlib import Path

# Fixed to avoid tuning the statistical test after looking at the results.
ALPHA = 0.05
EXACT_LIMIT = 14
TRIALS = 10_000
SEED = 42
MAX_BYTES = 2_000_000
MAX_CASES = 256
MIN_SAMPLES = 3
MAX_SAMPLES = 100
SHA = re.compile(r"[0-9a-f]{40}")
DIGEST = re.compile(r"[0-9a-f]{64}")
LABEL = re.compile(r"[A-Za-z0-9][A-Za-z0-9_.:/-]{0,127}")


def require(condition, message):
    if not condition:
        raise ValueError(message)


def unique_object(pairs):
    result = {}
    for key, value in pairs:
        require(key not in result, "duplicate JSON field")
        result[key] = value
    return result


def valid_string(value, pattern):
    return isinstance(value, str) and pattern.fullmatch(value) is not None


def read_manifest(path, expected_sha):
    require(valid_string(expected_sha, SHA), "expected revision must be a full lowercase SHA-1")
    with path.open("rb") as stream:
        raw = stream.read(MAX_BYTES + 1)
    require(len(raw) <= MAX_BYTES, "manifest exceeds size limit")
    data = json.loads(raw.decode("utf-8"), object_pairs_hook=unique_object)
    required = {"schema", "commit", "suite_sha256", "environment_sha256", "run_id",
                "metric", "unit", "direction", "cases"}
    require(isinstance(data, dict) and set(data) == required, "invalid manifest fields")
    require(type(data["schema"]) is int and data["schema"] == 1, "unsupported schema")
    require(data["commit"] == expected_sha, "manifest revision does not match expected revision")
    for field in ("suite_sha256", "environment_sha256"):
        require(valid_string(data[field], DIGEST), f"{field} must be a SHA-256 digest")
    for field in ("run_id", "metric", "unit"):
        require(valid_string(data[field], LABEL), f"invalid {field}")
    require(data["direction"] in ("higher", "lower"), "invalid metric direction")
    cases = data["cases"]
    require(isinstance(cases, list) and 1 <= len(cases) <= MAX_CASES, "invalid case count")
    indexed = {}
    for case in cases:
        require(isinstance(case, dict) and set(case) == {"id", "critical", "samples"},
                "invalid case fields")
        case_id = case["id"]
        require(valid_string(case_id, LABEL), "invalid case id")
        require(case_id not in indexed, "duplicate case id")
        require(type(case["critical"]) is bool, "critical must be boolean")
        samples = case["samples"]
        require(isinstance(samples, list) and MIN_SAMPLES <= len(samples) <= MAX_SAMPLES,
                f"{case_id}: invalid sample count")
        for sample in samples:
            # Bounded raw values keep sums/differences finite; booleans are not measurements.
            require(type(sample) in (int, float) and 0 <= sample <= 1e15
                    and math.isfinite(sample), f"{case_id}: invalid measurement")
        indexed[case_id] = case
    return data, indexed, hashlib.sha256(raw).hexdigest()


def paired_sign_test(deltas):
    """One-sided paired sign-flip test of mean improvement; zeros add no permutations."""
    nonzero = [value for value in deltas if value != 0]
    if not nonzero:
        return 1.0, "exact"
    observed = math.fsum(nonzero)
    if len(nonzero) <= EXACT_LIMIT:
        total = 1 << len(nonzero)
        hits = sum(math.fsum(s * d for s, d in zip(signs, nonzero)) >= observed
                   for signs in itertools.product((-1, 1), repeat=len(nonzero)))
        return hits / total, "exact"
    rng = random.Random(SEED)
    hits = sum(math.fsum(d if rng.getrandbits(1) else -d for d in nonzero) >= observed
               for _ in range(TRIALS))
    return (hits + 1) / (TRIALS + 1), "monte_carlo"


def compare(baseline_path, candidate_path, baseline_sha, candidate_sha):
    require(baseline_sha != candidate_sha, "baseline and candidate must be different revisions")
    baseline, old, baseline_digest = read_manifest(baseline_path, baseline_sha)
    candidate, new, candidate_digest = read_manifest(candidate_path, candidate_sha)
    for field in ("suite_sha256", "environment_sha256", "metric", "unit", "direction"):
        require(baseline[field] == candidate[field], f"incompatible {field}")
    require(baseline["run_id"] != candidate["run_id"], "run IDs must differ")
    require(old.keys() == new.keys(), "case IDs do not match exactly")
    direction = 1 if baseline["direction"] == "higher" else -1
    rows = []
    for case_id in sorted(old):
        b, c = old[case_id], new[case_id]
        require(b["critical"] == c["critical"], f"{case_id}: critical flag changed")
        require(len(b["samples"]) == len(c["samples"]), f"{case_id}: sample counts differ")
        before, after = statistics.median(b["samples"]), statistics.median(c["samples"])
        rows.append({"id": case_id, "critical": b["critical"], "samples_per_run": len(b["samples"]),
                     "baseline_median": before, "candidate_median": after,
                     "improvement": direction * (after - before)})
    deltas = [row["improvement"] for row in rows]
    mean_delta = math.fsum(deltas) / len(deltas)
    p_value, method = paired_sign_test(deltas)
    regressions = [row["id"] for row in rows if row["critical"] and row["improvement"] < 0]
    passed = not regressions and mean_delta > 0 and p_value < ALPHA
    return {
        "passed": passed,
        "scope": "supplied_measurements_only_not_merge_approval",
        "baseline": {"commit": baseline_sha, "run_id": baseline["run_id"],
                     "manifest_sha256": baseline_digest},
        "candidate": {"commit": candidate_sha, "run_id": candidate["run_id"],
                      "manifest_sha256": candidate_digest},
        "suite_sha256": baseline["suite_sha256"],
        "environment_sha256": baseline["environment_sha256"],
        "metric": baseline["metric"], "unit": baseline["unit"], "direction": baseline["direction"],
        "alpha": ALPHA, "mean_improvement": mean_delta, "p_value": p_value,
        "test_method": method, "critical_regressions": regressions, "cases": rows,
    }


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--baseline", type=Path, required=True)
    parser.add_argument("--candidate", type=Path, required=True)
    parser.add_argument("--baseline-sha", required=True)
    parser.add_argument("--candidate-sha", required=True)
    args = parser.parse_args(argv)
    try:
        report = compare(args.baseline, args.candidate, args.baseline_sha, args.candidate_sha)
    except (OSError, ValueError, OverflowError) as error:
        print(json.dumps({"passed": False, "scope": "invalid_input",
                          "error": type(error).__name__, "detail": str(error)}, allow_nan=False))
        return 2
    print(json.dumps(report, allow_nan=False, sort_keys=True))
    return 0 if report["passed"] else 1


if __name__ == "__main__":
    raise SystemExit(main())
