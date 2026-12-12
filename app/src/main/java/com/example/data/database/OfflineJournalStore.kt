package com.example.data.database

import android.content.Context
import androidx.room.Room

/** Separate device-local journal. Never uses the authenticated repository or a cloud client. */
internal class OfflineJournalStore private constructor(private val database: AppDatabase) {
    private val dao = database.journalDao()
    val entries = dao.getAllEntries()

    suspend fun delete(id: Int) = dao.deleteEntry(id)

    private fun normalizedTitle(title: String) = title.trim().ifBlank { "Reflection" }

    suspend fun update(id: Int, title: String, body: String) {
        require(body.isNotBlank()) { "Write a reflection first." }
        check(dao.updateReflectionText(id, normalizedTitle(title), body.trim()) == 1)
    }

    suspend fun save(title: String, body: String): Long {
        require(body.isNotBlank()) { "Write a reflection first." }
        return dao.insertEntry(JournalEntry(
            title = normalizedTitle(title),
            content = body.trim(),
            prompt = "Offline reflection",
            decisionTags = "",
            cognitivePattern = "",
            sentiment = "",
            riskLevel = "",
            valuesIdentified = ""
        ))
    }

    internal fun close() = database.close()

    companion object {
        internal const val DATABASE_NAME = "alterego_offline_journal_v7"
        @Volatile private var instance: OfflineJournalStore? = null

        internal fun open(context: Context): OfflineJournalStore = OfflineJournalStore(
            Room.databaseBuilder(context.applicationContext, AppDatabase::class.java, DATABASE_NAME).build()
        )

        fun getInstance(context: Context): OfflineJournalStore = instance ?: synchronized(this) {
            instance ?: open(context).also { instance = it }
        }
    }
}
