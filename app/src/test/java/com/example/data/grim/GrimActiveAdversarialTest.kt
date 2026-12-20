package com.example.data.grim

import android.annotation.SuppressLint
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.StandardOpenOption
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

// Cleaned-up form of the synthetic adversarial suite. The original cases
// asserted the defects; these assert the fixes and stay in the unit suite.
@SuppressLint("NewApi")
class GrimActiveAdversarialTest {
    private val key1: SecretKey = SecretKeySpec(ByteArray(32) { (it + 11).toByte() }, "AES")
    private val key2: SecretKey = SecretKeySpec(ByteArray(32) { (it + 99).toByte() }, "AES")
    private val secret = "synthetic-adv-secret".toCharArray()

    private fun tempDir(): File = Files.createTempDirectory("grim-priv03-adv").toFile()

    @Test
    fun P1_twoVaultInstancesSameDirectoryDoNotOverlapTheFileLock() {
        val dir = tempDir()
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val v1 = GrimActiveVault.openForTest(dir, sdkInt = 34, key = key1)
        val v2 = GrimActiveVault.openForTest(dir, sdkInt = 34, key = key1)
        v1.beforeInstallPublish = {
            entered.countDown()
            release.await(5, TimeUnit.SECONDS)
        }
        val pool = Executors.newFixedThreadPool(2)
        val err2 = AtomicReference<Throwable?>(null)
        try {
            val f1 = pool.submit {
                v1.installIfEmpty(listOf(GrimRecoveryRecord(GRIM_MEMORY_PREFS, "k1", "s:v1")))
            }
            assertTrue("v1 did not enter the lock", entered.await(5, TimeUnit.SECONDS))
            val f2 = pool.submit {
                try {
                    v2.preferences(GRIM_CHAT_PREFS).edit().putString("k2", "v2").commit()
                } catch (t: Throwable) {
                    err2.set(t)
                }
            }
            release.countDown()
            f2.get(5, TimeUnit.SECONDS)
            f1.get(5, TimeUnit.SECONDS)
        } finally {
            release.countDown()
            pool.shutdownNow()
        }
        assertNull("second instance threw " + err2.get(), err2.get())
        assertEquals("v1", v2.preferences(GRIM_MEMORY_PREFS).getString("k1", null))
        assertEquals("v2", v1.preferences(GRIM_CHAT_PREFS).getString("k2", null))
    }

    @Test
    fun P2_legacyLoneSurrogateIsReplacedAndLegacyStaysUntilVerified() {
        val dir = tempDir()
        val legacy = object : GrimLegacyVault {
            val data = mutableMapOf(
                GRIM_MEMORY_PREFS to mapOf<String, Any>("note" to "valid"),
                GRIM_CHAT_PREFS to mapOf<String, Any>("exchanges" to "hello\uD83D")
            )
            override fun read(name: String): Map<String, Any> = data[name].orEmpty()
            override fun clear(name: String) {
                data[name] = emptyMap()
            }
        }
        val vault = GrimActiveVault.openForTest(dir, sdkInt = 34, legacy = legacy, key = key1)
        assertEquals("valid", vault.preferences(GRIM_MEMORY_PREFS).getString("note", null))
        assertEquals(
            "hello$GRIM_UNPAIRED_SURROGATE_REPLACEMENT",
            vault.preferences(GRIM_CHAT_PREFS).getString("exchanges", null)
        )
        assertTrue(legacy.read(GRIM_MEMORY_PREFS).isEmpty())
        assertTrue(legacy.read(GRIM_CHAT_PREFS).isEmpty())
        assertTrue(File(dir, "grim_active.grimact").isFile)
    }

    @Test
    fun P3_uriAllowlistRejectsNonContentSchemes() {
        for (scheme in listOf("ftp", "ftps", "ws", "wss", "file", "data", "http", "https", null, "")) {
            try {
                grimRejectRemoteArchiveDestination(scheme)
                fail("Accepted scheme $scheme")
            } catch (expected: GrimActiveStorageException) {
                assertTrue(expected.message!!.contains("content"))
            }
        }
        grimRejectRemoteArchiveDestination("content")
    }

    @Test
    fun P4_productionKeyHasNoRobolectricBypass() {
        try {
            grimActiveKey(26)
            fail("A desktop JVM opened the Android Keystore")
        } catch (expected: GrimActiveStorageException) {
            assertEquals("Android Keystore could not provide the Grim key.", expected.message)
        }
    }

    @Test
    fun P5_grimTakeWellFormedNeverProducesLoneSurrogatesOnZwjEmoji() {
        val samples = listOf(
            "\uD83D\uDC68\u200D\uD83D\uDC69\u200D\uD83D\uDC67\u200D\uD83D\uDC66",
            "\uD83C\uDDFA\uD83C\uDDF8",
            "\uD83D\uDC4D\uD83C\uDFFD",
            "abc\uD83D\uDE00xyz"
        )
        for (sample in samples) {
            for (max in 0..(sample.length + 1)) {
                val cut = sample.grimTakeWellFormed(max)
                assertTrue(cut.length <= max)
                grimRequireWellFormed(cut)
            }
            val split = sample.grimTakeWellFormed(1)
            exportCut(split)
            exportCut(sample.grimTakeWellFormed(sample.length))
        }
    }

    @Test
    fun P6_keyLossFailsClosedWithoutMutatingSealedFile() {
        val dir = tempDir()
        val v1 = GrimActiveVault.openForTest(dir, sdkInt = 34, key = key1)
        assertTrue(v1.preferences(GRIM_MEMORY_PREFS).edit().putString("topic", "synthetic").commit())
        val sealedFile = File(dir, "grim_active.grimact")
        val bytesBefore = sealedFile.readBytes()
        try {
            GrimActiveVault.openForTest(dir, sdkInt = 34, key = key2)
            fail("Expected open with the wrong key to fail")
        } catch (expected: GrimActiveStorageException) {
            assertTrue(expected.message!!.contains("damaged") || expected.message!!.contains("key"))
        }
        assertArrayEquals(bytesBefore, sealedFile.readBytes())
        val v1Again = GrimActiveVault.openForTest(dir, sdkInt = 34, key = key1)
        assertEquals("synthetic", v1Again.preferences(GRIM_MEMORY_PREFS).getString("topic", null))
        try {
            grimMayCreateActiveKey(aliasPresent = false, sealedFileExists = true)
            fail("A lost Keystore alias was allowed to mint a new key")
        } catch (expected: GrimActiveStorageException) {
            assertEquals(
                "The Android Keystore key for existing Grim data is unavailable. Nothing was replaced.",
                expected.message
            )
        }
    }

    @Test
    fun P7_oversizedLegacyMigrationFailsClosedAndKeepsLegacy() {
        val dir = tempDir()
        val big = "x".repeat(1_000_000)
        val legacy = object : GrimLegacyVault {
            val data = mutableMapOf(
                GRIM_MEMORY_PREFS to mapOf<String, Any>("a" to big, "b" to big, "c" to big),
                GRIM_CHAT_PREFS to mapOf<String, Any>("d" to big, "e" to big)
            )
            override fun read(name: String): Map<String, Any> = data[name].orEmpty()
            override fun clear(name: String) {
                data[name] = emptyMap()
            }
        }
        try {
            GrimActiveVault.openForTest(dir, sdkInt = 34, legacy = legacy, key = key1)
            fail("Expected an oversized legacy store to fail closed")
        } catch (expected: GrimActiveStorageException) {
            assertTrue(expected.message!!.contains("size"))
        }
        assertFalse(File(dir, "grim_active.grimact").exists())
        assertEquals(3, legacy.read(GRIM_MEMORY_PREFS).size)
    }

    @Test
    fun P8_concurrentMemoryAndChatWritesOnSharedVaultPreserveAllKeys() {
        val dir = tempDir()
        val vault = GrimActiveVault.openForTest(dir, sdkInt = 34, key = key1)
        val mem = vault.preferences(GRIM_MEMORY_PREFS)
        val chat = vault.preferences(GRIM_CHAT_PREFS)
        val pool = Executors.newFixedThreadPool(8)
        val start = CountDownLatch(1)
        val futures = (0 until 8).map { idx ->
            pool.submit {
                start.await(5, TimeUnit.SECONDS)
                if (idx % 2 == 0) {
                    assertTrue(mem.edit().putString("m$idx", "val$idx").commit())
                } else {
                    assertTrue(chat.edit().putString("c$idx", "val$idx").commit())
                }
            }
        }
        start.countDown()
        futures.forEach { it.get(15, TimeUnit.SECONDS) }
        pool.shutdownNow()
        assertEquals(4, mem.all.size)
        assertEquals(4, chat.all.size)
        val temps = dir.listFiles()?.filter { it.name.endsWith(".tmp") }.orEmpty()
        assertTrue("Leftover temp files: $temps", temps.isEmpty())
    }

    @Test
    fun malformedAndOversizedRestoreLeaveAnEmptyStoreEmpty() {
        val vault = GrimActiveVault.openForTest(tempDir(), sdkInt = 34, key = key1)
        val destination = MemoryDestination()
        destination.bytes = ByteArray(40)
        try {
            GrimUserArchive.restore(destination, secret, vault)
            fail("Accepted a short archive")
        } catch (expected: GrimRecoveryException) {
            assertTrue(expected.message!!.contains("plausible") || expected.message!!.contains("damaged"))
        }
        assertTrue(vault.records().isEmpty())
        destination.bytes = ByteArray(4 * 1024 * 1024 + 1)
        try {
            GrimUserArchive.restore(destination, secret, vault)
            fail("Accepted an oversized archive")
        } catch (expected: GrimRecoveryException) {
            assertTrue(expected.message!!.contains("plausible"))
        }
        assertTrue(vault.records().isEmpty())
    }

    @Test
    fun directoryFsyncFailureKeepsThePreviousValue() {
        var syncs = 0
        val writer = GrimDurableWriter(syncDirectory = { dir ->
            syncs++
            if (syncs > 1) throw IOException("synthetic directory fsync failure")
            FileChannel.open(dir, StandardOpenOption.READ).use { it.force(true) }
        })
        val vault = GrimActiveVault.openForTest(tempDir(), sdkInt = 34, key = key1, writer = writer)
        assertTrue(vault.preferences(GRIM_MEMORY_PREFS).edit().putString("topic", "v1").commit())
        assertFalse(vault.preferences(GRIM_MEMORY_PREFS).edit().putString("topic", "v2").commit())
        assertEquals("v1", vault.preferences(GRIM_MEMORY_PREFS).getString("topic", null))
    }

    private fun exportCut(text: String) {
        val (archive, summary) = grimExportRecoveryArchive(
            listOf(GrimRecoveryRecord(GRIM_MEMORY_PREFS, "k", "s:$text")),
            secret,
            100_000
        )
        val store = GrimInMemoryRecoveryStore()
        assertEquals(summary, grimRestoreRecoveryArchive(archive, secret, store))
        assertEquals("s:$text", store.records().single().value)
    }

    private class MemoryDestination : GrimSelectedDestination {
        var bytes = ByteArray(0)
        override fun openOutput(): OutputStream = ByteArrayOutputStream()
        override fun openInput(): InputStream = ByteArrayInputStream(bytes)
    }
}
