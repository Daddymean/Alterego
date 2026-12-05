package com.example.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ShowChart
import androidx.compose.material.icons.automirrored.filled.TrendingUp
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.analytics.ChartSeriesMode
import com.example.data.analytics.DailySentimentPoint
import com.example.data.analytics.MoodDistributionSlice
import com.example.data.analytics.SentimentDashboardSummary
import com.example.data.analytics.WeekdayRhythmBar
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Interactive dual-series smooth Area & Line Chart (Mood + Energy over time)
 * with crosshair scrubbing, dashed average reference line, and live tooltip readout.
 */
@Composable
fun SentimentTrajectoryAreaChartCard(
    dailySeries: List<DailySentimentPoint>,
    avgMoodScore: Float,
    modifier: Modifier = Modifier
) {
    var seriesMode by remember { mutableStateOf(ChartSeriesMode.BOTH) }
    var selectedIndex by remember(dailySeries) {
        mutableIntStateOf((dailySeries.size - 1).coerceAtLeast(0))
    }

    val moodColor = MaterialTheme.colorScheme.primary
    val energyColor = MaterialTheme.colorScheme.tertiary
    val gridColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
    val avgLineColor = MaterialTheme.colorScheme.secondary.copy(alpha = 0.7f)
    val surfaceColor = MaterialTheme.colorScheme.surface

    val activePoint = dailySeries.getOrNull(selectedIndex.coerceIn(0, (dailySeries.size - 1).coerceAtLeast(0)))

    Card(
        modifier = modifier
            .fillMaxWidth()
            .testTag("sentiment_trajectory_chart_card"),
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
            // Header & Legend
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Sentiment & Energy Trajectory",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Tap or drag across the timeline to inspect daily shifts",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.primaryContainer
                ) {
                    Text(
                        text = "${dailySeries.size}d plotted",
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }
            }

            // Series Toggle Pills (48dp accessible height)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ChartSeriesMode.entries.forEach { mode ->
                    FilterChip(
                        selected = seriesMode == mode,
                        onClick = { seriesMode = mode },
                        label = {
                            Text(
                                text = mode.label,
                                style = MaterialTheme.typography.labelSmall,
                                maxLines = 1
                            )
                        },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("chart_series_${mode.name.lowercase()}")
                    )
                }
            }

            // Interactive Tooltip Banner for Scrubbed Point
            if (activePoint != null) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("chart_active_tooltip")
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "${activePoint.shortDateLabel} • ${activePoint.dominantLabel}",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = activePoint.latestNote.ifBlank {
                                    "${activePoint.logCount} check-in${if (activePoint.logCount == 1) "" else "s"} recorded"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            TooltipMetricPill(
                                label = "Mood",
                                value = String.format(Locale.US, "%.1f", activePoint.avgMood),
                                dotColor = moodColor
                            )
                            TooltipMetricPill(
                                label = "Energy",
                                value = String.format(Locale.US, "%.1f", activePoint.avgEnergy),
                                dotColor = energyColor
                            )
                        }
                    }
                }
            }

            // Native Interactive Dual-Series Area/Line Canvas
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Y-Axis labels (5..1)
                Column(
                    modifier = Modifier
                        .height(196.dp)
                        .padding(end = 6.dp, top = 8.dp, bottom = 8.dp),
                    verticalArrangement = Arrangement.SpaceBetween,
                    horizontalAlignment = Alignment.End
                ) {
                    listOf("5.0", "4.0", "3.0", "2.0", "1.0").forEach { tick ->
                        Text(
                            text = tick,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(196.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerLow)
                        .padding(horizontal = 8.dp, vertical = 10.dp)
                ) {
                    val xCoordinates = remember { mutableStateOf<List<Float>>(emptyList()) }

                    Canvas(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(176.dp)
                            .pointerInput(dailySeries) {
                                detectTapGestures { offset ->
                                    val xs = xCoordinates.value
                                    if (xs.isNotEmpty()) {
                                        val nearestIdx = xs.indices.minByOrNull { abs(xs[it] - offset.x) } ?: 0
                                        selectedIndex = nearestIdx
                                    }
                                }
                            }
                            .pointerInput(dailySeries) {
                                detectHorizontalDragGestures { change, _ ->
                                    val xs = xCoordinates.value
                                    if (xs.isNotEmpty()) {
                                        val nearestIdx = xs.indices.minByOrNull { abs(xs[it] - change.position.x) } ?: 0
                                        selectedIndex = nearestIdx
                                    }
                                }
                            }
                    ) {
                        val w = size.width
                        val h = size.height
                        val padH = 14f
                        val padV = 10f
                        val usableW = (w - padH * 2).coerceAtLeast(1f)
                        val usableH = (h - padV * 2).coerceAtLeast(1f)

                        fun yForScore(score: Float): Float {
                            val norm = ((score - 1f) / 4f).coerceIn(0f, 1f)
                            return h - padV - (norm * usableH)
                        }

                        // Horizontal Cartesian Grid (scores 1..5)
                        val dashGrid = PathEffect.dashPathEffect(floatArrayOf(8f, 8f), 0f)
                        for (scoreTick in 1..5) {
                            val y = yForScore(scoreTick.toFloat())
                            drawLine(
                                color = gridColor,
                                start = Offset(0f, y),
                                end = Offset(w, y),
                                strokeWidth = 1.5f,
                                pathEffect = dashGrid
                            )
                        }

                        // Dashed Average Baseline Reference Line
                        if (avgMoodScore in 1f..5f && seriesMode != ChartSeriesMode.ENERGY) {
                            val avgY = yForScore(avgMoodScore)
                            drawLine(
                                color = avgLineColor,
                                start = Offset(0f, avgY),
                                end = Offset(w, avgY),
                                strokeWidth = 2.5f,
                                pathEffect = PathEffect.dashPathEffect(floatArrayOf(14f, 8f), 0f)
                            )
                        }

                        if (dailySeries.isEmpty()) return@Canvas

                        val stepX = if (dailySeries.size > 1) usableW / (dailySeries.size - 1) else 0f
                        val moodPts = mutableListOf<Offset>()
                        val energyPts = mutableListOf<Offset>()
                        val xs = mutableListOf<Float>()

                        dailySeries.forEachIndexed { idx, pt ->
                            val x = if (dailySeries.size == 1) w / 2f else padH + idx * stepX
                            xs.add(x)
                            moodPts.add(Offset(x, yForScore(pt.avgMood)))
                            energyPts.add(Offset(x, yForScore(pt.avgEnergy)))
                        }
                        xCoordinates.value = xs

                        // Vertical Crosshair Guide on Selected Day
                        val safeIdx = selectedIndex.coerceIn(0, dailySeries.lastIndex)
                        val activeX = xs[safeIdx]
                        drawLine(
                            color = moodColor.copy(alpha = 0.45f),
                            start = Offset(activeX, 0f),
                            end = Offset(activeX, h),
                            strokeWidth = 2.5f,
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f), 0f)
                        )

                        // Helper to draw smooth cubic Bézier area + stroke
                        fun drawSmoothSeries(points: List<Offset>, color: Color, fillAlpha: Float, strokeW: Float) {
                            if (points.size > 1) {
                                val linePath = Path().apply {
                                    moveTo(points[0].x, points[0].y)
                                    for (i in 1 until points.size) {
                                        val p0 = points[i - 1]
                                        val p1 = points[i]
                                        val cx = (p0.x + p1.x) / 2f
                                        cubicTo(cx, p0.y, cx, p1.y, p1.x, p1.y)
                                    }
                                }
                                val fillPath = Path().apply {
                                    addPath(linePath)
                                    lineTo(points.last().x, h)
                                    lineTo(points.first().x, h)
                                    close()
                                }
                                drawPath(
                                    path = fillPath,
                                    brush = Brush.verticalGradient(
                                        colors = listOf(color.copy(alpha = fillAlpha), color.copy(alpha = 0.01f)),
                                        startY = 0f,
                                        endY = h
                                    )
                                )
                                drawPath(
                                    path = linePath,
                                    color = color,
                                    style = Stroke(width = strokeW, cap = StrokeCap.Round)
                                )
                            }
                            points.forEachIndexed { idx, pt ->
                                val isActive = idx == safeIdx
                                drawCircle(
                                    color = if (isActive) color else color.copy(alpha = 0.28f),
                                    radius = if (isActive) 13f else 7.5f,
                                    center = pt
                                )
                                drawCircle(
                                    color = if (isActive) surfaceColor else color,
                                    radius = if (isActive) 6.5f else 4.5f,
                                    center = pt
                                )
                            }
                        }

                        if (seriesMode == ChartSeriesMode.BOTH || seriesMode == ChartSeriesMode.ENERGY) {
                            drawSmoothSeries(
                                points = energyPts,
                                color = energyColor,
                                fillAlpha = if (seriesMode == ChartSeriesMode.ENERGY) 0.28f else 0.14f,
                                strokeW = 4.5f
                            )
                        }
                        if (seriesMode == ChartSeriesMode.BOTH || seriesMode == ChartSeriesMode.MOOD) {
                            drawSmoothSeries(
                                points = moodPts,
                                color = moodColor,
                                fillAlpha = 0.30f,
                                strokeW = 6f
                            )
                        }
                    }
                }
            }

            // X-Axis Date Labels + Legend
            if (dailySeries.isNotEmpty()) {
                val xLabels = when {
                    dailySeries.size <= 4 -> dailySeries.map { it.shortDateLabel }
                    else -> listOf(
                        dailySeries.first().shortDateLabel,
                        dailySeries[dailySeries.size / 2].shortDateLabel,
                        dailySeries.last().shortDateLabel
                    )
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 28.dp, end = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    xLabels.forEach { lbl ->
                        Text(
                            text = lbl,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            // Bottom Legend Strip
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                LegendDotItem("Mood Score", moodColor)
                LegendDotItem("Energy Level", energyColor)
                LegendDotItem("Avg (${String.format(Locale.US, "%.1f", avgMoodScore)})", avgLineColor)
            }
        }
    }
}

@Composable
private fun TooltipMetricPill(
    label: String,
    value: String,
    dotColor: Color
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surface
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(dotColor)
            )
            Text(
                text = "$label $value",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

@Composable
private fun LegendDotItem(label: String, color: Color) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(color)
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/**
 * Interactive Sentiment Distribution Donut Chart + Breakdown List.
 */
@Composable
fun SentimentDistributionDonutCard(
    slices: List<MoodDistributionSlice>,
    totalRecords: Int,
    modifier: Modifier = Modifier
) {
    var highlightedLabel by remember(slices) { mutableStateOf(slices.firstOrNull()?.label) }
    val activeSlice = slices.firstOrNull { it.label == highlightedLabel } ?: slices.firstOrNull()
    val chartPalette = listOf(
        MaterialTheme.colorScheme.primary,
        MaterialTheme.colorScheme.secondary,
        MaterialTheme.colorScheme.tertiary,
        MaterialTheme.colorScheme.primary.copy(alpha = 0.65f),
        MaterialTheme.colorScheme.error,
        MaterialTheme.colorScheme.outline
    )

    Card(
        modifier = modifier
            .fillMaxWidth()
            .testTag("sentiment_distribution_card"),
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Column {
                Text(
                    text = "Sentiment Distribution",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "Tap any mood category to inspect its share across your timeline",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                // Donut Canvas with Center KPI
                Box(
                    modifier = Modifier.size(136.dp),
                    contentAlignment = Alignment.Center
                ) {
                    val trackColor = MaterialTheme.colorScheme.surfaceVariant
                    Canvas(modifier = Modifier.size(136.dp)) {
                        val strokeWidth = 22.dp.toPx()
                        val inset = strokeWidth / 2f
                        val arcSize = Size(size.width - strokeWidth, size.height - strokeWidth)
                        val topLeft = Offset(inset, inset)

                        if (slices.isEmpty()) {
                            drawArc(
                                color = trackColor,
                                startAngle = 0f,
                                sweepAngle = 360f,
                                useCenter = false,
                                topLeft = topLeft,
                                size = arcSize,
                                style = Stroke(width = strokeWidth)
                            )
                            return@Canvas
                        }

                        var startAngle = -90f
                        slices.forEachIndexed { idx, slice ->
                            val sweep = (slice.sharePercent / 100f) * 360f
                            val isSelected = slice.label == activeSlice?.label
                            val sliceColor = chartPalette[idx % chartPalette.size]
                            drawArc(
                                color = if (isSelected) sliceColor else sliceColor.copy(alpha = 0.6f),
                                startAngle = startAngle,
                                sweepAngle = (sweep - 2.5f).coerceAtLeast(2f),
                                useCenter = false,
                                topLeft = topLeft,
                                size = arcSize,
                                style = Stroke(
                                    width = if (isSelected) strokeWidth + 4.dp.toPx() else strokeWidth,
                                    cap = StrokeCap.Butt
                                )
                            )
                            startAngle += sweep
                        }
                    }

                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = if (activeSlice != null) "${activeSlice.sharePercent.roundToInt()}%" else "0%",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = activeSlice?.label ?: "$totalRecords logs",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                // Tappable Legend Breakdown Rows
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    slices.take(5).forEachIndexed { idx, slice ->
                        val color = chartPalette[idx % chartPalette.size]
                        val isSelected = slice.label == activeSlice?.label
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = if (isSelected) MaterialTheme.colorScheme.surfaceContainerHigh else Color.Transparent,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { highlightedLabel = slice.label }
                                .testTag("distribution_slice_${slice.label.lowercase()}")
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(10.dp)
                                                .clip(CircleShape)
                                                .background(color)
                                        )
                                        Text(
                                            text = slice.label,
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                                        )
                                    }
                                    Text(
                                        text = "${slice.count} (${slice.sharePercent.roundToInt()}%)",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                LinearProgressIndicator(
                                    progress = { (slice.sharePercent / 100f).coerceIn(0f, 1f) },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(5.dp)
                                        .clip(RoundedCornerShape(3.dp)),
                                    color = color,
                                    trackColor = MaterialTheme.colorScheme.surfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Day-of-Week Emotional Rhythm Grouped Bar Chart (Mon..Sun).
 */
@Composable
fun WeeklyRhythmBarChartCard(
    weekdayBars: List<WeekdayRhythmBar>,
    modifier: Modifier = Modifier
) {
    val peakColor = MaterialTheme.colorScheme.primary
    val regularMoodColor = MaterialTheme.colorScheme.secondary
    val energyBarColor = MaterialTheme.colorScheme.tertiary.copy(alpha = 0.72f)
    val emptyBarColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
    val gridColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)

    Card(
        modifier = modifier
            .fillMaxWidth()
            .testTag("weekly_rhythm_bar_chart_card"),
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
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Weekly Emotional Rhythm",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Average mood & energy cadence across days of the week",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                val peakDay = weekdayBars.firstOrNull { it.isPeakDay }
                if (peakDay != null) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.primaryContainer
                    ) {
                        Text(
                            text = "Peak: ${peakDay.shortLabel}",
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                }
            }

            // Grouped Bar Canvas
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(148.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerLow)
                    .padding(horizontal = 10.dp, vertical = 12.dp)
            ) {
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(124.dp)
                ) {
                    val w = size.width
                    val h = size.height
                    val dash = PathEffect.dashPathEffect(floatArrayOf(6f, 6f), 0f)
                    listOf(0.25f, 0.5f, 0.75f).forEach { r ->
                        val y = h * (1f - r)
                        drawLine(
                            color = gridColor,
                            start = Offset(0f, y),
                            end = Offset(w, y),
                            strokeWidth = 1.5f,
                            pathEffect = dash
                        )
                    }

                    if (weekdayBars.isEmpty()) return@Canvas
                    val slotW = w / weekdayBars.size
                    val barW = (slotW * 0.28f).coerceAtMost(22f)
                    val gap = 5f

                    weekdayBars.forEachIndexed { idx, bar ->
                        val centerX = slotW * idx + slotW / 2f
                        val moodRatio = if (bar.count > 0) (bar.avgMood / 5f).coerceIn(0.12f, 1f) else 0.08f
                        val energyRatio = if (bar.count > 0) (bar.avgEnergy / 5f).coerceIn(0.12f, 1f) else 0.08f

                        val moodH = h * moodRatio
                        val energyH = h * energyRatio

                        // Mood Bar (Left)
                        drawRoundRect(
                            color = when {
                                bar.count == 0 -> emptyBarColor
                                bar.isPeakDay -> peakColor
                                else -> regularMoodColor
                            },
                            topLeft = Offset(centerX - barW - gap / 2f, h - moodH),
                            size = Size(barW, moodH),
                            cornerRadius = CornerRadius(8f, 8f)
                        )

                        // Energy Bar (Right)
                        drawRoundRect(
                            color = if (bar.count == 0) emptyBarColor else energyBarColor,
                            topLeft = Offset(centerX + gap / 2f, h - energyH),
                            size = Size(barW, energyH),
                            cornerRadius = CornerRadius(8f, 8f)
                        )
                    }
                }
            }

            // Day labels row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                weekdayBars.forEach { bar ->
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(
                            text = bar.shortLabel,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = if (bar.isPeakDay) FontWeight.Bold else FontWeight.Medium,
                            color = if (bar.isPeakDay) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (bar.count > 0) {
                            Text(
                                text = String.format(Locale.US, "%.1f", bar.avgMood),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f)
                            )
                        }
                    }
                }
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                LegendDotItem("Peak Day Mood", peakColor)
                LegendDotItem("Weekday Mood", regularMoodColor)
                LegendDotItem("Energy", energyBarColor)
            }
        }
    }
}

/**
 * Sleek compact preview card displayed on the Home Dashboard to surface emotional growth at a glance
 * and navigate straight into the full Sentiment & Emotional Growth Dashboard.
 */
@Composable
fun DashboardSentimentMiniCard(
    summary: SentimentDashboardSummary,
    onOpenSentimentDashboard: () -> Unit,
    modifier: Modifier = Modifier
) {
    val sparkColor = MaterialTheme.colorScheme.primary
    val animatedAvg by animateFloatAsState(
        targetValue = summary.avgMoodScore,
        animationSpec = spring(),
        label = "avgMoodSpark"
    )

    Card(
        modifier = modifier
            .fillMaxWidth()
            .clickable { onOpenSentimentDashboard() }
            .testTag("dashboard_sentiment_preview_card"),
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.35f)),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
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
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ShowChart,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Column {
                        Text(
                            text = "Emotional Growth Dashboard",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = if (summary.totalRecords > 0) {
                                "${summary.totalRecords} logs • ${summary.growthTrendLabel}"
                            } else {
                                "Track mood trends, stability & weekly rhythms"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Icon(
                    imageVector = Icons.Default.ChevronRight,
                    contentDescription = "Open Sentiment Dashboard",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (summary.totalRecords > 0) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.primaryContainer
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                        ) {
                            Text(
                                text = String.format(Locale.US, "%.1f / 5", animatedAvg),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                            Text(
                                text = summary.dominantMoodLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f)
                            )
                        }
                    }

                    // Mini Trajectory Sparkline
                    Canvas(
                        modifier = Modifier
                            .weight(1f)
                            .height(44.dp)
                    ) {
                        val pts = summary.dailySeries.takeLast(10)
                        if (pts.size < 2) {
                            val y = size.height * 0.5f
                            drawLine(
                                color = sparkColor.copy(alpha = 0.5f),
                                start = Offset(0f, y),
                                end = Offset(size.width, y),
                                strokeWidth = 4f
                            )
                            return@Canvas
                        }
                        val stepX = size.width / (pts.size - 1)
                        val offsets = pts.mapIndexed { idx, p ->
                            val norm = ((p.avgMood - 1f) / 4f).coerceIn(0f, 1f)
                            val y = size.height - 6f - norm * (size.height - 12f)
                            Offset(idx * stepX, y)
                        }
                        val path = Path().apply {
                            moveTo(offsets[0].x, offsets[0].y)
                            for (i in 1 until offsets.size) {
                                val p0 = offsets[i - 1]
                                val p1 = offsets[i]
                                val cx = (p0.x + p1.x) / 2f
                                cubicTo(cx, p0.y, cx, p1.y, p1.x, p1.y)
                            }
                        }
                        drawPath(
                            path = path,
                            color = sparkColor,
                            style = Stroke(width = 5f, cap = StrokeCap.Round)
                        )
                        drawCircle(
                            color = sparkColor,
                            radius = 6f,
                            center = offsets.last()
                        )
                    }

                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.TrendingUp,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = String.format(Locale.US, "%+.1f", summary.growthDelta),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                        }
                    }
                }
            }
        }
    }
}
