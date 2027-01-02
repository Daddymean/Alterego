package com.example.data.memory

import com.example.util.LocalVaultProfile
import android.util.Log
import com.example.data.database.DailyMoodLogEntity
import com.example.data.database.JournalEntry
import com.example.data.database.PersonaMemoryDigestEntity
import com.example.data.database.PersonaMemoryEntity
import com.example.data.database.PersonaState
import com.example.util.PiiRedactor
import com.google.firebase.Firebase
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.GenerativeBackend
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.generationConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import kotlin.math.max

private const val TAG = "PersonaMemoryEngine"

object MemoryCategories {
    const val PAST_INTERACTION = "PAST_INTERACTION"
    const val STATED_PREFERENCE = "STATED_PREFERENCE"
    const val LIFE_EVENT = "LIFE_EVENT"
    const val SYNTHESIZED_BELIEF = "SYNTHESIZED_BELIEF"

    val ALL = listOf(LIFE_EVENT, STATED_PREFERENCE, PAST_INTERACTION, SYNTHESIZED_BELIEF)

    fun labelFor(category: String): String = when (category) {
        LIFE_EVENT -> "Life Event"
        STATED_PREFERENCE -> "Preference"
        PAST_INTERACTION -> "Past Interaction"
        SYNTHESIZED_BELIEF -> "Synthesized Insight"
        else -> "Memory"
    }
}

data class RetrievedMemoryContext(
    val recalledMemories: List<PersonaMemoryEntity>,
    val formattedPromptBlock: String,
    val recallBadgeSummary: String
)

data class MemorySynthesisOutcome(
    val digest: PersonaMemoryDigestEntity,
    val synthesizedBeliefMemory: PersonaMemoryEntity?,
    val usedCloudGemini: Boolean
)

data class DailyJournalParseResult(
    val suggestedTitle: String,
    val moodTag: String,
    val cognitivePattern: String,
    val identifiedValues: String,
    val identifiedBiases: String,
    val reflectiveInsight: String,
    val followUpQuestion: String,
    val formalityDelta: Int,
    val expressivenessDelta: Int,
    val directnessDelta: Int,
    val analyticalDelta: Int,
    val riskDelta: Int,
    val narrativeThemeAddendum: String,
    val extractedMemories: List<PersonaMemoryEntity>,
    val usedCloudGemini: Boolean
)

class PersonaMemoryEngine {

    private val extractionModel by lazy {
        val memoryItemSchema = Schema.obj(
            properties = mapOf(
                "category" to Schema.enumeration(
                    values = MemoryCategories.ALL,
                    description = "One of LIFE_EVENT, STATED_PREFERENCE, PAST_INTERACTION, SYNTHESIZED_BELIEF"
                ),
                "title" to Schema.string(description = "3-7 word concise anchor title"),
                "summary" to Schema.string(description = "1-2 factual privacy-safe sentences capturing what the companion should remember"),
                "keywords" to Schema.string(description = "3-5 comma-separated lowercase retrieval keywords"),
                "emotionalValence" to Schema.string(description = "1-2 word emotional tone such as Determined, Reflective, Anxious, Hopeful"),
                "importanceScore" to Schema.integer(description = "Importance rating from 1 to 10")
            )
        )
        val rootSchema = Schema.obj(
            properties = mapOf(
                "memories" to Schema.array(
                    items = memoryItemSchema,
                    description = "0 to 2 salient long-term memories extracted from this text"
                )
            )
        )
        check(!LocalVaultProfile.isCloudBlockedForProcess()) { "Cloud AI disabled in Local Vault Profile" }
        Firebase.ai(backend = GenerativeBackend.googleAI()).generativeModel(
            modelName = "gemini-3.8-flash",
            generationConfig = generationConfig {
                responseMimeType = "application/json"
                responseSchema = rootSchema
            }
        )
    }

    private val synthesisModel by lazy {
        val synthesisSchema = Schema.obj(
            properties = mapOf(
                "narrativeSummary" to Schema.string(
                    description = "2-3 sentences synthesizing the user's evolving life events, stated communication preferences, and recurring cognitive themes across conversations."
                ),
                "activeThemes" to Schema.string(
                    description = "3-5 comma-separated core themes uniting these memories."
                ),
                "metaInsightTitle" to Schema.string(
                    description = "3-6 word title for the highest-leverage cross-conversation pattern discovered."
                ),
                "metaInsightSummary" to Schema.string(
                    description = "1-2 sentences articulating how past events and preferences shape the user's current choices."
                )
            )
        )
        check(!LocalVaultProfile.isCloudBlockedForProcess()) { "Cloud AI disabled in Local Vault Profile" }
        Firebase.ai(backend = GenerativeBackend.googleAI()).generativeModel(
            modelName = "gemini-3.8-flash",
            generationConfig = generationConfig {
                responseMimeType = "application/json"
                responseSchema = synthesisSchema
            }
        )
    }

    private val dailyJournalModel by lazy {
        val memoryItemSchema = Schema.obj(
            properties = mapOf(
                "category" to Schema.enumeration(
                    values = listOf(
                        MemoryCategories.LIFE_EVENT,
                        MemoryCategories.STATED_PREFERENCE,
                        MemoryCategories.PAST_INTERACTION
                    ),
                    description = "LIFE_EVENT for milestones/changes, STATED_PREFERENCE for boundaries/likes/goals, PAST_INTERACTION for key realizations"
                ),
                "title" to Schema.string(description = "3-7 word concise memory anchor title"),
                "summary" to Schema.string(description = "1-2 privacy-safe factual sentences for long-term memory"),
                "keywords" to Schema.string(description = "3-5 comma-separated lowercase retrieval keywords"),
                "emotionalValence" to Schema.string(description = "1-2 word emotional valence"),
                "importanceScore" to Schema.integer(description = "Importance rating from 1 to 10")
            )
        )
        val dailySchema = Schema.obj(
            properties = mapOf(
                "suggestedTitle" to Schema.string(description = "Concise 3-7 word title summarizing this daily entry"),
                "moodTag" to Schema.string(description = "1-2 word emotional tone such as Reflective, Determined, Anxious, Calm, Energized"),
                "cognitivePattern" to Schema.string(description = "2-5 word reasoning or emotional pattern observed"),
                "identifiedValues" to Schema.string(description = "Comma-separated core values reflected (2-4 items)"),
                "identifiedBiases" to Schema.string(description = "Comma-separated potential blind spots or biases (1-3 items)"),
                "reflectiveInsight" to Schema.string(description = "2-3 empathetic, candid sentences written in the companion's voice linking today's thought with recalled memories"),
                "followUpQuestion" to Schema.string(description = "One piercing or nurturing reflection question to explore next"),
                "formalityDelta" to Schema.integer(description = "Trait delta from -5 to 5"),
                "expressivenessDelta" to Schema.integer(description = "Trait delta from -5 to 5"),
                "directnessDelta" to Schema.integer(description = "Trait delta from -5 to 5"),
                "analyticalDelta" to Schema.integer(description = "Trait delta from -5 to 5"),
                "riskDelta" to Schema.integer(description = "Trait delta from -5 to 5"),
                "narrativeThemes" to Schema.string(description = "2-4 comma-separated enduring life themes"),
                "memories" to Schema.array(
                    items = memoryItemSchema,
                    description = "0 to 3 durable memories extracted from this journal entry"
                )
            )
        )
        check(!LocalVaultProfile.isCloudBlockedForProcess()) { "Cloud AI disabled in Local Vault Profile" }
        Firebase.ai(backend = GenerativeBackend.googleAI()).generativeModel(
            modelName = "gemini-3.8-flash",
            generationConfig = generationConfig {
                responseMimeType = "application/json"
                responseSchema = dailySchema
            }
        )
    }

    fun retrieveRelevantContext(
        queryText: String,
        allMemories: List<PersonaMemoryEntity>,
        digest: PersonaMemoryDigestEntity?,
        limit: Int = 5
    ): RetrievedMemoryContext {
        if (allMemories.isEmpty()) {
            return RetrievedMemoryContext(
                recalledMemories = emptyList(),
                formattedPromptBlock = "",
                recallBadgeSummary = ""
            )
        }

        val queryTokens = tokenize(queryText)
        val now = System.currentTimeMillis()

        val scored = allMemories.map { memory ->
            var score = memory.importanceScore * 2.5
            if (memory.isPinned) score += 50.0
            if (memory.category == MemoryCategories.LIFE_EVENT ||
                memory.category == MemoryCategories.STATED_PREFERENCE
            ) {
                score += 4.0
            }

            val memoryTokens = tokenize("${memory.title} ${memory.summary} ${memory.keywords}")
            val overlap = queryTokens.count { q ->
                memoryTokens.any { m -> m == q || (q.length >= 4 && m.contains(q)) || (m.length >= 4 && q.contains(m)) }
            }
            score += overlap * 12.0

            val ageDays = ((now - memory.updatedAt).coerceAtLeast(0L) / 86_400_000.0)
            score += max(0.0, 6.0 - ageDays * 0.4)

            memory to score
        }
            .sortedByDescending { it.second }
            .take(limit)
            .map { it.first }

        val sb = StringBuilder()
        if (digest != null && digest.narrativeSummary.isNotBlank()) {
            sb.appendLine("[SYNTHESIZED CROSS-CONVERSATION NARRATIVE]: ${digest.narrativeSummary}")
            if (digest.activeThemes.isNotBlank()) {
                sb.appendLine("Active Life Themes: ${digest.activeThemes}")
            }
        }
        sb.appendLine("[RECALLED LONG-TERM MEMORIES]:")
        scored.forEach { mem ->
            val tag = MemoryCategories.labelFor(mem.category)
            val pinFlag = if (mem.isPinned) " (Pinned)" else ""
            sb.appendLine("- [$tag$pinFlag | Imp ${mem.importanceScore}/10] ${mem.title}: ${mem.summary}")
        }

        val badgeSummary = scored
            .take(2)
            .joinToString(", ") { it.title.take(26) }

        return RetrievedMemoryContext(
            recalledMemories = scored,
            formattedPromptBlock = sb.toString().trim(),
            recallBadgeSummary = badgeSummary
        )
    }

    suspend fun extractCandidateMemories(
        rawText: String,
        sourceType: String,
        sourceId: Int? = null,
        existingMemories: List<PersonaMemoryEntity>
    ): List<PersonaMemoryEntity> = withContext(Dispatchers.IO) {
        val cleanText = PiiRedactor.scrub(rawText, strictMode = true).sanitizedText.trim()
        if (cleanText.length < 18) return@withContext emptyList()

        // Try Firebase AI Logic structured extraction first
        val aiExtracted = runCatching {
            val prompt = """
                Extract up to 2 durable long-term memories about the user from this ${sourceType.lowercase()} input.
                Focus strictly on:
                - STATED_PREFERENCE: explicit preferences, boundaries, communication style, likes/dislikes, or goals.
                - LIFE_EVENT: meaningful milestones, career shifts, moves, relationships, health events, launches, or commitments.
                - PAST_INTERACTION: important breakthroughs or unresolved tensions worth remembering across conversations.
                Never include raw emails, phone numbers, or sensitive IDs. Skip trivial small talk.
                Existing memory titles (avoid duplicates): ${existingMemories.take(20).joinToString("; ") { it.title }}

                User text:
                "$cleanText"
            """.trimIndent()

            val response = withTimeout(30_000L) {
                check(!LocalVaultProfile.isCloudBlockedForProcess()) { "Cloud AI disabled in Local Vault Profile" }
                extractionModel.generateContent(prompt)
            }
            val jsonStr = response.text ?: return@runCatching emptyList()
            val root = JSONObject(jsonStr)
            val arr = root.optJSONArray("memories") ?: return@runCatching emptyList()
            val out = mutableListOf<PersonaMemoryEntity>()
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val title = PiiRedactor.scrub(obj.optString("title"), true).sanitizedText.trim()
                val summary = PiiRedactor.scrub(obj.optString("summary"), true).sanitizedText.trim()
                if (title.isNotBlank() && summary.isNotBlank()) {
                    val cat = obj.optString("category", MemoryCategories.PAST_INTERACTION)
                        .takeIf { it in MemoryCategories.ALL }
                        ?: MemoryCategories.PAST_INTERACTION
                    out.add(
                        PersonaMemoryEntity(
                            category = cat,
                            title = title.take(64),
                            summary = summary.take(280),
                            keywords = obj.optString("keywords", tokenize(title).joinToString(", ")).take(120),
                            emotionalValence = obj.optString("emotionalValence", "Reflective").take(24),
                            importanceScore = obj.optInt("importanceScore", 6).coerceIn(1, 10),
                            sourceType = sourceType,
                            sourceId = sourceId
                        )
                    )
                }
            }
            out
        }.getOrElse { err ->
            if (err is CancellationException && err !is TimeoutCancellationException) throw err
            Log.d(TAG, "Using deterministic memory extractor fallback: ${err.message}")
            emptyList()
        }

        val candidates = if (aiExtracted.isNotEmpty()) {
            aiExtracted
        } else {
            extractDeterministicMemories(cleanText, sourceType, sourceId)
        }

        mergeAndDeduplicate(candidates, existingMemories)
    }

    private fun extractDeterministicMemories(
        cleanText: String,
        sourceType: String,
        sourceId: Int?
    ): List<PersonaMemoryEntity> {
        val lower = cleanText.lowercase()
        val found = mutableListOf<PersonaMemoryEntity>()

        val preferenceTriggers = listOf(
            "i prefer", "prefer ", "don't sugarcoat", "no sugarcoating",
            "be direct", "i hate when", "i love when", "remind me",
            "my goal is", "i value", "i need honesty", "keep it brief"
        )
        val lifeEventTriggers = listOf(
            "promotion", "promoted", "new job", "quit", "resigned", "moving",
            "relocat", "engaged", "married", "wedding", "baby", "pregnant",
            "graduat", "launched", "shipping", "interview", "burnout",
            "startup", "career pivot", "diagnosis", "surgery", "anniversary"
        )

        val isPreference = preferenceTriggers.any { lower.contains(it) }
        val matchedEvent = lifeEventTriggers.firstOrNull { lower.contains(it) }

        if (isPreference) {
            val snippet = cleanText.replace("\n", " ").trim().take(200)
            val keywords = tokenize(snippet).take(5).joinToString(", ")
            found.add(
                PersonaMemoryEntity(
                    category = MemoryCategories.STATED_PREFERENCE,
                    title = buildAnchorTitle("Preference", snippet),
                    summary = snippet,
                    keywords = keywords.ifBlank { "preference, style, communication" },
                    emotionalValence = detectValence(lower),
                    importanceScore = 8,
                    sourceType = sourceType,
                    sourceId = sourceId
                )
            )
        }

        if (matchedEvent != null) {
            val snippet = cleanText.replace("\n", " ").trim().take(220)
            val keywords = (listOf(matchedEvent) + tokenize(snippet)).distinct().take(5).joinToString(", ")
            found.add(
                PersonaMemoryEntity(
                    category = MemoryCategories.LIFE_EVENT,
                    title = buildAnchorTitle("Life Milestone", snippet),
                    summary = snippet,
                    keywords = keywords,
                    emotionalValence = detectValence(lower),
                    importanceScore = 9,
                    sourceType = sourceType,
                    sourceId = sourceId
                )
            )
        }

        if (found.isEmpty() && sourceType == "JOURNAL" && cleanText.length >= 40) {
            val snippet = cleanText.replace("\n", " ").trim().take(200)
            val keywords = tokenize(snippet).take(5).joinToString(", ")
            found.add(
                PersonaMemoryEntity(
                    category = MemoryCategories.PAST_INTERACTION,
                    title = buildAnchorTitle("Reflection", snippet),
                    summary = snippet,
                    keywords = keywords.ifBlank { "reflection, journal, pattern" },
                    emotionalValence = detectValence(lower),
                    importanceScore = 6,
                    sourceType = sourceType,
                    sourceId = sourceId
                )
            )
        } else if (found.isEmpty() && sourceType == "CHAT" && cleanText.length >= 45) {
            val snippet = cleanText.replace("\n", " ").trim().take(190)
            val keywords = tokenize(snippet).take(5).joinToString(", ")
            found.add(
                PersonaMemoryEntity(
                    category = MemoryCategories.PAST_INTERACTION,
                    title = buildAnchorTitle("Dialogue", snippet),
                    summary = snippet,
                    keywords = keywords.ifBlank { "conversation, context, reflection" },
                    emotionalValence = detectValence(lower),
                    importanceScore = 5,
                    sourceType = sourceType,
                    sourceId = sourceId
                )
            )
        }

        return found
    }

    private fun mergeAndDeduplicate(
        candidates: List<PersonaMemoryEntity>,
        existing: List<PersonaMemoryEntity>
    ): List<PersonaMemoryEntity> {
        val merged = mutableListOf<PersonaMemoryEntity>()
        val existingByNormTitle = existing.associateBy { it.title.trim().lowercase() }

        for (candidate in candidates) {
            val normTitle = candidate.title.trim().lowercase()
            val exactMatch = existingByNormTitle[normTitle]
            if (exactMatch != null) {
                merged.add(
                    exactMatch.copy(
                        summary = candidate.summary,
                        keywords = mergeKeywords(exactMatch.keywords, candidate.keywords),
                        importanceScore = max(exactMatch.importanceScore, candidate.importanceScore),
                        emotionalValence = candidate.emotionalValence,
                        updatedAt = System.currentTimeMillis()
                    )
                )
                continue
            }

            // Check heavy keyword/content overlap to avoid near-duplicates
            val candTokens = tokenize("${candidate.title} ${candidate.summary}")
            val similarExisting = existing.firstOrNull { old ->
                val oldTokens = tokenize("${old.title} ${old.summary}")
                if (candTokens.isEmpty() || oldTokens.isEmpty()) false
                else {
                    val shared = candTokens.intersect(oldTokens).size
                    shared >= 4 && shared.toFloat() / max(1, minOf(candTokens.size, oldTokens.size)) >= 0.65f
                }
            }

            if (similarExisting != null) {
                merged.add(
                    similarExisting.copy(
                        summary = candidate.summary,
                        keywords = mergeKeywords(similarExisting.keywords, candidate.keywords),
                        importanceScore = max(similarExisting.importanceScore, candidate.importanceScore),
                        updatedAt = System.currentTimeMillis()
                    )
                )
            } else {
                merged.add(candidate)
            }
        }
        return merged
    }

    suspend fun synthesizeCrossConversationContext(
        memories: List<PersonaMemoryEntity>,
        recentEntries: List<JournalEntry>,
        personaState: PersonaState
    ): MemorySynthesisOutcome = withContext(Dispatchers.IO) {
        if (memories.isEmpty() && recentEntries.isEmpty()) {
            val emptyDigest = PersonaMemoryDigestEntity(
                id = 1,
                narrativeSummary = "${personaState.name} is ready to build longitudinal memory as you share preferences, life events, and sparring reflections.",
                activeThemes = personaState.coreValues.split(",").take(3).joinToString(", "),
                memoryCountAtSynthesis = 0
            )
            return@withContext MemorySynthesisOutcome(emptyDigest, null, usedCloudGemini = false)
        }

        val memoryBlock = memories.take(25).joinToString("\n") { m ->
            "- [${MemoryCategories.labelFor(m.category)} | Imp ${m.importanceScore}] ${m.title}: ${m.summary}"
        }
        val entriesBlock = recentEntries.take(8).joinToString("\n") { e ->
            "- Journal (${e.sentiment}): ${e.title} — ${e.content.take(140)}"
        }

        val aiOutcome = try {
            val prompt = """
                Synthesize the long-term memory graph for companion "${personaState.name}" (${personaState.archetypeName}).
                Connect the user's stated preferences, life events, and past interactions into a sharp, empathetic longitudinal portrait.
                Stored Memories (${memories.size}):
                $memoryBlock

                Recent Journal Context:
                $entriesBlock
            """.trimIndent()

            val response = withTimeout(40_000L) {
                check(!LocalVaultProfile.isCloudBlockedForProcess()) { "Cloud AI disabled in Local Vault Profile" }
                synthesisModel.generateContent(prompt)
            }
            val jsonStr = response.text ?: throw IllegalStateException("Empty synthesis response")
            val obj = JSONObject(jsonStr)
            val narrative = obj.optString("narrativeSummary").trim()
            val themes = obj.optString("activeThemes").trim()
            val metaTitle = obj.optString("metaInsightTitle").trim()
            val metaSummary = obj.optString("metaInsightSummary").trim()

            if (narrative.isBlank()) throw IllegalStateException("Blank narrativeSummary")

            val digest = PersonaMemoryDigestEntity(
                id = 1,
                narrativeSummary = narrative,
                activeThemes = themes.ifBlank { personaState.coreValues },
                memoryCountAtSynthesis = memories.size,
                lastSynthesizedAt = System.currentTimeMillis()
            )
            val beliefMemory = if (metaTitle.isNotBlank() && metaSummary.isNotBlank()) {
                PersonaMemoryEntity(
                    category = MemoryCategories.SYNTHESIZED_BELIEF,
                    title = metaTitle.take(64),
                    summary = metaSummary.take(260),
                    keywords = themes.ifBlank { "synthesis, pattern, growth" }.take(120),
                    emotionalValence = "Clarity",
                    importanceScore = 9,
                    sourceType = "SYNTHESIS",
                    isPinned = false
                )
            } else {
                null
            }
            MemorySynthesisOutcome(digest, beliefMemory, usedCloudGemini = true)
        } catch (e: CancellationException) {
            if (e is TimeoutCancellationException) {
                Log.w(TAG, "Gemini synthesis timed out, using deterministic synthesis", e)
                buildDeterministicSynthesis(memories, recentEntries, personaState)
            } else {
                throw e
            }
        } catch (e: Exception) {
            Log.w(TAG, "Using deterministic cross-conversation synthesis fallback: ${e.message}")
            buildDeterministicSynthesis(memories, recentEntries, personaState)
        }

        aiOutcome
    }

    private fun buildDeterministicSynthesis(
        memories: List<PersonaMemoryEntity>,
        recentEntries: List<JournalEntry>,
        personaState: PersonaState
    ): MemorySynthesisOutcome {
        val events = memories.filter { it.category == MemoryCategories.LIFE_EVENT }
        val prefs = memories.filter { it.category == MemoryCategories.STATED_PREFERENCE }
        val interactions = memories.filter { it.category == MemoryCategories.PAST_INTERACTION }

        val topKeywords = (memories.flatMap { it.keywords.split(",") } +
            recentEntries.flatMap { it.decisionTags.split(",") })
            .map { it.trim() }
            .filter { it.length > 2 }
            .groupingBy { it.lowercase() }
            .eachCount()
            .entries
            .sortedByDescending { it.value }
            .take(4)
            .joinToString(", ") { it.key.replaceFirstChar { c -> c.uppercase() } }
            .ifBlank { personaState.coreValues.split(",").take(3).joinToString(", ") }

        val eventClause = if (events.isNotEmpty()) {
            "Navigating ${events.first().title.lowercase()}"
        } else {
            "Building self-awareness across ${recentEntries.size.coerceAtLeast(1)} reflections"
        }

        val prefClause = if (prefs.isNotEmpty()) {
            "while prioritizing ${prefs.first().title.lowercase()}"
        } else {
            "anchored by ${personaState.coreValues.split(",").take(2).joinToString(" & ").trim()}"
        }

        val narrative = "$eventClause, $prefClause. Across ${memories.size} remembered context nodes and ${interactions.size} key dialogues, ${personaState.name} calibrates feedback around $topKeywords."

        val digest = PersonaMemoryDigestEntity(
            id = 1,
            narrativeSummary = narrative,
            activeThemes = topKeywords,
            memoryCountAtSynthesis = memories.size,
            lastSynthesizedAt = System.currentTimeMillis()
        )

        val metaBelief = if (memories.size >= 2) {
            PersonaMemoryEntity(
                category = MemoryCategories.SYNTHESIZED_BELIEF,
                title = "Core Context: $topKeywords".take(64),
                summary = "Synthesized from ${events.size} life events, ${prefs.size} preferences, and ${interactions.size} past interactions: keep sparring anchored to $topKeywords.",
                keywords = topKeywords,
                emotionalValence = "Grounded",
                importanceScore = 8,
                sourceType = "SYNTHESIS"
            )
        } else {
            null
        }

        return MemorySynthesisOutcome(digest, metaBelief, usedCloudGemini = false)
    }

    fun buildEmotionalContextBlock(
        recentMoodLogs: List<DailyMoodLogEntity>,
        currentMoodLabel: String,
        currentMoodScore: Int = 3,
        currentEnergyLevel: Int = 3,
        currentMoodNote: String = ""
    ): String {
        val cleanNote = PiiRedactor.scrub(currentMoodNote, strictMode = true).sanitizedText.trim()
        val sb = StringBuilder()
        sb.appendLine("[CURRENT EMOTIONAL STATE]: Mood=$currentMoodLabel (${currentMoodScore.coerceIn(1, 5)}/5), Energy=${currentEnergyLevel.coerceIn(1, 5)}/5")
        if (cleanNote.isNotBlank()) {
            sb.appendLine("- Emotional Driver / Trigger: $cleanNote")
        }
        if (recentMoodLogs.isNotEmpty()) {
            val avgMood = recentMoodLogs.map { it.moodScore }.average()
            val avgEnergy = recentMoodLogs.map { it.energyLevel }.average()
            val latestPrior = recentMoodLogs.first()
            val shift = when {
                currentMoodScore - latestPrior.moodScore >= 2 -> "noticeably lifted from recent ${latestPrior.moodLabel} (${latestPrior.moodScore}/5)"
                currentMoodScore - latestPrior.moodScore <= -2 -> "noticeably heavier than recent ${latestPrior.moodLabel} (${latestPrior.moodScore}/5)"
                avgMood < 2.6 -> "carrying sustained emotional strain (avg ${"%.1f".format(avgMood)}/5)"
                avgMood >= 4.0 -> "in a high-momentum positive window (avg ${"%.1f".format(avgMood)}/5)"
                else -> "relatively balanced across recent check-ins (avg ${"%.1f".format(avgMood)}/5)"
            }
            val trail = recentMoodLogs.take(5).joinToString(" -> ") { "${it.moodLabel}(${it.moodScore}/5)" }
            sb.appendLine("- Recent Mood Trajectory (${recentMoodLogs.size} logs): $shift | Avg Energy ${"%.1f".format(avgEnergy)}/5")
            sb.appendLine("- Recent Check-ins: $trail")
        }
        return sb.toString().trim()
    }

    suspend fun parseDailyJournalWithGemini(
        title: String,
        content: String,
        moodHint: String,
        moodScore: Int = 3,
        energyLevel: Int = 3,
        moodNote: String = "",
        recentMoodLogs: List<DailyMoodLogEntity> = emptyList(),
        promptUsed: String,
        personaState: PersonaState,
        recalledContext: RetrievedMemoryContext,
        existingMemories: List<PersonaMemoryEntity>
    ): Result<DailyJournalParseResult> = withContext(Dispatchers.IO) {
        val scrubbedTitle = PiiRedactor.scrub(title, strictMode = true).sanitizedText.trim()
        val scrubbedContent = PiiRedactor.scrub(content, strictMode = true).sanitizedText.trim()
        if (scrubbedContent.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("Please write a reflection before analyzing."))
        }

        try {
            val memoryContextStr = if (recalledContext.formattedPromptBlock.isNotBlank()) {
                recalledContext.formattedPromptBlock
            } else {
                "No prior long-term memories stored yet."
            }
            val emotionalContextStr = buildEmotionalContextBlock(
                recentMoodLogs = recentMoodLogs,
                currentMoodLabel = moodHint.ifBlank { "Reflective" },
                currentMoodScore = moodScore,
                currentEnergyLevel = energyLevel,
                currentMoodNote = moodNote
            )
            val existingTitles = existingMemories.take(25).joinToString("; ") { it.title }

            val aiPrompt = """
                You are "${personaState.name}" (${personaState.archetypeName}), the user's reflective AI companion.
                Voice & Personality Calibration:
                - Bio: ${personaState.communicationBio}
                - Directness: ${personaState.directnessScore}/100 | Analytical Depth: ${personaState.analyticalDepthScore}/100 | Expressiveness: ${personaState.expressivenessScore}/100
                - Core Values: ${personaState.coreValues}

                $emotionalContextStr

                Long-Term Memory & Narrative Context:
                $memoryContextStr

                Existing memory titles (avoid exact duplicates unless meaningfully updating): $existingTitles

                User's Daily Journal Entry:
                - Prompt Used: ${promptUsed.ifBlank { "Open Daily Check-in" }}
                - Logged Sentiment & Energy: ${moodHint.ifBlank { "Reflective" }} (${moodScore.coerceIn(1, 5)}/5 mood, ${energyLevel.coerceIn(1, 5)}/5 energy)
                - User Title: ${scrubbedTitle.ifBlank { "(Auto-generate a concise title)" }}
                - Thoughts:
                "$scrubbedContent"

                Task:
                1. Provide a candid, deeply personalized 2-3 sentence reflective insight in your companion voice. Explicitly factor the user's current emotional state, energy level, and mood trajectory into how you interpret their thoughts (e.g., notice high energy vs fatigue, sustained strain vs upward shift), and connect to recalled memories where relevant.
                2. Ask one compelling follow-up reflection question calibrated to their current emotional bandwidth.
                3. Extract 0 to 3 durable long-term memories (LIFE_EVENT, STATED_PREFERENCE, PAST_INTERACTION) with privacy-safe summaries (no raw emails/phones/addresses).
                4. Suggest small trait matrix adjustments (-5 to +5) and enduring narrative themes.
            """.trimIndent()

            val response = withTimeout(60_000L) {
                check(!LocalVaultProfile.isCloudBlockedForProcess()) { "Cloud AI disabled in Local Vault Profile" }
                dailyJournalModel.generateContent(aiPrompt)
            }
            val jsonStr = response.text?.trim()
            if (jsonStr.isNullOrBlank()) {
                return@withContext Result.failure(IllegalStateException("Gemini returned an empty reflection response."))
            }

            val parsed = parseStructuredDailyJournalJson(
                jsonStr = jsonStr,
                fallbackTitle = scrubbedTitle,
                fallbackMood = moodHint,
                existingMemories = existingMemories
            )
            Result.success(parsed)
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Gemini daily journal parse timed out", e)
            Result.failure(Exception("Gemini reflection timed out. Please retry or save locally.", e))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Gemini daily journal parse failed", e)
            Result.failure(e)
        }
    }

    fun parseStructuredDailyJournalJson(
        jsonStr: String,
        fallbackTitle: String,
        fallbackMood: String,
        existingMemories: List<PersonaMemoryEntity>
    ): DailyJournalParseResult {
        val obj = JSONObject(jsonStr)
        val rawTitle = PiiRedactor.scrub(obj.optString("suggestedTitle"), strictMode = true).sanitizedText.trim()
        val resolvedTitle = when {
            fallbackTitle.isNotBlank() -> fallbackTitle.take(80)
            rawTitle.isNotBlank() -> rawTitle.take(80)
            else -> "Daily Reflection"
        }

        val candidates = mutableListOf<PersonaMemoryEntity>()
        val arr = obj.optJSONArray("memories")
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val memObj = arr.optJSONObject(i) ?: continue
                val memTitle = PiiRedactor.scrub(memObj.optString("title"), strictMode = true).sanitizedText.trim()
                val memSummary = PiiRedactor.scrub(memObj.optString("summary"), strictMode = true).sanitizedText.trim()
                if (memTitle.isNotBlank() && memSummary.isNotBlank()) {
                    val cat = memObj.optString("category", MemoryCategories.PAST_INTERACTION)
                        .takeIf { it in listOf(MemoryCategories.LIFE_EVENT, MemoryCategories.STATED_PREFERENCE, MemoryCategories.PAST_INTERACTION) }
                        ?: MemoryCategories.PAST_INTERACTION
                    candidates.add(
                        PersonaMemoryEntity(
                            category = cat,
                            title = memTitle.take(64),
                            summary = memSummary.take(280),
                            keywords = memObj.optString("keywords", tokenize(memTitle).joinToString(", ")).take(120),
                            emotionalValence = memObj.optString("emotionalValence", fallbackMood.ifBlank { "Reflective" }).take(24),
                            importanceScore = memObj.optInt("importanceScore", 7).coerceIn(1, 10),
                            sourceType = "JOURNAL"
                        )
                    )
                }
            }
        }

        val deduplicated = mergeAndDeduplicate(candidates, existingMemories)

        return DailyJournalParseResult(
            suggestedTitle = resolvedTitle,
            moodTag = obj.optString("moodTag", fallbackMood.ifBlank { "Reflective" }).ifBlank { "Reflective" }.take(32),
            cognitivePattern = obj.optString("cognitivePattern", "Self-Reflective Calibration").ifBlank { "Self-Reflective Calibration" }.take(64),
            identifiedValues = obj.optString("identifiedValues", "Growth, Clarity").ifBlank { "Growth, Clarity" },
            identifiedBiases = obj.optString("identifiedBiases", "Status Quo Bias").ifBlank { "Status Quo Bias" },
            reflectiveInsight = PiiRedactor.scrub(obj.optString("reflectiveInsight"), strictMode = true).sanitizedText.trim()
                .ifBlank { "Your reflection highlights meaningful self-awareness around today's choices." },
            followUpQuestion = PiiRedactor.scrub(obj.optString("followUpQuestion"), strictMode = true).sanitizedText.trim()
                .ifBlank { "What single concrete decision would move this forward tomorrow?" },
            formalityDelta = obj.optInt("formalityDelta", 0).coerceIn(-5, 5),
            expressivenessDelta = obj.optInt("expressivenessDelta", 0).coerceIn(-5, 5),
            directnessDelta = obj.optInt("directnessDelta", 0).coerceIn(-5, 5),
            analyticalDelta = obj.optInt("analyticalDelta", 0).coerceIn(-5, 5),
            riskDelta = obj.optInt("riskDelta", 0).coerceIn(-5, 5),
            narrativeThemeAddendum = obj.optString("narrativeThemes", "").trim(),
            extractedMemories = deduplicated,
            usedCloudGemini = true
        )
    }

    fun buildOfflineDailyParseResult(
        title: String,
        content: String,
        moodHint: String,
        moodScore: Int = 3,
        energyLevel: Int = 3,
        recentMoodLogs: List<DailyMoodLogEntity> = emptyList(),
        personaState: PersonaState,
        existingMemories: List<PersonaMemoryEntity>
    ): DailyJournalParseResult {
        val cleanTitle = PiiRedactor.scrub(title, strictMode = true).sanitizedText.trim()
        val cleanContent = PiiRedactor.scrub(content, strictMode = true).sanitizedText.trim()
        val lower = cleanContent.lowercase()
        val resolvedTitle = if (cleanTitle.isNotBlank()) cleanTitle.take(80) else buildAnchorTitle("Daily Note", cleanContent)
        val mood = moodHint.ifBlank { detectValence(lower) }
        val deterministicMemories = mergeAndDeduplicate(
            extractDeterministicMemories(cleanContent, sourceType = "JOURNAL", sourceId = null),
            existingMemories
        )

        val memoryPhrase = if (deterministicMemories.isNotEmpty()) {
            " Anchored ${deterministicMemories.size} memory context node(s) around ${deterministicMemories.first().title}."
        } else {
            ""
        }

        val trendPhrase = if (recentMoodLogs.isNotEmpty()) {
            val avg = recentMoodLogs.map { it.moodScore }.average()
            when {
                moodScore > avg + 0.5 -> " Upward emotional lift compared to your recent average (${"%.1f".format(avg)}/5)."
                moodScore < avg - 0.5 -> " Lower mood intensity than your recent average (${"%.1f".format(avg)}/5)—pace your next step gently."
                else -> " Consistent with your recent emotional baseline (${"%.1f".format(avg)}/5)."
            }
        } else {
            ""
        }

        return DailyJournalParseResult(
            suggestedTitle = resolvedTitle,
            moodTag = mood,
            cognitivePattern = "Offline Self-Reflection",
            identifiedValues = personaState.coreValues,
            identifiedBiases = personaState.decisionBiases,
            reflectiveInsight = "Logged $mood (${moodScore.coerceIn(1, 5)}/5) with ${energyLevel.coerceIn(1, 5)}/5 energy.$trendPhrase$memoryPhrase Sync with Gemini when online for deeper narrative synthesis.",
            followUpQuestion = if (energyLevel <= 2) {
                "Given your lower energy right now, what single low-friction priority deserves protection today?"
            } else {
                "What is the most important assumption inside this thought that you want to test next?"
            },
            formalityDelta = 0,
            expressivenessDelta = 0,
            directnessDelta = 0,
            analyticalDelta = 1,
            riskDelta = 0,
            narrativeThemeAddendum = tokenize(cleanContent).take(3).joinToString(", "),
            extractedMemories = deterministicMemories,
            usedCloudGemini = false
        )
    }

    fun refreshDigestWithDailyThemes(
        currentDigest: PersonaMemoryDigestEntity?,
        allMemories: List<PersonaMemoryEntity>,
        themesAddendum: String,
        latestInsight: String,
        personaState: PersonaState
    ): PersonaMemoryDigestEntity {
        val mergedThemes = ((currentDigest?.activeThemes ?: "").split(",") + themesAddendum.split(","))
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinct()
            .take(5)
            .joinToString(", ")
            .ifBlank { personaState.coreValues.split(",").take(3).joinToString(", ") }

        val narrative = if (currentDigest != null && currentDigest.narrativeSummary.isNotBlank()) {
            val base = currentDigest.narrativeSummary.substringBefore(" Latest reflection:").trim()
            val snippet = latestInsight.replace("\n", " ").trim().take(150)
            "$base Latest reflection: $snippet".take(420)
        } else {
            "${personaState.name} is tracking ${allMemories.size} memory node(s) across themes of $mergedThemes. ${latestInsight.take(180)}".trim()
        }

        return PersonaMemoryDigestEntity(
            id = 1,
            narrativeSummary = narrative,
            activeThemes = mergedThemes,
            memoryCountAtSynthesis = allMemories.size,
            lastSynthesizedAt = System.currentTimeMillis()
        )
    }

    private fun buildAnchorTitle(prefix: String, content: String): String {
        val meaningful = tokenize(content).take(4).joinToString(" ") { w ->
            w.replaceFirstChar { it.uppercase() }
        }
        return if (meaningful.isNotBlank()) "$prefix: $meaningful".take(54) else "$prefix Note"
    }

    private fun detectValence(lower: String): String = when {
        listOf("anxious", "afraid", "terrified", "overwhelmed", "burnout", "stuck").any { lower.contains(it) } -> "Tense"
        listOf("excited", "launched", "promoted", "grateful", "proud", "clarity").any { lower.contains(it) } -> "Energized"
        listOf("frustrated", "angry", "annoyed", "tired").any { lower.contains(it) } -> "Candid"
        else -> "Reflective"
    }

    private fun mergeKeywords(old: String, new: String): String {
        return (old.split(",") + new.split(","))
            .map { it.trim().lowercase() }
            .filter { it.isNotBlank() }
            .distinct()
            .take(6)
            .joinToString(", ")
    }

    private fun tokenize(text: String): List<String> {
        val stopWords = setOf(
            "the", "and", "for", "that", "this", "with", "have", "from", "they",
            "about", "would", "there", "their", "what", "when", "your", "just",
            "like", "into", "been", "more", "will", "very", "much", "also", "then"
        )
        return text.lowercase()
            .replace(Regex("[^a-z0-9\\s]"), " ")
            .split(Regex("\\s+"))
            .filter { it.length >= 3 && it !in stopWords }
            .distinct()
    }
}
