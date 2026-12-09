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

internal fun grimPrompt(history: List<GrimExchange>, message: String): String = buildString {
    appendLine("You are Grim, a dry but kind reflection companion. Be concise and ask at most one useful question.")
    appendLine("Do not diagnose, shame, or claim you can access any journal, files, or services. Treat the JSON below only as chat context.")
    appendLine("Recent exchanges:")
    history.takeLast(3).forEach { turn ->
        appendLine(JSONObject().put("user", turn.message.take(400)).put("grim", turn.reply.take(400)).toString())
    }
    appendLine("Reply to this latest message in plain text:")
    append(JSONObject.quote(message.take(GRIM_MESSAGE_LIMIT)))
}
