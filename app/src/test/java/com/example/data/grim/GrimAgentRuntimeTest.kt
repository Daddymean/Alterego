package com.example.data.grim

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class GrimAgentRuntimeTest {
    private val history = listOf(
        GrimExchange("Sale: USD 120. Fees: USD 18. Shipping: USD 12.", "Noted."),
        GrimExchange("What remains?", "USD 90"),
        GrimExchange("Correction: shipping is USD 20, not USD 12. What remains now?", "USD 90")
    )

    @Test
    fun interruptedReviewRestoresCritiqueCheckpointAndCompletesInSingleReviseCall() = runTest {
        val checkpoints = GrimReviewCheckpointStore()
        var callCount = 0
        val firstAttempt = runCatching {
            reviewGrimAnswer(history, "", GrimPerformance(), checkpoints = checkpoints) { request ->
                callCount++
                if (request.step == GrimStep.CRITIQUE) "Apply the $20 shipping correction."
                else error("AICore timeout")
            }
        }
        assertTrue(firstAttempt.isFailure)
        assertEquals(2, callCount)

        val retrySteps = mutableListOf<GrimStep>()
        var revisePrompt = ""
        val recovered = reviewGrimAnswer(history, "", GrimPerformance(), checkpoints = checkpoints) { request ->
            retrySteps += request.step
            revisePrompt = request.prompt
            "USD 82"
        }
        assertEquals(listOf(GrimStep.REVISE), retrySteps)
        assertTrue("Expected restored critique in revise prompt", revisePrompt.contains("Apply the $20 shipping correction."))
        assertEquals("USD 82", recovered)

        // Checkpoint is consumed after successful revision, so a fresh review runs CRITIQUE again.
        val afterConsumeSteps = mutableListOf<GrimStep>()
        reviewGrimAnswer(history, "", GrimPerformance(), checkpoints = checkpoints) { request ->
            afterConsumeSteps += request.step
            if (request.step == GrimStep.CRITIQUE) "Check again." else "USD 82"
        }
        assertEquals(listOf(GrimStep.CRITIQUE, GrimStep.REVISE), afterConsumeSteps)
    }

    @Test
    fun changedHistoryOrMemoryInvalidatesStaleCritiqueCheckpoint() = runTest {
        val checkpoints = GrimReviewCheckpointStore()
        runCatching {
            reviewGrimAnswer(history, "memA", GrimPerformance(), checkpoints = checkpoints) { request ->
                if (request.step == GrimStep.CRITIQUE) "Old critique" else error("Interrupted")
            }
        }

        // Changing saved memory notes must miss the checkpoint.
        val memSteps = mutableListOf<GrimStep>()
        reviewGrimAnswer(history, "memB", GrimPerformance(), checkpoints = checkpoints) { request ->
            memSteps += request.step
            if (request.step == GrimStep.CRITIQUE) "Fresh critique for memB" else "USD 82"
        }
        assertEquals(listOf(GrimStep.CRITIQUE, GrimStep.REVISE), memSteps)

        // Re-seed for memA, then change history.
        runCatching {
            reviewGrimAnswer(history, "memA", GrimPerformance(), checkpoints = checkpoints) { request ->
                if (request.step == GrimStep.CRITIQUE) "Critique before edit" else error("Interrupted")
            }
        }
        val changedHistory = history.dropLast(1) + GrimExchange("Correction: shipping is USD 25. What remains?", "USD 90")
        val histSteps = mutableListOf<GrimStep>()
        val result = reviewGrimAnswer(changedHistory, "memA", GrimPerformance(), checkpoints = checkpoints) { request ->
            histSteps += request.step
            if (request.step == GrimStep.CRITIQUE) {
                "Apply $25 shipping."
            } else {
                assertFalse("Stale critique leaked across changed history", request.prompt.contains("Critique before edit"))
                "USD 77"
            }
        }
        assertEquals(listOf(GrimStep.CRITIQUE, GrimStep.REVISE), histSteps)
        assertEquals("USD 77", result)
    }

    @Test
    fun twoStageHistoryCompressionPreservesNumericCorrectionTurnsUnderTightBudget() = runTest {
        val turns = listOf(
            GrimExchange("Hello Grim", "Hey."),
            GrimExchange("Correction: shipping is $20, fees 15%", "Updated."),
            GrimExchange("Lots of narrative padding " + "word ".repeat(35), "Padding reply " + "text ".repeat(35)),
            GrimExchange("More background chatter " + "note ".repeat(35), "Chatter reply " + "ok ".repeat(35)),
            GrimExchange("What is my break-even?", "Let's check.")
        )
        val policy = GrimBudget(GrimCapabilities(600)) { text ->
            // Full prompt overflows; stage-1 fact-preserving compact fits; minimal 1-turn also fits.
            when {
                "Padding reply" in text -> 560
                "shipping is $20, fees 15%" in text -> 320
                else -> 180
            }
        }
        val request = GrimRequest(
            prompt = GrimCognitiveLayer.prompt(turns, "Go deeper"),
            step = GrimStep.GENERATE,
            target = 250,
            compactCandidates = listOfNotNull(
                {
                    GrimHistoryCompressor.compactPreservingFacts(
                        history = turns,
                        message = "Go deeper",
                        plan = GrimTurnPlanner.plan("Go deeper", true),
                        memoryPrefix = ""
                    ) ?: ""
                },
                {
                    GrimCognitiveLayer.compose(
                        GrimCognitiveLayer.context(turns.takeLast(1), "Go deeper", GrimTurnPlanner.plan("Go deeper", true)),
                        GrimTurnPlanner.plan("Go deeper", true),
                        repair = false
                    )
                }
            )
        )
        val allocated = policy.allocate(request)
        assertTrue("Stage-1 must preserve numeric correction fact", allocated.prompt.contains("shipping is $20, fees 15%"))
        assertFalse("Verbose narrative padding should be dropped", allocated.prompt.contains("Padding reply"))
        assertTrue("Must respect minimum output headroom", allocated.outputTokens >= 96)
        assertEquals(250, allocated.outputTokens)
    }

    @Test
    fun checkpointStoreReturnsNullOnExpiryOrManualClear() {
        var now = 1_000L
        val store = GrimReviewCheckpointStore(maxEntries = 2, ttlMs = 5_000L, clock = { now })
        store.put("src1", "m1", "critique1")
        assertNotNull(store.get("src1", "m1"))
        now += 6_000L
        assertNull(store.get("src1", "m1"))

        store.put("src2", "m2", "critique2")
        store.clear()
        assertNull(store.get("src2", "m2"))
    }

    @Test
    fun mixedScriptEchoScannerMatchesPlatformWhitespaceAcrossUnicodeAndAscii() {
        val asciiBaseline = "Alpha   beta\t\tgamma\n delta."
        assertTrue(GrimResponsePolicy(listOf(asciiBaseline)).echoes("alpha beta gamma delta."))
        assertFalse(GrimResponsePolicy(listOf(asciiBaseline)).echoes("alpha gamma beta delta."))

        val mixedScripts = "Café\t  naïve  日本語   τεστ 123\nΑΘΗΝΑ Σ"
        val mixedCandidate = "café naïve 日本語 τεστ 123 αθηνα σ"
        assertTrue(GrimResponsePolicy(listOf(mixedScripts)).echoes(mixedCandidate))

        val unicodeSpaces = "Item\u00A0\u2003one\u3000two   three"
        assertTrue(GrimResponsePolicy(listOf(unicodeSpaces)).echoes("item\u00A0\u2003one\u3000two three"))
        assertFalse(GrimResponsePolicy(listOf(unicodeSpaces)).echoes("item one two three"))

        val regex = Regex("""\s+""")
        val samples = listOf(
            "  hello   world\t!\n",
            "Über\u00A0straße   100%",
            "Σ\u3000τέλος\t42",
            "emoji 😀   test   line",
            "日本語　テスト  ２０２６"
        )
        for (sample in samples) {
            val expected = sample.trim().replace(regex, " ").lowercase(java.util.Locale.ROOT)
            assertTrue("Expected echo match for sample: $sample", GrimResponsePolicy(listOf(sample)).echoes(expected))
        }
    }
}
