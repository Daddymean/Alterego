# Paired benchmark evaluation gate

A development-only, standard-library Python tool. This is a deliberately narrow
extraction of the paired sign-flip concept in the experimental
`antigravity/reflex-cortex-fusion` branch (commit
`ad763ff0d49771bd1fd5e93ea964ca3c8674de71`). It replaces that branch's
pre-filled baseline/candidate scores with mandatory per-run measurements.
No app code, on-device worker, permissions, dependency, or merge automation is added.

## Capture measurements before evaluating

Choose a single metric, direction, unit, cases and critical flags **before**
running either revision. Capture raw repeated samples using the same benchmark
protocol, device/host, toolchain, model (if applicable), warmup, power conditions,
and sample count. Make SHA-256 fingerprints of the frozen suite/protocol and
environment description. Keep run artifacts and identify each run in a separate
manifest. Use synthetic workloads; don't include prompts, notes, identifiers, or
private device data. Measurements for unlike devices or protocols are not comparable.

Each UTF-8 JSON manifest has these fields (illustrative shape, not measured data):

```json
{
  "schema": 1,
  "commit": "<40 lowercase hex characters>",
  "suite_sha256": "<64 lowercase hex characters>",
  "environment_sha256": "<64 lowercase hex characters>",
  "run_id": "unique-run-id",
  "metric": "elapsed",
  "unit": "us",
  "direction": "lower",
  "cases": [
    {"id": "direct-reply", "critical": true, "samples": [100, 101, 99]}
  ]
}
```

Use one case per independent paired workload; do not treat repeated timings of
one case as independent cases. Each case needs 3–100 nonnegative finite samples
and identical sample count in both revisions. Both files need the same IDs,
critical designations, suite and environment hashes, metric, unit and direction.
The gate rejects duplicate IDs and JSON fields, missing cases, incompatible
manifests, invalid samples and mismatched expected revisions. Compare different
full revisions and different run IDs. No default manifest or synthetic scores
are provided to the CLI.

```sh
python3 tools/eval-gate/paired_eval_gate.py \
  --baseline baseline.json --candidate candidate.json \
  --baseline-sha "$BASE_SHA" --candidate-sha "$CANDIDATE_SHA"
```

Exit 0: positive mean paired median improvement, one-sided sign-flip p-value
strictly below 0.05, and no critical case median regression. Exit 1: valid but
doesn't meet the gate. Exit 2: invalid/unavailable input. Exact enumeration is
used for at most 14 nonzero paired differences, otherwise 10,000 fixed-seed
Monte Carlo permutations with the plus-one correction. Output is JSON and
includes hashes of the supplied manifests and per-case medians.

## What this does _not_ prove

This tool compares supplied data; it does not execute the product, authenticate
the measurements, confirm the environment fingerprints, validate the source
revision, or establish any safety/privacy property. Retain and independently
review actual CI artifacts and exact checked-out revisions. The sign-flip
test assumes case-level independence/exchangeability under the null; design a
valid suite before collecting results. This is one predeclared metric, not a
multiple-comparison correction. Critical medians use zero tolerance; noisy
metrics may need a better measurement protocol rather than relaxed thresholds.
Synthetic unit tests verify gate behavior only, not Grim performance.
Even a passing report is not permission to merge or deploy. Existing CI,
privacy, device validation, and independent review gates remain separate.

Run the gate tests:

```sh
python3 -m unittest discover -s tools/eval-gate -p 'test_*.py' -v
```
