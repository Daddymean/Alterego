package com.example.data.grim

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// Synthetic fixtures only, including the Field Roadmap Lot 42 numbers.
class GrimCalculatorTest {

    @Test fun calcUsesCodeNotTheModel() {
        assertEquals("120 - 18 - 12 = 90", grimLocalCommand("/calc 120 - 18 - 12"))
        assertEquals("120 - 18 - 20 = 82", grimLocalCommand("/calc 120 - 18 - 20"))
    }

    @Test fun calcHonoursPrecedenceParenthesesAndPercent() {
        assertEquals("2 + 3 * 4 = 14", grimLocalCommand("/calc 2 + 3 * 4"))
        assertEquals("(2 + 3) * 4 = 20", grimLocalCommand("/calc (2 + 3) * 4"))
        assertEquals("120 * 15% = 18", grimLocalCommand("/calc 120 * 15%"))
        assertEquals("$1,200 / 4 = 300", grimLocalCommand("/calc $1,200 / 4"))
        assertEquals("-5 + 2 = -3", grimLocalCommand("/calc -5 + 2"))
        assertEquals("10 / 4 = 2.5", grimLocalCommand("/calc 10 / 4"))
    }

    @Test fun calcRejectsMalformedInputWithUsage() {
        assertTrue(grimLocalCommand("/calc")!!.startsWith("Use /calc"))
        assertTrue(grimLocalCommand("/calc 1 +")!!.startsWith("Use /calc"))
        assertTrue(grimLocalCommand("/calc (1 + 2")!!.startsWith("Use /calc"))
        assertTrue(grimLocalCommand("/calc hello")!!.startsWith("Use /calc"))
        assertTrue(grimLocalCommand("/calc 1 / 0")!!.contains("not a finite number"))
    }

    @Test fun bidMatchesRoadmapLot42() {
        // Sell 120, fees 18, ship 12, profit 30 leaves 60 for hammer + premium.
        assertTrue(
            grimLocalCommand("/bid sell=120 fees=18 ship=12 profit=30 premium=15")!!
                .startsWith("LIMIT $52")
        )
        // The correction: premium is 25%, not 15%. Ceiling falls to 48.
        assertTrue(
            grimLocalCommand("/bid sell=120 fees=18 ship=12 profit=30 premium=25")!!
                .startsWith("LIMIT $48")
        )
        val pass = grimLocalCommand("/bid sell=120 fees=18 ship=12 profit=30 premium=25 ask=50")!!
        assertTrue(pass.startsWith("PASS AT $50"))
        assertTrue(pass.contains("projected profit $27.50"))
        val buy = grimLocalCommand("/bid sell=120 fees=18 ship=12 profit=30 premium=25 ask=48")!!
        assertTrue(buy.startsWith("BUY AT $48"))
    }

    @Test fun bidRejectsPercentageOnEveryDollarField() {
        val inputs = linkedMapOf(
            "sell" to "120", "fees" to "18", "ship" to "20", "profit" to "30",
            "premium" to "25", "ask" to "43",
        )
        for (field in inputs.keys - "premium") {
            val args = (inputs + (field to "15%")).entries.joinToString(" ") { "${it.key}=${it.value}" }
            val result = grimLocalCommand("/bid $args")!!
            assertTrue(field, result.startsWith("Use /bid"))
            assertTrue(field, result.contains("dollar amounts"))
        }
    }

    @Test fun bidRejectsDollarsOnPremiumButAcceptsCorrectUnits() {
        assertTrue(grimLocalCommand("/bid sell=120 premium=$25")!!.startsWith("Use /bid"))
        val result = grimLocalCommand("/bid sell=$120 fees=$18 ship=20 profit=30 premium=25% ask=43")!!
        assertTrue(result.startsWith("PASS AT $43 · LIMIT $41"))
        assertTrue(result.contains("projected profit $28.25"))
    }

    @Test fun bidPreservesExactMonetaryBoundaries() {
        // Regression: 33 / 1.1 in doubles is 29.999..., which floored to $29.
        // A $30 bid plus 10% premium fits a $33 budget exactly.
        val result = grimLocalCommand("/bid sell=33 premium=10 ask=30")!!
        assertTrue(result.startsWith("BUY AT $30"))
        assertTrue(result.contains("LIMIT $30"))
    }

    @Test fun bidRejectsExtremeScientificNotationInsteadOfThrowing() {
        // Regression: 1e-2147483647 parses as BigDecimal but threw
        // ArithmeticException in movePointLeft, crashing the screen.
        assertTrue(grimLocalCommand("/bid sell=33 premium=1e-2147483647")!!
            .startsWith("Use /bid"))
        assertTrue(grimLocalCommand("/bid sell=1e2147483647 premium=10")!!
            .startsWith("Use /bid"))
    }

    @Test fun bidEchoesEveryInputSoAssumptionsStayVisible() {
        val result = grimLocalCommand("/bid sell=85 fees=18 ship=12 profit=30 premium=25 ask=40")!!
        assertTrue(result.startsWith("PASS AT $40"))
        assertTrue(result.contains("LIMIT $20"))
        assertTrue(result.contains("sell $85"))
        assertTrue(result.contains("premium 25%"))
    }

    @Test fun bidAsksForMissingRequiredValuesInsteadOfGuessing() {
        assertTrue(grimLocalCommand("/bid premium=25")!!.startsWith("Use /bid"))
        assertTrue(grimLocalCommand("/bid sell=120")!!.startsWith("Use /bid"))
        assertTrue(grimLocalCommand("/bid sell=120 premium=25 premium=15")!!.startsWith("Use /bid"))
        assertTrue(grimLocalCommand("/bid sell=120 premium=-5")!!.startsWith("Use /bid"))
        assertTrue(grimLocalCommand("/bid sell=120 premium=25 tax=8")!!.startsWith("Use /bid"))
    }

    @Test fun bidPassesWhenNoBidFits() {
        val result = grimLocalCommand("/bid sell=40 fees=18 ship=12 profit=30 premium=25")!!
        assertTrue(result.startsWith("PASS · no bid fits"))
    }

    @Test fun dispatchAcceptsAnyWhitespaceAfterCommand() {
        // Regression: a tab after /calc fell through to the model.
        assertEquals("1+1 = 2", grimLocalCommand("/calc\t1+1"))
        assertTrue(grimLocalCommand("/bid\tsell=120 premium=25")!!.startsWith("LIMIT"))
    }

    @Test fun calcTinyResultsAreNotDisplayedAsZero() {
        // Regression: 1/100000 displayed as "= 0", and its negation as "-0".
        assertTrue(grimLocalCommand("/calc 1/100000")!!.endsWith("= 1e-05"))
        assertTrue(grimLocalCommand("/calc 0-1/100000")!!.endsWith("= -1e-05"))
    }

    @Test fun bidDisplaysLargeExactAmounts() {
        // Regression: money routed through Double printed this limit as
        // $1,000,000,000,000,000,000.00.
        val result = grimLocalCommand("/bid sell=999999999999999999 premium=0")!!
        assertTrue(result.contains("LIMIT $999,999,999,999,999,999"))
        assertTrue(result.contains("sell $999,999,999,999,999,999"))
    }

    @Test fun bidEchoesPremiumExactly() {
        assertTrue(grimLocalCommand("/bid sell=120 premium=0.00001")!!
            .contains("premium 0.00001%"))
        assertTrue(grimLocalCommand("/bid sell=120 premium=999999999999999999")!!
            .contains("premium 999,999,999,999,999,999%"))
    }

    @Test fun bidRejectsPasteBombsWithUsage() {
        // Regression: a megabyte of digits spent ~26s in BigDecimal parsing.
        assertTrue(grimLocalCommand("/bid sell=" + "9".repeat(10_000) + " premium=25")!!
            .startsWith("Use /bid"))
        assertTrue(grimLocalCommand("/bid " + "sell=1 ".repeat(1_000))!!
            .startsWith("Use /bid"))
    }

    @Test fun bidNeverPrintsNegativeZeroDollars() {
        val result = grimLocalCommand("/bid sell=0.01 premium=25 ask=0.01")!!
        assertTrue(result.contains("projected profit $0.00"))
    }

    @Test fun otherCommandsAreLeftToExistingDispatch() {
        assertNull(grimLocalCommand("/help"))
        assertNull(grimLocalCommand("/memory"))
        assertNull(grimLocalCommand("/review"))
        assertNull(grimLocalCommand("what remains?"))
    }
}
