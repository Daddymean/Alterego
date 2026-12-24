package com.example.data.grim

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GrimShamirRecoveryTest {

    @Test
    fun anyKSharesReconstructExactSecretWhileFewerSharesOrTamperedCrcFailClosed() {
        val secret = ByteArray(32) { i -> ((i * 37 + 11) and 0xFF).toByte() }
        val shares = GrimShamirRecovery.split(secret, threshold = 3, totalShares = 5)
        assertEquals(5, shares.size)
        assertTrue(shares.all { it.startsWith("GRIM1-3OF5-") })

        val combos = listOf(
            listOf(0, 1, 2),
            listOf(0, 2, 4),
            listOf(1, 3, 4),
            listOf(2, 3, 4),
            listOf(0, 1, 3),
        )
        for (combo in combos) {
            val picked = combo.map { shares[it] }
            assertArrayEquals("Combo $combo failed to reconstruct", secret, GrimShamirRecovery.combine(picked))
        }

        // Case-insensitive & whitespace-tolerant input still recovers.
        val formatted = listOf(shares[0].lowercase(), "  ${shares[2]}  ", shares[4])
        assertArrayEquals(secret, GrimShamirRecovery.combine(formatted))

        // Fewer than k shares must fail closed.
        assertTrue(runCatching { GrimShamirRecovery.combine(listOf(shares[0], shares[1])) }.exceptionOrNull() is GrimRecoveryException)

        // Duplicate share indices must fail closed.
        assertTrue(runCatching { GrimShamirRecovery.combine(listOf(shares[0], shares[0], shares[1])) }.exceptionOrNull() is GrimRecoveryException)

        // Single-character flip must fail CRC32 check.
        val parts = shares[0].split('-')
        val hexFlipped = parts[3].replaceRange(0, 1, if (parts[3][0] == '0') "1" else "0")
        val corrupted = (parts.subList(0, 3) + hexFlipped + parts[4]).joinToString("-")
        assertTrue(
            runCatching { GrimShamirRecovery.combine(listOf(corrupted, shares[1], shares[2])) }.exceptionOrNull()
                is GrimRecoveryException
        )
    }

    @Test
    fun endToEndCeremonyRestoresEncryptedVaultOntoCleanStoreFromTwoOfThreePaperShares() {
        val ceremony = GrimShamirRecovery.createCeremony(threshold = 2, totalShares = 3)
        assertEquals(3, ceremony.shares.size)
        assertTrue(ceremony.passphrase.size >= 12)

        val records = listOf(
            GrimRecoveryRecord("note", "auction", "include 25% buyer premium"),
            GrimRecoveryRecord("exchange", "1", "Lot 42 limit is $48"),
            GrimRecoveryRecord("soul", "1", "Immutable verbatim entry"),
        )
        val (archive, exportSummary) = grimExportRecoveryArchive(
            records = records,
            secret = ceremony.passphrase,
            iterations = 100_000,
        )
        // Wipe original in-memory passphrase immediately like a completed key ceremony.
        ceremony.passphrase.fill('\u0000')

        val recoveredPassphrase = GrimShamirRecovery.recoverPassphrase(listOf(ceremony.shares[0], ceremony.shares[2]))
        try {
            val cleanStore = GrimInMemoryRecoveryStore()
            val restoreSummary = grimRestoreRecoveryArchive(archive, recoveredPassphrase, cleanStore)
            assertEquals(exportSummary, restoreSummary)
            assertEquals(records, cleanStore.records())
        } finally {
            recoveredPassphrase.fill('\u0000')
        }
    }
}
