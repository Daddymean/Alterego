package com.example.data.grim

import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Locale
import kotlin.math.floor

// Deterministic local arithmetic (GRIM-03): exact commands run in code with
// zero model calls, so a corrected premium or fee never waits on inference
// and never gets reconstructed from a prior generated answer. Results are
// transient like /count: nothing is saved to chat or memory.

private const val CALC_USAGE =
    "Use /calc with numbers and + - * / ( ), for example /calc 120 - 18 - 12. " +
        "A trailing % means percent: /calc 120 * 15%."
private const val BID_USAGE =
    "Use /bid sell=120 premium=25 with optional fees= ship= profit= ask=, " +
        "for example /bid sell=120 fees=18 ship=12 profit=30 premium=25 ask=50. " +
        "sell and premium are required; nothing is guessed."

private const val MAX_EXPRESSION_CHARS = 200
private const val MAX_DEPTH = 32

/**
 * Returns the local result for /calc and /bid, or null when [input] is some
 * other command so existing dispatch (memory, /review, model) is unchanged.
 */
internal fun grimLocalCommand(input: String): String? {
    val text = input.trim()
    val command = text.substringBefore(' ').lowercase(Locale.ROOT)
    val args = text.substringAfter(' ', "").trim()
    return when (command) {
        "/calc" -> calcResult(args)
        "/bid" -> bidResult(args)
        else -> null
    }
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
    // Decimal, not Double: money boundaries must be exact. With doubles,
    // 33 / 1.1 is 29.999... and floors to a $29 limit when a $30 bid plus
    // its 10% premium fits a $33 budget exactly.
    val fields = mutableMapOf<String, BigDecimal>()
    for (token in args.split(Regex("\\s+")).filter { it.isNotEmpty() }) {
        val key = token.substringBefore('=', "").lowercase(Locale.ROOT)
        val raw = token.substringAfter('=', "")
        val value = raw.removePrefix("$").removeSuffix("%").replace(",", "")
            .toBigDecimalOrNull()
        // Bound scale and precision before any arithmetic: scientific-notation
        // extremes like 1e-2147483647 parse fine but throw ArithmeticException
        // in movePointLeft, and this runs in a button callback with no handler.
        if (key !in setOf("sell", "fees", "ship", "profit", "premium", "ask") ||
            value == null || value.signum() < 0 ||
            value.precision() > 18 || value.scale() !in -18..18 ||
            fields.put(key, value) != null
        ) return BID_USAGE
    }
    val sell = fields["sell"] ?: return BID_USAGE
    val premium = fields["premium"] ?: return BID_USAGE
    val fees = fields["fees"] ?: BigDecimal.ZERO
    val ship = fields["ship"] ?: BigDecimal.ZERO
    val profit = fields["profit"] ?: BigDecimal.ZERO
    val ask = fields["ask"]

    // Whole-dollar ceiling: the most that can be bid while the hammer price
    // plus buyer's premium still fits the budget left after fixed costs.
    // Arithmetic failures are invalid input, never a crash in the UI.
    return try {
        val budget = sell - fees - ship - profit
        val premiumFactor = BigDecimal.ONE + premium.movePointLeft(2)
        val ceiling = if (budget.signum() < 0) BigDecimal.ONE.negate()
            else budget.divide(premiumFactor, 0, RoundingMode.FLOOR)
        val inputs = "sell ${money(sell)} · fees ${money(fees)} · ship ${money(ship)} · " +
            "profit ${money(profit)} · premium ${formatNumber(premium.toDouble())}%"
        if (ceiling.signum() < 0) {
            "PASS · no bid fits. $inputs leaves ${money(budget)} before premium."
        } else {
            val limit = "LIMIT ${money(ceiling)} · $inputs"
            if (ask == null) limit else {
                val projected = sell - fees - ship - ask * premiumFactor
                val verdict = if (ask <= ceiling) "BUY" else "PASS"
                "$verdict AT ${money(ask)} · $limit · projected profit ${money(projected)}"
            }
        }
    } catch (_: ArithmeticException) {
        BID_USAGE
    }
}

private fun money(value: BigDecimal): String = money(value.toDouble())
private fun money(value: Double): String =
    if (value == floor(value) && kotlin.math.abs(value) < 1e15) {
        "$" + String.format(Locale.US, "%,.0f", value)
    } else {
        "$" + String.format(Locale.US, "%,.2f", value)
    }

private fun formatNumber(value: Double): String = when {
    value == 0.0 -> "0"
    value == floor(value) && kotlin.math.abs(value) < 1e15 ->
        String.format(Locale.US, "%,.0f", value)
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
