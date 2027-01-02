package com.example.ui.screens

import android.Manifest
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.database.LearnedDataSignalEntity
import com.example.data.database.PersonaState
import com.example.data.model.PersonaTraitKeys
import com.example.data.phone.PendingPhoneScan
import com.example.ui.CloudSyncViewModel
import com.example.ui.PersonaViewModel
import com.example.ui.components.FirebaseCloudAccountCard
import com.example.ui.components.OverlayCompanionSettingsCard
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun SettingsVaultScreen(
    viewModel: PersonaViewModel,
    onNavigateToGenesis: () -> Unit = {},
    onNavigateToWizard: () -> Unit = {},
    cloudSyncViewModel: CloudSyncViewModel? = null,
    userDisplayName: String? = null,
    userEmail: String? = null,
    onSignOut: (() -> Unit)? = null,
    isOverlayRunning: Boolean = false,
    onToggleOverlay: () -> Unit = {},
    localVaultProfile: Boolean = false,
    firebaseConfigured: Boolean = true,
    onUseLocalProfile: (() -> Unit)? = null,
    onLeaveLocalProfile: (() -> Unit)? = null,
    onOpenOfflineJournal: (() -> Unit)? = null,
    onOpenOfflineGrim: (() -> Unit)? = null,
    onSignOutAndClearCloudCache: (() -> Unit)? = null,
    retainedCloudAccount: String? = null
) {
    val context = LocalContext.current
    val persona by viewModel.personaState.collectAsState()
    val currentPersona = persona ?: PersonaState()

    val learnedSignals by viewModel.learnedDataSignals.collectAsState()
    val pendingScan by viewModel.pendingPhoneScan.collectAsState()
    val isScanningPhone by viewModel.isScanningPhoneData.collectAsState()
    val isLearningPhone by viewModel.isLearningFromPhoneData.collectAsState()
    val strictPiiRedaction by viewModel.strictPiiRedaction.collectAsState()
    val requireReviewBeforeLearning by viewModel.requireReviewBeforeLearning.collectAsState()
    val phoneLearningFeedback by viewModel.phoneLearningFeedback.collectAsState()

    var calendarDeniedNote by remember { mutableStateOf(false) }

    LaunchedEffect(phoneLearningFeedback) {
        phoneLearningFeedback?.let { msg ->
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
        }
    }

    // 1. Runtime READ_CALENDAR Permission Launcher
    val calendarPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            calendarDeniedNote = false
            viewModel.scanCalendarRhythm()
        } else {
            calendarDeniedNote = true
        }
    }

    // 2. Zero-permission SAF Document Picker Launcher
    val documentPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            viewModel.scanSelectedDocuments(uris)
        }
    }

    // 3. Zero-permission Android Photo Picker Launcher (strips EXIF/GPS in memory)
    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        uri?.let { viewModel.scanSelectedVisualNote(it) }
    }

    var formalityVal by remember(currentPersona) { mutableFloatStateOf(currentPersona.formalityScore.toFloat()) }
    var expressivenessVal by remember(currentPersona) { mutableFloatStateOf(currentPersona.expressivenessScore.toFloat()) }
    var directnessVal by remember(currentPersona) { mutableFloatStateOf(currentPersona.directnessScore.toFloat()) }
    var analyticalVal by remember(currentPersona) { mutableFloatStateOf(currentPersona.analyticalDepthScore.toFloat()) }
    var riskVal by remember(currentPersona) { mutableFloatStateOf(currentPersona.riskToleranceScore.toFloat()) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("settings_vault_list")
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            LocalVaultProfileCard(
                localVaultProfile = localVaultProfile,
                firebaseConfigured = firebaseConfigured,
                onUseLocalProfile = onUseLocalProfile,
                onLeaveLocalProfile = onLeaveLocalProfile,
                onOpenOfflineJournal = onOpenOfflineJournal,
                onOpenOfflineGrim = onOpenOfflineGrim,
                onSignOutAndClearCloudCache = onSignOutAndClearCloudCache,
                retainedCloudAccount = retainedCloudAccount
            )
        }

        if (cloudSyncViewModel != null) {
            item {
                FirebaseCloudAccountCard(
                    cloudSyncViewModel = cloudSyncViewModel,
                    userDisplayName = userDisplayName ?: "Google Account",
                    userEmail = userEmail,
                    onSignOut = onSignOut
                )
            }
        }

        // Onscreen Persona Overlay, Hands-Free Voice, Mood Reactions, Edge Dock & Proactive Check-Ins
        item {
            OverlayCompanionSettingsCard(
                personaName = currentPersona.name,
                isOverlayRunning = isOverlayRunning,
                onToggleOverlay = onToggleOverlay
            )
        }

        // Privacy Guarantee Banner
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                shape = RoundedCornerShape(16.dp)
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        Icons.Default.Lock,
                        contentDescription = null,
                        modifier = Modifier.size(32.dp),
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text(
                            text = "Privacy & Local Vault Security",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "Your journal reflections, decision history, and persona profiles are stored in the app-private Room database. Database-level encryption is not currently enabled.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.9f)
                        )
                    }
                }
            }
        }

        // Permissioned Phone Data Learning & PII Safeguards
        item {
            PermissionedPhoneLearningCard(
                strictPiiRedaction = strictPiiRedaction,
                requireReviewBeforeLearning = requireReviewBeforeLearning,
                isScanning = isScanningPhone,
                isLearning = isLearningPhone,
                calendarDeniedNote = calendarDeniedNote,
                feedbackMessage = phoneLearningFeedback,
                onDismissFeedback = { viewModel.dismissPhoneLearningFeedback() },
                onToggleStrictPii = { viewModel.setStrictPiiRedaction(it) },
                onToggleRequireReview = { viewModel.setRequireReviewBeforeLearning(it) },
                onScanCalendarClick = {
                    if (viewModel.hasCalendarPermission()) {
                        calendarDeniedNote = false
                        viewModel.scanCalendarRhythm()
                    } else {
                        calendarPermissionLauncher.launch(Manifest.permission.READ_CALENDAR)
                    }
                },
                onPickDocumentsClick = {
                    documentPickerLauncher.launch(arrayOf("text/*", "application/json"))
                },
                onPickVisualNoteClick = {
                    photoPickerLauncher.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                    )
                }
            )
        }

        // Pending Sanitized Phone Scan Preview (Safeguard Review Gate)
        pendingScan?.let { scan ->
            item {
                PendingPhoneScanReviewCard(
                    scan = scan,
                    isLearning = isLearningPhone,
                    onApprove = { viewModel.approvePendingPhoneScan() },
                    onDiscard = { viewModel.discardPendingPhoneScan() }
                )
            }
        }

        // Learned Phone Signals Audit Log
        item {
            LearnedPhoneSignalsAuditCard(
                signals = learnedSignals,
                onDeleteSignal = { viewModel.deleteLearnedSignal(it) },
                onWipeAll = { viewModel.wipeAllLearnedPhoneData() }
            )
        }

        // Foundational Module: Persona Genesis & Calibration Hub
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Psychology, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            "Foundational Cognitive Blueprint",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = if (currentPersona.isCalibrated) {
                            "Your persona is calibrated as '${currentPersona.archetypeName}'. You can recalibrate your communication DNA, values hierarchy, or 'day-in-the-life' rhythm anytime."
                        } else {
                            "Your Second Persona is currently at default baseline. Complete the guided 5-step Persona Genesis questionnaire to establish your cognitive double."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(14.dp))
                    Button(
                        onClick = onNavigateToWizard,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("vault_launch_wizard_button"),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
                    ) {
                        Icon(Icons.Default.AutoAwesome, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            "AI Persona Setup Wizard",
                            fontWeight = FontWeight.Bold
                        )
                    }

                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = onNavigateToGenesis,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("vault_recalibrate_button"),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Icon(Icons.Default.Tune, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            "Advanced Genesis Lab (Stress Tests)",
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }

        // Manual Persona Trait Fine-Tuning Sliders
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Tune, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            "Fine-Tune Persona Parameters",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    Spacer(Modifier.height(12.dp))

                    SliderWithLabel(
                        label = "Formality (Casual vs Structured)",
                        value = formalityVal,
                        isLocked = currentPersona.isTraitLocked(PersonaTraitKeys.FORMALITY)
                    ) { formalityVal = it }
                    SliderWithLabel(
                        label = "Expressiveness (Stoic vs Passionate)",
                        value = expressivenessVal,
                        isLocked = currentPersona.isTraitLocked(PersonaTraitKeys.EXPRESSIVENESS)
                    ) { expressivenessVal = it }
                    SliderWithLabel(
                        label = "Directness (Diplomatic vs Blunt)",
                        value = directnessVal,
                        isLocked = currentPersona.isTraitLocked(PersonaTraitKeys.DIRECTNESS)
                    ) { directnessVal = it }
                    SliderWithLabel(
                        label = "Analytical Depth (Intuitive vs Analytical)",
                        value = analyticalVal,
                        isLocked = currentPersona.isTraitLocked(PersonaTraitKeys.ANALYTICAL)
                    ) { analyticalVal = it }
                    SliderWithLabel(
                        label = "Risk Tolerance (Cautious vs Bold)",
                        value = riskVal,
                        isLocked = currentPersona.isTraitLocked(PersonaTraitKeys.RISK)
                    ) { riskVal = it }

                    Spacer(Modifier.height(16.dp))

                    Button(
                        onClick = {
                            viewModel.updatePersonaManual(
                                formalityVal.toInt(),
                                expressivenessVal.toInt(),
                                directnessVal.toInt(),
                                analyticalVal.toInt(),
                                riskVal.toInt()
                            )
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("save_traits_button")
                    ) {
                        Text("Save Trait Adjustments")
                    }
                }
            }
        }

        // Vault Management Actions
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text("Vault Actions", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(12.dp))

                    OutlinedButton(
                        onClick = { viewModel.clearChatHistory() },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Clear Persona Chat History")
                    }
                }
            }
        }
    }
}

@Composable
private fun PermissionedPhoneLearningCard(
    strictPiiRedaction: Boolean,
    requireReviewBeforeLearning: Boolean,
    isScanning: Boolean,
    isLearning: Boolean,
    calendarDeniedNote: Boolean,
    feedbackMessage: String?,
    onDismissFeedback: () -> Unit,
    onToggleStrictPii: (Boolean) -> Unit,
    onToggleRequireReview: (Boolean) -> Unit,
    onScanCalendarClick: () -> Unit,
    onPickDocumentsClick: () -> Unit,
    onPickVisualNoteClick: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("phone_learning_card"),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Default.VerifiedUser,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(26.dp)
                )
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Permissioned Phone Data Learning",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Opt-in personal context with on-device PII scrubbing",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.5f)
            ) {
                Text(
                    text = "Safeguard Guarantee: Emails, phone numbers, URLs, SSNs, card numbers, street addresses, @handles, and photo EXIF/GPS headers are scrubbed locally on-device before any theme synthesis. SMS, call logs, and notifications are never accessed.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.padding(12.dp)
                )
            }

            // Safeguard Switches
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                    Text("Strict PII Redaction", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                    Text(
                        text = "Scrub street addresses, @handles, and long IDs in addition to emails/phones/cards",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = strictPiiRedaction,
                    onCheckedChange = onToggleStrictPii,
                    modifier = Modifier.testTag("switch_strict_pii")
                )
            }

            HorizontalDivider()

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                    Text("Review Sanitized Preview First", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                    Text(
                        text = "Inspect redacted content before sending to your companion for learning",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = requireReviewBeforeLearning,
                    onCheckedChange = onToggleRequireReview,
                    modifier = Modifier.testTag("switch_require_review")
                )
            }

            if (calendarDeniedNote) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.errorContainer
                ) {
                    Text(
                        text = "Calendar permission was denied. Your calendar will not be read. You can still share single notes or images via the zero-permission pickers below.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.padding(10.dp)
                    )
                }
            }

            feedbackMessage?.let { msg ->
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.tertiaryContainer
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = msg,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onTertiaryContainer,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(
                            onClick = onDismissFeedback,
                            modifier = Modifier.size(36.dp)
                        ) {
                            Icon(Icons.Default.Close, contentDescription = "Dismiss message", modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }

            // Source Action Buttons
            if (isScanning || isLearning) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.5.dp)
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = if (isScanning) "Reading & scrubbing PII on-device..." else "Synthesizing sanitized traits...",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium
                    )
                }
            }

            Button(
                onClick = onScanCalendarClick,
                enabled = !isScanning && !isLearning,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("btn_scan_calendar")
            ) {
                Icon(Icons.Default.CalendarMonth, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Scan Calendar Rhythm (30 Days)", maxLines = 1, overflow = TextOverflow.Ellipsis)
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = onPickDocumentsClick,
                    enabled = !isScanning && !isLearning,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("btn_pick_documents")
                ) {
                    Icon(Icons.Default.Description, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Notes / Docs", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }

                OutlinedButton(
                    onClick = onPickVisualNoteClick,
                    enabled = !isScanning && !isLearning,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("btn_pick_visual_note")
                ) {
                    Icon(Icons.Default.AddPhotoAlternate, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Visual Note", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
private fun PendingPhoneScanReviewCard(
    scan: PendingPhoneScan,
    isLearning: Boolean,
    onApprove: () -> Unit,
    onDiscard: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("pending_phone_scan_card"),
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.28f))
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Default.Shield, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(8.dp))
                    Column {
                        Text(
                            text = "Sanitized Preview Ready",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = scan.sourceLabel,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.tertiaryContainer
                ) {
                    Text(
                        text = "${scan.sanitizationResult.totalRedactions} scrubbed",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onTertiaryContainer,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }

            Text(
                text = "Redaction Summary: ${scan.sanitizationResult.breakdownSummary()}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary
            )

            scan.strippedBitmap?.let { bmp ->
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = "Metadata-stripped visual note preview",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(140.dp)
                        .clip(RoundedCornerShape(12.dp))
                )
            }

            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 64.dp, max = 180.dp)
            ) {
                Text(
                    text = scan.sanitizationResult.sanitizedText,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .verticalScroll(rememberScrollState())
                        .padding(12.dp)
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = onDiscard,
                    enabled = !isLearning,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("btn_discard_phone_scan")
                ) {
                    Icon(Icons.Default.Close, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Discard")
                }

                Button(
                    onClick = onApprove,
                    enabled = !isLearning,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1.3f)
                        .height(48.dp)
                        .testTag("btn_approve_phone_scan")
                ) {
                    Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Approve & Learn", fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun LearnedPhoneSignalsAuditCard(
    signals: List<LearnedDataSignalEntity>,
    onDeleteSignal: (Int) -> Unit,
    onWipeAll: () -> Unit
) {
    val dateFormat = remember { SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()) }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("learned_signals_audit_card"),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Learned Phone Signals Audit (${signals.size})",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Sanitized context signals integrated into your persona",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                if (signals.isNotEmpty()) {
                    TextButton(
                        onClick = onWipeAll,
                        modifier = Modifier.testTag("btn_wipe_all_phone_signals")
                    ) {
                        Icon(
                            Icons.Default.DeleteSweep,
                            contentDescription = "Wipe all learned phone signals",
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text("Wipe All", color = MaterialTheme.colorScheme.error)
                    }
                }
            }

            if (signals.isEmpty()) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "No phone data signals learned yet. Use any opt-in source above to let your companion learn safely.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            } else {
                signals.forEach { signal ->
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Surface(
                                        shape = RoundedCornerShape(6.dp),
                                        color = MaterialTheme.colorScheme.primaryContainer
                                    ) {
                                        Text(
                                            text = signal.sourceType,
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                        )
                                    }
                                    Text(
                                        text = "${signal.redactionCount} PII scrubbed • ${dateFormat.format(Date(signal.timestamp))}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }

                                IconButton(
                                    onClick = { onDeleteSignal(signal.id) },
                                    modifier = Modifier
                                        .size(48.dp)
                                        .testTag("btn_delete_signal_${signal.id}")
                                ) {
                                    Icon(
                                        Icons.Default.Delete,
                                        contentDescription = "Delete learned signal",
                                        tint = MaterialTheme.colorScheme.error,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }

                            Text(
                                text = signal.sourceLabel,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold
                            )

                            Text(
                                text = signal.learnedTraitTakeaway,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )

                            if (signal.extractedValues.isNotBlank()) {
                                Text(
                                    text = "Values: ${signal.extractedValues}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary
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
fun SliderWithLabel(
    label: String,
    value: Float,
    isLocked: Boolean = false,
    onValueChange: (Float) -> Unit
) {
    Column(modifier = Modifier.padding(vertical = 4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f)
            ) {
                Text(label, style = MaterialTheme.typography.bodySmall)
                if (isLocked) {
                    Spacer(Modifier.width(6.dp))
                    Icon(
                        Icons.Default.Lock,
                        contentDescription = "Trait locked from auto-evolution",
                        tint = MaterialTheme.colorScheme.tertiary,
                        modifier = Modifier.size(13.dp)
                    )
                }
            }
            Text("${value.toInt()}%", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold)
        }
        Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = 0f..100f,
            modifier = Modifier.fillMaxWidth()
        )
    }
}


/**
 * Shows the storage/sync mode and lets the user opt in to (or out of) Firebase sync.
 * Switching modes never moves, copies or deletes journal data.
 */
@Composable
internal fun LocalVaultProfileCard(
    localVaultProfile: Boolean,
    firebaseConfigured: Boolean,
    onUseLocalProfile: (() -> Unit)?,
    onLeaveLocalProfile: (() -> Unit)?,
    onOpenOfflineJournal: (() -> Unit)? = null,
    onOpenOfflineGrim: (() -> Unit)? = null,
    onSignOutAndClearCloudCache: (() -> Unit)? = null,
    retainedCloudAccount: String? = null
) {
    var confirmCloud by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }
    val cleanup by com.example.util.CloudRuntime.cleanup.collectAsState()
    val cardContext = LocalContext.current
    Card(
        modifier = Modifier.fillMaxWidth().testTag("local_vault_profile_card"),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Storage & sync", style = MaterialTheme.typography.titleMedium)
            if (localVaultProfile) {
                Text(
                    "Local Vault Profile: cloud sync is off. AlterEgo does not start Firebase, " +
                        "Firebase sign-in, App Check or cloud AI in this mode. Your journal stays in the " +
                        "app's local database on this device, which is not encrypted and is not protected " +
                        "by a separate device lock in this mode.",
                    modifier = Modifier.testTag("local_vault_profile_status")
                )
                if (cleanup.running > 0) {
                    Text(
                        "Clearing the cached cloud copy…",
                        modifier = Modifier.testTag("cloud_cleanup_running")
                    )
                }
                val cleanupError = cleanup.error ?: remember(cleanup) {
                    if (com.example.util.CloudRuntime.hasPendingCleanup(cardContext)) {
                        "A previous cloud cleanup did not finish."
                    } else null
                }
                if (cleanup.running == 0 && cleanupError != null) {
                    Text(
                        cleanupError + " You can retry the cleanup here.",
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.testTag("cloud_cleanup_error")
                    )
                    OutlinedButton(
                        onClick = { com.example.util.CloudRuntime.startEnterLocalMode(cardContext.applicationContext) },
                        modifier = Modifier.testTag("settings_retry_cloud_cleanup")
                    ) { Text("Retry cleanup") }
                }
                cleanup.message?.let {
                    Text(it, modifier = Modifier.testTag("cloud_cleanup_success"))
                }
                if (firebaseConfigured) {
                    Text(
                        "If you were signed in before switching, that Google sign-in stays saved on this " +
                            "device until you sign out below. Switching to Local drops cloud changes that " +
                            "had not been uploaded yet and clears the cached cloud copy; your local journal is kept. " +
                            "To sign out or clear the cache after a restart, use Sign out and clear cloud cache below."
                    )
                }
                if (onOpenOfflineGrim != null) {
                    OutlinedButton(
                        onClick = onOpenOfflineGrim,
                        modifier = Modifier.testTag("open_offline_grim")
                    ) {
                        Text("Chat with Grim offline")
                    }
                }
                if (onOpenOfflineJournal != null) {
                    OutlinedButton(
                        onClick = onOpenOfflineJournal,
                        modifier = Modifier.testTag("open_offline_journal")
                    ) {
                        Text("Open separate offline journal")
                    }
                }
                if (!firebaseConfigured) {
                    Text("This build has no Firebase configuration, so cloud sync is unavailable.")
                } else {
                    if (onLeaveLocalProfile != null) {
                        OutlinedButton(
                            onClick = { confirmCloud = true },
                            enabled = cleanup.running == 0,
                            modifier = Modifier.testTag("enable_cloud_sync")
                        ) {
                            Text("Turn on cloud sync (sign in)")
                        }
                    }
                    if (onSignOutAndClearCloudCache != null) {
                        OutlinedButton(
                            onClick = { confirmClear = true },
                            enabled = cleanup.running == 0,
                            modifier = Modifier.testTag("sign_out_clear_cloud_cache")
                        ) {
                            Text("Sign out and clear cloud cache")
                        }
                    }
                }
            } else {
                Text("Signed in. Cloud sync is available for this account.")
                if (onUseLocalProfile != null) {
                    OutlinedButton(
                        onClick = onUseLocalProfile,
                        modifier = Modifier.testTag("switch_to_local_vault_profile")
                    ) {
                        Text("Switch to Local Vault Profile (sync off)")
                    }
                }
            }
        }
    }

    if (confirmCloud && onLeaveLocalProfile != null) {
        val account = retainedCloudAccount ?: "the Google account you sign in with"
        AlertDialog(
            onDismissRequest = { confirmCloud = false },
            modifier = Modifier.testTag("confirm_cloud_sync_dialog"),
            title = { Text("Turn on cloud sync?") },
            text = {
                Text(
                    "Cloud sync will use " + account + ". After sync is on, AlterEgo uploads this " +
                        "device's profile details (display name, persona and growth stats) to that " +
                        "account and overwrites those fields in its cloud profile. Journal entries, moods " +
                        "and memories are uploaded only when you tap backup."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = { confirmCloud = false; onLeaveLocalProfile() },
                    enabled = cleanup.running == 0,
                    modifier = Modifier.testTag("confirm_cloud_sync")
                ) { Text("Turn on cloud sync") }
            },
            dismissButton = {
                TextButton(onClick = { confirmCloud = false }) { Text("Stay local") }
            }
        )
    }

    if (confirmClear && onSignOutAndClearCloudCache != null) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            modifier = Modifier.testTag("confirm_clear_cloud_cache_dialog"),
            title = { Text("Sign out and clear cloud cache?") },
            text = {
                Text(
                    "Signs out the Google account saved on this device and deletes the Firestore " +
                        "cache on this device, including cloud changes not yet uploaded. Your local " +
                        "journal is not deleted, and nothing is deleted from the cloud."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = { confirmClear = false; onSignOutAndClearCloudCache() },
                    modifier = Modifier.testTag("confirm_clear_cloud_cache")
                ) { Text("Sign out and clear") }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) { Text("Cancel") }
            }
        )
    }
}
