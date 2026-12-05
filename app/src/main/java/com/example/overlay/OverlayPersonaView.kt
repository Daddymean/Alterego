package com.example.overlay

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

enum class OverlayConversationState {
    IDLE,
    LISTENING,
    THINKING,
    SPEAKING
}

/**
 * Pure, frameless onscreen persona overlay.
 * Displays ONLY the animated second person with live conversational light/aura feedback —
 * no text fields, no menus, no settings, and no chrome.
 */
@Composable
fun FloatingOnscreenPersona(
    persona: PersonaState,
    totalXp: Int,
    conversationState: OverlayConversationState,
    isSpeaking: Boolean,
    modifier: Modifier = Modifier
) {
    val effectiveSpeaking = isSpeaking || conversationState == OverlayConversationState.SPEAKING
    val palette = AvatarPalette.fromKey(persona.avatarPalette)
    val infiniteTransition = rememberInfiniteTransition(label = "overlay_persona_presence")

    // Subtle organic breathing drift so the onscreen person feels alive
    val breathOffsetDp by infiniteTransition.animateFloat(
        initialValue = -3.5f,
        targetValue = 3.5f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2800, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "breath_offset"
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
            effectiveSpeaking -> 1.05f
            conversationState == OverlayConversationState.LISTENING -> 1.07f
            else -> 1.0f
        },
        animationSpec = spring(dampingRatio = 0.65f, stiffness = 320f),
        label = "presence_scale"
    )

    val stateDescription = when {
        effectiveSpeaking -> "${persona.name} is speaking. Tap to interrupt and talk. Drag to move. Long press to dismiss."
        conversationState == OverlayConversationState.LISTENING -> "${persona.name} is listening. Speak now. Drag to move. Long press to dismiss."
        conversationState == OverlayConversationState.THINKING -> "${persona.name} is thinking. Drag to move. Long press to dismiss."
        else -> "${persona.name} onscreen companion. Tap to talk. Drag to move. Long press to dismiss."
    }

    Box(
        modifier = modifier
            .size(188.dp)
            .graphicsLayer {
                translationY = breathOffsetDp.dp.toPx()
                scaleX = presenceScale
                scaleY = presenceScale
            }
            .semantics { contentDescription = stateDescription },
        contentAlignment = Alignment.Center
    ) {
        // Live conversational state light rings (purely visual, zero text or chrome)
        Canvas(modifier = Modifier.fillMaxSize()) {
            val center = Offset(size.width / 2f, size.height / 2f)
            val maxR = size.minDimension / 2f

            when {
                conversationState == OverlayConversationState.LISTENING -> {
                    val listeningColor = Color(0xFF2DD4BF)
                    val r1 = maxR * (0.64f + 0.34f * listenWave)
                    val a1 = (1f - listenWave) * 0.65f
                    drawCircle(
                        color = listeningColor.copy(alpha = a1),
                        radius = r1,
                        center = center,
                        style = Stroke(width = 4.dp.toPx())
                    )
                    val secondWave = (listenWave + 0.5f) % 1f
                    val r2 = maxR * (0.64f + 0.34f * secondWave)
                    val a2 = (1f - secondWave) * 0.45f
                    drawCircle(
                        color = listeningColor.copy(alpha = a2),
                        radius = r2,
                        center = center,
                        style = Stroke(width = 3.dp.toPx())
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
                            color = palette.glowColor.copy(alpha = 0.88f),
                            startAngle = 0f,
                            sweepAngle = 110f,
                            useCenter = false,
                            topLeft = Offset(center.x - orbitR, center.y - orbitR),
                            size = Size(orbitR * 2f, orbitR * 2f),
                            style = Stroke(width = 4.dp.toPx(), cap = StrokeCap.Round)
                        )
                        drawArc(
                            color = palette.secondaryColor.copy(alpha = 0.65f),
                            startAngle = 180f,
                            sweepAngle = 80f,
                            useCenter = false,
                            topLeft = Offset(center.x - orbitR, center.y - orbitR),
                            size = Size(orbitR * 2f, orbitR * 2f),
                            style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round)
                        )
                    }
                }

                effectiveSpeaking -> {
                    val speakGlowR = maxR * (0.82f + 0.12f * listenWave)
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                palette.glowColor.copy(alpha = 0.36f),
                                palette.primaryColor.copy(alpha = 0.16f),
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
            size = 152.dp,
            evolutionStage = persona.evolutionStage,
            totalXp = totalXp,
            isSpeaking = effectiveSpeaking,
            contentDescriptionText = persona.name
        )
    }
}
