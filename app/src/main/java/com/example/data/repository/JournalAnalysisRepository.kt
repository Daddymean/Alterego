package com.example.data.repository

import android.content.Context
import com.example.data.api.GeminiPersonaService
import com.example.data.api.JournalAnalysisResult
import com.example.data.api.ReflectiveJournalInsight
import com.example.data.database.AppDatabase
import com.example.data.database.GrowthStrategy
import com.example.data.database.JournalDao
import com.example.data.database.JournalEntry
import com.example.data.database.PersonaInsightEntity
import com.example.data.database.PersonaState
import com.example.data.database.UserGrowthStats
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext

/**
 * Repository interface defining operations to analyze journal entries and provide
 * persona-based cognitive insights using the Gemini API and local Room persistence.
 */
interface JournalAnalysisRepository {

    /**
     * Flow of all saved journal entries ordered chronologically (newest first).
     */
    val journalEntries: Flow<List<JournalEntry>>

    /**
     * Flow of the active persona state containing cognitive scores and heuristics.
     */
    val personaState: Flow<PersonaState?>

    /**
     * Flow of historical persona insights saved from Gemini analyses.
     */
    val personaInsights: Flow<List<PersonaInsightEntity>>

    /**
     * Flow of the most recently generated persona insight.
     */
    val latestPersonaInsight: Flow<PersonaInsightEntity?>

    /**
     * Analyzes all saved journal entries using the Gemini API, contextualized by the active
     * persona profile, to generate longitudinal cognitive synthesis and persona-based reflective insights.
     */
    suspend fun analyzeAllSavedEntries(): Result<ReflectiveJournalInsight>

    /**
     * Analyzes recent saved journal entries (default 5) with Gemini to capture current
     * cognitive trajectory, emotional shifts, and emerging reasoning patterns.
     */
    suspend fun analyzeRecentSavedEntries(count: Int = 5): Result<ReflectiveJournalInsight>

    /**
     * Performs an in-depth cognitive deep-dive analysis on a single saved journal entry by ID.
     */
    suspend fun analyzeSingleSavedEntry(entryId: Int): Result<ReflectiveJournalInsight>

    /**
     * Analyzes a specific curated subset of saved journal entries by their IDs.
     */
    suspend fun analyzeSelectedSavedEntries(entryIds: Set<Int>): Result<ReflectiveJournalInsight>

    /**
     * Evaluates uncommitted or in-progress journal entry text against the active persona using Gemini,
     * providing immediate feedback on cognitive patterns, sentiments, and persona matrix deltas.
     */
    suspend fun analyzeEntryText(title: String, content: String): Result<JournalAnalysisResult>

    /**
     * Persists a synthesized reflective insight into the local database, awards reflective XP,
     * and advances daily cognitive quests.
     */
    suspend fun saveReflectiveInsight(insight: ReflectiveJournalInsight): Result<PersonaInsightEntity>

    /**
     * Updates an existing journal entry with a new reflective insight, cognitive pattern,
     * or identified core values discovered during analysis.
     */
    suspend fun applyInsightToEntry(
        entryId: Int,
        newInsight: String,
        pattern: String? = null,
        values: String? = null
    ): Result<Unit>

    /**
     * Evolves the active persona's scores and core biases based on the recommendations of a
     * synthesized insight, optionally seeding a tailored growth strategy.
     */
    suspend fun applyInsightToPersona(insight: PersonaInsightEntity): Result<Unit>

    /**
     * Deletes a persona insight record by its ID.
     */
    suspend fun deletePersonaInsight(id: Int): Result<Unit>

    /**
     * Clears all stored persona insights history.
     */
    suspend fun clearAllPersonaInsights(): Result<Unit>
}

/**
 * Default implementation of [JournalAnalysisRepository] coordinating between [JournalDao] (Room)
 * and [GeminiPersonaService] (Gemini API) to deliver comprehensive persona-based reflection insights.
 */
class DefaultJournalAnalysisRepository(
    private val context: Context,
    private val dao: JournalDao,
    private val geminiService: GeminiPersonaService
) : JournalAnalysisRepository {

    constructor(context: Context) : this(
        context = context,
        dao = AppDatabase.getInstance(context).journalDao(),
        geminiService = GeminiPersonaService(context)
    )

    override val journalEntries: Flow<List<JournalEntry>> = dao.getAllEntries()
    override val personaState: Flow<PersonaState?> = dao.getPersonaState()
    override val personaInsights: Flow<List<PersonaInsightEntity>> = dao.getAllPersonaInsights()
    override val latestPersonaInsight: Flow<PersonaInsightEntity?> = dao.getLatestPersonaInsight()

    override suspend fun analyzeAllSavedEntries(): Result<ReflectiveJournalInsight> = withContext(Dispatchers.IO) {
        try {
            val entries = dao.getRecentEntriesSync(50)
            if (entries.isEmpty()) {
                return@withContext Result.failure(
                    IllegalStateException("No saved journal entries found to analyze. Please record a reflection first.")
                )
            }
            val persona = dao.getPersonaStateSync() ?: PersonaState()
            val insight = geminiService.analyzeSavedEntriesCorpus(entries, persona)
            Result.success(insight)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun analyzeRecentSavedEntries(count: Int): Result<ReflectiveJournalInsight> = withContext(Dispatchers.IO) {
        try {
            val safeCount = count.coerceAtLeast(1)
            val entries = dao.getRecentEntriesSync(safeCount)
            if (entries.isEmpty()) {
                return@withContext Result.failure(
                    IllegalStateException("No saved journal entries found to analyze.")
                )
            }
            val persona = dao.getPersonaStateSync() ?: PersonaState()
            val insight = geminiService.analyzeSavedEntriesCorpus(entries, persona)
            Result.success(insight)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun analyzeSingleSavedEntry(entryId: Int): Result<ReflectiveJournalInsight> = withContext(Dispatchers.IO) {
        try {
            val entry = dao.getEntryById(entryId)
                ?: return@withContext Result.failure(IllegalArgumentException("Entry #$entryId not found in database."))
            val persona = dao.getPersonaStateSync() ?: PersonaState()
            val insight = geminiService.analyzeSingleSavedEntry(entry, persona)
            Result.success(insight)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun analyzeSelectedSavedEntries(entryIds: Set<Int>): Result<ReflectiveJournalInsight> = withContext(Dispatchers.IO) {
        try {
            if (entryIds.isEmpty()) {
                return@withContext Result.failure(IllegalArgumentException("No entry IDs selected for analysis."))
            }
            val allEntries = dao.getRecentEntriesSync(100)
            val selected = allEntries.filter { it.id in entryIds }
            if (selected.isEmpty()) {
                return@withContext Result.failure(IllegalArgumentException("None of the selected entry IDs exist in the local records."))
            }
            val persona = dao.getPersonaStateSync() ?: PersonaState()
            val insight = geminiService.analyzeSavedEntriesCorpus(selected, persona)
            Result.success(insight)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun analyzeEntryText(title: String, content: String): Result<JournalAnalysisResult> = withContext(Dispatchers.IO) {
        try {
            val persona = dao.getPersonaStateSync() ?: PersonaState()
            val result = geminiService.analyzeJournalEntry(title, content, persona)
            Result.success(result)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun saveReflectiveInsight(insight: ReflectiveJournalInsight): Result<PersonaInsightEntity> = withContext(Dispatchers.IO) {
        try {
            val recommendationsString = (insight.deepReflectiveQuestions + insight.actionableHeuristic).joinToString("|||")
            val entity = PersonaInsightEntity(
                summaryTitle = insight.summaryTitle,
                synthesisOverview = insight.synthesisOverview,
                primaryInsight = insight.primaryInsight,
                cognitiveTrajectory = insight.emotionalTrajectory,
                topBiasesIdentified = insight.detectedBiasesAndBlindspots.joinToString(", "),
                biasMitigationAdvice = insight.shadowRemedy,
                alignedCoreValues = insight.identifiedCoreValues.joinToString(", "),
                dialecticChallengeQuestion = insight.deepReflectiveQuestions.firstOrNull() ?: "",
                strategicRecommendations = recommendationsString,
                domainPersonalTakeaway = insight.primaryInsight,
                domainBusinessTakeaway = insight.actionableHeuristic,
                domainSocialTakeaway = insight.shadowRemedy,
                domainCreativeTakeaway = insight.recurringCognitivePatterns.joinToString(", "),
                recommendedFormalityScore = 50,
                recommendedExpressivenessScore = 60,
                recommendedDirectnessScore = 70,
                recommendedAnalyticalDepthScore = 75,
                recommendedRiskToleranceScore = 60,
                entriesProcessedCount = insight.entriesAnalyzedCount,
                executionLatencyMs = 0L,
                genkitFlowId = "gemini-reflective-analyzer"
            )
            val id = dao.insertPersonaInsight(entity)
            awardXp(50, "REFLECTIVE_INSIGHT")
            Result.success(entity.copy(id = id.toInt()))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun applyInsightToEntry(
        entryId: Int,
        newInsight: String,
        pattern: String?,
        values: String?
    ): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val entry = dao.getEntryById(entryId)
                ?: return@withContext Result.failure(IllegalArgumentException("Entry #$entryId not found."))
            val updatedPattern = pattern ?: entry.cognitivePattern
            val updatedValues = values ?: entry.valuesIdentified
            dao.updateEntryInsight(entryId, newInsight, updatedPattern, updatedValues)
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun applyInsightToPersona(insight: PersonaInsightEntity): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val current = dao.getPersonaStateSync() ?: PersonaState()
            val updated = current.copy(
                formalityScore = if (current.isTraitLocked("formality")) current.formalityScore else insight.recommendedFormalityScore.coerceIn(10, 95),
                expressivenessScore = if (current.isTraitLocked("expressiveness")) current.expressivenessScore else insight.recommendedExpressivenessScore.coerceIn(10, 95),
                directnessScore = if (current.isTraitLocked("directness")) current.directnessScore else insight.recommendedDirectnessScore.coerceIn(10, 95),
                analyticalDepthScore = if (current.isTraitLocked("analytical")) current.analyticalDepthScore else insight.recommendedAnalyticalDepthScore.coerceIn(10, 95),
                riskToleranceScore = if (current.isTraitLocked("risk")) current.riskToleranceScore else insight.recommendedRiskToleranceScore.coerceIn(10, 95),
                decisionBiases = if (insight.topBiasesIdentified.isNotBlank()) insight.topBiasesIdentified else current.decisionBiases,
                coreValues = if (insight.alignedCoreValues.isNotBlank()) insight.alignedCoreValues else current.coreValues,
                lastUpdated = System.currentTimeMillis()
            )
            dao.insertOrUpdatePersonaState(updated)

            // Seed recommended strategy
            val recs = insight.strategicRecommendations.split("|||").filter { it.isNotBlank() }
            if (recs.isNotEmpty()) {
                val strategy = GrowthStrategy(
                    title = "Insight Synthesis: ${insight.summaryTitle.take(30)}",
                    category = "Cognitive Bias",
                    challengePrompt = insight.dialecticChallengeQuestion.ifBlank { insight.synthesisOverview },
                    strategyAction = recs.first()
                )
                dao.insertGrowthStrategy(strategy)
            }

            awardXp(30, "PERSONA_ADAPTATION")
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun deletePersonaInsight(id: Int): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            dao.deletePersonaInsight(id)
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun clearAllPersonaInsights(): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            dao.clearAllPersonaInsights()
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private suspend fun awardXp(amount: Int, questType: String?) {
        try {
            val stats = dao.getUserGrowthStatsSync() ?: UserGrowthStats(id = 1)
            val updated = stats.copy(
                totalXp = stats.totalXp + amount,
                reflectionsCount = stats.reflectionsCount + 1,
                lastActiveDateMillis = System.currentTimeMillis()
            )
            dao.insertOrUpdateGrowthStats(updated)

            if (questType != null) {
                val quests = dao.getDailyQuestsSync()
                for (quest in quests) {
                    if (quest.questType.equals(questType, ignoreCase = true) || quest.questType.equals("JOURNAL", ignoreCase = true)) {
                        if (!quest.isClaimed && quest.currentProgress < quest.targetCount) {
                            dao.updateQuestProgress(quest.id, quest.currentProgress + 1)
                        }
                    }
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }
}
