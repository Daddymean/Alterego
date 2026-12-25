package com.example.overlay

import androidx.compose.ui.graphics.Color
import java.util.Locale

/**
 * Expressive emotional states rendered visually on the floating onscreen persona
 * through posture tilt, breathing rhythm, aura hue, and ambient particles.
 */
enum class OverlayMoodEmotion(
    val auraTint: Color,
    val secondaryTint: Color,
    val breathDurationMs: Int,
    val postureTiltDeg: Float,
    val liftDp: Float,
    val accessibilityLabel: String
) {
    RADIANT(
        auraTint = Color(0xFFFBBF24),
        secondaryTint = Color(0xFF34D399),
        breathDurationMs = 2150,
        postureTiltDeg = 2.6f,
        liftDp = -3.0f,
        accessibilityLabel = "uplifted and radiant"
    ),
    SERENE(
        auraTint = Color(0xFF2DD4BF),
        secondaryTint = Color(0xFF60A5FA),
        breathDurationMs = 3400,
        postureTiltDeg = 0f,
        liftDp = 0f,
        accessibilityLabel = "calm and serene"
    ),
    TENDER(
        auraTint = Color(0xFFA78BFA),
        secondaryTint = Color(0xFFF472B6),
        breathDurationMs = 3100,
        postureTiltDeg = -4.2f,
        liftDp = 2.5f,
        accessibilityLabel = "warm and empathetic"
    ),
    FIERY(
        auraTint = Color(0xFFFB7185),
        secondaryTint = Color(0xFFF59E0B),
        breathDurationMs = 1750,
        postureTiltDeg = -1.8f,
        liftDp = -1.5f,
        accessibilityLabel = "focused and energized"
    ),
    CURIOUS(
        auraTint = Color(0xFF38BDF8),
        secondaryTint = Color(0xFF818CF8),
        breathDurationMs = 2650,
        postureTiltDeg = 3.5f,
        liftDp = -0.5f,
        accessibilityLabel = "attentive and curious"
    );

    companion object {
        fun fromMoodLog(moodLabel: String?, moodScore: Int?): OverlayMoodEmotion {
            val normalized = moodLabel.orEmpty().lowercase(Locale.US)
            return when {
                normalized.containsAny("joy", "happy", "great", "grateful", "excited", "inspired", "proud", "energized", "optimistic") -> RADIANT
                normalized.containsAny("calm", "peace", "serene", "grounded", "centered", "content", "balanced", "steady") -> SERENE
                normalized.containsAny("anxious", "stress", "overwhelm", "sad", "down", "tired", "drain", "lonely", "hurt", "worried", "heavy") -> TENDER
                normalized.containsAny("angry", "frustrat", "fired", "driven", "bold", "fierce", "determined", "intense") -> FIERY
                normalized.containsAny("reflect", "curious", "thoughtful", "wonder", "focused") -> CURIOUS
                (moodScore ?: 3) >= 5 -> RADIANT
                (moodScore ?: 3) == 4 -> SERENE
                (moodScore ?: 3) <= 2 -> TENDER
                else -> CURIOUS
            }
        }

        fun fromSpokenText(
            text: String,
            fallback: OverlayMoodEmotion = CURIOUS
        ): OverlayMoodEmotion {
            val lower = text.lowercase(Locale.US)
            return when {
                lower.containsAny(
                    "amazing", "awesome", "happy", "grateful", "excited", "won", "proud",
                    "celebrat", "love this", "breakthrough", "relieved", "energized", "thrilled"
                ) -> RADIANT

                lower.containsAny(
                    "stressed", "anxious", "overwhelmed", "sad", "tired", "exhausted",
                    "worried", "scared", "lonely", "struggling", "burnout", "depressed", "crying", "hurt"
                ) -> TENDER

                lower.containsAny(
                    "angry", "furious", "frustrated", "annoyed", "mad", "fed up",
                    "pissed", "crushing it", "let's go", "determined", "unstoppable"
                ) -> FIERY

                lower.containsAny(
                    "calm", "peaceful", "relaxed", "grounded", "breath", "meditat",
                    "quiet", "steady", "content", "grateful for peace"
                ) -> SERENE

                lower.containsAny("?", "why", "how", "wonder", "think about", "what if") -> CURIOUS
                else -> fallback
            }
        }

        internal fun fromSomaticCue(cue: com.example.data.grim.GrimSomaticCue): OverlayMoodEmotion = when (cue) {
            com.example.data.grim.GrimSomaticCue.BUY -> RADIANT
            com.example.data.grim.GrimSomaticCue.NEGOTIATE,
            com.example.data.grim.GrimSomaticCue.CAUTION -> CURIOUS
            com.example.data.grim.GrimSomaticCue.PASS -> FIERY
        }

        private fun String.containsAny(vararg needles: String): Boolean {
            return needles.any { this.contains(it) }
        }
    }
}

data class VoiceJournalIntent(
    val isJournalCapture: Boolean,
    val content: String = "",
    val capturePreviousUtterance: Boolean = false,
    val inferredMoodLabel: String = "Reflective",
    val inferredMoodScore: Int = 3
)

/**
 * Parses natural spoken utterances from the floating onscreen persona to detect
 * voice-to-journal capture commands and infer emotional tone.
 */
object VoiceJournalIntentParser {
    private val directPrefixPatterns = listOf(
        Regex("^(?:hey\\s+)?(?:please\\s+)?save\\s+(?:this\\s+)?to\\s+(?:my\\s+)?journal[:,\\s-]*(.*)$", RegexOption.IGNORE_CASE),
        Regex("^(?:hey\\s+)?(?:please\\s+)?log\\s+(?:this\\s+)?to\\s+(?:my\\s+)?journal[:,\\s-]*(.*)$", RegexOption.IGNORE_CASE),
        Regex("^(?:hey\\s+)?(?:please\\s+)?add\\s+(?:this\\s+)?to\\s+(?:my\\s+)?journal[:,\\s-]*(.*)$", RegexOption.IGNORE_CASE),
        Regex("^(?:hey\\s+)?(?:please\\s+)?journal\\s+(?:this|entry|note|reflection)[:,\\s-]*(.*)$", RegexOption.IGNORE_CASE),
        Regex("^(?:hey\\s+)?(?:please\\s+)?record\\s+(?:a\\s+)?(?:journal|reflection)[:,\\s-]*(.*)$", RegexOption.IGNORE_CASE),
        Regex("^(?:hey\\s+)?(?:please\\s+)?note\\s+to\\s+(?:my\\s+)?journal[:,\\s-]*(.*)$", RegexOption.IGNORE_CASE),
        Regex("^(?:hey\\s+)?(?:please\\s+)?write\\s+(?:this\\s+)?in\\s+(?:my\\s+)?journal[:,\\s-]*(.*)$", RegexOption.IGNORE_CASE)
    )

    private val backReferencePatterns = listOf(
        Regex(".*\\bsave\\s+(?:that|what\\s+i\\s+just\\s+said)\\s+to\\s+(?:my\\s+)?journal\\b.*", RegexOption.IGNORE_CASE),
        Regex(".*\\bjournal\\s+(?:that|what\\s+i\\s+just\\s+said)\\b.*", RegexOption.IGNORE_CASE),
        Regex(".*\\blog\\s+that\\s+to\\s+(?:my\\s+)?journal\\b.*", RegexOption.IGNORE_CASE)
    )

    private val voiceNotePattern = Regex(
        "^(?:hey\\s+)?(?:please\\s+)?(?:grim\\s+)?(?:voice|field|sourcing)\\s+note[:,\\s-]+(.+)$",
        RegexOption.IGNORE_CASE
    )

    private val stopConversationPatterns = listOf(
        Regex("^(?:stop\\s+listening|goodbye|bye\\s+for\\s+now|that'?s\\s+all|pause\\s+listening|end\\s+conversation|see\\s+you\\s+later)[.!?\\s]*$", RegexOption.IGNORE_CASE)
    )

    fun isStopConversationCommand(spokenText: String): Boolean {
        val trimmed = spokenText.trim()
        return stopConversationPatterns.any { it.matches(trimmed) }
    }

    fun parseVoiceNoteCommand(spokenText: String): String? {
        val trimmed = spokenText.trim()
        val match = voiceNotePattern.matchEntire(trimmed) ?: return null
        return match.groupValues.getOrNull(1)?.trim()?.takeIf { it.isNotEmpty() }
    }

    fun parse(spokenText: String): VoiceJournalIntent {
        val trimmed = spokenText.trim()
        if (trimmed.isBlank()) return VoiceJournalIntent(isJournalCapture = false)

        if (backReferencePatterns.any { it.matches(trimmed) }) {
            return VoiceJournalIntent(
                isJournalCapture = true,
                capturePreviousUtterance = true
            )
        }

        for (pattern in directPrefixPatterns) {
            val match = pattern.find(trimmed)
            if (match != null) {
                val extracted = match.groupValues.getOrNull(1)?.trim().orEmpty()
                if (extracted.isBlank()) {
                    return VoiceJournalIntent(
                        isJournalCapture = true,
                        capturePreviousUtterance = true
                    )
                }
                val (moodLabel, moodScore) = inferMoodFromSpokenText(extracted)
                return VoiceJournalIntent(
                    isJournalCapture = true,
                    content = extracted,
                    capturePreviousUtterance = false,
                    inferredMoodLabel = moodLabel,
                    inferredMoodScore = moodScore
                )
            }
        }

        return VoiceJournalIntent(isJournalCapture = false)
    }

    fun inferMoodFromSpokenText(text: String): Pair<String, Int> {
        val emotion = OverlayMoodEmotion.fromSpokenText(text, fallback = OverlayMoodEmotion.CURIOUS)
        return when (emotion) {
            OverlayMoodEmotion.RADIANT -> "Energized" to 5
            OverlayMoodEmotion.SERENE -> "Calm" to 4
            OverlayMoodEmotion.TENDER -> "Overwhelmed" to 2
            OverlayMoodEmotion.FIERY -> "Driven" to 3
            OverlayMoodEmotion.CURIOUS -> "Reflective" to 3
        }
    }
}
