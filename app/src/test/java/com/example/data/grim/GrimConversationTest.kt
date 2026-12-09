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
}
