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

## Whitespace normalization on December 21, 2026

In a separate instrumented run on `fe093a3`, the long filtered case spent
537 µs of 637 µs in nine calls to `GrimResponsePolicy.normalized`. Replacing
every whitespace run with one space rebuilds even single-spaced prose. The
new code uses the same platform regex and allocates a builder only when a
match needs changing. Trimming, whole-string lowercasing with Locale.ROOT,
word order, punctuation and echo decisions stay the same.

### Reproduce the comparison

Run both methods below with JDK 21 and the Android SDK. Copy only the
updated `app/src/test/java/com/example/data/grim/GrimFollowUpBenchmarkTest.kt`
to a separate working tree at `fe093a3` for the baseline.

```sh
GRIM_BENCHMARK=1 bash gradlew :app:testDebugUnitTest --rerun-tasks \
  --tests 'com.example.data.grim.GrimFollowUpBenchmarkTest.benchmarkEchoWhitespace' \
  --tests 'com.example.data.grim.GrimFollowUpBenchmarkTest.benchmarkEchoChecks' --info
```

The new method scripts a follow-up, a recycled question and one successful
repair. The prose settings are 240, 1,200 and 4,600 characters. After
substitutions each body is capped at the setting plus five, before adding
the identifier, punctuation and question. The cases cover ordinary spaces,
tabs and repeated spaces, mixed scripts, a final line break before another
word and an unbroken body. The last case still has spaces in the label and
question. The original filtered fixture above provides a cross-check.

### Results

Median of five JVM medians per revision with interleaved order. The same
standalone setup as above used OpenJDK 21 with `-Xbatch -XX:CICompilerCount=2
-Xmx512m` to reduce background compilation variability. Each JVM ran the
whitespace method first (250 warmups per case), then the original echo method
(100 warmups per case), with 51 timed turns per case. The synthetic host
measurements include the full reply logic with scripted generation.
Gradle/Robolectric and Android timings may differ.

| Case | Prose | Elapsed µs before → after | Thread CPU µs before → after | Thread bytes allocated before → after |
|---|---:|---:|---:|---:|
| Filtered | 240 | 30 → 27 | 30 → 27 | 51,176 → 42,512 |
| Filtered | 1,200 | 111 → 89 | 111 → 90 | 131,176 → 77,152 |
| Filtered | 2,400 | 226 → 168 | 226 → 169 | 212,088 → 105,648 |
| Filtered | 4,600 | 414 → 312 | 415 → 313 | 352,280 → 142,984 |
| Direct | 4,600 | 9 → 9 | 9 → 9 | 24,152 → 24,152 |
| Single | 4,600 | 690 → 363 | 597 → 364 | 352,584 → 143,288 |
| Mixed | 4,600 | 403 → 356 | 378 → 361 | 266,840 → 224,496 |
| Unicode | 4,600 | 759 → 474 | 693 → 474 | 715,496 → 298,488 |
| Late break | 4,600 | 387 → 320 | 388 → 320 | 352,760 → 227,328 |
| Unbroken body | 4,600 | 198 → 219 | 199 → 219 | 264,328 → 143,320 |

The long filtered elapsed medians ranged from 387–546 µs before and 293–407 µs
after. Timing was sensitive to warmup and host load, especially for the first
cases. The unbroken body was slower despite lower allocation traffic. The
tests compare results against the previous expression, including ASCII
controls, Unicode separators, case folding and long nearly unchanged strings.
No timing threshold gates CI. This does not estimate retained memory,
battery use, model quality or real conversation latency.

## ASCII whitespace runs on December 22, 2026

With both #38 and #39 on main, a timing probe on `8647d9e` measured
205 µs in `GrimResponsePolicy.normalized` during a 246 µs long filtered
turn. Trimming and finding or collapsing whitespace took 168 µs of that.
The same probe on the candidate measured 76 µs in normalization, including
46 µs in spacing, out of 109 µs. These separate instrumented runs are
useful for locating work. The table below uses uninstrumented production code.

For trimmed ASCII text, walk runs of space and code points 9 through 13
directly, including repeated spaces, tabs and line breaks. Keep the lazy
builder from #39. If any non-ASCII character is present, the original regex
handles the entire text so runs can cross script and separator boundaries.
Both paths still lowercase the whole result with Locale.ROOT. The policy
compares temporary keys only. It never rewrites the actual answer.

### Reproduction and limits

Use the two Gradle methods in the December 21 section. For the baseline,
copy only the new `GrimFollowUpBenchmarkTest.kt` into a separate checkout
of `8647d9e`. The whitespace fixture adds an 80-character setting, numbered
checklists with indentation and blank lines, and a checklist ending in
“café” to exercise the fallback after a long ASCII prefix. These are
synthetic workloads. No chats, model calls or device statistics are inputs.

Five fresh JVMs per revision using the standalone JDK 21 setup above.
The run order was AB, BA, AB, BA, BA with A as main. Each JVM ran
`benchmarkEchoWhitespace` before `benchmarkEchoChecks`. Each cell is the
median of five medians, each from 51 measured scripted turns after 250
warmups for whitespace or 100 for the earlier echo cases.

| Case | Prose | Elapsed µs before → after | Thread CPU µs before → after | Thread bytes allocated before → after |
|---|---:|---:|---:|---:|
| Filtered | 240 | 26 → 19 | 27 → 19 | 42,536 → 40,664 |
| Filtered | 1,200 | 90 → 55 | 91 → 55 | 77,176 → 75,304 |
| Filtered | 2,400 | 182 → 98 | 184 → 99 | 105,672 → 103,800 |
| Filtered | 4,600 | 332 → 175 | 334 → 177 | 143,008 → 141,136 |
| Direct | 4,600 | 9 → 9 | 9 → 9 | 24,152 → 24,152 |
| Checklist | 80 | 14 → 11 | 14 → 11 | 35,184 → 33,312 |
| Checklist | 1,200 | 93 → 57 | 94 → 57 | 99,200 → 97,328 |
| Checklist | 4,600 | 410 → 179 | 411 → 180 | 222,944 → 221,072 |
| Mixed spaces and tabs | 4,600 | 744 → 577 | 577 → 509 | 224,488 → 222,616 |
| Mixed scripts | 80 | 17 → 18 | 17 → 18 | 52,568 → 52,568 |
| Mixed scripts | 1,200 | 116 → 129 | 116 → 130 | 149,072 → 149,072 |
| Mixed scripts | 4,600 | 552 → 672 | 548 → 627 | 298,480 → 298,480 |
| Late Unicode | 1,200 | 89 → 96 | 89 → 97 | 99,200 → 99,200 |
| Late Unicode | 4,600 | 379 → 360 | 380 → 361 | 222,944 → 222,944 |

The 4,600-character filtered elapsed medians ranged from 297–716 µs before
and 162–180 µs after. Mixed scripts slowed down, with ranges of 432–813
and 507–793 µs. The extra ASCII check can add work on the fallback path.
Host load and compilation affected timings, particularly early cases.
The bytes count allocation traffic only. Peak and retained memory, battery,
Android runtime performance, model quality and real usage frequency remain
unmeasured.
