package com.example.data.grim

import java.util.Locale

// Human-in-the-loop working-memory hygiene & adversarial mirror-trap protection.
// Never modifies, decays, or deletes user memories autonomously.
// Surfaces stale topics and absolutist claims as editable /forget or /correct suggestions.

internal class GrimWorkingMemoryCurator(
    private val staleRecallThreshold: Int = 3,
) {
    private var recallPasses = 0
    private val hitCounts = HashMap<String, Int>()
    private val absolutistMarkers = Regex(
        """\b(always|never|every|everyone|nobody|all|none|must|impossible|guaranteed)\b""",
        RegexOption.IGNORE_CASE
    )

    @Synchronized
    fun recordRecall(matchedTopics: List<String>) {
        recallPasses++
        for (topic in matchedTopics) {
            val key = topic.lowercase(Locale.ROOT)
            hitCounts[key] = (hitCounts[key] ?: 0) + 1
        }
    }

    @Synchronized
    fun resetStats() {
        recallPasses = 0
        hitCounts.clear()
    }

    @Synchronized
    fun report(notes: Map<String, String>): String {
        if (notes.isEmpty()) {
            return "Memory hygiene: no saved notes to inspect."
        }
        val lines = mutableListOf<String>()
        lines += "Memory hygiene ($recallPasses recall checks; no notes modified automatically):"
        var suggestions = 0
        for ((topic, value) in notes.toSortedMap()) {
            val hits = hitCounts[topic.lowercase(Locale.ROOT)] ?: 0
            val flags = mutableListOf<String>()
            if (recallPasses >= staleRecallThreshold && hits == 0 && topic != "always") {
                flags += "unused in $recallPasses recalls -> consider /forget $topic"
            }
            val matches = absolutistMarkers.findAll(value).map { it.value.lowercase(Locale.ROOT) }.distinct().toList()
            if (matches.size >= 2) {
                flags += "absolutist framing (${matches.joinToString(", ")}) -> review for mirror-trap bias: /correct $topic = ..."
            }
            if (flags.isNotEmpty()) {
                suggestions++
                lines += "• $topic: ${flags.joinToString("; ")}"
            }
        }
        if (suggestions == 0) {
            lines += "All ${notes.size} notes look active and balanced."
        }
        return lines.joinToString("\n")
    }
}
