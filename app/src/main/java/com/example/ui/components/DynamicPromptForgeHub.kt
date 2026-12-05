package com.example.ui.components

import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CheckCircleOutline
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Divider
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.database.DynamicPromptEntity
import com.example.data.database.PersonaState
import com.example.ui.PersonaViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Dynamic Prompt Forge Hub
 * Integrates evolving cognitive prompts with longitudinal pattern memory,
 * multi-lens focus filters, depth progression, alternative angle reframing,
 * and seamless reflection tracking.
 */
@Composable
fun DynamicPromptForgeHub(
    viewModel: PersonaViewModel,
    onSelectReflectPrompt: (
        title: String,
        question: String,
        thoughtExperiment: String,
        actionableHeuristic: String,
        promptId: Int
    ) -> Unit,
    onNavigateToChatWithPrompt: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val personaState by viewModel.personaState.collectAsState()
    val activePrompts by viewModel.activeDynamicPrompts.collectAsState()
    val bookmarkedPrompts by viewModel.bookmarkedDynamicPrompts.collectAsState()
    val completedPrompts by viewModel.completedDynamicPrompts.collectAsState()
    val isForging by viewModel.isForgingPrompts.collectAsState()
    val focusMode by viewModel.promptFocusMode.collectAsState()
    val depthTier by viewModel.promptDepthTier.collectAsState()
    val reframingPromptId by viewModel.reframingPromptId.collectAsState()

    var selectedTab by remember { mutableIntStateOf(0) } // 0: Active, 1: Focus Queue, 2: Completed
    var showFilterSheet by remember { mutableStateOf(false) }

    val currentPersona = personaState ?: PersonaState()

    Card(
        modifier = modifier
            .fillMaxWidth()
            .testTag("dynamic_prompt_forge_hub"),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.95f)
        ),
        shape = RoundedCornerShape(22.dp)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            // Header: AI Persona Double & Forge Identity
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .size(42.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Psychology,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(24.dp)
                        )
                    }

                    Spacer(Modifier.width(10.dp))

                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "Dynamic Prompt Forge",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                            Spacer(Modifier.width(6.dp))
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.15f)
                            ) {
                                Text(
                                    text = currentPersona.evolutionStage,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }
                        Text(
                            text = "Second Persona Cognitive Evolution Engine",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f)
                        )
                    }
                }

                IconButton(
                    onClick = { showFilterSheet = !showFilterSheet },
                    modifier = Modifier.testTag("toggle_prompt_filters_btn")
                ) {
                    Icon(
                        imageVector = Icons.Default.Tune,
                        contentDescription = "Filter Cognitive Lenses",
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
            }

            Spacer(Modifier.height(10.dp))

            Text(
                text = "Prompts continuously evolve based on your journal patterns, active biases, and decision trade-offs to stimulate deep inquiry and definitive action.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.9f)
            )

            // Optional Filter & Lens Panel
            AnimatedVisibility(visible = showFilterSheet) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 10.dp)
                        .background(
                            MaterialTheme.colorScheme.surface.copy(alpha = 0.5f),
                            RoundedCornerShape(14.dp)
                        )
                        .padding(12.dp)
                ) {
                    Text(
                        text = "Select Cognitive Lens / Mode:",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Spacer(Modifier.height(6.dp))

                    val modes = listOf(
                        "ALL" to "🌐 All Spectrum",
                        "DECISION_PREMORTEM" to "⚖️ Pre-Mortem & Regret",
                        "BIAS_AUDIT" to "🔍 Blind-Spot Audit",
                        "VALUE_DISSONANCE" to "🧭 Values Dissonance",
                        "CONTRARIAN" to "⚔️ Contrarian Mirror",
                        "INTUITION_WILDCARD" to "⚡ Intuition Wildcard"
                    )

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        modes.forEach { (key, label) ->
                            val isSelected = focusMode == key
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface,
                                modifier = Modifier.clickable { viewModel.setPromptFocusMode(key) }
                            ) {
                                Text(
                                    text = label,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                    color = if (isSelected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(10.dp))

                    Text(
                        text = "Depth Tier Progression:",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Spacer(Modifier.height(6.dp))

                    val tiers = listOf(
                        "ALL" to "All Depths",
                        "LEVEL_1" to "Level 1: Calibration",
                        "LEVEL_2" to "Level 2: Friction Audit",
                        "LEVEL_3" to "Level 3: Deep Crucible"
                    )

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        tiers.forEach { (key, label) ->
                            val isSelected = depthTier == key
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface,
                                modifier = Modifier.clickable { viewModel.setPromptDepthTier(key) }
                            ) {
                                Text(
                                    text = label,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                    color = if (isSelected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(12.dp))

            // Action: Forge Dynamic Prompts Button
            Button(
                onClick = { viewModel.forgeDynamicPrompts() },
                enabled = !isForging,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("forge_dynamic_prompts_button"),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary
                ),
                shape = RoundedCornerShape(14.dp)
            ) {
                if (isForging) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        color = MaterialTheme.colorScheme.onPrimary,
                        strokeWidth = 2.dp
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "Synthesizing Patterns & Forging Prompts...",
                        style = MaterialTheme.typography.labelLarge
                    )
                } else {
                    Icon(
                        imageVector = Icons.Default.AutoAwesome,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "Forge Evolving Prompts with Gemini",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            Spacer(Modifier.height(14.dp))

            // Sub-Tabs: Active, Focus Queue, Completed
            TabRow(
                selectedTabIndex = selectedTab,
                containerColor = Color.Transparent,
                divider = {}
            ) {
                Tab(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    text = {
                        Text(
                            text = "Active (${activePrompts.size})",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (selectedTab == 0) FontWeight.Bold else FontWeight.Normal
                        )
                    }
                )
                Tab(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    text = {
                        Text(
                            text = "Focus Queue (${bookmarkedPrompts.size})",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (selectedTab == 1) FontWeight.Bold else FontWeight.Normal
                        )
                    }
                )
                Tab(
                    selected = selectedTab == 2,
                    onClick = { selectedTab = 2 },
                    text = {
                        Text(
                            text = "Reflected (${completedPrompts.size})",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (selectedTab == 2) FontWeight.Bold else FontWeight.Normal
                        )
                    }
                )
            }

            Spacer(Modifier.height(10.dp))

            // Display Prompts based on active sub-tab
            when (selectedTab) {
                0 -> {
                    // Active Prompts
                    if (activePrompts.isEmpty()) {
                        PromptEmptyState(
                            message = "No active prompts forged yet. Tap 'Forge Evolving Prompts' to synthesize from your journal history.",
                            actionLabel = "Forge Prompts Now",
                            onAction = { viewModel.forgeDynamicPrompts() }
                        )
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            activePrompts.forEach { prompt ->
                                EvolvingPromptCard(
                                    prompt = prompt,
                                    isReframing = reframingPromptId == prompt.id,
                                    onSelectReflect = {
                                        onSelectReflectPrompt(
                                            prompt.title,
                                            prompt.promptQuestion,
                                            prompt.thoughtExperiment,
                                            prompt.actionableHeuristic,
                                            prompt.id
                                        )
                                    },
                                    onToggleBookmark = {
                                        viewModel.togglePromptBookmark(prompt.id, !prompt.isBookmarked)
                                        Toast.makeText(
                                            context,
                                            if (!prompt.isBookmarked) "Added to Focus Queue" else "Removed from Focus Queue",
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    },
                                    onSparInChat = {
                                        val sparText = "I want to spar on this dynamic prompt:\n\"${prompt.title}\"\nQuestion: ${prompt.promptQuestion}\nThought Experiment: ${prompt.thoughtExperiment}\nChallenge my assumptions."
                                        onNavigateToChatWithPrompt(sparText)
                                    },
                                    onAddGrowthStrategy = {
                                        viewModel.convertDynamicPromptToGrowthStrategy(prompt)
                                        Toast.makeText(context, "Added to Actionable Growth Strategies!", Toast.LENGTH_SHORT).show()
                                    },
                                    onSpeak = {
                                        val spokenText = "${prompt.title}. ${prompt.promptQuestion}. Thought experiment: ${prompt.thoughtExperiment}"
                                        viewModel.speakText(spokenText)
                                    },
                                    onReframeAngle = { angleKey ->
                                        viewModel.reframeDynamicPrompt(prompt.id, angleKey) { result ->
                                            Toast.makeText(context, "Reframed: ${result.reframeTitle}", Toast.LENGTH_SHORT).show()
                                        }
                                    },
                                    onDelete = { viewModel.deleteDynamicPrompt(prompt.id) }
                                )
                            }
                        }
                    }
                }
                1 -> {
                    // Bookmarked Focus Queue
                    if (bookmarkedPrompts.isEmpty()) {
                        PromptEmptyState(
                            message = "Your Focus Queue is empty. Bookmark deep inquiries from the Active tab to preserve them for high-focus reflection sessions.",
                            actionLabel = "Go to Active Prompts",
                            onAction = { selectedTab = 0 }
                        )
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            bookmarkedPrompts.forEach { prompt ->
                                EvolvingPromptCard(
                                    prompt = prompt,
                                    isReframing = reframingPromptId == prompt.id,
                                    onSelectReflect = {
                                        onSelectReflectPrompt(
                                            prompt.title,
                                            prompt.promptQuestion,
                                            prompt.thoughtExperiment,
                                            prompt.actionableHeuristic,
                                            prompt.id
                                        )
                                    },
                                    onToggleBookmark = {
                                        viewModel.togglePromptBookmark(prompt.id, !prompt.isBookmarked)
                                    },
                                    onSparInChat = {
                                        val sparText = "Let's spar on this prompt from my Focus Queue: \"${prompt.title}\"\n${prompt.promptQuestion}"
                                        onNavigateToChatWithPrompt(sparText)
                                    },
                                    onAddGrowthStrategy = {
                                        viewModel.convertDynamicPromptToGrowthStrategy(prompt)
                                        Toast.makeText(context, "Added to Growth Strategies!", Toast.LENGTH_SHORT).show()
                                    },
                                    onSpeak = {
                                        viewModel.speakText("${prompt.title}. ${prompt.promptQuestion}")
                                    },
                                    onReframeAngle = { angleKey ->
                                        viewModel.reframeDynamicPrompt(prompt.id, angleKey)
                                    },
                                    onDelete = { viewModel.deleteDynamicPrompt(prompt.id) }
                                )
                            }
                        }
                    }
                }
                2 -> {
                    // Completed Reflections
                    if (completedPrompts.isEmpty()) {
                        PromptEmptyState(
                            message = "No completed reflections yet. When you reflect & record from an active prompt, it archives here with your response history.",
                            actionLabel = "Browse Active Prompts",
                            onAction = { selectedTab = 0 }
                        )
                    } else {
                        val sdf = SimpleDateFormat("MMM dd, yyyy", Locale.getDefault())
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            completedPrompts.forEach { prompt ->
                                Card(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(14.dp),
                                    colors = CardDefaults.cardColors(
                                        containerColor = MaterialTheme.colorScheme.surface
                                    )
                                ) {
                                    Column(modifier = Modifier.padding(14.dp)) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                Icon(
                                                    imageVector = Icons.Default.CheckCircle,
                                                    contentDescription = null,
                                                    tint = MaterialTheme.colorScheme.primary,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                                Spacer(Modifier.width(6.dp))
                                                Text(
                                                    text = prompt.category,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.primary,
                                                    fontWeight = FontWeight.Bold
                                                )
                                            }

                                            prompt.respondedAt?.let {
                                                Text(
                                                    text = "Reflected: ${sdf.format(Date(it))}",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                        }

                                        Spacer(Modifier.height(6.dp))

                                        Text(
                                            text = prompt.title,
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.Bold
                                        )

                                        Spacer(Modifier.height(4.dp))

                                        Text(
                                            text = prompt.promptQuestion,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Individual Evolving Dynamic Prompt Card
 */
@Composable
fun EvolvingPromptCard(
    prompt: DynamicPromptEntity,
    isReframing: Boolean,
    onSelectReflect: () -> Unit,
    onToggleBookmark: () -> Unit,
    onSparInChat: () -> Unit,
    onAddGrowthStrategy: () -> Unit,
    onSpeak: () -> Unit,
    onReframeAngle: (String) -> Unit,
    onDelete: () -> Unit
) {
    var expandedThoughtExperiment by remember { mutableStateOf(false) }
    var expandedHeuristic by remember { mutableStateOf(false) }
    var showReframeMenu by remember { mutableStateOf(false) }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .animateContentSize()
            .testTag("dynamic_prompt_card_${prompt.id}"),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            // Category, Depth, Framework pills and Action Icons
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    // Category Chip
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = MaterialTheme.colorScheme.tertiaryContainer
                    ) {
                        Text(
                            text = prompt.category,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onTertiaryContainer
                        )
                    }

                    // Depth Tier Chip
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f)
                    ) {
                        Text(
                            text = prompt.depthTier.substringBefore(":"),
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                    }

                    // Framework Pill
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.8f)
                    ) {
                        Text(
                            text = prompt.suggestedFramework,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = onSpeak,
                        modifier = Modifier.size(30.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.VolumeUp,
                            contentDescription = "Read Prompt Aloud",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                    }

                    IconButton(
                        onClick = onToggleBookmark,
                        modifier = Modifier.size(30.dp)
                    ) {
                        Icon(
                            imageVector = if (prompt.isBookmarked) Icons.Default.Bookmark else Icons.Default.BookmarkBorder,
                            contentDescription = if (prompt.isBookmarked) "Bookmarked" else "Bookmark",
                            tint = if (prompt.isBookmarked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            Spacer(Modifier.height(8.dp))

            // Title
            Text(
                text = prompt.title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )

            Spacer(Modifier.height(6.dp))

            // Penetrating Question
            Text(
                text = prompt.promptQuestion,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                lineHeight = 20.sp
            )

            // Alternative Angle Note if previously reframed
            if (prompt.alternativeAngleNote.isNotBlank()) {
                Spacer(Modifier.height(6.dp))
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.08f)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = prompt.alternativeAngleNote,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }

            Spacer(Modifier.height(8.dp))

            // Context Rationale: Why AI Persona Forged This
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
            ) {
                Row(
                    modifier = Modifier.padding(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.AutoAwesome,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "Why Forged: ${prompt.contextRationale}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Spacer(Modifier.height(8.dp))

            // Collapsible 2-Minute Thought Experiment
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.25f),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expandedThoughtExperiment = !expandedThoughtExperiment }
            ) {
                Column(modifier = Modifier.padding(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Default.Psychology,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.secondary,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = "2-Minute Thought Experiment",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                        }
                        Icon(
                            imageVector = if (expandedThoughtExperiment) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.size(18.dp)
                        )
                    }

                    if (expandedThoughtExperiment) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = prompt.thoughtExperiment,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            lineHeight = 18.sp
                        )
                    }
                }
            }

            Spacer(Modifier.height(6.dp))

            // Collapsible Actionable Decision Heuristic
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.25f),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expandedHeuristic = !expandedHeuristic }
            ) {
                Column(modifier = Modifier.padding(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Default.Lightbulb,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.tertiary,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = "Actionable Decision Rule / Next Step",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onTertiaryContainer
                            )
                        }
                        Icon(
                            imageVector = if (expandedHeuristic) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.tertiary,
                            modifier = Modifier.size(18.dp)
                        )
                    }

                    if (expandedHeuristic) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = prompt.actionableHeuristic,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onTertiaryContainer,
                            lineHeight = 18.sp
                        )
                    }
                }
            }

            Spacer(Modifier.height(10.dp))

            // Action Buttons Row: Reflect & Record + Spar + Alternative Angle
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Primary Action: Reflect & Record
                Button(
                    onClick = onSelectReflect,
                    modifier = Modifier.weight(1.3f),
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.EditNote,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text("Reflect & Record", style = MaterialTheme.typography.labelMedium)
                }

                // Spar in Sounding Board Chat
                OutlinedButton(
                    onClick = onSparInChat,
                    modifier = Modifier.weight(0.9f),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Chat,
                        contentDescription = null,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text("Spar", style = MaterialTheme.typography.labelMedium)
                }

                // Alternative Angles Dropdown Menu
                Box {
                    OutlinedButton(
                        onClick = { showReframeMenu = true },
                        enabled = !isReframing,
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        if (isReframing) {
                            CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(
                                imageVector = Icons.Default.Refresh,
                                contentDescription = "Alternative Angles",
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text("Angle", style = MaterialTheme.typography.labelMedium)
                        }
                    }

                    DropdownMenu(
                        expanded = showReframeMenu,
                        onDismissRequest = { showReframeMenu = false }
                    ) {
                        DropdownMenuItem(
                            text = { Text("Invert Question (Inversion Model)") },
                            onClick = {
                                showReframeMenu = false
                                onReframeAngle("INVERSION")
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Visceral Gut Check (Intuition)") },
                            onClick = {
                                showReframeMenu = false
                                onReframeAngle("INTUITION_GUT")
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("10x Stakes (Crucible Max)") },
                            onClick = {
                                showReframeMenu = false
                                onReframeAngle("CRUCIBLE_MAX")
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("First Principles Deconstruction") },
                            onClick = {
                                showReframeMenu = false
                                onReframeAngle("FIRST_PRINCIPLES")
                            }
                        )
                    }
                }
            }

            // Secondary Quick Actions: Convert to Strategy or Dismiss
            Spacer(Modifier.height(4.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(
                    onClick = onAddGrowthStrategy,
                    modifier = Modifier.padding(0.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Lightbulb,
                        contentDescription = null,
                        modifier = Modifier.size(14.dp),
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = "Add to Growth Strategies",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }

                IconButton(
                    onClick = onDelete,
                    modifier = Modifier.size(26.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.DeleteOutline,
                        contentDescription = "Dismiss Prompt",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun PromptEmptyState(
    message: String,
    actionLabel: String,
    onAction: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(
                imageVector = Icons.Default.Psychology,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.6f),
                modifier = Modifier.size(36.dp)
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp)
            )
            Spacer(Modifier.height(12.dp))
            Button(
                onClick = onAction,
                shape = RoundedCornerShape(10.dp)
            ) {
                Text(actionLabel, style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}
