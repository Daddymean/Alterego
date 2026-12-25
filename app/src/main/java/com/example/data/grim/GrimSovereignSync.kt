package com.example.data.grim

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.math.BigDecimal
import java.nio.CharBuffer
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
import org.json.JSONArray
import org.json.JSONObject

// Zero-plaintext E2EE delta sync (GRIMSYNC1) for Sovereign Soul verbatim archives
// and unified full-stack Shamir k-of-n disaster recovery across GrimActiveVault,
// GrimSovereignSoul, and GrimFieldSourcing catalogs/drafts.

private const val SYNC_MAGIC = "GRIMSYNC1"
private val SYNC_MAGIC_BYTES = SYNC_MAGIC.toByteArray(Charsets.US_ASCII)
private const val SYNC_VERSION: Byte = 1
private const val SYNC_SALT_BYTES = 16
private const val SYNC_IV_BYTES = 12
private const val SYNC_GCM_TAG_BITS = 128
private const val SYNC_KEY_BITS = 256
internal const val GRIM_SYNC_DEFAULT_ITERATIONS = 210_000
private const val SYNC_MIN_ITERATIONS = 100_000
private const val SYNC_MAX_ITERATIONS = 2_000_000
private const val SYNC_MIN_SECRET_LENGTH = 12
private const val SYNC_MAX_BYTES = 4 * 1024 * 1024
private val SYNC_HEADER_BYTES = SYNC_MAGIC_BYTES.size + 1 + Int.SIZE_BYTES + SYNC_SALT_BYTES + SYNC_IV_BYTES
private val SYNC_MIN_BYTES = SYNC_HEADER_BYTES + SYNC_GCM_TAG_BITS / 8 + 2

private const val KIND_SOUL_META = "__grim_soul_meta"
private const val KIND_SOUL_REC = "__grim_soul_rec"
private const val KIND_CAT_COMP = "__grim_cat_comp"
private const val KIND_CAT_DRAFT = "__grim_cat_draft"
private const val KEY_SOUL_ANCHOR = "anchor"

internal data class GrimSoulDeltaSummary(
    val fromSeqExclusive: Long,
    val exportedCount: Int,
    val headSeq: Long,
    val headSha256: String,
)

internal fun exportSoulDelta(
    soul: GrimSovereignSoul,
    sinceSeq: Long,
    secret: CharArray,
    iterations: Int = GRIM_SYNC_DEFAULT_ITERATIONS,
): Pair<ByteArray, GrimSoulDeltaSummary> {
    if (sinceSeq < 0L) throw GrimRecoveryException("Sync cursor sinceSeq must be non-negative.")
    if (iterations !in SYNC_MIN_ITERATIONS..SYNC_MAX_ITERATIONS) {
        throw GrimRecoveryException("Sync iteration count out of range.")
    }
    val verification = soul.verifyIntegrity()
    if (!verification.valid) {
        throw GrimRecoveryException("Local Sovereign Soul chain is broken at seq #${verification.brokenAtSeq}.")
    }
    val snapshot = soul.snapshot()
    val delta = snapshot.records.filter { it.seq > sinceSeq }
    val arr = JSONArray()
    for (r in delta) {
        arr.put(grimSoulRecordToJson(r))
    }
    val headSeq = snapshot.records.lastOrNull()?.seq ?: 0L
    val payload = JSONObject()
        .put("sinceSeq", sinceSeq)
        .put("headSeq", headSeq)
        .put("headSha256", verification.headSha256)
        .put("records", arr)
        .toString()
        .toByteArray(Charsets.UTF_8)
    val normalized = validateSyncSecret(secret)
    return try {
        if (payload.size + SYNC_HEADER_BYTES + SYNC_GCM_TAG_BITS / 8 > SYNC_MAX_BYTES) {
            throw GrimRecoveryException("Delta packet exceeds maximum sync size.")
        }
        val random = SecureRandom()
        val salt = ByteArray(SYNC_SALT_BYTES).also(random::nextBytes)
        val iv = ByteArray(SYNC_IV_BYTES).also(random::nextBytes)
        val header = ByteArrayOutputStream().also { out ->
            DataOutputStream(out).apply {
                write(SYNC_MAGIC_BYTES)
                writeByte(SYNC_VERSION.toInt())
                writeInt(iterations)
                write(salt)
                write(iv)
                flush()
            }
        }.toByteArray()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.ENCRYPT_MODE,
            deriveSyncKey(normalized, salt, iterations),
            GCMParameterSpec(SYNC_GCM_TAG_BITS, iv),
        )
        cipher.updateAAD(header)
        val ciphertext = cipher.doFinal(payload)
        val packet = header + ciphertext
        packet to GrimSoulDeltaSummary(
            fromSeqExclusive = sinceSeq,
            exportedCount = delta.size,
            headSeq = headSeq,
            headSha256 = verification.headSha256,
        )
    } finally {
        Arrays.fill(payload, 0)
        Arrays.fill(normalized, '\u0000')
    }
}

internal fun importSoulDelta(
    packet: ByteArray,
    secret: CharArray,
    targetSoul: GrimSovereignSoul,
): Int {
    if (packet.size < SYNC_MIN_BYTES || packet.size > SYNC_MAX_BYTES) {
        throw GrimRecoveryException("Sync delta packet size is invalid.")
    }
    val normalized = validateSyncSecret(secret)
    try {
        val header = packet.copyOfRange(0, SYNC_HEADER_BYTES)
        val input = DataInputStream(ByteArrayInputStream(header))
        val magic = ByteArray(SYNC_MAGIC_BYTES.size).also(input::readFully)
        if (!magic.contentEquals(SYNC_MAGIC_BYTES)) {
            throw GrimRecoveryException("Not a Grim Sovereign sync delta packet.")
        }
        val version = input.readByte()
        if (version != SYNC_VERSION) {
            throw GrimRecoveryException("Unsupported sync packet version $version.")
        }
        val iterations = input.readInt()
        if (iterations !in SYNC_MIN_ITERATIONS..SYNC_MAX_ITERATIONS) {
            throw GrimRecoveryException("Sync iteration count out of range.")
        }
        val salt = ByteArray(SYNC_SALT_BYTES).also(input::readFully)
        val iv = ByteArray(SYNC_IV_BYTES).also(input::readFully)

        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.DECRYPT_MODE,
            deriveSyncKey(normalized, salt, iterations),
            GCMParameterSpec(SYNC_GCM_TAG_BITS, iv),
        )
        cipher.updateAAD(header)
        val plaintext = try {
            cipher.doFinal(packet.copyOfRange(SYNC_HEADER_BYTES, packet.size))
        } catch (_: AEADBadTagException) {
            throw GrimRecoveryException("Wrong sync secret or tampered delta packet.")
        }
        return try {
            val root = try {
                JSONObject(String(plaintext, Charsets.UTF_8))
            } catch (_: Exception) {
                throw GrimRecoveryException("Malformed sync delta JSON payload.")
            }
            val arr = root.optJSONArray("records")
                ?: throw GrimRecoveryException("Sync delta payload missing records array.")
            val records = buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i)
                        ?: throw GrimRecoveryException("Malformed record in sync delta payload.")
                    val rec = grimSoulRecordFromJson(obj)
                        ?: throw GrimRecoveryException("Unknown verbatim record kind in sync delta payload.")
                    add(rec)
                }
            }
            targetSoul.appendVerifiedDelta(records)
        } finally {
            Arrays.fill(plaintext, 0)
        }
    } finally {
        Arrays.fill(normalized, '\u0000')
    }
}

private fun validateSyncSecret(secret: CharArray): CharArray {
    val chars = CharBuffer.wrap(secret)
    val normalized = if (Normalizer.isNormalized(chars, Normalizer.Form.NFC)) {
        secret.copyOf()
    } else {
        Normalizer.normalize(chars, Normalizer.Form.NFC).toCharArray()
    }
    if (normalized.size < SYNC_MIN_SECRET_LENGTH ||
        normalized.all { it.isWhitespace() || Character.isSpaceChar(it) }
    ) {
        Arrays.fill(normalized, '\u0000')
        throw GrimRecoveryException("Sync secret must be at least $SYNC_MIN_SECRET_LENGTH non-blank characters.")
    }
    return normalized
}

private fun deriveSyncKey(normalized: CharArray, salt: ByteArray, iterations: Int): SecretKeySpec {
    val spec = try {
        PBEKeySpec(normalized, salt, iterations, SYNC_KEY_BITS)
    } finally {
        Arrays.fill(normalized, '\u0000')
    }
    try {
        val factory = try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        } catch (_: NoSuchAlgorithmException) {
            throw GrimRecoveryException("Sync encryption requires Android 8 (API 26) or newer.")
        }
        val encoded = factory.generateSecret(spec).encoded
        return try {
            SecretKeySpec(encoded, "AES")
        } finally {
            Arrays.fill(encoded, 0)
        }
    } finally {
        spec.clearPassword()
    }
}

internal data class GrimFullStackBundle(
    val archiveBytes: ByteArray,
    val shares: List<String>,
    val summary: GrimArchiveSummary,
    val vaultRecordCount: Int,
    val soulRecordCount: Int,
    val compCount: Int,
    val draftCount: Int,
)

internal object GrimFullStackRecovery {
    fun exportWithShamir(
        vault: GrimRecoveryStore,
        soul: GrimSovereignSoul,
        catalogState: GrimFieldCatalogState = GrimFieldSourcing.exportCatalogSnapshot(),
        threshold: Int = 2,
        totalShares: Int = 3,
        iterations: Int = GRIM_RECOVERY_DEFAULT_ITERATIONS,
    ): GrimFullStackBundle {
        val soulVerification = soul.verifyIntegrity()
        if (!soulVerification.valid) {
            throw GrimRecoveryException("Cannot export recovery bundle: Sovereign Soul chain broken at seq #${soulVerification.brokenAtSeq}.")
        }
        val vaultRecords = vault.records()
        val soulSnapshot = soul.snapshot()
        val combined = ArrayList<GrimRecoveryRecord>(
            vaultRecords.size + soulSnapshot.records.size + catalogState.comps.size + catalogState.drafts.size + 1
        )
        combined.addAll(vaultRecords)
        if (soulSnapshot.records.isNotEmpty() || soulSnapshot.anchorPrevSha256 != GENESIS_HASH) {
            combined.add(GrimRecoveryRecord(KIND_SOUL_META, KEY_SOUL_ANCHOR, soulSnapshot.anchorPrevSha256))
        }
        for (rec in soulSnapshot.records) {
            combined.add(
                GrimRecoveryRecord(
                    kind = KIND_SOUL_REC,
                    key = rec.seq.toString().padStart(12, '0'),
                    value = grimSoulRecordToJson(rec).toString(),
                )
            )
        }
        for (comp in catalogState.comps) {
            val json = JSONObject()
                .put("id", comp.id)
                .put("title", comp.title)
                .put("sold", comp.soldPrice.toPlainString())
                .put("low", comp.lowPrice.toPlainString())
                .put("high", comp.highPrice.toPlainString())
                .put("fees", comp.feePercent.toPlainString())
                .put("ship", comp.shipping.toPlainString())
                .put("cond", comp.condition)
                .toString()
            combined.add(GrimRecoveryRecord(KIND_CAT_COMP, comp.id.toString().padStart(12, '0'), json))
        }
        for (draft in catalogState.drafts) {
            val json = JSONObject()
                .put("id", draft.id)
                .put("source", draft.source)
                .put("cue", draft.cue.name)
                .put("ceiling", draft.ceilingLabel)
                .put("summary", draft.summary)
                .put("note", draft.note)
                .put("ts", draft.timestampMs)
                .toString()
            combined.add(GrimRecoveryRecord(KIND_CAT_DRAFT, draft.id.toString().padStart(12, '0'), json))
        }

        val ceremony = GrimShamirRecovery.createCeremony(threshold = threshold, totalShares = totalShares)
        val (archiveBytes, summary) = try {
            grimExportRecoveryArchive(combined, ceremony.passphrase, iterations = iterations)
        } finally {
            Arrays.fill(ceremony.passphrase, '\u0000')
        }
        return GrimFullStackBundle(
            archiveBytes = archiveBytes,
            shares = ceremony.shares,
            summary = summary,
            vaultRecordCount = vaultRecords.size,
            soulRecordCount = soulSnapshot.records.size,
            compCount = catalogState.comps.size,
            draftCount = catalogState.drafts.size,
        )
    }

    fun restoreWithShamir(
        archiveBytes: ByteArray,
        shares: Collection<String>,
        targetVault: GrimRecoveryStore,
        targetSoul: GrimSovereignSoul,
        currentCatalog: () -> GrimFieldCatalogState = GrimFieldSourcing::exportCatalogSnapshot,
        installCatalogIfEmpty: (GrimFieldCatalogState) -> Boolean = GrimFieldSourcing::restoreCatalogIfEmpty,
    ): GrimArchiveSummary {
        if (targetVault.records().isNotEmpty() || !targetSoul.isEmpty()) {
            throw GrimRecoveryException("Full-stack restore target is not empty; refusing to replace existing data.")
        }
        val existingCat = currentCatalog()
        if (existingCat.comps.isNotEmpty() || existingCat.drafts.isNotEmpty()) {
            throw GrimRecoveryException("Field catalog target is not empty; refusing to replace existing data.")
        }

        val passphrase = GrimShamirRecovery.recoverPassphrase(shares)
        val staging = GrimInMemoryRecoveryStore()
        val summary = try {
            grimRestoreRecoveryArchive(archiveBytes, passphrase, staging)
        } finally {
            Arrays.fill(passphrase, '\u0000')
        }

        val vaultRecords = mutableListOf<GrimRecoveryRecord>()
        var soulAnchor = GENESIS_HASH
        val soulRecords = mutableListOf<GrimVerbatimRecord>()
        val comps = mutableListOf<GrimCompRecord>()
        val drafts = mutableListOf<GrimDraftRecord>()

        for (rec in staging.records()) {
            when (rec.kind) {
                KIND_SOUL_META -> if (rec.key == KEY_SOUL_ANCHOR) soulAnchor = rec.value
                KIND_SOUL_REC -> {
                    val parsed = grimSoulRecordFromJson(JSONObject(rec.value))
                        ?: throw GrimRecoveryException("Unknown Sovereign Soul record kind in recovery bundle.")
                    soulRecords.add(parsed)
                }
                KIND_CAT_COMP -> {
                    val o = JSONObject(rec.value)
                    comps.add(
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
                KIND_CAT_DRAFT -> {
                    val o = JSONObject(rec.value)
                    val cue = runCatching { GrimSomaticCue.valueOf(o.getString("cue")) }.getOrDefault(GrimSomaticCue.CAUTION)
                    drafts.add(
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
                else -> vaultRecords.add(rec)
            }
        }

        soulRecords.sortBy { it.seq }
        comps.sortBy { it.id }
        drafts.sortBy { it.id }
        val soulCheck = verifyGrimSoulChain(soulRecords, soulAnchor)
        if (!soulCheck.valid) {
            throw GrimRecoveryException("Sovereign Soul hash chain invalid in recovery bundle (broken at seq #${soulCheck.brokenAtSeq}).")
        }
        val catalogState = GrimFieldCatalogState(
            comps = comps,
            drafts = drafts,
            nextCompId = (comps.maxOfOrNull { it.id } ?: 0L) + 1L,
            nextDraftId = (drafts.maxOfOrNull { it.id } ?: 0L) + 1L,
        )

        if (!targetVault.installIfEmpty(vaultRecords)) {
            throw GrimRecoveryException("Vault target changed during full-stack restore.")
        }
        if (!targetSoul.restoreIfEmpty(GrimSoulSnapshot(soulAnchor, soulRecords))) {
            throw GrimRecoveryException("Sovereign Soul target changed during full-stack restore.")
        }
        if (!installCatalogIfEmpty(catalogState)) {
            throw GrimRecoveryException("Field catalog target changed during full-stack restore.")
        }
        return summary
    }
}
