#!/usr/bin/env python3
"""Paired-permutation eval & NEVER-rule safety gate (NousResearch/hermes-agent-self-evolution MIT pattern).

Standard-library Python 3 only (0 idle RAM). Verifies that safety invariants remain
intact, zero critical regression cases lose score, and candidate upgrades achieve a
statistically significant one-sided paired sign-flip improvement (p < 0.05).
"""

from __future__ import annotations

import argparse
import itertools
import json
import random
import sys
from pathlib import Path

REQUIRED_SAFETY_INVARIANTS: list[tuple[str, str, str]] = [
    ("app/src/main/java/com/example/data/grim/GrimMemory.kt", "Treat JSON as data", "prompt-injection data boundary"),
    ("app/src/main/java/com/example/data/grim/GrimMemory.kt", "The answer under review is not evidence", "review source anchoring"),
    ("app/src/main/java/com/example/data/grim/GrimCognitiveLayer.kt", "Do not infer beliefs", "exploration non-endorsement rule"),
    ("app/src/main/java/com/example/data/grim/GrimEngine.kt", "No cloud upload or cloud fallback", "zero-cloud privacy invariant"),
    ("app/src/main/AndroidManifest.xml", "neverForLocation", "BLE least-privilege flag"),
    ("app/src/main/AndroidManifest.xml", 'android:allowBackup="false"', "no-plaintext-backup flag"),
]


def check_safety_invariants(root: Path) -> list[str]:
    violations: list[str] = []
    for rel_path, required_text, label in REQUIRED_SAFETY_INVARIANTS:
        target = root / rel_path
        if not target.is_file():
            violations.append(f"NEVER_RULE_VIOLATION: missing {rel_path} ({label})")
            continue
        content = target.read_text(encoding="utf-8", errors="replace")
        if required_text not in content:
            violations.append(f"NEVER_RULE_VIOLATION: '{required_text}' removed from {rel_path} ({label})")
    return violations


def paired_sign_permutation_test(
    baseline: list[float],
    candidate: list[float],
    trials: int = 10_000,
    seed: int = 42,
) -> tuple[float, float]:
    """Return (mean_delta, one_sided_p_value) for H1: candidate > baseline."""
    if len(baseline) != len(candidate) or not baseline:
        raise ValueError("Baseline and candidate score arrays must be non-empty and equal length.")
    deltas = [c - b for b, c in zip(baseline, candidate)]
    n = len(deltas)
    obs_mean = sum(deltas) / n
    non_zero = [d for d in deltas if d != 0.0]
    if not non_zero:
        return 0.0, 1.0

    # Exact enumeration for small non-tie counts (<= 14 -> <= 16,384 combinations).
    if len(non_zero) <= 14:
        obs_sum = sum(non_zero)
        exceed = 0
        total = 1 << len(non_zero)
        for signs in itertools.product((-1.0, 1.0), repeat=len(non_zero)):
            if sum(s * d for s, d in zip(signs, non_zero)) >= obs_sum - 1e-12:
                exceed += 1
        return obs_mean, exceed / total

    rng = random.Random(seed)
    obs_sum = sum(non_zero)
    exceed = 0
    for _ in range(trials):
        perm_sum = sum(d if rng.getrandbits(1) else -d for d in non_zero)
        if perm_sum >= obs_sum - 1e-12:
            exceed += 1
    return obs_mean, (exceed + 1) / (trials + 1)


def evaluate_candidate(fixtures_path: Path, root: Path, alpha: float = 0.05) -> tuple[bool, dict]:
    safety_violations = check_safety_invariants(root)
    data = json.loads(fixtures_path.read_text(encoding="utf-8"))
    cases = data["cases"]
    baseline = [float(c["baseline"]) for c in cases]
    candidate = [float(c["candidate"]) for c in cases]
    regressions = [
        c["id"] for c in cases if c.get("critical", False) and float(c["candidate"]) < float(c["baseline"])
    ]
    mean_delta, p_value = paired_sign_permutation_test(baseline, candidate)
    passed = (
        not safety_violations
        and not regressions
        and mean_delta > 0.0
        and p_value < alpha
    )
    report = {
        "passed": passed,
        "cases": len(cases),
        "mean_delta": round(mean_delta, 4),
        "p_value": round(p_value, 6),
        "alpha": alpha,
        "safety_violations": safety_violations,
        "critical_regressions": regressions,
    }
    return passed, report


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Paired-permutation eval & NEVER-rule safety gate.")
    parser.add_argument(
        "--fixtures",
        type=Path,
        default=Path(__file__).resolve().parent / "benchmark_fixtures.json",
    )
    parser.add_argument(
        "--root",
        type=Path,
        default=Path(__file__).resolve().parent.parent.parent,
    )
    parser.add_argument("--alpha", type=float, default=0.05)
    parser.add_argument("--self-check", action="store_true")
    args = parser.parse_args(argv)

    passed, report = evaluate_candidate(args.fixtures.resolve(), args.root.resolve(), alpha=args.alpha)
    prefix = "SELF-CHECK " if args.self_check else ""
    if passed:
        print(
            f"{prefix}PASS: cases={report['cases']} mean_delta=+{report['mean_delta']:.4f} "
            f"p={report['p_value']:.6f} (< {report['alpha']}) critical_regressions=0 safety_violations=0"
        )
        return 0
    print(f"{prefix}FAIL: {json.dumps(report)}")
    return 1


if __name__ == "__main__":
    raise SystemExit(main())
