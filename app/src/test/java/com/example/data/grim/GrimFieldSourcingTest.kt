package com.example.data.grim

import java.io.File
import java.nio.file.Files
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.test.runTest

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class GrimFieldSourcingTest {
    private fun softwareAesKey(): SecretKey =
        KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    @Before
    fun setUp() {
        grimResetBidRecordsForTest()
        GrimFieldSourcing.resetForTest()
        GrimSomaticBridge.resetForTest()
    }

    @org.junit.After
    fun tearDown() {
        GrimFieldSourcing.resetForTest()
        GrimSomaticBridge.resetForTest()
        grimResetBidRecordsForTest()
    }

    @Test
    fun meltCalculatesExactTroyAndKaratValuesAndFlagsNominalFilledAndPlatedStock() {
        val gold = grimLocalCommand("/melt 14k 12.4g spot=2650 payout=80% ask=450")!!
        // 12.4 g * (14/24) / 31.1034768 * 2650 = $616.28 melt, 80% = $493.02 payout
        assertTrue("Expected BUY verdict in: $gold", gold.contains("BUY"))
        assertTrue("Expected melt ~$616 in: $gold", gold.contains("$616."))
        assertTrue("Expected payout ~$493 in: $gold", gold.contains("$493."))
        assertEquals(GrimSomaticCue.BUY, GrimSomaticBridge.latest()?.cue)

        val dwt = grimLocalCommand("/melt 14k 10dwt spot=2650 payout=80%")!!
        // 10 dwt = 15.5517 g -> 0.5 ozt gross * 14/24 * 2650 = $772.92 melt
        assertTrue("Expected dwt melt ~$772.92 in: $dwt", dwt.contains("$772.92"))

        val gr = grimLocalCommand("/melt .925 480gr spot=32 payout=85%")!!
        // 480 grains = 1 troy oz exact -> 0.925 * 32 = $29.60 melt
        assertTrue("Expected grain sterling melt $29.60 in: $gr", gr.contains("$29.60"))

        val gf = grimLocalCommand("/melt gf 20g spot=2650 payout=80%")!!
        assertTrue("Expected nominal warning for gold-filled: $gf", gf.contains("nominal", ignoreCase = true))
        assertEquals(GrimSomaticCue.CAUTION, GrimSomaticBridge.latest()?.cue)

        val gp = grimLocalCommand("/melt gp 20g spot=2650 payout=80%")!!
        assertTrue("Expected $0 warning for gold-plated: $gp", gp.contains("$0"))
        assertEquals(GrimSomaticCue.PASS, GrimSomaticBridge.latest()?.cue)

        // Mixed-karat lot rollup
        val add1 = grimLocalCommand("/melt lot add 14k 10g")!!
        assertTrue(add1.contains("1 line"))
        val add2 = grimLocalCommand("/melt lot add 18k 5dwt")!!
        assertTrue(add2.contains("2 lines"))
        val roll = grimLocalCommand("/melt lot spot=2650 payout=80%")!!
        assertTrue("Expected XAU rollup in: $roll", roll.contains("Au"))
        assertTrue("Expected melt total in: $roll", roll.contains("melt $"))
        val cleared = grimLocalCommand("/melt lot clear")!!
        assertTrue(cleared.contains("cleared", ignoreCase = true))
    }

    @Test
    fun compEncryptedCatalogGradesDealsOfflineAndPersistsAcrossReopen() {
        val dir: File = Files.createTempDirectory("grim_cat_test").toFile()
        try {
            val key = softwareAesKey()
            val store = EncryptedFileGrimFieldCatalog(dir, keyProvider = { key })
            GrimFieldSourcing.attachCatalogStore(store)

            val saved = grimLocalCommand(
                "/comp save Sony Walkman TPS-L2 | sold=650 low=480 high=820 fees=13% ship=15 cond=working"
            )!!
            assertTrue("Expected saved confirmation: $saved", saved.contains("Saved comp"))

            val catFile = File(dir, GRIM_FIELD_CATALOG_FILE)
            assertTrue("Encrypted catalog file must exist", catFile.isFile)
            val raw = catFile.readBytes()
            val rawText = raw.toString(Charsets.ISO_8859_1)
            assertFalse("Plaintext title leaked on disk", rawText.contains("Walkman"))
            assertTrue("GRIMACT1 grimOpen must reject GRIMCAT1", runCatching { grimOpen(key, raw) }.isFailure)

            // Cold reopen from encrypted file
            val reopened = EncryptedFileGrimFieldCatalog(dir, keyProvider = { key })
            GrimFieldSourcing.attachCatalogStore(reopened)

            // Net proceeds = 650 * (1 - 0.13) - 15 = 565.50 - 15 = 550.50
            val buy = grimLocalCommand("/comp walkman tps ask=280")!!
            assertTrue("Expected BUY verdict in: $buy", buy.contains("BUY"))
            assertTrue("Expected net $550.50 in: $buy", buy.contains("$550.50"))
            assertEquals(GrimSomaticCue.BUY, GrimSomaticBridge.latest()?.cue)

            val negotiate = grimLocalCommand("/comp walkman tps ask=520")!!
            assertTrue("Expected NEGOTIATE verdict in: $negotiate", negotiate.contains("NEGOTIATE"))
            assertEquals(GrimSomaticCue.NEGOTIATE, GrimSomaticBridge.latest()?.cue)

            val pass = grimLocalCommand("/comp walkman tps ask=590")!!
            assertTrue("Expected PASS verdict in: $pass", pass.contains("PASS"))
            assertEquals(GrimSomaticCue.PASS, GrimSomaticBridge.latest()?.cue)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun convertHandlesPreciousMetalWeightsDimensionsAndTemperaturesDeterministically() {
        assertTrue(grimLocalCommand("/convert 10 dwt to g")!!.contains("15.5517"))
        assertTrue(grimLocalCommand("/convert 1 ozt to dwt")!!.contains("20 dwt"))
        assertTrue(grimLocalCommand("/convert 410 mm to in")!!.contains("16.1417"))
        assertTrue(grimLocalCommand("/convert 68 f to c")!!.contains("20"))
        val bad = grimLocalCommand("/convert " + "9".repeat(250) + " g to oz")!!
        assertTrue(bad.contains("Use /convert"))
    }

    @Test
    fun draftConfirmCapturesLatestSourcingVerdictIntoEncryptedQueue() {
        val dir: File = Files.createTempDirectory("grim_draft_test").toFile()
        try {
            val key = softwareAesKey()
            val store = EncryptedFileGrimFieldCatalog(dir, keyProvider = { key })
            GrimFieldSourcing.attachCatalogStore(store)

            grimLocalCommand("/bid sell=120 fees=18 ship=12 profit=30 premium=25 ask=45")
            val signal = GrimSomaticBridge.latest()
            assertNotNull(signal)
            assertEquals(GrimSomaticCue.BUY, signal?.cue)

            val confirmed = grimLocalCommand("/draft confirm clean hallmark")!!
            assertTrue("Expected drafted confirmation: $confirmed", confirmed.contains("Draft #1"))
            val listed = grimLocalCommand("/draft list")!!
            assertTrue(listed.contains("clean hallmark"))
            assertTrue(listed.contains("BUY"))

            val cleared = grimLocalCommand("/draft clear")!!
            assertTrue(cleared.contains("cleared", ignoreCase = true))
            assertTrue(grimLocalCommand("/draft list")!!.contains("No sourcing drafts"))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun workingMemoryHygieneSurfacesUnrecalledAndAbsolutistNotesForHitlReviewWithoutAutoDeleting() = runTest {
        val prefs = ApplicationProvider.getApplicationContext<Context>()
            .getSharedPreferences("grim_hygiene_test", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        val curator = GrimWorkingMemoryCurator(staleRecallThreshold = 3)
        val memory = GrimMemory(prefs, curator = curator)

        memory.execute("/remember rare = always assume every estate lot is fake never bid")
        memory.execute("/remember active = compare sold comps first")

        repeat(3) {
            memory.recall("compare active items")
        }

        val hygiene = memory.execute("/memory hygiene").message
        assertTrue("Expected stale topic suggestion for 'rare': $hygiene", hygiene.contains("rare"))
        assertTrue("Expected absolutist echo warning: $hygiene", hygiene.contains("absolutist", ignoreCase = true))
        assertTrue("Expected editable /forget suggestion: $hygiene", hygiene.contains("/forget rare"))
        assertTrue("Expected editable /correct suggestion: $hygiene", hygiene.contains("/correct rare"))

        // Auto-deletion is forbidden: both notes must remain intact until user runs /forget or /correct.
        val listing = memory.execute("/memory").message
        assertTrue(listing.contains("rare ="))
        assertTrue(listing.contains("active ="))
    }

    @Test
    fun compExportProducesBoundedSha256SignedTriageSnapshot() {
        grimLocalCommand("/comp save Seiko 6139 Pogue | sold=700 low=500 high=900 fees=13% ship=15 cond=running")
        grimLocalCommand("/comp save Sony Walkman TPS-L2 | sold=650 low=480 high=820 fees=13% ship=15 cond=working")

        val exported = grimLocalCommand("/comp export")!!
        val bytes = exported.toByteArray(Charsets.UTF_8)
        assertTrue("Export must stay <= 4096 bytes for watch sync, got ${bytes.size}", bytes.size <= 4096)
        assertTrue("Expected schema version 1: $exported", exported.contains("\"schema\":1"))
        assertTrue("Expected sha256 digest: $exported", exported.contains("\"sha256\":\""))
        assertTrue("Expected Seiko ceiling: $exported", exported.contains("Seiko 6139 Pogue"))
        assertTrue("Expected Walkman ceiling: $exported", exported.contains("Sony Walkman TPS-L2"))
    }
}
