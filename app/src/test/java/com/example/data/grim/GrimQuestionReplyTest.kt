package com.example.data.grim

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class GrimQuestionReplyTest {
    @Test fun longStatementSurvivesRepeatedQuestionAndRepair() = runTest {
        val tail = "fresh detail ".repeat(150).trim()
        val history = List(6) { GrimExchange("Synthetic turn", "Which choice? " + "prior ".repeat(700)) }
        val steps = mutableListOf<GrimStep>()
        val reply = generateGrimReply(history, "Explain.", performance = GrimPerformance()) {
            steps += it.step
            if (it.step == GrimStep.GENERATE) "Which choice?? First attempt."
            else "Another question? $tail"
        }
        assertEquals(listOf(GrimStep.GENERATE, GrimStep.REPAIR), steps)
        assertEquals(tail, reply)
    }
}
