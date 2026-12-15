package com.example.data.grim

import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

// GRIM-02: one correction should travel. Synthetic fixtures only,
// including the Field Roadmap Lot 42 numbers.
class GrimBidRecordTest {

    @Before fun resetRecords() = grimResetBidRecordsForTest()

    private fun lot42(premium: String) =
        grimLocalCommand("/bid sell=120 fees=18 ship=12 profit=30 premium=$premium")!!

    @Test fun unitMismatchNeverCreatesOrChangesABidRecord() {
        val command = "/bid sell=$120 fees=$18 ship=20 profit=30 premium=25% ask=43"
        for ((field, valid, invalid) in listOf(
            Triple("sell", "$120", "120%"),
            Triple("fees", "$18", "15%"),
            Triple("ship", "20", "20%"),
            Triple("profit", "30", "30%"),
            Triple("ask", "43", "43%"),
            Triple("premium", "25%", "$25"),
        )) {
            assertEquals(field, BID_USAGE, grimLocalCommand(
                command.replace("$field=$valid", "$field=$invalid")
            ))
        }
        assertTrue(grimBidRecords.history().isEmpty())

        assertTrue(grimLocalCommand(command)!!.startsWith("PASS AT $43 · LIMIT $41"))
        val before = grimBidRecords.current()
        val history = grimBidRecords.history()
        val display = grimLocalCommand("/bid current")
        assertEquals(BID_USAGE, grimLocalCommand("/bid correct premium=15% fees=15%"))
        assertEquals(BID_USAGE, grimLocalCommand("/bid correct premium=$25"))
        assertEquals(before, grimBidRecords.current())
        assertEquals(history, grimBidRecords.history())
        assertEquals(display, grimLocalCommand("/bid current"))
        assertTrue(display!!.contains("projected profit $28.25"))
        assertTrue(grimLocalCommand("/bid correct premium=20%")!!.contains("premium corrected 25% → 20%"))
    }

    @Test fun correctionSupersedesPriorCeilingEverywhere() {
        // $120 - $18 - $12 - $30 = $60 headroom; 15% premium -> LIMIT $52.
        val first = lot42("15")
        assertTrue(first.startsWith("LIMIT $52"))
        assertTrue(first.contains("record #1"))

        // "Premium is 25%, not 15%": ceiling falls to $48, $52 is retired.
        val corrected = grimLocalCommand("/bid correct premium=25")!!
        assertTrue(corrected.startsWith("LIMIT $48"))
        assertTrue(corrected.contains("premium corrected 15% → 25%"))
        assertTrue(corrected.contains("superseded ~~LIMIT $52~~ (record #1)"))
        assertTrue(corrected.contains("record #2"))

        val current = grimLocalCommand("/bid current")!!
        assertTrue(current.contains("Current record #2 · LIMIT $48"))
        assertTrue(current.contains("~~LIMIT $52~~ (record #1, premium 15%)"))
    }

    @Test fun rerunningWithCorrectedPremiumAlsoSupersedes() {
        assertTrue(lot42("15").startsWith("LIMIT $52"))
        val rerun = lot42("25")
        assertTrue(rerun.startsWith("LIMIT $48"))
        assertTrue(rerun.contains("premium corrected 15% → 25%"))
        assertTrue(rerun.contains("superseded ~~LIMIT $52~~"))
    }

    @Test fun delayedStaleResultIsRejected() {
        lot42("15")
        val staleInputs = grimBidRecords.current()!!.inputs
        grimLocalCommand("/bid correct premium=25")
        val current = grimBidRecords.current()!!

        // The delayed 15% result, however it arrives, is not the answer.
        assertFalse(grimAcceptBidResult(1, BID_CALCULATION_VERSION, staleInputs))
        assertFalse(grimAcceptBidResult(current.id, BID_CALCULATION_VERSION, staleInputs))
        assertFalse(grimAcceptBidResult(current.id, BID_CALCULATION_VERSION + 1, current.inputs))
        assertFalse(grimAcceptBidResult(current.id + 1, BID_CALCULATION_VERSION, current.inputs))
        assertTrue(grimAcceptBidResult(current.id, BID_CALCULATION_VERSION, current.inputs))
    }

    @Test fun correctionWithoutRecordAsksInsteadOfReconstructing() {
        val result = grimLocalCommand("/bid correct premium=25")!!
        assertTrue(result.startsWith("No current /bid record to correct"))
        assertTrue(result.contains("nothing is reconstructed"))
        assertTrue(grimLocalCommand("/bid current")!!.startsWith("No /bid record yet"))
    }

    @Test fun correctionAsksForMissingOrInvalidValues() {
        lot42("15")
        assertTrue(grimLocalCommand("/bid correct")!!.startsWith("Correct what?"))
        assertTrue(grimLocalCommand("/bid correct premium=")!!.startsWith("Use /bid"))
        assertTrue(grimLocalCommand("/bid correct premium=-5")!!.startsWith("Use /bid"))
        assertTrue(grimLocalCommand("/bid correct tax=8")!!.startsWith("Use /bid"))
        assertTrue(grimLocalCommand("/bid correct premium=25 premium=15")!!.startsWith("Use /bid"))
        // Failed corrections leave the current record standing.
        assertTrue(grimLocalCommand("/bid current")!!.contains("LIMIT $52"))
    }

    @Test fun hostileCorrectionInputsFailWithUsageNotCrashes() {
        lot42("15")
        assertTrue(grimLocalCommand("/bid correct premium=1e-2147483647")!!
            .startsWith("Use /bid"))
        assertTrue(grimLocalCommand("/bid correct premium=1e2147483647")!!
            .startsWith("Use /bid"))
        assertTrue(grimLocalCommand("/bid correct premium=" + "9".repeat(10_000))!!
            .startsWith("Use /bid"))
        assertTrue(grimLocalCommand("/bid\tcorrect\tpremium=25")!!.startsWith("LIMIT $48"))
    }

    @Test fun identicalRetryDoesNotCreateDuplicateVersion() {
        val first = lot42("15")
        val retry = lot42("15")
        assertEquals(first, retry)
        assertEquals(1, grimBidRecords.history().size)
        assertFalse(retry.contains("superseded"))
    }

    @Test fun sameValueCorrectionLeavesRecordUnchanged() {
        lot42("15")
        val result = grimLocalCommand("/bid correct premium=15")!!
        assertTrue(result.contains("record #1 unchanged"))
        assertEquals(1, grimBidRecords.history().size)
    }

    @Test fun correctingAskRecomputesVerdict() {
        val pass = grimLocalCommand(
            "/bid sell=120 fees=18 ship=12 profit=30 premium=25 ask=50")!!
        assertTrue(pass.startsWith("PASS AT $50"))
        val corrected = grimLocalCommand("/bid correct ask=48")!!
        assertTrue(corrected.startsWith("BUY AT $48"))
        assertTrue(corrected.contains("ask corrected $50 → $48"))
        assertTrue(corrected.contains("superseded ~~LIMIT $48~~"))
    }

    @Test fun exactBoundarySurvivesRecording() {
        // 33 / 1.1 floors to $29 in doubles; the record must keep $30.
        val result = grimLocalCommand("/bid sell=33 premium=10 ask=30")!!
        assertTrue(result.startsWith("BUY AT $30"))
        assertEquals(
            0,
            grimBidRecords.current()!!.ceiling.compareTo(BigDecimal(30)),
        )
    }

    @Test fun currentRecordPreservesAskAndVerdict() {
        // Regression (Codex review, PR #21): /bid current dropped the ask
        // and its BUY/PASS verdict, and the on-screen result is transient,
        // so the recorded decision could not be inspected afterwards.
        grimLocalCommand("/bid sell=120 fees=18 ship=12 profit=30 premium=25 ask=50")
        val current = grimLocalCommand("/bid current")!!
        assertTrue(current.contains("PASS AT $50"))
        assertTrue(current.contains("LIMIT $48"))
        assertTrue(current.contains("projected profit $27.50"))
    }

    @Test fun historyIsBoundedAndIdsAreNeverReused() {
        repeat(MAX_BID_RECORDS + 5) { i ->
            grimLocalCommand("/bid sell=${100 + i} premium=10")
        }
        val history = grimBidRecords.history()
        assertEquals(MAX_BID_RECORDS, history.size)
        assertEquals((MAX_BID_RECORDS + 5).toLong(), grimBidRecords.current()!!.id)
        // An evicted record's delayed result is still rejected.
        val evictedInputs = BidInputs(
            BigDecimal(100), BigDecimal.ZERO, BigDecimal.ZERO,
            BigDecimal.ZERO, BigDecimal(10), null,
        )
        assertFalse(grimAcceptBidResult(1, BID_CALCULATION_VERSION, evictedInputs))
    }
}
