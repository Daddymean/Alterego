package com.example.data.grim

import java.util.Locale

// Deterministic spoken field-sourcing command parser (zero LLM / WAN calls) and
// Voice-Note-to-Structured-Record HITL pipeline (clean-room matthiasn/lotti pattern):
// Raw transcripts append verbatim to GrimSovereignSoul while extracted comps,
// preferences, and action items stage exclusively into GrimOvernightCurator until
// explicit user approval via /morning approve <id>.

internal object GrimSpokenSourcingParser {
    private val meltPrefix = Regex("""^(?:hey\s+)?(?:please\s+)?(?:grim\s+)?(?:melt|scrap)(?:\s+check)?\s+(.+)$""", RegexOption.IGNORE_CASE)
    private val compPrefix = Regex("""^(?:hey\s+)?(?:please\s+)?(?:grim\s+)?(?:comp|deal)\s+check\s+(.+)$""", RegexOption.IGNORE_CASE)
    private val convertRegex = Regex("""^(?:hey\s+)?(?:please\s+)?(?:grim\s+)?convert\s+([+-]?[0-9]+(?:\.[0-9]+)?)\s+([a-zA-Z ]+?)\s+to\s+([a-zA-Z ]+?)[.!?]*$""", RegexOption.IGNORE_CASE)
    private val currentBidRegex = Regex("""^(?:what(?:'s|\s+is)\s+my\s+(?:current(?:\s+max(?:imum)?)?|max(?:imum)?)\s+bid(?:\s+ceiling)?|current(?:\s+max(?:imum)?)?\s+bid(?:\s+ceiling)?)[.!?]*$""", RegexOption.IGNORE_CASE)
    private val marginPrefix = Regex("""^(?:hey\s+)?(?:please\s+)?(?:grim\s+)?margin\s+check\s+(.+)$""", RegexOption.IGNORE_CASE)
    private val timerStatusRegex = Regex("""^(?:timer\s+status|how\s+much\s+time(?:\s+is)?\s+left(?:\s+on(?:\s+the|\s+my)?\s+timer)?)[.!?]*$""", RegexOption.IGNORE_CASE)
    private val timerStartRegex = Regex("""^(?:hey\s+)?(?:please\s+)?start\s+(?:a\s+)?timer\s+(?:for\s+)?([0-9]+)\s*(seconds?|secs?|s|minutes?|mins?|m|hours?|hrs?|h)(?:\s+(.+?))?[.!?]*$""", RegexOption.IGNORE_CASE)
    private val costRegex = Regex("""\bcost\s*(?:of\s*|is\s*|at\s*)?\$?([0-9]+(?:,[0-9]{3})*(?:\.[0-9]+)?)\b""", RegexOption.IGNORE_CASE)
    private val sellRegex = Regex("""\bsell\s*(?:price\s*|for\s*|is\s*|at\s*)?\$?([0-9]+(?:,[0-9]{3})*(?:\.[0-9]+)?)\b""", RegexOption.IGNORE_CASE)
    private val feesRegex = Regex("""\bfees?\s*(?:of\s*|at\s*)?([0-9]+(?:\.[0-9]+)?)\s*(?:percent|%)?\b""", RegexOption.IGNORE_CASE)
    private val shipRegex = Regex("""\bship(?:ping)?\s*(?:of\s*|is\s*|at\s*)?\$?([0-9]+(?:,[0-9]{3})*(?:\.[0-9]+)?)\b""", RegexOption.IGNORE_CASE)

    private val purityPatterns: List<Pair<Regex, String>> = listOf(
        Regex("""\b(6|8|9|10|12|14|15|18|20|21|22|24)\s*(?:karat|karats|kt|k)\b""", RegexOption.IGNORE_CASE) to "\$1k",
        Regex("""\bplatinum\s*950\b|\bpt\s*950\b""", RegexOption.IGNORE_CASE) to "pt950",
        Regex("""\bplatinum\s*900\b|\bpt\s*900\b""", RegexOption.IGNORE_CASE) to "pt900",
        Regex("""\bplatinum\s*999\b|\bpt\s*999\b""", RegexOption.IGNORE_CASE) to "pt999",
        Regex("""\bplatinum\s*850\b|\bpt\s*850\b""", RegexOption.IGNORE_CASE) to "pt850",
        Regex("""\bpalladium\s*950\b|\bpd\s*950\b""", RegexOption.IGNORE_CASE) to "pd950",
        Regex("""\bgold[\s-]*filled\b""", RegexOption.IGNORE_CASE) to "gf",
        Regex("""\bsilver[\s-]*filled\b""", RegexOption.IGNORE_CASE) to "sf",
        Regex("""\bsterling\b|\b\.?925\b""", RegexOption.IGNORE_CASE) to ".925",
        Regex("""\b\.?999\s*(?:fine\s+)?silver\b""", RegexOption.IGNORE_CASE) to ".999ag",
        Regex("""\b\.?900\s*silver\b""", RegexOption.IGNORE_CASE) to ".900ag",
        Regex("""\b\.?900\s*gold\b""", RegexOption.IGNORE_CASE) to ".900",
    )

    private val weightRegex = Regex(
        """\b([0-9]+(?:\.[0-9]+)?)\s*(troy\s+ounces?|ounces?|oz\.?t|ozt|pennyweights?|dwt|grains?|gr|grams?|g|kilograms?|kg|pounds?|lb)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val spotRegex = Regex("""\bspot\s*(?:price\s*)?(?:of\s*|is\s*|at\s*)?\$?([0-9]+(?:,[0-9]{3})*(?:\.[0-9]+)?)\b""", RegexOption.IGNORE_CASE)
    private val payoutRegex = Regex("""\bpayout\s*(?:of\s*|at\s*)?([0-9]+(?:\.[0-9]+)?)\s*(?:percent|%)?\b""", RegexOption.IGNORE_CASE)
    private val askRegex = Regex("""\bask(?:ing)?\s*(?:price\s*)?(?:of\s*|is\s*|at\s*)?\$?([0-9]+(?:,[0-9]{3})*(?:\.[0-9]+)?)\b""", RegexOption.IGNORE_CASE)
    private val trailingAskRegex = Regex("""\s+\bask(?:ing)?\s*(?:price\s*)?(?:of\s*|is\s*|at\s*)?\$?([0-9]+(?:,[0-9]{3})*(?:\.[0-9]+)?)[.!?]*$""", RegexOption.IGNORE_CASE)

    fun toDeterministicCommand(spokenText: String): String? {
        val clean = spokenText.trim().replace(Regex("""\s+"""), " ")
        if (clean.isEmpty()) return null

        if (currentBidRegex.matches(clean)) return "/bid current"
        if (timerStatusRegex.matches(clean)) return "/timer status"

        timerStartRegex.matchEntire(clean)?.let { m ->
            val n = m.groupValues[1]
            val unit = when (m.groupValues[2].lowercase(Locale.ROOT).first()) {
                'h' -> "h"
                'm' -> "m"
                else -> "s"
            }
            val label = m.groupValues[3].trim()
            return if (label.isNotEmpty()) "/timer start $n$unit $label" else "/timer start $n$unit"
        }

        marginPrefix.matchEntire(clean)?.let { m ->
            val rest = m.groupValues[1]
            val cost = costRegex.find(rest)?.groupValues?.get(1)?.replace(",", "") ?: return null
            val sell = sellRegex.find(rest)?.groupValues?.get(1)?.replace(",", "") ?: return null
            val fees = feesRegex.find(rest)?.groupValues?.get(1)
            val ship = shipRegex.find(rest)?.groupValues?.get(1)?.replace(",", "")
            return buildString {
                append("/margin cost=").append(cost).append(" sell=").append(sell)
                if (fees != null) append(" fees=").append(fees).append('%')
                if (ship != null) append(" ship=").append(ship)
            }
        }

        convertRegex.matchEntire(clean)?.let { m ->
            val value = m.groupValues[1]
            val from = normalizeUnit(m.groupValues[2]) ?: return@let
            val to = normalizeUnit(m.groupValues[3]) ?: return@let
            return "/convert $value $from to $to"
        }

        meltPrefix.matchEntire(clean)?.let { m ->
            val rest = m.groupValues[1]
            val purity = extractPurity(rest) ?: return null
            val weightMatch = weightRegex.find(rest) ?: return null
            val weightVal = weightMatch.groupValues[1]
            val weightUnit = normalizeUnit(weightMatch.groupValues[2]) ?: return null
            val spot = spotRegex.find(rest)?.groupValues?.get(1)?.replace(",", "") ?: return null
            val payout = payoutRegex.find(rest)?.groupValues?.get(1) ?: "80"
            val ask = askRegex.find(rest)?.groupValues?.get(1)?.replace(",", "")
            return buildString {
                append("/melt ").append(purity).append(' ')
                append(weightVal).append(weightUnit)
                append(" spot=").append(spot)
                append(" payout=").append(payout).append('%')
                if (ask != null) append(" ask=").append(ask)
            }
        }

        compPrefix.matchEntire(clean)?.let { m ->
            val rest = m.groupValues[1].trim().trimEnd('.', '!', '?')
            val askMatch = trailingAskRegex.find(rest)
            val ask = askMatch?.groupValues?.get(1)?.replace(",", "")
            val title = (if (askMatch != null) rest.substring(0, askMatch.range.first) else rest).trim()
            if (title.isEmpty()) return null
            return if (ask != null) "/comp $title ask=$ask" else "/comp $title"
        }

        return null
    }

    private fun extractPurity(text: String): String? {
        for ((pattern, replacement) in purityPatterns) {
            val match = pattern.find(text) ?: continue
            return if (replacement.contains("\$1")) {
                replacement.replace("\$1", match.groupValues[1])
            } else {
                replacement
            }
        }
        return null
    }

    private fun normalizeUnit(raw: String): String? = when (raw.trim().lowercase(Locale.ROOT).replace(Regex("""\s+"""), " ")) {
        "g", "gram", "grams" -> "g"
        "dwt", "pennyweight", "pennyweights" -> "dwt"
        "ozt", "oz.t", "oz t", "troy ounce", "troy ounces" -> "ozt"
        "gr", "grain", "grains" -> "gr"
        "oz", "ounce", "ounces" -> "oz"
        "kg", "kilogram", "kilograms" -> "kg"
        "lb", "lbs", "pound", "pounds" -> "lb"
        "mm", "millimeter", "millimeters" -> "mm"
        "cm", "centimeter", "centimeters" -> "cm"
        "m", "meter", "meters" -> "m"
        "in", "inch", "inches" -> "in"
        "ft", "foot", "feet" -> "ft"
        "c", "celsius" -> "c"
        "f", "fahrenheit" -> "f"
        "k", "kelvin" -> "k"
        else -> null
    }
}

internal data class GrimVoiceCaptureResult(
    val soulRecord: GrimVerbatimRecord,
    val proposals: List<GrimMorningProposal>,
    val summary: String,
)

internal object GrimVoiceNoteStructurer {
    private const val MAX_TRANSCRIPT_CHARS = 1_200
    private val clauseSplitter = Regex("""(?:[.!?;]+|\s+\band\b\s+)""", RegexOption.IGNORE_CASE)
    private val soldCompRegex = Regex("""^(.{2,80}?)\s+sold\s+(?:for|at)\s+\$?([0-9]+(?:,[0-9]{3})*(?:\.[0-9]+)?)$""", RegexOption.IGNORE_CASE)
    private val compAtRegex = Regex("""^comp\s+(.{2,80}?)\s+(?:at|for)\s+\$?([0-9]+(?:,[0-9]{3})*(?:\.[0-9]+)?)$""", RegexOption.IGNORE_CASE)
    private val prefRegex = Regex("""^(?:i\s+prefer\s+.+|always\s+remember\s+.+)$""", RegexOption.IGNORE_CASE)
    private val taskRegex = Regex("""^(?:todo|to-do|remind\s+me\s+to|follow\s+up\s+on)\s+(.+)$""", RegexOption.IGNORE_CASE)
    private val slugChars = Regex("""[^a-z0-9]+""")

    fun capture(
        transcript: String,
        soul: GrimSovereignSoul = GrimSovereignSoul.session,
        curator: GrimOvernightCurator = GrimOvernightCurator.session,
    ): GrimVoiceCaptureResult {
        val clean = transcript.trim().take(MAX_TRANSCRIPT_CHARS)
        require(clean.isNotEmpty()) { "Voice note transcript cannot be blank." }
        val clauses = clauseSplitter.split(clean).map { it.trim() }.filter { it.isNotEmpty() }
        val tags = mutableSetOf("voice")
        val pending = mutableListOf<Triple<String, String, String>>() // topic, command, reasonSuffix

        for (clause in clauses) {
            val soldMatch = soldCompRegex.matchEntire(clause) ?: compAtRegex.matchEntire(clause)
            if (soldMatch != null) {
                val item = soldMatch.groupValues[1].trim().take(80)
                val price = soldMatch.groupValues[2].replace(",", "")
                tags += "comp"
                pending += Triple("comp", "/comp save $item | sold=$price", "comp observation")
                continue
            }
            if (prefRegex.matches(clause)) {
                tags += "preference"
                val fact = clause.take(240)
                pending += Triple("always", "/remember always = $fact", "preference")
                continue
            }
            taskRegex.matchEntire(clause)?.let { m ->
                val action = m.groupValues[1].trim().take(240)
                val firstWord = slugChars.replace(action.lowercase(Locale.ROOT), "_").trim('_').substringBefore('_').take(16).ifEmpty { "item" }
                val topic = "task_$firstWord".take(32)
                tags += "task"
                pending += Triple(topic, "/remember $topic = $action", "action item")
            }
        }

        val soulRec = soul.append(
            kind = GrimVerbatimKind.VOICE_NOTE,
            title = clean.take(64),
            body = clean,
            tags = tags.toList(),
        )
        val staged = pending.map { (topic, cmd, kindLabel) ->
            curator.stageProposal(
                topic = topic,
                suggestedCommand = cmd,
                reason = "Voice note #${soulRec.seq} $kindLabel",
                origin = "voice",
            )
        }
        val summary = if (staged.isEmpty()) {
            "Archived voice note #${soulRec.seq} (sha256 ${soulRec.entrySha256.take(12)}). No structured proposals staged."
        } else {
            val ids = staged.joinToString(", ") { "#${it.id} (${it.topic})" }
            "Archived voice note #${soulRec.seq} (sha256 ${soulRec.entrySha256.take(12)}). Staged ${staged.size} /morning HITL proposal(s): $ids. Zero memory modified."
        }
        return GrimVoiceCaptureResult(soulRec, staged, summary)
    }

    fun executeCommand(args: String): String {
        val trimmed = args.trim()
        if (trimmed.isEmpty()) {
            return "Use /voice <transcript> to archive a verbatim voice note and stage structured /morning proposals."
        }
        return capture(trimmed).summary
    }
}
