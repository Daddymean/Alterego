/*
 * Copyright 2026 Alterego Contributors
 * Licensed under the Apache License, Version 2.0 (the "License");
 *
 * Clean-room wrapper around Apache-2.0 keanji-x/bellbird (d2a389d317dc7f3f4a6c4e63f7033520f82bb60f).
 * Zero code copied from bellbird/app/ (PolyForm Noncommercial 1.0.0).
 */
package com.example.data.tts

import android.content.Context
import com.example.data.model.CompanionVoiceHelper
import java.io.File
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicLong

class BellbirdMingTtsEngine(
    private val modelsDir: File,
    private val cacheDir: File
) : LocalTtsBackend {

    constructor(context: Context) : this(
        modelsDir = File(context.noBackupFilesDir, MODELS_DIR_NAME),
        cacheDir = File(context.noBackupFilesDir, CACHE_DIR_NAME)
    )

    override val engineId: String = ENGINE_ID
    override val sampleRateHz: Int = SAMPLE_RATE_HZ

    private val activeCancelToken = AtomicLong(0L)

    fun hasValidStagedPack(): Boolean = BellbirdPackValidator.findStagedPack(modelsDir) != null

    override fun isPackReady(): Boolean = BellbirdNativeBridge.isLibraryLoaded && hasValidStagedPack()

    override fun listVoices(): List<LocalTtsVoice> = listOf(
        LocalTtsVoice(
            voiceId = CompanionVoiceHelper.DEFAULT_BELLBIRD_VOICE_ID,
            displayName = "Ming 3.0 Default (Offline)",
            languageTag = "en-US"
        )
    )

    override fun synthesizeStream(
        text: String,
        voiceId: String,
        speechRate: Float,
        onPcmChunk: (ByteArray, Int) -> Unit
    ): Result<Int> {
        if (text.isBlank()) {
            return Result.failure(IllegalArgumentException("Synthesis text is blank"))
        }
        if (!BellbirdNativeBridge.isLibraryLoaded) {
            return Result.failure(IllegalStateException("Bellbird native library not loaded"))
        }
        val packFile = BellbirdPackValidator.findStagedPack(modelsDir)
            ?: return Result.failure(IllegalStateException("No valid Bellbird .bbpack/.qtts staged"))

        cacheDir.mkdirs()
        val initStatus = BellbirdNativeBridge.nativeInitFromPath(
            modelPath = packFile.absolutePath,
            cacheDir = cacheDir.absolutePath
        )
        if (initStatus != BellbirdNativeBridge.STATUS_OK) {
            return Result.failure(IllegalStateException("Bellbird init failed with status=$initStatus"))
        }

        val normalizedVoiceId = if (CompanionVoiceHelper.isBellbirdVoice(voiceId)) {
            CompanionVoiceHelper.extractBellbirdVoiceId(voiceId)
        } else {
            voiceId.trim().ifBlank { CompanionVoiceHelper.DEFAULT_BELLBIRD_VOICE_ID }
        }

        val cancelToken = BellbirdNativeBridge.nativeCancelTokenNew()
        activeCancelToken.set(cancelToken)
        var streamHandle = 0L
        var totalBytes = 0
        return try {
            streamHandle = BellbirdNativeBridge.nativeSynthesizeStream(
                text = text,
                voiceId = normalizedVoiceId,
                speechRate = speechRate.coerceIn(0.7f, 1.5f),
                cancelTokenPtr = cancelToken
            )
            if (streamHandle == 0L) {
                return Result.failure(IllegalStateException("Bellbird synthesis returned null stream handle"))
            }

            val directBuf = ByteBuffer.allocateDirect(PCM_BUFFER_BYTES)
            val metaPair = IntArray(2)
            val scratch = ByteArray(PCM_BUFFER_BYTES)
            while (true) {
                directBuf.clear()
                metaPair[0] = 0
                metaPair[1] = 0
                val status = BellbirdNativeBridge.nativeReadPcmInto(streamHandle, directBuf, metaPair)
                if (status == BellbirdNativeBridge.STATUS_ERR_CANCELLED) {
                    return Result.failure(IllegalStateException("Bellbird synthesis cancelled"))
                }
                if (status != BellbirdNativeBridge.STATUS_OK) {
                    return Result.failure(IllegalStateException("Bellbird PCM read failed with status=$status"))
                }
                val bytesWritten = metaPair[0].coerceIn(0, PCM_BUFFER_BYTES)
                val isFinal = metaPair[1] != 0
                if (bytesWritten > 0) {
                    directBuf.position(0)
                    directBuf.limit(bytesWritten)
                    directBuf.get(scratch, 0, bytesWritten)
                    onPcmChunk(scratch, bytesWritten)
                    totalBytes += bytesWritten
                }
                if (isFinal) break
            }
            Result.success(totalBytes)
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            if (streamHandle != 0L) {
                runCatching { BellbirdNativeBridge.nativeStreamFree(streamHandle) }
            }
            activeCancelToken.compareAndSet(cancelToken, 0L)
            if (cancelToken != 0L) {
                runCatching { BellbirdNativeBridge.nativeCancelTokenFree(cancelToken) }
            }
        }
    }

    override fun cancelActive() {
        val token = activeCancelToken.get()
        if (token != 0L && BellbirdNativeBridge.isLibraryLoaded) {
            runCatching { BellbirdNativeBridge.nativeCancel(token) }
        }
    }

    override fun notifyThermalStatus(level: Int) {
        if (BellbirdNativeBridge.isLibraryLoaded) {
            runCatching { BellbirdNativeBridge.nativeNotifyThermalStatus(level.coerceIn(0, 4)) }
        }
    }

    companion object {
        const val ENGINE_ID = "bellbird-ming-3.0-litert"
        const val SAMPLE_RATE_HZ = 24_000
        const val MODELS_DIR_NAME = "bellbird_models"
        const val CACHE_DIR_NAME = "bellbird_cache"
        private const val PCM_BUFFER_BYTES = 8192
    }
}
