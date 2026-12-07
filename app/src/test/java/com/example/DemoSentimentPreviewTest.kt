package com.example

import com.example.data.analytics.DemoSentimentPreview
import com.example.data.analytics.SentimentTimeframe
import com.example.data.analytics.SentimentAnalyticsEngine
import com.example.data.database.DailyMoodLogEntity
import com.example.data.database.JournalEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DemoSentimentPreviewTest {
    @Test
    fun previewHasIndependentRecordsAndNeverMergesPersonalData() {
        val now = 1_764_288_000_000L
        val moods = listOf(DailyMoodLogEntity(id = 99, dateKey = "2025-11-27", moodLabel = "Calm", moodScore = 5, timestamp = now))
        val entries = listOf(JournalEntry(id = 88, title = "Private journal", content = "Private content", sentiment = "Calm", timestamp = now))
        val original = SentimentAnalyticsEngine.computeDashboardSummary(moods, entries, SentimentTimeframe.MONTH, now)
        for (timeframe in SentimentTimeframe.entries) {
            val preview = DemoSentimentPreview.summary(timeframe, now)
            assertEquals(4, preview.totalRecords)
            assertTrue(preview.dailySeries.isNotEmpty())
            assertTrue(preview.avgMoodScore < 4f)
        }
        assertEquals(original, SentimentAnalyticsEngine.computeDashboardSummary(moods, entries, SentimentTimeframe.MONTH, now))
        assertEquals("Private content", entries.single().content)
        assertEquals(99, moods.single().id)
    }
}
