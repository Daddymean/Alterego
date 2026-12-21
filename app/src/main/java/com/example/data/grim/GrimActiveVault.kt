package com.example.data.grim

import android.content.SharedPreferences
import android.os.Build
import androidx.annotation.RequiresApi
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.nio.channels.FileChannel
import java.nio.file.StandardOpenOption
import java.util.Arrays
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.locks.ReentrantLock
import javax.crypto.SecretKey

// PRIV-03: one Keystore-sealed file holds grim_explicit_memory and
// grim_offline_chat. Empty-store restore and legacy migration therefore
// publish both stores in the same rename, or neither of them.
//
// Legacy preference files stay in place until the sealed file has been read
// back and matches them. A crash, a failed fsync, or a legacy write during
// that check deletes the unverified copy and leaves the legacy files alone.
// A damaged sealed file fails closed and is not overwritten or deleted.

internal const val GRIM_MEMORY_PREFS = "grim_explicit_memory"
internal const val GRIM_CHAT_PREFS = "grim_offline_chat"

private val ACTIVE_SLOTS = listOf(GRIM_MEMORY_PREFS, GRIM_CHAT_PREFS)
private const val TYPE_STRING: Byte = 1
private const val TYPE_BOOLEAN: Byte = 2
private const val MAX_ENTRIES = 10_000
private const val MAX_KEY_CHARS = 256
private const val MAX_VALUE_CHARS = 1_048_576

internal interface GrimLegacyVault {
    fun read(name: String): Map<String, Any>
    fun clear(name: String)

    companion object {
        val EMPTY: GrimLegacyVault = object : GrimLegacyVault {
            override fun read(name: String): Map<String, Any> = emptyMap()
            override fun clear(name: String) = Unit
        }
    }
}

internal data class GrimActiveDocument(
    val memory: Map<String, Any>,
    val chat: Map<String, Any>
) {
    fun slot(name: String): Map<String, Any> = when (name) {
        GRIM_MEMORY_PREFS -> memory
        GRIM_CHAT_PREFS -> chat
        else -> throw GrimActiveStorageException("Unknown store.")
    }

    fun isEmpty(): Boolean = memory.isEmpty() && chat.isEmpty()

    fun replacing(name: String, updated: Map<String, Any>): GrimActiveDocument = when (name) {
        GRIM_MEMORY_PREFS -> copy(memory = updated)
        GRIM_CHAT_PREFS -> copy(chat = updated)
        else -> throw GrimActiveStorageException("Unknown store.")
    }
}

@RequiresApi(Build.VERSION_CODES.O)
internal class GrimActiveVault private constructor(
    private val directory: File,
    injectedKey: SecretKey?,
    private val sdkInt: Int,
    private val legacy: GrimLegacyVault,
    private val writer: GrimDurableWriter
) : GrimRecoveryStore {
    private val file = File(directory, "grim_active.grimact")
    // One lock per vault directory for the whole process. FileChannel.lock is
    // per-process, so a second instance must wait instead of overlapping it.
    private val threadLock = processLockFor(directory)
    private var key: SecretKey? = injectedKey
    private var depth = 0
    private var channel: FileChannel? = null
    private var heldLock: java.nio.channels.FileLock? = null
    private var legacySettled = false

    // Test seam. Runs inside the install lock after the empty check and
    // before publish, so a re-entrant write is visible to the second check.
    internal var beforeInstallPublish: (() -> Unit)? = null
    internal var afterWriteForTest: ((File) -> Unit)? = null

    override fun records(): List<GrimRecoveryRecord> = locked {
        migrateUnlocked()
        readUnlocked().toRecords()
    }

    override fun installIfEmpty(records: List<GrimRecoveryRecord>): Boolean = locked {
        migrateUnlocked()
        if (!readUnlocked().isEmpty()) return@locked false
        beforeInstallPublish?.invoke()
        if (!readUnlocked().isEmpty()) return@locked false
        publishUnlocked(documentFrom(records))
        true
    }

    fun preferences(name: String): SharedPreferences {
        if (name !in ACTIVE_SLOTS) throw GrimActiveStorageException("Unknown store.")
        return GrimActivePreferences(this, name)
    }

    internal fun entries(name: String): Map<String, Any> = locked {
        migrateUnlocked()
        readUnlocked().slot(name).toMap()
    }

    internal fun update(name: String, mutate: (MutableMap<String, Any>) -> Unit) = locked {
        migrateUnlocked()
        val current = readUnlocked()
        val edited = current.slot(name).toMutableMap()
        mutate(edited)
        val next = current.replacing(name, edited)
        validate(next)
        publishUnlocked(next)
    }

    private fun migrateUnlocked() {
        if (legacySettled) return
        if (file.isFile) {
            reconcileLegacy(readUnlocked())
            legacySettled = true
            return
        }
        val snapshots = ACTIVE_SLOTS.associateWith { repairedLegacy(it) }
        if (snapshots.values.all { it.isEmpty() }) {
            legacySettled = true
            return
        }
        val document = GrimActiveDocument(
            snapshots.getValue(GRIM_MEMORY_PREFS),
            snapshots.getValue(GRIM_CHAT_PREFS)
        )
        validate(document)
        publishUnlocked(document)
        if (ACTIVE_SLOTS.any { repairedLegacy(it) != snapshots.getValue(it) }) {
            if (file.exists() && !file.delete()) {
                throw GrimActiveStorageException(
                    "Legacy changed during migration and the unverified copy could not be removed."
                )
            }
            throw GrimActiveStorageException(
                "Legacy changed during migration. Encrypted copy removed; legacy kept."
            )
        }
        for (slot in ACTIVE_SLOTS) {
            if (snapshots.getValue(slot).isNotEmpty()) legacy.clear(slot)
            if (legacy.read(slot).isNotEmpty()) {
                throw GrimActiveStorageException("Legacy clear did not finish. Both copies kept.")
            }
        }
        legacySettled = true
    }

    private fun reconcileLegacy(encrypted: GrimActiveDocument) {
        for (slot in ACTIVE_SLOTS) {
            val seen = repairedLegacy(slot)
            if (seen.isEmpty()) continue
            if (seen != encrypted.slot(slot) || repairedLegacy(slot) != seen) {
                throw GrimActiveStorageException(
                    "Legacy and encrypted stores differ. Neither was changed."
                )
            }
            legacy.clear(slot)
            if (legacy.read(slot).isNotEmpty()) {
                throw GrimActiveStorageException("Legacy clear did not finish. Both copies kept.")
            }
        }
    }

    private fun publishUnlocked(document: GrimActiveDocument) {
        val previous = if (file.isFile) file.readBytes() else null
        val plaintext = document.encode()
        val sealed = try {
            grimSeal(requireKey(), plaintext)
        } finally {
            Arrays.fill(plaintext, 0)
        }
        try {
            writer.write(file, sealed)
            afterWriteForTest?.invoke(file)
            val back = readUnlocked()
            if (back != document) {
                throw GrimActiveStorageException("Encrypted store did not match what was just written.")
            }
        } catch (failure: Exception) {
            if (rollback(previous)) {
                throw GrimActiveStorageException(
                    "Encrypted store was not published. Existing data was not replaced.",
                    failure
                )
            }
            throw GrimActiveStorageException(
                "Encrypted store failed to publish and the previous copy could not be restored.",
                failure
            )
        }
    }

    private fun requireKey(): SecretKey = key
        ?: throw GrimActiveStorageException("Encrypted store key is not open.")

    // Runs only after the process file lock is held, so two first launches
    // cannot both create grim_active_v1.
    private fun ensureKeyUnlocked() {
        if (key != null) return
        key = grimActiveKey(sdkInt, file.isFile)
    }

    private fun repairedLegacy(name: String): Map<String, Any> =
        legacy.read(name).mapValues { (_, value) ->
            if (value is String) value.grimReplaceUnpairedSurrogates() else value
        }

    private fun rollback(previous: ByteArray?): Boolean {
        return try {
            val current = if (file.isFile) file.readBytes() else null
            if (previous == null && current == null) return true
            if (previous != null && current != null && current.contentEquals(previous)) return true
            if (previous == null) {
                !file.exists() || file.delete()
            } else {
                try {
                    writer.write(file, previous)
                } catch (ignored: Exception) {
                    // A directory sync can fail after the bytes are already renamed back.
                }
            }
            val now = if (file.isFile) file.readBytes() else null
            if (previous == null) now == null else now != null && now.contentEquals(previous)
        } catch (e: Exception) {
            false
        }
    }

    private fun readUnlocked(): GrimActiveDocument {
        if (!file.exists()) return GrimActiveDocument(emptyMap(), emptyMap())
        if (!file.isFile || file.length() > GRIM_ACTIVE_MAX_SEALED) {
            throw GrimActiveStorageException("Encrypted store has an implausible size.")
        }
        val plaintext = grimOpen(requireKey(), file.readBytes())
        try {
            return decodeDocument(plaintext)
        } finally {
            Arrays.fill(plaintext, 0)
        }
    }

    private fun <T> locked(block: () -> T): T {
        threadLock.lock()
        try {
            if (depth == 0) {
                try {
                    acquireProcessLock()
                    deleteStaleTemps()
                    ensureKeyUnlocked()
                } catch (failure: Exception) {
                    releaseProcessLock()
                    throw failure
                }
            }
            depth++
            try {
                return block()
            } finally {
                depth--
                if (depth == 0) releaseProcessLock()
            }
        } finally {
            threadLock.unlock()
        }
    }

    private fun acquireProcessLock() {
        if (!directory.isDirectory && !directory.mkdirs()) {
            throw GrimActiveStorageException("Could not create the vault directory.")
        }
        val lockFile = File(directory, "grim_active.lock")
        val opened = FileChannel.open(
            lockFile.toPath(),
            StandardOpenOption.CREATE,
            StandardOpenOption.WRITE
        )
        try {
            heldLock = opened.lock()
            channel = opened
        } catch (failure: Exception) {
            opened.close()
            throw failure
        }
    }

    private fun releaseProcessLock() {
        try {
            heldLock?.release()
        } finally {
            heldLock = null
            channel?.close()
            channel = null
        }
    }

    private fun deleteStaleTemps() {
        directory.listFiles()?.forEach { child ->
            if (child.name.endsWith(".tmp")) child.delete()
        }
    }

    companion object {
        private val processLocks = ConcurrentHashMap<String, ReentrantLock>()

        private fun processLockFor(directory: File): ReentrantLock {
            val path = File(directory, "grim_active.lock").canonicalPath
            return processLocks.computeIfAbsent(path) { ReentrantLock() }
        }

        // Production entry point. The key always comes from the Android
        // Keystore; callers cannot supply a raw key here.
        fun open(
            directory: File,
            sdkInt: Int,
            legacy: GrimLegacyVault = GrimLegacyVault.EMPTY
        ): GrimActiveVault = openVault(directory, sdkInt, legacy, null, GrimDurableWriter(), null)

        // Test seam only, named so a production caller cannot mistake it for
        // the Keystore-backed open. JVM and Robolectric tests inject a software AES key
        // because the desktop JVM has no Android Keystore, and inject writer
        // or write hooks to simulate fsync and rename failures.
        internal fun openForTest(
            directory: File,
            sdkInt: Int,
            key: SecretKey?,
            legacy: GrimLegacyVault = GrimLegacyVault.EMPTY,
            writer: GrimDurableWriter = GrimDurableWriter(),
            afterWrite: ((File) -> Unit)? = null
        ): GrimActiveVault = openVault(directory, sdkInt, legacy, key, writer, afterWrite)

        private fun openVault(
            directory: File,
            sdkInt: Int,
            legacy: GrimLegacyVault,
            key: SecretKey?,
            writer: GrimDurableWriter,
            afterWrite: ((File) -> Unit)?
        ): GrimActiveVault {
            if (sdkInt < GRIM_ACTIVE_MIN_SDK) {
                throw GrimActiveStorageException(
                    "Encrypted Grim storage requires Android 8 (API 26) or newer."
                )
            }
            val vault = GrimActiveVault(directory, key, sdkInt, legacy, writer)
            vault.afterWriteForTest = afterWrite
            vault.locked { vault.migrateUnlocked() }
            return vault
        }
    }
}

private fun validate(document: GrimActiveDocument) {
    validateSlot(document.memory)
    validateSlot(document.chat)
}

private fun validateSlot(entries: Map<String, Any>) {
    if (entries.size > MAX_ENTRIES) {
        throw GrimActiveStorageException("Too many entries for the encrypted store.")
    }
    for ((key, value) in entries) {
        if (key.isEmpty() || key.length > MAX_KEY_CHARS) {
            throw GrimActiveStorageException("A stored key is empty or too long.")
        }
        grimRequireWellFormed(key)
        when (value) {
            is String -> {
                if (value.length > MAX_VALUE_CHARS) {
                    throw GrimActiveStorageException("A stored value is too long.")
                }
                grimRequireWellFormed(value)
            }
            is Boolean -> Unit
            else -> throw GrimActiveStorageException("Unsupported stored value.")
        }
    }
}

private fun GrimActiveDocument.encode(): ByteArray {
    val body = WipingByteArrayOutputStream()
    try {
        DataOutputStream(body).use { out ->
            out.writeInt(2)
            out.writeSlot(memory)
            out.writeSlot(chat)
        }
        return body.toByteArrayAndWipe()
    } finally {
        body.wipe()
    }
}

// ByteArrayOutputStream drops its old backing array unwiped whenever it
// grows. Growth is done here instead, so every earlier plaintext copy is
// zeroed before it is abandoned.
private class WipingByteArrayOutputStream : ByteArrayOutputStream() {
    fun toByteArrayAndWipe(): ByteArray {
        val copy = toByteArray()
        wipe()
        return copy
    }

    fun wipe() {
        Arrays.fill(buf, 0)
        reset()
    }

    @Synchronized
    override fun write(b: Int) {
        ensureWipingCapacity(count + 1)
        super.write(b)
    }

    @Synchronized
    override fun write(b: ByteArray, off: Int, len: Int) {
        if (off < 0 || len < 0 || off + len > b.size) throw IndexOutOfBoundsException()
        ensureWipingCapacity(count + len)
        super.write(b, off, len)
    }

    private fun ensureWipingCapacity(minCapacity: Int) {
        if (minCapacity <= buf.size) return
        var next = buf.size * 2
        if (next < minCapacity) next = minCapacity
        val grown = Arrays.copyOf(buf, next)
        Arrays.fill(buf, 0)
        buf = grown
    }
}

private fun DataOutputStream.writeSlot(entries: Map<String, Any>) {
    writeInt(entries.size)
    for ((key, value) in entries.entries.sortedBy { it.key }) {
        val keyBytes = key.grimUtf8Bytes()
        try {
            writeInt(keyBytes.size)
            write(keyBytes)
        } finally {
            Arrays.fill(keyBytes, 0)
        }
        when (value) {
            is String -> {
                writeByte(TYPE_STRING.toInt())
                val bytes = value.grimUtf8Bytes()
                try {
                    writeInt(bytes.size)
                    write(bytes)
                } finally {
                    Arrays.fill(bytes, 0)
                }
            }
            is Boolean -> {
                writeByte(TYPE_BOOLEAN.toInt())
                writeByte(if (value) 1 else 0)
            }
            else -> throw GrimActiveStorageException("Unsupported stored value.")
        }
    }
}

private fun decodeDocument(plaintext: ByteArray): GrimActiveDocument {
    val input = DataInputStream(ByteArrayInputStream(plaintext))
    try {
        val slots = input.readInt()
        if (slots != 2) throw GrimActiveStorageException("Encrypted store payload is damaged.")
        val memory = input.readSlot()
        val chat = input.readSlot()
        if (input.available() != 0) {
            throw GrimActiveStorageException("Encrypted store payload is damaged.")
        }
        val document = GrimActiveDocument(memory, chat)
        validate(document)
        return document
    } catch (e: GrimActiveStorageException) {
        throw e
    } catch (e: Exception) {
        throw GrimActiveStorageException("Encrypted store payload is damaged.")
    }
}

private fun DataInputStream.readSlot(): Map<String, Any> {
    val count = readInt()
    if (count !in 0..MAX_ENTRIES) {
        throw GrimActiveStorageException("Encrypted store payload is damaged.")
    }
    val entries = LinkedHashMap<String, Any>(count)
    repeat(count) {
        val keyLength = readInt()
        if (keyLength !in 0..(MAX_KEY_CHARS * 3) || keyLength > available()) {
            throw GrimActiveStorageException("Encrypted store payload is damaged.")
        }
        val keyBytes = ByteArray(keyLength).also(::readFully)
        val key = try {
            keyBytes.grimUtf8String()
        } finally {
            Arrays.fill(keyBytes, 0)
        }
        if (key.length > MAX_KEY_CHARS || key in entries) {
            throw GrimActiveStorageException("Encrypted store payload is damaged.")
        }
        val value: Any = when (readByte()) {
            TYPE_STRING -> {
                val valueLength = readInt()
                if (valueLength !in 0..(MAX_VALUE_CHARS * 3) || valueLength > available()) {
                    throw GrimActiveStorageException("Encrypted store payload is damaged.")
                }
                val valueBytes = ByteArray(valueLength).also(::readFully)
                val text = try {
                    valueBytes.grimUtf8String()
                } finally {
                    Arrays.fill(valueBytes, 0)
                }
                if (text.length > MAX_VALUE_CHARS) {
                    throw GrimActiveStorageException("Encrypted store payload is damaged.")
                }
                text
            }
            TYPE_BOOLEAN -> when (readByte().toInt()) {
                1 -> true
                0 -> false
                else -> throw GrimActiveStorageException("Encrypted store payload is damaged.")
            }
            else -> throw GrimActiveStorageException("Encrypted store payload is damaged.")
        }
        entries[key] = value
    }
    return entries
}

// Recovery archive records (PRIV-02) cap one value at 65,536 characters and
// one key at 128 characters, but the vault stores string values up to
// 1,048,576 characters, and the saved chat ("exchanges", up to 40 turns)
// routinely passes 65,536. A long string is therefore exported as bounded
// chunk records and joined again on restore. Values that fit keep the
// original one-record form, so archives written before chunking restore
// unchanged.
//
//   whole value:  key = stored key,   value = "s:<text>"
//   chunked head: key = stored key,   value = "c:<count>:<sha256 of text>"
//   chunk part:   key = "~" + decimal n (unique within its store),
//                 value = "p:<index>/<keyChars>:<stored key><piece>"
//
// Chunk keys do not embed the stored key, so a stored key of any exported
// length can be chunked. Export picks chunk keys that no stored entry uses.
// Restore rejects a chunk key that is also a stored key, and a chunk set
// must be complete, in range, free of duplicates, within the stored-value
// limit and match its hash, or the restore fails before anything is
// installed.
private const val ARCHIVE_VALUE_CHARS = 65_536
private const val ARCHIVE_KEY_CHARS = 128
private const val CHUNK_KEY_PREFIX = "~"
private const val MAX_CHUNKS_PER_VALUE = 1_024
private val CHUNK_NUMBER = Regex("0|[1-9][0-9]{0,6}")
private val SHA256_HEX = Regex("[0-9a-f]{64}")

private fun sha256Hex(text: String): String =
    java.security.MessageDigest.getInstance("SHA-256")
        .digest(text.grimUtf8Bytes())
        .joinToString("") { "%02x".format(it) }

// Splits [text] into pieces of at most [size] characters without cutting a
// surrogate pair, because each archive field must be well-formed Unicode.
private fun splitForArchive(text: String, size: Int): List<String> {
    val pieces = ArrayList<String>()
    var start = 0
    while (start < text.length) {
        var end = minOf(text.length, start + size)
        if (end < text.length && text[end - 1].isHighSurrogate() && text[end].isLowSurrogate()) end--
        if (end <= start) throw GrimActiveStorageException("Archive chunk size is too small.")
        pieces += text.substring(start, end)
        start = end
    }
    return pieces
}

private fun GrimActiveDocument.toRecords(): List<GrimRecoveryRecord> {
    val records = ArrayList<GrimRecoveryRecord>()
    fun add(kind: String, entries: Map<String, Any>) {
        var nextChunkKey = 0
        fun freshChunkKey(): String {
            while (true) {
                val candidate = CHUNK_KEY_PREFIX + nextChunkKey
                nextChunkKey++
                if (candidate !in entries) return candidate
            }
        }
        for ((key, value) in entries.entries.sortedBy { it.key }) {
            if (key.length > ARCHIVE_KEY_CHARS) {
                throw GrimActiveStorageException("A stored key is too long for a recovery archive.")
            }
            if (value is Boolean) {
                records += GrimRecoveryRecord(kind, key, if (value) "b:true" else "b:false")
                continue
            }
            if (value !is String) throw GrimActiveStorageException("Unsupported stored value.")
            if (value.length + 2 <= ARCHIVE_VALUE_CHARS) {
                records += GrimRecoveryRecord(kind, key, "s:$value")
                continue
            }
            val header = "p:0/${key.length}:$key"
            val pieces = splitForArchive(value, ARCHIVE_VALUE_CHARS - (header.length + 4))
            if (pieces.size < 2 || pieces.size > MAX_CHUNKS_PER_VALUE) {
                throw GrimActiveStorageException("A stored value needs too many archive chunks.")
            }
            records += GrimRecoveryRecord(kind, key, "c:${pieces.size}:${sha256Hex(value)}")
            pieces.forEachIndexed { index, piece ->
                records += GrimRecoveryRecord(
                    kind,
                    freshChunkKey(),
                    "p:$index/${key.length}:$key$piece"
                )
            }
        }
    }
    add(GRIM_MEMORY_PREFS, memory)
    add(GRIM_CHAT_PREFS, chat)
    return records
}

private class ChunkHead(val count: Int, val sha256: String) {
    val pieces = HashMap<Int, String>()
}

private class ChunkPart(val base: String, val index: Int, val piece: String)

private fun parseChunkPart(value: String): ChunkPart {
    val body = value.substring(2)
    val slash = body.indexOf('/')
    val colon = body.indexOf(':')
    if (slash <= 0 || colon <= slash + 1) {
        throw GrimActiveStorageException("Archive chunk is malformed.")
    }
    val indexText = body.substring(0, slash)
    val lengthText = body.substring(slash + 1, colon)
    if (!CHUNK_NUMBER.matches(indexText) || !CHUNK_NUMBER.matches(lengthText)) {
        throw GrimActiveStorageException("Archive chunk is malformed.")
    }
    val keyChars = lengthText.toInt()
    val rest = body.substring(colon + 1)
    if (keyChars !in 1..ARCHIVE_KEY_CHARS || rest.length < keyChars) {
        throw GrimActiveStorageException("Archive chunk is malformed.")
    }
    val index = indexText.toInt()
    if (index >= MAX_CHUNKS_PER_VALUE) {
        throw GrimActiveStorageException("Archive chunk is out of range or duplicated.")
    }
    return ChunkPart(rest.substring(0, keyChars), index, rest.substring(keyChars))
}

private fun documentFrom(records: List<GrimRecoveryRecord>): GrimActiveDocument {
    val slots = mapOf(
        GRIM_MEMORY_PREFS to linkedMapOf<String, Any>(),
        GRIM_CHAT_PREFS to linkedMapOf<String, Any>()
    )
    val heads = mapOf(
        GRIM_MEMORY_PREFS to HashMap<String, ChunkHead>(),
        GRIM_CHAT_PREFS to HashMap<String, ChunkHead>()
    )
    val parts = mapOf(
        GRIM_MEMORY_PREFS to ArrayList<ChunkPart>(),
        GRIM_CHAT_PREFS to ArrayList<ChunkPart>()
    )
    val chunkKeys = mapOf(
        GRIM_MEMORY_PREFS to HashSet<String>(),
        GRIM_CHAT_PREFS to HashSet<String>()
    )
    for (record in records) {
        val target = slots[record.kind] ?: throw GrimActiveStorageException("Unknown store in archive.")
        if (record.key.isEmpty() || record.key in target || record.key in chunkKeys.getValue(record.kind)) {
            throw GrimActiveStorageException("Invalid or duplicate record.")
        }
        val value = record.value
        if (value.startsWith("p:")) {
            chunkKeys.getValue(record.kind).add(record.key)
            parts.getValue(record.kind) += parseChunkPart(value)
            continue
        }
        when {
            value.startsWith("s:") -> target[record.key] = value.substring(2)
            value == "b:true" -> target[record.key] = true
            value == "b:false" -> target[record.key] = false
            value.startsWith("c:") -> {
                val fields = value.substring(2).split(':')
                if (fields.size != 2 || !CHUNK_NUMBER.matches(fields[0]) ||
                    !SHA256_HEX.matches(fields[1])
                ) {
                    throw GrimActiveStorageException("Archive chunk header is invalid.")
                }
                val count = fields[0].toInt()
                if (count !in 2..MAX_CHUNKS_PER_VALUE) {
                    throw GrimActiveStorageException("Archive chunk header is invalid.")
                }
                target[record.key] = true // placeholder until the chunks are joined
                heads.getValue(record.kind)[record.key] = ChunkHead(count, fields[1])
            }
            else -> throw GrimActiveStorageException("Unknown value encoding.")
        }
    }
    for (kind in slots.keys) {
        val target = slots.getValue(kind)
        val slotHeads = heads.getValue(kind)
        for (used in chunkKeys.getValue(kind)) {
            if (used in target) {
                throw GrimActiveStorageException("Archive chunk key collides with a stored key.")
            }
        }
        for (part in parts.getValue(kind)) {
            val head = slotHeads[part.base]
                ?: throw GrimActiveStorageException("Archive chunk has no header.")
            if (part.index >= head.count || head.pieces.put(part.index, part.piece) != null) {
                throw GrimActiveStorageException("Archive chunk is out of range or duplicated.")
            }
        }
        for ((base, head) in slotHeads) {
            if (head.pieces.size != head.count) {
                throw GrimActiveStorageException("Archive is missing chunks.")
            }
            val joined = StringBuilder()
            for (index in 0 until head.count) {
                val piece = head.pieces.getValue(index)
                if (piece.isEmpty() || joined.length + piece.length > MAX_VALUE_CHARS) {
                    throw GrimActiveStorageException("Archive chunk set is empty or too long.")
                }
                joined.append(piece)
            }
            val text = joined.toString()
            if (text.length + 2 <= ARCHIVE_VALUE_CHARS) {
                // A value that fits one record is never exported chunked.
                throw GrimActiveStorageException("Archive chunk set is not canonical.")
            }
            if (sha256Hex(text) != head.sha256) {
                throw GrimActiveStorageException("Archive chunks do not match their header.")
            }
            target[base] = text
        }
    }
    val document = GrimActiveDocument(
        slots.getValue(GRIM_MEMORY_PREFS),
        slots.getValue(GRIM_CHAT_PREFS)
    )
    validate(document)
    return document
}

@RequiresApi(Build.VERSION_CODES.O)
private class GrimActivePreferences(
    private val vault: GrimActiveVault,
    private val slot: String
) : SharedPreferences {
    override fun getAll(): Map<String, *> = vault.entries(slot)

    override fun getString(key: String?, defValue: String?): String? {
        val value = vault.entries(slot)[key ?: return defValue] ?: return defValue
        if (value !is String) throw ClassCastException()
        return value
    }

    override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? {
        val value = vault.entries(slot)[key ?: return defValues] ?: return defValues
        if (value !is Set<*>) throw ClassCastException()
        @Suppress("UNCHECKED_CAST")
        return value as MutableSet<String>
    }

    override fun getInt(key: String?, defValue: Int): Int = absent(key, defValue)
    override fun getLong(key: String?, defValue: Long): Long = absent(key, defValue)
    override fun getFloat(key: String?, defValue: Float): Float = absent(key, defValue)

    override fun getBoolean(key: String?, defValue: Boolean): Boolean {
        val value = vault.entries(slot)[key ?: return defValue] ?: return defValue
        if (value !is Boolean) throw ClassCastException()
        return value
    }

    override fun contains(key: String?): Boolean = key != null && key in vault.entries(slot)

    override fun edit(): SharedPreferences.Editor = Editor()

    override fun registerOnSharedPreferenceChangeListener(
        listener: SharedPreferences.OnSharedPreferenceChangeListener?
    ) = Unit

    override fun unregisterOnSharedPreferenceChangeListener(
        listener: SharedPreferences.OnSharedPreferenceChangeListener?
    ) = Unit

    private fun <T> absent(key: String?, defValue: T): T {
        if (key == null || key !in vault.entries(slot)) return defValue
        throw ClassCastException()
    }

    @RequiresApi(Build.VERSION_CODES.O)
    private inner class Editor : SharedPreferences.Editor {
        private val ops = mutableListOf<(MutableMap<String, Any>) -> Unit>()

        override fun putString(key: String?, value: String?): SharedPreferences.Editor {
            ops += { map ->
                if (key == null || value == null) {
                    if (key != null) map.remove(key)
                } else {
                    map[key] = value
                }
            }
            return this
        }

        override fun putStringSet(key: String?, values: MutableSet<String>?): SharedPreferences.Editor {
            throw GrimActiveStorageException("String sets are not stored in the Grim vault.")
        }

        override fun putInt(key: String?, value: Int): SharedPreferences.Editor =
            unsupported()

        override fun putLong(key: String?, value: Long): SharedPreferences.Editor =
            unsupported()

        override fun putFloat(key: String?, value: Float): SharedPreferences.Editor =
            unsupported()

        override fun putBoolean(key: String?, value: Boolean): SharedPreferences.Editor {
            ops += { map -> if (key != null) map[key] = value }
            return this
        }

        override fun remove(key: String?): SharedPreferences.Editor {
            ops += { map -> if (key != null) map.remove(key) }
            return this
        }

        override fun clear(): SharedPreferences.Editor {
            ops += { it.clear() }
            return this
        }

        override fun commit(): Boolean = try {
            vault.update(slot, applyOps(ops.toList()))
            true
        } catch (e: GrimActiveStorageException) {
            false
        } catch (e: IOException) {
            false
        }

        override fun apply() {
            vault.update(slot, applyOps(ops.toList()))
        }

        private fun unsupported(): SharedPreferences.Editor {
            throw GrimActiveStorageException("Only strings and booleans are stored in the Grim vault.")
        }
    }
}

private fun applyOps(
    ops: List<(MutableMap<String, Any>) -> Unit>
): (MutableMap<String, Any>) -> Unit = { map -> ops.forEach { it(map) } }
