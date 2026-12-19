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

        fun open(
            directory: File,
            sdkInt: Int,
            legacy: GrimLegacyVault = GrimLegacyVault.EMPTY,
            key: SecretKey? = null,
            writer: GrimDurableWriter = GrimDurableWriter(),
            afterWrite: ((File) -> Unit)? = null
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
}

private fun DataOutputStream.writeSlot(entries: Map<String, Any>) {
    writeInt(entries.size)
    for ((key, value) in entries.entries.sortedBy { it.key }) {
        val keyBytes = key.grimUtf8Bytes()
        writeInt(keyBytes.size)
        write(keyBytes)
        when (value) {
            is String -> {
                writeByte(TYPE_STRING.toInt())
                val bytes = value.grimUtf8Bytes()
                writeInt(bytes.size)
                write(bytes)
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
        val key = ByteArray(keyLength).also(::readFully).grimUtf8String()
        if (key.length > MAX_KEY_CHARS || key in entries) {
            throw GrimActiveStorageException("Encrypted store payload is damaged.")
        }
        val value: Any = when (readByte()) {
            TYPE_STRING -> {
                val valueLength = readInt()
                if (valueLength !in 0..(MAX_VALUE_CHARS * 3) || valueLength > available()) {
                    throw GrimActiveStorageException("Encrypted store payload is damaged.")
                }
                val text = ByteArray(valueLength).also(::readFully).grimUtf8String()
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

private fun GrimActiveDocument.toRecords(): List<GrimRecoveryRecord> {
    val records = ArrayList<GrimRecoveryRecord>()
    fun add(kind: String, entries: Map<String, Any>) {
        for ((key, value) in entries.entries.sortedBy { it.key }) {
            val encoded = when (value) {
                is String -> "s:$value"
                is Boolean -> if (value) "b:true" else "b:false"
                else -> throw GrimActiveStorageException("Unsupported stored value.")
            }
            records += GrimRecoveryRecord(kind, key, encoded)
        }
    }
    add(GRIM_MEMORY_PREFS, memory)
    add(GRIM_CHAT_PREFS, chat)
    return records
}

private fun documentFrom(records: List<GrimRecoveryRecord>): GrimActiveDocument {
    val memory = linkedMapOf<String, Any>()
    val chat = linkedMapOf<String, Any>()
    for (record in records) {
        val target = when (record.kind) {
            GRIM_MEMORY_PREFS -> memory
            GRIM_CHAT_PREFS -> chat
            else -> throw GrimActiveStorageException("Unknown store in archive.")
        }
        if (record.key.isEmpty() || record.key in target) {
            throw GrimActiveStorageException("Invalid or duplicate record.")
        }
        val value: Any = when {
            record.value.startsWith("s:") -> record.value.substring(2)
            record.value == "b:true" -> true
            record.value == "b:false" -> false
            else -> throw GrimActiveStorageException("Unknown value encoding.")
        }
        target[record.key] = value
    }
    val document = GrimActiveDocument(memory, chat)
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
