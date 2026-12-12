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
                val original = reopened.entries.first().single()
                assertTrue(runCatching { reopened.update(original.id, "", " ") }.isFailure)
                reopened.update(original.id, " ", " Revised ")
                assertEquals(original.copy(title = "Reflection", content = "Revised"), reopened.entries.first().single())
                reopened.delete(original.id)
                assertTrue(reopened.entries.first().isEmpty())
                assertTrue(runCatching { reopened.update(original.id, "Gone", "No resurrection") }.isFailure)
                assertEquals("Account entry", account.journalDao().getAllEntries().first().single().title)
            } finally {
                reopened.close()
            }
        } finally {
            account.close()
            context.deleteDatabase(OfflineJournalStore.DATABASE_NAME)
        }
    }
}
