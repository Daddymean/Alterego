package com.example.ui.components

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.overlay.CheckInScheduler
import com.example.overlay.OverlayPreferences
import com.example.overlay.PersonaOverlayService
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Dedicated Material 3 control card inside Settings & Vault for all onscreen persona
 * overlay capabilities — keeping the floating overlay itself 100% pure with zero chrome.
 */
@Composable
fun OverlayCompanionSettingsCard(
    personaName: String,
    isOverlayRunning: Boolean,
    onToggleOverlay: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    LaunchedEffect(context) {
        OverlayPreferences.ensureLoaded(context)
    }

    val settings by OverlayPreferences.settings.collectAsStateWithLifecycle()
    var isTestingCheckIn by remember { mutableStateOf(false) }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ ->
        CheckInScheduler.syncSchedules(context)
    }

    fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    Card(
        modifier = modifier
            .fillMaxWidth()
            .testTag("overlay_companion_settings_card"),
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.28f)),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Layers,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(24.dp)
                    )
                    Spacer(Modifier.width(10.dp))
                    Column {
                        Text(
                            text = stringResource(R.string.overlay_settings_title),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = stringResource(R.string.overlay_settings_subtitle),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            // Quick launch / hide button right from settings
            Button(
                onClick = onToggleOverlay,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("settings_toggle_overlay_button")
            ) {
                Icon(Icons.Filled.Layers, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    text = if (isOverlayRunning) {
                        stringResource(R.string.overlay_active_label, personaName)
                    } else {
                        stringResource(R.string.overlay_launch_label, personaName)
                    },
                    fontWeight = FontWeight.SemiBold
                )
            }

            HorizontalDivider()

            // 1. Hands-Free Continuous Conversation Mode
            OverlaySwitchRow(
                title = stringResource(R.string.overlay_continuous_title),
                description = stringResource(R.string.overlay_continuous_desc),
                checked = settings.continuousConversationEnabled,
                testTag = "switch_overlay_continuous_voice",
                onCheckedChange = { enabled ->
                    OverlayPreferences.update(context) { it.copy(continuousConversationEnabled = enabled) }
                }
            )

            HorizontalDivider()

            // 2. Expressive Mood & Emotional Tone Reactions
            OverlaySwitchRow(
                title = stringResource(R.string.overlay_mood_reactions_title),
                description = stringResource(R.string.overlay_mood_reactions_desc),
                checked = settings.moodReactionsEnabled,
                testTag = "switch_overlay_mood_reactions",
                onCheckedChange = { enabled ->
                    OverlayPreferences.update(context) { it.copy(moodReactionsEnabled = enabled) }
                }
            )

            HorizontalDivider()

            // 3. Magnetic Edge Dock & Half-Tuck + Pinch Scale Slider
            OverlaySwitchRow(
                title = stringResource(R.string.overlay_edge_dock_title),
                description = stringResource(R.string.overlay_edge_dock_desc),
                checked = settings.edgeSnapEnabled,
                testTag = "switch_overlay_edge_snap",
                onCheckedChange = { enabled ->
                    OverlayPreferences.update(context) { it.copy(edgeSnapEnabled = enabled) }
                }
            )

            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(R.string.overlay_size_label),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = "${(settings.overlayScale * 100f).roundToInt()}%",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                Slider(
                    value = settings.overlayScale,
                    onValueChange = { nextScale ->
                        OverlayPreferences.update(context) { it.copy(overlayScale = nextScale) }
                    },
                    valueRange = OverlayPreferences.MIN_SCALE..OverlayPreferences.MAX_SCALE,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("slider_overlay_scale")
                )
            }

            HorizontalDivider()

            // 5. Voice-to-Journal Capture from Anywhere
            OverlaySwitchRow(
                title = stringResource(R.string.overlay_voice_journal_title),
                description = stringResource(R.string.overlay_voice_journal_desc),
                checked = settings.voiceJournalCaptureEnabled,
                testTag = "switch_overlay_voice_journal",
                onCheckedChange = { enabled ->
                    OverlayPreferences.update(context) { it.copy(voiceJournalCaptureEnabled = enabled) }
                }
            )

            if (settings.voiceJournalCaptureEnabled) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Mic,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "Try saying: \"Save this to my journal: I finally chose clarity over busywork today\" or \"Journal what I just said.\"",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                    }
                }
            }

            HorizontalDivider()

            // 4. Proactive Voice Check-Ins & Smart Reminders
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Filled.NotificationsActive,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = stringResource(R.string.overlay_checkins_header),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
            }

            // Morning Intention schedule + quick time chips
            OverlaySwitchRow(
                title = stringResource(R.string.overlay_morning_checkin_title),
                description = "Scheduled around ${formatClockTime(settings.morningHour, settings.morningMinute)}",
                checked = settings.morningCheckInEnabled,
                testTag = "switch_morning_checkin",
                onCheckedChange = { enabled ->
                    if (enabled) requestNotificationPermissionIfNeeded()
                    val next = OverlayPreferences.update(context) { it.copy(morningCheckInEnabled = enabled) }
                    CheckInScheduler.syncSchedules(context, next)
                }
            )

            if (settings.morningCheckInEnabled) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val morningOptions = listOf(7 to 30, 8 to 30, 9 to 30)
                    morningOptions.forEach { (h, m) ->
                        FilterChip(
                            selected = settings.morningHour == h && settings.morningMinute == m,
                            onClick = {
                                val next = OverlayPreferences.update(context) {
                                    it.copy(morningHour = h, morningMinute = m)
                                }
                                CheckInScheduler.syncSchedules(context, next)
                            },
                            label = { Text(formatClockTime(h, m)) },
                            modifier = Modifier.testTag("chip_morning_${h}_${m}")
                        )
                    }
                }
            }

            // Evening Wind-Down schedule + quick time chips
            OverlaySwitchRow(
                title = stringResource(R.string.overlay_evening_checkin_title),
                description = "Scheduled around ${formatClockTime(settings.eveningHour, settings.eveningMinute)}",
                checked = settings.eveningCheckInEnabled,
                testTag = "switch_evening_checkin",
                onCheckedChange = { enabled ->
                    if (enabled) requestNotificationPermissionIfNeeded()
                    val next = OverlayPreferences.update(context) { it.copy(eveningCheckInEnabled = enabled) }
                    CheckInScheduler.syncSchedules(context, next)
                }
            )

            if (settings.eveningCheckInEnabled) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val eveningOptions = listOf(20 to 0, 21 to 0, 22 to 0)
                    eveningOptions.forEach { (h, m) ->
                        FilterChip(
                            selected = settings.eveningHour == h && settings.eveningMinute == m,
                            onClick = {
                                val next = OverlayPreferences.update(context) {
                                    it.copy(eveningHour = h, eveningMinute = m)
                                }
                                CheckInScheduler.syncSchedules(context, next)
                            },
                            label = { Text(formatClockTime(h, m)) },
                            modifier = Modifier.testTag("chip_evening_${h}_${m}")
                        )
                    }
                }
            }

            OverlaySwitchRow(
                title = stringResource(R.string.overlay_autopop_title),
                description = stringResource(R.string.overlay_autopop_desc),
                checked = settings.autoPopOverlayOnCheckIn,
                testTag = "switch_checkin_autopop",
                onCheckedChange = { enabled ->
                    OverlayPreferences.update(context) { it.copy(autoPopOverlayOnCheckIn = enabled) }
                }
            )

            OutlinedButton(
                onClick = {
                    if (isTestingCheckIn) return@OutlinedButton
                    requestNotificationPermissionIfNeeded()
                    isTestingCheckIn = true
                    scope.launch {
                        try {
                            val currentHour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
                            val slot = if (currentHour < 15) CheckInScheduler.SLOT_MORNING else CheckInScheduler.SLOT_EVENING
                            CheckInScheduler.triggerCheckInNow(
                                context = context,
                                slot = slot,
                                allowAutoPopOverlay = settings.autoPopOverlayOnCheckIn
                            )
                            val msg = if (PersonaOverlayService.canDrawOverlays(context) && settings.autoPopOverlayOnCheckIn) {
                                "$personaName is checking in onscreen!"
                            } else {
                                "Personalized check-in notification sent!"
                            }
                            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                        } finally {
                            isTestingCheckIn = false
                        }
                    }
                },
                enabled = !isTestingCheckIn,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("btn_test_proactive_checkin")
            ) {
                Icon(
                    imageVector = Icons.Filled.RecordVoiceOver,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = if (isTestingCheckIn) "Preparing Check-In..." else stringResource(R.string.overlay_try_checkin_now),
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

@Composable
private fun OverlaySwitchRow(
    title: String,
    description: String,
    checked: Boolean,
    testTag: String,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 10.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(testTag)
        )
    }
}

private fun formatClockTime(hour24: Int, minute: Int): String {
    val isPm = hour24 >= 12
    val hour12 = when {
        hour24 == 0 -> 12
        hour24 > 12 -> hour24 - 12
        else -> hour24
    }
    val suffix = if (isPm) "PM" else "AM"
    return String.format(java.util.Locale.US, "%d:%02d %s", hour12, minute, suffix)
}
