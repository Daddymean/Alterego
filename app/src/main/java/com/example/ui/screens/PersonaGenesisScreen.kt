package com.example.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DataObject
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.RocketLaunch
import androidx.compose.material.icons.filled.Science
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
import com.example.data.api.PersonaBlueprintResult
import com.example.data.api.PersonaCalibrationInput
import com.example.data.database.PersonaState
import com.example.ui.PersonaViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PersonaGenesisScreen(
    viewModel: PersonaViewModel,
    onNavigateBack: () -> Unit,
    onCalibrationCompleted: () -> Unit
) {
    val existingPersona by viewModel.personaState.collectAsState()
    val isCalibrating by viewModel.isCalibratingBlueprint.collectAsState()
    val synthesizedBlueprint by viewModel.synthesizedBlueprint.collectAsState()

    var currentStep by remember { mutableIntStateOf(1) } // 1: DNA, 2: Values, 3: Day in Life, 4: Stress Test, 5: Blueprint Reveal

    // Step 1 State: Communication DNA
    var formality by remember { mutableFloatStateOf(existingPersona?.formalityScore?.toFloat() ?: 50f) }
    var expressiveness by remember { mutableFloatStateOf(existingPersona?.expressivenessScore?.toFloat() ?: 50f) }
    var directness by remember { mutableFloatStateOf(existingPersona?.directnessScore?.toFloat() ?: 60f) }
    var reasoningStyle by remember { mutableStateOf("First-Principles Deduction") }

    // Step 2 State: Core Values & Trade-Offs
    val availableValues = listOf(
        "Autonomy & Independence",
        "Relentless Growth",
        "Speed of Execution",
        "Intellectual Mastery",
        "Creative Authenticity",
        "Strategic Leverage",
        "Stability & Security",
        "Equilibrium & Peace"
    )
    val selectedValues = remember {
        mutableStateListOf(
            "Autonomy & Independence",
            "Relentless Growth",
            "Speed of Execution",
            "Creative Authenticity"
        )
    }
    var tradeOffPreference by remember { mutableStateOf("70% data with rapid execution & iterative adaptation") }

    // Step 3 State: Day in the Life Narrative
    var dayInLifeText by remember {
        mutableStateOf(
            "Peak mental energy in the morning from 8am-11am. Handle high-stakes decisions by analyzing downstream leverage. I tackle friction directly and decompress with deep solitary reflection."
        )
    }

    // Step 4 State: Stress Test Scenarios
    var choiceScenario1 by remember { mutableStateOf("Seize the breakthrough high-upside venture immediately") }
    var choiceScenario2 by remember { mutableStateOf("Directly and candidly highlight the fatal flaw immediately") }
    var choiceScenario3 by remember { mutableStateOf("Pivot immediately to a new hypothesis to preserve time capital") }

    // Active blueprint for editing on step 5
    var editableBlueprint by remember(synthesizedBlueprint) { mutableStateOf(synthesizedBlueprint) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = if (currentStep == 5) "Synthesized Cognitive Blueprint" else "Persona Genesis Calibration",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Step $currentStep of 5 • Establishing AI Second Self",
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
                        modifier = Modifier.testTag("genesis_back_button")
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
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
            // Step Progress Bar
            LinearProgressIndicator(
                progress = { currentStep / 5f },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp),
                color = MaterialTheme.colorScheme.primary,
                trackColor = MaterialTheme.colorScheme.surfaceVariant
            )

            AnimatedContent(
                targetState = currentStep,
                transitionSpec = { fadeIn() togetherWith fadeOut() },
                label = "genesis_step_animation",
                modifier = Modifier.weight(1f)
            ) { step ->
                when (step) {
                    1 -> CommunicationDnaStep(
                        formality = formality,
                        onFormalityChange = { formality = it },
                        expressiveness = expressiveness,
                        onExpressivenessChange = { expressiveness = it },
                        directness = directness,
                        onDirectnessChange = { directness = it },
                        reasoningStyle = reasoningStyle,
                        onReasoningStyleChange = { reasoningStyle = it },
                        onApplyPreset = { f, e, d, r, vals, dayText ->
                            formality = f
                            expressiveness = e
                            directness = d
                            reasoningStyle = r
                            selectedValues.clear()
                            selectedValues.addAll(vals)
                            dayInLifeText = dayText
                        },
                        onNext = { currentStep = 2 }
                    )

                    2 -> CoreValuesStep(
                        availableValues = availableValues,
                        selectedValues = selectedValues,
                        onToggleValue = { v ->
                            if (selectedValues.contains(v)) {
                                if (selectedValues.size > 2) selectedValues.remove(v)
                            } else {
                                if (selectedValues.size < 5) selectedValues.add(v)
                            }
                        },
                        tradeOffPreference = tradeOffPreference,
                        onTradeOffChange = { tradeOffPreference = it },
                        onNext = { currentStep = 3 }
                    )

                    3 -> DayInLifeStep(
                        narrativeText = dayInLifeText,
                        onNarrativeChange = { dayInLifeText = it },
                        onSelectTemplate = { dayInLifeText = it },
                        onNext = { currentStep = 4 }
                    )

                    4 -> StressTestStep(
                        choiceScenario1 = choiceScenario1,
                        onChoice1Change = { choiceScenario1 = it },
                        choiceScenario2 = choiceScenario2,
                        onChoice2Change = { choiceScenario2 = it },
                        choiceScenario3 = choiceScenario3,
                        onChoice3Change = { choiceScenario3 = it },
                        isCalibrating = isCalibrating,
                        onSynthesize = {
                            val input = PersonaCalibrationInput(
                                formalityValue = formality.toInt(),
                                expressivenessValue = expressiveness.toInt(),
                                directnessValue = directness.toInt(),
                                reasoningStyle = reasoningStyle,
                                coreValues = selectedValues.toList(),
                                tradeOffPreference = tradeOffPreference,
                                dayInLifeNarrative = dayInLifeText,
                                scenarioChoices = listOf(
                                    "High-Upside Risk Dilemma" to choiceScenario1,
                                    "Critical Candor & Conflict Dilemma" to choiceScenario2,
                                    "Sunk Cost & Pivot Dilemma" to choiceScenario3
                                )
                            )
                            viewModel.calibratePersonaBlueprint(input) { blueprint ->
                                editableBlueprint = blueprint
                                currentStep = 5
                            }
                        }
                    )

                    5 -> BlueprintRevealStep(
                        blueprint = editableBlueprint ?: (synthesizedBlueprint ?: PersonaBlueprintResult(
                            archetypeName = "The Autonomous Visionary",
                            name = "Echo Mirror",
                            formalityScore = formality.toInt(),
                            expressivenessScore = expressiveness.toInt(),
                            directnessScore = directness.toInt(),
                            analyticalDepthScore = 75,
                            riskToleranceScore = 70,
                            coreValues = selectedValues.joinToString(", "),
                            decisionBiases = "Action Bias, Sunk Cost Friction",
                            communicationBio = "A calibrated Second Persona reflecting your direct cadence and autonomous growth drivers.",
                            decisionSuperpower = "Rapid synthesis under ambiguity and high-velocity execution.",
                            primaryHeuristic = "70% information rule with immediate empirical validation.",
                            growthFocusArea = "Deliberate reflection before irreversible choices.",
                            starterReflectionPrompt = "What high-leverage decision are you delaying right now?",
                            starterStrategyTitle = "High-Leverage Calibration Challenge",
                            starterStrategyAction = "Identify 1 deferred choice and take action today."
                        )),
                        dayInLifeSummary = dayInLifeText,
                        onSpeak = { text -> viewModel.speakText(text) },
                        onSaveAndActivate = { bp ->
                            viewModel.applySynthesizedBlueprint(bp, dayInLifeText) {
                                onCalibrationCompleted()
                            }
                        }
                    )
                }
            }
        }
    }
}

// -----------------------------------------------------------------------------------------
// STEP 1: COMMUNICATION DNA
// -----------------------------------------------------------------------------------------
@Composable
fun CommunicationDnaStep(
    formality: Float,
    onFormalityChange: (Float) -> Unit,
    expressiveness: Float,
    onExpressivenessChange: (Float) -> Unit,
    directness: Float,
    onDirectnessChange: (Float) -> Unit,
    reasoningStyle: String,
    onReasoningStyleChange: (String) -> Unit,
    onApplyPreset: (Float, Float, Float, String, List<String>, String) -> Unit,
    onNext: () -> Unit
) {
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
                    Icon(
                        Icons.Default.RecordVoiceOver,
                        contentDescription = null,
                        modifier = Modifier.size(32.dp),
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text(
                            text = "Phase 1: Communication DNA",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                        Text(
                            text = "Configure how your Second Persona speaks, mirrors your cadence, and structures its cognitive feedback.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.9f)
                        )
                    }
                }
            }
        }

        // Quick Preset Buttons for Rapid Archetype Onboarding
        item {
            Text(
                text = "Alternative Method: 1-Tap Archetype Presets",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary
            )
            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier
                        .weight(1f)
                        .clickable {
                            onApplyPreset(
                                35f, 60f, 85f, "Pragmatic Action",
                                listOf("Speed of Execution", "Autonomy & Independence", "Relentless Growth"),
                                "High-energy mornings from 7am-11am. Solve friction with direct decisive action and minimal meetings."
                            )
                        }
                        .testTag("preset_operator")
                ) {
                    Column(modifier = Modifier.padding(10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(Icons.Default.RocketLaunch, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.height(4.dp))
                        Text("High-Velocity", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                        Text("Operator", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }

                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier
                        .weight(1f)
                        .clickable {
                            onApplyPreset(
                                75f, 35f, 70f, "First-Principles Deduction",
                                listOf("Intellectual Mastery", "Autonomy & Independence", "Strategic Leverage"),
                                "Morning deep-work blocks reserved for root-cause synthesis. Methodical evaluation of long-term leverage."
                            )
                        }
                        .testTag("preset_architect")
                ) {
                    Column(modifier = Modifier.padding(10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(Icons.Default.DataObject, contentDescription = null, tint = MaterialTheme.colorScheme.secondary, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.height(4.dp))
                        Text("Analytical", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                        Text("Architect", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }

                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier
                        .weight(1f)
                        .clickable {
                            onApplyPreset(
                                45f, 80f, 55f, "Intuitive Synthesis",
                                listOf("Creative Authenticity", "Relentless Growth", "Equilibrium & Peace"),
                                "Spontaneous bursts of lateral thinking. Deeply values authenticity, aesthetics, and harmonious alignment."
                            )
                        }
                        .testTag("preset_polymath")
                ) {
                    Column(modifier = Modifier.padding(10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(Icons.Default.AutoAwesome, contentDescription = null, tint = MaterialTheme.colorScheme.tertiary, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.height(4.dp))
                        Text("Creative", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                        Text("Polymath", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }

        // Sliders Card
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text("Linguistic & Feedback Dimensions", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(12.dp))

                    DnaSliderItem(
                        title = "Formality",
                        leftLabel = "Casual & Punchy",
                        rightLabel = "Structured & Formal",
                        value = formality,
                        onValueChange = onFormalityChange,
                        testTag = "genesis_slider_formality"
                    )

                    DnaSliderItem(
                        title = "Emotional Expressiveness",
                        leftLabel = "Stoic & Objective",
                        rightLabel = "Passionate & Emotive",
                        value = expressiveness,
                        onValueChange = onExpressivenessChange,
                        testTag = "genesis_slider_expressiveness"
                    )

                    DnaSliderItem(
                        title = "Feedback Directness",
                        leftLabel = "Diplomatic & Gentle",
                        rightLabel = "Radically Candid & Blunt",
                        value = directness,
                        onValueChange = onDirectnessChange,
                        testTag = "genesis_slider_directness"
                    )
                }
            }
        }

        // Reasoning Style Selector
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text("Primary Reasoning Heuristic", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(8.dp))

                    val styles = listOf(
                        "First-Principles Deduction" to "Deconstruct problems into irreducible logic.",
                        "Empirical Case Studies" to "Rely on concrete precedent and measurable benchmarks.",
                        "Intuitive Synthesis" to "Holistic pattern matching and instinctive leaps.",
                        "Pragmatic Action" to "Bias toward rapid experimentation and real-time trial."
                    )

                    styles.forEach { (styleTitle, styleDesc) ->
                        val isSelected = reasoningStyle == styleTitle
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = if (isSelected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp)
                                .clickable { onReasoningStyleChange(styleTitle) }
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = if (isSelected) Icons.Default.CheckCircle else Icons.Default.Science,
                                    contentDescription = null,
                                    tint = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(20.dp)
                                )
                                Spacer(Modifier.width(10.dp))
                                Column {
                                    Text(
                                        text = styleTitle,
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.Bold,
                                        color = if (isSelected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = styleDesc,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (isSelected) MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f) else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Live Voice Simulation Preview
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.4f)),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.AutoAwesome, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Live Persona Tone Preview", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                    }
                    Spacer(Modifier.height(6.dp))
                    val previewText = when {
                        directness > 70 && formality < 50 -> "\"Let's cut the fluff: you're procrastinating on the pitch deck because you fear rejection, not because the slides need polish. Launch it today.\""
                        formality > 70 -> "\"Upon analyzing your decision matrix, the high-upside alternative yields a 3.2x asymmetric payoff. Structured execution is recommended.\""
                        expressiveness > 70 -> "\"This is a massive breakthrough opportunity! The risk is real, but playing small here will cost you far more momentum!\""
                        else -> "\"Here is the objective reality: option A expands your autonomy, while option B optimizes for short-term comfort. Which aligns with your vision?\""
                    }
                    Text(
                        text = previewText,
                        style = MaterialTheme.typography.bodyMedium,
                        fontStyle = androidx.compose.ui.text.font.FontStyle.Italic,
                        color = MaterialTheme.colorScheme.onTertiaryContainer
                    )
                }
            }
        }

        // Next Button
        item {
            Button(
                onClick = onNext,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .testTag("genesis_step1_next"),
                shape = RoundedCornerShape(12.dp)
            ) {
                Text("Continue to Core Values (2/5)")
                Spacer(Modifier.width(8.dp))
                Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null)
            }
        }
    }
}

@Composable
fun DnaSliderItem(
    title: String,
    leftLabel: String,
    rightLabel: String,
    value: Float,
    onValueChange: (Float) -> Unit,
    testTag: String
) {
    Column(modifier = Modifier.padding(vertical = 6.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(title, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
            Text("${value.toInt()}%", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
        }
        Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = 10f..95f,
            modifier = Modifier
                .fillMaxWidth()
                .testTag(testTag)
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(leftLabel, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(rightLabel, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

// -----------------------------------------------------------------------------------------
// STEP 2: CORE VALUES & TRADE-OFFS
// -----------------------------------------------------------------------------------------
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CoreValuesStep(
    availableValues: List<String>,
    selectedValues: List<String>,
    onToggleValue: (String) -> Unit,
    tradeOffPreference: String,
    onTradeOffChange: (String) -> Unit,
    onNext: () -> Unit
) {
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
                    Icon(
                        Icons.Default.Shield,
                        contentDescription = null,
                        modifier = Modifier.size(32.dp),
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text(
                            text = "Phase 2: Core Values & Decision Pillars",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                        Text(
                            text = "Select 3 to 5 non-negotiable principles that anchor your life decisions and mental model.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.9f)
                        )
                    }
                }
            }
        }

        // Values Chip Cloud
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text("Select 3-5 Core Drivers (Selected: ${selectedValues.size})", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(12.dp))

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        availableValues.forEach { valueStr ->
                            val isSelected = selectedValues.contains(valueStr)
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
                                modifier = Modifier
                                    .clickable { onToggleValue(valueStr) }
                                    .testTag("val_chip_$valueStr")
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    if (isSelected) {
                                        Icon(
                                            Icons.Default.Check,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onPrimary,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Spacer(Modifier.width(6.dp))
                                    }
                                    Text(
                                        text = valueStr,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = if (isSelected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Trade-off Calibration
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text("Core Trade-Off Heuristic", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    Text("When facing complex crossroads, what is your dominant operational default?", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(12.dp))

                    val tradeOffs = listOf(
                        "70% data with rapid execution & iterative adaptation" to "Speed and empirical feedback over complete certainty.",
                        "95% data with rigorous risk mitigation" to "Preventing catastrophic downside over rapid execution.",
                        "Autonomous unilateral conviction" to "Bold vision over waiting for consensus.",
                        "Deep collaborative alignment" to "Harmonious coalition building before major commitments."
                    )

                    tradeOffs.forEach { (option, desc) ->
                        val isSelected = tradeOffPreference == option
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = if (isSelected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp)
                                .clickable { onTradeOffChange(option) }
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = if (isSelected) Icons.Default.CheckCircle else Icons.Default.Bolt,
                                    contentDescription = null,
                                    tint = if (isSelected) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(20.dp)
                                )
                                Spacer(Modifier.width(10.dp))
                                Column {
                                    Text(
                                        text = option,
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.Bold,
                                        color = if (isSelected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = desc,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (isSelected) MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.8f) else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Next Button
        item {
            Button(
                onClick = onNext,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .testTag("genesis_step2_next"),
                shape = RoundedCornerShape(12.dp)
            ) {
                Text("Continue to 'Day in the Life' (3/5)")
                Spacer(Modifier.width(8.dp))
                Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null)
            }
        }
    }
}

// -----------------------------------------------------------------------------------------
// STEP 3: DAY IN THE LIFE & COGNITIVE RHYTHM
// -----------------------------------------------------------------------------------------
@Composable
fun DayInLifeStep(
    narrativeText: String,
    onNarrativeChange: (String) -> Unit,
    onSelectTemplate: (String) -> Unit,
    onNext: () -> Unit
) {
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
                    Icon(
                        Icons.Default.SelfImprovement,
                        contentDescription = null,
                        modifier = Modifier.size(32.dp),
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text(
                            text = "Phase 3: Cognitive Rhythm & 'Day in the Life'",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                        Text(
                            text = "Describe your typical daily flow, energy peaks, how you tackle friction, and how you decompress.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.9f)
                        )
                    }
                }
            }
        }

        // Template Starters
        item {
            Text("Inspiration Templates (Tap to Populate):", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(6.dp))
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                TemplateChip(
                    title = "⚡ The Fast-Paced Operator",
                    snippet = "Peak focus from 7am-11am. Handle high-velocity triage with rapid action. Dislike slow meetings. Decompress through intense training. Decide fast with directional signal.",
                    onSelect = onSelectTemplate
                )
                TemplateChip(
                    title = "🧠 The Deep-Focus Craftsperson",
                    snippet = "Morning reserved for uninterrupted deep flow. Break complex challenges into modular architectures. Decompress through solitary reading and structured debriefing.",
                    onSelect = onSelectTemplate
                )
                TemplateChip(
                    title = "🌐 The Strategic Catalyst",
                    snippet = "Synthesize ideas across multidisciplinary domains. Energy peaks in mid-day and late night. Navigate ambiguity by mapping asymmetric upside and minimizing irreversibility.",
                    onSelect = onSelectTemplate
                )
            }
        }

        // Text Area
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text("Your Cognitive Flow & Rhythm Narrative", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(8.dp))

                    OutlinedTextField(
                        value = narrativeText,
                        onValueChange = onNarrativeChange,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(180.dp)
                            .testTag("genesis_day_narrative_input"),
                        placeholder = {
                            Text("Describe your typical morning routine, decision peaks, emotional blockers, and how you reset...")
                        },
                        shape = RoundedCornerShape(12.dp)
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "Word count: ${narrativeText.split("\\s+".toRegex()).filter { it.isNotBlank() }.size} words • Analyzed by Gemini for cognitive cadence",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        // Next Button
        item {
            Button(
                onClick = onNext,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .testTag("genesis_step3_next"),
                shape = RoundedCornerShape(12.dp)
            ) {
                Text("Continue to Decision Stress Test (4/5)")
                Spacer(Modifier.width(8.dp))
                Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null)
            }
        }
    }
}

@Composable
fun TemplateChip(
    title: String,
    snippet: String,
    onSelect: (String) -> Unit
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onSelect(snippet) }
    ) {
        Column(modifier = Modifier.padding(10.dp)) {
            Text(title, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
            Text(snippet, style = MaterialTheme.typography.bodySmall, maxLines = 2, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

// -----------------------------------------------------------------------------------------
// STEP 4: DECISION STRESS TEST SCENARIOS
// -----------------------------------------------------------------------------------------
@Composable
fun StressTestStep(
    choiceScenario1: String,
    onChoice1Change: (String) -> Unit,
    choiceScenario2: String,
    onChoice2Change: (String) -> Unit,
    choiceScenario3: String,
    onChoice3Change: (String) -> Unit,
    isCalibrating: Boolean,
    onSynthesize: () -> Unit
) {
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
                    Icon(
                        Icons.Default.Bolt,
                        contentDescription = null,
                        modifier = Modifier.size(32.dp),
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text(
                            text = "Phase 4: Decision Stress-Test Scenarios",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                        Text(
                            text = "Respond to 3 quick dilemmas to calibrate your subconscious risk profile and conflict heuristics.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.9f)
                        )
                    }
                }
            }
        }

        // Scenario 1
        item {
            ScenarioCard(
                scenarioNumber = "1",
                title = "The Asymmetric Opportunity",
                description = "You receive an unexpected offer for a high-visibility project with 80% chance of breakout success, but 20% risk of visible setback.",
                optionA = "Seize the breakthrough high-upside venture immediately",
                optionB = "Negotiate a safer scoped pilot to limit public exposure",
                selectedChoice = choiceScenario1,
                onSelectChoice = onChoice1Change
            )
        }

        // Scenario 2
        item {
            ScenarioCard(
                scenarioNumber = "2",
                title = "The Critical Flaw & Candor Test",
                description = "During a crucial group planning session, an influential peer proposes a strategy that you know has a hidden mathematical flaw.",
                optionA = "Directly and candidly highlight the fatal flaw immediately",
                optionB = "Address the concern in private later to protect relationship harmony",
                selectedChoice = choiceScenario2,
                onSelectChoice = onChoice2Change
            )
        }

        // Scenario 3
        item {
            ScenarioCard(
                scenarioNumber = "3",
                title = "The Sunk Cost Crossroads",
                description = "You have dedicated 3 months of nights and weekends to an initiative, but early signal shows only lukewarm interest.",
                optionA = "Pivot immediately to a new hypothesis to preserve time capital",
                optionB = "Double down for another 60 days to test deeper optimization",
                selectedChoice = choiceScenario3,
                onSelectChoice = onChoice3Change
            )
        }

        // Action Button: Synthesize Persona Blueprint
        item {
            if (isCalibrating) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
                ) {
                    Column(
                        modifier = Modifier.padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.height(12.dp))
                        Text(
                            text = "Synthesizing Cognitive Persona Blueprint...",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Analyzing communication cadence, value hierarchies, and decision stress responses with Gemini AI.",
                            style = MaterialTheme.typography.bodySmall,
                            textAlign = TextAlign.Center,
                            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f)
                        )
                    }
                }
            } else {
                Button(
                    onClick = onSynthesize,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(54.dp)
                        .testTag("genesis_synthesize_button"),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
                ) {
                    Icon(Icons.Default.AutoAwesome, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Synthesize My Second Persona Blueprint", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                }
            }
        }
    }
}

@Composable
fun ScenarioCard(
    scenarioNumber: String,
    title: String,
    description: String,
    optionA: String,
    optionB: String,
    selectedChoice: String,
    onSelectChoice: (String) -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(16.dp)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.secondary,
                    modifier = Modifier.size(24.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(scenarioNumber, color = MaterialTheme.colorScheme.onSecondary, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    }
                }
                Spacer(Modifier.width(8.dp))
                Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.height(6.dp))
            Text(description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(12.dp))

            // Option A
            val isASelected = selectedChoice == optionA
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = if (isASelected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onSelectChoice(optionA) }
            ) {
                Row(modifier = Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = if (isASelected) Icons.Default.CheckCircle else Icons.Default.Bolt,
                        contentDescription = null,
                        tint = if (isASelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = optionA,
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = if (isASelected) FontWeight.Bold else FontWeight.Normal
                    )
                }
            }

            Spacer(Modifier.height(6.dp))

            // Option B
            val isBSelected = selectedChoice == optionB
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = if (isBSelected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onSelectChoice(optionB) }
            ) {
                Row(modifier = Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = if (isBSelected) Icons.Default.CheckCircle else Icons.Default.Shield,
                        contentDescription = null,
                        tint = if (isBSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = optionB,
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = if (isBSelected) FontWeight.Bold else FontWeight.Normal
                    )
                }
            }
        }
    }
}

// -----------------------------------------------------------------------------------------
// STEP 5: BLUEPRINT REVEAL & ACTIVATION
// -----------------------------------------------------------------------------------------
@Composable
fun BlueprintRevealStep(
    blueprint: PersonaBlueprintResult,
    dayInLifeSummary: String,
    onSpeak: (String) -> Unit,
    onSaveAndActivate: (PersonaBlueprintResult) -> Unit
) {
    var personaName by remember { mutableStateOf(blueprint.name) }
    var formalityVal by remember { mutableFloatStateOf(blueprint.formalityScore.toFloat()) }
    var expressivenessVal by remember { mutableFloatStateOf(blueprint.expressivenessScore.toFloat()) }
    var directnessVal by remember { mutableFloatStateOf(blueprint.directnessScore.toFloat()) }
    var analyticalVal by remember { mutableFloatStateOf(blueprint.analyticalDepthScore.toFloat()) }
    var riskVal by remember { mutableFloatStateOf(blueprint.riskToleranceScore.toFloat()) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Archetype Reveal Banner
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = Color.Unspecified)
            ) {
                Box(
                    modifier = Modifier
                        .background(
                            Brush.linearGradient(
                                colors = listOf(
                                    MaterialTheme.colorScheme.primaryContainer,
                                    MaterialTheme.colorScheme.tertiaryContainer
                                )
                            )
                        )
                        .padding(20.dp)
                ) {
                    Column {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = MaterialTheme.colorScheme.primary
                            ) {
                                Text(
                                    text = "CALIBRATION COMPLETE",
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onPrimary,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            IconButton(onClick = { onSpeak(blueprint.communicationBio) }) {
                                Icon(Icons.Default.VolumeUp, contentDescription = "Listen", tint = MaterialTheme.colorScheme.primary)
                            }
                        }

                        Spacer(Modifier.height(10.dp))
                        Text(
                            text = blueprint.archetypeName,
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "Stage: Echo Persona (Calibrated Baseline)",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(Modifier.height(12.dp))
                        Text(
                            text = blueprint.communicationBio,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.9f)
                        )
                    }
                }
            }
        }

        // Persona Name Customization
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text("Second Persona Name", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = personaName,
                        onValueChange = { personaName = it },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("genesis_persona_name_input"),
                        shape = RoundedCornerShape(12.dp),
                        leadingIcon = { Icon(Icons.Default.Psychology, contentDescription = null, tint = MaterialTheme.colorScheme.primary) }
                    )
                }
            }
        }

        // Decision Superpower & Heuristic Highlights
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Card(
                    modifier = Modifier.weight(1f),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Lightbulb, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Superpower", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(blueprint.decisionSuperpower, style = MaterialTheme.typography.bodySmall)
                    }
                }

                Card(
                    modifier = Modifier.weight(1f),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Bolt, contentDescription = null, tint = MaterialTheme.colorScheme.secondary, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Primary Heuristic", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(blueprint.primaryHeuristic, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }

        // Trait Matrix Radar & Fine-Tuning
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Tune, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(8.dp))
                        Text("Calibrated Matrix (Fine-Tune Anytime)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    }
                    Spacer(Modifier.height(10.dp))

                    DnaSliderItem("Formality Score", "Casual", "Formal", formalityVal, { formalityVal = it }, "genesis_reveal_formality")
                    DnaSliderItem("Emotional Expressiveness", "Stoic", "Passionate", expressivenessVal, { expressivenessVal = it }, "genesis_reveal_expressiveness")
                    DnaSliderItem("Directness Score", "Diplomatic", "Direct", directnessVal, { directnessVal = it }, "genesis_reveal_directness")
                    DnaSliderItem("Analytical Depth", "Intuitive", "Analytical", analyticalVal, { analyticalVal = it }, "genesis_reveal_analytical")
                    DnaSliderItem("Risk Tolerance", "Cautious", "Bold", riskVal, { riskVal = it }, "genesis_reveal_risk")
                }
            }
        }

        // Values & Biases
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f)),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text("Core Values Anchors: ${blueprint.coreValues}", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(4.dp))
                    Text("Monitored Cognitive Biases: ${blueprint.decisionBiases}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }

        // Activate Button
        item {
            Button(
                onClick = {
                    val finalBlueprint = blueprint.copy(
                        name = personaName,
                        formalityScore = formalityVal.toInt(),
                        expressivenessScore = expressivenessVal.toInt(),
                        directnessScore = directnessVal.toInt(),
                        analyticalDepthScore = analyticalVal.toInt(),
                        riskToleranceScore = riskVal.toInt()
                    )
                    onSaveAndActivate(finalBlueprint)
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp)
                    .testTag("genesis_activate_persona_button"),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
            ) {
                Icon(Icons.Default.CheckCircle, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("Activate Calibrated Second Persona", fontWeight = FontWeight.Bold, fontSize = 15.sp)
            }
        }
    }
}
