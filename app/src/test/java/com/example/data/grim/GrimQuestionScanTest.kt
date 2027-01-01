package com.example.data.grim

import java.lang.management.ManagementFactory
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class GrimQuestionScanTest {
    private val original = Regex("""[^.!?\r\n]+[?]+""")

    private val bounded = Regex("""(?:\A|(?<=[.!?\r\n]))[^.!?\r\n]++[?]+""")

    @Test fun sameQuestionRangesAndRepairText() {
        fun compare(text: String) {
            val ranges = buildList {
                forEachGrimQuestion(text) { start, end -> add(start until end) }
            }
            assertEquals(original.findAll(text).map { it.range }.toList(), ranges)
            assertEquals(bounded.findAll(text).map { it.range }.toList(), ranges)
            assertEquals(original.replace(text, "").trim(), removeGrimQuestions(text) { true })
            val selective = bounded.replace(text) { if ('a' in it.value) "" else it.value }.trim()
            assertEquals(selective, removeGrimQuestions(text) { 'a' in it })
        }
        compare("??First??Second? Keep this!\r\nNext? Last.")
        compare("🪐?🌍 next??\u2028line? More text")
        compare("Early? " + "long ".repeat(480) + ". Late?? Keep.")
        compare("???!!??\r\n? a??b???c? ?!!??tail")
        compare("??\uD801\uDC00?\u2029a?🪐???\r\nend.")
        compare("?".repeat(4800))
        val random = Random(42)
        val pieces = listOf("a", " ", "?", "??", ".", "!", "\r", "\n", "é", "例", "😀", "\u2028")
        repeat(2000) {
            compare(buildString { repeat(random.nextInt(80)) { append(pieces.random(random)) } })
        }
    }

    @Test fun ideographicStopBoundsTheQuestionWithoutDiscardingProse() {
        val text = "資料です。送料は??次の文。 Price? End."
        assertEquals("資料です。次の文。 End.", removeGrimQuestions(text) { true })
        assertEquals("資料です。送料は??次の文。 End.", removeGrimQuestions(text) { "Price" in it })
        assertEquals("続き。？", removeGrimQuestions("続き。？") { true })

        val reference = Regex("""[^。.!?\r\n]+[?]+""")
        val random = Random(528)
        val parts = listOf("。", "。 ", "例", "😀", " ", "?", "??", "？", "!", ".", "\n", "A")
        repeat(1000) {
            val sample = buildString { repeat(random.nextInt(80)) { append(parts.random(random)) } }
            val spans = buildList {
                forEachGrimQuestion(sample) { start, end -> add(start until end) }
            }
            assertEquals(reference.findAll(sample).map { it.range }.toList(), spans)
            assertEquals(reference.replace(sample, "").trim(), removeGrimQuestions(sample) { true })
        }
    }

    @Test fun statementAfterQuestionHasBoundedScanWork() {
        val text = "Ready? " + "word ".repeat(950)
        val counted = object : CharSequence by text {
            var reads = 0
            override fun get(index: Int): Char {
                reads++
                return text[index]
            }
        }
        var count = 0
        forEachGrimQuestion(counted) { _, _ -> count++ }
        assertEquals(1, count)
        // The unpunctuated tail only needs one forward search for '?'.
        assertTrue("character reads = " + counted.reads, counted.reads in 1..(text.length + 16))
    }

    // Host JVM only. Six history scans and a candidate, without Nano or device data.
    @Test fun benchmarkQuestionScans() {
        assumeTrue(System.getenv("GRIM_BENCHMARK") == "1")
        val clock = ManagementFactory.getThreadMXBean()
        val hasCpu = clock.isCurrentThreadCpuTimeSupported && clock.isThreadCpuTimeEnabled
        fun cpu() = if (hasCpu) clock.currentThreadCpuTime else 0L
        for (length in listOf(100, 600, 1200, 2400, 4700)) {
            val inputs = List(6) { "Which choice? " + "prior text ".repeat(length / 11) } +
                ("What changed? " + "plain text ".repeat(length / 11))
            fun scan(index: Int): Int {
                if (index == 0) return inputs.sumOf { bounded.findAll(it).count() }
                var matches = 0
                for (text in inputs) forEachGrimQuestion(text) { _, _ -> matches++ }
                return matches
            }
            val elapsed = Array(2) { LongArray(7) }
            val thread = Array(2) { LongArray(7) }
            repeat(100) { check(scan(0) == 7 && scan(1) == 7) }
            repeat(7) { round ->
                for (i in listOf(round % 2, 1 - round % 2)) {
                    val before = cpu()
                    val start = System.nanoTime()
                    val matches = scan(i)
                    elapsed[i][round] = System.nanoTime() - start
                    thread[i][round] = cpu() - before
                    assertEquals(7, matches)
                }
            }
            for (i in 0..1) {
                val label = if (i == 0) "bounded" else "scanner"
                val cpuUs = if (hasCpu) thread[i].sorted()[3].div(1000).toString() else "unavailable"
                println("tail=$length $label median elapsedUs=" + elapsed[i].sorted()[3] / 1000 +
                    " threadCpuUs=" + cpuUs)
            }
        }
    }
}
