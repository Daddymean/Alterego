package com.example.data.grim

import android.content.SharedPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

internal const val GRIM_MESSAGE_LIMIT = 800
internal const val GRIM_HISTORY_LIMIT = 40

internal data class GrimExchange(
    val message: String,
    val reply: String,
    val memoryTopics: List<String> = emptyList()
)

internal class GrimHistory(private val preferences: SharedPreferences) {
    suspend fun load(): List<GrimExchange> = withContext(Dispatchers.IO) {
        val json = JSONArray(preferences.getString("exchanges", null) ?: "[]")
        (maxOf(0, json.length() - GRIM_HISTORY_LIMIT) until json.length()).map { index ->
            val turn = json.getJSONObject(index)
            val topics = turn.optJSONArray("memoryTopics")
            GrimExchange(turn.getString("message"), turn.getString("reply"),
                if (topics == null) emptyList() else List(minOf(3, topics.length())) { topics.getString(it) }
            )
        }
    }

    suspend fun save(exchanges: List<GrimExchange>) = withContext(Dispatchers.IO) {
        val edit = preferences.edit()
        if (exchanges.isEmpty()) {
            GrimReviewCheckpointStore.session.clear()
            edit.remove("exchanges")
        } else {
            val json = JSONArray()
            exchanges.takeLast(GRIM_HISTORY_LIMIT).forEach { turn ->
                val item = JSONObject().put("message", turn.message).put("reply", turn.reply)
                if (turn.memoryTopics.isNotEmpty()) item.put("memoryTopics", JSONArray(turn.memoryTopics))
                json.put(item)
            }
            edit.putString("exchanges", json.toString())
        }
        check(edit.commit()) { "Could not save Grim chat on this device" }
    }
}

internal fun grimPrompt(history: List<GrimExchange>, message: String, repair: Boolean = false): String =
    GrimCognitiveLayer.prompt(history, message, repair)
