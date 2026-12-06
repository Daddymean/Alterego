package com.example.data.analytics

import com.example.data.database.DailyMoodLogEntity
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Fictional, UI-only records. Never pass these to a DAO, memory engine or AI provider. */
internal object DemoSentimentPreview {
    fun summary(timeframe: SentimentTimeframe, nowMillis: Long): SentimentDashboardSummary {
        val dateFormat = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val day = 86_400_000L
        val examples = listOf("Stressed" to 2, "Uncertain" to 2, "Reflective" to 3, "Determined" to 4)
        val logs = examples.mapIndexed { index, (label, score) ->
            val timestamp = nowMillis - (3 - index) * day
            DailyMoodLogEntity(
                id = index + 1,
                dateKey = dateFormat.format(Date(timestamp)),
                moodLabel = label,
                moodScore = score,
                energyLevel = score,
                source = "DEMO_PREVIEW",
                timestamp = timestamp
            )
        }
        return SentimentAnalyticsEngine.computeDashboardSummary(
            moodLogs = logs, journalEntries = emptyList(), timeframe = timeframe, nowMillis = nowMillis
        )
    }
}
