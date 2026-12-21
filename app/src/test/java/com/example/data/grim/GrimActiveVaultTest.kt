package com.example.data.grim

import android.annotation.SuppressLint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec
import kotlin.concurrent.thread

// PRIV-03 synthetic storage. No real chat, notes, or device Keystore.
// The vault is API 26 only; these tests run on a desktop JVM.
@SuppressLint("NewApi")
class GrimActiveVaultTest {
    private val key: SecretKey = SecretKeySpec(ByteArray(32) { (it + 1).toByte() }, "AES")
    private val secret = "synthetic-recovery-secret".toCharArray()

    @Test fun bothStoresRoundTripInOneSealedFile() {
        val dir = tempDir()
        val vault = open(dir)
        val memory = vault.preferences(GRIM_MEMORY_PREFS)
        val chat = vault.preferences(GRIM_CHAT_PREFS)
        assertTrue(memory.edit().putString("auction", "synthetic fees 🎲").putBoolean(":paused", true).commit())
        assertTrue(chat.edit().putString("exchanges", "synthetic-chat").commit())
        assertEquals("synthetic fees 🎲", memory.getString("auction", null))
        assertTrue(memory.getBoolean(":paused", false))
        assertEquals("synthetic-chat", chat.getString("exchanges", null))

        val reopened = open(dir)
        assertEquals("synthetic fees 🎲", reopened.preferences(GRIM_MEMORY_PREFS).getString("auction", null))
        assertTrue(reopened.preferences(GRIM_MEMORY_PREFS).getBoolean(":paused", false))
        assertEquals("synthetic-chat", reopened.preferences(GRIM_CHAT_PREFS).getString("exchanges", null))
        val raw = file(dir).readBytes().toString(Charsets.ISO_8859_1)
        assertFalse(raw.contains("synthetic fees"))
        assertFalse(raw.contains("synthetic-chat"))
        assertTrue(raw.contains("GRIMACT1"))
    }

    @Test fun sealsUseAFreshIvAndRejectTampering() {
        val plaintext = "synthetic".toByteArray()
        val first = grimSeal(key, plaintext)
        val second = grimSeal(key, plaintext)
        assertFalse(first.contentEquals(second))
        assertTrue(grimOpen(key, first).contentEquals(plaintext))
        val flipped = first.copyOf()
        flipped[flipped.lastIndex] = (flipped[flipped.lastIndex].toInt() xor 1).toByte()
        expectActiveFailure { grimOpen(key, flipped) }
        val version = first.copyOf()
        version[8] = 9
        expectActiveFailure { grimOpen(key, version) }
        expectActiveFailure { grimOpen(key, ByteArray(10)) }
        expectActiveFailure { grimOpen(key, ByteArray(GRIM_ACTIVE_MAX_SEALED + 1)) }
    }

    @Test fun legacyMigrationKeepsPlaintextUntilTheSealedCopyVerifies() {
        val dir = tempDir()
        val legacy = fakeLegacy()
        legacy.put(GRIM_MEMORY_PREFS, "auction", "synthetic fees")
        legacy.put(GRIM_MEMORY_PREFS, ":paused", true)
        legacy.put(GRIM_CHAT_PREFS, "exchanges", "synthetic-chat")
        val vault = open(dir, legacy)
        assertTrue(legacy.stores.getValue(GRIM_MEMORY_PREFS).isEmpty())
        assertTrue(legacy.stores.getValue(GRIM_CHAT_PREFS).isEmpty())
        assertEquals("synthetic fees", vault.preferences(GRIM_MEMORY_PREFS).getString("auction", null))
        assertTrue(vault.preferences(GRIM_MEMORY_PREFS).getBoolean(":paused", false))
        assertEquals("synthetic-chat", vault.preferences(GRIM_CHAT_PREFS).getString("exchanges", null))
        assertFalse(file(dir).readBytes().toString(Charsets.ISO_8859_1).contains("synthetic fees"))
    }

    @Test fun failedPublishLeavesLegacyAndRemovesTheUnverifiedFile() {
        val dir = tempDir()
        val legacy = fakeLegacy()
        legacy.put(GRIM_MEMORY_PREFS, "topic", "keep")
        expectActiveFailure {
            open(dir, legacy, afterWrite = { published ->
                val bytes = published.readBytes()
                bytes[bytes.lastIndex] = (bytes[bytes.lastIndex].toInt() xor 1).toByte()
                published.writeBytes(bytes)
            })
        }
        assertEquals("keep", legacy.stores.getValue(GRIM_MEMORY_PREFS)["topic"])
        assertFalse(file(dir).exists())
        assertNoTemps(dir)
    }

    @Test fun legacyChangeDuringMigrationDropsTheUnverifiedCopy() {
        val dir = tempDir()
        val legacy = fakeLegacy()
        legacy.put(GRIM_MEMORY_PREFS, "topic", "original")
        legacy.divergeOnSecondMemoryRead = true
        expectActiveFailure { open(dir, legacy) }
        assertEquals("changed-during-migration", legacy.stores.getValue(GRIM_MEMORY_PREFS)["topic"])
        assertFalse(file(dir).exists())
        assertNoTemps(dir)
    }

    @Test fun failedLegacyClearKeepsBothCopiesUntilALaterOpenFinishes() {
        val dir = tempDir()
        val legacy = fakeLegacy()
        legacy.put(GRIM_MEMORY_PREFS, "topic", "keep")
        legacy.failClear = true
        expectActiveFailure { open(dir, legacy) }
        assertEquals("keep", legacy.stores.getValue(GRIM_MEMORY_PREFS)["topic"])
        assertTrue(file(dir).isFile)
        legacy.failClear = false
        val vault = open(dir, legacy)
        assertTrue(legacy.stores.getValue(GRIM_MEMORY_PREFS).isEmpty())
        assertEquals("keep", vault.preferences(GRIM_MEMORY_PREFS).getString("topic", null))
    }

    @Test fun damagedFileDoesNotClearOrReplaceLegacy() {
        val dir = tempDir()
        val created = open(dir)
        assertTrue(created.preferences(GRIM_MEMORY_PREFS).edit().putString("topic", "sealed").commit())
        val bytes = file(dir).readBytes()
        bytes[bytes.lastIndex] = (bytes[bytes.lastIndex].toInt() xor 1).toByte()
        file(dir).writeBytes(bytes)
        val legacy = fakeLegacy()
        legacy.put(GRIM_MEMORY_PREFS, "topic", "legacy-keep")
        expectActiveFailure { open(dir, legacy) }
        assertEquals("legacy-keep", legacy.stores.getValue(GRIM_MEMORY_PREFS)["topic"])
        assertTrue(file(dir).readBytes().contentEquals(bytes))
    }

    @Test fun fsyncFailureCleansTheTempAndLeavesThePreviousFile() {
        val dir = tempDir()
        val writes = AtomicInteger()
        val writer = GrimDurableWriter(syncFile = {
            if (writes.incrementAndGet() > 1) throw IOException("synthetic fsync failure")
            it.sync()
        })
        val vault = open(dir, writer = writer)
        assertTrue(vault.preferences(GRIM_MEMORY_PREFS).edit().putString("topic", "v1").commit())
        val before = file(dir).readBytes()
        assertFalse(vault.preferences(GRIM_MEMORY_PREFS).edit().putString("topic", "v2").commit())
        assertEquals("v1", vault.preferences(GRIM_MEMORY_PREFS).getString("topic", null))
        assertTrue(file(dir).readBytes().contentEquals(before))
        assertNoTemps(dir)
    }

    @Test fun renameFailureCleansTheTempAndPublishesNothing() {
        val dir = tempDir()
        val legacy = fakeLegacy()
        legacy.put(GRIM_CHAT_PREFS, "exchanges", "keep")
        val writer = GrimDurableWriter(move = { _, _ -> throw IOException("synthetic rename failure") })
        expectActiveFailure { open(dir, legacy, writer = writer) }
        assertEquals("keep", legacy.stores.getValue(GRIM_CHAT_PREFS)["exchanges"])
        assertFalse(file(dir).exists())
        assertNoTemps(dir)
    }

    @Test fun installIfEmptyPublishesBothStoresOrNeither() {
        val dir = tempDir()
        val vault = open(dir)
        val records = listOf(
            GrimRecoveryRecord(GRIM_MEMORY_PREFS, "auction", "s:synthetic fees"),
            GrimRecoveryRecord(GRIM_CHAT_PREFS, "exchanges", "s:synthetic-chat")
        )
        assertTrue(vault.installIfEmpty(records))
        assertEquals(records, vault.records())
        assertEquals("synthetic fees", vault.preferences(GRIM_MEMORY_PREFS).getString("auction", null))
        assertEquals("synthetic-chat", vault.preferences(GRIM_CHAT_PREFS).getString("exchanges", null))

        val failing = open(tempDir(), writer = GrimDurableWriter(move = { _, _ ->
            throw IOException("synthetic rename failure")
        }))
        expectActiveFailure {
            failing.installIfEmpty(listOf(GrimRecoveryRecord(GRIM_MEMORY_PREFS, "topic", "s:nope")))
        }
        assertTrue(failing.records().isEmpty())
        assertNull(failing.preferences(GRIM_MEMORY_PREFS).getString("topic", null))
        assertNull(failing.preferences(GRIM_CHAT_PREFS).getString("exchanges", null))
    }

    @Test fun installIfEmptyRejectsAStoreThatAlreadyHasData() {
        val vault = open(tempDir())
        assertTrue(vault.preferences(GRIM_MEMORY_PREFS).edit().putString("topic", "keep").commit())
        assertFalse(vault.installIfEmpty(listOf(
            GrimRecoveryRecord(GRIM_MEMORY_PREFS, "topic", "s:replace"),
            GrimRecoveryRecord(GRIM_CHAT_PREFS, "exchanges", "s:replace")
        )))
        assertEquals("keep", vault.preferences(GRIM_MEMORY_PREFS).getString("topic", null))
        assertNull(vault.preferences(GRIM_CHAT_PREFS).getString("exchanges", null))
    }

    @Test fun installIfEmptyRejectsAWriteThatLandsInsideTheTransaction() {
        val vault = open(tempDir())
        vault.beforeInstallPublish = {
            assertTrue(vault.preferences(GRIM_CHAT_PREFS).edit().putString("exchanges", "concurrent").commit())
        }
        assertFalse(vault.installIfEmpty(listOf(
            GrimRecoveryRecord(GRIM_MEMORY_PREFS, "topic", "s:from-archive")
        )))
        assertEquals("concurrent", vault.preferences(GRIM_CHAT_PREFS).getString("exchanges", null))
        assertNull(vault.preferences(GRIM_MEMORY_PREFS).getString("topic", null))
    }

    @Test fun parallelInstallsPublishExactlyOneCopy() {
        val vault = open(tempDir())
        val gate = CountDownLatch(1)
        val wins = AtomicInteger()
        val errors = AtomicInteger()
        val threads = List(8) { index ->
            thread {
                gate.await()
                try {
                    val installed = vault.installIfEmpty(listOf(
                        GrimRecoveryRecord(GRIM_MEMORY_PREFS, "k$index", "s:v$index")
                    ))
                    if (installed) wins.incrementAndGet()
                } catch (e: Throwable) {
                    errors.incrementAndGet()
                }
            }
        }
        gate.countDown()
        threads.forEach { it.join() }
        assertEquals(0, errors.get())
        assertEquals(1, wins.get())
        assertEquals(1, vault.entries(GRIM_MEMORY_PREFS).size)
        assertTrue(vault.entries(GRIM_CHAT_PREFS).isEmpty())
    }

    @Test fun parallelEditsKeepBothKeys() {
        val dir = tempDir()
        val vault = open(dir)
        val gate = CountDownLatch(1)
        val threads = List(2) { index ->
            thread {
                gate.await()
                assertTrue(vault.preferences(GRIM_MEMORY_PREFS).edit().putString("k$index", "v$index").commit())
            }
        }
        gate.countDown()
        threads.forEach { it.join() }
        assertEquals("v0", vault.preferences(GRIM_MEMORY_PREFS).getString("k0", null))
        assertEquals("v1", vault.preferences(GRIM_MEMORY_PREFS).getString("k1", null))
        assertNoTemps(dir)
    }

    @Test fun invalidArchiveRecordsDoNotCreateAFile() {
        val dir = tempDir()
        val vault = open(dir)
        expectActiveFailure {
            vault.installIfEmpty(listOf(GrimRecoveryRecord("other", "topic", "s:value")))
        }
        expectActiveFailure {
            vault.installIfEmpty(listOf(
                GrimRecoveryRecord(GRIM_MEMORY_PREFS, "topic", "s:one"),
                GrimRecoveryRecord(GRIM_MEMORY_PREFS, "topic", "s:two")
            ))
        }
        assertFalse(file(dir).exists())
        assertTrue(vault.records().isEmpty())
    }

    @Test fun loneSurrogateIsRejectedAndThePreviousValueRemains() {
        val vault = open(tempDir())
        val memory = vault.preferences(GRIM_MEMORY_PREFS)
        assertTrue(memory.edit().putString("topic", "keep").commit())
        assertFalse(memory.edit().putString("topic", "\uD83D").commit())
        assertEquals("keep", memory.getString("topic", null))
    }

    @Test fun api24FailsClosedBeforeTouchingLegacyOrCreatingADirectory() {
        val root = tempDir()
        val dir = File(root, "vault")
        val legacy = fakeLegacy()
        legacy.put(GRIM_MEMORY_PREFS, "topic", "keep")
        try {
            GrimActiveVault.openForTest(dir, sdkInt = 24, legacy = legacy, key = key)
            fail("API 24 opened the vault")
        } catch (e: GrimActiveStorageException) {
            assertEquals("Encrypted Grim storage requires Android 8 (API 26) or newer.", e.message)
        }
        assertFalse(dir.exists())
        assertEquals("keep", legacy.stores.getValue(GRIM_MEMORY_PREFS)["topic"])
    }

    @Test fun keystoreIsRequiredOnDeviceBuildsAndRefusedBelowApi26() {
        try {
            GrimKeystoreKeys.open(24)
            fail("API 24 reached the keystore")
        } catch (e: GrimActiveStorageException) {
            assertEquals("Encrypted Grim storage requires Android 8 (API 26) or newer.", e.message)
        }
        try {
            grimActiveKey(24)
            fail("API 24 reached the keystore")
        } catch (e: GrimActiveStorageException) {
            assertEquals("Encrypted Grim storage requires Android 8 (API 26) or newer.", e.message)
        }
        try {
            grimActiveKey(26)
            fail("Unit test reached a hardware keystore")
        } catch (e: GrimActiveStorageException) {
            assertEquals("Android Keystore could not provide the Grim key.", e.message)
        }
        grimMayCreateActiveKey(aliasPresent = true, sealedFileExists = true)
        grimMayCreateActiveKey(aliasPresent = false, sealedFileExists = false)
        try {
            grimMayCreateActiveKey(aliasPresent = false, sealedFileExists = true)
            fail("A missing key was allowed to replace an existing sealed file")
        } catch (e: GrimActiveStorageException) {
            assertEquals(
                "The Android Keystore key for existing Grim data is unavailable. Nothing was replaced.",
                e.message
            )
        }
        try {
            GrimKeystoreKeys.open(26)
            fail("Unit test reached a hardware keystore")
        } catch (e: GrimActiveStorageException) {
            assertEquals("Android Keystore could not provide the Grim key.", e.message)
        }
    }

    @Test fun userSelectedStreamRoundTripsAndRefusesANonEmptyStore() {
        val source = open(tempDir())
        assertTrue(source.preferences(GRIM_MEMORY_PREFS).edit().putString("auction", "synthetic fees").commit())
        assertTrue(source.preferences(GRIM_CHAT_PREFS).edit().putString("exchanges", "synthetic-chat").commit())
        val destination = MemoryDestination()
        val stores = GrimActiveStores(
            GrimHistory(source.preferences(GRIM_CHAT_PREFS)),
            GrimMemory(source.preferences(GRIM_MEMORY_PREFS)),
            source
        )
        val summary = stores.exportTo(destination, secret, 100_000)
        assertEquals(listOf(GRIM_MEMORY_PREFS, GRIM_CHAT_PREFS), source.records().map { it.kind })
        val restoredVault = open(tempDir())
        val restored = GrimUserArchive.restore(destination, secret, restoredVault)
        assertEquals(summary, restored)
        assertEquals(source.records(), restoredVault.records())

        assertTrue(restoredVault.preferences(GRIM_MEMORY_PREFS).edit().putString("extra", "keep").commit())
        try {
            GrimUserArchive.restore(destination, secret, restoredVault)
            fail("Restore replaced a non-empty store")
        } catch (e: GrimRecoveryException) {
            assertTrue(e.message!!.contains("changed") || e.message!!.contains("not empty"))
        }
        assertEquals("keep", restoredVault.preferences(GRIM_MEMORY_PREFS).getString("extra", null))
        assertEquals("synthetic fees", restoredVault.preferences(GRIM_MEMORY_PREFS).getString("auction", null))
    }

    @Test fun remoteArchiveDestinationsAreRefused() {
        for (scheme in listOf("https", "HTTP", "file", "ftp", "ftps", "ws", "wss", "data", null)) {
            expectActiveFailure { grimRejectRemoteArchiveDestination(scheme) }
        }
        grimRejectRemoteArchiveDestination("content")
        grimRejectRemoteArchiveDestination("CONTENT")
    }

    @Test fun twoVaultInstancesShareOneProcessLock() {
        val dir = tempDir()
        val first = open(dir)
        val second = open(dir)
        val gate = CountDownLatch(1)
        val errors = AtomicInteger()
        val threads = listOf(
            thread {
                gate.await()
                try {
                    check(first.preferences(GRIM_MEMORY_PREFS).edit().putString("fromFirst", "one").commit())
                } catch (e: Throwable) {
                    errors.incrementAndGet()
                }
            },
            thread {
                gate.await()
                try {
                    check(second.preferences(GRIM_CHAT_PREFS).edit().putString("fromSecond", "two").commit())
                } catch (e: Throwable) {
                    errors.incrementAndGet()
                }
            }
        )
        gate.countDown()
        threads.forEach { it.join() }
        assertEquals(0, errors.get())
        assertEquals("one", second.preferences(GRIM_MEMORY_PREFS).getString("fromFirst", null))
        assertEquals("two", first.preferences(GRIM_CHAT_PREFS).getString("fromSecond", null))
        assertNoTemps(dir)
    }

    @Test fun loneSurrogateInLegacyMigratesAsWellFormedText() {
        val dir = tempDir()
        val legacy = fakeLegacy()
        legacy.put(GRIM_MEMORY_PREFS, "topic", "keep\uD83Dtail")
        legacy.put(GRIM_CHAT_PREFS, "exchanges", "\uD83D\uDE00ok")
        val vault = open(dir, legacy)
        assertEquals("keep\uFFFDtail", vault.preferences(GRIM_MEMORY_PREFS).getString("topic", null))
        assertEquals("\uD83D\uDE00ok", vault.preferences(GRIM_CHAT_PREFS).getString("exchanges", null))
        assertTrue(legacy.stores.getValue(GRIM_MEMORY_PREFS).isEmpty())
        assertTrue(legacy.stores.getValue(GRIM_CHAT_PREFS).isEmpty())
        val again = open(dir, legacy)
        assertEquals("keep\uFFFDtail", again.preferences(GRIM_MEMORY_PREFS).getString("topic", null))
    }

    @Test fun returnedRecordsAreACopy() {
        val vault = open(tempDir())
        assertTrue(vault.installIfEmpty(listOf(
            GrimRecoveryRecord(GRIM_MEMORY_PREFS, "topic", "s:synthetic")
        )))
        val snapshot = vault.records().toMutableList()
        snapshot.clear()
        assertEquals("synthetic", vault.records().single().value.removePrefix("s:"))
    }

    private fun open(
        dir: File,
        legacy: FakeLegacy = fakeLegacy(),
        writer: GrimDurableWriter = GrimDurableWriter(),
        afterWrite: ((File) -> Unit)? = null
    ) = GrimActiveVault.openForTest(dir, sdkInt = 26, legacy = legacy, key = key, writer = writer, afterWrite = afterWrite)

    private fun fakeLegacy() = FakeLegacy()

    private fun tempDir(): File = Files.createTempDirectory("grim-active").toFile()

    private fun file(dir: File) = File(dir, "grim_active.grimact")

    private fun assertNoTemps(dir: File) {
        val temps = dir.walkTopDown().filter { it.name.endsWith(".tmp") }.toList()
        assertTrue(temps.toString(), temps.isEmpty())
    }

    private fun expectActiveFailure(block: () -> Unit) {
        try {
            block()
            fail("Expected GrimActiveStorageException")
        } catch (expected: GrimActiveStorageException) {
            // Expected path.
        }
    }

    private class FakeLegacy : GrimLegacyVault {
        val stores = mutableMapOf(
            GRIM_MEMORY_PREFS to mutableMapOf<String, Any>(),
            GRIM_CHAT_PREFS to mutableMapOf<String, Any>()
        )
        var failClear = false
        var divergeOnSecondMemoryRead = false
        private var memoryReads = 0

        fun put(slot: String, key: String, value: Any) {
            stores.getValue(slot)[key] = value
        }

        override fun read(name: String): Map<String, Any> {
            if (name == GRIM_MEMORY_PREFS) {
                memoryReads++
                if (divergeOnSecondMemoryRead && memoryReads >= 2) {
                    stores.getValue(name)["topic"] = "changed-during-migration"
                }
            }
            return stores.getValue(name).toMap()
        }

        override fun clear(name: String) {
            if (failClear) throw GrimActiveStorageException("synthetic clear failure")
            stores.getValue(name).clear()
        }
    }

    private class MemoryDestination : GrimSelectedDestination {
        private var bytes = ByteArray(0)

        override fun openOutput(): OutputStream = object : ByteArrayOutputStream() {
            override fun close() {
                super.close()
                bytes = toByteArray()
            }
        }

        override fun openInput(): InputStream = ByteArrayInputStream(bytes)
    }
}
