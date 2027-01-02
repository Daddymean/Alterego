package com.example

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.test.core.app.ApplicationProvider
import com.example.data.cloud.OperationType
import com.example.data.cloud.handleFirestoreError
import com.example.util.LocalVaultProfile
import com.example.util.FirebaseBootstrap
import com.example.util.configureAppCheck
import com.google.firebase.FirebaseApp
import java.io.File
import java.lang.reflect.Proxy
import java.nio.file.Files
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
    private fun veto() = File(context.filesDir, "alterego_local_vault_cloud_consent_pending")

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        prefs().edit().clear().commit()
        file().parentFile?.mkdirs()
        file().delete()
        veto().delete()
        context.getSharedPreferences("existing_install", Context.MODE_PRIVATE).edit().putInt("x", 1).commit()
        LocalVaultProfile.resetFileChecksForTests()
    }

    @After
    fun tearDown() {
        LocalVaultProfile.preferencesForTests = null
        LocalVaultProfile.firebaseConfiguredOverrideForTests = null
        FirebaseApp.getApps(context).toList().forEach { it.delete() }
        prefs().edit().clear().commit()
        veto().delete()
        LocalVaultProfile.resetFileChecksForTests()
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
    fun failedExplicitCloudChoiceRollsBackAndRequiresNewConsent() {
        val real = prefs()
        assertTrue(LocalVaultProfile.setLocalSelected(context, true))
        LocalVaultProfile.install(context)
        LocalVaultProfile.firebaseConfiguredOverrideForTests = true
        var failCloud = true
        LocalVaultProfile.preferencesForTests = interceptModeCommit(real) { selected, editor ->
            // Simulate an ambiguous/interrupted commit: both memory and disk may
            // already contain Cloud despite the returned false result.
            if (selected == false && failCloud) {
                assertTrue(editor.commit())
                false
            } else editor.commit()
        }
        assertFalse(LocalVaultProfile.setLocalSelected(context, false))

        assertTrue(LocalVaultProfile.isCloudBlockedForProcess())
        assertEquals(LocalVaultProfile.LaunchMode.LOCAL_VAULT, LocalVaultProfile.launchMode(context))
        assertEquals(LocalVaultProfile.MODE_LOCAL, real.getString(LocalVaultProfile.KEY_MODE, null))
        assertTrue(real.getBoolean(LocalVaultProfile.KEY_LOCAL_SELECTED, false))
        configureAppCheck(context, null)
        FirebaseBootstrap.ensureInitializedIfCloudMode(context)
        assertTrue(FirebaseApp.getApps(context).isEmpty())

        failCloud = false
        // Fixing disk availability alone must not enable Cloud.
        LocalVaultProfile.resetFileChecksForTests()
        assertTrue(LocalVaultProfile.isCloudBlocked(context))
        assertTrue(LocalVaultProfile.setLocalSelected(context, false))
        assertTrue(LocalVaultProfile.isCloudModeActive(context))
    }

    @Test
    fun failedCloudChoiceAndFailedRollbackRemainLocalAfterSimulatedProcessRestart() {
        val real = prefs()
        assertTrue(LocalVaultProfile.setLocalSelected(context, true))
        LocalVaultProfile.install(context)
        LocalVaultProfile.firebaseConfiguredOverrideForTests = true
        var failRollback = true
        LocalVaultProfile.preferencesForTests = interceptModeCommit(real) { selected, editor ->
            if (selected == false) {
                assertTrue(editor.commit())
                throw IllegalStateException("Synthetic interruption after writing cloud")
            }
            if (failRollback) false else editor.commit()
        }
        assertFalse(LocalVaultProfile.setLocalSelected(context, false))
        assertEquals("Fault injection must leave stale Cloud bytes on disk", LocalVaultProfile.MODE_CLOUD,
            real.getString(LocalVaultProfile.KEY_MODE, null))
        assertTrue(file().readText().contains(">cloud<"))

        assertTrue(LocalVaultProfile.isCloudBlocked(context))
        LocalVaultProfile.resetFileChecksForTests()
        // The actual disk still contains Cloud; only a durable veto can make
        // this independent of the process's in-memory fail-closed state.
        assertTrue(LocalVaultProfile.isCloudBlockedForProcess())
        assertEquals(LocalVaultProfile.LaunchMode.LOCAL_VAULT, LocalVaultProfile.launchMode(context))
        configureAppCheck(context, null)
        FirebaseBootstrap.ensureInitializedIfCloudMode(context)
        assertTrue(FirebaseApp.getApps(context).isEmpty())

        failRollback = false
        assertTrue(LocalVaultProfile.isCloudBlocked(context))
        assertEquals(LocalVaultProfile.MODE_LOCAL, real.getString(LocalVaultProfile.KEY_MODE, null))
        assertTrue(real.getBoolean(LocalVaultProfile.KEY_LOCAL_SELECTED, false))
        LocalVaultProfile.preferencesForTests = null
        LocalVaultProfile.resetFileChecksForTests()
        assertTrue(LocalVaultProfile.isCloudBlocked(context))
    }


    @Test
    fun markerSymlinkCannotDamageAnotherPrivateFileOrEnableCloud() {
        assertTrue(LocalVaultProfile.setLocalSelected(context, true))
        LocalVaultProfile.firebaseConfiguredOverrideForTests = true
        val target = File(context.filesDir, "synthetic-marker-target")
        target.writeText("synthetic data must remain unchanged")
        Files.createSymbolicLink(veto().toPath(), target.toPath())
        try {
            val enabled = LocalVaultProfile.setLocalSelected(context, false)
            assertEquals("synthetic data must remain unchanged", target.readText())
            assertFalse(enabled)
            assertTrue(Files.isSymbolicLink(veto().toPath()))
            assertTrue(LocalVaultProfile.isCloudBlocked(context))
        } finally {
            Files.deleteIfExists(veto().toPath())
            target.delete()
        }
    }

    @Test
    fun danglingVetoIsNotMistakenForAnAbsentMarker() {
        val target = File(context.filesDir, "nonexistent-synthetic-marker-target")
        assertFalse(target.exists())
        Files.createSymbolicLink(veto().toPath(), target.toPath())
        try {
            // File.exists() is false for a dangling symlink, but presence of
            // this unrecognized marker entry must veto stale Cloud values.
            assertFalse(veto().exists())
            assertTrue(prefs().edit().putString(LocalVaultProfile.KEY_MODE, LocalVaultProfile.MODE_CLOUD)
                .putBoolean(LocalVaultProfile.KEY_LOCAL_SELECTED, false).commit())
            LocalVaultProfile.firebaseConfiguredOverrideForTests = true
            LocalVaultProfile.resetFileChecksForTests()
            assertTrue(LocalVaultProfile.isCloudBlocked(context))
            assertFalse(LocalVaultProfile.setLocalSelected(context, false))
            assertFalse(target.exists())
        } finally {
            Files.deleteIfExists(veto().toPath())
            target.delete()
        }
    }

    @Test
    fun uninspectableMarkerDirectoryDoesNotAuthorizeCloud() {
        val notDirectory = File(context.filesDir, "synthetic-marker-parent")
        notDirectory.writeText("not a directory")
        val unavailable = object : ContextWrapper(context) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir(): File = notDirectory
        }
        try {
            assertTrue(prefs().edit().putString(LocalVaultProfile.KEY_MODE, LocalVaultProfile.MODE_CLOUD)
                .putBoolean(LocalVaultProfile.KEY_LOCAL_SELECTED, false).commit())
            LocalVaultProfile.firebaseConfiguredOverrideForTests = true
            LocalVaultProfile.resetFileChecksForTests()
            assertTrue(LocalVaultProfile.isCloudBlocked(unavailable))
        } finally {
            notDirectory.delete()
        }
    }

    @Test
    fun markerCreationFailureNeverAttemptsCloudWrite() {
        assertTrue(LocalVaultProfile.setLocalSelected(context, true))
        assertTrue(veto().mkdir())
        LocalVaultProfile.firebaseConfiguredOverrideForTests = true
        var cloudAttempts = 0
        LocalVaultProfile.preferencesForTests = interceptModeCommit(prefs()) { selected, editor ->
            if (selected == false) cloudAttempts++
            editor.commit()
        }
        try {
            assertFalse(LocalVaultProfile.setLocalSelected(context, false))
            assertEquals(0, cloudAttempts)
            assertTrue(LocalVaultProfile.isCloudBlocked(context))
            assertTrue(veto().isDirectory)
        } finally {
            veto().delete()
        }
    }

    @Test
    fun markerRemovalFailureRevertsCloudChoiceAndRetainsVeto() {
        assertTrue(LocalVaultProfile.setLocalSelected(context, true))
        val real = prefs()
        val dir = context.filesDir
        LocalVaultProfile.firebaseConfiguredOverrideForTests = true
        LocalVaultProfile.preferencesForTests = interceptModeCommit(real) { selected, editor ->
            val committed = editor.commit()
            if (selected == false) assertTrue(dir.setWritable(false, false))
            committed
        }
        try {
            assertFalse(LocalVaultProfile.setLocalSelected(context, false))
            assertTrue(veto().exists())
            assertTrue(LocalVaultProfile.isCloudBlocked(context))
            assertEquals(LocalVaultProfile.MODE_LOCAL, real.getString(LocalVaultProfile.KEY_MODE, null))
        } finally {
            dir.setWritable(true, true)
        }
    }

    @Test
    fun reentrantPreferenceListenerCannotSeeCloudBeforeConsentCompletes() {
        assertTrue(LocalVaultProfile.setLocalSelected(context, true))
        LocalVaultProfile.firebaseConfiguredOverrideForTests = true
        val real = prefs()
        var blockedInListener: Boolean? = null
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { p, key ->
            if (key == LocalVaultProfile.KEY_MODE &&
                p.getString(LocalVaultProfile.KEY_MODE, null) == LocalVaultProfile.MODE_CLOUD
            ) {
                blockedInListener = LocalVaultProfile.isCloudBlocked(context)
            }
        }
        real.registerOnSharedPreferenceChangeListener(listener)
        try {
            assertTrue(LocalVaultProfile.setLocalSelected(context, false))
            assertEquals(true, blockedInListener)
            assertTrue(LocalVaultProfile.isCloudModeActive(context))
            assertFalse(veto().exists())
        } finally {
            real.unregisterOnSharedPreferenceChangeListener(listener)
        }
    }

    @Test
    fun failedLocalToCloudSaveKeepsStoredModeLocalAndRetainsVeto() {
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
        assertTrue(veto().exists())
        assertTrue(prefs().getBoolean(LocalVaultProfile.KEY_LOCAL_SELECTED, false))
        assertEquals(LocalVaultProfile.MODE_LOCAL, real.getString(LocalVaultProfile.KEY_MODE, null))

        failWrites = false
        LocalVaultProfile.resetFileChecksForTests()
        assertEquals(LocalVaultProfile.StoredMode.LOCAL, LocalVaultProfile.storedMode(context))
        assertEquals(LocalVaultProfile.MODE_LOCAL, real.getString(LocalVaultProfile.KEY_MODE, null))
    }

    @Test
    fun failedLocalToCloudSaveExceptionKeepsStoredModeLocalAndRetainsVeto() {
        prefs().edit().putString(LocalVaultProfile.KEY_MODE, LocalVaultProfile.MODE_LOCAL)
            .putBoolean(LocalVaultProfile.KEY_LOCAL_SELECTED, true)
            .commit()
        LocalVaultProfile.resetFileChecksForTests()
        assertEquals(LocalVaultProfile.StoredMode.LOCAL, LocalVaultProfile.storedMode(context))

        val real = prefs()
        LocalVaultProfile.preferencesForTests = throwingWritePrefs(real)

        assertFalse(LocalVaultProfile.setLocalSelected(context, false))
        assertEquals(LocalVaultProfile.StoredMode.LOCAL, LocalVaultProfile.storedMode(context))
        assertTrue(veto().exists())
        assertTrue(prefs().getBoolean(LocalVaultProfile.KEY_LOCAL_SELECTED, false))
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
        assertFalse(veto().exists())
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
        assertTrue(veto().exists())
        assertTrue(prefs().getBoolean(LocalVaultProfile.KEY_LOCAL_SELECTED, false))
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

/** Intercepts only persistence outcomes; all preference reads and edits are real. */
internal fun interceptModeCommit(
    real: SharedPreferences,
    onCommit: (Boolean?, SharedPreferences.Editor) -> Boolean
): SharedPreferences = object : SharedPreferences by real {
    override fun edit(): SharedPreferences.Editor {
        val editor = real.edit()
        var selected: Boolean? = null
        lateinit var proxy: SharedPreferences.Editor
        proxy = Proxy.newProxyInstance(
            SharedPreferences.Editor::class.java.classLoader,
            arrayOf(SharedPreferences.Editor::class.java)
        ) { _, method, args ->
            if (method.name == "putString" && args?.get(0) == LocalVaultProfile.KEY_MODE) {
                selected = args?.get(1) == LocalVaultProfile.MODE_LOCAL
            }
            if (method.name == "commit") {
                onCommit(selected, editor)
            } else {
                val result = if (args == null) method.invoke(editor) else method.invoke(editor, *args)
                if (result === editor) proxy else result
            }
        } as SharedPreferences.Editor
        return proxy
    }
}
