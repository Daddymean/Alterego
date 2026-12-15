package com.example.data.grim

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GrimTrafficWindowTest {
    @Test fun startsOnlyOnResetAndReportsCumulativeAppTraffic() {
        var calls = 0
        var reading = GrimByteCounts(100, 300)
        val window = GrimTrafficWindow { calls++; reading }
        assertTrue(window.report().contains("/stats reset"))
        assertEquals(0, calls)
        window.reset()
        window.downloadRequested()
        reading = GrimByteCounts(125, 399)
        val report = window.report()
        assertTrue(report.contains("25 B sent, 99 B received"))
        assertTrue(report.contains("requests: 1"))
        assertEquals(2, calls)
        assertEquals(report, window.report())
        window.reset()
        val clean = window.report()
        assertTrue(clean.contains("0 B sent, 0 B received"))
        assertTrue(clean.contains("requests: 0"))
    }

    @Test fun invalidReadingsNeverLookLikeZeroTraffic() {
        var reading = GrimByteCounts(42, 43)
        val window = GrimTrafficWindow { reading }
        for (bad in listOf(GrimByteCounts(-1, 43), GrimByteCounts(42, -1),
            GrimByteCounts(41, 50), GrimByteCounts(50, 40))) {
            reading = GrimByteCounts(42, 43)
            window.reset()
            reading = bad
            assertTrue(window.report().contains("unavailable"))
            reading = GrimByteCounts(42, 43)
            assertFalse(window.report().contains("0 B sent"))
        }
    }

    @Test fun unavailablePlatformDoesNotCrashStatsOrDiscloseErrorDetails() {
        val window = GrimTrafficWindow { error("synthetic detail") }
        window.reset()
        val report = window.report()
        assertTrue(report.contains("unavailable"))
        assertFalse(report.contains("synthetic detail"))
    }
}
