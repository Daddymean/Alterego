package com.example.data.grim

import java.lang.management.ManagementFactory
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test

class GrimClauseBenchmarkTest {
    private val clause = "The seller left the signed receipt inside the case"
    private val duplicate = "$clause, and $clause"

    // Run the same fixture against each revision. Timing is never a CI assertion.
    @Test fun benchmarkClauseCleanup() {
        assumeTrue(System.getenv("GRIM_BENCHMARK") == "1")
        val clock = ManagementFactory.getThreadMXBean()
        val hasCpu = clock.isCurrentThreadCpuTimeSupported && clock.isThreadCpuTimeEnabled
        fun cpu() = if (hasCpu) clock.currentThreadCpuTime else 0L
        for (length in listOf(0, 600, 1200, 2400, 4700)) {
            val tail = " more text".repeat(length / 10)
            val input = "$duplicate.$tail"
            val expected = "$clause.$tail"
            repeat(if (length == 0) 100 else 4) {
                assertEquals(expected, GrimReplyCleanup.removeDuplicateClauses(input))
            }
            val elapsed = LongArray(9)
            val thread = LongArray(9)
            for (i in elapsed.indices) {
                val before = cpu()
                val start = System.nanoTime()
                val result = GrimReplyCleanup.removeDuplicateClauses(input)
                elapsed[i] = System.nanoTime() - start
                thread[i] = cpu() - before
                assertEquals(expected, result)
            }
            val cpuUs = if (hasCpu) (thread.sorted()[4] / 1000).toString() else "unavailable"
            println("tail=$length median elapsedUs=" + elapsed.sorted()[4] / 1000 + " threadCpuUs=" + cpuUs)
        }
    }
}
