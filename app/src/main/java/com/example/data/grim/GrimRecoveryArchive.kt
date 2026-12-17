package com.example.data.grim

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.security.MessageDigest
import java.security.NoSuchAlgorithmException
import java.security.SecureRandom
import java.text.Normalizer
import java.util.Arrays
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

// PRIV-02 (Field Roadmap R2, section 03): recover a disposable archive first.
//
// This is the recovery proof slice only. It exports records into an
// authenticated, encrypted archive sealed with a separate offline recovery
// secret, and restores that archive into a clean, empty store with no
// dependency on the old phone's Keystore. It does not read, write, migrate,
// or change any existing Grim storage: chat history (grim_offline_chat) and
// explicit notes (grim_explicit_memory) keep behaving exactly as before.
// Wiring real records through this path is PRIV-03, which the roadmap gates
// on this restore succeeding first.
//
// Crypto is platform-provided only, never custom: AES-256-GCM for
// authenticated encryption, PBKDF2-HMAC-SHA256 to derive the key from the
// recovery secret. PBKDF2WithHmacSHA256 exists on Android API 26+; on older
// devices this fails closed with a clear error rather than falling back to a
// weaker derivation. The secret is normalized to Unicode NFC before the KDF
// so a composed and a decomposed spelling of the same secret interoperate.
// The caller's char array is never modified; the normalized copy is wiped
// after the key spec is created. A blank secret is refused.
//
// Failure contract: a wrong secret, a blank secret, an altered or truncated
// archive, an unknown version, text that is not well-formed Unicode, or a
// non-empty target store all fail WITHOUT replacing existing data. Restore
// decrypts, parses, and hash-verifies the whole archive in memory before the
// store is touched, and the store swap is a single assignment, so there is
// no half-restored state.

internal class GrimRecoveryException(message: String) : Exception(message)

/**
 * One archivable record. [kind] names the source store (for example "note"
 * or "exchange"), [key] identifies the record inside that store, and [value]
 * is its payload. The PRIV-03 adapter maps Grim's real stores onto these;
 * this slice proves the archive with synthetic records.
 */
internal data class GrimRecoveryRecord(val kind: String, val key: String, val value: String)

/** What an export or restore contained, for count/hash comparison. */
internal data class GrimArchiveSummary(val recordCount: Int, val recordsSha256: String)

/**
 * The restore target. [installIfEmpty] must check emptiness and install the
 * complete record set in the same transaction. Return false without writing
 * if another writer has populated the store during decryption.
 */
internal interface GrimRecoveryStore {
    fun records(): List<GrimRecoveryRecord>
    fun installIfEmpty(records: List<GrimRecoveryRecord>): Boolean
}

/** Clean-install stand-in used by the proof; swap is one assignment. */
internal class GrimInMemoryRecoveryStore : GrimRecoveryStore {
    private var current: List<GrimRecoveryRecord> = emptyList()
    @Synchronized
    override fun records(): List<GrimRecoveryRecord> = current.toList()

    @Synchronized
    override fun installIfEmpty(records: List<GrimRecoveryRecord>): Boolean {
        if (current.isNotEmpty()) return false
        current = records.toList()
        return true
    }
}

private const val ARCHIVE_MAGIC = "GRIMARC1"
private const val ARCHIVE_VERSION = 1
private const val SALT_BYTES = 16
private const val IV_BYTES = 12
private const val GCM_TAG_BITS = 128
private val ARCHIVE_HEADER_BYTES = ARCHIVE_MAGIC.length + 1 + Int.SIZE_BYTES + SALT_BYTES + IV_BYTES
private const val KEY_BITS = 256

// OWASP's current PBKDF2-HMAC-SHA256 guidance is 600,000 iterations. The
// header records the count so it can rise later; restore rejects counts
// outside a sane band so a hostile archive can neither downgrade the
// derivation nor stall the phone with an absurd iteration count.
internal const val GRIM_RECOVERY_DEFAULT_ITERATIONS = 600_000
private const val MIN_ITERATIONS = 100_000
private const val MAX_ITERATIONS = 2_000_000

private const val MIN_SECRET_LENGTH = 12
private const val MAX_ARCHIVE_BYTES = 4 * 1024 * 1024
private val MAX_PLAINTEXT_BYTES = MAX_ARCHIVE_BYTES - ARCHIVE_HEADER_BYTES - GCM_TAG_BITS / 8
private const val MAX_RECORDS = 10_000
private const val MAX_KIND_CHARS = 32
private const val MAX_KEY_CHARS = 128
private const val MAX_VALUE_CHARS = 65_536
private const val SHA256_BYTES = 32

/**
 * Seals [records] into an archive only [secret] can open. The secret is a
 * separate offline recovery secret, never stored by Grim, and this function
 * does not modify [secret]. Returns the archive bytes and the summary a
 * restore must reproduce.
 */
internal fun grimExportRecoveryArchive(
    records: List<GrimRecoveryRecord>,
    secret: CharArray,
    iterations: Int = GRIM_RECOVERY_DEFAULT_ITERATIONS
): Pair<ByteArray, GrimArchiveSummary> {
    requireSecret(secret)
    if (iterations !in MIN_ITERATIONS..MAX_ITERATIONS) {
        throw GrimRecoveryException("Iteration count out of range.")
    }
    val plaintext = encodeRecords(records)
    val random = SecureRandom()
    val salt = ByteArray(SALT_BYTES).also(random::nextBytes)
    val iv = ByteArray(IV_BYTES).also(random::nextBytes)
    val header = ByteArrayOutputStream().also { bytes ->
        DataOutputStream(bytes).apply {
            write(ARCHIVE_MAGIC.toByteArray(Charsets.US_ASCII))
            writeByte(ARCHIVE_VERSION)
            writeInt(iterations)
            write(salt)
            write(iv)
            flush()
        }
    }.toByteArray()
    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
    cipher.init(
        Cipher.ENCRYPT_MODE,
        deriveKey(secret, salt, iterations),
        GCMParameterSpec(GCM_TAG_BITS, iv)
    )
    // The header is authenticated as associated data: altering the version,
    // iteration count, salt, or IV fails decryption like any other tamper.
    cipher.updateAAD(header)
    val ciphertext = cipher.doFinal(plaintext)
    return header + ciphertext to summarize(records)
}

/**
 * Restores [archive] into [store], which must be empty (clean install).
 * Everything is decrypted and verified before the store changes; any
 * failure leaves the store exactly as it was. Returns the summary of what
 * landed, to compare against the export summary. Does not modify [secret].
 */
internal fun grimRestoreRecoveryArchive(
    archive: ByteArray,
    secret: CharArray,
    store: GrimRecoveryStore
): GrimArchiveSummary {
    requireSecret(secret)
    if (store.records().isNotEmpty()) {
        throw GrimRecoveryException(
            "Restore target is not empty; refusing to replace existing data."
        )
    }
    val records = decodeArchive(archive, secret)
    val summary = summarize(records)
    if (!store.installIfEmpty(records)) {
        throw GrimRecoveryException("Restore target changed. No records were replaced.")
    }
    return summary
}

private fun requireSecret(secret: CharArray) {
    val normalized = normalizedSecret(secret)
    try {
        if (normalized.size < MIN_SECRET_LENGTH) {
            throw GrimRecoveryException(
                "Recovery secret must be at least $MIN_SECRET_LENGTH characters."
            )
        }
        if (normalized.all { it.isWhitespace() }) {
            throw GrimRecoveryException("Recovery secret must not be blank.")
        }
    } finally {
        wipe(normalized)
    }
}

private fun deriveKey(secret: CharArray, salt: ByteArray, iterations: Int): SecretKeySpec {
    val normalized = normalizedSecret(secret)
    val spec = try {
        PBEKeySpec(normalized, salt, iterations, KEY_BITS)
    } finally {
        // The spec clones the password. Wipe this copy immediately; the
        // caller's array is a different object and stays intact.
        wipe(normalized)
    }
    try {
        val factory = try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        } catch (e: NoSuchAlgorithmException) {
            throw GrimRecoveryException(
                "Recovery archives require Android 8 (API 26) or newer."
            )
        }
        return SecretKeySpec(factory.generateSecret(spec).encoded, "AES")
    } finally {
        spec.clearPassword()
    }
}

private fun normalizedSecret(secret: CharArray): CharArray =
    Normalizer.normalize(String(secret), Normalizer.Form.NFC).toCharArray()

private fun wipe(chars: CharArray) {
    Arrays.fill(chars, '\u0000')
}

// Plaintext layout: record count, then per record the kind/key/value as
// length-prefixed strict UTF-8 followed by that record's SHA-256, then the
// SHA-256 of all record hashes. Each record hash is the record index plus
// the three fields as length-prefixed UTF-8, so a NUL inside a field cannot
// slide into the next field and still match. Unpaired surrogates are
// rejected instead of being stored or hashed as '?'. Counts and hashes are
// compared after restore, per the roadmap, on top of GCM's own authentication.
private fun encodeRecords(records: List<GrimRecoveryRecord>): ByteArray {
    if (records.size > MAX_RECORDS) {
        throw GrimRecoveryException("Too many records for one archive.")
    }
    val seen = HashSet<Pair<String, String>>()
    val hashes = ArrayList<ByteArray>(records.size)
    val body = ByteArrayOutputStream()
    DataOutputStream(body).apply {
        writeInt(records.size)
        for ((index, record) in records.withIndex()) {
            validateRecord(record)
            if (!seen.add(record.kind to record.key)) {
                throw GrimRecoveryException(
                    "Duplicate record."
                )
            }
            val fields = listOf(record.kind, record.key, record.value).map { it.toStrictUtf8() }
            val recordBytes = fields.sumOf { Int.SIZE_BYTES + it.size } + SHA256_BYTES
            // Reserve the final aggregate digest before writing this record.
            if (body.size() + recordBytes + SHA256_BYTES > MAX_PLAINTEXT_BYTES) {
                throw GrimRecoveryException("Records exceed one archive's size limit.")
            }
            fields.forEach { writeField(it) }
            val hash = recordHash(record, index)
            hashes.add(hash)
            write(hash)
        }
        write(totalHash(hashes))
        flush()
    }
    return body.toByteArray()
}

private fun decodeArchive(archive: ByteArray, secret: CharArray): List<GrimRecoveryRecord> {
    val headerBytes = ARCHIVE_HEADER_BYTES
    if (archive.size <= headerBytes || archive.size > MAX_ARCHIVE_BYTES) {
        throw GrimRecoveryException("Archive size is not plausible.")
    }
    val header = archive.copyOfRange(0, headerBytes)
    val input = DataInputStream(ByteArrayInputStream(header))
    val magic = ByteArray(ARCHIVE_MAGIC.length).also(input::readFully)
    if (!magic.contentEquals(ARCHIVE_MAGIC.toByteArray(Charsets.US_ASCII))) {
        throw GrimRecoveryException("Not a Grim recovery archive.")
    }
    val version = input.readByte().toInt()
    if (version != ARCHIVE_VERSION) {
        throw GrimRecoveryException("Unsupported archive version $version.")
    }
    val iterations = input.readInt()
    if (iterations !in MIN_ITERATIONS..MAX_ITERATIONS) {
        throw GrimRecoveryException("Archive iteration count out of range.")
    }
    val salt = ByteArray(SALT_BYTES).also(input::readFully)
    val iv = ByteArray(IV_BYTES).also(input::readFully)

    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
    cipher.init(
        Cipher.DECRYPT_MODE,
        deriveKey(secret, salt, iterations),
        GCMParameterSpec(GCM_TAG_BITS, iv)
    )
    cipher.updateAAD(header)
    val plaintext = try {
        cipher.doFinal(archive.copyOfRange(headerBytes, archive.size))
    } catch (e: AEADBadTagException) {
        // Wrong secret and altered archive are indistinguishable here, and
        // the message keeps it that way.
        throw GrimRecoveryException("Wrong recovery secret or altered archive.")
    }
    return decodeRecords(plaintext)
}

private fun decodeRecords(plaintext: ByteArray): List<GrimRecoveryRecord> {
    val input = DataInputStream(ByteArrayInputStream(plaintext))
    try {
        val count = input.readInt()
        if (count !in 0..MAX_RECORDS) {
            throw GrimRecoveryException("Archive record count out of range.")
        }
        val records = ArrayList<GrimRecoveryRecord>(count)
        val hashes = ArrayList<ByteArray>(count)
        val seen = HashSet<Pair<String, String>>()
        repeat(count) { index ->
            val record = GrimRecoveryRecord(
                kind = input.readField(MAX_KIND_CHARS),
                key = input.readField(MAX_KEY_CHARS),
                value = input.readField(MAX_VALUE_CHARS)
            )
            validateRecord(record)
            if (!seen.add(record.kind to record.key)) {
                throw GrimRecoveryException("Archive holds a duplicate record.")
            }
            val storedHash = ByteArray(SHA256_BYTES).also(input::readFully)
            if (!MessageDigest.isEqual(storedHash, recordHash(record, index))) {
                throw GrimRecoveryException("Archive record hash mismatch.")
            }
            records.add(record)
            hashes.add(storedHash)
        }
        val storedTotal = ByteArray(SHA256_BYTES).also(input::readFully)
        if (!MessageDigest.isEqual(storedTotal, totalHash(hashes))) {
            throw GrimRecoveryException("Archive total hash mismatch.")
        }
        if (input.available() != 0) {
            throw GrimRecoveryException("Archive has trailing bytes.")
        }
        return records
    } catch (e: GrimRecoveryException) {
        throw e
    } catch (e: Exception) {
        // Truncation and malformed lengths land here; all are one failure.
        throw GrimRecoveryException("Archive is damaged or truncated.")
    }
}

private fun validateRecord(record: GrimRecoveryRecord) {
    if (record.kind.isEmpty() || record.kind.length > MAX_KIND_CHARS ||
        record.key.isEmpty() || record.key.length > MAX_KEY_CHARS ||
        record.value.length > MAX_VALUE_CHARS
    ) {
        throw GrimRecoveryException("Record field out of bounds.")
    }
    requireWellFormedUnicode(record.kind)
    requireWellFormedUnicode(record.key)
    requireWellFormedUnicode(record.value)
}

private fun DataOutputStream.writeField(bytes: ByteArray) {
    writeInt(bytes.size)
    write(bytes)
}

private fun DataInputStream.readField(maxChars: Int): String {
    val length = readInt()
    // Well-formed UTF-8 is at most 3 bytes per UTF-16 code unit. Cap before
    // allocating so a hostile length cannot force a huge allocation.
    if (length < 0 || length > maxChars * 3 || length > available()) {
        throw GrimRecoveryException("Archive field length out of bounds.")
    }
    val bytes = ByteArray(length).also(::readFully)
    val value = bytes.toStrictUtf8String()
    if (value.length > maxChars) {
        throw GrimRecoveryException("Archive field out of bounds.")
    }
    return value
}

// Index plus length-prefixed strict UTF-8. A NUL separator is ambiguous
// because fields may contain NUL; hashing the replaced form of an unpaired
// surrogate would let altered text pass the summary check.
private fun recordHash(record: GrimRecoveryRecord, index: Int): ByteArray {
    val digest = MessageDigest.getInstance("SHA-256")
    updateBeInt(digest, index)
    for (field in listOf(record.kind, record.key, record.value)) {
        val bytes = field.toStrictUtf8()
        updateBeInt(digest, bytes.size)
        digest.update(bytes)
    }
    return digest.digest()
}

private fun updateBeInt(digest: MessageDigest, value: Int) {
    digest.update((value ushr 24).toByte())
    digest.update((value ushr 16).toByte())
    digest.update((value ushr 8).toByte())
    digest.update(value.toByte())
}

private fun totalHash(hashes: List<ByteArray>): ByteArray {
    val digest = MessageDigest.getInstance("SHA-256")
    hashes.forEach(digest::update)
    return digest.digest()
}

private fun summarize(records: List<GrimRecoveryRecord>): GrimArchiveSummary =
    GrimArchiveSummary(
        recordCount = records.size,
        recordsSha256 = totalHash(records.mapIndexed { index, record -> recordHash(record, index) })
            .joinToString("") { "%02x".format(it) }
    )

private fun requireWellFormedUnicode(text: String) {
    var index = 0
    while (index < text.length) {
        val c = text[index]
        if (c.isHighSurrogate()) {
            val next = index + 1
            if (next >= text.length || !text[next].isLowSurrogate()) {
                throw GrimRecoveryException("Record text contains an unpaired surrogate.")
            }
            index += 2
        } else if (c.isLowSurrogate()) {
            throw GrimRecoveryException("Record text contains an unpaired surrogate.")
        } else {
            index++
        }
    }
}

private fun String.toStrictUtf8(): ByteArray {
    requireWellFormedUnicode(this)
    val bytes = encodeUtf8(this)
    if (decodeUtf8(bytes) != this) {
        throw GrimRecoveryException("Record text is not valid Unicode.")
    }
    return bytes
}

private fun ByteArray.toStrictUtf8String(): String {
    val value = decodeUtf8(this)
    requireWellFormedUnicode(value)
    return value
}

private fun encodeUtf8(text: String): ByteArray {
    try {
        val encoded = Charsets.UTF_8.newEncoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .encode(CharBuffer.wrap(text))
        val bytes = ByteArray(encoded.remaining())
        encoded.get(bytes)
        return bytes
    } catch (e: CharacterCodingException) {
        throw GrimRecoveryException("Record text is not valid Unicode.")
    }
}

private fun decodeUtf8(bytes: ByteArray): String {
    try {
        return Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes))
            .toString()
    } catch (e: CharacterCodingException) {
        throw GrimRecoveryException("Archive text is not valid Unicode.")
    }
}
