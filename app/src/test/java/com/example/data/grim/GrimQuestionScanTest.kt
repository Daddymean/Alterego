package com.example.data.grim

import java.lang.management.ManagementFactory
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class GrimQuestionScanTest {
    private val original = Regex("""[^.!?\r\n]+[?]+""")

    @Test fun sameQuestionRangesAndRepairText() {
        fun compare(text: String) {
            assertEquals(original.findAll(text).map { it.range }.toList(),
                grimQuestionSpan.findAll(text).map { it.range }.toList())
            assertEquals(original.replace(text, "").trim(), grimQuestionSpan.replace(text, "").trim())
        }
        compare("??First??Second? Keep this!\r\nNext? Last.")
        compare("🪐?🌍 next??\u2028line? More text")
        compare("Early? " + "long ".repeat(480) + ". Late?? Keep.")
        val random = Random(42)
        val pieces = listOf("a", " ", "?", "??", ".", "!", "\r", "\n", "é", "例", "😀", "\u2028")
        repeat(500) {
            compare(buildString { repeat(random.nextInt(80)) { append(pieces.random(random)) } })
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
        assertEquals(1, grimQuestionSpan.findAll(counted).count())
        // Guard against quadratic suffix retries without a machine-specific time limit.
        assertTrue("character reads = " + counted.reads, counted.reads in 1..(12 * text.length))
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
            fun scan(pattern: Regex) = inputs.sumOf { pattern.findAll(it).count() }
            val patterns = listOf(original, grimQuestionSpan)
            val elapsed = Array(2) { LongArray(7) }
            val thread = Array(2) { LongArray(7) }
            repeat(if (length <= 600) 25 else 3) { patterns.forEach { check(scan(it) == 7) } }
            repeat(7) { round ->
                for (i in listOf(round % 2, 1 - round % 2)) {
                    val before = cpu()
                    val start = System.nanoTime()
                    val matches = scan(patterns[i])
                    elapsed[i][round] = System.nanoTime() - start
                    thread[i][round] = cpu() - before
                    assertEquals(7, matches)
                }
            }
            for (i in patterns.indices) {
                val label = if (i == 0) "original" else "bounded"
                val cpuUs = if (hasCpu) thread[i].sorted()[3].div(1000).toString() else "unavailable"
                println("tail=$length $label median elapsedUs=" + elapsed[i].sorted()[3] / 1000 +
                    " threadCpuUs=" + cpuUs)
            }
        }
    }
}
