/*
 * Copyright 2026 Alterego Contributors
 * Licensed under the Apache License, Version 2.0 (the "License");
 */
package com.example.data.tts

import com.example.data.model.CompanionVoiceHelper

data class LocalTtsVoice(
    val voiceId: String,
    val displayName: String,
    val languageTag: String
)

interface LocalTtsBackend {
    val engineId: String
    val sampleRateHz: Int

    fun isPackReady(): Boolean

    fun listVoices(): List<LocalTtsVoice>

    fun synthesizeStream(
        text: String,
        voiceId: String,
        speechRate: Float,
        onPcmChunk: (ByteArray, Int) -> Unit
    ): Result<Int>

    fun cancelActive()

    fun notifyThermalStatus(level: Int)
}

enum class TtsRouteTarget {
    BELLBIRD_MING_NPU,
    SYSTEM_LOCAL_TTS,
    CLOUD_GEMINI_OPT_IN
}

data class TtsRouteDecision(
    val target: TtsRouteTarget,
    val effectiveVoiceKey: String,
    val reason: String
)

/**
 * Enforces Decision 3: offline local TTS is the default zero-cloud voice path.
 * Cloud Gemini TTS is never invoked unless explicitly opted in.
 */
object TtsRoutingPolicy {
    fun resolve(
        requestedVoiceKey: String,
        allowCloudGeminiTts: Boolean,
        bellbirdPackReady: Boolean
    ): TtsRouteDecision {
        return when {
            CompanionVoiceHelper.isGeminiVoice(requestedVoiceKey) -> {
                when {
                    allowCloudGeminiTts -> TtsRouteDecision(
                        target = TtsRouteTarget.CLOUD_GEMINI_OPT_IN,
                        effectiveVoiceKey = requestedVoiceKey,
                        reason = "Cloud Gemini TTS explicitly opted in"
                    )

                    bellbirdPackReady -> TtsRouteDecision(
                        target = TtsRouteTarget.BELLBIRD_MING_NPU,
                        effectiveVoiceKey = CompanionVoiceHelper.DEFAULT_OFFLINE_VOICE_KEY,
                        reason = "Cloud Gemini TTS disabled; routed to Bellbird Ming 3.0 offline pack"
                    )

                    else -> TtsRouteDecision(
                        target = TtsRouteTarget.SYSTEM_LOCAL_TTS,
                        effectiveVoiceKey = "",
                        reason = "Cloud Gemini TTS disabled and Bellbird pack not staged; using system local TTS"
                    )
                }
            }

            CompanionVoiceHelper.isBellbirdVoice(requestedVoiceKey) || requestedVoiceKey.isBlank() -> {
                if (bellbirdPackReady) {
                    val key = if (requestedVoiceKey.isBlank()) {
                        CompanionVoiceHelper.DEFAULT_OFFLINE_VOICE_KEY
                    } else {
                        requestedVoiceKey
                    }
                    TtsRouteDecision(
                        target = TtsRouteTarget.BELLBIRD_MING_NPU,
                        effectiveVoiceKey = key,
                        reason = "Using staged Bellbird Ming 3.0 offline pack"
                    )
                } else {
                    TtsRouteDecision(
                        target = TtsRouteTarget.SYSTEM_LOCAL_TTS,
                        effectiveVoiceKey = "",
                        reason = "Bellbird offline pack not staged; using system local TTS fallback"
                    )
                }
            }

            else -> TtsRouteDecision(
                target = TtsRouteTarget.SYSTEM_LOCAL_TTS,
                effectiveVoiceKey = requestedVoiceKey,
                reason = "Using selected local system TTS voice"
            )
        }
    }
}
