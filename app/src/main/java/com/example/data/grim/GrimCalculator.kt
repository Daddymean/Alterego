package com.example.data.grim

import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Locale
import kotlin.math.floor

// Deterministic local arithmetic (GRIM-03): exact commands run in code with
// zero model calls, so a corrected premium or fee never waits on inference
// and never gets reconstructed from a prior generated answer. /bid answers
// are recorded with their inputs for the session (GRIM-02, GrimBidRecord.kt)
// so a correction supersedes the old ceiling; nothing is saved to chat,
// memory, or durable storage.

private const val CALC_USAGE =
    "Use /calc with numbers and + - * / ( ), for example /calc 120 - 18 - 12. " +
        "A trailing % means percent: /calc 120 * 15%."
internal const val BID_USAGE =
    "Use /bid sell=120 premium=25 with optional fees= ship= profit= ask=, " +
        "for example /bid sell=120 fees=18 ship=12 profit=30 premium=25 ask=50. " +
        "sell and premium are required. Use dollar amounts except for premium (a percentage). " +
        "Purchase tax is not calculated separately. " +
        "Correct the current record with /bid correct premium=25; see it with /bid current."

private const val MAX_EXPRESSION_CHARS = 200
private const val MAX_BID_CHARS = 500
private const val MAX_DEPTH = 32

/**
 * Returns the local result for /calc and /bid, or null when [input] is some
 * other command so existing dispatch (memory, /review, model) is unchanged.
 */
internal fun grimLocalCommand(input: String): String? {
    val text = input.trim()
    // Any whitespace separates command from args, not just a plain space:
    // a tab after /calc must not fall through to the model.
    val split = text.indexOfFirst { it.isWhitespace() }
    val command = (if (split < 0) text else text.substring(0, split)).lowercase(Locale.ROOT)
    val args = if (split < 0) "" else text.substring(split + 1).trim()
    return when (command) {
        "/calc" -> calcResult(args)
        "/bid" -> bidResult(args)
        "/melt", "/comp", "/convert", "/draft" -> GrimFieldSourcing.execute(command, args)
        "/soul" -> GrimSovereignSoul.session.executeCommand(args)
        "/voice" -> GrimVoiceNoteStructurer.executeCommand(args)
        "/mesh" -> GrimLanMeshRouter.session.executeCommand(args)
        "/watch" -> com.example.data.companion.GrimWatchBridgeCoordinator.session.executeCommand(args)
        "/margin", "/timer", "/manifest" -> GrimOneBoxTools.execute(command, args)
        "/mcp" -> GrimLoopbackMcpServer.session.executeCommand(args)
        else -> null
    }
}

internal fun publishBidSomatic(record: BidRecord, superseded: Boolean) {
    val ask = record.inputs.ask
    val cue = when {
        record.ceiling.signum() < 0 -> GrimSomaticCue.PASS
        ask != null && ask <= record.ceiling -> GrimSomaticCue.BUY
        ask != null && ask > record.ceiling -> GrimSomaticCue.PASS
        else -> GrimSomaticCue.NEGOTIATE
    }
    val hud = when {
        record.ceiling.signum() < 0 -> "PASS (NO BID)"
        ask != null && ask <= record.ceiling -> "BUY AT ${money(ask)} · LIMIT ${money(record.ceiling)}"
        ask != null -> "PASS AT ${money(ask)} · LIMIT ${money(record.ceiling)}"
        else -> "LIMIT ${money(record.ceiling)}"
    }
    GrimSomaticBridge.publish(
        source = "bid",
        cue = cue,
        ceilingLabel = record.ceilingLabel,
        hudLabel = hud,
        summary = renderBidRecord(record, null),
        supersedePrevious = superseded,
    )
}

private fun calcResult(args: String): String {
    if (args.isEmpty() || args.length > MAX_EXPRESSION_CHARS) return CALC_USAGE
    val value = try {
        ExpressionParser(args).parse()
    } catch (_: IllegalArgumentException) {
        return CALC_USAGE
    }
    if (!value.isFinite()) return "That result is not a finite number. Check for division by zero."
    return "${args.trim()} = ${formatNumber(value)}"
}

private fun bidResult(args: String): String {
    // Length cap first: a pasted megabyte of digits otherwise spends
    // seconds inside BigDecimal parsing on the UI thread. The longest
    // legitimate /bid line is well under this.
    if (args.length > MAX_BID_CHARS) return BID_USAGE
    if (args.equals("current", ignoreCase = true)) return bidCurrentResult()
    val correcting = args.equals("correct", ignoreCase = true) ||
        args.startsWith("correct ", ignoreCase = true) ||
        args.startsWith("correct\t", ignoreCase = true)
    val fieldArgs = if (correcting) args.substring("correct".length).trim() else args
    // Decimal, not Double: money boundaries must be exact. With doubles,
    // 33 / 1.1 is 29.999... and floors to a $29 limit when a $30 bid plus
    // its 10% premium fits a $33 budget exactly.
    val fields = mutableMapOf<String, BigDecimal>()
    for (token in fieldArgs.split(Regex("\\s+")).filter { it.isNotEmpty() }) {
        val key = token.substringBefore('=', "").lowercase(Locale.ROOT)
        val raw = token.substringAfter('=', "")
        val amount = if (key == "premium") raw.removeSuffix("%") else raw.removePrefix("$")
        if ('$' in amount || '%' in amount) return BID_USAGE
        val value = amount.replace(",", "").toBigDecimalOrNull()
        // Bound scale and precision before any arithmetic: scientific-notation
        // extremes like 1e-2147483647 parse fine but throw ArithmeticException
        // in movePointLeft, and this runs in a button callback with no handler.
        if (key !in setOf("sell", "fees", "ship", "profit", "premium", "ask") ||
            value == null || value.signum() < 0 ||
            value.precision() > 18 || value.scale() !in -18..18 ||
            fields.put(key, value) != null
        ) return BID_USAGE
    }
    if (correcting) return bidCorrectResult(fields)
    val sell = fields["sell"] ?: return BID_USAGE
    val premium = fields["premium"] ?: return BID_USAGE
    val inputs = BidInputs(
        sell = sell,
        fees = fields["fees"] ?: BigDecimal.ZERO,
        ship = fields["ship"] ?: BigDecimal.ZERO,
        profit = fields["profit"] ?: BigDecimal.ZERO,
        premium = premium,
        ask = fields["ask"],
    )
    // GRIM-02: the answer is recorded with its inputs, so a later
    // correction supersedes this ceiling instead of leaving it standing.
    // Arithmetic failures are invalid input, never a crash in the UI.
    return try {
        val prior = grimBidRecords.current()
        val record = grimBidRecords.submit(inputs)
        publishBidSomatic(record, superseded = prior != null && prior.id != record.id)
        renderBidRecord(record, prior)
    } catch (_: ArithmeticException) {
        BID_USAGE
    }
}

// Exact decimal display: routing money through Double misprints large
// values (999,999,999,999,999,999 came out as $1,000,000,000,000,000,000.00).
// Whole dollars print without cents; anything else rounds to cents, and a
// result that rounds to zero never prints as negative zero.
internal fun money(value: BigDecimal): String {
    val rounded = value.setScale(2, RoundingMode.HALF_UP)
    if (rounded.signum() == 0) return "$0" + if (value.stripTrailingZeros().scale() > 0) ".00" else ""
    val sign = if (rounded.signum() < 0) "-$" else "$"
    val magnitude = rounded.abs()
    return sign + if (magnitude.stripTrailingZeros().scale() <= 0) {
        groupDigits(magnitude.toBigInteger().toString())
    } else {
        val plain = magnitude.toPlainString()
        groupDigits(plain.substringBefore('.')) + "." + plain.substringAfter('.')
    }
}

// Exact decimal echo for inputs like the premium: no Double round-trip, so
// 0.00001% and 999,999,999,999,999,999% both print as entered.
internal fun formatDecimal(value: BigDecimal): String {
    val stripped = value.stripTrailingZeros()
    val plain = stripped.toPlainString()
    val sign = if (plain.startsWith("-")) "-" else ""
    val unsigned = plain.removePrefix("-")
    val fraction = unsigned.substringAfter('.', "")
    return sign + groupDigits(unsigned.substringBefore('.')) +
        if (fraction.isEmpty()) "" else ".$fraction"
}

private fun groupDigits(digits: String): String {
    val sb = StringBuilder()
    for ((index, c) in digits.withIndex()) {
        if (index > 0 && (digits.length - index) % 3 == 0) sb.append(',')
        sb.append(c)
    }
    return sb.toString()
}

private fun formatNumber(value: Double): String = when {
    value == 0.0 -> "0"
    value == floor(value) && kotlin.math.abs(value) < 1e15 ->
        String.format(Locale.US, "%,.0f", value)
    // Tiny nonzero results must not display as 0 (or -0): 1/100000 is not 0.
    kotlin.math.abs(value) < 0.00005 ->
        String.format(Locale.US, "%.4e", value)
            .replace(Regex("0+e"), "e").replace(".e", "e")
    else -> String.format(Locale.US, "%,.4f", value).trimEnd('0').trimEnd('.')
}

// Small recursive-descent evaluator. No reflection, no scripting engine, and
// bounded length/depth so a pasted expression cannot stall the UI thread.
private class ExpressionParser(private val text: String) {
    private var pos = 0

    fun parse(): Double {
        val value = expression(0)
        skipSpaces()
        require(pos == text.length) { "trailing input" }
        return value
    }

    private fun expression(depth: Int): Double {
        var value = term(depth)
        while (true) {
            skipSpaces()
            value = when (peek()) {
                '+' -> { pos++; value + term(depth) }
                '-' -> { pos++; value - term(depth) }
                else -> return value
            }
        }
    }

    private fun term(depth: Int): Double {
        var value = factor(depth)
        while (true) {
            skipSpaces()
            value = when (peek()) {
                '*', 'x', '×' -> { pos++; value * factor(depth) }
                '/', '÷' -> { pos++; value / factor(depth) }
                else -> return value
            }
        }
    }

    private fun factor(depth: Int): Double {
        require(depth <= MAX_DEPTH) { "too deep" }
        skipSpaces()
        val value = when (peek()) {
            '-' -> { pos++; -factor(depth + 1) }
            '+' -> { pos++; factor(depth + 1) }
            '(' -> {
                pos++
                val inner = expression(depth + 1)
                skipSpaces()
                require(peek() == ')') { "missing )" }
                pos++
                inner
            }
            else -> number()
        }
        skipSpaces()
        return if (peek() == '%') {
            pos++
            value / 100.0
        } else value
    }

    private fun number(): Double {
        skipSpaces()
        if (peek() == '$') pos++
        val start = pos
        var digits = 0
        var dot = false
        while (pos < text.length) {
            val c = text[pos]
            when {
                c.isDigit() -> { digits++; pos++ }
                c == ',' -> pos++
                c == '.' && !dot -> { dot = true; pos++ }
                else -> break
            }
        }
        require(digits > 0) { "expected a number" }
        return text.substring(start, pos).replace(",", "").toDouble()
    }

    private fun peek(): Char? = text.getOrNull(pos)

    private fun skipSpaces() {
        while (pos < text.length && text[pos].isWhitespace()) pos++
    }
}
