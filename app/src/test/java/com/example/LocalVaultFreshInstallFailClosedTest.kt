package com.example

import android.content.Context
import android.content.SharedPreferences
import androidx.test.core.app.ApplicationProvider
import com.example.util.FirebaseBootstrap
import com.example.util.LocalVaultProfile
import com.example.util.configureAppCheck
import com.google.firebase.FirebaseApp
import java.io.File
import java.lang.reflect.Proxy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Fresh-install privacy defaults. Synthetic files and preference values only.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LocalVaultFreshInstallFailClosedTest {
    private lateinit var context: Context

    private fun prefs() =
        context.getSharedPreferences(LocalVaultProfile.PREFS_NAME, Context.MODE_PRIVATE)

    private fun prefsDir() = File(context.applicationInfo.dataDir, "shared_prefs")

    private fun vaultFile() = File(prefsDir(), LocalVaultProfile.PREFS_NAME + ".xml")

    private fun prefsFileId() = vaultFile().absolutePath

    @Suppress("UNCHECKED_CAST")
    private fun failedMigrationFiles(): Set<String> {
        val field = LocalVaultProfile::class.java.getDeclaredField("failedMigrationFiles")
        field.isAccessible = true
        return (field.get(LocalVaultProfile) as Set<String>).toSet()
    }

    private fun failingWritePrefs(real: SharedPreferences, failWrites: () -> Boolean): SharedPreferences =
        object : SharedPreferences by real {
            override fun edit(): SharedPreferences.Editor {
                val editor = real.edit()
                lateinit var proxy: SharedPreferences.Editor
                proxy = Proxy.newProxyInstance(
                    SharedPreferences.Editor::class.java.classLoader,
                    arrayOf(SharedPreferences.Editor::class.java)
                ) { _, method, args ->
                    if (method.name == "commit" && failWrites()) {
                        // Disk write fails and nothing durable is stored.
                        false
                    } else {
                        val result = if (args == null) method.invoke(editor) else method.invoke(editor, *args)
                        if (result === editor) proxy else result
                    }
                } as SharedPreferences.Editor
                return proxy
            }
        }

    /** Clears vault state and any files that would make this look like an existing install. */
    private fun wipeToFreshInstall() {
        LocalVaultProfile.preferencesForTests = null
        prefs().edit().clear().commit()
        vaultFile().delete()
        File(prefsDir(), LocalVaultProfile.PREFS_NAME + ".xml.bak").delete()
        prefsDir().listFiles()?.forEach { file ->
            if (file.name.endsWith(".xml") || file.name.endsWith(".xml.bak")) file.delete()
        }
        listOf("mirror_persona_db", "alterego_offline_journal_v7").forEach { name ->
            context.getDatabasePath(name).delete()
            File(context.getDatabasePath(name).path + "-wal").delete()
            File(context.getDatabasePath(name).path + "-shm").delete()
        }
        LocalVaultProfile.resetFileChecksForTests()
        File(context.noBackupFilesDir, LocalVaultProfile.FAIL_CLOSED_MARKER).delete()
        FirebaseApp.getApps(context).toList().forEach { it.delete() }
    }

    private fun markLocalDataCreatedAfterFirstLaunch() {
        context.getDatabasePath("mirror_persona_db").parentFile?.mkdirs()
        context.getDatabasePath("mirror_persona_db").writeText("synthetic-local-db")
        context.getSharedPreferences("alterego_runtime", Context.MODE_PRIVATE)
            .edit().putInt("started", 1).commit()
    }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        LocalVaultProfile.install(context)
        LocalVaultProfile.firebaseConfiguredOverrideForTests = true
        wipeToFreshInstall()
    }

    @After
    fun tearDown() {
        LocalVaultProfile.preferencesForTests = null
        LocalVaultProfile.firebaseConfiguredOverrideForTests = null
        wipeToFreshInstall()
    }

    @Test
    fun freshInstallFailedFirstSaveGivesLocalOnNextLaunch() {
        var failWrites = true
        LocalVaultProfile.preferencesForTests = failingWritePrefs(prefs()) { failWrites }

        assertEquals(LocalVaultProfile.StoredMode.LOCAL, LocalVaultProfile.storedMode(context))
        assertTrue(LocalVaultProfile.isLocalSelected(context))
        assertTrue(LocalVaultProfile.isCloudBlocked(context))
        assertEquals(LocalVaultProfile.LaunchMode.LOCAL_VAULT, LocalVaultProfile.launchMode(context))
        assertTrue(prefsFileId() in failedMigrationFiles())
        configureAppCheck(context, null)
        FirebaseBootstrap.ensureInitializedIfCloudMode(context)
        assertTrue(FirebaseApp.getApps(context).isEmpty())

        // First launch created local data, then the process died before Local was saved.
        markLocalDataCreatedAfterFirstLaunch()
        failWrites = false
        LocalVaultProfile.preferencesForTests = null
        LocalVaultProfile.resetFileChecksForTests()
        assertNull(prefs().getString(LocalVaultProfile.KEY_MODE, null))

        assertEquals(LocalVaultProfile.StoredMode.LOCAL, LocalVaultProfile.storedMode(context))
        assertTrue(LocalVaultProfile.isLocalSelected(context))
        assertTrue(LocalVaultProfile.isCloudBlocked(context))
        assertEquals(LocalVaultProfile.LaunchMode.LOCAL_VAULT, LocalVaultProfile.launchMode(context))
        configureAppCheck(context, null)
        FirebaseBootstrap.ensureInitializedIfCloudMode(context)
        assertTrue(FirebaseApp.getApps(context).isEmpty())
        assertEquals(LocalVaultProfile.MODE_LOCAL, prefs().getString(LocalVaultProfile.KEY_MODE, null))
    }

    @Test
    fun missingStoredValueGivesLocal() {
        assertNull(prefs().getString(LocalVaultProfile.KEY_MODE, null))
        assertEquals(LocalVaultProfile.StoredMode.LOCAL, LocalVaultProfile.storedMode(context))
        assertTrue(LocalVaultProfile.isCloudBlocked(context))
        configureAppCheck(context, null)
        FirebaseBootstrap.ensureInitializedIfCloudMode(context)
        assertTrue(FirebaseApp.getApps(context).isEmpty())

        wipeToFreshInstall()
        vaultFile().parentFile?.mkdirs()
        vaultFile().writeText("<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n<map />")
        LocalVaultProfile.resetFileChecksForTests()
        assertEquals(LocalVaultProfile.StoredMode.LOCAL, LocalVaultProfile.storedMode(context))
        assertTrue(LocalVaultProfile.isCloudBlocked(context))
    }

    @Test
    fun corruptStoredValueGivesLocal() {
        for (content in listOf(
            "<map><string name=\"storage_mode\">cloud",
            "not xml",
            ""
        )) {
            wipeToFreshInstall()
            vaultFile().parentFile?.mkdirs()
            vaultFile().writeText(content)
            LocalVaultProfile.resetFileChecksForTests()
            assertEquals(content, LocalVaultProfile.StoredMode.LOCAL, LocalVaultProfile.storedMode(context))
            assertTrue(content, LocalVaultProfile.isCloudBlocked(context))
            configureAppCheck(context, null)
            FirebaseBootstrap.ensureInitializedIfCloudMode(context)
            assertTrue(content, FirebaseApp.getApps(context).isEmpty())
        }

        wipeToFreshInstall()
        prefs().edit().putString(LocalVaultProfile.KEY_MODE, "garbage").commit()
        LocalVaultProfile.resetFileChecksForTests()
        assertEquals(LocalVaultProfile.StoredMode.LOCAL, LocalVaultProfile.storedMode(context))
        assertTrue(LocalVaultProfile.isCloudBlocked(context))
    }

    @Test
    fun successfulExplicitCloudChoiceStillGivesCloud() {
        assertEquals(LocalVaultProfile.StoredMode.LOCAL, LocalVaultProfile.storedMode(context))
        assertTrue(LocalVaultProfile.setLocalSelected(context, false))
        assertEquals(LocalVaultProfile.StoredMode.CLOUD, LocalVaultProfile.storedMode(context))
        assertEquals(LocalVaultProfile.MODE_CLOUD, prefs().getString(LocalVaultProfile.KEY_MODE, null))
        assertFalse(LocalVaultProfile.isLocalSelected(context))
        assertFalse(LocalVaultProfile.isCloudBlocked(context))
        assertEquals(LocalVaultProfile.LaunchMode.FIREBASE_AUTH, LocalVaultProfile.launchMode(context))
        assertFalse(prefsFileId() in failedMigrationFiles())
    }
}
