package com.example.data.grim

import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import androidx.annotation.RequiresApi
import android.security.keystore.KeyProperties
import java.io.File
import java.io.FileDescriptor
import java.io.FileOutputStream
import java.io.IOException
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.security.KeyStore
import java.util.UUID
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

// PRIV-02 fails closed below API 26 because PBKDF2WithHmacSHA256 is absent.
// Active storage uses that same floor: Android Keystore AES-GCM is not
// replaced with a software key on older devices.
internal const val GRIM_ACTIVE_MIN_SDK = 26

private const val ACTIVE_MAGIC = "GRIMACT1"
private val ACTIVE_MAGIC_BYTES = ACTIVE_MAGIC.toByteArray(Charsets.US_ASCII)
private const val ACTIVE_VERSION: Byte = 1
private const val IV_BYTES = 12
private const val GCM_TAG_BYTES = 16
internal const val GRIM_ACTIVE_MIN_SEALED = 8 + 1 + IV_BYTES + GCM_TAG_BYTES
internal const val GRIM_ACTIVE_MAX_SEALED = 4 * 1024 * 1024
private const val KEY_ALIAS = "grim_active_v1"

private val ACTIVE_AAD =
    "$ACTIVE_MAGIC\u0000$ACTIVE_VERSION\u0000grim_explicit_memory\u0000grim_offline_chat"
        .toByteArray(Charsets.UTF_8)

internal class GrimActiveStorageException(message: String, cause: Throwable? = null) :
    Exception(message, cause)

internal object GrimKeystoreKeys {
    fun open(sdkInt: Int, sealedFileExists: Boolean = false): SecretKey {
        if (sdkInt < GRIM_ACTIVE_MIN_SDK) {
            throw GrimActiveStorageException(
                "Encrypted Grim storage requires Android 8 (API 26) or newer."
            )
        }
        try {
            synchronized(this) {
                val keyStore = KeyStore.getInstance("AndroidKeyStore")
                keyStore.load(null)
                val aliasPresent = keyStore.containsAlias(KEY_ALIAS)
                grimMayCreateActiveKey(aliasPresent, sealedFileExists)
                if (!aliasPresent) {
                    val generator = KeyGenerator.getInstance(
                        KeyProperties.KEY_ALGORITHM_AES,
                        "AndroidKeyStore"
                    )
                    val spec = KeyGenParameterSpec.Builder(
                        KEY_ALIAS,
                        KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
                    )
                        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                        .setKeySize(256)
                        .setRandomizedEncryptionRequired(true)
                        .build()
                    generator.init(spec)
                    generator.generateKey()
                }
                val entry = keyStore.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry
                    ?: throw GrimActiveStorageException("Android Keystore did not return the Grim key.")
                return entry.secretKey
            }
        } catch (e: GrimActiveStorageException) {
            throw e
        } catch (e: Exception) {
            throw GrimActiveStorageException(
                "Android Keystore could not provide the Grim key.",
                e
            )
        }
    }
}

// A sealed file without its Keystore alias cannot be opened by a newly
// minted key. Refuse to create one so the existing file stays untouched.
internal fun grimMayCreateActiveKey(aliasPresent: Boolean, sealedFileExists: Boolean) {
    if (!aliasPresent && sealedFileExists) {
        throw GrimActiveStorageException(
            "The Android Keystore key for existing Grim data is unavailable. Nothing was replaced."
        )
    }
}

internal fun grimActiveKey(sdkInt: Int, sealedFileExists: Boolean = false): SecretKey {
    if (sdkInt < GRIM_ACTIVE_MIN_SDK) {
        throw GrimActiveStorageException(
            "Encrypted Grim storage requires Android 8 (API 26) or newer."
        )
    }
    return GrimKeystoreKeys.open(sdkInt, sealedFileExists)
}

internal fun grimSealDomain(
    key: SecretKey,
    magic: ByteArray,
    version: Byte,
    aad: ByteArray,
    plaintext: ByteArray,
    maxSealedBytes: Int = GRIM_ACTIVE_MAX_SEALED,
    storeLabel: String = "Encrypted store"
): ByteArray {
    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
    cipher.init(Cipher.ENCRYPT_MODE, key)
    cipher.updateAAD(aad)
    val iv = cipher.iv
    if (iv.size != IV_BYTES) {
        throw GrimActiveStorageException("AES-GCM did not supply a 12-byte IV.")
    }
    val ciphertext = cipher.doFinal(plaintext)
    val sealed = ByteArray(magic.size + 1 + iv.size + ciphertext.size)
    magic.copyInto(sealed)
    sealed[magic.size] = version
    iv.copyInto(sealed, magic.size + 1)
    ciphertext.copyInto(sealed, magic.size + 1 + iv.size)
    if (sealed.size > maxSealedBytes) {
        throw GrimActiveStorageException("$storeLabel exceeds its size limit.")
    }
    return sealed
}

internal fun grimOpenDomain(
    key: SecretKey,
    magic: ByteArray,
    version: Byte,
    aad: ByteArray,
    sealed: ByteArray,
    maxSealedBytes: Int = GRIM_ACTIVE_MAX_SEALED,
    storeLabel: String = "Encrypted store",
    magicLabel: String = "a Grim active vault"
): ByteArray {
    val minSealed = magic.size + 1 + IV_BYTES + GCM_TAG_BYTES
    if (sealed.size < minSealed || sealed.size > maxSealedBytes) {
        throw GrimActiveStorageException("$storeLabel has an implausible size.")
    }
    if (!sealed.copyOfRange(0, magic.size).contentEquals(magic)) {
        throw GrimActiveStorageException("$storeLabel is not $magicLabel.")
    }
    if (sealed[magic.size] != version) {
        throw GrimActiveStorageException(
            "Unsupported encrypted store version ${sealed[magic.size]}."
        )
    }
    val ivStart = magic.size + 1
    val iv = sealed.copyOfRange(ivStart, ivStart + IV_BYTES)
    val body = sealed.copyOfRange(ivStart + IV_BYTES, sealed.size)
    try {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
        cipher.updateAAD(aad)
        return cipher.doFinal(body)
    } catch (e: AEADBadTagException) {
        throw GrimActiveStorageException("$storeLabel is damaged or the key does not match.")
    }
}

internal fun grimSeal(key: SecretKey, plaintext: ByteArray): ByteArray =
    grimSealDomain(key, ACTIVE_MAGIC_BYTES, ACTIVE_VERSION, ACTIVE_AAD, plaintext)

internal fun grimOpen(key: SecretKey, sealed: ByteArray): ByteArray =
    grimOpenDomain(key, ACTIVE_MAGIC_BYTES, ACTIVE_VERSION, ACTIVE_AAD, sealed)

/**
 * Temp file, fsync, then same-directory atomic rename. A failure deletes the
 * temp file and leaves [target] untouched. Directory fsync runs only after
 * the rename so a failed content fsync cannot publish a partial file.
 * Callers must already have refused Android versions older than API 26.
 */
@RequiresApi(Build.VERSION_CODES.O)
internal class GrimDurableWriter(
    private val syncFile: (FileDescriptor) -> Unit = { it.sync() },
    private val move: (Path, Path) -> Unit = { from, to ->
        Files.move(
            from,
            to,
            StandardCopyOption.ATOMIC_MOVE,
            StandardCopyOption.REPLACE_EXISTING
        )
    },
    private val syncDirectory: (Path) -> Unit = { dir ->
        FileChannel.open(dir, StandardOpenOption.READ).use { it.force(true) }
    }
) {
    fun write(target: File, bytes: ByteArray) {
        val dir = target.parentFile
            ?: throw GrimActiveStorageException("Missing vault directory.")
        if (!dir.isDirectory && !dir.mkdirs()) {
            throw GrimActiveStorageException("Could not create the vault directory.")
        }
        val tmp = File(dir, target.name + "." + UUID.randomUUID() + ".tmp")
        try {
            FileOutputStream(tmp).use { out ->
                out.write(bytes)
                out.flush()
                syncFile(out.fd)
            }
            move(tmp.toPath(), target.toPath())
        } catch (e: Exception) {
            tmp.delete()
            throw GrimActiveStorageException("Could not publish the encrypted store.", e)
        }
        try {
            syncDirectory(dir.toPath())
        } catch (e: IOException) {
            throw GrimActiveStorageException(
                "Encrypted store was renamed but its directory could not be synced.",
                e
            )
        }
    }
}
