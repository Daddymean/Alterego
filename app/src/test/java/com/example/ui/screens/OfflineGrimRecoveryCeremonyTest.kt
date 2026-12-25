package com.example.ui.screens

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import com.example.data.grim.GRIM_CHAT_PREFS
import com.example.data.grim.GrimArchiveSummary
import com.example.data.grim.GrimEngine
import com.example.data.grim.GrimExchange
import com.example.data.grim.GrimFieldCatalogState
import com.example.data.grim.GrimFieldSourcing
import com.example.data.grim.GrimFullStackBundle
import com.example.data.grim.GrimInMemoryRecoveryStore
import com.example.data.grim.GrimModelStatus
import com.example.data.grim.GrimRecall
import com.example.data.grim.GrimRecoveryRecord
import com.example.data.grim.GrimSelectedDestination
import com.example.data.grim.GrimSoulDeltaSummary
import com.example.data.grim.GrimSovereignSoul
import com.example.data.grim.GrimUserArchive
import com.example.data.grim.GrimVerbatimKind
import com.example.data.grim.InMemoryGrimSovereignSoulStore
import com.example.data.grim.grimLocalCommand
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class OfflineGrimRecoveryCeremonyTest {
    @get:Rule
    val compose = createComposeRule()

    private class MemoryDestination : GrimSelectedDestination {
        var bytes: ByteArray = ByteArray(0)
        override fun openOutput(): OutputStream = object : ByteArrayOutputStream() {
            override fun close() {
                super.close()
                bytes = toByteArray()
            }
        }
        override fun openInput(): InputStream = ByteArrayInputStream(bytes)
    }

    @Before
    fun setUp() {
        GrimFieldSourcing.resetForTest()
        GrimSovereignSoul.session.resetForTest()
    }

    @After
    fun tearDown() {
        GrimFieldSourcing.resetForTest()
        GrimSovereignSoul.session.resetForTest()
    }

    private fun awaitTag(tag: String) {
        compose.waitUntil(5_000) {
            runCatching { compose.onNodeWithTag(tag).assertIsDisplayed() }.isSuccess
        }
    }

    @Test
    fun vaultDialogExportsTwoOfThreeShamirSharesAndRestoresVaultSoulCompsAndDelta() {
        var activeVault = GrimInMemoryRecoveryStore().also {
            it.installIfEmpty(listOf(GrimRecoveryRecord(GRIM_CHAT_PREFS, "exchanges", "[]")))
        }
        var activeSoul = GrimSovereignSoul(store = InMemoryGrimSovereignSoulStore(), clock = { 1_766_700_000_000L })
        activeSoul.append(GrimVerbatimKind.VOICE_NOTE, "Walkman", "Sony Walkman TPS-L2 sold 650")
        grimLocalCommand("/comp save Sony Walkman TPS-L2 | sold=650 fees=13% ship=15")
        var activeCatalog = GrimFieldSourcing.exportCatalogSnapshot()
        var currentExchanges = listOf(GrimExchange("Check Walkman", "Buy under \$385"))

        val shamirDest = MemoryDestination()
        val deltaDest = MemoryDestination()
        var exportedShares: List<String> = emptyList()

        val bridge = object : GrimRecoveryUiBridge {
            override suspend fun exportShamirBundle(): GrimFullStackBundle {
                val bundle = GrimUserArchive.exportFullStackShamir(
                    vault = activeVault,
                    destination = shamirDest,
                    soul = activeSoul,
                    catalogState = activeCatalog,
                    threshold = 2,
                    totalShares = 3,
                    iterations = 100_000,
                )
                exportedShares = bundle.shares
                return bundle
            }

            override suspend fun restoreShamirBundle(shares: List<String>): GrimArchiveSummary {
                val summary = GrimUserArchive.restoreFullStackShamir(
                    destination = shamirDest,
                    shares = shares,
                    vault = activeVault,
                    soul = activeSoul,
                    currentCatalog = { activeCatalog },
                    installCatalogIfEmpty = { state -> activeCatalog = state; true },
                )
                currentExchanges = listOf(GrimExchange("Check Walkman", "Buy under \$385"))
                return summary
            }

            override suspend fun exportDelta(sinceSeq: Long, passphrase: CharArray): GrimSoulDeltaSummary =
                GrimUserArchive.exportSoulDeltaToDestination(
                    destination = deltaDest,
                    sinceSeq = sinceSeq,
                    secret = passphrase,
                    soul = activeSoul,
                    iterations = 100_000,
                )

            override suspend fun importDelta(passphrase: CharArray): Int =
                GrimUserArchive.importSoulDeltaFromDestination(
                    destination = deltaDest,
                    secret = passphrase,
                    soul = activeSoul,
                )
        }

        val deps = GrimScreenDependencies(
            engine = object : GrimEngine {
                override suspend fun status() = GrimModelStatus.READY
                override suspend fun download() = error("Must not download")
                override suspend fun reply(history: List<GrimExchange>, message: String, memory: String) = "unused"
            },
            loadHistory = { currentExchanges },
            saveHistory = { currentExchanges = it },
            recall = { GrimRecall() },
            runMemoryCommand = { error("Unused") },
            recoveryBridge = bridge,
        )
        compose.setContent { MaterialTheme { OfflineGrimScreen(deps) {} } }

        // 1. Export 2-of-3 Shamir backup via Vault dialog.
        compose.onNodeWithTag("offline_grim_vault").performClick()
        awaitTag("grim_vault_dialog")
        compose.onNodeWithTag("grim_vault_export_shamir").performScrollTo().performClick()
        awaitTag("grim_shamir_shares_dialog")
        assertEquals(3, exportedShares.size)
        assertTrue(exportedShares.all { it.startsWith("GRIM1-2OF3-") })
        compose.onNodeWithTag("grim_shamir_shares_done").performClick()
        compose.onNodeWithTag("grim_shamir_shares_dialog").assertDoesNotExist()

        // 2. Simulate clean device and restore using shares #1 and #3.
        activeVault = GrimInMemoryRecoveryStore()
        activeSoul = GrimSovereignSoul(store = InMemoryGrimSovereignSoulStore(), clock = { 1_766_700_000_000L })
        activeCatalog = GrimFieldCatalogState()
        currentExchanges = emptyList()

        compose.onNodeWithTag("offline_grim_vault").performClick()
        awaitTag("grim_vault_dialog")
        compose.onNodeWithTag("grim_vault_shares_input")
            .performScrollTo()
            .performTextReplacement("${exportedShares[0]}\n${exportedShares[2]}")
        compose.onNodeWithTag("grim_vault_restore_shamir").performScrollTo().performClick()
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText("Restored ", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        assertEquals(1, activeVault.records().size)
        assertEquals(1, activeSoul.records().size)
        assertTrue(activeSoul.verifyIntegrity().valid)
        assertEquals(1, activeCatalog.comps.size)

        // 3. Export & import GRIMSYNC1 delta through the Vault dialog.
        activeSoul.append(GrimVerbatimKind.VOICE_NOTE, "Seiko", "Seiko Pogue sold 540")
        compose.onNodeWithTag("offline_grim_vault").performClick()
        awaitTag("grim_vault_dialog")
        compose.onNodeWithTag("grim_vault_sync_since").performScrollTo().performTextReplacement("1")
        compose.onNodeWithTag("grim_vault_sync_secret").performScrollTo().performTextReplacement("sovereign-passphrase-42")
        compose.onNodeWithTag("grim_vault_export_delta").performScrollTo().performClick()
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText("Exported 1 delta", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        assertTrue(deltaDest.bytes.isNotEmpty())

        compose.onNodeWithTag("offline_grim_vault").performClick()
        awaitTag("grim_vault_dialog")
        compose.onNodeWithTag("grim_vault_sync_secret").performScrollTo().performTextReplacement("sovereign-passphrase-42")
        compose.onNodeWithTag("grim_vault_import_delta").performScrollTo().performClick()
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText("Imported 0 new", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
    }
}
