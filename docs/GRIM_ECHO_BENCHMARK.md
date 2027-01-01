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

## Mixed-script follow-ups on December 23, 2026

At `90defd2`, one non-ASCII letter anywhere in a reply forced the entire
string back through the whitespace regex. In a separate timing probe of
the mixed-script case, `GrimResponsePolicy.normalized` took 420 of 472 µs,
including 317 µs for trimming and whitespace processing.

The revised guard accepts non-ASCII letters and digits in the direct
scanner because they cannot be whitespace. It still routes the whole
trimmed string to the original platform matcher for any other non-ASCII
UTF-16 unit, including separators, combining marks and surrogate pairs.
Whole-string lowercasing, punctuation, order and the answer itself stay
unchanged. The December 22 section describes the earlier guard.

### Reproduce the three-way comparison

Run both methods shown in the December 21 section. Copy only the latest
`GrimFollowUpBenchmarkTest.kt` to checkouts of `8647d9e` (main) and
`90defd2` (previous PR head). Use the same JDK and machine throughout.
The new labels case combines accents, Japanese characters, full-width digits
and ASCII tabs and spaces. The separator case includes a nonbreaking space.
Dense CJK uses an unbroken Japanese body. All responses are scripted.

The standalone host setup above ran `benchmarkEchoChecks` followed by
`benchmarkEchoWhitespace` in each fresh JVM, with 100 and 250 warmups
respectively and 51 measurements per case. For A (main), B (previous)
and C (revised), order was ABC, CAB, BCA, ACB, BAC. Each value below
is the median of five JVM medians, shown as **main → previous → revised**.

| Case | Prose | Elapsed µs | Thread CPU µs | Thread bytes allocated |
|---|---:|---:|---:|---:|
| Mixed scripts | 80 | 18 → 19 → 15 | 19 → 19 → 15 | 52,592 → 52,568 → 50,696 |
| Mixed scripts | 240 | 35 → 37 → 27 | 35 → 37 → 27 | 72,592 → 72,568 → 70,696 |
| Mixed scripts | 1,200 | 134 → 130 → 86 | 135 → 131 → 87 | 148,952 → 148,664 → 146,792 |
| Mixed scripts | 4,600 | 478 → 553 → 328 | 480 → 554 → 329 | 298,064 → 298,064 → 296,192 |
| Labels | 4,600 | 471 → 519 → 300 | 479 → 520 → 301 | 501,856 → 501,480 → 499,608 |
| Separator | 4,600 | 498 → 511 → 528 | 490 → 512 → 529 | 504,840 → 504,464 → 504,464 |
| Dense CJK | 4,600 | 475 → 471 → 487 | 464 → 472 → 488 | 297,904 → 297,528 → 295,656 |
| Checklist | 4,600 | 355 → 200 → 237 | 356 → 200 → 238 | 222,328 → 220,376 → 220,376 |
| Direct | 4,600 | 12 → 12 → 12 | 12 → 12 → 13 | 24,240 → 24,240 → 24,240 |

The long mixed-script elapsed medians ranged from 447–570 µs on main,
455–620 µs on the previous head and 301–356 µs on the revision. The long
separator and dense CJK cases regressed slightly, with overlapping ranges.
The ASCII checklist lost some of the prior gain. Checking character categories
can add work when letters are dense or a later character forces the regex.
Results depend on warmup, host load and text mix. These are host allocations,
not peak or retained memory. No model, battery or device measurements were used.

## Latin-1 separators on December 24, 2026

On `43614ab`, a single nonbreaking space sent the entire reply through
the whitespace regex. The new scanner builds a 256-entry Boolean table
once by matching that same regex against the Latin-1 range. The table
contains no reply data. The scanner handles runs as it reads the string.
For characters outside Latin-1 other than letters and digits, it switches
to the platform matcher for the remaining text. If a run is in progress, the matcher
starts at the beginning of that run so it still produces one space.
Whole-string trimming and lowercasing stay unchanged.

### Isolating the cost

A separate host probe timed `GrimResponsePolicy.normalized` across the
4,600-character scripted separator repair. For the spacing portion, time
from before trim until immediately before lowercasing. For normalization,
include lowercasing. Accumulate per turn, then take the median of 151
turns after 700 warmups. These measurements overlap. Do not add them.

| Elapsed per turn | Previous PR (`43614ab`) | Single pass |
|---|---:|---:|
| Trim and spacing | 254–287 µs | 117–125 µs |
| All normalization | 331–383 µs | 184–223 µs |
| Entire scripted turn | 388–450 µs | 239–295 µs |

These are ranges across four probe medians per version. Dense Japanese
prose showed a tradeoff in the same probe. Its normalization took
292–306 µs before and 335–372 µs after. The probe adds overhead and is
excluded from the regular benchmark and the app.

### Comparing whole turns

Use the same two benchmark methods and host setup described above. Copy
this revision's benchmark into checkouts of A (`8647d9e`) and B (`43614ab`).
C is this revision. The separator, nel and wideSeparator fixtures put U+00A0,
U+0085 and U+202F respectively between a tab and two spaces in mixed prose.
The last case exercises the full matcher. Each turn verifies both the answer
and the number of calls. The 4,600-character spacing fixtures now warm up
1,000 times to reduce variation observed at 250. Other spacing fixtures
use 250 warmups. Each JVM measures 51 turns per case.

[PR #42](https://github.com/Daddymean/Alterego/pull/42) tracks the comparison
**main → previous PR → revised PR** using the median of
five fresh JVM medians in order ABC, CAB, BCA, ACB, BAC. The host used
`-Xbatch -XX:CICompilerCount=2 -Xmx512m` with both methods in each JVM.
Thread allocations exclude the retained table and its initialization.
They do not measure peak or retained memory. These scripted host timings
cannot establish on-device usage frequency, inference quality or battery cost.

## General Punctuation on December 25, 2026

At `cc786dc` a narrow no-break space (U+202F) sent the remaining text
through the platform matcher. In the initial 4,600-character probe,
`GrimResponsePolicy.normalized` took 309–349 µs of 361–407 µs per turn.
The trim and spacing portion took 240–267 µs. With the General Punctuation
block (U+2000–U+206F) classified once by the same platform regex, those
ranges were 162–167 µs for normalization, 207–221 µs for the turn and
94–95 µs for spacing. These are four probe medians per revision using the
December 24 timing method. Spacing is included in normalization.
These probe numbers describe the first implementation (`9b65efe`).
It slowed long plain prose, so the final version checks the second table
only where the previous code would have invoked the matcher. Compare
the final head against main using the protocol below.

The extra 112 Boolean entries retain no message text. Unknown punctuation
outside the two tables still goes through the matcher with any pending
run. Regressions check both edges, separators, zero-width characters,
emoji and adjacent runs. The answer itself is never normalized for display.

### Reproduce the paired host comparison

Use the December 24 host setup, copying this revision's benchmark source
into a checkout of `cc786dcb7359951f89581dbfcb4fd856752f24f5` for A.
Run `benchmarkEchoChecks` and then `benchmarkEchoWhitespace` per fresh
JVM. Alternate A and this revision (B) in order AB, BA, AB, BA, AB.
Each sample is a median over 51 calls after warmup. The Gradle command at
the top of this file also exercises these fixtures under Robolectric.

For the paired tool in `tools/eval-gate`, compare elapsed microseconds
(lower is better) at the 4,600 setting. Use direct and wideSeparator as
critical cases. Also include single, checklist, labels, denseCjk, quotation,
ledger, sections and dimensions. These cover ordinary prose, Japanese text,
curly quotes, em dashes, Unicode line and paragraph breaks and thin spaces.
The lateFallback diagnostic combines U+202F with U+3000. Keep the other
lengths and variants out of the statistical test. Related workloads share
a runtime and code paths, so the sign-flip result is exploratory.

Report thread CPU and allocated bytes separately. Initialization, peak
heap, retained memory, model quality, frequency on devices and battery
consumption are outside this benchmark.

## Distinct openings on December 26, 2026

On `6ec6998`, the dense Japanese fixture with differing lot numbers spent
338–351 µs of a 406–414 µs scripted repair normalizing echo keys in two
instrumented host runs. This is a measurement of that synthetic workload.
It says nothing about how often such replies occur on a phone.

The policy can rule out a copy when two aligned printable ASCII characters
differ even after lowercasing. It checks up to 32 characters, stopping at
control characters, non-ASCII text or a space mismatch because normalization
may realign the strings. Identical openings and ambiguous cases still use
the original full comparison. Normalized history keys are computed on demand
and reused only inside the current turn. The original strings stay in the
turn-local snapshot. No prompts or generated output are edited.

### Control the opening and run order

Most existing spacing fixtures start with a different lot number on each
answer. This makes early rejection possible even for a Japanese body.
To separate that effect from general Unicode performance, `nativeCjk` starts
in Japanese with the identifier at the end, `sharedStart` moves the label
after identical English prose, and `varied` starts with different verbs.

For isolated measurements run each case in a separate test worker. For
example, run the following from the repository root.

```sh
for kind in single denseCjk nativeCjk sharedStart varied; do
  GRIM_BENCHMARK=1 GRIM_SPACING_CASE="$kind" \
    bash gradlew --no-daemon :app:testDebugUnitTest --rerun-tasks \
    --tests 'com.example.data.grim.GrimFollowUpBenchmarkTest.benchmarkEchoWhitespace' --info
done
```

The selected case runs at 4,600 first with 5,000 warmups to reduce compiler
noise. Other lengths keep 250 warmups. An unknown case fails the test.
Use the same benchmark source on both revisions. Isolated timings and
whole-suite timings are different experiments and should be reported separately.

### Paired whole-suite protocol

Use the December 24 host setup without the selector. Compare A
(`6ec699890c4e0a2e8111611245f51fe4f0b70af2`) and B (this change) in order
AB, BA, AB, BA, AB. Run `benchmarkEchoChecks` then `benchmarkEchoWhitespace`
in each fresh JVM. Use the median of 51 turns as one sample per workload
per JVM. For the paired evaluation tool compare elapsed µs at the 4,600
setting, lower is better. Critical cases are direct and single. Also use
copy, denseCjk, nativeCjk, sharedStart, varied, checklist, wideSeparator,
quotation, ledger and dimensions. Keep all other cases diagnostic.

Several fixtures share code paths and headers, so the sign-flip result is
exploratory. Report both matching and differing openings, including any
slowdowns. Thread CPU and allocation counters are descriptive. Allocations
exclude retained memory and cannot establish peak heap, device energy or
model answer quality.

## Different endings and direct controls on December 27, 2026

On `464584a`, the nativeCjk fixture spent 247–305 µs in
`GrimResponsePolicy.normalized` during a 312–353 µs scripted turn.
The replies share a Japanese opening but end with distinct ASCII digits.
The updated policy checks the last 32 characters only if the opening is
inconclusive. Both scans accept printable ASCII plus Unicode Other Letter (Lo) and
Other Punctuation (Po). This includes Han, kana and the ideographic full
stop. A difference between aligned non-space characters that survives
lowercasing rules out equality. A space mismatch or any unsupported
character stops that scan. When neither edge proves a difference the
full normalization and comparison still run.

In the first version, this fixture needed no normalized keys and took 35–42 µs
in the probe. These are ranges of four host probe medians per revision
using the December 24 timing method. They do not predict a speedup for all
Japanese text. The new closing case varies the final English verb,
middleOnly moves the identifier between identical stretches of prose and
japaneseEnd changes a Han character immediately before the full stop.
When the only difference is in the middle, the full comparison still runs.
Removing a repeated question also creates pairs with different punctuation,
which can independently save work.

The ASCII-only version (`a163e9a`) failed the paired gate (p = 0.3125).
The japaneseEnd control took 578 → 769 µs. That result motivated the
Lo and Po checks. The same workloads and critical flags apply to the
revision. Treat the comparison as exploratory because it reuses the suite.

### Reproduce the comparison

Copy the new benchmark into a checkout of main at
`464584a320da62085d3d8e7c78a0664d5335535c` for A and use the candidate for B.
Use the December 26 whole-suite protocol, retaining both critical cases
(direct and single) and all ten other cases. Include closing, middleOnly
and japaneseEnd once each at 4,600. Gate elapsed µs, lower is better.
Keep the original in-suite direct control at 100 warmups. The paired
result is exploratory because some workloads share code paths and inputs.

### Check direct replies separately

Run this test method alone to separate it from earlier echo work.

```sh
GRIM_BENCHMARK=1 bash gradlew --no-daemon :app:testDebugUnitTest --rerun-tasks \
  --tests 'com.example.data.grim.GrimFollowUpBenchmarkTest.benchmarkDirectControl' --info
```

The direct request bypasses echo checks. It uses the same six turns and
2,400-character candidate as the in-suite 4,600 setting. The early sample
follows 100 warmups, then the warmed sample follows another 5,000. Each
reports the median of 51 turns and checks that exactly one generation
request returns the scripted answer. Neither measures cold app startup.

For the standalone JVM diagnostic, run the direct method in a fresh
process. In another fresh process, call benchmarkEchoChecks three times
and compare the direct medians at 4,600 across passes. Use five processes
per diagnostic per revision. Keep these results separate from the paired
gate, including when the timings disagree. Thread allocations do not
measure peak or retained heap. No inference or device energy is measured.

## Ideographic full stop on December 28, 2026

On `a154a85`, the question scanner walked backward past the ideographic
full stop (。) before an ASCII question. It could tokenize a whole statement
as part of that question and remove the statement along with it. In the
japaneseEnd fixture, preparing prior question tokens took 241–300 µs out
of 537–570 µs per scripted turn. Replacing just the last ideographic full
stop with an ASCII period reduced preparation to 3 µs in the same probe.

The scanner now stops at U+3002 in addition to its existing boundaries.
Only the clause after the stop participates in question matching. This
can change the decision to repair when the same short question follows
different statements, or when two distinct questions follow similar
statements. Full-width question marks are still ordinary text. There is
no change to the similarity threshold, retry limit or generation budget.

The same probe measured 2 µs preparing history in 43–54 µs per turn after
the change. Ranges cover two medians of 151 measured turns following 700
warmups. Preparation includes the six-turn question scan and word sets
inside the lazy prior block. It overlaps the candidate check. The probe
is separate from both app code and the uninstrumented benchmark.

### Run the history comparison

Copy this revision's GrimFollowUpBenchmarkTest.kt into a checkout of
`a154a853a9b30ae538c3fb77e0ec22b787400a97` for the baseline. Use identical
toolchains and run this on each revision.

```sh
GRIM_BENCHMARK=1 bash gradlew --no-daemon :app:testDebugUnitTest --rerun-tasks \
  --tests 'com.example.data.grim.GrimFollowUpBenchmarkTest.benchmarkQuestionBoundaries' --info
```

The direct request contains a fresh question. Every turn checks that it
returns the exact reply after one generation. The six cases use a matched
pair of long Japanese bodies with different stops, a mixed catalog, a
single short history, several questions per turn and a no-question control.
Each uses 500 warmups and 51 measured turns. This includes context building
but skips follow-up echo checks.

For the paired JVM comparison use the December 27 procedure with all
15 existing cases and append benchmarkQuestionBoundaries in the same
process. Add its six cases once each. Keep direct and single critical.
Measure elapsed µs, lower is better. Report thread CPU and allocated
bytes separately. Several inputs are related so the gate is exploratory.
Keep the standalone direct diagnostic separate. No inference, peak heap,
device battery or workload frequency is measured.

## Dense question preparation on December 29, 2026

On `d148a7ca70bfe3eed9e75d326a6efeb3c749858d`, a synthetic follow-up with
six turns of 60 six-word questions and 60 new questions spent 178 µs
building the prior word sets and 102 µs checking candidates in a 403 µs
turn. With direct scanning of lowercase ASCII runs those measurements
were 107 µs, 92 µs and 334 µs. These are diagnostic host JVM medians
of 251 turns after 1,000 warmups. The first interval covers the lazy
prior list in generateGrimReply, including scanning and tokenization.
The second sums isRepeated calls. Timers add overhead.

Use this revision's GrimFollowUpBenchmarkTest.kt on both revisions.
Run the same command in each checkout with identical toolchains.

```sh
GRIM_BENCHMARK=1 bash gradlew --no-daemon :app:testDebugUnitTest --rerun-tasks \
  --tests 'com.example.data.grim.GrimFollowUpBenchmarkTest.benchmarkDenseSimilarity' --info
```

Each case checks the exact reply and generation count. Compare six-word
questions with punctuation-separated equivalents and a mixed Japanese
control. The latter keeps the original Unicode regex. The five-word,
single-candidate and repeated-question repair cases are unchanged.
Each history has six turns with 60, 20, 3 or 1 questions per turn.
Use 1,000 warmups for 60 and 20, otherwise 300, then 51 measured turns.

For the paired comparison append benchmarkDenseSimilarity to the
December 28 sequence. Include the six 60-question cases once each
alongside the previous 21 cases, retaining the same two critical cases.
Use five fresh JVMs per revision in AB BA AB BA AB order. Evaluate
elapsed µs with the paired gate and inspect smaller histories separately.
Thread CPU and bytes allocated are diagnostics. This stress test cannot
estimate model latency, typical traffic, retained memory or battery use.

## Unicode question words on December 30, 2026

Use `25fc9de4be68e94c95ee77cef435210f7a2a4f98` as the baseline. Copy the
candidate GrimFollowUpBenchmarkTest.kt to the baseline checkout and run
this command on both revisions with the same toolchain.

```sh
GRIM_BENCHMARK=1 bash gradlew --no-daemon :app:testDebugUnitTest --rerun-tasks \
  --tests 'com.example.data.grim.GrimFollowUpBenchmarkTest.benchmarkDenseSimilarity' --info
```

For each history size, compare unicode, unicodeFirst and unicodeMiddle.
They move the Japanese token within the same six-word set in both history
and candidate questions. Supplementary Han characters occupy two UTF-16
code units. The numbers case includes a Roman numeral and a fraction.
The unicodeRepeat case must trigger one repair. Every synthetic turn
checks the reply and generation count. Retain the 60, 20, 3 and 1
questions per turn settings, warmups and 51 samples from December 29.

For the paired elapsed comparison, add all five new 60-question cases
to the December 29 suite for 32 cases, with direct and single still
critical. Use five fresh JVMs per revision in AB BA AB BA AB order.
Keep the other history sizes, thread CPU and allocated bytes separate.
Cases share inputs and are exploratory. A host JVM cannot validate the
Unicode data of every Android runtime, real model answers or energy use.

The word scanner keeps whole-string ROOT lowercasing. Its boundaries
follow the letter and number categories in the existing regex, including
supplementary characters. The separate history filter still uses the
regex to check for the existence of a word.

## Question word-set allocation on December 31, 2026

Compare against `027cccb889fdb3dbe0af7c447a21af4ee4e50711`. Use this
revision's GrimFollowUpBenchmarkTest.kt on both checkouts. With the same
toolchain on each, run

```sh
GRIM_BENCHMARK=1 bash gradlew --no-daemon :app:testDebugUnitTest --rerun-tasks \
  --tests 'com.example.data.grim.GrimFollowUpBenchmarkTest.benchmarkDenseSimilarity' --info
```

The duplicates fixture repeats tokens with and without case changes.
The eight, nine and sixteen fixtures exercise increasing numbers of
distinct words. Check both sides of collection growth because savings
on short questions may disappear as the set grows. No token count is
a matching limit. Every turn checks the reply and generation count.

For each revision use five fresh JVMs in AB BA AB BA AB order and the
December 30 suite plus the four new 60-question cases (36 total).
Keep direct and single critical. Compare the thread's allocated bytes
per scripted turn and elapsed microseconds in separate paired reports,
lower is better for each. Use the same fixtures, order and 51 measured
turns per case after warmup. Retain thread CPU and smaller histories as
diagnostics. If allocation counters are unavailable, report the gap.
The synthetic cases share inputs and the tests are exploratory.

The goal is less allocation in words() while preparing the six-turn
question history. The JVM allocation counter includes temporary objects
and does not measure peak heap, retained data, Android process memory
or battery use. No model inference or device history is required.

## Dense question similarity on January 1, 2027

Compare against `0e07f1d4422b4ac2e72fbe03c917d362bdb1392d` with the same
GrimFollowUpBenchmarkTest.kt from this revision on both checkouts.

```sh
GRIM_BENCHMARK=1 bash gradlew --no-daemon :app:testDebugUnitTest --rerun-tasks \
  --tests 'com.example.data.grim.GrimFollowUpBenchmarkTest.benchmarkDenseSimilarity' --info
```

The nine-word fixture slowed down in the December 31 comparison.
For six prior turns of 60 questions each and 60 new questions,
GrimQuestionHistory.isRepeated considers 21,600 pairs. With the
original filter 1,331 pairs needed exact comparisons. The tighter
bound leaves 258. The ten- and eleven-word fixtures vary the shared
prefix and suffix. Two additional synthetic controls distinguish
three differing mask bits with different total word counts.

- collision uses two nine-word sets. Even with a hidden difference,
  at most seven words can be shared, which rules out a match.
- threshold compares eight and nine words with seven in common.
  The exact score is 7/10 and must still trigger repair.

Each turn checks the final answer and generation count. The regression
test counts membership checks separately from timing. For paired host
measurements, append the four new 60-question cases to the December 31
suite (40 total). Keep direct and single critical. Compare elapsed µs
using five fresh JVMs per revision in AB BA AB BA AB order, with each
case reporting the median of 51 measured turns after warmup. Report
thread CPU, allocations and smaller histories separately. The cases
share inputs. In particular the collision control repeats a deliberately
adverse pair, so inspect regular questions separately. These scripted
turns cannot estimate model latency, Android memory or battery cost.

### Separating history preparation from the candidate scan

Keep the January 1 suite and controls unchanged. Use the initial draft
`53b93de6ba81b79b8834969d302817896bbc5da5` as the diagnostic baseline
to distinguish the two new changes from the whole-word bound. Continue
to use `0e07f1d4422b4ac2e72fbe03c917d362bdb1392d` for the full gate.

For an isolated host probe, use the same six replies of 60 questions
and 60 candidates as the nine- and sixteen-word fixtures, with one
leading space per question and no introductory statement. Also run:

- Disjoint sets. Use the six words a through f in every prior question
  and u through z in each candidate. All 21,600 pairs should be rejected
  from the masks without fetching the underlying sets.
- Alternating lengths. In the sixteen-word fixture, shorten odd-numbered
  questions to four words (lot, item and the first two suffixed letters).
  Keep even-numbered questions intact. This exposes over-allocation
  when a short question directly follows a long one.

Measure these operations separately, consuming each result and checking
that the history contains 360 sets and every candidate is fresh.

1. Build the word sets from the six replies using the history loop.
2. Construct GrimQuestionHistory from the prepared sets, with multiple
   questions enabled.
3. Run isRepeated on all candidates with an empty history to estimate
   the cost of tokenizing candidates.
4. Run the same candidates against the prepared history, reusing the
   index across samples. This includes candidate tokenization.

Use three fresh processes per revision in AB BA AB order. Record the
median elapsed time and thread allocation over 251 invocations after
1,000 warmups for each operation. These diagnostics do not replace
the 40-case end-to-end comparison. The capacity hint can still reserve
unused space when two long questions precede a short one.
