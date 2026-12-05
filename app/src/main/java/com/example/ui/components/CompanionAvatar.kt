package com.example.ui.components

import android.graphics.BitmapFactory
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.model.AvatarAura
import com.example.data.model.AvatarMorphStage
import com.example.data.model.AvatarPalette
import com.example.data.model.AvatarShape
import java.io.File
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

@Composable
fun CompanionAvatar(
    shapeKey: String,
    auraKey: String,
    paletteKey: String,
    modifier: Modifier = Modifier,
    size: Dp = 56.dp,
    evolutionStage: String = "",
    totalXp: Int = 120,
    isSpeaking: Boolean = false,
    contentDescriptionText: String = "Companion avatar"
) {
    CompanionAvatar(
        shape = AvatarShape.fromKey(shapeKey),
        aura = AvatarAura.fromKey(auraKey),
        palette = AvatarPalette.fromKey(paletteKey),
        modifier = modifier,
        size = size,
        evolutionStage = evolutionStage,
        totalXp = totalXp,
        evolveWithXp = AvatarShape.isEvolvingKey(shapeKey),
        isSpeaking = isSpeaking,
        customPhotoPath = AvatarShape.extractCustomPhotoPath(shapeKey),
        contentDescriptionText = contentDescriptionText
    )
}

@Composable
fun CompanionAvatar(
    shape: AvatarShape,
    aura: AvatarAura,
    palette: AvatarPalette,
    modifier: Modifier = Modifier,
    size: Dp = 56.dp,
    evolutionStage: String = "",
    totalXp: Int = 120,
    evolveWithXp: Boolean = false,
    isSpeaking: Boolean = false,
    customPhotoPath: String = "",
    contentDescriptionText: String = "Companion avatar"
) {
    val infiniteTransition = rememberInfiniteTransition(label = "companion_avatar_anim")

    val pulsePhase by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = if (isSpeaking) 700 else 2600, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulse_phase"
    )

    val orbitAngle by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = if (isSpeaking) 4500 else 10000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "orbit_angle"
    )

    val speakingScale by animateFloatAsState(
        targetValue = if (isSpeaking) 1.08f else 1.0f,
        animationSpec = spring(dampingRatio = 0.6f, stiffness = 350f),
        label = "speaking_scale"
    )

    val morphStage = remember(totalXp) { AvatarMorphStage.fromXp(totalXp) }

    val stageComplexity = when {
        totalXp >= 650 || evolutionStage.contains("4") || evolutionStage.contains("Integrated", ignoreCase = true) -> 3
        totalXp >= 350 || evolutionStage.contains("3") || evolutionStage.contains("Synthesizer", ignoreCase = true) -> 2
        totalXp >= 150 || evolutionStage.contains("2") || evolutionStage.contains("Echo", ignoreCase = true) -> 1
        else -> 0
    }

    // Resolve portrait visibility and alpha from evolution toggle & XP
    val portraitAlpha = when {
        !evolveWithXp && shape.isRealistic -> 1.0f
        evolveWithXp && morphStage == AvatarMorphStage.AWAKENING_PORTRAIT -> 0.65f
        evolveWithXp && morphStage == AvatarMorphStage.FULL_REALISTIC -> 1.0f
        else -> 0f
    }

    val drawHumanoidSilhouette = evolveWithXp && (
        morphStage == AvatarMorphStage.HUMANOID_SILHOUETTE ||
            morphStage == AvatarMorphStage.AWAKENING_PORTRAIT
    )

    val geometricCoreShape = if (shape.isRealistic) AvatarShape.ORB else shape

    val customBitmap = remember(customPhotoPath) {
        if (customPhotoPath.isNotBlank() && File(customPhotoPath).exists()) {
            runCatching {
                BitmapFactory.decodeFile(customPhotoPath)?.asImageBitmap()
            }.getOrNull()
        } else {
            null
        }
    }

    val hasPortraitAsset = shape.isRealistic

    Box(
        modifier = modifier
            .size(size)
            .semantics { contentDescription = contentDescriptionText },
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = this.size.width
            val h = this.size.height
            val center = Offset(w / 2f, h / 2f)
            val maxR = minOf(w, h) / 2f

            // 1. Radial Atmosphere Backdrop
            val glowAlpha = when {
                isSpeaking -> 0.44f + 0.18f * pulsePhase
                aura == AvatarAura.CALM_PULSE -> 0.24f + 0.18f * pulsePhase
                else -> 0.28f
            }
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        palette.glowColor.copy(alpha = glowAlpha),
                        palette.primaryColor.copy(alpha = glowAlpha * 0.45f),
                        Color.Transparent
                    ),
                    center = center,
                    radius = maxR
                ),
                radius = maxR,
                center = center
            )

            // 2. Aura Motion Layer
            when (aura) {
                AvatarAura.CALM_PULSE -> {
                    val haloRadius = maxR * (0.76f + 0.09f * pulsePhase) * speakingScale
                    drawCircle(
                        color = palette.glowColor.copy(alpha = 0.48f - 0.14f * pulsePhase),
                        radius = haloRadius,
                        center = center,
                        style = Stroke(width = (maxR * 0.045f).coerceAtLeast(1.5f))
                    )
                    if (stageComplexity >= 1) {
                        drawCircle(
                            color = palette.secondaryColor.copy(alpha = 0.28f),
                            radius = maxR * 0.90f,
                            center = center,
                            style = Stroke(width = (maxR * 0.025f).coerceAtLeast(1f))
                        )
                    }
                }
                AvatarAura.ORBITAL -> {
                    val orbitR = maxR * 0.85f
                    rotate(degrees = orbitAngle, pivot = center) {
                        drawArc(
                            color = palette.glowColor.copy(alpha = 0.78f),
                            startAngle = 15f,
                            sweepAngle = 120f,
                            useCenter = false,
                            topLeft = Offset(center.x - orbitR, center.y - orbitR),
                            size = Size(orbitR * 2, orbitR * 2),
                            style = Stroke(width = (maxR * 0.05f).coerceAtLeast(1.8f), cap = StrokeCap.Round)
                        )
                        drawArc(
                            color = palette.secondaryColor.copy(alpha = 0.62f),
                            startAngle = 200f,
                            sweepAngle = 95f,
                            useCenter = false,
                            topLeft = Offset(center.x - orbitR, center.y - orbitR),
                            size = Size(orbitR * 2, orbitR * 2),
                            style = Stroke(width = (maxR * 0.04f).coerceAtLeast(1.5f), cap = StrokeCap.Round)
                        )
                        drawCircle(
                            color = palette.glowColor,
                            radius = (maxR * 0.065f).coerceAtLeast(2.2f),
                            center = Offset(center.x + orbitR, center.y)
                        )
                    }
                    if (stageComplexity >= 2) {
                        rotate(degrees = -orbitAngle * 0.65f, pivot = center) {
                            val innerOrbit = maxR * 0.72f
                            drawCircle(
                                color = palette.primaryColor.copy(alpha = 0.35f),
                                radius = innerOrbit,
                                center = center,
                                style = Stroke(width = (maxR * 0.022f).coerceAtLeast(1f))
                            )
                        }
                    }
                }
                AvatarAura.SPARK_DRIFT -> {
                    val sparkCount = 4 + stageComplexity
                    val sparkOrbit = maxR * 0.82f
                    for (i in 0 until sparkCount) {
                        val theta = (orbitAngle * PI / 180.0) + (i * 2.0 * PI / sparkCount)
                        val wobble = 0.08f * sin(theta * 2.0 + pulsePhase * PI).toFloat()
                        val sx = center.x + (sparkOrbit * (1f + wobble)) * cos(theta).toFloat()
                        val sy = center.y + (sparkOrbit * (1f + wobble)) * sin(theta).toFloat()
                        drawCircle(
                            color = if (i % 2 == 0) palette.glowColor else palette.secondaryColor,
                            radius = (maxR * (0.048f + 0.02f * pulsePhase)).coerceAtLeast(2f),
                            center = Offset(sx, sy)
                        )
                    }
                }
                AvatarAura.FOCUSED -> {
                    drawCircle(
                        color = palette.glowColor.copy(alpha = if (isSpeaking) 0.78f else 0.48f),
                        radius = maxR * 0.80f * speakingScale,
                        center = center,
                        style = Stroke(width = (maxR * 0.045f).coerceAtLeast(1.5f))
                    )
                }
            }

            if (isSpeaking) {
                drawCircle(
                    color = palette.glowColor.copy(alpha = 0.52f * (1f - pulsePhase)),
                    radius = maxR * (0.74f + 0.24f * pulsePhase),
                    center = center,
                    style = Stroke(width = (maxR * 0.04f).coerceAtLeast(1.5f))
                )
            }

            val coreR = maxR * 0.58f * speakingScale
            val coreBrush = Brush.linearGradient(
                colors = listOf(palette.primaryColor, palette.secondaryColor),
                start = Offset(center.x - coreR, center.y - coreR),
                end = Offset(center.x + coreR, center.y + coreR)
            )

            // 3. Draw Core Stage
            when {
                portraitAlpha >= 0.99f && hasPortraitAsset -> {
                    // Glowing rim backing circle for realistic portrait
                    drawCircle(
                        brush = coreBrush,
                        radius = maxR * 0.65f * speakingScale,
                        center = center
                    )
                }
                drawHumanoidSilhouette -> {
                    // Stage 2 & Stage 3: Luminous Humanoid Silhouette inside orb backdrop
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                palette.primaryColor.copy(alpha = 0.88f),
                                palette.secondaryColor.copy(alpha = 0.92f)
                            ),
                            center = center,
                            radius = maxR * 0.62f * speakingScale
                        ),
                        radius = maxR * 0.62f * speakingScale,
                        center = center
                    )
                    drawHumanoidForm(
                        center = center,
                        coreR = maxR * 0.60f * speakingScale,
                        glowColor = palette.glowColor,
                        secondaryColor = Color.White,
                        pulsePhase = pulsePhase
                    )
                }
                else -> {
                    // Seed Orb or Explicit Geometric Emblem
                    drawGeometricCore(
                        shape = geometricCoreShape,
                        center = center,
                        coreR = coreR,
                        maxR = maxR,
                        coreBrush = coreBrush,
                        palette = palette
                    )
                }
            }
        }

        // 4. Portrait Foreground Image (for Realistic Modes or Awakening/Full XP stages)
        if (portraitAlpha > 0f && hasPortraitAsset) {
            val portraitModifier = Modifier
                .size(size * 0.62f)
                .graphicsLayer {
                    scaleX = speakingScale
                    scaleY = speakingScale
                }
                .clip(CircleShape)
                .border(
                    width = 1.5.dp,
                    brush = Brush.linearGradient(listOf(palette.glowColor, palette.primaryColor)),
                    shape = CircleShape
                )
                .alpha(portraitAlpha)

            if (shape == AvatarShape.CUSTOM_PHOTO && customBitmap != null) {
                Image(
                    bitmap = customBitmap,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = portraitModifier
                )
            } else {
                val resId = when (shape) {
                    AvatarShape.PORTRAIT_MENTOR -> R.drawable.img_avatar_mentor
                    AvatarShape.PORTRAIT_STRATEGIST -> R.drawable.img_avatar_strategist
                    AvatarShape.PORTRAIT_CATALYST,
                    AvatarShape.CUSTOM_PHOTO -> R.drawable.img_avatar_catalyst
                    else -> R.drawable.img_avatar_catalyst
                }
                Image(
                    painter = painterResource(id = resId),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = portraitModifier
                )
            }
        }
    }
}

private fun DrawScope.drawHumanoidForm(
    center: Offset,
    coreR: Float,
    glowColor: Color,
    secondaryColor: Color,
    pulsePhase: Float
) {
    // Radiating neural halo behind humanoid head
    drawCircle(
        color = glowColor.copy(alpha = 0.42f + 0.16f * pulsePhase),
        radius = coreR * 0.36f,
        center = Offset(center.x, center.y - coreR * 0.28f)
    )
    // Head sphere
    drawCircle(
        color = secondaryColor.copy(alpha = 0.92f),
        radius = coreR * 0.24f,
        center = Offset(center.x, center.y - coreR * 0.28f)
    )
    // Sculpted shoulders & upper torso bust clipped comfortably inside core sphere
    val torsoPath = Path().apply {
        moveTo(center.x - coreR * 0.56f, center.y + coreR * 0.72f)
        cubicTo(
            center.x - coreR * 0.56f, center.y + coreR * 0.16f,
            center.x - coreR * 0.24f, center.y + coreR * 0.04f,
            center.x, center.y + coreR * 0.04f
        )
        cubicTo(
            center.x + coreR * 0.24f, center.y + coreR * 0.04f,
            center.x + coreR * 0.56f, center.y + coreR * 0.16f,
            center.x + coreR * 0.56f, center.y + coreR * 0.72f
        )
        close()
    }
    drawPath(
        path = torsoPath,
        color = secondaryColor.copy(alpha = 0.85f)
    )
    // Luminous heart/mind node
    drawCircle(
        color = glowColor,
        radius = coreR * 0.09f,
        center = Offset(center.x, center.y + coreR * 0.34f)
    )
}

private fun DrawScope.drawGeometricCore(
    shape: AvatarShape,
    center: Offset,
    coreR: Float,
    maxR: Float,
    coreBrush: Brush,
    palette: AvatarPalette
) {
    when (shape) {
        AvatarShape.PRISM -> {
            val path = buildPolygonPath(center, coreR, sides = 6, rotationOffsetDeg = -90f)
            drawPath(path = path, brush = coreBrush)
            drawPath(
                path = path,
                color = palette.glowColor.copy(alpha = 0.75f),
                style = Stroke(width = (maxR * 0.04f).coerceAtLeast(1.5f))
            )
            val innerPath = buildPolygonPath(center, coreR * 0.52f, sides = 3, rotationOffsetDeg = -90f)
            drawPath(
                path = innerPath,
                color = Color.White.copy(alpha = 0.32f),
                style = Stroke(width = (maxR * 0.03f).coerceAtLeast(1.2f))
            )
        }
        AvatarShape.LOTUS -> {
            val petalCount = 6
            for (i in 0 until petalCount) {
                val angleRad = (i * 60.0 - 90.0) * PI / 180.0
                val petalCenter = Offset(
                    center.x + (coreR * 0.42f) * cos(angleRad).toFloat(),
                    center.y + (coreR * 0.42f) * sin(angleRad).toFloat()
                )
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            palette.glowColor.copy(alpha = 0.85f),
                            palette.primaryColor.copy(alpha = 0.85f)
                        ),
                        center = petalCenter,
                        radius = coreR * 0.52f
                    ),
                    radius = coreR * 0.46f,
                    center = petalCenter
                )
            }
            drawCircle(
                brush = coreBrush,
                radius = coreR * 0.44f,
                center = center
            )
            drawCircle(
                color = Color.White.copy(alpha = 0.55f),
                radius = coreR * 0.16f,
                center = center
            )
        }
        AvatarShape.STAR -> {
            val starPath = buildStarPath(center, outerR = coreR * 1.06f, innerR = coreR * 0.42f, points = 4)
            drawPath(path = starPath, brush = coreBrush)
            drawPath(
                path = starPath,
                color = Color.White.copy(alpha = 0.65f),
                style = Stroke(width = (maxR * 0.035f).coerceAtLeast(1.4f))
            )
            drawCircle(
                color = palette.glowColor,
                radius = coreR * 0.24f,
                center = center
            )
        }
        AvatarShape.SHIELD -> {
            val shieldPath = Path().apply {
                moveTo(center.x, center.y - coreR * 1.02f)
                lineTo(center.x + coreR * 0.88f, center.y - coreR * 0.52f)
                lineTo(center.x + coreR * 0.72f, center.y + coreR * 0.42f)
                lineTo(center.x, center.y + coreR * 1.04f)
                lineTo(center.x - coreR * 0.72f, center.y + coreR * 0.42f)
                lineTo(center.x - coreR * 0.88f, center.y - coreR * 0.52f)
                close()
            }
            drawPath(path = shieldPath, brush = coreBrush)
            drawPath(
                path = shieldPath,
                color = palette.glowColor.copy(alpha = 0.8f),
                style = Stroke(width = (maxR * 0.04f).coerceAtLeast(1.5f))
            )
            drawLine(
                color = Color.White.copy(alpha = 0.55f),
                start = Offset(center.x - coreR * 0.45f, center.y),
                end = Offset(center.x + coreR * 0.45f, center.y),
                strokeWidth = (maxR * 0.035f).coerceAtLeast(1.4f),
                cap = StrokeCap.Round
            )
            drawCircle(
                color = Color.White.copy(alpha = 0.85f),
                radius = coreR * 0.14f,
                center = Offset(center.x, center.y - coreR * 0.25f)
            )
        }
        else -> {
            // ORB default / Seed Orb
            drawCircle(brush = coreBrush, radius = coreR, center = center)
            drawCircle(
                color = Color.White.copy(alpha = 0.30f),
                radius = coreR * 0.36f,
                center = Offset(center.x - coreR * 0.26f, center.y - coreR * 0.26f)
            )
            drawCircle(
                color = palette.glowColor.copy(alpha = 0.55f),
                radius = coreR * 0.22f,
                center = center
            )
        }
    }
}

private fun buildPolygonPath(
    center: Offset,
    radius: Float,
    sides: Int,
    rotationOffsetDeg: Float
): Path {
    return Path().apply {
        for (i in 0 until sides) {
            val angle = (i * (360f / sides) + rotationOffsetDeg) * PI / 180.0
            val x = center.x + radius * cos(angle).toFloat()
            val y = center.y + radius * sin(angle).toFloat()
            if (i == 0) moveTo(x, y) else lineTo(x, y)
        }
        close()
    }
}

private fun buildStarPath(
    center: Offset,
    outerR: Float,
    innerR: Float,
    points: Int
): Path {
    return Path().apply {
        val step = PI / points
        var angle = -PI / 2.0
        for (i in 0 until points * 2) {
            val r = if (i % 2 == 0) outerR else innerR
            val x = center.x + r * cos(angle).toFloat()
            val y = center.y + r * sin(angle).toFloat()
            if (i == 0) moveTo(x, y) else lineTo(x, y)
            angle += step
        }
        close()
    }
}
