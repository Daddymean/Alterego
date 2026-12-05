package com.example

import com.example.data.analytics.SentimentAnalyticsEngine
import com.example.data.analytics.SentimentTimeframe
import com.example.data.database.DailyMoodLogEntity
import com.example.data.database.JournalEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class SentimentAnalyticsEngineTest {

    @Test
    fun `aggregates mood logs deduplicates linked journals and computes upward growth statistics`() {
        val now = 1_764_288_000_000L
        val dayMs = 86_400_000L
        val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)

        val moodLogs = listOf(
            DailyMoodLogEntity(
                id = 1,
                dateKey = fmt.format(Date(now - 5 * dayMs)),
                moodLabel = "Stressed",
                moodScore = 2,
                energyLevel = 2,
                emotionalNote = "Deadline crunch",
                source = "CHECK_IN",
                timestamp = now - 5 * dayMs
            ),
            DailyMoodLogEntity(
                id = 2,
                dateKey = fmt.format(Date(now - 4 * dayMs)),
                moodLabel = "Uncertain",
                moodScore = 2,
                energyLevel = 2,
                emotionalNote = "Unclear scope",
                source = "JOURNAL",
                journalEntryId = 101,
                timestamp = now - 4 * dayMs
            ),
            DailyMoodLogEntity(
                id = 3,
                dateKey = fmt.format(Date(now - 2 * dayMs)),
                moodLabel = "Calm",
                moodScore = 4,
                energyLevel = 4,
                emotionalNote = "Clear roadmap",
                source = "CHECK_IN",
                timestamp = now - 2 * dayMs
            ),
            DailyMoodLogEntity(
                id = 4,
                dateKey = fmt.format(Date(now - 1 * dayMs)),
                moodLabel = "Energized",
                moodScore = 5,
                energyLevel = 5,
                emotionalNote = "Shipped milestone",
                source = "CHECK_IN",
                timestamp = now - 1 * dayMs
            )
        )

        val journals = listOf(
            JournalEntry(
                id = 101,
                title = "Linked journal entry",
                content = "Should not double count",
                sentiment = "Uncertain",
                clarityRating = 2,
                timestamp = now - 4 * dayMs
            ),
            JournalEntry(
                id = 102,
                title = "Legacy older reflection",
                content = "Steady routine",
                sentiment = "Reflective",
                clarityRating = 3,
                timestamp = now - 20 * dayMs
            )
        )

        val weekSummary = SentimentAnalyticsEngine.computeDashboardSummary(
            moodLogs = moodLogs,
            journalEntries = journals,
            timeframe = SentimentTimeframe.WEEK,
            nowMillis = now
        )

        assertEquals(4, weekSummary.totalRecords)
        assertEquals(4, weekSummary.activeDaysCount)
        assertEquals(3.25f, weekSummary.avgMoodScore, 0.05f)
        assertEquals(3.25f, weekSummary.avgEnergyScore, 0.05f)
        assertEquals(50, weekSummary.positiveSharePercent)
        assertTrue(weekSummary.growthDelta > 2.0f)
        assertEquals("Upward Growth", weekSummary.growthTrendLabel)
        assertEquals(4, weekSummary.dailySeries.size)
        assertEquals(7, weekSummary.weekdayRhythm.size)
        assertEquals(2, weekSummary.longestStreakDays)
        assertTrue(weekSummary.patternInsights.any { it.title.contains("Positive Emotional Trajectory") })
        assertTrue(weekSummary.patternInsights.any { it.title.contains("Energy Drives Mood Clarity") })

        val monthSummary = SentimentAnalyticsEngine.computeDashboardSummary(
            moodLogs = moodLogs,
            journalEntries = journals,
            timeframe = SentimentTimeframe.MONTH,
            nowMillis = now
        )
        assertEquals(5, monthSummary.totalRecords)
    }

    @Test
    fun `handles empty datasets gracefully`() {
        val summary = SentimentAnalyticsEngine.computeDashboardSummary(
            moodLogs = emptyList(),
            journalEntries = emptyList(),
            timeframe = SentimentTimeframe.ALL
        )
        assertEquals(0, summary.totalRecords)
        assertEquals(0, summary.activeDaysCount)
        assertEquals("No Data Yet", summary.growthTrendLabel)
        assertTrue(summary.dailySeries.isEmpty())
        assertTrue(summary.distribution.isEmpty())
        assertEquals(7, summary.weekdayRhythm.size)
    }

    @Test
    fun `ViewModels expose explicit Application constructors and reflection-free Factories`() {
        val analysisAppCtor = com.example.ui.JournalAnalysisViewModel::class.java
            .getConstructor(android.app.Application::class.java)
        assertTrue(java.lang.reflect.Modifier.isPublic(analysisAppCtor.modifiers))
        assertEquals(2, com.example.ui.JournalAnalysisViewModel::class.java.constructors.size)
        assertNotNull(com.example.ui.JournalAnalysisViewModel.Factory)

        val personaAppCtor = com.example.ui.PersonaViewModel::class.java
            .getConstructor(android.app.Application::class.java)
        assertTrue(java.lang.reflect.Modifier.isPublic(personaAppCtor.modifiers))
        assertNotNull(com.example.ui.PersonaViewModel.Factory)
    }
}
