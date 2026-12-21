package com.example.data.grim

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import java.io.File
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import javax.crypto.spec.SecretKeySpec
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// PRIV-03 on the Android preference types the app already uses. Synthetic
// values only. Robolectric has no Android Keystore, so the screen factory
// uses its in-process AES key here and nowhere on a device build.
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@SuppressLint("NewApi")
class GrimActiveStorageAndroidTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val secret = "synthetic-recovery-secret".toCharArray()
    private val installedKey = SecretKeySpec(ByteArray(32) { 11 }, "AES")

    private fun openStores() = openGrimActiveStoresForTest(context, key = installedKey)

    @Before fun clean() {
        context.getSharedPreferences(GRIM_MEMORY_PREFS, Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences(GRIM_CHAT_PREFS, Context.MODE_PRIVATE).edit().clear().commit()
        File(context.filesDir, "grim_active").deleteRecursively()
    }

    @Test fun legacyPreferencesMigrateIntoTheEncryptedStores() = runTest {
        val memoryPrefs = context.getSharedPreferences(GRIM_MEMORY_PREFS, Context.MODE_PRIVATE)
        val chatPrefs = context.getSharedPreferences(GRIM_CHAT_PREFS, Context.MODE_PRIVATE)
        GrimMemory(memoryPrefs).execute("/remember auction = synthetic buyer fees")
        GrimMemory(memoryPrefs).execute("/memory off")
        GrimHistory(chatPrefs).save(listOf(GrimExchange("synthetic question", "synthetic reply 🎲")))

        val stores = openStores()
        val prefsDir = File(context.applicationInfo.dataDir, "shared_prefs")
        for (name in listOf(GRIM_MEMORY_PREFS, GRIM_CHAT_PREFS)) {
            assertFalse(File(prefsDir, "$name.xml").exists())
            assertFalse(File(prefsDir, "$name.xml.bak").exists())
        }
        val listed = stores.memory.execute("/memory")
        assertTrue(listed.message.contains("Recall paused"))
        assertTrue(listed.message.contains("auction = synthetic buyer fees"))
        assertEquals(
            listOf(GrimExchange("synthetic question", "synthetic reply 🎲")),
            stores.history.load()
        )
        stores.memory.execute("/memory on")
        assertTrue(stores.memory.recall("auction").json.contains("synthetic buyer fees"))
        stores.history.save(emptyList())
        assertTrue(stores.history.load().isEmpty())
        assertTrue(stores.memory.execute("/memory").message.contains("auction = synthetic buyer fees"))

        val sealed = File(context.filesDir, "grim_active/grim_active.grimact")
        val raw = sealed.readBytes().toString(Charsets.ISO_8859_1)
        assertFalse(raw.contains("synthetic buyer fees"))
        assertFalse(raw.contains("synthetic reply"))

        val again = openStores()
        assertTrue(again.memory.execute("/memory").message.contains("synthetic buyer fees"))
        assertTrue(again.history.load().isEmpty())
    }

    @Test fun unsupportedLegacyValueIsLeftUntouched() {
        val memoryPrefs = context.getSharedPreferences(GRIM_MEMORY_PREFS, Context.MODE_PRIVATE)
        assertTrue(memoryPrefs.edit().putString("topic", "keep").putInt("count", 3).commit())
        try {
            openStores()
            fail("Unsupported legacy value was migrated")
        } catch (expected: GrimActiveStorageException) {
            assertTrue(expected.message!!.contains("unsupported"))
        }
        assertEquals("keep", memoryPrefs.getString("topic", null))
        assertEquals(3, memoryPrefs.getInt("count", 0))
        assertFalse(File(context.filesDir, "grim_active/grim_active.grimact").exists())
    }

    @Test fun api24DoesNotMigrateLegacyPreferences() {
        val memoryPrefs = context.getSharedPreferences(GRIM_MEMORY_PREFS, Context.MODE_PRIVATE)
        assertTrue(memoryPrefs.edit().putString("topic", "keep").commit())
        try {
            openGrimActiveStores(context, sdkInt = 24)
            fail("API 24 opened encrypted storage")
        } catch (expected: GrimActiveStorageException) {
            assertEquals(
                "Encrypted Grim storage requires Android 8 (API 26) or newer.",
                expected.message
            )
        }
        assertEquals("keep", memoryPrefs.getString("topic", null))
        assertFalse(File(context.filesDir, "grim_active").exists())
    }

    @Test fun httpsArchiveUriIsRefusedBeforeAnyOpen() {
        try {
            UriGrimDestination(context.contentResolver, Uri.parse("https://example.invalid/archive"))
            fail("Remote destination was accepted")
        } catch (expected: GrimActiveStorageException) {
            assertEquals(
                "Recovery archives are written only to a content destination you choose.",
                expected.message
            )
        }
        UriGrimDestination(context.contentResolver, Uri.parse("content://com.example.synthetic/archive"))
    }

    @Test fun liveReplyTruncationDoesNotSplitASurrogateAndExports() = runTest {
        val plan = GrimTurnPlan(GrimIntent.DIRECT, expanded = false, followUp = false)
        assertEquals(2400, plan.maxReplyChars)
        val split = "a".repeat(2399) + "\uD83D\uDE00"
        val reply = generateGrimReply(emptyList(), "synthetic", plan) { split }
        assertEquals("a".repeat(2399), reply)
        exportCleanly(reply)

        val fitted = "a".repeat(2398) + "\uD83D\uDE00"
        val kept = generateGrimReply(emptyList(), "synthetic", plan) { fitted }
        assertEquals(fitted, kept)
        exportCleanly(kept)
        exportCleanly("\uD83D\uDE00".grimTakeWellFormed(1))
        assertEquals(2, "\uD83C\uDDFA\uD83C\uDDF8".grimTakeWellFormed(3).length)
    }

    @Test fun revisedMemoryTruncationDoesNotSplitASurrogateAndExports() = runTest {
        val history = listOf(GrimExchange("synthetic question", "synthetic answer"))
        val split = reviewGrimAnswer(history, "", GrimPerformance()) {
            if (it.step == GrimStep.CRITIQUE) "synthetic critique" else "b".repeat(4799) + "\uD83D\uDE00"
        }
        assertEquals("b".repeat(4799), split)
        exportCleanly(split)

        val kept = reviewGrimAnswer(history, "", GrimPerformance()) {
            if (it.step == GrimStep.CRITIQUE) "synthetic critique" else "b".repeat(4798) + "\uD83D\uDE00"
        }
        assertEquals("b".repeat(4798) + "\uD83D\uDE00", kept)
        exportCleanly(kept)
    }

    private fun exportCleanly(text: String) {
        val (archive, summary) = grimExportRecoveryArchive(
            listOf(GrimRecoveryRecord("exchange", "0", text)),
            secret,
            100_000
        )
        val store = GrimInMemoryRecoveryStore()
        assertEquals(summary, grimRestoreRecoveryArchive(archive, secret, store))
        assertEquals(text, store.records().single().value)
    }
}
