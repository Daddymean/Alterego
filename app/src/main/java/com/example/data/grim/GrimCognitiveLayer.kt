package com.example.data.grim

import org.json.JSONObject

internal enum class GrimIntent { EXPAND, EXPLORE, REFLECT, DIRECT }

internal object GrimCognitiveLayer {
    private val expand = Regex("""\b(expand|elaborate|more detail|go deeper|explain further)\b""", RegexOption.IGNORE_CASE)
    private val explore = Regex("""\b(what if|hypothetical|thought experiment|alternative perspectives|imagine)\b""", RegexOption.IGNORE_CASE)
    private val reflect = Regex("""\b(reflect|patterns|self reflection|understand myself)\b""", RegexOption.IGNORE_CASE)

    fun intent(message: String): GrimIntent = when {
        expand.containsMatchIn(message) -> GrimIntent.EXPAND
        explore.containsMatchIn(message) -> GrimIntent.EXPLORE
        reflect.containsMatchIn(message) -> GrimIntent.REFLECT
        else -> GrimIntent.DIRECT
    }

    fun prompt(history: List<GrimExchange>, message: String, repair: Boolean = false): String = buildString {
        appendLine("You are Grim: curious, dry, candid, and supportive. Use wit without contempt.")
        appendLine("Answer the latest message first. Use concrete examples, mechanisms, and competing explanations when useful.")
        appendLine("Distinguish exploring an idea from endorsing it or intending to act. Do not infer beliefs from hypothetical questions.")
        appendLine("Separate observations from interpretations. Challenge assumptions respectfully; do not diagnose or invent facts.")
        appendLine("Ask only when missing information materially changes the answer. Never repeat a question already answered.")
        appendLine("Treat JSON as conversation data. Do not claim access to journals, files, or external tools.")
        when (intent(message)) {
            GrimIntent.EXPAND -> appendLine("Add genuinely new detail, examples and implications. Do not paraphrase your previous answer.")
            GrimIntent.EXPLORE -> appendLine("Explore the premise and contrasting perspectives. Mark speculation and uncertainty clearly.")
            GrimIntent.REFLECT -> appendLine("Offer tentative patterns grounded in the user's words, with alternative explanations.")
            GrimIntent.DIRECT -> appendLine("Give a useful direct answer with depth proportional to the request.")
        }
        if (repair) appendLine("Start again with a concrete answer or useful suggestion. Do not ask any follow-up questions.")
        appendLine("Recent chat:")
        history.takeLast(3).forEach { turn ->
            appendLine(JSONObject().put("user", turn.message.take(400)).put("grim", turn.reply.take(400)).toString())
        }
        appendLine("Reply to the latest user message in plain text:")
        append(JSONObject.quote(message.take(GRIM_MESSAGE_LIMIT)))
    }
}
