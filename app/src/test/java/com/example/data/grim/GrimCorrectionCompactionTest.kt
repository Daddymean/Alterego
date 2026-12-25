package com.example.data.grim

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class GrimCorrectionCompactionTest {
    private val corrections = listOf(
        GrimExchange("Sale is $120, fees $18, shipping $12.", "OLDER_ASSISTANT says $90."),
        GrimExchange("Correction: shipping is $20, not $12.", "OLDER_ASSISTANT repeats $90."),
        GrimExchange("What remains?", "Latest answer: $90.")
    )

    private suspend fun allocate(
        history: List<GrimExchange>,
        message: String = "Go deeper.",
        memory: String = "saved note",
        count: suspend (String) -> Int
    ): GrimAllocation {
        val budget = GrimBudget(GrimCapabilities(1024), count)
        var allocation: GrimAllocation? = null
        generateGrimReply(history, message, memory = memory, performance = GrimPerformance()) { req ->
            allocation = budget.allocate(req)
            "A new concrete detail."
        }
        return checkNotNull(allocation)
    }

    @Test fun tightBudgetKeepsChronologicalUserCorrectionNotPriorAssistantGuess() = runBlocking {
        val allocated = allocate(corrections) { prompt ->
            if ("OLDER_ASSISTANT" in prompt) 990 else 700
        }
        assertTrue(allocated.prompt.contains("shipping is $20, not $12"))
        assertTrue(allocated.prompt.indexOf("shipping $12") < allocated.prompt.indexOf("shipping is $20"))
        assertTrue(allocated.prompt.contains("Latest answer"))
        assertTrue(allocated.prompt.contains("saved note"))
        assertTrue(allocated.prompt.contains("Go deeper."))
        assertFalse(allocated.prompt.contains("OLDER_ASSISTANT"))
        assertEquals(324, allocated.outputTokens)
    }

    @Test fun ordinaryHistoryUsesExistingLatestTurnFallback() = runBlocking {
        val history = listOf(GrimExchange("Old topic", "OLDER_ASSISTANT"), GrimExchange("New topic", "Latest answer"))
        val allocated = allocate(history) { if ("OLDER_ASSISTANT" in it) 990 else 700 }
        assertFalse(allocated.prompt.contains("Old topic"))
        assertTrue(allocated.prompt.contains("Latest answer"))
    }

    @Test fun nonNumericCorrectionIsRetainedButOutOfWindowHistoryIsNotRecovered() = runBlocking {
        val history = listOf(GrimExchange("EXCLUDED historical correction: $2", "Old reply"),
            GrimExchange("We are comparing first editions.", "OLDER_ASSISTANT"),
            GrimExchange("Actually, this is a facsimile.", "OLDER_ASSISTANT"),
            GrimExchange("What should I do now?", "Latest answer"))
        val allocated = allocate(history) { if ("OLDER_ASSISTANT" in it) 990 else 700 }
        assertTrue(allocated.prompt.contains("Actually, this is a facsimile."))
        assertTrue(allocated.prompt.contains("We are comparing first editions."))
        assertFalse(allocated.prompt.contains("EXCLUDED historical"))
    }

    @Test fun cannotBuyOutputRoomByDroppingCorrection() = runBlocking {
        val failure = runCatching {
            allocate(corrections) { if ("shipping is $20" in it) 990 else 700 }
        }.exceptionOrNull()
        assertTrue(failure is GrimContextOverflow)
    }

    @Test fun sufficientBudgetKeepsOriginalPromptAndNoExtraTokenizerCalls() = runBlocking {
        var counts = 0
        val allocated = allocate(corrections) { counts++; 300 }
        assertEquals(1, counts)
        assertTrue(allocated.prompt.contains("OLDER_ASSISTANT"))
        assertFalse(allocated.prompt.contains("Newer user corrections win."))
        assertEquals(650, allocated.outputTokens)
    }

    @Test fun repairKeepsCorrectionAndUsesSameBoundedContext() = runBlocking {
        var calls = 0
        val policy = GrimBudget(GrimCapabilities(1024)) { if ("OLDER_ASSISTANT" in it) 990 else 700 }
        val result = generateGrimReply(corrections, "Go deeper.", performance = GrimPerformance()) { req ->
            calls++
            val allocated = policy.allocate(req)
            assertTrue(allocated.prompt.contains("shipping is $20, not $12"))
            assertFalse(allocated.prompt.contains("OLDER_ASSISTANT"))
            if (calls == 1) "Latest answer: $90." else "The $20 correction changes the amount to $82."
        }
        assertEquals(2, calls)
        assertEquals("The $20 correction changes the amount to $82.", result)
    }

    @Test fun reflectionRetainsTwoRecentRepliesAndOnlySelectedEarlierUserStatements() = runBlocking {
        val history = listOf(
            GrimExchange("EXCLUDED older record $1", "Old reply"),
            GrimExchange("I first considered $90.", "OLDER_ASSISTANT"),
            GrimExchange("Correction: I meant $82.", "OLDER_ASSISTANT"),
            GrimExchange("My reason changed.", "OLDER_ASSISTANT"),
            GrimExchange("I prefer keeping options open.", "OLDER_ASSISTANT"),
            GrimExchange("I changed my mind again.", "Recent reply A"),
            GrimExchange("I want to understand why.", "Recent reply B")
        )
        val allocated = allocate(history, message = "Reflect on my thinking.") { if ("OLDER_ASSISTANT" in it) 990 else 700 }
        assertTrue(allocated.prompt.contains("Correction: I meant $82"))
        assertTrue(allocated.prompt.contains("Recent reply A"))
        assertTrue(allocated.prompt.contains("Recent reply B"))
        assertTrue(allocated.prompt.contains("plausible alternative"))
        assertFalse(allocated.prompt.contains("OLDER_ASSISTANT"))
        assertFalse(allocated.prompt.contains("EXCLUDED older record"))
    }
}
