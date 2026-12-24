package com.example.data.grim

import java.math.BigDecimal
import java.math.RoundingMode

// GRIM-02 (Field Roadmap R2, section 02): keep a small record of the inputs
// behind each /bid answer, so one correction travels. A corrected input
// supersedes the prior record: the old ceiling is retired everywhere the
// record is surfaced, and a delayed result carrying old inputs or an old
// calculation version is rejected instead of displayed. This is the
// phone-side truth GHOST's wrist trials will later measure delivery of;
// without it, the watch would reliably deliver a possibly stale number.
//
// Session-scoped and in-memory only. Durable records wait on the PRIV
// recovery proof (roadmap section 03): no storage, encryption, backup, or
// migration changes ride along with this slice. Records therefore do not
// survive process death, and the output says so where it matters.

/** Bump when the ceiling math changes; stale results from older math die. */
internal const val BID_CALCULATION_VERSION = 1

/** Bounded history: enough to audit a correction chain, never unbounded. */
internal const val MAX_BID_RECORDS = 20

/**
 * The inputs behind one /bid answer. Units are part of the record, not
 * implied by position: sell/fees/ship/profit/ask are dollars, premium is
 * percent. A missing required value is asked for by the parser; nothing
 * here is ever reconstructed from a prior answer.
 */
internal data class BidInputs(
    val sell: BigDecimal,
    val fees: BigDecimal,
    val ship: BigDecimal,
    val profit: BigDecimal,
    val premium: BigDecimal,
    val ask: BigDecimal?,
) {
    /** Same lot, different answer: the shape of a correction. */
    fun sameLotAs(other: BidInputs): Boolean =
        sell.compareTo(other.sell) == 0 && fees.compareTo(other.fees) == 0 &&
            ship.compareTo(other.ship) == 0 && profit.compareTo(other.profit) == 0

    fun sameValuesAs(other: BidInputs): Boolean =
        sameLotAs(other) && premium.compareTo(other.premium) == 0 &&
            (ask == null && other.ask == null ||
                ask != null && other.ask != null && ask.compareTo(other.ask) == 0)

    fun withField(field: String, value: BigDecimal): BidInputs = when (field) {
        "sell" -> copy(sell = value)
        "fees" -> copy(fees = value)
        "ship" -> copy(ship = value)
        "profit" -> copy(profit = value)
        "premium" -> copy(premium = value)
        "ask" -> copy(ask = value)
        else -> this
    }

    fun fieldValue(field: String): BigDecimal? = when (field) {
        "sell" -> sell
        "fees" -> fees
        "ship" -> ship
        "profit" -> profit
        "premium" -> premium
        "ask" -> ask
        else -> null
    }
}

internal enum class BidRecordStatus { CURRENT, SUPERSEDED }

/**
 * One recorded answer: inputs, units (see [BidInputs]), the corrections
 * that produced it, the record it superseded, and the calculation
 * version. The id is monotonic for the session and never reused, even
 * after old records are evicted, so a delayed result can always be told
 * apart from the current one.
 */
internal data class BidRecord(
    val id: Long,
    val inputs: BidInputs,
    val budget: BigDecimal,
    val ceiling: BigDecimal,
    val calculationVersion: Int,
    val supersedesId: Long?,
    val corrections: List<String>,
    val status: BidRecordStatus,
) {
    val ceilingLabel: String
        get() = if (ceiling.signum() < 0) "PASS (no bid fits)" else "LIMIT ${money(ceiling)}"
}

internal class BidRecordStore {
    private val records = mutableListOf<BidRecord>()
    private var nextId = 1L

    @Synchronized
    fun current(): BidRecord? = records.lastOrNull { it.status == BidRecordStatus.CURRENT }

    @Synchronized
    fun history(): List<BidRecord> = records.toList()

    /**
     * Records a freshly computed answer. An identical retry returns the
     * current record unchanged (no duplicate version); anything else
     * supersedes the previous current record, which stays in history
     * marked SUPERSEDED rather than being deleted or silently rewritten.
     */
    @Synchronized
    fun submit(inputs: BidInputs, corrections: List<String> = emptyList()): BidRecord {
        val prior = current()
        if (prior != null && corrections.isEmpty() && prior.inputs.sameValuesAs(inputs)) {
            return prior
        }
        val budget = inputs.sell - inputs.fees - inputs.ship - inputs.profit
        val premiumFactor = BigDecimal.ONE + inputs.premium.movePointLeft(2)
        val ceiling = if (budget.signum() < 0) BigDecimal.ONE.negate()
            else budget.divide(premiumFactor, 0, RoundingMode.FLOOR)
        if (prior != null) {
            val index = records.indexOf(prior)
            records[index] = prior.copy(status = BidRecordStatus.SUPERSEDED)
        }
        val record = BidRecord(
            id = nextId++,
            inputs = inputs,
            budget = budget,
            ceiling = ceiling,
            calculationVersion = BID_CALCULATION_VERSION,
            supersedesId = prior?.id,
            corrections = corrections,
            status = BidRecordStatus.CURRENT,
        )
        records += record
        while (records.size > MAX_BID_RECORDS) records.removeAt(0)
        return record
    }

    /**
     * The stale-result gate: a delayed answer (from the model, a queued
     * watch reply, a retry) is accepted only if it names the current
     * record, the current calculation version, and exactly the current
     * inputs. Anything else is retired history and must not be displayed
     * as the answer.
     */
    @Synchronized
    fun acceptResult(recordId: Long, calculationVersion: Int, inputs: BidInputs): Boolean {
        val current = current() ?: return false
        return recordId == current.id &&
            calculationVersion == current.calculationVersion &&
            inputs.sameValuesAs(current.inputs)
    }

    @Synchronized
    fun resetForTest() {
        records.clear()
        nextId = 1L
    }
}

/** The session store behind /bid. In-memory only; see file header. */
internal val grimBidRecords = BidRecordStore()

internal fun grimResetBidRecordsForTest() = grimBidRecords.resetForTest()

/** Stale-result gate for delayed answers; see [BidRecordStore.acceptResult]. */
internal fun grimAcceptBidResult(
    recordId: Long,
    calculationVersion: Int,
    inputs: BidInputs,
): Boolean = grimBidRecords.acceptResult(recordId, calculationVersion, inputs)

private fun inputsLabel(inputs: BidInputs): String =
    "sell ${money(inputs.sell)} · fees ${money(inputs.fees)} · ship ${money(inputs.ship)} · " +
        "profit ${money(inputs.profit)} · premium ${formatDecimal(inputs.premium)}%"

private fun fieldLabel(field: String, value: BigDecimal?): String = when {
    value == null -> "none"
    field == "premium" -> "${formatDecimal(value)}%"
    else -> money(value)
}

/**
 * Renders a recorded answer. When the record supersedes a same-lot prior
 * answer, the retired ceiling is shown struck through next to what
 * changed, so the correction is visible instead of silently replacing
 * the old number.
 */
internal fun renderBidRecord(record: BidRecord, superseded: BidRecord?): String {
    val inputs = record.inputs
    val base = if (record.ceiling.signum() < 0) {
        "PASS · no bid fits. ${inputsLabel(inputs)} leaves ${money(record.budget)} before premium."
    } else {
        val limit = "LIMIT ${money(record.ceiling)} · ${inputsLabel(inputs)}"
        val ask = inputs.ask
        if (ask == null) limit else {
            val premiumFactor = BigDecimal.ONE + inputs.premium.movePointLeft(2)
            val projected = inputs.sell - inputs.fees - inputs.ship - ask * premiumFactor
            val verdict = if (ask <= record.ceiling) "BUY" else "PASS"
            "$verdict AT ${money(ask)} · $limit · projected profit ${money(projected)}"
        }
    }
    val correctionNote = when {
        record.corrections.isNotEmpty() ->
            " · " + record.corrections.joinToString(", ")
        superseded != null && inputs.sameLotAs(superseded.inputs) &&
            inputs.premium.compareTo(superseded.inputs.premium) != 0 ->
            " · premium corrected ${fieldLabel("premium", superseded.inputs.premium)}" +
                " → ${fieldLabel("premium", inputs.premium)}"
        else -> ""
    }
    val supersededNote = if (superseded != null && superseded.id != record.id &&
        (record.corrections.isNotEmpty() || inputs.sameLotAs(superseded.inputs))
    ) {
        " · superseded ~~${superseded.ceilingLabel}~~ (record #${superseded.id})"
    } else ""
    return "$base$correctionNote$supersededNote · record #${record.id}"
}

/** `/bid current`: the current record, with retired answers struck through. */
internal fun bidCurrentResult(): String {
    val current = grimBidRecords.current()
        ?: return "No /bid record yet this session. Run /bid sell=120 premium=25 first; " +
            "records are session-only until recovery is proven."
    // The full recorded answer, ask and verdict included: the original
    // local result is transient on screen, so this lookup is the only
    // place the recorded decision can be inspected after a correction.
    val lines = mutableListOf(
        "Current record #${current.id} · ${renderBidRecord(current, null)} · " +
            "calc v${current.calculationVersion}"
    )
    val retired = grimBidRecords.history().filter { it.status == BidRecordStatus.SUPERSEDED }
    if (retired.isNotEmpty()) {
        lines += "Superseded: " + retired.joinToString(" · ") {
            val ask = it.inputs.ask?.let { a -> ", ask ${money(a)}" } ?: ""
            "~~${it.ceilingLabel}~~ (record #${it.id}, premium " +
                "${fieldLabel("premium", it.inputs.premium)}$ask)"
        }
    }
    return lines.joinToString("\n")
}

/**
 * `/bid correct premium=25`: apply corrected inputs to the current record
 * and supersede it. With no current record there is nothing to correct,
 * and the missing inputs are asked for rather than reconstructed from a
 * prior generated answer.
 */
internal fun bidCorrectResult(fields: Map<String, BigDecimal>): String {
    val current = grimBidRecords.current()
        ?: return "No current /bid record to correct. Run /bid with sell= and premium= " +
            "first; nothing is reconstructed from a prior answer."
    if (fields.isEmpty()) {
        return "Correct what? Give a field and value, for example /bid correct premium=25."
    }
    var updated = current.inputs
    val corrections = mutableListOf<String>()
    for ((field, value) in fields) {
        val before = updated.fieldValue(field)
        if (before == null || before.compareTo(value) != 0) {
            corrections += "$field corrected ${fieldLabel(field, before)} → " +
                fieldLabel(field, value)
        }
        updated = updated.withField(field, value)
    }
    if (corrections.isEmpty()) {
        return "Nothing changed: ${inputsLabel(current.inputs)} · " +
            "${current.ceilingLabel} · record #${current.id} unchanged"
    }
    return try {
        val record = grimBidRecords.submit(updated, corrections)
        publishBidSomatic(record, superseded = true)
        renderBidRecord(record, current)
    } catch (_: ArithmeticException) {
        BID_USAGE
    }
}
