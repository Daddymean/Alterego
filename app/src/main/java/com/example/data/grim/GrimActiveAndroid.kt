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
        // deleteSharedPreferences removes the XML, its .bak, and the in-memory
        // cache. clear().commit() would leave those files on disk.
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

// Production entry point. The vault key always comes from the Android
// Keystore. Tests that need a software key call openGrimActiveStoresForTest.
internal fun openGrimActiveStores(
    context: Context,
    sdkInt: Int = Build.VERSION.SDK_INT
): GrimActiveStores = openGrimActiveStoresWithKey(context, sdkInt, null)

internal fun openGrimActiveStoresForTest(
    context: Context,
    key: SecretKey,
    sdkInt: Int = Build.VERSION.SDK_INT
): GrimActiveStores = openGrimActiveStoresWithKey(context, sdkInt, key)

private fun openGrimActiveStoresWithKey(
    context: Context,
    sdkInt: Int,
    key: SecretKey?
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
    val directory = File(context.filesDir, "grim_active")
    val legacy = AndroidGrimLegacy(context)
    // Only openGrimActiveStoresForTest passes a key; production passes null
    // and the vault loads its key from the Android Keystore.
    val vault = if (key == null) {
        GrimActiveVault.open(directory, sdkInt = Build.VERSION.SDK_INT, legacy = legacy)
    } else {
        GrimActiveVault.openForTest(directory, sdkInt = Build.VERSION.SDK_INT, key = key, legacy = legacy)
    }
    val activeKeyProvider: () -> SecretKey = {
        key ?: grimActiveKey(Build.VERSION.SDK_INT, File(directory, "grim_active.grimact").isFile)
    }
    val auditStore = EncryptedFileGrimNetworkAuditStore(directory, keyProvider = activeKeyProvider)
    GrimNetworkAuditLog.session.attachPersistentStore(auditStore)
    val catalogStore = EncryptedFileGrimFieldCatalog(directory, keyProvider = activeKeyProvider)
    GrimFieldSourcing.attachCatalogStore(catalogStore)
    val soulStore = EncryptedFileGrimSovereignSoulStore(directory, keyProvider = activeKeyProvider)
    GrimSovereignSoul.session.attachPersistentStore(soulStore)
    return GrimActiveStores(
        history = GrimHistory(vault.preferences(GRIM_CHAT_PREFS)),
        memory = GrimMemory(
            vault.preferences(GRIM_MEMORY_PREFS),
            curator = GrimWorkingMemoryCurator(),
            overnightCurator = GrimOvernightCurator.session,
        ),
        vault = vault,
        networkAudit = GrimNetworkAuditLog.session
    )
}
