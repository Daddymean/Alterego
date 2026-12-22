# Grim question similarity benchmark

The repeated-question filter compares sets of distinct words. Short questions
require exact set equality. With four or more words on both sides, the filter
also accepts a Jaccard score of at least 0.70. Instead of building two temporary
sets per comparison, count shared words in the smaller set and calculate
the union size as the sum of both sizes minus the shared count. Even perfect
containment cannot match when the smaller-to-larger size ratio is below 0.70.

## Dense question matching, December 20, 2026

After #34, comparing candidate questions to six prior replies still dominated
the dense fixture. At 60 questions per reply, a complete miss can visit
21,600 pairs. The new filter computes a 64-bit mask of the distinct words
in each question when a response contains multiple question marks and the
history has at least 16 questions. It is local to that filtering pass.

Every bit present in exactly one mask requires at least one unshared word.
For total word-set size S and symmetric difference D, the Jaccard ratio is
(S − D)/(S + D). A match at 0.70 requires 17D ≤ 3S. Reject only when even
the lower bound on D from counting differing bits violates this inequality.
A collision can hide differences. The exact comparator decides all survivors,
including short questions. Keep this bound in sync with the 0.70 threshold.

### Reproduce the full scripted turn

With JDK 21 and the project Android SDK, use the following command. To test
the parent, copy just the revised `app/src/test/java/com/example/data/grim/GrimFollowUpBenchmarkTest.kt`
into a separate checkout of `fe093a3` and run the same method.

```sh
GRIM_BENCHMARK=1 bash gradlew :app:testDebugUnitTest --rerun-tasks \
  --tests 'com.example.data.grim.GrimFollowUpBenchmarkTest.benchmarkDenseSimilarity' --info
```

Each of six replies has N questions. Five and six use N new questions with
five or six distinct words respectively. Single uses one new question.
Repeat reuses the first turn's questions and asserts that repair takes place.
Each timed invocation includes preparation, comparison and scripted generation.
Output and call counts are checked. No model, conversations or device input.

### Host measurements

Medians of five fresh JVM medians per revision, interleaving revisions. There
are 51 samples after 1,000 warmups at N ≥ 20 or 300 for smaller fixtures.
OpenJDK 21, Kotlin 2.2.10, JUnit 4 and a 512 MiB heap limit. The standalone
harness used the benchmark method without Robolectric annotations, a stub
Android process CPU clock, JVM JSON, the exchange definition and the production
truncation helper. The CPU and allocation counters are independent JVM thread
counters. Results on Gradle or ART may differ.

| Case | N | Elapsed µs before → after | Thread CPU µs before → after | Thread bytes allocated before → after |
|---|---:|---:|---:|---:|
| Five | 60 | 680 → 349 | 683 → 351 | 552,440 → 564,928 |
| Six | 60 | 1,377 → 385 | 1,381 → 392 | 592,808 → 604,368 |
| Single | 60 | 230 → 249 | 233 → 251 | 487,656 → 487,680 |
| Repeat | 60 | 314 → 298 | 317 → 302 | 566,464 → 578,024 |
| Five | 20 | 123 → 99 | 124 → 99 | 202,816 → 206,464 |
| Six | 20 | 216 → 109 | 217 → 109 | 215,000 → 219,112 |
| Single | 20 | 78 → 80 | 79 → 81 | 180,440 → 180,616 |
| Repeat | 20 | 94 → 96 | 95 → 97 | 211,704 → 215,584 |
| Five | 3 | 18 → 18 | 18 → 18 | 40,040 → 40,648 |
| Five | 1 | 8 → 8 | 8 → 9 | 21,360 → 21,376 |

At N = 60 the six-word elapsed medians ranged from 1,309–1,448 µs before
and 385–396 µs after. Single skipped mask preparation but still regressed,
with ranges of 213–250 and 227–535 µs. Mask preparation costs temporary
allocations and may be wasted on early matches or heavily overlapping masks.
Allocation totals do not measure retained or peak heap. No device inference,
battery use or workload frequency was measured.

## Run the synthetic fixture

For the historical comparisons below use the tests from `fe093a3` when
copying files to older checkouts. The current isolated microbenchmark
prepares the history masks outside its timer.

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
candidate against six prior turns, matching the work before the history shortcut. This isolates the similarity
rule. For current end-to-end follow-up filtering see the fixture below.
The prior sets are built outside the timer. The first three lists match
history. The new questions have at most four words in common out of six
in the union. Every sample checks that exactly three lists match.
The December 14 run used 35 warmups at 60 questions per turn and 75 at
each smaller size, taking the median of 11 samples. The December 17
extension below uses more warmups and samples.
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

## Follow-up reply benchmark, December 15, 2026

`GrimFollowUpBenchmarkTest` runs the real `generateGrimReply` with synthetic
history and a fixed in-memory answer. Six earlier replies contain N questions
each. The new reply is either a statement or a statement plus N new questions.
Every iteration checks that the text survives without a repair.

```sh
GRIM_BENCHMARK=1 bash gradlew :app:testDebugUnitTest --rerun-tasks \
  --tests 'com.example.data.grim.GrimFollowUpBenchmarkTest' --info
```

For the original version, copy just this new test into the same test package
in a separate checkout of `b41b69e`. The Gradle version runs under Robolectric.
The numbers below used standalone JUnit 4.13.2, OpenJDK 21.0.13, Kotlin 2.2.10,
a 512 MiB maximum heap, JVM JSON and a stub Android process clock. The
benchmark reads the host thread counters independently. Run each revision in
three fresh JVMs. Each row reports the median of three medians, 51 samples
per case after 200 warmups at N = 60 or 80 at smaller sizes. Times are
microseconds per reply. Bytes are cumulative allocations on the calling thread.

| N | New questions | Elapsed before | After | Thread CPU before | After | Bytes before | After |
| ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 0 | 0 | 9 | 8 | 9 | 8 | 12,952 | 12,944 |
| 1 | 0 | 25 | 12 | 26 | 12 | 44,024 | 19,464 |
| 1 | 1 | 25 | 24 | 25 | 24 | 47,536 | 41,408 |
| 6 | 0 | 89 | 27 | 90 | 27 | 175,088 | 40,848 |
| 6 | 6 | 107 | 82 | 107 | 82 | 193,952 | 157,464 |
| 20 | 0 | 619 | 67 | 644 | 68 | 534,392 | 93,104 |
| 20 | 20 | 679 | 414 | 682 | 416 | 597,240 | 475,744 |
| 60 | 0 | 3,512 | 461 | 3,519 | 464 | 1,548,448 | 228,640 |
| 60 | 60 | 4,447 | 1,895 | 4,452 | 1,900 | 1,717,576 | 1,353,200 |

The last three answers used for echo detection are inside the six-turn
question window. Their word-bearing questions necessarily match themselves.
Filtering these answers directly avoids comparisons and can leave the history
word sets unbuilt when the new reply has no questions. New or repaired
questions still need the full policy.

JVM warmup and scheduling matter. For the 60/60 case the three elapsed
medians ranged from 4,220 to 5,314 microseconds before and 1,778 to 4,027
after. A preliminary shorter warmup produced overlapping timings and a
slower median in this case. Small differences such as 25 versus 24
microseconds are inconclusive. Dense lists are stress tests. No device
traffic, inference, storage, UI, retained heap or battery use is measured.

## Question word extraction, December 16, 2026

Run the follow-up command above on this revision and on `2cbea87` with the
updated `GrimFollowUpBenchmarkTest.kt` copied into the same test package.
Use the same JDK and heap settings for both. The added case asks one new
mixed-script question after each of six turns containing N questions.
This exercises history preparation without also adding N fresh comparisons.

A separate probe on the parent revision found that at N = 6, extracting
word sets accounted for 81,264 of the 96,888 bytes allocated while preparing
history. The full new-question comparison becomes CPU-heavy at N = 60.
This change targets the word extraction used on both sides. It runs one
local matcher per question against the same lowercased text and collects
distinct tokens in encounter order. The regex, six-turn window, similarity
threshold and retry rules are unchanged.

The table compares medians of five fresh JVM medians per revision, alternating
the execution order. It uses the same standalone setup and 51 samples per case
as the December 15 experiment. Each row measures a scripted generateGrimReply
call. Elapsed and calling-thread CPU times are in microseconds. The last two
columns show cumulative bytes allocated on that thread.

| N | New questions | Elapsed before | After | CPU before | After | Bytes before | After |
| ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 1 | 1 | 40 | 21 | 40 | 22 | 41,440 | 31,896 |
| 6 | 0 | 27 | 28 | 27 | 28 | 40,920 | 41,928 |
| 6 | 1 | 71 | 62 | 72 | 62 | 145,048 | 93,392 |
| 6 | 6 | 84 | 73 | 84 | 74 | 157,560 | 99,992 |
| 20 | 1 | 228 | 163 | 229 | 163 | 421,360 | 255,464 |
| 20 | 20 | 377 | 311 | 378 | 313 | 475,840 | 285,552 |
| 60 | 1 | 698 | 587 | 701 | 589 | 1,198,272 | 691,960 |
| 60 | 60 | 2,886 | 1,396 | 2,926 | 1,393 | 2,046,320 | 765,056 |

At 60/60 the five elapsed medians ranged from 1,801 to 3,013 µs before
and 1,332 to 1,470 µs after. At 6/1 the ranges overlapped (67–129 and
61–127 µs). Statement-only replies bypass this code and the small changes
in that control illustrate JVM variability. JIT decisions and run order
can also change allocation counts across experiments. Compare within a
single experiment. These results do not establish real device latency,
retained or peak memory, battery use or inference performance.

## Small word sets, December 17, 2026

The six-turn question filter in `isRepeated` accounted for the largest
measured CPU cost in the dense scripted follow-up. A separate host probe
measured about 0.93 ms of thread CPU for comparing 60 new questions to 360
earlier ones and 0.40 ms for extracting and preparing that history.

When the smaller set has four or five distinct words, missing even one
means the overlap is at most four and the union contains at least two
more words than the overlap. The score therefore cannot exceed 4/6.
After the existing size check, full containment is necessary and sufficient
for the 0.70 threshold. For six words a single miss can score 5/7, so the
general rule still applies. One to three words still require exact equality.

### Reproduce

Run the two Gradle commands above separately on this revision and on
`c5253c3` with the updated `GrimSimilarityTest.kt` copied over. Select only
the benchmark method on that earlier revision. The new regression that
counts membership checks fails there as expected.

The similarity benchmark keeps the original four-list fixture as `legacy`.
Two more fixtures use identical five-word sets and put a missing word
first (`early`) or last (`late`). The `general` fixture uses six words per set
with four in common. These three fixtures check N new questions against
6 × N prior sets and expect zero matches. Each size has 31 samples after
150 warmups at N = 60 or 75 at smaller sizes.

### Results

Median of five fresh JVM medians per revision, with execution order varied.
Same standalone JDK 21 setup and 512 MiB heap as above. The full scripted
follow-up uses 51 samples per case, a fixed reply, JVM JSON and a stub
Android process clock. Times are microseconds per invocation. Bytes are
cumulative calling-thread allocations.

| Fixture | N | Elapsed before | After | Thread CPU before | After | Bytes before | After |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| Full reply, N fresh questions | 1 | 21 | 25 | 22 | 25 | 31,704 | 31,896 |
| Full reply, N fresh questions | 6 | 72 | 66 | 73 | 67 | 99,992 | 99,992 |
| Full reply, N fresh questions | 20 | 305 | 227 | 306 | 227 | 285,552 | 285,552 |
| Full reply, N fresh questions | 60 | 1,347 | 804 | 1,350 | 806 | 764,096 | 782,992 |
| Legacy comparison | 60 | 3,526 | 1,143 | 3,532 | 1,145 | 216,992 | 193,952 |
| Early miss | 60 | 1,043 | 217 | 1,005 | 218 | 49,952 | 44,192 |
| Late miss | 60 | 1,030 | 878 | 1,033 | 889 | 49,952 | 44,192 |
| General | 60 | 1,042 | 939 | 1,045 | 940 | 55,200 | 49,472 |

The full 60-question elapsed medians ranged from 1,276 to 1,603 µs before
and 793 to 1,501 µs after. Late misses save little work. At N = 20 the
isolated late-miss median rose from 100 to 129 µs. Small-case changes can
be lost in host timing variation. The dense full reply allocated about
2.5% more bytes. This is a CPU optimization, with no claim about retained
heap, typical device latency, external inference CPU or battery use.
