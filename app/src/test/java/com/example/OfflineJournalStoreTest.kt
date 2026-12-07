package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.database.AppDatabase
import com.example.data.database.JournalEntry
import com.example.data.database.OfflineJournalStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class OfflineJournalStoreTest {
    @Test
    fun offlineEntriesPersistAndDoNotEnterAuthenticatedDatabase() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.deleteDatabase(OfflineJournalStore.DATABASE_NAME)
        val account = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        try {
            account.journalDao().insertEntry(JournalEntry(title = "Account entry", content = "Private account content"))
            val offline = OfflineJournalStore.open(context)
            try {
                assertTrue(offline.entries.first().isEmpty())
                offline.save("Offline entry", "Local-only content")
            } finally {
                offline.close()
            }
            val reopened = OfflineJournalStore.open(context)
            try {
                assertEquals("Local-only content", reopened.entries.first().single().content)
                assertEquals("Private account content", account.journalDao().getAllEntries().first().single().content)
                assertTrue(runCatching { reopened.save("", " ") }.isFailure)
                assertEquals(1, reopened.entries.first().size)
            } finally {
                reopened.close()
            }
        } finally {
            account.close()
            context.deleteDatabase(OfflineJournalStore.DATABASE_NAME)
        }
    }
}
