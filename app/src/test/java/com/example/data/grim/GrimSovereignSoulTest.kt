package com.example.data.grim

import java.io.File
import java.nio.file.Files
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class GrimSovereignSoulTest {
    private fun softwareAesKey(): SecretKey =
        KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    @Before
    fun setUp() {
        GrimSovereignSoul.session.resetForTest()
    }

    @After
    fun tearDown() {
        GrimSovereignSoul.session.resetForTest()
    }

    @Test
    fun appendChainedRecordsPersistsEncryptedAndDetectsAnyTamperOrCrossDomainSwap() {
        val dir: File = Files.createTempDirectory("grim_soul_test").toFile()
        try {
            val key = softwareAesKey()
            val store = EncryptedFileGrimSovereignSoulStore(dir, keyProvider = { key })
            val soul = GrimSovereignSoul(store = store, clock = { 1_766_500_000_000L })

            soul.appendExchange(GrimExchange("Best way to test sterling?", "Acid test or XRF on unmarked pieces."))
            soul.append(
                kind = GrimVerbatimKind.VOICE_NOTE,
                title = "Estate watch lot",
                body = "Omega Speedmaster Reduced caseback looked polished",
                tags = listOf("watch", "omega"),
            )
            soul.append(
                kind = GrimVerbatimKind.SOURCING_DRAFT,
                title = "Draft #1 BUY",
                body = "LIMIT $52 clean hallmark",
                tags = listOf("draft", "bid"),
            )

            val soulFile = File(dir, GRIM_SOVEREIGN_SOUL_FILE)
            assertTrue("Expected encrypted GRIMSOUL archive on disk", soulFile.isFile)
            val rawBytes = soulFile.readBytes()
            val rawLatin1 = rawBytes.toString(Charsets.ISO_8859_1)
            assertFalse("Plaintext leaked in GRIMSOUL file", rawLatin1.contains("Speedmaster"))
            assertFalse("Plaintext leaked in GRIMSOUL file", rawLatin1.contains("sterling"))
            assertTrue("GRIMACT1 grimOpen must reject GRIMSOUL bytes", runCatching { grimOpen(key, rawBytes) }.isFailure)

            val check = soul.verifyIntegrity()
            assertTrue("Hash chain should be valid: $check", check.valid)
            assertEquals(3, check.recordCount)

            // Tampering with an in-memory record's body must break SHA-256 chain verification.
            val tamperedList = soul.records().mapIndexed { idx, rec ->
                if (idx == 1) rec.copy(body = "Altered content") else rec
            }
            val tamperedCheck = verifyGrimSoulChain(tamperedList)
            assertFalse("Tampered record must fail chain verification", tamperedCheck.valid)
            assertEquals(2L, tamperedCheck.brokenAtSeq)

            // Cold reopen preserves all records, chain integrity, and FTS4 index.
            val reopened = GrimSovereignSoul(
                store = EncryptedFileGrimSovereignSoulStore(dir, keyProvider = { key }),
                clock = { 1_766_500_000_000L },
            )
            assertTrue(reopened.verifyIntegrity().valid)
            assertEquals(3, reopened.records().size)
            val hits = reopened.search("speedmaster")
            assertEquals(1, hits.size)
            assertEquals("Estate watch lot", hits.first().title)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun fts4DerivedIndexSearchesPrefixAndMultiWordQueriesSafelyAndRebuildsDeterministically() {
        val dir: File = Files.createTempDirectory("grim_soul_fts").toFile()
        try {
            val key = softwareAesKey()
            val store = EncryptedFileGrimSovereignSoulStore(dir, keyProvider = { key })
            GrimSovereignSoul.session.attachPersistentStore(store)

            val savedSeiko = grimLocalCommand("/soul note Vintage Seiko 6139-6002 Pogue chronograph clean dial $420")!!
            assertTrue("Expected /soul note confirmation: $savedSeiko", savedSeiko.contains("Saved verbatim #1"))
            grimLocalCommand("/soul note Sterling .925 flatware service 48 troy oz")

            val hit = grimLocalCommand("/soul search seiko pogue")!!
            assertTrue("Expected Seiko match: $hit", hit.contains("6139-6002"))
            assertFalse("Should not include sterling note: $hit", hit.contains("flatware"))

            // Prefix matching via FTS4
            val prefixHit = grimLocalCommand("/soul search chrono")!!
            assertTrue("Expected prefix match for chronograph: $prefixHit", prefixHit.contains("6139-6002"))

            // Hostile FTS punctuation/operators must never throw SQLiteException.
            val hostile = grimLocalCommand("/soul search \"walkman-tps (1979) OR *\"")!!
            assertTrue("Expected clean empty result: $hostile", hostile.contains("No archive matches"))

            // Verify chain via /soul verify
            val verifyOut = grimLocalCommand("/soul verify")!!
            assertTrue("Expected valid chain report: $verifyOut", verifyOut.contains("VALID"))
            assertTrue(verifyOut.contains("2 records"))

            // Wipe in-memory derived FTS4 index and confirm rebuild restores 100% of matches.
            GrimSovereignSoul.session.wipeDerivedIndexForTest()
            assertTrue(GrimSovereignSoul.session.search("seiko").isEmpty())

            val rebuilt = grimLocalCommand("/soul rebuild")!!
            assertTrue("Expected rebuild count: $rebuilt", rebuilt.contains("Rebuilt FTS4 index (2 records)"))
            val afterRebuild = GrimSovereignSoul.session.search("sterling")
            assertEquals(1, afterRebuild.size)
            assertNotNull(afterRebuild.first().entrySha256)
        } finally {
            dir.deleteRecursively()
        }
    }
}
