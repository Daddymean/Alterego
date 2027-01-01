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
        context.getSharedPreferences("existing_install", Context.MODE_PRIVATE).edit().putInt("x", 1).commit()
        LocalVaultProfile.resetFileChecksForTests()
    }

    @After
    fun tearDown() {
        LocalVaultProfile.preferencesForTests = null
        prefs().edit().clear().commit()
        LocalVaultProfile.resetFileChecksForTests()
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
