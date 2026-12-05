package com.example.overlay

import androidx.compose.animation.animateColorAsState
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
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.example.data.database.PersonaState
import com.example.data.model.AvatarPalette
import com.example.ui.components.CompanionAvatar
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

enum class OverlayConversationState {
    IDLE,
    LISTENING,
    THINKING,
    SPEAKING
}

/**
 * Pure, frameless onscreen persona overlay.
 * Displays ONLY the animated second person with live conversational and emotional aura feedback —
 * no text fields, no menus, no settings, and no chrome.
 */
@Composable
fun FloatingOnscreenPersona(
    persona: PersonaState,
    totalXp: Int,
    conversationState: OverlayConversationState,
    isSpeaking: Boolean,
    moodEmotion: OverlayMoodEmotion = OverlayMoodEmotion.CURIOUS,
    moodReactionsEnabled: Boolean = true,
    overlayScale: Float = 1.0f,
    isTucked: Boolean = false,
    isContinuousActive: Boolean = false,
    journalSavedPulse: Boolean = false,
    modifier: Modifier = Modifier
) {
    val effectiveSpeaking = isSpeaking || conversationState == OverlayConversationState.SPEAKING
    val palette = AvatarPalette.fromKey(persona.avatarPalette)
    val clampedScale = overlayScale.coerceIn(OverlayPreferences.MIN_SCALE, OverlayPreferences.MAX_SCALE)
    val stageSize = 188.dp * clampedScale
    val avatarSize = 152.dp * clampedScale

    val activeAuraColor by animateColorAsState(
        targetValue = if (moodReactionsEnabled) moodEmotion.auraTint else palette.glowColor,
        animationSpec = tween(durationMillis = 700),
        label = "mood_aura_color"
    )
    val activeSecondaryColor by animateColorAsState(
        targetValue = if (moodReactionsEnabled) moodEmotion.secondaryTint else palette.secondaryColor,
        animationSpec = tween(durationMillis = 700),
        label = "mood_secondary_color"
    )

    val infiniteTransition = rememberInfiniteTransition(label = "overlay_persona_presence")

    // Organic breathing drift modulated by current emotional state
    val breathDuration = if (moodReactionsEnabled) moodEmotion.breathDurationMs else 2800
    val breathOffsetDp by infiniteTransition.animateFloat(
        initialValue = -3.5f,
        targetValue = 3.5f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = breathDuration, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "breath_offset"
    )

    // Subtle expressive head/posture sway when listening, thinking, or reacting emotionally
    val swayPhase by infiniteTransition.animateFloat(
        initialValue = -1f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 3600, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "posture_sway"
    )

    // Sonar wave expansion while listening to the user's voice
    val listenWave by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1250, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "listen_wave"
    )

    // Orbital thinking shimmer while Gemini synthesizes a response
    val thinkingAngle by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1600, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "thinking_angle"
    )

    val presenceScale by animateFloatAsState(
        targetValue = when {
            isTucked -> 0.92f
            journalSavedPulse -> 1.11f
            effectiveSpeaking -> 1.05f
            conversationState == OverlayConversationState.LISTENING -> 1.07f
            else -> 1.0f
        },
        animationSpec = spring(dampingRatio = 0.65f, stiffness = 320f),
        label = "presence_scale"
    )

    val targetTiltDeg = when {
        isTucked -> 0f
        conversationState == OverlayConversationState.LISTENING -> 4.0f
        moodReactionsEnabled -> moodEmotion.postureTiltDeg + (swayPhase * 1.4f)
        else -> swayPhase * 1.0f
    }
    val postureTilt by animateFloatAsState(
        targetValue = targetTiltDeg,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = 220f),
        label = "posture_tilt"
    )

    val moodLiftDp by animateFloatAsState(
        targetValue = if (moodReactionsEnabled && !isTucked) moodEmotion.liftDp else 0f,
        animationSpec = spring(dampingRatio = 0.75f, stiffness = 240f),
        label = "mood_lift"
    )

    val contentAlpha by animateFloatAsState(
        targetValue = if (isTucked) 0.72f else 1.0f,
        animationSpec = tween(durationMillis = 280),
        label = "tuck_alpha"
    )

    val moodSnippet = if (moodReactionsEnabled) " Feeling ${moodEmotion.accessibilityLabel}." else ""
    val stateDescription = when {
        isTucked -> "${persona.name} is tucked at the screen edge. Tap to bring back onscreen."
        effectiveSpeaking -> "${persona.name} is speaking.$moodSnippet Tap to interrupt and talk. Pinch to resize. Drag to move."
        conversationState == OverlayConversationState.LISTENING -> "${persona.name} is listening.$moodSnippet Speak now."
        conversationState == OverlayConversationState.THINKING -> "${persona.name} is thinking.$moodSnippet"
        else -> "${persona.name} onscreen companion.$moodSnippet Tap to talk, pinch to resize, drag to dock, or long press to dismiss."
    }

    Box(
        modifier = modifier
            .size(stageSize)
            .graphicsLayer {
                translationY = (breathOffsetDp + moodLiftDp).dp.toPx()
                rotationZ = postureTilt
                scaleX = presenceScale
                scaleY = presenceScale
                alpha = contentAlpha
            }
            .semantics { contentDescription = stateDescription },
        contentAlignment = Alignment.Center
    ) {
        // Pure visual aura & emotional reaction rings (zero text, zero buttons, zero chrome)
        Canvas(modifier = Modifier.fillMaxSize()) {
            val center = Offset(size.width / 2f, size.height / 2f)
            val maxR = size.minDimension / 2f

            // Ambient mood glow & floating emotional motes
            if (moodReactionsEnabled && !isTucked) {
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            activeAuraColor.copy(alpha = 0.24f),
                            activeSecondaryColor.copy(alpha = 0.08f),
                            Color.Transparent
                        ),
                        center = center,
                        radius = maxR * 0.94f
                    ),
                    radius = maxR * 0.94f,
                    center = center
                )

                val moteCount = when (moodEmotion) {
                    OverlayMoodEmotion.RADIANT, OverlayMoodEmotion.FIERY -> 5
                    OverlayMoodEmotion.SERENE, OverlayMoodEmotion.TENDER -> 3
                    OverlayMoodEmotion.CURIOUS -> 4
                }
                val moteOrbit = maxR * 0.87f
                for (i in 0 until moteCount) {
                    val angleRad = ((thinkingAngle * 0.35f) + i * (360f / moteCount)) * PI / 180.0
                    val radialShift = (0.04f * sin(angleRad * 2.0 + listenWave * 2.0 * PI)).toFloat()
                    val mx = center.x + (moteOrbit * (1f + radialShift)) * cos(angleRad).toFloat()
                    val my = center.y + (moteOrbit * (1f + radialShift)) * sin(angleRad).toFloat()
                    drawCircle(
                        color = (if (i % 2 == 0) activeAuraColor else activeSecondaryColor).copy(alpha = 0.58f),
                        radius = (3.0.dp * clampedScale).toPx(),
                        center = Offset(mx, my)
                    )
                }
            }

            // Subtle steady halo while hands-free continuous conversation session is live
            if (isContinuousActive && !isTucked) {
                drawCircle(
                    color = Color(0xFF2DD4BF).copy(alpha = 0.32f),
                    radius = maxR * 0.88f,
                    center = center,
                    style = Stroke(width = (2.2.dp * clampedScale).toPx())
                )
            }

            // Luminous golden ripple right after a voice journal entry is captured & saved
            if (journalSavedPulse) {
                val pulseR = maxR * (0.72f + 0.26f * listenWave)
                drawCircle(
                    color = Color(0xFFFBBF24).copy(alpha = (1f - listenWave) * 0.85f),
                    radius = pulseR,
                    center = center,
                    style = Stroke(width = (5.dp * clampedScale).toPx())
                )
            }

            when {
                conversationState == OverlayConversationState.LISTENING -> {
                    val listeningColor = Color(0xFF2DD4BF)
                    val r1 = maxR * (0.64f + 0.34f * listenWave)
                    val a1 = (1f - listenWave) * 0.65f
                    drawCircle(
                        color = listeningColor.copy(alpha = a1),
                        radius = r1,
                        center = center,
                        style = Stroke(width = (4.dp * clampedScale).toPx())
                    )
                    val secondWave = (listenWave + 0.5f) % 1f
                    val r2 = maxR * (0.64f + 0.34f * secondWave)
                    val a2 = (1f - secondWave) * 0.45f
                    drawCircle(
                        color = listeningColor.copy(alpha = a2),
                        radius = r2,
                        center = center,
                        style = Stroke(width = (3.dp * clampedScale).toPx())
                    )
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                listeningColor.copy(alpha = 0.28f),
                                Color.Transparent
                            ),
                            center = center,
                            radius = maxR * 0.92f
                        ),
                        radius = maxR * 0.92f,
                        center = center
                    )
                }

                conversationState == OverlayConversationState.THINKING -> {
                    val orbitR = maxR * 0.84f
                    rotate(degrees = thinkingAngle, pivot = center) {
                        drawArc(
                            color = activeAuraColor.copy(alpha = 0.88f),
                            startAngle = 0f,
                            sweepAngle = 110f,
                            useCenter = false,
                            topLeft = Offset(center.x - orbitR, center.y - orbitR),
                            size = Size(orbitR * 2f, orbitR * 2f),
                            style = Stroke(width = (4.dp * clampedScale).toPx(), cap = StrokeCap.Round)
                        )
                        drawArc(
                            color = activeSecondaryColor.copy(alpha = 0.65f),
                            startAngle = 180f,
                            sweepAngle = 80f,
                            useCenter = false,
                            topLeft = Offset(center.x - orbitR, center.y - orbitR),
                            size = Size(orbitR * 2f, orbitR * 2f),
                            style = Stroke(width = (3.dp * clampedScale).toPx(), cap = StrokeCap.Round)
                        )
                    }
                }

                effectiveSpeaking -> {
                    val speakGlowR = maxR * (0.82f + 0.12f * listenWave)
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                activeAuraColor.copy(alpha = 0.40f),
                                activeSecondaryColor.copy(alpha = 0.18f),
                                Color.Transparent
                            ),
                            center = center,
                            radius = speakGlowR
                        ),
                        radius = speakGlowR,
                        center = center
                    )
                }
            }
        }

        // The second person themselves — realistic/evolving portrait & living aura
        CompanionAvatar(
            shapeKey = persona.avatarShape,
            auraKey = persona.avatarAura,
            paletteKey = persona.avatarPalette,
            size = avatarSize,
            evolutionStage = persona.evolutionStage,
            totalXp = totalXp,
            isSpeaking = effectiveSpeaking,
            contentDescriptionText = persona.name
        )
    }
}
