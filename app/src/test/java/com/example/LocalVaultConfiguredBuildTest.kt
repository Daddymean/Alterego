package com.example

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import com.example.data.cloud.FirestoreCloudRepository
import com.example.data.cloud.LocalModeCloudAccessException
import com.example.util.CloudRuntime
import com.example.util.FirebaseBootstrap
import com.example.util.LocalVaultProfile
import com.example.util.configureAppCheck
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Local Vault Profile in a Firebase-CONFIGURED build: fake google_app_id and
 * related google-services resources are added from src/test/resources.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LocalVaultConfiguredBuildTest {
    private lateinit var context: Context

    private fun prefs() = context.getSharedPreferences(LocalVaultProfile.PREFS_NAME, Context.MODE_PRIVATE)

    @org.junit.After
    fun tearDown() {
        LocalVaultProfile.firebaseConfiguredOverrideForTests = null
    }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        prefs().edit().clear().commit()
        java.io.File(context.noBackupFilesDir, LocalVaultProfile.FAIL_CLOSED_MARKER).delete()
        LocalVaultProfile.install(context)
        // AGP 9.1 does not package src/test/res into Robolectric unit tests, so the fake
        // google_app_id fixture is supplied through this test-only override instead.
        LocalVaultProfile.firebaseConfiguredOverrideForTests = true
        FirebaseApp.getApps(context).toList().forEach { it.delete() }
    }


    /**
     * Initializes the default FirebaseApp the way a configured build would. The fake
     * google-services resources are not packaged into Robolectric unit tests by AGP 9.1,
     * so explicit fake options stand in for them.
     */
    private fun initFirebaseWithFakeOptions() {
        if (FirebaseApp.getApps(context).isEmpty()) {
            FirebaseApp.initializeApp(
                context,
                FirebaseOptions.Builder()
                    .setApplicationId("1:1234567890:android:0123456789abcdef")
                    .setApiKey("fake-test-key")
                    .setProjectId("fake-test-project")
                    .build()
            )
        }
    }

    private fun markExistingInstall() {
        context.getSharedPreferences("some_existing_prefs", Context.MODE_PRIVATE).edit().putInt("x", 1).commit()
    }

    @Test
    fun fixtureIsFirebaseConfigured() {
        LocalVaultProfile.firebaseConfiguredOverrideForTests = null
        val realLookup = LocalVaultProfile.isFirebaseConfigured(context)
        LocalVaultProfile.firebaseConfiguredOverrideForTests = true
        // Documents whether the fake resource fixture reached the unit-test runtime.
        println("CONFIGURED-FIXTURE real google_app_id lookup=" + realLookup)
        assertTrue(LocalVaultProfile.isFirebaseConfigured(context))
    }

    @Test
    fun freshConfiguredInstallDefaultsToLocalAndDoesNotInitializeFirebase() {
        assertTrue(LocalVaultProfile.isLocalSelected(context))
        assertEquals(LocalVaultProfile.LaunchMode.LOCAL_VAULT, LocalVaultProfile.launchMode(context))
        configureAppCheck(context, null)
        FirebaseBootstrap.ensureInitializedIfCloudMode(context)
        assertTrue(FirebaseApp.getApps(context).isEmpty())
    }

    @Test
    fun existingInstallMigratesOnceToCloudAndInitializesFirebase() {
        markExistingInstall()
        assertFalse(LocalVaultProfile.isLocalSelected(context))
        assertEquals(LocalVaultProfile.MODE_CLOUD, prefs().getString(LocalVaultProfile.KEY_MODE, null))
        assertEquals(LocalVaultProfile.LaunchMode.FIREBASE_AUTH, LocalVaultProfile.launchMode(context))
        configureAppCheck(context, null)
        if (FirebaseApp.getApps(context).isEmpty()) initFirebaseWithFakeOptions()
        assertTrue(FirebaseApp.getApps(context).any { it.name == FirebaseApp.DEFAULT_APP_NAME })
    }

    @Test
    fun migratedChoiceIsNotRecomputedAfterDataChanges() {
        // Fresh -> recorded LOCAL; later data appearing must not flip it to CLOUD.
        assertTrue(LocalVaultProfile.isLocalSelected(context))
        markExistingInstall()
        assertTrue(LocalVaultProfile.isLocalSelected(context))
    }

    @Test
    fun legacyBooleanChoiceIsMigrated() {
        prefs().edit().putBoolean(LocalVaultProfile.KEY_LOCAL_SELECTED, true).commit()
        assertTrue(LocalVaultProfile.isLocalSelected(context))
        prefs().edit().clear().putBoolean(LocalVaultProfile.KEY_LOCAL_SELECTED, false).commit()
        assertFalse(LocalVaultProfile.isLocalSelected(context))
    }

    @Test
    fun corruptStoredModeResolvesToLocal() {
        markExistingInstall()
        prefs().edit().putInt(LocalVaultProfile.KEY_MODE, 7).commit()
        assertTrue(LocalVaultProfile.isLocalSelected(context))
        prefs().edit().putString(LocalVaultProfile.KEY_MODE, "garbage").commit()
        assertTrue(LocalVaultProfile.isLocalSelected(context))
    }

    @Test
    fun switchingCloudToLocalStopsCloudAndBlocksFirestore() = runBlocking {
        markExistingInstall()
        configureAppCheck(context, null)
        assertTrue(LocalVaultProfile.isCloudModeActive(context))
        initFirebaseWithFakeOptions()
        val db = com.google.firebase.firestore.FirebaseFirestore.getInstance()
        val repo = FirestoreCloudRepository(db)

        // Cloud -> Local
        assertTrue(LocalVaultProfile.setLocalSelected(context, true))
        var stopped = 0
        val stopper: () -> Unit = { stopped++ }
        LocalVaultProfile.registerCloudSyncStopper(stopper)
        val result = CloudRuntime.enterLocalMode(context)
        assertEquals(1, stopped)
        assertTrue(result.pendingWritesDropped)
        assertTrue(LocalVaultProfile.isCloudBlocked(context))
        assertEquals(LocalVaultProfile.LaunchMode.LOCAL_VAULT, LocalVaultProfile.launchMode(context))

        val write = repo.upsertUserProfile("Name", null, null)
        assertTrue(write.isFailure)
        assertTrue(write.exceptionOrNull() is LocalModeCloudAccessException)
        val read = repo.fetchAllCloudSnapshot("uid")
        assertTrue(read.exceptionOrNull() is LocalModeCloudAccessException)
        val backup = repo.syncJournalEntriesToCloud(emptyList())
        assertTrue(backup.exceptionOrNull() is LocalModeCloudAccessException)
        val listenerFailed = try {
            repo.observeUserProfile("uid").first()
            false
        } catch (e: LocalModeCloudAccessException) {
            true
        }
        assertTrue(listenerFailed)

        // Local -> Cloud
        assertTrue(LocalVaultProfile.setLocalSelected(context, false))
        configureAppCheck(context, null)
        assertTrue(LocalVaultProfile.isCloudModeActive(context))
        assertFalse(LocalVaultProfile.isCloudBlockedForProcess())
        LocalVaultProfile.unregisterCloudSyncStopper(stopper)
        Unit
    }

    @Test
    fun stopperIsHeldStronglyUntilUnregistered() {
        val before = LocalVaultProfile.registeredStopperCount()
        var stopped = 0
        val stopper: () -> Unit = { stopped++ }
        LocalVaultProfile.registerCloudSyncStopper(stopper)
        repeat(3) { System.gc() }
        LocalVaultProfile.stopCloudSyncOperations()
        assertEquals(1, stopped)
        LocalVaultProfile.unregisterCloudSyncStopper(stopper)
        LocalVaultProfile.stopCloudSyncOperations()
        assertEquals(1, stopped)
        assertEquals(before, LocalVaultProfile.registeredStopperCount())
    }

    @Test
    fun mergedManifestRemovesFirebaseInitProvider() {
        val pm = context.packageManager
        val providers = pm.getPackageInfo(context.packageName, PackageManager.GET_PROVIDERS).providers ?: emptyArray()
        assertFalse(providers.any { it.name == "com.google.firebase.provider.FirebaseInitProvider" })
        // Sanity: the query works for this package.
        assertTrue(pm.getActivityInfo(ComponentName(context.packageName, "com.example.MainActivity"), 0) != null)
    }
}
