/*
 * Copyright 2026 Alterego Contributors
 * Adapted from ultrapg/OpenFlow (https://github.com/ultrapg/OpenFlow)
 * Pinned commit: e5a8b3e53c2766a66c6c783e17470693965f8368
 * Licensed under the Apache License, Version 2.0 (the "License");
 */
package com.example.data.npu

import android.os.Build
import java.io.File
import java.util.Locale

/**
 * Single on-device ASR engine contract (NVIDIA Parakeet TDT 0.6B v3 LiteRT).
 * No Whisper, ONNX Runtime, Canary, or Cohere engines are bundled.
 */
class ParakeetLiteRtRecognizer(
    private val modelDir: File,
    private val aotRootDir: File,
    private val backendFactory: (modelFile: File, path: NpuExecutionPath, cacheDir: File) -> ParakeetWindowDecoder,
    private val socModelProvider: () -> String? = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) TensorNpuPolicy.currentSocModel() else null
    },
    private val sdkIntProvider: () -> Int = { Build.VERSION.SDK_INT },
    private val hasCompilerPlugin: Boolean = false,
    private val hasGpuOpenCl: Boolean = false
) : AutoCloseable {

    companion object {
        const val SAMPLE_RATE_HZ = 16_000
        const val WINDOW_SAMPLES_5S = 5 * SAMPLE_RATE_HZ
        const val OVERLAP_SAMPLES_2S = 2 * SAMPLE_RATE_HZ
        const val STRIDE_SAMPLES_3S = WINDOW_SAMPLES_5S - OVERLAP_SAMPLES_2S
        const val MIN_WINDOW_SAMPLES = 320
        const val PORTABLE_I8_FILE = "parakeet_tdt_0.6b_v3_5s_i8_stateful.tflite"
        const val TOKENIZER_FILE = "tokenizer.json"

        fun sliceWindows(pcm16k: FloatArray): List<FloatArray> {
            if (pcm16k.size < MIN_WINDOW_SAMPLES) return emptyList()
            if (pcm16k.size <= WINDOW_SAMPLES_5S) return listOf(pcm16k.copyOf())
            val windows = mutableListOf<FloatArray>()
            var start = 0
            while (start < pcm16k.size) {
                val end = minOf(start + WINDOW_SAMPLES_5S, pcm16k.size)
                if (end - start >= MIN_WINDOW_SAMPLES) {
                    windows.add(pcm16k.copyOfRange(start, end))
                }
                if (end >= pcm16k.size) break
                start += STRIDE_SAMPLES_3S
            }
            return windows
        }

        private fun normalizeOverlapToken(raw: String): String =
            raw.lowercase(Locale.ROOT).trim { !it.isLetterOrDigit() }

        /**
         * Merges consecutive 5s sliding-window transcripts with 2s overlap by finding the
         * longest normalized suffix-prefix word overlap at each seam.
         */
        fun mergeOverlappingTranscripts(segments: List<String>): String {
            val nonEmpty = segments.map { it.trim() }.filter { it.isNotEmpty() }
            if (nonEmpty.isEmpty()) return ""
            if (nonEmpty.size == 1) return nonEmpty[0]

            val mergedWords = nonEmpty[0].split(Regex("\\s+")).toMutableList()
            for (sIdx in 1 until nonEmpty.size) {
                val nextWords = nonEmpty[sIdx].split(Regex("\\s+")).filter { it.isNotEmpty() }
                if (nextWords.isEmpty()) continue
                val maxK = minOf(12, mergedWords.size, nextWords.size)
                var bestOverlap = 0
                for (k in maxK downTo 1) {
                    var allMatch = true
                    for (offset in 0 until k) {
                        val na = normalizeOverlapToken(mergedWords[mergedWords.size - k + offset])
                        val nb = normalizeOverlapToken(nextWords[offset])
                        if (na.isEmpty() || na != nb || (k == 1 && na.length < 3)) {
                            allMatch = false
                            break
                        }
                    }
                    if (allMatch) {
                        bestOverlap = k
                        break
                    }
                }
                for (j in bestOverlap until nextWords.size) {
                    mergedWords.add(nextWords[j])
                }
            }
            return mergedWords.joinToString(" ")
        }
    }

    var activeExecutionPath: NpuExecutionPath? = null
        private set

    var lastDecision: TensorDispatchDecision? = null
        private set

    var selectedModelFile: File? = null
        private set

    private var activeDecoder: ParakeetWindowDecoder? = null
    private var closed = false

    @Synchronized
    fun ensureInitialized(): ParakeetWindowDecoder {
        check(!closed) { "ParakeetLiteRtRecognizer is closed" }
        activeDecoder?.let { return it }

        val decision = TensorNpuPolicy.resolveDispatch(
            socModel = socModelProvider(),
            sdkInt = sdkIntProvider(),
            hasCompilerPlugin = hasCompilerPlugin,
            hasGpuOpenCl = hasGpuOpenCl
        )
        lastDecision = decision

        val precompiledFile = decision.precompiledSoc?.let { File(modelDir, it.precompiledEncoderFileName) }
        val portableFile = File(modelDir, PORTABLE_I8_FILE)
        val cacheDir = AotCacheManager.targetDir(aotRootDir, "parakeet_tdt_0_6b_v3")
        cacheDir.mkdirs()

        var lastError: Throwable? = null
        for (candidatePath in decision.orderedFallbacks) {
            val candidateFile = when {
                candidatePath == NpuExecutionPath.PRECOMPILED_NPU_AOT &&
                    decision.usePrecompiledEncoder &&
                    precompiledFile != null &&
                    precompiledFile.isFile -> precompiledFile
                candidatePath == NpuExecutionPath.PRECOMPILED_NPU_AOT -> continue
                portableFile.isFile -> portableFile
                else -> continue
            }
            val created = try {
                backendFactory(candidateFile, candidatePath, cacheDir)
            } catch (t: Throwable) {
                lastError = t
                null
            }
            if (created != null) {
                activeDecoder = created
                activeExecutionPath = candidatePath
                selectedModelFile = candidateFile
                return created
            }
        }
        throw IllegalStateException(
            "No Parakeet LiteRT model/backend available (${lastError?.javaClass?.simpleName ?: "missing_weights"})",
            lastError
        )
    }

    fun transcribe(pcm16k: FloatArray): String {
        val windows = sliceWindows(pcm16k)
        if (windows.isEmpty()) return ""
        val decoder = ensureInitialized()
        val segments = windows.map { decoder.decodeWindow(it) }
        return mergeOverlappingTranscripts(segments)
    }

    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        runCatching { activeDecoder?.close() }
        activeDecoder = null
    }
}
