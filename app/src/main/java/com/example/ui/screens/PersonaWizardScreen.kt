package com.example.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.LocalFireDepartment
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.RocketLaunch
import androidx.compose.material.icons.filled.SelfImprovement
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.api.PersonaBootstrapResult
import com.example.data.api.PersonaWizardInput
import com.example.ui.PersonaViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PersonaWizardScreen(
    viewModel: PersonaViewModel,
    onNavigateBack: () -> Unit,
    onWizardCompleted: () -> Unit
) {
    var currentStep by remember { mutableIntStateOf(1) } // 1: Goals, 2: Values, 3: Tone, 4: Improvements, 5: Reveal

    val isBootstrapping by viewModel.isBootstrappingWizard.collectAsState()
    val bootstrappedResult by viewModel.bootstrappedResult.collectAsState()

    // Step 1: Goals State
    val selectedGoals = remember {
        mutableStateListOf(
            "Career & Strategic Decisions",
            "Execution Velocity & Focus"
        )
    }
    var customGoalText by remember { mutableStateOf("") }

    // Step 2: Key Values State
    val selectedValues = remember {
        mutableStateListOf(
            "Autonomy & Freedom",
            "Relentless Growth",
            "Radical Honesty",
            "First-Principles Thinking"
        )
    }
    var customValueInput by remember { mutableStateOf("") }

    // Step 3: Preferred Tone State
    var selectedTone by remember { mutableStateOf("Encouraging & Warm") }
    var formalitySlider by remember { mutableFloatStateOf(40f) }
    var expressivenessSlider by remember { mutableFloatStateOf(85f) }
    var directnessSlider by remember { mutableFloatStateOf(60f) }
    var showToneFineTuning by remember { mutableStateOf(false) }

    // Step 4: Improvement Areas State
    val selectedImprovements = remember {
        mutableStateListOf(
            "Overthinking & Decision Paralysis",
            "Procrastination on High-Stakes Tasks"
        )
    }
    var customImprovementText by remember { mutableStateOf("") }

    val stepTitles = listOf(
        "Primary Goals",
        "Key Values",
        "Communication Tone",
        "Growth & Improvement",
        "AI Persona Revealed"
    )

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = if (currentStep == 5) "AI Persona Revealed" else "AI Persona Genesis Wizard",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Step $currentStep of 5 • ${stepTitles[currentStep - 1]}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                navigationIcon = {
                    IconButton(
                        onClick = {
                            if (currentStep > 1 && currentStep < 5) {
                                currentStep -= 1
                            } else {
                                onNavigateBack()
                            }
                        },
                        modifier = Modifier.testTag("wizard_back_button")
                    ) {
                        Icon(
                            imageVector = if (currentStep == 1 || currentStep == 5) Icons.Default.Close else Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back"
                        )
                    }
                },
                actions = {
                    if (currentStep in 1..4) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.primaryContainer,
                            modifier = Modifier.padding(end = 12.dp)
                        ) {
                            Text(
                                text = "Setup",
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainer
                )
            )
        }
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
        ) {
            // Animated Progress Line
            LinearProgressIndicator(
                progress = { currentStep / 5f },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp),
                color = MaterialTheme.colorScheme.primary,
                trackColor = MaterialTheme.colorScheme.surfaceVariant
            )

            // Step Indicator Header Bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceContainerLow)
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                stepTitles.forEachIndexed { index, title ->
                    val stepNum = index + 1
                    val isPast = stepNum < currentStep
                    val isCurrent = stepNum == currentStep
                    val circleColor = when {
                        isCurrent -> MaterialTheme.colorScheme.primary
                        isPast -> MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)
                        else -> MaterialTheme.colorScheme.surfaceVariant
                    }
                    val textColor = when {
                        isCurrent -> MaterialTheme.colorScheme.onPrimary
                        isPast -> MaterialTheme.colorScheme.onPrimary
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.clickable(enabled = isPast) {
                            currentStep = stepNum
                        }
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = circleColor,
                            modifier = Modifier.size(24.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                if (isPast) {
                                    Icon(
                                        Icons.Default.Check,
                                        contentDescription = null,
                                        tint = textColor,
                                        modifier = Modifier.size(14.dp)
                                    )
                                } else {
                                    Text(
                                        text = "$stepNum",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = textColor
                                    )
                                }
                            }
                        }
                    }
                }
            }

            AnimatedContent(
                targetState = currentStep,
                transitionSpec = { fadeIn() togetherWith fadeOut() },
                label = "wizard_step_animation",
                modifier = Modifier.weight(1f)
            ) { step ->
                when (step) {
                    1 -> WizardGoalsStep(
                        selectedGoals = selectedGoals,
                        onToggleGoal = { goal ->
                            if (selectedGoals.contains(goal)) {
                                if (selectedGoals.size > 1) selectedGoals.remove(goal)
                            } else {
                                if (selectedGoals.size < 4) selectedGoals.add(goal)
                            }
                        },
                        customGoalText = customGoalText,
                        onCustomGoalChange = { customGoalText = it },
                        onNext = { currentStep = 2 }
                    )

                    2 -> WizardValuesStep(
                        selectedValues = selectedValues,
                        onToggleValue = { value ->
                            if (selectedValues.contains(value)) {
                                if (selectedValues.size > 2) selectedValues.remove(value)
                            } else {
                                if (selectedValues.size < 6) selectedValues.add(value)
                            }
                        },
                        customValueInput = customValueInput,
                        onCustomValueInputChange = { customValueInput = it },
                        onAddCustomValue = {
                            if (customValueInput.isNotBlank() && !selectedValues.contains(customValueInput.trim())) {
                                selectedValues.add(customValueInput.trim())
                                customValueInput = ""
                            }
                        },
                        onBack = { currentStep = 1 },
                        onNext = { currentStep = 3 }
                    )

                    3 -> WizardToneStep(
                        selectedTone = selectedTone,
                        onSelectTone = { tone, form, expr, dir ->
                            selectedTone = tone
                            formalitySlider = form.toFloat()
                            expressivenessSlider = expr.toFloat()
                            directnessSlider = dir.toFloat()
                        },
                        formality = formalitySlider,
                        onFormalityChange = { formalitySlider = it },
                        expressiveness = expressivenessSlider,
                        onExpressivenessChange = { expressivenessSlider = it },
                        directness = directnessSlider,
                        onDirectnessChange = { directnessSlider = it },
                        showFineTuning = showToneFineTuning,
                        onToggleFineTuning = { showToneFineTuning = !showToneFineTuning },
                        onSpeakSample = { text -> viewModel.speakText(text) },
                        onBack = { currentStep = 2 },
                        onNext = { currentStep = 4 }
                    )

                    4 -> WizardImprovementsStep(
                        selectedImprovements = selectedImprovements,
                        onToggleImprovement = { item ->
                            if (selectedImprovements.contains(item)) {
                                if (selectedImprovements.size > 1) selectedImprovements.remove(item)
                            } else {
                                if (selectedImprovements.size < 4) selectedImprovements.add(item)
                            }
                        },
                        customImprovementText = customImprovementText,
                        onCustomImprovementChange = { customImprovementText = it },
                        isBootstrapping = isBootstrapping,
                        onSynthesize = {
                            val input = PersonaWizardInput(
                                primaryGoals = selectedGoals.toList(),
                                customGoalNotes = customGoalText,
                                keyValues = selectedValues.toList(),
                                preferredTone = selectedTone,
                                toneFormality = formalitySlider.toInt(),
                                toneExpressiveness = expressivenessSlider.toInt(),
                                toneDirectness = directnessSlider.toInt(),
                                improvementAreas = selectedImprovements.toList(),
                                customImprovementNotes = customImprovementText
                            )
                            currentStep = 5
                            viewModel.bootstrapPersonaFromWizard(input)
                        },
                        onBack = { currentStep = 3 }
                    )

                    5 -> WizardRevealStep(
                        isBootstrapping = isBootstrapping,
                        bootstrappedResult = bootstrappedResult,
                        input = PersonaWizardInput(
                            primaryGoals = selectedGoals.toList(),
                            customGoalNotes = customGoalText,
                            keyValues = selectedValues.toList(),
                            preferredTone = selectedTone,
                            toneFormality = formalitySlider.toInt(),
                            toneExpressiveness = expressivenessSlider.toInt(),
                            toneDirectness = directnessSlider.toInt(),
                            improvementAreas = selectedImprovements.toList(),
                            customImprovementNotes = customImprovementText
                        ),
                        onSpeak = { text -> viewModel.speakText(text) },
                        onEditAnswers = { currentStep = 1 },
                        onActivatePersona = { result, inputObj ->
                            viewModel.applyBootstrappedPersona(result, inputObj) {
                                onWizardCompleted()
                            }
                        }
                    )
                }
            }
        }
    }
}

// -------------------------------------------------------------------------------------------------
// STEP 1: PRIMARY GOALS
// -------------------------------------------------------------------------------------------------
data class GoalCardItem(
    val title: String,
    val subtitle: String,
    val icon: ImageVector,
    val badge: String
)

@Composable
fun WizardGoalsStep(
    selectedGoals: List<String>,
    onToggleGoal: (String) -> Unit,
    customGoalText: String,
    onCustomGoalChange: (String) -> Unit,
    onNext: () -> Unit
) {
    val goals = listOf(
        GoalCardItem(
            title = "Career & Strategic Decisions",
            subtitle = "Evaluate high-stakes career crossroads, negotiate, and maximize professional upside.",
            icon = Icons.Default.RocketLaunch,
            badge = "Strategic"
        ),
        GoalCardItem(
            title = "Emotional Resilience & Equanimity",
            subtitle = "Untangle mental noise, reduce stress, and cultivate grounded stoic calm under pressure.",
            icon = Icons.Default.SelfImprovement,
            badge = "Wellness"
        ),
        GoalCardItem(
            title = "Execution Velocity & Focus",
            subtitle = "Defeat procrastination, sharpen daily discipline, and execute meaningful priorities.",
            icon = Icons.Default.Bolt,
            badge = "Discipline"
        ),
        GoalCardItem(
            title = "Radical Self-Awareness & Shadow Work",
            subtitle = "Unmask defense mechanisms, integrate blind spots, and grow through psychological truth.",
            icon = Icons.Default.Psychology,
            badge = "Shadow Work"
        ),
        GoalCardItem(
            title = "Creative Ideation & Moonshots",
            subtitle = "Spark lateral thinking, break through creative blocks, and synthesize breakthrough ideas.",
            icon = Icons.Default.Lightbulb,
            badge = "Creative"
        ),
        GoalCardItem(
            title = "Interpersonal & Difficult Conversations",
            subtitle = "Rehearse high-pressure discussions, set boundaries, and lead teams decisively.",
            icon = Icons.Default.Forum,
            badge = "Leadership"
        )
    )

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                shape = RoundedCornerShape(16.dp)
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.15f),
                        modifier = Modifier.size(44.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                Icons.Default.RocketLaunch,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(24.dp)
                            )
                        }
                    }
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text(
                            text = "Phase 1: Primary Growth Goals",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                        Text(
                            text = "What do you primarily want to achieve with your AI Persona? (Select 1 to 3)",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f)
                        )
                    }
                }
            }
        }

        items(goals) { goal ->
            val isSelected = selectedGoals.contains(goal.title)
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onToggleGoal(goal.title) }
                    .testTag("goal_card_${goal.title.take(10).replace(" ", "_").lowercase()}"),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(
                    containerColor = if (isSelected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh
                ),
                border = if (isSelected) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = goal.icon,
                        contentDescription = null,
                        modifier = Modifier.size(28.dp),
                        tint = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = goal.title,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = if (isSelected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
                            )
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant
                            ) {
                                Text(
                                    text = goal.badge,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (isSelected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = goal.subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (isSelected) MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f) else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Icon(
                        imageVector = if (isSelected) Icons.Default.CheckCircle else Icons.Default.Check,
                        contentDescription = null,
                        tint = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
        }

        // Custom Goal Text Input
        item {
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "Specific Focus or Objective (Optional)",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "Describe any personal projects, crossroads, or goals in your own words:",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = customGoalText,
                        onValueChange = onCustomGoalChange,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("custom_goal_input"),
                        placeholder = { Text("e.g. Preparing to pitch my seed round, transitioning to engineering manager...") },
                        maxLines = 3,
                        shape = RoundedCornerShape(12.dp)
                    )
                }
            }
        }

        item {
            Button(
                onClick = onNext,
                enabled = selectedGoals.isNotEmpty() || customGoalText.isNotBlank(),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .testTag("wizard_step1_next_button"),
                shape = RoundedCornerShape(14.dp)
            ) {
                Text("Continue to Core Values", fontWeight = FontWeight.Bold)
                Spacer(Modifier.width(8.dp))
                Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null)
            }
        }
    }
}

// -------------------------------------------------------------------------------------------------
// STEP 2: KEY VALUES
// -------------------------------------------------------------------------------------------------
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WizardValuesStep(
    selectedValues: List<String>,
    onToggleValue: (String) -> Unit,
    customValueInput: String,
    onCustomValueInputChange: (String) -> Unit,
    onAddCustomValue: () -> Unit,
    onBack: () -> Unit,
    onNext: () -> Unit
) {
    val sovereigntyValues = listOf(
        "Autonomy & Freedom",
        "Relentless Growth",
        "Discipline & Action",
        "Curiosity & Mastery"
    )

    val truthValues = listOf(
        "Radical Honesty",
        "Intellectual Integrity",
        "Stoic Equanimity",
        "First-Principles Thinking"
    )

    val humanValues = listOf(
        "Compassion & Empathy",
        "Strategic Leverage",
        "Authenticity & Voice",
        "Peace & Balance"
    )

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
                shape = RoundedCornerShape(16.dp)
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.secondary.copy(alpha = 0.15f),
                        modifier = Modifier.size(44.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                Icons.Default.Shield,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.secondary,
                                modifier = Modifier.size(24.dp)
                            )
                        }
                    }
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text(
                            text = "Phase 2: Core Guiding Values",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                        Text(
                            text = "Select 2 to 5 values that serve as your internal moral and philosophical compass.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.8f)
                        )
                    }
                }
            }
        }

        // Sovereignty & Mastery Group
        item {
            Text(
                text = "Sovereignty & Mastery",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary
            )
            Spacer(Modifier.height(8.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                sovereigntyValues.forEach { valName ->
                    val isSelected = selectedValues.contains(valName)
                    FilterChip(
                        selected = isSelected,
                        onClick = { onToggleValue(valName) },
                        label = { Text(valName) },
                        leadingIcon = if (isSelected) {
                            { Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp)) }
                        } else null,
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    )
                }
            }
        }

        // Truth & Wisdom Group
        item {
            Text(
                text = "Truth & Intellectual Clarity",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary
            )
            Spacer(Modifier.height(8.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                truthValues.forEach { valName ->
                    val isSelected = selectedValues.contains(valName)
                    FilterChip(
                        selected = isSelected,
                        onClick = { onToggleValue(valName) },
                        label = { Text(valName) },
                        leadingIcon = if (isSelected) {
                            { Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp)) }
                        } else null,
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    )
                }
            }
        }

        // Impact & Connection Group
        item {
            Text(
                text = "Impact & Human Connection",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary
            )
            Spacer(Modifier.height(8.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                humanValues.forEach { valName ->
                    val isSelected = selectedValues.contains(valName)
                    FilterChip(
                        selected = isSelected,
                        onClick = { onToggleValue(valName) },
                        label = { Text(valName) },
                        leadingIcon = if (isSelected) {
                            { Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp)) }
                        } else null,
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    )
                }
            }
        }

        // Add Custom Value
        item {
            Card(
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text(
                        text = "Add Custom Core Value",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(Modifier.height(6.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = customValueInput,
                            onValueChange = onCustomValueInputChange,
                            placeholder = { Text("e.g. Radical Simplicity, Grit") },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("custom_value_input"),
                            shape = RoundedCornerShape(12.dp),
                            singleLine = true
                        )
                        Button(
                            onClick = onAddCustomValue,
                            enabled = customValueInput.isNotBlank(),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.testTag("add_custom_value_btn")
                        ) {
                            Icon(Icons.Default.Add, contentDescription = null)
                            Spacer(Modifier.width(4.dp))
                            Text("Add")
                        }
                    }
                }
            }
        }

        // Selected summary banner
        item {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceVariant
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Selected Values (${selectedValues.size})",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = selectedValues.joinToString(", "),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.weight(1f, fill = false),
                        textAlign = TextAlign.End,
                        maxLines = 1
                    )
                }
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedButton(
                    onClick = onBack,
                    modifier = Modifier
                        .weight(1f)
                        .height(52.dp),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("Back")
                }

                Button(
                    onClick = onNext,
                    enabled = selectedValues.size >= 2,
                    modifier = Modifier
                        .weight(2f)
                        .height(52.dp)
                        .testTag("wizard_step2_next_button"),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Text("Continue to Tone", fontWeight = FontWeight.Bold)
                    Spacer(Modifier.width(8.dp))
                    Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null)
                }
            }
        }
    }
}

// -------------------------------------------------------------------------------------------------
// STEP 3: PREFERRED COMMUNICATION TONE
// -------------------------------------------------------------------------------------------------
data class ToneCardItem(
    val name: String,
    val subtitle: String,
    val sampleText: String,
    val defaultFormality: Int,
    val defaultExpressiveness: Int,
    val defaultDirectness: Int,
    val icon: ImageVector
)

@Composable
fun WizardToneStep(
    selectedTone: String,
    onSelectTone: (String, Int, Int, Int) -> Unit,
    formality: Float,
    onFormalityChange: (Float) -> Unit,
    expressiveness: Float,
    onExpressivenessChange: (Float) -> Unit,
    directness: Float,
    onDirectnessChange: (Float) -> Unit,
    showFineTuning: Boolean,
    onToggleFineTuning: () -> Unit,
    onSpeakSample: (String) -> Unit,
    onBack: () -> Unit,
    onNext: () -> Unit
) {
    val tones = listOf(
        ToneCardItem(
            name = "Formal & Structured",
            subtitle = "Executive, articulate, concise, and analytical.",
            sampleText = "Based on your objectives, the current trade-off favors execution speed over consensus. Let's analyze the critical dependencies.",
            defaultFormality = 85,
            defaultExpressiveness = 35,
            defaultDirectness = 75,
            icon = Icons.Default.Tune
        ),
        ToneCardItem(
            name = "Casual & Relatable",
            subtitle = "Friendly, conversational, modern, and supportive peer.",
            sampleText = "Hey, sounds like you have a lot of plates spinning today. Let's take a breath and figure out what actually moves the needle versus what is just noise.",
            defaultFormality = 25,
            defaultExpressiveness = 75,
            defaultDirectness = 60,
            icon = Icons.Default.RecordVoiceOver
        ),
        ToneCardItem(
            name = "Encouraging & Warm",
            subtitle = "Compassionate, uplifting, empathetic, and constructive cheerleader.",
            sampleText = "You've made immense progress even if it feels quiet right now. Let's celebrate the courage it took to face this challenge and take the next kind step.",
            defaultFormality = 40,
            defaultExpressiveness = 90,
            defaultDirectness = 50,
            icon = Icons.Default.SelfImprovement
        ),
        ToneCardItem(
            name = "Socratic & Inquisitive",
            subtitle = "Thought-provoking, philosophical, and asking deep probing questions.",
            sampleText = "What assumption are you treating as an immutable fact? If this obstacle were your teacher, what would it be trying to reveal to you?",
            defaultFormality = 60,
            defaultExpressiveness = 55,
            defaultDirectness = 70,
            icon = Icons.Default.Psychology
        ),
        ToneCardItem(
            name = "Brutally Honest & Direct",
            subtitle = "Radically candid, zero fluff, unsparing truth, and cuts excuses.",
            sampleText = "Let's stop pretending you don't know the answer. You've been stalling for two weeks because the right choice is uncomfortable. Make the move.",
            defaultFormality = 45,
            defaultExpressiveness = 60,
            defaultDirectness = 98,
            icon = Icons.Default.Bolt
        ),
        ToneCardItem(
            name = "Sarcastic & Witty (Shadow Stoic)",
            subtitle = "Self-deprecating humor, 4th-wall breaks, and anti-ego sarcasm.",
            sampleText = "Look at us, an AI living inside a battery-powered rectangle telling a human how to avoid self-sabotage. What's the comforting lie we're roasting today?",
            defaultFormality = 25,
            defaultExpressiveness = 70,
            defaultDirectness = 95,
            icon = Icons.Default.LocalFireDepartment
        )
    )

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer),
                shape = RoundedCornerShape(16.dp)
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.tertiary.copy(alpha = 0.15f),
                        modifier = Modifier.size(44.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                Icons.Default.RecordVoiceOver,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.tertiary,
                                modifier = Modifier.size(24.dp)
                            )
                        }
                    }
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text(
                            text = "Phase 3: Communication Tone",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onTertiaryContainer
                        )
                        Text(
                            text = "How do you want your AI Persona to speak with you? Tap the speaker icon to audition each tone aloud.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onTertiaryContainer.copy(alpha = 0.8f)
                        )
                    }
                }
            }
        }

        items(tones) { tone ->
            val isSelected = selectedTone == tone.name
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        onSelectTone(tone.name, tone.defaultFormality, tone.defaultExpressiveness, tone.defaultDirectness)
                    }
                    .testTag("tone_card_${tone.name.take(8).replace(" ", "_").lowercase()}"),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(
                    containerColor = if (isSelected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh
                ),
                border = if (isSelected) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                tone.icon,
                                contentDescription = null,
                                tint = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(22.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = tone.name,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = if (isSelected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
                            )
                        }

                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(
                                onClick = { onSpeakSample(tone.sampleText) },
                                modifier = Modifier.size(36.dp)
                            ) {
                                Icon(
                                    Icons.Default.VolumeUp,
                                    contentDescription = "Audition sample voice",
                                    tint = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Spacer(Modifier.width(4.dp))
                            Icon(
                                imageVector = if (isSelected) Icons.Default.CheckCircle else Icons.Default.Check,
                                contentDescription = null,
                                tint = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }

                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = tone.subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (isSelected) MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f) else MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Spacer(Modifier.height(8.dp))
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (isSelected) MaterialTheme.colorScheme.surface.copy(alpha = 0.5f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "\"${tone.sampleText}\"",
                            style = MaterialTheme.typography.bodySmall,
                            fontStyle = androidx.compose.ui.text.font.FontStyle.Italic,
                            modifier = Modifier.padding(10.dp),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
        }

        // Fine Tuning Sliders Toggle
        item {
            Card(
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onToggleFineTuning() },
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Tune, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "Fine-Tune Linguistic Sliders (Advanced)",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Text(
                            text = if (showFineTuning) "Hide" else "Customize",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }

                    AnimatedVisibility(visible = showFineTuning) {
                        Column(
                            modifier = Modifier.padding(top = 14.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            // Formality
                            Column {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text("Formality", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold)
                                    Text("${formality.toInt()}%", style = MaterialTheme.typography.labelSmall)
                                }
                                Slider(
                                    value = formality,
                                    onValueChange = onFormalityChange,
                                    valueRange = 10f..95f
                                )
                            }

                            // Expressiveness
                            Column {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text("Expressiveness & Warmth", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold)
                                    Text("${expressiveness.toInt()}%", style = MaterialTheme.typography.labelSmall)
                                }
                                Slider(
                                    value = expressiveness,
                                    onValueChange = onExpressivenessChange,
                                    valueRange = 10f..95f
                                )
                            }

                            // Directness
                            Column {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text("Directness & Candor", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold)
                                    Text("${directness.toInt()}%", style = MaterialTheme.typography.labelSmall)
                                }
                                Slider(
                                    value = directness,
                                    onValueChange = onDirectnessChange,
                                    valueRange = 10f..95f
                                )
                            }
                        }
                    }
                }
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedButton(
                    onClick = onBack,
                    modifier = Modifier
                        .weight(1f)
                        .height(52.dp),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("Back")
                }

                Button(
                    onClick = onNext,
                    modifier = Modifier
                        .weight(2f)
                        .height(52.dp)
                        .testTag("wizard_step3_next_button"),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Text("Continue to Blindspots", fontWeight = FontWeight.Bold)
                    Spacer(Modifier.width(8.dp))
                    Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null)
                }
            }
        }
    }
}

// -------------------------------------------------------------------------------------------------
// STEP 4: SELF-PERCEIVED AREAS FOR IMPROVEMENT
// -------------------------------------------------------------------------------------------------
data class ImprovementChallengeItem(
    val title: String,
    val subtitle: String,
    val icon: ImageVector,
    val frictionTag: String
)

@Composable
fun WizardImprovementsStep(
    selectedImprovements: List<String>,
    onToggleImprovement: (String) -> Unit,
    customImprovementText: String,
    onCustomImprovementChange: (String) -> Unit,
    isBootstrapping: Boolean,
    onSynthesize: () -> Unit,
    onBack: () -> Unit
) {
    val challenges = listOf(
        ImprovementChallengeItem(
            title = "Overthinking & Decision Paralysis",
            subtitle = "Spending excessive time researching and deferring choices out of fear of making a mistake.",
            icon = Icons.Default.Tune,
            frictionTag = "Decisiveness"
        ),
        ImprovementChallengeItem(
            title = "Procrastination on High-Stakes Tasks",
            subtitle = "Avoiding the uncomfortable, important work in favor of low-friction shallow busywork.",
            icon = Icons.Default.Bolt,
            frictionTag = "Activation"
        ),
        ImprovementChallengeItem(
            title = "People-Pleasing & Saying 'Yes' Too Much",
            subtitle = "Struggling to set firm boundaries or deliver direct feedback for fear of conflict or disapproval.",
            icon = Icons.Default.Forum,
            frictionTag = "Boundaries"
        ),
        ImprovementChallengeItem(
            title = "Emotional Reactivity Under Stress",
            subtitle = "Reacting impulsively in the heat of the moment rather than taking a deliberate, sovereign pause.",
            icon = Icons.Default.LocalFireDepartment,
            frictionTag = "Equanimity"
        ),
        ImprovementChallengeItem(
            title = "Shiny Object Syndrome & Scattered Focus",
            subtitle = "Constantly chasing new exciting concepts while neglecting to finish existing priorities.",
            icon = Icons.Default.Lightbulb,
            frictionTag = "Follow-Through"
        ),
        ImprovementChallengeItem(
            title = "Perfectionism & Fear of Failure",
            subtitle = "Delaying sharing work with the world until it feels 100% flawless, hindering rapid iteration.",
            icon = Icons.Default.Shield,
            frictionTag = "Release"
        )
    )

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.6f)),
                shape = RoundedCornerShape(16.dp)
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.error.copy(alpha = 0.15f),
                        modifier = Modifier.size(44.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                Icons.Default.Psychology,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(24.dp)
                            )
                        }
                    }
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text(
                            text = "Phase 4: Self-Perceived Improvement Areas",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                        Text(
                            text = "Where do you most often get in your own way? Your AI Persona uses this to spot cognitive traps in your entries and decisions.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.85f)
                        )
                    }
                }
            }
        }

        items(challenges) { ch ->
            val isSelected = selectedImprovements.contains(ch.title)
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onToggleImprovement(ch.title) }
                    .testTag("improvement_card_${ch.frictionTag.lowercase()}"),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(
                    containerColor = if (isSelected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh
                ),
                border = if (isSelected) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = ch.icon,
                        contentDescription = null,
                        modifier = Modifier.size(26.dp),
                        tint = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = ch.title,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = if (isSelected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
                            )
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant
                            ) {
                                Text(
                                    text = ch.frictionTag,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (isSelected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = ch.subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (isSelected) MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f) else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Icon(
                        imageVector = if (isSelected) Icons.Default.CheckCircle else Icons.Default.Check,
                        contentDescription = null,
                        tint = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
        }

        // Custom Friction Area Notes
        item {
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "Specific Friction or Cognitive Trap (Optional)",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "Describe any recurring self-limiting patterns in your own words:",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = customImprovementText,
                        onValueChange = onCustomImprovementChange,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("custom_improvement_input"),
                        placeholder = { Text("e.g. When feeling imposter syndrome, I double down on busywork rather than delegating...") },
                        maxLines = 3,
                        shape = RoundedCornerShape(12.dp)
                    )
                }
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedButton(
                    onClick = onBack,
                    modifier = Modifier
                        .weight(1f)
                        .height(52.dp),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("Back")
                }

                Button(
                    onClick = onSynthesize,
                    enabled = !isBootstrapping && (selectedImprovements.isNotEmpty() || customImprovementText.isNotBlank()),
                    modifier = Modifier
                        .weight(2f)
                        .height(52.dp)
                        .testTag("wizard_synthesize_button"),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    if (isBootstrapping) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            color = MaterialTheme.colorScheme.onPrimary,
                            strokeWidth = 2.dp
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("Synthesizing...")
                    } else {
                        Icon(Icons.Default.AutoAwesome, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("Synthesize AI Persona", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

// -------------------------------------------------------------------------------------------------
// STEP 5: SYNTHESIS & AI PERSONA REVEAL
// -------------------------------------------------------------------------------------------------
@Composable
fun WizardRevealStep(
    isBootstrapping: Boolean,
    bootstrappedResult: PersonaBootstrapResult?,
    input: PersonaWizardInput,
    onSpeak: (String) -> Unit,
    onEditAnswers: () -> Unit,
    onActivatePersona: (PersonaBootstrapResult, PersonaWizardInput) -> Unit
) {
    if (isBootstrapping || bootstrappedResult == null) {
        // High polish synthesis loading state
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp),
            contentAlignment = Alignment.Center
        ) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(24.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)
            ) {
                Column(
                    modifier = Modifier.padding(32.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(20.dp)
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(56.dp),
                        strokeWidth = 4.dp,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = "Bootstrapping Your AI Persona",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Gemini reasoning engine is synthesizing your goals, values, tone matrix, and blindspots into a tailored cognitive double...",
                        style = MaterialTheme.typography.bodySmall,
                        textAlign = TextAlign.Center,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    } else {
        val result = bootstrappedResult
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Hero Archetype & Persona Card
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(24.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                    border = BorderStroke(2.dp, MaterialTheme.colorScheme.primary)
                ) {
                    Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.primary
                            ) {
                                Text(
                                    text = result.archetypeName,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onPrimary
                                )
                            }

                            IconButton(
                                onClick = { onSpeak(result.communicationBio) },
                                modifier = Modifier
                                    .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.6f), CircleShape)
                                    .size(40.dp)
                                    .testTag("wizard_bio_speak_button")
                            ) {
                                Icon(
                                    Icons.Default.VolumeUp,
                                    contentDescription = "Audition Bio",
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            }
                        }

                        Text(
                            text = result.personaName,
                            style = MaterialTheme.typography.headlineMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )

                        Text(
                            text = result.communicationBio,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.9f)
                        )
                    }
                }
            }

            // Trait Matrix Radar Breakdown
            item {
                Card(
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = "Calibrated Cognitive Matrix",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )

                        WizardTraitProgressBar("Formality", result.formalityScore)
                        WizardTraitProgressBar("Expressiveness & Warmth", result.expressivenessScore)
                        WizardTraitProgressBar("Directness & Candor", result.directnessScore)
                        WizardTraitProgressBar("Analytical Depth", result.analyticalDepthScore)
                        WizardTraitProgressBar("Risk & Innovation Tolerance", result.riskToleranceScore)
                    }
                }
            }

            // Core Values & Superpower Card
            item {
                Card(
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Shield, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "Philosophical North Star",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Text(
                            text = result.coreValues,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary
                        )

                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "Decision Superpower",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = result.decisionSuperpower,
                            style = MaterialTheme.typography.bodySmall
                        )

                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "Primary Heuristic",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = result.primaryHeuristic,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }

            // Targeted Blindspot Countermeasure
            item {
                Card(
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.4f))
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Psychology, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "Targeted Blindspot Shield",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                        }
                        Text(
                            text = "Active Watchlist: ${result.decisionBiases}",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                        Text(
                            text = result.growthFocusArea,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.9f)
                        )
                    }
                }
            }

            // Custom Welcome Chat Dialogue Preview
            item {
                Card(
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Forum, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "Your First Sparring Prompt",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surface,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = result.welcomeChatMessage,
                                style = MaterialTheme.typography.bodySmall,
                                fontStyle = androidx.compose.ui.text.font.FontStyle.Italic,
                                modifier = Modifier.padding(12.dp)
                            )
                        }
                    }
                }
            }

            // Action Buttons
            item {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = { onActivatePersona(result, input) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(54.dp)
                            .testTag("wizard_activate_persona_button"),
                        shape = RoundedCornerShape(16.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
                    ) {
                        Icon(Icons.Default.EmojiEvents, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "Activate Persona (+150 XP)",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    OutlinedButton(
                        onClick = onEditAnswers,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("wizard_edit_answers_button"),
                        shape = RoundedCornerShape(16.dp)
                    ) {
                        Text("Tweak Calibration Answers")
                    }
                }
            }
        }
    }
}

@Composable
fun WizardTraitProgressBar(label: String, score: Int) {
    Column {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(label, style = MaterialTheme.typography.bodySmall)
            Text("$score%", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(4.dp))
        LinearProgressIndicator(
            progress = { score / 100f },
            modifier = Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(RoundedCornerShape(3.dp)),
            color = MaterialTheme.colorScheme.primary,
            trackColor = MaterialTheme.colorScheme.surfaceVariant
        )
    }
}
