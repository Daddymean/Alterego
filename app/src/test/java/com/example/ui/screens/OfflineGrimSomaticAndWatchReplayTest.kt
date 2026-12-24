package com.example.ui.screens

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import com.example.data.grim.GrimEngine
import com.example.data.grim.GrimExchange
import com.example.data.grim.GrimFieldSourcing
import com.example.data.grim.GrimModelStatus
import com.example.data.grim.GrimRecall
import com.example.data.grim.GrimSomaticBridge
import com.example.data.grim.GrimSovereignSoul
import com.example.data.grim.grimResetBidRecordsForTest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class OfflineGrimSomaticAndWatchReplayTest {
    @get:Rule
    val compose = createComposeRule()

    private val historyWrites = mutableListOf<List<GrimExchange>>()

    @Before
    fun setUp() {
        grimResetBidRecordsForTest()
        GrimFieldSourcing.resetForTest()
        GrimSomaticBridge.resetForTest()
        GrimSovereignSoul.session.resetForTest()
        historyWrites.clear()
    }

    @After
    fun tearDown() {
        grimResetBidRecordsForTest()
        GrimFieldSourcing.resetForTest()
        GrimSomaticBridge.resetForTest()
        GrimSovereignSoul.session.resetForTest()
    }

    private fun openWithBridge(
        bridge: GrimCompanionUiBridge?,
        generate: suspend (String) -> String,
    ) {
        val engine = object : GrimEngine {
            override suspend fun status() = GrimModelStatus.READY
            override suspend fun download() = error("Must not download")
            override suspend fun reply(history: List<GrimExchange>, message: String, memory: String): String =
                generate(message)
        }
        val deps = GrimScreenDependencies(
            engine = engine,
            loadHistory = { emptyList() },
            saveHistory = { historyWrites += it.toList() },
            recall = { GrimRecall() },
            runMemoryCommand = { error("Unused") },
            companionBridge = bridge,
        )
        compose.setContent { MaterialTheme { OfflineGrimScreen(deps) {} } }
    }

    private fun send(text: String) {
        compose.onNodeWithTag("offline_grim_input").performTextReplacement(text)
        compose.onNodeWithTag("offline_grim_send").assertIsEnabled().performClick()
    }

    private fun awaitText(text: String) {
        compose.waitUntil(5_000) { compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun localBidDisplaysSomaticVerdictBannerAndOneTapStagesEncryptedDraft() {
        openWithBridge(bridge = null, generate = { error("Local /bid must not call model") })
        send("/bid sell=120 fees=18 ship=12 profit=30 premium=25 ask=48")

        compose.onNodeWithTag("grim_somatic_banner").assertIsDisplayed()
        compose.onNodeWithTag("grim_somatic_banner", useUnmergedTree = true)
        awaitText("BUY AT $48")

        compose.onNodeWithTag("grim_somatic_stage_draft").performClick()
        awaitText("Draft #1")

        compose.onNodeWithTag("grim_somatic_dismiss").performClick()
        compose.onNodeWithTag("grim_somatic_banner").assertDoesNotExist()
    }

    @Test
    fun watchBargeInCancelsInFlightTurnPreservingDraftAndCommittedTurnNotifiesWatchAndSovereignSoul() {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val committed = mutableListOf<Pair<Long, String>>()
        var startedCount = 0
        var cancelAction: (() -> Unit)? = null

        val bridge = object : GrimCompanionUiBridge {
            override fun bindCancelHandler(onCancel: () -> Unit) {
                cancelAction = onCancel
            }

            override fun unbindCancelHandler() {
                cancelAction = null
            }

            override fun onTurnStarted() {
                startedCount++
            }

            override fun onTurnCommitted(turnSeq: Long, reply: String) {
                assertTrue("Watch reply notification must happen strictly after history save", historyWrites.isNotEmpty())
                committed += turnSeq to reply
            }
        }

        openWithBridge(bridge = bridge) { msg ->
            if (msg == "First prompt") withContext(NonCancellable) {
                started.complete(Unit)
                release.await()
                "Stale reply"
            } else {
                "$82"
            }
        }

        try {
            send("First prompt")
            compose.waitUntil(5_000) { started.isCompleted }
            assertEquals(1, startedCount)
            compose.runOnIdle { cancelAction?.invoke() }
        } finally {
            release.complete(Unit)
        }
        compose.waitForIdle()
        compose.runOnIdle {
            assertEquals(emptyList<List<GrimExchange>>(), historyWrites)
            assertTrue(committed.isEmpty())
        }
        compose.onNodeWithTag("offline_grim_input").assertTextContains("First prompt")
        compose.onNodeWithText("Grim: Stale reply").assertDoesNotExist()

        send("Second prompt")
        awaitText("Grim: $82")
        compose.onAllNodesWithText("Grim: $82").assertCountEquals(1)
        compose.runOnIdle {
            assertEquals(1, committed.size)
            assertEquals("$82", committed.first().second)
            assertEquals(1, GrimSovereignSoul.session.records().size)
            assertTrue(GrimSovereignSoul.session.verifyIntegrity().valid)
        }
    }
}
