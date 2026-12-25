package com.example.data.grim

import java.nio.file.Files
import javax.crypto.KeyGenerator
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class GrimSovereignCortexIndexTest {
    private fun softwareAesKey() =
        KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    @Before
    fun setUp() {
        GrimSovereignSoul.session.resetForTest()
        GrimFieldSourcing.resetForTest()
        GrimSomaticBridge.resetForTest()
    }

    @After
    fun tearDown() {
        GrimSovereignSoul.session.resetForTest()
        GrimFieldSourcing.resetForTest()
        GrimSomaticBridge.resetForTest()
    }

    @Test
    fun hybridRrfFindsTypoAndPartialQueriesAndRebuildsZeroPlaintextIndexFromArchive() {
        val dir = Files.createTempDirectory("grim_cortex_test").toFile()
        try {
            val key = softwareAesKey()
            val store = EncryptedFileGrimSovereignSoulStore(dir, keyProvider = { key })
            GrimSovereignSoul.session.attachPersistentStore(store)

            grimLocalCommand("/soul note Sony Walkman TPS-L2 sold for \$650")
            grimLocalCommand("/soul note 14k gold curb chain 18.2g asking \$520")
            grimLocalCommand("/soul note Seiko 6139-6002 Pogue chronograph sold for \$540. Remind me to service pushers")

            // Typo + compact model number query ("wlkman tpsl2") still retrieves Walkman via 128-D feature hashing.
            val hybridOut = grimLocalCommand("/soul hybrid wlkman tpsl2 cassette")!!
            assertTrue("Expected hybrid hit for Walkman TPS-L2: $hybridOut", hybridOut.contains("TPS-L2"))
            assertTrue("Expected RRF score annotation: $hybridOut", hybridOut.contains("score "))

            // Wipe derived index -> both lexical & hybrid return empty.
            GrimSovereignSoul.session.wipeDerivedIndexForTest()
            assertTrue(GrimSovereignSoul.session.search("walkman").isEmpty())
            assertTrue(GrimSovereignSoul.session.searchHybrid("wlkman tpsl2").isEmpty())
            assertTrue(GrimSovereignSoul.session.queryGraph("walkman").isEmpty())

            // Deterministic rebuild restores FTS4 + vectors + ontology edges from GRIMSOUL.
            val rebuilt = grimLocalCommand("/soul rebuild")!!
            assertTrue("Expected rebuild compatibility message: $rebuilt", rebuilt.contains("Rebuilt FTS4 index (3 records"))
            assertTrue(GrimSovereignSoul.session.searchHybrid("wlkman tpsl2").any { it.first.seq == 1L })
            assertTrue(GrimSovereignSoul.session.queryGraph("walkman").any { it.predicate == GrimOntologyPredicate.SOLD_FOR })

            // Verify zero plaintext index tokens or edge labels hit disk.
            val rawBytes = dir.resolve(GRIM_SOVEREIGN_SOUL_FILE).readBytes().toString(Charsets.ISO_8859_1)
            assertFalse(rawBytes.contains("Walkman"))
            assertFalse(rawBytes.contains("SOLD_FOR"))
            assertFalse(rawBytes.contains("cortex_edges"))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun ontologyGraphExtractsSoldAskPurityAndTaskTriplesAndSupportsCompTypoFallback() {
        grimLocalCommand("/soul note Sony Walkman TPS-L2 sold for \$650")
        grimLocalCommand("/soul note 14k gold curb chain 18.2g asking \$520")
        grimLocalCommand("/soul note Seiko 6139-6002 Pogue chronograph sold for \$540. Remind me to service pushers")

        val walkmanGraph = grimLocalCommand("/soul graph walkman")!!
        assertTrue("Expected SOLD_FOR edge: $walkmanGraph", walkmanGraph.contains("SOLD_FOR") && walkmanGraph.contains("\$650"))

        val chainGraph = grimLocalCommand("/soul graph chain")!!
        assertTrue("Expected PURITY 14k edge: $chainGraph", chainGraph.contains("PURITY") && chainGraph.contains("14k"))
        assertTrue("Expected ASKING \$520 edge: $chainGraph", chainGraph.contains("ASKING") && chainGraph.contains("\$520"))

        val seikoGraph = grimLocalCommand("/soul graph seiko")!!
        assertTrue("Expected ACTION_TASK edge: $seikoGraph", seikoGraph.contains("ACTION_TASK") && seikoGraph.contains("service pushers"))

        // Offline /comp lookup benefits from character n-gram vector similarity fallback without false matches.
        grimLocalCommand("/comp save Seiko 6139-6002 Pogue | sold=520 fees=13% ship=12")
        val typoComp = grimLocalCommand("/comp seiko pogu ask=250")!!
        assertTrue("Expected typo comp match for Seiko Pogue: $typoComp", typoComp.contains("Seiko 6139-6002 Pogue") && typoComp.contains("BUY AT \$250"))

        val noMatch = grimLocalCommand("/comp microwave oven")!!
        assertEquals("No offline comp matched 'microwave oven'.", noMatch)
    }
}
