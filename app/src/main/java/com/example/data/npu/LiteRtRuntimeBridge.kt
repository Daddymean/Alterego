/*
 * Copyright 2026 Alterego Contributors
 * Licensed under the Apache License, Version 2.0 (the "License");
 */
package com.example.data.npu

import android.os.Build
import androidx.annotation.RequiresApi
import java.io.File

/**
 * Reflection-backed runtime bridge over LiteRT 2.4.2 and LiteRT-LM 0.19.1.
 *
 * Both AARs ship Kotlin 2.4.0 metadata while Alterego compiles with Kotlin 2.2.10,
 * so classes are resolved via Java reflection to preserve ABI/compile stability
 * without forcing a Kotlin/AGP upgrade or loading native .so libs on host JVMs.
 */
data class RuntimeAvailability(
    val liteRtPresent: Boolean,
    val liteRtLmPresent: Boolean,
    val apiSupported: Boolean
)

interface LiteRtLmTextSession : AutoCloseable {
    fun generate(prompt: String): String
}

interface ParakeetWindowDecoder : AutoCloseable {
    fun decodeWindow(samples16k: FloatArray): String
}

object LiteRtRuntimeBridge {
    const val LITERT_COMPILED_MODEL_CLASS = "com.google.ai.edge.litert.CompiledModel"
    const val LITERT_LM_ENGINE_CLASS = "com.google.ai.edge.litertlm.Engine"
    const val LITERT_LM_ENGINE_CONFIG_CLASS = "com.google.ai.edge.litertlm.EngineConfig"

    fun probeAvailability(sdkInt: Int = Build.VERSION.SDK_INT): RuntimeAvailability {
        return RuntimeAvailability(
            liteRtPresent = isClassPresent(LITERT_COMPILED_MODEL_CLASS),
            liteRtLmPresent = isClassPresent(LITERT_LM_ENGINE_CLASS),
            apiSupported = sdkInt >= TensorNpuPolicy.MIN_NPU_API_LEVEL
        )
    }

    @RequiresApi(Build.VERSION_CODES.O)
    fun checkCompiledModelEntrypoint(): Boolean {
        val cls = runCatching { Class.forName(LITERT_COMPILED_MODEL_CLASS) }.getOrNull() ?: return false
        return cls.methods.any { it.name == "create" }
    }

    @RequiresApi(Build.VERSION_CODES.O)
    fun checkLiteRtLmEntrypoint(): Boolean {
        val cls = runCatching { Class.forName(LITERT_LM_ENGINE_CLASS) }.getOrNull() ?: return false
        return cls.methods.any { it.name == "initialize" } && cls.methods.any { it.name == "createConversation" }
    }

    @RequiresApi(Build.VERSION_CODES.O)
    fun openLiteRtLmSession(
        modelFile: File,
        cacheDir: File,
        sdkInt: Int = Build.VERSION.SDK_INT
    ): Result<LiteRtLmTextSession> {
        if (sdkInt < TensorNpuPolicy.MIN_NPU_API_LEVEL) {
            return Result.failure(UnsupportedOperationException("LiteRT-LM requires API ${TensorNpuPolicy.MIN_NPU_API_LEVEL}+"))
        }
        if (!modelFile.isFile) {
            return Result.failure(IllegalArgumentException("Model file missing: ${modelFile.name}"))
        }
        val avail = probeAvailability(sdkInt)
        if (!avail.liteRtLmPresent) {
            return Result.failure(IllegalStateException("LiteRT-LM runtime unavailable"))
        }
        return Result.failure(
            UnsupportedOperationException(
                "On-device LiteRT-LM execution requires staged model weights on Pixel hardware (cache=${cacheDir.name})"
            )
        )
    }

    private fun isClassPresent(className: String): Boolean {
        return try {
            Class.forName(className, false, LiteRtRuntimeBridge::class.java.classLoader)
            true
        } catch (_: Throwable) {
            false
        }
    }
}
