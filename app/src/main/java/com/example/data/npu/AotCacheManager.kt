/*
 * Copyright 2026 Alterego Contributors
 * Adapted from ultrapg/OpenFlow (https://github.com/ultrapg/OpenFlow)
 * Pinned commit: e5a8b3e53c2766a66c6c783e17470693965f8368
 * Licensed under the Apache License, Version 2.0 (the "License");
 */
package com.example.data.npu

import android.content.Context
import android.os.Build
import androidx.annotation.RequiresApi
import org.json.JSONObject
import java.io.File

enum class AotCompileState {
    NOT_COMPILED,
    PRECOMPILED_AOT,
    COMPILING,
    COMPILED,
    STALE,
    FAILED,
    UNSUPPORTED
}

enum class AotArtifactKind(val label: String) {
    PRECOMPILED_NPU_AOT("Pre-compiled NPU AoT"),
    LITERT_NPU_AOT("LiteRT NPU AoT"),
    LITERT_LM_NPU_AOT("LiteRT-LM NPU AoT"),
    LITERT_GPU_CACHE("GPU OpenCL AoT Cache"),
    LITERT_CPU_CACHE("CPU XNNPACK Cache");

    companion object {
        fun fromName(name: String?): AotArtifactKind? {
            if (name.isNullOrBlank()) return null
            return entries.firstOrNull { it.name == name }
        }
    }
}

data class AotCompiledInfo(
    val state: AotCompileState,
    val artifactKind: AotArtifactKind?,
    val cacheBytes: Long,
    val backendLabel: String?,
    val compileDurationMs: Long,
    val sdkInt: Int,
    val errorMessage: String? = null
)

object AotCacheManager {
    const val RUNTIME_VERSION_STAMP = "litert_2.4.2_lm_0.19.1_tensor_g5"
    const val COMPILED_ROOT_DIR = "alterego_aot_compiled"
    const val META_FILE = "_alterego_aot_meta.json"
    const val LOCK_FILE = "_alterego_aot_compile.lock"
    private const val ARTIFACT_SUBDIR = "artifacts"
    private val SAFE_KEY_REGEX = Regex("[^A-Za-z0-9._-]")

    @RequiresApi(Build.VERSION_CODES.O)
    fun compiledRootDir(context: Context): File =
        File(context.applicationContext.noBackupFilesDir, COMPILED_ROOT_DIR)

    fun targetDir(rootDir: File, targetKey: String): File {
        val sanitized = targetKey.trim()
            .replace(SAFE_KEY_REGEX, "_")
            .trim('.')
            .ifEmpty { "default" }
        val candidate = File(rootDir, sanitized)
        val rootCanonical = rootDir.canonicalFile
        val targetCanonical = candidate.canonicalFile
        val rootPath = rootCanonical.path
        val targetPath = targetCanonical.path
        require(targetPath == rootPath || targetPath.startsWith(rootPath + File.separator)) {
            "Invalid AoT target key"
        }
        return candidate
    }

    fun sourceFingerprint(file: File): String {
        return "${file.name}:${file.length()}:${file.lastModified()}"
    }

    fun inspect(targetDir: File, expectedFingerprint: String, currentSdkInt: Int): AotCompiledInfo {
        if (!targetDir.isDirectory) {
            return emptyInfo(AotCompileState.NOT_COMPILED, currentSdkInt)
        }
        val lockFile = File(targetDir, LOCK_FILE)
        if (lockFile.exists()) {
            runCatching { lockFile.delete() }
            purgeArtifacts(targetDir)
            runCatching { File(targetDir, META_FILE).delete() }
            return emptyInfo(AotCompileState.FAILED, currentSdkInt, "InterruptedAoTCompile")
        }

        val metaFile = File(targetDir, META_FILE)
        if (!metaFile.isFile) {
            return emptyInfo(AotCompileState.NOT_COMPILED, currentSdkInt)
        }
        val meta = runCatching { parseMeta(metaFile.readText(Charsets.UTF_8)) }.getOrNull()
            ?: return emptyInfo(AotCompileState.STALE, currentSdkInt, "CorruptMetadata")

        if (meta.runtimeVersionStamp != RUNTIME_VERSION_STAMP ||
            meta.sourceFingerprint != expectedFingerprint ||
            meta.sdkInt != currentSdkInt
        ) {
            return AotCompiledInfo(
                state = AotCompileState.STALE,
                artifactKind = meta.artifactKind,
                cacheBytes = directoryBytes(File(targetDir, ARTIFACT_SUBDIR)),
                backendLabel = meta.backendLabel,
                compileDurationMs = meta.compileDurationMs,
                sdkInt = meta.sdkInt
            )
        }

        val bytes = directoryBytes(File(targetDir, ARTIFACT_SUBDIR))
        if (bytes <= 0L) {
            return emptyInfo(AotCompileState.NOT_COMPILED, currentSdkInt)
        }
        return AotCompiledInfo(
            state = AotCompileState.COMPILED,
            artifactKind = meta.artifactKind,
            cacheBytes = bytes,
            backendLabel = meta.backendLabel,
            compileDurationMs = meta.compileDurationMs,
            sdkInt = meta.sdkInt
        )
    }

    fun beginCompile(targetDir: File): File {
        clear(targetDir)
        targetDir.mkdirs()
        File(targetDir, LOCK_FILE).writeText(System.currentTimeMillis().toString(), Charsets.UTF_8)
        return File(targetDir, ARTIFACT_SUBDIR).apply { mkdirs() }
    }

    fun commitCompile(
        targetDir: File,
        expectedFingerprint: String,
        currentSdkInt: Int,
        artifactKind: AotArtifactKind,
        backendLabel: String,
        compileDurationMs: Long
    ): AotCompiledInfo {
        val artifactDir = File(targetDir, ARTIFACT_SUBDIR)
        val bytes = directoryBytes(artifactDir)
        val payload = formatMeta(
            runtimeVersionStamp = RUNTIME_VERSION_STAMP,
            sourceFingerprint = expectedFingerprint,
            sdkInt = currentSdkInt,
            artifactKind = artifactKind,
            backendLabel = backendLabel,
            compileDurationMs = compileDurationMs
        )
        File(targetDir, META_FILE).writeText(payload, Charsets.UTF_8)
        runCatching { File(targetDir, LOCK_FILE).delete() }
        return AotCompiledInfo(
            state = AotCompileState.COMPILED,
            artifactKind = artifactKind,
            cacheBytes = bytes,
            backendLabel = backendLabel,
            compileDurationMs = compileDurationMs,
            sdkInt = currentSdkInt
        )
    }

    fun failCompile(targetDir: File, errorClassName: String): AotCompiledInfo {
        val safeError = errorClassName.substringAfterLast('.').ifBlank { "CompileException" }
        purgeArtifacts(targetDir)
        runCatching { File(targetDir, META_FILE).delete() }
        runCatching { File(targetDir, LOCK_FILE).delete() }
        return emptyInfo(AotCompileState.FAILED, Build.VERSION.SDK_INT, safeError)
    }

    fun clear(targetDir: File) {
        if (targetDir.exists()) {
            targetDir.deleteRecursively()
        }
    }

    private fun purgeArtifacts(targetDir: File) {
        val art = File(targetDir, ARTIFACT_SUBDIR)
        if (art.exists()) art.deleteRecursively()
    }

    private fun directoryBytes(dir: File): Long {
        if (!dir.exists()) return 0L
        return dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }

    private fun emptyInfo(
        state: AotCompileState,
        sdkInt: Int,
        errorMessage: String? = null
    ) = AotCompiledInfo(
        state = state,
        artifactKind = null,
        cacheBytes = 0L,
        backendLabel = null,
        compileDurationMs = 0L,
        sdkInt = sdkInt,
        errorMessage = errorMessage
    )

    private data class ParsedMeta(
        val runtimeVersionStamp: String,
        val sourceFingerprint: String,
        val sdkInt: Int,
        val artifactKind: AotArtifactKind?,
        val backendLabel: String,
        val compileDurationMs: Long
    )

    // Use simple key=value JSON-compatible formatting or org.json fallback for pure JVM tests.
    private fun formatMeta(
        runtimeVersionStamp: String,
        sourceFingerprint: String,
        sdkInt: Int,
        artifactKind: AotArtifactKind,
        backendLabel: String,
        compileDurationMs: Long
    ): String {
        fun esc(s: String) = s.replace("\\", "\\\\").replace("\"", "\\\"")
        return buildString {
            append('{')
            append("\"runtimeVersionStamp\":\"").append(esc(runtimeVersionStamp)).append("\",")
            append("\"sourceFingerprint\":\"").append(esc(sourceFingerprint)).append("\",")
            append("\"sdkInt\":").append(sdkInt).append(',')
            append("\"artifactKind\":\"").append(esc(artifactKind.name)).append("\",")
            append("\"backendLabel\":\"").append(esc(backendLabel)).append("\",")
            append("\"compileDurationMs\":").append(compileDurationMs)
            append('}')
        }
    }

    private fun parseMeta(raw: String): ParsedMeta? {
        // Prefer org.json when running on Android/Robolectric; fall back to regex parser for plain JVM.
        return try {
            val json = JSONObject(raw)
            ParsedMeta(
                runtimeVersionStamp = json.getString("runtimeVersionStamp"),
                sourceFingerprint = json.getString("sourceFingerprint"),
                sdkInt = json.getInt("sdkInt"),
                artifactKind = AotArtifactKind.fromName(json.optString("artifactKind")),
                backendLabel = json.optString("backendLabel"),
                compileDurationMs = json.optLong("compileDurationMs", 0L)
            )
        } catch (_: Throwable) {
            fun strField(key: String): String? =
                Regex("\"$key\"\\s*:\\s*\"((?:\\\\.|[^\"])*)\"").find(raw)?.groupValues?.get(1)
                    ?.replace("\\\"", "\"")?.replace("\\\\", "\\")
            fun longField(key: String): Long? =
                Regex("\"$key\"\\s*:\\s*(-?\\d+)").find(raw)?.groupValues?.get(1)?.toLongOrNull()

            val stamp = strField("runtimeVersionStamp") ?: return null
            val fp = strField("sourceFingerprint") ?: return null
            val sdk = longField("sdkInt")?.toInt() ?: return null
            ParsedMeta(
                runtimeVersionStamp = stamp,
                sourceFingerprint = fp,
                sdkInt = sdk,
                artifactKind = AotArtifactKind.fromName(strField("artifactKind")),
                backendLabel = strField("backendLabel").orEmpty(),
                compileDurationMs = longField("compileDurationMs") ?: 0L
            )
        }
    }
}
