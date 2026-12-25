package com.example.data.grim

import android.os.Build
import androidx.annotation.RequiresApi
import java.io.File
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.util.Arrays
import java.util.Locale
import javax.crypto.SecretKey
import org.json.JSONArray
import org.json.JSONObject

// Unified offline field-sourcing suite:
// - /melt: exact troy-weight precious metal melt math (inspired by Daddymean/Gold-calc)
// - /comp: encrypted offline comp catalog & deal-grading engine (inspired by nirholas/x402-shop-scout)
// - /convert: deterministic local unit converter (weight, length, temperature)
// - /draft: encrypted offline sourcing draft queue for confirmed wrist/phone verdicts
// - GrimSomaticBridge: live signal bus feeding the watch somatic HUD on every verdict/correction

internal const val GRIM_FIELD_CATALOG_FILE = "grim_field_sourcing.grimcat"
private const val CAT_MAGIC = "GRIMCAT1"
private val CAT_MAGIC_BYTES = CAT_MAGIC.toByteArray(Charsets.US_ASCII)
private const val CAT_VERSION: Byte = 1
private val CAT_AAD = "$CAT_MAGIC\u0000$CAT_VERSION\u0000grim_field_sourcing".toByteArray(Charsets.UTF_8)
private const val MAX_CAT_SEALED_BYTES = 1024 * 1024

private val MATH_CTX = MathContext(18, RoundingMode.HALF_UP)
private val TROY_OUNCE_GRAMS = BigDecimal("31.1034768")
private val DWT_GRAMS = TROY_OUNCE_GRAMS.divide(BigDecimal("20"), MATH_CTX)
private val AV_OUNCE_GRAMS = BigDecimal("28.349523125")
private val GRAIN_GRAMS = BigDecimal("0.06479891")
private val KG_GRAMS = BigDecimal("1000")
private val LB_GRAMS = BigDecimal("453.59237")
private val MM_PER_INCH = BigDecimal("25.4")

internal enum class GrimSomaticCue { BUY, NEGOTIATE, PASS, CAUTION }

internal data class GrimSourcingSignal(
    val signalId: Long,
    val source: String,
    val cue: GrimSomaticCue,
    val ceilingLabel: String,
    val hudLabel: String,
    val summary: String,
    val supersededSignalId: Long? = null,
)

internal object GrimSomaticBridge {
    private var nextSignalId = 1L
    private var latestSignal: GrimSourcingSignal? = null
    private val listeners = LinkedHashSet<(GrimSourcingSignal) -> Unit>()

    @Synchronized
    fun latest(): GrimSourcingSignal? = latestSignal

    @Synchronized
    fun subscribe(listener: (GrimSourcingSignal) -> Unit) {
        listeners.add(listener)
    }

    @Synchronized
    fun unsubscribe(listener: (GrimSourcingSignal) -> Unit) {
        listeners.remove(listener)
    }

    fun publish(
        source: String,
        cue: GrimSomaticCue,
        ceilingLabel: String,
        hudLabel: String,
        summary: String,
        supersedePrevious: Boolean = false,
    ): GrimSourcingSignal {
        val (signal, snapshot) = synchronized(this) {
            val superseded = if (supersedePrevious) latestSignal?.signalId else null
            val created = GrimSourcingSignal(
                signalId = nextSignalId++,
                source = source,
                cue = cue,
                ceilingLabel = ceilingLabel,
                hudLabel = hudLabel.take(48),
                summary = summary,
                supersededSignalId = superseded,
            )
            latestSignal = created
            created to listeners.toList()
        }
        for (listener in snapshot) {
            try {
                listener(signal)
            } catch (_: Exception) {
                // Bridge callbacks must never break deterministic local calculations.
            }
        }
        return signal
    }

    @Synchronized
    fun resetForTest() {
        nextSignalId = 1L
        latestSignal = null
        listeners.clear()
    }
}

internal enum class GrimMetal(val symbol: String, val short: String, val label: String) {
    XAU("XAU", "Au", "Gold"),
    XAG("XAG", "Ag", "Silver"),
    XPT("XPT", "Pt", "Platinum"),
    XPD("XPD", "Pd", "Palladium"),
}

internal data class GrimPurityDef(
    val id: String,
    val metal: GrimMetal,
    val label: String,
    val fineness: BigDecimal,
    val nominal: Boolean = false,
    val note: String? = null,
)

internal data class GrimCompRecord(
    val id: Long,
    val title: String,
    val soldPrice: BigDecimal,
    val lowPrice: BigDecimal,
    val highPrice: BigDecimal,
    val feePercent: BigDecimal,
    val shipping: BigDecimal,
    val condition: String,
)

internal data class GrimDraftRecord(
    val id: Long,
    val source: String,
    val cue: GrimSomaticCue,
    val ceilingLabel: String,
    val summary: String,
    val note: String,
    val timestampMs: Long,
)

internal data class GrimFieldCatalogState(
    val comps: List<GrimCompRecord> = emptyList(),
    val drafts: List<GrimDraftRecord> = emptyList(),
    val nextCompId: Long = 1L,
    val nextDraftId: Long = 1L,
)

internal interface GrimFieldCatalogStore {
    fun load(): GrimFieldCatalogState
    fun save(state: GrimFieldCatalogState)
}

internal class InMemoryGrimFieldCatalogStore : GrimFieldCatalogStore {
    private var state = GrimFieldCatalogState()

    @Synchronized
    override fun load(): GrimFieldCatalogState = state

    @Synchronized
    override fun save(state: GrimFieldCatalogState) {
        this.state = state
    }
}

@RequiresApi(Build.VERSION_CODES.O)
internal class EncryptedFileGrimFieldCatalog(
    private val directory: File,
    private val keyProvider: () -> SecretKey,
    private val writer: GrimDurableWriter = GrimDurableWriter(),
) : GrimFieldCatalogStore {
    private val file = File(directory, GRIM_FIELD_CATALOG_FILE)

    @Synchronized
    override fun load(): GrimFieldCatalogState {
        if (!file.isFile) return GrimFieldCatalogState()
        val plaintext = grimOpenDomain(
            key = keyProvider(),
            magic = CAT_MAGIC_BYTES,
            version = CAT_VERSION,
            aad = CAT_AAD,
            sealed = file.readBytes(),
            maxSealedBytes = MAX_CAT_SEALED_BYTES,
            storeLabel = "Field catalog",
            magicLabel = "a Grim field catalog",
        )
        return try {
            val root = JSONObject(String(plaintext, Charsets.UTF_8))
            val compsArr = root.optJSONArray("comps") ?: JSONArray()
            val comps = buildList(compsArr.length()) {
                for (i in 0 until compsArr.length()) {
                    val o = compsArr.getJSONObject(i)
                    add(
                        GrimCompRecord(
                            id = o.getLong("id"),
                            title = o.getString("title"),
                            soldPrice = BigDecimal(o.getString("sold")),
                            lowPrice = BigDecimal(o.getString("low")),
                            highPrice = BigDecimal(o.getString("high")),
                            feePercent = BigDecimal(o.getString("fees")),
                            shipping = BigDecimal(o.getString("ship")),
                            condition = o.optString("cond", "used"),
                        )
                    )
                }
            }
            val draftsArr = root.optJSONArray("drafts") ?: JSONArray()
            val drafts = buildList(draftsArr.length()) {
                for (i in 0 until draftsArr.length()) {
                    val o = draftsArr.getJSONObject(i)
                    val cue = runCatching { GrimSomaticCue.valueOf(o.getString("cue")) }.getOrDefault(GrimSomaticCue.CAUTION)
                    add(
                        GrimDraftRecord(
                            id = o.getLong("id"),
                            source = o.getString("source"),
                            cue = cue,
                            ceilingLabel = o.getString("ceiling"),
                            summary = o.getString("summary"),
                            note = o.optString("note", ""),
                            timestampMs = o.optLong("ts", 0L),
                        )
                    )
                }
            }
            GrimFieldCatalogState(
                comps = comps,
                drafts = drafts,
                nextCompId = root.optLong("nextCompId", (comps.maxOfOrNull { it.id } ?: 0L) + 1L),
                nextDraftId = root.optLong("nextDraftId", (drafts.maxOfOrNull { it.id } ?: 0L) + 1L),
            )
        } finally {
            Arrays.fill(plaintext, 0)
        }
    }

    @Synchronized
    override fun save(state: GrimFieldCatalogState) {
        val compsArr = JSONArray()
        for (c in state.comps) {
            compsArr.put(
                JSONObject()
                    .put("id", c.id)
                    .put("title", c.title)
                    .put("sold", c.soldPrice.toPlainString())
                    .put("low", c.lowPrice.toPlainString())
                    .put("high", c.highPrice.toPlainString())
                    .put("fees", c.feePercent.toPlainString())
                    .put("ship", c.shipping.toPlainString())
                    .put("cond", c.condition)
            )
        }
        val draftsArr = JSONArray()
        for (d in state.drafts) {
            draftsArr.put(
                JSONObject()
                    .put("id", d.id)
                    .put("source", d.source)
                    .put("cue", d.cue.name)
                    .put("ceiling", d.ceilingLabel)
                    .put("summary", d.summary)
                    .put("note", d.note)
                    .put("ts", d.timestampMs)
            )
        }
        val root = JSONObject()
            .put("nextCompId", state.nextCompId)
            .put("nextDraftId", state.nextDraftId)
            .put("comps", compsArr)
            .put("drafts", draftsArr)
        val plaintext = root.toString().toByteArray(Charsets.UTF_8)
        val sealed = try {
            grimSealDomain(
                key = keyProvider(),
                magic = CAT_MAGIC_BYTES,
                version = CAT_VERSION,
                aad = CAT_AAD,
                plaintext = plaintext,
                maxSealedBytes = MAX_CAT_SEALED_BYTES,
                storeLabel = "Field catalog",
            )
        } finally {
            Arrays.fill(plaintext, 0)
        }
        writer.write(file, sealed)
    }
}

internal object GrimFieldSourcing {
    private const val MELT_USAGE =
        "Use /melt <purity> <weight><unit> spot=2650 payout=80% [ask=450], or /melt lot add <purity> <weight><unit>, /melt lot spot=2650 payout=80%, /melt lot clear."
    private const val COMP_USAGE =
        "Use /comp save <title> | sold=650 [low=480 high=820 fees=13% ship=15 cond=working], or /comp <query> [ask=280]."
    private const val CONVERT_USAGE =
        "Use /convert <value> <from> [to] <to> (weights: g, dwt, ozt, oz, kg, lb, gr; lengths: mm, cm, m, in, ft; temp: c, f, k)."
    private const val DRAFT_USAGE =
        "Use /draft confirm [note], /draft list, or /draft clear."

    private data class LotLine(val purity: GrimPurityDef, val grams: BigDecimal)

    private val purities: Map<String, GrimPurityDef> = buildMap {
        fun karat(k: Int) {
            val id = "${k}k"
            val fine = if (k == 24) BigDecimal("0.9999") else BigDecimal(k).divide(BigDecimal("24"), MATH_CTX)
            put(id, GrimPurityDef(id, GrimMetal.XAU, "${k}K", fine))
        }
        listOf(6, 8, 9, 10, 12, 14, 15, 18, 20, 21, 22, 24).forEach(::karat)
        put(".900", GrimPurityDef(".900", GrimMetal.XAU, ".900 gold", BigDecimal("0.900")))
        put("900au", GrimPurityDef("900au", GrimMetal.XAU, ".900 gold", BigDecimal("0.900")))
        put(
            "gf",
            GrimPurityDef(
                "gf",
                GrimMetal.XAU,
                "Gold-filled",
                BigDecimal("0.025"),
                nominal = true,
                note = "Nominal 2.5% average (1/20 12K bonded over brass); not an assay of any single piece.",
            )
        )
        put(
            "gp",
            GrimPurityDef(
                "gp",
                GrimMetal.XAU,
                "Gold-plated",
                BigDecimal.ZERO,
                nominal = true,
                note = "Plated stock is valued at $0 melt; refiners do not pay for micron plating.",
            )
        )
        put(".350", GrimPurityDef(".350", GrimMetal.XAG, ".350 silver", BigDecimal("0.350")))
        put(".400", GrimPurityDef(".400", GrimMetal.XAG, ".400 silver", BigDecimal("0.400")))
        put(".800", GrimPurityDef(".800", GrimMetal.XAG, ".800 silver", BigDecimal("0.800")))
        put(".900ag", GrimPurityDef(".900ag", GrimMetal.XAG, ".900 silver", BigDecimal("0.900")))
        put(".925", GrimPurityDef(".925", GrimMetal.XAG, ".925 sterling", BigDecimal("0.925")))
        put("sterling", GrimPurityDef("sterling", GrimMetal.XAG, ".925 sterling", BigDecimal("0.925")))
        put(".958", GrimPurityDef(".958", GrimMetal.XAG, ".958 Britannia", BigDecimal("0.958")))
        put(".999ag", GrimPurityDef(".999ag", GrimMetal.XAG, ".999 fine silver", BigDecimal("0.999")))
        put(
            "sf",
            GrimPurityDef(
                "sf",
                GrimMetal.XAG,
                "Silver-filled",
                BigDecimal("0.04625"),
                nominal = true,
                note = "Nominal 4.625% average (1/20 .925 sterling over base metal).",
            )
        )
        put("pt850", GrimPurityDef("pt850", GrimMetal.XPT, ".850 platinum", BigDecimal("0.850")))
        put("pt900", GrimPurityDef("pt900", GrimMetal.XPT, ".900 platinum", BigDecimal("0.900")))
        put("pt950", GrimPurityDef("pt950", GrimMetal.XPT, ".950 platinum", BigDecimal("0.950")))
        put("pt999", GrimPurityDef("pt999", GrimMetal.XPT, ".999 platinum", BigDecimal("0.999")))
        put("pd500", GrimPurityDef("pd500", GrimMetal.XPD, ".500 palladium", BigDecimal("0.500")))
        put("pd950", GrimPurityDef("pd950", GrimMetal.XPD, ".950 palladium", BigDecimal("0.950")))
        put("pd999", GrimPurityDef("pd999", GrimMetal.XPD, ".999 palladium", BigDecimal("0.999")))
    }

    private var catalogStore: GrimFieldCatalogStore = InMemoryGrimFieldCatalogStore()
    private val lotLines = mutableListOf<LotLine>()
    private val weightToken = Regex("""^([0-9]+(?:\.[0-9]+)?)([a-zA-Z]+)$""")
    private val convertRegex = Regex("""^([+-]?[0-9]+(?:\.[0-9]+)?)\s*([a-zA-Z]+)(?:\s+to)?\s+([a-zA-Z]+)$""", RegexOption.IGNORE_CASE)
    private val wordRegex = Regex("""[a-z0-9]+""")

    @Synchronized
    fun attachCatalogStore(store: GrimFieldCatalogStore) {
        catalogStore = store
    }

    @Synchronized
    fun exportCatalogSnapshot(): GrimFieldCatalogState = catalogStore.load()

    @Synchronized
    fun restoreCatalogIfEmpty(state: GrimFieldCatalogState): Boolean {
        val current = catalogStore.load()
        if (current.comps.isNotEmpty() || current.drafts.isNotEmpty()) return false
        catalogStore.save(state)
        return true
    }

    @Synchronized
    fun resetForTest() {
        catalogStore = InMemoryGrimFieldCatalogStore()
        lotLines.clear()
    }

    fun execute(command: String, args: String): String = when (command) {
        "/melt" -> runMelt(args)
        "/comp" -> runComp(args)
        "/convert" -> runConvert(args)
        "/draft" -> runDraft(args)
        else -> ""
    }

    private fun weightToGrams(value: BigDecimal, unitRaw: String): BigDecimal? = when (unitRaw.lowercase(Locale.ROOT)) {
        "g", "gm", "gram", "grams" -> value
        "dwt", "pennyweight" -> value * DWT_GRAMS
        "ozt", "toz", "troy", "troyoz" -> value * TROY_OUNCE_GRAMS
        "oz", "ozav" -> value * AV_OUNCE_GRAMS
        "kg", "kilogram", "kilograms" -> value * KG_GRAMS
        "lb", "lbs" -> value * LB_GRAMS
        "gr", "grain", "grains" -> value * GRAIN_GRAMS
        else -> null
    }

    private fun parsePositiveDecimal(raw: String, stripDollar: Boolean = false, stripPercent: Boolean = false): BigDecimal? {
        var cleaned = raw.replace(",", "")
        if (stripDollar) cleaned = cleaned.removePrefix("$")
        if (stripPercent) cleaned = cleaned.removeSuffix("%")
        if ('$' in cleaned || '%' in cleaned) return null
        val value = cleaned.toBigDecimalOrNull() ?: return null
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

    private fun runMelt(args: String): String {
        if (args.isBlank() || args.length > 300) return MELT_USAGE
        val tokens = args.trim().split(Regex("\\s+"))
        if (tokens[0].equals("lot", ignoreCase = true)) {
            return runMeltLot(tokens.drop(1))
        }
        if (tokens.size < 2) return MELT_USAGE
        val purity = purities[tokens[0].lowercase(Locale.ROOT)] ?: return MELT_USAGE
        val wMatch = weightToken.matchEntire(tokens[1]) ?: return MELT_USAGE
        val weightVal = parsePositiveDecimal(wMatch.groupValues[1]) ?: return MELT_USAGE
        val grams = weightToGrams(weightVal, wMatch.groupValues[2]) ?: return MELT_USAGE
        val kv = parseKv(tokens.drop(2))
        val spot = kv["spot"]?.let { parsePositiveDecimal(it, stripDollar = true) } ?: return MELT_USAGE
        val payoutPct = kv["payout"]?.let { parsePositiveDecimal(it, stripPercent = true) } ?: BigDecimal("80")
        val payoutRate = payoutPct.movePointLeft(2).coerceIn(BigDecimal.ZERO, BigDecimal.ONE)
        val ask = kv["ask"]?.let { parsePositiveDecimal(it, stripDollar = true) }

        val pureGrams = grams * purity.fineness
        val pureTroyOz = pureGrams.divide(TROY_OUNCE_GRAMS, MATH_CTX)
        val meltValue = pureTroyOz * spot
        val payout = meltValue * payoutRate

        val summary = buildString {
            append("${purity.label} (${purity.metal.short}) ${formatDecimal(weightVal)}${wMatch.groupValues[2].lowercase(Locale.ROOT)}")
            append(" · pure ${formatDecimal(pureGrams.setScale(3, RoundingMode.HALF_UP))} g")
            append(" · melt ${money(meltValue)}")
            append(" · payout ${formatDecimal(payoutPct)}% = ${money(payout)}")
            val cue: GrimSomaticCue
            val hudLabel: String
            when {
                purity.fineness.signum() == 0 -> {
                    cue = GrimSomaticCue.PASS
                    hudLabel = "PASS PLATED $0"
                    append(" · PASS (plated)")
                }
                purity.nominal -> {
                    cue = GrimSomaticCue.CAUTION
                    hudLabel = "NOMINAL ${money(payout)}"
                    append(" · CAUTION (${purity.note})")
                }
                ask != null -> {
                    val impliedPct = if (meltValue.signum() > 0) {
                        ask.multiply(BigDecimal("100")).divide(meltValue, 1, RoundingMode.HALF_UP)
                    } else BigDecimal.ZERO
                    if (ask <= payout) {
                        cue = GrimSomaticCue.BUY
                        hudLabel = "BUY ${money(ask)} <= ${money(payout)}"
                        append(" · BUY AT ${money(ask)} (${formatDecimal(impliedPct)}% of melt, margin ${money(meltValue - ask)})")
                    } else if (ask <= meltValue) {
                        cue = GrimSomaticCue.NEGOTIATE
                        hudLabel = "NEG ${money(ask)} / ${money(payout)}"
                        append(" · NEGOTIATE AT ${money(ask)} (${formatDecimal(impliedPct)}% of melt, target <= ${money(payout)})")
                    } else {
                        cue = GrimSomaticCue.PASS
                        hudLabel = "PASS ${money(ask)} > ${money(meltValue)}"
                        append(" · PASS AT ${money(ask)} (above melt ${money(meltValue)})")
                    }
                }
                else -> {
                    cue = GrimSomaticCue.NEGOTIATE
                    hudLabel = "PAY <= ${money(payout)}"
                }
            }
            GrimSomaticBridge.publish("melt", cue, "LIMIT ${money(payout)}", hudLabel, toString())
        }
        return summary
    }

    @Synchronized
    private fun runMeltLot(tokens: List<String>): String {
        if (tokens.isEmpty()) return MELT_USAGE
        return when (tokens[0].lowercase(Locale.ROOT)) {
            "clear" -> {
                lotLines.clear()
                "Melt lot cleared."
            }
            "add" -> {
                if (tokens.size < 3) return MELT_USAGE
                val purity = purities[tokens[1].lowercase(Locale.ROOT)] ?: return MELT_USAGE
                val wMatch = weightToken.matchEntire(tokens[2]) ?: return MELT_USAGE
                val weightVal = parsePositiveDecimal(wMatch.groupValues[1]) ?: return MELT_USAGE
                val grams = weightToGrams(weightVal, wMatch.groupValues[2]) ?: return MELT_USAGE
                lotLines += LotLine(purity, grams)
                val count = lotLines.size
                "Added ${purity.label} ${formatDecimal(weightVal)}${wMatch.groupValues[2].lowercase(Locale.ROOT)} ($count ${if (count == 1) "line" else "lines"} in lot)."
            }
            else -> {
                if (lotLines.isEmpty()) return "Melt lot is empty. Use /melt lot add <purity> <weight><unit>."
                val kv = parseKv(tokens)
                val defaultSpot = kv["spot"]?.let { parsePositiveDecimal(it, stripDollar = true) } ?: return MELT_USAGE
                val payoutPct = kv["payout"]?.let { parsePositiveDecimal(it, stripPercent = true) } ?: BigDecimal("80")
                val payoutRate = payoutPct.movePointLeft(2).coerceIn(BigDecimal.ZERO, BigDecimal.ONE)
                var totalMelt = BigDecimal.ZERO
                val byMetal = linkedMapOf<GrimMetal, BigDecimal>()
                for (line in lotLines) {
                    val pureGrams = line.grams * line.purity.fineness
                    val metalSpot = kv[line.purity.metal.short.lowercase(Locale.ROOT)]
                        ?.let { parsePositiveDecimal(it, stripDollar = true) } ?: defaultSpot
                    val pureOzt = pureGrams.divide(TROY_OUNCE_GRAMS, MATH_CTX)
                    totalMelt += pureOzt * metalSpot
                    byMetal[line.purity.metal] = (byMetal[line.purity.metal] ?: BigDecimal.ZERO) + pureGrams
                }
                val totalPayout = totalMelt * payoutRate
                val metalsLabel = byMetal.entries.joinToString(", ") { (m, g) ->
                    "${m.short} ${formatDecimal(g.setScale(3, RoundingMode.HALF_UP))}g pure"
                }
                val text = "Lot (${lotLines.size} lines: $metalsLabel) · melt ${money(totalMelt)} · payout ${formatDecimal(payoutPct)}% = ${money(totalPayout)} · margin ${money(totalMelt - totalPayout)}"
                GrimSomaticBridge.publish("melt-lot", GrimSomaticCue.NEGOTIATE, "LIMIT ${money(totalPayout)}", "LOT <= ${money(totalPayout)}", text)
                text
            }
        }
    }

    @Synchronized
    private fun runComp(args: String): String {
        if (args.isBlank() || args.length > 400) return COMP_USAGE
        val trimmed = args.trim()
        if (trimmed.equals("export", ignoreCase = true)) {
            return exportCompSnapshot()
        }
        if (trimmed.equals("seed", ignoreCase = true)) {
            return seedFixtures()
        }
        if (trimmed.startsWith("save ", ignoreCase = true)) {
            val rest = trimmed.substring(5).trim()
            val pipe = rest.indexOf('|')
            if (pipe <= 0 || pipe >= rest.lastIndex) return COMP_USAGE
            val title = rest.substring(0, pipe).trim().take(120)
            val kv = parseKv(rest.substring(pipe + 1).trim().split(Regex("\\s+")))
            val sold = kv["sold"]?.let { parsePositiveDecimal(it, stripDollar = true) } ?: return COMP_USAGE
            val low = kv["low"]?.let { parsePositiveDecimal(it, stripDollar = true) } ?: sold
            val high = kv["high"]?.let { parsePositiveDecimal(it, stripDollar = true) } ?: sold
            val fees = kv["fees"]?.let { parsePositiveDecimal(it, stripPercent = true) } ?: BigDecimal("13")
            val ship = kv["ship"]?.let { parsePositiveDecimal(it, stripDollar = true) } ?: BigDecimal.ZERO
            val cond = kv["cond"]?.take(32) ?: "used"
            val current = catalogStore.load()
            val record = GrimCompRecord(current.nextCompId, title, sold, low, high, fees, ship, cond)
            catalogStore.save(
                current.copy(
                    comps = (current.comps + record).takeLast(200),
                    nextCompId = current.nextCompId + 1L,
                )
            )
            return "Saved comp #${record.id}: ${record.title} (sold ${money(sold)}, fees ${formatDecimal(fees)}%, ship ${money(ship)})."
        }

        val tokens = trimmed.split(Regex("\\s+"))
        val kv = parseKv(tokens)
        val ask = kv["ask"]?.let { parsePositiveDecimal(it, stripDollar = true) }
        val queryWords = tokens.filterNot { '=' in it }.flatMap { wordRegex.findAll(it.lowercase(Locale.ROOT)).map { m -> m.value } }.toSet()
        if (queryWords.isEmpty()) return COMP_USAGE

        val comps = catalogStore.load().comps
        if (comps.isEmpty()) return "No offline comps saved yet. Add one with /comp save <title> | sold=650."

        val queryText = queryWords.joinToString(" ")
        val best = comps.map { comp ->
            val docWords = wordRegex.findAll(comp.title.lowercase(Locale.ROOT)).map { it.value }.toSet()
            val overlap = queryWords.count { it in docWords }
            val lexicalScore = overlap.toDouble() / queryWords.size.toDouble()
            val vecScore = GrimFeatureHashVectorizer.similarity(queryText, comp.title).toDouble().coerceAtLeast(0.0)
            val combined = maxOf(lexicalScore, 0.45 * lexicalScore + 0.55 * vecScore)
            Triple(comp, lexicalScore, if (lexicalScore > 0.0 || vecScore >= 0.38) combined else 0.0)
        }.maxByOrNull { it.third }

        if (best == null || best.third <= 0.0) {
            return "No offline comp matched '$queryText'."
        }
        val comp = best.first
        val feeFactor = BigDecimal.ONE - comp.feePercent.movePointLeft(2)
        val net = (comp.soldPrice * feeFactor - comp.shipping).setScale(2, RoundingMode.HALF_UP)
        val buyCeiling = (net * BigDecimal("0.70")).setScale(2, RoundingMode.HALF_UP)

        val base = "${comp.title} (${comp.condition}) · avg sold ${money(comp.soldPrice)} [${money(comp.lowPrice)}–${money(comp.highPrice)}] · net ${money(net)} · buy <= ${money(buyCeiling)}"
        if (ask == null) {
            GrimSomaticBridge.publish("comp", GrimSomaticCue.NEGOTIATE, "LIMIT ${money(buyCeiling)}", "BUY <= ${money(buyCeiling)}", base)
            return base
        }
        val profit = net - ask
        val roi = if (ask.signum() > 0) profit.multiply(BigDecimal("100")).divide(ask, 1, RoundingMode.HALF_UP) else BigDecimal.ZERO
        val (cue, verdict, hud) = when {
            ask <= buyCeiling -> Triple(GrimSomaticCue.BUY, "BUY AT ${money(ask)}", "BUY ${money(ask)} (+${money(profit)})")
            ask <= net -> Triple(GrimSomaticCue.NEGOTIATE, "NEGOTIATE AT ${money(ask)}", "NEG ${money(ask)} (+${money(profit)})")
            else -> Triple(GrimSomaticCue.PASS, "PASS AT ${money(ask)}", "PASS ${money(ask)} (${money(profit)})")
        }
        val line = "$verdict · $base · profit ${money(profit)} (${formatDecimal(roi)}% ROI)"
        GrimSomaticBridge.publish("comp", cue, "LIMIT ${money(buyCeiling)}", hud, line)
        return line
    }

    private fun runConvert(args: String): String {
        if (args.isBlank() || args.length > 200) return CONVERT_USAGE
        val match = convertRegex.matchEntire(args.trim()) ?: return CONVERT_USAGE
        val value = match.groupValues[1].toBigDecimalOrNull() ?: return CONVERT_USAGE
        if (value.precision() > 18 || value.scale() !in -18..18) return CONVERT_USAGE
        val from = match.groupValues[2].lowercase(Locale.ROOT)
        val to = match.groupValues[3].lowercase(Locale.ROOT)

        // Weights
        val fromGrams = weightToGrams(value, from)
        val toGramsUnit = weightToGrams(BigDecimal.ONE, to)
        if (fromGrams != null && toGramsUnit != null) {
            val out = fromGrams.divide(toGramsUnit, 4, RoundingMode.HALF_UP)
            return "${formatDecimal(value)} $from = ${formatDecimal(out)} $to"
        }

        // Lengths
        fun toMm(v: BigDecimal, u: String): BigDecimal? = when (u) {
            "mm" -> v
            "cm" -> v * BigDecimal("10")
            "m" -> v * BigDecimal("1000")
            "in", "inch", "inches" -> v * MM_PER_INCH
            "ft", "foot", "feet" -> v * BigDecimal("304.8")
            else -> null
        }
        val fromMm = toMm(value, from)
        val toMmUnit = toMm(BigDecimal.ONE, to)
        if (fromMm != null && toMmUnit != null) {
            val out = fromMm.divide(toMmUnit, 4, RoundingMode.HALF_UP)
            return "${formatDecimal(value)} $from = ${formatDecimal(out)} $to"
        }

        // Temperatures
        val celsius = when (from) {
            "c" -> value
            "f" -> (value - BigDecimal("32")).multiply(BigDecimal("5")).divide(BigDecimal("9"), MATH_CTX)
            "k" -> value - BigDecimal("273.15")
            else -> null
        }
        val tempOut = if (celsius != null) when (to) {
            "c" -> celsius
            "f" -> celsius.multiply(BigDecimal("9")).divide(BigDecimal("5"), MATH_CTX) + BigDecimal("32")
            "k" -> celsius + BigDecimal("273.15")
            else -> null
        } else null
        if (tempOut != null) {
            return "${formatDecimal(value)} $from = ${formatDecimal(tempOut.setScale(2, RoundingMode.HALF_UP))} $to"
        }
        return CONVERT_USAGE
    }

    @Synchronized
    private fun runDraft(args: String): String {
        val trimmed = args.trim()
        val sub = trimmed.substringBefore(' ').lowercase(Locale.ROOT)
        val rest = trimmed.substringAfter(' ', "").trim()
        return when (sub) {
            "confirm" -> {
                val signal = GrimSomaticBridge.latest()
                    ?: return "No sourcing verdict to draft yet. Run /bid, /melt, or /comp first."
                val current = catalogStore.load()
                val draft = GrimDraftRecord(
                    id = current.nextDraftId,
                    source = signal.source,
                    cue = signal.cue,
                    ceilingLabel = signal.ceilingLabel,
                    summary = signal.summary,
                    note = rest.take(240),
                    timestampMs = System.currentTimeMillis(),
                )
                catalogStore.save(
                    current.copy(
                        drafts = (current.drafts + draft).takeLast(100),
                        nextDraftId = current.nextDraftId + 1L,
                    )
                )
                GrimSovereignSoul.session.append(
                    kind = GrimVerbatimKind.SOURCING_DRAFT,
                    title = "Draft #${draft.id} ${draft.cue.name}",
                    body = "${draft.ceilingLabel} ${draft.summary} ${draft.note}".trim(),
                    tags = listOf("draft", draft.source, draft.cue.name.lowercase(Locale.ROOT)),
                )
                val notePart = if (draft.note.isNotEmpty()) " — ${draft.note}" else ""
                "Draft #${draft.id} saved (${draft.cue.name} · ${draft.ceilingLabel})$notePart."
            }
            "list", "" -> {
                val drafts = catalogStore.load().drafts
                if (drafts.isEmpty()) return "No sourcing drafts queued."
                drafts.joinToString("\n") { d ->
                    val notePart = if (d.note.isNotEmpty()) " · note: ${d.note}" else ""
                    "Draft #${d.id} [${d.cue.name}] ${d.ceilingLabel} (${d.source})$notePart"
                }
            }
            "clear" -> {
                val current = catalogStore.load()
                catalogStore.save(current.copy(drafts = emptyList()))
                "Sourcing drafts cleared."
            }
            else -> DRAFT_USAGE
        }
    }

    private fun exportCompSnapshot(): String {
        val comps = catalogStore.load().comps.takeLast(24)
        val items = JSONArray()
        for (c in comps) {
            val feeFactor = BigDecimal.ONE - c.feePercent.movePointLeft(2)
            val net = (c.soldPrice * feeFactor - c.shipping).setScale(2, RoundingMode.HALF_UP)
            val buyCeiling = (net * BigDecimal("0.70")).setScale(2, RoundingMode.HALF_UP)
            val candidate = JSONObject()
                .put("id", c.id)
                .put("title", c.title.take(48))
                .put("net", net.toPlainString())
                .put("buy_max", buyCeiling.toPlainString())
            // Keep wrist triage export strictly bounded <= 4096 UTF-8 bytes (including sha256 envelope).
            if (items.toString().toByteArray(Charsets.UTF_8).size + candidate.toString().toByteArray(Charsets.UTF_8).size > 3800) {
                break
            }
            items.put(candidate)
        }
        val itemsJson = items.toString()
        val digest = java.security.MessageDigest.getInstance("SHA-256")
            .digest(itemsJson.toByteArray(Charsets.UTF_8))
        val hex = buildString(digest.size * 2) {
            for (b in digest) {
                val v = b.toInt() and 0xFF
                append("0123456789abcdef"[v ushr 4]).append("0123456789abcdef"[v and 0x0F])
            }
        }
        return JSONObject()
            .put("schema", 1)
            .put("count", items.length())
            .put("sha256", hex)
            .put("items", items)
            .toString()
    }

    @Synchronized
    fun seedFixtures(): String {
        val fixtures = listOf(
            Triple("Sony Walkman TPS-L2", Triple("650", "480", "820"), Triple("13", "15", "working")),
            Triple("Seiko 6139-6002 Pogue", Triple("540", "410", "690"), Triple("13", "12", "working")),
            Triple("Nintendo Game Boy DMG-01 CIB", Triple("240", "180", "310"), Triple("13", "14", "complete")),
            Triple("Canon AE-1 Program 50mm f1.4", Triple("195", "145", "250"), Triple("13", "16", "tested")),
            Triple("Leica M3 Double Stroke Body", Triple("1450", "1150", "1780"), Triple("13", "22", "working")),
            Triple("Morgan Silver Dollar 1881-S MS64", Triple("95", "80", "115"), Triple("10", "6", "graded")),
        )
        val current = catalogStore.load()
        val existingTitles = current.comps.map { it.title.lowercase(Locale.ROOT) }.toMutableSet()
        val nextComps = current.comps.toMutableList()
        var nextId = current.nextCompId
        var added = 0
        for ((title, prices, meta) in fixtures) {
            if (!existingTitles.add(title.lowercase(Locale.ROOT))) continue
            nextComps += GrimCompRecord(
                id = nextId++,
                title = title,
                soldPrice = BigDecimal(prices.first),
                lowPrice = BigDecimal(prices.second),
                highPrice = BigDecimal(prices.third),
                feePercent = BigDecimal(meta.first),
                shipping = BigDecimal(meta.second),
                condition = meta.third,
            )
            added++
        }
        val bounded = nextComps.takeLast(200)
        if (added > 0) {
            catalogStore.save(current.copy(comps = bounded, nextCompId = nextId))
        }
        return "Seeded $added offline fixture comp(s) (${bounded.size} total in encrypted catalog)."
    }
}
