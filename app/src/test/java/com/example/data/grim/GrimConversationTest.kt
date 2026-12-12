package com.example.data.grim

import android.content.Context
import androidx.test.core.app.ApplicationProvider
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
class GrimConversationTest {
    private val prefs = ApplicationProvider.getApplicationContext<Context>()
        .getSharedPreferences("grim_test", Context.MODE_PRIVATE)

    @Test fun exchangesPersistAndCanBeClearedWithoutTouchingOtherPreferences() = runTest {
        prefs.edit().clear().putString("unrelated", "keep").commit()
        val store = GrimHistory(prefs)
        store.save(listOf(GrimExchange("Synthetic message", "Synthetic reply")))
        assertEquals(listOf(GrimExchange("Synthetic message", "Synthetic reply")), GrimHistory(prefs).load())
        store.save(emptyList())
        assertTrue(GrimHistory(prefs).load().isEmpty())
        assertEquals("keep", prefs.getString("unrelated", null))
    }

    @Test fun promptUsesOnlyRecentChatAndKeepsTheCurrentMessage() {
        val old = GrimExchange("Out of bounds", "Out of bounds")
        val recent = GrimExchange("Previous turn", "Previous reply")
        val prompt = grimPrompt(listOf(old, recent, recent, recent), "Current message")
        assertFalse(prompt.contains("Out of bounds"))
        assertTrue(prompt.contains("Previous reply"))
        assertTrue(prompt.contains("Current message"))
    }

    @Test fun rephrasedQuestionGetsOneAnswerFirstRetry() = runTest {
        val history = listOf(GrimExchange("A dilemma", "What feels like the biggest obstacle?"))
        val prompts = mutableListOf<String>()
        val reply = generateGrimReply(history, "Tell me what to do next.") { prompt ->
            prompts += prompt.prompt
            if (prompts.size == 1) "What feels like the biggest obstacle right now?"
            else "Pick the smallest reversible step and do it before dinner."
        }
        assertEquals(2, prompts.size)
        assertTrue(prompts[0].contains("Answer the latest message first"))
        assertTrue(prompts[1].contains("Do not ask any follow-up questions"))
        assertEquals("Pick the smallest reversible step and do it before dinner.", reply)
    }

    @Test fun repeatedRetryKeepsTheUsefulPartWithoutTheQuestion() = runTest {
        val history = listOf(GrimExchange("A dilemma", "What is stopping you?"))
        var calls = 0
        val reply = generateGrimReply(history, "I already told you.") {
            calls++
            if (calls == 1) "Set a ten-minute timer. What is stopping you?"
            else "What is stopping you?"
        }
        assertEquals(2, calls)
        assertEquals("Set a ten-minute timer.", reply)
    }

    @Test fun genuinelyNewQuestionDoesNotTriggerAnotherGeneration() = runTest {
        val history = listOf(GrimExchange("A dilemma", "What is stopping you?"))
        var calls = 0
        val reply = generateGrimReply(history, "Help me choose a phone plan.") {
            calls++
            "Compare the monthly costs. What is your current data limit?"
        }
        assertEquals(1, calls)
        assertTrue(reply.endsWith("What is your current data limit?"))
    }

    @Test fun expansionKeepsPreviousAnswerAndRetriesAnEcho() = runTest {
        val summary = "Prices rise when supply is scarce and collector demand grows."
        val more = "Distinguish scarcity from demand: a rare pressing can still sit unsold for months. Compare actual sale dates and conditions, then count how many buyers showed up, not how many copies are currently listed."
        val prompts = mutableListOf<String>()
        val result = generateGrimReply(listOf(GrimExchange("Why do prices rise?", summary)), "Give me an expanded answer.") {
            prompts += it.prompt
            if (prompts.size == 1) summary else more
        }
        assertEquals(2, prompts.size)
        assertTrue(prompts[0].contains(summary))
        assertTrue(prompts[0].contains("Add new substance"))
        assertTrue(prompts[1].contains("do not paraphrase the earlier reply"))
        assertEquals(more, result)
    }

    @Test fun admittingLimitsIsBetterThanPrintingTheSameAnswerTwice() = runTest {
        val summary = "Prices rise when collector demand outpaces supply."
        var calls = 0
        val result = generateGrimReply(listOf(GrimExchange("Why do prices rise?", summary)), "Go deeper.") {
            calls++
            summary
        }
        assertEquals(2, calls)
        assertEquals(GRIM_DEPTH_LIMIT_MESSAGE, result)
    }

    @Test fun expansionKeepsConcreteNewDetailsWithoutForcingASecondPass() = runTest {
        val previous = "Prices rise when collector demand outpaces supply."
        val expanded = "Prices rise when collector demand outpaces supply. Compare transaction prices, sell-through rates, and time on market. Two sold listings in a year tell you less than ten sales in a month."
        var calls = 0
        val result = generateGrimReply(listOf(GrimExchange("Why do prices rise?", previous)), "Explain in more detail.") {
            calls++
            expanded
        }
        assertEquals(1, calls)
        assertEquals(expanded, result)
    }

    @Test fun thoughtExperimentsAreNotReadAsConfessions() {
        val prompt = grimPrompt(emptyList(), "Play devil's advocate about a town that bans private cars.")
        assertTrue(prompt.contains("exploration, not as confessions"))
        assertTrue(prompt.contains("Steelman an opposing view"))
        assertTrue(prompt.contains("tentative interpretations they can reject"))
        assertTrue(prompt.contains("Never pressure them to disclose more"))
        assertTrue(prompt.contains("bans private cars"))
    }

    @Test fun reflectionIsRequestedAndGroundedInRecentUserChoices() {
        val prior = GrimExchange("I want fewer obligations even if it means earning less.", "That is a tradeoff.")
        val history = listOf(prior) + List(4) { GrimExchange("Weigh a different option.", "Here is a comparison.") }
        val explore = grimPrompt(history, "What if nobody needed a car?")
        val reflect = grimPrompt(history, "Reflect: What pattern do you notice?")
        assertFalse(explore.contains("one grounded observation"))
        assertFalse(explore.contains(prior.message))
        assertTrue(reflect.contains(prior.message))
        assertTrue(reflect.contains("one grounded observation"))
        assertTrue(reflect.contains("plausible alternative"))
        assertTrue(reflect.contains("not evidence they endorse it"))
    }
    @Test fun expansionRetriesRecycledAnswer() = runTest {
        val prior = "People may enjoy novelty and a sense of discovery."
        var calls = 0
        val reply = generateGrimReply(listOf(GrimExchange("Why?", prior)), "Expand on that") {
            calls++
            if (calls == 1) prior else "Novelty can motivate exploration, while familiarity can provide comfort."
        }
        assertEquals(2, calls)
        assertTrue(reply.contains("familiarity"))
    }

    @Test fun hypotheticalExplorationDoesNotImplyEndorsement() {
        assertEquals(GrimIntent.EXPLORE, GrimCognitiveLayer.intent("What if society changed?"))
        assertTrue(grimPrompt(emptyList(), "What if society changed?").contains("Do not infer beliefs"))
    }

    @Test fun depthAndReflectionComposeWithoutLosingContext() {
        val history = listOf(GrimExchange("My earlier choice", "A prior reply")) +
            List(4) { GrimExchange("Another choice", "A comparison") }
        val message = "Reflect on my thinking in more detail."
        val plan = GrimTurnPlanner.plan(message, true)
        assertEquals(GrimIntent.REFLECT, plan.intent)
        assertTrue(plan.expanded)
        assertFalse(plan.followUp)
        assertEquals(650, plan.maxOutputTokens)
        val prompt = GrimCognitiveLayer.prompt(history, message, plan = plan)
        assertTrue(prompt.contains("My earlier choice"))
        assertTrue(prompt.contains("one grounded observation"))
        assertTrue(prompt.contains("detailed, self-contained answer"))
    }

    @Test fun depthOnNewTopicDoesNotApplyPreviousAnswerConstraint() = runTest {
        val earlier = "The buyer pays before the seller ships."
        val message = "Explain shipping insurance in detail."
        val history = listOf(GrimExchange("Payment timing?", earlier))
        val plan = GrimTurnPlanner.plan(message, true)
        assertTrue(plan.expanded)
        assertFalse(plan.followUp)
        assertFalse(GrimCognitiveLayer.prompt(history, message, plan = plan).contains("Add new substance"))
        var calls = 0
        val reply = generateGrimReply(history, message) { calls++; earlier }
        assertEquals(1, calls)
        assertEquals(earlier, reply)
    }

    @Test fun orderAndNegationChangesAreNotEchoes() = runTest {
        val earlier = "The buyer pays before the seller ships."
        val history = listOf(GrimExchange("Payment timing?", earlier))
        for (changed in listOf("The seller ships before the buyer pays.", "The buyer does not pay before the seller ships.")) {
            var calls = 0
            val result = generateGrimReply(history, "Go deeper.") { calls++; changed }
            assertEquals(1, calls)
            assertEquals(changed, result)
        }
        assertTrue(GrimResponsePolicy.echoes("  THE buyer pays before the seller ships. ", listOf(earlier)))
    }

    @Test fun expandedExplorationKeepsItsIntent() {
        val plan = GrimTurnPlanner.plan("Imagine a car-free city in detail.", false)
        assertEquals(GrimIntent.EXPLORE, plan.intent)
        assertTrue(plan.expanded)
        assertFalse(plan.followUp)
    }

    @Test fun retryCancellationIsNotConvertedIntoLimitMessage() = runTest {
        val prior = "A previous answer."
        var calls = 0
        var cancelled = false
        try {
            generateGrimReply(listOf(GrimExchange("Why?", prior)), "Go deeper.") {
                if (++calls == 1) prior else throw kotlinx.coroutines.CancellationException("test")
            }
        } catch (_: kotlinx.coroutines.CancellationException) {
            cancelled = true
        }
        assertTrue(cancelled)
        assertEquals(2, calls)
    }

    @Test fun directTurnSkipsSpecializedInstructionsAndUsesOneGeneration() = runTest {
        var calls = 0
        val answer = generateGrimReply(emptyList(), "Write a thank you note.") {
            calls++
            assertFalse(it.prompt.contains("Recent chat:"))
            assertFalse(it.prompt.contains("Steelman"))
            assertFalse(it.prompt.contains("one grounded observation"))
            assertFalse(it.prompt.contains("Add new substance"))
            "Thank you for helping."
        }
        assertEquals(1, calls)
        assertEquals("Thank you for helping.", answer)
    }

    @Test fun localCommandsAreExactAndCaseInsensitive() {
        assertEquals(GrimCommand.COUNT, GrimCommand.parse(" /COUNT "))
        assertTrue(GrimCommand.COUNT.result(3).startsWith("3 of "))
        assertTrue(GrimCommand.parse("/help with this") == null)
        assertTrue(GrimCommand.parse("what is /privacy") == null)
    }

    @Test fun corruptHistoryIsPreservedUntilExplicitlyCleared() = runTest {
        prefs.edit().putString("exchanges", "broken").commit()
        val store = GrimHistory(prefs)
        assertTrue(runCatching { store.load() }.isFailure)
        assertEquals("broken", prefs.getString("exchanges", null))
        store.save(emptyList())
        assertTrue(store.load().isEmpty())
    }

    @Test fun explicitMemorySurvivesReopenAndCorrectsOnlyMatchingTopics() = runTest {
        prefs.edit().clear().commit()
        GrimMemory(prefs).execute("/remember auction = compare sold prices")
        val reopened = GrimMemory(prefs)
        assertEquals("", reopened.recall("auctioneer").json)
        assertTrue(reopened.recall("An AUCTION?").json.contains("sold prices"))
        reopened.execute("/correct auction = include fees")
        assertFalse(reopened.recall("auction").json.contains("sold prices"))
        assertTrue(reopened.recall("auction").json.contains("include fees"))
        reopened.execute("/forget auction")
        assertEquals("", GrimMemory(prefs).recall("auction").json)
    }

    @Test fun reviewUsesPreviousRevisionAndStopsAfterTwoCalls() = runTest {
        val history = listOf(GrimExchange("Original request", "First attempt"), GrimExchange("/review", "Revision"))
        val calls = mutableListOf<String>()
        val result = reviewGrimAnswer(history, "") {
            calls += it.prompt
            if (calls.size == 1) "Missing example" else "Improved revision"
        }
        assertEquals(2, calls.size)
        assertTrue(calls.first().contains("Original request"))
        assertTrue(calls.first().contains("Revision"))
        assertTrue(calls.last().contains("Missing example"))
        assertEquals("Improved revision", result)
    }

    @Test fun boundedMeasurementsAgeOutAndContainOnlyStageTotals() {
        val stats = GrimPerformance()
        stats.record(GrimStep.SAVE, 500_000_000, 20)
        stats.record(GrimStep.PLAN, 1_000_000, 1)
        assertEquals(GrimStep.SAVE, stats.slowest())
        repeat(96) { stats.record(GrimStep.PLAN, 2_000_000, 1) }
        assertEquals(GrimStep.PLAN, stats.slowest())
        assertFalse(stats.report().contains("SAVE"))
        assertTrue(stats.report().contains("192 elapsed"))
    }

    @Test fun expensiveReviewSkipsUnnecessaryRevision() = runTest {
        val stats = GrimPerformance()
        stats.record(GrimStep.REVISE, 100_000_000, 0)
        var calls = 0
        val result = reviewGrimAnswer(listOf(GrimExchange("Question", "Sound answer")), "", stats) {
            calls++
            assertTrue(it.prompt.contains("KEEP"))
            "KEEP"
        }
        assertEquals(1, calls)
        assertEquals("Sound answer", result)
    }

    @Test fun expensiveInferenceKeepsCompleteAnswerWithoutRegenerating() = runTest {
        val stats = GrimPerformance()
        stats.record(GrimStep.GENERATE, 500_000_000, 0)
        val answer = "Compare completed sales for the same edition and condition. Deduct shipping and marketplace fees before deciding how much to bid."
        val question = "What is stopping you?"
        var calls = 0
        val result = generateGrimReply(listOf(GrimExchange("Earlier", question)), "How should I bid?", performance = stats) {
            calls++
            "$answer $question"
        }
        assertEquals(answer, result)
        assertEquals(1, calls)
    }

    @Test fun followUpCannotRecycleAnswerByDroppingItsQuestion() = runTest {
        val earlier = "Compare actual sales. What is your budget?"
        val history = listOf(GrimExchange("How should I buy?", earlier))
        for (candidate in listOf(earlier, "Compare actual sales.")) {
            var calls = 0
            val reply = generateGrimReply(history, "Go deeper.") {
                calls++
                candidate
            }
            assertEquals(2, calls)
            assertEquals(GRIM_DEPTH_LIMIT_MESSAGE, reply)
        }
    }

    @Test fun followUpRepairKeepsNewSubstanceAfterRepeatedQuestionIsRemoved() = runTest {
        val earlier = "Compare actual sales. What is your budget?"
        var calls = 0
        val reply = generateGrimReply(listOf(GrimExchange("How should I buy?", earlier)), "Go deeper.") {
            calls++
            if (calls == 1) earlier else "Compare net proceeds after fees. What is your budget?"
        }
        assertEquals(2, calls)
        assertEquals("Compare net proceeds after fees.", reply)
    }

    @Test fun followUpPreservesChangedMeaningWithReusedVocabulary() = runTest {
        var calls = 0
        val reply = generateGrimReply(
            listOf(GrimExchange("Should I buy?", "Buy the item. What is your budget?")),
            "Go deeper."
        ) {
            calls++
            "Do not buy the item."
        }
        assertEquals(1, calls)
        assertEquals("Do not buy the item.", reply)
    }

    @Test fun shortRequestAvoidsTokenizerAndCompaction() = runTest {
        val policy = GrimBudget(GrimCapabilities(4096)) { error("unexpected token count") }
        val request = GrimRequest("Short question", GrimStep.GENERATE, 384) { error("unexpected compaction") }
        assertEquals(GrimAllocation(request.prompt, 384), policy.allocate(request))
    }

    @Test fun tightBudgetKeepsLatestRequestAndAttachedNotes() = runTest {
        val history = listOf(GrimExchange("Old topic", "Earlier"), GrimExchange("Recent topic", "Current"))
        var counts = 0
        val policy = GrimBudget(GrimCapabilities(1024)) { text ->
            counts++
            if ("Old topic" in text) 999 else 812
        }
        generateGrimReply(history, "Go deeper", memory = "Saved topic") { request ->
            val result = policy.allocate(request)
            assertFalse("Old topic" in result.prompt)
            assertTrue("Current" in result.prompt)
            assertTrue("Saved topic" in result.prompt)
            assertTrue("Go deeper" in result.prompt)
            assertEquals(212, result.outputTokens)
            "A new detail."
        }
        assertEquals(2, counts)
    }

    @Test fun fullReviewNeverSilentlyDropsTheEndOfAnAnswer() = runTest {
        val history = listOf(GrimExchange("Original", "x".repeat(3400) + "final detail"))
        val policy = GrimBudget(GrimCapabilities(1024)) { 980 }
        val failure = runCatching {
            reviewGrimAnswer(history, "") {
                assertTrue(it.prompt.contains("final detail"))
                policy.allocate(it)
                error("oversize request should stop before inference")
            }
        }.exceptionOrNull()
        assertTrue(failure is GrimContextOverflow)
    }

    @Test fun recallPausePersistsWithoutErasingOrOverwritingNotes() = runTest {
        prefs.edit().clear().commit()
        val memory = GrimMemory(prefs)
        memory.execute("/remember always = plain text")
        memory.execute("/remember books = check editions")
        val duplicate = memory.execute("/remember books = overwrite")
        assertEquals("/remember books = overwrite", duplicate.draft)
        memory.execute("/memory off")
        val reopened = GrimMemory(prefs)
        assertEquals(GrimRecall(), reopened.recall("books"))
        assertTrue(reopened.execute("/memory").message.contains("check editions"))
        reopened.execute("/memory on")
        assertEquals(listOf("always", "books"), reopened.recall("Books, books!").topics)
    }

    @Test fun historyReadsLegacyRowsAndPersistsOnlyAttachedTopicNames() = runTest {
        prefs.edit().clear().putString("exchanges", """[{"message":"hi","reply":"hello"}]""").commit()
        val history = GrimHistory(prefs)
        val old = history.load().single()
        assertTrue(old.memoryTopics.isEmpty())
        val latest = GrimExchange("Question", "Reply", listOf("always", "books"))
        history.save(listOf(old, latest))
        assertEquals(latest, GrimHistory(prefs).load().last())
        assertFalse(grimPrompt(listOf(latest), "Next").contains("books"))
    }

    @Test fun preferenceSuggestionIsAnEditableDraftOnly() {
        assertEquals("/remember always = I prefer short answers", preferenceDraft("I prefer short answers"))
        assertEquals(null, preferenceDraft("What if I prefer short answers?"))
        assertEquals(null, preferenceDraft("I prefer " + "x".repeat(240)))
    }

    @Test fun resettingTheWindowClearsPreviousHotspots() {
        val stats = GrimPerformance()
        stats.record(GrimStep.BUDGET, 10_000_000, 7)
        stats.record(GrimStep.GENERATE, 30_000_000, 1)
        assertTrue(stats.report().contains("Most app CPU time: BUDGET"))
        assertEquals(GrimStep.GENERATE, stats.slowest())
        stats.reset()
        assertEquals(null, stats.slowest())
    }
}
