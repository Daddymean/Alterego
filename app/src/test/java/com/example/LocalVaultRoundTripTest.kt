package com.example

import android.content.Context
import android.os.Looper
import android.util.Base64
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.example.data.cloud.CloudUiState
import com.example.data.cloud.FirestoreCloudRepository
import com.example.ui.CloudSessionViewModelStore
import com.example.ui.CloudSyncViewModel
import com.example.util.CloudRuntime
import com.example.util.LocalVaultProfile
import com.google.android.gms.tasks.Task
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import java.io.File
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.json.JSONArray
import org.json.JSONObject
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(org.robolectric.RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = com.github.takahirom.roborazzi.RobolectricDeviceQualifiers.Pixel8, sdk = [36])
class LocalVaultRoundTripTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private lateinit var context: Context
    private var scenario: ActivityScenario<MainActivity>? = null
    private val clients = linkedSetOf<FirebaseFirestore>()
    private val uid = "round-trip-user"

    private fun authStoreName(): String {
        fun enc(s: String) = Base64.encodeToString(s.toByteArray(), Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        return "com.google.firebase.auth.api.Store." + enc(FirebaseApp.DEFAULT_APP_NAME) + "+" +
            enc("1:1234567890:android:0123456789abcdef")
    }

    private fun saveUser() {
        val token = JSONObject()
            .put("refresh_token", "fake-refresh")
            .put("access_token", "fake-access")
            .put("expires_in", 3600)
            .put("token_type", "Bearer")
            .put("issued_at", System.currentTimeMillis())
        val info = JSONObject()
            .put("userId", uid)
            .put("providerId", "firebase")
            .put("email", "roundtrip@example.com")
            .put("displayName", "Round Trip")
        val user = JSONObject()
            .put("cachedTokenState", token.toString())
            .put("applicationName", FirebaseApp.DEFAULT_APP_NAME)
            .put("anonymous", false)
            .put("version", "2")
            .put("type", "com.google.firebase.auth.internal.DefaultFirebaseUser")
            .put("userInfos", JSONArray().put(info.toString()))
        assertTrue(
            context.getSharedPreferences(authStoreName(), Context.MODE_PRIVATE).edit()
                .putString("com.google.firebase.auth.FIREBASE_USER", user.toString()).commit()
        )
    }

    private fun initFirebase(): FirebaseApp =
        if (FirebaseApp.getApps(context).isEmpty()) {
            checkNotNull(
                FirebaseApp.initializeApp(
                    context,
                    FirebaseOptions.Builder()
                        .setApplicationId("1:1234567890:android:0123456789abcdef")
                        .setApiKey("fake-test-key")
                        .setProjectId("demo-round-trip")
                        .build()
                )
            )
        } else FirebaseApp.getInstance()

    private fun offline(db: FirebaseFirestore) {
        if (clients.add(db)) {
            db.useEmulator("127.0.0.1", 9)
            db.disableNetwork()
        }
    }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        FirebaseApp.getApps(context).toList().forEach { it.delete() }
        context.getSharedPreferences(LocalVaultProfile.PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences(CloudRuntime.CLEANUP_PREFS, Context.MODE_PRIVATE).edit().clear().commit()
        LocalVaultProfile.resetFileChecksForTests()
        LocalVaultProfile.install(context)
        LocalVaultProfile.firebaseConfiguredOverrideForTests = true
        CloudRuntime.configureFirestoreForTests = { offline(it) }
    }

    @After
    fun tearDown() {
        LocalVaultProfile.preferencesForTests = null
        scenario?.close()
        scenario = null
        pumpUntil(5000) { CloudRuntime.cleanup.value.running == 0 }
        for (db in clients) {
            try {
                val t = db.terminate()
                pumpUntil(1000) { t.isComplete }
            } catch (_: Exception) {
            }
        }
        clients.clear()
        CloudRuntime.configureFirestoreForTests = null
        FirebaseApp.getApps(context).toList().forEach { it.delete() }
        context.getSharedPreferences(authStoreName(), Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences(LocalVaultProfile.PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences(CloudRuntime.CLEANUP_PREFS, Context.MODE_PRIVATE).edit().clear().commit()
        LocalVaultProfile.firebaseConfiguredOverrideForTests = null
        LocalVaultProfile.resetFileChecksForTests()
    }

    private fun pumpUntil(timeout: Long = 10000, condition: () -> Boolean): Boolean {
        val end = System.currentTimeMillis() + timeout
        do {
            shadowOf(Looper.getMainLooper()).idle()
            if (condition()) return true
            Thread.sleep(20)
        } while (System.currentTimeMillis() < end)
        return condition()
    }

    private fun await(message: String, condition: () -> Boolean) {
        if (!pumpUntil(10000, condition)) fail(message)
    }

    private fun <T> runPumped(block: suspend () -> T): T {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val d = scope.async { block() }
        try {
            await("Timed out waiting for coroutine") { d.isCompleted }
            return runBlocking { d.await() }
        } finally {
            scope.cancel()
        }
    }

    private fun <T> task(t: Task<T>): T {
        await("Timed out waiting for Firestore task") { t.isComplete }
        if (!t.isSuccessful) throw AssertionError(t.exception)
        return t.result
    }

    private fun holder(): CloudSessionViewModelStore? {
        var result: CloudSessionViewModelStore? = null
        scenario!!.onActivity { a ->
            val f = androidx.lifecycle.ViewModelStore::class.java.getDeclaredField("map")
            f.isAccessible = true
            result = (f.get(a.viewModelStore) as Map<*, *>).values
                .filterIsInstance<CloudSessionViewModelStore>().firstOrNull()
        }
        return result
    }

    private fun cloudVm(): CloudSyncViewModel? {
        val h = holder() ?: return null
        val f = androidx.lifecycle.ViewModelStore::class.java.getDeclaredField("map")
        f.isAccessible = true
        return (f.get(h.viewModelStore) as Map<*, *>).values
            .filterIsInstance<CloudSyncViewModel>().singleOrNull()
    }

    private fun repo(vm: CloudSyncViewModel): FirestoreCloudRepository {
        val f = CloudSyncViewModel::class.java.getDeclaredField("cloudRepository")
        f.isAccessible = true
        return f.get(vm) as FirestoreCloudRepository
    }

    private fun db(vm: CloudSyncViewModel): FirebaseFirestore {
        val f = FirestoreCloudRepository::class.java.getDeclaredField("db")
        f.isAccessible = true
        return f.get(repo(vm)) as FirebaseFirestore
    }

    private fun openSettings() {
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Settings & Vault").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("settings_vault_list")
            .performScrollToNode(hasTestTag("local_vault_profile_card"))
    }

    private fun assertListenerReads(vm: CloudSyncViewModel, entryId: String) {
        val db = db(vm)
        db.collection("users").document(uid).collection("journalEntries").document(entryId)
            .set(mapOf("userId" to uid, "title" to entryId, "content" to "Synthetic entry", "recordedAtMillis" to 1000L))
        val cached = task(db.collection("users").document(uid).collection("journalEntries").document(entryId)
            .get(com.google.firebase.firestore.Source.CACHE))
        assertTrue(cached.exists())
        val entries = runPumped {
            withTimeout(8000) {
                repo(vm).observeJournalEntries(uid).first { list -> list.any { it.id == entryId } }
            }
        }
        assertTrue(entries.any { it.id == entryId })

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        val job = scope.launch { vm.cloudJournalsState.collect {} }
        try {
            await("ViewModel listener did not deliver journal entries") {
                val state = vm.cloudJournalsState.value
                state is CloudUiState.Success && state.data.any { it.id == entryId }
            }
        } finally {
            job.cancel()
            scope.cancel()
        }
    }

    @Test
    fun cloudLocalCloudInSameActivityCreatesWorkingCloudSync() {
        assertTrue(LocalVaultProfile.setLocalSelected(context, false))
        saveUser()
        initFirebase()
        assertEquals(uid, FirebaseAuth.getInstance().currentUser?.uid)

        scenario = ActivityScenario.launch(MainActivity::class.java)
        await("Cloud ViewModel was not created") { cloudVm() != null }
        val first = checkNotNull(cloudVm())
        assertListenerReads(first, "before")

        // Rotation within the same cloud session retains the ViewModel.
        scenario!!.recreate()
        compose.waitForIdle()
        await("Cloud ViewModel missing after rotation") { cloudVm() != null }
        assertSame(first, cloudVm())

        openSettings()
        compose.onNodeWithTag("switch_to_local_vault_profile").performScrollTo().performClick()
        await("Local mode was not selected") { LocalVaultProfile.isLocalSelected(context) }
        await("Cleanup did not finish") { CloudRuntime.cleanup.value.running == 0 }
        assertNull(CloudRuntime.cleanup.value.error)
        assertNull("Old cloud ViewModel must be released", cloudVm())
        assertFalse(CloudRuntime.hasPendingCleanup(context))

        openSettings()
        compose.onNodeWithTag("enable_cloud_sync").performScrollTo().performClick()
        compose.onNodeWithTag("confirm_cloud_sync").performClick()
        await("Cloud mode was not restored") { !LocalVaultProfile.isLocalSelected(context) }
        compose.waitForIdle()
        await("New cloud ViewModel was not created") {
            compose.waitForIdle()
            cloudVm() != null
        }
        val second = checkNotNull(cloudVm())
        assertNotSame(first, second)
        assertNotSame(db(first), db(second))
        assertListenerReads(second, "after")
        assertTrue(runPumped { repo(second).syncJournalEntriesToCloud(emptyList()) }.isSuccess)
        assertTrue("Old repository must remain invalid", runPumped { repo(first).fetchAllCloudSnapshot(uid) }.isFailure)
    }


    @Test
    fun failedCloudConsentInSettingsKeepsLocalProfileAndNeverStartsCloud() {
        assertTrue(LocalVaultProfile.setLocalSelected(context, true))
        val real = context.getSharedPreferences(LocalVaultProfile.PREFS_NAME, Context.MODE_PRIVATE)
        scenario = ActivityScenario.launch(MainActivity::class.java)
        openSettings()
        LocalVaultProfile.preferencesForTests = interceptModeCommit(real) { selected, editor ->
            if (selected == false) {
                assertTrue(editor.commit())
                false
            } else editor.commit()
        }
        compose.onNodeWithTag("enable_cloud_sync").performScrollTo().performClick()
        compose.onNodeWithTag("confirm_cloud_sync").performClick()
        compose.waitForIdle()

        assertTrue(LocalVaultProfile.isCloudBlockedForProcess())
        assertTrue(FirebaseApp.getApps(context).isEmpty())
        assertNull(cloudVm())
        compose.onNodeWithTag("enable_cloud_sync").assertExists()

        LocalVaultProfile.preferencesForTests = null
        LocalVaultProfile.resetFileChecksForTests()
        scenario!!.recreate()
        compose.waitForIdle()
        assertTrue(LocalVaultProfile.isCloudBlockedForProcess())
        assertTrue(FirebaseApp.getApps(context).isEmpty())
        assertNull(cloudVm())
    }

    private fun cacheFiles(): List<File> =
        context.getDatabasePath("mirror_persona_db").parentFile?.listFiles()
            ?.filter { it.name.startsWith("firestore.") } ?: emptyList()

    @Test
    fun coldLocalSignOutRemovesSavedAccountAndUntrackedCache() {
        saveUser()
        initFirebase()
        val old = FirebaseFirestore.getInstance(context.getString(R.string.firestore_database_id))
        offline(old)
        old.collection("users").document(uid).set(mapOf("displayName" to "Synthetic"))
        task(old.collection("users").document(uid).get(com.google.firebase.firestore.Source.CACHE))

        // Copy the cache as it would remain after an earlier process, then close
        // this client and simulate a cold Local start.
        val before = cacheFiles()
        assertTrue(before.isNotEmpty())
        val contents = before.filter { it.isFile }.associate { it.name to it.readBytes() }
        task(old.terminate())
        task(old.clearPersistence())
        clients.remove(old)
        FirebaseApp.getApps(context).toList().forEach { it.delete() }
        val dir = checkNotNull(context.getDatabasePath("mirror_persona_db").parentFile)
        dir.mkdirs()
        contents.forEach { (name, bytes) -> File(dir, name).writeBytes(bytes) }
        saveUser()
        assertTrue(LocalVaultProfile.setLocalSelected(context, true))
        val local = context.getDatabasePath("mirror_persona_db")
        local.parentFile?.mkdirs()
        local.writeText("local journal")

        assertTrue(cacheFiles().isNotEmpty())
        assertTrue(FirebaseApp.getApps(context).isEmpty())
        assertTrue(CloudRuntime.hasSavedAccount(context))

        assertTrue(runPumped { CloudRuntime.signOutAndClearCloudCache(context) })
        assertTrue(cacheFiles().isEmpty())
        assertFalse(CloudRuntime.hasSavedAccount(context))
        assertTrue("Cold sign-out must not start Firebase", FirebaseApp.getApps(context).isEmpty())
        assertEquals("local journal", local.readText())

        initFirebase()
        assertNull(FirebaseAuth.getInstance().currentUser)
        local.delete()
    }

    @Test
    fun cancelledCallerDoesNotInterruptCleanupAndFailureIsReported() {
        assertTrue(LocalVaultProfile.setLocalSelected(context, false))
        initFirebase()
        val db = FirebaseFirestore.getInstance(context.getString(R.string.firestore_database_id))
        offline(db)
        FirestoreCloudRepository(db)
        db.collection("users").document(uid).set(mapOf("displayName" to "Synthetic"))
        task(db.collection("users").document(uid).get(com.google.firebase.firestore.Source.CACHE))
        assertTrue(LocalVaultProfile.setLocalSelected(context, true))

        val caller = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        val job = caller.launch(start = CoroutineStart.UNDISPATCHED) { CloudRuntime.enterLocalMode(context) }
        job.cancel()
        caller.cancel()
        await("Cleanup did not complete after caller cancellation") {
            CloudRuntime.cleanup.value.running == 0 && !CloudRuntime.hasPendingCleanup(context)
        }
        assertTrue(cacheFiles().isEmpty())
        assertNull(CloudRuntime.cleanup.value.error)

        val dir = checkNotNull(context.getDatabasePath("mirror_persona_db").parentFile)
        val leftover = File(dir, "firestore.synthetic-leftover")
        leftover.writeText("synthetic cache")
        // Simulate a cold Local process so cleanup only has to remove disk files.
        clients.clear()
        FirebaseApp.getApps(context).toList().forEach { it.delete() }
        try {
            assertTrue(dir.setWritable(false, false))
            assertFalse("Cannot report success while cache remains", runPumped { CloudRuntime.signOutAndClearCloudCache(context) })
            assertTrue(leftover.exists())
            assertNotNull(CloudRuntime.cleanup.value.error)
            assertTrue(CloudRuntime.hasPendingCleanup(context))
        } finally {
            dir.setWritable(true, true)
        }

        CloudRuntime.retryPendingCleanup(context)
        await("Retry did not finish") {
            CloudRuntime.cleanup.value.running == 0 && !CloudRuntime.hasPendingCleanup(context)
        }
        assertFalse(leftover.exists())
        assertNull(CloudRuntime.cleanup.value.error)
    }
}
