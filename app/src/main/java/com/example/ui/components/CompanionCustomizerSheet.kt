package com.example.ui.components

import android.net.Uri
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.database.PersonaState
import com.example.data.model.AvatarShape
import com.example.data.model.CompanionDraftState
import com.example.util.TtsVoiceOption

private enum class CustomizerSheetTab(val title: String) {
    APPEARANCE("Avatar"),
    VOICE("Voice"),
    PERSONALITY("Personality")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CompanionCustomizerSheet(
    persona: PersonaState,
    availableVoices: List<TtsVoiceOption>,
    totalXp: Int = 120,
    isSpeaking: Boolean,
    onRefreshVoices: () -> Unit,
    onPreviewVoice: (text: String, voiceName: String, pitch: Float, speed: Float) -> Unit,
    onStopVoice: () -> Unit,
    onPickCustomPhoto: (Uri, onImported: (String) -> Unit) -> Unit = { _, _ -> },
    onSave: (CompanionDraftState) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var draft by remember(persona) { mutableStateOf(CompanionDraftState.fromPersonaState(persona)) }
    var previewXpOverride by remember { mutableStateOf<Int?>(null) }
    var selectedTabIndex by remember { mutableIntStateOf(0) }
    val tabs = CustomizerSheetTab.entries

    LaunchedEffect(Unit) {
        onRefreshVoices()
    }

    val previewLine = remember(draft.customCatchphrase, draft.name, persona.communicationBio) {
        draft.customCatchphrase.ifBlank {
            "Hello, I am ${draft.name.ifBlank { persona.name }}. ${persona.communicationBio.take(90)}"
        }
    }

    ModalBottomSheet(
        onDismissRequest = {
            onStopVoice()
            onDismiss()
        },
        sheetState = sheetState,
        dragHandle = null,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.94f),
            contentAlignment = Alignment.TopCenter
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 600.dp)
                    .fillMaxHeight()
                    .navigationBarsPadding()
            ) {
                LiveCompanionPreviewStage(
                    draft = draft,
                    evolutionStage = persona.evolutionStage,
                    totalXp = previewXpOverride ?: totalXp,
                    isSpeaking = isSpeaking,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 4.dp),
                    onTogglePreviewVoice = {
                        if (isSpeaking) {
                            onStopVoice()
                        } else {
                            onPreviewVoice(previewLine, draft.voiceName, draft.voicePitch, draft.voiceSpeed)
                        }
                    }
                )

                SingleChoiceSegmentedButtonRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                ) {
                    tabs.forEachIndexed { index, tab ->
                        SegmentedButton(
                            selected = selectedTabIndex == index,
                            onClick = { selectedTabIndex = index },
                            shape = SegmentedButtonDefaults.itemShape(index = index, count = tabs.size),
                            icon = {
                                Icon(
                                    imageVector = when (tab) {
                                        CustomizerSheetTab.APPEARANCE -> Icons.Default.Palette
                                        CustomizerSheetTab.VOICE -> Icons.Default.RecordVoiceOver
                                        CustomizerSheetTab.PERSONALITY -> Icons.Default.Psychology
                                    },
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                            },
                            modifier = Modifier.testTag("sheet_tab_${tab.name.lowercase()}")
                        ) {
                            Text(tab.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }

                Box(modifier = Modifier.weight(1f)) {
                    AnimatedContent(
                        targetState = tabs[selectedTabIndex],
                        label = "sheet_customizer_tab_content"
                    ) { activeTab ->
                        when (activeTab) {
                            CustomizerSheetTab.APPEARANCE -> AvatarCustomizerTabContent(
                                draft = draft,
                                evolutionStage = persona.evolutionStage,
                                totalXp = totalXp,
                                previewXpOverride = previewXpOverride,
                                onPreviewXpChange = { previewXpOverride = it },
                                onPickCustomPhoto = { uri ->
                                    onPickCustomPhoto(uri) { savedPath ->
                                        draft = draft.copy(
                                            avatarShape = AvatarShape.CUSTOM_PHOTO,
                                            customPhotoPath = savedPath
                                        )
                                    }
                                },
                                onUpdate = { draft = it }
                            )
                            CustomizerSheetTab.VOICE -> VoiceCustomizerTabContent(
                                draft = draft,
                                availableVoices = availableVoices,
                                onRefreshVoices = onRefreshVoices,
                                onTestVoice = { voiceName, pitch, speed ->
                                    onPreviewVoice(previewLine, voiceName, pitch, speed)
                                },
                                onUpdate = { draft = it }
                            )
                            CustomizerSheetTab.PERSONALITY -> PersonalityCustomizerTabContent(
                                draft = draft,
                                onPreviewCatchphrase = {
                                    onPreviewVoice(previewLine, draft.voiceName, draft.voicePitch, draft.voiceSpeed)
                                },
                                onUpdate = { draft = it }
                            )
                        }
                    }
                }

                HorizontalDivider()

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceContainer)
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            onStopVoice()
                            onDismiss()
                        },
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text("Discard")
                    }

                    Button(
                        onClick = {
                            onStopVoice()
                            onSave(draft)
                        },
                        modifier = Modifier
                            .weight(1.4f)
                            .height(48.dp),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Save Companion", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}
