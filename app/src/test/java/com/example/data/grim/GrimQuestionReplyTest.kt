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
    @Test fun longHistoryQuestionsKeepWordsBeyondTheCapacityHint() = runTest {
        val prefix = (1..16).joinToString(" ") { "item$it" }
        val full = (1..24).joinToString(" ") { "item$it" }
        val lead = (1..20).joinToString(" ") { "other$it" }
        val turn = GrimExchange("Task", "$lead? $lead? $full? When?")
        val steps = mutableListOf<GrimStep>()
        val reply = generateGrimReply(List(4) { turn }, "Explain.", performance = GrimPerformance()) {
            steps += it.step
            if (it.step == GrimStep.REPAIR) error("Synthetic repair failure")
            "$prefix? $full? When?"
        }
        // The prefix has only 16/24 overlap. Only the two exact repeats should go.
        assertEquals("$prefix?", reply)
        assertEquals(listOf(GrimStep.GENERATE, GrimStep.REPAIR), steps)
    }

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

    @Test fun similarityBoundaryPreservesReplyAndRetryDecisions() = runTest {
        val history = listOf(GrimExchange("Synthetic", "Can the buyer return a damaged item today?"))
        for (extra in listOf("", " locally")) {
            val candidate = "Can the buyer return a damaged item next week$extra?"
            var calls = 0
            val result = generateGrimReply(history, "Explain.", performance = GrimPerformance()) {
                calls++
                if (calls == 1) candidate else "Check the return window."
            }
            // Seven shared words, with ten or eleven in the union.
            assertEquals(if (extra.isEmpty()) 2 else 1, calls)
            assertEquals(if (extra.isEmpty()) "Check the return window." else candidate, result)
        }
    }

    @Test fun denseHistoryKeepsFreshQuestionsWhenRepairFails() = runTest {
        val history = List(6) { index ->
            GrimExchange("Task $index", "Lot $index? Which size? A b c d e?")
        } + GrimExchange("Recent", "Can the buyer return a damaged item today?")
        val steps = mutableListOf<GrimStep>()
        val result = generateGrimReply(history, "Explain.", performance = GrimPerformance()) {
            steps += it.step
            if (it.step == GrimStep.REPAIR) error("Synthetic repair failure")
            "Lot 0? Á b c d e? Can the buyer return a damaged item next week? Which size?"
        }
        // Lot 0 is outside the six-turn window. Á collides with A in the mask.
        // The return question is at exactly 7/10 and the size question is an exact repeat.
        assertEquals("Lot 0? Á b c d e?", result)
        assertEquals(listOf(GrimStep.GENERATE, GrimStep.REPAIR), steps)
    }

    @Test fun statementFollowUpDoesNotLoadSixTurnsForHistoricalQuestions() = runTest {
        val history = object : AbstractList<GrimExchange>() {
            override val size = 8
            override fun get(index: Int): GrimExchange {
                check(index >= size - 3) { "Unexpected access beyond the three context turns" }
                return GrimExchange("Task $index", "Answer $index. Which option?")
            }
        }
        val result = generateGrimReply(history, "Go deeper", performance = GrimPerformance()) {
            "A new detail."
        }
        assertEquals("A new detail.", result)
    }

    @Test fun filteredEchoPreservesWordlessSpansAndChecksRepairAgainstAllSixTurns() = runTest {
        val history = List(6) { index ->
            val answer = when (index) {
                0 -> "What is the deadline?"
                3 -> "A detail. 価格は？ １２３? ÉTÉ?? 📦?"
                else -> "Other answer $index."
            }
            GrimExchange("Task $index", answer)
        }
        val calls = mutableListOf<GrimStep>()
        val result = generateGrimReply(history, "Go deeper", performance = GrimPerformance()) {
            calls += it.step
            if (it.step == GrimStep.GENERATE) "A detail. 📦?"
            else "Check the label. What is the deadline?"
        }
        assertEquals(listOf(GrimStep.GENERATE, GrimStep.REPAIR), calls)
        assertEquals("Check the label.", result)
    }

    @Test fun losingAWordlessSpanDoesNotMakeANewAnswerAnEcho() = runTest {
        val history = listOf(GrimExchange("Task", "A detail. Why? 📦?"))
        val result = generateGrimReply(history, "Go deeper", performance = GrimPerformance()) {
            assertEquals(GrimStep.GENERATE, it.step)
            "A detail."
        }
        assertEquals("A detail.", result)
    }

    @Test fun repeatedQuestionAfterIdeographicStopKeepsAnswerWhenRepairFails() = runTest {
        val history = listOf(GrimExchange("Earlier", "前回の見積もり。送料は?"))
        val steps = mutableListOf<GrimStep>()
        val result = generateGrimReply(history, "Go deeper", performance = GrimPerformance()) {
            steps += it.step
            if (it.step == GrimStep.REPAIR) error("Synthetic failure")
            "送料は税込です。送料は??"
        }
        assertEquals("送料は税込です。", result)
        assertEquals(listOf(GrimStep.GENERATE, GrimStep.REPAIR), steps)
    }

    @Test fun sharedProseDoesNotMakeDistinctShortQuestionsRepeated() = runTest {
        val common = "Check the listed prices against comparable sales in the same market。"
        val history = listOf(GrimExchange("Earlier", common + " When?"))
        val fresh = common + " Where?"
        val steps = mutableListOf<GrimStep>()
        val result = generateGrimReply(history, "Go deeper", performance = GrimPerformance()) {
            steps += it.step
            fresh
        }
        assertEquals(fresh, result)
        assertEquals(listOf(GrimStep.GENERATE), steps)
    }

    @Test fun repairKeepsStatementBeforeQuestionAndFilteredCopiesStillCount() = runTest {
        val history = listOf(GrimExchange("Earlier", "価格は百円です。 What size?"))
        suspend fun turn(repair: String): String {
            val steps = mutableListOf<GrimStep>()
            val result = generateGrimReply(history, "Go deeper", performance = GrimPerformance()) {
                steps += it.step
                if (it.step == GrimStep.REPAIR) repair else "価格は百円です。"
            }
            assertEquals(listOf(GrimStep.GENERATE, GrimStep.REPAIR), steps)
            return result
        }
        assertEquals("送料は別です。", turn("送料は別です。 What size?"))
        assertEquals(GRIM_DEPTH_LIMIT_MESSAGE, turn("価格は百円です。 What size?"))
    }
}
