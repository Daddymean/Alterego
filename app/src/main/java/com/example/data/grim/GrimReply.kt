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

internal suspend fun generateGrimReply(
    history: List<GrimExchange>,
    message: String,
    generate: suspend (String) -> String
): String {
    val prior = history.takeLast(6).flatMap { turn ->
        questionSpan.findAll(turn.reply).map { words(it.value) }.toList()
    }
    fun clean(response: String): String = response.trim().take(2400)
    fun withoutRepeated(response: String): String =
        questionSpan.replace(response) { if (isRepeated(it.value, prior)) "" else it.value }.trim()

    val first = clean(generate(grimPrompt(history, message)))
    check(first.isNotEmpty()) { "The on-device model returned no reply" }
    val preserved = withoutRepeated(first)
    val expanding = GrimCognitiveLayer.intent(message) == GrimIntent.EXPAND
    val previous = history.lastOrNull()?.reply.orEmpty()
    val repeatedAnswer = expanding && previous.isNotBlank() && isRepeated(first, listOf(words(previous)))
    if (preserved == first && !repeatedAnswer) return first

    val second = try {
        clean(generate(grimPrompt(history, message, repair = true)))
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        ""
    }
    val repaired = questionSpan.replace(second, "").trim()
    val novelRepair = repaired.takeUnless { repeatedAnswer && isRepeated(it, listOf(words(previous))) }.orEmpty()
    return novelRepair.ifEmpty { if (repeatedAnswer) "" else preserved }.also {
        check(it.isNotEmpty()) { "The on-device model did not produce a fresh reply" }
    }
}
