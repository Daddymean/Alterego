package com.example.data.grim

// Orthogonal policies: intent does not decide depth or whether a request refers to an earlier answer.
internal enum class GrimIntent { EXPLORE, REFLECT, DIRECT }

internal data class GrimTurnPlan(
    val intent: GrimIntent,
    val expanded: Boolean,
    val followUp: Boolean
) {
    val maxOutputTokens: Int? get() = if (expanded || intent == GrimIntent.REFLECT) 650 else null
    val maxReplyChars: Int get() = if (expanded) 4800 else 2400
}

internal object GrimTurnPlanner {
    private val depth = Regex(
        """\b(?:expand(?:ed|ing)?|elaborate|go deeper|dig deeper|more detail(?:s|ed)?|in detail|in depth|full(?:er)? explanation|too (?:brief|vague|general)|get specific|explain further)\b""",
        RegexOption.IGNORE_CASE
    )
    private val reflection = Regex(
        """^\s*(?:reflect\s*:|reflect\s+on\s+(?:me|my\b))|\b(?:what does (?:this|that) say about me|what do you notice about me|help me understand myself|understand myself|self[- ]reflection|what patterns do you see in (?:me|my thinking)|who am i)\b""",
        RegexOption.IGNORE_CASE
    )
    private val exploration = Regex(
        """\b(?:what if|hypothetical|thought experiment|alternative perspectives|imagine|devil['’]s advocate)\b""",
        RegexOption.IGNORE_CASE
    )
    // Intentionally conservative: a depth request about a new subject is not a continuation.
    private val continuation = Regex(
        """^\s*(?:please\s+)?(?:go deeper|dig deeper|elaborate|expand|explain further|explain in more detail|give me (?:an expanded answer|more details?)|more details?|too (?:brief|vague|general)|get specific)(?:\s+(?:on|about)\s+(?:that|this|it|your (?:last|previous) answer))?[.!?\s]*$""",
        RegexOption.IGNORE_CASE
    )

    fun plan(message: String, hasHistory: Boolean): GrimTurnPlan {
        val intent = when {
            reflection.containsMatchIn(message) -> GrimIntent.REFLECT
            exploration.containsMatchIn(message) -> GrimIntent.EXPLORE
            else -> GrimIntent.DIRECT
        }
        val expanded = depth.containsMatchIn(message)
        return GrimTurnPlan(intent, expanded, hasHistory && expanded && continuation.matches(message))
    }
}

internal object GrimContextPolicy {
    fun select(history: List<GrimExchange>, plan: GrimTurnPlan): List<GrimExchange> {
        if (history.isEmpty()) return emptyList()
        val reflect = plan.intent == GrimIntent.REFLECT
        val recent = history.takeLast(if (reflect) 6 else 3)
        return recent.mapIndexed { index, turn ->
            val replyLimit = when {
                plan.followUp && index == recent.lastIndex -> 1800
                reflect -> 160
                else -> 400
            }
            GrimExchange(turn.message.take(if (reflect) 360 else 500), turn.reply.take(replyLimit))
        }
    }
}
