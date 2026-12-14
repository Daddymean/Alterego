package com.example.ui.screens

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import com.example.data.grim.GrimEngine
import com.example.data.grim.GrimExchange
import com.example.data.grim.GrimModelStatus
import com.example.data.grim.GrimRecall
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class OfflineGrimReplayTest {
    @get:Rule val compose = createComposeRule()
    private val historyWrites = mutableListOf<List<GrimExchange>>()

    private fun open(
        generate: suspend (String) -> String,
        save: suspend (List<GrimExchange>) -> Unit = { historyWrites.add(it.toList()); Unit },
    ) {
        val engine = object : GrimEngine {
            override suspend fun status() = GrimModelStatus.READY
            override suspend fun download() = error("Replay must not download a model")
            override suspend fun reply(history: List<GrimExchange>, message: String, memory: String): String {
                check(history.isEmpty() && memory.isEmpty())
                return generate(message)
            }
        }
        val dependencies = GrimScreenDependencies(
            engine, { emptyList() }, save, { GrimRecall() },
            { error("Replay must not access memory commands") },
        )
        compose.setContent { MaterialTheme { OfflineGrimScreen(dependencies) {} } }
    }

    private fun send(message: String) {
        compose.onNodeWithTag("offline_grim_input").performTextReplacement(message)
        compose.onNodeWithTag("offline_grim_send").assertIsEnabled().performClick()
    }

    private fun awaitText(text: String) {
        compose.waitUntil(5_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun cancelledReplyFromScriptIsNotSavedOrShownThenCorrectedReplyIsCommittedOnce() {
        val startedOld = CompletableDeferred<Unit>()
        val releaseOld = CompletableDeferred<Unit>()
        open(generate = {
            if (it == "Shipping is 12") withContext(NonCancellable) {
                startedOld.complete(Unit)
                releaseOld.await()
                "$90"
            } else "$82"
        })

        try {
            send("Shipping is 12")
            compose.waitUntil(5_000) { startedOld.isCompleted }
            awaitText("Cancel reply")
            compose.onNodeWithText("Cancel reply").performClick()
        } finally {
            releaseOld.complete(Unit)
        }
        compose.waitForIdle()
        compose.runOnIdle { assertEquals(emptyList<List<GrimExchange>>(), historyWrites) }
        compose.onNodeWithText("Grim: $90").assertDoesNotExist()

        send("Correction: shipping is 20")
        awaitText("Grim: $82")
        compose.onAllNodesWithText("Grim: $82").assertCountEquals(1)
        compose.runOnIdle {
            assertEquals(listOf(listOf(GrimExchange("Correction: shipping is 20", "$82"))), historyWrites)
        }
        compose.onNodeWithText("Grim: $90").assertDoesNotExist()
    }

    @Test fun aReplyIsNotShownIfHistoryRejectsTheWrite() {
        open(generate = { "$82" }, save = { error("Synthetic storage failure") })
        send("Shipping is 20")
        awaitText("Could not save the reply. Your draft is still here.")
        compose.onNodeWithText("Grim: $82").assertDoesNotExist()
        compose.onNodeWithTag("offline_grim_send").assertIsEnabled()
    }
}
