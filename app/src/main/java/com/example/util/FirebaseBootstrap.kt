package com.example.util

import android.content.Context
import com.google.firebase.FirebaseApp

/**
 * Manual Firebase initialization for entry points other than MainActivity
 * (overlay service, reminder receiver). FirebaseInitProvider is removed from the
 * manifest, so nothing initializes Firebase at process start. This initializes it
 * only when Cloud mode is active in a Firebase-configured build.
 */
object FirebaseBootstrap {
    fun ensureInitializedIfCloudMode(context: Context) {
        LocalVaultProfile.install(context)
        if (!LocalVaultProfile.isCloudModeActive(context)) return
        try {
            if (FirebaseApp.getApps(context).isEmpty()) {
                FirebaseApp.initializeApp(context)
            }
        } catch (e: Exception) {
            // Leave Firebase uninitialized; cloud features fail closed.
        }
    }
}
