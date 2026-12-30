/*
 * Copyright 2026 Alterego Contributors
 * Licensed under the Apache License, Version 2.0 (the "License");
 */
package com.example.data.tts

import android.media.AudioFormat
import android.speech.tts.SynthesisCallback
import android.speech.tts.SynthesisRequest
import android.speech.tts.TextToSpeech
import android.speech.tts.TextToSpeechService
import com.example.data.model.CompanionVoiceHelper
import java.util.Locale

/**
 * Offline-only Android TextToSpeechService backed by Bellbird Ming 3.0.
 * Never performs network or cloud Gemini calls.
 */
class AlteregoTextToSpeechService : TextToSpeechService() {

    private val engine: BellbirdMingTtsEngine by lazy {
        BellbirdMingTtsEngine(applicationContext)
    }

    override fun onIsLanguageAvailable(lang: String?, country: String?, variant: String?): Int {
        val iso3Lang = normalizeIso3(lang)
        if (iso3Lang != "eng") return TextToSpeech.LANG_NOT_SUPPORTED
        val iso3Country = normalizeIso3(country)
        return when {
            iso3Country == "USA" -> TextToSpeech.LANG_COUNTRY_AVAILABLE
            iso3Country.isEmpty() -> TextToSpeech.LANG_AVAILABLE
            else -> TextToSpeech.LANG_AVAILABLE
        }
    }

    override fun onGetLanguage(): Array<String> = arrayOf("eng", "USA", "")

    override fun onLoadLanguage(lang: String?, country: String?, variant: String?): Int {
        return onIsLanguageAvailable(lang, country, variant)
    }

    override fun onStop() {
        engine.cancelActive()
    }

    override fun onSynthesizeText(request: SynthesisRequest?, callback: SynthesisCallback?) {
        if (callback == null) return
        val text = request?.charSequenceText?.toString().orEmpty()
        if (text.isBlank()) {
            callback.done()
            return
        }
        val speechRate = ((request?.speechRate ?: 100) / 100f).coerceIn(0.7f, 1.5f)
        val requestedVoice = request?.voiceName?.takeIf { it.isNotBlank() }
            ?: CompanionVoiceHelper.DEFAULT_BELLBIRD_VOICE_ID

        if (!engine.isPackReady()) {
            callback.error(TextToSpeech.ERROR_NOT_INSTALLED_YET)
            return
        }

        var started = false
        var failedWrite = false
        val result = engine.synthesizeStream(
            text = text,
            voiceId = requestedVoice,
            speechRate = speechRate
        ) { chunk, length ->
            if (failedWrite || length <= 0) return@synthesizeStream
            if (!started) {
                val startRes = callback.start(
                    engine.sampleRateHz,
                    AudioFormat.ENCODING_PCM_16BIT,
                    1
                )
                if (startRes != TextToSpeech.SUCCESS) {
                    failedWrite = true
                    engine.cancelActive()
                    return@synthesizeStream
                }
                started = true
            }
            val maxChunk = callback.maxBufferSize.coerceAtLeast(1)
            var offset = 0
            while (offset < length) {
                val slice = (length - offset).coerceAtMost(maxChunk)
                val written = callback.audioAvailable(chunk, offset, slice)
                if (written != TextToSpeech.SUCCESS) {
                    failedWrite = true
                    engine.cancelActive()
                    return@synthesizeStream
                }
                offset += slice
            }
        }

        if (failedWrite) {
            callback.error(TextToSpeech.ERROR_OUTPUT)
            return
        }
        val bytes = result.getOrElse {
            callback.error(TextToSpeech.ERROR_NOT_INSTALLED_YET)
            return
        }
        if (bytes <= 0 || !started) {
            callback.error(TextToSpeech.ERROR_NOT_INSTALLED_YET)
            return
        }
        callback.done()
    }

    private fun normalizeIso3(code: String?): String {
        val raw = code?.trim().orEmpty()
        if (raw.isEmpty()) return ""
        return when (raw.lowercase(Locale.US)) {
            "en", "eng" -> "eng"
            "us", "usa" -> "USA"
            else -> raw
        }
    }
}
