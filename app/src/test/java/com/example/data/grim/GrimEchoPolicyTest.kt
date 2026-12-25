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

    @Test fun spacingMatchesOriginalRuleAcrossLatin1AndUnicodeBoundaries() {
        val whitespace = Regex("""\s+""")
        fun original(s: String) = s.trim().replace(whitespace, " ").lowercase(Locale.ROOT)
        val separators = (0..255).map { it.toChar().toString() } + listOf(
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

    @Test fun asciiRunsPreserveLabelsAndDoNotJoinWords() {
        val gaps = listOf(" ", "  ", "\t", "\n", "\u000b", "\u000c", "\r", "\r\n  \t")
        for (left in gaps) for (right in gaps) {
            val raw = "  Lot" + left + "42" + right + "is not sold. \r\n"
            val policy = GrimResponsePolicy(listOf(raw))
            assertTrue(policy.echoes("lot 42 is not sold."))
            assertFalse(policy.echoes("lot42 is not sold."))
            assertFalse(policy.echoes("lot 42 is sold."))
            assertFalse(policy.echoes("lot 42 is not sold!"))
        }
    }

    @Test fun adjacentSeparatorsMatchPlatformRunsAcrossTheLatin1Boundary() {
        val whitespace = Regex("""\s+""")
        fun original(s: String) = s.trim().replace(whitespace, " ").lowercase(Locale.ROOT)
        val units = listOf("\t", " ", "\u0085", "\u00a0", "ÿ", "Ā", "\u202f", "東京", "📦")
        for (left in units) for (right in units) {
            val raw = "A\t$left$right  B"
            val key = original(raw)
            val policy = GrimResponsePolicy(listOf(raw))
            assertTrue(policy.echoes(key))
            assertTrue(GrimResponsePolicy(listOf(key)).echoes(raw))
            assertEquals(key == "a b", policy.echoes("a b"))
            assertFalse(policy.echoes("ab"))
        }
    }

    @Test fun generalPunctuationAndFallbackAgreeWithThePlatformRegex() {
        val whitespace = Regex("""\s+""")
        fun original(s: String) = s.trim().replace(whitespace, " ").lowercase(Locale.ROOT)
        for (c in '\u1fff'..'\u2070') {
            for (tail in listOf(" ", "\u202f\t", "\u3000", "📦")) {
                val raw = "A\t  B\t$c$tail  C"
                val key = original(raw)
                val policy = GrimResponsePolicy(listOf(raw))
                assertTrue(policy.echoes(key))
                assertTrue(GrimResponsePolicy(listOf(key)).echoes(raw))
                assertEquals(key == "a b c", policy.echoes("a b c"))
                assertFalse(policy.echoes("a bc"))
            }
        }
        assertFalse(GrimResponsePolicy(listOf("Do — not sell")).echoes("Do not sell"))
        assertFalse(GrimResponsePolicy(listOf("A\u200bB")).echoes("A B"))
    }

    @Test fun mixedScriptLabelsCollapseAsciiRunsWithoutChangingMeaning() {
        val policy = GrimResponsePolicy(listOf("CAFÉ\t  東京  １２３\r\nΟΣ"))
        assertTrue(policy.echoes("café 東京 １２３ ος"))
        assertFalse(policy.echoes("café東京 １２３ ος"))
        assertFalse(policy.echoes("café 東京 123 ος"))
        assertFalse(policy.echoes("東京 café １２３ ος"))
        assertFalse(policy.echoes("café 東京 １２３ οσ"))
    }

    @Test fun unicodeInsideRunsAndAfterLongLabelsKeepsPlatformSemantics() {
        val whitespace = Regex("""\s+""")
        fun original(s: String) = s.trim().replace(whitespace, " ").lowercase(Locale.ROOT)
        val prefix = "Lot １２３\t東京  café ".repeat(80)
        for (separator in listOf("\u0085", "\u00a0", "\u2003", "\u2028", "\u3000",
            "\u200b", "\u0301", "—", "📦", "𐐀")) {
            val raw = "$prefix\t$separator  İSTANBUL"
            val policy = GrimResponsePolicy(listOf(raw))
            for (candidate in listOf(original(raw), "$prefix istanbul", "$prefix İSTANBUL")) {
                val expected = original(raw) == original(candidate)
                assertEquals(expected, policy.echoes(candidate))
                assertEquals(expected, GrimResponsePolicy(listOf(candidate)).echoes(raw))
            }
        }
    }

    @Test fun variedRunsAndLateUnicodeAgreeWithPlatformRegex() {
        val whitespace = Regex("""\s+""")
        fun original(s: String) = s.trim().replace(whitespace, " ").lowercase(Locale.ROOT)
        val random = Random(721)
        val gaps = listOf(" ", "\n", " \t ", "\r\n  ", "\u000b", "\u000c", "\u001c", "", "   ")
        val endings = listOf("", " \t\u00a0  Café", "\r\u2003\n東京", " İΣ", " 📦")
        repeat(500) { index ->
            val raw = buildString {
                repeat(random.nextInt(1, 80)) {
                    append("Item").append(it).append(gaps.random(random))
                }
                append("end").append(endings[index % endings.size])
            }
            val expected = original(raw)
            assertTrue(GrimResponsePolicy(listOf(raw)).echoes(expected))
            assertTrue(GrimResponsePolicy(listOf(expected)).echoes(raw))
            val simplified = raw.replace('\u001c', ' ').replace('\u00a0', ' ')
            assertEquals(expected == original(simplified), GrimResponsePolicy(listOf(raw)).echoes(simplified))
        }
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
