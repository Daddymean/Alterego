package com.example.data.grim

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import com.example.ui.screens.GrimScreenDependencies
import com.example.ui.screens.OfflineGrimScreen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class GrimTranscriptPolisherTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun polisherCleansFillersStuttersAndBullionSourcingNumbersAndChainsToFastPath() {
        val raw = "um uh melt check check fourteen karats 12 point 4 grams spot 2650 payout 80 percent"
        val polished = GrimTranscriptPolisher.polish(raw)
        assertEquals("melt check 14k 12.4 grams spot 2650 payout 80%", polished)
        assertEquals(
            "/melt 14k 12.4g spot=2650 payout=80%",
            GrimSpokenSourcingParser.toDeterministicCommand(polished)
        )

        assertEquals(
            "Sony Walkman sold 650 dollars fees 13.25%",
            GrimTranscriptPolisher.polish("erm Sony Walkman sold 650 dollars fees 13.25 percent")
                .replace("\$650", "650 dollars")
        )
        assertTrue(GrimTranscriptPolisher.polish("point nine two five sterling").contains(".925 sterling"))
        assertEquals("\$420", GrimTranscriptPolisher.polish("420 dollars"))
        assertEquals("", GrimTranscriptPolisher.polish("   "))
    }

    @Test
    fun voiceButtonPopulatesEditableDraftWithoutAutoSendingOrMutatingHistory() {
        var writes = 0
        val fakeVoice = object : GrimVoiceDictationBridge {
            override val isAvailable: Boolean = true
            override fun startListening(onTranscript: (String) -> Unit, onError: (String) -> Unit) {
                onTranscript(GrimTranscriptPolisher.polish("uh melt check fourteen karats 12 point 4 grams spot 2650"))
            }
            override fun stopListening() = Unit
        }
        val deps = GrimScreenDependencies(
            engine = object : GrimEngine {
                override suspend fun status() = GrimModelStatus.READY
                override suspend fun download() = error("Must not download")
                override suspend fun reply(history: List<GrimExchange>, message: String, memory: String) =
                    error("Voice draft must never auto-invoke model")
            },
            loadHistory = { emptyList() },
            saveHistory = { writes++ },
            recall = { GrimRecall() },
            runMemoryCommand = { error("Unused") },
            voiceBridge = fakeVoice,
        )
        compose.setContent { MaterialTheme { OfflineGrimScreen(deps) {} } }
        compose.onNodeWithTag("offline_grim_voice").performClick()
        compose.onNodeWithTag("offline_grim_input")
            .assertTextContains("melt check 14k 12.4 grams spot 2650")
        compose.runOnIdle { assertEquals(0, writes) }
    }
}
