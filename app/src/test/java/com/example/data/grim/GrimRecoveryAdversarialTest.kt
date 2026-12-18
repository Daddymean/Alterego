package com.example.data.grim

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.text.Normalizer

// PRIV-02 adversarial coverage for the synthetic recovery archive. Every
// test uses synthetic records only. A failure here is a broken defense:
// truncation and tamper rejection, unambiguous summaries, and recovery-secret
// handling (no silent surrogate rewrite, no NUL-boundary hash collision, NFC
// interoperability, and no blank secret).
class GrimRecoveryAdversarialTest {

    private val secret = "synthetic-recovery-secret".toCharArray()
    private val iterations = 100_000

    private fun records() = listOf(
        GrimRecoveryRecord("note", "alpha", "synthetic value one"),
        GrimRecoveryRecord("exchange", "1", "synthetic café → 🎲"),
    )

    private fun rejects(archive: ByteArray, passphrase: CharArray = secret): String {
        val store = GrimInMemoryRecoveryStore()
        try {
            grimRestoreRecoveryArchive(archive, passphrase, store)
        } catch (e: GrimRecoveryException) {
            assertTrue("store touched", store.records().isEmpty())
            return e.message ?: ""
        } catch (e: Throwable) {
            fail("Non-GrimRecoveryException escaped: " + e.javaClass.name)
        }
        fail("hostile archive accepted")
        return ""
    }

    // Every single-byte truncation must fail closed with the typed error,
    // including ciphertext shorter than the 16-byte GCM tag.
    @Test fun A1_everyTruncationFailsClosedWithTypedError() {
        val (archive, _) = grimExportRecoveryArchive(records(), secret, iterations)
        for (len in 0 until archive.size) {
            rejects(archive.copyOf(len))
        }
    }

    // Bit flips at every header bit and every ciphertext byte fail closed.
    @Test fun A2_everyHeaderBitAndCiphertextByteFlipFailsClosed() {
        val (archive, _) = grimExportRecoveryArchive(records(), secret, iterations)
        val header = 8 + 1 + 4 + 16 + 12
        for (i in 0 until header) {
            for (bit in 0 until 8) {
                val tampered = archive.copyOf()
                tampered[i] = (tampered[i].toInt() xor (1 shl bit)).toByte()
                val claimed = ((tampered[9].toInt() and 0xff) shl 24) or
                    ((tampered[10].toInt() and 0xff) shl 16) or
                    ((tampered[11].toInt() and 0xff) shl 8) or
                    (tampered[12].toInt() and 0xff)
                // Skip slow-but-valid KDF claims; AAD covers them (see A3).
                if (i in 9..12 && claimed > 400_000) continue
                rejects(tampered)
            }
        }
        for (i in header until archive.size) {
            val tampered = archive.copyOf()
            tampered[i] = (tampered[i].toInt() xor 0x01).toByte()
            rejects(tampered)
        }
    }

    // An in-band iteration change (100_000 -> 165_536) is caught by AAD.
    @Test fun A3_inBandIterationChangeIsCaughtByAad() {
        val (archive, _) = grimExportRecoveryArchive(records(), secret, iterations)
        val tampered = archive.copyOf()
        tampered[10] = (tampered[10].toInt() xor 0x01).toByte()
        rejects(tampered)
    }

    @Test fun A4_appendedBytesAndWrongSecretFailClosed() {
        val (archive, _) = grimExportRecoveryArchive(records(), secret, iterations)
        rejects(archive + byteArrayOf(0))
        val near = secret.copyOf()
        near[near.size - 1] = 'X'
        val message = rejects(archive, near)
        assertFalse(message.contains(String(secret)))
    }

    // Two archives of the same data never reuse salt or IV.
    @Test fun A5_saltAndIvNeverRepeat() {
        val seen = HashSet<String>()
        repeat(20) {
            val (archive, _) = grimExportRecoveryArchive(records(), secret, iterations)
            assertTrue(seen.add(archive.copyOfRange(13, 41).joinToString(",")))
        }
    }

    // Lone surrogates are either rejected at export or restored unchanged.
    // The summary is the acceptance check, so it must not pass on altered data.
    @Test fun F1_loneSurrogateIsNotSilentlyRewritten() {
        val original = listOf(GrimRecoveryRecord("note", "k", "a\uD800b"))
        val exported = try {
            grimExportRecoveryArchive(original, secret, iterations)
        } catch (e: GrimRecoveryException) {
            return
        }
        val (archive, exportSummary) = exported
        val store = GrimInMemoryRecoveryStore()
        val restoreSummary = grimRestoreRecoveryArchive(archive, secret, store)
        val sameSummary = exportSummary == restoreSummary
        val sameData = original == store.records()
        assertTrue(
            "summary matched ($sameSummary) but restored value was '" +
                store.records()[0].value + "'",
            sameData
        )
    }

    // The summary hash must distinguish records that only differ by where a
    // NUL sits relative to a field boundary.
    @Test fun F2_summaryDistinguishesNulShiftedFields() {
        val left = listOf(GrimRecoveryRecord("note", "a\u0000b", "c"))
        val right = listOf(GrimRecoveryRecord("note", "a", "b\u0000c"))
        val leftSummary = grimExportRecoveryArchive(left, secret, iterations).second
        val rightSummary = grimExportRecoveryArchive(right, secret, iterations).second
        assertNotEquals("different records produced identical summaries", leftSummary, rightSummary)
    }

    @Test fun F3_nulRecordsStillRoundTripExactly() {
        val records = listOf(GrimRecoveryRecord("note", "a\u0000b", "c\u0000"))
        val (archive, summary) = grimExportRecoveryArchive(records, secret, iterations)
        val store = GrimInMemoryRecoveryStore()
        assertEquals(summary, grimRestoreRecoveryArchive(archive, secret, store))
        assertEquals(records, store.records())
    }

    // The same remembered secret must open the archive in NFC or NFD form.
    @Test fun S1_secretNormalizationDoesNotLockOut() {
        val nfc = Normalizer.normalize("synthetic-café-secret", Normalizer.Form.NFC).toCharArray()
        val nfd = Normalizer.normalize("synthetic-café-secret", Normalizer.Form.NFD).toCharArray()
        val nfcBefore = nfc.copyOf()
        val nfdBefore = nfd.copyOf()
        val (archive, _) = grimExportRecoveryArchive(records(), nfc, iterations)
        val store = GrimInMemoryRecoveryStore()
        try {
            grimRestoreRecoveryArchive(archive, nfd, store)
        } catch (e: GrimRecoveryException) {
            fail("NFD form of the same secret rejected: " + e.message)
        }
        assertTrue(nfc.contentEquals(nfcBefore))
        assertTrue(nfd.contentEquals(nfdBefore))
    }

    @Test fun S2_whitespaceOnlySecretRefused() {
        try {
            grimExportRecoveryArchive(records(), "            ".toCharArray(), iterations)
            fail("12-space secret accepted")
        } catch (e: GrimRecoveryException) {
            // Expected path.
        }
    }

    // NBSP is a Unicode space that Character.isWhitespace does not treat as
    // whitespace. A secret of only NBSP is still blank.
    @Test fun S2_nbspOnlySecretRefused() {
        try {
            grimExportRecoveryArchive(records(), CharArray(12) { '\u00A0' }, iterations)
            fail("12-NBSP secret accepted")
        } catch (e: GrimRecoveryException) {
            // Expected path.
        }
    }

    // Zeroing the secret is the caller's job. Export and restore must not
    // write into the array they were given.
    @Test fun S3_callerSecretBufferUntouched() {
        val passphrase = secret.copyOf()
        val (archive, _) = grimExportRecoveryArchive(records(), passphrase, iterations)
        grimRestoreRecoveryArchive(archive, passphrase, GrimInMemoryRecoveryStore())
        assertTrue(passphrase.contentEquals(secret))
    }

    // Largest-value multi-byte payloads round trip (3-byte and 4-byte UTF-8).
    @Test fun E1_maxFieldMultibyteRoundTrip() {
        val records = listOf(
            GrimRecoveryRecord("note", "euro", "€".repeat(65_536)),
            GrimRecoveryRecord("note", "emoji", "🎲".repeat(32_768)),
            GrimRecoveryRecord("note", "empty", "")
        )
        val (archive, summary) = grimExportRecoveryArchive(records, secret, iterations)
        val store = GrimInMemoryRecoveryStore()
        assertEquals(summary, grimRestoreRecoveryArchive(archive, secret, store))
        assertEquals(records, store.records())
    }

    @Test fun E2_emptyArchiveRoundTrips() {
        val (archive, summary) = grimExportRecoveryArchive(emptyList(), secret, iterations)
        assertEquals(summary, grimRestoreRecoveryArchive(archive, secret, GrimInMemoryRecoveryStore()))
    }

    // Worst-case KDF cost a hostile header can force, and wrong secrets still
    // fail closed at each allowed iteration count.
    @Test fun K1_reportKdfCost() {
        for (rounds in listOf(100_000, 600_000, 2_000_000)) {
            val started = System.nanoTime()
            val (archive, _) = grimExportRecoveryArchive(records(), secret, rounds)
            val exported = System.nanoTime()
            rejects(archive, "wrong-synthetic-secret".toCharArray())
            val rejected = System.nanoTime()
            println(
                "KDF iterations=" + rounds +
                    " export_ms=" + (exported - started) / 1_000_000 +
                    " wrong_secret_restore_ms=" + (rejected - exported) / 1_000_000
            )
        }
    }
}
