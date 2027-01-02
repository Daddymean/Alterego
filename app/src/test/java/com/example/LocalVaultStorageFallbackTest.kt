package com.example

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.test.core.app.ApplicationProvider
import com.example.data.cloud.OperationType
import com.example.data.cloud.handleFirestoreError
import com.example.util.LocalVaultProfile
import java.io.File
import java.lang.reflect.Proxy
import org.json.JSONObject
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LocalVaultStorageFallbackTest {
    private lateinit var context: Context
    private fun prefs() = context.getSharedPreferences(LocalVaultProfile.PREFS_NAME, Context.MODE_PRIVATE)
    private fun file() = File(File(context.applicationInfo.dataDir, "shared_prefs"), LocalVaultProfile.PREFS_NAME + ".xml")

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        prefs().edit().clear().commit()
        file().parentFile?.mkdirs()
        file().delete()
        File(context.noBackupFilesDir, LocalVaultProfile.FAIL_CLOSED_MARKER).delete()
        context.getSharedPreferences("existing_install", Context.MODE_PRIVATE).edit().putInt("x", 1).commit()
        LocalVaultProfile.resetFileChecksForTests()
    }

    @After
    fun tearDown() {
        LocalVaultProfile.preferencesForTests = null
        LocalVaultProfile.firebaseConfiguredOverrideForTests = null
        prefs().edit().clear().commit()
        File(context.noBackupFilesDir, LocalVaultProfile.FAIL_CLOSED_MARKER).delete()
        LocalVaultProfile.resetFileChecksForTests()
    }

    private fun prefsFileId() = file().absolutePath

    @Suppress("UNCHECKED_CAST")
    private fun failedMigrationFiles(): Set<String> {
        val field = LocalVaultProfile::class.java.getDeclaredField("failedMigrationFiles")
        field.isAccessible = true
        return (field.get(LocalVaultProfile) as Set<String>).toSet()
    }

    /**
     * SharedPreferences wrapper that can fail commit() after Android has already
     * applied the in-memory change, matching a disk-full write.
     */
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
                        editor.commit()
                        false
                    } else {
                        val result = if (args == null) method.invoke(editor) else method.invoke(editor, *args)
                        if (result === editor) proxy else result
                    }
                } as SharedPreferences.Editor
                return proxy
            }
        }

    private fun throwingWritePrefs(real: SharedPreferences): SharedPreferences =
        object : SharedPreferences by real {
            override fun edit(): SharedPreferences.Editor {
                val editor = real.edit()
                lateinit var proxy: SharedPreferences.Editor
                proxy = Proxy.newProxyInstance(
                    SharedPreferences.Editor::class.java.classLoader,
                    arrayOf(SharedPreferences.Editor::class.java)
                ) { _, method, args ->
                    if (method.name == "commit") {
                        editor.commit()
                        throw IllegalStateException("synthetic disk write failure")
                    } else {
                        val result = if (args == null) method.invoke(editor) else method.invoke(editor, *args)
                        if (result === editor) proxy else result
                    }
                } as SharedPreferences.Editor
                return proxy
            }
        }

    @Test
    fun malformedPreferencesResolveToLocalInsteadOfMigratingToCloud() {
        for (content in listOf(
            "<map><string name=\"storage_mode\">cloud",
            "",
            "not xml",
            "<other><string name=\"storage_mode\">cloud</string></other>",
            "<map></map><map/>"
        )) {
            setUp()
            file().writeText(content)
            assertEquals(content, LocalVaultProfile.StoredMode.LOCAL, LocalVaultProfile.storedMode(context))
            assertEquals(content, LocalVaultProfile.MODE_LOCAL, prefs().getString(LocalVaultProfile.KEY_MODE, null))
            LocalVaultProfile.resetFileChecksForTests()
            assertEquals(LocalVaultProfile.StoredMode.LOCAL, LocalVaultProfile.storedMode(context))
        }
    }

    @Test
    fun validEmptyPreferencesStillMigrateExistingInstall() {
        file().writeText("<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n<map />")
        assertEquals(LocalVaultProfile.StoredMode.CLOUD, LocalVaultProfile.storedMode(context))
    }

    @Test
    fun failedInitialWriteStaysLocalAndRetriesPersistingLocal() {
        var failWrites = true
        val real = prefs()
        val wrapper = object : SharedPreferences by real {
            override fun edit(): SharedPreferences.Editor {
                val editor = real.edit()
                lateinit var proxy: SharedPreferences.Editor
                proxy = Proxy.newProxyInstance(
                    SharedPreferences.Editor::class.java.classLoader,
                    arrayOf(SharedPreferences.Editor::class.java)
                ) { _, method, args ->
                    if (method.name == "commit" && failWrites) {
                        // Android updates memory even when the disk write fails.
                        editor.commit()
                        false
                    } else {
                        val result = if (args == null) method.invoke(editor) else method.invoke(editor, *args)
                        if (result === editor) proxy else result
                    }
                } as SharedPreferences.Editor
                return proxy
            }
        }
        LocalVaultProfile.preferencesForTests = wrapper
        assertEquals(LocalVaultProfile.StoredMode.LOCAL, LocalVaultProfile.storedMode(context))
        assertEquals(LocalVaultProfile.StoredMode.LOCAL, LocalVaultProfile.storedMode(context))
        failWrites = false
        assertEquals(LocalVaultProfile.StoredMode.LOCAL, LocalVaultProfile.storedMode(context))
        assertEquals(LocalVaultProfile.MODE_LOCAL, real.getString(LocalVaultProfile.KEY_MODE, null))
    }

    @Test
    fun failedLocalToCloudSaveKeepsStoredModeLocalAndListsFailedFile() {
        prefs().edit().putString(LocalVaultProfile.KEY_MODE, LocalVaultProfile.MODE_LOCAL)
            .putBoolean(LocalVaultProfile.KEY_LOCAL_SELECTED, true)
            .commit()
        LocalVaultProfile.resetFileChecksForTests()
        assertEquals(LocalVaultProfile.StoredMode.LOCAL, LocalVaultProfile.storedMode(context))

        var failWrites = true
        val real = prefs()
        LocalVaultProfile.preferencesForTests = failingWritePrefs(real) { failWrites }

        assertFalse(LocalVaultProfile.setLocalSelected(context, false))
        assertEquals(LocalVaultProfile.StoredMode.LOCAL, LocalVaultProfile.storedMode(context))
        assertTrue(prefsFileId() in failedMigrationFiles())
        assertEquals(LocalVaultProfile.MODE_LOCAL, real.getString(LocalVaultProfile.KEY_MODE, null))

        failWrites = false
        LocalVaultProfile.resetFileChecksForTests()
        assertEquals(LocalVaultProfile.StoredMode.LOCAL, LocalVaultProfile.storedMode(context))
        assertEquals(LocalVaultProfile.MODE_LOCAL, real.getString(LocalVaultProfile.KEY_MODE, null))
    }

    @Test
    fun failedLocalToCloudSaveExceptionKeepsStoredModeLocalAndListsFailedFile() {
        prefs().edit().putString(LocalVaultProfile.KEY_MODE, LocalVaultProfile.MODE_LOCAL)
            .putBoolean(LocalVaultProfile.KEY_LOCAL_SELECTED, true)
            .commit()
        LocalVaultProfile.resetFileChecksForTests()
        assertEquals(LocalVaultProfile.StoredMode.LOCAL, LocalVaultProfile.storedMode(context))

        val real = prefs()
        LocalVaultProfile.preferencesForTests = throwingWritePrefs(real)

        assertFalse(LocalVaultProfile.setLocalSelected(context, false))
        assertEquals(LocalVaultProfile.StoredMode.LOCAL, LocalVaultProfile.storedMode(context))
        assertTrue(prefsFileId() in failedMigrationFiles())
        assertEquals(LocalVaultProfile.MODE_LOCAL, real.getString(LocalVaultProfile.KEY_MODE, null))
    }

    @Test
    fun successfulLocalToCloudSavesSwitchStoredModeToCloud() {
        prefs().edit().putString(LocalVaultProfile.KEY_MODE, LocalVaultProfile.MODE_LOCAL)
            .putBoolean(LocalVaultProfile.KEY_LOCAL_SELECTED, true)
            .commit()
        LocalVaultProfile.resetFileChecksForTests()
        assertEquals(LocalVaultProfile.StoredMode.LOCAL, LocalVaultProfile.storedMode(context))

        assertTrue(LocalVaultProfile.setLocalSelected(context, false))
        assertEquals(LocalVaultProfile.StoredMode.CLOUD, LocalVaultProfile.storedMode(context))
        assertEquals(LocalVaultProfile.MODE_CLOUD, prefs().getString(LocalVaultProfile.KEY_MODE, null))
        assertFalse(prefsFileId() in failedMigrationFiles())
        assertFalse(LocalVaultProfile.isLocalSelected(context))
    }

    @Test
    fun uiFacingStateMatchesStoredModeAfterFailedLocalToCloudSave() {
        LocalVaultProfile.firebaseConfiguredOverrideForTests = true
        prefs().edit().putString(LocalVaultProfile.KEY_MODE, LocalVaultProfile.MODE_LOCAL)
            .putBoolean(LocalVaultProfile.KEY_LOCAL_SELECTED, true)
            .commit()
        LocalVaultProfile.resetFileChecksForTests()
        assertTrue(LocalVaultProfile.isLocalSelected(context))
        assertEquals(LocalVaultProfile.LaunchMode.LOCAL_VAULT, LocalVaultProfile.launchMode(context))

        var failWrites = true
        LocalVaultProfile.preferencesForTests = failingWritePrefs(prefs()) { failWrites }

        // MainActivity keeps the Local UI when setLocalSelected returns false.
        val saved = LocalVaultProfile.setLocalSelected(context, false)
        assertFalse(saved)
        val uiShowsLocal = !saved
        assertTrue(uiShowsLocal)
        assertEquals(LocalVaultProfile.StoredMode.LOCAL, LocalVaultProfile.storedMode(context))
        assertTrue(LocalVaultProfile.isLocalSelected(context))
        assertEquals(LocalVaultProfile.LaunchMode.LOCAL_VAULT, LocalVaultProfile.launchMode(context))
        assertTrue(LocalVaultProfile.isCloudBlocked(context))
        assertTrue(prefsFileId() in failedMigrationFiles())
    }

    @Test
    fun installedContextIsApplicationContext() {
        LocalVaultProfile.install(ContextWrapper(context))
        assertSame(context.applicationContext, LocalVaultProfile.installedContext())
    }

    @Test
    fun firestoreErrorLogRemovesUidAndDocumentIds() {
        val uid = "private-user-identifier"
        val log = handleFirestoreError(
            IllegalStateException("Failed to read users/$uid/journalEntries/private-entry"),
            OperationType.GET,
            "users/$uid/journalEntries/private-entry"
        )
        assertFalse(log.contains(uid))
        assertFalse(log.contains("private-entry"))
        assertEquals(
            "users/[redacted]/journalEntries/[redacted]",
            JSONObject(log).getString("path").replace("\\/", "/")
        )
    }
}
