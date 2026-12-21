package com.example.data.grim

import android.annotation.SuppressLint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.security.MessageDigest
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec

// Regression tests for the Codex P2 on Alterego #32: a saved 40-exchange
// chat can exceed the 65,536-character recovery record value limit.
// Synthetic data only.
@SuppressLint("NewApi")
class GrimActiveExportChunkTest {
    private val key: SecretKey = SecretKeySpec(ByteArray(32) { (it + 3).toByte() }, "AES")
    private val secret = "synthetic-recovery-secret".toCharArray()

    private fun open(dir: File) = GrimActiveVault.openForTest(dir, sdkInt = 26, key = key)
    private fun tempDir(): File = Files.createTempDirectory("grim-chunk").toFile()

    // Same shape GrimHistory.save writes, built without org.json so this
    // test can run on the plain JVM.
    private val q = "\""

    private fun bigChat(): String = (0 until 40).joinToString(",", "[", "]") { i ->
        "{" + q + "message" + q + ":" + q + ("question $i " + "m".repeat(800)).take(800) +
            q + "," + q + "reply" + q + ":" + q + "answer $i " + "r".repeat(2_380) + q + "}"
    }

    @Test fun fortyExchangeChatOverTheRecordLimitExportsAndRestores() {
        val source = open(tempDir())
        val saved = bigChat()
        assertTrue(source.preferences(GRIM_CHAT_PREFS).edit().putString("exchanges", saved).commit())
        assertEquals(saved, source.preferences(GRIM_CHAT_PREFS).getString("exchanges", null))
        assertTrue("chat should exceed one record: " + saved.length, saved.length > 65_536)
        assertTrue(source.preferences(GRIM_MEMORY_PREFS).edit().putString("auction", "synthetic").commit())

        val records = source.records()
        assertTrue(records.size > 2)
        assertTrue(records.all { it.value.length <= 65_536 && it.key.length <= 128 })
        assertTrue(records.any { it.value.startsWith("c:") })

        val destination = MemoryDestination()
        val summary = GrimUserArchive.export(source, secret, destination, 100_000)
        assertEquals(records.size, summary.recordCount)

        val target = open(tempDir())
        assertEquals(summary, GrimUserArchive.restore(destination, secret, target))
        assertEquals(saved, target.preferences(GRIM_CHAT_PREFS).getString("exchanges", null))
                assertEquals("synthetic", target.preferences(GRIM_MEMORY_PREFS).getString("auction", null))
        assertEquals(records, target.records())
    }

    @Test fun emojiChatSplitOnChunkBoundariesKeepsSurrogatePairs() {
        val source = open(tempDir())
        // The leading character shifts every pair, so a fixed-size split
        // would cut one unless the splitter backs off.
        val chat = "a" + "🎲".repeat(60_000)
        assertTrue(source.preferences(GRIM_CHAT_PREFS).edit().putString("exchanges", chat).commit())
        val records = source.records()
        assertTrue(records.count { it.value.startsWith("p:") } >= 2)
        val destination = MemoryDestination()
        GrimUserArchive.export(source, secret, destination, 100_000)
        val target = open(tempDir())
        GrimUserArchive.restore(destination, secret, target)
        assertEquals(chat, target.preferences(GRIM_CHAT_PREFS).getString("exchanges", null))
    }

    @Test fun valuesThatFitOneRecordKeepTheOldFormat() {
        val source = open(tempDir())
        val exact = "e".repeat(65_534)
        assertTrue(source.preferences(GRIM_CHAT_PREFS).edit().putString("exchanges", exact).commit())
        assertTrue(source.preferences(GRIM_MEMORY_PREFS).edit().putBoolean(":paused", true).commit())
        assertEquals(
            listOf(
                GrimRecoveryRecord(GRIM_MEMORY_PREFS, ":paused", "b:true"),
                GrimRecoveryRecord(GRIM_CHAT_PREFS, "exchanges", "s:" + exact)
            ),
            source.records()
        )
        // An archive written in the pre-chunking form restores unchanged.
        val legacyForm = open(tempDir())
        assertTrue(legacyForm.installIfEmpty(listOf(
            GrimRecoveryRecord(GRIM_CHAT_PREFS, "exchanges", "s:synthetic-chat"),
            GrimRecoveryRecord(GRIM_MEMORY_PREFS, "topic", "s:synthetic fact")
        )))
        assertEquals("synthetic-chat", legacyForm.preferences(GRIM_CHAT_PREFS).getString("exchanges", null))
    }

    @Test fun largestStoredValueRoundTripsAsChunks() {
        val source = open(tempDir())
        val huge = "h".repeat(1_048_576)
        assertTrue(source.preferences(GRIM_MEMORY_PREFS).edit().putString("big", huge).commit())
        val target = open(tempDir())
        assertTrue(target.installIfEmpty(source.records()))
        assertEquals(huge, target.preferences(GRIM_MEMORY_PREFS).getString("big", null))
    }

    @Test fun malformedChunkSetsAreRejectedWithoutCreatingAFile() {
        val text = "z".repeat(70_000)
        val good = open(tempDir()).let { v ->
            v.preferences(GRIM_CHAT_PREFS).edit().putString("exchanges", text).commit()
            v.records()
        }
        val head = good.first { it.value.startsWith("c:") }
        val parts = good.filter { it.value.startsWith("p:") }
        assertEquals(2, parts.size)
        fun sha(s: String) = MessageDigest.getInstance("SHA-256").digest(s.toByteArray())
            .joinToString("") { "%02x".format(it) }

        val bad = listOf(
            listOf(head, parts[0]),
            parts,
            listOf(head, parts[0], parts[0].copy(key = "~9")),
            listOf(head, parts[0], parts[1].copy(value = parts[1].value.replaceFirst("p:1/", "p:2/"))),
            listOf(head, parts[0], parts[1].copy(value = parts[1].value.dropLast(1) + "y")),
            listOf(head.copy(value = "c:3:" + head.value.substringAfterLast(':')), parts[0], parts[1]),
            listOf(head.copy(value = "c:2:notahash"), parts[0], parts[1]),
            listOf(head, parts[0], parts[1], GrimRecoveryRecord(GRIM_CHAT_PREFS, parts[0].key, "s:clash")),
            listOf(
                GrimRecoveryRecord(GRIM_CHAT_PREFS, "exchanges", "c:2:" + sha("abcd")),
                GrimRecoveryRecord(GRIM_CHAT_PREFS, "~0", "p:0/9:exchangesab"),
                GrimRecoveryRecord(GRIM_CHAT_PREFS, "~1", "p:1/9:exchangescd")
            ),
            listOf(head, parts[0], parts[1].copy(kind = GRIM_MEMORY_PREFS))
        )
        for ((index, records) in bad.withIndex()) {
            val dir = tempDir()
            val vault = open(dir)
            try {
                vault.installIfEmpty(records)
                fail("Malformed chunk set $index was accepted")
            } catch (expected: GrimActiveStorageException) {
                // Expected path.
            }
            assertFalse("case $index", File(dir, "grim_active.grimact").exists())
            assertTrue("case $index", vault.records().isEmpty())
        }
    }

    @Test fun chunkKeyAvoidsAStoredKeyWithTheSameName() {
        val source = open(tempDir())
        val text = "k".repeat(70_000)
        source.preferences(GRIM_CHAT_PREFS).edit()
            .putString("exchanges", text).putString("~0", "stored tilde").commit()
        val records = source.records()
        assertEquals(records.size, records.map { it.kind to it.key }.toSet().size)
        val target = open(tempDir())
        assertTrue(target.installIfEmpty(records))
        assertEquals(text, target.preferences(GRIM_CHAT_PREFS).getString("exchanges", null))
        assertEquals("stored tilde", target.preferences(GRIM_CHAT_PREFS).getString("~0", null))
    }

    @Test fun oversizedAndMalformedArchivesAreStillRejectedOnRestore() {
        val source = open(tempDir())
        source.preferences(GRIM_CHAT_PREFS).edit().putString("exchanges", bigChat()).commit()
        val destination = MemoryDestination()
        GrimUserArchive.export(source, secret, destination, 100_000)

        val target = open(tempDir())
        try {
            GrimUserArchive.restore(MemoryDestination(ByteArray(4 * 1024 * 1024 + 1)), secret, target)
            fail("Oversized archive was accepted")
        } catch (e: GrimRecoveryException) {
            assertTrue(e.message!!.contains("size"))
        }
        val altered = destination.bytesCopy().also { it[it.size - 1] = (it[it.size - 1].toInt() xor 1).toByte() }
        try {
            GrimUserArchive.restore(MemoryDestination(altered), secret, target)
            fail("Altered archive was accepted")
        } catch (e: GrimRecoveryException) {
            // Expected path.
        }
        try {
            GrimUserArchive.restore(MemoryDestination(destination.bytesCopy().copyOf(40)), secret, target)
            fail("Truncated archive was accepted")
        } catch (e: GrimRecoveryException) {
            // Expected path.
        }
        assertTrue(target.records().isEmpty())

        try {
            grimExportRecoveryArchive(
                listOf(GrimRecoveryRecord(GRIM_CHAT_PREFS, "exchanges", "x".repeat(65_537))),
                secret,
                100_000
            )
            fail("Oversized record value was accepted")
        } catch (e: GrimRecoveryException) {
            assertTrue(e.message!!.contains("bounds"))
        }
    }

    private class MemoryDestination(initial: ByteArray? = null) : GrimSelectedDestination {
        private var bytes = initial ?: ByteArray(0)
        fun bytesCopy(): ByteArray = bytes.copyOf()

        override fun openOutput(): OutputStream = object : ByteArrayOutputStream() {
            override fun close() {
                super.close()
                bytes = toByteArray()
            }
        }

        override fun openInput(): InputStream = ByteArrayInputStream(bytes)
    }
}
