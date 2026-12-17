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
    @Test fun benchmarkFollowUp() {
        assumeTrue(System.getenv("GRIM_BENCHMARK") == "1")
        val clock = ManagementFactory.getThreadMXBean()
        val hasCpu = clock.isCurrentThreadCpuTimeSupported && clock.isThreadCpuTimeEnabled
        val memory = (clock as? com.sun.management.ThreadMXBean)
            ?.takeIf { it.isThreadAllocatedMemorySupported && it.isThreadAllocatedMemoryEnabled }
        fun bytes() = memory?.currentThreadAllocatedBytes ?: 0L
        fun cpu() = if (hasCpu) clock.currentThreadCpuTime else 0L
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
                    repeat(if (n == 60) 200 else 80) { assertEquals(reply, turn()) }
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
                        assertEquals(reply, result)
                    }
                    val cpuUs = if (hasCpu) (threadCpu.sorted()[25] / 1000).toString() else "unavailable"
                    val used = if (memory != null) allocated.sorted()[25].toString() else "unavailable"
                    println("historyQuestions=$n newQuestions=" + reply.count { it == '?' } +
                        " elapsedUs=" + elapsed.sorted()[25] / 1000 +
                        " threadCpuUs=$cpuUs allocatedBytes=$used")
                }
            }
        }
    }
}
