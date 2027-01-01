package com.example.util

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.util.Xml
import java.io.File
import java.io.FileInputStream
import java.nio.file.Files
import java.nio.file.LinkOption
import org.xmlpull.v1.XmlPullParser

/**
 * Local Vault Profile: the full AlterEgo app running on device-local storage,
 * with Firebase sync as an opt-in.
 *
 * The stored choice has three states: LOCAL, CLOUD, or unset. Writes use
 * commit(). When unset, an existing installation (one that already has the
 * app's Room database or other preferences) is migrated once to CLOUD, so
 * existing signed-in users keep their current behaviour. A fresh install, or a
 * preferences file that is unreadable or holds an unexpected value, resolves to
 * LOCAL (fail closed). Explicit Cloud consent also requires a pending Local veto
 * to be removed after a successful commit; an ambiguous write never grants Cloud.
 * No journal data is moved or copied by this.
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
        // Never retain an Activity or Service in this static object.
        appContext = context.applicationContext
    }

    internal fun installedContext(): Context? = appContext

    /** Simulates a new process reading the preferences file again. */
    @Synchronized
    internal fun resetFileChecksForTests() {
        checkedFiles.clear()
        failedLocalWriteFiles.clear()
        selectionWrites.clear()
    }

    @Volatile
    internal var preferencesForTests: SharedPreferences? = null

    private fun prefs(context: Context): SharedPreferences =
        preferencesForTests ?: context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)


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

    // Paths checked on first read, paths requiring a retry of a Local write,
    // and writes in progress (including reentrant SharedPreferences callbacks).
    private val checkedFiles = mutableSetOf<String>()
    private val failedLocalWriteFiles = mutableSetOf<String>()
    private val selectionWrites = mutableSetOf<String>()

    private fun prefsDir(context: Context) =
        File(context.applicationContext.applicationInfo.dataDir, "shared_prefs")

    /**
     * Android treats malformed preferences XML as an empty map. Inspect the file
     * directly so a corrupt choice is never mistaken for an unset one.
     */
    private fun preferencesFileReadable(context: Context): Boolean {
        val dir = prefsDir(context)
        val main = File(dir, PREFS_NAME + ".xml")
        val backup = File(dir, PREFS_NAME + ".xml.bak")
        // Android restores the backup if a previous write was interrupted.
        val file = if (backup.exists()) backup else main
        if (!file.exists()) return true
        if (!file.isFile) return false
        return try {
            file.inputStream().use { input ->
                val parser = Xml.newPullParser()
                parser.setInput(input, null)
                var roots = 0
                var depth = 0
                val stack = ArrayList<String>()
                while (true) {
                    val event = parser.nextToken()
                    when (event) {
                        XmlPullParser.START_TAG -> {
                            val name = parser.name
                            val valid = when (depth) {
                                0 -> {
                                    roots++
                                    roots == 1 && name == "map"
                                }
                                1 -> parser.getAttributeValue(null, "name") != null &&
                                    name in setOf("string", "int", "long", "float", "boolean", "set", "null")
                                2 -> stack.lastOrNull() == "set" && name == "string"
                                else -> false
                            }
                            if (!valid) return false
                            stack.add(name)
                            depth++
                        }
                        XmlPullParser.END_TAG -> {
                            if (depth == 0) return false
                            stack.removeAt(stack.lastIndex)
                            depth--
                        }
                        XmlPullParser.DOCDECL -> return false
                        XmlPullParser.TEXT, XmlPullParser.CDSECT -> {
                            if (depth <= 1 && !parser.text.isNullOrBlank()) return false
                            if (depth == 2 && stack.lastOrNull() == "set" && !parser.text.isNullOrBlank()) return false
                        }
                        XmlPullParser.END_DOCUMENT -> return roots == 1 && depth == 0
                    }
                }
            }
                @Suppress("UNREACHABLE_CODE") false
        } catch (e: Exception) {
            false
        }
    }

    private fun writeMode(p: SharedPreferences, mode: StoredMode): Boolean =
        try {
            p.edit().putString(KEY_MODE, if (mode == StoredMode.LOCAL) MODE_LOCAL else MODE_CLOUD).commit()
        } catch (e: Exception) {
            false
        }


    // A separate app-private file vetoes Cloud before an explicit opt-in is
    // persisted. commit() can return false after changing memory or after an
    // interrupted wait while its already queued disk write can still complete.
    // Keep the marker after failure even if rollback succeeds: a new, confirmed
    // Cloud choice is the only operation allowed to remove it.
    private fun cloudConsentVeto(context: Context): File =
        File(context.applicationContext.filesDir, "alterego_local_vault_cloud_consent_pending")

    /** Only positively established absence allows Cloud mode. */
    private fun hasCloudConsentVeto(veto: File): Boolean {
        val dir = veto.parentFile ?: return true
        if (!dir.isDirectory) return true
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            // Unlike exists(), notExists() is false when absence is unknown.
            !Files.notExists(veto.toPath(), LinkOption.NOFOLLOW_LINKS)
        } else {
            // API 24–25 do not have java.nio.file. Exact directory membership
            // detects dangling symlinks; an unreadable directory is a veto.
            dir.list { _, name -> name == veto.name }?.isNotEmpty() ?: true
        }
    }

    private fun isRegularCloudVeto(veto: File): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Files.isRegularFile(veto.toPath(), LinkOption.NOFOLLOW_LINKS)
        } else {
            // Normalize the parent (Android data-directory aliases are valid),
            // but never accept a marker symlink pointing at another path.
            veto.isFile && veto.parentFile?.let { parent ->
                veto.canonicalFile == File(parent.canonicalFile, veto.name)
            } == true
        }

    private fun beginCloudConsent(veto: File): Boolean {
        return try {
            // Atomic create-if-absent. Existing marker entries are never
            // opened for writing, truncated, or interpreted as consent.
            veto.createNewFile()
            if (!isRegularCloudVeto(veto)) return false
            // The marker contains no data. Synchronize its file descriptor
            // without opening any existing file for modification.
            FileInputStream(veto).use { input -> input.fd.sync() }
            true
        } catch (e: Exception) {
            false
        }
    }

    private fun finishCloudConsent(veto: File): Boolean =
        try {
            isRegularCloudVeto(veto) && veto.delete()
        } catch (e: Exception) {
            false
        }

    private fun writeChoice(p: SharedPreferences, selected: Boolean): Boolean =
        try {
            p.edit().putString(KEY_MODE, if (selected) MODE_LOCAL else MODE_CLOUD)
                .putBoolean(KEY_LOCAL_SELECTED, selected).commit()
        } catch (e: Exception) {
            false
        }

    /** Retry only Local after an ambiguous write. The durable veto is retained. */
    private fun restoreLocalChoice(p: SharedPreferences, id: String) {
        failedLocalWriteFiles.add(id)
        if (writeChoice(p, true)) {
            failedLocalWriteFiles.remove(id)
            checkedFiles.add(id)
        }
    }

    @Synchronized
    fun storedMode(context: Context): StoredMode {
        return try {
            val id = File(prefsDir(context), PREFS_NAME + ".xml").absolutePath
            // A read reentered by a preference listener must not expose Cloud
            // before the write has returned and its veto has been removed.
            if (id in selectionWrites) return StoredMode.LOCAL
            if (id in failedLocalWriteFiles || hasCloudConsentVeto(cloudConsentVeto(context))) {
                val p = prefs(context)
                if (id in failedLocalWriteFiles ||
                    p.all[KEY_MODE] != MODE_LOCAL || p.all[KEY_LOCAL_SELECTED] != true
                ) {
                    selectionWrites.add(id)
                    try {
                        restoreLocalChoice(p, id)
                    } finally {
                        selectionWrites.remove(id)
                    }
                }
                return StoredMode.LOCAL
            }
            val firstRead = checkedFiles.add(id)
            val initiallyReadable = !firstRead || preferencesFileReadable(context)
            val p = prefs(context)
            val v = p.all[KEY_MODE]
            if (!initiallyReadable || (v == null && !preferencesFileReadable(context))) {
                // Fail closed and record Local so the next launch does not migrate.
                if (!writeMode(p, StoredMode.LOCAL)) failedLocalWriteFiles.add(id)
                return StoredMode.LOCAL
            }
            when (v) {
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
                    if (writeMode(p, mode)) {
                        mode
                    } else {
                        // commit() can still change the in-memory value. Keep this
                        // process Local and retry persisting Local on later reads.
                        failedLocalWriteFiles.add(id)
                        StoredMode.LOCAL
                    }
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
        writeSelected(context, selected)

    @Synchronized
    private fun writeSelected(context: Context, selected: Boolean): Boolean {
        val id = try {
            File(prefsDir(context), PREFS_NAME + ".xml").absolutePath
        } catch (e: Exception) {
            return false
        }
        if (!selectionWrites.add(id)) return false
        return try {
            val p = prefs(context)
            val ok = if (selected) {
                writeChoice(p, true)
            } else {
                val veto = cloudConsentVeto(context)
                // Never attempt to persist Cloud unless the restart-safe veto
                // already exists. A successful explicit write is necessary but
                // not sufficient: removal of the veto must also succeed.
                val enabled = beginCloudConsent(veto) &&
                    writeChoice(p, false) && finishCloudConsent(veto)
                if (!enabled) restoreLocalChoice(p, id)
                enabled
            }
            if (ok) {
                failedLocalWriteFiles.remove(id)
                checkedFiles.add(id)
            }
            ok
        } catch (e: Exception) {
            if (!selected) failedLocalWriteFiles.add(id)
            false
        } finally {
            selectionWrites.remove(id)
        }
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
