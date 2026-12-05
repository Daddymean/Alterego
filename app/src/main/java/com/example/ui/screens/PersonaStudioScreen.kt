package com.example.ui.screens

import android.widget.Toast
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Workspaces
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.database.PersonaMemoryDigestEntity
import com.example.data.database.PersonaMemoryEntity
import com.example.data.database.PersonaState
import com.example.data.model.AvatarShape
import com.example.data.model.CompanionDraftState
import com.example.ui.MemorySynthesisUiState
import com.example.ui.PersonaViewModel
import com.example.ui.components.AvatarCustomizerSections
import com.example.ui.components.AvatarCustomizerTabContent
import com.example.ui.components.LiveCompanionPreviewStage
import com.example.ui.components.MemoryContextInlineSection
import com.example.ui.components.MemoryContextTabContent
import com.example.ui.components.PersonalityCustomizerSections
import com.example.ui.components.PersonalityCustomizerTabContent
import com.example.ui.components.VoiceCustomizerInlineSection
import com.example.ui.components.VoiceCustomizerTabContent

private enum class StudioControlTab(val title: String) {
    APPEARANCE("Avatar"),
    VOICE("Voice"),
    PERSONALITY("Traits"),
    MEMORY("Memory")
}

@Composable
fun PersonaStudioScreen(
    viewModel: PersonaViewModel,
    onNavigateToGenesis: () -> Unit = {},
    onNavigateToWizard: () -> Unit = {},
    onNavigateToVault: () -> Unit = {}
) {
    val persona by viewModel.personaState.collectAsState()
    val profiles by viewModel.personaProfiles.collectAsState()
    val growthStats by viewModel.userGrowthStats.collectAsState()
    val isGeneratingDomain by viewModel.isGeneratingDomainPersona.collectAsState()
    val availableTtsVoices by viewModel.availableTtsVoices.collectAsState()
    val isTtsSpeaking by viewModel.isTtsSpeaking.collectAsState()
    val isTtsSynthesizing by viewModel.isTtsSynthesizing.collectAsState()
    val ttsVoiceError by viewModel.ttsVoiceError.collectAsState()
    val personaMemories by viewModel.personaMemories.collectAsState()
    val memoryDigest by viewModel.memoryDigest.collectAsState()
    val memoryUiState by viewModel.memoryUiState.collectAsState()
    val demoNotification by viewModel.demoNotification.collectAsState()

    val currentPersona = persona ?: PersonaState()
    val totalXp = growthStats?.totalXp ?: 120
    val levelInfo = viewModel.getLevelInfo(totalXp)
    val context = LocalContext.current

    val baselineDraft = remember(currentPersona) { CompanionDraftState.fromPersonaState(currentPersona) }
    var draft by remember(baselineDraft) { mutableStateOf(baselineDraft) }
    val hasUnsavedChanges = draft != baselineDraft

    var selectedTabIndex by remember { mutableIntStateOf(0) }
    var previewXpOverride by remember { mutableStateOf<Int?>(null) }
    var showDomainsSheet by remember { mutableStateOf(false) }
    var showCreateDomainDialog by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        viewModel.refreshTtsVoices()
    }

    LaunchedEffect(demoNotification) {
        demoNotification?.let { msg ->
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
            viewModel.dismissDemoNotification()
        }
    }

    val previewLine = remember(draft.customCatchphrase, draft.name, currentPersona.communicationBio) {
        draft.customCatchphrase.ifBlank {
            "Hello, I am ${draft.name.ifBlank { currentPersona.name }}. ${currentPersona.communicationBio.take(90)}"
        }
    }

    val handleSave: () -> Unit = {
        viewModel.stopSpeech()
        viewModel.saveCompanionCustomization(draft)
    }

    val handleDiscard: () -> Unit = {
        viewModel.stopSpeech()
        previewXpOverride = null
        draft = baselineDraft
    }

    val handleTogglePreviewVoice: () -> Unit = {
        if (isTtsSpeaking) {
            viewModel.stopSpeech()
        } else {
            viewModel.previewCompanionVoice(previewLine, draft.voiceName, draft.voicePitch, draft.voiceSpeed)
        }
    }

    val handlePickCustomPhoto: (android.net.Uri) -> Unit = { uri ->
        viewModel.importCustomAvatarPhoto(uri) { savedPath ->
            draft = draft.copy(
                avatarShape = AvatarShape.CUSTOM_PHOTO,
                customPhotoPath = savedPath
            )
            Toast.makeText(context, "Portrait photo imported cleanly", Toast.LENGTH_SHORT).show()
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val isExpandedSideBySide = maxWidth >= 900.dp
        val isMediumSplit = maxWidth >= 640.dp

        if (isMediumSplit) {
            // Side-by-Side Workspace (Medium & Expanded tablets/foldables)
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                // Left Pane: Sticky Preview + Save Bar + Domain/Lab Hub
                Column(
                    modifier = Modifier
                        .width(320.dp)
                        .fillMaxHeight(),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    StudioHeaderRow(
                        domainCategory = currentPersona.domainCategory,
                        level = levelInfo.level,
                        profileCount = profiles.size,
                        onOpenDomains = { showDomainsSheet = true }
                    )

                    LiveCompanionPreviewStage(
                        draft = draft,
                        evolutionStage = currentPersona.evolutionStage,
                        totalXp = previewXpOverride ?: totalXp,
                        isSpeaking = isTtsSpeaking,
                        isSynthesizing = isTtsSynthesizing,
                        hasUnsavedChanges = hasUnsavedChanges,
                        avatarSize = 96.dp,
                        onTogglePreviewVoice = handleTogglePreviewVoice
                    )

                    StudioSaveDiscardRow(
                        hasUnsavedChanges = hasUnsavedChanges,
                        onDiscard = handleDiscard,
                        onSave = handleSave
                    )

                    Card(
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "Studio Workflows",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedButton(
                                    onClick = onNavigateToWizard,
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(15.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Wizard", style = MaterialTheme.typography.labelSmall)
                                }
                                OutlinedButton(
                                    onClick = onNavigateToGenesis,
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(Icons.Default.Tune, contentDescription = null, modifier = Modifier.size(15.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Genesis", style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }
                    }
                }

                // Right Pane: Side-by-Side Control Cards (Expanded) OR Tabbed Panels (Medium)
                if (isExpandedSideBySide) {
                    LazyColumn(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                        contentPadding = PaddingValues(bottom = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        item {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(16.dp),
                                verticalAlignment = Alignment.Top
                            ) {
                                StudioSectionCard(
                                    title = "Avatar Customizer",
                                    icon = Icons.Default.Palette,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    AvatarCustomizerSections(
                                        draft = draft,
                                        evolutionStage = currentPersona.evolutionStage,
                                        totalXp = totalXp,
                                        previewXpOverride = previewXpOverride,
                                        onPreviewXpChange = { previewXpOverride = it },
                                        onPickCustomPhoto = handlePickCustomPhoto,
                                        onUpdate = { draft = it }
                                    )
                                }

                                StudioSectionCard(
                                    title = "Voice Settings",
                                    icon = Icons.Default.RecordVoiceOver,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    VoiceCustomizerInlineSection(
                                        draft = draft,
                                        availableVoices = availableTtsVoices,
                                        isSynthesizing = isTtsSynthesizing,
                                        voiceError = ttsVoiceError,
                                        onDismissError = { viewModel.clearTtsError() },
                                        onUseSystemFallback = { viewModel.speakWithSystemFallback(previewLine) },
                                        onRefreshVoices = { viewModel.refreshTtsVoices() },
                                        onTestVoice = { voiceName, pitch, speed ->
                                            viewModel.previewCompanionVoice(previewLine, voiceName, pitch, speed)
                                        },
                                        onUpdate = { draft = it }
                                    )
                                }
                            }
                        }

                        item {
                            StudioSectionCard(
                                title = "Personality Controls & Evolution Locks",
                                icon = Icons.Default.Psychology,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                PersonalityCustomizerSections(
                                    draft = draft,
                                    onPreviewCatchphrase = handleTogglePreviewVoice,
                                    onUpdate = { draft = it }
                                )
                            }
                        }

                        item {
                            StudioSectionCard(
                                title = "Memory & Context Engine",
                                icon = Icons.Default.Memory,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                MemoryContextInlineSection(
                                    memories = personaMemories,
                                    digest = memoryDigest,
                                    uiState = memoryUiState,
                                    onSynthesize = { viewModel.synthesizeMemoryContext() },
                                    onAddMemory = { category, title, summary, keywords, importance, isPinned ->
                                        viewModel.addManualMemory(category, title, summary, keywords, importance, isPinned)
                                    },
                                    onTogglePin = { id, isPinned -> viewModel.toggleMemoryPin(id, isPinned) },
                                    onDeleteMemory = { id -> viewModel.deleteMemory(id) },
                                    onClearAllMemories = { viewModel.clearAllMemories() },
                                    onDismissStatus = { viewModel.clearMemoryUiState() }
                                )
                            }
                        }
                    }
                } else {
                    // Medium split: Tabbed Customizer right next to sticky Preview
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                    ) {
                        StudioSegmentedTabBar(
                            selectedIndex = selectedTabIndex,
                            onSelect = { selectedTabIndex = it },
                            modifier = Modifier.padding(bottom = 8.dp)
                        )

                        Surface(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth(),
                            shape = RoundedCornerShape(20.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                        ) {
                            StudioTabbedContent(
                                selectedTab = StudioControlTab.entries[selectedTabIndex],
                                draft = draft,
                                evolutionStage = currentPersona.evolutionStage,
                                totalXp = totalXp,
                                previewXpOverride = previewXpOverride,
                                availableTtsVoices = availableTtsVoices,
                                isTtsSynthesizing = isTtsSynthesizing,
                                ttsVoiceError = ttsVoiceError,
                                memories = personaMemories,
                                memoryDigest = memoryDigest,
                                memoryUiState = memoryUiState,
                                onPreviewXpChange = { previewXpOverride = it },
                                onPickCustomPhoto = handlePickCustomPhoto,
                                onDismissTtsError = { viewModel.clearTtsError() },
                                onUseSystemFallback = { viewModel.speakWithSystemFallback(previewLine) },
                                onRefreshVoices = { viewModel.refreshTtsVoices() },
                                onTestVoice = { voiceName, pitch, speed ->
                                    viewModel.previewCompanionVoice(previewLine, voiceName, pitch, speed)
                                },
                                onPreviewCatchphrase = handleTogglePreviewVoice,
                                onSynthesizeMemory = { viewModel.synthesizeMemoryContext() },
                                onAddMemory = { category, title, summary, keywords, importance, isPinned ->
                                    viewModel.addManualMemory(category, title, summary, keywords, importance, isPinned)
                                },
                                onToggleMemoryPin = { id, isPinned -> viewModel.toggleMemoryPin(id, isPinned) },
                                onDeleteMemory = { id -> viewModel.deleteMemory(id) },
                                onClearAllMemories = { viewModel.clearAllMemories() },
                                onDismissMemoryStatus = { viewModel.clearMemoryUiState() },
                                onUpdateDraft = { draft = it }
                            )
                        }
                    }
                }
            }
        } else {
            // Compact Phone Layout: Header + Sticky Preview + Segmented Tabs + Tab Content + Save Bar
            Column(modifier = Modifier.fillMaxSize()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    StudioHeaderRow(
                        domainCategory = currentPersona.domainCategory,
                        level = levelInfo.level,
                        profileCount = profiles.size,
                        onOpenDomains = { showDomainsSheet = true }
                    )

                    LiveCompanionPreviewStage(
                        draft = draft,
                        evolutionStage = currentPersona.evolutionStage,
                        totalXp = previewXpOverride ?: totalXp,
                        isSpeaking = isTtsSpeaking,
                        isSynthesizing = isTtsSynthesizing,
                        hasUnsavedChanges = hasUnsavedChanges,
                        avatarSize = 78.dp,
                        onTogglePreviewVoice = handleTogglePreviewVoice
                    )

                    StudioSegmentedTabBar(
                        selectedIndex = selectedTabIndex,
                        onSelect = { selectedTabIndex = it }
                    )
                }

                Box(modifier = Modifier.weight(1f)) {
                    StudioTabbedContent(
                        selectedTab = StudioControlTab.entries[selectedTabIndex],
                        draft = draft,
                        evolutionStage = currentPersona.evolutionStage,
                        totalXp = totalXp,
                        previewXpOverride = previewXpOverride,
                        availableTtsVoices = availableTtsVoices,
                        isTtsSynthesizing = isTtsSynthesizing,
                        ttsVoiceError = ttsVoiceError,
                        memories = personaMemories,
                        memoryDigest = memoryDigest,
                        memoryUiState = memoryUiState,
                        onPreviewXpChange = { previewXpOverride = it },
                        onPickCustomPhoto = handlePickCustomPhoto,
                        onDismissTtsError = { viewModel.clearTtsError() },
                        onUseSystemFallback = { viewModel.speakWithSystemFallback(previewLine) },
                        onRefreshVoices = { viewModel.refreshTtsVoices() },
                        onTestVoice = { voiceName, pitch, speed ->
                            viewModel.previewCompanionVoice(previewLine, voiceName, pitch, speed)
                        },
                        onPreviewCatchphrase = handleTogglePreviewVoice,
                        onSynthesizeMemory = { viewModel.synthesizeMemoryContext() },
                        onAddMemory = { category, title, summary, keywords, importance, isPinned ->
                            viewModel.addManualMemory(category, title, summary, keywords, importance, isPinned)
                        },
                        onToggleMemoryPin = { id, isPinned -> viewModel.toggleMemoryPin(id, isPinned) },
                        onDeleteMemory = { id -> viewModel.deleteMemory(id) },
                        onClearAllMemories = { viewModel.clearAllMemories() },
                        onDismissMemoryStatus = { viewModel.clearMemoryUiState() },
                        onUpdateDraft = { draft = it }
                    )
                }

                HorizontalDivider()

                StudioSaveDiscardRow(
                    hasUnsavedChanges = hasUnsavedChanges,
                    onDiscard = handleDiscard,
                    onSave = handleSave,
                    modifier = Modifier
                        .background(MaterialTheme.colorScheme.surfaceContainerLow)
                        .padding(horizontal = 16.dp, vertical = 10.dp)
                )
            }
        }
    }

    if (showDomainsSheet) {
        PersonaStudioDomainsSheet(
            viewModel = viewModel,
            currentPersona = currentPersona,
            profiles = profiles,
            totalXp = totalXp,
            onOpenCreateDomainDialog = { showCreateDomainDialog = true },
            onNavigateToWizard = onNavigateToWizard,
            onNavigateToGenesis = onNavigateToGenesis,
            onNavigateToVault = onNavigateToVault,
            onDismiss = { showDomainsSheet = false }
        )
    }

    if (showCreateDomainDialog) {
        CreateDomainPersonaDialog(
            isLoading = isGeneratingDomain,
            onDismiss = { showCreateDomainDialog = false },
            onGenerate = { domain, prompt ->
                viewModel.createCustomDomainPersona(domain, prompt) {
                    showCreateDomainDialog = false
                    Toast.makeText(context, "Created $domain Persona!", Toast.LENGTH_SHORT).show()
                }
            }
        )
    }
}

@Composable
private fun StudioHeaderRow(
    domainCategory: String,
    level: Int,
    profileCount: Int,
    onOpenDomains: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "Persona Studio",
                style = MaterialTheme.typography.headlineSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = "$domainCategory Domain • Lvl $level",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        OutlinedButton(
            onClick = onOpenDomains,
            shape = RoundedCornerShape(12.dp),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
            modifier = Modifier
                .height(48.dp)
                .testTag("btn_studio_domains")
        ) {
            Icon(Icons.Default.Workspaces, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text(
                text = "Domains ($profileCount)",
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun StudioSegmentedTabBar(
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val tabs = StudioControlTab.entries
    SingleChoiceSegmentedButtonRow(modifier = modifier.fillMaxWidth()) {
        tabs.forEachIndexed { index, tab ->
            SegmentedButton(
                selected = selectedIndex == index,
                onClick = { onSelect(index) },
                shape = SegmentedButtonDefaults.itemShape(index = index, count = tabs.size),
                icon = {
                    Icon(
                        imageVector = when (tab) {
                            StudioControlTab.APPEARANCE -> Icons.Default.Palette
                            StudioControlTab.VOICE -> Icons.Default.RecordVoiceOver
                            StudioControlTab.PERSONALITY -> Icons.Default.Psychology
                            StudioControlTab.MEMORY -> Icons.Default.Memory
                        },
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                },
                modifier = Modifier.testTag("customizer_tab_${tab.name.lowercase()}")
            ) {
                Text(tab.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun StudioTabbedContent(
    selectedTab: StudioControlTab,
    draft: CompanionDraftState,
    evolutionStage: String,
    totalXp: Int,
    previewXpOverride: Int?,
    availableTtsVoices: List<com.example.util.TtsVoiceOption>,
    isTtsSynthesizing: Boolean,
    ttsVoiceError: String?,
    memories: List<PersonaMemoryEntity>,
    memoryDigest: PersonaMemoryDigestEntity?,
    memoryUiState: MemorySynthesisUiState,
    onPreviewXpChange: (Int?) -> Unit,
    onPickCustomPhoto: (android.net.Uri) -> Unit,
    onDismissTtsError: () -> Unit,
    onUseSystemFallback: () -> Unit,
    onRefreshVoices: () -> Unit,
    onTestVoice: (String, Float, Float) -> Unit,
    onPreviewCatchphrase: () -> Unit,
    onSynthesizeMemory: () -> Unit,
    onAddMemory: (String, String, String, String, Int, Boolean) -> Unit,
    onToggleMemoryPin: (Int, Boolean) -> Unit,
    onDeleteMemory: (Int) -> Unit,
    onClearAllMemories: () -> Unit,
    onDismissMemoryStatus: () -> Unit,
    onUpdateDraft: (CompanionDraftState) -> Unit
) {
    AnimatedContent(
        targetState = selectedTab,
        label = "persona_studio_tab_content"
    ) { activeTab ->
        when (activeTab) {
            StudioControlTab.APPEARANCE -> AvatarCustomizerTabContent(
                draft = draft,
                evolutionStage = evolutionStage,
                totalXp = totalXp,
                previewXpOverride = previewXpOverride,
                onPreviewXpChange = onPreviewXpChange,
                onPickCustomPhoto = onPickCustomPhoto,
                onUpdate = onUpdateDraft
            )
            StudioControlTab.VOICE -> VoiceCustomizerTabContent(
                draft = draft,
                availableVoices = availableTtsVoices,
                isSynthesizing = isTtsSynthesizing,
                voiceError = ttsVoiceError,
                onDismissError = onDismissTtsError,
                onUseSystemFallback = onUseSystemFallback,
                onRefreshVoices = onRefreshVoices,
                onTestVoice = onTestVoice,
                onUpdate = onUpdateDraft
            )
            StudioControlTab.PERSONALITY -> PersonalityCustomizerTabContent(
                draft = draft,
                onPreviewCatchphrase = onPreviewCatchphrase,
                onUpdate = onUpdateDraft
            )
            StudioControlTab.MEMORY -> MemoryContextTabContent(
                memories = memories,
                digest = memoryDigest,
                uiState = memoryUiState,
                onSynthesize = onSynthesizeMemory,
                onAddMemory = onAddMemory,
                onTogglePin = onToggleMemoryPin,
                onDeleteMemory = onDeleteMemory,
                onClearAllMemories = onClearAllMemories,
                onDismissStatus = onDismissMemoryStatus
            )
        }
    }
}

@Composable
private fun StudioSaveDiscardRow(
    hasUnsavedChanges: Boolean,
    onDiscard: () -> Unit,
    onSave: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        OutlinedButton(
            onClick = onDiscard,
            enabled = hasUnsavedChanges,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier
                .weight(1f)
                .height(48.dp)
                .testTag("btn_discard_companion")
        ) {
            Text(if (hasUnsavedChanges) "Discard" else "Reset")
        }

        Button(
            onClick = onSave,
            enabled = hasUnsavedChanges,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier
                .weight(1.5f)
                .height(48.dp)
                .testTag("btn_save_companion")
        ) {
            Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(
                text = if (hasUnsavedChanges) "Save Companion" else "Saved",
                fontWeight = FontWeight.Bold
            )
        }
    }
}

@Composable
private fun StudioSectionCard(
    title: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    Card(
        modifier = modifier,
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
            }
            content()
        }
    }
}
