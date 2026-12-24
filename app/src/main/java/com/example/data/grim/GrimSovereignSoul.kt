package com.example.data.grim

import android.database.sqlite.SQLiteDatabase
import android.os.Build
import androidx.annotation.RequiresApi
import java.io.File
import java.security.MessageDigest
import java.util.Arrays
import java.util.Locale
import javax.crypto.SecretKey
import org.json.JSONArray
import org.json.JSONObject

// Sovereign Soul Phase 1: immutable SHA-256 hash-chained verbatim archive sealed
// at rest with domain-separated Android Keystore AES-GCM (GRIMSOUL), paired with
// a zero-plaintext in-memory Android SQLite FTS4 derived index that rebuilds
// deterministically from the encrypted archive on demand or cold launch.

internal const val GRIM_SOVEREIGN_SOUL_FILE = "grim_sovereign_soul.grimsoul"
private const val SOUL_MAGIC = "GRIMSOUL"
private val SOUL_MAGIC_BYTES = SOUL_MAGIC.toByteArray(Charsets.US_ASCII)
private const val SOUL_VERSION: Byte = 1
private val SOUL_AAD = "$SOUL_MAGIC\u0000$SOUL_VERSION\u0000grim_sovereign_soul".toByteArray(Charsets.UTF_8)
private const val MAX_SOUL_RECORDS = 2_000
private const val MAX_SOUL_SEALED_BYTES = 2 * 1024 * 1024
private const val GENESIS_HASH = "0000000000000000000000000000000000000000000000000000000000000000"

internal enum class GrimVerbatimKind {
    CHAT_EXCHANGE,
    VOICE_NOTE,
    SOURCING_DRAFT,
    REVIEW_REVISION,
}

internal data class GrimVerbatimRecord(
    val seq: Long,
    val timestampMs: Long,
    val kind: GrimVerbatimKind,
    val title: String,
    val body: String,
    val tags: List<String>,
    val prevSha256: String,
    val entrySha256: String,
)

internal data class GrimChainVerification(
    val valid: Boolean,
    val recordCount: Int,
    val headSha256: String,
    val brokenAtSeq: Long? = null,
)

internal fun computeGrimSoulDigest(
    seq: Long,
    timestampMs: Long,
    kind: GrimVerbatimKind,
    title: String,
    body: String,
    tags: List<String>,
    prevSha256: String,
): String {
    val payload = buildString {
        append(seq).append('\u0000')
        append(timestampMs).append('\u0000')
        append(kind.name).append('\u0000')
        append(title).append('\u0000')
        append(body).append('\u0000')
        append(tags.joinToString(",")).append('\u0000')
        append(prevSha256)
    }
    val digest = MessageDigest.getInstance("SHA-256").digest(payload.toByteArray(Charsets.UTF_8))
    val sb = StringBuilder(digest.size * 2)
    for (b in digest) {
        val v = b.toInt() and 0xFF
        sb.append("0123456789abcdef"[v ushr 4]).append("0123456789abcdef"[v and 0x0F])
    }
    return sb.toString()
}

internal fun verifyGrimSoulChain(records: List<GrimVerbatimRecord>): GrimChainVerification {
    if (records.isEmpty()) return GrimChainVerification(valid = true, recordCount = 0, headSha256 = GENESIS_HASH)
    var expectedPrev = GENESIS_HASH
    for (rec in records) {
        if (rec.prevSha256 != expectedPrev) {
            return GrimChainVerification(valid = false, recordCount = records.size, headSha256 = expectedPrev, brokenAtSeq = rec.seq)
        }
        val expectedHash = computeGrimSoulDigest(
            seq = rec.seq,
            timestampMs = rec.timestampMs,
            kind = rec.kind,
            title = rec.title,
            body = rec.body,
            tags = rec.tags,
            prevSha256 = rec.prevSha256,
        )
        if (rec.entrySha256 != expectedHash) {
            return GrimChainVerification(valid = false, recordCount = records.size, headSha256 = expectedPrev, brokenAtSeq = rec.seq)
        }
        expectedPrev = rec.entrySha256
    }
    return GrimChainVerification(valid = true, recordCount = records.size, headSha256 = expectedPrev)
}

internal interface GrimSovereignSoulStore {
    fun load(): List<GrimVerbatimRecord>
    fun save(records: List<GrimVerbatimRecord>)
}

internal class InMemoryGrimSovereignSoulStore : GrimSovereignSoulStore {
    private var snapshot: List<GrimVerbatimRecord> = emptyList()

    @Synchronized
    override fun load(): List<GrimVerbatimRecord> = snapshot

    @Synchronized
    override fun save(records: List<GrimVerbatimRecord>) {
        snapshot = records.toList()
    }
}

@RequiresApi(Build.VERSION_CODES.O)
internal class EncryptedFileGrimSovereignSoulStore(
    private val directory: File,
    private val keyProvider: () -> SecretKey,
    private val writer: GrimDurableWriter = GrimDurableWriter(),
) : GrimSovereignSoulStore {
    private val file = File(directory, GRIM_SOVEREIGN_SOUL_FILE)

    @Synchronized
    override fun load(): List<GrimVerbatimRecord> {
        if (!file.isFile) return emptyList()
        val plaintext = grimOpenDomain(
            key = keyProvider(),
            magic = SOUL_MAGIC_BYTES,
            version = SOUL_VERSION,
            aad = SOUL_AAD,
            sealed = file.readBytes(),
            maxSealedBytes = MAX_SOUL_SEALED_BYTES,
            storeLabel = "Sovereign Soul archive",
            magicLabel = "a Grim Sovereign Soul archive",
        )
        return try {
            val arr = JSONArray(String(plaintext, Charsets.UTF_8))
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val kind = runCatching { GrimVerbatimKind.valueOf(o.getString("kind")) }.getOrNull() ?: continue
                    val tagsArr = o.optJSONArray("tags") ?: JSONArray()
                    val tags = List(tagsArr.length()) { idx -> tagsArr.getString(idx) }
                    add(
                        GrimVerbatimRecord(
                            seq = o.getLong("seq"),
                            timestampMs = o.getLong("ts"),
                            kind = kind,
                            title = o.getString("title"),
                            body = o.getString("body"),
                            tags = tags,
                            prevSha256 = o.getString("prev"),
                            entrySha256 = o.getString("hash"),
                        )
                    )
                }
            }
        } finally {
            Arrays.fill(plaintext, 0)
        }
    }

    @Synchronized
    override fun save(records: List<GrimVerbatimRecord>) {
        val arr = JSONArray()
        for (r in records) {
            arr.put(
                JSONObject()
                    .put("seq", r.seq)
                    .put("ts", r.timestampMs)
                    .put("kind", r.kind.name)
                    .put("title", r.title)
                    .put("body", r.body)
                    .put("tags", JSONArray(r.tags))
                    .put("prev", r.prevSha256)
                    .put("hash", r.entrySha256)
            )
        }
        val plaintext = arr.toString().toByteArray(Charsets.UTF_8)
        val sealed = try {
            grimSealDomain(
                key = keyProvider(),
                magic = SOUL_MAGIC_BYTES,
                version = SOUL_VERSION,
                aad = SOUL_AAD,
                plaintext = plaintext,
                maxSealedBytes = MAX_SOUL_SEALED_BYTES,
                storeLabel = "Sovereign Soul archive",
            )
        } finally {
            Arrays.fill(plaintext, 0)
        }
        writer.write(file, sealed)
    }
}

/** Pure in-memory SQLite FTS4 index: zero plaintext index bytes ever hit disk. */
private class GrimSoulFtsIndex {
    private val reservedOps = setOf("and", "or", "not", "near")
    private val tokenRegex = Regex("""[\p{L}\p{N}]+""")
    private var db: SQLiteDatabase? = null

    private fun ensureDb(): SQLiteDatabase {
        db?.let { return it }
        return SQLiteDatabase.create(null).also { created ->
            created.execSQL("CREATE VIRTUAL TABLE IF NOT EXISTS soul_fts USING fts4(seq, kind, title, body, tags);")
            db = created
        }
    }

    @Synchronized
    fun index(record: GrimVerbatimRecord) {
        val database = ensureDb()
        database.execSQL(
            "INSERT INTO soul_fts(seq, kind, title, body, tags) VALUES (?, ?, ?, ?, ?);",
            arrayOf<Any>(
                record.seq.toString(),
                record.kind.name,
                record.title,
                record.body,
                record.tags.joinToString(" "),
            )
        )
    }

    @Synchronized
    fun rebuild(records: List<GrimVerbatimRecord>) {
        wipe()
        val database = ensureDb()
        database.beginTransaction()
        try {
            for (rec in records) {
                database.execSQL(
                    "INSERT INTO soul_fts(seq, kind, title, body, tags) VALUES (?, ?, ?, ?, ?);",
                    arrayOf<Any>(
                        rec.seq.toString(),
                        rec.kind.name,
                        rec.title,
                        rec.body,
                        rec.tags.joinToString(" "),
                    )
                )
            }
            database.setTransactionSuccessful()
        } finally {
            database.endTransaction()
        }
    }

    @Synchronized
    fun wipe() {
        db?.execSQL("DELETE FROM soul_fts;")
    }

    @Synchronized
    fun searchSeqs(rawQuery: String, limit: Int): List<Long> {
        val tokens = tokenRegex.findAll(rawQuery.lowercase(Locale.ROOT))
            .map { it.value }
            .filter { it.isNotEmpty() && it !in reservedOps }
            .distinct()
            .take(8)
            .toList()
        if (tokens.isEmpty()) return emptyList()
        val ftsQuery = tokens.joinToString(" ") { tok -> if (tok.length >= 2) "$tok*" else tok }
        val database = ensureDb()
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
}

internal class GrimSovereignSoul(
    store: GrimSovereignSoulStore = InMemoryGrimSovereignSoulStore(),
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    private var backingStore: GrimSovereignSoulStore = store
    private val archive = mutableListOf<GrimVerbatimRecord>()
    private val fts = GrimSoulFtsIndex()

    init {
        hydrateLocked()
    }

    private fun hydrateLocked() {
        val loaded = try {
            backingStore.load()
        } catch (_: Exception) {
            emptyList()
        }
        archive.clear()
        archive.addAll(loaded.takeLast(MAX_SOUL_RECORDS))
        runCatching { fts.rebuild(archive) }
    }

    @Synchronized
    fun attachPersistentStore(store: GrimSovereignSoulStore) {
        val loaded = try {
            store.load()
        } catch (_: Exception) {
            emptyList()
        }
        backingStore = store
        archive.clear()
        archive.addAll(loaded.takeLast(MAX_SOUL_RECORDS))
        runCatching { fts.rebuild(archive) }
    }

    @Synchronized
    fun append(
        kind: GrimVerbatimKind,
        title: String,
        body: String,
        tags: List<String> = emptyList(),
    ): GrimVerbatimRecord {
        val prevHash = archive.lastOrNull()?.entrySha256 ?: GENESIS_HASH
        val seq = (archive.lastOrNull()?.seq ?: 0L) + 1L
        val ts = clock()
        val cleanTitle = title.trim().take(120)
        val cleanBody = body.trim().take(2_400)
        val cleanTags = tags.map { it.trim().lowercase(Locale.ROOT) }.filter { it.isNotEmpty() }.distinct().take(8)
        val hash = computeGrimSoulDigest(seq, ts, kind, cleanTitle, cleanBody, cleanTags, prevHash)
        val rec = GrimVerbatimRecord(seq, ts, kind, cleanTitle, cleanBody, cleanTags, prevHash, hash)
        archive += rec
        if (archive.size > MAX_SOUL_RECORDS) {
            archive.removeAt(0)
        }
        runCatching { fts.index(rec) }
        try {
            backingStore.save(archive.toList())
        } catch (_: Exception) {
            // Do not crash interactive chat turns if storage refuses an optional archive write.
        }
        return rec
    }

    fun appendExchange(exchange: GrimExchange): GrimVerbatimRecord {
        val kind = if (exchange.message == "/review") GrimVerbatimKind.REVIEW_REVISION else GrimVerbatimKind.CHAT_EXCHANGE
        val title = exchange.message.take(80)
        return append(kind = kind, title = title, body = exchange.reply, tags = exchange.memoryTopics)
    }

    @Synchronized
    fun records(): List<GrimVerbatimRecord> = archive.toList()

    @Synchronized
    fun verifyIntegrity(): GrimChainVerification = verifyGrimSoulChain(archive)

    @Synchronized
    fun rebuildIndex(): Int {
        fts.rebuild(archive)
        return archive.size
    }

    @Synchronized
    fun wipeDerivedIndexForTest() {
        fts.wipe()
    }

    @Synchronized
    fun search(query: String, limit: Int = 8): List<GrimVerbatimRecord> {
        val seqs = try {
            fts.searchSeqs(query, limit)
        } catch (_: Exception) {
            emptyList()
        }
        if (seqs.isEmpty()) return emptyList()
        val bySeq = archive.associateBy { it.seq }
        return seqs.mapNotNull { bySeq[it] }.sortedByDescending { it.seq }
    }

    fun executeCommand(args: String): String {
        val trimmed = args.trim()
        val sub = trimmed.substringBefore(' ').lowercase(Locale.ROOT)
        val rest = trimmed.substringAfter(' ', "").trim()
        return when (sub) {
            "note" -> {
                if (rest.isEmpty()) return "Use /soul note <verbatim text>"
                val rec = append(
                    kind = GrimVerbatimKind.VOICE_NOTE,
                    title = rest.take(64),
                    body = rest,
                    tags = listOf("note"),
                )
                "Saved verbatim #${rec.seq} (sha256 ${rec.entrySha256.take(12)})."
            }
            "search" -> {
                if (rest.isEmpty()) return "Use /soul search <keywords>"
                val hits = search(rest)
                if (hits.isEmpty()) return "No archive matches for '$rest'."
                hits.joinToString("\n") { r ->
                    "#${r.seq} [${r.kind.name}] ${r.title}: ${r.body.take(120)}"
                }
            }
            "verify" -> {
                val v = verifyIntegrity()
                if (v.valid) {
                    "Sovereign Soul chain: VALID (${v.recordCount} records, head ${v.headSha256.take(12)})."
                } else {
                    "Sovereign Soul chain: BROKEN at seq #${v.brokenAtSeq} (${v.recordCount} records)."
                }
            }
            "rebuild" -> {
                val count = rebuildIndex()
                "Rebuilt FTS4 index ($count records) from encrypted verbatim archive."
            }
            else -> "Use /soul note <text>, /soul search <query>, /soul verify, or /soul rebuild."
        }
    }

    @Synchronized
    fun resetForTest() {
        backingStore = InMemoryGrimSovereignSoulStore()
        archive.clear()
        runCatching { fts.wipe() }
    }

    companion object {
        val session = GrimSovereignSoul()
    }
}
