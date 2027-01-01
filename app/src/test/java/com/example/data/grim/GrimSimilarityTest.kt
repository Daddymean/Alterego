package com.example.data.grim

import java.lang.management.ManagementFactory
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class GrimSimilarityTest {
    private fun isRepeated(candidate: String, prior: List<Set<String>>) =
        GrimQuestionHistory(prior, multipleQuestions = true).isRepeated(candidate)

    @Test fun disjointMasksSkipTheHistoryListAfterIndexing() {
        var reads = 0
        val older = setOf("a", "b", "c", "d", "e", "f")
        val prior = object : AbstractList<Set<String>>() {
            override val size = 16
            override fun get(index: Int): Set<String> {
                reads++
                return older
            }
        }
        val history = GrimQuestionHistory(prior, multipleQuestions = true)
        reads = 0
        assertFalse(history.isRepeated("u v w x y z?"))
        assertEquals(0, reads)
        assertTrue(history.isRepeated("a b c d e f?"))
        assertTrue(reads > 0)
    }

    @Test fun threeExtraWordsStillMatchSevenWordCandidateAtThreshold() {
        val older = ('a'..'j').map { it.toString() }.toSet()
        val history = GrimQuestionHistory(List(16) { older }, multipleQuestions = true)
        assertTrue(history.isRepeated("a b c d e f g?"))
        assertFalse(history.isRepeated("a b c d e f?"))
    }

    @Test fun denseHistorySkipsImpossiblePairsWithoutProbingIndividualWords() {
        val tokens = setOf("a", "b", "c", "d", "e")
        var probes = 0
        val counted = object : AbstractSet<String>() {
            override val size get() = tokens.size
            override fun iterator() = tokens.iterator()
            override fun contains(element: String): Boolean {
                probes++
                return element in tokens
            }
        }
        val history = GrimQuestionHistory(List(60) { counted }, multipleQuestions = true)
        assertFalse(history.isRepeated("u v w x y?"))
        assertEquals(0, probes)
        assertTrue(history.isRepeated("a b c d e?"))
        assertTrue(probes > 0)
    }

    @Test fun threeDifferingBitsCannotLeaveEightSharedWordsInTwoNineWordSets() {
        // á maps to the bit already occupied by a. Only h, i and j differ in the masks.
        val tokens = setOf("a", "b", "c", "d", "e", "f", "g", "j", "á")
        var probes = 0
        val counted = object : AbstractSet<String>() {
            override val size get() = tokens.size
            override fun iterator() = tokens.iterator()
            override fun contains(element: String): Boolean {
                probes++
                return element in tokens
            }
        }
        val history = GrimQuestionHistory(List(16) { counted }, multipleQuestions = true)
        assertFalse(history.isRepeated("a b c d e f g h i?"))
        assertEquals(0, probes)
        // One substitution can still qualify, even with a collision.
        assertTrue(history.isRepeated("a b c d e f g h j?"))
        assertTrue(probes > 0)
    }

    @Test fun oddCombinedSizeKeepsInclusiveSevenOutOfTenWithThreeDifferingBits() {
        val older = setOf("a", "b", "c", "d", "e", "f", "g", "h")
        val history = GrimQuestionHistory(List(16) { older }, multipleQuestions = true)
        assertTrue(history.isRepeated("a b c d e f g i j?"))
        assertFalse(history.isRepeated("a b c d e f i j k?"))
    }

    @Test fun collidingMasksStillRequireExactChecks() {
        // The low six bits are identical for 'a' and 'á'.
        val history = GrimQuestionHistory(List(20) { setOf("a", "b", "c", "d", "e") }, true)
        assertFalse(history.isRepeated("á b c d e?"))
        assertTrue(history.isRepeated("e d c b a?"))
        assertTrue(history.isRepeated("e d c b a f?"))
        assertFalse(history.isRepeated("📦?"))
    }

    @Test fun denseHistoryKeepsTheInclusiveBoundaryAndLateMatches() {
        val older = setOf("a", "b", "c", "d", "e", "f", "g", "h")
        val history = GrimQuestionHistory(List(60) { setOf("other$it") } + listOf(older), true)
        assertTrue(history.isRepeated("a b c d e f g i j?"))
        assertFalse(history.isRepeated("a b c d e f g i j k?"))
    }

    @Test fun duplicatesAndEqualHashesStayDistinctAcrossSetSizes() {
        // These distinct lowercase tokens have the same String hash.
        assertEquals("an".hashCode(), "c0".hashCode())
        for (n in listOf(2, 7, 8, 9, 16, 64)) {
            val unique = listOf("an", "c0") + List(n - 2) { "item$it" }
            val question = (unique + unique.asReversed() + "AN").joinToString(" ") + "?"
            val prior = unique.toSet()
            assertTrue(isRepeated(question, listOf(prior)))
            assertTrue(isRepeated(question, List(16) { emptySet<String>() } + listOf(prior)))
            assertFalse(isRepeated(question, listOf(unique.take(n / 2).toSet())))
        }
    }

    @Test fun ninthWordAndLaterWordsAffectTheExactSimilarityBoundary() {
        // A shared eight-word prefix alone must not determine the outcome.
        val prefix = "a b c d e f g h"
        val older = ("$prefix i j k l").split(" ").toSet()
        val history = List(16) { emptySet<String>() } + listOf(older)
        assertFalse(isRepeated("$prefix a h?", history)) // 8/12
        assertTrue(isRepeated("$prefix a h i i?", history)) // 9/12
        assertFalse(isRepeated("$prefix a h i i m?", history)) // 9/13
    }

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
            val question = current.joinToString(" ") + "?"
            assertEquals(expected, isRepeated(question, prior))
            // Exercise the dense path against the same reference rule.
            assertEquals(expected, isRepeated(question, List(16) { emptySet<String>() } + prior))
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

    @Test fun asciiRunsMatchTheWordPatternAtEveryPossibleSeparator() {
        val original = Regex("""[\p{L}\p{N}]+""")
        for (c in '\u0000'..'\u007f') {
            // At most three distinct words, so the comparison requires exact equality.
            val text = "!!A9${c}z0__A9"
            val expected = original.findAll(text.lowercase(java.util.Locale.ROOT)).map { it.value }.toSet()
            assertTrue("ASCII code " + c.code, isRepeated(text, listOf(expected)))
        }
        assertFalse(isRepeated("_! \t?", listOf(emptySet())))
        assertFalse(isRepeated("AB-12?", listOf(setOf("ab12"))))
    }

    @Test fun nonAsciiAfterAnAsciiPrefixUsesWholeStringLowercasingAndUnicodeNumbers() {
        assertTrue(isRepeated("LOT42_ΟΣ/½?", listOf(setOf("lot42", "ος", "½"))))
        assertTrue(isRepeated("A9-𐐀Ⅷ?", listOf(setOf("a9", "𐐨ⅷ"))))
    }

    @Test fun wordRunsIncludeSupplementaryLettersAndAllThreeNumberCategories() {
        // Each expected set has fewer than four entries and requires exact equality.
        val expected = listOf(setOf("a𐐨9", "ⅷ½𝟙", "東京"))
        assertTrue(isRepeated("A𐐀9/Ⅷ½𝟙📦東京?", expected))
        assertTrue(isRepeated("東京 ⅷ½𝟙 A𐐨9 Ⅷ½𝟙", expected))
        assertFalse(isRepeated("A9/Ⅷ½𝟙📦東京?", expected))
        assertFalse(isRepeated("A𐐀9/Ⅷ ½𝟙📦東京?", expected))
    }

    @Test fun wordBoundariesMatchRegexAcrossUnicodeCategories() {
        val pattern = Regex("""[\p{L}\p{N}]+""")
        // Exercise the boundaries of the category ranges, including unpaired UTF-16.
        val pieces = listOf("ǅ", "ʰ", "木", "𝟡", "Ⅻ", "¼", "𐐀", "𠀀", "📦", "—", "_",
            "\u0301", "\u093E", "\u20DD", "\u200D", "\uD800", "\uDC00", "\u0000")
        for (piece in pieces) {
            for (question in listOf("A${piece}9", "${piece}A?9$piece", "A9?$piece")) {
                val lower = question.lowercase(java.util.Locale.ROOT)
                val expected = pattern.findAll(lower).map { it.value }.toSet()
                assertTrue(question, isRepeated(question, listOf(expected)))
            }
        }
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

    @Test fun stopsWhenOneMissingWordRulesOutAMatch() {
        val tokens = setOf("a", "b", "c", "d", "e")
        var probes = 0
        val counted = object : AbstractSet<String>() {
            override val size get() = tokens.size
            override fun iterator() = tokens.iterator()
            override fun contains(element: String): Boolean {
                probes++
                return element in tokens
            }
        }
        assertFalse(isRepeated("x b c d e?", listOf(counted)))
        assertEquals(1, probes)
        assertTrue(isRepeated("x b c d e?", listOf(counted, setOf("x", "b", "c", "d", "e", "f"))))
    }

    @Test fun agreesWithOriginalAcrossAllSmallOverlapSizes() {
        for (a in 4..24) {
            val candidate = (1..a).joinToString(" ") { "t$it" }
            for (b in 4..24) {
                for (shared in 0..minOf(a, b)) {
                    val older = (1..b).map { if (it <= shared) "t$it" else "other$it" }.toSet()
                    val expected = shared.toDouble() / (a + b - shared) >= 0.70
                    val label = "a=$a b=$b shared=$shared"
                    assertEquals(label, expected, isRepeated(candidate, listOf(older)))
                    assertEquals(label, expected, isRepeated(candidate, List(16) { older }))
                }
            }
        }
    }

    @Test fun benchmarkQuestionSimilarity() {
        assumeTrue(System.getenv("GRIM_BENCHMARK") == "1")
        val clock = ManagementFactory.getThreadMXBean()
        val hasCpu = clock.isCurrentThreadCpuTimeSupported && clock.isThreadCpuTimeEnabled
        val memory = (clock as? com.sun.management.ThreadMXBean)
            ?.takeIf { it.isThreadAllocatedMemorySupported && it.isThreadAllocatedMemoryEnabled }
        fun bytes() = memory?.currentThreadAllocatedBytes ?: 0L
        fun cpu() = if (hasCpu) clock.currentThreadCpuTime else 0L
        fun measure(label: String, n: Int, expected: Int, candidates: List<String>, prior: List<Set<String>>) {
            val history = GrimQuestionHistory(prior, multipleQuestions = true)
            fun runFixture() = candidates.count { history.isRepeated(it) }
            repeat(if (n == 60) 150 else 75) { check(runFixture() == expected) }
            val elapsed = LongArray(31)
            val threadCpu = LongArray(31)
            val allocated = LongArray(31)
            for (i in elapsed.indices) {
                val startBytes = bytes()
                val before = cpu()
                val start = System.nanoTime()
                val matches = runFixture()
                elapsed[i] = System.nanoTime() - start
                threadCpu[i] = cpu() - before
                allocated[i] = bytes() - startBytes
                assertEquals(expected, matches)
            }
            val cpuUs = if (hasCpu) (threadCpu.sorted()[15] / 1000).toString() else "unavailable"
            val bytesUsed = if (memory != null) allocated.sorted()[15].toString() else "unavailable"
            println("$label questionsPerTurn=$n median elapsedUs=" + elapsed.sorted()[15] / 1000 +
                " threadCpuUs=$cpuUs allocatedBytes=$bytesUsed")
        }

        for (n in listOf(60, 20, 6, 1)) {
            fun questions(turn: Int) = (1..n).map { "Can lot$turn item$it sell locally?" }
            val prior = (0..5).flatMap { turn ->
                (1..n).map { setOf("can", "lot$turn", "item$it", "sell", "locally") }
            }
            val candidates = listOf(3, 4, 5, 7).flatMap { questions(it) }
            measure("legacy", n, 3 * n, candidates, prior)
            // Hold the sets fixed and move the one missing word from first to last.
            val similar = (1..6 * n).map { setOf("can", "we", "sell", "lot", "old$it") }
            measure("early", n, 0, (1..n).map { "new$it can we sell lot?" }, similar)
            measure("late", n, 0, (1..n).map { "can we sell lot new$it?" }, similar)
            // Four shared words out of eight in the union require the general scoring path.
            measure("general", n, 0, (1..n).map { "new$it can we sell lot here?" },
                similar.map { it + "there" })
        }
    }
}
