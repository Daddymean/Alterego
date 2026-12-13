package com.example.data.grim

// Deliberately narrow: clean up adjacent, verbatim prose clauses only.
// Do not guess whether two differently worded clauses mean the same thing.
internal object GrimReplyCleanup {
    private const val JOIN = ", and "
    private val line = Regex("""(?m)^.+$""")
    // A leftmost body starts at a boundary. Retrying every suffix of an
    // unfinished sentence is quadratic, and the body cannot consume a period.
    internal val periodSentence = Regex("""(?:\A|(?<=[.!?]))([^.!?]++)\.""")
    private val markdownLine = Regex("""^\s*(?:[-*+#>]|[0-9]+[.)]\s)""")
    private val word = Regex("""[\p{L}\p{N}]+""")

    fun removeDuplicateClauses(reply: String): String {
        if (JOIN !in reply || "```" in reply || "~~~" in reply) return reply
        return line.replace(reply) { match ->
            val text = match.value
            if (JOIN !in text || text.any { it in "\"“”«»`" } ||
                text.trimStart().startsWith('\'') || text.trimStart().startsWith('‘') ||
                text.startsWith("    ") || text.startsWith('\t') ||
                markdownLine.containsMatchIn(text)
            ) return@replace text

            periodSentence.replace(text) sentence@{ sentence ->
                val body = sentence.groupValues[1]
                val join = body.indexOf(JOIN)
                if (join < 0) return@sentence sentence.value
                val left = body.substring(0, join)
                if (left.trim() == body.substring(join + JOIN.length).trim() &&
                    word.findAll(left).take(8).count() == 8
                ) "$left." else sentence.value
            }
        }
    }
}
