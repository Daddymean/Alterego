package com.example.data.grim

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GrimClauseScanTest {
    private val clause = "The seller left the signed receipt inside the case"
    private val duplicate = "$clause, and $clause"

    @Test fun onlyCompletedSentencesAreEligible() {
        for (prefix in listOf("", "First. ", "Ready?! ", "Wait... ", "🌍! ")) {
            val suffix = " $duplicate? $duplicate! $duplicate"
            assertEquals("$prefix$clause.$suffix",
                GrimReplyCleanup.removeDuplicateClauses("$prefix$duplicate.$suffix"))
        }
        val tail = " unfinished".repeat(400)
        assertEquals("$clause.$tail", GrimReplyCleanup.removeDuplicateClauses("$duplicate.$tail"))
    }

    @Test fun sentenceRangesAndCapturedBodiesMatchOriginal() {
        val original = Regex("""([^.!?]+)\.""")
        val random = Random(743)
        val pieces = listOf("a", " ", "?", "!", ".", "...", ", and ", "🌒", "é", "木", "؟")
        repeat(500) {
            val text = buildString { repeat(random.nextInt(100)) { append(pieces.random(random)) } }
            fun matches(pattern: Regex) = pattern.findAll(text).map { it.range to it.groupValues[1] }.toList()
            assertEquals(matches(original), matches(GrimReplyCleanup.periodSentence))
        }
    }

    @Test fun unfinishedTailHasLinearReadBound() {
        val text = "$duplicate. " + "unfinished ".repeat(400)
        val input = object : CharSequence by text {
            var reads = 0
            override fun get(index: Int): Char {
                reads++
                return text[index]
            }
        }
        assertEquals(1, GrimReplyCleanup.periodSentence.findAll(input).count())
        assertTrue("reads=" + input.reads, input.reads in 1..(12 * input.length))
    }
}
