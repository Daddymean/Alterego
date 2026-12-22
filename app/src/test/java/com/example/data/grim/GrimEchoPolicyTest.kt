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

    @Test fun singleSpaceProseKeepsCaseFoldingOrderAndPunctuation() {
        val policy = GrimResponsePolicy(listOf("  Sell LOT 42 for $50.  "))
        assertTrue(policy.echoes("sell lot 42 for $50."))
        assertTrue(policy.echoes("Sell  lot\t42\r\nfor $50."))
        assertFalse(policy.echoes("Sell lot 42 for $50?"))
        assertFalse(policy.echoes("Sell 42 lot for $50."))
        assertFalse(policy.echoes("Do not sell lot 42 for $50."))
    }

    @Test fun spacingMatchesOriginalRuleAcrossAsciiAndUnicodeBoundaries() {
        val whitespace = Regex("""\s+""")
        fun original(s: String) = s.trim().replace(whitespace, " ").lowercase(Locale.ROOT)
        val separators = (0..127).map { it.toChar().toString() } + listOf(
            "", "   ", "\r\n", "\u0085", "\u00a0", "\u2003", "\u2028", "\u2029", "\u3000",
            "\u200b", "📦", "İ", "ΟΣ", "中", "a  b"
        )
        for (sep in separators) {
            val value = "  Left" + sep + "Right  "
            val policy = GrimResponsePolicy(listOf(value))
            for (candidate in listOf("left right", "leftright", original(value), value)) {
                val expected = original(value) == original(candidate)
                assertEquals("separator=" + sep.toCharArray().map { it.code },
                    expected, policy.echoes(candidate))
                assertEquals(expected, GrimResponsePolicy(listOf(candidate)).echoes(value))
            }
        }
    }

    @Test fun lateWhitespaceStillCollapsesAfterLongPlainPrefix() {
        val prefix = "Check lot 42. ".repeat(330).trimEnd()
        val policy = GrimResponsePolicy(listOf("$prefix closing price"))
        for (gap in listOf("  ", "\n", "\t ", "\r\n  ")) {
            assertTrue(policy.echoes(prefix + gap + "closing price"))
        }
        assertFalse(policy.echoes(prefix + "closing price"))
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
