package com.example.util

import android.content.Context
import com.google.firebase.FirebaseApp

/**
 * Local Vault Profile: the full AlterEgo app running on device-local storage,
 * with Firebase sync as an opt-in.
 *
 * The choice is stored in its own SharedPreferences file and is never set
 * automatically, so existing signed-in users keep their current behaviour until
 * they explicitly choose Local. No journal data is moved or copied by this.
 */
object LocalVaultProfile {
    internal const val PREFS_NAME = "alterego_local_vault_profile"
    internal const val KEY_LOCAL_SELECTED = "local_profile_selected"

    enum class LaunchMode {
        /** Full app on local storage; no Auth, App Check or Firestore. */
        LOCAL_VAULT,
        /** Existing flow: Firebase Auth gate, then cloud-backed app. */
        FIREBASE_AUTH,
    }

    fun isLocalSelected(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_LOCAL_SELECTED, false)

    fun setLocalSelected(context: Context, selected: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_LOCAL_SELECTED, selected)
            .apply()
    }

    /** True when this build carries Firebase config (google-services resources). */
    fun isFirebaseConfigured(context: Context): Boolean {
        if (FirebaseApp.getApps(context).any { it.name == FirebaseApp.DEFAULT_APP_NAME }) return true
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

    /** App Check is only set up when Firebase is configured and the user is not in Local mode. */
    fun shouldConfigureAppCheck(firebaseConfigured: Boolean, localSelected: Boolean): Boolean =
        firebaseConfigured && !localSelected

    fun launchMode(context: Context): LaunchMode =
        resolveLaunchMode(isFirebaseConfigured(context), isLocalSelected(context))
}
