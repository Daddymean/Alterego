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

internal fun grimPrompt(history: List<GrimExchange>, message: String, repair: Boolean = false, expand: Boolean = GrimCognitiveLayer.intent(message) == GrimIntent.EXPAND): String = GrimCognitiveLayer.prompt(history, message, repair, expand)
