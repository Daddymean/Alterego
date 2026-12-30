package com.example.data.model

import androidx.compose.ui.graphics.Color
import com.example.data.database.PersonaState

enum class AvatarShape(
    val key: String,
    val label: String,
    val subtitle: String,
    val isRealistic: Boolean = false
) {
    PORTRAIT_CATALYST("PORTRAIT_CATALYST", "Aria Catalyst", "Realistic challenger", isRealistic = true),
    PORTRAIT_MENTOR("PORTRAIT_MENTOR", "Elena Mentor", "Realistic sage", isRealistic = true),
    PORTRAIT_STRATEGIST("PORTRAIT_STRATEGIST", "Julian Strategist", "Realistic architect", isRealistic = true),
    CUSTOM_PHOTO("CUSTOM_PHOTO", "Custom Photo", "Personal portrait", isRealistic = true),
    ORB("ORB", "Luminous Orb", "Fluid adaptive core"),
    PRISM("PRISM", "Hex Prism", "Structured & analytical"),
    LOTUS("LOTUS", "Lotus Mandala", "Reflective harmony"),
    STAR("STAR", "Neural Star", "Catalytic clarity"),
    SHIELD("SHIELD", "Horizon Crest", "Stoic anchor");

    companion object {
        const val EVOLVE_PREFIX = "EVOLVE:"
        const val CUSTOM_PREFIX = "CUSTOM_PHOTO:"

        val realisticPresets: List<AvatarShape>
            get() = listOf(PORTRAIT_CATALYST, PORTRAIT_MENTOR, PORTRAIT_STRATEGIST)

        val geometricPresets: List<AvatarShape>
            get() = listOf(ORB, PRISM, LOTUS, STAR, SHIELD)

        fun isEvolvingKey(key: String?): Boolean =
            key?.startsWith(EVOLVE_PREFIX) == true

        fun unwrapEvolvingKey(key: String?): String =
            key?.removePrefix(EVOLVE_PREFIX)?.trim().orEmpty()

        fun isCustomPhotoKey(key: String?): Boolean =
            unwrapEvolvingKey(key).startsWith(CUSTOM_PREFIX)

        fun extractCustomPhotoPath(key: String?): String {
            val unwrapped = unwrapEvolvingKey(key)
            return if (unwrapped.startsWith(CUSTOM_PREFIX)) {
                unwrapped.removePrefix(CUSTOM_PREFIX).trim()
            } else {
                ""
            }
        }

        fun encodeStorageKey(
            shape: AvatarShape,
            customPhotoPath: String,
            evolveWithXp: Boolean = false
        ): String {
            val baseKey = if (shape == CUSTOM_PHOTO && customPhotoPath.isNotBlank()) {
                "$CUSTOM_PREFIX$customPhotoPath"
            } else if (shape == CUSTOM_PHOTO) {
                PORTRAIT_CATALYST.key
            } else {
                shape.key
            }
            return if (evolveWithXp) "$EVOLVE_PREFIX$baseKey" else baseKey
        }

        fun fromKey(key: String?): AvatarShape {
            val unwrapped = unwrapEvolvingKey(key)
            if (unwrapped.startsWith(CUSTOM_PREFIX)) return CUSTOM_PHOTO
            return entries.firstOrNull { it.key.equals(unwrapped, ignoreCase = true) } ?: PORTRAIT_CATALYST
        }
    }
}

enum class AvatarMorphStage(
    val stepIndex: Int,
    val label: String,
    val thresholdLabel: String
) {
    SEED_ORB(0, "Seed Orb", "0–149 XP"),
    HUMANOID_SILHOUETTE(1, "Humanoid Form", "150 XP"),
    AWAKENING_PORTRAIT(2, "Emerging Portrait", "350 XP"),
    FULL_REALISTIC(3, "Realistic Double", "650+ XP");

    companion object {
        fun fromXp(totalXp: Int): AvatarMorphStage = when {
            totalXp >= 650 -> FULL_REALISTIC
            totalXp >= 350 -> AWAKENING_PORTRAIT
            totalXp >= 150 -> HUMANOID_SILHOUETTE
            else -> SEED_ORB
        }
    }
}

enum class AvatarAura(val key: String, val label: String, val subtitle: String) {
    CALM_PULSE("CALM_PULSE", "Calm Pulse", "Gentle breathing halo"),
    ORBITAL("ORBITAL", "Orbital Rings", "Rotating stage arcs"),
    SPARK_DRIFT("SPARK_DRIFT", "Spark Drift", "Floating energy nodes"),
    FOCUSED("FOCUSED", "Focused Core", "Crisp minimal ring");

    companion object {
        fun fromKey(key: String?): AvatarAura =
            entries.firstOrNull { it.key.equals(key, ignoreCase = true) } ?: CALM_PULSE
    }
}

enum class AvatarPalette(
    val key: String,
    val label: String,
    val primaryColor: Color,
    val secondaryColor: Color,
    val glowColor: Color
) {
    AURORA_TEAL(
        key = "AURORA_TEAL",
        label = "Aurora Teal",
        primaryColor = Color(0xFF00BFA5),
        secondaryColor = Color(0xFF2979FF),
        glowColor = Color(0xFF64FFDA)
    ),
    SOLAR_AMBER(
        key = "SOLAR_AMBER",
        label = "Solar Amber",
        primaryColor = Color(0xFFFF8F00),
        secondaryColor = Color(0xFFFF3D00),
        glowColor = Color(0xFFFFD180)
    ),
    CRIMSON_SHADOW(
        key = "CRIMSON_SHADOW",
        label = "Crimson Shadow",
        primaryColor = Color(0xFFD50032),
        secondaryColor = Color(0xFF6A1B9A),
        glowColor = Color(0xFFFF5252)
    ),
    COBALT_SAGE(
        key = "COBALT_SAGE",
        label = "Cobalt Sage",
        primaryColor = Color(0xFF3949AB),
        secondaryColor = Color(0xFF00897B),
        glowColor = Color(0xFF8C9EFF)
    ),
    VIOLET_DUSK(
        key = "VIOLET_DUSK",
        label = "Violet Dusk",
        primaryColor = Color(0xFF7E57C2),
        secondaryColor = Color(0xFFEC407A),
        glowColor = Color(0xFFB388FF)
    ),
    EMERALD_GROVE(
        key = "EMERALD_GROVE",
        label = "Emerald Grove",
        primaryColor = Color(0xFF2E7D32),
        secondaryColor = Color(0xFF00ACC1),
        glowColor = Color(0xFF69F0AE)
    );

    companion object {
        fun fromKey(key: String?): AvatarPalette =
            entries.firstOrNull { it.key.equals(key, ignoreCase = true) } ?: AURORA_TEAL
    }
}

data class GeminiVoiceOption(
    val voiceId: String,
    val displayName: String,
    val timbre: String,
    val styleCategory: String,
    val bestFor: String
) {
    val storageKey: String get() = "${CompanionVoiceHelper.GEMINI_PREFIX}$voiceId"
}

object CompanionVoiceHelper {
    const val BELLBIRD_PREFIX = "bellbird:"
    const val DEFAULT_BELLBIRD_VOICE_ID = "ming-3.0-default"
    const val DEFAULT_OFFLINE_VOICE_KEY = "${BELLBIRD_PREFIX}${DEFAULT_BELLBIRD_VOICE_ID}"
    const val GEMINI_PREFIX = "gemini:"
    const val DEFAULT_GEMINI_VOICE_ID = "Algenib"
    const val DEFAULT_GEMINI_VOICE_KEY = "${GEMINI_PREFIX}Algenib"

    fun isBellbirdVoice(voiceKey: String?): Boolean =
        voiceKey?.startsWith(BELLBIRD_PREFIX, ignoreCase = true) == true

    fun extractBellbirdVoiceId(voiceKey: String?): String {
        if (voiceKey.isNullOrBlank()) return DEFAULT_BELLBIRD_VOICE_ID
        val stripped = if (isBellbirdVoice(voiceKey)) {
            voiceKey.substring(BELLBIRD_PREFIX.length).trim()
        } else {
            voiceKey.trim()
        }
        return stripped.ifBlank { DEFAULT_BELLBIRD_VOICE_ID }
    }

    fun isGeminiVoice(voiceKey: String?): Boolean =
        voiceKey?.startsWith(GEMINI_PREFIX, ignoreCase = true) == true

    fun extractGeminiVoiceId(voiceKey: String?): String {
        if (voiceKey.isNullOrBlank()) return DEFAULT_GEMINI_VOICE_ID
        val stripped = voiceKey.removePrefix(GEMINI_PREFIX).trim()
        return stripped.ifBlank { DEFAULT_GEMINI_VOICE_ID }
    }

    fun findGeminiVoice(voiceKey: String?): GeminiVoiceOption? {
        val id = if (isGeminiVoice(voiceKey)) extractGeminiVoiceId(voiceKey) else voiceKey.orEmpty()
        return geminiVoiceCatalog.firstOrNull { it.voiceId.equals(id, ignoreCase = true) }
    }

    fun displayVoiceLabel(voiceKey: String?): String {
        if (voiceKey.isNullOrBlank()) return "System Default TTS"
        if (isBellbirdVoice(voiceKey)) {
            return "Bellbird Ming 3.0 • ${extractBellbirdVoiceId(voiceKey)}"
        }
        if (isGeminiVoice(voiceKey)) {
            val found = findGeminiVoice(voiceKey)
            return if (found != null) "Gemini • ${found.voiceId} (${found.timbre})"
            else "Gemini • ${extractGeminiVoiceId(voiceKey)}"
        }
        return voiceKey.substringAfterLast("#").take(24)
    }
}

val geminiVoiceCatalog = listOf(
    GeminiVoiceOption("Algenib", "Algenib", "Gravelly", "Warm Studio", "Shadow stoic & candid reflection"),
    GeminiVoiceOption("Kore", "Kore", "Firm", "Studio Alto", "Clear, grounded executive mentor"),
    GeminiVoiceOption("Gacrux", "Gacrux", "Mature", "Deep Warmth", "Calm wisdom & mindful anchor"),
    GeminiVoiceOption("Charon", "Charon", "Informative", "Baritone", "Analytical framing & clarity"),
    GeminiVoiceOption("Fenrir", "Fenrir", "Excitable", "Bold Catalyst", "High-energy lateral sparring"),
    GeminiVoiceOption("Aoede", "Aoede", "Breezy", "Natural Alto", "Conversational daily journal guide"),
    GeminiVoiceOption("Orus", "Orus", "Firm", "Executive", "Decisive business strategist"),
    GeminiVoiceOption("Sulafat", "Sulafat", "Warm", "Empathic", "Compassionate emotional mirror"),
    GeminiVoiceOption("Puck", "Puck", "Upbeat", "Expressive", "Quick-witted creative foil"),
    GeminiVoiceOption("Zephyr", "Zephyr", "Bright", "Conversational", "Uplifting momentum & focus"),
    GeminiVoiceOption("Vindemiatrix", "Vindemiatrix", "Gentle", "Calm Soft", "Reflective evening decompression"),
    GeminiVoiceOption("Umbriel", "Umbriel", "Easy-going", "Candid", "Natural unhurried dialogue"),
    GeminiVoiceOption("Rasalgethi", "Rasalgethi", "Informative", "Measured", "First-principles reasoning"),
    GeminiVoiceOption("Despina", "Despina", "Smooth", "Fluid", "Balanced everyday reflection"),
    GeminiVoiceOption("Achernar", "Achernar", "Soft", "Velvet", "Gentle mindfulness check-ins"),
    GeminiVoiceOption("Enceladus", "Enceladus", "Breathy", "Intimate", "Late-night honest introspection")
)

data class VocalPreset(
    val id: String,
    val label: String,
    val description: String,
    val pitch: Float,
    val speed: Float
)

val companionVocalPresets = listOf(
    VocalPreset(
        id = "warm_mentor",
        label = "Warm Mentor",
        description = "Steady, grounded cadence",
        pitch = 0.95f,
        speed = 0.92f
    ),
    VocalPreset(
        id = "crisp_strategist",
        label = "Crisp Strategist",
        description = "Brisk executive clarity",
        pitch = 1.00f,
        speed = 1.12f
    ),
    VocalPreset(
        id = "calm_stoic",
        label = "Calm Stoic",
        description = "Measured, deeper resonance",
        pitch = 0.82f,
        speed = 0.86f
    ),
    VocalPreset(
        id = "sarcastic_spark",
        label = "Sarcastic Spark",
        description = "Bright, quick-witted bite",
        pitch = 1.10f,
        speed = 1.08f
    )
)

data class PersonalityArchetypePreset(
    val id: String,
    val label: String,
    val archetypeName: String,
    val tagline: String,
    val formality: Int,
    val expressiveness: Int,
    val directness: Int,
    val analytical: Int,
    val risk: Int,
    val sampleCatchphrase: String,
    val recommendedShape: AvatarShape,
    val recommendedPalette: AvatarPalette
)

val companionArchetypePresets = listOf(
    PersonalityArchetypePreset(
        id = "mentor",
        label = "Mentor",
        archetypeName = "The Steady Mentor",
        tagline = "Encouraging, structured guidance",
        formality = 60,
        expressiveness = 70,
        directness = 65,
        analytical = 75,
        risk = 55,
        sampleCatchphrase = "Pause, zoom out, and ask what future-you will thank you for.",
        recommendedShape = AvatarShape.PORTRAIT_MENTOR,
        recommendedPalette = AvatarPalette.AURORA_TEAL
    ),
    PersonalityArchetypePreset(
        id = "rebel",
        label = "Rebel",
        archetypeName = "The Unfiltered Rebel",
        tagline = "Blunt truth & bold leaps",
        formality = 20,
        expressiveness = 80,
        directness = 95,
        analytical = 70,
        risk = 90,
        sampleCatchphrase = "Drop the polite excuses. What are you actually afraid to risk?",
        recommendedShape = AvatarShape.PORTRAIT_CATALYST,
        recommendedPalette = AvatarPalette.CRIMSON_SHADOW
    ),
    PersonalityArchetypePreset(
        id = "philosopher",
        label = "Philosopher",
        archetypeName = "The Stoic Inquisitor",
        tagline = "Deep Socratic questioning",
        formality = 75,
        expressiveness = 45,
        directness = 70,
        analytical = 92,
        risk = 45,
        sampleCatchphrase = "Between stimulus and choice lives your true sovereignty.",
        recommendedShape = AvatarShape.PORTRAIT_STRATEGIST,
        recommendedPalette = AvatarPalette.COBALT_SAGE
    ),
    PersonalityArchetypePreset(
        id = "catalyst",
        label = "Catalyst",
        archetypeName = "The Creative Catalyst",
        tagline = "High energy, lateral leaps",
        formality = 30,
        expressiveness = 92,
        directness = 65,
        analytical = 58,
        risk = 85,
        sampleCatchphrase = "Invert the constraint—what if the obstacle is your unfair edge?",
        recommendedShape = AvatarShape.PORTRAIT_CATALYST,
        recommendedPalette = AvatarPalette.SOLAR_AMBER
    ),
    PersonalityArchetypePreset(
        id = "strategist",
        label = "Strategist",
        archetypeName = "The Precision Strategist",
        tagline = "Crisp logic & asymmetry",
        formality = 85,
        expressiveness = 35,
        directness = 88,
        analytical = 95,
        risk = 68,
        sampleCatchphrase = "70% signal is enough. Price the downside, then move cleanly.",
        recommendedShape = AvatarShape.PORTRAIT_STRATEGIST,
        recommendedPalette = AvatarPalette.VIOLET_DUSK
    ),
    PersonalityArchetypePreset(
        id = "empath",
        label = "Empath",
        archetypeName = "The Compassionate Mirror",
        tagline = "Warm, emotionally attuned",
        formality = 35,
        expressiveness = 88,
        directness = 48,
        analytical = 60,
        risk = 42,
        sampleCatchphrase = "I hear the weight behind your words—let's untangle it gently.",
        recommendedShape = AvatarShape.PORTRAIT_MENTOR,
        recommendedPalette = AvatarPalette.EMERALD_GROVE
    )
)

object PersonaTraitKeys {
    const val FORMALITY = "formality"
    const val EXPRESSIVENESS = "expressiveness"
    const val DIRECTNESS = "directness"
    const val ANALYTICAL = "analytical"
    const val RISK = "risk"

    val ALL = listOf(FORMALITY, EXPRESSIVENESS, DIRECTNESS, ANALYTICAL, RISK)
}

data class CompanionDraftState(
    val name: String,
    val archetypeName: String,
    val avatarShape: AvatarShape,
    val avatarAura: AvatarAura,
    val avatarPalette: AvatarPalette,
    val voiceName: String,
    val voicePitch: Float,
    val voiceSpeed: Float,
    val formalityScore: Int,
    val expressivenessScore: Int,
    val directnessScore: Int,
    val analyticalDepthScore: Int,
    val riskToleranceScore: Int,
    val customCatchphrase: String,
    val lockedTraits: Set<String>,
    val customPhotoPath: String = "",
    val evolveWithXp: Boolean = false
) {
    fun applyArchetypePreset(preset: PersonalityArchetypePreset): CompanionDraftState {
        return copy(
            archetypeName = preset.archetypeName,
            formalityScore = if (PersonaTraitKeys.FORMALITY in lockedTraits) formalityScore else preset.formality,
            expressivenessScore = if (PersonaTraitKeys.EXPRESSIVENESS in lockedTraits) expressivenessScore else preset.expressiveness,
            directnessScore = if (PersonaTraitKeys.DIRECTNESS in lockedTraits) directnessScore else preset.directness,
            analyticalDepthScore = if (PersonaTraitKeys.ANALYTICAL in lockedTraits) analyticalDepthScore else preset.analytical,
            riskToleranceScore = if (PersonaTraitKeys.RISK in lockedTraits) riskToleranceScore else preset.risk,
            customCatchphrase = if (customCatchphrase.isBlank() || companionArchetypePresets.any { it.sampleCatchphrase == customCatchphrase }) {
                preset.sampleCatchphrase
            } else {
                customCatchphrase
            }
        )
    }

    fun toggleTraitLock(traitKey: String): CompanionDraftState {
        val updated = lockedTraits.toMutableSet()
        if (!updated.add(traitKey)) {
            updated.remove(traitKey)
        }
        return copy(lockedTraits = updated)
    }

    companion object {
        fun fromPersonaState(state: PersonaState): CompanionDraftState {
            val evolve = AvatarShape.isEvolvingKey(state.avatarShape)
            return CompanionDraftState(
                name = state.name,
                archetypeName = state.archetypeName,
                avatarShape = AvatarShape.fromKey(state.avatarShape),
                avatarAura = AvatarAura.fromKey(state.avatarAura),
                avatarPalette = AvatarPalette.fromKey(state.avatarPalette),
                voiceName = state.voiceName,
                voicePitch = state.voicePitch.coerceIn(0.6f, 1.5f),
                voiceSpeed = state.voiceSpeed.coerceIn(0.7f, 1.5f),
                formalityScore = state.formalityScore.coerceIn(0, 100),
                expressivenessScore = state.expressivenessScore.coerceIn(0, 100),
                directnessScore = state.directnessScore.coerceIn(0, 100),
                analyticalDepthScore = state.analyticalDepthScore.coerceIn(0, 100),
                riskToleranceScore = state.riskToleranceScore.coerceIn(0, 100),
                customCatchphrase = state.customCatchphrase,
                lockedTraits = state.lockedTraitSet(),
                customPhotoPath = AvatarShape.extractCustomPhotoPath(state.avatarShape),
                evolveWithXp = evolve
            )
        }
    }
}
