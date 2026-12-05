package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Analytics
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ShowChart
import androidx.compose.material.icons.filled.TrendingUp
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.database.GrowthStrategy
import com.example.data.database.JournalEntry
import com.example.data.database.PersonaState
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.pow
import kotlin.math.sqrt

data class ChartDataPoint(
    val entryId: Int,
    val dateLabel: String,
    val title: String,
    val sentimentScore: Float, // 0 - 100
    val clarityScore: Float,   // 0 - 100 (from 1-5 rating * 20)
    val sentimentText: String,
    val cognitivePattern: String,
    val timestamp: Long
)

@Composable
fun SentimentGrowthChartCard(
    entries: List<JournalEntry>,
    growthStrategies: List<GrowthStrategy>,
    personaState: PersonaState?
) {
    var selectedTimeFrame by remember { mutableStateOf("All Time") } // "All Time", "30 Days", "7 Days"
    var selectedMetric by remember { mutableStateOf("Sentiment") } // "Sentiment", "Clarity"
    var selectedDataPoint by remember { mutableStateOf<ChartDataPoint?>(null) }

    val now = System.currentTimeMillis()
    val filteredEntries = remember(entries, selectedTimeFrame) {
        val sorted = entries.sortedBy { it.timestamp }
        when (selectedTimeFrame) {
            "7 Days" -> sorted.filter { (now - it.timestamp) <= 7 * 24 * 60 * 60 * 1000L }
            "30 Days" -> sorted.filter { (now - it.timestamp) <= 30 * 24 * 60 * 60 * 1000L }
            else -> sorted
        }
    }

    val chartPoints = remember(filteredEntries) {
        val dateFormat = SimpleDateFormat("MMM d", Locale.getDefault())
        filteredEntries.map { entry ->
            val sentScore = getSentimentValue(entry.sentiment)
            val clarityScore = (entry.clarityRating.coerceIn(1, 5) * 20).toFloat()
            ChartDataPoint(
                entryId = entry.id,
                dateLabel = dateFormat.format(Date(entry.timestamp)),
                title = entry.title,
                sentimentScore = sentScore,
                clarityScore = clarityScore,
                sentimentText = entry.sentiment,
                cognitivePattern = entry.cognitivePattern,
                timestamp = entry.timestamp
            )
        }
    }

    // Calculated Summary Metrics
    val avgSentiment = if (chartPoints.isNotEmpty()) chartPoints.map { it.sentimentScore }.average().toInt() else 0
    val avgClarity = if (chartPoints.isNotEmpty()) (chartPoints.map { it.clarityScore }.average() / 20.0).toFloat() else 0f
    val completedStrategiesCount = growthStrategies.count { it.isCompleted }
    val totalStrategiesCount = growthStrategies.size
    val strategyCompletionRate = if (totalStrategiesCount > 0) (completedStrategiesCount.toFloat() / totalStrategiesCount) * 100 else 0f

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("sentiment_growth_dashboard_card"),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            // Header Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Default.Analytics,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(24.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "Sentiment & Growth Trends",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                }

                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.primaryContainer
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.TrendingUp,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = "${chartPoints.size} Data Points",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            Spacer(Modifier.height(12.dp))

            // Timeframe & Metric Toggle Chips
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Timeframe Selectors
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("All Time", "30 Days", "7 Days").forEach { tf ->
                        val isSel = selectedTimeFrame == tf
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = if (isSel) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
                            modifier = Modifier.clickable { selectedTimeFrame = tf }
                        ) {
                            Text(
                                text = tf,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                style = MaterialTheme.typography.labelSmall,
                                color = if (isSel) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }

                // Metric Toggle
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    listOf("Sentiment", "Clarity").forEach { metric ->
                        val isSel = selectedMetric == metric
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = if (isSel) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.surfaceVariant,
                            modifier = Modifier.clickable { selectedMetric = metric }
                        ) {
                            Text(
                                text = metric,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                style = MaterialTheme.typography.labelSmall,
                                color = if (isSel) MaterialTheme.colorScheme.onSecondary else MaterialTheme.colorScheme.onSurfaceVariant,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(16.dp))

            // Native Jetpack Compose Canvas Interactive Chart Component
            if (chartPoints.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(180.dp)
                        .background(
                            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f),
                            shape = RoundedCornerShape(12.dp)
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            imageVector = Icons.Default.ShowChart,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(36.dp)
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "Insufficient room data for trend visualization",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "Record journal entries to generate timeline analytics.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                        )
                    }
                }
            } else {
                val lineColor = if (selectedMetric == "Sentiment") MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary
                val pointColor = if (selectedMetric == "Sentiment") MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary
                val gridColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f)

                Column {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(200.dp)
                            .background(
                                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.2f),
                                shape = RoundedCornerShape(12.dp)
                            )
                            .padding(horizontal = 12.dp, vertical = 12.dp)
                    ) {
                        CanvasChart(
                            chartPoints = chartPoints,
                            selectedMetric = selectedMetric,
                            lineColor = lineColor,
                            pointColor = pointColor,
                            gridColor = gridColor,
                            selectedPoint = selectedDataPoint,
                            onPointSelected = { point -> selectedDataPoint = point }
                        )
                    }

                    // Y-Axis Scale Legend Footer
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp, start = 4.dp, end = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = if (selectedMetric == "Sentiment") "Low / Stress (0%)" else "Unclear (1/5)",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = if (selectedMetric == "Sentiment") "Neutral (50%)" else "Moderate (3/5)",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = if (selectedMetric == "Sentiment") "High / Confident (100%)" else "High Clarity (5/5)",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            // Selected Data Point Interactive Tooltip Detail
            selectedDataPoint?.let { point ->
                Spacer(Modifier.height(12.dp))
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = point.title,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onTertiaryContainer
                            )
                            Text(
                                text = point.dateLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onTertiaryContainer.copy(alpha = 0.8f)
                            )
                        }
                        Spacer(Modifier.height(4.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "Sentiment: ${point.sentimentText} (${point.sentimentScore.toInt()}%)",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onTertiaryContainer
                            )
                            Text(
                                text = "Clarity: ${(point.clarityScore / 20).toInt()}/5",
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onTertiaryContainer
                            )
                        }
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = "Pattern: ${point.cognitivePattern}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.tertiary
                        )
                    }
                }
            }

            Spacer(Modifier.height(16.dp))

            // Summary Analytics Grid
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // Avg Sentiment Card
                MetricSummaryBox(
                    modifier = Modifier.weight(1f),
                    title = "Avg Sentiment",
                    value = if (chartPoints.isNotEmpty()) "$avgSentiment%" else "--",
                    subtitle = getSentimentLabel(avgSentiment),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                )

                // Avg Clarity Card
                MetricSummaryBox(
                    modifier = Modifier.weight(1f),
                    title = "Avg Clarity",
                    value = if (chartPoints.isNotEmpty()) String.format(Locale.US, "%.1f / 5", avgClarity) else "--",
                    subtitle = "Decisiveness Index",
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                )

                // Growth Strategies Progress
                MetricSummaryBox(
                    modifier = Modifier.weight(1f),
                    title = "Growth Exercises",
                    value = "$completedStrategiesCount / $totalStrategiesCount",
                    subtitle = "${strategyCompletionRate.toInt()}% Complete",
                    color = MaterialTheme.colorScheme.tertiaryContainer,
                    contentColor = MaterialTheme.colorScheme.onTertiaryContainer
                )
            }
        }
    }
}

@Composable
fun CanvasChart(
    chartPoints: List<ChartDataPoint>,
    selectedMetric: String,
    lineColor: Color,
    pointColor: Color,
    gridColor: Color,
    selectedPoint: ChartDataPoint?,
    onPointSelected: (ChartDataPoint?) -> Unit
) {
    val nodePositions = remember { mutableStateOf<List<Pair<ChartDataPoint, Offset>>>(emptyList()) }

    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(180.dp)
            .pointerInput(chartPoints, selectedMetric) {
                detectTapGestures { tapOffset ->
                    val positions = nodePositions.value
                    if (positions.isNotEmpty()) {
                        // Find closest node within 40dp threshold
                        val closest = positions.minByOrNull { (_, offset) ->
                            val dx = tapOffset.x - offset.x
                            val dy = tapOffset.y - offset.y
                            sqrt(dx * dx + dy * dy)
                        }
                        if (closest != null) {
                            val dx = tapOffset.x - closest.second.x
                            val dy = tapOffset.y - closest.second.y
                            val dist = sqrt(dx * dx + dy * dy)
                            if (dist < 80f) {
                                onPointSelected(closest.first)
                            } else {
                                onPointSelected(null)
                            }
                        }
                    }
                }
            }
    ) {
        val width = size.width
        val height = size.height

        // 1. Draw Grid Lines (Horizontal at 25%, 50%, 75%)
        val dashEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 10f), 0f)
        for (ratio in listOf(0.25f, 0.5f, 0.75f)) {
            val y = height * (1f - ratio)
            drawLine(
                color = gridColor,
                start = Offset(0f, y),
                end = Offset(width, y),
                strokeWidth = 2f,
                pathEffect = dashEffect
            )
        }

        if (chartPoints.isEmpty()) return@Canvas

        // 2. Map Points to Canvas Coordinates
        val paddingHorizontal = 24f
        val paddingVertical = 20f
        val usableWidth = width - (paddingHorizontal * 2)
        val usableHeight = height - (paddingVertical * 2)

        val positions = mutableListOf<Pair<ChartDataPoint, Offset>>()

        val stepX = if (chartPoints.size > 1) usableWidth / (chartPoints.size - 1) else usableWidth / 2

        chartPoints.forEachIndexed { idx, pt ->
            val x = if (chartPoints.size == 1) width / 2 else paddingHorizontal + (idx * stepX)
            val scoreVal = if (selectedMetric == "Sentiment") pt.sentimentScore else pt.clarityScore
            val normalizedVal = (scoreVal / 100f).coerceIn(0f, 1f)
            val y = height - paddingVertical - (normalizedVal * usableHeight)
            positions.add(pt to Offset(x, y))
        }

        nodePositions.value = positions

        // 3. Draw Path Line and Gradient Fill
        if (positions.size > 1) {
            val path = Path().apply {
                moveTo(positions[0].second.x, positions[0].second.y)
                for (i in 1 until positions.size) {
                    val p1 = positions[i - 1].second
                    val p2 = positions[i].second
                    val cx = (p1.x + p2.x) / 2
                    cubicTo(cx, p1.y, cx, p2.y, p2.x, p2.y)
                }
            }

            // Gradient Fill under curve
            val fillPath = Path().apply {
                addPath(path)
                lineTo(positions.last().second.x, height)
                lineTo(positions.first().second.x, height)
                close()
            }

            drawPath(
                path = fillPath,
                brush = Brush.verticalGradient(
                    colors = listOf(lineColor.copy(alpha = 0.35f), lineColor.copy(alpha = 0.02f)),
                    startY = 0f,
                    endY = height
                )
            )

            // Line Stroke
            drawPath(
                path = path,
                color = lineColor,
                style = Stroke(width = 6f)
            )
        }

        // 4. Draw Data Node Points
        positions.forEach { (pt, offset) ->
            val isSelected = selectedPoint?.entryId == pt.entryId

            // Outer ring
            drawCircle(
                color = if (isSelected) lineColor else lineColor.copy(alpha = 0.3f),
                radius = if (isSelected) 16f else 10f,
                center = offset
            )

            // Inner solid node
            drawCircle(
                color = if (isSelected) Color.White else pointColor,
                radius = if (isSelected) 10f else 6f,
                center = offset
            )
        }
    }
}

@Composable
fun MetricSummaryBox(
    modifier: Modifier = Modifier,
    title: String,
    value: String,
    subtitle: String,
    color: Color,
    contentColor: Color
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(14.dp),
        color = color
    ) {
        Column(modifier = Modifier.padding(10.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelSmall,
                color = contentColor.copy(alpha = 0.8f)
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = value,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = contentColor
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = contentColor.copy(alpha = 0.9f)
            )
        }
    }
}

fun getSentimentValue(sentiment: String): Float {
    return when (sentiment.lowercase(Locale.ROOT)) {
        "determined", "confident", "bold", "optimistic", "empowered" -> 90f
        "calm", "reflective", "balanced", "focused", "peaceful" -> 75f
        "neutral", "curious", "analytical", "thoughtful" -> 55f
        "uncertain", "seeking clarity", "hesitant", "puzzled" -> 35f
        "overwhelmed", "stressed", "anxious", "frustrated" -> 20f
        else -> 60f
    }
}

fun getSentimentLabel(score: Int): String {
    return when {
        score >= 80 -> "Highly Positive"
        score >= 65 -> "Reflective & Calm"
        score >= 45 -> "Balanced"
        score >= 30 -> "Uncertain"
        else -> "Overwhelmed"
    }
}
