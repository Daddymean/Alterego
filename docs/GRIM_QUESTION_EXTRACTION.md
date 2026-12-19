# Grim question extraction on December 19, 2026

The parent, `4377302`, already bounds regular expression work and normalizes
the previous answers once per follow-up. In a local probe of the long scripted
repair case from #33, preparing prior questions took 532 µs of a 1,435 µs
turn. Finding questions also runs when filtering recent answers for echoes.

A question ends in one or more ASCII question marks. Use indexOf to find
each run and walk back only to the last period, exclamation mark, CR, LF,
previous run or beginning. Ignore empty prefixes. The two walks visit each
character a bounded number of times. Ranges are UTF-16 offsets with an
exclusive end. The same scanner handles history, candidates and repairs.
Only allocate the output builder when deleting the first matching span.

## Reproduce

With JDK 21 and the project Android SDK run

```sh
GRIM_BENCHMARK=1 bash gradlew :app:testDebugUnitTest --rerun-tasks \
  --tests 'com.example.data.grim.GrimFollowUpBenchmarkTest' \
  --tests 'com.example.data.grim.GrimQuestionScanTest' --info
```

The scan microbenchmark compares the parent regex with the new scanner in
one JVM. For end-to-end comparisons, copy only the revised
`app/src/test/java/com/example/data/grim/GrimFollowUpBenchmarkTest.kt` to a
separate checkout of `4377302`. Run just that class on both revisions and
alternate their order over five pairs. Compare medians for each label.
Leave GRIM_BENCHMARK unset for ordinary regression tests.

The extraction test uses a fixed short, distinct question and six prior
replies with a question first, last or absent. The direct request excludes
follow-up echo checks. The [echo fixture](GRIM_ECHO_BENCHMARK.md) also
checks repairs and the [dense fixture](GRIM_SIMILARITY_BENCHMARK.md)
exercises many questions. Each timed turn checks output and generation
behavior. No real model calls or saved conversations are used.

## Host results

Medians of five fresh JVM medians per revision. Each case measures 51 turns
after 100 warmups (200 for 60 questions, 80 for other question counts).
OpenJDK 21, 512 MiB maximum heap, Kotlin 2.2.10 and JUnit 4. The host harness
removed Robolectric annotations, stubbed the Android process CPU clock and
included the exchange data class and limits and well-formed text truncation
without storage. Timing and allocation used independent JVM counters.
Gradle, ART and device results may differ.

| Scripted turn | Elapsed µs before → after | Thread CPU µs before → after | Thread bytes allocated before → after |
|---|---:|---:|---:|
| 2,400 chars, question last | 318 → 41 | 319 → 42 | 35,968 → 31,160 |
| 4,600 chars, question first | 572 → 34 | 573 → 35 | 35,968 → 31,160 |
| 4,600 chars, question last | 626 → 32 | 627 → 33 | 35,968 → 31,160 |
| 4,600 chars, no prior question | 20 → 29 | 20 → 29 | 24,504 → 24,512 |
| 4,600 chars, filtered with repair | 1,494 → 435 | 1,496 → 436 | 358,456 → 352,464 |
| 4,600 chars, exact copy with repair | 1,380 → 484 | 1,382 → 485 | 330,136 → 324,360 |
| 1,200 chars, statement | 195 → 222 | 196 → 223 | 100,128 → 98,448 |
| 60 questions per turn, 60 new | 774 → 725 | 775 → 726 | 747,864 → 553,232 |
| 60 questions per turn, no new question | 127 → 214 | 128 → 215 | 201,200 → 139,064 |

The long filtered case ranged from 1,413–1,647 µs before and 408–479 µs
after. The dense statement control regressed (121–148 to 137–298 µs)
despite lower allocations. The no-prior-question control also slowed down.
Timing varies with warmup and host load. No wall-clock threshold gates CI.
These are allocation totals, not peak or retained memory. No inference time,
device workload frequency, answer quality or battery consumption was measured.
