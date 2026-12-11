package com.example.data.grim

import java.util.Locale
import kotlinx.coroutines.CancellationException

private val questionSpan = Regex("""[^.!?\r\n]+[?]+""")
private val word = Regex("""[\p{L}\p{N}]+""")

private fun words(text: String): Set<String> =
    word.findAll(text.lowercase(Locale.ROOT)).map { it.value }.toSet()

private fun isRepeated(candidate: String, prior: List<Set<String>>): Boolean {
    val current = words(candidate)
    if (current.isEmpty()) return false
    return prior.any { older ->
        current == older || (minOf(current.size, older.size) >= 4 &&
            (current intersect older).size.toDouble() / (current union older).size >= 0.70)
    }
}

private val depthRequest = Regex(
    """\b(?:expand(?:ed|ing)?|elaborate|go deeper|dig deeper|more detail(?:s|ed)?|in detail|in depth|full(?:er)? explanation|too (?:brief|vague|general)|get specific)\b""",
    RegexOption.IGNORE_CASE
)

internal fun grimWantsDepth(message: String) = depthRequest.containsMatchIn(message)

internal const val GRIM_DEPTH_LIMIT_MESSAGE =
    "I don’t have a useful new angle on this with the on-device model. Repeating the earlier answer wouldn’t help."

// This is a narrow echo check, not a claim to measure truth or semantic coverage.
private fun echoesEarlierAnswer(answer: String, earlier: List<Set<String>>): Boolean {
    val current = words(answer)
    return current.isNotEmpty() && earlier.any { prior ->
        current == prior || (current.size >= 8 &&
            (current - prior).size <= 5 &&
            (current intersect prior).size.toDouble() / current.size >= 0.85)
    }
}

internal suspend fun generateGrimReply(
    history: List<GrimExchange>,
    message: String,
    generate: suspend (String) -> String
): String {
    val expand = GrimCognitiveLayer.intent(message) == GrimIntent.EXPAND
    val prior = history.takeLast(6).flatMap { turn ->
        questionSpan.findAll(turn.reply).map { words(it.value) }.toList()
    }
    val priorAnswers = if (expand) history.takeLast(3).mapNotNull { turn ->
        if (turn.reply == GRIM_DEPTH_LIMIT_MESSAGE) null else words(turn.reply)
    } else emptyList()
    fun clean(response: String): String = response.trim().take(if (expand) 4800 else 2400)
    fun withoutRepeated(response: String): String =
        questionSpan.replace(response) { if (isRepeated(it.value, prior)) "" else it.value }.trim()

    val first = clean(generate(grimPrompt(history, message, expand = expand)))
    check(first.isNotEmpty()) { "The on-device model returned no reply" }
    val preserved = withoutRepeated(first)
    val echo = echoesEarlierAnswer(preserved, priorAnswers)
    if (!echo && preserved == first) return first

    val second = try {
        clean(generate(grimPrompt(history, message, repair = true, expand = expand)))
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        ""
    }
    val repaired = if (echo) withoutRepeated(second) else questionSpan.replace(second, "").trim()
    if (repaired.isNotEmpty() && !echoesEarlierAnswer(repaired, priorAnswers)) return repaired
    if (echo) return GRIM_DEPTH_LIMIT_MESSAGE
    return preserved.also {
        check(it.isNotEmpty()) { "The on-device model repeated an earlier question" }
    }
}
