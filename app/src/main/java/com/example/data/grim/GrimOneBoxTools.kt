package com.example.data.grim

import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Locale

// V2-06 (Part 7.1 anti-bloat cap): strictly 3 cherry-picked deterministic OneBox
// utilities (/margin, /timer, /manifest) wired behind GrimSomaticBridge with zero
// external dependencies and zero background daemons.

internal const val ONEBOX_TOOL_CAP: Int = 3
internal val ONEBOX_REGISTERED_TOOLS: Set<String> = setOf("/margin", "/timer", "/manifest")

internal object GrimOneBoxTools {
    private const val MARGIN_USAGE =
        "Use /margin cost=180 sell=320 [fees=13.25% ship=14]."
    private const val TIMER_USAGE =
        "Use /timer start <duration> [label] (e.g. 90s, 5m, 1m30s, 02:30), /timer lap [note], /timer status, or /timer clear."
    private const val MANIFEST_USAGE =
        "Use /manifest 3x Walkman @ 120; 1x Seiko @ 220 [| ask=300 fees=13%]."

    private const val MAX_TIMER_MS: Long = 24L * 60L * 60L * 1000L
    private const val MAX_LAPS = 16
    private const val MAX_MANIFEST_LINES = 50

    private val durationMmSs = Regex("""^(\d{1,3}):([0-5]\d)$""")
    private val durationParts = Regex("""^(?:(\d+)h)?(?:(\d+)m)?(?:(\d+)s)?$""", RegexOption.IGNORE_CASE)
    private val manifestLineRegex = Regex("""^(?:(\d{1,4})\s*[xX×]\s+)?(.+?)\s*@\s*\$?([0-9]+(?:,[0-9]{3})*(?:\.[0-9]+)?)$""")
    private val whitespaceRegex = Regex("""\s+""")

    private data class TimerLap(val index: Int, val note: String, val elapsedMs: Long, val deltaMs: Long)

    internal var clockMs: () -> Long = { System.currentTimeMillis() }
    private var timerLabel: String = ""
    private var timerStartMs: Long = 0L
    private var timerDurationMs: Long = 0L
    private var timerActive: Boolean = false
    private val timerLaps = mutableListOf<TimerLap>()

    init {
        check(ONEBOX_REGISTERED_TOOLS.size == ONEBOX_TOOL_CAP) {
            "OneBox tool cap invariant violated: expected $ONEBOX_TOOL_CAP tools."
        }
    }

    fun execute(command: String, args: String): String = when (command) {
        "/margin" -> runMargin(args)
        "/timer" -> runTimer(args)
        "/manifest" -> runManifest(args)
        else -> "Unknown OneBox tool."
    }

    @Synchronized
    fun resetForTest(customClock: () -> Long = { System.currentTimeMillis() }) {
        clockMs = customClock
        timerLabel = ""
        timerStartMs = 0L
        timerDurationMs = 0L
        timerActive = false
        timerLaps.clear()
    }

    private fun parsePositiveDecimal(raw: String, stripDollar: Boolean = false, stripPercent: Boolean = false): BigDecimal? {
        var s = raw.trim()
        if (stripDollar) s = s.removePrefix("$")
        if (stripPercent) s = s.removeSuffix("%")
        if ('$' in s || '%' in s) return null
        val value = s.replace(",", "").toBigDecimalOrNull() ?: return null
        if (value.signum() < 0 || value.precision() > 18 || value.scale() !in -18..18) return null
        return value
    }

    private fun parseKv(tokens: List<String>): Map<String, String> = buildMap {
        for (tok in tokens) {
            val eq = tok.indexOf('=')
            if (eq > 0 && eq < tok.lastIndex) {
                put(tok.substring(0, eq).lowercase(Locale.ROOT), tok.substring(eq + 1))
            }
        }
    }

    private fun runMargin(args: String): String {
        if (args.isBlank() || args.length > 240) return MARGIN_USAGE
        val kv = parseKv(args.trim().split(whitespaceRegex).filter { it.isNotEmpty() })
        val cost = kv["cost"]?.let { parsePositiveDecimal(it, stripDollar = true) } ?: return MARGIN_USAGE
        val sell = kv["sell"]?.let { parsePositiveDecimal(it, stripDollar = true) } ?: return MARGIN_USAGE
        if (sell.signum() <= 0) return MARGIN_USAGE
        val feePct = kv["fees"]?.let { parsePositiveDecimal(it, stripPercent = true) } ?: BigDecimal("13.25")
        val ship = kv["ship"]?.let { parsePositiveDecimal(it, stripDollar = true) } ?: BigDecimal.ZERO
        if (feePct >= BigDecimal("100")) return "Fee percentage must be less than 100%."

        val feeFactor = feePct.movePointLeft(2)
        val feeDollars = (sell * feeFactor).setScale(2, RoundingMode.HALF_UP)
        val netPayout = (sell - feeDollars - ship).setScale(2, RoundingMode.HALF_UP)
        val profit = (netPayout - cost).setScale(2, RoundingMode.HALF_UP)
        val marginPct = profit.multiply(BigDecimal("100")).divide(sell, 1, RoundingMode.HALF_UP)
        val roiPct = if (cost.signum() > 0) {
            profit.multiply(BigDecimal("100")).divide(cost, 1, RoundingMode.HALF_UP)
        } else {
            BigDecimal.ZERO
        }
        val breakEven = (cost + ship).divide(BigDecimal.ONE - feeFactor, 2, RoundingMode.CEILING)

        val cue = when {
            profit.signum() > 0 && roiPct >= BigDecimal("35") -> GrimSomaticCue.BUY
            profit.signum() > 0 -> GrimSomaticCue.NEGOTIATE
            else -> GrimSomaticCue.PASS
        }
        val verdict = when (cue) {
            GrimSomaticCue.BUY -> "BUY"
            GrimSomaticCue.NEGOTIATE -> "NEGOTIATE"
            else -> "PASS"
        }
        val hud = "$verdict · ${money(profit)} (${formatDecimal(roiPct)}% ROI)"
        val text = "$verdict · sell ${money(sell)} - fees ${money(feeDollars)} (${formatDecimal(feePct)}%) - ship ${money(ship)} = net ${money(netPayout)} · profit ${money(profit)} (${formatDecimal(marginPct)}% margin, ${formatDecimal(roiPct)}% ROI) · break-even ${money(breakEven)}"
        GrimSomaticBridge.publish("margin", cue, "B/E ${money(breakEven)}", hud, text)
        return text
    }

    private fun parseDurationMs(raw: String): Long? {
        val token = raw.trim()
        durationMmSs.matchEntire(token)?.let { m ->
            val mins = m.groupValues[1].toLongOrNull() ?: return null
            val secs = m.groupValues[2].toLongOrNull() ?: return null
            val ms = (mins * 60L + secs) * 1000L
            return ms.takeIf { it in 1_000L..MAX_TIMER_MS }
        }
        durationParts.matchEntire(token)?.let { m ->
            val hStr = m.groupValues[1]
            val mStr = m.groupValues[2]
            val sStr = m.groupValues[3]
            if (hStr.isEmpty() && mStr.isEmpty() && sStr.isEmpty()) return null
            val h = hStr.toLongOrNull() ?: 0L
            val min = mStr.toLongOrNull() ?: 0L
            val sec = sStr.toLongOrNull() ?: 0L
            val totalSec = h * 3600L + min * 60L + sec
            if (totalSec <= 0L) return null
            val ms = totalSec * 1000L
            return ms.takeIf { it in 1_000L..MAX_TIMER_MS }
        }
        return null
    }

    private fun formatDuration(ms: Long): String {
        val totalSec = (ms / 1000L).coerceAtLeast(0L)
        val h = totalSec / 3600L
        val m = (totalSec % 3600L) / 60L
        val s = totalSec % 60L
        return when {
            h > 0 -> String.format(Locale.ROOT, "%dh %02dm %02ds", h, m, s)
            m > 0 -> String.format(Locale.ROOT, "%dm %02ds", m, s)
            else -> "${s}s"
        }
    }

    @Synchronized
    private fun runTimer(args: String): String {
        val trimmed = args.trim()
        val sub = trimmed.substringBefore(' ').lowercase(Locale.ROOT)
        val rest = trimmed.substringAfter(' ', "").trim()
        val now = clockMs()
        return when (sub) {
            "start" -> {
                val durToken = rest.substringBefore(' ')
                val durMs = parseDurationMs(durToken) ?: return TIMER_USAGE
                val label = rest.substringAfter(' ', "").trim().take(48).ifEmpty { "Lot timer" }
                timerLabel = label
                timerStartMs = now
                timerDurationMs = durMs
                timerActive = true
                timerLaps.clear()
                "Timer started: $label (${formatDuration(durMs)})."
            }
            "lap" -> {
                if (!timerActive) return "No active timer. Start one with /timer start 90s Lot 42."
                if (timerLaps.size >= MAX_LAPS) return "Lap limit ($MAX_LAPS) reached. Use /timer clear to reset."
                val elapsed = (now - timerStartMs).coerceAtLeast(0L)
                val prev = timerLaps.lastOrNull()?.elapsedMs ?: 0L
                val delta = (elapsed - prev).coerceAtLeast(0L)
                val note = rest.take(40).ifEmpty { "Split ${timerLaps.size + 1}" }
                val lap = TimerLap(timerLaps.size + 1, note, elapsed, delta)
                timerLaps += lap
                "Lap #${lap.index} ($note): +${formatDuration(delta)} (${formatDuration(elapsed)} elapsed)."
            }
            "", "status" -> {
                if (!timerActive) return "Timer: IDLE. $TIMER_USAGE"
                val elapsed = (now - timerStartMs).coerceAtLeast(0L)
                val remaining = timerDurationMs - elapsed
                val stateLine = if (remaining > 0L) {
                    "Timer ACTIVE · $timerLabel: ${formatDuration(remaining)} left (${formatDuration(elapsed)} elapsed of ${formatDuration(timerDurationMs)})."
                } else {
                    "Timer EXPIRED · $timerLabel: ${formatDuration(-remaining)} ago (${formatDuration(timerDurationMs)} total)."
                }
                if (timerLaps.isEmpty()) return stateLine
                val lapsText = timerLaps.joinToString(" | ") { "#${it.index} ${it.note} (+${formatDuration(it.deltaMs)})" }
                "$stateLine Laps: $lapsText"
            }
            "clear", "stop" -> {
                timerActive = false
                timerLabel = ""
                timerLaps.clear()
                "Timer cleared."
            }
            else -> TIMER_USAGE
        }
    }

    private fun runManifest(args: String): String {
        if (args.isBlank() || args.length > 1_200) return MANIFEST_USAGE
        val pipe = args.indexOf('|')
        val lineSection = (if (pipe >= 0) args.substring(0, pipe) else args).trim()
        val metaSection = if (pipe >= 0) args.substring(pipe + 1).trim() else ""
        val kv = if (metaSection.isNotEmpty()) parseKv(metaSection.split(whitespaceRegex).filter { it.isNotEmpty() }) else emptyMap()
        val ask = kv["ask"]?.let { parsePositiveDecimal(it, stripDollar = true) }
        val feePct = kv["fees"]?.let { parsePositiveDecimal(it, stripPercent = true) } ?: BigDecimal("13")
        if (feePct >= BigDecimal("100")) return "Fee percentage must be less than 100%."

        val rawLines = lineSection.split(';').map { it.trim() }.filter { it.isNotEmpty() }
        if (rawLines.isEmpty() || rawLines.size > MAX_MANIFEST_LINES) return MANIFEST_USAGE

        var grossTotal = BigDecimal.ZERO
        var maxLineGross = BigDecimal.ZERO
        var maxLineTitle = ""
        var totalUnits = 0

        for (rawLine in rawLines) {
            val match = manifestLineRegex.matchEntire(rawLine) ?: return MANIFEST_USAGE
            val qty = match.groupValues[1].toIntOrNull() ?: 1
            if (qty !in 1..1_000) return MANIFEST_USAGE
            val title = match.groupValues[2].trim().take(48)
            val unitPrice = parsePositiveDecimal(match.groupValues[3], stripDollar = true) ?: return MANIFEST_USAGE
            val lineGross = unitPrice.multiply(BigDecimal(qty))
            grossTotal += lineGross
            totalUnits += qty
            if (lineGross > maxLineGross) {
                maxLineGross = lineGross
                maxLineTitle = title
            }
        }
        if (grossTotal.signum() <= 0) return MANIFEST_USAGE

        val feeDollars = (grossTotal * feePct.movePointLeft(2)).setScale(2, RoundingMode.HALF_UP)
        val netTotal = (grossTotal - feeDollars).setScale(2, RoundingMode.HALF_UP)
        val lotCeiling = (netTotal * BigDecimal("0.70")).setScale(2, RoundingMode.HALF_UP)
        val topShare = maxLineGross.multiply(BigDecimal("100")).divide(grossTotal, 1, RoundingMode.HALF_UP)
        val concentrated = rawLines.size >= 2 && topShare > BigDecimal("60")

        val (cue, verdict) = when {
            ask != null && ask > netTotal -> GrimSomaticCue.PASS to "PASS AT ${money(ask)}"
            concentrated -> GrimSomaticCue.CAUTION to "CONCENTRATION WARNING"
            ask != null && ask <= lotCeiling -> GrimSomaticCue.BUY to "BUY AT ${money(ask)}"
            ask != null -> GrimSomaticCue.NEGOTIATE to "NEGOTIATE AT ${money(ask)}"
            else -> GrimSomaticCue.NEGOTIATE to "LIMIT ${money(lotCeiling)}"
        }
        val warningSuffix = if (concentrated) {
            " · CONCENTRATION WARNING: $maxLineTitle is ${formatDecimal(topShare)}% of gross"
        } else {
            " · top line $maxLineTitle (${formatDecimal(topShare)}%)"
        }
        val text = "$verdict · Manifest (${rawLines.size} lines, $totalUnits units) · gross ${money(grossTotal)} · net ${money(netTotal)} (${formatDecimal(feePct)}% fees) · buy <= ${money(lotCeiling)}$warningSuffix"
        val hud = if (concentrated) "CAUTION ${formatDecimal(topShare)}% TOP" else "$verdict <= ${money(lotCeiling)}"
        GrimSomaticBridge.publish("manifest", cue, "LIMIT ${money(lotCeiling)}", hud, text)
        return text
    }
}
