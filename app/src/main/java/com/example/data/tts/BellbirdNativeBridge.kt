/*
 * Copyright 2026 Alterego Contributors
 * JNI declarations matching native/bellbird-bridge/src/lib.rs (keanji-x/bellbird Apache-2.0 contract).
 */
package com.example.data.tts

import java.nio.ByteBuffer

object BellbirdNativeBridge {
    const val LIBRARY_NAME = "alterego_bellbird_jni"

    const val STATUS_OK = 0
    const val STATUS_ERR_NOT_INIT = 1
    const val STATUS_ERR_INVALID_ARG = 2
    const val STATUS_ERR_INVALID_MODEL = 3
    const val STATUS_ERR_UNKNOWN_VOICE = 4
    const val STATUS_ERR_CANCELLED = 5
    const val STATUS_ERR_INTERNAL = 99

    val isLibraryLoaded: Boolean = runCatching {
        System.loadLibrary(LIBRARY_NAME)
        true
    }.getOrDefault(false)

    @JvmStatic
    external fun nativeInitFromPath(modelPath: String, cacheDir: String): Int

    @JvmStatic
    external fun nativeListVoicesJson(): String?

    @JvmStatic
    external fun nativeCancelTokenNew(): Long

    @JvmStatic
    external fun nativeCancel(tokenPtr: Long)

    @JvmStatic
    external fun nativeCancelTokenFree(tokenPtr: Long)

    @JvmStatic
    external fun nativeSynthesizeStream(
        text: String,
        voiceId: String,
        speechRate: Float,
        cancelTokenPtr: Long
    ): Long

    @JvmStatic
    external fun nativeStreamFree(handlePtr: Long)

    @JvmStatic
    external fun nativeNotifyThermalStatus(level: Int)

    @JvmStatic
    external fun nativeReadPcmInto(
        handlePtr: Long,
        directBuf: ByteBuffer,
        outMetaPair: IntArray
    ): Int
}
