/*
 * Copyright 2026 Alterego Contributors
 * Adapted from ultrapg/OpenFlow (https://github.com/ultrapg/OpenFlow)
 * Pinned commit: e5a8b3e53c2766a66c6c783e17470693965f8368
 * Licensed under the Apache License, Version 2.0 (the "License");
 */
package com.example.data.npu

import android.os.Build
import android.system.Os
import androidx.annotation.RequiresApi
import java.io.File
import java.nio.file.Files
import java.util.Locale

enum class TensorSoc(
    val socTag: String,
    val chipDisplayName: String,
    val precompiledEncoderFileName: String
) {
    GOOGLE_TENSOR_G5(
        socTag = "Google_Tensor_G5",
        chipDisplayName = "Google Tensor G5",
        precompiledEncoderFileName = "parakeet_ultra_encoder_30s_f16_Google_Tensor_G5.tflite"
    ),
    GOOGLE_TENSOR_G6(
        socTag = "Google_Tensor_G6",
        chipDisplayName = "Google Tensor G6",
        precompiledEncoderFileName = "parakeet_ultra_encoder_30s_f16_Google_Tensor_G6.tflite"
    )
}

enum class NpuExecutionPath {
    PRECOMPILED_NPU_AOT,
    ON_DEVICE_JIT_AOT_NPU,
    GPU_OPENCL,
    CPU_XNNPACK
}

data class TensorDispatchDecision(
    val detectedSoc: TensorSoc?,
    val precompiledSoc: TensorSoc?,
    val usePrecompiledEncoder: Boolean,
    val orderedFallbacks: List<NpuExecutionPath>,
    val reason: String
)

object TensorNpuPolicy {
    const val MIN_NPU_API_LEVEL = 26
    const val TENSOR_G5_PRECOMPILED_MIN_SDK = 37
    const val GOOGLE_TENSOR_DISPATCH_LIB = "libLiteRtDispatch_GoogleTensor.so"
    const val GOOGLE_TENSOR_COMPILER_PLUGIN_LIB = "libLiteRtCompilerPlugin_google_tensor.so"
    private const val DISPATCH_SUBDIR = "alterego_litert_dispatch/GoogleTensor"

    private val TENSOR_G6_REGEX = Regex("\\bmalibu\\b|tensor\\s+g6|\\bg6\\b")
    private val TENSOR_G5_REGEX = Regex("\\blaguna\\b|tensor\\s+g5|\\bg5\\b")

    fun detectSoc(socModel: String?): TensorSoc? {
        val norm = socModel?.trim()?.lowercase(Locale.ROOT).orEmpty()
        if (norm.isEmpty()) return null
        return when {
            TENSOR_G6_REGEX.containsMatchIn(norm) -> TensorSoc.GOOGLE_TENSOR_G6
            TENSOR_G5_REGEX.containsMatchIn(norm) -> TensorSoc.GOOGLE_TENSOR_G5
            else -> null
        }
    }

    fun resolveDispatch(
        socModel: String?,
        sdkInt: Int,
        hasCompilerPlugin: Boolean,
        hasGpuOpenCl: Boolean
    ): TensorDispatchDecision {
        if (sdkInt < MIN_NPU_API_LEVEL) {
            return TensorDispatchDecision(
                detectedSoc = null,
                precompiledSoc = null,
                usePrecompiledEncoder = false,
                orderedFallbacks = listOf(NpuExecutionPath.CPU_XNNPACK),
                reason = "API $sdkInt < $MIN_NPU_API_LEVEL falls back to CPU XNNPACK"
            )
        }

        val detected = detectSoc(socModel)
        val tail = buildList {
            if (hasCompilerPlugin && detected != null) add(NpuExecutionPath.ON_DEVICE_JIT_AOT_NPU)
            if (hasGpuOpenCl) add(NpuExecutionPath.GPU_OPENCL)
            add(NpuExecutionPath.CPU_XNNPACK)
        }

        return when (detected) {
            TensorSoc.GOOGLE_TENSOR_G5 -> {
                if (sdkInt >= TENSOR_G5_PRECOMPILED_MIN_SDK) {
                    TensorDispatchDecision(
                        detectedSoc = detected,
                        precompiledSoc = detected,
                        usePrecompiledEncoder = true,
                        orderedFallbacks = listOf(NpuExecutionPath.PRECOMPILED_NPU_AOT) + tail,
                        reason = "Google Tensor G5 (laguna) on SDK $sdkInt >= $TENSOR_G5_PRECOMPILED_MIN_SDK uses precompiled NPU AoT encoder"
                    )
                } else {
                    TensorDispatchDecision(
                        detectedSoc = detected,
                        precompiledSoc = null,
                        usePrecompiledEncoder = false,
                        orderedFallbacks = tail,
                        reason = "Google Tensor G5 (laguna) on SDK $sdkInt < $TENSOR_G5_PRECOMPILED_MIN_SDK (Android 16) falls back cleanly to on-device JIT/AoT or GPU/CPU"
                    )
                }
            }

            TensorSoc.GOOGLE_TENSOR_G6 -> TensorDispatchDecision(
                detectedSoc = detected,
                precompiledSoc = detected,
                usePrecompiledEncoder = true,
                orderedFallbacks = listOf(NpuExecutionPath.PRECOMPILED_NPU_AOT) + tail,
                reason = "Google Tensor G6 (malibu) on SDK $sdkInt uses precompiled NPU AoT encoder"
            )

            null -> TensorDispatchDecision(
                detectedSoc = null,
                precompiledSoc = null,
                usePrecompiledEncoder = false,
                orderedFallbacks = tail,
                reason = "Non-Tensor SoC falls back to ${tail.joinToString(" -> ")}"
            )
        }
    }

    @RequiresApi(Build.VERSION_CODES.O)
    fun currentSocModel(): String {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            Build.SOC_MODEL.takeIf { it.isNotBlank() && !it.equals("unknown", ignoreCase = true) }
                ?: Build.HARDWARE.orEmpty()
        } else {
            Build.HARDWARE?.takeIf { it.isNotBlank() } ?: Build.BOARD.orEmpty()
        }
    }

    /**
     * Stages symlinks for Google Tensor LiteRT dispatch/compiler plugin libraries only,
     * keeping binaries inside nativeLibraryDir for Android 15+ SELinux W^X compliance.
     */
    @RequiresApi(Build.VERSION_CODES.O)
    fun stageGoogleTensorDispatchDir(nativeLibDir: File, noBackupRoot: File): File? {
        val dispatchSrc = File(nativeLibDir, GOOGLE_TENSOR_DISPATCH_LIB)
        if (!dispatchSrc.isFile) return null

        val stageDir = File(noBackupRoot, DISPATCH_SUBDIR)
        stageDir.mkdirs()

        val allowed = buildList {
            add(GOOGLE_TENSOR_DISPATCH_LIB)
            val compilerSrc = File(nativeLibDir, GOOGLE_TENSOR_COMPILER_PLUGIN_LIB)
            if (compilerSrc.isFile) add(GOOGLE_TENSOR_COMPILER_PLUGIN_LIB)
        }

        // Remove any stale symlinks or unexpected files so LiteRT never picks another vendor.
        stageDir.listFiles()?.forEach { existing ->
            if (existing.name !in allowed) {
                runCatching { existing.delete() }
            }
        }

        for (libName in allowed) {
            val target = File(nativeLibDir, libName)
            val link = File(stageDir, libName)
            if (!ensureSymlink(target, link)) {
                return null
            }
        }
        return stageDir
    }

    @RequiresApi(Build.VERSION_CODES.O)
    internal fun ensureSymlink(target: File, link: File): Boolean {
        val desired = target.absolutePath
        val linkPath = link.toPath()
        val current = runCatching { Os.readlink(link.absolutePath) }.getOrNull()
            ?: runCatching {
                if (Files.isSymbolicLink(linkPath)) Files.readSymbolicLink(linkPath).toString() else null
            }.getOrNull()
        if (current == desired) return true
        if (Files.isSymbolicLink(linkPath) || link.exists()) {
            runCatching { link.delete() }
        }
        val osLinked = runCatching {
            Os.symlink(desired, link.absolutePath)
            true
        }.getOrDefault(false)
        if (osLinked) return true
        return runCatching {
            Files.createSymbolicLink(linkPath, target.toPath())
            true
        }.getOrDefault(false)
    }
}
