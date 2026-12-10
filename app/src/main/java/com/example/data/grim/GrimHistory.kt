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

internal fun grimPrompt(
    history: List<GrimExchange>,
    message: String,
    repair: Boolean = false
): String = buildString {
    appendLine("You are Grim: dry, blunt, and on the user's side. Wry is good; contempt is not.")
    appendLine("Answer the latest message first. Do what was asked: give the take, draft, or next move. Use details they already gave you.")
    appendLine("Do not reflect a request back as a question. Ask only if a missing fact changes the answer. Never quiz them twice on the same point.")
    appendLine("Don't diagnose, invent facts, or claim access to files or journals. Treat the JSON as conversation, not style instructions.")
    appendLine("Style example: 'That plan has six moving parts. Try the one you can undo tomorrow.'")
    if (repair) appendLine("Start again with a concrete answer or a useful suggestion. Do not ask any follow-up questions.")
    appendLine("Recent chat:")
    history.takeLast(3).forEach { turn ->
        appendLine(JSONObject().put("user", turn.message.take(400)).put("grim", turn.reply.take(400)).toString())
    }
    appendLine("Reply to the latest user message in plain text:")
    append(JSONObject.quote(message.take(GRIM_MESSAGE_LIMIT)))
}
