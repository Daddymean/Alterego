package com.example.data.api

import com.example.util.CloudRuntime
import com.example.util.LocalVaultProfile
import android.content.Context
import com.example.BuildConfig
import com.example.data.database.DynamicPromptEntity
import com.example.data.database.JournalEntry
import com.example.data.database.PersonaInsightEntity
import com.example.data.database.PersonaState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Intelligent Cognitive Engine for Dynamic & Evolving Personalized Journal Prompts.
 * Analyzes longitudinal reflection corpus, active persona matrix, cognitive biases,
 * and prompt history to generate piercing inquiries, structured thought experiments,
 * and actionable decision heuristics.
 */
class DynamicPromptEngine(private val context: Context) {

    private val client = OkHttpClient.Builder()
        .connectTimeout(35, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(35, TimeUnit.SECONDS)
        .build()

    private fun getApiKey(): String {
        return try {
            BuildConfig.GEMINI_API_KEY
        } catch (e: Exception) {
            ""
        }
    }

    /**
     * Generates an evolving batch of dynamic personalized prompts.
     */
    suspend fun generateEvolvingPrompts(
        personaState: PersonaState,
        recentEntries: List<JournalEntry>,
        latestInsight: PersonaInsightEntity?,
        completedPrompts: List<DynamicPromptEntity>,
        focusMode: String = "ALL", // "ALL", "DECISION_PREMORTEM", "BIAS_AUDIT", "VALUE_DISSONANCE", "CONTRARIAN", "INTUITION_WILDCARD"
        depthTierFilter: String = "ALL" // "ALL", "LEVEL_1", "LEVEL_2", "LEVEL_3"
    ): List<DynamicPromptEntity> = withContext(Dispatchers.IO) {
        val sdf = SimpleDateFormat("MMM dd, yyyy", Locale.getDefault())

        // 1. Synthesize Longitudinal Context
        val entriesContext = if (recentEntries.isEmpty()) {
            "No past journal entries yet. User is in initial baseline calibration."
        } else {
            recentEntries.take(8).mapIndexed { i, entry ->
                """
                Entry ${i + 1} [${sdf.format(Date(entry.timestamp))}]:
                - Title: "${entry.title}"
                - Sentiment: "${entry.sentiment}" | Pattern: "${entry.cognitivePattern}"
                - Identified Values: "${entry.valuesIdentified}"
                - Risk Level: "${entry.riskLevel}"
                - Snippet: "${entry.content.take(160)}..."
                """.trimIndent()
            }.joinToString("\n\n")
        }

        val completedPromptsContext = if (completedPrompts.isEmpty()) {
            "None yet completed."
        } else {
            completedPrompts.take(5).joinToString(", ") { "\"${it.title}\" (${it.category})" }
        }

        val insightContext = if (latestInsight != null) {
            """
            Genkit Synthesis Findings:
            - Trajectory: ${latestInsight.cognitiveTrajectory}
            - Identified Biases: ${latestInsight.topBiasesIdentified}
            - Primary Revelation: ${latestInsight.primaryInsight}
            - Dialectic Challenge: "${latestInsight.dialecticChallengeQuestion}"
            """.trimIndent()
        } else {
            "Baseline persona profile active."
        }

        val focusInstruction = when (focusMode) {
            "DECISION_PREMORTEM" -> "Focus heavily on high-stakes trade-offs, pre-mortem failure prevention, and regret minimization."
            "BIAS_AUDIT" -> "Focus on exposing status quo bias, sunk cost fallacy, confirmation bias, or overthinking paralysis."
            "VALUE_DISSONANCE" -> "Focus on auditing recent schedule/behavior against stated core values to uncover cognitive dissonance."
            "CONTRARIAN" -> "Act as the contrarian Devil's Advocate; challenge the user's assumptions and invert their recent conclusions."
            "INTUITION_WILDCARD" -> "Focus on lateral, unconventional questions designed to bypass analytical paralysis and unlock visceral intuition."
            else -> "Provide a balanced, rich spectrum across all 5 cognitive dimensions (Decision Pre-Mortem, Bias Audit, Value Dissonance, Contrarian Mirror, Intuition Wildcard)."
        }

        val depthInstruction = when (depthTierFilter) {
            "LEVEL_1" -> "Target Level 1: Calibration (gentle, foundational alignment)."
            "LEVEL_2" -> "Target Level 2: Friction Audit (probing cognitive blind spots and habit friction)."
            "LEVEL_3" -> "Target Level 3: Deep Crucible (uncompromising, razor-sharp existential and strategic clarity)."
            else -> "Include a progression from Level 1 Calibration to Level 3 Deep Crucible."
        }

        val prompt = """
            You are the cognitive architect of the user's Second Persona mirror.
            Your task is to forge 4 highly personalized, dynamically evolving journal prompts that push the boundaries of conventional self-reflection.
            Every prompt MUST directly trace back to patterns identified in their journal entries and active persona matrix, and MUST provide an actionable pathway to upgrade their decision-making.

            ACTIVE PERSONA PROFILE:
            - Archetype: "${personaState.archetypeName}" (${personaState.domainCategory} Domain)
            - Evolution Stage: ${personaState.evolutionStage} (Entries processed: ${personaState.entryCount})
            - Formality Score: ${personaState.formalityScore}/100
            - Expressiveness Score: ${personaState.expressivenessScore}/100
            - Directness Score: ${personaState.directnessScore}/100
            - Analytical Depth: ${personaState.analyticalDepthScore}/100
            - Risk Tolerance: ${personaState.riskToleranceScore}/100
            - Core Values: ${personaState.coreValues}
            - Identified Biases: ${personaState.decisionBiases}
            - Primary Heuristic: ${personaState.primaryHeuristic}
            - Custom Heuristic: ${personaState.customPromptModifier}

            RECENT STORED JOURNAL PATTERNS:
            $entriesContext

            LONGITUDINAL INSIGHTS:
            $insightContext

            RECENTLY COMPLETED PROMPTS (Do not repeat these exact questions, EVOLVE forward):
            $completedPromptsContext

            FOCUS & DEPTH DIRECTIVES:
            $focusInstruction
            $depthInstruction

            REQUIRED OUTPUT FORMAT:
            Return a strictly valid JSON array of 4 objects with this schema:
            [
              {
                "title": "Short, compelling prompt title (e.g., 'The Asymmetric Upside Audit')",
                "category": "One of: 'Decision Pre-Mortem', 'Cognitive Bias Audit', 'Values Dissonance', 'Contrarian Mirror', 'Intuition Wildcard', 'Habit Challenger'",
                "promptQuestion": "2-3 sentences of a penetrating, razor-sharp reflective question tailored to their specific recent decisions and traits.",
                "contextRationale": "1-2 sentences explaining why your AI Persona forged this prompt based on their recent entries, sentiment, or identified biases.",
                "thoughtExperiment": "A structured 2-3 step mental simulation or visualization exercise the user can perform in 2 minutes (e.g. '1. Fast forward 12 months... 2. Invert the constraint...').",
                "actionableHeuristic": "A concrete, real-world behavioral action or decision rule the user can execute immediately after reflecting.",
                "depthTier": "One of: 'Level 1: Calibration', 'Level 2: Friction Audit', 'Level 3: Deep Crucible'",
                "suggestedFramework": "One of: 'First Principles', 'Inversion Model', 'Regret Minimization', 'Second-Order Thinking', 'Pre-Mortem Protocol', 'OODA Loop'"
              }
            ]
            Return ONLY raw JSON, no markdown codeblocks.
        """.trimIndent()

        val jsonPayload = JSONObject().apply {
            val contentsArr = JSONArray().apply {
                put(JSONObject().apply {
                    put("parts", JSONArray().apply {
                        put(JSONObject().put("text", prompt))
                    })
                })
            }
            put("contents", contentsArr)
            put("generationConfig", JSONObject().apply {
                put("responseMimeType", "application/json")
                put("thinkingConfig", JSONObject().apply {
                    put("thinkingLevel", "HIGH")
                })
            })
        }

        val rawText = callGeminiApi("gemini-3.1-pro-preview", jsonPayload)
        val parsedList = parsePromptsJson(rawText, personaState)

        if (parsedList.isNotEmpty()) {
            parsedList
        } else {
            getDynamicFallbackPrompts(personaState, recentEntries)
        }
    }

    /**
     * Reframes an existing prompt from an alternative cognitive angle.
     * Fulfills the requirement to "Always offer alternative methods of achieving the desired result".
     */
    suspend fun reframePromptWithAlternativeAngle(
        prompt: DynamicPromptEntity,
        personaState: PersonaState,
        reframeMethod: String // "INVERSION", "INTUITION_GUT", "CRUCIBLE_MAX", "FIRST_PRINCIPLES"
    ): AlternativeAngleResult = withContext(Dispatchers.IO) {
        val angleDescription = when (reframeMethod) {
            "INVERSION" -> "Invert the entire question: instead of asking how to achieve success or clarity, ask how to guarantee failure, stagnation, or regret in this specific dilemma."
            "INTUITION_GUT" -> "Bypass analytical thinking completely: frame this as an immediate 10-second visceral gut check. Strip all logic and demand emotional clarity."
            "CRUCIBLE_MAX" -> "Amplify the stakes to maximum intensity: imagine 100% of future autonomy or career trajectory hinges on this single decision."
            else -> "Deconstruct to bedrock First Principles: eliminate all conventional assumptions, industry norms, and borrowed beliefs."
        }

        val promptText = """
            You are reframing an existing journal reflection prompt from a radically different cognitive angle.

            ORIGINAL PROMPT:
            - Title: "${prompt.title}" (${prompt.category})
            - Question: "${prompt.promptQuestion}"
            - Current Thought Experiment: "${prompt.thoughtExperiment}"
            - Current Heuristic: "${prompt.actionableHeuristic}"

            USER'S PERSONA:
            - Analytical Depth: ${personaState.analyticalDepthScore}/100
            - Risk Tolerance: ${personaState.riskToleranceScore}/100
            - Core Values: ${personaState.coreValues}
            - Identified Biases: ${personaState.decisionBiases}

            REFRAME ANGLE DIRECTIVE:
            $angleDescription

            Format response strictly as JSON:
            {
              "reframeTitle": "New punchy angle title",
              "reframedQuestion": "Radically reframed question according to the angle",
              "newThoughtExperiment": "Alternative 2-minute thought experiment",
              "newActionableHeuristic": "Alternative real-world decision rule",
              "angleExplanation": "1 sentence explaining how this alternative method unlocks new perspective"
            }
            Return ONLY raw JSON, no markdown.
        """.trimIndent()

        val jsonPayload = JSONObject().apply {
            val contentsArr = JSONArray().apply {
                put(JSONObject().apply {
                    put("parts", JSONArray().apply {
                        put(JSONObject().put("text", promptText))
                    })
                })
            }
            put("contents", contentsArr)
            put("generationConfig", JSONObject().apply {
                put("responseMimeType", "application/json")
            })
        }

        val rawResponse = callGeminiApi("gemini-3.5-flash", jsonPayload)

        try {
            val clean = rawResponse.replace("```json", "").replace("```", "").trim()
            val obj = JSONObject(clean)
            AlternativeAngleResult(
                reframeTitle = obj.optString("reframeTitle", "${prompt.title} (Inverted)"),
                reframedQuestion = obj.optString("reframedQuestion", prompt.promptQuestion),
                newThoughtExperiment = obj.optString("newThoughtExperiment", prompt.thoughtExperiment),
                newActionableHeuristic = obj.optString("newActionableHeuristic", prompt.actionableHeuristic),
                angleExplanation = obj.optString("angleExplanation", "Alternative cognitive framing applied.")
            )
        } catch (e: Exception) {
            AlternativeAngleResult(
                reframeTitle = "${prompt.title} [Alternative Perspective]",
                reframedQuestion = "Inverting your dilemma: What would you do if your primary assumption was 100% incorrect?",
                newThoughtExperiment = "1. Assume your preferred option fails. 2. What obvious indicator did you overlook? 3. Re-evaluate from baseline zero.",
                newActionableHeuristic = "Write down the exact conditions under which you would immediately change your mind.",
                angleExplanation = "Applied Inversion framework to stress-test your baseline assumptions."
            )
        }
    }

    private suspend fun callGeminiApi(modelName: String, jsonPayload: JSONObject): String {
        // Local Vault Profile: never send journal/persona data to cloud AI.
        if (LocalVaultProfile.isCloudBlocked(context)) {
            return "{\"error\": \"API key not found\"}"
        }
        val apiKey = getApiKey()
        if (apiKey.isBlank()) {
            return "{\"error\": \"API key not found\"}"
        }

        val url = "https://generativelanguage.googleapis.com/v1beta/models/$modelName:generateContent?key=$apiKey"
        val mediaType = "application/json; charset=utf-8".toMediaType()
        val requestBody = jsonPayload.toString().toRequestBody(mediaType)
        val request = Request.Builder().url(url).post(requestBody).build()

        return try {
            client.newCall(request).also { CloudRuntime.trackAiCall(it) }.execute().use { response ->
                val bodyStr = response.body?.string() ?: ""
                if (!response.isSuccessful) return "{}"
                parseTextFromGeminiResponse(bodyStr)
            }
        } catch (e: Exception) {
            "{}"
        }
    }

    private fun parseTextFromGeminiResponse(jsonStr: String): String {
        return try {
            val root = JSONObject(jsonStr)
            val candidates = root.optJSONArray("candidates") ?: return ""
            if (candidates.length() == 0) return ""
            val firstCand = candidates.getJSONObject(0)
            val content = firstCand.optJSONObject("content") ?: return ""
            val parts = content.optJSONArray("parts") ?: return ""
            val sb = StringBuilder()
            for (i in 0 until parts.length()) {
                val part = parts.getJSONObject(i)
                if (part.has("text")) {
                    sb.append(part.getString("text"))
                }
            }
            sb.toString()
        } catch (e: Exception) {
            ""
        }
    }

    private fun parsePromptsJson(rawText: String, personaState: PersonaState): List<DynamicPromptEntity> {
        val clean = rawText.replace("```json", "").replace("```", "").trim()
        val results = mutableListOf<DynamicPromptEntity>()

        try {
            val arr = JSONArray(clean)
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                results.add(
                    DynamicPromptEntity(
                        title = obj.optString("title", "Cognitive Horizon Shift"),
                        category = obj.optString("category", "Decision Pre-Mortem"),
                        promptQuestion = obj.optString("promptQuestion", "Where are you currently mistaking comfortable activity for high-leverage forward momentum?"),
                        contextRationale = obj.optString("contextRationale", "Forged based on your persona profile traits and recent decision reflections."),
                        thoughtExperiment = obj.optString("thoughtExperiment", "Imagine yourself 1 year in the future having made the boldest possible choice. What was the first concrete step?"),
                        actionableHeuristic = obj.optString("actionableHeuristic", "Identify 1 low-risk experiment you can launch within 24 hours to test this hypothesis."),
                        depthTier = obj.optString("depthTier", "Level 2: Friction Audit"),
                        suggestedFramework = obj.optString("suggestedFramework", "Regret Minimization")
                    )
                )
            }
        } catch (e: Exception) {
            // Error parsing, will trigger fallback
        }
        return results
    }

    private fun getDynamicFallbackPrompts(
        personaState: PersonaState,
        recentEntries: List<JournalEntry>
    ): List<DynamicPromptEntity> {
        val count = recentEntries.size
        val isGrim = personaState.name.contains("Grim", ignoreCase = true) ||
                personaState.domainCategory.equals("Shadow Work", ignoreCase = true)

        if (isGrim) {
            return listOf(
                DynamicPromptEntity(
                    title = "The Shadow Mirror: Unmasking Pretended Ignorance",
                    category = "Shadow Work & Repression",
                    promptQuestion = "What truth about your current life or work situation are you pretending not to know because confronting it would shatter your comfortable status quo?",
                    contextRationale = "Forged by Grim to slice through defensive rationalizations observed across $count reflections. Stage: ${personaState.evolutionStage}.",
                    thoughtExperiment = "1. Name the situation causing low-grade anxiety.\n2. Complete this sentence: 'If I were being brutally honest with myself, the real problem is...'\n3. What ugly truth did your ego just try to edit out?",
                    actionableHeuristic = "Write the raw, unedited truth into your journal with zero polite filters. Let your pride take the bruise.",
                    depthTier = "Level 3: Deep Crucible",
                    suggestedFramework = "Shadow Integration"
                ),
                DynamicPromptEntity(
                    title = "The Ego Autopsy: The Price of Being 'Right'",
                    category = "Ego Armor Inspection",
                    promptQuestion = "Where in your relationships or work did you defend your ego this week at the direct expense of genuine peace or truth?",
                    contextRationale = "Targeting ${personaState.decisionBiases.ifBlank { "Ego Preservation" }} to pierce counterfeit justifications.",
                    thoughtExperiment = "1. Recall the last interpersonal tension you experienced.\n2. Imagine an impartial stoic observer watched your reaction.\n3. What pathetic insecurity were you secretly defending?",
                    actionableHeuristic = "Concede the minor point or reach out with radical humility today without qualifying it with a 'but'.",
                    depthTier = "Level 2: Friction Audit",
                    suggestedFramework = "Stoic Inversion"
                ),
                DynamicPromptEntity(
                    title = "The Rationalization Shredder",
                    category = "Cognitive Bias Audit",
                    promptQuestion = "What noble-sounding excuse are you currently using to justify delaying a high-friction, necessary action?",
                    contextRationale = "Grim's diagnosis: You don't lack motivation, you're addicted to the comfort of planning over the vulnerability of executing.",
                    thoughtExperiment = "1. Name the task you are procrastinating on.\n2. Notice how you rationalized it ('I need more research', 'the timing isn't right').\n3. Admit: What failure are you protecting yourself from?",
                    actionableHeuristic = "Do 5 unglamorous, sloppy minutes of the actual work right now before your inner coward wakes up.",
                    depthTier = "Level 2: Friction Audit",
                    suggestedFramework = "First Principles"
                ),
                DynamicPromptEntity(
                    title = "The People-Pleasing Extinction Protocol",
                    category = "Values Dissonance",
                    promptQuestion = "Whose temporary approval did you buy this week by selling out your own peace, time, or integrity?",
                    contextRationale = "Direct confrontation of cowardice disguised as kindness. Carl Jung: 'The most terrifying thing is to accept oneself completely.'",
                    thoughtExperiment = "1. Who is the person you are afraid of disappointing?\n2. What is the worst realistic consequence if they think you're selfish?\n3. Notice how your world doesn't end.",
                    actionableHeuristic = "Deliver a clean, calm 'No' to the next boundary violation without offering an excuse.",
                    depthTier = "Level 3: Deep Crucible",
                    suggestedFramework = "Regret Minimization"
                )
            )
        }

        return listOf(
            DynamicPromptEntity(
                title = "The 70% Decisiveness Boundary",
                category = "Decision Pre-Mortem",
                promptQuestion = "Where in your active projects or life choices are you currently waiting for 100% information before acting?",
                contextRationale = "Forged to balance your ${personaState.analyticalDepthScore}% Analytical Depth against over-analysis friction observed in $count stored entries.",
                thoughtExperiment = "1. Define what 70% certainty looks like right now.\n2. Imagine you must decide by sundown today.\n3. Identify the single reversible risk you are inflating.",
                actionableHeuristic = "Apply the two-way door rule: if the decision is reversible, make the call within 4 hours without seeking further validation.",
                depthTier = "Level 2: Friction Audit",
                suggestedFramework = "Regret Minimization"
            ),
            DynamicPromptEntity(
                title = "Status Quo Inertia Protocol",
                category = "Cognitive Bias Audit",
                promptQuestion = "Which routine or professional habit are you continuing to defend simply because you have already invested heavily in it?",
                contextRationale = "Directly targets ${personaState.decisionBiases.ifBlank { "Status Quo Bias" }} to expand your ${personaState.riskToleranceScore}% Risk Tolerance boundary.",
                thoughtExperiment = "1. Imagine you are an outsider hired to audit your life.\n2. You have zero sentimental attachment to current projects.\n3. Which endeavor would you immediately shut down or pivot?",
                actionableHeuristic = "Write a 1-sentence 'graceful termination' plan for one low-yield recurring commitment.",
                depthTier = "Level 2: Friction Audit",
                suggestedFramework = "Inversion Model"
            ),
            DynamicPromptEntity(
                title = "Core Value Alignment Reality Check",
                category = "Values Dissonance",
                promptQuestion = "Auditing your calendar and focus over the past 7 days: which core value received the least actual energy despite your stated intentions?",
                contextRationale = "Cross-references your stated core values (${personaState.coreValues}) against real-world daily resource allocation.",
                thoughtExperiment = "1. List the top 3 items you gave the most time to this week.\n2. Match each item against your core values.\n3. Identify the single item that produced the most empty friction.",
                actionableHeuristic = "Block a non-negotiable 60-minute window tomorrow exclusively dedicated to your most under-nourished core value.",
                depthTier = "Level 1: Calibration",
                suggestedFramework = "First Principles"
            ),
            DynamicPromptEntity(
                title = "The Contrarian Double Spar",
                category = "Contrarian Mirror",
                promptQuestion = "What belief about your current primary bottleneck do you hold with 90%+ certainty, and how might the exact opposite be true?",
                contextRationale = "Derived from your Devil's Advocate sparring engine to stress-test intellectual conviction and eliminate echo chambers.",
                thoughtExperiment = "1. State your primary bottleneck: 'I cannot X because Y.'\n2. Invert it: 'Y is actually my greatest competitive advantage.'\n3. Construct 3 plausible arguments defending the inverted statement.",
                actionableHeuristic = "Spar with your AI Double in the Sounding Board chat using this inverted thesis before making your next move.",
                depthTier = "Level 3: Deep Crucible",
                suggestedFramework = "Second-Order Thinking"
            )
        )
    }
}

/**
 * Result data class for alternative cognitive reframings of a prompt
 */
data class AlternativeAngleResult(
    val reframeTitle: String,
    val reframedQuestion: String,
    val newThoughtExperiment: String,
    val newActionableHeuristic: String,
    val angleExplanation: String
)
