package com.example.data.grim

import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class GrimGroundedReviewTest {
    private val history = listOf(
        GrimExchange("Sale: USD 120. Fees: USD 18. Shipping: USD 12.", "Noted."),
        GrimExchange("What remains?", "USD 90"),
        GrimExchange("Correction: shipping is USD 20, not USD 12. What remains now?", "USD 90")
    )

    @Test fun bothPassesKeepTheOriginalFiguresAndCorrectionAcrossRepeatedReviews() = runTest {
        var turns = history
        repeat(2) {
            val requests = mutableListOf<GrimRequest>()
            val result = reviewGrimAnswer(turns, "", GrimPerformance()) { request ->
                requests += request
                if (request.step == GrimStep.CRITIQUE) "Apply the shipping correction." else "USD 82"
            }
            assertEquals(listOf(GrimStep.CRITIQUE, GrimStep.REVISE), requests.map { it.step })
            requests.forEach {
                val prompt = it.prompt
                assertTrue(prompt.contains("Sale: USD 120. Fees: USD 18. Shipping: USD 12."))
                assertTrue(prompt.contains("shipping is USD 20, not USD 12"))
                assertTrue(prompt.indexOf("Fees: USD 18") < prompt.indexOf("shipping is USD 20"))
                assertTrue(prompt.contains("Use the newest user correction"))
            }
            assertEquals("USD 82", result)
            turns = turns + GrimExchange("/review", result)
        }
    }

    @Test fun cancelledModelOutputCannotAdvanceOrCompleteReview() = runTest {
        for (cancelAt in listOf(GrimStep.CRITIQUE, GrimStep.REVISE)) {
            val calls = mutableListOf<GrimStep>()
            var returned = false
            val run = async {
                reviewGrimAnswer(history, "", GrimPerformance()) {
                    calls += it.step
                    if (it.step == cancelAt) currentCoroutineContext().cancel()
                    "Late result"
                }
                returned = true
            }
            run.join()
            assertTrue(run.isCancelled)
            assertFalse(returned)
            assertEquals(if (cancelAt == GrimStep.CRITIQUE) listOf(GrimStep.CRITIQUE) else
                listOf(GrimStep.CRITIQUE, GrimStep.REVISE), calls)
        }
    }
    @Test fun missingSourceProducesNoReplyAndStopsAtTheReportingPass() = runTest {
        for (missingAt in listOf(GrimStep.CRITIQUE, GrimStep.REVISE)) {
            val calls = mutableListOf<GrimStep>()
            val result = runCatching {
                reviewGrimAnswer(history, "", GrimPerformance()) {
                    calls += it.step
                    if (it.step == missingAt) "NEED_CONTEXT" else "Check the source."
                }
            }
            assertTrue(result.exceptionOrNull() is GrimReviewNeedsContext)
            assertEquals(if (missingAt == GrimStep.CRITIQUE) listOf(GrimStep.CRITIQUE) else
                listOf(GrimStep.CRITIQUE, GrimStep.REVISE), calls)
        }
    }

    @Test fun contextIsBoundedAndNeverUsesEarlierModelRepliesAsEvidence() = runTest {
        val turns = List(8) { GrimExchange("USER_INPUT_$it", "MODEL_GUESS_$it") } + history
        reviewGrimAnswer(turns, "", GrimPerformance()) {
            assertFalse(it.prompt.contains("USER_INPUT_0"))
            assertFalse(it.prompt.contains("MODEL_GUESS_"))
            assertFalse(it.prompt.contains("Saved user notes:"))
            "OK"
        }
    }
}
