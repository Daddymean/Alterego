package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Event
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.database.PersonaMemoryDigestEntity
import com.example.data.database.PersonaMemoryEntity
import com.example.data.memory.MemoryCategories
import com.example.ui.MemorySynthesisUiState
import com.example.ui.PersonaViewModel
import kotlin.math.roundToInt

@Composable
fun MemoryVaultScreen(
    viewModel: PersonaViewModel,
    modifier: Modifier = Modifier
) {
    val memories by viewModel.personaMemories.collectAsState()
    val digest by viewModel.memoryDigest.collectAsState()
    val uiState by viewModel.memoryUiState.collectAsState()

    MemoryContextTabContent(
        memories = memories,
        digest = digest,
        uiState = uiState,
        onSynthesize = { viewModel.synthesizeMemoryContext() },
        onAddMemory = { category, title, summary, keywords, importance, isPinned ->
            viewModel.addManualMemory(category, title, summary, keywords, importance, isPinned)
        },
        onTogglePin = { id, isPinned -> viewModel.toggleMemoryPin(id, isPinned) },
        onDeleteMemory = { id -> viewModel.deleteMemory(id) },
        onClearAllMemories = { viewModel.clearAllMemories() },
        onDismissStatus = { viewModel.clearMemoryUiState() },
        modifier = modifier.fillMaxSize()
    )
}

@Composable
fun MemoryContextTabContent(
    memories: List<PersonaMemoryEntity>,
    digest: PersonaMemoryDigestEntity?,
    uiState: MemorySynthesisUiState,
    onSynthesize: () -> Unit,
    onAddMemory: (category: String, title: String, summary: String, keywords: String, importance: Int, isPinned: Boolean) -> Unit,
    onTogglePin: (id: Int, isPinned: Boolean) -> Unit,
    onDeleteMemory: (id: Int) -> Unit,
    onClearAllMemories: () -> Unit,
    onDismissStatus: () -> Unit,
    modifier: Modifier = Modifier
) {
    var searchQuery by remember { mutableStateOf("") }
    var selectedCategory by remember { mutableStateOf("ALL") }
    var showAddDialog by remember { mutableStateOf(false) }

    val filteredMemories = remember(memories, searchQuery, selectedCategory) {
        memories.filter { mem ->
            val categoryMatch = selectedCategory == "ALL" || mem.category == selectedCategory
            val q = searchQuery.trim().lowercase()
            val queryMatch = q.isEmpty() ||
                mem.title.lowercase().contains(q) ||
                mem.summary.lowercase().contains(q) ||
                mem.keywords.lowercase().contains(q)
            categoryMatch && queryMatch
        }
    }

    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            MemoryDigestSummaryCard(
                memoryCount = memories.size,
                digest = digest,
                uiState = uiState,
                onSynthesize = onSynthesize,
                onDismissStatus = onDismissStatus
            )
        }

        item {
            MemoryControlsBar(
                searchQuery = searchQuery,
                onSearchChange = { searchQuery = it },
                selectedCategory = selectedCategory,
                onSelectCategory = { selectedCategory = it },
                memories = memories,
                onOpenAddDialog = { showAddDialog = true },
                onClearAll = onClearAllMemories
            )
        }

        if (filteredMemories.isEmpty()) {
            item {
                EmptyMemoryStateCard(
                    hasAnyMemories = memories.isNotEmpty(),
                    onOpenAddDialog = { showAddDialog = true }
                )
            }
        } else {
            items(filteredMemories, key = { it.id }) { memory ->
                MemoryNodeCard(
                    memory = memory,
                    onTogglePin = { onTogglePin(memory.id, !memory.isPinned) },
                    onDelete = { onDeleteMemory(memory.id) }
                )
            }
        }
    }

    if (showAddDialog) {
        AddMemoryDialog(
            onDismiss = { showAddDialog = false },
            onSave = { category, title, summary, keywords, importance, isPinned ->
                onAddMemory(category, title, summary, keywords, importance, isPinned)
                showAddDialog = false
            }
        )
    }
}

@Composable
fun MemoryContextInlineSection(
    memories: List<PersonaMemoryEntity>,
    digest: PersonaMemoryDigestEntity?,
    uiState: MemorySynthesisUiState,
    onSynthesize: () -> Unit,
    onAddMemory: (category: String, title: String, summary: String, keywords: String, importance: Int, isPinned: Boolean) -> Unit,
    onTogglePin: (id: Int, isPinned: Boolean) -> Unit,
    onDeleteMemory: (id: Int) -> Unit,
    onClearAllMemories: () -> Unit,
    onDismissStatus: () -> Unit,
    modifier: Modifier = Modifier
) {
    var searchQuery by remember { mutableStateOf("") }
    var selectedCategory by remember { mutableStateOf("ALL") }
    var showAddDialog by remember { mutableStateOf(false) }

    val filteredMemories = remember(memories, searchQuery, selectedCategory) {
        memories.filter { mem ->
            val categoryMatch = selectedCategory == "ALL" || mem.category == selectedCategory
            val q = searchQuery.trim().lowercase()
            val queryMatch = q.isEmpty() ||
                mem.title.lowercase().contains(q) ||
                mem.summary.lowercase().contains(q) ||
                mem.keywords.lowercase().contains(q)
            categoryMatch && queryMatch
        }
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        MemoryDigestSummaryCard(
            memoryCount = memories.size,
            digest = digest,
            uiState = uiState,
            onSynthesize = onSynthesize,
            onDismissStatus = onDismissStatus
        )

        MemoryControlsBar(
            searchQuery = searchQuery,
            onSearchChange = { searchQuery = it },
            selectedCategory = selectedCategory,
            onSelectCategory = { selectedCategory = it },
            memories = memories,
            onOpenAddDialog = { showAddDialog = true },
            onClearAll = onClearAllMemories
        )

        if (filteredMemories.isEmpty()) {
            EmptyMemoryStateCard(
                hasAnyMemories = memories.isNotEmpty(),
                onOpenAddDialog = { showAddDialog = true }
            )
        } else {
            filteredMemories.forEach { memory ->
                MemoryNodeCard(
                    memory = memory,
                    onTogglePin = { onTogglePin(memory.id, !memory.isPinned) },
                    onDelete = { onDeleteMemory(memory.id) }
                )
            }
        }
    }

    if (showAddDialog) {
        AddMemoryDialog(
            onDismiss = { showAddDialog = false },
            onSave = { category, title, summary, keywords, importance, isPinned ->
                onAddMemory(category, title, summary, keywords, importance, isPinned)
                showAddDialog = false
            }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MemoryDigestSummaryCard(
    memoryCount: Int,
    digest: PersonaMemoryDigestEntity?,
    uiState: MemorySynthesisUiState,
    onSynthesize: () -> Unit,
    onDismissStatus: () -> Unit
) {
    val isSynthesizing = uiState is MemorySynthesisUiState.Synthesizing

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("memory_digest_card"),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.25f))
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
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
                        Icons.Default.Memory,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Column {
                        Text(
                            text = "Cross-Conversation Memory Graph",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "$memoryCount stored context nodes",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Button(
                    onClick = onSynthesize,
                    enabled = !isSynthesizing,
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("btn_synthesize_memory")
                ) {
                    if (isSynthesizing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                    } else {
                        Icon(
                            Icons.Default.AutoAwesome,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = if (isSynthesizing) "Synthesizing..." else "Synthesize",
                        style = MaterialTheme.typography.labelLarge
                    )
                }
            }

            Text(
                text = digest?.narrativeSummary?.takeIf { it.isNotBlank() }
                    ?: "As you chat and journal, your companion distills key life events, preferences, and breakthroughs into this active narrative memory.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface
            )

            val themes = digest?.activeThemes
                ?.split(",")
                ?.map { it.trim() }
                ?.filter { it.isNotBlank() }
                .orEmpty()

            if (themes.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    themes.forEach { theme ->
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.primaryContainer
                        ) {
                            Text(
                                text = theme,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }
                }
            }

            when (uiState) {
                is MemorySynthesisUiState.Success -> {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = uiState.message,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(
                                onClick = onDismissStatus,
                                modifier = Modifier.size(48.dp)
                            ) {
                                Icon(Icons.Default.Close, contentDescription = "Dismiss message", modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }
                is MemorySynthesisUiState.Error -> {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.errorContainer
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = uiState.message,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(
                                onClick = onDismissStatus,
                                modifier = Modifier.size(48.dp)
                            ) {
                                Icon(Icons.Default.Close, contentDescription = "Dismiss error", modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }
                else -> Unit
            }
        }
    }
}

@Composable
private fun MemoryControlsBar(
    searchQuery: String,
    onSearchChange: (String) -> Unit,
    selectedCategory: String,
    onSelectCategory: (String) -> Unit,
    memories: List<PersonaMemoryEntity>,
    onOpenAddDialog: () -> Unit,
    onClearAll: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = onSearchChange,
                placeholder = { Text("Search memories & keywords...") },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .weight(1f)
                    .testTag("memory_search_input")
            )

            OutlinedButton(
                onClick = onOpenAddDialog,
                shape = RoundedCornerShape(14.dp),
                contentPadding = PaddingValues(horizontal = 12.dp),
                modifier = Modifier
                    .height(52.dp)
                    .testTag("btn_add_memory")
            ) {
                Icon(Icons.Default.Add, contentDescription = "Add memory", modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text("Add")
            }
        }

        val filters = listOf(
            "ALL" to "All (${memories.size})",
            MemoryCategories.LIFE_EVENT to "Life Events (${memories.count { it.category == MemoryCategories.LIFE_EVENT }})",
            MemoryCategories.STATED_PREFERENCE to "Preferences (${memories.count { it.category == MemoryCategories.STATED_PREFERENCE }})",
            MemoryCategories.PAST_INTERACTION to "Interactions (${memories.count { it.category == MemoryCategories.PAST_INTERACTION }})",
            MemoryCategories.SYNTHESIZED_BELIEF to "Insights (${memories.count { it.category == MemoryCategories.SYNTHESIZED_BELIEF }})"
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            filters.forEach { (key, label) ->
                FilterChip(
                    selected = selectedCategory == key,
                    onClick = { onSelectCategory(key) },
                    label = { Text(label, style = MaterialTheme.typography.labelSmall) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.primaryContainer
                    ),
                    modifier = Modifier.testTag("memory_filter_$key")
                )
            }

            if (memories.isNotEmpty()) {
                TextButton(
                    onClick = onClearAll,
                    modifier = Modifier.height(48.dp)
                ) {
                    Text(
                        text = "Clear All",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        }
    }
}

@Composable
private fun EmptyMemoryStateCard(
    hasAnyMemories: Boolean,
    onOpenAddDialog: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                Icons.Default.Memory,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(32.dp)
            )
            Text(
                text = if (hasAnyMemories) "No matching memories" else "No memories stored yet",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = if (hasAnyMemories) {
                    "Try clearing your search filter or switching categories."
                } else {
                    "Add a stated preference, upcoming milestone, or spar with your persona to populate durable long-term context."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            OutlinedButton(
                onClick = onOpenAddDialog,
                modifier = Modifier.height(48.dp),
                shape = RoundedCornerShape(12.dp)
            ) {
                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Add Context Node")
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MemoryNodeCard(
    memory: PersonaMemoryEntity,
    onTogglePin: () -> Unit,
    onDelete: () -> Unit
) {
    val categoryIcon = when (memory.category) {
        MemoryCategories.LIFE_EVENT -> Icons.Default.Event
        MemoryCategories.STATED_PREFERENCE -> Icons.Default.Favorite
        MemoryCategories.SYNTHESIZED_BELIEF -> Icons.Default.AutoAwesome
        else -> Icons.Default.Forum
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("memory_card_${memory.id}"),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (memory.isPinned) {
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.28f)
            } else {
                MaterialTheme.colorScheme.surfaceContainer
            }
        ),
        border = BorderStroke(
            width = if (memory.isPinned) 1.5.dp else 1.dp,
            color = if (memory.isPinned) {
                MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
            } else {
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
            }
        )
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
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
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                categoryIcon,
                                contentDescription = null,
                                modifier = Modifier.size(13.dp),
                                tint = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                            Text(
                                text = MemoryCategories.labelFor(memory.category),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                        }
                    }

                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHighest
                    ) {
                        Text(
                            text = "Imp ${memory.importanceScore}/10",
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 4.dp)
                        )
                    }

                    if (memory.recallCount > 0) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.tertiaryContainer
                        ) {
                            Text(
                                text = "Recalled ${memory.recallCount}x",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onTertiaryContainer,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 4.dp)
                            )
                        }
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = onTogglePin,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("btn_pin_memory_${memory.id}")
                    ) {
                        Icon(
                            imageVector = if (memory.isPinned) Icons.Filled.PushPin else Icons.Outlined.PushPin,
                            contentDescription = if (memory.isPinned) "Unpin memory" else "Pin memory",
                            tint = if (memory.isPinned) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    IconButton(
                        onClick = onDelete,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("btn_delete_memory_${memory.id}")
                    ) {
                        Icon(
                            Icons.Default.DeleteOutline,
                            contentDescription = "Delete memory",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            Text(
                text = memory.title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )

            Text(
                text = memory.summary,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            val kwList = memory.keywords
                .split(",")
                .map { it.trim() }
                .filter { it.isNotBlank() }
                .take(4)

            if (kwList.isNotEmpty() || memory.emotionalValence.isNotBlank()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (memory.emotionalValence.isNotBlank()) {
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
                        ) {
                            Text(
                                text = memory.emotionalValence,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                            )
                        }
                    }
                    kwList.forEach { kw ->
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant
                        ) {
                            Text(
                                text = "#$kw",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AddMemoryDialog(
    onDismiss: () -> Unit,
    onSave: (category: String, title: String, summary: String, keywords: String, importance: Int, isPinned: Boolean) -> Unit
) {
    var selectedCategory by remember { mutableStateOf(MemoryCategories.STATED_PREFERENCE) }
    var title by remember { mutableStateOf("") }
    var summary by remember { mutableStateOf("") }
    var keywords by remember { mutableStateOf("") }
    var importance by remember { mutableFloatStateOf(8f) }
    var isPinned by remember { mutableStateOf(true) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = "Add Long-Term Context",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Store a life milestone, stated preference, or boundary for ongoing personalization (PII auto-scrubbed).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf(
                        MemoryCategories.STATED_PREFERENCE to "Preference",
                        MemoryCategories.LIFE_EVENT to "Life Event",
                        MemoryCategories.PAST_INTERACTION to "Context"
                    ).forEach { (key, label) ->
                        FilterChip(
                            selected = selectedCategory == key,
                            onClick = { selectedCategory = key },
                            label = { Text(label, style = MaterialTheme.typography.labelSmall) }
                        )
                    }
                }

                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Anchor Title") },
                    placeholder = { Text("e.g., Preparing for product lead transition") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("dialog_memory_title")
                )

                OutlinedTextField(
                    value = summary,
                    onValueChange = { summary = it },
                    label = { Text("Context Detail") },
                    placeholder = { Text("What should your companion remember?") },
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("dialog_memory_summary")
                )

                OutlinedTextField(
                    value = keywords,
                    onValueChange = { keywords = it },
                    label = { Text("Keywords (comma-separated)") },
                    placeholder = { Text("career, leadership, clarity") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Column {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Importance", style = MaterialTheme.typography.labelMedium)
                        Text("${importance.roundToInt()}/10", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                    }
                    Slider(
                        value = importance,
                        onValueChange = { importance = it },
                        valueRange = 1f..10f,
                        steps = 8
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Bookmark, contentDescription = null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(6.dp))
                        Text("Pin for priority recall", style = MaterialTheme.typography.labelMedium)
                    }
                    Switch(checked = isPinned, onCheckedChange = { isPinned = it })
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onSave(selectedCategory, title, summary, keywords, importance.roundToInt(), isPinned)
                },
                enabled = title.isNotBlank() && summary.isNotBlank(),
                modifier = Modifier
                    .height(48.dp)
                    .testTag("dialog_save_memory")
            ) {
                Text("Save Memory")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.height(48.dp)
            ) {
                Text("Cancel")
            }
        }
    )
}
