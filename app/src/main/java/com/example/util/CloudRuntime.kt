package com.example.util

import android.content.Context
import android.util.Log
import com.google.firebase.FirebaseApp
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import java.util.Collections
import java.util.WeakHashMap
import kotlinx.coroutines.tasks.await
import okhttp3.Call
import okhttp3.OkHttpClient

/**
 * Tracks Firebase/Firestore instances and in-flight cloud AI HTTP calls so that
 * switching to Local Vault Profile can shut cloud traffic down immediately.
 */
object CloudRuntime {
    private const val TAG = "CloudRuntime"

    private val firestores: MutableSet<FirebaseFirestore> =
        Collections.newSetFromMap(WeakHashMap<FirebaseFirestore, Boolean>())
    private val aiClients: MutableSet<OkHttpClient> =
        Collections.newSetFromMap(WeakHashMap<OkHttpClient, Boolean>())
    private val aiCalls: MutableSet<Call> =
        Collections.newSetFromMap(WeakHashMap<Call, Boolean>())

    @Volatile
    var appCheckAutoRefreshDisabled: Boolean = false
        private set

    fun registerFirestore(db: FirebaseFirestore) = synchronized(firestores) { firestores.add(db) }
    fun registerAiClient(client: OkHttpClient) = synchronized(aiClients) { aiClients.add(client) }
    fun trackAiCall(call: Call) = synchronized(aiCalls) { aiCalls.add(call) }

    private fun firebaseInitialized(context: Context): Boolean =
        FirebaseApp.getApps(context).any { it.name == FirebaseApp.DEFAULT_APP_NAME }

    /**
     * Cancels in-flight Gemini HTTP calls. Returns the number cancelled.
     * Firebase AI Logic requests run inside their caller's coroutine, which is
     * cancelled by the cloud ViewModel stop; new requests are blocked by the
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

    /**
     * Called right after the Local choice is committed.
     *
     * Pending writes: DROPPED. Firestore keeps writes that were handed to it in
     * its on-disk cache and would send them when Cloud mode is turned on again.
     * To avoid that surprise upload, every Firestore instance already created is
     * taken offline, terminated, and its cache cleared. The local Room database
     * (mirror_persona_db) is not touched, so nothing the user typed is lost; only
     * copies not yet uploaded, and cached cloud reads, are removed from the
     * Firestore cache. If clearing fails, the instance stays offline.
     */
    suspend fun enterLocalMode(context: Context): EnterLocalResult {
        LocalVaultProfile.stopCloudSyncOperations()
        val cancelled = cancelCloudAiCalls()
        var shut = 0
        var dropped = true
        val instances = synchronized(firestores) { firestores.toList() }
        for (db in instances) {
            try {
                db.disableNetwork().await()
            } catch (e: Exception) {
                Log.w(TAG, "disableNetwork failed: " + e.javaClass.simpleName)
            }
            try {
                db.terminate().await()
                db.clearPersistence().await()
                shut++
            } catch (e: Exception) {
                dropped = false
                Log.w(TAG, "Firestore terminate/clearPersistence failed: " + e.javaClass.simpleName)
            }
        }
        synchronized(firestores) { firestores.removeAll(instances.toSet()) }
        var refreshOff = false
        if (firebaseInitialized(context)) {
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
        return EnterLocalResult(true, cancelled, shut, dropped, refreshOff)
    }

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
     * is not touched.
     */
    suspend fun signOutAndClearCloudCache(context: Context): Boolean {
        var ok = true
        val instances = synchronized(firestores) { firestores.toList() }
        for (db in instances) {
            try {
                db.disableNetwork().await()
                db.terminate().await()
                db.clearPersistence().await()
            } catch (e: Exception) {
                ok = false
                Log.w(TAG, "Clearing Firestore cache failed: " + e.javaClass.simpleName)
            }
        }
        synchronized(firestores) { firestores.removeAll(instances.toSet()) }
        if (firebaseInitialized(context)) {
            try {
                FirebaseAuth.getInstance().signOut()
            } catch (e: Exception) {
                ok = false
            }
        }
        return ok
    }

    /** Email of the retained Firebase account, or null. Only valid in Cloud mode / configured builds. */
    fun retainedAccountEmail(context: Context): String? =
        if (!firebaseInitialized(context)) null
        else try {
            FirebaseAuth.getInstance().currentUser?.email
        } catch (e: Exception) {
            null
        }
}
