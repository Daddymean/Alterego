package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.FormatListBulleted
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.database.JournalEntry
import com.example.data.database.PersonaState
import com.example.ui.DailyJournalUiState
import com.example.ui.JournalAnalysisViewModel
import com.example.ui.PersonaViewModel
import com.example.ui.components.DAILY_GUIDED_PROMPTS
import com.example.ui.components.DailyJournalComposerCard
import com.example.ui.components.DailyJournalErrorCard
import com.example.ui.components.DailyJournalResultCard
import com.example.ui.components.DailyMoodTrackerCard
import com.example.ui.components.DynamicPromptForgeHub
import com.example.ui.components.GeminiJournalReflectiveInsightsCard
import com.example.ui.components.GenkitPersonaInsightsCard
import com.example.ui.components.MonthlySentimentCalendarCard
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun JournalScreen(
    viewModel: PersonaViewModel,
    analysisViewModel: JournalAnalysisViewModel = androidx.lifecycle.viewmodel.compose.viewModel(
        factory = JournalAnalysisViewModel.Factory
    ),
    onNavigateToChatWithPrompt: (String) -> Unit = {},
    onNavigateToMemoryVault: () -> Unit = {},
    onNavigateToSentimentDashboard: () -> Unit = {}
) {
    val entries by viewModel.journalEntries.collectAsState()
    val persona by viewModel.personaState.collectAsState()
    val stats by viewModel.userGrowthStats.collectAsState()
    val memories by viewModel.personaMemories.collectAsState()
    val dailyMoodLogs by viewModel.dailyMoodLogs.collectAsState()
    val moodFeedbackMessage by viewModel.moodFeedbackMessage.collectAsState()
    val isAnalyzing by viewModel.isAnalyzing.collectAsState()
    val dailyJournalState by viewModel.dailyJournalUiState.collectAsState()
    val analysisUiState by analysisViewModel.uiState.collectAsState()

    val currentPersona = persona ?: PersonaState()
    val totalXp = stats?.totalXp ?: 120
    val listState = rememberLazyListState()
    val coroutineScope = rememberCoroutineScope()

    // Inline Daily Mood & Composer state (synced seamlessly)
    var composerTitle by rememberSaveable { mutableStateOf("") }
    var composerContent by rememberSaveable { mutableStateOf("") }
    var selectedMood by rememberSaveable { mutableStateOf("Reflective") }
    var selectedMoodScore by rememberSaveable { mutableIntStateOf(3) }
    var selectedEnergyLevel by rememberSaveable { mutableIntStateOf(3) }
    var moodNote by rememberSaveable { mutableStateOf("") }
    var selectedTags by remember { mutableStateOf(setOf("Growth")) }
    var promptIndex by rememberSaveable { mutableIntStateOf(0) }
    var isFreeWrite by rememberSaveable { mutableStateOf(false) }
    var customForgePromptTitle by rememberSaveable { mutableStateOf<String?>(null) }
    var customForgePromptText by rememberSaveable { mutableStateOf<String?>(null) }
    var activeSourcePromptId by rememberSaveable { mutableStateOf<Int?>(null) }

    val guidedPrompt = DAILY_GUIDED_PROMPTS[promptIndex % DAILY_GUIDED_PROMPTS.size]
    val activePromptTitle = when {
        isFreeWrite -> "Free Write"
        customForgePromptTitle != null -> customForgePromptTitle!!
        else -> guidedPrompt.title
    }
    val activePromptText = when {
        isFreeWrite -> "Write whatever is top of mind today—your companion will reflect on it and remember key preferences or milestones."
        customForgePromptText != null -> customForgePromptText!!
        else -> guidedPrompt.question
    }

    // Secondary Dialog & Deep Analysis Expansion State
    var showDialog by remember { mutableStateOf(false) }
    var selectedPromptTitle by remember { mutableStateOf("Free Write & Reflection") }
    var selectedPromptText by remember { mutableStateOf("Reflect on your current thoughts, choices, or challenges today.") }
    var selectedThoughtExperiment by remember { mutableStateOf("") }
    var selectedActionableHeuristic by remember { mutableStateOf("") }
    var selectedSourcePromptId by remember { mutableStateOf<Int?>(null) }
    var journalViewMode by remember { mutableStateOf("List") }
    var showDeepTools by rememberSaveable { mutableStateOf(false) }

    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // 1. Daily Mood Tracking & Emotional Pulse Component (synced with Daily Reflection & Gemini)
            item {
                DailyMoodTrackerCard(
                    moodLogs = dailyMoodLogs,
                    selectedMoodLabel = selectedMood,
                    selectedMoodScore = selectedMoodScore,
                    selectedEnergyLevel = selectedEnergyLevel,
                    moodNote = moodNote,
                    feedbackMessage = moodFeedbackMessage,
                    onSelectMoodLabel = { selectedMood = it },
                    onSelectMoodScore = { selectedMoodScore = it },
                    onSelectEnergyLevel = { selectedEnergyLevel = it },
                    onMoodNoteChange = { moodNote = it },
                    onLogCheckIn = {
                        viewModel.logDailyMoodCheckIn(
                            moodLabel = selectedMood,
                            moodScore = selectedMoodScore,
                            energyLevel = selectedEnergyLevel,
                            note = moodNote
                        )
                        moodNote = ""
                    },
                    onDismissFeedback = { viewModel.clearMoodFeedback() },
                    onOpenSentimentDashboard = onNavigateToSentimentDashboard
                )
            }

            // 2. Primary Daily Journaling Composer (Immediate, inviting, AI + Memory + Mood connected)
            item {
                DailyJournalComposerCard(
                    persona = currentPersona,
                    totalXp = totalXp,
                    memoryCount = memories.size,
                    title = composerTitle,
                    onTitleChange = { composerTitle = it },
                    content = composerContent,
                    onContentChange = { composerContent = it },
                    selectedMood = selectedMood,
                    selectedMoodScore = selectedMoodScore,
                    selectedEnergyLevel = selectedEnergyLevel,
                    selectedTags = selectedTags,
                    onToggleTag = { tag ->
                        selectedTags = if (tag in selectedTags) selectedTags - tag else selectedTags + tag
                    },
                    activePromptTitle = activePromptTitle,
                    activePromptText = activePromptText,
                    isFreeWrite = isFreeWrite,
                    onCyclePrompt = {
                        isFreeWrite = false
                        customForgePromptTitle = null
                        customForgePromptText = null
                        activeSourcePromptId = null
                        promptIndex = (promptIndex + 1) % DAILY_GUIDED_PROMPTS.size
                    },
                    onSelectFreeWrite = {
                        isFreeWrite = true
                        customForgePromptTitle = null
                        customForgePromptText = null
                        activeSourcePromptId = null
                    },
                    isSubmitting = dailyJournalState is DailyJournalUiState.ParsingWithGemini,
                    onSubmit = {
                        val tagsCsv = selectedTags.joinToString(", ").ifBlank { "Daily, Reflection" }
                        viewModel.submitDailyThought(
                            title = composerTitle,
                            content = composerContent,
                            moodHint = selectedMood,
                            moodScore = selectedMoodScore,
                            energyLevel = selectedEnergyLevel,
                            moodNote = moodNote,
                            prompt = activePromptTitle,
                            tags = tagsCsv,
                            sourcePromptId = activeSourcePromptId
                        ) {
                            composerTitle = ""
                            composerContent = ""
                            moodNote = ""
                            activeSourcePromptId = null
                        }
                    },
                    onOpenMemoryVault = onNavigateToMemoryVault
                )
            }

            // 3. Immediate Gemini Reflective Insight & Updated Memory Nodes (or Transparent Error Recovery)
            when (val state = dailyJournalState) {
                is DailyJournalUiState.ParsedSuccess -> {
                    item {
                        DailyJournalResultCard(
                            result = state,
                            onSpeakInsight = { text -> viewModel.speakText(text) },
                            onSparInChat = onNavigateToChatWithPrompt,
                            onOpenMemoryVault = onNavigateToMemoryVault,
                            onDismiss = { viewModel.clearDailyJournalResult() }
                        )
                    }
                }
                is DailyJournalUiState.Error -> {
                    item {
                        DailyJournalErrorCard(
                            errorState = state,
                            onRetryGemini = {
                                viewModel.submitDailyThought(
                                    title = state.pendingTitle,
                                    content = state.pendingContent,
                                    moodHint = state.pendingMoodHint,
                                    moodScore = state.pendingMoodScore,
                                    energyLevel = state.pendingEnergyLevel,
                                    moodNote = state.pendingMoodNote,
                                    prompt = state.pendingPrompt,
                                    tags = state.pendingTags,
                                    sourcePromptId = state.pendingSourcePromptId
                                ) {
                                    composerTitle = ""
                                    composerContent = ""
                                    moodNote = ""
                                    activeSourcePromptId = null
                                }
                            },
                            onSaveOffline = {
                                viewModel.saveDailyThoughtOffline(
                                    title = state.pendingTitle,
                                    content = state.pendingContent,
                                    moodHint = state.pendingMoodHint,
                                    moodScore = state.pendingMoodScore,
                                    energyLevel = state.pendingEnergyLevel,
                                    moodNote = state.pendingMoodNote,
                                    prompt = state.pendingPrompt,
                                    tags = state.pendingTags,
                                    sourcePromptId = state.pendingSourcePromptId
                                ) {
                                    composerTitle = ""
                                    composerContent = ""
                                    moodNote = ""
                                    activeSourcePromptId = null
                                }
                            },
                            onDismiss = { viewModel.clearDailyJournalResult() }
                        )
                    }
                }
                else -> Unit
            }

            // 3. Reflection History Header & List/Calendar Switcher
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Reflection History (${entries.size})",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Room DB • Memory Synced",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = if (journalViewMode == "List") MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .clickable { journalViewMode = "List" }
                                .testTag("journal_view_mode_list")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.FormatListBulleted,
                                    contentDescription = "List View",
                                    tint = if (journalViewMode == "List") MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    text = "List",
                                    maxLines = 1,
                                    softWrap = false,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (journalViewMode == "List") MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }

                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = if (journalViewMode == "Calendar") MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .clickable { journalViewMode = "Calendar" }
                                .testTag("journal_view_mode_calendar")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Default.CalendarMonth,
                                    contentDescription = "Calendar View",
                                    tint = if (journalViewMode == "Calendar") MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    text = "Calendar",
                                    maxLines = 1,
                                    softWrap = false,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (journalViewMode == "Calendar") MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }
            }

            // 4. History Content: Calendar or Chronological List
            if (journalViewMode == "Calendar") {
                item {
                    MonthlySentimentCalendarCard(
                        entries = entries,
                        onEntryClick = { entry -> viewModel.speakText(entry.insight) },
                        onAddEntryForDate = { dateMillis ->
                            val dateStr = SimpleDateFormat("MMM d, yyyy", Locale.getDefault()).format(Date(dateMillis))
                            selectedPromptTitle = "Reflection for $dateStr"
                            selectedPromptText = "Reflect on decisions, challenges, and emotional state on $dateStr."
                            showDialog = true
                        }
                    )
                }
            } else if (entries.isEmpty()) {
                item {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f)
                        )
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Icon(
                                Icons.Default.EditNote,
                                contentDescription = null,
                                modifier = Modifier.size(40.dp),
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Spacer(Modifier.height(8.dp))
                            Text(
                                "Your reflection timeline starts above",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                "Write your first daily thought above to receive a Gemini insight and begin populating your companion's Memory & Context graph.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            } else {
                items(entries, key = { it.id }) { entry ->
                    val isSelected = analysisUiState.selectedEntryIds.contains(entry.id)
                    JournalItemCard(
                        entry = entry,
                        isSelectionMode = analysisUiState.isSelectionMode,
                        isSelected = isSelected,
                        onToggleSelect = { analysisViewModel.toggleEntrySelection(entry.id) },
                        onDeepAnalyze = { analysisViewModel.analyzeSingleSavedEntry(entry.id) },
                        onSpeak = { viewModel.speakText(entry.insight) },
                        onDelete = { viewModel.deleteJournalEntry(entry.id) }
                    )
                }
            }

            // 5. Expandable Prompt Forge & Longitudinal Analysis Workbench
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                    )
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 56.dp)
                                .clickable { showDeepTools = !showDeepTools }
                                .padding(horizontal = 16.dp, vertical = 12.dp)
                                .testTag("btn_toggle_deep_journal_tools"),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "AI Prompt Forge & Deep Analysis Tools",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "Dynamic prompts, Genkit synthesis & longitudinal corpus scan",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Icon(
                                imageVector = if (showDeepTools) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                contentDescription = if (showDeepTools) "Collapse deep tools" else "Expand deep tools"
                            )
                        }

                        AnimatedVisibility(visible = showDeepTools) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 12.dp, end = 12.dp, bottom = 14.dp),
                                verticalArrangement = Arrangement.spacedBy(14.dp)
                            ) {
                                DynamicPromptForgeHub(
                                    viewModel = viewModel,
                                    onSelectReflectPrompt = { title, question, _, _, promptId ->
                                        isFreeWrite = false
                                        customForgePromptTitle = title
                                        customForgePromptText = question
                                        activeSourcePromptId = promptId
                                        coroutineScope.launch {
                                            listState.animateScrollToItem(0)
                                        }
                                    },
                                    onNavigateToChatWithPrompt = onNavigateToChatWithPrompt
                                )

                                GenkitPersonaInsightsCard(
                                    viewModel = viewModel,
                                    onNavigateToChatWithPrompt = onNavigateToChatWithPrompt
                                )

                                GeminiJournalReflectiveInsightsCard(
                                    analysisViewModel = analysisViewModel,
                                    persona = currentPersona,
                                    savedEntries = entries,
                                    onNavigateToChatWithPrompt = onNavigateToChatWithPrompt,
                                    onSpeak = { text -> viewModel.speakText(text) }
                                )
                            }
                        }
                    }
                }
            }
        }

        // Quick Add Floating Action Button (preserved for quick modal entry & UI tests)
        FloatingActionButton(
            onClick = {
                selectedPromptTitle = "Free Write & Reflection"
                selectedPromptText = "Reflect freely on your choices, mindset, or recent decisions."
                selectedThoughtExperiment = ""
                selectedActionableHeuristic = ""
                selectedSourcePromptId = null
                showDialog = true
            },
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(24.dp)
                .testTag("add_journal_fab"),
            containerColor = MaterialTheme.colorScheme.primary
        ) {
            Icon(Icons.Default.Add, contentDescription = "New Quick Reflection Entry")
        }

        if (showDialog) {
            NewJournalEntryDialog(
                initialPromptTitle = selectedPromptTitle,
                initialPromptText = selectedPromptText,
                thoughtExperiment = selectedThoughtExperiment,
                actionableHeuristic = selectedActionableHeuristic,
                sourcePromptId = selectedSourcePromptId,
                isAnalyzing = isAnalyzing,
                onDismiss = { showDialog = false },
                onSave = { title, content, prompt, tags, sourceId ->
                    viewModel.submitDailyThought(
                        title = title,
                        content = content,
                        moodHint = selectedMood,
                        moodScore = selectedMoodScore,
                        energyLevel = selectedEnergyLevel,
                        moodNote = moodNote,
                        prompt = prompt,
                        tags = tags,
                        sourcePromptId = sourceId
                    ) {
                        showDialog = false
                    }
                }
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun JournalItemCard(
    entry: JournalEntry,
    isSelectionMode: Boolean = false,
    isSelected: Boolean = false,
    onToggleSelect: () -> Unit = {},
    onDeepAnalyze: () -> Unit = {},
    onSpeak: () -> Unit,
    onDelete: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("journal_item_${entry.id}"),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (isSelected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f) else MaterialTheme.colorScheme.surface
        ),
        border = if (isSelected) BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary) else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (isSelectionMode) {
                        Checkbox(
                            checked = isSelected,
                            onCheckedChange = { onToggleSelect() },
                            modifier = Modifier.testTag("checkbox_entry_${entry.id}")
                        )
                        Spacer(Modifier.width(6.dp))
                    }
                    Column {
                        Text(
                            text = entry.title,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        val dateLabel = remember(entry.timestamp) {
                            SimpleDateFormat("MMM d • h:mm a", Locale.getDefault()).format(Date(entry.timestamp))
                        }
                        Text(
                            text = "$dateLabel • ${entry.prompt}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }

                IconButton(
                    onClick = onDelete,
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(
                        Icons.Default.DeleteOutline,
                        contentDescription = "Delete Entry",
                        tint = MaterialTheme.colorScheme.error
                    )
                }
            }

            Spacer(Modifier.height(8.dp))

            Text(
                text = entry.content,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface
            )

            Spacer(Modifier.height(12.dp))

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer
                ) {
                    Text(
                        text = "Mood: ${entry.sentiment}",
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                }

                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.tertiaryContainer
                ) {
                    Text(
                        text = "Pattern: ${entry.cognitivePattern}",
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onTertiaryContainer
                    )
                }
            }

            if (entry.insight.isNotBlank()) {
                Spacer(Modifier.height(12.dp))
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Default.AutoAwesome,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = entry.insight,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f),
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                        IconButton(
                            onClick = onSpeak,
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(
                                Icons.AutoMirrored.Filled.VolumeUp,
                                contentDescription = "Speak Insight",
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedButton(
                    onClick = onDeepAnalyze,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("deep_analyze_button_${entry.id}"),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                ) {
                    Icon(
                        Icons.Default.AutoAwesome,
                        contentDescription = null,
                        modifier = Modifier.size(14.dp),
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Spacer(Modifier.width(4.dp))
                    Text("Deep AI Insight", fontSize = 11.sp, color = MaterialTheme.colorScheme.primary)
                }
            }
        }
    }
}

@Composable
fun NewJournalEntryDialog(
    initialPromptTitle: String,
    initialPromptText: String,
    thoughtExperiment: String = "",
    actionableHeuristic: String = "",
    sourcePromptId: Int? = null,
    isAnalyzing: Boolean,
    onDismiss: () -> Unit,
    onSave: (title: String, content: String, prompt: String, tags: String, sourcePromptId: Int?) -> Unit
) {
    var title by remember { mutableStateOf(if (initialPromptTitle != "Free Write & Reflection") initialPromptTitle else "") }
    var content by remember { mutableStateOf("") }
    var tags by remember { mutableStateOf("Personal, Decision") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Record Reflection Entry", fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.5f)
                ) {
                    Column(modifier = Modifier.padding(10.dp)) {
                        Text(
                            text = "Prompt: $initialPromptTitle",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onTertiaryContainer
                        )
                        Text(
                            text = initialPromptText,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onTertiaryContainer.copy(alpha = 0.9f)
                        )
                    }
                }

                if (thoughtExperiment.isNotBlank()) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.35f)
                    ) {
                        Column(modifier = Modifier.padding(10.dp)) {
                            Text(
                                text = "2-Min Mental Simulation:",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.secondary
                            )
                            Spacer(Modifier.height(3.dp))
                            Text(
                                text = thoughtExperiment,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                        }
                    }
                }

                if (actionableHeuristic.isNotBlank()) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
                    ) {
                        Column(modifier = Modifier.padding(10.dp)) {
                            Text(
                                text = "Decision Rule / Heuristic:",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Spacer(Modifier.height(3.dp))
                            Text(
                                text = actionableHeuristic,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                    }
                }

                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Title / Decision Focus (optional)") },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("entry_title_input"),
                    singleLine = true
                )

                OutlinedTextField(
                    value = content,
                    onValueChange = { content = it },
                    label = { Text("Write your thoughts & reasoning...") },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(150.dp)
                        .testTag("entry_content_input")
                )

                OutlinedTextField(
                    value = tags,
                    onValueChange = { tags = it },
                    label = { Text("Tags (e.g. Career, Finance, Personal)") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )

                if (isAnalyzing) {
                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            "Gemini is reflecting & updating memory...",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (content.isNotBlank()) {
                        onSave(title, content, initialPromptTitle, tags, sourcePromptId)
                    }
                },
                enabled = !isAnalyzing && content.isNotBlank(),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("save_entry_button")
            ) {
                Text("Analyze & Evolve")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                enabled = !isAnalyzing,
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text("Cancel")
            }
        }
    )
}
