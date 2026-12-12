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

internal const val GRIM_DEPTH_LIMIT_MESSAGE =
    "I don’t have a useful new angle on this with the on-device model. Repeating the earlier answer wouldn’t help."

// Conservative ordered comparison: never treat rearranged words or negation as equivalent.
// This is a copy detector, not a semantic or factual validator.
internal object GrimResponsePolicy {
    private val whitespace = Regex("""\s+""")
    private fun normalized(text: String): String =
        text.trim().replace(whitespace, " ").lowercase(Locale.ROOT)

    fun echoes(answer: String, earlier: List<String>): Boolean {
        val current = normalized(answer)
        return current.isNotEmpty() && earlier.any { normalized(it) == current }
    }
}

internal suspend fun generateGrimReply(
    history: List<GrimExchange>,
    message: String,
    plan: GrimTurnPlan = GrimTurnPlanner.plan(message, history.isNotEmpty()),
    generate: suspend (String) -> String
): String {
    val prior = history.takeLast(6).flatMap { turn ->
        questionSpan.findAll(turn.reply).map { words(it.value) }.toList()
    }
    val priorAnswers = if (plan.followUp) history.takeLast(3).mapNotNull { turn ->
        if (turn.reply == GRIM_DEPTH_LIMIT_MESSAGE) null else turn.reply
    } else emptyList()
    fun clean(response: String): String = response.trim().take(plan.maxReplyChars)
    fun withoutRepeated(response: String): String =
        questionSpan.replace(response) { if (isRepeated(it.value, prior)) "" else it.value }.trim()

    val first = clean(generate(GrimCognitiveLayer.prompt(history, message, plan = plan)))
    check(first.isNotEmpty()) { "The on-device model returned no reply" }
    val preserved = withoutRepeated(first)
    val echo = GrimResponsePolicy.echoes(preserved, priorAnswers)
    if (!echo && preserved == first) return first

    val second = try {
        clean(generate(GrimCognitiveLayer.prompt(history, message, repair = true, plan = plan)))
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        ""
    }
    val repaired = if (echo) withoutRepeated(second) else questionSpan.replace(second, "").trim()
    if (repaired.isNotEmpty() && !GrimResponsePolicy.echoes(repaired, priorAnswers)) return repaired
    if (echo) return GRIM_DEPTH_LIMIT_MESSAGE
    return preserved.also {
        check(it.isNotEmpty()) { "The on-device model repeated an earlier question" }
    }
}
