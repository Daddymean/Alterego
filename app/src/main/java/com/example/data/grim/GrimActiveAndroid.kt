package com.example.data.grim

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.os.Build
import androidx.annotation.RequiresApi
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import javax.crypto.SecretKey

internal class AndroidGrimLegacy(private val context: Context) : GrimLegacyVault {
    override fun read(name: String): Map<String, Any> {
        if (name != GRIM_MEMORY_PREFS && name != GRIM_CHAT_PREFS) {
            throw GrimActiveStorageException("Unknown legacy store.")
        }
        val all = context.getSharedPreferences(name, Context.MODE_PRIVATE).all
        val copy = LinkedHashMap<String, Any>(all.size)
        for ((key, value) in all) {
            when (value) {
                is String, is Boolean -> copy[key] = value
                null -> Unit
                else -> throw GrimActiveStorageException(
                    "Legacy store has an unsupported value. Nothing was migrated or deleted."
                )
            }
        }
        return copy
    }

    override fun clear(name: String) {
        if (name != GRIM_MEMORY_PREFS && name != GRIM_CHAT_PREFS) {
            throw GrimActiveStorageException("Unknown legacy store.")
        }
        val prefs = context.getSharedPreferences(name, Context.MODE_PRIVATE)
        if (!prefs.edit().clear().commit()) {
            throw GrimActiveStorageException(
                "Could not clear legacy store after the encrypted copy was verified."
            )
        }
        // clear() leaves the XML and its .bak. deleteSharedPreferences removes
        // both from the app's shared_prefs directory. API 24 is minSdk.
        if (!context.deleteSharedPreferences(name)) {
            throw GrimActiveStorageException("Legacy clear did not finish. Both copies kept.")
        }
    }
}

/** A user-selected SAF content Uri. Other schemes, including file and http, are refused. */
internal class UriGrimDestination(
    private val resolver: ContentResolver,
    private val uri: Uri
) : GrimSelectedDestination {
    init {
        grimRejectRemoteArchiveDestination(uri.scheme)
    }

    override fun openOutput(): OutputStream =
        resolver.openOutputStream(uri, "wt")
            ?: throw GrimActiveStorageException("Could not open the selected destination.")

    override fun openInput(): InputStream =
        resolver.openInputStream(uri)
            ?: throw GrimActiveStorageException("Could not open the selected destination.")
}

internal fun openGrimActiveStores(
    context: Context,
    sdkInt: Int = Build.VERSION.SDK_INT,
    key: SecretKey? = null
): GrimActiveStores {
    if (sdkInt < GRIM_ACTIVE_MIN_SDK || Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
        throw GrimActiveStorageException(
            "Encrypted Grim storage requires Android 8 (API 26) or newer."
        )
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        return openGrimActiveStoresOnSupportedApi(context, key)
    }
    throw GrimActiveStorageException(
        "Encrypted Grim storage requires Android 8 (API 26) or newer."
    )
}

@RequiresApi(Build.VERSION_CODES.O)
private fun openGrimActiveStoresOnSupportedApi(context: Context, key: SecretKey?): GrimActiveStores {
    val vault = GrimActiveVault.open(
        directory = File(context.filesDir, "grim_active"),
        sdkInt = Build.VERSION.SDK_INT,
        legacy = AndroidGrimLegacy(context),
        key = key
    )
    return GrimActiveStores(
        history = GrimHistory(vault.preferences(GRIM_CHAT_PREFS)),
        memory = GrimMemory(vault.preferences(GRIM_MEMORY_PREFS)),
        vault = vault
    )
}
