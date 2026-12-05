package com.example.data.analytics

import com.example.data.database.DailyMoodLogEntity
import com.example.data.database.JournalEntry
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

enum class SentimentTimeframe(val label: String, val days: Int?) {
    WEEK("7D", 7),
    MONTH("30D", 30),
    ALL("All Time", null)
}

enum class ChartSeriesMode(val label: String) {
    BOTH("Mood + Energy"),
    MOOD("Mood Only"),
    ENERGY("Energy Only")
}

data class UnifiedSentimentRecord(
    val id: String,
    val dateKey: String,
    val moodLabel: String,
    val moodScore: Int, // 1..5
    val energyLevel: Int, // 1..5
    val note: String,
    val source: String, // "CHECK_IN", "JOURNAL", "LEGACY_JOURNAL"
    val timestamp: Long
)

data class DailySentimentPoint(
    val dateKey: String,
    val shortDateLabel: String,
    val avgMood: Float, // 1f..5f
    val avgEnergy: Float, // 1f..5f
    val dominantLabel: String,
    val logCount: Int,
    val latestNote: String,
    val timestamp: Long
)

data class MoodDistributionSlice(
    val label: String,
    val count: Int,
    val sharePercent: Float, // 0f..100f
    val avgScore: Float
)

data class WeekdayRhythmBar(
    val dayOfWeekCalendar: Int, // Calendar.MONDAY..Calendar.SUNDAY
    val shortLabel: String, // "Mon".."Sun"
    val avgMood: Float, // 0f if no data, else 1f..5f
    val avgEnergy: Float, // 0f if no data, else 1f..5f
    val count: Int,
    val isPeakDay: Boolean
)

data class EmotionalPatternInsight(
    val title: String,
    val description: String,
    val badgeText: String,
    val isPositive: Boolean
)

data class SentimentDashboardSummary(
    val timeframe: SentimentTimeframe,
    val totalRecords: Int,
    val activeDaysCount: Int,
    val avgMoodScore: Float, // 0f if empty, else 1f..5f
    val avgEnergyScore: Float, // 0f if empty, else 1f..5f
    val positiveSharePercent: Int, // 0..100
    val emotionalStabilityIndex: Int, // 0..100
    val growthDelta: Float, // second half avg minus first half avg
    val growthTrendLabel: String,
    val dominantMoodLabel: String,
    val bestWeekdayLabel: String,
    val longestStreakDays: Int,
    val dailySeries: List<DailySentimentPoint>,
    val distribution: List<MoodDistributionSlice>,
    val weekdayRhythm: List<WeekdayRhythmBar>,
    val patternInsights: List<EmotionalPatternInsight>
)

object SentimentAnalyticsEngine {

    private const val DAY_MS = 86_400_000L

    fun computeDashboardSummary(
        moodLogs: List<DailyMoodLogEntity>,
        journalEntries: List<JournalEntry>,
        timeframe: SentimentTimeframe,
        nowMillis: Long = System.currentTimeMillis()
    ): SentimentDashboardSummary {
        val unifiedAll = mergeUnifiedRecords(moodLogs, journalEntries)
        val filtered = filterByTimeframe(unifiedAll, timeframe, nowMillis)
            .sortedBy { it.timestamp }

        if (filtered.isEmpty()) {
            return SentimentDashboardSummary(
                timeframe = timeframe,
                totalRecords = 0,
                activeDaysCount = 0,
                avgMoodScore = 0f,
                avgEnergyScore = 0f,
                positiveSharePercent = 0,
                emotionalStabilityIndex = 0,
                growthDelta = 0f,
                growthTrendLabel = "No Data Yet",
                dominantMoodLabel = "—",
                bestWeekdayLabel = "—",
                longestStreakDays = 0,
                dailySeries = emptyList(),
                distribution = emptyList(),
                weekdayRhythm = buildWeekdayRhythm(emptyList()),
                patternInsights = emptyList()
            )
        }

        val avgMood = filtered.map { it.moodScore }.average().toFloat()
        val avgEnergy = filtered.map { it.energyLevel }.average().toFloat()
        val positiveCount = filtered.count { it.moodScore >= 4 }
        val positiveShare = ((positiveCount.toFloat() / filtered.size) * 100f).roundToInt()

        // Emotional stability index (0..100): lower stdDev => higher steadiness
        val variance = filtered.map { (it.moodScore - avgMood).toDouble().pow(2.0) }.average()
        val stdDev = sqrt(variance)
        val stabilityIndex = (100.0 - (stdDev * 34.0)).roundToInt().coerceIn(20, 100)

        // Daily aggregated series for smooth area/line charting
        val dailySeries = buildDailySeries(filtered)

        // Growth delta: compare second half vs first half of daily points (or raw records if only 1 day)
        val growthDelta = computeGrowthDelta(dailySeries, filtered)
        val growthTrendLabel = when {
            filtered.size < 2 -> "Baseline Set"
            growthDelta >= 0.35f -> "Upward Growth"
            growthDelta <= -0.35f -> "Recovery Focus"
            else -> "Steady Balance"
        }

        // Distribution slices sorted descending by frequency
        val distribution = buildDistribution(filtered)
        val dominantMood = distribution.firstOrNull()?.label ?: "Reflective"

        // Weekday rhythm (Mon..Sun)
        val weekdayRhythm = buildWeekdayRhythm(filtered)
        val bestWeekday = weekdayRhythm
            .filter { it.count > 0 }
            .maxByOrNull { it.avgMood }
            ?.shortLabel ?: "—"

        val longestStreak = computeLongestConsecutiveDayStreak(dailySeries.map { it.dateKey })

        val insights = buildPatternInsights(
            totalRecords = filtered.size,
            avgMood = avgMood,
            avgEnergy = avgEnergy,
            positiveShare = positiveShare,
            stabilityIndex = stabilityIndex,
            growthDelta = growthDelta,
            dominantMood = dominantMood,
            weekdayRhythm = weekdayRhythm,
            records = filtered
        )

        return SentimentDashboardSummary(
            timeframe = timeframe,
            totalRecords = filtered.size,
            activeDaysCount = dailySeries.size,
            avgMoodScore = avgMood,
            avgEnergyScore = avgEnergy,
            positiveSharePercent = positiveShare,
            emotionalStabilityIndex = stabilityIndex,
            growthDelta = growthDelta,
            growthTrendLabel = growthTrendLabel,
            dominantMoodLabel = dominantMood,
            bestWeekdayLabel = bestWeekday,
            longestStreakDays = longestStreak,
            dailySeries = dailySeries,
            distribution = distribution,
            weekdayRhythm = weekdayRhythm,
            patternInsights = insights
        )
    }

    fun mergeUnifiedRecords(
        moodLogs: List<DailyMoodLogEntity>,
        journalEntries: List<JournalEntry>
    ): List<UnifiedSentimentRecord> {
        val dateFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val linkedJournalIds = moodLogs.mapNotNull { it.journalEntryId }.toSet()

        val fromMoodLogs = moodLogs.map { log ->
            UnifiedSentimentRecord(
                id = "mood_${log.id}",
                dateKey = log.dateKey.ifBlank { dateFmt.format(Date(log.timestamp)) },
                moodLabel = normalizeMoodLabel(log.moodLabel),
                moodScore = log.moodScore.coerceIn(1, 5),
                energyLevel = log.energyLevel.coerceIn(1, 5),
                note = log.emotionalNote.trim(),
                source = log.source,
                timestamp = log.timestamp
            )
        }

        val fromUnlinkedJournals = journalEntries
            .filter { it.id !in linkedJournalIds }
            .map { entry ->
                val normalizedLabel = normalizeMoodLabel(entry.sentiment)
                UnifiedSentimentRecord(
                    id = "journal_${entry.id}",
                    dateKey = dateFmt.format(Date(entry.timestamp)),
                    moodLabel = normalizedLabel,
                    moodScore = inferScoreFromSentimentLabel(normalizedLabel),
                    energyLevel = entry.clarityRating.coerceIn(1, 5),
                    note = entry.title.trim(),
                    source = "LEGACY_JOURNAL",
                    timestamp = entry.timestamp
                )
            }

        return (fromMoodLogs + fromUnlinkedJournals).sortedBy { it.timestamp }
    }

    private fun filterByTimeframe(
        records: List<UnifiedSentimentRecord>,
        timeframe: SentimentTimeframe,
        nowMillis: Long
    ): List<UnifiedSentimentRecord> {
        val days = timeframe.days ?: return records
        val cutoff = nowMillis - (days * DAY_MS)
        return records.filter { it.timestamp >= cutoff }
    }

    private fun buildDailySeries(records: List<UnifiedSentimentRecord>): List<DailySentimentPoint> {
        val parseFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val labelFmt = SimpleDateFormat("MMM d", Locale.getDefault())

        return records
            .groupBy { it.dateKey }
            .toSortedMap()
            .map { (dateKey, dayRecords) ->
                val avgMood = dayRecords.map { it.moodScore }.average().toFloat()
                val avgEnergy = dayRecords.map { it.energyLevel }.average().toFloat()
                val dominant = dayRecords
                    .groupingBy { it.moodLabel }
                    .eachCount()
                    .maxByOrNull { it.value }
                    ?.key ?: dayRecords.last().moodLabel
                val latest = dayRecords.maxByOrNull { it.timestamp } ?: dayRecords.last()
                val parsedDate = runCatching { parseFmt.parse(dateKey) }.getOrNull()
                    ?: Date(latest.timestamp)

                DailySentimentPoint(
                    dateKey = dateKey,
                    shortDateLabel = labelFmt.format(parsedDate),
                    avgMood = avgMood,
                    avgEnergy = avgEnergy,
                    dominantLabel = dominant,
                    logCount = dayRecords.size,
                    latestNote = latest.note,
                    timestamp = latest.timestamp
                )
            }
    }

    private fun computeGrowthDelta(
        dailySeries: List<DailySentimentPoint>,
        records: List<UnifiedSentimentRecord>
    ): Float {
        if (dailySeries.size >= 2) {
            val mid = dailySeries.size / 2
            val firstHalf = dailySeries.take(mid).map { it.avgMood }.average()
            val secondHalf = dailySeries.drop(mid).map { it.avgMood }.average()
            return (secondHalf - firstHalf).toFloat()
        }
        if (records.size >= 2) {
            val mid = records.size / 2
            val firstHalf = records.take(mid).map { it.moodScore }.average()
            val secondHalf = records.drop(mid).map { it.moodScore }.average()
            return (secondHalf - firstHalf).toFloat()
        }
        return 0f
    }

    private fun buildDistribution(records: List<UnifiedSentimentRecord>): List<MoodDistributionSlice> {
        val total = records.size.coerceAtLeast(1).toFloat()
        return records
            .groupBy { it.moodLabel }
            .map { (label, group) ->
                MoodDistributionSlice(
                    label = label,
                    count = group.size,
                    sharePercent = (group.size / total) * 100f,
                    avgScore = group.map { it.moodScore }.average().toFloat()
                )
            }
            .sortedByDescending { it.count }
    }

    private fun buildWeekdayRhythm(records: List<UnifiedSentimentRecord>): List<WeekdayRhythmBar> {
        val order = listOf(
            Calendar.MONDAY to "Mon",
            Calendar.TUESDAY to "Tue",
            Calendar.WEDNESDAY to "Wed",
            Calendar.THURSDAY to "Thu",
            Calendar.FRIDAY to "Fri",
            Calendar.SATURDAY to "Sat",
            Calendar.SUNDAY to "Sun"
        )
        val parseFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)

        val byWeekday = records.groupBy { rec ->
            val cal = Calendar.getInstance()
            val parsed = runCatching { parseFmt.parse(rec.dateKey) }.getOrNull()
            cal.time = parsed ?: Date(rec.timestamp)
            cal.get(Calendar.DAY_OF_WEEK)
        }

        val rawBars = order.map { (dayConst, shortLabel) ->
            val bucket = byWeekday[dayConst].orEmpty()
            WeekdayRhythmBar(
                dayOfWeekCalendar = dayConst,
                shortLabel = shortLabel,
                avgMood = if (bucket.isEmpty()) 0f else bucket.map { it.moodScore }.average().toFloat(),
                avgEnergy = if (bucket.isEmpty()) 0f else bucket.map { it.energyLevel }.average().toFloat(),
                count = bucket.size,
                isPeakDay = false
            )
        }

        val peakMood = rawBars.filter { it.count > 0 }.maxOfOrNull { it.avgMood }
        return rawBars.map { bar ->
            bar.copy(isPeakDay = peakMood != null && bar.count > 0 && abs(bar.avgMood - peakMood) < 0.01f)
        }
    }

    private fun computeLongestConsecutiveDayStreak(sortedDateKeys: List<String>): Int {
        if (sortedDateKeys.isEmpty()) return 0
        val parseFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val dayEpochs = sortedDateKeys.mapNotNull { key ->
            runCatching { parseFmt.parse(key)?.time?.div(DAY_MS) }.getOrNull()
        }.distinct().sorted()
        if (dayEpochs.isEmpty()) return 0

        var maxStreak = 1
        var current = 1
        for (i in 1 until dayEpochs.size) {
            if (dayEpochs[i] == dayEpochs[i - 1] + 1L) {
                current++
                if (current > maxStreak) maxStreak = current
            } else {
                current = 1
            }
        }
        return maxStreak
    }

    private fun buildPatternInsights(
        totalRecords: Int,
        avgMood: Float,
        avgEnergy: Float,
        positiveShare: Int,
        stabilityIndex: Int,
        growthDelta: Float,
        dominantMood: String,
        weekdayRhythm: List<WeekdayRhythmBar>,
        records: List<UnifiedSentimentRecord>
    ): List<EmotionalPatternInsight> {
        val insights = mutableListOf<EmotionalPatternInsight>()

        // 1. Emotional Growth Trajectory
        if (totalRecords >= 2) {
            val formattedDelta = String.format(Locale.US, "%+.1f", growthDelta)
            val insight = when {
                growthDelta >= 0.35f -> EmotionalPatternInsight(
                    title = "Positive Emotional Trajectory",
                    description = "Your mood climbed by $formattedDelta points in the latter half of this period, signaling stronger resilience and clarity.",
                    badgeText = "$formattedDelta Shift",
                    isPositive = true
                )
                growthDelta <= -0.35f -> EmotionalPatternInsight(
                    title = "Recent Emotional Compression",
                    description = "Your average mood dipped by $formattedDelta points recently. Prioritize recovery, lighter boundaries, and candid sparring.",
                    badgeText = "$formattedDelta Shift",
                    isPositive = false
                )
                else -> EmotionalPatternInsight(
                    title = "Grounded Emotional Baseline",
                    description = "Your sentiment stayed steady ($formattedDelta variance) with a $stabilityIndex% stability index across $totalRecords check-ins.",
                    badgeText = "$stabilityIndex% Stable",
                    isPositive = true
                )
            }
            insights.add(insight)
        }

        // 2. Energy-Mood Alignment
        val highEnergyRecords = records.filter { it.energyLevel >= 4 }
        val lowEnergyRecords = records.filter { it.energyLevel <= 2 }
        if (highEnergyRecords.isNotEmpty() && lowEnergyRecords.isNotEmpty()) {
            val highAvg = highEnergyRecords.map { it.moodScore }.average()
            val lowAvg = lowEnergyRecords.map { it.moodScore }.average()
            val lift = highAvg - lowAvg
            if (lift >= 0.6) {
                insights.add(
                    EmotionalPatternInsight(
                        title = "Energy Drives Mood Clarity",
                        description = "On high-energy days (4–5/5), your mood averages ${String.format(Locale.US, "%.1f", highAvg)}/5 vs ${String.format(Locale.US, "%.1f", lowAvg)}/5 when drained.",
                        badgeText = "+${String.format(Locale.US, "%.1f", lift)} Lift",
                        isPositive = true
                    )
                )
            }
        } else {
            insights.add(
                EmotionalPatternInsight(
                    title = "Primary Emotional Anchor: $dominantMood",
                    description = "$dominantMood appears most often across your timeline, with $positiveShare% of entries landing in positive territory (4–5/5) and ${String.format(Locale.US, "%.1f", avgEnergy)}/5 average energy.",
                    badgeText = "$positiveShare% Positive",
                    isPositive = avgMood >= 3.2f
                )
            )
        }

        // 3. Peak Weekly Rhythm
        val activeDays = weekdayRhythm.filter { it.count > 0 }
        if (activeDays.size >= 2) {
            val best = activeDays.maxByOrNull { it.avgMood }
            val lowest = activeDays.minByOrNull { it.avgMood }
            if (best != null && lowest != null && best.shortLabel != lowest.shortLabel) {
                insights.add(
                    EmotionalPatternInsight(
                        title = "Strongest Rhythm on ${best.shortLabel}",
                        description = "${best.shortLabel} averages ${String.format(Locale.US, "%.1f", best.avgMood)}/5 mood, while ${lowest.shortLabel} tends to be heavier (${String.format(Locale.US, "%.1f", lowest.avgMood)}/5)—schedule demanding decisions accordingly.",
                        badgeText = "Peak ${best.shortLabel}",
                        isPositive = true
                    )
                )
            }
        }

        return insights.take(3)
    }

    fun normalizeMoodLabel(raw: String): String {
        val cleaned = raw.trim()
        if (cleaned.isBlank()) return "Reflective"
        return when (cleaned.lowercase(Locale.ROOT)) {
            "energized", "excited", "optimistic", "inspired" -> "Energized"
            "determined", "confident", "bold", "empowered" -> "Determined"
            "grateful", "joyful", "proud" -> "Grateful"
            "calm", "peaceful", "grounded", "balanced" -> "Calm"
            "reflective", "thoughtful", "curious", "analytical", "neutral" -> "Reflective"
            "uncertain", "hesitant", "puzzled", "seeking clarity" -> "Uncertain"
            "stressed", "anxious", "overwhelmed", "frustrated", "tense", "heavy" -> "Stressed"
            else -> cleaned.replaceFirstChar { it.uppercase() }
        }
    }

    fun inferScoreFromSentimentLabel(label: String): Int = when (label.trim().lowercase(Locale.ROOT)) {
        "energized", "grateful", "determined", "confident", "optimistic", "empowered" -> 5
        "calm", "peaceful", "grounded", "balanced" -> 4
        "reflective", "thoughtful", "curious", "analytical", "neutral" -> 3
        "uncertain", "hesitant", "puzzled", "seeking clarity" -> 2
        "stressed", "anxious", "overwhelmed", "frustrated", "tense", "heavy" -> 1
        else -> 3
    }
}
