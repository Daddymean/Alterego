package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.model.CompanionDraftState
import com.example.data.model.PersonaTraitKeys
import com.example.data.model.companionArchetypePresets

@Composable
fun PersonalityCustomizerTabContent(
    draft: CompanionDraftState,
    onPreviewCatchphrase: () -> Unit,
    onUpdate: (CompanionDraftState) -> Unit,
    modifier: Modifier = Modifier
) {
    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            PersonalityCustomizerSections(
                draft = draft,
                onPreviewCatchphrase = onPreviewCatchphrase,
                onUpdate = onUpdate
            )
        }
    }
}

@Composable
fun PersonalityCustomizerSections(
    draft: CompanionDraftState,
    onPreviewCatchphrase: () -> Unit,
    onUpdate: (CompanionDraftState) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Archetype Presets
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = "Archetype Presets",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = "Tap an archetype to tune unlocked traits and cadence while protecting locked sliders.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(companionArchetypePresets) { preset ->
                    val isCurrent = draft.archetypeName.equals(preset.archetypeName, ignoreCase = true)
                    FilterChip(
                        selected = isCurrent,
                        onClick = { onUpdate(draft.applyArchetypePreset(preset)) },
                        leadingIcon = {
                            Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
                        },
                        label = {
                            Column(modifier = Modifier.padding(vertical = 2.dp)) {
                                Text(preset.label, fontWeight = FontWeight.Bold)
                                Text(preset.tagline, style = MaterialTheme.typography.labelSmall)
                            }
                        },
                        modifier = Modifier.testTag("archetype_preset_${preset.id}")
                    )
                }
            }
        }

        // Signature Catchphrase & Greeting
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = "Signature Catchphrase & Greeting",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold
            )
            OutlinedTextField(
                value = draft.customCatchphrase,
                onValueChange = { onUpdate(draft.copy(customCatchphrase = it)) },
                label = { Text("Opening line / Catchphrase") },
                placeholder = { Text("e.g., Let's skip the noise—what's the real trade-off today?") },
                minLines = 2,
                shape = RoundedCornerShape(14.dp),
                trailingIcon = {
                    IconButton(
                        onClick = onPreviewCatchphrase,
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(Icons.AutoMirrored.Filled.VolumeUp, contentDescription = "Speak catchphrase")
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("input_companion_catchphrase")
            )
        }

        // Trait Matrix & Evolution Locks Header
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Trait Matrix & Evolution Locks",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "Pin any trait to prevent automatic journal analysis from overriding your preference.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            val allLocked = draft.lockedTraits.containsAll(PersonaTraitKeys.ALL)
            TextButton(
                onClick = {
                    onUpdate(
                        draft.copy(
                            lockedTraits = if (allLocked) emptySet() else PersonaTraitKeys.ALL.toSet()
                        )
                    )
                },
                modifier = Modifier.testTag("btn_toggle_all_trait_locks")
            ) {
                Text(if (allLocked) "Unlock All" else "Lock All")
            }
        }

        // Trait Sliders Card
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
            shape = RoundedCornerShape(16.dp)
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                LockedTraitSliderRow(
                    label = "Formality (Casual vs. Executive)",
                    value = draft.formalityScore,
                    isLocked = PersonaTraitKeys.FORMALITY in draft.lockedTraits,
                    traitKey = PersonaTraitKeys.FORMALITY,
                    onValueChange = { onUpdate(draft.copy(formalityScore = it)) },
                    onToggleLock = { onUpdate(draft.toggleTraitLock(PersonaTraitKeys.FORMALITY)) }
                )
                LockedTraitSliderRow(
                    label = "Expressiveness (Stoic vs. Warm)",
                    value = draft.expressivenessScore,
                    isLocked = PersonaTraitKeys.EXPRESSIVENESS in draft.lockedTraits,
                    traitKey = PersonaTraitKeys.EXPRESSIVENESS,
                    onValueChange = { onUpdate(draft.copy(expressivenessScore = it)) },
                    onToggleLock = { onUpdate(draft.toggleTraitLock(PersonaTraitKeys.EXPRESSIVENESS)) }
                )
                LockedTraitSliderRow(
                    label = "Directness (Diplomatic vs. Blunt)",
                    value = draft.directnessScore,
                    isLocked = PersonaTraitKeys.DIRECTNESS in draft.lockedTraits,
                    traitKey = PersonaTraitKeys.DIRECTNESS,
                    onValueChange = { onUpdate(draft.copy(directnessScore = it)) },
                    onToggleLock = { onUpdate(draft.toggleTraitLock(PersonaTraitKeys.DIRECTNESS)) }
                )
                LockedTraitSliderRow(
                    label = "Analytical Depth (Intuitive vs. Rigorous)",
                    value = draft.analyticalDepthScore,
                    isLocked = PersonaTraitKeys.ANALYTICAL in draft.lockedTraits,
                    traitKey = PersonaTraitKeys.ANALYTICAL,
                    onValueChange = { onUpdate(draft.copy(analyticalDepthScore = it)) },
                    onToggleLock = { onUpdate(draft.toggleTraitLock(PersonaTraitKeys.ANALYTICAL)) }
                )
                LockedTraitSliderRow(
                    label = "Risk Tolerance (Cautious vs. Bold)",
                    value = draft.riskToleranceScore,
                    isLocked = PersonaTraitKeys.RISK in draft.lockedTraits,
                    traitKey = PersonaTraitKeys.RISK,
                    onValueChange = { onUpdate(draft.copy(riskToleranceScore = it)) },
                    onToggleLock = { onUpdate(draft.toggleTraitLock(PersonaTraitKeys.RISK)) }
                )
            }
        }
    }
}

@Composable
private fun LockedTraitSliderRow(
    label: String,
    value: Int,
    isLocked: Boolean,
    traitKey: String,
    onValueChange: (Int) -> Unit,
    onToggleLock: () -> Unit
) {
    Column {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = if (isLocked) "$value% • Pinned against AI drift" else "$value% • Evolves with reflections",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (isLocked) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            IconButton(
                onClick = onToggleLock,
                modifier = Modifier
                    .size(48.dp)
                    .testTag("lock_trait_$traitKey")
            ) {
                Icon(
                    imageVector = if (isLocked) Icons.Default.Lock else Icons.Default.LockOpen,
                    contentDescription = if (isLocked) "Unlock $traitKey" else "Lock $traitKey",
                    tint = if (isLocked) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        Slider(
            value = value.toFloat(),
            onValueChange = { onValueChange(it.toInt()) },
            valueRange = 0f..100f
        )
    }
}
