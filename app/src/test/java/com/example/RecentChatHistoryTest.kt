package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.database.AppDatabase
import com.example.data.database.ChatMessage
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class RecentChatHistoryTest {
    @Test
    fun recentHistoryIsBoundedAndDeterministic() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        try {
            val dao = database.journalDao()
            for (i in 1..12) {
                dao.insertChatMessage(ChatMessage(sender = "user", message = "turn $i", timestamp = 100L))
            }
            assertEquals((12 downTo 3).map { "turn $it" }, dao.getRecentChatMessages(10).map { it.message })
            assertEquals(emptyList<ChatMessage>(), dao.getRecentChatMessages(0))
        } finally {
            database.close()
        }
    }
}
