package com.example.ui.components

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddAPhoto
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.model.AvatarAura
import com.example.data.model.AvatarMorphStage
import com.example.data.model.AvatarPalette
import com.example.data.model.AvatarShape
import com.example.data.model.CompanionDraftState

@Composable
fun AvatarCustomizerTabContent(
    draft: CompanionDraftState,
    evolutionStage: String,
    totalXp: Int,
    previewXpOverride: Int?,
    onPreviewXpChange: (Int?) -> Unit,
    onPickCustomPhoto: (Uri) -> Unit,
    onUpdate: (CompanionDraftState) -> Unit,
    modifier: Modifier = Modifier
) {
    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        item {
            AvatarCustomizerSections(
                draft = draft,
                evolutionStage = evolutionStage,
                totalXp = totalXp,
                previewXpOverride = previewXpOverride,
                onPreviewXpChange = onPreviewXpChange,
                onPickCustomPhoto = onPickCustomPhoto,
                onUpdate = onUpdate
            )
        }
    }
}

@Composable
fun AvatarCustomizerSections(
    draft: CompanionDraftState,
    evolutionStage: String,
    totalXp: Int,
    previewXpOverride: Int?,
    onPreviewXpChange: (Int?) -> Unit,
    onPickCustomPhoto: (Uri) -> Unit,
    onUpdate: (CompanionDraftState) -> Unit,
    modifier: Modifier = Modifier
) {
    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri: Uri? ->
        uri?.let(onPickCustomPhoto)
    }

    val effectivePreviewXp = previewXpOverride ?: totalXp
    val currentMorphStage = AvatarMorphStage.fromXp(effectivePreviewXp)

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        // 1. Companion Display Name
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = "Companion Name",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold
            )
            OutlinedTextField(
                value = draft.name,
                onValueChange = { onUpdate(draft.copy(name = it)) },
                label = { Text("Display Name") },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("input_companion_name")
            )
        }

        // 2. XP Metamorphosis (Orb -> Humanoid -> Realistic)
        Card(
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
            border = BorderStroke(
                1.dp,
                if (draft.evolveWithXp) draft.avatarPalette.primaryColor.copy(alpha = 0.45f)
                else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
            )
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
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            Icons.Default.AutoAwesome,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Column {
                            Text(
                                text = "XP Metamorphosis (Orb → Humanoid)",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = if (draft.evolveWithXp) {
                                    "Stage: ${currentMorphStage.label} • Morphs into ${draft.avatarShape.label} as XP climbs"
                                } else {
                                    "Manual mode: selected realistic or geometric look stays fixed"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    Switch(
                        checked = draft.evolveWithXp,
                        onCheckedChange = { enabled ->
                            val nextShape = if (enabled && !draft.avatarShape.isRealistic) {
                                AvatarShape.PORTRAIT_CATALYST
                            } else {
                                draft.avatarShape
                            }
                            onPreviewXpChange(null)
                            onUpdate(draft.copy(evolveWithXp = enabled, avatarShape = nextShape))
                        },
                        modifier = Modifier.testTag("switch_evolve_with_xp")
                    )
                }

                if (draft.evolveWithXp) {
                    val xpProgress = (effectivePreviewXp / 650f).coerceIn(0f, 1f)
                    LinearProgressIndicator(
                        progress = { xpProgress },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(3.dp))
                    )

                    // Interactive milestone preview strip
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        val stageSampleXps = listOf(
                            AvatarMorphStage.SEED_ORB to 100,
                            AvatarMorphStage.HUMANOID_SILHOUETTE to 220,
                            AvatarMorphStage.AWAKENING_PORTRAIT to 450,
                            AvatarMorphStage.FULL_REALISTIC to 700
                        )
                        stageSampleXps.forEach { (stage, sampleXp) ->
                            val isActiveStage = currentMorphStage == stage
                            Surface(
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable {
                                        onPreviewXpChange(if (previewXpOverride == sampleXp) null else sampleXp)
                                    }
                                    .testTag("morph_stage_${stage.name.lowercase()}"),
                                shape = RoundedCornerShape(10.dp),
                                color = if (isActiveStage) MaterialTheme.colorScheme.primaryContainer
                                else MaterialTheme.colorScheme.surface,
                                border = if (isActiveStage) BorderStroke(1.dp, MaterialTheme.colorScheme.primary) else null
                            ) {
                                Column(
                                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    Text(
                                        text = stage.label.split(" ").first(),
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = if (isActiveStage) FontWeight.Bold else FontWeight.Medium,
                                        color = if (isActiveStage) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = stage.thresholdLabel,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }

                    if (previewXpOverride != null) {
                        Text(
                            text = "Previewing ${currentMorphStage.label} ($previewXpOverride XP) • Tap stage again to return to your live ${totalXp} XP",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }
        }

        // 3. Realistic Humanoid Portraits (+ Custom Photo Picker)
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (draft.evolveWithXp) "Target Realistic Identity" else "Realistic Persona Portraits",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Photorealistic human avatars or upload your own photo",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                items(AvatarShape.realisticPresets) { portrait ->
                    val selected = draft.avatarShape == portrait
                    val scale by animateFloatAsState(
                        targetValue = if (selected) 1.03f else 1.0f,
                        animationSpec = spring(),
                        label = "portrait_scale"
                    )
                    Card(
                        modifier = Modifier
                            .width(118.dp)
                            .scale(scale)
                            .clickable {
                                onUpdate(draft.copy(avatarShape = portrait))
                            }
                            .testTag("shape_option_${portrait.key}"),
                        shape = RoundedCornerShape(16.dp),
                        border = if (selected) BorderStroke(2.dp, draft.avatarPalette.primaryColor) else BorderStroke(
                            1.dp,
                            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
                        ),
                        colors = CardDefaults.cardColors(
                            containerColor = if (selected) {
                                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                            } else {
                                MaterialTheme.colorScheme.surfaceContainer
                            }
                        )
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(10.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            CompanionAvatar(
                                shape = portrait,
                                aura = draft.avatarAura,
                                palette = draft.avatarPalette,
                                size = 54.dp,
                                evolutionStage = evolutionStage,
                                totalXp = totalXp,
                                evolveWithXp = false,
                                contentDescriptionText = portrait.label
                            )
                            Text(
                                text = portrait.label,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = portrait.subtitle,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                // Custom Photo Picker Card
                item {
                    val isCustomSelected = draft.avatarShape == AvatarShape.CUSTOM_PHOTO && draft.customPhotoPath.isNotBlank()
                    Card(
                        modifier = Modifier
                            .width(118.dp)
                            .clickable {
                                photoPickerLauncher.launch(
                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                )
                            }
                            .testTag("btn_pick_custom_avatar_photo"),
                        shape = RoundedCornerShape(16.dp),
                        border = if (isCustomSelected) BorderStroke(2.dp, draft.avatarPalette.primaryColor) else BorderStroke(
                            1.dp,
                            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                        ),
                        colors = CardDefaults.cardColors(
                            containerColor = if (isCustomSelected) {
                                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                            } else {
                                MaterialTheme.colorScheme.surfaceContainer
                            }
                        )
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(10.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            if (isCustomSelected) {
                                CompanionAvatar(
                                    shape = AvatarShape.CUSTOM_PHOTO,
                                    aura = draft.avatarAura,
                                    palette = draft.avatarPalette,
                                    size = 54.dp,
                                    evolutionStage = evolutionStage,
                                    totalXp = totalXp,
                                    evolveWithXp = false,
                                    customPhotoPath = draft.customPhotoPath,
                                    contentDescriptionText = "Custom photo avatar"
                                )
                            } else {
                                Surface(
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.primaryContainer,
                                    modifier = Modifier.size(54.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            Icons.Default.AddAPhoto,
                                            contentDescription = "Choose Photo",
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(22.dp)
                                        )
                                    }
                                }
                            }
                            Text(
                                text = "Custom Photo",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = if (isCustomSelected) "Tap to change" else "Photo Picker",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }

        // 4. Abstract Geometric Emblems (Direct fixed forms)
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                text = "Abstract Geometric Forms",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold
            )
            LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                items(AvatarShape.geometricPresets) { shape ->
                    val selected = !draft.evolveWithXp && draft.avatarShape == shape
                    val scale by animateFloatAsState(
                        targetValue = if (selected) 1.03f else 1.0f,
                        animationSpec = spring(),
                        label = "shape_scale"
                    )
                    Card(
                        modifier = Modifier
                            .width(114.dp)
                            .scale(scale)
                            .clickable {
                                onPreviewXpChange(null)
                                onUpdate(draft.copy(avatarShape = shape, evolveWithXp = false))
                            }
                            .testTag("shape_option_${shape.key}"),
                        shape = RoundedCornerShape(16.dp),
                        border = if (selected) BorderStroke(2.dp, draft.avatarPalette.primaryColor) else BorderStroke(
                            1.dp,
                            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
                        ),
                        colors = CardDefaults.cardColors(
                            containerColor = if (selected) {
                                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                            } else {
                                MaterialTheme.colorScheme.surfaceContainer
                            }
                        )
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(10.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            CompanionAvatar(
                                shape = shape,
                                aura = draft.avatarAura,
                                palette = draft.avatarPalette,
                                size = 46.dp,
                                evolutionStage = evolutionStage,
                                totalXp = totalXp,
                                evolveWithXp = false,
                                contentDescriptionText = shape.label
                            )
                            Text(
                                text = shape.label,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = shape.subtitle,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }

        // 5. Aura Motion
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                text = "Aura Motion",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold
            )
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                AvatarAura.entries.chunked(2).forEach { pair ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        pair.forEach { aura ->
                            val selected = draft.avatarAura == aura
                            Surface(
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 56.dp)
                                    .clickable { onUpdate(draft.copy(avatarAura = aura)) }
                                    .testTag("aura_option_${aura.key}"),
                                shape = RoundedCornerShape(14.dp),
                                border = if (selected) {
                                    BorderStroke(1.5.dp, draft.avatarPalette.primaryColor)
                                } else {
                                    BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                                },
                                color = if (selected) {
                                    draft.avatarPalette.primaryColor.copy(alpha = 0.14f)
                                } else {
                                    MaterialTheme.colorScheme.surfaceContainer
                                }
                            ) {
                                Column(modifier = Modifier.padding(12.dp)) {
                                    Text(
                                        text = aura.label,
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = aura.subtitle,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // 6. Luminous Color Palette
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                text = "Luminous Color Palette",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold
            )
            LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                items(AvatarPalette.entries) { palette ->
                    val selected = draft.avatarPalette == palette
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier
                            .clickable { onUpdate(draft.copy(avatarPalette = palette)) }
                            .padding(4.dp)
                            .testTag("palette_option_${palette.key}")
                    ) {
                        Box(
                            modifier = Modifier
                                .size(52.dp)
                                .clip(CircleShape)
                                .background(
                                    Brush.linearGradient(
                                        listOf(palette.primaryColor, palette.secondaryColor)
                                    )
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            if (selected) {
                                Surface(
                                    shape = CircleShape,
                                    color = Color.Black.copy(alpha = 0.35f),
                                    modifier = Modifier.size(28.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            Icons.Default.Check,
                                            contentDescription = "${palette.label} selected",
                                            tint = Color.White,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }
                        }
                        Text(
                            text = palette.label,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}
