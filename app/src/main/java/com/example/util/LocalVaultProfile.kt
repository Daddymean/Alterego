package com.example.util

import android.content.Context
import android.content.SharedPreferences
import java.io.File

/**
 * Local Vault Profile: the full AlterEgo app running on device-local storage,
 * with Firebase sync as an opt-in.
 *
 * The stored choice has three states: LOCAL, CLOUD, or unset. Writes use
 * commit(). When unset, an existing installation (one that already has the
 * app's Room database or other preferences) is migrated once to CLOUD, so
 * existing signed-in users keep their current behaviour. A fresh install, or a
 * preferences file that is unreadable or holds an unexpected value, resolves to
 * LOCAL (fail closed). No journal data is moved or copied by this.
 */
object LocalVaultProfile {
    internal const val PREFS_NAME = "alterego_local_vault_profile"
    /** Legacy boolean written by the first version of this feature. */
    internal const val KEY_LOCAL_SELECTED = "local_profile_selected"
    internal const val KEY_MODE = "storage_mode"
    internal const val MODE_LOCAL = "local"
    internal const val MODE_CLOUD = "cloud"

    enum class LaunchMode {
        /** Full app on local storage; no Auth, App Check or Firestore. */
        LOCAL_VAULT,
        /** Existing flow: Firebase Auth gate, then cloud-backed app. */
        FIREBASE_AUTH,
    }

    enum class StoredMode { LOCAL, CLOUD }

    @Volatile
    private var appContext: Context? = null

    /** Supplies the application Context for components that have none. Called from every entry point. */
    fun install(context: Context) {
        // Keep the Context itself: its applicationContext can be a different object
        // (e.g. under Robolectric) whose SharedPreferences are not the same store.
        appContext = context
    }

    internal fun installedContext(): Context? = appContext

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** True if this install already had app data before the storage mode was recorded. */
    internal fun looksLikeExistingInstall(context: Context): Boolean {
        val app = context.applicationContext
        return try {
            if (app.getDatabasePath("mirror_persona_db").exists()) return true
            if (app.getDatabasePath("alterego_offline_journal_v7").exists()) return true
            val prefsDir = File(app.applicationInfo.dataDir, "shared_prefs")
            val files = prefsDir.listFiles() ?: return false
            files.any { it.name.endsWith(".xml") && it.name != PREFS_NAME + ".xml" }
        } catch (e: Exception) {
            false
        }
    }

    @Synchronized
    fun storedMode(context: Context): StoredMode {
        return try {
            val p = prefs(context)
            when (val v = p.all[KEY_MODE]) {
                MODE_LOCAL -> StoredMode.LOCAL
                MODE_CLOUD -> StoredMode.CLOUD
                null -> {
                    // Legacy boolean from the first version, if present.
                    val legacy = p.all[KEY_LOCAL_SELECTED]
                    val mode = when {
                        legacy is Boolean -> if (legacy) StoredMode.LOCAL else StoredMode.CLOUD
                        legacy != null -> StoredMode.LOCAL
                        looksLikeExistingInstall(context) -> StoredMode.CLOUD
                        else -> StoredMode.LOCAL
                    }
                    p.edit().putString(KEY_MODE, if (mode == StoredMode.LOCAL) MODE_LOCAL else MODE_CLOUD).commit()
                    mode
                }
                else -> StoredMode.LOCAL
            }
        } catch (e: Exception) {
            StoredMode.LOCAL
        }
    }

    fun isLocalSelected(context: Context): Boolean = storedMode(context) == StoredMode.LOCAL

    /** Persists the choice synchronously. Returns false if the write failed. */
    fun setLocalSelected(context: Context, selected: Boolean): Boolean =
        try {
            prefs(context).edit()
                .putString(KEY_MODE, if (selected) MODE_LOCAL else MODE_CLOUD)
                .putBoolean(KEY_LOCAL_SELECTED, selected)
                .commit()
        } catch (e: Exception) {
            false
        }

    /**
     * True when this build carries Firebase config (google-services resources).
     * Reads local resources only; never touches FirebaseApp.
     */
    /** Test-only override for simulating a Firebase-configured build. Null in production. */
    @Volatile
    internal var firebaseConfiguredOverrideForTests: Boolean? = null

    fun isFirebaseConfigured(context: Context): Boolean {
        firebaseConfiguredOverrideForTests?.let { return it }
        val resId = context.resources.getIdentifier("google_app_id", "string", context.packageName)
        if (resId == 0) return false
        return try {
            context.getString(resId).isNotBlank()
        } catch (e: Exception) {
            false
        }
    }

    fun resolveLaunchMode(firebaseConfigured: Boolean, localSelected: Boolean): LaunchMode =
        if (!firebaseConfigured || localSelected) LaunchMode.LOCAL_VAULT else LaunchMode.FIREBASE_AUTH

    /** Firebase and App Check are only set up when Firebase is configured and the user is not in Local mode. */
    fun shouldConfigureAppCheck(firebaseConfigured: Boolean, localSelected: Boolean): Boolean =
        firebaseConfigured && !localSelected

    /** True when Cloud mode is active: configured build and stored mode CLOUD. */
    fun isCloudModeActive(context: Context): Boolean =
        isFirebaseConfigured(context) && storedMode(context) == StoredMode.CLOUD

    fun launchMode(context: Context): LaunchMode =
        resolveLaunchMode(isFirebaseConfigured(context), isLocalSelected(context))

    /**
     * True when cloud features (Firebase sync and cloud AI requests) must not run:
     * no Firebase config, or the user chose Local. Reads only local state.
     */
    fun isCloudBlocked(context: Context): Boolean =
        launchMode(context.applicationContext) == LaunchMode.LOCAL_VAULT

    /**
     * Same check for components without a Context (PersonaMemoryEngine). Uses the
     * Context installed by the entry points; if none is installed it fails closed.
     */
    fun isCloudBlockedForProcess(): Boolean {
        val app = appContext ?: return true
        return isCloudBlocked(app)
    }

    // Cloud sync ViewModels that may have in-flight backup/restore work. The
    // ViewModel holds the strong reference to its own stopper.
    private val cloudSyncStoppers = mutableListOf<() -> Unit>()

    fun registerCloudSyncStopper(stopper: () -> Unit) = synchronized(cloudSyncStoppers) {
        if (cloudSyncStoppers.none { it === stopper }) cloudSyncStoppers.add(stopper)
    }

    fun unregisterCloudSyncStopper(stopper: () -> Unit) = synchronized(cloudSyncStoppers) {
        cloudSyncStoppers.removeAll { it === stopper }
    }

    internal fun registeredStopperCount(): Int = synchronized(cloudSyncStoppers) { cloudSyncStoppers.size }

    /** Cancels in-flight cloud backup/restore/profile work when entering Local mode. */
    fun stopCloudSyncOperations() {
        val snapshot = synchronized(cloudSyncStoppers) { cloudSyncStoppers.toList() }
        snapshot.forEach { runCatching { it() } }
    }
}
