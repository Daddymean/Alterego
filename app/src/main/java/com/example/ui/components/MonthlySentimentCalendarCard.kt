package com.example.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.Mood
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.SentimentDissatisfied
import androidx.compose.material.icons.filled.SentimentNeutral
import androidx.compose.material.icons.filled.SentimentSatisfied
import androidx.compose.material.icons.filled.SentimentVeryDissatisfied
import androidx.compose.material.icons.filled.SentimentVerySatisfied
import androidx.compose.material.icons.filled.Today
import androidx.compose.material.icons.filled.TrendingUp
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.database.JournalEntry
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

data class CalendarDayData(
    val year: Int,
    val month: Int, // 0-indexed
    val dayOfMonth: Int,
    val isCurrentMonth: Boolean,
    val isToday: Boolean,
    val entries: List<JournalEntry>,
    val avgSentimentScore: Float?, // null if no entries
    val dominantSentiment: String?,
    val dominantPattern: String?
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MonthlySentimentCalendarCard(
    entries: List<JournalEntry>,
    onEntryClick: ((JournalEntry) -> Unit)? = null,
    onAddEntryForDate: ((Long) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val todayCal = remember { Calendar.getInstance() }
    var currentYear by remember { mutableIntStateOf(todayCal.get(Calendar.YEAR)) }
    var currentMonth by remember { mutableIntStateOf(todayCal.get(Calendar.MONTH)) } // 0-11
    var selectedDayData by remember { mutableStateOf<CalendarDayData?>(null) }

    // Month formatting
    val monthName = remember(currentYear, currentMonth) {
        val cal = Calendar.getInstance().apply {
            set(Calendar.YEAR, currentYear)
            set(Calendar.MONTH, currentMonth)
            set(Calendar.DAY_OF_MONTH, 1)
        }
        SimpleDateFormat("MMMM yyyy", Locale.getDefault()).format(cal.time)
    }

    // Group entries by Date string "YYYY-MM-DD"
    val entriesByDate = remember(entries) {
        val format = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault())
        entries.groupBy { format.format(Date(it.timestamp)) }
    }

    // Generate Calendar Grid (42 cells: 6 weeks x 7 days)
    val calendarDays = remember(currentYear, currentMonth, entriesByDate) {
        generateMonthGrid(currentYear, currentMonth, todayCal, entriesByDate)
    }

    // Monthly Statistics
    val currentMonthEntries = remember(calendarDays) {
        calendarDays.filter { it.isCurrentMonth }.flatMap { it.entries }
    }
    val monthlyScores = remember(currentMonthEntries) {
        currentMonthEntries.map { getSentimentValue(it.sentiment) }
    }
    val monthlyAvgScore = if (monthlyScores.isNotEmpty()) monthlyScores.average().toInt() else null
    val loggedDaysCount = remember(calendarDays) {
        calendarDays.count { it.isCurrentMonth && it.entries.isNotEmpty() }
    }

    Card(
        modifier = modifier
            .fillMaxWidth()
            .testTag("monthly_sentiment_calendar_card"),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            // Header with title and quick navigation
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Default.CalendarMonth,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(24.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Column {
                        Text(
                            text = "Sentiment Calendar",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Daily emotional patterns & room history",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                // Jump to Today button
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.clickable {
                        currentYear = todayCal.get(Calendar.YEAR)
                        currentMonth = todayCal.get(Calendar.MONTH)
                        // Select today if in grid
                        selectedDayData = calendarDays.firstOrNull { it.isToday }
                    }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.Today,
                            contentDescription = "Today",
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = "Today",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                }
            }

            Spacer(Modifier.height(12.dp))

            // Month Selector Bar
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = {
                            if (currentMonth == 0) {
                                currentMonth = 11
                                currentYear -= 1
                            } else {
                                currentMonth -= 1
                            }
                            selectedDayData = null
                        },
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.ChevronLeft,
                            contentDescription = "Previous Month",
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }

                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = monthName,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        if (monthlyAvgScore != null) {
                            Text(
                                text = "Monthly Avg: $monthlyAvgScore% (${getSentimentLabel(monthlyAvgScore)}) • $loggedDaysCount days tracked",
                                style = MaterialTheme.typography.labelSmall,
                                color = getSentimentColor(monthlyAvgScore.toFloat()),
                                fontWeight = FontWeight.SemiBold
                            )
                        } else {
                            Text(
                                text = "No journal entries this month",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    IconButton(
                        onClick = {
                            if (currentMonth == 11) {
                                currentMonth = 0
                                currentYear += 1
                            } else {
                                currentMonth += 1
                            }
                            selectedDayData = null
                        },
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.ChevronRight,
                            contentDescription = "Next Month",
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }

            Spacer(Modifier.height(12.dp))

            // Day of Week Header Row (Sun - Sat)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                listOf("Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat").forEach { dayLabel ->
                    Text(
                        text = dayLabel,
                        modifier = Modifier.weight(1f),
                        textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f)
                    )
                }
            }

            Spacer(Modifier.height(6.dp))

            // 7x6 Calendar Grid
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                for (weekIndex in 0 until 6) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        for (dayIndex in 0 until 7) {
                            val index = weekIndex * 7 + dayIndex
                            if (index < calendarDays.size) {
                                val dayData = calendarDays[index]
                                val isSelected = selectedDayData?.dayOfMonth == dayData.dayOfMonth &&
                                        selectedDayData?.month == dayData.month &&
                                        selectedDayData?.year == dayData.year

                                CalendarDayCell(
                                    dayData = dayData,
                                    isSelected = isSelected,
                                    onClick = {
                                        selectedDayData = if (isSelected) null else dayData
                                    },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(12.dp))

            // Sentiment Color Scale Legend
            SentimentHeatmapLegend()

            // Selected Day Inspection Details Panel
            AnimatedVisibility(visible = selectedDayData != null) {
                selectedDayData?.let { day ->
                    Spacer(Modifier.height(8.dp))
                    DayInspectionDetailCard(
                        dayData = day,
                        onEntryClick = onEntryClick,
                        onAddEntry = {
                            val cal = Calendar.getInstance().apply {
                                set(Calendar.YEAR, day.year)
                                set(Calendar.MONTH, day.month)
                                set(Calendar.DAY_OF_MONTH, day.dayOfMonth)
                            }
                            onAddEntryForDate?.invoke(cal.timeInMillis)
                        }
                    )
                }
            }

            // Monthly Emotional Breakdown Strip
            if (currentMonthEntries.isNotEmpty() && selectedDayData == null) {
                Spacer(Modifier.height(10.dp))
                MonthlyTrendBreakdown(monthEntries = currentMonthEntries)
            }
        }
    }
}

@Composable
fun CalendarDayCell(
    dayData: CalendarDayData,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val score = dayData.avgSentimentScore
    val cellColor = when {
        score == null -> if (dayData.isCurrentMonth) MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.25f)
        else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.08f)
        else -> getSentimentColor(score).copy(alpha = if (dayData.isCurrentMonth) 0.22f else 0.08f)
    }

    val borderColor = when {
        isSelected -> MaterialTheme.colorScheme.primary
        dayData.isToday -> MaterialTheme.colorScheme.tertiary
        else -> Color.Transparent
    }

    val borderWidth = when {
        isSelected -> 2.dp
        dayData.isToday -> 1.5.dp
        else -> 0.dp
    }

    Box(
        modifier = modifier
            .aspectRatio(1f)
            .clip(RoundedCornerShape(10.dp))
            .background(cellColor)
            .border(borderWidth, borderColor, RoundedCornerShape(10.dp))
            .clickable { onClick() }
            .padding(2.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            // Day Number
            Text(
                text = "${dayData.dayOfMonth}",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (dayData.isToday || isSelected || score != null) FontWeight.Bold else FontWeight.Normal,
                color = when {
                    !dayData.isCurrentMonth -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.3f)
                    dayData.isToday -> MaterialTheme.colorScheme.tertiary
                    score != null -> MaterialTheme.colorScheme.onSurface
                    else -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f)
                },
                fontSize = 11.sp
            )

            // Sentiment Overlay Indicator Badge
            if (score != null) {
                Spacer(Modifier.height(1.dp))
                Surface(
                    shape = RoundedCornerShape(4.dp),
                    color = getSentimentColor(score),
                    modifier = Modifier.padding(horizontal = 1.dp)
                ) {
                    Text(
                        text = "${score.toInt()}%",
                        color = Color.White,
                        fontSize = 8.sp,
                        fontWeight = FontWeight.ExtraBold,
                        modifier = Modifier.padding(horizontal = 2.dp, vertical = 0.dp)
                    )
                }
            } else if (dayData.isToday) {
                Spacer(Modifier.height(2.dp))
                Box(
                    modifier = Modifier
                        .size(4.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.tertiary)
                )
            }
        }

        // Multiple entry badge dot in top-right corner
        if (dayData.entries.size > 1) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(2.dp)
                    .size(5.dp)
                    .clip(CircleShape)
                    .background(getSentimentColor(score ?: 60f))
            )
        }
    }
}

@Composable
fun DayInspectionDetailCard(
    dayData: CalendarDayData,
    onEntryClick: ((JournalEntry) -> Unit)?,
    onAddEntry: () -> Unit
) {
    val dateString = remember(dayData) {
        val cal = Calendar.getInstance().apply {
            set(Calendar.YEAR, dayData.year)
            set(Calendar.MONTH, dayData.month)
            set(Calendar.DAY_OF_MONTH, dayData.dayOfMonth)
        }
        SimpleDateFormat("EEEE, MMMM d, yyyy", Locale.getDefault()).format(cal.time)
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("day_inspection_card"),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (dayData.avgSentimentScore != null)
                getSentimentColor(dayData.avgSentimentScore).copy(alpha = 0.12f)
            else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)
        )
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            // Day Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = dateString,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    if (dayData.isToday) {
                        Text(
                            text = "Today's Log",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                if (dayData.avgSentimentScore != null) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = getSentimentColor(dayData.avgSentimentScore)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = getSentimentIcon(dayData.avgSentimentScore),
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = "${dayData.avgSentimentScore.toInt()}% Sentiment",
                                color = Color.White,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(8.dp))

            if (dayData.entries.isEmpty()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "No reflections recorded for this day.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedButton(
                        onClick = onAddEntry,
                        modifier = Modifier.height(32.dp)
                    ) {
                        Icon(
                            Icons.Default.EditNote,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text("Log Reflection", style = MaterialTheme.typography.labelSmall)
                    }
                }
            } else {
                Text(
                    text = "${dayData.entries.size} Journal ${if (dayData.entries.size == 1) "Entry" else "Entries"}:",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(4.dp))

                dayData.entries.forEach { entry ->
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surface,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 3.dp)
                            .clickable { onEntryClick?.invoke(entry) }
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = entry.title,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Bold
                                )
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    text = "Pattern: ${entry.cognitivePattern} • Mood: ${entry.sentiment}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                if (entry.insight.isNotBlank()) {
                                    Spacer(Modifier.height(2.dp))
                                    Text(
                                        text = "AI Insight: ${entry.insight}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.primary,
                                        maxLines = 2
                                    )
                                }
                            }
                            Spacer(Modifier.width(8.dp))
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = getSentimentColor(getSentimentValue(entry.sentiment)).copy(alpha = 0.2f)
                            ) {
                                Text(
                                    text = "${getSentimentValue(entry.sentiment).toInt()}%",
                                    color = getSentimentColor(getSentimentValue(entry.sentiment)),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun SentimentHeatmapLegend() {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "Legend:",
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        val tiers = listOf(
            "Low (<35%)" to Color(0xFFE53935),
            "Uncertain" to Color(0xFFFB8C00),
            "Neutral" to Color(0xFFFDD835),
            "Reflective" to Color(0xFF039BE5),
            "Optimal (>80%)" to Color(0xFF43A047)
        )

        tiers.forEach { (label, color) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(color)
                )
                Spacer(Modifier.width(3.dp))
                Text(
                    text = label,
                    fontSize = 9.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
fun MonthlyTrendBreakdown(monthEntries: List<JournalEntry>) {
    val scores = monthEntries.map { getSentimentValue(it.sentiment) }
    val highCount = scores.count { it >= 80 }
    val balancedCount = scores.count { it in 50f..79.9f }
    val challengingCount = scores.count { it < 50 }
    val total = scores.size.toFloat()

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(10.dp)) {
            Text(
                text = "Monthly Emotional Distribution",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(6.dp))

            // Multi-segment progress bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(8.dp)
                    .clip(RoundedCornerShape(4.dp))
            ) {
                if (highCount > 0) {
                    Box(
                        modifier = Modifier
                            .weight(highCount / total)
                            .background(Color(0xFF43A047))
                    )
                }
                if (balancedCount > 0) {
                    Box(
                        modifier = Modifier
                            .weight(balancedCount / total)
                            .background(Color(0xFF039BE5))
                    )
                }
                if (challengingCount > 0) {
                    Box(
                        modifier = Modifier
                            .weight(challengingCount / total)
                            .background(Color(0xFFE53935))
                    )
                }
            }

            Spacer(Modifier.height(6.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "🟢 Positive: $highCount (${(highCount / total * 100).toInt()}%)",
                    fontSize = 10.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = "🔵 Balanced: $balancedCount (${(balancedCount / total * 100).toInt()}%)",
                    fontSize = 10.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = "🔴 Challenged: $challengingCount (${(challengingCount / total * 100).toInt()}%)",
                    fontSize = 10.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

fun generateMonthGrid(
    year: Int,
    month: Int,
    todayCal: Calendar,
    entriesByDate: Map<String, List<JournalEntry>>
): List<CalendarDayData> {
    val result = mutableListOf<CalendarDayData>()
    val cal = Calendar.getInstance().apply {
        set(Calendar.YEAR, year)
        set(Calendar.MONTH, month)
        set(Calendar.DAY_OF_MONTH, 1)
    }

    val firstDayOfWeek = cal.get(Calendar.DAY_OF_WEEK) - 1 // 0 (Sun) - 6 (Sat)
    val daysInMonth = cal.getActualMaximum(Calendar.DAY_OF_MONTH)

    // Previous month filler days
    val prevMonthCal = (cal.clone() as Calendar).apply { add(Calendar.MONTH, -1) }
    val daysInPrevMonth = prevMonthCal.getActualMaximum(Calendar.DAY_OF_MONTH)
    val prevMonth = prevMonthCal.get(Calendar.MONTH)
    val prevYear = prevMonthCal.get(Calendar.YEAR)

    for (i in firstDayOfWeek - 1 downTo 0) {
        val dayNum = daysInPrevMonth - i
        val dateKey = String.format(Locale.getDefault(), "%04d-%02d-%02d", prevYear, prevMonth + 1, dayNum)
        val dayEntries = entriesByDate[dateKey] ?: emptyList()
        val scores = dayEntries.map { getSentimentValue(it.sentiment) }
        val avgScore = if (scores.isNotEmpty()) scores.average().toFloat() else null

        result.add(
            CalendarDayData(
                year = prevYear,
                month = prevMonth,
                dayOfMonth = dayNum,
                isCurrentMonth = false,
                isToday = false,
                entries = dayEntries,
                avgSentimentScore = avgScore,
                dominantSentiment = dayEntries.firstOrNull()?.sentiment,
                dominantPattern = dayEntries.firstOrNull()?.cognitivePattern
            )
        )
    }

    // Current Month days
    val isCurrentYear = todayCal.get(Calendar.YEAR) == year
    val isCurrentMonthToday = todayCal.get(Calendar.MONTH) == month
    val todayDate = todayCal.get(Calendar.DAY_OF_MONTH)

    for (day in 1..daysInMonth) {
        val dateKey = String.format(Locale.getDefault(), "%04d-%02d-%02d", year, month + 1, day)
        val dayEntries = entriesByDate[dateKey] ?: emptyList()
        val scores = dayEntries.map { getSentimentValue(it.sentiment) }
        val avgScore = if (scores.isNotEmpty()) scores.average().toFloat() else null
        val isToday = isCurrentYear && isCurrentMonthToday && (todayDate == day)

        result.add(
            CalendarDayData(
                year = year,
                month = month,
                dayOfMonth = day,
                isCurrentMonth = true,
                isToday = isToday,
                entries = dayEntries,
                avgSentimentScore = avgScore,
                dominantSentiment = dayEntries.firstOrNull()?.sentiment,
                dominantPattern = dayEntries.firstOrNull()?.cognitivePattern
            )
        )
    }

    // Next month filler days (fill up to 42 cells)
    val nextMonthCal = (cal.clone() as Calendar).apply { add(Calendar.MONTH, 1) }
    val nextMonth = nextMonthCal.get(Calendar.MONTH)
    val nextYear = nextMonthCal.get(Calendar.YEAR)
    var nextDay = 1

    while (result.size < 42) {
        val dateKey = String.format(Locale.getDefault(), "%04d-%02d-%02d", nextYear, nextMonth + 1, nextDay)
        val dayEntries = entriesByDate[dateKey] ?: emptyList()
        val scores = dayEntries.map { getSentimentValue(it.sentiment) }
        val avgScore = if (scores.isNotEmpty()) scores.average().toFloat() else null

        result.add(
            CalendarDayData(
                year = nextYear,
                month = nextMonth,
                dayOfMonth = nextDay,
                isCurrentMonth = false,
                isToday = false,
                entries = dayEntries,
                avgSentimentScore = avgScore,
                dominantSentiment = dayEntries.firstOrNull()?.sentiment,
                dominantPattern = dayEntries.firstOrNull()?.cognitivePattern
            )
        )
        nextDay++
    }

    return result
}

fun getSentimentColor(score: Float): Color {
    return when {
        score >= 80f -> Color(0xFF43A047) // Emerald / Green
        score >= 65f -> Color(0xFF039BE5) // Cyan / Blue
        score >= 45f -> Color(0xFFFDD835) // Amber / Yellow
        score >= 30f -> Color(0xFFFB8C00) // Orange
        else -> Color(0xFFE53935)         // Coral / Red
    }
}

fun getSentimentIcon(score: Float): ImageVector {
    return when {
        score >= 80f -> Icons.Default.SentimentVerySatisfied
        score >= 65f -> Icons.Default.SentimentSatisfied
        score >= 45f -> Icons.Default.SentimentNeutral
        score >= 30f -> Icons.Default.SentimentDissatisfied
        else -> Icons.Default.SentimentVeryDissatisfied
    }
}
