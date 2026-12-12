# Grim question scan benchmark

Run on a JDK 21 host with the project's Android SDK installed.

```sh
GRIM_BENCHMARK=1 bash gradlew :app:testDebugUnitTest --rerun-tasks \
  --tests 'com.example.data.grim.GrimQuestionScanTest' --info
```

Look for `median elapsedUs` in stdout or the test XML under
`app/build/test-results/testDebugUnitTest/`. Normal tests use a character-read
bound and compare match positions and stripped text against the old expression.
Only the timing experiment needs the environment variable.

The fixture scans six synthetic history replies and one new reply. Each begins
with a question and ends with a long unpunctuated statement. The tail setting
rounds down to a multiple of 11 characters. The old matcher retried the entire
remaining statement at every possible start. A question must begin at the start
of input or after a delimiter because the original match was leftmost and
greedy. Its body cannot consume a question mark, so no backtracking is needed.

Medians of seven alternating pairs after warmup, in microseconds per seven
scans. OpenJDK 21.0.13, Kotlin 2.2.10, JUnit 4.13.2, standalone host run
against the original expression from 54827c9 and the production replacement.

| Tail setting | Original elapsed | Bounded elapsed | Original thread CPU | Bounded thread CPU |
| ---: | ---: | ---: | ---: | ---: |
| 100 | 905 | 44 | 906 | 45 |
| 600 | 6140 | 80 | 6143 | 81 |
| 1200 | 24414 | 151 | 24411 | 152 |
| 2400 | 96697 | 305 | 96704 | 306 |
| 4700 | 374301 | 692 | 374393 | 694 |

This stress case isolates matching. It excludes tokenization, model work,
question similarity, storage and UI. A short answer with a question at the
end has little opportunity for savings. Ordinary direct statements already
bypass matching. No real chat, device or network access is needed by the
benchmark. Host thread CPU differs from the app process CPU reported by
`/stats`. Neither measures AICore CPU, heap or battery. Android's regex
implementation and the mix of real answers can change the result.
