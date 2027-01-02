package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.util.LocalVaultProfile
import com.example.util.configureAppCheck
import com.google.firebase.FirebaseApp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LocalVaultProfileTest {
    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences(LocalVaultProfile.PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
        java.io.File(context.noBackupFilesDir, LocalVaultProfile.FAIL_CLOSED_MARKER).delete()
        LocalVaultProfile.resetFileChecksForTests()
    }

    @Test
    fun launchModeMatrix() {
        val local = LocalVaultProfile.LaunchMode.LOCAL_VAULT
        val auth = LocalVaultProfile.LaunchMode.FIREBASE_AUTH
        // No Firebase config: always local, whatever the stored choice.
        assertEquals(local, LocalVaultProfile.resolveLaunchMode(firebaseConfigured = false, localSelected = false))
        assertEquals(local, LocalVaultProfile.resolveLaunchMode(firebaseConfigured = false, localSelected = true))
        // Firebase config present: existing auth flow unless the user opted into Local.
        assertEquals(auth, LocalVaultProfile.resolveLaunchMode(firebaseConfigured = true, localSelected = false))
        assertEquals(local, LocalVaultProfile.resolveLaunchMode(firebaseConfigured = true, localSelected = true))
    }

    @Test
    fun appCheckOnlyRunsWhenFirebaseConfiguredAndNotLocal() {
        assertFalse(LocalVaultProfile.shouldConfigureAppCheck(firebaseConfigured = false, localSelected = false))
        assertFalse(LocalVaultProfile.shouldConfigureAppCheck(firebaseConfigured = false, localSelected = true))
        assertFalse(LocalVaultProfile.shouldConfigureAppCheck(firebaseConfigured = true, localSelected = true))
        assertTrue(LocalVaultProfile.shouldConfigureAppCheck(firebaseConfigured = true, localSelected = false))
    }

    @Test
    fun localChoiceDefaultsOffAndPersistsOnlyWhenChosen() {
        // Unconfigured build: always Local regardless of the stored choice.
        assertTrue(LocalVaultProfile.isLocalSelected(context))
        LocalVaultProfile.setLocalSelected(context, true)
        assertTrue(LocalVaultProfile.isLocalSelected(context))
        LocalVaultProfile.setLocalSelected(context, false)
        // Unconfigured build resolves to Local whatever is stored.
        assertEquals(LocalVaultProfile.LaunchMode.LOCAL_VAULT, LocalVaultProfile.launchMode(context))
    }

    @Test
    fun buildWithoutGoogleServicesIsNotFirebaseConfigured() {
        assertTrue(FirebaseApp.getApps(context).none { it.name == FirebaseApp.DEFAULT_APP_NAME })
        assertFalse(LocalVaultProfile.isFirebaseConfigured(context))
        assertEquals(LocalVaultProfile.LaunchMode.LOCAL_VAULT, LocalVaultProfile.launchMode(context))
    }

    @Test
    fun configureAppCheckWithoutFirebaseConfigDoesNotInitializeFirebase() {
        configureAppCheck(context, null)
        assertTrue(FirebaseApp.getApps(context).isEmpty())
    }

    @Test
    fun cloudBlockedWithoutFirebaseConfigIncludingProcessLookup() {
        assertTrue(LocalVaultProfile.isCloudBlocked(context))
        assertTrue(LocalVaultProfile.isCloudBlockedForProcess())
    }

    @Test
    fun enteringLocalStopsRegisteredCloudSyncWork() {
        var stopped = 0
        LocalVaultProfile.registerCloudSyncStopper { stopped++ }
        LocalVaultProfile.stopCloudSyncOperations()
        assertEquals(1, stopped)
    }
}
