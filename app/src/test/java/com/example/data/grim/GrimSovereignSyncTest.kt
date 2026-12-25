package com.example.data.grim

import java.math.BigDecimal
import java.nio.file.Files
import javax.crypto.KeyGenerator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class GrimSovereignSyncTest {
    private fun softwareAesKey() =
        KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    @Test
    fun slidingWindowBeyond2000RecordsPreservesChainIntegrityAcrossColdReopen() {
        val dir = Files.createTempDirectory("grim_soul_window").toFile()
        try {
            val key = softwareAesKey()
            var now = 1_766_000_000_000L
            // Use fast batch save to stay well under test timeout while exercising the exact 2000+ eviction boundary.
            val memStore = InMemoryGrimSovereignSoulStore()
            val soul = GrimSovereignSoul(store = memStore, clock = { now++ })
            for (i in 1..2_005) {
                soul.append(
                    kind = GrimVerbatimKind.VOICE_NOTE,
                    title = "n$i",
                    body = if (i == 2_005) "final omega watch lot 2005" else "entry $i",
                    tags = listOf("w"),
                )
            }
            assertEquals(2_000, soul.records().size)
            assertEquals(6L, soul.records().first().seq)
            assertEquals(2_005L, soul.records().last().seq)
            val memCheck = soul.verifyIntegrity()
            assertTrue("Sliding window chain must remain VALID: $memCheck", memCheck.valid)

            // Persist the trimmed v2 snapshot through EncryptedFileGrimSovereignSoulStore and cold-reopen.
            val diskStore = EncryptedFileGrimSovereignSoulStore(dir, keyProvider = { key })
            diskStore.saveSnapshot(soul.snapshot())
            val reopened = GrimSovereignSoul(store = EncryptedFileGrimSovereignSoulStore(dir, keyProvider = { key }), clock = { now++ })
            val reopenedCheck = reopened.verifyIntegrity()
            assertTrue("Reopened v2 snapshot chain must remain VALID: $reopenedCheck", reopenedCheck.valid)
            assertEquals(6L, reopened.records().first().seq)
            assertTrue(reopened.search("omega 2005").any { it.seq == 2_005L })
            assertTrue(reopened.executeCommand("syncstatus").contains("seq #2005"))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun e2eeDeltaSyncAppendsContinuouslyHandlesIdempotentReplayAndRejectsForkOrTamper() {
        val secret = "correct-horse-battery-staple".toCharArray()
        val deviceA = GrimSovereignSoul(store = InMemoryGrimSovereignSoulStore(), clock = { 1_766_100_000_000L })
        val deviceB = GrimSovereignSoul(store = InMemoryGrimSovereignSoulStore(), clock = { 1_766_100_000_000L })
        val forkNode = GrimSovereignSoul(store = InMemoryGrimSovereignSoulStore(), clock = { 1_766_100_000_000L })

        for (i in 1..5) {
            deviceA.append(GrimVerbatimKind.VOICE_NOTE, "A$i", "field note $i")
        }
        val (pkt1, sum1) = exportSoulDelta(deviceA, sinceSeq = 0L, secret = secret, iterations = 100_000)
        assertEquals(5, sum1.exportedCount)
        assertEquals(5L, sum1.headSeq)
        assertFalse(pkt1.toString(Charsets.ISO_8859_1).contains("field note 1"))

        assertEquals(5, importSoulDelta(pkt1, secret, deviceB))
        assertEquals(5L, deviceB.headSeq())
        assertTrue(deviceB.verifyIntegrity().valid)

        // Append 3 more on A and export overlapping cursor sinceSeq = 4 (#5..#8).
        for (i in 6..8) {
            deviceA.append(GrimVerbatimKind.VOICE_NOTE, "A$i", "follow up $i")
        }
        val (pkt2, sum2) = exportSoulDelta(deviceA, sinceSeq = 4L, secret = secret, iterations = 100_000)
        assertEquals(4, sum2.exportedCount)
        assertEquals(3, importSoulDelta(pkt2, secret, deviceB))
        assertEquals(8L, deviceB.headSeq())
        assertTrue(deviceB.verifyIntegrity().valid)

        // Idempotent replay imports 0 novel records.
        assertEquals(0, importSoulDelta(pkt2, secret, deviceB))

        // Tampered ciphertext byte fails closed.
        val tampered = pkt2.copyOf()
        tampered[tampered.lastIndex] = (tampered[tampered.lastIndex].toInt() xor 0x01).toByte()
        val tamperResult = runCatching { importSoulDelta(tampered, secret, deviceB) }
        assertTrue(tamperResult.exceptionOrNull() is GrimRecoveryException)
        assertEquals(8L, deviceB.headSeq())

        // Forked #6 from another node sharing #1..#5 must be rejected.
        forkNode.restoreIfEmpty(GrimSoulSnapshot(GENESIS_HASH, deviceA.records().take(5)))
        forkNode.append(GrimVerbatimKind.VOICE_NOTE, "FORK", "evil divergent entry")
        val (forkPkt, _) = exportSoulDelta(forkNode, sinceSeq = 4L, secret = secret, iterations = 100_000)
        val forkResult = runCatching { importSoulDelta(forkPkt, secret, deviceB) }
        assertTrue(forkResult.exceptionOrNull() is GrimRecoveryException)
        assertEquals(8L, deviceB.headSeq())
        assertTrue(deviceB.verifyIntegrity().valid)
    }

    @Test
    fun fullStackShamir2Of3ExportsAndRestoresVaultSoulCompsAndDraftsOntoCleanTarget() {
        val srcVault = GrimInMemoryRecoveryStore().also {
            it.installIfEmpty(
                listOf(
                    GrimRecoveryRecord(GRIM_MEMORY_PREFS, "always", "Concise exact math."),
                    GrimRecoveryRecord(GRIM_CHAT_PREFS, "turn_1", "Checked Seiko Pogue."),
                )
            )
        }
        val srcSoul = GrimSovereignSoul(store = InMemoryGrimSovereignSoulStore(), clock = { 1_766_200_000_000L })
        srcSoul.append(GrimVerbatimKind.VOICE_NOTE, "Walkman", "Sony Walkman TPS-L2 sold 650")
        srcSoul.append(GrimVerbatimKind.SOURCING_DRAFT, "Draft 1", "BUY AT 280")
        srcSoul.append(GrimVerbatimKind.CHAT_EXCHANGE, "melt", "14K payout verified")

        val srcCatalog = GrimFieldCatalogState(
            comps = listOf(
                GrimCompRecord(1L, "Sony Walkman TPS-L2", BigDecimal("650"), BigDecimal("480"), BigDecimal("820"), BigDecimal("13"), BigDecimal("15"), "working"),
                GrimCompRecord(2L, "Seiko 6139-6002", BigDecimal("520"), BigDecimal("400"), BigDecimal("640"), BigDecimal("13"), BigDecimal("12"), "used"),
            ),
            drafts = listOf(
                GrimDraftRecord(1L, "comp", GrimSomaticCue.BUY, "LIMIT \$385", "TPS-L2 ask \$280", "clean case", 1_766_200_000_000L)
            ),
            nextCompId = 3L,
            nextDraftId = 2L,
        )

        val bundle = GrimFullStackRecovery.exportWithShamir(
            vault = srcVault,
            soul = srcSoul,
            catalogState = srcCatalog,
            threshold = 2,
            totalShares = 3,
            iterations = 100_000,
        )
        assertEquals(3, bundle.shares.size)
        assertEquals(2, bundle.vaultRecordCount)
        assertEquals(3, bundle.soulRecordCount)
        assertEquals(2, bundle.compCount)
        assertEquals(1, bundle.draftCount)

        val dstVault = GrimInMemoryRecoveryStore()
        val dstSoul = GrimSovereignSoul(store = InMemoryGrimSovereignSoulStore(), clock = { 1_766_200_000_000L })
        var dstCatalog = GrimFieldCatalogState()

        // Single share must fail closed.
        val oneShare = runCatching {
            GrimFullStackRecovery.restoreWithShamir(
                archiveBytes = bundle.archiveBytes,
                shares = listOf(bundle.shares[0]),
                targetVault = dstVault,
                targetSoul = dstSoul,
                currentCatalog = { dstCatalog },
                installCatalogIfEmpty = { state -> dstCatalog = state; true },
            )
        }
        assertTrue(oneShare.exceptionOrNull() is GrimRecoveryException)
        assertTrue(dstVault.records().isEmpty())
        assertTrue(dstSoul.isEmpty())

        // Shares 1 and 3 (indices 0 and 2) restore all 3 domains onto clean targets.
        val restoredSummary = GrimFullStackRecovery.restoreWithShamir(
            archiveBytes = bundle.archiveBytes,
            shares = listOf(bundle.shares[0], bundle.shares[2]),
            targetVault = dstVault,
            targetSoul = dstSoul,
            currentCatalog = { dstCatalog },
            installCatalogIfEmpty = { state -> dstCatalog = state; true },
        )
        assertEquals(bundle.summary, restoredSummary)
        assertEquals(2, dstVault.records().size)
        assertEquals(3, dstSoul.records().size)
        assertTrue(dstSoul.verifyIntegrity().valid)
        assertTrue(dstSoul.search("Walkman").any { it.seq == 1L })
        assertEquals(2, dstCatalog.comps.size)
        assertEquals(BigDecimal("650"), dstCatalog.comps.first().soldPrice)
        assertEquals(1, dstCatalog.drafts.size)

        // Restoring again onto populated target fails closed.
        val nonEmpty = runCatching {
            GrimFullStackRecovery.restoreWithShamir(
                archiveBytes = bundle.archiveBytes,
                shares = listOf(bundle.shares[1], bundle.shares[2]),
                targetVault = dstVault,
                targetSoul = dstSoul,
                currentCatalog = { dstCatalog },
                installCatalogIfEmpty = { state -> dstCatalog = state; true },
            )
        }
        assertTrue(nonEmpty.exceptionOrNull() is GrimRecoveryException)
    }
}
