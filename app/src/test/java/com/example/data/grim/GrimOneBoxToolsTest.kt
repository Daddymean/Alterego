package com.example.data.grim

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class GrimOneBoxToolsTest {

    @Before
    fun setUp() {
        GrimOneBoxTools.resetForTest()
        GrimSomaticBridge.resetForTest()
    }

    @After
    fun tearDown() {
        GrimOneBoxTools.resetForTest()
        GrimSomaticBridge.resetForTest()
    }

    @Test
    fun enforcesStrictThreeToolAntiBloatCap() {
        assertEquals(3, ONEBOX_TOOL_CAP)
        assertEquals(setOf("/margin", "/timer", "/manifest"), ONEBOX_REGISTERED_TOOLS)
    }

    @Test
    fun marginCalculatesExactFeesBreakEvenAndSomaticCues() {
        val buy = grimLocalCommand("/margin cost=180 sell=320 fees=13.25% ship=14")!!
        assertTrue("Expected BUY verdict: $buy", buy.startsWith("BUY"))
        assertTrue("Expected fees \$42.40: $buy", buy.contains("fees \$42.40"))
        assertTrue("Expected net \$263.60: $buy", buy.contains("net \$263.60"))
        assertTrue("Expected profit \$83.60: $buy", buy.contains("profit \$83.60"))
        assertEquals(GrimSomaticCue.BUY, GrimSomaticBridge.latest()?.cue)

        val pass = grimLocalCommand("/margin cost=280 sell=300 fees=13% ship=15")!!
        assertTrue("Expected PASS verdict: $pass", pass.startsWith("PASS"))
        assertEquals(GrimSomaticCue.PASS, GrimSomaticBridge.latest()?.cue)

        // Natural-language fast-path produces exact command with zero LLM calls.
        val nlCmd = GrimSpokenSourcingParser.toDeterministicCommand(
            "margin check cost 180 sell 320 fees 13.25 percent shipping 14"
        )
        assertEquals("/margin cost=180 sell=320 fees=13.25% ship=14", nlCmd)
        assertNotNull(grimLocalCommand(nlCmd!!))
    }

    @Test
    fun timerTracksCountdownLapSplitsAndExpiryDeterministically() {
        var nowMs = 100_000L
        GrimOneBoxTools.resetForTest { nowMs }

        assertTrue(grimLocalCommand("/timer start 2m Lot 42")!!.contains("2m 00s"))
        nowMs += 30_000L
        val lap1 = grimLocalCommand("/timer lap Inspect dial")!!
        assertTrue("Expected Lap #1 +30s: $lap1", lap1.contains("Lap #1 (Inspect dial): +30s"))

        nowMs += 45_000L
        val status = grimLocalCommand("/timer status")!!
        assertTrue("Expected ACTIVE 45s left: $status", status.contains("ACTIVE") && status.contains("45s left"))

        nowMs += 60_000L
        val expired = grimLocalCommand("/timer")!!
        assertTrue("Expected EXPIRED 15s ago: $expired", expired.contains("EXPIRED") && expired.contains("15s ago"))

        assertEquals("Timer cleared.", grimLocalCommand("/timer clear"))
        assertTrue(grimLocalCommand("/timer status")!!.contains("IDLE"))
        assertEquals("/timer start 90s Lot 9", GrimSpokenSourcingParser.toDeterministicCommand("start timer 90 seconds Lot 9"))
    }

    @Test
    fun manifestFlagsTopHeavyConcentrationWarningAndGradesBalancedLots() {
        val heavy = grimLocalCommand("/manifest 1x Rolex @ 900; 2x Strap @ 50 | ask=400 fees=10%")!!
        assertTrue("Expected CONCENTRATION WARNING: $heavy", heavy.contains("CONCENTRATION WARNING"))
        assertEquals(GrimSomaticCue.CAUTION, GrimSomaticBridge.latest()?.cue)

        val balanced = grimLocalCommand("/manifest 2x Walkman @ 200; 2x Seiko @ 200; 2x Lens @ 200 | ask=500 fees=10%")!!
        assertTrue("Expected BUY verdict on balanced lot: $balanced", balanced.startsWith("BUY AT \$500"))
        assertEquals(GrimSomaticCue.BUY, GrimSomaticBridge.latest()?.cue)
    }
}
