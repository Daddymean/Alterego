package com.example.data.grim

import java.lang.management.ManagementFactory
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class GrimSimilarityTest {
    @Test fun exactShortQuestionsAndInclusiveThreshold() {
        val short = listOf(setOf("how", "much"))
        assertTrue(isRepeated("MUCH, how much?", short))
        assertFalse(isRepeated("How much now?", short))
        assertFalse(isRepeated("???", listOf(emptySet())))
        val prior = listOf(setOf("a", "b", "c", "d", "e", "f", "g", "h"))
        assertTrue(isRepeated("a b c d e f g i j?", prior)) // 7 of 10
        assertFalse(isRepeated("a b c d e f g i j k?", prior)) // 7 of 11
        assertTrue(isRepeated("a b c d e f g h i j?", listOf(prior[0] - "h")))
    }

    @Test fun matchesOriginalSetRuleAcrossSizesAndOverlaps() {
        val random = Random(51)
        val pool = (1..30).map { "term$it" } + listOf("été", "木", "καί")
        repeat(1500) {
            val current = pool.shuffled(random).take(random.nextInt(pool.size + 1)).toSet()
            val prior = List(random.nextInt(5)) {
                pool.shuffled(random).take(random.nextInt(pool.size + 1)).toSet()
            }
            val expected = current.isNotEmpty() && prior.any { older ->
                current == older || (minOf(current.size, older.size) >= 4 &&
                    (current intersect older).size.toDouble() / (current union older).size >= 0.70)
            }
            assertEquals(expected, isRepeated(current.joinToString(" ") + "?", prior))
        }
    }

    @Test fun skipsImpossibleSizeRatiosBeforeScanningWords() {
        val words = (1..20).map { "word$it" }.toSet()
        val tooLarge = object : Set<String> by words {
            override fun contains(element: String): Boolean = error("unexpected membership check")
            override fun iterator(): Iterator<String> = error("unexpected traversal")
        }
        assertFalse(isRepeated("word1 word2 word3 word4?", listOf(tooLarge)))
    }

    @Test fun wordMatchingKeepsUnicodeCaseNumbersAndDistinctTokens() {
        // Short sets require equality, so both extra and missing tokens fail.
        assertTrue(isRepeated("CAFÉ café, 東京 / ２０２４?", listOf(setOf("café", "東京", "２０２４"))))
        assertTrue(isRepeated("İ! Ⅷ — 𐐀?", listOf(setOf("i", "ⅷ", "𐐨"))))
        assertFalse(isRepeated("📦 … ?", listOf(emptySet())))
        assertFalse(isRepeated("lot-42?", listOf(setOf("lot42"))))
    }

    @Test fun mixedQuestionsAgreeWithOriginalWordExtraction() {
        val original = Regex("""[\p{L}\p{N}]+""")
        val random = Random(804)
        val parts = listOf("A", "a", "Ω", "İ", "例", "𐐀", "ß", "é", "Ⅷ", "20", "３", "٢",
            " ", "_", "-", "?", "📦", "\u0301", "\u200D", "\n")
        repeat(1000) {
            val text = buildString { repeat(random.nextInt(32)) { append(parts.random(random)) } }
            val expected = original.findAll(text.lowercase(java.util.Locale.ROOT)).map { it.value }.toSet()
            assertEquals(expected.isNotEmpty(), isRepeated(text, listOf(expected)))
            // Compare just below and above the original similarity boundary.
            for (extra in 1..3) {
                val older = expected + (1..extra).map { "extra$it" }
                val matches = expected.size >= 4 && expected.size.toDouble() / older.size >= 0.70
                assertEquals(matches, isRepeated(text, listOf(older)))
            }
        }
    }

    // Legacy four-list workload for comparison with the original benchmark.
    @Test fun benchmarkQuestionSimilarity() {
        assumeTrue(System.getenv("GRIM_BENCHMARK") == "1")
        val clock = ManagementFactory.getThreadMXBean()
        val hasCpu = clock.isCurrentThreadCpuTimeSupported && clock.isThreadCpuTimeEnabled
        val memory = (clock as? com.sun.management.ThreadMXBean)
            ?.takeIf { it.isThreadAllocatedMemorySupported && it.isThreadAllocatedMemoryEnabled }
        fun bytes() = memory?.currentThreadAllocatedBytes ?: 0L
        fun cpu() = if (hasCpu) clock.currentThreadCpuTime else 0L
        for (n in listOf(60, 20, 6, 1)) {
            fun questions(turn: Int) = (1..n).map { "Can lot$turn item$it sell locally?" }
            val prior = (0..5).flatMap { turn ->
                (1..n).map { setOf("can", "lot$turn", "item$it", "sell", "locally") }
            }
            val candidates = listOf(3, 4, 5, 7).flatMap { questions(it) }
            fun runFixture() = candidates.count { isRepeated(it, prior) }
            repeat(if (n == 60) 35 else 75) { check(runFixture() == 3 * n) }
            val elapsed = LongArray(11)
            val threadCpu = LongArray(11)
            val allocated = LongArray(11)
            for (i in elapsed.indices) {
                val startBytes = bytes()
                val before = cpu()
                val start = System.nanoTime()
                val matches = runFixture()
                elapsed[i] = System.nanoTime() - start
                threadCpu[i] = cpu() - before
                allocated[i] = bytes() - startBytes
                assertEquals(3 * n, matches)
            }
            val cpuUs = if (hasCpu) (threadCpu.sorted()[5] / 1000).toString() else "unavailable"
            val bytesUsed = if (memory != null) allocated.sorted()[5].toString() else "unavailable"
            println("questionsPerTurn=$n median elapsedUs=" + elapsed.sorted()[5] / 1000 +
                " threadCpuUs=$cpuUs allocatedBytes=$bytesUsed")
        }
    }
}
