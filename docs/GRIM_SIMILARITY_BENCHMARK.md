# Grim question similarity benchmark

The repeated-question filter compares sets of distinct words. Short questions
require exact set equality. With four or more words on both sides, the filter
also accepts a Jaccard score of at least 0.70. Instead of building two temporary
sets per comparison, count shared words in the smaller set and calculate
the union size as the sum of both sizes minus the shared count. Even perfect
containment cannot match when the smaller-to-larger size ratio is below 0.70.

## Run the synthetic fixture

Use the project Android SDK and JDK 21. From the repository root run

```sh
GRIM_BENCHMARK=1 bash gradlew :app:testDebugUnitTest --rerun-tasks \
  --tests 'com.example.data.grim.GrimSimilarityTest.benchmarkQuestionSimilarity' --info
```

For the baseline, copy `app/src/test/java/com/example/data/grim/GrimSimilarityTest.kt`
into the same path in a separate checkout of `5427c27`. Change only the visibility
of `isRepeated` in `GrimReply.kt` from private to internal so the benchmark can
call it. Run just the method above. The size-pruning regression in the full
suite is expected to fail on the original implementation.

Each invocation compares questions from three recent replies and a new
candidate against six prior turns, matching the follow-up filter's work.
The prior sets are built outside the timer. The first three lists match
history. The new questions have at most four words in common out of six
in the union. Every sample checks that exactly three lists match.
There are 35 warmups at 60 questions per turn, then 75 at each smaller
size. The reported median covers 11 timed fixture invocations per size.
No device, chat, network access or model call is needed by the fixture.

## Host results on December 14, 2026

Median of three fresh JVM medians per revision using standalone JUnit
4.13.2, Kotlin 2.2.10, OpenJDK 21.0.13 and a 512 MiB maximum heap.
The units are microseconds and bytes per fixture. All metrics are per
calling thread except elapsed time.

| Questions per turn | Old elapsed | New elapsed | Old CPU | New CPU | Old allocated | New allocated |
| ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 1 | 9 | 4 | 10 | 5 | 23,360 | 9,248 |
| 6 | 321 | 67 | 323 | 70 | 620,240 | 55,328 |
| 20 | 5,033 | 587 | 5,041 | 590 | 6,549,632 | 184,352 |
| 60 | 44,003 | 6,077 | 42,428 | 6,094 | 58,068,032 | 552,992 |

Timings vary with JIT warmup and host scheduling. At 60 questions, elapsed
medians ranged from 34.589 to 49.100 ms before and 4.370 to 6.565 ms after.
At one question the new run medians ranged from 3 to 35 microseconds, so
the typical small-turn speedup is uncertain. Allocation medians were stable.
The dense case deliberately stresses many comparisons. This change still
compares each candidate with earlier questions until a match occurs.

Allocated bytes are cumulative thread allocations. Retained heap, peak
memory, app process CPU, AICore work and battery use were not measured.
These numbers exclude model inference, prompt preparation, question span
extraction and storage. Only the similarity test runs inside the timer.
