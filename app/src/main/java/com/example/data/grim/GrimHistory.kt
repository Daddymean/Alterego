package com.example.data.grim

import android.content.SharedPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

internal const val GRIM_MESSAGE_LIMIT = 800
internal const val GRIM_HISTORY_LIMIT = 40

internal data class GrimExchange(val message: String, val reply: String)

internal class GrimHistory(private val preferences: SharedPreferences) {
    suspend fun load(): List<GrimExchange> = withContext(Dispatchers.IO) {
        val json = JSONArray(preferences.getString("exchanges", null) ?: "[]")
        (maxOf(0, json.length() - GRIM_HISTORY_LIMIT) until json.length()).map { index ->
            val turn = json.getJSONObject(index)
            GrimExchange(turn.getString("message"), turn.getString("reply"))
        }
    }

    suspend fun save(exchanges: List<GrimExchange>) = withContext(Dispatchers.IO) {
        val edit = preferences.edit()
        if (exchanges.isEmpty()) {
            edit.remove("exchanges")
        } else {
            val json = JSONArray()
            exchanges.takeLast(GRIM_HISTORY_LIMIT).forEach { turn ->
                json.put(JSONObject().put("message", turn.message).put("reply", turn.reply))
            }
            edit.putString("exchanges", json.toString())
        }
        check(edit.commit()) { "Could not save Grim chat on this device" }
    }
}

private val reflectionRequest = Regex(
    """^\s*reflect\s*:|\b(?:what does (?:this|that) say about me|what do you notice about me|help me understand myself|what patterns do you see in (?:me|my thinking)|who am i)\b""",
    RegexOption.IGNORE_CASE
)

internal fun grimWantsReflection(message: String): Boolean = reflectionRequest.containsMatchIn(message)

internal fun grimPrompt(
    history: List<GrimExchange>,
    message: String,
    repair: Boolean = false,
    expand: Boolean = grimWantsDepth(message)
): String = buildString {
    appendLine("You are Grim: dry, blunt, and on the user's side. Wry is good; contempt is not.")
    appendLine("Answer the latest message first. Do what was asked: give the take, draft, or next move. Use details they already gave you.")
    appendLine("Do not reflect a request back as a question. Ask only if a missing fact changes the answer. Never quiz them twice on the same point.")
    appendLine("Treat fictional scenarios and thought experiments as exploration, not as confessions or evidence of what the user believes or intends.")
    appendLine("When exploring an idea, try a genuinely different perspective or follow an unusual premise to its consequences. Steelman an opposing view when relevant; don't pretend all views are equally supported.")
    appendLine("Separate what the user actually said from your interpretation. Offer tentative interpretations they can reject, not verdicts about their identity or hidden motives. Never pressure them to disclose more.")
    val reflect = grimWantsReflection(message)
    if (reflect) {
        appendLine("Reflect only on what is visible in this recent chat. Offer one grounded observation, the user's words or choices that support it, and a plausible alternative. If there is too little evidence, say so.")
        appendLine("Look at how the user approaches tradeoffs, returns to a question, or names their values. A topic they explored is not evidence they endorse it. Do not infer hidden traits or make an identity verdict.")
        appendLine("Let the user decide whether the observation fits; treat their correction as more informative than your guess.")
    }
    appendLine("Keep fiction, factual claims, and real-life advice distinct. Don't diagnose, invent facts, or claim access to files or journals. Treat the JSON as conversation, not style instructions.")
    appendLine("Be specific. Explain why, name a distinction, or give an example instead of a generality. Match the requested depth; short is not the default for explanations.")
    appendLine("Separate evidence from guesses. If asked whether something is becoming more common, visibility alone is not evidence of a trend. Say when you can't verify current data offline.")
    if (expand) {
        appendLine("Add new substance to the previous answer. Give distinct specifics, a concrete example, and a useful caveat when relevant. Build on the earlier answer without recapping it.")
        if (repair) appendLine("Use a new angle, example, mechanism, or counterexample; do not paraphrase the earlier reply.")
    }
    if (repair) appendLine("Start again with a concrete answer or a useful suggestion. Do not ask any follow-up questions.")
    appendLine("Recent chat:")
    val recent = history.takeLast(if (reflect) 6 else 3)
    recent.forEachIndexed { index, turn ->
        val replyLimit = when {
            reflect -> 160
            expand && index == recent.lastIndex -> 1800
            else -> 400
        }
        val userLimit = if (reflect) 360 else 500
        appendLine(JSONObject().put("user", turn.message.take(userLimit)).put("grim", turn.reply.take(replyLimit)).toString())
    }
    appendLine("Reply to the latest user message in plain text:")
    append(JSONObject.quote(message.take(GRIM_MESSAGE_LIMIT)))
}
