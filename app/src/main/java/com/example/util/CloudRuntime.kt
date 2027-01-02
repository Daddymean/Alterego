package com.example.util

import android.content.Context
import android.util.Log
import com.example.R
import com.google.firebase.FirebaseApp
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import java.io.File
import java.io.IOException
import java.util.Collections
import java.util.WeakHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.OkHttpClient

/**
 * Tracks Firebase/Firestore instances and in-flight cloud AI HTTP calls so that
 * switching to Local Vault Profile can shut cloud traffic down immediately.
 */
object CloudRuntime {
    private const val TAG = "CloudRuntime"
    internal const val CLEANUP_PREFS = "alterego_cloud_cleanup"
    private const val KEY_PENDING = "cleanup_pending"
    private const val KEY_SIGNOUT_PENDING = "signout_pending"
    private const val AUTH_STORE_PREFIX = "com.google.firebase.auth.api.Store."
    private const val BROWSER_STORE_PREFIX = "com.google.firebase.auth.internal.browserSignInSessionStore."

    private val firestores: MutableSet<FirebaseFirestore> =
        Collections.newSetFromMap(WeakHashMap<FirebaseFirestore, Boolean>())
    // Strong references to instances whose cleanup failed, retained for retry.
    private val failedFirestores: MutableSet<FirebaseFirestore> =
        Collections.newSetFromMap(java.util.IdentityHashMap<FirebaseFirestore, Boolean>())
    private val terminatedFirestores: MutableSet<FirebaseFirestore> =
        Collections.newSetFromMap(WeakHashMap<FirebaseFirestore, Boolean>())
    private val aiClients: MutableSet<OkHttpClient> =
        Collections.newSetFromMap(WeakHashMap<OkHttpClient, Boolean>())
    private val aiCalls: MutableSet<Call> =
        Collections.newSetFromMap(WeakHashMap<Call, Boolean>())

    // Cleanup belongs to the process, not to an Activity or a composition.
    private val processScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val cleanupMutex = Mutex()
    private val stateLock = Any()

    data class CleanupState(
        val running: Int = 0,
        val error: String? = null,
        val message: String? = null,
        val signOutCount: Long = 0,
    )

    private val _cleanup = MutableStateFlow(CleanupState())
    val cleanup: StateFlow<CleanupState> = _cleanup.asStateFlow()

    /** Changes whenever cloud clients are shut down. Cloud ViewModels are keyed by it. */
    private val _session = MutableStateFlow(0L)
    val session: StateFlow<Long> = _session.asStateFlow()

    @Volatile
    private var pendingInMemory = false

    @Volatile
    var appCheckAutoRefreshDisabled: Boolean = false
        private set

    fun registerFirestore(db: FirebaseFirestore) = synchronized(firestores) { firestores.add(db) }
    fun registerAiClient(client: OkHttpClient) = synchronized(aiClients) { aiClients.add(client) }
    fun trackAiCall(call: Call) = synchronized(aiCalls) { aiCalls.add(call) }

    /** Test-only configuration applied to each Firestore client created by the main Activity. */
    @Volatile
    internal var configureFirestoreForTests: ((FirebaseFirestore) -> Unit)? = null

    internal fun firestoreForMainActivity(context: Context): FirebaseFirestore {
        val db = FirebaseFirestore.getInstance(context.getString(R.string.firestore_database_id))
        configureFirestoreForTests?.invoke(db)
        registerFirestore(db)
        return db
    }

    private fun app(context: Context): Context = context.applicationContext

    private fun firebaseInitialized(context: Context): Boolean =
        FirebaseApp.getApps(context).any { it.name == FirebaseApp.DEFAULT_APP_NAME }

    /**
     * Cancels in-flight Gemini HTTP calls. Returns the number cancelled.
     * Firebase AI Logic and Gemini TTS requests that were already dispatched are
     * time-limited but are not cancelled here; new requests are blocked by the
     * Local-mode guards.
     */
    fun cancelCloudAiCalls(): Int {
        var n = 0
        synchronized(aiCalls) {
            aiCalls.forEach { if (!it.isCanceled()) { it.cancel(); n++ } }
            aiCalls.clear()
        }
        synchronized(aiClients) {
            aiClients.forEach { c ->
                c.dispatcher.queuedCalls().forEach { it.cancel(); n++ }
                c.dispatcher.runningCalls().forEach { it.cancel(); n++ }
            }
        }
        return n
    }

    data class EnterLocalResult(
        val stoppedJobs: Boolean,
        val cancelledAiCalls: Int,
        val firestoreInstancesShutDown: Int,
        val pendingWritesDropped: Boolean,
        val appCheckAutoRefreshOff: Boolean,
    )

    private fun cleanupPrefs(context: Context) =
        app(context).getSharedPreferences(CLEANUP_PREFS, Context.MODE_PRIVATE)

    fun hasPendingCleanup(context: Context): Boolean =
        pendingInMemory || try {
            val p = cleanupPrefs(context)
            p.all[KEY_PENDING] == true || p.all[KEY_SIGNOUT_PENDING] == true
        } catch (e: Exception) {
            true
        }

    private fun databaseCacheFiles(context: Context): List<File> {
        val dir = app(context).getDatabasePath("mirror_persona_db").parentFile ?: return emptyList()
        if (!dir.exists()) return emptyList()
        val files = dir.listFiles() ?: throw IOException("Cannot list database directory")
        return files.filter { it.name.startsWith("firestore.") }
    }

    private fun savedAuthStoreNames(context: Context): Set<String> {
        val dir = File(app(context).applicationInfo.dataDir, "shared_prefs")
        if (!dir.exists()) return emptySet()
        val files = dir.listFiles() ?: throw IOException("Cannot list preferences directory")
        return files.mapNotNull { f ->
            val n = f.name
            when {
                n.endsWith(".xml.bak") -> n.removeSuffix(".xml.bak")
                n.endsWith(".xml") -> n.removeSuffix(".xml")
                else -> null
            }
        }.filter { it.startsWith(AUTH_STORE_PREFIX) || it.startsWith(BROWSER_STORE_PREFIX) }.toSet()
    }

    private fun trackedInstances(): List<FirebaseFirestore> = synchronized(firestores) {
        val all = Collections.newSetFromMap(java.util.IdentityHashMap<FirebaseFirestore, Boolean>())
        all.addAll(firestores)
        all.addAll(failedFirestores)
        all.toList()
    }

    private fun isTerminated(db: FirebaseFirestore): Boolean =
        synchronized(firestores) { db in terminatedFirestores }

    /** Begins taking every tracked client offline without waiting for the result. */
    private fun beginOffline() {
        LocalVaultProfile.stopCloudSyncOperations()
        for (db in trackedInstances()) {
            if (!isTerminated(db)) {
                try {
                    db.disableNetwork()
                } catch (e: Exception) {
                    Log.w(TAG, "disableNetwork failed: " + e.javaClass.simpleName)
                }
            }
        }
    }

    /** Returns true if this instance was terminated and its cache cleared. */
    private suspend fun shutDown(db: FirebaseFirestore): Boolean {
        return try {
            if (!isTerminated(db)) {
                try {
                    db.disableNetwork().await()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "disableNetwork failed: " + e.javaClass.simpleName)
                }
                // Terminating twice would unregister a newer client for the same database.
                db.terminate().await()
                synchronized(firestores) { terminatedFirestores.add(db) }
            }
            db.clearPersistence().await()
            synchronized(firestores) {
                firestores.remove(db)
                failedFirestores.remove(db)
            }
            true
        } catch (e: Exception) {
            synchronized(firestores) { failedFirestores.add(db) }
            Log.w(TAG, "Firestore terminate/clearPersistence failed: " + e.javaClass.simpleName)
            false
        }
    }

    private data class CacheCleanup(val shutDown: Int, val ok: Boolean)

    private suspend fun clearFirestoreCaches(context: Context): CacheCleanup {
        var count = 0
        var ok = true
        val attempted = Collections.newSetFromMap(java.util.IdentityHashMap<FirebaseFirestore, Boolean>())
        for (db in trackedInstances()) {
            attempted.add(db)
            if (shutDown(db)) count++ else ok = false
        }

        try {
            var remaining = databaseCacheFiles(context)
            // A cache can remain from an earlier process, or from a client this
            // process did not track. Close any existing client before deleting files.
            if (remaining.isNotEmpty() && firebaseInitialized(context)) {
                val ids = linkedSetOf(context.getString(R.string.firestore_database_id), "(default)")
                for (id in ids) {
                    if (remaining.isEmpty()) break
                    try {
                        val db = FirebaseFirestore.getInstance(id)
                        if (attempted.add(db)) {
                            registerFirestore(db)
                            if (shutDown(db)) count++
                        }
                    } catch (e: Exception) {
                        Log.w(TAG, "Could not close untracked Firestore client: " + e.javaClass.simpleName)
                    }
                    remaining = databaseCacheFiles(context)
                }
            }

            // Direct file removal does not start Firebase, which keeps a cold
            // Local launch offline. Only Firestore's own cache files are removed.
            for (file in databaseCacheFiles(context)) {
                val removed = if (file.isDirectory) file.deleteRecursively() else file.delete()
                if (!removed && file.exists()) ok = false
            }
            if (databaseCacheFiles(context).isNotEmpty()) ok = false
        } catch (e: Exception) {
            ok = false
            Log.w(TAG, "Could not remove Firestore cache: " + e.javaClass.simpleName)
        }

        if (ok) {
            // The disk is verified empty. Drop failed instances that were already
            // terminated; if one never terminated, deleting files cannot prove it closed.
            synchronized(firestores) {
                if (failedFirestores.any { it !in terminatedFirestores }) {
                    ok = false
                } else {
                    firestores.removeAll(failedFirestores)
                    failedFirestores.clear()
                }
            }
        }
        return CacheCleanup(count, ok)
    }

    private fun signOut(context: Context): Boolean {
        var ok = true
        val a = app(context)
        val names = mutableSetOf<String>()
        try {
            if (firebaseInitialized(a)) {
                val firebase = FirebaseApp.getInstance()
                names.add(AUTH_STORE_PREFIX + firebase.persistenceKey)
                val auth = FirebaseAuth.getInstance()
                auth.signOut()
                if (auth.currentUser != null) ok = false
            }
        } catch (e: Exception) {
            ok = false
            Log.w(TAG, "Firebase sign-out failed: " + e.javaClass.simpleName)
        }
        // After a cold start in Local mode Firebase is not initialized. Remove the
        // saved credentials directly, without starting Firebase or cloud sync.
        try {
            names.addAll(savedAuthStoreNames(a))
            for (name in names) {
                val p = a.getSharedPreferences(name, Context.MODE_PRIVATE)
                if (!p.edit().clear().commit() || p.all.isNotEmpty()) ok = false
            }
            for (name in savedAuthStoreNames(a)) {
                val dir = File(a.applicationInfo.dataDir, "shared_prefs")
                val p = a.getSharedPreferences(name, Context.MODE_PRIVATE)
                if (p.all.isNotEmpty()) ok = false
                val backup = File(dir, name + ".xml.bak")
                if (backup.exists()) ok = false
            }
        } catch (e: Exception) {
            ok = false
            Log.w(TAG, "Removing saved Firebase sign-in failed: " + e.javaClass.simpleName)
        }
        return ok
    }

    private fun markPending(context: Context, signOut: Boolean): Boolean {
        pendingInMemory = true
        return try {
            val p = cleanupPrefs(context)
            val e = p.edit().putBoolean(KEY_PENDING, true)
            if (signOut) e.putBoolean(KEY_SIGNOUT_PENDING, true)
            e.commit()
        } catch (e: Exception) {
            false
        }
    }

    /**
     * Starts a cleanup on the process scope. The returned task is not cancelled
     * when the caller stops waiting for it.
     */
    private fun launchCleanup(context: Context, signOutRequested: Boolean): Deferred<EnterLocalResultPair> {
        val a = app(context)
        val marked: Boolean
        val cancelled: Int
        synchronized(stateLock) {
            marked = markPending(a, signOutRequested)
            _cleanup.update { it.copy(running = it.running + 1, message = null) }
            _session.update { it + 1 }
            beginOffline()
            cancelled = cancelCloudAiCalls()
        }
        return processScope.async {
            withContext(NonCancellable) {
                var outcome: EnterLocalResultPair? = null
                try {
                    cleanupMutex.withLock {
                        val p = cleanupPrefs(a)
                        val doSignOut = signOutRequested || try {
                            p.all[KEY_SIGNOUT_PENDING] == true
                        } catch (e: Exception) {
                            false
                        }
                        var cache = CacheCleanup(0, false)
                        var signedOut = true
                        try {
                            cache = clearFirestoreCaches(a)
                        } catch (e: Exception) {
                            Log.w(TAG, "Cloud cleanup failed: " + e.javaClass.simpleName)
                        }
                        if (doSignOut) signedOut = signOut(a)

                        var refreshOff = false
                        if (firebaseInitialized(a)) {
                            try {
                                FirebaseAppCheck.getInstance().setTokenAutoRefreshEnabled(false)
                                appCheckAutoRefreshDisabled = true
                                refreshOff = true
                            } catch (e: Exception) {
                                Log.w(TAG, "Could not disable App Check auto-refresh: " + e.javaClass.simpleName)
                            }
                        } else {
                            refreshOff = true
                        }

                        val cleanupOk = cache.ok && signedOut
                        var recorded = true
                        synchronized(stateLock) {
                            // A later queued cleanup still needs the pending flag.
                            val last = _cleanup.value.running <= 1
                            try {
                                if (cleanupOk && last) {
                                    recorded = p.edit().clear().commit()
                                    if (recorded) pendingInMemory = false
                                } else if (doSignOut && signedOut && last) {
                                    p.edit().putBoolean(KEY_SIGNOUT_PENDING, false).commit()
                                }
                            } catch (e: Exception) {
                                recorded = false
                            }

                            val errors = mutableListOf<String>()
                            if (!cache.ok) errors.add("The cached cloud copy could not be completely cleared.")
                            if (!signedOut) errors.add("Sign-out did not finish; a saved Google sign-in may remain on this device.")
                            if (!refreshOff) errors.add("App Check automatic refresh could not be turned off.")
                            if ((cleanupOk && !recorded) || !marked) {
                                errors.add("The cleanup status could not be saved on this device.")
                            }
                            val error = errors.takeIf { it.isNotEmpty() }?.joinToString(" ")
                            outcome = EnterLocalResultPair(
                                EnterLocalResult(true, cancelled, cache.shutDown, cache.ok, refreshOff),
                                cleanupOk,
                                signedOut,
                                doSignOut,
                                error
                            )
                            _cleanup.update {
                                it.copy(
                                    running = (it.running - 1).coerceAtLeast(0),
                                    error = error,
                                    message = if (error == null && doSignOut) {
                                        "Signed out and cleared the cloud cache on this device."
                                    } else null,
                                    signOutCount = if (doSignOut && signedOut) it.signOutCount + 1 else it.signOutCount
                                )
                            }
                        }
                    }
                    checkNotNull(outcome)
                } catch (e: Exception) {
                    Log.w(TAG, "Cloud cleanup failed: " + e.javaClass.simpleName)
                    val error = "Cloud cleanup did not finish. Try again."
                    synchronized(stateLock) {
                        if (outcome == null) {
                            _cleanup.update {
                                it.copy(running = (it.running - 1).coerceAtLeast(0), error = error, message = null)
                            }
                        }
                    }
                    outcome ?: EnterLocalResultPair(
                        EnterLocalResult(true, cancelled, 0, false, false),
                        false, false, signOutRequested, error
                    )
                }
            }
        }
    }

    private data class EnterLocalResultPair(
        val result: EnterLocalResult,
        val cleanupOk: Boolean,
        val signedOut: Boolean,
        val signOutRequested: Boolean,
        val error: String?,
    )

    /** Starts Local-mode cleanup independently of the Activity lifecycle. */
    fun startEnterLocalMode(context: Context) {
        launchCleanup(context, signOutRequested = false)
    }

    /** Starts the user's explicit sign-out independently of the Activity lifecycle. */
    fun startSignOutAndClearCloudCache(context: Context) {
        launchCleanup(context, signOutRequested = true)
    }

    /** Retries cleanup left unfinished by an earlier process or a failed attempt. */
    fun retryPendingCleanup(context: Context) {
        synchronized(stateLock) {
            if (_cleanup.value.running > 0) return
            if (LocalVaultProfile.isLocalSelected(context) && hasPendingCleanup(context)) {
                launchCleanup(context, signOutRequested = false)
            }
        }
    }

    /**
     * Called right after the Local choice is committed.
     *
     * Pending writes: DROPPED. Firestore keeps writes that were handed to it in
     * its on-disk cache and would send them when Cloud mode is turned on again.
     * To avoid that surprise upload, Firestore is taken offline, terminated, and
     * its cache cleared, including cache left by an earlier process. The local
     * Room database (mirror_persona_db) is not touched.
     */
    suspend fun enterLocalMode(context: Context): EnterLocalResult =
        withContext(NonCancellable) { launchCleanup(context, signOutRequested = false).await().result }

    /** Re-enables App Check token auto-refresh when leaving Local for Cloud mode. */
    fun onLeaveLocalMode(context: Context) {
        if (!appCheckAutoRefreshDisabled) return
        try {
            if (firebaseInitialized(context)) {
                FirebaseAppCheck.getInstance().setTokenAutoRefreshEnabled(true)
            }
            appCheckAutoRefreshDisabled = false
        } catch (e: Exception) {
            Log.w(TAG, "Could not re-enable App Check auto-refresh: " + e.javaClass.simpleName)
        }
    }

    /**
     * "Sign out and clear cloud cache": takes Firestore offline, terminates it,
     * clears its on-disk cache, and signs out of Firebase Auth. Local Room data
     * is not touched. Returns false if any cache or saved sign-in remains.
     */
    suspend fun signOutAndClearCloudCache(context: Context): Boolean =
        withContext(NonCancellable) { launchCleanup(context, signOutRequested = true).await().cleanupOk }

    /** Email of the retained Firebase account, or null. Only valid in Cloud mode / configured builds. */
    fun retainedAccountEmail(context: Context): String? =
        if (!firebaseInitialized(context)) null
        else try {
            FirebaseAuth.getInstance().currentUser?.email
        } catch (e: Exception) {
            null
        }

    /** True when a previous process saved a Firebase sign-in. Reads local preferences only. */
    fun hasSavedAccount(context: Context): Boolean =
        try {
            savedAuthStoreNames(context).any { name ->
                name.startsWith(AUTH_STORE_PREFIX) &&
                    app(context).getSharedPreferences(name, Context.MODE_PRIVATE)
                        .contains("com.google.firebase.auth.FIREBASE_USER")
            }
        } catch (e: Exception) {
            false
        }
}
