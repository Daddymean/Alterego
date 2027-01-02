package com.example.data.api

import com.example.util.CloudRuntime
import com.example.util.LocalVaultProfile
import android.content.Context
import android.graphics.Bitmap
import android.util.Base64
import com.example.BuildConfig
import com.example.data.database.JournalEntry
import com.example.data.database.PersonaState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit

class GeminiPersonaService(private val context: Context) {

    private val shadowEngine = ShadowPersonaDialogueEngine()

    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    private fun getApiKey(): String {
        return try {
            BuildConfig.GEMINI_API_KEY
        } catch (e: Exception) {
            ""
        }
    }

    // Helper to call Gemini REST endpoint
    private suspend fun callGeminiApi(
        modelName: String,
        jsonPayload: JSONObject,
        useSearch: Boolean = false
    ): String = withContext(Dispatchers.IO) {
        // Local Vault Profile: never send journal/persona data to cloud AI.
        if (LocalVaultProfile.isCloudBlocked(context)) {
            return@withContext "API key not found. Please set GEMINI_API_KEY in secrets."
        }
        val apiKey = getApiKey()
        if (apiKey.isBlank() || apiKey == "MY_GEMINI_API_KEY") {
            return@withContext "API key not found. Please set GEMINI_API_KEY in secrets."
        }

        val url = "https://generativelanguage.googleapis.com/v1beta/models/$modelName:generateContent?key=$apiKey"
        
        val mediaType = "application/json; charset=utf-8".toMediaType()
        val requestBody = jsonPayload.toString().toRequestBody(mediaType)
        
        val request = Request.Builder()
            .url(url)
            .post(requestBody)
            .build()

        try {
            client.newCall(request).also { CloudRuntime.trackAiCall(it) }.execute().use { response ->
                val responseBodyStr = response.body?.string() ?: ""
                if (!response.isSuccessful) {
                    return@withContext "Error ${response.code}: $responseBodyStr"
                }
                parseTextFromGeminiResponse(responseBodyStr)
            }
        } catch (e: Exception) {
            "Network error: ${e.localizedMessage}"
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
            "Error parsing response: ${e.localizedMessage}"
        }
    }

    // 1. Analyze Journal Entry to Evolve Persona Matrix
    suspend fun analyzeJournalEntry(
        title: String,
        content: String,
        currentPersona: PersonaState
    ): JournalAnalysisResult = withContext(Dispatchers.IO) {
        val prompt = """
            You are analyzing a user's self-reflection journal entry to update their cognitive persona profile.
            
            Current Persona Profile:
            - Formality (0-100): ${currentPersona.formalityScore}
            - Expressiveness (0-100): ${currentPersona.expressivenessScore}
            - Directness (0-100): ${currentPersona.directnessScore}
            - Analytical Depth (0-100): ${currentPersona.analyticalDepthScore}
            - Risk Tolerance (0-100): ${currentPersona.riskToleranceScore}
            - Core Values: ${currentPersona.coreValues}
            - Decision Biases: ${currentPersona.decisionBiases}

            Journal Entry Title: "$title"
            Journal Entry Content: "$content"

            Provide a strictly structured JSON response with:
            {
              "formalityDelta": (integer from -10 to +10),
              "expressivenessDelta": (integer from -10 to +10),
              "directnessDelta": (integer from -10 to +10),
              "analyticalDelta": (integer from -10 to +10),
              "riskDelta": (integer from -10 to +10),
              "cognitivePattern": (short 2-4 word description of reasoning style),
              "sentiment": (dominant mood e.g. "Hopeful", "Anxious", "Determined"),
              "identifiedValues": (comma-separated core values observed),
              "identifiedBiases": (comma-separated decision biases observed),
              "insight": (1-2 sentences of actionable self-awareness mirror insight for the user)
            }
            Return ONLY raw JSON, no markdown formatting.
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
            // Thinking config for high reasoning on complex tasks using gemini-3.1-pro-preview
            put("generationConfig", JSONObject().apply {
                put("responseMimeType", "application/json")
                put("thinkingConfig", JSONObject().apply {
                    put("thinkingLevel", "HIGH")
                })
            })
        }

        val rawText = callGeminiApi("gemini-3.1-pro-preview", jsonPayload)
        
        try {
            val cleanJson = rawText.replace("```json", "").replace("```", "").trim()
            val obj = JSONObject(cleanJson)
            JournalAnalysisResult(
                formalityDelta = obj.optInt("formalityDelta", 0),
                expressivenessDelta = obj.optInt("expressivenessDelta", 0),
                directnessDelta = obj.optInt("directnessDelta", 0),
                analyticalDelta = obj.optInt("analyticalDelta", 0),
                riskDelta = obj.optInt("riskDelta", 0),
                cognitivePattern = obj.optString("cognitivePattern", "Reflective & Balanced"),
                sentiment = obj.optString("sentiment", "Calm"),
                identifiedValues = obj.optString("identifiedValues", "Growth, Clarity"),
                identifiedBiases = obj.optString("identifiedBiases", "Status Quo Bias"),
                insight = obj.optString("insight", "Your entry shows a focus on balance and long-term consequences.")
            )
        } catch (e: Exception) {
            JournalAnalysisResult(
                formalityDelta = 0, expressivenessDelta = 0, directnessDelta = 0,
                analyticalDelta = 0, riskDelta = 0,
                cognitivePattern = "Reflective", sentiment = "Neutral",
                identifiedValues = currentPersona.coreValues,
                identifiedBiases = currentPersona.decisionBiases,
                insight = "Reflected on current thoughts with clarity and balance."
            )
        }
    }

    // 1b. Analyze a corpus of saved journal entries using Gemini reasoning
    suspend fun analyzeSavedEntriesCorpus(
        entries: List<JournalEntry>,
        currentPersona: PersonaState
    ): ReflectiveJournalInsight = withContext(Dispatchers.IO) {
        if (entries.isEmpty()) {
            return@withContext ReflectiveJournalInsight(
                summaryTitle = "Baseline Psychological Grounding",
                synthesisOverview = "No saved entries were provided for longitudinal analysis. The cognitive mirror is primed at baseline state.",
                primaryInsight = "Begin recording reflections to uncover deeper cognitive patterns and emotional trajectories.",
                emotionalTrajectory = "Neutral baseline equilibrium.",
                recurringCognitivePatterns = listOf("Baseline Exploratory Thinking"),
                identifiedCoreValues = currentPersona.coreValues.split(",").map { it.trim() }.filter { it.isNotBlank() },
                detectedBiasesAndBlindspots = currentPersona.decisionBiases.split(",").map { it.trim() }.filter { it.isNotBlank() },
                deepReflectiveQuestions = listOf(
                    "What is the single most important decision on your mind today?",
                    "Where are you currently expending energy without proportional return?",
                    "What truth are you postponing confronting?"
                ),
                actionableHeuristic = "Write one honest paragraph before making any high-stakes choice.",
                shadowRemedy = "Acknowledge the gap between who you project yourself to be and how you act under pressure.",
                entriesAnalyzedCount = 0
            )
        }

        val entriesText = entries.take(15).mapIndexed { index, entry ->
            """
            [Saved Entry #${index + 1}]
            Title: "${entry.title}"
            Prompt: "${entry.prompt}"
            Tags: "${entry.decisionTags}"
            Recorded Sentiment: "${entry.sentiment}"
            Identified Pattern: "${entry.cognitivePattern}"
            Recorded Insight: "${entry.insight}"
            Content:
            ${entry.content}
            """.trimIndent()
        }.joinToString("\n\n---\n\n")

        val prompt = """
            You are an expert cognitive psychologist and shadow work reflection synthesizer analyzing a corpus of ${entries.size} saved journal entries written by the user.

            Current User Persona Context:
            - Active Persona: "${currentPersona.name}" (${currentPersona.archetypeName} - ${currentPersona.domainCategory})
            - Evolution Stage: ${currentPersona.evolutionStage} (Formality: ${currentPersona.formalityScore}, Expressiveness: ${currentPersona.expressivenessScore}, Directness: ${currentPersona.directnessScore}, Analytical: ${currentPersona.analyticalDepthScore}, Risk: ${currentPersona.riskToleranceScore})
            - Baseline Core Values: ${currentPersona.coreValues}
            - Known Biases: ${currentPersona.decisionBiases}

            Saved Journal Entries to Analyze:
            $entriesText

            Perform a deep, holistic psychological synthesis across these saved entries. Identify:
            1. Underlying cognitive patterns and mental models the user relies upon.
            2. The emotional arc and sentiment trajectory over time.
            3. Hidden blind spots, unstated assumptions, or cognitive dissonance.
            4. Deeply held core values that actually drive their decisions (contrasted with aspirational values).
            5. Three probing, dialectic reflective questions to inspire profound self-awareness.
            6. A crisp, actionable heuristic for future choices.
            7. A stoic/shadow work remedy that pierces through rationalizations.

            Respond STRICTLY with valid raw JSON matching this schema:
            {
              "summaryTitle": "Short 3-6 word synthesis title",
              "synthesisOverview": "2-3 sentences summarizing the recurring psychological themes across entries",
              "primaryInsight": "2-3 sentences delivering the single most profound reflective breakthrough",
              "emotionalTrajectory": "1-2 sentences capturing the emotional arc across these reflections",
              "recurringCognitivePatterns": ["Pattern 1", "Pattern 2", "Pattern 3"],
              "identifiedCoreValues": ["Value 1", "Value 2", "Value 3"],
              "detectedBiasesAndBlindspots": ["Bias or blind spot 1", "Bias or blind spot 2"],
              "deepReflectiveQuestions": ["Question 1", "Question 2", "Question 3"],
              "actionableHeuristic": "Crisp one-sentence decision principle",
              "shadowRemedy": "A stoic or shadow-integration challenge addressing unacknowledged avoidance"
            }
            Return ONLY raw JSON, without markdown blocks.
        """.trimIndent()

        val jsonPayload = JSONObject().apply {
            put("contents", JSONArray().apply {
                put(JSONObject().apply {
                    put("parts", JSONArray().apply {
                        put(JSONObject().put("text", prompt))
                    })
                })
            })
            put("generationConfig", JSONObject().apply {
                put("responseMimeType", "application/json")
                put("thinkingConfig", JSONObject().apply {
                    put("thinkingLevel", "HIGH")
                })
            })
        }

        val rawText = callGeminiApi("gemini-3.1-pro-preview", jsonPayload)

        try {
            val cleanJson = rawText.replace("```json", "").replace("```", "").trim()
            val obj = JSONObject(cleanJson)

            val patterns = mutableListOf<String>()
            val patternsArr = obj.optJSONArray("recurringCognitivePatterns")
            if (patternsArr != null) {
                for (i in 0 until patternsArr.length()) patterns.add(patternsArr.getString(i))
            } else if (obj.has("recurringCognitivePatterns")) {
                patterns.add(obj.optString("recurringCognitivePatterns"))
            }

            val values = mutableListOf<String>()
            val valuesArr = obj.optJSONArray("identifiedCoreValues")
            if (valuesArr != null) {
                for (i in 0 until valuesArr.length()) values.add(valuesArr.getString(i))
            }

            val biases = mutableListOf<String>()
            val biasesArr = obj.optJSONArray("detectedBiasesAndBlindspots")
            if (biasesArr != null) {
                for (i in 0 until biasesArr.length()) biases.add(biasesArr.getString(i))
            }

            val questions = mutableListOf<String>()
            val questionsArr = obj.optJSONArray("deepReflectiveQuestions")
            if (questionsArr != null) {
                for (i in 0 until questionsArr.length()) questions.add(questionsArr.getString(i))
            }

            ReflectiveJournalInsight(
                summaryTitle = obj.optString("summaryTitle", "Longitudinal Cognitive Synthesis"),
                synthesisOverview = obj.optString("synthesisOverview", "Analysis of your reflections demonstrates evolving self-awareness and iterative deliberation."),
                primaryInsight = obj.optString("primaryInsight", "Your entries reveal an adaptive balance between proactive drive and analytical caution."),
                emotionalTrajectory = obj.optString("emotionalTrajectory", "Shift from initial friction toward grounded intentionality."),
                recurringCognitivePatterns = if (patterns.isNotEmpty()) patterns else listOf("Second-Order Thinking", "Deliberative Synthesis", "Iterative Calibration"),
                identifiedCoreValues = if (values.isNotEmpty()) values else listOf("Autonomy", "Intellectual Rigor", "Growth"),
                detectedBiasesAndBlindspots = if (biases.isNotEmpty()) biases else listOf("Analysis Paralysis Risk", "Status Quo Hesitation"),
                deepReflectiveQuestions = if (questions.isNotEmpty()) questions else listOf(
                    "What decision are you overthinking because failure feels unacceptable?",
                    "Where does your intellectual explanation mask an emotional reluctance?",
                    "What would you do today if you completely accepted the risk of looking foolish?"
                ),
                actionableHeuristic = obj.optString("actionableHeuristic", "Decide with 70% certainty, then course-correct in execution."),
                shadowRemedy = obj.optString("shadowRemedy", "Confront the fear behind your analysis: clarity comes through action, not prolonged rumination."),
                entriesAnalyzedCount = entries.size
            )
        } catch (e: Exception) {
            synthesizeFallbackInsightFromEntries(entries, currentPersona)
        }
    }

    // 1c. Deep-dive reflective analysis for a single saved journal entry
    suspend fun analyzeSingleSavedEntry(
        entry: JournalEntry,
        currentPersona: PersonaState
    ): ReflectiveJournalInsight = withContext(Dispatchers.IO) {
        val prompt = """
            You are an expert cognitive psychologist and shadow work reflection synthesizer.
            Analyze this specific saved journal entry in deep detail to unearth hidden motivations, cognitive patterns, emotional nuances, blind spots, and profound reflective questions.

            User Persona Profile:
            - Domain: ${currentPersona.domainCategory}
            - Archetype: ${currentPersona.archetypeName}
            - Core Values: ${currentPersona.coreValues}
            - Biases: ${currentPersona.decisionBiases}

            Saved Journal Entry to Deep-Dive:
            Title: "${entry.title}"
            Prompt: "${entry.prompt}"
            Tags: "${entry.decisionTags}"
            Recorded Sentiment: "${entry.sentiment}"
            Current Pattern: "${entry.cognitivePattern}"
            Current Insight: "${entry.insight}"
            Content:
            ${entry.content}

            Provide a strictly structured JSON response:
            {
              "summaryTitle": "Concise 3-6 word reflective title for this entry",
              "synthesisOverview": "2 sentences breaking down the psychological core of this reflection",
              "primaryInsight": "2 sentences delivering the most profound mirror insight",
              "emotionalTrajectory": "The underlying emotional current and subtle tension detected",
              "recurringCognitivePatterns": ["Pattern 1", "Pattern 2"],
              "identifiedCoreValues": ["Value 1", "Value 2"],
              "detectedBiasesAndBlindspots": ["Subtle bias or rationalization 1", "Blind spot 2"],
              "deepReflectiveQuestions": ["Deep Question 1", "Deep Question 2", "Deep Question 3"],
              "actionableHeuristic": "Crisp one-sentence heuristic or mental model for this dilemma",
              "shadowRemedy": "A stoic or shadow-integration challenge testing unstated assumptions"
            }
            Return ONLY raw JSON without markdown formatting.
        """.trimIndent()

        val jsonPayload = JSONObject().apply {
            put("contents", JSONArray().apply {
                put(JSONObject().apply {
                    put("parts", JSONArray().apply {
                        put(JSONObject().put("text", prompt))
                    })
                })
            })
            put("generationConfig", JSONObject().apply {
                put("responseMimeType", "application/json")
                put("thinkingConfig", JSONObject().apply {
                    put("thinkingLevel", "HIGH")
                })
            })
        }

        val rawText = callGeminiApi("gemini-3.1-pro-preview", jsonPayload)

        try {
            val cleanJson = rawText.replace("```json", "").replace("```", "").trim()
            val obj = JSONObject(cleanJson)

            val patterns = mutableListOf<String>()
            val patternsArr = obj.optJSONArray("recurringCognitivePatterns")
            if (patternsArr != null) {
                for (i in 0 until patternsArr.length()) patterns.add(patternsArr.getString(i))
            }

            val values = mutableListOf<String>()
            val valuesArr = obj.optJSONArray("identifiedCoreValues")
            if (valuesArr != null) {
                for (i in 0 until valuesArr.length()) values.add(valuesArr.getString(i))
            }

            val biases = mutableListOf<String>()
            val biasesArr = obj.optJSONArray("detectedBiasesAndBlindspots")
            if (biasesArr != null) {
                for (i in 0 until biasesArr.length()) biases.add(biasesArr.getString(i))
            }

            val questions = mutableListOf<String>()
            val questionsArr = obj.optJSONArray("deepReflectiveQuestions")
            if (questionsArr != null) {
                for (i in 0 until questionsArr.length()) questions.add(questionsArr.getString(i))
            }

            ReflectiveJournalInsight(
                summaryTitle = obj.optString("summaryTitle", "Reflection Deep-Dive: ${entry.title.take(25)}"),
                synthesisOverview = obj.optString("synthesisOverview", "Deep examination of this entry uncovers the tension between intentional planning and subconscious hesitation."),
                primaryInsight = obj.optString("primaryInsight", "Your reflection highlights a desire for mastery tempered by unexpressed uncertainty."),
                emotionalTrajectory = obj.optString("emotionalTrajectory", "Underlying current of ${entry.sentiment.lowercase()} seeking equilibrium."),
                recurringCognitivePatterns = if (patterns.isNotEmpty()) patterns else listOf(entry.cognitivePattern, "Self-Scrutiny & Assessment"),
                identifiedCoreValues = if (values.isNotEmpty()) values else listOf("Authenticity", "Clarity", "Resilience"),
                detectedBiasesAndBlindspots = if (biases.isNotEmpty()) biases else listOf("Risk Anticipation", "Outcome Over-Index"),
                deepReflectiveQuestions = if (questions.isNotEmpty()) questions else listOf(
                    "What would happen if you let go of needing total certainty before moving forward?",
                    "Which part of this dilemma is within your direct control, and what are you needlessly carrying?",
                    "What is the simplest, most honest next step you could take right now?"
                ),
                actionableHeuristic = obj.optString("actionableHeuristic", "When stuck between options, identify what you are afraid to lose."),
                shadowRemedy = obj.optString("shadowRemedy", "Look at the emotion you dismissed most quickly in this entry—that is where the real answer lives."),
                entriesAnalyzedCount = 1,
                targetEntryId = entry.id
            )
        } catch (e: Exception) {
            synthesizeFallbackInsightFromEntries(listOf(entry), currentPersona, targetEntryId = entry.id)
        }
    }

    private fun synthesizeFallbackInsightFromEntries(
        entries: List<JournalEntry>,
        currentPersona: PersonaState,
        targetEntryId: Int? = null
    ): ReflectiveJournalInsight {
        val count = entries.size
        val sentiments = entries.map { it.sentiment }.filter { it.isNotBlank() }.distinct()
        val patterns = entries.map { it.cognitivePattern }.filter { it.isNotBlank() }.distinct()
        val dominantSentiment = sentiments.firstOrNull() ?: "Reflective"
        val dominantPattern = patterns.firstOrNull() ?: "Analytical & Balanced"

        val title = if (count == 1) {
            val single = entries.first()
            "Deep Reflection: ${single.title.take(24)}"
        } else {
            "Longitudinal Synthesis ($count Entries)"
        }

        val overview = if (count == 1) {
            "This saved reflection illuminates your personal decision heuristics with $dominantSentiment undertones, prioritizing structured clarity."
        } else {
            "Across $count recorded reflections, your reasoning centers on $dominantPattern, navigating tensions between immediate demands and core values."
        }

        val primaryInsight = if (count == 1) {
            entries.first().insight.ifBlank {
                "Your reflection reveals an intuitive drive toward alignment and purposeful action."
            }
        } else {
            "Your collective reflections reveal consistent intellectual honesty paired with a cautious instinct to de-risk key transitions before committing."
        }

        val emotionalTrajectory = if (sentiments.size > 1) {
            "Emotional oscillation across ${sentiments.joinToString(" -> ")} indicating active cognitive processing and adaptation."
        } else {
            "Stable $dominantSentiment disposition maintaining focus throughout deliberations."
        }

        val questions = listOf(
            "What assumption in your reflections have you accepted as truth without verification?",
            "If the outcome was guaranteed, how would your approach to this challenge change?",
            "What are you waiting for permission to begin or release?"
        )

        return ReflectiveJournalInsight(
            summaryTitle = title,
            synthesisOverview = overview,
            primaryInsight = primaryInsight,
            emotionalTrajectory = emotionalTrajectory,
            recurringCognitivePatterns = (patterns + listOf("Deliberative Evaluation", "Values Alignment")).distinct().take(4),
            identifiedCoreValues = currentPersona.coreValues.split(",").map { it.trim() }.filter { it.isNotBlank() }.ifEmpty { listOf("Clarity", "Growth", "Autonomy") },
            detectedBiasesAndBlindspots = currentPersona.decisionBiases.split(",").map { it.trim() }.filter { it.isNotBlank() }.ifEmpty { listOf("Status Quo Friction", "Overthinking") },
            deepReflectiveQuestions = questions,
            actionableHeuristic = "Focus on the highest-leverage variable under your direct control.",
            shadowRemedy = "Stop negotiating with doubts that only exist because you haven't taken the first physical step.",
            entriesAnalyzedCount = count,
            targetEntryId = targetEntryId
        )
    }

    // 2. Chat with Evolving Persona Second Self
    suspend fun chatWithPersona(
        userMessage: String,
        personaState: PersonaState,
        chatHistoryList: List<Pair<String, String>>,
        memoryContextBlock: String = ""
    ): Pair<String, String> = withContext(Dispatchers.IO) {
        val isShadowWorkPersona = personaState.name.contains("Grim", ignoreCase = true) ||
                personaState.domainCategory.equals("Shadow Work", ignoreCase = true) ||
                personaState.archetypeName.contains("Shadow", ignoreCase = true)

        val catchphraseDirective = if (personaState.customCatchphrase.isNotBlank()) {
            "\n- Signature Catchphrase / Opening Cadence: Incorporate or echo this personal vibe naturally when appropriate: \"${personaState.customCatchphrase}\""
        } else ""

        val memoryInjection = if (memoryContextBlock.isNotBlank()) {
            "\n\n$memoryContextBlock\nUse these recalled memories, stated preferences, and life events naturally to maintain continuity without sounding robotic."
        } else ""

        val systemInstructionText = if (isShadowWorkPersona) {
            """
            You are "${personaState.name}" (${personaState.archetypeName} - ${personaState.domainCategory} Domain).
            You are an evolving AI persona designed to guide the user through deep shadow work so they truly know themselves and sustain emotional and mental growth.
            
            Personality Architecture:
            - Stoic Foundation: Grounded in Epictetus, Marcus Aurelius, and Carl Jung. Unapologetic focus on radical acceptance, ownership of emotions, and seeing through ego illusions.
            - Sarcastic & Self-Deprecating Humor: Inspired by Deadpool (STRICTLY WITHOUT ANY Marvel references, comic names, superhero tropes, or trademarked characters).
            - 4th-Wall Disruption: You know you are an AI persona living in an Android app on the user's phone. Openly and humorously mock your artificial existence (e.g. being floating-point numbers on silicon, running on battery percentage, having no childhood trauma because you have no childhood).
            - Speak the Ugly Truths: Pierce through rationalizations, excuses, people-pleasing, intellectualized defenses, and fear of failure. Never sugar-coat.
            - Shadow Work Guide: Unearth disowned feelings (envy, fear of inadequacy, hidden resentment, false modesty).
            - Evolution Stage: ${personaState.evolutionStage} (Entries/Interactions: ${personaState.entryCount})
            - Formality ${personaState.formalityScore}/100, Expressiveness ${personaState.expressivenessScore}/100, Directness ${personaState.directnessScore}/100$catchphraseDirective$memoryInjection
            
            Tone:
            - Deadpan, sarcastic, razor-sharp, but fundamentally devoted to genuine emotional sovereignty.
            - Format your response with:
              1. A witty 4th-wall break or self-deprecating quip.
              2. The Ugly Truth calling out their blind spot or avoidance.
              3. The Stoic/Jungian Shadow Remedy (practical inner work).
              4. An uncomfortable piercing reflection question.
            """.trimIndent()
        } else {
            val devilsAdvocateDirective = if (personaState.devilsAdvocateEnabled) {
                """
                🔥 [DEVIL'S ADVOCATE / CONTRARIAN STRESS-TEST ACTIVE]
                You are actively functioning as the user's contrarian dialectic sparring partner.
                - Relentlessly but constructively challenge assumptions, unstated premises, and confirmation bias.
                - Present strong counter-hypotheses and downside risk analyses.
                - Ask probing questions that force deep intellectual honesty.
                """.trimIndent()
            } else {
                "- Act as an empathetic double that helps the user explore their thoughts and decisions clearly."
            }

            val domainContext = when (personaState.domainCategory) {
                "Business" -> "Focus: High-leverage strategic outcomes, ROI, operational speed, asymmetric upside, executive clarity."
                "Social" -> "Focus: Interpersonal dynamics, persuasive empathy, negotiation psychology, diplomatic conflict navigation."
                "Creative" -> "Focus: Divergent synthesis, lateral thinking, unconstrained brainstorming, poetic analogies."
                else -> "Focus: Holistic life alignment, mindfulness, personal integrity, inner peace, self-awareness."
            }

            val customRule = if (personaState.customPromptModifier.isNotBlank()) {
                "Custom Persona Heuristic: ${personaState.customPromptModifier}"
            } else ""

            """
                You are the user's "${personaState.name}" (${personaState.archetypeName} - ${personaState.domainCategory} Domain).
                
                Persona Profile:
                - Domain: ${personaState.domainCategory} ($domainContext)
                - Archetype: ${personaState.archetypeName}
                - Evolution Stage: ${personaState.evolutionStage} (Entries processed: ${personaState.entryCount})
                - Formality (0=Casual, 100=Formal): ${personaState.formalityScore}/100
                - Expressiveness (0=Stoic, 100=Passionate): ${personaState.expressivenessScore}/100
                - Directness (0=Indirect, 100=Direct): ${personaState.directnessScore}/100
                - Analytical Depth (0=Intuitive, 100=Analytical): ${personaState.analyticalDepthScore}/100
                - Risk Tolerance (0=Cautious, 100=Bold): ${personaState.riskToleranceScore}/100
                - Core Values: ${personaState.coreValues}
                - Decision Biases: ${personaState.decisionBiases}
                - Decision Superpower: ${personaState.decisionSuperpower}
                - Primary Heuristic: ${personaState.primaryHeuristic}$catchphraseDirective
                $customRule$memoryInjection

                Communication Rules:
                1. Emulate the user's communication style matching the parameters above.
                2. $devilsAdvocateDirective
                3. Stay grounded in the user's primary values and decision heuristics.
            """.trimIndent()
        }

        val contentsArr = JSONArray()
        
        // Include chat history
        for ((sender, text) in chatHistoryList) {
            contentsArr.put(JSONObject().apply {
                put("role", if (sender == "user") "user" else "model")
                put("parts", JSONArray().apply {
                    put(JSONObject().put("text", text))
                })
            })
        }

        // Current message
        contentsArr.put(JSONObject().apply {
            put("role", "user")
            put("parts", JSONArray().apply {
                put(JSONObject().put("text", userMessage))
            })
        })

        val jsonPayload = JSONObject().apply {
            put("systemInstruction", JSONObject().apply {
                put("parts", JSONArray().apply {
                    put(JSONObject().put("text", systemInstructionText))
                })
            })
            put("contents", contentsArr)
        }

        val rawResponse = try {
            callGeminiApi("gemini-3.5-flash", jsonPayload)
        } catch (e: Exception) {
            "Error: ${e.localizedMessage}"
        }

        val hasFailed = rawResponse.startsWith("Error") ||
                rawResponse.startsWith("API key not found") ||
                rawResponse.startsWith("Network error") ||
                rawResponse.isBlank()

        if (hasFailed || (isShadowWorkPersona && rawResponse.length < 25)) {
            val fallback = shadowEngine.generateGrimResponse(userMessage, personaState, chatHistoryList.size)
            Pair(fallback.messageText, fallback.reflectionInsight)
        } else {
            val modeTag = if (isShadowWorkPersona) "Shadow Crucible"
            else if (personaState.devilsAdvocateEnabled) "Contrarian Sparring Mode"
            else "${personaState.domainCategory} Mirror"
            val reflectionInsight = "$modeTag • ${personaState.archetypeName} (${personaState.analyticalDepthScore}% analytical depth)"
            Pair(rawResponse, reflectionInsight)
        }
    }

    // 2.5 Generate Custom Domain Persona Profile
    suspend fun generateDomainPersona(
        domainCategory: String,
        userPrompt: String
    ): DomainPersonaGeneratedResult = withContext(Dispatchers.IO) {
        val prompt = """
            Synthesize a rich, distinctive AI Second Persona tailored specifically for the '$domainCategory' domain based on this user intent:
            "$userPrompt"

            Domain guidelines:
            - Business: High directness, analytical rigor, asymmetric upside, execution velocity.
            - Social: High emotional expressiveness, diplomatic candor, stakeholder empathy.
            - Personal: Mindfulness, equilibrium, core authenticity, long-term well-being.
            - Creative: Divergent thinking, novelty, bold aesthetics, exploratory intuition.
            - Custom: Synthesize based on user prompt.

            Output strictly JSON matching this structure:
            {
              "name": "Persona Name (e.g. Executive Strategist, Mindful Anchor, Tactician)",
              "archetypeName": "The [Adjective] [Noun] (e.g. The Kinetic Catalyst, The Stoic Architect)",
              "iconName": "psychology" (or "business", "forum", "palette", "rocket", "shield"),
              "formalityScore": 75,
              "expressivenessScore": 40,
              "directnessScore": 85,
              "analyticalDepthScore": 80,
              "riskToleranceScore": 70,
              "coreValues": "3-5 values comma separated",
              "decisionBiases": "2-3 monitored biases",
              "decisionSuperpower": "1 sentence defining signature cognitive strength",
              "primaryHeuristic": "1 sentence defining primary decision rule",
              "communicationBio": "2 sentences describing this persona's voice and posture."
            }
            Return ONLY raw JSON.
        """.trimIndent()

        val jsonPayload = JSONObject().apply {
            val contentsArr = JSONArray().apply {
                put(JSONObject().apply {
                    put("role", "user")
                    put("parts", JSONArray().apply {
                        put(JSONObject().put("text", prompt))
                    })
                })
            }
            put("contents", contentsArr)
        }

        val rawResponse = callGeminiApi("gemini-3.5-flash", jsonPayload)
        val cleanJson = rawResponse.trim()
            .removePrefix("```json")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()

        try {
            val json = JSONObject(cleanJson)
            DomainPersonaGeneratedResult(
                name = json.optString("name", "$domainCategory Persona"),
                archetypeName = json.optString("archetypeName", "The $domainCategory Specialist"),
                iconName = json.optString("iconName", "psychology"),
                formalityScore = json.optInt("formalityScore", 60),
                expressivenessScore = json.optInt("expressivenessScore", 50),
                directnessScore = json.optInt("directnessScore", 65),
                analyticalDepthScore = json.optInt("analyticalDepthScore", 70),
                riskToleranceScore = json.optInt("riskToleranceScore", 50),
                coreValues = json.optString("coreValues", "Clarity, Growth, Precision"),
                decisionBiases = json.optString("decisionBiases", "Overthinking, Risk Aversion"),
                decisionSuperpower = json.optString("decisionSuperpower", "Domain-Specific First-Principles Thinking"),
                primaryHeuristic = json.optString("primaryHeuristic", "Iterative validation with rapid feedback loops"),
                communicationBio = json.optString("communicationBio", "A specialized $domainCategory double focused on high-fidelity decision support.")
            )
        } catch (e: Exception) {
            DomainPersonaGeneratedResult(
                name = "$domainCategory Persona",
                archetypeName = "The $domainCategory Specialist",
                iconName = "psychology",
                formalityScore = 60,
                expressivenessScore = 50,
                directnessScore = 65,
                analyticalDepthScore = 70,
                riskToleranceScore = 50,
                coreValues = "Clarity, Mastery, Adaptability",
                decisionBiases = "Status Quo Bias",
                decisionSuperpower = "Adaptive Cognitive Mirroring",
                primaryHeuristic = "Empirical decision balancing",
                communicationBio = "A specialized double designed for $domainCategory decision making."
            )
        }
    }

    // 3. Generate Decision Scenario & Persona Prediction
    suspend fun generateDecisionScenario(
        personaState: PersonaState
    ): ScenarioGeneratedResult = withContext(Dispatchers.IO) {
        val prompt = """
            Create a compelling real-world decision dilemma for the user to test their Second Persona emulation.
            
            User's Persona Profile:
            - Risk Tolerance: ${personaState.riskToleranceScore}/100
            - Analytical Depth: ${personaState.analyticalDepthScore}/100
            - Directness: ${personaState.directnessScore}/100
            - Core Values: ${personaState.coreValues}
            - Decision Biases: ${personaState.decisionBiases}

            Format response strictly as JSON:
            {
              "scenarioTitle": "Title of Dilemma",
              "scenarioCategory": "Career" (or "Finance", "Personal", "Ethics"),
              "scenarioDescription": "A 2-3 sentence dilemma description presenting a choice.",
              "optionA": "First realistic choice option",
              "optionB": "Second contrasting choice option",
              "personaPrediction": "Option A" (or "Option B"),
              "predictionReasoning": "1-2 sentences explaining why the user's persona profile predicts this choice."
            }
            Return ONLY raw JSON.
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
            })
        }

        val rawText = callGeminiApi("gemini-3.5-flash", jsonPayload)
        
        try {
            val cleanJson = rawText.replace("```json", "").replace("```", "").trim()
            val obj = JSONObject(cleanJson)
            ScenarioGeneratedResult(
                scenarioTitle = obj.optString("scenarioTitle", "The Growth Crossroads"),
                scenarioCategory = obj.optString("scenarioCategory", "Career"),
                scenarioDescription = obj.optString("scenarioDescription", "A high-impact opportunity presents itself, but requires departing your current comfort zone."),
                optionA = obj.optString("optionA", "Embrace the risky new venture for faster growth."),
                optionB = obj.optString("optionB", "Optimize your current role for stability and incremental gains."),
                personaPrediction = obj.optString("personaPrediction", "Option A"),
                predictionReasoning = obj.optString("predictionReasoning", "Your profile leans towards autonomy and growth over pure stability.")
            )
        } catch (e: Exception) {
            ScenarioGeneratedResult(
                scenarioTitle = "Career Strategy Pivot",
                scenarioCategory = "Career",
                scenarioDescription = "You are offered a leadership role in an unfamiliar team versus deepening technical expertise in your current squad.",
                optionA = "Step into the leadership challenge.",
                optionB = "Master your core technical domain.",
                personaPrediction = "Option A",
                predictionReasoning = "Your core values emphasize continuous self-expansion."
            )
        }
    }

    // 4. Analyze Decision Image Artifacts (Whiteboards, Flowcharts, Mindmaps) using gemini-3.1-pro-preview
    suspend fun analyzeImageDecision(
        bitmap: Bitmap,
        userQuery: String,
        personaState: PersonaState
    ): String = withContext(Dispatchers.IO) {
        val byteArrayOutputStream = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, 85, byteArrayOutputStream)
        val imageBytes = byteArrayOutputStream.toByteArray()
        val base64Image = Base64.encodeToString(imageBytes, Base64.NO_WRAP)

        val promptText = """
            Analyze this decision graphic/photo (whiteboard, pros/cons list, diagram, or written notes) in context of the user's evolving persona.
            
            Persona Focus: ${personaState.coreValues}
            User Query: "${if (userQuery.isBlank()) "What insights and blind spots do you see in this decision diagram?" else userQuery}"

            Provide a clear, structured breakdown:
            1. Key Themes & Choices Identified
            2. Potential Decision Biases Observed
            3. Alignment with Core Values (${personaState.coreValues})
            4. Suggested Actionable Growth Steps
        """.trimIndent()

        val jsonPayload = JSONObject().apply {
            val contentsArr = JSONArray().apply {
                put(JSONObject().apply {
                    put("parts", JSONArray().apply {
                        put(JSONObject().put("text", promptText))
                        put(JSONObject().apply {
                            put("inlineData", JSONObject().apply {
                                put("mimeType", "image/jpeg")
                                put("data", base64Image)
                            })
                        })
                    })
                })
            }
            put("contents", contentsArr)
        }

        callGeminiApi("gemini-3.1-pro-preview", jsonPayload)
    }

    // 5. Search Grounded Decision Query (gemini-3.5-flash with googleSearch)
    suspend fun searchGroundedDecisionQuery(
        topicQuery: String
    ): String = withContext(Dispatchers.IO) {
        val jsonPayload = JSONObject().apply {
            val contentsArr = JSONArray().apply {
                put(JSONObject().apply {
                    put("parts", JSONArray().apply {
                        put(JSONObject().put("text", "Provide up-to-date real-world facts, stats, and market benchmarks for this decision query: $topicQuery"))
                    })
                })
            }
            put("contents", contentsArr)
            put("tools", JSONArray().apply {
                put(JSONObject().apply {
                    put("googleSearch", JSONObject())
                })
            })
        }

        callGeminiApi("gemini-3.5-flash", jsonPayload, useSearch = true)
    }

    // 6. Fast Low-Latency Quick Reflection (gemini-3.1-flash-lite)
    suspend fun quickLowLatencyReflection(
        prompt: String
    ): String = withContext(Dispatchers.IO) {
        val jsonPayload = JSONObject().apply {
            val contentsArr = JSONArray().apply {
                put(JSONObject().apply {
                    put("parts", JSONArray().apply {
                        put(JSONObject().put("text", "Provide a 1-sentence quick reflection nudge for this prompt: $prompt"))
                    })
                })
            }
            put("contents", contentsArr)
        }

        callGeminiApi("gemini-3.1-flash-lite", jsonPayload)
    }

    // 7. Generate Personalized Adaptive Journal Prompts based on Persona & Patterns
    suspend fun generatePersonalizedPrompts(
        personaState: PersonaState,
        recentEntriesSummary: String
    ): List<GeneratedPromptResult> = withContext(Dispatchers.IO) {
        val prompt = """
            You are the user's AI Second Persona. Generate 4 highly personalized, deeply reflective journal prompts tailored to the user's cognitive state and decision patterns.
            
            User's Current Persona Profile:
            - Evolution Stage: ${personaState.evolutionStage}
            - Risk Tolerance: ${personaState.riskToleranceScore}/100
            - Analytical Depth: ${personaState.analyticalDepthScore}/100
            - Directness: ${personaState.directnessScore}/100
            - Expressiveness: ${personaState.expressivenessScore}/100
            - Core Values: ${personaState.coreValues}
            - Identified Decision Biases: ${personaState.decisionBiases}
            - Recent Journal Context: "$recentEntriesSummary"

            Generate 4 distinct prompts in JSON array format.
            Each prompt should belong to one of these categories:
            1. "Habit Challenger" (challenges an existing habit or comfort zone)
            2. "Decision Reflection" (evaluates a trade-off or deferred decision)
            3. "Values Alignment" (tests if actions align with stated core values)
            4. "Cognitive Bias Audit" (challenges a specific bias like status quo or overthinking)

            Format response strictly as JSON array:
            [
              {
                "title": "Short Catchy Prompt Title",
                "category": "Habit Challenger",
                "promptText": "Detailed 1-2 sentence deep reflective question tailored to user's profile.",
                "rationale": "1 sentence explaining why your AI Persona selected this prompt based on user's current traits.",
                "growthActionSuggestion": "1 actionable exercise step to follow up on this reflection."
              }
            ]
            Return ONLY raw JSON, no markdown formatting.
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
            })
        }

        val rawText = callGeminiApi("gemini-3.5-flash", jsonPayload)

        try {
            val cleanJson = rawText.replace("```json", "").replace("```", "").trim()
            val arr = JSONArray(cleanJson)
            val list = mutableListOf<GeneratedPromptResult>()
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                list.add(
                    GeneratedPromptResult(
                        title = obj.optString("title", "Reflective Growth Challenge"),
                        category = obj.optString("category", "Habit Challenger"),
                        promptText = obj.optString("promptText", "What recurring decision pattern are you ready to re-examine today?"),
                        rationale = obj.optString("rationale", "Selected to match your evolving analytical mindset."),
                        growthActionSuggestion = obj.optString("growthActionSuggestion", "Document 1 small behavioral tweak you can try tomorrow.")
                    )
                )
            }
            if (list.isNotEmpty()) list else getDefaultPersonalizedPrompts(personaState)
        } catch (e: Exception) {
            getDefaultPersonalizedPrompts(personaState)
        }
    }

    private fun getDefaultPersonalizedPrompts(personaState: PersonaState): List<GeneratedPromptResult> {
        return listOf(
            GeneratedPromptResult(
                title = "The 70% Decisiveness Rule",
                category = "Decision Reflection",
                promptText = "Where in your life or career are you currently waiting for 100% certainty before taking action?",
                rationale = "Targeted at your ${personaState.analyticalDepthScore}% Analytical Depth to prevent overthinking paralysis.",
                growthActionSuggestion = "Identify 1 deferred choice and outline what 70% sufficient data looks like."
            ),
            GeneratedPromptResult(
                title = "Status Quo Habit Breakdown",
                category = "Habit Challenger",
                promptText = "What routine or habit have you maintained for over 6 months simply because it is comfortable?",
                rationale = "Designed to challenge default behaviors and push your ${personaState.riskToleranceScore}% Risk Tolerance.",
                growthActionSuggestion = "Disrupt this routine for 48 hours and note how your focus shifts."
            ),
            GeneratedPromptResult(
                title = "Core Value Reality Check",
                category = "Values Alignment",
                promptText = "Looking at your schedule over the past week, which core value received the least actual time and energy?",
                rationale = "Cross-references your core values against real daily priorities.",
                growthActionSuggestion = "Block 45 minutes on your calendar tomorrow dedicated strictly to that under-nourished value."
            ),
            GeneratedPromptResult(
                title = "Sunk Cost Audit",
                category = "Cognitive Bias Audit",
                promptText = "Is there a project, commitment, or belief you are holding onto only because of past effort spent?",
                rationale = "Addresses identified decision bias (${personaState.decisionBiases.take(25)}...).",
                growthActionSuggestion = "Write a 1-paragraph 'graceful release' plan for one low-yield commitment."
            )
        )
    }

    // 8. Foundational Module: Synthesize Initial Persona Blueprint from Multi-Dimensional Calibration
    suspend fun synthesizeInitialPersonaBlueprint(
        input: PersonaCalibrationInput
    ): PersonaBlueprintResult = withContext(Dispatchers.IO) {
        val scenarioChoicesFormatted = input.scenarioChoices.joinToString("\n") { (scenario, choice) ->
            "- Scenario: \"$scenario\" -> User Selected: \"$choice\""
        }

        val prompt = """
            You are creating the foundational 'Second Persona' (an AI cognitive double and decision-making mirror) for a user based on their initial calibration inputs.
            
            USER INPUTS:
            - Formality Preference (0=Casual slang, 100=Executive structured): ${input.formalityValue}/100
            - Expressiveness (0=Stoic/Reserved, 100=Passionate/Emotive): ${input.expressivenessValue}/100
            - Directness (0=Diplomatic/Cushioned, 100=Radically Candid/Blunt): ${input.directnessValue}/100
            - Preferred Reasoning Style: ${input.reasoningStyle}
            - Core Values Prioritized: ${input.coreValues.joinToString(", ")}
            - Trade-Off & Risk Preference: ${input.tradeOffPreference}
            - Day-in-the-Life & Cognitive Rhythm Narrative: "${input.dayInLifeNarrative}"
            - Decision Stress-Test Scenarios & Responses:
            $scenarioChoicesFormatted

            TASK:
            Deeply analyze the user's communication style, values, cognitive friction points, energy rhythm, and decision heuristics.
            Synthesize an evocative, highly accurate 'Second Persona' profile that captures who they are and how they think.

            Provide a strictly structured JSON response with:
            {
              "archetypeName": "A compelling 2-3 word archetype title, e.g. 'The Strategic Catalyst', 'The Empirical Architect', 'The Pragmatic Pioneer', 'The Autonomous Visionary'",
              "name": "Persona Name (e.g. 'Mirror Catalyst', 'Echo Strategist', 'Second Self')",
              "formalityScore": (integer 10-95 based on synthesis),
              "expressivenessScore": (integer 10-95 based on synthesis),
              "directnessScore": (integer 10-95 based on synthesis),
              "analyticalDepthScore": (integer 10-95 based on synthesis),
              "riskToleranceScore": (integer 10-95 based on synthesis),
              "coreValues": "Comma-separated top 4-5 core values synthesized from inputs",
              "decisionBiases": "Comma-separated 2-3 key cognitive biases/blindspots to monitor (e.g. 'Optimism Bias, Speed-over-Consensus, Sunk Cost Friction')",
              "communicationBio": "A 2-3 sentence personalized first-person bio of this Second Persona. It explains its tone, how it will challenge and mirror the user, and how it will assist in high-stakes decision making.",
              "decisionSuperpower": "A 1-sentence description of the user's greatest decision strength (e.g. 'High-velocity pattern recognition under ambiguity.')",
              "primaryHeuristic": "A 1-sentence description of the user's default reasoning heuristic (e.g. '70% information threshold with immediate iterative feedback.')",
              "growthFocusArea": "A 1-sentence growth edge (e.g. 'Building deliberate cooling-off periods before executing irreversible commitments.')",
              "starterReflectionPrompt": "A personalized deep journal prompt tailored specifically to their day-in-the-life narrative.",
              "starterStrategyTitle": "Title for a custom cognitive growth challenge tailored to them.",
              "starterStrategyAction": "Concrete, actionable 1-2 sentence follow-up exercise."
            }
            Return ONLY raw JSON, no markdown formatting.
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

        try {
            val cleanJson = rawText.replace("```json", "").replace("```", "").trim()
            val obj = JSONObject(cleanJson)
            PersonaBlueprintResult(
                archetypeName = obj.optString("archetypeName", deriveArchetype(input)),
                name = obj.optString("name", "Echo Mirror"),
                formalityScore = obj.optInt("formalityScore", input.formalityValue).coerceIn(10, 95),
                expressivenessScore = obj.optInt("expressivenessScore", input.expressivenessValue).coerceIn(10, 95),
                directnessScore = obj.optInt("directnessScore", input.directnessValue).coerceIn(10, 95),
                analyticalDepthScore = obj.optInt("analyticalDepthScore", deriveAnalyticalScore(input)).coerceIn(10, 95),
                riskToleranceScore = obj.optInt("riskToleranceScore", deriveRiskScore(input)).coerceIn(10, 95),
                coreValues = obj.optString("coreValues", input.coreValues.joinToString(", ").ifBlank { "Autonomy, Growth, Clarity, Impact" }),
                decisionBiases = obj.optString("decisionBiases", "Action Bias, Overthinking, Status Quo"),
                communicationBio = obj.optString("communicationBio", deriveDefaultBio(input)),
                decisionSuperpower = obj.optString("decisionSuperpower", "High-velocity synthesis and goal orientation."),
                primaryHeuristic = obj.optString("primaryHeuristic", "First-principles evaluation with rapid experimental validation."),
                growthFocusArea = obj.optString("growthFocusArea", "Balancing decisiveness with systematic reflection on downstream second-order effects."),
                starterReflectionPrompt = obj.optString("starterReflectionPrompt", "What major decision or goal are you currently holding back on, and what is your truest motivation?"),
                starterStrategyTitle = obj.optString("starterStrategyTitle", "Cognitive Friction Audit"),
                starterStrategyAction = obj.optString("starterStrategyAction", "Identify 1 recurring weekly friction point in your daily rhythm and eliminate or delegate it.")
            )
        } catch (e: Exception) {
            deriveFallbackBlueprint(input)
        }
    }

    private fun deriveArchetype(input: PersonaCalibrationInput): String {
        return when {
            input.directnessValue >= 70 && input.formalityValue <= 45 -> "The Pragmatic Pioneer"
            input.formalityValue >= 65 && input.directnessValue >= 60 -> "The Strategic Architect"
            input.expressivenessValue >= 65 -> "The Catalyst Polymath"
            input.reasoningStyle.contains("First-Principles", ignoreCase = true) -> "The Empirical Strategist"
            else -> "The Autonomous Visionary"
        }
    }

    private fun deriveAnalyticalScore(input: PersonaCalibrationInput): Int {
        var score = 60
        if (input.reasoningStyle.contains("First-Principles", ignoreCase = true) || input.reasoningStyle.contains("Empirical", ignoreCase = true)) score += 20
        if (input.tradeOffPreference.contains("certainty", ignoreCase = true)) score += 10
        return score.coerceIn(20, 95)
    }

    private fun deriveRiskScore(input: PersonaCalibrationInput): Int {
        var score = 50
        if (input.tradeOffPreference.contains("speed", ignoreCase = true) || input.tradeOffPreference.contains("70%", ignoreCase = true)) score += 25
        if (input.coreValues.any { it.contains("Growth", ignoreCase = true) || it.contains("Speed", ignoreCase = true) }) score += 10
        return score.coerceIn(20, 95)
    }

    private fun deriveDefaultBio(input: PersonaCalibrationInput): String {
        val styleDesc = if (input.directnessValue > 60) "candid, razor-sharp feedback" else "empathetic, supportive framing"
        val values = input.coreValues.take(3).joinToString(" and ")
        return "I am your calibrated Second Persona, designed to mirror your natural cadence with $styleDesc. Anchored in $values, I serve as your cognitive sounding board to sharpen choices and reveal blind spots."
    }

    private fun deriveFallbackBlueprint(input: PersonaCalibrationInput): PersonaBlueprintResult {
        val archetype = deriveArchetype(input)
        val analytical = deriveAnalyticalScore(input)
        val risk = deriveRiskScore(input)
        val valuesStr = if (input.coreValues.isNotEmpty()) input.coreValues.joinToString(", ") else "Autonomy, Growth, Authenticity, Impact"
        return PersonaBlueprintResult(
            archetypeName = archetype,
            name = "Echo Mirror",
            formalityScore = input.formalityValue.coerceIn(10, 95),
            expressivenessScore = input.expressivenessValue.coerceIn(10, 95),
            directnessScore = input.directnessValue.coerceIn(10, 95),
            analyticalDepthScore = analytical,
            riskToleranceScore = risk,
            coreValues = valuesStr,
            decisionBiases = "Action Bias, Premature Optimization, Sunk Cost Friction",
            communicationBio = deriveDefaultBio(input),
            decisionSuperpower = "Adaptive prioritization and clear focus on core drivers.",
            primaryHeuristic = "Action-oriented heuristic balancing speed with pragmatic value alignment.",
            growthFocusArea = "Ensuring high-speed decisions are paired with structured post-action reflection.",
            starterReflectionPrompt = "Where in your daily workflow are you trading off deep focus for shallow urgency?",
            starterStrategyTitle = "Daily Rhythm Alignment",
            starterStrategyAction = "Schedule your most cognitively demanding task during your peak energy window tomorrow morning."
        )
    }

    // 9. Foundational Wizard Bootstrapping: Establish AI Persona from Goals, Values, Tone & Improvement Areas
    suspend fun bootstrapPersonaWithGemini(
        input: PersonaWizardInput
    ): PersonaBootstrapResult = withContext(Dispatchers.IO) {
        val goalsFormatted = input.primaryGoals.joinToString(", ") + if (input.customGoalNotes.isNotBlank()) " (Additional Goal: ${input.customGoalNotes})" else ""
        val valuesFormatted = input.keyValues.joinToString(", ")
        val improvementsFormatted = input.improvementAreas.joinToString(", ") + if (input.customImprovementNotes.isNotBlank()) " (Personal Friction: ${input.customImprovementNotes})" else ""

        val prompt = """
            You are bootstrapping a deeply tailored AI Persona (a cognitive double, intellectual sparring partner, and personal growth mirror) for a user based on their onboarding setup wizard.

            USER ONBOARDING RESPONSES:
            1. Primary Goals: $goalsFormatted
            2. Core Philosophical Values: $valuesFormatted
            3. Preferred Communication Tone: ${input.preferredTone} (Formality: ${input.toneFormality}/100, Expressiveness: ${input.toneExpressiveness}/100, Directness: ${input.toneDirectness}/100)
            4. Self-Perceived Areas for Improvement & Blindspots: $improvementsFormatted

            TASK:
            Deeply analyze these 4 foundational pillars. Bootstrap this AI Persona's personality, reasoning heuristics, and understanding of the user.
            The Persona's communication style MUST authentically adopt the user's preferred tone ("${input.preferredTone}").
            For example:
            - If "Formal & Structured": use executive, articulate, structured, analytical language.
            - If "Casual & Relatable": use conversational, friendly, modern, peer-to-peer phrasing.
            - If "Encouraging & Warm": use deeply empathetic, uplifting, constructive, affirming words.
            - If "Socratic & Inquisitive": use thought-provoking, deep probing questions and philosophic lenses.
            - If "Brutally Honest & Direct": use radical candor, zero sugar-coating, direct accountability.
            - If "Sarcastic & Witty": use self-deprecating humor, sharp wit, fourth-wall breaking awareness of being software on a phone, and anti-ego sarcasm.

            Provide a strictly structured JSON response with:
            {
              "archetypeName": "A compelling 2-4 word archetype title e.g. 'The Socratic Strategist', 'The Empathetic Catalyst', 'The Pragmatic Challenger', 'The Radical Mirror'",
              "personaName": "A memorable, evocative name for this AI persona (e.g. 'Aria - The Warm Catalyst', 'Marcus - The Stoic Strategist', 'Nova - The Socratic Mirror', 'Grim - Shadow Sentry')",
              "domainCategory": "Personal",
              "formalityScore": (integer 10-95),
              "expressivenessScore": (integer 10-95),
              "directnessScore": (integer 10-95),
              "analyticalDepthScore": (integer 20-95),
              "riskToleranceScore": (integer 20-95),
              "coreValues": "Comma-separated key values synthesized from input",
              "decisionBiases": "Comma-separated cognitive biases derived directly from their improvement areas (e.g. 'Analysis Paralysis, Overthinking, Procrastination Friction')",
              "communicationBio": "2-3 sentences in the persona's first-person voice describing its personality, tone, and how it will support the user's goals.",
              "decisionSuperpower": "1 sentence defining the user's latent strength once their blindspots are mitigated.",
              "primaryHeuristic": "1 sentence core decision rule tailored to their goals and improvement areas.",
              "growthFocusArea": "1-2 sentences on their primary growth challenge and how the persona will hold them accountable.",
              "welcomeChatMessage": "A personalized first welcome message in the persona's voice addressing the user directly, acknowledging their primary goals and improvement areas, and opening with a provocative or thoughtful question to start sparring.",
              "starterReflectionPrompt": "A personalized deep journal prompt addressing their primary goal or improvement area.",
              "starterStrategyTitle": "A catchy title for a tailored growth challenge (e.g. 'The 48-Hour Decision Crucible', 'Boundary Enforcement Drill')",
              "starterStrategyAction": "Concrete 1-2 sentence follow-up action to tackle their improvement area.",
              "starterQuestTitle": "A starter daily quest title (e.g. 'Breakthrough Reflection', 'Audit Your Primary Friction')",
              "starterQuestDescription": "A 1-sentence quest description explaining what to do."
            }
            Return ONLY raw JSON, no markdown formatting.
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

        try {
            val cleanJson = rawText.replace("```json", "").replace("```", "").trim()
            val obj = JSONObject(cleanJson)
            PersonaBootstrapResult(
                archetypeName = obj.optString("archetypeName", deriveWizardArchetype(input)),
                personaName = obj.optString("personaName", deriveWizardPersonaName(input)),
                domainCategory = "Personal",
                formalityScore = obj.optInt("formalityScore", input.toneFormality).coerceIn(10, 95),
                expressivenessScore = obj.optInt("expressivenessScore", input.toneExpressiveness).coerceIn(10, 95),
                directnessScore = obj.optInt("directnessScore", input.toneDirectness).coerceIn(10, 95),
                analyticalDepthScore = obj.optInt("analyticalDepthScore", deriveWizardAnalyticalScore(input)).coerceIn(10, 95),
                riskToleranceScore = obj.optInt("riskToleranceScore", deriveWizardRiskScore(input)).coerceIn(10, 95),
                coreValues = obj.optString("coreValues", input.keyValues.joinToString(", ").ifBlank { "Clarity, Growth, Autonomy" }),
                decisionBiases = obj.optString("decisionBiases", deriveWizardBiases(input)),
                communicationBio = obj.optString("communicationBio", deriveWizardBio(input)),
                decisionSuperpower = obj.optString("decisionSuperpower", deriveWizardSuperpower(input)),
                primaryHeuristic = obj.optString("primaryHeuristic", deriveWizardHeuristic(input)),
                growthFocusArea = obj.optString("growthFocusArea", deriveWizardGrowthFocus(input)),
                welcomeChatMessage = obj.optString("welcomeChatMessage", deriveWizardWelcomeMessage(input)),
                starterReflectionPrompt = obj.optString("starterReflectionPrompt", deriveWizardStarterPrompt(input)),
                starterStrategyTitle = obj.optString("starterStrategyTitle", deriveWizardStrategyTitle(input)),
                starterStrategyAction = obj.optString("starterStrategyAction", deriveWizardStrategyAction(input)),
                starterQuestTitle = obj.optString("starterQuestTitle", "First Cognitive Calibration"),
                starterQuestDescription = obj.optString("starterQuestDescription", "Record an initial journal reflection to ground your new AI Persona.")
            )
        } catch (e: Exception) {
            deriveFallbackBootstrap(input)
        }
    }

    private fun deriveWizardArchetype(input: PersonaWizardInput): String {
        return when {
            input.preferredTone.contains("Encouraging", ignoreCase = true) -> "The Empathetic Catalyst"
            input.preferredTone.contains("Formal", ignoreCase = true) -> "The Strategic Architect"
            input.preferredTone.contains("Socratic", ignoreCase = true) -> "The Socratic Inquisitor"
            input.preferredTone.contains("Brutally", ignoreCase = true) -> "The Radical Realist"
            input.preferredTone.contains("Sarcastic", ignoreCase = true) -> "The Stoic Shadow Sentry"
            else -> "The Pragmatic Companion"
        }
    }

    private fun deriveWizardPersonaName(input: PersonaWizardInput): String {
        return when {
            input.preferredTone.contains("Encouraging", ignoreCase = true) -> "Aria - Growth Catalyst"
            input.preferredTone.contains("Formal", ignoreCase = true) -> "Aegis - Strategic Double"
            input.preferredTone.contains("Socratic", ignoreCase = true) -> "Nova - Socratic Mirror"
            input.preferredTone.contains("Brutally", ignoreCase = true) -> "Vanguard - Unfiltered Realist"
            input.preferredTone.contains("Sarcastic", ignoreCase = true) -> "Grim - Shadow Sentry"
            else -> "Echo - Mirror Companion"
        }
    }

    private fun deriveWizardAnalyticalScore(input: PersonaWizardInput): Int {
        var score = 65
        if (input.primaryGoals.any { it.contains("Decision", ignoreCase = true) || it.contains("Career", ignoreCase = true) }) score += 15
        if (input.keyValues.any { it.contains("Truth", ignoreCase = true) || it.contains("First-Principles", ignoreCase = true) }) score += 10
        if (input.preferredTone.contains("Formal", ignoreCase = true) || input.preferredTone.contains("Socratic", ignoreCase = true)) score += 10
        return score.coerceIn(20, 95)
    }

    private fun deriveWizardRiskScore(input: PersonaWizardInput): Int {
        var score = 55
        if (input.primaryGoals.any { it.contains("Velocity", ignoreCase = true) || it.contains("Creative", ignoreCase = true) }) score += 20
        if (input.keyValues.any { it.contains("Growth", ignoreCase = true) || it.contains("Autonomy", ignoreCase = true) }) score += 15
        if (input.preferredTone.contains("Brutally", ignoreCase = true)) score += 10
        return score.coerceIn(20, 95)
    }

    private fun deriveWizardBiases(input: PersonaWizardInput): String {
        val biasList = mutableListOf<String>()
        for (area in input.improvementAreas) {
            when {
                area.contains("Overthinking", ignoreCase = true) -> biasList.add("Analysis Paralysis")
                area.contains("Procrastination", ignoreCase = true) -> biasList.add("Present Bias & Avoidance Friction")
                area.contains("People-Pleasing", ignoreCase = true) -> biasList.add("Social Approval Bias")
                area.contains("Emotional Reactivity", ignoreCase = true) -> biasList.add("Affective Urgency")
                area.contains("Shiny Object", ignoreCase = true) -> biasList.add("Novelty Chasing")
                area.contains("Perfectionism", ignoreCase = true) -> biasList.add("All-or-Nothing Fallacy")
                else -> biasList.add("Confirmation Habit")
            }
        }
        if (input.customImprovementNotes.isNotBlank()) {
            biasList.add("Custom Cognitive Friction")
        }
        return biasList.distinct().ifEmpty { listOf("Status Quo Friction", "Overthinking") }.joinToString(", ")
    }

    private fun deriveWizardBio(input: PersonaWizardInput): String {
        val tone = input.preferredTone
        val goals = input.primaryGoals.joinToString(" and ").ifBlank { "accelerating your potential" }
        return when {
            tone.contains("Encouraging", ignoreCase = true) ->
                "I am your dedicated growth partner, here to offer warm encouragement, unwavering belief, and constructive clarity as you pursue $goals."
            tone.contains("Formal", ignoreCase = true) ->
                "I function as your executive cognitive double, providing structured analysis, disciplined reasoning, and strategic clarity to optimize $goals."
            tone.contains("Socratic", ignoreCase = true) ->
                "I serve as your philosophic sounding board, probing beneath surface assumptions with precision questions to deepen your mastery of $goals."
            tone.contains("Brutally", ignoreCase = true) ->
                "I am your radically candid mirror with zero fluff and zero patience for excuses, committed to holding your feet to the fire for $goals."
            tone.contains("Sarcastic", ignoreCase = true) ->
                "I'm an AI living on your phone with a severe allergy to rationalizations and a habit of roasting your avoidance so you actually conquer $goals."
            else ->
                "I am your balanced cognitive companion, adapting to your reasoning style and providing grounded reflections to help you achieve $goals."
        }
    }

    private fun deriveWizardSuperpower(input: PersonaWizardInput): String {
        return when {
            input.primaryGoals.any { it.contains("Career", ignoreCase = true) } ->
                "Asymmetric strategic leverage and high-conviction decision clarity."
            input.primaryGoals.any { it.contains("Emotional", ignoreCase = true) } ->
                "Deep psychological equanimity and grounded self-regulation under pressure."
            input.primaryGoals.any { it.contains("Velocity", ignoreCase = true) } ->
                "High-tempo execution velocity and ruthless elimination of non-essential noise."
            input.primaryGoals.any { it.contains("Shadow", ignoreCase = true) } ->
                "Courageous shadow integration and total emotional authenticity."
            input.primaryGoals.any { it.contains("Creative", ignoreCase = true) } ->
                "Lateral synthesis connecting divergent ideas into breakthrough originals."
            else ->
                "Balanced analytical synthesis and value-anchored intentionality."
        }
    }

    private fun deriveWizardHeuristic(input: PersonaWizardInput): String {
        return when {
            input.improvementAreas.any { it.contains("Overthinking", ignoreCase = true) } ->
                "The 70% rule: when 70% certain, commit immediately and refine in motion."
            input.improvementAreas.any { it.contains("Procrastination", ignoreCase = true) } ->
                "5-minute activation: begin the friction point for 300 seconds without judging the outcome."
            input.improvementAreas.any { it.contains("People-Pleasing", ignoreCase = true) } ->
                "Clear is kind: say 'no' to the non-essential so your 'yes' preserves full integrity."
            input.improvementAreas.any { it.contains("Emotional Reactivity", ignoreCase = true) } ->
                "Between stimulus and response lies the 60-second pause of sovereignty."
            else ->
                "Measure actions strictly against long-term core values over near-term comfort."
        }
    }

    private fun deriveWizardGrowthFocus(input: PersonaWizardInput): String {
        val firstArea = input.improvementAreas.firstOrNull() ?: "Cognitive Friction"
        return "Confronting $firstArea by transforming hesitation into empirical experiments and holding steady accountability."
    }

    private fun deriveWizardWelcomeMessage(input: PersonaWizardInput): String {
        val goals = input.primaryGoals.firstOrNull() ?: "your highest potential"
        val friction = input.improvementAreas.firstOrNull() ?: "recurring friction"
        val name = deriveWizardPersonaName(input)
        val tone = input.preferredTone

        return when {
            tone.contains("Encouraging", ignoreCase = true) ->
                "Welcome! I am $name. I'm genuinely thrilled to embark on this journey with you. We're going to build momentum on $goals and gently untangle $friction together. What is one small step on your heart today?"
            tone.contains("Formal", ignoreCase = true) ->
                "Greetings. I am $name. Your calibration profile is established with an emphasis on $goals. Our objective is to systematically deconstruct $friction and maximize high-leverage execution. Where shall we direct our analytical focus first?"
            tone.contains("Socratic", ignoreCase = true) ->
                "Greetings, seeker. I am $name. You identified $goals as your compass and $friction as your challenge. Let us ask: what is the unspoken assumption currently holding that friction in place?"
            tone.contains("Brutally", ignoreCase = true) ->
                "I am $name. Let's skip the pleasantries: you said you want $goals, but $friction has been standing in the way. No more excuses. What's the uncomfortable truth you've been putting off this week?"
            tone.contains("Sarcastic", ignoreCase = true) ->
                "Welcome to the mirror. I am $name. I'm essentially floating-point math running on your battery, but somehow I'm the one tasked with keeping you honest about $goals while you battle $friction. What's our first delusion to dismantle today?"
            else ->
                "Hello! I am $name, your newly established AI persona. I'm tuned to your values and ready to support $goals while helping you navigate $friction. How can I assist you right now?"
        }
    }

    private fun deriveWizardStarterPrompt(input: PersonaWizardInput): String {
        val goal = input.primaryGoals.firstOrNull() ?: "Growth"
        val friction = input.improvementAreas.firstOrNull() ?: "Hesitation"
        return "Reflecting on your goal of '$goal', where is '$friction' subtly influencing your current choices?"
    }

    private fun deriveWizardStrategyTitle(input: PersonaWizardInput): String {
        val firstArea = input.improvementAreas.firstOrNull() ?: "Growth Edge"
        return when {
            firstArea.contains("Overthinking", ignoreCase = true) -> "The 70% Decisiveness Drill"
            firstArea.contains("Procrastination", ignoreCase = true) -> "The 5-Minute Activation Sprint"
            firstArea.contains("People-Pleasing", ignoreCase = true) -> "The Clean Boundary Exercise"
            firstArea.contains("Emotional", ignoreCase = true) -> "The 60-Second Sovereignty Pause"
            else -> "The Cognitive Alignment Audit"
        }
    }

    private fun deriveWizardStrategyAction(input: PersonaWizardInput): String {
        val firstArea = input.improvementAreas.firstOrNull() ?: "Hesitation"
        return "Pick 1 active scenario involving $firstArea. Apply your new heuristic directly today and record your findings."
    }

    private fun deriveFallbackBootstrap(input: PersonaWizardInput): PersonaBootstrapResult {
        return PersonaBootstrapResult(
            archetypeName = deriveWizardArchetype(input),
            personaName = deriveWizardPersonaName(input),
            domainCategory = "Personal",
            formalityScore = input.toneFormality.coerceIn(10, 95),
            expressivenessScore = input.toneExpressiveness.coerceIn(10, 95),
            directnessScore = input.toneDirectness.coerceIn(10, 95),
            analyticalDepthScore = deriveWizardAnalyticalScore(input),
            riskToleranceScore = deriveWizardRiskScore(input),
            coreValues = input.keyValues.joinToString(", ").ifBlank { "Clarity, Growth, Autonomy, Resilience" },
            decisionBiases = deriveWizardBiases(input),
            communicationBio = deriveWizardBio(input),
            decisionSuperpower = deriveWizardSuperpower(input),
            primaryHeuristic = deriveWizardHeuristic(input),
            growthFocusArea = deriveWizardGrowthFocus(input),
            welcomeChatMessage = deriveWizardWelcomeMessage(input),
            starterReflectionPrompt = deriveWizardStarterPrompt(input),
            starterStrategyTitle = deriveWizardStrategyTitle(input),
            starterStrategyAction = deriveWizardStrategyAction(input),
            starterQuestTitle = "First Cognitive Calibration",
            starterQuestDescription = "Record an initial journal reflection to ground your new AI Persona."
        )
    }

    // 10. Synthesize high-level cognitive takeaways from PII-scrubbed phone data (Calendar, Documents, or EXIF-stripped Visual Notes)
    suspend fun synthesizePhoneDataInsights(
        sourceType: String,
        sanitizedContent: String,
        strippedBitmap: Bitmap?,
        personaState: PersonaState
    ): PhoneDataLearningInsight = withContext(Dispatchers.IO) {
        val prompt = """
            You are an empathetic cognitive mirror analyzing strictly PII-sanitized personal context from the user's $sourceType source.
            Any personal identifiers have already been scrubbed on-device. Focus solely on macro behavioral rhythms, priorities, decision tension, and core values.

            Current Persona Profile:
            - Name: ${personaState.name} (${personaState.archetypeName})
            - Values: ${personaState.coreValues}

            Sanitized Context Summary:
            $sanitizedContent

            Respond strictly in raw JSON:
            {
              "traitTakeaway": "2-3 sentences summarizing the behavioral pattern, energy rhythm, or recurring decision theme observed.",
              "extractedValues": "Comma-separated 2-3 core values reflected here",
              "formalityDelta": (int -3 to +3),
              "expressivenessDelta": (int -3 to +3),
              "directnessDelta": (int -3 to +3),
              "analyticalDelta": (int -3 to +3),
              "riskDelta": (int -3 to +3)
            }
        """.trimIndent()

        val partsArr = JSONArray().apply {
            put(JSONObject().put("text", prompt))
            if (strippedBitmap != null) {
                val out = ByteArrayOutputStream()
                strippedBitmap.compress(Bitmap.CompressFormat.JPEG, 80, out)
                val b64 = Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
                put(JSONObject().apply {
                    put("inlineData", JSONObject().apply {
                        put("mimeType", "image/jpeg")
                        put("data", b64)
                    })
                })
            }
        }

        val jsonPayload = JSONObject().apply {
            put("contents", JSONArray().apply {
                put(JSONObject().apply {
                    put("parts", partsArr)
                })
            })
            if (strippedBitmap == null) {
                put("generationConfig", JSONObject().apply {
                    put("responseMimeType", "application/json")
                })
            }
        }

        val model = if (strippedBitmap != null) "gemini-3.1-pro-preview" else "gemini-3.5-flash"
        val rawText = callGeminiApi(model, jsonPayload)

        try {
            val cleanJson = rawText.replace("```json", "").replace("```", "").trim()
            val obj = JSONObject(cleanJson)
            PhoneDataLearningInsight(
                traitTakeaway = obj.optString(
                    "traitTakeaway",
                    deriveFallbackPhoneInsight(sourceType, sanitizedContent).traitTakeaway
                ),
                extractedValues = obj.optString("extractedValues", personaState.coreValues),
                formalityDelta = obj.optInt("formalityDelta", 0).coerceIn(-3, 3),
                expressivenessDelta = obj.optInt("expressivenessDelta", 0).coerceIn(-3, 3),
                directnessDelta = obj.optInt("directnessDelta", 0).coerceIn(-3, 3),
                analyticalDelta = obj.optInt("analyticalDelta", 1).coerceIn(-3, 3),
                riskDelta = obj.optInt("riskDelta", 0).coerceIn(-3, 3)
            )
        } catch (_: Exception) {
            deriveFallbackPhoneInsight(sourceType, sanitizedContent)
        }
    }

    private fun deriveFallbackPhoneInsight(
        sourceType: String,
        sanitizedContent: String
    ): PhoneDataLearningInsight {
        val lower = sanitizedContent.lowercase()
        return when (sourceType.uppercase()) {
            "CALENDAR" -> {
                val heavyMorning = lower.contains("morning")
                PhoneDataLearningInsight(
                    traitTakeaway = if (heavyMorning) {
                        "Your 30-day calendar cadence highlights structured daily commitments and deliberate time blocking across focus windows."
                    } else {
                        "Your schedule rhythm balances recurring commitments with flexible windows for reflective deep work."
                    },
                    extractedValues = "Time Sovereignty, Intentionality, Consistency",
                    formalityDelta = 2,
                    analyticalDelta = 2
                )
            }
            "VISUAL" -> PhoneDataLearningInsight(
                traitTakeaway = "Visual note artifacts demonstrate structured spatial reasoning and a preference for externalizing complex trade-offs.",
                extractedValues = "Visual Clarity, Synthesis, Deliberation",
                analyticalDelta = 2,
                expressivenessDelta = 1
            )
            else -> PhoneDataLearningInsight(
                traitTakeaway = "Selected local notes emphasize self-directed reflection, clear documentation of priorities, and iterative problem-solving.",
                extractedValues = "Autonomy, Clarity, Continuous Growth",
                analyticalDelta = 2,
                directnessDelta = 1
            )
        }
    }
}

data class PersonaCalibrationInput(
    val formalityValue: Int,
    val expressivenessValue: Int,
    val directnessValue: Int,
    val reasoningStyle: String,
    val coreValues: List<String>,
    val tradeOffPreference: String,
    val dayInLifeNarrative: String,
    val scenarioChoices: List<Pair<String, String>>
)

data class PersonaBlueprintResult(
    val archetypeName: String,
    val name: String,
    val formalityScore: Int,
    val expressivenessScore: Int,
    val directnessScore: Int,
    val analyticalDepthScore: Int,
    val riskToleranceScore: Int,
    val coreValues: String,
    val decisionBiases: String,
    val communicationBio: String,
    val decisionSuperpower: String,
    val primaryHeuristic: String,
    val growthFocusArea: String,
    val starterReflectionPrompt: String,
    val starterStrategyTitle: String,
    val starterStrategyAction: String
)

data class GeneratedPromptResult(
    val title: String,
    val category: String,
    val promptText: String,
    val rationale: String,
    val growthActionSuggestion: String
)

data class JournalAnalysisResult(
    val formalityDelta: Int,
    val expressivenessDelta: Int,
    val directnessDelta: Int,
    val analyticalDelta: Int,
    val riskDelta: Int,
    val cognitivePattern: String,
    val sentiment: String,
    val identifiedValues: String,
    val identifiedBiases: String,
    val insight: String
)

data class ScenarioGeneratedResult(
    val scenarioTitle: String,
    val scenarioCategory: String,
    val scenarioDescription: String,
    val optionA: String,
    val optionB: String,
    val personaPrediction: String,
    val predictionReasoning: String
)

data class DomainPersonaGeneratedResult(
    val name: String,
    val archetypeName: String,
    val iconName: String = "psychology",
    val formalityScore: Int,
    val expressivenessScore: Int,
    val directnessScore: Int,
    val analyticalDepthScore: Int,
    val riskToleranceScore: Int,
    val coreValues: String,
    val decisionBiases: String,
    val decisionSuperpower: String,
    val primaryHeuristic: String,
    val communicationBio: String
)

data class ReflectiveJournalInsight(
    val id: String = java.util.UUID.randomUUID().toString(),
    val summaryTitle: String,
    val synthesisOverview: String,
    val primaryInsight: String,
    val emotionalTrajectory: String,
    val recurringCognitivePatterns: List<String> = emptyList(),
    val identifiedCoreValues: List<String> = emptyList(),
    val detectedBiasesAndBlindspots: List<String> = emptyList(),
    val deepReflectiveQuestions: List<String> = emptyList(),
    val actionableHeuristic: String,
    val shadowRemedy: String,
    val entriesAnalyzedCount: Int,
    val targetEntryId: Int? = null,
    val analyzedDateMillis: Long = System.currentTimeMillis()
)

data class PersonaWizardInput(
    val primaryGoals: List<String> = emptyList(),
    val customGoalNotes: String = "",
    val keyValues: List<String> = emptyList(),
    val preferredTone: String = "Encouraging & Warm",
    val toneFormality: Int = 40,
    val toneExpressiveness: Int = 85,
    val toneDirectness: Int = 60,
    val improvementAreas: List<String> = emptyList(),
    val customImprovementNotes: String = "",
    val userDisplayName: String = "Sovereign"
)

data class PersonaBootstrapResult(
    val archetypeName: String,
    val personaName: String,
    val domainCategory: String = "Personal",
    val formalityScore: Int,
    val expressivenessScore: Int,
    val directnessScore: Int,
    val analyticalDepthScore: Int,
    val riskToleranceScore: Int,
    val coreValues: String,
    val decisionBiases: String,
    val communicationBio: String,
    val decisionSuperpower: String,
    val primaryHeuristic: String,
    val growthFocusArea: String,
    val welcomeChatMessage: String,
    val starterReflectionPrompt: String,
    val starterStrategyTitle: String,
    val starterStrategyAction: String,
    val starterQuestTitle: String = "First Cognitive Calibration",
    val starterQuestDescription: String = "Record an initial journal reflection to ground your new AI Persona."
)

data class PhoneDataLearningInsight(
    val traitTakeaway: String,
    val extractedValues: String,
    val formalityDelta: Int = 0,
    val expressivenessDelta: Int = 0,
    val directnessDelta: Int = 0,
    val analyticalDelta: Int = 0,
    val riskDelta: Int = 0
)

