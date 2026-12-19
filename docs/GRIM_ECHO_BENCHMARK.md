# Grim follow-up echo checks

## Run the synthetic benchmark

With the project Android SDK and JDK 21, from the repository root run

```sh
GRIM_BENCHMARK=1 bash gradlew :app:testDebugUnitTest --rerun-tasks \
  --tests 'com.example.data.grim.GrimFollowUpBenchmarkTest' --info
```

For the baseline, copy only `app/src/test/java/com/example/data/grim/GrimFollowUpBenchmarkTest.kt`
from this change into a separate checkout of `a2de012`. Run the same command.
Alternate revisions and compare medians across multiple invocations on the
same host. Keep timing assertions out of CI.

Each echo fixture has six prior replies ending in the same question. The length
is the number of characters taken from repeated prose before trimming, adding a
lot identifier, punctuation and any question. The first three cases use “Go deeper”.

- **statement** gives a new answer with no question.
- **filtered** adds a recycled question to new prose and gets a fresh repair.
- **copy** repeats the first of three recent replies and gets a fresh repair.
- **direct** uses a separate request with up to 2,400 reply characters and skips echo checks.

Every turn checks the returned text and number of generation requests. The model
is scripted. There is no inference, saved chat, network or device input.

## Host results on December 18, 2026

Medians of five fresh JVM medians per revision, 100 warmups and 51 measured
turns per echo case. The host run used OpenJDK 21, a 512 MiB heap limit,
Kotlin 2.2.10 and JUnit 4 with the Robolectric annotations removed, the Android
process CPU clock stubbed and the same exchange fields and limits. The table
uses independent JVM thread counters. Gradle/Robolectric timing can differ.

| Prose | Case | Elapsed µs before → after | Thread CPU µs before → after | Thread bytes allocated before → after |
|---:|---|---:|---:|---:|
| 1200 | statement | 348 → 421 | 350 → 424 | 152,400 → 100,128 |
| 1200 | filtered | 688 → 513 | 690 → 524 | 227,728 → 138,040 |
| 1200 | copy | 414 → 411 | 414 → 413 | 137,864 → 130,376 |
| 1200 | direct | 16 → 14 | 17 → 15 | 24,336 → 24,336 |
| 240 | statement | 75 → 44 | 76 → 44 | 46,128 → 35,856 |
| 240 | filtered | 186 → 112 | 187 → 112 | 75,696 → 58,008 |
| 240 | copy | 145 → 94 | 146 → 96 | 57,688 → 56,200 |
| 240 | direct | 15 → 10 | 16 → 10 | 20,040 → 20,040 |
| 2400 | statement | 530 → 391 | 532 → 391 | 264,936 → 163,496 |
| 2400 | filtered | 1,134 → 999 | 1,135 → 997 | 392,840 → 218,864 |
| 2400 | copy | 789 → 771 | 790 → 772 | 218,688 → 204,176 |
| 2400 | direct | 13 → 12 | 13 → 12 | 24,336 → 24,336 |
| 4600 | statement | 951 → 615 | 953 → 615 | 468,704 → 271,952 |
| 4600 | filtered | 2,553 → 1,593 | 2,556 → 1,591 | 695,912 → 358,544 |
| 4600 | copy | 1,464 → 1,428 | 1,467 → 1,427 | 358,112 → 330,224 |
| 4600 | direct | 12 → 12 | 12 → 12 | 24,240 → 24,240 |

For the 4,600-character filtered case, elapsed medians ranged from 2,085–3,863 µs
before and 1,537–1,741 µs after. Smaller cases are noisy. At 1,200 characters
the statement median rose, with overlapping ranges of 320–533 and 314–546 µs.
The unchanged direct path also varied. The existing six-turn fixture with 60
questions per turn and 60 new questions took 812 → 776 µs elapsed.

## Why this case improved

The last three replies provide six raw and question-filtered comparisons here.
Previously the raw candidate, filtered candidate and repair each normalized
themselves and all six prior forms. Reusing the six keys for one turn cuts
21 normalizations to nine. When filtering leaves a new statement unchanged
there is only one candidate check, cutting 14 normalizations to seven.
A separate temporary timing probe around `GrimResponsePolicy.normalized`
on the long filtered fixture measured 868 µs of 1,899 µs before and 382 µs of
1,507 µs after in a warmed run. The table excludes that probe.

An early match used to short-circuit the history scan. Preparing all keys
can do extra work if both answers match early or a repair fails. Up to six
normalized strings can stay live through a repair. Allocated bytes measure
allocation traffic only. Peak and retained memory, battery, device latency,
model quality and typical usage remain unmeasured.
