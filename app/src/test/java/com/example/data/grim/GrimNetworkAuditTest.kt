package com.example.data.grim

import java.io.File
import java.nio.file.Files
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class GrimNetworkAuditTest {
    private fun softwareAesKey(): SecretKey =
        KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    private fun tempDir(): File = Files.createTempDirectory("grim_audit_test").toFile()

    @Test
    fun offlineTurnsIncrementZeroWanProofAndNeverExposePlaintextOnDisk() {
        val dir = tempDir()
        try {
            val key = softwareAesKey()
            var now = 1_766_000_000_000L
            val store = EncryptedFileGrimNetworkAuditStore(dir, keyProvider = { key })
            val log = GrimNetworkAuditLog(store = store, clock = { now })

            log.recordOfflineTurn()
            now += 100
            log.recordOfflineTurn()
            now += 100
            log.record(GrimAuditKind.BLE_CONNECTED, "AA:BB:CC:DD:EE:FF", bytes = 0L, detail = "bonded")
            now += 100
            log.record(GrimAuditKind.BLE_DOWNLINK_SENT, "AA:BB:CC:DD:EE:FF", bytes = 128L, detail = "somatic")

            val summary = log.summaryLine()
            assertTrue("Expected zero WAN proof in summary: $summary", summary.contains("0 WAN events"))
            assertTrue("Expected 2 offline turns in summary: $summary", summary.contains("2 offline turns"))
            assertTrue("Expected 2 local BLE events in summary: $summary", summary.contains("2 local BLE events"))

            val auditFile = File(dir, GRIM_NETWORK_AUDIT_FILE)
            assertTrue("Expected encrypted audit file to exist", auditFile.isFile)
            val rawBytes = auditFile.readBytes()
            val rawText = rawBytes.toString(Charsets.ISO_8859_1)
            assertFalse("Plaintext MAC leaked", rawText.contains("AA:BB:CC:DD:EE:FF"))
            assertFalse("Plaintext suffix leaked", rawText.contains("EE:FF"))
            assertFalse("Plaintext detail leaked", rawText.contains("somatic"))
            assertFalse("Plaintext kind leaked", rawText.contains("BLE_DOWNLINK_SENT"))

            // Cross-domain AAD transplant protection: GRIMACT1 grimOpen MUST reject GRIMAUD1 bytes.
            val crossDomain = runCatching { grimOpen(key, rawBytes) }
            assertTrue("GRIMACT1 grimOpen must reject GRIMAUD1 sealed audit bytes", crossDomain.isFailure)

            // Cold reopen preserves durable entries and zero-WAN summary counts.
            val reopened = GrimNetworkAuditLog(
                store = EncryptedFileGrimNetworkAuditStore(dir, keyProvider = { key }),
                clock = { now }
            )
            assertEquals(2, reopened.entries().size)
            assertTrue(reopened.detailReport().contains("bt:..:EE:FF"))
            assertTrue(reopened.detailReport().contains("0 WAN"))
            assertEquals(128L, reopened.entries().last().bytes)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun endpointSanitizerStripsQueryFragmentCredentialsAndRedactsBluetoothMacs() {
        assertEquals(
            "huggingface.co/model.bin",
            sanitizeGrimAuditEndpoint("https://user:secret@huggingface.co/model.bin?token=abc#frag")
        )
        assertEquals(
            "aicore://gemini-nano",
            sanitizeGrimAuditEndpoint("aicore://gemini-nano?key=1#section")
        )
        assertEquals(
            "bt:..:EE:FF",
            sanitizeGrimAuditEndpoint("AA:BB:CC:DD:EE:FF")
        )
        assertEquals(
            "bt:..:11:22",
            sanitizeGrimAuditEndpoint("  aa:bb:cc:dd:11:22  ")
        )
        assertEquals(
            "example.com/path",
            sanitizeGrimAuditEndpoint("http://example.com/path?secret=42")
        )
    }

    @Test
    fun boundedRingEvictsOldestBeyond256EntriesAndSurvivesResetWindow() {
        val log = GrimNetworkAuditLog(store = InMemoryGrimNetworkAuditStore(), clock = { 1_000L })

        log.recordOfflineTurn()
        log.record(GrimAuditKind.MODEL_DOWNLOAD_START, "aicore://gemini-nano?foo=bar")
        log.record(GrimAuditKind.MODEL_DOWNLOAD_COMPLETE, "aicore://gemini-nano", bytes = 4096L)
        assertTrue(log.summaryLine().contains("2 WAN events"))
        assertTrue(log.summaryLine().contains("1 offline turns"))

        log.resetWindow()
        assertTrue(log.summaryLine().contains("0 WAN events"))
        assertTrue(log.summaryLine().contains("0 offline turns"))
        assertTrue("Durable entries must survive window reset", log.entries().size == 2)

        repeat(260) { index ->
            log.record(GrimAuditKind.BLE_DOWNLINK_SENT, "AA:BB:CC:DD:EE:FF", bytes = index.toLong())
        }
        val entries = log.entries()
        assertEquals(GRIM_NETWORK_AUDIT_MAX_ENTRIES, entries.size)
        // Oldest entries (including the 2 download entries and first 4 BLE entries) are evicted.
        assertEquals(4L, entries.first().bytes)
        assertEquals(259L, entries.last().bytes)

        // Failed download increments WAN counter too.
        log.record(GrimAuditKind.MODEL_DOWNLOAD_FAILED, "aicore://gemini-nano", detail = "offline")
        assertTrue(log.summaryLine().contains("1 WAN events"))
        assertTrue(log.detailReport().contains("MODEL_DOWNLOAD_FAILED"))
    }
}
