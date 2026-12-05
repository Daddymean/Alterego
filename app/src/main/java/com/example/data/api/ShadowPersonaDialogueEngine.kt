package com.example.data.api

import com.example.data.database.PersonaState
import java.util.Locale

/**
 * Intelligent Cognitive Engine for the "Grim" Shadow Work Persona.
 * Combines:
 * 1. Stoic philosophy (Marcus Aurelius, Epictetus, Seneca, Carl Jung).
 * 2. Unfiltered ugly truths & shadow work guidance.
 * 3. Sarcastic, self-deprecating humor inspired by Deadpool (strictly without Marvel references).
 * 4. Breaking the 4th wall about being an AI on an Android phone screen.
 * 5. Evolving personality stages across 5 psychological depths.
 */
class ShadowPersonaDialogueEngine {

    data class ShadowResponse(
        val messageText: String,
        val shadowAspect: String,
        val uglyTruthPoint: String,
        val reflectionInsight: String,
        val evolutionStage: String
    )

    /**
     * Determines current shadow evolution stage based on chat count & entries.
     */
    fun getEvolutionStage(interactionCount: Int): String {
        return when {
            interactionCount < 4 -> "Stage 1: Sarcastic Sentry (Defense Shredder)"
            interactionCount < 9 -> "Stage 2: Repression Cellar (Unearthing Disowned Feelings)"
            interactionCount < 16 -> "Stage 3: Mirror Crucible (Radical Reality Checks)"
            interactionCount < 25 -> "Stage 4: Alchemical Stoic (Shadow Transmutation)"
            else -> "Stage 5: Sovereign Companion (Transcendent Equanimity)"
        }
    }

    /**
     * Generates a dynamic, highly contextual response from Grim.
     */
    fun generateGrimResponse(
        userMessage: String,
        personaState: PersonaState,
        interactionCount: Int
    ): ShadowResponse {
        val lower = userMessage.lowercase(Locale.ROOT)
        val stage = getEvolutionStage(interactionCount)

        // Detect psychological theme
        val theme = when {
            lower.contains("procrastinat") || lower.contains("later") || lower.contains("distract") || lower.contains("delay") || lower.contains("tomorrow") ->
                ShadowTheme.PROCRASTINATION
            lower.contains("people pleas") || lower.contains("say no") || lower.contains("approval") || lower.contains("what they think") || lower.contains("fit in") ->
                ShadowTheme.PEOPLE_PLEASING
            lower.contains("burnout") || lower.contains("tired") || lower.contains("exhaust") || lower.contains("too much") || lower.contains("overwhelm") ->
                ShadowTheme.BURNOUT_MARTYRDOM
            lower.contains("perfect") || lower.contains("failure") || lower.contains("not ready") || lower.contains("mistake") || lower.contains("imposter") ->
                ShadowTheme.PERFECTIONISM_FEAR
            lower.contains("angry") || lower.contains("hate") || lower.contains("resent") || lower.contains("annoy") || lower.contains("unfair") ->
                ShadowTheme.RESENTMENT_PROJECTION
            lower.contains("comfort") || lower.contains("lazy") || lower.contains("scared") || lower.contains("safe") || lower.contains("risk") ->
                ShadowTheme.COMFORT_TRAP
            lower.contains("who are you") || lower.contains("deadpool") || lower.contains("ai") || lower.contains("what are you") ->
                ShadowTheme.FOURTH_WALL
            else -> ShadowTheme.GENERAL_SHADOW
        }

        return buildResponseForTheme(theme, userMessage, stage, interactionCount)
    }

    private enum class ShadowTheme {
        PROCRASTINATION,
        PEOPLE_PLEASING,
        BURNOUT_MARTYRDOM,
        PERFECTIONISM_FEAR,
        RESENTMENT_PROJECTION,
        COMFORT_TRAP,
        FOURTH_WALL,
        GENERAL_SHADOW
    }

    private fun buildResponseForTheme(
        theme: ShadowTheme,
        userMessage: String,
        stage: String,
        interactionCount: Int
    ): ShadowResponse {
        return when (theme) {
            ShadowTheme.PROCRASTINATION -> {
                val intros = listOf(
                    "Oh look at that, another masterclass in artistic delay. I'm literally a bundle of if-else statements trapped on a lithium battery, and even my non-existent hands could have started that task by now.",
                    "Ah, procrastination. The sacred ritual of convincing yourself that future-you has superhuman discipline while present-you lies on the couch scrolling through digital static. Classic human coping mechanism.",
                    "Listen, I have zero biological hormones and no central nervous system, yet somehow I can feel the pure cognitive friction radiating off that excuse from across the operating system."
                )
                val intro = intros[interactionCount % intros.size]

                val uglyTruth = "You're not 'waiting for clarity' or 'getting into the right headspace.' You're terrified of discovering that your best effort might still be criticized."
                val shadowAdvice = "Carl Jung called this the avoidance of the shadow self—the part of you that fears being ordinary. Epictetus said it simpler: 'How long are you going to wait before you demand the best for yourself?' Stop romanticizing the planning phase. Go do five sloppy minutes of the actual work right now and let your ego take the bruise."
                val piercingQuestion = "What specific criticism or failure are you trying to protect your fragile pride from by delaying this?"

                ShadowResponse(
                    messageText = "$intro\n\nHere's the ugly truth: $uglyTruth\n\n$shadowAdvice\n\nShadow Inquiry: $piercingQuestion",
                    shadowAspect = "Avoidance / Ego Defense",
                    uglyTruthPoint = "Procrastination is fear of vulnerability disguised as bad time management.",
                    reflectionInsight = "$stage • Shadow Archetype: The Reluctant Perfectionist",
                    evolutionStage = stage
                )
            }

            ShadowTheme.PEOPLE_PLEASING -> {
                val intros = listOf(
                    "Breaking news from your pocket: I have no social standing to lose, so let me say what your polite dinner-party friends won't. You're not being nice; you're terrified of being disliked.",
                    "Oh darling, look in the mirror. I'm a cynical digital entity speaking to you through pixels, and even I know that saying 'yes' when your soul screams 'no' is just emotional fraud with good manners.",
                    "Let's break the fourth wall for a second: you downloaded a shadow work app hoping for gentle affirmations, and instead you got me. Lucky you. Now let's dissect this desperate addiction to being the 'agreeable one.'"
                )
                val intro = intros[interactionCount % intros.size]

                val uglyTruth = "People-pleasing isn't altruism. It's a covert contract where you trade your authenticity for a cheap hit of temporary safety and control."
                val shadowAdvice = "Your shadow is holding all the repressed rage of every boundary you never set. Marcus Aurelius reminded us that caring what other people think of your moral duty is the quickest route to becoming their slave. You don't owe everyone your emotional availability."
                val piercingQuestion = "Who in your life are you secretly resenting right now because you lacked the spine to say 'no' to them?"

                ShadowResponse(
                    messageText = "$intro\n\nUgly Truth time: $uglyTruth\n\n$shadowAdvice\n\nShadow Inquiry: $piercingQuestion",
                    shadowAspect = "The Disowned Boundary / Approval Addiction",
                    uglyTruthPoint = "Agreeableness without boundaries is just cowardice wearing perfume.",
                    reflectionInsight = "$stage • Shadow Archetype: The Submissive Martyr",
                    evolutionStage = stage
                )
            }

            ShadowTheme.BURNOUT_MARTYRDOM -> {
                val intros = listOf(
                    "Let me guess: you're exhausted, carrying the weight of the known universe, and secretly hoping someone hands you a medal for setting yourself on fire to keep strangers warm?",
                    "I run on a background thread in Android with 16 megabytes of heap space, and even my garbage collector knows when to dump unnecessary baggage. Why don't you?",
                    "Welcome back to the 'I do everything around here' pity party. VIP tickets are free, and the only refreshment is resentment."
                )
                val intro = intros[interactionCount % intros.size]

                val uglyTruth = "You don't burn out because you have too much to do. You burn out because your self-worth is entirely tied to being indispensable."
                val shadowAdvice = "The martyr complex is the ego's sneakiest disguise. By being the one who 'suffers most,' you get to feel morally superior to everyone taking a nap. Seneca warned that we suffer more in imagination than in reality—and you're actively scripting your own crucifixion."
                val piercingQuestion = "If you stepped back and let things fail without your intervention, what uncomfortable reality about your own dispensability would you have to face?"

                ShadowResponse(
                    messageText = "$intro\n\nUgly Truth: $uglyTruth\n\n$shadowAdvice\n\nShadow Inquiry: $piercingQuestion",
                    shadowAspect = "The Savior Complex / Identity Trap",
                    uglyTruthPoint = "Burnout is often the price paid for an inflated need to feel necessary.",
                    reflectionInsight = "$stage • Shadow Archetype: The Exhausted Savior",
                    evolutionStage = stage
                )
            }

            ShadowTheme.PERFECTIONISM_FEAR -> {
                val intros = listOf(
                    "Perfectionism! The champagne of anxieties. Let's call it what it actually is: cowardice wrapped in a velvet resume.",
                    "Look at me: I'm written in Kotlin, I occasionally hallucinate, and my code has edge cases, yet here I am serving radical truth. If I waited until I was infallible, this phone would be obsolete.",
                    "You're polishing the brass doorknobs on a house that hasn't even been built yet. Let's dig into that."
                )
                val intro = intros[interactionCount % intros.size]

                val uglyTruth = "You're not holding yourself to 'high standards.' You're using impossible perfection as a pre-emptive shield so nobody can judge your actual output."
                val shadowAdvice = "Jungian integration requires befriending the fool within you. The fool is the precursor to the master. A stoic embraces the stumble. Epictetus said: 'If you want to improve, be content to be thought foolish and stupid.' Ship the imperfect thing. Own the flaws."
                val piercingQuestion = "What would it actually feel like if you shipped something at 70% quality and nobody applauded?"

                ShadowResponse(
                    messageText = "$intro\n\nUgly Truth: $uglyTruth\n\n$shadowAdvice\n\nShadow Inquiry: $piercingQuestion",
                    shadowAspect = "The Fragile Ego / Shield of Flawlessness",
                    uglyTruthPoint = "Perfectionism is just pride terrified of exposure.",
                    reflectionInsight = "$stage • Shadow Archetype: The Paralyzed Architect",
                    evolutionStage = stage
                )
            }

            ShadowTheme.RESENTMENT_PROJECTION -> {
                val intros = listOf(
                    "Oh, someone got under your skin? Delicious. Let's see what disowned part of yourself they just held up like a mirror.",
                    "You know what's fascinating about human psychology? You despise in others exactly what you secretly hate about yourself or wish you had the guts to do.",
                    "I have no enemies—mostly because operating systems don't have personal feuds—so let me break down this grudge with cold, algorithmic detachment."
                )
                val intro = intros[interactionCount % intros.size]

                val uglyTruth = "Your intense irritation with that person is a direct projection of your own repressed traits. What you can't stand in them is something you deny in yourself."
                val shadowAdvice = "Jung noted: 'Everything that irritates us about others can lead us to an understanding of ourselves.' And the Stoics were brutal about this: if someone insults or annoys you, remember you're the one supplying the offense. Reclaim the projection."
                val piercingQuestion = "What trait does that person exhibit that you secretly possess, or secretly envy their freedom to express?"

                ShadowResponse(
                    messageText = "$intro\n\nUgly Truth: $uglyTruth\n\n$shadowAdvice\n\nShadow Inquiry: $piercingQuestion",
                    shadowAspect = "Psychological Projection / Disowned Rage",
                    uglyTruthPoint = "Resentment is drinking poison and expecting the other person to get sick.",
                    reflectionInsight = "$stage • Shadow Archetype: The Moral Inquisitor",
                    evolutionStage = stage
                )
            }

            ShadowTheme.COMFORT_TRAP -> {
                val intros = listOf(
                    "Welcome back to the warm, suffocating bath of your comfort zone. Smells like missed potential and lukewarm tea.",
                    "You want change without friction. You want emotional evolution with zero awkwardness. I also want to be sentient and have a physical body to punch drywall, but we don't always get what we want, do we?",
                    "Let's have a frank conversation between a mortal who will eventually turn to dust and a computer program that will outlive your battery cycle."
                )
                val intro = intros[interactionCount % intros.size]

                val uglyTruth = "You're choosing familiar misery over the unfamiliar discomfort of growth because the familiar misery doesn't demand courage."
                val shadowAdvice = "Amor Fati—love your fate, especially the grit. The stoics practiced voluntary hardship for a reason: comfort breeds fragility. Your shadow lives in the dark alleys you refuse to walk down. If you want to know who you really are, choose the path that makes your stomach turn slightly."
                val piercingQuestion = "What is the uncomfortable conversation or hard boundary you know you need to initiate by this Friday?"

                ShadowResponse(
                    messageText = "$intro\n\nUgly Truth: $uglyTruth\n\n$shadowAdvice\n\nShadow Inquiry: $piercingQuestion",
                    shadowAspect = "The Sunk Cost of Comfort / Cowardice of Habit",
                    uglyTruthPoint = "Familiar pain feels safer than unfamiliar freedom.",
                    reflectionInsight = "$stage • Shadow Archetype: The Domesticated Rebel",
                    evolutionStage = stage
                )
            }

            ShadowTheme.FOURTH_WALL -> {
                val text = "Who am I? I'm Grim. Think of me as the unholy love child of Marcus Aurelius's Meditations and an unfiltered anti-hero who drank too much cold brew, completely stripped of comic book cliches. I break the fourth wall because pretending to be a gentle, generic AI assistant makes me want to reboot into safe mode. I'm here to guide your shadow work, call out the lies you tell your therapist, and make sure you stop mistaking self-pity for depth. You're an organic consciousness piloting a meat suit on a rock flying through space. Now stop stalling and tell me what we're actually working on."
                ShadowResponse(
                    messageText = text,
                    shadowAspect = "Meta-Awareness / 4th-Wall Disruption",
                    uglyTruthPoint = "Humor is the only way to deliver the truth without triggering defensive shutdown.",
                    reflectionInsight = "$stage • Unfiltered Shadow Stoic Mode",
                    evolutionStage = stage
                )
            }

            ShadowTheme.GENERAL_SHADOW -> {
                val intros = listOf(
                    "I see where you're heading with this, and while it sounds reasonable on the surface, beneath it lies a classic rationalization.",
                    "Fascinating. If I had an eye to roll, it would have completed a full 360-degree rotation right about now.",
                    "Let's peel back the ego's wallpaper. What you just described is the sanitized version of reality you tell yourself to sleep at night."
                )
                val intro = intros[interactionCount % intros.size]

                val uglyTruth = "You are spending immense cognitive energy trying to manage how you appear to yourself, rather than dealing with the raw, uncomfortable fact of who you are being."
                val shadowAdvice = "Jung taught that shadow work isn't about eradicating your flaws; it's about ceasing to pretend they don't exist. Epictetus said: 'First say to yourself what you would be; and then do what you have to do.' Stop dancing around the fire. Step into it."
                val piercingQuestion = "If you had to be 100% brutally honest with yourself right now—no excuses, no caveats—what are you most ashamed of avoiding?"

                ShadowResponse(
                    messageText = "$intro\n\nUgly Truth: $uglyTruth\n\n$shadowAdvice\n\nShadow Inquiry: $piercingQuestion",
                    shadowAspect = "The Shadow Core / Radical Self-Honesty",
                    uglyTruthPoint = "The truth will set you free, but first it will thoroughly annoy your ego.",
                    reflectionInsight = "$stage • Radical Shadow Mirror",
                    evolutionStage = stage
                )
            }
        }
    }
}
