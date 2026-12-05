package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddCircleOutline
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Insights
import androidx.compose.material.icons.filled.SentimentDissatisfied
import androidx.compose.material.icons.filled.SentimentNeutral
import androidx.compose.material.icons.filled.SentimentSatisfied
import androidx.compose.material.icons.filled.SentimentVeryDissatisfied
import androidx.compose.material.icons.filled.SentimentVerySatisfied
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.database.DailyMoodLogEntity
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

data class MoodScaleLevel(
    val score: Int,
    val label: String,
    val defaultMoodTag: String,
    val icon: ImageVector
)

val MOOD_SCALE_LEVELS = listOf(
    MoodScaleLevel(1, "Heavy", "Stressed", Icons.Default.SentimentVeryDissatisfied),
    MoodScaleLevel(2, "Low", "Uncertain", Icons.Default.SentimentDissatisfied),
    MoodScaleLevel(3, "Steady", "Reflective", Icons.Default.SentimentNeutral),
    MoodScaleLevel(4, "Good", "Calm", Icons.Default.SentimentSatisfied),
    MoodScaleLevel(5, "Peak", "Energized", Icons.Default.SentimentVerySatisfied)
)

fun suggestedScoreForMoodLabel(label: String): Int = when (label.trim().lowercase()) {
    "energized", "grateful", "determined" -> 5
    "calm" -> 4
    "reflective" -> 3
    "uncertain" -> 2
    "stressed" -> 1
    else -> 3
}

@Composable
fun DailyMoodTrackerCard(
    moodLogs: List<DailyMoodLogEntity>,
    selectedMoodLabel: String,
    selectedMoodScore: Int,
    selectedEnergyLevel: Int,
    moodNote: String,
    feedbackMessage: String?,
    onSelectMoodLabel: (String) -> Unit,
    onSelectMoodScore: (Int) -> Unit,
    onSelectEnergyLevel: (Int) -> Unit,
    onMoodNoteChange: (String) -> Unit,
    onLogCheckIn: () -> Unit,
    onDismissFeedback: () -> Unit,
    onOpenSentimentDashboard: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    var showDetails by rememberSaveable { mutableStateOf(false) }

    val todayKey = remember {
        SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
    }
    val todayLogs = remember(moodLogs, todayKey) {
        moodLogs.filter { it.dateKey == todayKey }
    }
    val sevenDayPoints = remember(moodLogs) {
        buildSevenDayMoodPulse(moodLogs)
    }
    val avgMood = remember(moodLogs) {
        if (moodLogs.isEmpty()) null else moodLogs.take(14).map { it.moodScore }.average()
    }

    Card(
        modifier = modifier
            .fillMaxWidth()
            .testTag("daily_mood_tracker_card"),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        ),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Header row: Emotional Pulse + Today count + 7d Avg
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Daily Mood & Emotional Pulse",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = if (todayLogs.isNotEmpty()) {
                            "Today: ${todayLogs.first().moodLabel} (${todayLogs.first().moodScore}/5) • ${todayLogs.size} logged"
                        } else {
                            "Syncs automatically with your Gemini journal insight"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (avgMood != null) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.primaryContainer
                        ) {
                            Text(
                                text = "Avg ${"%.1f".format(avgMood)}/5",
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                    }

                    if (onOpenSentimentDashboard != null) {
                        TextButton(
                            onClick = onOpenSentimentDashboard,
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("btn_mood_card_open_dashboard"),
                            contentPadding = PaddingValues(horizontal = 8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Insights,
                                contentDescription = "Open Sentiment Dashboard",
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = "Trends",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }

            // 5-Point Emotional Scale Selector
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                MOOD_SCALE_LEVELS.forEach { level ->
                    val isSelected = selectedMoodScore == level.score
                    val activeTint = moodColorForScore(level.score)
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = if (isSelected) activeTint.copy(alpha = 0.16f) else MaterialTheme.colorScheme.surface,
                        border = BorderStroke(
                            width = if (isSelected) 1.5.dp else 1.dp,
                            color = if (isSelected) activeTint else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 3.dp)
                            .heightIn(min = 48.dp)
                            .clickable {
                                onSelectMoodScore(level.score)
                                onSelectMoodLabel(level.defaultMoodTag)
                            }
                            .testTag("mood_scale_${level.score}")
                    ) {
                        Column(
                            modifier = Modifier.padding(vertical = 6.dp, horizontal = 2.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Icon(
                                imageVector = level.icon,
                                contentDescription = "${level.label} mood (${level.score}/5)",
                                tint = if (isSelected) activeTint else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(22.dp)
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = level.label,
                                maxLines = 1,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                color = if (isSelected) activeTint else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            // Nuance Mood Tags synced with Daily Reflection Composer
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(DAILY_MOOD_OPTIONS) { mood ->
                    val selected = selectedMoodLabel == mood
                    FilterChip(
                        selected = selected,
                        onClick = {
                            onSelectMoodLabel(mood)
                            onSelectMoodScore(suggestedScoreForMoodLabel(mood))
                        },
                        label = { Text(mood) },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("mood_chip_${mood.lowercase()}")
                    )
                }
            }

            // Compact Energy Level & Quick Check-In Action Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Bolt,
                        contentDescription = "Energy level",
                        modifier = Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.secondary
                    )
                    Text(
                        text = "Energy:",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    (1..5).forEach { energy ->
                        val active = selectedEnergyLevel == energy
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .sizeIn(minWidth = 38.dp, minHeight = 48.dp)
                                .clip(CircleShape)
                                .clickable { onSelectEnergyLevel(energy) }
                                .testTag("energy_level_$energy")
                        ) {
                            Surface(
                                shape = CircleShape,
                                color = if (active) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.surface,
                                border = BorderStroke(
                                    1.dp,
                                    if (active) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.outlineVariant
                                ),
                                modifier = Modifier.size(32.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Text(
                                        text = "$energy",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = if (active) MaterialTheme.colorScheme.onSecondary else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }

                TextButton(
                    onClick = { showDetails = !showDetails },
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("btn_toggle_mood_details"),
                    contentPadding = PaddingValues(horizontal = 8.dp)
                ) {
                    Text(
                        text = if (showDetails) "Less" else "7d Pulse",
                        style = MaterialTheme.typography.labelMedium
                    )
                    Icon(
                        imageVector = if (showDetails) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                        contentDescription = if (showDetails) "Hide mood details" else "Show 7-day mood pulse",
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            // Expandable Trigger Note + 7-Day Sentiment Pulse + Quick Log CTA
            AnimatedVisibility(visible = showDetails || feedbackMessage != null) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    // 7-Day Emotional Pulse Bar
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surface
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "7-Day Emotional Pulse",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.Bottom
                            ) {
                                sevenDayPoints.forEach { dayPoint ->
                                    Column(
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(4.dp),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        val score = dayPoint.avgScore
                                        val barHeight = if (score != null) (10 + (score * 8)).dp else 8.dp
                                        val barColor = if (score != null) {
                                            moodColorForScore(score.toInt().coerceIn(1, 5))
                                        } else {
                                            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
                                        }
                                        Box(
                                            modifier = Modifier
                                                .width(14.dp)
                                                .height(barHeight)
                                                .clip(RoundedCornerShape(6.dp))
                                                .background(barColor)
                                        )
                                        Text(
                                            text = dayPoint.dayLetter,
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = if (dayPoint.isToday) FontWeight.Bold else FontWeight.Normal,
                                            color = if (dayPoint.isToday) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }
                    }

                    OutlinedTextField(
                        value = moodNote,
                        onValueChange = onMoodNoteChange,
                        label = { Text("What's shaping your mood right now? (optional)") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("mood_driver_note_input")
                    )

                    if (feedbackMessage != null) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.primaryContainer,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onDismissFeedback() }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.CheckCircle,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = feedbackMessage,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }
                }
            }

            // Standalone Check-In CTA (logs sentiment directly even without writing a long journal entry)
            Button(
                onClick = onLogCheckIn,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("btn_log_mood_checkin"),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                )
            ) {
                Icon(
                    imageVector = Icons.Default.AddCircleOutline,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "Log $selectedMoodLabel ($selectedMoodScore/5) Check-In (+15 XP)",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

private data class SevenDayMoodPoint(
    val dateKey: String,
    val dayLetter: String,
    val avgScore: Double?,
    val isToday: Boolean
)

private fun buildSevenDayMoodPulse(logs: List<DailyMoodLogEntity>): List<SevenDayMoodPoint> {
    val keyFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
    val dayFmt = SimpleDateFormat("EEEEE", Locale.getDefault())
    val byDay = logs.groupBy { it.dateKey }
    val cal = Calendar.getInstance()
    val todayKey = keyFmt.format(cal.time)

    val out = mutableListOf<SevenDayMoodPoint>()
    for (offset in -6..0) {
        val c = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, offset) }
        val key = keyFmt.format(c.time)
        val dayLogs = byDay[key].orEmpty()
        val avg = if (dayLogs.isEmpty()) null else dayLogs.map { it.moodScore }.average()
        out.add(
            SevenDayMoodPoint(
                dateKey = key,
                dayLetter = dayFmt.format(c.time).take(1).uppercase(Locale.getDefault()),
                avgScore = avg,
                isToday = key == todayKey
            )
        )
    }
    return out
}

@Composable
private fun moodColorForScore(score: Int): Color = when (score) {
    1 -> MaterialTheme.colorScheme.error
    2 -> MaterialTheme.colorScheme.tertiary
    3 -> MaterialTheme.colorScheme.secondary
    4 -> MaterialTheme.colorScheme.primary
    else -> MaterialTheme.colorScheme.primary
}
