package com.example.data.grim

import java.lang.management.ManagementFactory
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class GrimFollowUpBenchmarkTest {
    // Include preparation and the six-turn history in every timed invocation.
    @Test fun benchmarkDenseSimilarity() {
        assumeTrue(System.getenv("GRIM_BENCHMARK") == "1")
        runBlocking {
            for (n in listOf(60, 20, 3, 1)) {
                val kinds = listOf("five", "six", "single", "repeat", "punctuation", "unicode",
                    "unicodeFirst", "unicodeMiddle", "supplementary", "numbers", "unicodeRepeat",
                    "duplicates", "eight", "nine", "sixteen", "ten", "eleven", "collision", "threshold")
                for (kind in kinds) {
                    fun questions(turn: Int, count: Int = n) = (1..count).joinToString(" ") {
                        when (kind) {
                            "six" -> "Can lot$turn item$it sell in area$turn?"
                            "punctuation" -> "CAN lot$turn/item$it sell-in_area$turn?"
                            // Move the same word without changing the set used for similarity.
                            "unicode", "unicodeRepeat" -> "Can lot$turn item$it sell in 東京$turn?"
                            "unicodeFirst" -> "東京$turn Can lot$turn item$it sell in?"
                            "unicodeMiddle" -> "Can lot$turn 東京$turn item$it sell in?"
                            "supplementary" -> "Can lot$turn item$it sell in 𠀀$turn?"
                            "numbers" -> "Can lot$turn item$it sell in Ⅷ½$turn?"
                            "duplicates" -> "Can CAN lot$turn item$it sell sell in area$turn?"
                            "eight" -> "Can lot$turn item$it sell in area$turn by Friday?"
                            "nine" -> "Can lot$turn item$it sell in area$turn by next Friday?"
                            "ten" -> "Can lot$turn item$it sell in area$turn by next Friday morning?"
                            "eleven" -> "Can lot$turn item$it sell in area$turn by next Friday at noon?"
                            // Three mask differences. Nine vs nine cannot match, but
                            // eight vs nine can reach exactly seven shared out of ten.
                            "collision" -> if (turn == 7) "a b c d e f g h i?" else "a b c d e f g j á?"
                            "threshold" -> if (turn == 7) "a b c d e f g i j?" else "a b c d e f g h?"
                            "sixteen" -> "Lot$turn item$it " + ('a'..'n').joinToString(" ") { c -> "$c$turn" } + "?"
                            else -> "Can lot$turn item$it sell locally?"
                        }
                    }
                    val history = List(6) { GrimExchange("Task $it", "Answer $it. " + questions(it)) }
                    val repeated = kind == "repeat" || kind == "unicodeRepeat" || kind == "threshold"
                    val reply = "Check the label. " + when (kind) {
                        "single" -> questions(7, 1)
                        "repeat", "unicodeRepeat" -> questions(0)
                        else -> questions(7)
                    }
                    val repair = "Compare recent sales."
                    val performance = GrimPerformance()
                    measure("kind=$kind priorPerTurn=$n", if (n >= 20) 1000 else 300,
                        if (repeated) repair else reply) {
                        var calls = 0
                        val result = generateGrimReply(history, "Go deeper", performance = performance) {
                            calls++
                            if (it.step == GrimStep.REPAIR) repair else reply
                        }
                        check(calls == if (repeated) 2 else 1)
                        result
                    }
                }
            }
        }
    }

    @Test fun benchmarkFollowUp() {
        assumeTrue(System.getenv("GRIM_BENCHMARK") == "1")
        runBlocking {
            for (n in listOf(60, 20, 6, 1, 0)) {
                fun questions(turn: Int) = (1..n).joinToString(" ") { "Can lot$turn item$it sell locally?" }
                val history = List(6) { GrimExchange("Task $it", "Answer $it. " + questions(it)) }
                val replies = buildList {
                    add("Check the label.")
                    if (n > 0) add("Check the label. " + questions(7))
                    // Isolate preparation of prior words with just one fresh question.
                    if (n > 1) add("Check the label. Was the café open in 東京 in ２０２４?")
                }
                for (reply in replies) {
                    val performance = GrimPerformance()
                    suspend fun turn() = generateGrimReply(history, "Go deeper", performance = performance) {
                        check(it.step == GrimStep.GENERATE)
                        reply
                    }
                    val label = "historyQuestions=$n newQuestions=" + reply.count { it == '?' }
                    measure(label, if (n == 60) 200 else 80, reply) { turn() }
                }
            }
        }
    }

    // Keep the candidate small so the history scans dominate. Use a direct
    // request to exclude the separate three-turn follow-up echo check.
    @Test fun benchmarkPriorQuestionExtraction() {
        assumeTrue(System.getenv("GRIM_BENCHMARK") == "1")
        runBlocking {
            val reply = "Which label is missing?"
            for (length in listOf(240, 2400, 4600)) {
                val body = "Check comparable sales. ".repeat(200).take(length)
                for (position in listOf("first", "last", "none")) {
                    val history = List(6) {
                        val question = "Can lot $it sell locally?"
                        val text = when (position) {
                            "first" -> "$question $body"
                            "last" -> "$body. $question"
                            else -> body
                        }
                        GrimExchange("Task $it", text)
                    }
                    val performance = GrimPerformance()
                    measure("length=$length question=$position", 100, reply) {
                        generateGrimReply(history, "Give a summary", performance = performance) {
                            check(it.step == GrimStep.GENERATE)
                            reply
                        }
                    }
                }
            }
        }
    }

    // Keep the candidate unrelated to every historical question. This
    // includes prior preparation but skips the follow-up echo policy.
    @Test fun benchmarkQuestionBoundaries() {
        assumeTrue(System.getenv("GRIM_BENCHMARK") == "1")
        runBlocking {
            val reply = "Which label is missing?"
            val cases = mapOf(
                "asciiStop" to List(6) { "東京市場価格表".repeat(600) + ". What is the fee?" },
                "ideographicStop" to List(6) { "東京市場価格表".repeat(600) + "。 What is the fee?" },
                "catalog" to List(6) { turn ->
                    (1..100).joinToString("") { "Lot $turn-$it includes packaging。" } + "送料は?"
                },
                "singleTurn" to listOf("付属品は未確認です。".repeat(80) + "状態は?"),
                "severalQuestions" to List(6) { turn ->
                    (1..8).joinToString(" ") { "倉庫の在庫".repeat(30) + "。Is item $turn-$it available?" }
                },
                "noQuestion" to List(6) { "記録済み。".repeat(800) }
            )
            for ((name, replies) in cases) {
                val history = replies.mapIndexed { i, text -> GrimExchange("Task $i", text) }
                val performance = GrimPerformance()
                measure("boundary=$name", 500, reply) {
                    var calls = 0
                    val result = generateGrimReply(history, "Give a summary", performance = performance) {
                        check(it.step == GrimStep.GENERATE)
                        calls++
                        reply
                    }
                    check(calls == 1)
                    result
                }
            }
        }
    }

    @Test fun benchmarkEchoChecks() {
        assumeTrue(System.getenv("GRIM_BENCHMARK") == "1")
        runBlocking {
            val question = " What is the fee?"
            val sentence = "Check comparable sales before choosing a bid. "
            for (length in listOf(1200, 240, 2400, 4600)) {
                fun prose(id: Int) = "Lot $id. " + sentence.repeat(110).take(length).trimEnd() + "."
                val history = List(6) { GrimExchange("Task $it", prose(it) + question) }
                val first = prose(6)
                val repair = prose(7)
                val performance = GrimPerformance()
                suspend fun runCase(label: String, message: String, candidate: String, retry: Boolean) {
                    measure("length=$length case=$label", 100, if (retry) repair else candidate) {
                        var calls = 0
                        val result = generateGrimReply(history, message, performance = performance) {
                            calls++
                            if (it.step == GrimStep.REPAIR) repair else candidate
                        }
                        check(calls == if (retry) 2 else 1)
                        result
                    }
                }
                runCase("statement", "Go deeper", first, false)
                runCase("filtered", "Go deeper", first + question, true)
                runCase("copy", "Go deeper", history[3].reply, true)
                runCase("direct", "Give a summary", first.take(2400), false)
            }
        }
    }

    // Run this method in its own worker. The original in-suite direct
    // control above remains a separate measurement with its usual warmup.
    @Test fun benchmarkDirectControl() {
        assumeTrue(System.getenv("GRIM_BENCHMARK") == "1")
        runBlocking {
            val text = "Check comparable sales before choosing a bid. ".repeat(110).take(4600).trimEnd()
            fun prose(id: Int) = "Lot $id. $text."
            val history = List(6) { GrimExchange("Task $it", prose(it) + " What is the fee?") }
            val candidate = prose(6).take(2400)
            val performance = GrimPerformance()
            suspend fun turn(): String {
                var calls = 0
                val reply = generateGrimReply(history, "Give a summary", performance = performance) {
                    check(it.step == GrimStep.GENERATE)
                    calls++
                    candidate
                }
                check(calls == 1)
                return reply
            }
            measure("direct=early", 100, candidate) { turn() }
            measure("direct=warmed", 5000, candidate) { turn() }
        }
    }

    @Test fun benchmarkEchoWhitespace() {
        assumeTrue(System.getenv("GRIM_BENCHMARK") == "1")
        runBlocking {
            val sentence = "Check comparable sales before choosing a bid. "
            val selected = System.getenv("GRIM_SPACING_CASE")
            val checklist = (1..60).joinToString("\r\n\r\n") {
                "Item $it: check condition.\n  - Record the price and date.\n  - Allow for fees and shipping."
            }
            for (length in listOf(4600, 1200, 240, 80)) {
                val plain = sentence.repeat(110).take(length).trimEnd()
                val inputs = mapOf(
                    "single" to plain,
                    "mixed" to plain.replace("sales before", "sales\t  before"),
                    "unicode" to plain.replace("sales", "ventes 東京"),
                    "lateBreak" to "$plain\nnext",
                    "noSpaces" to "a".repeat(length),
                    "checklist" to checklist,
                    "lateUnicode" to (checklist.take(length) + " café"),
                    "labels" to plain.replace("sales before", "café\t  東京 １２３ before"),
                    "separator" to plain.replace("sales before", "café\t\u00a0  東京 before"),
                    "nel" to plain.replace("sales before", "café\t\u0085  東京 before"),
                    "wideSeparator" to plain.replace("sales before", "café\t\u202f  東京 before"),
                    "quotation" to "The mark reads “sterling” but the clasp isn’t original. ".repeat(100),
                    "ledger" to (1..200).joinToString("\n") { "Lot $it — fees 12%, shipping 14.50." },
                    "sections" to "Condition\u2028  Minor wear.\u2029\tEstimate\u2028  Compare recent sales.".repeat(100),
                    "dimensions" to "Width 30\u2009cm. Height 45\u2009cm. Allow for packing.".repeat(110),
                    "lateFallback" to (plain.take(length - 10) + "\t\u202f\u3000end"),
                    "denseCjk" to "東京市場価格表".repeat(660),
                    "nativeCjk" to "東京市場価格表".repeat(660),
                    "sharedStart" to plain,
                    "varied" to plain,
                    "closing" to checklist,
                    "middleOnly" to plain,
                    "japaneseEnd" to "東京市場価格表".repeat(660)
                )
                require(selected == null || selected in inputs) { "Unknown GRIM_SPACING_CASE" }
                // Long fixtures can still be compiling at the shorter warmup.
                val warmup = when {
                    length != 4600 -> 250
                    selected != null -> 5000
                    else -> 1000
                }
                for ((kind, text) in inputs) {
                    if (selected != null && selected != kind) continue
                    // Bound all forms to the same prose limit before adding labels.
                    val body = text.take(length + 5)
                    fun answer(id: Int) = when (kind) {
                        "nativeCjk" -> "$body。番号$id."
                        "sharedStart" -> "$body. Lot $id."
                        "closing" -> {
                            val verbs = listOf("inspect", "weigh", "find", "check", "record", "allow", "compare", "verify")
                            "$body. Next step: ${verbs[id]}."
                        }
                        "middleOnly" -> {
                            val mid = body.length / 2
                            "${body.take(mid)} item $id ${body.drop(mid)}."
                        }
                        "japaneseEnd" -> "$body。発送先は${"東西南北上下左右"[id]}。"
                        "varied" -> {
                            val action = listOf("Inspect", "Weigh", "Find", "Check", "Record", "Allow", "Compare", "Verify")
                            "${action[id]} the item. $body."
                        }
                        else -> "Lot $id. $body."
                    }
                    val question = " What is the fee?"
                    val history = List(6) { GrimExchange("Task $it", answer(it) + question) }
                    val first = answer(6) + question
                    val repair = answer(7)
                    val performance = GrimPerformance()
                    measure("prose=$length spacing=$kind", warmup, repair) {
                        var calls = 0
                        val result = generateGrimReply(history, "Go deeper", performance = performance) {
                            calls++
                            if (it.step == GrimStep.REPAIR) repair else first
                        }
                        check(calls == 2)
                        result
                    }
                }
            }
        }
    }

    private suspend fun measure(label: String, warmup: Int, expected: String, turn: suspend () -> String) {
        val clock = ManagementFactory.getThreadMXBean()
        val hasCpu = clock.isCurrentThreadCpuTimeSupported && clock.isThreadCpuTimeEnabled
        val memory = (clock as? com.sun.management.ThreadMXBean)
            ?.takeIf { it.isThreadAllocatedMemorySupported && it.isThreadAllocatedMemoryEnabled }
        fun bytes() = memory?.currentThreadAllocatedBytes ?: 0L
        fun cpu() = if (hasCpu) clock.currentThreadCpuTime else 0L
        repeat(warmup) { assertEquals(expected, turn()) }
        val elapsed = LongArray(51)
        val threadCpu = LongArray(51)
        val allocated = LongArray(51)
        for (i in elapsed.indices) {
            val startBytes = bytes()
            val before = cpu()
            val start = System.nanoTime()
            val result = turn()
            elapsed[i] = System.nanoTime() - start
            threadCpu[i] = cpu() - before
            allocated[i] = bytes() - startBytes
            assertEquals(expected, result)
        }
        val cpuUs = if (hasCpu) (threadCpu.sorted()[25] / 1000).toString() else "unavailable"
        val used = if (memory != null) allocated.sorted()[25].toString() else "unavailable"
        println("$label elapsedUs=" + elapsed.sorted()[25] / 1000 +
            " threadCpuUs=$cpuUs allocatedBytes=$used")
    }
}
