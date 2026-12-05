package com.example.ui.screens

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Business
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.LocalFireDepartment
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.RocketLaunch
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.database.PersonaProfile
import com.example.data.database.PersonaState
import com.example.data.model.AvatarAura
import com.example.data.model.AvatarPalette
import com.example.data.model.AvatarShape
import com.example.ui.PersonaViewModel
import com.example.ui.components.CompanionAvatar

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PersonaStudioDomainsSheet(
    viewModel: PersonaViewModel,
    currentPersona: PersonaState,
    profiles: List<PersonaProfile>,
    totalXp: Int,
    onOpenCreateDomainDialog: () -> Unit,
    onNavigateToWizard: () -> Unit,
    onNavigateToGenesis: () -> Unit,
    onNavigateToVault: () -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val context = LocalContext.current

    var sunkCostSlider by remember(currentPersona) { mutableFloatStateOf(currentPersona.biasSensitivitySunkCost.toFloat()) }
    var overconfidenceSlider by remember(currentPersona) { mutableFloatStateOf(currentPersona.biasSensitivityOverconfidence.toFloat()) }
    var lossAversionSlider by remember(currentPersona) { mutableFloatStateOf(currentPersona.biasSensitivityLossAversion.toFloat()) }
    var customHeuristicText by remember(currentPersona) { mutableStateOf(currentPersona.customPromptModifier) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.88f)
                .navigationBarsPadding(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Domains, Labs & Cognitive Unlocks",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Switch domain doubles, launch setup labs, or tune XP-unlocked modes.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    TextButton(onClick = onDismiss) {
                        Text("Close")
                    }
                }
            }

            // Guided Setup & Genesis shortcuts
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            onDismiss()
                            onNavigateToWizard()
                        },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("btn_studio_launch_wizard")
                    ) {
                        Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Persona Wizard")
                    }

                    OutlinedButton(
                        onClick = {
                            onDismiss()
                            onNavigateToGenesis()
                        },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.Tune, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Genesis Lab")
                    }
                }
            }

            // Domain Doubles Carousel
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Domain Doubles (${profiles.size})",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )

                        TextButton(
                            onClick = onOpenCreateDomainDialog,
                            modifier = Modifier.testTag("create_custom_persona_btn")
                        ) {
                            Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("New Domain")
                        }
                    }

                    if (profiles.isEmpty()) {
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                        ) {
                            Text(
                                text = "Initializing starter persona doubles...",
                                modifier = Modifier.padding(16.dp),
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                    } else {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            items(profiles) { profile ->
                                val isSelected = currentPersona.domainCategory == profile.domainCategory &&
                                    currentPersona.name == profile.name
                                DomainProfileCard(
                                    profile = profile,
                                    totalXp = totalXp,
                                    isSelected = isSelected,
                                    onSelect = {
                                        viewModel.switchActivePersonaProfile(profile.id)
                                        Toast.makeText(context, "Activated ${profile.name}", Toast.LENGTH_SHORT).show()
                                        onDismiss()
                                    }
                                )
                            }
                        }
                    }
                }
            }

            // Feature Unlocks Header
            item {
                Text(
                    text = "Progression & Cognitive Unlocks",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
            }

            // UNLOCK 1: Devil's Advocate
            item {
                FeatureUnlockCard(
                    title = "Contrarian Dialectic (Devil's Advocate)",
                    description = "Forces the persona to aggressively challenge assumptions and stress-test decisions.",
                    icon = Icons.Default.LocalFireDepartment,
                    isUnlocked = totalXp >= 150,
                    unlockRequirementText = "Unlocks at Level 2 (150 XP)",
                    containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.35f)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (currentPersona.devilsAdvocateEnabled) "Contrarian Sparring ACTIVE" else "Standard Emulation Active",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                color = if (currentPersona.devilsAdvocateEnabled) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = if (currentPersona.devilsAdvocateEnabled) "Actively counter-argues in chat" else "Mirrors natural cadence",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        Switch(
                            checked = currentPersona.devilsAdvocateEnabled,
                            onCheckedChange = { viewModel.toggleDevilsAdvocate(it) },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = MaterialTheme.colorScheme.error,
                                checkedTrackColor = MaterialTheme.colorScheme.errorContainer
                            ),
                            modifier = Modifier.testTag("devils_advocate_switch")
                        )
                    }
                }
            }

            // UNLOCK 2: Multi-Persona Domain Hub
            item {
                FeatureUnlockCard(
                    title = "Multi-Persona Domain Hub",
                    description = "Synthesize bespoke AI personas for Business, Social, Creative, or custom domains.",
                    icon = Icons.Default.Palette,
                    isUnlocked = totalXp >= 350,
                    unlockRequirementText = "Unlocks at Level 3 (350 XP)",
                    containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.35f)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "${profiles.size} domain doubles active",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium
                        )

                        Button(
                            onClick = onOpenCreateDomainDialog,
                            modifier = Modifier.testTag("hub_generate_persona_btn")
                        ) {
                            Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Generate")
                        }
                    }
                }
            }

            // UNLOCK 3: Bias Sensitivity Matrix
            item {
                FeatureUnlockCard(
                    title = "Cognitive Bias Sensitivity Matrix",
                    description = "Fine-tune individual bias detection thresholds to counteract decision traps.",
                    icon = Icons.Default.Shield,
                    isUnlocked = totalXp >= 650,
                    unlockRequirementText = "Unlocks at Level 4 (650 XP)",
                    containerColor = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.35f)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        BiasSensitivitySlider(
                            label = "Sunk Cost Resistance",
                            value = sunkCostSlider,
                            onValueChange = { sunkCostSlider = it },
                            onFinished = {
                                viewModel.updatePersonaBiasSensitivity(
                                    sunkCostSlider.toInt(),
                                    overconfidenceSlider.toInt(),
                                    lossAversionSlider.toInt()
                                )
                            }
                        )
                        BiasSensitivitySlider(
                            label = "Overconfidence Damping",
                            value = overconfidenceSlider,
                            onValueChange = { overconfidenceSlider = it },
                            onFinished = {
                                viewModel.updatePersonaBiasSensitivity(
                                    sunkCostSlider.toInt(),
                                    overconfidenceSlider.toInt(),
                                    lossAversionSlider.toInt()
                                )
                            }
                        )
                        BiasSensitivitySlider(
                            label = "Loss Aversion Threshold",
                            value = lossAversionSlider,
                            onValueChange = { lossAversionSlider = it },
                            onFinished = {
                                viewModel.updatePersonaBiasSensitivity(
                                    sunkCostSlider.toInt(),
                                    overconfidenceSlider.toInt(),
                                    lossAversionSlider.toInt()
                                )
                            }
                        )
                    }
                }
            }

            // UNLOCK 4: Neural Heuristic Forge
            item {
                FeatureUnlockCard(
                    title = "Neural Heuristic Forge",
                    description = "Inject custom decision heuristics directly into the persona's prompt matrix.",
                    icon = Icons.Default.RocketLaunch,
                    isUnlocked = totalXp >= 1000,
                    unlockRequirementText = "Unlocks at Level 5 (1000 XP)",
                    containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = customHeuristicText,
                            onValueChange = { customHeuristicText = it },
                            label = { Text("Custom Prompt Heuristic") },
                            placeholder = { Text("e.g. Always evaluate second-order effects first.") },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("custom_heuristic_input"),
                            minLines = 2
                        )

                        Button(
                            onClick = {
                                viewModel.updateCustomNeuralHeuristic(customHeuristicText)
                                Toast.makeText(context, "Neural Heuristic Injected!", Toast.LENGTH_SHORT).show()
                            },
                            modifier = Modifier.align(Alignment.End)
                        ) {
                            Text("Save Heuristic")
                        }
                    }
                }
            }

            // Permissioned Phone Data Learning Shortcut
            item {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            onDismiss()
                            onNavigateToVault()
                        }
                        .testTag("studio_phone_learning_card"),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f))
                ) {
                    Row(
                        modifier = Modifier.padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                            Icon(
                                Icons.Default.Shield,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.secondary,
                                modifier = Modifier.size(28.dp)
                            )
                            Spacer(Modifier.width(12.dp))
                            Column {
                                Text(
                                    text = "Permissioned Phone Learning",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "On-device PII scrubbing for Calendar, docs & photos.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        Spacer(Modifier.width(8.dp))
                        OutlinedButton(
                            onClick = {
                                onDismiss()
                                onNavigateToVault()
                            },
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.testTag("btn_studio_open_phone_learning")
                        ) {
                            Text("Privacy Vault", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BiasSensitivitySlider(
    label: String,
    value: Float,
    onValueChange: (Float) -> Unit,
    onFinished: () -> Unit
) {
    Column {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(label, style = MaterialTheme.typography.labelMedium)
            Text("${value.toInt()}%", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
        }
        Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = 0f..100f,
            onValueChangeFinished = onFinished
        )
    }
}

@Composable
fun DomainProfileCard(
    profile: PersonaProfile,
    totalXp: Int = 120,
    isSelected: Boolean,
    onSelect: () -> Unit
) {
    Card(
        modifier = Modifier
            .width(180.dp)
            .clickable { onSelect() }
            .testTag("domain_card_${profile.domainCategory}"),
        shape = RoundedCornerShape(16.dp),
        border = if (isSelected) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null,
        colors = CardDefaults.cardColors(
            containerColor = if (isSelected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f)
            else MaterialTheme.colorScheme.surfaceContainer
        )
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                CompanionAvatar(
                    shapeKey = profile.avatarShape,
                    auraKey = profile.avatarAura,
                    paletteKey = profile.avatarPalette,
                    totalXp = totalXp,
                    size = 36.dp,
                    evolutionStage = profile.evolutionStage,
                    isSpeaking = false,
                    contentDescriptionText = "${profile.name} avatar"
                )

                if (isSelected) {
                    Icon(
                        Icons.Default.CheckCircle,
                        contentDescription = "Active",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            Text(
                text = profile.name,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                maxLines = 1
            )

            Text(
                text = profile.archetypeName,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1
            )

            Surface(
                shape = RoundedCornerShape(6.dp),
                color = MaterialTheme.colorScheme.surfaceVariant
            ) {
                Text(
                    text = "${profile.domainCategory} Domain",
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                )
            }
        }
    }
}

@Composable
fun FeatureUnlockCard(
    title: String,
    description: String,
    icon: ImageVector,
    isUnlocked: Boolean,
    unlockRequirementText: String,
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainer,
    content: @Composable () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (isUnlocked) containerColor else MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.6f)
        )
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                    Icon(
                        icon,
                        contentDescription = null,
                        tint = if (isUnlocked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                        modifier = Modifier.size(24.dp)
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                }

                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = if (isUnlocked) MaterialTheme.colorScheme.primary.copy(alpha = 0.15f) else MaterialTheme.colorScheme.outlineVariant
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = if (isUnlocked) Icons.Default.Check else Icons.Default.Lock,
                            contentDescription = null,
                            modifier = Modifier.size(12.dp),
                            tint = if (isUnlocked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = if (isUnlocked) "UNLOCKED" else "LOCKED",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = if (isUnlocked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            if (isUnlocked) {
                content()
            } else {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.8f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Default.Lock, contentDescription = null, tint = MaterialTheme.colorScheme.outline, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = unlockRequirementText,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun CreateDomainPersonaDialog(
    isLoading: Boolean,
    onDismiss: () -> Unit,
    onGenerate: (String, String) -> Unit
) {
    var selectedDomain by remember { mutableStateOf("Business") }
    var promptText by remember { mutableStateOf("") }
    val domainOptions = listOf("Business", "Social", "Personal", "Creative", "Custom")

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Generate Custom Domain Persona") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    "Choose a domain focus and describe the posture, tone, or specialty you want your new double to embody.",
                    style = MaterialTheme.typography.bodySmall
                )

                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(domainOptions) { domain ->
                        FilterChip(
                            selected = selectedDomain == domain,
                            onClick = { selectedDomain = domain },
                            label = { Text(domain) }
                        )
                    }
                }

                OutlinedTextField(
                    value = promptText,
                    onValueChange = { promptText = it },
                    label = { Text("Domain Intent & Persona Style") },
                    placeholder = { Text("e.g. A tough negotiation mentor with razor-sharp analytical scrutiny.") },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("custom_persona_prompt_input"),
                    minLines = 3
                )

                if (isLoading) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(24.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Synthesizing domain persona...", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onGenerate(selectedDomain, promptText.ifBlank { "A high-performance $selectedDomain persona double." }) },
                enabled = !isLoading,
                modifier = Modifier.testTag("confirm_create_persona_btn")
            ) {
                Text("Synthesize")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !isLoading) {
                Text("Cancel")
            }
        }
    )
}

fun getDomainIcon(domain: String): ImageVector {
    return when (domain) {
        "Business" -> Icons.Default.Business
        "Social" -> Icons.Default.Forum
        "Creative" -> Icons.Default.Palette
        "Custom" -> Icons.Default.RocketLaunch
        else -> Icons.Default.Psychology
    }
}
