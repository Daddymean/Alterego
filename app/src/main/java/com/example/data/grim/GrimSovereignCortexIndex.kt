package com.example.data.grim

import android.database.sqlite.SQLiteDatabase
import java.util.Locale
import kotlin.math.ln
import kotlin.math.sqrt

// Zero-plaintext derived hybrid vector + SQLite ontology graph engine inspired by
// liliang-cn/cortexdb (MIT) and alibaba/zvec (Apache-2.0). Lives exclusively inside
// an in-memory SQLiteDatabase.create(null) instance and RAM FloatArray map so zero
// unencrypted index bytes ever touch disk. Rebuilt deterministically from GRIMSOUL.

internal object GrimFeatureHashVectorizer {
    internal const val DIM: Int = 128
    private val tokenRegex = Regex("""[\p{L}\p{N}]+""")

    private fun mix64(seed: Long): Long {
        var z = seed
        z = (z xor (z ushr 30)) * -0x40a7b892e31b1a47L // 0xbf58476d1ce4e5b9
        z = (z xor (z ushr 27)) * -0x6b2fb644ecceee15L // 0x94d049bb133111eb
        return z xor (z ushr 31)
    }

    private fun fnv1a64(s: String): Long {
        var h = -0x340d631b7bdddcdbL // 0xcbf29ce484222325
        for (i in 0 until s.length) {
            h = h xor s[i].code.toLong()
            h *= 0x100000001b3L
        }
        return mix64(h)
    }

    private fun addCharNgrams(counts: MutableMap<String, Int>, s: String) {
        val padded = "^$s$"
        if (padded.length >= 3) {
            for (i in 0..padded.length - 3) {
                val g = "c3:${padded.substring(i, i + 3)}"
                counts[g] = (counts[g] ?: 0) + 1
            }
        }
        if (padded.length >= 4) {
            for (i in 0..padded.length - 4) {
                val g = "c4:${padded.substring(i, i + 4)}"
                counts[g] = (counts[g] ?: 0) + 1
            }
        }
    }

    fun embed(text: String): FloatArray {
        val vec = FloatArray(DIM)
        val tokens = tokenRegex.findAll(text.lowercase(Locale.ROOT)).map { it.value }.toList()
        if (tokens.isEmpty()) return vec

        val counts = HashMap<String, Int>(tokens.size * 6)
        for (i in tokens.indices) {
            val tok = tokens[i]
            val uni = "w:$tok"
            counts[uni] = (counts[uni] ?: 0) + 1
            addCharNgrams(counts, tok)
            if (i + 1 < tokens.size) {
                val next = tokens[i + 1]
                val bi = "b:${tok}_$next"
                counts[bi] = (counts[bi] ?: 0) + 1
                // Bridge hyphenated/split model numbers (e.g. "TPS-L2" <-> "tpsl2").
                if (tok.length <= 4 && next.length <= 4) {
                    addCharNgrams(counts, tok + next)
                }
            }
        }

        for ((feature, tf) in counts) {
            val weight = (1.0 + ln(tf.toDouble())).toFloat()
            val h = fnv1a64(feature)
            val bucket = ((h ushr 1) and (DIM - 1).toLong()).toInt()
            val sign = if ((h and 1L) == 0L) 1f else -1f
            vec[bucket] += sign * weight
        }

        var sumSq = 0.0
        for (v in vec) sumSq += v.toDouble() * v.toDouble()
        val norm = sqrt(sumSq).toFloat()
        if (norm <= 1e-6f) return FloatArray(DIM)
        val inv = 1f / norm
        for (i in vec.indices) vec[i] *= inv
        return vec
    }

    fun cosine(a: FloatArray, b: FloatArray): Float {
        if (a.size != b.size || a.isEmpty()) return 0f
        var dot = 0f
        for (i in a.indices) dot += a[i] * b[i]
        return dot
    }

    fun similarity(textA: String, textB: String): Float = cosine(embed(textA), embed(textB))
}

internal enum class GrimOntologyPredicate {
    SOLD_FOR,
    ASKING,
    PURITY,
    MENTIONS_ITEM,
    HAS_TAG,
    ACTION_TASK,
}

internal data class GrimOntologyEdge(
    val seq: Long,
    val subject: String,
    val predicate: GrimOntologyPredicate,
    val obj: String,
)

internal class GrimSovereignCortexIndex {
    private val reservedOps = setOf("and", "or", "not", "near")
    private val tokenRegex = Regex("""[\p{L}\p{N}]+""")
    private val soldRegex = Regex("""\bsold(?:\s+(?:for|at))?\s*\$?([0-9]+(?:,[0-9]{3})*(?:\.[0-9]+)?)|\bsold=\$?([0-9]+(?:,[0-9]{3})*(?:\.[0-9]+)?)""", RegexOption.IGNORE_CASE)
    private val askRegex = Regex("""\bask(?:ing)?(?:\s*(?:price\s*)?(?:of|is|at|=))?\s*\$?([0-9]+(?:,[0-9]{3})*(?:\.[0-9]+)?)""", RegexOption.IGNORE_CASE)
    private val purityRegex = Regex("""\b((?:6|8|9|10|12|14|15|18|20|21|22|24)\s*k|sterling|\.925|pt(?:850|900|950|999)|pd(?:500|950|999)|gold[\s-]*filled|silver[\s-]*filled)\b""", RegexOption.IGNORE_CASE)
    private val taskRegex = Regex("""\b(?:todo|to-do|remind\s+me\s+to|follow\s+up\s+on)\s+([^.!?\n]{3,80})""", RegexOption.IGNORE_CASE)
    private val subjectCutRegex = Regex("""\s+(?:sold|ask(?:ing)?|@|:)\b""", RegexOption.IGNORE_CASE)
    private val multiSpaceRegex = Regex("""\s+""")

    private var db: SQLiteDatabase? = null
    private val vectors = HashMap<Long, FloatArray>()

    private fun ensureDb(): SQLiteDatabase {
        db?.let { return it }
        return SQLiteDatabase.create(null).also { created ->
            created.execSQL("CREATE VIRTUAL TABLE IF NOT EXISTS soul_fts USING fts4(seq, kind, title, body, tags);")
            created.execSQL("CREATE TABLE IF NOT EXISTS cortex_edges(seq INTEGER NOT NULL, subject TEXT NOT NULL, predicate TEXT NOT NULL, obj TEXT NOT NULL);")
            created.execSQL("CREATE INDEX IF NOT EXISTS idx_cortex_subj ON cortex_edges(subject);")
            created.execSQL("CREATE INDEX IF NOT EXISTS idx_cortex_obj ON cortex_edges(obj);")
            db = created
        }
    }

    internal fun extractOntologyEdges(record: GrimVerbatimRecord): List<GrimOntologyEdge> {
        val combined = "${record.title}. ${record.body}"
        val rawSubj = record.body.ifBlank { record.title }
            .lineSequence().firstOrNull().orEmpty()
            .let { line ->
                val cut = subjectCutRegex.find(line)
                if (cut != null && cut.range.first >= 2) line.substring(0, cut.range.first) else record.title
            }
            .trim()
            .lowercase(Locale.ROOT)
            .replace(multiSpaceRegex, " ")
            .trimEnd('.', ',', ':', ';', '-')
            .take(40)
        val subject = if (rawSubj.length >= 2) rawSubj else "note_${record.seq}"

        val edges = LinkedHashSet<GrimOntologyEdge>()
        for (tag in record.tags) {
            val t = tag.trim().lowercase(Locale.ROOT)
            if (t.isNotEmpty()) {
                edges += GrimOntologyEdge(record.seq, subject, GrimOntologyPredicate.HAS_TAG, t)
            }
        }
        soldRegex.findAll(combined).forEach { m ->
            val amt = (m.groupValues[1].ifEmpty { m.groupValues[2] }).replace(",", "")
            if (amt.isNotEmpty()) {
                edges += GrimOntologyEdge(record.seq, subject, GrimOntologyPredicate.SOLD_FOR, "$$amt")
            }
        }
        askRegex.findAll(combined).forEach { m ->
            val amt = m.groupValues[1].replace(",", "")
            if (amt.isNotEmpty()) {
                edges += GrimOntologyEdge(record.seq, subject, GrimOntologyPredicate.ASKING, "$$amt")
            }
        }
        purityRegex.findAll(combined).forEach { m ->
            val norm = m.groupValues[1].lowercase(Locale.ROOT).replace(multiSpaceRegex, "")
                .let { if (it == "sterling") ".925" else it }
            edges += GrimOntologyEdge(record.seq, subject, GrimOntologyPredicate.PURITY, norm)
        }
        taskRegex.findAll(combined).forEach { m ->
            val task = m.groupValues[1].trim().lowercase(Locale.ROOT)
            if (task.length >= 3) {
                edges += GrimOntologyEdge(record.seq, subject, GrimOntologyPredicate.ACTION_TASK, task)
            }
        }
        return edges.toList()
    }

    private fun insertLocked(database: SQLiteDatabase, record: GrimVerbatimRecord) {
        val tagText = record.tags.joinToString(" ")
        database.execSQL(
            "INSERT INTO soul_fts(seq, kind, title, body, tags) VALUES (?, ?, ?, ?, ?);",
            arrayOf<Any>(record.seq.toString(), record.kind.name, record.title, record.body, tagText)
        )
        for (edge in extractOntologyEdges(record)) {
            database.execSQL(
                "INSERT INTO cortex_edges(seq, subject, predicate, obj) VALUES (?, ?, ?, ?);",
                arrayOf<Any>(edge.seq, edge.subject, edge.predicate.name, edge.obj)
            )
        }
        vectors[record.seq] = GrimFeatureHashVectorizer.embed("${record.title} ${record.body} $tagText")
    }

    @Synchronized
    fun index(record: GrimVerbatimRecord) {
        insertLocked(ensureDb(), record)
    }

    @Synchronized
    fun rebuild(records: List<GrimVerbatimRecord>) {
        wipe()
        val database = ensureDb()
        database.beginTransaction()
        try {
            for (rec in records) {
                insertLocked(database, rec)
            }
            database.setTransactionSuccessful()
        } finally {
            database.endTransaction()
        }
    }

    @Synchronized
    fun wipe() {
        db?.execSQL("DELETE FROM soul_fts;")
        db?.execSQL("DELETE FROM cortex_edges;")
        vectors.clear()
    }

    private fun tokenize(rawQuery: String): List<String> =
        tokenRegex.findAll(rawQuery.lowercase(Locale.ROOT))
            .map { it.value }
            .filter { it.isNotEmpty() && it !in reservedOps }
            .distinct()
            .take(8)
            .toList()

    private fun runFtsQuery(database: SQLiteDatabase, ftsQuery: String, limit: Int): List<Long> {
        val results = mutableListOf<Long>()
        database.rawQuery(
            "SELECT seq FROM soul_fts WHERE soul_fts MATCH ? LIMIT ?;",
            arrayOf(ftsQuery, limit.toString())
        ).use { cursor ->
            while (cursor.moveToNext()) {
                cursor.getString(0).toLongOrNull()?.let { results += it }
            }
        }
        return results
    }

    @Synchronized
    fun searchLexicalSeqs(rawQuery: String, limit: Int): List<Long> {
        val tokens = tokenize(rawQuery)
        if (tokens.isEmpty()) return emptyList()
        val database = ensureDb()
        val terms = tokens.map { tok -> if (tok.length >= 2) "$tok*" else tok }
        val strictHits = runFtsQuery(database, terms.joinToString(" "), limit)
        if (strictHits.isNotEmpty() || terms.size < 2) return strictHits
        val orHits = runFtsQuery(database, terms.joinToString(" OR "), limit)
        return (strictHits + orHits).distinct().take(limit)
    }

    @Synchronized
    fun searchHybridSeqs(
        rawQuery: String,
        limit: Int = 8,
        minCosine: Float = 0.22f,
    ): List<Pair<Long, Float>> {
        val queryVec = GrimFeatureHashVectorizer.embed(rawQuery)
        val hasVec = queryVec.any { it != 0f }
        if (!hasVec) return emptyList()

        val lexical = try {
            searchLexicalSeqs(rawQuery, limit * 2)
        } catch (_: Exception) {
            emptyList()
        }
        val vecRanked = vectors.entries
            .map { (seq, vec) -> seq to GrimFeatureHashVectorizer.cosine(queryVec, vec) }
            .filter { it.second >= minCosine }
            .sortedByDescending { it.second }
            .take(limit * 2)

        val scores = HashMap<Long, Float>()
        val rrfK = 60f
        lexical.forEachIndexed { idx, seq ->
            scores[seq] = (scores[seq] ?: 0f) + (1f / (rrfK + idx + 1f))
        }
        vecRanked.forEachIndexed { idx, (seq, cos) ->
            scores[seq] = (scores[seq] ?: 0f) + (1f / (rrfK + idx + 1f)) + (cos * 0.005f)
        }
        return scores.entries
            .map { it.key to it.value }
            .sortedWith(compareByDescending<Pair<Long, Float>> { it.second }.thenByDescending { it.first })
            .take(limit)
    }

    @Synchronized
    fun queryGraph(rawEntity: String, limit: Int = 12): List<GrimOntologyEdge> {
        val needle = rawEntity.trim().lowercase(Locale.ROOT)
        if (needle.isEmpty()) return emptyList()
        val database = ensureDb()
        val pattern = "%$needle%"
        val matchedSeqs = LinkedHashSet<Long>()
        val matchedSubjects = LinkedHashSet<String>()
        val edges = LinkedHashSet<GrimOntologyEdge>()

        database.rawQuery(
            "SELECT seq, subject, predicate, obj FROM cortex_edges WHERE subject LIKE ? OR obj LIKE ? ORDER BY seq DESC LIMIT ?;",
            arrayOf(pattern, pattern, limit.toString())
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val pred = runCatching { GrimOntologyPredicate.valueOf(cursor.getString(2)) }.getOrNull() ?: continue
                val edge = GrimOntologyEdge(cursor.getLong(0), cursor.getString(1), pred, cursor.getString(3))
                edges += edge
                matchedSeqs += edge.seq
                matchedSubjects += edge.subject
            }
        }
        // 2-hop expansion: include sibling edges sharing matched subjects.
        for (subj in matchedSubjects.take(4)) {
            if (edges.size >= limit) break
            database.rawQuery(
                "SELECT seq, subject, predicate, obj FROM cortex_edges WHERE subject = ? ORDER BY seq DESC LIMIT ?;",
                arrayOf(subj, limit.toString())
            ).use { cursor ->
                while (cursor.moveToNext() && edges.size < limit) {
                    val pred = runCatching { GrimOntologyPredicate.valueOf(cursor.getString(2)) }.getOrNull() ?: continue
                    edges += GrimOntologyEdge(cursor.getLong(0), cursor.getString(1), pred, cursor.getString(3))
                }
            }
        }
        return edges.take(limit)
    }
}
