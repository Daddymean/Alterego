package com.example.data.grim

import java.util.Locale
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GrimEchoPolicyTest {
    @Test fun historyIsReadOnlyOnceAcrossRawFilteredAndRepairChecks() {
        var reads = 0
        val answers = listOf("Use the scale. How heavy?", "Use the scale.", "Check the mark.")
        val source = object : AbstractList<String>() {
            override val size = answers.size
            override fun get(index: Int): String {
                reads++
                return answers[index]
            }
        }
        val policy = GrimResponsePolicy(source)
        assertFalse(policy.echoes("A new detail."))
        assertTrue(policy.echoes(" USE the\nscale. "))
        assertTrue(policy.echoes("Check the mark."))
        assertEquals(answers.size, reads)
    }

    @Test fun blankTextAndOtherTurnsDoNotMatch() {
        val previous = GrimResponsePolicy(listOf("", "Earlier answer."))
        assertFalse(previous.echoes(" \t\n"))
        assertTrue(previous.echoes("Earlier answer."))
        assertFalse(GrimResponsePolicy(listOf("Later answer.")).echoes("Earlier answer."))
    }

    @Test fun matchesOriginalRuleForMixedWhitespaceAndUnicode() {
        val whitespace = Regex("""\s+""")
        fun normalized(s: String) = s.trim().replace(whitespace, " ").lowercase(Locale.ROOT)
        val random = Random(204)
        val pieces = listOf("can", "not", "İ", "ΟΣ", "京", "📦", " ", "\r\n", "\t", "\u00a0", "?", ".")
        fun sample() = buildString { repeat(random.nextInt(30)) { append(pieces.random(random)) } }
        repeat(500) {
            val previous = List(6) { sample() }
            val policy = GrimResponsePolicy(previous)
            for (candidate in listOf(sample(), previous[0], "  " + previous[5].uppercase(Locale.ROOT) + "\n")) {
                val key = normalized(candidate)
                assertEquals(key.isNotEmpty() && previous.any { normalized(it) == key }, policy.echoes(candidate))
            }
        }
    }
}
