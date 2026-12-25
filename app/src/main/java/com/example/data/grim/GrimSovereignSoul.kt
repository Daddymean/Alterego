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
internal const val GENESIS_HASH = "0000000000000000000000000000000000000000000000000000000000000000"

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

internal fun verifyGrimSoulChain(
    records: List<GrimVerbatimRecord>,
    anchorPrevSha256: String = GENESIS_HASH,
): GrimChainVerification {
    if (records.isEmpty()) return GrimChainVerification(valid = true, recordCount = 0, headSha256 = anchorPrevSha256)
    var expectedPrev = anchorPrevSha256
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

internal data class GrimSoulSnapshot(
    val anchorPrevSha256: String = GENESIS_HASH,
    val records: List<GrimVerbatimRecord> = emptyList(),
)

internal interface GrimSovereignSoulStore {
    fun load(): List<GrimVerbatimRecord>
    fun save(records: List<GrimVerbatimRecord>)
    fun loadSnapshot(): GrimSoulSnapshot = GrimSoulSnapshot(GENESIS_HASH, load())
    fun saveSnapshot(snapshot: GrimSoulSnapshot) = save(snapshot.records)
}

internal class InMemoryGrimSovereignSoulStore : GrimSovereignSoulStore {
    private var snapshot: GrimSoulSnapshot = GrimSoulSnapshot()

    @Synchronized
    override fun load(): List<GrimVerbatimRecord> = snapshot.records

    @Synchronized
    override fun save(records: List<GrimVerbatimRecord>) {
        val list = records.toList()
        saveSnapshot(GrimSoulSnapshot(list.firstOrNull()?.prevSha256 ?: GENESIS_HASH, list))
    }

    @Synchronized
    override fun loadSnapshot(): GrimSoulSnapshot = snapshot

    @Synchronized
    override fun saveSnapshot(snapshot: GrimSoulSnapshot) {
        this.snapshot = snapshot.copy(records = snapshot.records.toList())
    }
}

internal fun grimSoulRecordToJson(r: GrimVerbatimRecord): JSONObject =
    JSONObject()
        .put("seq", r.seq)
        .put("ts", r.timestampMs)
        .put("kind", r.kind.name)
        .put("title", r.title)
        .put("body", r.body)
        .put("tags", JSONArray(r.tags))
        .put("prev", r.prevSha256)
        .put("hash", r.entrySha256)

internal fun grimSoulRecordFromJson(o: JSONObject): GrimVerbatimRecord? {
    val kind = runCatching { GrimVerbatimKind.valueOf(o.getString("kind")) }.getOrNull() ?: return null
    val tagsArr = o.optJSONArray("tags") ?: JSONArray()
    val tags = List(tagsArr.length()) { idx -> tagsArr.getString(idx) }
    return GrimVerbatimRecord(
        seq = o.getLong("seq"),
        timestampMs = o.getLong("ts"),
        kind = kind,
        title = o.getString("title"),
        body = o.getString("body"),
        tags = tags,
        prevSha256 = o.getString("prev"),
        entrySha256 = o.getString("hash"),
    )
}

@RequiresApi(Build.VERSION_CODES.O)
internal class EncryptedFileGrimSovereignSoulStore(
    private val directory: File,
    private val keyProvider: () -> SecretKey,
    private val writer: GrimDurableWriter = GrimDurableWriter(),
) : GrimSovereignSoulStore {
    private val file = File(directory, GRIM_SOVEREIGN_SOUL_FILE)

    @Synchronized
    override fun load(): List<GrimVerbatimRecord> = loadSnapshot().records

    @Synchronized
    override fun loadSnapshot(): GrimSoulSnapshot {
        if (!file.isFile) return GrimSoulSnapshot()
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
            val raw = String(plaintext, Charsets.UTF_8).trim()
            val (anchor, arr) = if (raw.startsWith('[')) {
                GENESIS_HASH to JSONArray(raw)
            } else {
                val obj = JSONObject(raw)
                obj.optString("anchor", GENESIS_HASH) to (obj.optJSONArray("records") ?: JSONArray())
            }
            val parsed = buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    grimSoulRecordFromJson(arr.getJSONObject(i))?.let { add(it) }
                }
            }
            GrimSoulSnapshot(anchorPrevSha256 = anchor, records = parsed)
        } finally {
            Arrays.fill(plaintext, 0)
        }
    }

    @Synchronized
    override fun save(records: List<GrimVerbatimRecord>) {
        val list = records.toList()
        saveSnapshot(GrimSoulSnapshot(list.firstOrNull()?.prevSha256 ?: GENESIS_HASH, list))
    }

    @Synchronized
    override fun saveSnapshot(snapshot: GrimSoulSnapshot) {
        val arr = JSONArray()
        for (r in snapshot.records) {
            arr.put(grimSoulRecordToJson(r))
        }
        val root = JSONObject()
            .put("v", 2)
            .put("anchor", snapshot.anchorPrevSha256)
            .put("records", arr)
        val plaintext = root.toString().toByteArray(Charsets.UTF_8)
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
    private var anchorPrevSha256: String = GENESIS_HASH
    private val archive = mutableListOf<GrimVerbatimRecord>()
    private val fts = GrimSoulFtsIndex()

    init {
        hydrateLocked()
    }

    private fun applySnapshotLocked(loaded: GrimSoulSnapshot) {
        val dropCount = (loaded.records.size - MAX_SOUL_RECORDS).coerceAtLeast(0)
        val kept = if (dropCount > 0) loaded.records.subList(dropCount, loaded.records.size) else loaded.records
        anchorPrevSha256 = if (dropCount > 0) loaded.records[dropCount - 1].entrySha256 else loaded.anchorPrevSha256
        archive.clear()
        archive.addAll(kept)
        runCatching { fts.rebuild(archive) }
    }

    private fun hydrateLocked() {
        val loaded = try {
            backingStore.loadSnapshot()
        } catch (_: Exception) {
            GrimSoulSnapshot()
        }
        applySnapshotLocked(loaded)
    }

    @Synchronized
    fun attachPersistentStore(store: GrimSovereignSoulStore) {
        val loaded = try {
            store.loadSnapshot()
        } catch (_: Exception) {
            GrimSoulSnapshot()
        }
        backingStore = store
        applySnapshotLocked(loaded)
    }

    @Synchronized
    fun append(
        kind: GrimVerbatimKind,
        title: String,
        body: String,
        tags: List<String> = emptyList(),
    ): GrimVerbatimRecord {
        val prevHash = archive.lastOrNull()?.entrySha256 ?: anchorPrevSha256
        val seq = (archive.lastOrNull()?.seq ?: 0L) + 1L
        val ts = clock()
        val cleanTitle = title.trim().take(120)
        val cleanBody = body.trim().take(2_400)
        val cleanTags = tags.map { it.trim().lowercase(Locale.ROOT) }.filter { it.isNotEmpty() }.distinct().take(8)
        val hash = computeGrimSoulDigest(seq, ts, kind, cleanTitle, cleanBody, cleanTags, prevHash)
        val rec = GrimVerbatimRecord(seq, ts, kind, cleanTitle, cleanBody, cleanTags, prevHash, hash)
        archive += rec
        if (archive.size > MAX_SOUL_RECORDS) {
            val evicted = archive.removeAt(0)
            anchorPrevSha256 = evicted.entrySha256
        }
        runCatching { fts.index(rec) }
        try {
            backingStore.saveSnapshot(GrimSoulSnapshot(anchorPrevSha256, archive.toList()))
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
    fun snapshot(): GrimSoulSnapshot = GrimSoulSnapshot(anchorPrevSha256, archive.toList())

    @Synchronized
    fun headSeq(): Long = archive.lastOrNull()?.seq ?: 0L

    @Synchronized
    fun headSha256(): String = archive.lastOrNull()?.entrySha256 ?: anchorPrevSha256

    @Synchronized
    fun isEmpty(): Boolean = archive.isEmpty() && anchorPrevSha256 == GENESIS_HASH

    @Synchronized
    fun restoreIfEmpty(snapshot: GrimSoulSnapshot): Boolean {
        if (!isEmpty()) return false
        val check = verifyGrimSoulChain(snapshot.records, snapshot.anchorPrevSha256)
        if (!check.valid) {
            throw GrimRecoveryException("Sovereign Soul hash chain invalid in recovery bundle (broken at seq #${check.brokenAtSeq}).")
        }
        applySnapshotLocked(snapshot)
        backingStore.saveSnapshot(GrimSoulSnapshot(anchorPrevSha256, archive.toList()))
        return true
    }

    @Synchronized
    fun appendVerifiedDelta(incoming: List<GrimVerbatimRecord>): Int {
        if (incoming.isEmpty()) return 0
        val currentCheck = verifyIntegrity()
        if (!currentCheck.valid) {
            throw GrimRecoveryException("Local Sovereign Soul chain is broken at seq #${currentCheck.brokenAtSeq}.")
        }
        val localBySeq = archive.associateBy { it.seq }
        val localFirstSeq = archive.firstOrNull()?.seq
        val localHeadSeq = headSeq()
        val novel = mutableListOf<GrimVerbatimRecord>()
        var prevSeenSeq: Long? = null
        var sawOverlap = false
        for (rec in incoming) {
            if (prevSeenSeq != null && rec.seq <= prevSeenSeq) {
                throw GrimRecoveryException("Sync delta records are not in strictly ascending sequence order.")
            }
            prevSeenSeq = rec.seq
            if (rec.seq <= localHeadSeq) {
                val existing = localBySeq[rec.seq]
                if (existing != null) {
                    if (existing.entrySha256 != rec.entrySha256 || existing.prevSha256 != rec.prevSha256) {
                        throw GrimRecoveryException("Fork detected at seq #${rec.seq}.")
                    }
                    sawOverlap = true
                } else if (localFirstSeq != null && rec.seq < localFirstSeq) {
                    continue
                } else {
                    throw GrimRecoveryException("Gap or fork detected at seq #${rec.seq}.")
                }
            } else {
                novel += rec
            }
        }
        if (novel.isEmpty()) {
            if (!sawOverlap && localFirstSeq != null && incoming.last().seq < localFirstSeq) {
                throw GrimRecoveryException("Delta predates local sliding window without overlap.")
            }
            return 0
        }
        var expectedSeq = localHeadSeq + 1L
        var expectedPrev = headSha256()
        for (rec in novel) {
            if (rec.seq != expectedSeq) {
                throw GrimRecoveryException("Sync delta sequence gap: expected #$expectedSeq, got #${rec.seq}.")
            }
            if (rec.prevSha256 != expectedPrev) {
                throw GrimRecoveryException("Sync delta chain link mismatch at seq #${rec.seq}.")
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
                throw GrimRecoveryException("Sync delta digest mismatch at seq #${rec.seq}.")
            }
            expectedSeq++
            expectedPrev = rec.entrySha256
        }
        var trimmed = false
        for (rec in novel) {
            archive += rec
            if (archive.size > MAX_SOUL_RECORDS) {
                anchorPrevSha256 = archive.removeAt(0).entrySha256
                trimmed = true
            }
        }
        if (trimmed) {
            runCatching { fts.rebuild(archive) }
        } else {
            novel.forEach { rec -> runCatching { fts.index(rec) } }
        }
        try {
            backingStore.saveSnapshot(GrimSoulSnapshot(anchorPrevSha256, archive.toList()))
        } catch (_: Exception) {
            // Do not undo verified in-memory append if optional storage write fails.
        }
        return novel.size
    }

    @Synchronized
    fun verifyIntegrity(): GrimChainVerification = verifyGrimSoulChain(archive, anchorPrevSha256)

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
            "sync", "syncstatus" -> synchronized(this) {
                "Sovereign Soul sync cursor: seq #${headSeq()} · head ${headSha256().take(12)} · anchor ${anchorPrevSha256.take(12)} (${archive.size} local records)."
            }
            else -> "Use /soul note <text>, /soul search <query>, /soul verify, /soul rebuild, or /soul syncstatus."
        }
    }

    @Synchronized
    fun resetForTest() {
        backingStore = InMemoryGrimSovereignSoulStore()
        anchorPrevSha256 = GENESIS_HASH
        archive.clear()
        runCatching { fts.wipe() }
    }

    companion object {
        val session = GrimSovereignSoul()
    }
}
