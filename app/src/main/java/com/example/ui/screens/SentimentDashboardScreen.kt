package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.automirrored.filled.ShowChart
import androidx.compose.material.icons.automirrored.filled.TrendingDown
import androidx.compose.material.icons.automirrored.filled.TrendingFlat
import androidx.compose.material.icons.automirrored.filled.TrendingUp
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.Insights
import androidx.compose.material.icons.filled.SentimentSatisfied
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.analytics.DemoSentimentPreview
import com.example.data.analytics.EmotionalPatternInsight
import com.example.data.analytics.SentimentAnalyticsEngine
import com.example.data.analytics.SentimentDashboardSummary
import com.example.data.analytics.SentimentTimeframe
import com.example.ui.PersonaViewModel
import com.example.ui.components.SentimentDistributionDonutCard
import com.example.ui.components.SentimentTrajectoryAreaChartCard
import com.example.ui.components.WeeklyRhythmBarChartCard
import java.util.Locale

@Composable
fun SentimentDashboardScreen(
    viewModel: PersonaViewModel,
    onNavigateToJournal: () -> Unit,
    onNavigateToChatWithPrompt: (String) -> Unit
) {
    val moodLogs by viewModel.dailyMoodLogs.collectAsState()
    val journalEntries by viewModel.journalEntries.collectAsState()

    var selectedTimeframeName by rememberSaveable { mutableStateOf(SentimentTimeframe.MONTH.name) }
    val selectedTimeframe = remember(selectedTimeframeName) {
        SentimentTimeframe.entries.firstOrNull { it.name == selectedTimeframeName } ?: SentimentTimeframe.MONTH
    }

    val summary = remember(moodLogs, journalEntries, selectedTimeframe) {
        SentimentAnalyticsEngine.computeDashboardSummary(
            moodLogs = moodLogs,
            journalEntries = journalEntries,
            timeframe = selectedTimeframe
        )
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("sentiment_dashboard_screen"),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            SentimentDashboardSections(
                summary = summary,
                selectedTimeframe = selectedTimeframe,
                onSelectTimeframe = { selectedTimeframeName = it.name },
                onNavigateToJournal = onNavigateToJournal,
                onNavigateToChatWithPrompt = onNavigateToChatWithPrompt
            )
        }
        item {
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
fun SentimentDashboardSections(
    summary: SentimentDashboardSummary,
    selectedTimeframe: SentimentTimeframe,
    onSelectTimeframe: (SentimentTimeframe) -> Unit,
    onNavigateToJournal: () -> Unit,
    onNavigateToChatWithPrompt: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    var preview by rememberSaveable { mutableStateOf(false) }
    val previewNow = remember { System.currentTimeMillis() }
    val visibleSummary = if (preview) {
        remember(selectedTimeframe, previewNow) {
            DemoSentimentPreview.summary(selectedTimeframe, previewNow)
        }
    } else summary
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        OutlinedButton(
            onClick = { preview = !preview },
            modifier = Modifier.fillMaxWidth().testTag("btn_empty_load_demo_moods")
        ) {
            Text(if (preview) "Return to my data" else "Preview sample charts")
        }
        if (preview) {
            Text(
                "Sample data only. Nothing is saved or sent to AI.",
                modifier = Modifier.testTag("sentiment_demo_preview_banner"),
                style = MaterialTheme.typography.bodyMedium
            )
        }

        // 1. Header Banner + Timeframe Filter
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("sentiment_dashboard_header"),
            shape = RoundedCornerShape(22.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
            ),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.25f))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f)
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(42.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Default.Insights,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onPrimary,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        }
                        Spacer(Modifier.width(12.dp))
                        Column {
                            Text(
                                text = "Emotional Growth Analytics",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = if (visibleSummary.totalRecords > 0) {
                                    "${visibleSummary.totalRecords} sentiment logs across ${visibleSummary.activeDaysCount} active days"
                                } else {
                                    "Visualize sentiment trajectory, stability & weekly rhythms"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    if (visibleSummary.longestStreakDays > 0) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surface
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.CalendarMonth,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(14.dp)
                                )
                                Text(
                                    text = "${visibleSummary.longestStreakDays}d run",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }

                // Timeframe Filter Row (48dp accessible chips)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SentimentTimeframe.entries.forEach { tf ->
                        FilterChip(
                            selected = selectedTimeframe == tf,
                            onClick = { onSelectTimeframe(tf) },
                            label = {
                                Text(
                                    text = tf.label,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = if (selectedTimeframe == tf) FontWeight.Bold else FontWeight.Medium
                                )
                            },
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("sentiment_tf_${tf.name.lowercase()}")
                        )
                    }
                }
            }
        }

        // 2. Summary Statistics 2x2 Bento Grid
        SummaryStatisticsBentoGrid(summary = visibleSummary)

        if (visibleSummary.totalRecords == 0) {
            // Friendly First-Launch Empty State
            SentimentEmptyStateCard(
                onLogMoodNow = onNavigateToJournal
            )
        } else {
            // 3. Interactive Dual-Series Area & Line Chart (Mood + Energy over Time)
            SentimentTrajectoryAreaChartCard(
                dailySeries = visibleSummary.dailySeries,
                avgMoodScore = visibleSummary.avgMoodScore
            )

            // 4. Interactive Sentiment Distribution Donut Chart
            SentimentDistributionDonutCard(
                slices = visibleSummary.distribution,
                totalRecords = visibleSummary.totalRecords
            )

            // 5. Day-of-Week Emotional Rhythm Grouped Bar Chart
            WeeklyRhythmBarChartCard(
                weekdayBars = visibleSummary.weekdayRhythm
            )

            // 6. Automated Emotional Growth Pattern Callouts
            if (!preview && visibleSummary.patternInsights.isNotEmpty()) {
                EmotionalGrowthPatternsCard(
                    insights = visibleSummary.patternInsights,
                    summary = visibleSummary,
                    onNavigateToJournal = onNavigateToJournal,
                    onNavigateToChatWithPrompt = onNavigateToChatWithPrompt
                )
            }
        }
    }
}

@Composable
private fun SummaryStatisticsBentoGrid(
    summary: SentimentDashboardSummary
) {
    val hasData = summary.totalRecords > 0
    val growthIcon = when {
        !hasData -> Icons.AutoMirrored.Filled.TrendingFlat
        summary.growthDelta >= 0.2f -> Icons.AutoMirrored.Filled.TrendingUp
        summary.growthDelta <= -0.2f -> Icons.AutoMirrored.Filled.TrendingDown
        else -> Icons.AutoMirrored.Filled.TrendingFlat
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("sentiment_kpi_grid"),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            SentimentKpiTile(
                title = "Average Mood",
                value = if (hasData) String.format(Locale.US, "%.1f / 5", summary.avgMoodScore) else "—",
                subtitle = if (hasData) "Top: ${summary.dominantMoodLabel}" else "No check-ins yet",
                icon = Icons.Default.SentimentSatisfied,
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier
                    .weight(1f)
                    .testTag("kpi_avg_mood")
            )

            SentimentKpiTile(
                title = "Growth Shift",
                value = if (hasData) String.format(Locale.US, "%+.1f", summary.growthDelta) else "—",
                subtitle = summary.growthTrendLabel,
                icon = growthIcon,
                containerColor = MaterialTheme.colorScheme.secondaryContainer,
                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier
                    .weight(1f)
                    .testTag("kpi_growth_shift")
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            SentimentKpiTile(
                title = "Stability Index",
                value = if (hasData) "${summary.emotionalStabilityIndex}%" else "—",
                subtitle = if (hasData) "${summary.positiveSharePercent}% positive days" else "Tracks steadiness",
                icon = Icons.Default.Shield,
                containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                modifier = Modifier
                    .weight(1f)
                    .testTag("kpi_stability_index")
            )

            SentimentKpiTile(
                title = "Avg Energy",
                value = if (hasData) String.format(Locale.US, "%.1f / 5", summary.avgEnergyScore) else "—",
                subtitle = if (hasData) "Peak day: ${summary.bestWeekdayLabel}" else "Weekly cadence",
                icon = Icons.Default.Bolt,
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                contentColor = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier
                    .weight(1f)
                    .testTag("kpi_avg_energy")
            )
        }
    }
}

@Composable
private fun SentimentKpiTile(
    title: String,
    value: String,
    subtitle: String,
    icon: ImageVector,
    containerColor: Color,
    contentColor: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(18.dp),
        color = containerColor
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelMedium,
                    color = contentColor.copy(alpha = 0.85f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = contentColor,
                    modifier = Modifier.size(18.dp)
                )
            }
            Text(
                text = value,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                color = contentColor,
                maxLines = 1
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = contentColor.copy(alpha = 0.82f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun SentimentEmptyStateCard(
    onLogMoodNow: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("sentiment_empty_state_card"),
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier.size(56.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ShowChart,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(28.dp)
                    )
                }
            }

            Text(
                text = "Your Emotional Growth Timeline Awaits",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center
            )

            Text(
                text = "Record daily mood check-ins or reflections to unlock interactive sentiment curves, mood distribution charts, and weekly rhythm analytics.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(
                    onClick = onLogMoodNow,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("btn_empty_log_mood"),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Icon(Icons.Default.EditNote, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Log Mood", maxLines = 1)
                }

            }
        }
    }
}

@Composable
private fun EmotionalGrowthPatternsCard(
    insights: List<EmotionalPatternInsight>,
    summary: SentimentDashboardSummary,
    onNavigateToJournal: () -> Unit,
    onNavigateToChatWithPrompt: (String) -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("emotional_patterns_card"),
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.AutoAwesome,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp)
                )
                Text(
                    text = "Emotional Growth Patterns",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
            }

            insights.forEach { insight ->
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = if (insight.isPositive) {
                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f)
                    } else {
                        MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.45f)
                    }
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = insight.title,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.weight(1f)
                            )
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = MaterialTheme.colorScheme.surface
                            ) {
                                Text(
                                    text = insight.badgeText,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                        Text(
                            text = insight.description,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            // Follow-up Actions
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = onNavigateToJournal,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("btn_dashboard_log_reflection"),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Icon(Icons.Default.EditNote, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Log Check-In", maxLines = 1)
                }

                Button(
                    onClick = {
                        val prompt = "Review my emotional growth pattern: my average mood is ${String.format(Locale.US, "%.1f", summary.avgMoodScore)}/5 with a ${String.format(Locale.US, "%+.1f", summary.growthDelta)} shift, top emotion ${summary.dominantMoodLabel}, and ${summary.emotionalStabilityIndex}% stability. What blind spot or habit should I focus on next?"
                        onNavigateToChatWithPrompt(prompt)
                    },
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("btn_dashboard_spar_patterns"),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Icon(Icons.AutoMirrored.Filled.Chat, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Spar Pattern", maxLines = 1)
                }
            }
        }
    }
}
