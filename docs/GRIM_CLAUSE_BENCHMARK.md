# Grim clause cleanup benchmark

This fixture calls `GrimReplyCleanup.removeDuplicateClauses` on one sentence
with a repeated clause followed by an unfinished tail. It checks both the
removal and the exact remaining text. The zero-length tail is a completed
sentence control. Replies without the join phrase bypass this scan.

Use JDK 21 and the project Android SDK. Run from the repository root.

```sh
GRIM_BENCHMARK=1 bash gradlew :app:testDebugUnitTest --rerun-tasks \
  --tests 'com.example.data.grim.GrimClauseBenchmarkTest' --info
```

To compare against the original, copy only
`app/src/test/java/com/example/data/grim/GrimClauseBenchmarkTest.kt`
to the same path in a separate checkout of `473dff8` and run the command
there. Look for `median elapsedUs` in stdout or the test XML. The timing
test is opt-in. Regular tests compare original ranges and captured text,
exercise actual cleanup and limit character reads without a wall-clock gate.

## Host baseline on December 13, 2026

Standalone JUnit 4.13.2, Kotlin 2.2.10 and OpenJDK 21.0.13 with a 512 MiB
maximum heap. Each entry is the median of three fresh JVM run medians,
nine calls per size after warmup. All times are microseconds per cleanup.
The first control gets 100 warmups and each nonempty tail gets four.

| Tail characters | Old elapsed | New elapsed | Old thread CPU | New thread CPU |
| ---: | ---: | ---: | ---: | ---: |
| 0 | 61 | 94 | 63 | 98 |
| 600 | 2631 | 335 | 2637 | 322 |
| 1200 | 6326 | 324 | 6330 | 327 |
| 2400 | 25592 | 381 | 25605 | 384 |
| 4700 | 97924 | 775 | 97849 | 780 |

The old expression retried every suffix when a long body lacked a period.
Only the beginning of a line or a position after a delimiter can start a
leftmost match. The replacement checks those boundaries and never backtracks
through the body. The same capture feeds the original comparison logic.

The short control was slower in this sample. Host scheduling, JIT warmup and
the runtime regex engine affect absolute timings. These synthetic cases
measure neither typical reply latency nor how often unfinished text occurs.
They exclude generation, storage and UI. Thread CPU is distinct from app
process CPU. No device heap, battery or model quality data was collected.
