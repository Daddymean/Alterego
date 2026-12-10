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
            prompts += prompt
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
}
