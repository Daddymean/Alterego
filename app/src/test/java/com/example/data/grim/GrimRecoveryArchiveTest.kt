package com.example.data.grim

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

// PRIV-02: recover a disposable archive first. Synthetic records only; no
// real chat, notes, or bid records are touched. Iterations use the archive
// minimum so the suite stays fast; production default is 600,000.
class GrimRecoveryArchiveTest {

    private val secret = "synthetic-recovery-secret".toCharArray()
    private val iterations = 100_000

    private fun syntheticRecords() = listOf(
        GrimRecoveryRecord("note", "always", "include buyer fees"),
        GrimRecoveryRecord("note", "auction", "premium corrected to 25%"),
        GrimRecoveryRecord(
            "exchange", "0",
            "Lot 42?\nLIMIT \$48 · superseded ~~LIMIT \$52~~"
        ),
        GrimRecoveryRecord("bid", "2", "sell=120 fees=18 ship=12 profit=30 premium=25 limit=48")
    )

    private fun export(records: List<GrimRecoveryRecord> = syntheticRecords()) =
        grimExportRecoveryArchive(records, secret, iterations)

    private fun expectFailure(block: () -> Unit) {
        try {
            block()
            fail("Expected GrimRecoveryException")
        } catch (expected: GrimRecoveryException) {
            // Expected path.
        }
    }

    private fun archiveBoundary(lastLength: Int): List<GrimRecoveryRecord> = List(64) { index ->
        GrimRecoveryRecord("n", index.toString().padStart(2, '0'),
            "x".repeat(if (index == 63) lastLength else 65_536))
    }

    @Test fun exactlyFourMiBOfSealedArchiveRoundTrips() {
        val records = archiveBoundary(62_435)
        val (archive, summary) = export(records)
        assertEquals(4 * 1024 * 1024, archive.size)
        val store = GrimInMemoryRecoveryStore()
        assertEquals(summary, grimRestoreRecoveryArchive(archive, secret, store))
        assertEquals(records, store.records())
    }

    @Test fun exportRejectsAnArchiveOneByteAboveTheRestoreLimit() {
        expectFailure { export(archiveBoundary(62_436)) }
    }

    @Test fun roundTripRestoresCountsAndHashes() {
        val records = syntheticRecords()
        val (archive, exportSummary) = export(records)
        // Clean installation: empty store, no Keystore, only the secret.
        val store = GrimInMemoryRecoveryStore()
        val restoreSummary = grimRestoreRecoveryArchive(archive, secret, store)
        assertEquals(records, store.records())
        assertEquals(exportSummary, restoreSummary)
        assertEquals(records.size, restoreSummary.recordCount)
        assertEquals(64, restoreSummary.recordsSha256.length)
    }

    @Test fun emptyArchiveRoundTrips() {
        val (archive, summary) = export(emptyList())
        val store = GrimInMemoryRecoveryStore()
        assertEquals(summary, grimRestoreRecoveryArchive(archive, secret, store))
        assertTrue(store.records().isEmpty())
    }

    @Test fun wrongSecretChangesNothing() {
        val (archive, _) = export()
        val store = GrimInMemoryRecoveryStore()
        expectFailure {
            grimRestoreRecoveryArchive(archive, "wrong-recovery-secret".toCharArray(), store)
        }
        assertTrue(store.records().isEmpty())
    }

    @Test fun alteredArchiveChangesNothing() {
        val (archive, _) = export()
        // Flip one bit in the ciphertext, then one in the header: GCM plus
        // header-as-AAD must reject both.
        for (index in listOf(archive.lastIndex, 12)) {
            val altered = archive.copyOf()
            altered[index] = (altered[index].toInt() xor 1).toByte()
            val store = GrimInMemoryRecoveryStore()
            expectFailure { grimRestoreRecoveryArchive(altered, secret, store) }
            assertTrue(store.records().isEmpty())
        }
    }

    @Test fun truncatedArchiveChangesNothing() {
        val (archive, _) = export()
        for (cut in listOf(0, 8, archive.size / 2, archive.size - 1)) {
            val store = GrimInMemoryRecoveryStore()
            expectFailure {
                grimRestoreRecoveryArchive(archive.copyOf(cut), secret, store)
            }
            assertTrue(store.records().isEmpty())
        }
    }

    // 42..92 bytes is past the 41-byte header but shorter than header + tag +
    // empty payload. Rejection is the size check, before PBKDF2 or GCM, even
    // when the header claims the maximum in-range iteration count.
    @Test fun archivesShorterThanTheSealedMinimumFailBeforeKeyDerivation() {
        val (emptyArchive, _) = export(emptyList())
        assertEquals(93, emptyArchive.size)
        for (length in 42..92) {
            val truncated = ByteArray(length)
            emptyArchive.copyInto(truncated, endIndex = length)
            val claimed = 2_000_000
            truncated[9] = (claimed ushr 24).toByte()
            truncated[10] = (claimed ushr 16).toByte()
            truncated[11] = (claimed ushr 8).toByte()
            truncated[12] = claimed.toByte()
            val store = GrimInMemoryRecoveryStore()
            try {
                grimRestoreRecoveryArchive(truncated, secret, store)
                fail("Accepted a $length-byte archive")
            } catch (expected: GrimRecoveryException) {
                assertEquals("Archive size is not plausible.", expected.message)
            }
            assertTrue(store.records().isEmpty())
        }
    }

    @Test fun unknownVersionAndGarbageAreRejected() {
        val (archive, _) = export()
        val futureVersion = archive.copyOf()
        futureVersion[8] = 99
        expectFailure {
            grimRestoreRecoveryArchive(futureVersion, secret, GrimInMemoryRecoveryStore())
        }
        expectFailure {
            grimRestoreRecoveryArchive(
                ByteArray(256) { it.toByte() }, secret, GrimInMemoryRecoveryStore()
            )
        }
    }

    @Test fun restoreRefusesNonEmptyStoreAndKeepsExistingData() {
        val (archive, _) = export()
        val existing = listOf(GrimRecoveryRecord("note", "keep", "do not replace me"))
        val store = GrimInMemoryRecoveryStore()
        assertTrue(store.installIfEmpty(existing))
        expectFailure { grimRestoreRecoveryArchive(archive, secret, store) }
        assertEquals(existing, store.records())
    }

    @Test fun writeDuringRestoreIsNeverReplaced() {
        val (archive, _) = export()
        val target = GrimInMemoryRecoveryStore()
        val concurrent = listOf(GrimRecoveryRecord("note", "new", "arrived during restore"))
        val racingStore = object : GrimRecoveryStore {
            override fun records() = target.records()
            override fun installIfEmpty(records: List<GrimRecoveryRecord>): Boolean {
                // Deterministically put a writer between preflight and commit.
                assertTrue(target.installIfEmpty(concurrent))
                return target.installIfEmpty(records)
            }
        }
        expectFailure { grimRestoreRecoveryArchive(archive, secret, racingStore) }
        assertEquals(concurrent, target.records())
    }

    @Test fun snapshotsDoNotExposeTheInstalledList() {
        val original = syntheticRecords()
        val input = original.toMutableList()
        val target = GrimInMemoryRecoveryStore()
        assertTrue(target.installIfEmpty(input))
        input.clear()
        val snapshot = target.records()
        assertTrue(snapshot !== target.records())
        assertEquals(original, target.records())
        assertTrue(!target.installIfEmpty(emptyList()))
        assertEquals(original, target.records())
    }

    @Test fun shortSecretAndDuplicateRecordsAreRefusedAtExport() {
        expectFailure {
            grimExportRecoveryArchive(syntheticRecords(), "short".toCharArray(), iterations)
        }
        val duplicate = syntheticRecords() + syntheticRecords().first()
        expectFailure { grimExportRecoveryArchive(duplicate, secret, iterations) }
    }

    @Test fun hostileIterationCountsAreRejected() {
        // A tampered header claiming a downgraded or absurd derivation must
        // fail before any key work happens.
        val (archive, _) = export()
        for (claimed in listOf(1, 99_999, 2_000_001, Int.MAX_VALUE)) {
            val tampered = archive.copyOf()
            tampered[9] = (claimed ushr 24).toByte()
            tampered[10] = (claimed ushr 16).toByte()
            tampered[11] = (claimed ushr 8).toByte()
            tampered[12] = claimed.toByte()
            expectFailure {
                grimRestoreRecoveryArchive(tampered, secret, GrimInMemoryRecoveryStore())
            }
        }
    }

    @Test fun unicodeAndBoundarySizedValuesRoundTrip() {
        val records = listOf(
            GrimRecoveryRecord("note", "unicode", "café — ~~\$52~~ → \$48 🎲"),
            GrimRecoveryRecord("exchange", "big", "x".repeat(65_536))
        )
        val (archive, summary) = export(records)
        val store = GrimInMemoryRecoveryStore()
        assertEquals(summary, grimRestoreRecoveryArchive(archive, secret, store))
        assertEquals(records, store.records())
    }
}
