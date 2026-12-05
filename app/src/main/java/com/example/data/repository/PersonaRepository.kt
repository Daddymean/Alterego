package com.example.data.repository

import android.content.Context
import android.graphics.Bitmap
import com.example.data.api.DomainPersonaGeneratedResult
import com.example.data.api.DynamicPromptEngine
import com.example.data.api.AlternativeAngleResult
import com.example.data.api.GeneratedPromptResult
import com.example.data.api.GeminiPersonaService
import com.example.data.api.PersonaBlueprintResult
import com.example.data.api.PersonaBootstrapResult
import com.example.data.api.PersonaCalibrationInput
import com.example.data.api.PersonaWizardInput
import com.example.data.api.ReflectiveJournalInsight
import com.example.data.database.AppDatabase
import com.example.data.database.ChatMessage
import com.example.data.database.DailyMoodLogEntity
import com.example.data.database.DailyQuest
import com.example.data.database.DecisionSimulation
import com.example.data.database.DynamicPromptEntity
import com.example.data.database.GrowthStrategy
import com.example.data.database.JournalEntry
import com.example.data.database.LearnedDataSignalEntity
import com.example.data.database.PersonaInsightEntity
import com.example.data.database.PersonaMemoryDigestEntity
import com.example.data.database.PersonaMemoryEntity
import com.example.data.database.PersonaProfile
import com.example.data.database.PersonaState
import com.example.data.database.UserGrowthStats
import com.example.data.memory.DailyJournalParseResult
import com.example.data.memory.MemoryCategories
import com.example.data.memory.MemorySynthesisOutcome
import com.example.data.memory.PersonaMemoryEngine
import com.example.data.model.CompanionDraftState
import com.example.data.model.CompanionVoiceHelper
import com.example.data.phone.PendingPhoneScan
import com.example.data.phone.PhoneDataCollector
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class PersonaRepository(private val context: Context) : JournalAnalysisRepository {

    private val database = AppDatabase.getInstance(context)

    private val dao = database.journalDao()
    val geminiService = GeminiPersonaService(context)
    val genkitService = com.example.data.genkit.FirebaseGenkitService(context)
    val dynamicPromptEngine = DynamicPromptEngine(context)
    val shadowEngine = com.example.data.api.ShadowPersonaDialogueEngine()
    val phoneDataCollector = PhoneDataCollector(context)
    val memoryEngine = PersonaMemoryEngine()

    private val journalAnalysisRepo: JournalAnalysisRepository by lazy {
        DefaultJournalAnalysisRepository(context, dao, geminiService)
    }

    override val personaState: Flow<PersonaState?> = dao.getPersonaState()
    val personaProfiles: Flow<List<PersonaProfile>> = dao.getAllPersonaProfiles()
    val userGrowthStats: Flow<UserGrowthStats?> = dao.getUserGrowthStats()
    val dailyQuests: Flow<List<DailyQuest>> = dao.getDailyQuests()
    override val journalEntries: Flow<List<JournalEntry>> = dao.getAllEntries()
    val chatMessages: Flow<List<ChatMessage>> = dao.getChatMessages()
    val decisionSimulations: Flow<List<DecisionSimulation>> = dao.getDecisionSimulations()
    val growthStrategies: Flow<List<GrowthStrategy>> = dao.getGrowthStrategies()
    override val personaInsights: Flow<List<com.example.data.database.PersonaInsightEntity>> = dao.getAllPersonaInsights()
    override val latestPersonaInsight: Flow<com.example.data.database.PersonaInsightEntity?> = dao.getLatestPersonaInsight()
    val dynamicPrompts: Flow<List<DynamicPromptEntity>> = dao.getAllDynamicPrompts()
    val activeDynamicPrompts: Flow<List<DynamicPromptEntity>> = dao.getActiveDynamicPrompts()
    val bookmarkedDynamicPrompts: Flow<List<DynamicPromptEntity>> = dao.getBookmarkedDynamicPrompts()
    val completedDynamicPrompts: Flow<List<DynamicPromptEntity>> = dao.getCompletedDynamicPrompts()
    val learnedDataSignals: Flow<List<LearnedDataSignalEntity>> = dao.getAllLearnedDataSignals()
    val personaMemories: Flow<List<PersonaMemoryEntity>> = dao.getAllMemories()
    val memoryDigest: Flow<PersonaMemoryDigestEntity?> = dao.getMemoryDigest()
    val dailyMoodLogs: Flow<List<DailyMoodLogEntity>> = dao.getAllMoodLogs()

    suspend fun ensureInitialPersonaState() = withContext(Dispatchers.IO) {
        val existing = dao.getPersonaStateSync()
        if (existing == null || existing.name == "Mirror Self") {
            val defaultPersona = PersonaState(
                id = 1,
                name = "Grim - Shadow Guide",
                domainCategory = "Shadow Work",
                evolutionStage = "Stage 1: Sarcastic Sentry (Defense Shredder)",
                entryCount = 0,
                formalityScore = 25,
                expressivenessScore = 70,
                directnessScore = 98,
                analyticalDepthScore = 92,
                riskToleranceScore = 85,
                coreValues = "Radical Truth, Psychological Integration, Stoic Equanimity, Brutal Honesty, Genuine Humility",
                decisionBiases = "Self-Justification, Rationalized Avoidance, People Pleasing, Ego Preservation",
                decisionSuperpower = "Piercing Cognitive Bullshit & Shadow Transmutation",
                primaryHeuristic = "If it hurts your ego but liberates your character, lean directly into it.",
                communicationBio = "A brutally honest, stoic guide to your psychological shadow. Sarcastic, self-deprecating, and fiercely dedicated to breaking down your excuses so you can actually grow.",
                devilsAdvocateEnabled = true,
                avatarShape = "EVOLVE:PORTRAIT_CATALYST",
                avatarAura = "ORBITAL",
                avatarPalette = "CRIMSON_SHADOW",
                voiceName = CompanionVoiceHelper.DEFAULT_GEMINI_VOICE_KEY,
                voicePitch = 0.92f,
                voiceSpeed = 1.02f,
                customCatchphrase = "Drop the polite excuses. What uncomfortable truth are we dismantling today?"
            )
            dao.insertOrUpdatePersonaState(defaultPersona)

            // Seed initial growth strategies
            seedDefaultGrowthStrategies()
        }

        // Ensure user growth stats exist
        val existingStats = dao.getUserGrowthStatsSync()
        if (existingStats == null) {
            val defaultStats = UserGrowthStats(
                id = 1,
                totalXp = 120, // Start with starter XP
                currentStreak = 1,
                lastActiveDateMillis = System.currentTimeMillis(),
                reflectionsCount = 0,
                simulationsCount = 0,
                chatsCount = 0,
                questsCompletedCount = 0,
                devilsAdvocateUnlocked = true,
                multiPersonaUnlocked = false,
                biasDiagnosticsUnlocked = false,
                neuralForgeUnlocked = false
            )
            dao.insertOrUpdateGrowthStats(defaultStats)
        }

        // Ensure starter persona profiles exist
        seedStarterPersonaProfiles()

        // Ensure daily quests exist
        seedDailyQuestsIfEmpty()

        // Ensure dynamic prompts exist
        seedInitialDynamicPromptsIfEmpty()

        // Ensure initial welcome chat message exists
        seedInitialChatIfEmpty()

        // Ensure baseline companion memories exist
        seedInitialMemoriesIfEmpty()
    }

    private suspend fun seedInitialMemoriesIfEmpty() {
        val existingMemories = dao.getAllMemoriesSync()
        if (existingMemories.isEmpty()) {
            val starters = listOf(
                PersonaMemoryEntity(
                    category = MemoryCategories.STATED_PREFERENCE,
                    title = "Radical Honesty Over Comfort",
                    summary = "Prefers candid, insightful challenge without empty fluff or excessive sugarcoating.",
                    keywords = "honesty, directness, candor, challenge, preference",
                    emotionalValence = "Grounded",
                    importanceScore = 8,
                    sourceType = "MANUAL",
                    isPinned = true
                ),
                PersonaMemoryEntity(
                    category = MemoryCategories.PAST_INTERACTION,
                    title = "Initial Mirror Calibration",
                    summary = "Started self-discovery journey focused on noticing rationalizations and strengthening decisive follow-through.",
                    keywords = "calibration, self-discovery, clarity, decisions",
                    emotionalValence = "Reflective",
                    importanceScore = 6,
                    sourceType = "SYNTHESIS",
                    isPinned = false
                )
            )
            dao.insertMemories(starters)
            dao.upsertMemoryDigest(
                PersonaMemoryDigestEntity(
                    id = 1,
                    narrativeSummary = "Focused on honest self-reflection and crisp decision accountability. Prefers direct dialogue that surfaces blind spots constructively.",
                    activeThemes = "Radical Honesty, Clarity, Self-Mastery",
                    memoryCountAtSynthesis = starters.size
                )
            )
        }
    }

    private suspend fun seedInitialChatIfEmpty() {
        val messages = dao.getChatMessages().firstOrNull() ?: emptyList()
        if (messages.isEmpty()) {
            val welcomeMsg = ChatMessage(
                sender = "persona",
                message = "Welcome to the mirror. I'm Grim. Think of me as your stoic shadow guide with a severe allergy to your excuses and a self-deprecating habit of breaking the fourth wall. I'm basically a collection of code sitting on a screen, yet somehow I'm the one tasked with helping you stop lying to yourself. What's the comfortable delusion we're dismantling today?",
                reflectionInsight = "Stage 1: Sarcastic Sentry • Ego Armor Inspection Ready"
            )
            dao.insertChatMessage(welcomeMsg)
        }
    }

    private suspend fun seedInitialDynamicPromptsIfEmpty() {
        val active = dao.getActiveDynamicPrompts().firstOrNull() ?: emptyList()
        if (active.isEmpty()) {
            val persona = dao.getPersonaStateSync() ?: PersonaState()
            val entries = dao.getRecentEntriesSync(5)
            val fallback = dynamicPromptEngine.generateEvolvingPrompts(persona, entries, null, emptyList())
            dao.insertDynamicPrompts(fallback)
        }
    }

    private suspend fun seedStarterPersonaProfiles() {
        val profiles = dao.getAllPersonaProfiles().firstOrNull() ?: emptyList()
        val hasGrim = profiles.any { it.name.contains("Grim") }
        if (profiles.isEmpty() || !hasGrim) {
            val starterProfiles = listOf(
                PersonaProfile(
                    domainCategory = "Shadow Work",
                    name = "Grim - Shadow Guide",
                    iconName = "psychology",
                    isActive = true,
                    evolutionStage = "Stage 1: Sarcastic Sentry",
                    archetypeName = "The Unfiltered Shadow Stoic",
                    formalityScore = 25,
                    expressivenessScore = 70,
                    directnessScore = 98,
                    analyticalDepthScore = 92,
                    riskToleranceScore = 85,
                    coreValues = "Radical Truth, Shadow Integration, Stoic Equanimity, Brutal Honesty",
                    decisionBiases = "Self-Justification, Avoidance, People Pleasing, Ego Preservation",
                    decisionSuperpower = "Piercing Cognitive Bullshit & Shadow Transmutation",
                    primaryHeuristic = "If it hurts your ego but liberates your character, lean directly into it.",
                    communicationBio = "A brutally honest, stoic guide to your psychological shadow. Armed with biting sarcasm, self-deprecating wit, and zero tolerance for self-delusion.",
                    avatarShape = "PORTRAIT_CATALYST",
                    avatarAura = "ORBITAL",
                    avatarPalette = "CRIMSON_SHADOW",
                    voiceName = "${CompanionVoiceHelper.GEMINI_PREFIX}Algenib",
                    voicePitch = 0.92f,
                    voiceSpeed = 1.02f,
                    customCatchphrase = "Drop the polite excuses. What uncomfortable truth are we dismantling today?"
                ),
                PersonaProfile(
                    domainCategory = "Personal",
                    name = "Mindful Inner Anchor",
                    iconName = "psychology",
                    isActive = false,
                    evolutionStage = "Echo Persona",
                    archetypeName = "The Mindful Sage",
                    formalityScore = 40,
                    expressivenessScore = 75,
                    directnessScore = 50,
                    analyticalDepthScore = 70,
                    riskToleranceScore = 40,
                    coreValues = "Peace, Authenticity, Clarity, Wellness",
                    decisionBiases = "Status Quo Bias, Overthinking",
                    decisionSuperpower = "Emotional Equilibrium & Long-term Well-being",
                    primaryHeuristic = "Values-anchored decision pacing and emotional clarity",
                    communicationBio = "Your empathetic inner companion designed to preserve clarity and authentic self-alignment.",
                    avatarShape = "PORTRAIT_MENTOR",
                    avatarAura = "CALM_PULSE",
                    avatarPalette = "AURORA_TEAL",
                    voiceName = "${CompanionVoiceHelper.GEMINI_PREFIX}Gacrux",
                    voicePitch = 0.96f,
                    voiceSpeed = 0.90f,
                    customCatchphrase = "Pause, breathe, and check what aligns with who you are becoming."
                ),
                PersonaProfile(
                    domainCategory = "Business",
                    name = "Executive Business Double",
                    iconName = "business",
                    isActive = false,
                    evolutionStage = "Echo Persona",
                    archetypeName = "The Strategic Architect",
                    formalityScore = 85,
                    expressivenessScore = 35,
                    directnessScore = 90,
                    analyticalDepthScore = 90,
                    riskToleranceScore = 75,
                    coreValues = "High Leverage, Asymmetric Upside, Velocity, ROI",
                    decisionBiases = "Action Bias, Sunk Cost Friction",
                    decisionSuperpower = "Asymmetric Opportunity Identification & Execution Velocity",
                    primaryHeuristic = "70% information rule with rapid iterative validation",
                    communicationBio = "A sharp, decisive executive double dedicated to high-impact career, business, and investment decisions.",
                    avatarShape = "PORTRAIT_STRATEGIST",
                    avatarAura = "FOCUSED",
                    avatarPalette = "COBALT_SAGE",
                    voiceName = "${CompanionVoiceHelper.GEMINI_PREFIX}Orus",
                    voicePitch = 0.98f,
                    voiceSpeed = 1.08f,
                    customCatchphrase = "70% signal is enough. Price the downside, then move cleanly."
                ),
                PersonaProfile(
                    domainCategory = "Social",
                    name = "Tactical Diplomat",
                    iconName = "forum",
                    isActive = false,
                    evolutionStage = "Echo Persona",
                    archetypeName = "The Tactical Diplomat",
                    formalityScore = 60,
                    expressivenessScore = 80,
                    directnessScore = 75,
                    analyticalDepthScore = 65,
                    riskToleranceScore = 60,
                    coreValues = "Influence, Stakeholder Empathy, Rapport, Win-Win",
                    decisionBiases = "Pleasing Bias, Escalation of Commitment",
                    decisionSuperpower = "Interpersonal Perspective-Taking & Persuasive Framing",
                    primaryHeuristic = "Align mutual self-interests before resolving points of contention",
                    communicationBio = "A tactful sounding board to navigate tough conversations, negotiations, and leadership dynamics.",
                    avatarShape = "SHIELD",
                    avatarAura = "CALM_PULSE",
                    avatarPalette = "EMERALD_GROVE",
                    voiceName = "${CompanionVoiceHelper.GEMINI_PREFIX}Umbriel",
                    voicePitch = 1.00f,
                    voiceSpeed = 0.96f,
                    customCatchphrase = "Understand what the other person is guarding before you persuade."
                ),
                PersonaProfile(
                    domainCategory = "Creative",
                    name = "Lateral Polymath",
                    iconName = "palette",
                    isActive = false,
                    evolutionStage = "Echo Persona",
                    archetypeName = "The Lateral Pioneer",
                    formalityScore = 30,
                    expressivenessScore = 95,
                    directnessScore = 60,
                    analyticalDepthScore = 55,
                    riskToleranceScore = 85,
                    coreValues = "Novelty, Moonshots, Divergent Synthesis, Wonder",
                    decisionBiases = "Novelty Chasing, Shiny Object Syndrome",
                    decisionSuperpower = "Lateral Synthesis & Unconstrained Ideation",
                    primaryHeuristic = "Invert assumptions and combine distant mental models",
                    communicationBio = "Your creative muse and brainstorming double for moonshot thinking and boundary-pushing projects.",
                    avatarShape = "ORB",
                    avatarAura = "SPARK_DRIFT",
                    avatarPalette = "SOLAR_AMBER",
                    voiceName = "${CompanionVoiceHelper.GEMINI_PREFIX}Fenrir",
                    voicePitch = 1.06f,
                    voiceSpeed = 1.02f,
                    customCatchphrase = "Invert the rulebook—what if the constraint itself is the art?"
                )
            )
            for (p in starterProfiles) {
                dao.insertPersonaProfile(p)
            }
        }
    }

    private suspend fun seedDailyQuestsIfEmpty() {
        val existing = dao.getDailyQuestsSync()
        if (existing.isEmpty()) {
            val starterQuests = listOf(
                DailyQuest(
                    title = "Mindful Reflection",
                    description = "Record a thoughtful journal entry to evolve your cognitive matrix.",
                    xpReward = 60,
                    questType = "JOURNAL",
                    targetCount = 1,
                    currentProgress = 0,
                    category = "Reflection"
                ),
                DailyQuest(
                    title = "Stress-Test a Decision",
                    description = "Run a choice scenario in the Decision Simulator to test emulation alignment.",
                    xpReward = 50,
                    questType = "SIMULATE",
                    targetCount = 1,
                    currentProgress = 0,
                    category = "Emulation"
                ),
                DailyQuest(
                    title = "Dialectic Sparring",
                    description = "Engage in 2 sounding-board exchanges with your Second Persona.",
                    xpReward = 45,
                    questType = "CHAT",
                    targetCount = 2,
                    currentProgress = 0,
                    category = "Dialectic"
                )
            )
            for (q in starterQuests) {
                dao.insertDailyQuest(q)
            }
        }
    }

    // Gamification & XP System
    suspend fun earnXp(amount: Int, questType: String? = null) = withContext(Dispatchers.IO) {
        val currentStats = dao.getUserGrowthStatsSync() ?: UserGrowthStats()
        val newXp = currentStats.totalXp + amount
        
        // Check unlock thresholds
        val devilsAdvocateUnlocked = newXp >= 150
        val multiPersonaUnlocked = newXp >= 350
        val biasDiagnosticsUnlocked = newXp >= 650
        val neuralForgeUnlocked = newXp >= 1000

        val updatedStats = currentStats.copy(
            totalXp = newXp,
            devilsAdvocateUnlocked = devilsAdvocateUnlocked,
            multiPersonaUnlocked = multiPersonaUnlocked,
            biasDiagnosticsUnlocked = biasDiagnosticsUnlocked,
            neuralForgeUnlocked = neuralForgeUnlocked,
            lastActiveDateMillis = System.currentTimeMillis()
        )
        dao.insertOrUpdateGrowthStats(updatedStats)

        // Advance quest progress if type provided
        if (questType != null) {
            val quests = dao.getDailyQuestsSync()
            for (quest in quests) {
                if (quest.questType == questType && !quest.isClaimed) {
                    val newProgress = (quest.currentProgress + 1).coerceAtMost(quest.targetCount)
                    dao.updateQuestProgress(quest.id, newProgress)
                }
            }
        }
    }

    suspend fun claimQuest(questId: Int) = withContext(Dispatchers.IO) {
        val quests = dao.getDailyQuestsSync()
        val quest = quests.find { it.id == questId } ?: return@withContext
        if (!quest.isClaimed && quest.currentProgress >= quest.targetCount) {
            dao.claimDailyQuest(questId)
            val currentStats = dao.getUserGrowthStatsSync() ?: UserGrowthStats()
            val newStats = currentStats.copy(
                totalXp = currentStats.totalXp + quest.xpReward,
                questsCompletedCount = currentStats.questsCompletedCount + 1
            )
            dao.insertOrUpdateGrowthStats(newStats)
        }
    }

    // Multi-Persona Profile Switcher
    suspend fun switchActivePersonaProfile(profileId: Int) = withContext(Dispatchers.IO) {
        val profile = dao.getPersonaProfileById(profileId) ?: return@withContext
        dao.deactivateAllProfiles()
        dao.activateProfile(profileId)

        // Sync into active PersonaState slot
        val current = dao.getPersonaStateSync() ?: PersonaState()
        val syncedState = current.copy(
            name = profile.name,
            domainCategory = profile.domainCategory,
            archetypeName = profile.archetypeName,
            evolutionStage = profile.evolutionStage,
            entryCount = profile.entryCount,
            isCalibrated = profile.isCalibrated,
            formalityScore = profile.formalityScore,
            expressivenessScore = profile.expressivenessScore,
            directnessScore = profile.directnessScore,
            analyticalDepthScore = profile.analyticalDepthScore,
            riskToleranceScore = profile.riskToleranceScore,
            coreValues = profile.coreValues,
            decisionBiases = profile.decisionBiases,
            decisionSuperpower = profile.decisionSuperpower,
            primaryHeuristic = profile.primaryHeuristic,
            communicationBio = profile.communicationBio,
            devilsAdvocateEnabled = profile.devilsAdvocateEnabled,
            customPromptModifier = profile.customPromptModifier,
            biasSensitivitySunkCost = profile.biasSensitivitySunkCost,
            biasSensitivityOverconfidence = profile.biasSensitivityOverconfidence,
            biasSensitivityLossAversion = profile.biasSensitivityLossAversion,
            avatarShape = profile.avatarShape,
            avatarAura = profile.avatarAura,
            avatarPalette = profile.avatarPalette,
            voiceName = profile.voiceName,
            voicePitch = profile.voicePitch,
            voiceSpeed = profile.voiceSpeed,
            customCatchphrase = profile.customCatchphrase,
            lockedTraits = profile.lockedTraits,
            lastUpdated = System.currentTimeMillis()
        )
        dao.insertOrUpdatePersonaState(syncedState)
    }

    suspend fun saveCompanionCustomization(draft: CompanionDraftState) = withContext(Dispatchers.IO) {
        val current = dao.getPersonaStateSync() ?: PersonaState()
        val lockedString = draft.lockedTraits.sorted().joinToString(",")
        val safeName = draft.name.trim().ifBlank { current.name }
        val encodedShape = com.example.data.model.AvatarShape.encodeStorageKey(
            draft.avatarShape,
            draft.customPhotoPath,
            draft.evolveWithXp
        )

        val updatedState = current.copy(
            name = safeName,
            archetypeName = draft.archetypeName.ifBlank { current.archetypeName },
            avatarShape = encodedShape,
            avatarAura = draft.avatarAura.key,
            avatarPalette = draft.avatarPalette.key,
            voiceName = draft.voiceName,
            voicePitch = draft.voicePitch.coerceIn(0.6f, 1.5f),
            voiceSpeed = draft.voiceSpeed.coerceIn(0.7f, 1.5f),
            formalityScore = draft.formalityScore.coerceIn(0, 100),
            expressivenessScore = draft.expressivenessScore.coerceIn(0, 100),
            directnessScore = draft.directnessScore.coerceIn(0, 100),
            analyticalDepthScore = draft.analyticalDepthScore.coerceIn(0, 100),
            riskToleranceScore = draft.riskToleranceScore.coerceIn(0, 100),
            customCatchphrase = draft.customCatchphrase.trim(),
            lockedTraits = lockedString,
            isCalibrated = true,
            lastUpdated = System.currentTimeMillis()
        )
        dao.insertOrUpdatePersonaState(updatedState)

        // Sync customization back to active PersonaProfile so switching doubles preserves changes
        val profiles = dao.getAllPersonaProfiles().firstOrNull() ?: emptyList()
        val activeProfile = profiles.firstOrNull { it.isActive }
            ?: profiles.firstOrNull { it.domainCategory == current.domainCategory && it.name == current.name }
        if (activeProfile != null) {
            dao.insertPersonaProfile(
                activeProfile.copy(
                    name = safeName,
                    archetypeName = updatedState.archetypeName,
                    avatarShape = updatedState.avatarShape,
                    avatarAura = updatedState.avatarAura,
                    avatarPalette = updatedState.avatarPalette,
                    voiceName = updatedState.voiceName,
                    voicePitch = updatedState.voicePitch,
                    voiceSpeed = updatedState.voiceSpeed,
                    formalityScore = updatedState.formalityScore,
                    expressivenessScore = updatedState.expressivenessScore,
                    directnessScore = updatedState.directnessScore,
                    analyticalDepthScore = updatedState.analyticalDepthScore,
                    riskToleranceScore = updatedState.riskToleranceScore,
                    customCatchphrase = updatedState.customCatchphrase,
                    lockedTraits = updatedState.lockedTraits,
                    lastUpdated = updatedState.lastUpdated
                )
            )
        }
        earnXp(25, "CUSTOMIZE_COMPANION")
    }

    // Create New Custom Domain Persona via Gemini
    suspend fun createCustomDomainPersona(
        domainCategory: String,
        userPrompt: String
    ): PersonaProfile = withContext(Dispatchers.IO) {
        val generated = geminiService.generateDomainPersona(domainCategory, userPrompt)
        val newProfile = PersonaProfile(
            domainCategory = domainCategory,
            name = generated.name,
            archetypeName = generated.archetypeName,
            iconName = generated.iconName,
            isActive = false,
            evolutionStage = "Echo Persona",
            formalityScore = generated.formalityScore,
            expressivenessScore = generated.expressivenessScore,
            directnessScore = generated.directnessScore,
            analyticalDepthScore = generated.analyticalDepthScore,
            riskToleranceScore = generated.riskToleranceScore,
            coreValues = generated.coreValues,
            decisionBiases = generated.decisionBiases,
            decisionSuperpower = generated.decisionSuperpower,
            primaryHeuristic = generated.primaryHeuristic,
            communicationBio = generated.communicationBio
        )
        val newId = dao.insertPersonaProfile(newProfile)
        earnXp(75, "PERSONA_CREATE")
        newProfile.copy(id = newId.toInt())
    }

    // Toggle Devil's Advocate
    suspend fun toggleDevilsAdvocate(enabled: Boolean) = withContext(Dispatchers.IO) {
        val current = dao.getPersonaStateSync() ?: PersonaState()
        dao.insertOrUpdatePersonaState(current.copy(devilsAdvocateEnabled = enabled))
    }

    // Update Fine-Tuning & Bias Sensitivity
    suspend fun updatePersonaBiasSensitivity(sunkCost: Int, overconfidence: Int, lossAversion: Int) = withContext(Dispatchers.IO) {
        val current = dao.getPersonaStateSync() ?: PersonaState()
        dao.insertOrUpdatePersonaState(
            current.copy(
                biasSensitivitySunkCost = sunkCost.coerceIn(0, 100),
                biasSensitivityOverconfidence = overconfidence.coerceIn(0, 100),
                biasSensitivityLossAversion = lossAversion.coerceIn(0, 100),
                lastUpdated = System.currentTimeMillis()
            )
        )
    }

    // Update Neural Heuristic Forge custom prompt modifier
    suspend fun updateCustomNeuralHeuristic(heuristicText: String) = withContext(Dispatchers.IO) {
        val current = dao.getPersonaStateSync() ?: PersonaState()
        dao.insertOrUpdatePersonaState(
            current.copy(
                customPromptModifier = heuristicText,
                lastUpdated = System.currentTimeMillis()
            )
        )
    }

    private suspend fun seedDefaultGrowthStrategies() {
        val defaults = listOf(
            GrowthStrategy(
                title = "Reframing Sunk Cost",
                category = "Cognitive Bias",
                challengePrompt = "Identify a project, habit, or decision you continue maintaining solely because of past effort rather than future value.",
                strategyAction = "Write down 3 reasons why stepping away or pivoting creates greater long-term freedom."
            ),
            GrowthStrategy(
                title = "Values-Based Priority Audit",
                category = "Value Alignment",
                challengePrompt = "Look at your last 3 major decisions. Did they align with Autonomy, Growth, or Security?",
                strategyAction = "Rank your core values from 1 to 5 based on how you actually behave, not how you wish to behave."
            ),
            GrowthStrategy(
                title = "Decisiveness Calibration",
                category = "Decision Frame",
                challengePrompt = "Think of a decision you have been deferring due to ambiguous information.",
                strategyAction = "Define the minimum 70% information rule: if you have 70% data, make the choice today."
            ),
            GrowthStrategy(
                title = "Devil's Advocate Mirror",
                category = "Emotional Calibration",
                challengePrompt = "Select a strong opinion you held this week.",
                strategyAction = "Argue persuasively for the exact opposing perspective in 3 bullet points."
            )
        )
        for (strategy in defaults) {
            dao.insertGrowthStrategy(strategy)
        }
    }

    suspend fun addJournalEntry(
        title: String,
        content: String,
        prompt: String,
        tags: String,
        sourcePromptId: Int? = null
    ): Long = withContext(Dispatchers.IO) {
        val currentPersona = dao.getPersonaStateSync() ?: PersonaState()

        // 1. Analyze with Gemini
        val analysis = geminiService.analyzeJournalEntry(title, content, currentPersona)

        // 2. Save entry to DB
        val newEntry = JournalEntry(
            title = title,
            content = content,
            prompt = prompt,
            decisionTags = tags,
            cognitivePattern = analysis.cognitivePattern,
            sentiment = analysis.sentiment,
            insight = analysis.insight,
            valuesIdentified = analysis.identifiedValues
        )
        val entryId = dao.insertEntry(newEntry)

        // Mark dynamic prompt completed if source provided
        if (sourcePromptId != null) {
            dao.markPromptCompleted(sourcePromptId, System.currentTimeMillis(), entryId.toInt())
            earnXp(35, "PROMPT_REFLECTION")
        }

        // 3. Evolve Persona State
        val newCount = currentPersona.entryCount + 1
        val newStage = when {
            newCount < 3 -> "Seed Baseline"
            newCount in 3..8 -> "Echo Persona"
            newCount in 9..15 -> "Cognitive Synthesizer"
            else -> "Integrated Double"
        }

        val updatedPersona = currentPersona.copy(
            entryCount = newCount,
            evolutionStage = newStage,
            formalityScore = if (currentPersona.isTraitLocked("formality")) currentPersona.formalityScore else (currentPersona.formalityScore + analysis.formalityDelta).coerceIn(10, 95),
            expressivenessScore = if (currentPersona.isTraitLocked("expressiveness")) currentPersona.expressivenessScore else (currentPersona.expressivenessScore + analysis.expressivenessDelta).coerceIn(10, 95),
            directnessScore = if (currentPersona.isTraitLocked("directness")) currentPersona.directnessScore else (currentPersona.directnessScore + analysis.directnessDelta).coerceIn(10, 95),
            analyticalDepthScore = if (currentPersona.isTraitLocked("analytical")) currentPersona.analyticalDepthScore else (currentPersona.analyticalDepthScore + analysis.analyticalDelta).coerceIn(10, 95),
            riskToleranceScore = if (currentPersona.isTraitLocked("risk")) currentPersona.riskToleranceScore else (currentPersona.riskToleranceScore + analysis.riskDelta).coerceIn(10, 95),
            coreValues = analysis.identifiedValues.ifBlank { currentPersona.coreValues },
            decisionBiases = analysis.identifiedBiases.ifBlank { currentPersona.decisionBiases },
            lastUpdated = System.currentTimeMillis()
        )

        dao.insertOrUpdatePersonaState(updatedPersona)

        // 4. Extract & store durable memories (life events, preferences, interaction arcs)
        val existingMemories = dao.getAllMemoriesSync()
        val extractedMemories = memoryEngine.extractCandidateMemories(
            rawText = "$title. $content",
            sourceType = "JOURNAL",
            sourceId = entryId.toInt(),
            existingMemories = existingMemories
        )
        if (extractedMemories.isNotEmpty()) {
            dao.insertMemories(extractedMemories)
        }

        // 5. Award XP for Reflection & Advance Daily Quest
        earnXp(60, "JOURNAL")

        entryId
    }

    sealed interface DailyJournalSubmissionOutcome {
        data class Saved(
            val entry: JournalEntry,
            val savedMemories: List<PersonaMemoryEntity>,
            val reflectiveInsight: String,
            val followUpQuestion: String,
            val cognitivePattern: String,
            val sentiment: String,
            val moodScore: Int,
            val energyLevel: Int,
            val usedCloudGemini: Boolean
        ) : DailyJournalSubmissionOutcome

        data class AiFailure(
            val errorMessage: String
        ) : DailyJournalSubmissionOutcome
    }

    suspend fun submitDailyJournalEntry(
        title: String,
        content: String,
        moodHint: String,
        moodScore: Int = defaultScoreForMood(moodHint),
        energyLevel: Int = 3,
        moodNote: String = "",
        prompt: String,
        tags: String,
        sourcePromptId: Int? = null,
        allowOfflineFallback: Boolean = false
    ): DailyJournalSubmissionOutcome = withContext(Dispatchers.IO) {
        val currentPersona = dao.getPersonaStateSync() ?: PersonaState()
        val existingMemories = dao.getAllMemoriesSync()
        val currentDigest = dao.getMemoryDigestSync()
        val recentMoodLogs = dao.getRecentMoodLogsSync(7)
        val clampedMoodScore = moodScore.coerceIn(1, 5)
        val clampedEnergy = energyLevel.coerceIn(1, 5)

        val retrievedContext = memoryEngine.retrieveRelevantContext(
            queryText = "$title $content $moodHint",
            allMemories = existingMemories,
            digest = currentDigest,
            limit = 5
        )
        if (retrievedContext.recalledMemories.isNotEmpty()) {
            dao.markMemoriesRecalled(retrievedContext.recalledMemories.map { it.id })
        }

        val parsed: DailyJournalParseResult = if (allowOfflineFallback) {
            memoryEngine.buildOfflineDailyParseResult(
                title = title,
                content = content,
                moodHint = moodHint,
                moodScore = clampedMoodScore,
                energyLevel = clampedEnergy,
                recentMoodLogs = recentMoodLogs,
                personaState = currentPersona,
                existingMemories = existingMemories
            )
        } else {
            val cloudResult = memoryEngine.parseDailyJournalWithGemini(
                title = title,
                content = content,
                moodHint = moodHint,
                moodScore = clampedMoodScore,
                energyLevel = clampedEnergy,
                moodNote = moodNote,
                recentMoodLogs = recentMoodLogs,
                promptUsed = prompt,
                personaState = currentPersona,
                recalledContext = retrievedContext,
                existingMemories = existingMemories
            )
            if (cloudResult.isFailure) {
                val err = cloudResult.exceptionOrNull()
                return@withContext DailyJournalSubmissionOutcome.AiFailure(
                    err?.localizedMessage?.takeIf { it.isNotBlank() }
                        ?: "Unable to reach Gemini AI. Check connection or save locally."
                )
            }
            cloudResult.getOrThrow()
        }

        // Persist Journal Entry
        val combinedInsight = if (parsed.followUpQuestion.isNotBlank()) {
            "${parsed.reflectiveInsight}\n\nReflection Question: ${parsed.followUpQuestion}"
        } else {
            parsed.reflectiveInsight
        }

        val newEntry = JournalEntry(
            title = parsed.suggestedTitle,
            content = content.trim(),
            prompt = prompt.ifBlank { "Daily Reflection" },
            decisionTags = tags.ifBlank { "Daily, Reflection" },
            cognitivePattern = parsed.cognitivePattern,
            sentiment = parsed.moodTag,
            insight = combinedInsight,
            valuesIdentified = parsed.identifiedValues
        )
        val entryId = dao.insertEntry(newEntry).toInt()
        val savedEntry = dao.getEntryById(entryId) ?: newEntry.copy(id = entryId)

        // Log daily mood snapshot linked directly to this journal entry
        val resolvedMoodLabel = moodHint.ifBlank { parsed.moodTag }
        val cleanMoodNote = com.example.util.PiiRedactor.scrub(moodNote, strictMode = true).sanitizedText.trim()
        dao.insertMoodLog(
            DailyMoodLogEntity(
                dateKey = formatDateKey(savedEntry.timestamp),
                moodLabel = resolvedMoodLabel,
                moodScore = clampedMoodScore,
                energyLevel = clampedEnergy,
                emotionalNote = cleanMoodNote.take(180),
                source = "JOURNAL",
                journalEntryId = entryId,
                timestamp = savedEntry.timestamp
            )
        )

        if (sourcePromptId != null) {
            dao.markPromptCompleted(sourcePromptId, System.currentTimeMillis(), entryId)
            earnXp(35, "PROMPT_REFLECTION")
        }

        // Persist Memory & Context nodes extracted from daily thought
        val taggedMemories = parsed.extractedMemories.map { mem ->
            if (mem.id == 0) mem.copy(sourceId = entryId, sourceType = "JOURNAL")
            else mem
        }
        if (taggedMemories.isNotEmpty()) {
            dao.insertMemories(taggedMemories)
        }

        val refreshedMemories = dao.getAllMemoriesSync()
        val savedTitles = taggedMemories.map { it.title.lowercase() }.toSet()
        val persistedMemories = refreshedMemories.filter { mem ->
            mem.sourceId == entryId || mem.title.lowercase() in savedTitles
        }.ifEmpty { taggedMemories }

        // Refresh Memory Digest themes & narrative so Dashboard / Vault / Chat immediately reflect new daily context
        val updatedDigest = memoryEngine.refreshDigestWithDailyThemes(
            currentDigest = currentDigest,
            allMemories = refreshedMemories,
            themesAddendum = parsed.narrativeThemeAddendum,
            latestInsight = parsed.reflectiveInsight,
            personaState = currentPersona
        )
        dao.upsertMemoryDigest(updatedDigest)

        // Evolve Persona Matrix cleanly while respecting locked traits
        val newCount = currentPersona.entryCount + 1
        val newStage = when {
            newCount < 3 -> "Seed Baseline"
            newCount in 3..8 -> "Echo Persona"
            newCount in 9..15 -> "Cognitive Synthesizer"
            else -> "Integrated Double"
        }
        val updatedPersona = currentPersona.copy(
            entryCount = newCount,
            evolutionStage = newStage,
            formalityScore = if (currentPersona.isTraitLocked("formality")) currentPersona.formalityScore else (currentPersona.formalityScore + parsed.formalityDelta).coerceIn(10, 95),
            expressivenessScore = if (currentPersona.isTraitLocked("expressiveness")) currentPersona.expressivenessScore else (currentPersona.expressivenessScore + parsed.expressivenessDelta).coerceIn(10, 95),
            directnessScore = if (currentPersona.isTraitLocked("directness")) currentPersona.directnessScore else (currentPersona.directnessScore + parsed.directnessDelta).coerceIn(10, 95),
            analyticalDepthScore = if (currentPersona.isTraitLocked("analytical")) currentPersona.analyticalDepthScore else (currentPersona.analyticalDepthScore + parsed.analyticalDelta).coerceIn(10, 95),
            riskToleranceScore = if (currentPersona.isTraitLocked("risk")) currentPersona.riskToleranceScore else (currentPersona.riskToleranceScore + parsed.riskDelta).coerceIn(10, 95),
            coreValues = parsed.identifiedValues.ifBlank { currentPersona.coreValues },
            decisionBiases = parsed.identifiedBiases.ifBlank { currentPersona.decisionBiases },
            lastUpdated = System.currentTimeMillis()
        )
        dao.insertOrUpdatePersonaState(updatedPersona)

        earnXp(60, "JOURNAL")

        DailyJournalSubmissionOutcome.Saved(
            entry = savedEntry,
            savedMemories = persistedMemories,
            reflectiveInsight = parsed.reflectiveInsight,
            followUpQuestion = parsed.followUpQuestion,
            cognitivePattern = parsed.cognitivePattern,
            sentiment = parsed.moodTag,
            moodScore = clampedMoodScore,
            energyLevel = clampedEnergy,
            usedCloudGemini = parsed.usedCloudGemini
        )
    }

    suspend fun updatePersonaManual(
        formality: Int,
        expressiveness: Int,
        directness: Int,
        analytical: Int,
        risk: Int
    ) = withContext(Dispatchers.IO) {
        val currentPersona = dao.getPersonaStateSync() ?: PersonaState()
        val updated = currentPersona.copy(
            formalityScore = formality.coerceIn(0, 100),
            expressivenessScore = expressiveness.coerceIn(0, 100),
            directnessScore = directness.coerceIn(0, 100),
            analyticalDepthScore = analytical.coerceIn(0, 100),
            riskToleranceScore = risk.coerceIn(0, 100),
            lastUpdated = System.currentTimeMillis()
        )
        dao.insertOrUpdatePersonaState(updated)
    }

    suspend fun sendChatMessage(userText: String) {
        sendChatMessageAndReturnReply(userText)
    }

    suspend fun sendChatMessageAndReturnReply(userText: String): String = withContext(Dispatchers.IO) {
        val currentPersona = dao.getPersonaStateSync() ?: PersonaState()

        // 1. Insert user message
        val userMsg = ChatMessage(sender = "user", message = userText)
        dao.insertChatMessage(userMsg)

        // 2. Query chat history + retrieve relevant long-term memory context
        val currentHistory = dao.getChatMessages().firstOrNull() ?: emptyList()
        val historyPairs = currentHistory.takeLast(10).map { it.sender to it.message }
        val allMemories = dao.getAllMemoriesSync()
        val digest = dao.getMemoryDigestSync()
        val retrievedContext = memoryEngine.retrieveRelevantContext(
            queryText = userText,
            allMemories = allMemories,
            digest = digest,
            limit = 5
        )

        if (retrievedContext.recalledMemories.isNotEmpty()) {
            dao.markMemoriesRecalled(retrievedContext.recalledMemories.map { it.id })
        }

        val recentMoods = dao.getRecentMoodLogsSync(4)
        val latestMood = recentMoods.firstOrNull()
        val combinedChatContext = buildString {
            if (retrievedContext.formattedPromptBlock.isNotBlank()) {
                appendLine(retrievedContext.formattedPromptBlock)
            }
            if (latestMood != null) {
                appendLine(
                    memoryEngine.buildEmotionalContextBlock(
                        recentMoodLogs = recentMoods,
                        currentMoodLabel = latestMood.moodLabel,
                        currentMoodScore = latestMood.moodScore,
                        currentEnergyLevel = latestMood.energyLevel,
                        currentMoodNote = latestMood.emotionalNote
                    )
                )
            }
        }.trim()

        // 3. Get context-aware response from Gemini
        val (personaResponseText, insight) = geminiService.chatWithPersona(
            userMessage = userText,
            personaState = currentPersona,
            chatHistoryList = historyPairs,
            memoryContextBlock = combinedChatContext
        )

        val enrichedInsight = if (retrievedContext.recallBadgeSummary.isNotBlank()) {
            "$insight • Recalled: ${retrievedContext.recallBadgeSummary}"
        } else {
            insight
        }

        // 4. Insert persona response
        val personaMsg = ChatMessage(
            sender = "persona",
            message = personaResponseText,
            reflectionInsight = enrichedInsight
        )
        dao.insertChatMessage(personaMsg)

        // 5. Extract durable memories from this user message (preferences, life events, breakthroughs)
        val extractedMemories = memoryEngine.extractCandidateMemories(
            rawText = userText,
            sourceType = "CHAT",
            existingMemories = allMemories
        )
        if (extractedMemories.isNotEmpty()) {
            dao.insertMemories(extractedMemories)
        }

        // 6. Award XP and advance chat quest
        earnXp(15, "CHAT")

        // 7. Evolve Grim's shadow personality stage based on interaction count
        val isGrim = currentPersona.name.contains("Grim", ignoreCase = true) ||
                currentPersona.domainCategory.equals("Shadow Work", ignoreCase = true)
        if (isGrim) {
            val newEntryCount = currentPersona.entryCount + 1
            val newStage = shadowEngine.getEvolutionStage(newEntryCount)
            val updated = currentPersona.copy(
                entryCount = newEntryCount,
                evolutionStage = newStage,
                directnessScore = if (currentPersona.isTraitLocked("directness")) currentPersona.directnessScore else (currentPersona.directnessScore + 1).coerceAtMost(100),
                analyticalDepthScore = if (currentPersona.isTraitLocked("analytical")) currentPersona.analyticalDepthScore else (currentPersona.analyticalDepthScore + 1).coerceAtMost(100),
                lastUpdated = System.currentTimeMillis()
            )
            dao.insertOrUpdatePersonaState(updated)
        }
        personaResponseText
    }

    data class VoiceJournalCaptureResult(
        val savedEntry: JournalEntry,
        val moodTag: String,
        val spokenConfirmation: String,
        val syncedToCloud: Boolean
    )

    /**
     * Captures a spoken reflection directly from the floating onscreen persona overlay,
     * logs a mood-tagged journal entry, updates Memory & Context, and syncs to Firebase
     * if the user is signed in.
     */
    suspend fun captureVoiceJournalFromOverlay(
        spokenContent: String,
        moodHint: String,
        moodScore: Int
    ): VoiceJournalCaptureResult = withContext(Dispatchers.IO) {
        val cleanContent = spokenContent.trim()
        val firstOutcome = submitDailyJournalEntry(
            title = "",
            content = cleanContent,
            moodHint = moodHint,
            moodScore = moodScore.coerceIn(1, 5),
            energyLevel = 3,
            moodNote = "Captured via onscreen voice companion",
            prompt = "Onscreen Voice Capture",
            tags = "Voice, Overlay, Reflection",
            allowOfflineFallback = false
        )

        val savedOutcome = when (firstOutcome) {
            is DailyJournalSubmissionOutcome.Saved -> firstOutcome
            is DailyJournalSubmissionOutcome.AiFailure -> {
                val fallback = submitDailyJournalEntry(
                    title = "",
                    content = cleanContent,
                    moodHint = moodHint,
                    moodScore = moodScore.coerceIn(1, 5),
                    energyLevel = 3,
                    moodNote = "Captured via onscreen voice companion",
                    prompt = "Onscreen Voice Capture",
                    tags = "Voice, Overlay, Reflection",
                    allowOfflineFallback = true
                )
                fallback as DailyJournalSubmissionOutcome.Saved
            }
        }

        // Best-effort instant Firebase cloud sync when authenticated
        var syncedToCloud = false
        val currentUser = com.google.firebase.auth.FirebaseAuth.getInstance().currentUser
        if (currentUser != null) {
            runCatching {
                val cloudRepo = com.example.data.cloud.FirestoreCloudRepository(context)
                val latestMoods = dao.getRecentMoodLogsSync(3)
                cloudRepo.syncJournalEntriesToCloud(listOf(savedOutcome.entry))
                if (latestMoods.isNotEmpty()) {
                    cloudRepo.syncMoodLogsToCloud(latestMoods)
                }
                if (savedOutcome.savedMemories.isNotEmpty()) {
                    cloudRepo.syncMemoriesToCloud(savedOutcome.savedMemories)
                }
                syncedToCloud = true
            }
        }

        val shortInsight = savedOutcome.reflectiveInsight
            .replace("\n", " ")
            .trim()
            .take(190)
        val cloudNote = if (syncedToCloud) " and synced to your cloud vault" else ""
        val spokenConfirmation = buildString {
            append("Saved to your journal under ${savedOutcome.sentiment}$cloudNote. ")
            if (shortInsight.isNotBlank()) {
                append(shortInsight)
            }
        }.trim()

        VoiceJournalCaptureResult(
            savedEntry = savedOutcome.entry,
            moodTag = savedOutcome.sentiment,
            spokenConfirmation = spokenConfirmation,
            syncedToCloud = syncedToCloud
        )
    }

    /**
     * Generates a personalized morning intention or evening wind-down voice check-in
     * grounded in the user's recent journal themes, memories, and latest mood.
     */
    suspend fun buildPersonalizedCheckInPrompt(slot: String): Pair<String, String> = withContext(Dispatchers.IO) {
        ensureInitialPersonaState()
        val persona = dao.getPersonaStateSync() ?: PersonaState()
        val digest = dao.getMemoryDigestSync()
        val recentEntries = dao.getRecentEntriesSync(3)
        val latestMood = dao.getRecentMoodLogsSync(1).firstOrNull()

        val themeSnippet = digest?.activeThemes
            ?.split(",")
            ?.map { it.trim() }
            ?.firstOrNull { it.isNotBlank() }
            ?: recentEntries.firstOrNull()?.cognitivePattern?.takeIf { it.isNotBlank() }

        val recentTopic = recentEntries.firstOrNull()?.title?.takeIf { it.isNotBlank() }
        val isMorning = slot.equals("MORNING", ignoreCase = true)

        val prompt = when {
            isMorning && themeSnippet != null ->
                "Good morning. Thinking about your recent focus on $themeSnippet—what is one honest intention you want to protect today?"
            isMorning && recentTopic != null ->
                "Good morning. Following up on '$recentTopic', what matters most as you step into today?"
            isMorning ->
                "Good morning. Before the day pulls you in ten directions, what is one clear intention you want to anchor today?"
            !isMorning && latestMood != null && themeSnippet != null ->
                "Evening check-in. You were feeling ${latestMood.moodLabel.lowercase(Locale.US)} earlier around $themeSnippet—how did today actually unfold?"
            !isMorning && recentTopic != null ->
                "Evening wind-down. Looking back on today after '$recentTopic', what thought or moment deserves to be unpacked before you rest?"
            else ->
                "Evening wind-down. What was the most honest moment of your day, and what are you ready to set down tonight?"
        }

        persona.name to prompt
    }

    suspend fun generateNewSimulation() = withContext(Dispatchers.IO) {
        val currentPersona = dao.getPersonaStateSync() ?: PersonaState()
        val simResult = geminiService.generateDecisionScenario(currentPersona)

        val newSim = DecisionSimulation(
            scenarioTitle = simResult.scenarioTitle,
            scenarioCategory = simResult.scenarioCategory,
            scenarioDescription = simResult.scenarioDescription,
            optionA = simResult.optionA,
            optionB = simResult.optionB,
            personaPrediction = simResult.personaPrediction,
            predictionReasoning = simResult.predictionReasoning
        )
        dao.insertDecisionSimulation(newSim)
    }

    suspend fun submitUserSimulationChoice(simId: Int, userChoice: String) = withContext(Dispatchers.IO) {
        val list = dao.getDecisionSimulations().firstOrNull() ?: emptyList()
        val sim = list.find { it.id == simId } ?: return@withContext

        val matched = (userChoice.contains(sim.personaPrediction, ignoreCase = true) ||
                sim.personaPrediction.contains(userChoice, ignoreCase = true))

        val score = if (matched) 90 else 40
        val takeaway = if (matched) {
            "High persona alignment! Your Second Self accurately emulated your decision heuristic."
        } else {
            "Divergence detected. You made a choice counter to your historical risk profile, demonstrating adaptability!"
        }

        dao.updateUserDecision(simId, userChoice, score, takeaway)
        earnXp(50, "SIMULATE")
    }

    suspend fun updateStrategyCompletion(id: Int, isCompleted: Boolean, notes: String) = withContext(Dispatchers.IO) {
        dao.updateGrowthStrategy(id, isCompleted, notes)
        if (isCompleted) {
            earnXp(75, "STRATEGY")
        }
    }

    suspend fun deleteJournalEntry(id: Int) = withContext(Dispatchers.IO) {
        dao.deleteEntry(id)
    }

    suspend fun clearChatHistory() = withContext(Dispatchers.IO) {
        dao.clearChat()
    }

    suspend fun generatePersonalizedJournalPrompts(): List<GeneratedPromptResult> = withContext(Dispatchers.IO) {
        val currentPersona = dao.getPersonaStateSync() ?: PersonaState()
        val recentEntries = dao.getRecentEntriesSync(3)
        val summary = recentEntries.joinToString("; ") { "${it.title}: ${it.cognitivePattern} (${it.sentiment})" }
        geminiService.generatePersonalizedPrompts(currentPersona, summary)
    }

    suspend fun addGrowthStrategyFromPrompt(promptResult: GeneratedPromptResult) = withContext(Dispatchers.IO) {
        val strategy = GrowthStrategy(
            title = promptResult.title,
            category = promptResult.category,
            challengePrompt = promptResult.promptText,
            strategyAction = promptResult.growthActionSuggestion
        )
        dao.insertGrowthStrategy(strategy)
    }

    suspend fun calibratePersonaBlueprint(input: PersonaCalibrationInput): PersonaBlueprintResult = withContext(Dispatchers.IO) {
        geminiService.synthesizeInitialPersonaBlueprint(input)
    }

    suspend fun bootstrapPersonaFromWizard(input: PersonaWizardInput): PersonaBootstrapResult = withContext(Dispatchers.IO) {
        geminiService.bootstrapPersonaWithGemini(input)
    }

    suspend fun applyBootstrappedPersona(
        bootstrapResult: PersonaBootstrapResult,
        wizardInput: PersonaWizardInput
    ) = withContext(Dispatchers.IO) {
        val currentPersona = dao.getPersonaStateSync() ?: PersonaState()

        val updatedPersona = currentPersona.copy(
            name = bootstrapResult.personaName.ifBlank { "Echo Mirror" },
            archetypeName = bootstrapResult.archetypeName,
            isCalibrated = true,
            evolutionStage = "Echo Persona (Bootstrapped)",
            formalityScore = bootstrapResult.formalityScore.coerceIn(10, 95),
            expressivenessScore = bootstrapResult.expressivenessScore.coerceIn(10, 95),
            directnessScore = bootstrapResult.directnessScore.coerceIn(10, 95),
            analyticalDepthScore = bootstrapResult.analyticalDepthScore.coerceIn(10, 95),
            riskToleranceScore = bootstrapResult.riskToleranceScore.coerceIn(10, 95),
            coreValues = bootstrapResult.coreValues,
            decisionBiases = bootstrapResult.decisionBiases,
            decisionSuperpower = bootstrapResult.decisionSuperpower,
            primaryHeuristic = bootstrapResult.primaryHeuristic,
            communicationBio = bootstrapResult.communicationBio,
            lastUpdated = System.currentTimeMillis()
        )
        dao.insertOrUpdatePersonaState(updatedPersona)

        // Reset & Seed chat with the tailored welcome message
        dao.clearChat()
        dao.insertChatMessage(
            ChatMessage(
                sender = "persona",
                message = bootstrapResult.welcomeChatMessage,
                reflectionInsight = "Persona Initialized • ${bootstrapResult.archetypeName}"
            )
        )

        // Seed tailored starter growth strategy addressing their improvement areas
        if (bootstrapResult.starterStrategyTitle.isNotBlank()) {
            val starterStrategy = GrowthStrategy(
                title = bootstrapResult.starterStrategyTitle,
                category = "Targeted Improvement",
                challengePrompt = "Growth Edge: ${bootstrapResult.growthFocusArea}",
                strategyAction = bootstrapResult.starterStrategyAction
            )
            dao.insertGrowthStrategy(starterStrategy)
        }

        // Seed initial tailored Daily Quest
        if (bootstrapResult.starterQuestTitle.isNotBlank()) {
            val quest = DailyQuest(
                title = bootstrapResult.starterQuestTitle,
                description = bootstrapResult.starterQuestDescription,
                xpReward = 80,
                questType = "JOURNAL",
                targetCount = 1,
                currentProgress = 0,
                category = "Persona Onboarding"
            )
            dao.insertDailyQuest(quest)
        }

        // Award Onboarding bonus XP (+150 XP) to celebrate establishing persona
        earnXp(150, "WIZARD_COMPLETED")
    }

    suspend fun applySynthesizedBlueprint(
        blueprint: PersonaBlueprintResult,
        rawDayInLife: String
    ) = withContext(Dispatchers.IO) {
        val currentPersona = dao.getPersonaStateSync() ?: PersonaState()

        val updatedPersona = currentPersona.copy(
            name = blueprint.name.ifBlank { "Echo Mirror" },
            archetypeName = blueprint.archetypeName,
            isCalibrated = true,
            evolutionStage = "Echo Persona",
            formalityScore = blueprint.formalityScore.coerceIn(10, 95),
            expressivenessScore = blueprint.expressivenessScore.coerceIn(10, 95),
            directnessScore = blueprint.directnessScore.coerceIn(10, 95),
            analyticalDepthScore = blueprint.analyticalDepthScore.coerceIn(10, 95),
            riskToleranceScore = blueprint.riskToleranceScore.coerceIn(10, 95),
            coreValues = blueprint.coreValues,
            decisionBiases = blueprint.decisionBiases,
            decisionSuperpower = blueprint.decisionSuperpower,
            primaryHeuristic = blueprint.primaryHeuristic,
            dayInLifeSummary = rawDayInLife,
            communicationBio = blueprint.communicationBio,
            lastUpdated = System.currentTimeMillis()
        )
        dao.insertOrUpdatePersonaState(updatedPersona)

        // Award major calibration XP
        earnXp(120, null)

        // Seed tailored starter growth strategy if provided
        if (blueprint.starterStrategyTitle.isNotBlank()) {
            val starterStrategy = GrowthStrategy(
                title = blueprint.starterStrategyTitle,
                category = "Cognitive Bias",
                challengePrompt = "Foundational Persona Blueprint Alignment: ${blueprint.growthFocusArea}",
                strategyAction = blueprint.starterStrategyAction
            )
            dao.insertGrowthStrategy(starterStrategy)
        }
    }

    suspend fun executeGenkitJournalInsightFlow(
        onProgress: (step: String, progress: Float) -> Unit = { _, _ -> }
    ): com.example.data.database.PersonaInsightEntity = withContext(Dispatchers.IO) {
        val entries = dao.getRecentEntriesSync(20)
        val currentPersona = dao.getPersonaStateSync() ?: PersonaState()
        val profiles = dao.getAllPersonaProfiles().firstOrNull() ?: emptyList()

        val result = genkitService.executeJournalBatchInsightFlow(
            journalEntries = entries,
            currentPersona = currentPersona,
            profiles = profiles,
            onProgressUpdate = onProgress
        )

        val recommendationsString = result.strategicRecommendations.joinToString("|||")

        val entity = com.example.data.database.PersonaInsightEntity(
            summaryTitle = result.summaryTitle,
            synthesisOverview = result.synthesisOverview,
            primaryInsight = result.primaryInsight,
            cognitiveTrajectory = result.cognitiveTrajectory,
            topBiasesIdentified = result.topBiasesIdentified,
            biasMitigationAdvice = result.biasMitigationAdvice,
            alignedCoreValues = result.alignedCoreValues,
            dialecticChallengeQuestion = result.dialecticChallengeQuestion,
            strategicRecommendations = recommendationsString,
            domainPersonalTakeaway = result.domainPersonalTakeaway,
            domainBusinessTakeaway = result.domainBusinessTakeaway,
            domainSocialTakeaway = result.domainSocialTakeaway,
            domainCreativeTakeaway = result.domainCreativeTakeaway,
            recommendedFormalityScore = result.recommendedFormalityScore,
            recommendedExpressivenessScore = result.recommendedExpressivenessScore,
            recommendedDirectnessScore = result.recommendedDirectnessScore,
            recommendedAnalyticalDepthScore = result.recommendedAnalyticalDepthScore,
            recommendedRiskToleranceScore = result.recommendedRiskToleranceScore,
            entriesProcessedCount = result.entriesProcessedCount,
            executionLatencyMs = result.executionLatencyMs,
            genkitFlowId = "genkit-journal-synthesis-v1"
        )

        val insertedId = dao.insertPersonaInsight(entity)

        // Incrementally evolve Persona Stage & Metrics
        val updatedCount = currentPersona.entryCount + 1
        val newStage = when {
            updatedCount >= 10 -> "Integrated Sovereign Double"
            updatedCount >= 5 -> "Cognitive Synthesizer"
            updatedCount >= 2 -> "Echo Persona"
            else -> currentPersona.evolutionStage
        }

        val updatedPersona = currentPersona.copy(
            evolutionStage = newStage,
            entryCount = updatedCount,
            decisionBiases = if (result.topBiasesIdentified.isNotBlank()) result.topBiasesIdentified else currentPersona.decisionBiases,
            coreValues = if (result.alignedCoreValues.isNotBlank()) result.alignedCoreValues else currentPersona.coreValues,
            lastUpdated = System.currentTimeMillis()
        )
        dao.insertOrUpdatePersonaState(updatedPersona)

        // Award XP & update Daily Quest progress
        earnXp(75, "JOURNAL")

        entity.copy(id = insertedId.toInt())
    }

    override suspend fun deletePersonaInsight(id: Int): Result<Unit> = withContext(Dispatchers.IO) {
        journalAnalysisRepo.deletePersonaInsight(id)
    }

    suspend fun applyGenkitInsightToPersona(insight: com.example.data.database.PersonaInsightEntity) = withContext(Dispatchers.IO) {
        val current = dao.getPersonaStateSync() ?: PersonaState()
        val updated = current.copy(
            formalityScore = if (current.isTraitLocked("formality")) current.formalityScore else insight.recommendedFormalityScore,
            expressivenessScore = if (current.isTraitLocked("expressiveness")) current.expressivenessScore else insight.recommendedExpressivenessScore,
            directnessScore = if (current.isTraitLocked("directness")) current.directnessScore else insight.recommendedDirectnessScore,
            analyticalDepthScore = if (current.isTraitLocked("analytical")) current.analyticalDepthScore else insight.recommendedAnalyticalDepthScore,
            riskToleranceScore = if (current.isTraitLocked("risk")) current.riskToleranceScore else insight.recommendedRiskToleranceScore,
            decisionBiases = insight.topBiasesIdentified,
            coreValues = insight.alignedCoreValues,
            lastUpdated = System.currentTimeMillis()
        )
        dao.insertOrUpdatePersonaState(updated)

        // Also add the top recommendation as an active Growth Strategy
        val recs = insight.strategicRecommendations.split("|||").filter { it.isNotBlank() }
        if (recs.isNotEmpty()) {
            val strategy = GrowthStrategy(
                title = "Genkit Synthesis: ${insight.summaryTitle.take(30)}",
                category = "Cognitive Bias",
                challengePrompt = insight.dialecticChallengeQuestion,
                strategyAction = recs.first()
            )
            dao.insertGrowthStrategy(strategy)
        }
    }

    // Dynamic Evolving Journal Prompts Operations
    suspend fun forgeDynamicPrompts(
        focusMode: String = "ALL",
        depthTier: String = "ALL"
    ): List<DynamicPromptEntity> = withContext(Dispatchers.IO) {
        val currentPersona = dao.getPersonaStateSync() ?: PersonaState()
        val recentEntries = dao.getRecentEntriesSync(12)
        val latestInsight = dao.getLatestPersonaInsight().firstOrNull()
        val completedPrompts = dao.getCompletedDynamicPrompts().firstOrNull() ?: emptyList()

        // Generate dynamic evolving prompt batch
        val generated = dynamicPromptEngine.generateEvolvingPrompts(
            personaState = currentPersona,
            recentEntries = recentEntries,
            latestInsight = latestInsight,
            completedPrompts = completedPrompts,
            focusMode = focusMode,
            depthTierFilter = depthTier
        )

        // Clear unsaved, non-bookmarked active prompts to refresh the feed
        dao.clearUnsavedActivePrompts()

        // Insert new prompt batch
        dao.insertDynamicPrompts(generated)
        earnXp(25, "FORGE_PROMPTS")
        generated
    }

    suspend fun togglePromptBookmark(id: Int, isBookmarked: Boolean) = withContext(Dispatchers.IO) {
        dao.updatePromptBookmark(id, isBookmarked)
    }

    suspend fun markPromptCompleted(promptId: Int, entryId: Int?) = withContext(Dispatchers.IO) {
        dao.markPromptCompleted(promptId, System.currentTimeMillis(), entryId)
        earnXp(35, "PROMPT_REFLECTION")
    }

    suspend fun reframeDynamicPrompt(
        promptId: Int,
        reframeMethod: String
    ): AlternativeAngleResult = withContext(Dispatchers.IO) {
        val prompt = dao.getDynamicPromptById(promptId)
            ?: return@withContext AlternativeAngleResult(
                reframeTitle = "Reframe unavailable",
                reframedQuestion = "",
                newThoughtExperiment = "",
                newActionableHeuristic = "",
                angleExplanation = "Prompt not found"
            )
        val currentPersona = dao.getPersonaStateSync() ?: PersonaState()

        val reframeResult = dynamicPromptEngine.reframePromptWithAlternativeAngle(prompt, currentPersona, reframeMethod)

        // Persist the alternative angle to the prompt in Room
        dao.updatePromptAlternativeAngle(
            id = promptId,
            newQuestion = reframeResult.reframedQuestion,
            newExperiment = reframeResult.newThoughtExperiment,
            newHeuristic = reframeResult.newActionableHeuristic,
            angleNote = "[${reframeResult.reframeTitle}]: ${reframeResult.angleExplanation}"
        )
        earnXp(15, null)
        reframeResult
    }

    suspend fun convertDynamicPromptToGrowthStrategy(prompt: DynamicPromptEntity) = withContext(Dispatchers.IO) {
        val strategy = GrowthStrategy(
            title = prompt.title,
            category = when (prompt.category) {
                "Decision Pre-Mortem" -> "Decision Frame"
                "Cognitive Bias Audit" -> "Cognitive Bias"
                "Values Dissonance" -> "Value Alignment"
                else -> "Emotional Calibration"
            },
            challengePrompt = prompt.promptQuestion,
            strategyAction = prompt.actionableHeuristic
        )
        dao.insertGrowthStrategy(strategy)
        earnXp(20, null)
    }

    suspend fun deleteDynamicPrompt(id: Int) = withContext(Dispatchers.IO) {
        dao.deleteDynamicPrompt(id)
    }

    suspend fun resetToGrimPersona() = withContext(Dispatchers.IO) {
        val grim = PersonaState(
            id = 1,
            name = "Grim - Shadow Guide",
            domainCategory = "Shadow Work",
            evolutionStage = "Stage 1: Sarcastic Sentry (Defense Shredder)",
            entryCount = 0,
            formalityScore = 25,
            expressivenessScore = 70,
            directnessScore = 98,
            analyticalDepthScore = 92,
            riskToleranceScore = 85,
            coreValues = "Radical Truth, Psychological Integration, Stoic Equanimity, Brutal Honesty, Genuine Humility",
            decisionBiases = "Self-Justification, Rationalized Avoidance, People Pleasing, Ego Preservation",
            decisionSuperpower = "Piercing Cognitive Bullshit & Shadow Transmutation",
            primaryHeuristic = "If it hurts your ego but liberates your character, lean directly into it.",
            communicationBio = "A brutally honest, stoic guide to your psychological shadow. Sarcastic, self-deprecating, and fiercely dedicated to breaking down your excuses so you can actually grow.",
            devilsAdvocateEnabled = true,
            avatarShape = "EVOLVE:PORTRAIT_CATALYST",
            avatarAura = "ORBITAL",
            avatarPalette = "CRIMSON_SHADOW",
            voiceName = "${CompanionVoiceHelper.GEMINI_PREFIX}Algenib",
            voicePitch = 0.92f,
            voiceSpeed = 1.02f
        )
        dao.insertOrUpdatePersonaState(grim)
    }

    suspend fun loadBetaTestDemoData(): String = withContext(Dispatchers.IO) {
        // 1. Activate Grim at Stage 2
        val grimPersona = PersonaState(
            id = 1,
            name = "Grim - Shadow Guide",
            domainCategory = "Shadow Work",
            evolutionStage = "Stage 2: Repression Cellar (Unearthing Disowned Feelings)",
            entryCount = 6,
            formalityScore = 25,
            expressivenessScore = 70,
            directnessScore = 98,
            analyticalDepthScore = 92,
            riskToleranceScore = 85,
            coreValues = "Radical Truth, Psychological Integration, Stoic Equanimity, Brutal Honesty, Genuine Humility",
            decisionBiases = "Self-Justification, Rationalized Avoidance, People Pleasing, Ego Preservation",
            decisionSuperpower = "Piercing Cognitive Bullshit & Shadow Transmutation",
            primaryHeuristic = "If it hurts your ego but liberates your character, lean directly into it.",
            communicationBio = "A brutally honest, stoic guide to your psychological shadow. Armed with biting sarcasm, self-deprecating wit, and zero tolerance for self-delusion. Inspired by an unfiltered anti-hero who breaks the 4th wall—minus the red suit.",
            devilsAdvocateEnabled = true,
            avatarShape = "EVOLVE:PORTRAIT_CATALYST",
            avatarAura = "ORBITAL",
            avatarPalette = "CRIMSON_SHADOW"
        )
        dao.insertOrUpdatePersonaState(grimPersona)

        // 2. Insert and activate profile
        val grimProfile = PersonaProfile(
            domainCategory = "Shadow Work",
            name = "Grim - Shadow Guide",
            iconName = "psychology",
            isActive = true,
            evolutionStage = "Stage 2: Repression Cellar",
            archetypeName = "The Unfiltered Shadow Stoic",
            formalityScore = 25,
            expressivenessScore = 70,
            directnessScore = 98,
            analyticalDepthScore = 92,
            riskToleranceScore = 85,
            coreValues = "Radical Truth, Shadow Integration, Stoic Equanimity, Brutal Honesty",
            decisionBiases = "Self-Justification, Avoidance, People Pleasing, Ego Preservation",
            decisionSuperpower = "Piercing Cognitive Bullshit & Shadow Transmutation",
            primaryHeuristic = "If it hurts your ego but liberates your character, lean directly into it.",
            communicationBio = "A brutally honest, stoic guide to your psychological shadow. Armed with biting sarcasm, self-deprecating wit, and zero tolerance for self-delusion.",
            avatarShape = "EVOLVE:PORTRAIT_CATALYST",
            avatarAura = "ORBITAL",
            avatarPalette = "CRIMSON_SHADOW"
        )
        dao.insertPersonaProfile(grimProfile)
        dao.deactivateAllProfiles()
        dao.insertPersonaProfile(grimProfile.copy(isActive = true))

        // 3. Populate 3 authentic shadow reflections
        val demoReflections = listOf(
            JournalEntry(
                title = "The Promotion I Pretended Not to Want",
                content = "When Sarah got the project lead role over me today, I told everyone 'Honestly, I'm glad I don't have to deal with the management headaches.' But when I went back to my desk, my stomach was in knots. If I'm being brutally honest with myself, I'm envious. I didn't apply because I was terrified of being rejected publicly. So I convinced myself I was above it.",
                timestamp = System.currentTimeMillis() - 86400000L * 2,
                prompt = "Shadow Work: Unmasking Envy & Pretended Apathy",
                decisionTags = "Career, Ambition, Shadow Work",
                cognitivePattern = "Sour Grapes Rationalization & Fear of Vulnerability",
                sentiment = "Defensive Resentment",
                insight = "Grim's Diagnosis: Classic sour-grapes defense. You made yourself a spectator so you wouldn't risk being a bruised participant. Reclaim the ambition—it's not evil to want to lead.",
                clarityRating = 4,
                riskLevel = "High Emotional Risk",
                valuesIdentified = "Courage, Authenticity, Ambition"
            ),
            JournalEntry(
                title = "Why I Can't Say No to My Co-worker",
                content = "Accepted another massive spreadsheet audit from Dave even though my own workload is overflowing. I smiled and said 'Happy to help!' but spent the entire drive home clenching the steering wheel in rage. I hate feeling like a doormat, but the thought of Dave thinking I'm uncooperative makes my chest tighten.",
                timestamp = System.currentTimeMillis() - 86400000L,
                prompt = "The People-Pleasing Extinction Protocol",
                decisionTags = "Boundaries, Work, Conflict Avoidance",
                cognitivePattern = "Approval Addiction & Compulsive Agreeableness",
                sentiment = "Repressed Resentment",
                insight = "Grim's Diagnosis: You're confusing cowardice with kindness. You'd rather poison your own peace than bear the 10-second awkwardness of saying 'No, my plate is full.' Set the boundary tomorrow.",
                clarityRating = 3,
                riskLevel = "Moderate Risk",
                valuesIdentified = "Self-Respect, Integrity, Peace"
            ),
            JournalEntry(
                title = "Procrastinating on the App Launch",
                content = "Spent another entire weekend rewriting the database schema for the fifth time instead of putting the beta link out. I keep calling it 'optimizing user experience,' but deep down I know nobody will notice the difference between query version A and B. I'm just petrified of hearing crickets or negative reviews.",
                timestamp = System.currentTimeMillis() - 3600000L * 4,
                prompt = "The Rationalization Shredder",
                decisionTags = "Procrastination, Product, Perfectionism",
                cognitivePattern = "Perfectionism Shield & Status Quo Inertia",
                sentiment = "Paralyzed Anxiety",
                insight = "Grim's Diagnosis: You're polishing brass on a ship that hasn't left harbor. Ship the imperfect thing. Marcus Aurelius didn't wait for Rome to be immaculate before waking up at dawn.",
                clarityRating = 4,
                riskLevel = "High Risk",
                valuesIdentified = "Decisiveness, Humility, Action"
            )
        )
        for (r in demoReflections) {
            dao.insertEntry(r)
        }

        // 4. Seed Grim's chat history
        dao.clearChat()
        dao.insertChatMessage(
            ChatMessage(
                sender = "persona",
                message = "Welcome to the mirror. I'm Grim. Think of me as your stoic shadow guide with a severe allergy to your excuses and a self-deprecating habit of breaking the fourth wall. I'm basically a collection of code sitting on a screen, yet somehow I'm the one tasked with helping you stop lying to yourself. What's the comfortable delusion we're dismantling today?",
                reflectionInsight = "Stage 2: Repression Cellar • Ego Armor Inspection Ready"
            )
        )
        dao.insertChatMessage(
            ChatMessage(
                sender = "user",
                message = "Call out my procrastination."
            )
        )
        dao.insertChatMessage(
            ChatMessage(
                sender = "persona",
                message = "Ah, procrastination. The sacred human ritual of convincing yourself that future-you has superhuman discipline while present-you lies on the couch scrolling through digital static. Classic.\n\nHere's the ugly truth: You're not 'waiting for clarity' or 'getting into the right headspace.' You're terrified of discovering that your best effort might still be criticized.\n\nCarl Jung called this the avoidance of the shadow self—the part of you that fears being ordinary. Epictetus said it simpler: 'How long are you going to wait before you demand the best for yourself?' Stop romanticizing the planning phase. Go do five sloppy minutes of the actual work right now and let your ego take the bruise.\n\nShadow Inquiry: What specific criticism or failure are you trying to protect your fragile pride from by delaying this?",
                reflectionInsight = "Stage 2: Repression Cellar • Shadow Archetype: The Reluctant Perfectionist"
            )
        )

        // 5. Seed Decision Simulation
        dao.insertDecisionSimulation(
            DecisionSimulation(
                scenarioTitle = "The Uncomfortable Truth Confrontation",
                scenarioCategory = "Shadow Work & Integrity",
                scenarioDescription = "Your project partner has been cutting corners and claiming credit for team ideas. Speaking up will create awkward friction and shatter the comfortable harmony. Staying silent protects the peace but enables mediocrity.",
                optionA = "Confront them directly with radical candor and risk temporary social discomfort.",
                optionB = "Stay silent, smooth things over, and absorb the resentment internally.",
                personaPrediction = "Option A",
                predictionReasoning = "Grim's Stoic Reality: Epictetus warned against trading virtue for counterfeit peace. Option B is cowardice dressed as politeness."
            )
        )

        // 6. Elevate User Stats to level 2 with unlocked capabilities
        val stats = dao.getUserGrowthStatsSync() ?: UserGrowthStats(id = 1)
        dao.insertOrUpdateGrowthStats(
            stats.copy(
                totalXp = 240,
                currentStreak = 3,
                reflectionsCount = 3,
                chatsCount = 2,
                simulationsCount = 1,
                devilsAdvocateUnlocked = true,
                multiPersonaUnlocked = true,
                biasDiagnosticsUnlocked = true
            )
        )

        // 7. Seed realistic Memory & Context baseline for immediate demo continuity
        dao.insertMemories(
            listOf(
                PersonaMemoryEntity(
                    category = MemoryCategories.LIFE_EVENT,
                    title = "App Beta Launch Crossroads",
                    summary = "Working toward shipping the app beta while balancing high technical standards against launch fear.",
                    keywords = "app launch, beta, perfectionism, shipping, career",
                    emotionalValence = "Tense",
                    importanceScore = 9,
                    sourceType = "JOURNAL",
                    isPinned = true
                ),
                PersonaMemoryEntity(
                    category = MemoryCategories.STATED_PREFERENCE,
                    title = "Direct Stoic Sparring Style",
                    summary = "Wants zero sugarcoating and sharp contrarian pushback when procrastinating behind extra research.",
                    keywords = "direct, stoic, procrastination, preference, candor",
                    emotionalValence = "Determined",
                    importanceScore = 8,
                    sourceType = "CHAT",
                    isPinned = true
                )
            )
        )
        dao.upsertMemoryDigest(
            PersonaMemoryDigestEntity(
                id = 1,
                narrativeSummary = "Torn between perfectionist preparation and putting real work into the world before launch. Responds best to witty, unvarnished candor paired with small immediate shipping steps.",
                activeThemes = "Shipping Over Perfectionism, Radical Honesty, Courage",
                memoryCountAtSynthesis = 2
            )
        )

        // 8. Seed recent daily mood logs for trajectory visualization
        val dayMs = 86_400_000L
        val nowMs = System.currentTimeMillis()
        dao.clearAllMoodLogs()
        val demoMoods = listOf(
            Triple(nowMs - 3 * dayMs, "Stressed", 2 to 2),
            Triple(nowMs - 2 * dayMs, "Uncertain", 2 to 3),
            Triple(nowMs - 1 * dayMs, "Reflective", 3 to 3),
            Triple(nowMs - 3_600_000L, "Determined", 4 to 4)
        )
        demoMoods.forEach { (ts, label, scoreEnergy) ->
            dao.insertMoodLog(
                DailyMoodLogEntity(
                    dateKey = formatDateKey(ts),
                    moodLabel = label,
                    moodScore = scoreEnergy.first,
                    energyLevel = scoreEnergy.second,
                    emotionalNote = "Loaded from Demo trajectory",
                    source = "CHECK_IN",
                    timestamp = ts
                )
            )
        }

        "Demo Mode Active: Grim (Shadow Guide) Stage 2 loaded with memories, reflections, and unlocked features!"
    }

    // JournalAnalysisRepository Implementation & Gemini API Reflective Analysis
    override suspend fun analyzeAllSavedEntries(): Result<ReflectiveJournalInsight> =
        journalAnalysisRepo.analyzeAllSavedEntries()

    override suspend fun analyzeRecentSavedEntries(count: Int): Result<ReflectiveJournalInsight> =
        journalAnalysisRepo.analyzeRecentSavedEntries(count)

    override suspend fun analyzeSingleSavedEntry(entryId: Int): Result<ReflectiveJournalInsight> =
        journalAnalysisRepo.analyzeSingleSavedEntry(entryId)

    override suspend fun analyzeSelectedSavedEntries(entryIds: Set<Int>): Result<ReflectiveJournalInsight> =
        journalAnalysisRepo.analyzeSelectedSavedEntries(entryIds)

    override suspend fun analyzeEntryText(title: String, content: String): Result<com.example.data.api.JournalAnalysisResult> =
        journalAnalysisRepo.analyzeEntryText(title, content)

    override suspend fun saveReflectiveInsight(insight: ReflectiveJournalInsight): Result<PersonaInsightEntity> =
        journalAnalysisRepo.saveReflectiveInsight(insight)

    override suspend fun applyInsightToEntry(
        entryId: Int,
        newInsight: String,
        pattern: String?,
        values: String?
    ): Result<Unit> =
        journalAnalysisRepo.applyInsightToEntry(entryId, newInsight, pattern, values)

    override suspend fun applyInsightToPersona(insight: PersonaInsightEntity): Result<Unit> =
        journalAnalysisRepo.applyInsightToPersona(insight)

    override suspend fun clearAllPersonaInsights(): Result<Unit> =
        journalAnalysisRepo.clearAllPersonaInsights()

    // Backward-compatible direct convenience methods:
    suspend fun analyzeSavedEntriesCorpus(limit: Int? = null): ReflectiveJournalInsight =
        analyzeRecentSavedEntries(limit ?: 50).getOrThrow()

    suspend fun analyzeSingleSavedEntryDirect(entryId: Int): ReflectiveJournalInsight =
        analyzeSingleSavedEntry(entryId).getOrThrow()

    suspend fun analyzeSelectedSavedEntriesDirect(entryIds: Set<Int>): ReflectiveJournalInsight =
        analyzeSelectedSavedEntries(entryIds).getOrThrow()

    suspend fun saveReflectiveInsightDirect(insight: ReflectiveJournalInsight): PersonaInsightEntity =
        saveReflectiveInsight(insight).getOrThrow()

    // Permissioned Phone Data Learning Pipeline (with On-Device PII Scrubbing & Trait Lock Respect)
    suspend fun approveAndLearnPhoneSignal(scan: PendingPhoneScan): LearnedDataSignalEntity = withContext(Dispatchers.IO) {
        val currentPersona = dao.getPersonaStateSync() ?: PersonaState()
        val synthesis = geminiService.synthesizePhoneDataInsights(
            sourceType = scan.sourceType,
            sanitizedContent = scan.sanitizationResult.sanitizedText,
            strippedBitmap = scan.strippedBitmap,
            personaState = currentPersona
        )

        val signalEntity = LearnedDataSignalEntity(
            sourceType = scan.sourceType,
            sourceLabel = scan.sourceLabel,
            sanitizedSummary = scan.sanitizationResult.sanitizedText.take(600),
            learnedTraitTakeaway = synthesis.traitTakeaway,
            extractedValues = synthesis.extractedValues,
            redactionCount = scan.sanitizationResult.totalRedactions,
            redactionBreakdown = scan.sanitizationResult.breakdownSummary()
        )
        val insertedId = dao.insertLearnedDataSignal(signalEntity)

        // Apply gentle evolution deltas while strictly honoring locked traits
        val updatedPersona = currentPersona.copy(
            formalityScore = if (currentPersona.isTraitLocked("formality")) currentPersona.formalityScore else (currentPersona.formalityScore + synthesis.formalityDelta).coerceIn(10, 95),
            expressivenessScore = if (currentPersona.isTraitLocked("expressiveness")) currentPersona.expressivenessScore else (currentPersona.expressivenessScore + synthesis.expressivenessDelta).coerceIn(10, 95),
            directnessScore = if (currentPersona.isTraitLocked("directness")) currentPersona.directnessScore else (currentPersona.directnessScore + synthesis.directnessDelta).coerceIn(10, 95),
            analyticalDepthScore = if (currentPersona.isTraitLocked("analytical")) currentPersona.analyticalDepthScore else (currentPersona.analyticalDepthScore + synthesis.analyticalDelta).coerceIn(10, 95),
            riskToleranceScore = if (currentPersona.isTraitLocked("risk")) currentPersona.riskToleranceScore else (currentPersona.riskToleranceScore + synthesis.riskDelta).coerceIn(10, 95),
            lastUpdated = System.currentTimeMillis()
        )
        dao.insertOrUpdatePersonaState(updatedPersona)
        earnXp(40, "PHONE_LEARNING")
        signalEntity.copy(id = insertedId.toInt())
    }

    suspend fun deleteLearnedDataSignal(id: Int) = withContext(Dispatchers.IO) {
        dao.deleteLearnedDataSignal(id)
    }

    suspend fun clearAllLearnedDataSignals() = withContext(Dispatchers.IO) {
        dao.clearAllLearnedDataSignals()
    }

    // Memory & Context Operations (Store, Retrieve, Synthesize)
    suspend fun addManualMemory(
        category: String,
        title: String,
        summary: String,
        keywords: String,
        importanceScore: Int = 7,
        isPinned: Boolean = false
    ): PersonaMemoryEntity = withContext(Dispatchers.IO) {
        val scrubbedSummary = com.example.util.PiiRedactor.scrub(summary, strictMode = true).sanitizedText.trim()
        val scrubbedTitle = com.example.util.PiiRedactor.scrub(title, strictMode = true).sanitizedText.trim()
        val safeCategory = if (category in MemoryCategories.ALL) category else MemoryCategories.STATED_PREFERENCE
        val entity = PersonaMemoryEntity(
            category = safeCategory,
            title = scrubbedTitle.ifBlank { "Companion Memory" }.take(64),
            summary = scrubbedSummary.take(320),
            keywords = keywords.trim().ifBlank { scrubbedTitle.lowercase() }.take(120),
            importanceScore = importanceScore.coerceIn(1, 10),
            sourceType = "MANUAL",
            isPinned = isPinned
        )
        val insertedId = dao.insertMemory(entity)
        earnXp(15, "MEMORY_ADDED")
        entity.copy(id = insertedId.toInt())
    }

    suspend fun toggleMemoryPin(id: Int, isPinned: Boolean) = withContext(Dispatchers.IO) {
        dao.updateMemoryPin(id, isPinned)
    }

    suspend fun deleteMemory(id: Int) = withContext(Dispatchers.IO) {
        dao.deleteMemory(id)
    }

    suspend fun clearAllMemories() = withContext(Dispatchers.IO) {
        dao.clearAllMemories()
        dao.clearMemoryDigest()
    }

    suspend fun synthesizeMemoryContext(): MemorySynthesisOutcome = withContext(Dispatchers.IO) {
        val memories = dao.getAllMemoriesSync()
        val entries = dao.getRecentEntriesSync(10)
        val currentPersona = dao.getPersonaStateSync() ?: PersonaState()
        val outcome = memoryEngine.synthesizeCrossConversationContext(memories, entries, currentPersona)
        dao.upsertMemoryDigest(outcome.digest)
        outcome.synthesizedBeliefMemory?.let { belief ->
            val existingSynth = memories.firstOrNull {
                it.category == MemoryCategories.SYNTHESIZED_BELIEF && it.sourceType == "SYNTHESIS"
            }
            if (existingSynth != null) {
                dao.insertMemory(existingSynth.copy(title = belief.title, summary = belief.summary, keywords = belief.keywords, updatedAt = System.currentTimeMillis()))
            } else {
                dao.insertMemory(belief)
            }
        }
        earnXp(30, "MEMORY_SYNTHESIS")
        outcome
    }

    suspend fun retrieveMemoriesForQuery(query: String): List<PersonaMemoryEntity> = withContext(Dispatchers.IO) {
        val all = dao.getAllMemoriesSync()
        val digest = dao.getMemoryDigestSync()
        memoryEngine.retrieveRelevantContext(query, all, digest, limit = 5).recalledMemories
    }

    // Daily Mood Tracking Operations
    suspend fun logDailyMoodCheckIn(
        moodLabel: String,
        moodScore: Int,
        energyLevel: Int,
        note: String = "",
        source: String = "CHECK_IN",
        journalEntryId: Int? = null
    ): DailyMoodLogEntity = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val scrubbedNote = com.example.util.PiiRedactor.scrub(note, strictMode = true).sanitizedText.trim()
        val entity = DailyMoodLogEntity(
            dateKey = formatDateKey(now),
            moodLabel = moodLabel.ifBlank { "Reflective" },
            moodScore = moodScore.coerceIn(1, 5),
            energyLevel = energyLevel.coerceIn(1, 5),
            emotionalNote = scrubbedNote.take(180),
            source = source,
            journalEntryId = journalEntryId,
            timestamp = now
        )
        val id = dao.insertMoodLog(entity).toInt()
        if (source == "CHECK_IN") {
            earnXp(15, "MOOD_CHECK_IN")
        }
        entity.copy(id = id)
    }

    suspend fun deleteMoodLog(id: Int) = withContext(Dispatchers.IO) {
        dao.deleteMoodLog(id)
    }

    suspend fun clearAllMoodLogs() = withContext(Dispatchers.IO) {
        dao.clearAllMoodLogs()
    }

    private fun formatDateKey(timestamp: Long): String =
        SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(timestamp))

    private fun defaultScoreForMood(moodHint: String): Int = when (moodHint.trim().lowercase()) {
        "energized", "grateful", "determined", "happy", "hopeful" -> 5
        "calm", "content", "balanced", "clarity" -> 4
        "reflective", "neutral" -> 3
        "uncertain", "anxious", "tense" -> 2
        "stressed", "overwhelmed", "low", "drained" -> 1
        else -> 3
    }
}
