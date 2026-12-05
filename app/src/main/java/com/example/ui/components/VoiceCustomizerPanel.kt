package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.model.CompanionDraftState
import com.example.data.model.CompanionVoiceHelper
import com.example.data.model.GeminiVoiceOption
import com.example.data.model.companionVocalPresets
import com.example.data.model.geminiVoiceCatalog
import com.example.util.TtsVoiceOption
import java.util.Locale
import kotlin.math.abs

@Composable
fun VoiceCustomizerTabContent(
    draft: CompanionDraftState,
    availableVoices: List<TtsVoiceOption>,
    isSynthesizing: Boolean = false,
    voiceError: String? = null,
    onDismissError: () -> Unit = {},
    onUseSystemFallback: () -> Unit = {},
    onRefreshVoices: () -> Unit,
    onTestVoice: (voiceName: String, pitch: Float, speed: Float) -> Unit,
    onUpdate: (CompanionDraftState) -> Unit,
    modifier: Modifier = Modifier
) {
    val isGeminiSelected = CompanionVoiceHelper.isGeminiVoice(draft.voiceName)

    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            VoiceEngineSelectorCard(
                isGeminiSelected = isGeminiSelected,
                isSynthesizing = isSynthesizing,
                voiceError = voiceError,
                onDismissError = onDismissError,
                onSelectGemini = {
                    val target = if (isGeminiSelected) draft.voiceName else CompanionVoiceHelper.DEFAULT_GEMINI_VOICE_KEY
                    onUpdate(draft.copy(voiceName = target))
                    onTestVoice(target, draft.voicePitch, draft.voiceSpeed)
                },
                onSelectSystem = {
                    onUpdate(draft.copy(voiceName = ""))
                    onUseSystemFallback()
                },
                onRetryGemini = {
                    onDismissError()
                    onTestVoice(draft.voiceName, draft.voicePitch, draft.voiceSpeed)
                }
            )
        }

        item {
            VoiceTuningSections(
                draft = draft,
                isGeminiSelected = isGeminiSelected,
                onTestVoice = onTestVoice,
                onUpdate = onUpdate
            )
        }

        if (isGeminiSelected) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "Gemini Neural Studio Voices",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Powered by gemini-3.1-flash-tts-preview with expressive Audio Director styling.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            items(geminiVoiceCatalog, key = { it.voiceId }) { option ->
                val isSelected = CompanionVoiceHelper.extractGeminiVoiceId(draft.voiceName)
                    .equals(option.voiceId, ignoreCase = true)
                GeminiVoiceOptionRow(
                    option = option,
                    isSelected = isSelected,
                    isSynthesizing = isSynthesizing && isSelected,
                    onClick = {
                        onUpdate(draft.copy(voiceName = option.storageKey))
                        onTestVoice(option.storageKey, draft.voicePitch, draft.voiceSpeed)
                    }
                )
            }
        } else {
            item {
                DeviceVoiceListHeader(onRefreshVoices = onRefreshVoices)
            }

            item {
                SystemDefaultVoiceRow(
                    draft = draft,
                    onTestVoice = onTestVoice,
                    onUpdate = onUpdate
                )
            }

            if (availableVoices.isEmpty()) {
                item {
                    NoExtraVoicesCard()
                }
            } else {
                items(availableVoices, key = { it.name }) { voice ->
                    DeviceVoiceOptionRow(
                        voice = voice,
                        isSelected = draft.voiceName == voice.name,
                        onClick = {
                            onUpdate(draft.copy(voiceName = voice.name))
                            onTestVoice(voice.name, draft.voicePitch, draft.voiceSpeed)
                        }
                    )
                }
            }
        }
    }
}

@Composable
fun VoiceCustomizerInlineSection(
    draft: CompanionDraftState,
    availableVoices: List<TtsVoiceOption>,
    isSynthesizing: Boolean = false,
    voiceError: String? = null,
    onDismissError: () -> Unit = {},
    onUseSystemFallback: () -> Unit = {},
    onRefreshVoices: () -> Unit,
    onTestVoice: (voiceName: String, pitch: Float, speed: Float) -> Unit,
    onUpdate: (CompanionDraftState) -> Unit,
    modifier: Modifier = Modifier
) {
    val isGeminiSelected = CompanionVoiceHelper.isGeminiVoice(draft.voiceName)

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        VoiceEngineSelectorCard(
            isGeminiSelected = isGeminiSelected,
            isSynthesizing = isSynthesizing,
            voiceError = voiceError,
            onDismissError = onDismissError,
            onSelectGemini = {
                val target = if (isGeminiSelected) draft.voiceName else CompanionVoiceHelper.DEFAULT_GEMINI_VOICE_KEY
                onUpdate(draft.copy(voiceName = target))
                onTestVoice(target, draft.voicePitch, draft.voiceSpeed)
            },
            onSelectSystem = {
                onUpdate(draft.copy(voiceName = ""))
                onUseSystemFallback()
            },
            onRetryGemini = {
                onDismissError()
                onTestVoice(draft.voiceName, draft.voicePitch, draft.voiceSpeed)
            }
        )

        VoiceTuningSections(
            draft = draft,
            isGeminiSelected = isGeminiSelected,
            onTestVoice = onTestVoice,
            onUpdate = onUpdate
        )

        if (isGeminiSelected) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "Gemini Neural Studio Voices",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "Powered by gemini-3.1-flash-tts-preview streaming 24kHz PCM.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            geminiVoiceCatalog.take(8).forEach { option ->
                val isSelected = CompanionVoiceHelper.extractGeminiVoiceId(draft.voiceName)
                    .equals(option.voiceId, ignoreCase = true)
                GeminiVoiceOptionRow(
                    option = option,
                    isSelected = isSelected,
                    isSynthesizing = isSynthesizing && isSelected,
                    onClick = {
                        onUpdate(draft.copy(voiceName = option.storageKey))
                        onTestVoice(option.storageKey, draft.voicePitch, draft.voiceSpeed)
                    }
                )
            }
        } else {
            DeviceVoiceListHeader(onRefreshVoices = onRefreshVoices)

            SystemDefaultVoiceRow(
                draft = draft,
                onTestVoice = onTestVoice,
                onUpdate = onUpdate
            )

            if (availableVoices.isEmpty()) {
                NoExtraVoicesCard()
            } else {
                availableVoices.forEach { voice ->
                    DeviceVoiceOptionRow(
                        voice = voice,
                        isSelected = draft.voiceName == voice.name,
                        onClick = {
                            onUpdate(draft.copy(voiceName = voice.name))
                            onTestVoice(voice.name, draft.voicePitch, draft.voiceSpeed)
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun VoiceEngineSelectorCard(
    isGeminiSelected: Boolean,
    isSynthesizing: Boolean,
    voiceError: String?,
    onDismissError: () -> Unit,
    onSelectGemini: () -> Unit,
    onSelectSystem: () -> Unit,
    onRetryGemini: () -> Unit
) {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.25f))
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.Default.GraphicEq,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "Voice Synthesis Engine",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                }
                if (isSynthesizing) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "Synthesizing",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }

            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                SegmentedButton(
                    selected = isGeminiSelected,
                    onClick = onSelectGemini,
                    shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
                    icon = {
                        Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
                    },
                    modifier = Modifier.testTag("voice_engine_gemini")
                ) {
                    Text("Gemini Neural (HD)", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                SegmentedButton(
                    selected = !isGeminiSelected,
                    onClick = onSelectSystem,
                    shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
                    icon = {
                        Icon(Icons.Default.PhoneAndroid, contentDescription = null, modifier = Modifier.size(16.dp))
                    },
                    modifier = Modifier.testTag("voice_engine_system")
                ) {
                    Text("System TTS", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }

            if (!voiceError.isNullOrBlank()) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.errorContainer
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = voiceError,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = onRetryGemini,
                                modifier = Modifier.height(48.dp)
                            ) {
                                Text("Retry", style = MaterialTheme.typography.labelSmall)
                            }
                            TextButton(
                                onClick = {
                                    onDismissError()
                                    onSelectSystem()
                                },
                                modifier = Modifier.height(48.dp)
                            ) {
                                Text("Use System Voice", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GeminiVoiceOptionRow(
    option: GeminiVoiceOption,
    isSelected: Boolean,
    isSynthesizing: Boolean,
    onClick: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .testTag("gemini_voice_${option.voiceId}"),
        shape = RoundedCornerShape(14.dp),
        border = if (isSelected) {
            BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary)
        } else {
            BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
        },
        color = if (isSelected) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.42f)
        } else {
            MaterialTheme.colorScheme.surfaceContainer
        }
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = option.displayName,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold
                    )
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer
                    ) {
                        Text(
                            text = option.timbre,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = MaterialTheme.colorScheme.tertiaryContainer
                    ) {
                        Text(
                            text = option.styleCategory,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onTertiaryContainer,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
                Text(
                    text = option.bestFor,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (isSynthesizing) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.primary
                )
            } else if (isSelected) {
                Icon(
                    Icons.Default.Check,
                    contentDescription = "Selected Gemini neural voice",
                    tint = MaterialTheme.colorScheme.primary
                )
            }
        }
    }
}

@Composable
private fun VoiceTuningSections(
    draft: CompanionDraftState,
    isGeminiSelected: Boolean,
    onTestVoice: (voiceName: String, pitch: Float, speed: Float) -> Unit,
    onUpdate: (CompanionDraftState) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = "Vocal Style Presets",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold
            )
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(companionVocalPresets) { preset ->
                    val isActive = abs(draft.voicePitch - preset.pitch) < 0.03f &&
                        abs(draft.voiceSpeed - preset.speed) < 0.03f
                    FilterChip(
                        selected = isActive,
                        onClick = {
                            onUpdate(draft.copy(voicePitch = preset.pitch, voiceSpeed = preset.speed))
                            onTestVoice(draft.voiceName, preset.pitch, preset.speed)
                        },
                        label = {
                            Column(modifier = Modifier.padding(vertical = 2.dp)) {
                                Text(preset.label, fontWeight = FontWeight.SemiBold)
                                Text(preset.description, style = MaterialTheme.typography.labelSmall)
                            }
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer
                        ),
                        modifier = Modifier.testTag("vocal_preset_${preset.id}")
                    )
                }
            }
        }

        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
            shape = RoundedCornerShape(16.dp)
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = if (isGeminiSelected) "Vocal Resonance / Pitch" else "Voice Pitch",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = String.format(Locale.US, "%.2fx", draft.voicePitch),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                Slider(
                    value = draft.voicePitch,
                    onValueChange = { onUpdate(draft.copy(voicePitch = it)) },
                    valueRange = 0.6f..1.5f,
                    steps = 17,
                    modifier = Modifier.testTag("slider_voice_pitch")
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Speaking Pace", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                    Text(
                        text = String.format(Locale.US, "%.2fx", draft.voiceSpeed),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                Slider(
                    value = draft.voiceSpeed,
                    onValueChange = { onUpdate(draft.copy(voiceSpeed = it)) },
                    valueRange = 0.7f..1.5f,
                    steps = 15,
                    modifier = Modifier.testTag("slider_voice_speed")
                )
            }
        }
    }
}

@Composable
private fun DeviceVoiceListHeader(onRefreshVoices: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "Device Text-to-Speech Voices",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = "Offline on-device voice profiles installed on your phone.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        IconButton(
            onClick = onRefreshVoices,
            modifier = Modifier.size(48.dp)
        ) {
            Icon(Icons.Default.Refresh, contentDescription = "Refresh TTS Voices")
        }
    }
}

@Composable
private fun SystemDefaultVoiceRow(
    draft: CompanionDraftState,
    onTestVoice: (voiceName: String, pitch: Float, speed: Float) -> Unit,
    onUpdate: (CompanionDraftState) -> Unit
) {
    val isDefaultSelected = draft.voiceName.isBlank()
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable {
                onUpdate(draft.copy(voiceName = ""))
                onTestVoice("", draft.voicePitch, draft.voiceSpeed)
            }
            .testTag("voice_option_default"),
        shape = RoundedCornerShape(14.dp),
        border = if (isDefaultSelected) {
            BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary)
        } else {
            BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
        },
        color = if (isDefaultSelected) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
        } else {
            MaterialTheme.colorScheme.surfaceContainer
        }
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("System Default Voice", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                Text(
                    "Uses your device's active US English TTS engine",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (isDefaultSelected) {
                Icon(Icons.Default.Check, contentDescription = "Selected", tint = MaterialTheme.colorScheme.primary)
            }
        }
    }
}

@Composable
private fun NoExtraVoicesCard() {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(
            text = "No extra on-device TTS voices reported yet by this device's speech engine. Pitch and speed tuning still apply.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(12.dp)
        )
    }
}

@Composable
private fun DeviceVoiceOptionRow(
    voice: TtsVoiceOption,
    isSelected: Boolean,
    onClick: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(14.dp),
        border = if (isSelected) {
            BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary)
        } else {
            BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
        },
        color = if (isSelected) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
        } else {
            MaterialTheme.colorScheme.surfaceContainer
        }
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = voice.displayName,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${voice.qualityLabel} • ${if (voice.isNetworkRequired) "Online" else "Offline-ready"}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (isSelected) {
                Icon(Icons.Default.Check, contentDescription = "Selected voice", tint = MaterialTheme.colorScheme.primary)
            }
        }
    }
}
