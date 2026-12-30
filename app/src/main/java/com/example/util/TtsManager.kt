package com.example.util

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.util.Log
import com.example.data.model.CompanionVoiceHelper
import com.example.data.model.geminiVoiceCatalog
import com.example.data.tts.BellbirdMingTtsEngine
import com.example.data.tts.LocalTtsBackend
import com.example.data.tts.TtsRouteTarget
import com.example.data.tts.TtsRoutingPolicy
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.GenerativeBackend
import com.google.firebase.ai.type.InlineDataPart
import com.google.firebase.ai.type.PublicPreviewAPI
import com.google.firebase.ai.type.ResponseModality
import com.google.firebase.ai.type.SpeechConfig
import com.google.firebase.ai.type.generationConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.util.Locale
import kotlin.math.max
import com.google.firebase.ai.type.Voice as GeminiSpeechVoice

private const val TAG = "TtsManager"
private const val GEMINI_TTS_MODEL = "gemini-3.1-flash-tts-preview"
private const val GEMINI_SAMPLE_RATE_HZ = 24000

data class TtsVoiceOption(
    val name: String,
    val displayName: String,
    val localeTag: String,
    val isNetworkRequired: Boolean,
    val qualityLabel: String
)

sealed interface VoicePlaybackUiState {
    data object Idle : VoicePlaybackUiState
    data class Synthesizing(val voiceLabel: String) : VoicePlaybackUiState
    data class Speaking(val voiceLabel: String, val isNeuralGemini: Boolean) : VoicePlaybackUiState
    data class Error(val message: String) : VoicePlaybackUiState
}

class TtsManager(
    context: Context,
    private val bellbirdEngine: LocalTtsBackend = BellbirdMingTtsEngine(context.applicationContext),
    cloudGeminiOptIn: Boolean = false
) : TextToSpeech.OnInitListener {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var activePlaybackJob: Job? = null
    private var activeAudioTrack: AudioTrack? = null
    private val geminiModelCache = mutableMapOf<String, GenerativeModel>()

    private var tts: TextToSpeech? = try {
        TextToSpeech(context.applicationContext, this)
    } catch (e: Throwable) {
        Log.w(TAG, "TextToSpeech init unavailable: ${e::class.simpleName}")
        null
    }

    private var isSystemTtsInitialized = false
    private var allowCloudGeminiTts: Boolean = cloudGeminiOptIn
    private var activeVoiceName: String = CompanionVoiceHelper.DEFAULT_OFFLINE_VOICE_KEY
    private var activePitch: Float = 1.0f
    private var activeSpeed: Float = 0.95f
    private var activeArchetypeNote: String = "Candid, reflective companion"

    private val _availableVoices = MutableStateFlow<List<TtsVoiceOption>>(emptyList())
    val availableVoices: StateFlow<List<TtsVoiceOption>> = _availableVoices.asStateFlow()

    private val _isSpeaking = MutableStateFlow(false)
    val isSpeaking: StateFlow<Boolean> = _isSpeaking.asStateFlow()

    private val _isSynthesizing = MutableStateFlow(false)
    val isSynthesizing: StateFlow<Boolean> = _isSynthesizing.asStateFlow()

    private val _voiceUiState = MutableStateFlow<VoicePlaybackUiState>(VoicePlaybackUiState.Idle)
    val voiceUiState: StateFlow<VoicePlaybackUiState> = _voiceUiState.asStateFlow()

    private val _voiceError = MutableStateFlow<String?>(null)
    val voiceError: StateFlow<String?> = _voiceError.asStateFlow()

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            val result = tts?.setLanguage(Locale.US)
            if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
                Log.w(TAG, "System TTS US English not supported")
            } else {
                isSystemTtsInitialized = true
                tts?.setSpeechRate(activeSpeed)
                tts?.setPitch(activePitch)
                installUtteranceListener()
                refreshAvailableVoices()
                if (!CompanionVoiceHelper.isGeminiVoice(activeVoiceName) &&
                    !CompanionVoiceHelper.isBellbirdVoice(activeVoiceName) &&
                    activeVoiceName.isNotBlank()
                ) {
                    applySystemVoiceSelection(activeVoiceName)
                }
            }
        } else {
            Log.w(TAG, "System TTS initialization returned status=$status")
        }
    }

    private fun installUtteranceListener() {
        try {
            tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {
                    _isSpeaking.value = true
                    _isSynthesizing.value = false
                    _voiceUiState.value = VoicePlaybackUiState.Speaking(
                        voiceLabel = CompanionVoiceHelper.displayVoiceLabel(activeVoiceName),
                        isNeuralGemini = false
                    )
                }

                override fun onDone(utteranceId: String?) {
                    _isSpeaking.value = false
                    _isSynthesizing.value = false
                    if (_voiceUiState.value is VoicePlaybackUiState.Speaking) {
                        _voiceUiState.value = VoicePlaybackUiState.Idle
                    }
                }

                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {
                    _isSpeaking.value = false
                    _isSynthesizing.value = false
                }

                override fun onError(utteranceId: String?, errorCode: Int) {
                    _isSpeaking.value = false
                    _isSynthesizing.value = false
                }
            })
        } catch (_: Throwable) {
        }
    }

    fun refreshAvailableVoices() {
        if (!isSystemTtsInitialized) return
        try {
            val engineVoices = tts?.voices.orEmpty()
            val defaultLang = Locale.getDefault().language
            val options = engineVoices
                .filter { it.locale != null }
                .sortedWith(
                    compareByDescending<Voice> { it.locale.language == defaultLang }
                        .thenByDescending { !it.isNetworkConnectionRequired }
                        .thenByDescending { it.quality }
                        .thenBy { it.name }
                )
                .distinctBy { it.name }
                .take(24)
                .mapIndexed { index, voice ->
                    val langDisplay = voice.locale.displayName.ifBlank { voice.locale.toLanguageTag() }
                    val quality = when {
                        voice.quality >= Voice.QUALITY_VERY_HIGH -> "HD"
                        voice.quality >= Voice.QUALITY_HIGH -> "High"
                        voice.quality >= Voice.QUALITY_NORMAL -> "Standard"
                        else -> "Compact"
                    }
                    val cleanShortName = voice.name
                        .substringAfterLast("#")
                        .replace("-local", "")
                        .replace("-network", "")
                        .take(18)
                    TtsVoiceOption(
                        name = voice.name,
                        displayName = "Voice ${index + 1} • $langDisplay ($cleanShortName)",
                        localeTag = voice.locale.toLanguageTag(),
                        isNetworkRequired = voice.isNetworkConnectionRequired,
                        qualityLabel = quality
                    )
                }
            _availableVoices.value = options
        } catch (e: Throwable) {
            Log.w(TAG, "Could not enumerate system TTS voices: ${e.message}")
        }
    }

    fun clearError() {
        _voiceError.value = null
        if (_voiceUiState.value is VoicePlaybackUiState.Error) {
            _voiceUiState.value = VoicePlaybackUiState.Idle
        }
    }

    fun setCloudGeminiOptIn(enabled: Boolean) {
        allowCloudGeminiTts = enabled
    }

    fun isCloudGeminiOptInEnabled(): Boolean = allowCloudGeminiTts

    fun isBellbirdPackReady(): Boolean = bellbirdEngine.isPackReady()

    fun applyVoiceConfig(
        voiceName: String,
        pitch: Float,
        speed: Float,
        archetypeNote: String = activeArchetypeNote
    ) {
        activeVoiceName = voiceName
        activePitch = pitch.coerceIn(0.6f, 1.5f)
        activeSpeed = speed.coerceIn(0.7f, 1.5f)
        activeArchetypeNote = archetypeNote.ifBlank { "Candid, reflective companion" }
        if (isSystemTtsInitialized) {
            tts?.setPitch(activePitch)
            tts?.setSpeechRate(activeSpeed)
            if (!CompanionVoiceHelper.isGeminiVoice(voiceName) &&
                !CompanionVoiceHelper.isBellbirdVoice(voiceName)
            ) {
                applySystemVoiceSelection(voiceName)
            }
        }
    }

    private fun applySystemVoiceSelection(voiceName: String) {
        try {
            if (voiceName.isBlank()) {
                tts?.setLanguage(Locale.US)
                return
            }
            val match = tts?.voices?.firstOrNull { it.name == voiceName }
            if (match != null) {
                tts?.voice = match
            }
        } catch (e: Throwable) {
            Log.w(TAG, "Failed to apply system voice: ${e::class.simpleName}")
        }
    }

    fun speak(text: String) {
        speakWithConfig(text, activeVoiceName, activePitch, activeSpeed)
    }

    fun speakWithConfig(text: String, voiceName: String, pitch: Float, speed: Float) {
        if (text.isBlank()) return
        stop()
        clearError()

        val clampedPitch = pitch.coerceIn(0.6f, 1.5f)
        val clampedSpeed = speed.coerceIn(0.7f, 1.5f)

        val decision = TtsRoutingPolicy.resolve(
            requestedVoiceKey = voiceName,
            allowCloudGeminiTts = allowCloudGeminiTts,
            bellbirdPackReady = bellbirdEngine.isPackReady()
        )
        when (decision.target) {
            TtsRouteTarget.BELLBIRD_MING_NPU -> {
                speakWithBellbirdOfflineVoice(text, decision.effectiveVoiceKey, clampedPitch, clampedSpeed)
            }

            TtsRouteTarget.SYSTEM_LOCAL_TTS -> {
                speakWithSystemTts(text, decision.effectiveVoiceKey, clampedPitch, clampedSpeed)
            }

            TtsRouteTarget.CLOUD_GEMINI_OPT_IN -> {
                speakWithGeminiNeuralVoice(text, decision.effectiveVoiceKey, clampedPitch, clampedSpeed)
            }
        }
    }

    fun speakWithSystemFallback(text: String, pitch: Float = activePitch, speed: Float = activeSpeed) {
        if (text.isBlank()) return
        stop()
        clearError()
        speakWithSystemTts(text, "", pitch.coerceIn(0.6f, 1.5f), speed.coerceIn(0.7f, 1.5f))
    }

    private fun speakWithBellbirdOfflineVoice(
        text: String,
        voiceKey: String,
        pitch: Float,
        speed: Float
    ) {
        val voiceLabel = CompanionVoiceHelper.displayVoiceLabel(voiceKey)
        activePlaybackJob = scope.launch {
            var track: AudioTrack? = null
            var receivedAudio = false
            var shouldFallbackToSystem = false
            try {
                _isSynthesizing.value = true
                _isSpeaking.value = true
                _voiceUiState.value = VoicePlaybackUiState.Synthesizing(voiceLabel)

                val result = bellbirdEngine.synthesizeStream(
                    text = text,
                    voiceId = voiceKey,
                    speechRate = speed
                ) { chunk, length ->
                    if (!isActive || length <= 0) return@synthesizeStream
                    if (!receivedAudio) {
                        receivedAudio = true
                        _isSynthesizing.value = false
                        _voiceUiState.value = VoicePlaybackUiState.Speaking(
                            voiceLabel = voiceLabel,
                            isNeuralGemini = false
                        )
                        track = createStreamingAudioTrack()
                        activeAudioTrack = track
                        track?.play()
                    }
                    val slice = if (length == chunk.size) chunk else chunk.copyOf(length)
                    writePcmToTrack(track, slice)
                }

                if (result.isFailure || !receivedAudio) {
                    val reason = result.exceptionOrNull()?.javaClass?.simpleName ?: "EmptyAudio"
                    Log.w(TAG, "Bellbird offline TTS unavailable ($reason); falling back to system TTS")
                    shouldFallbackToSystem = isActive
                } else {
                    _voiceUiState.value = VoicePlaybackUiState.Idle
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Bellbird offline TTS failed (${e::class.simpleName}); falling back to system TTS")
                shouldFallbackToSystem = isActive
            } finally {
                try {
                    track?.stop()
                    track?.release()
                } catch (_: Throwable) {
                }
                if (activeAudioTrack === track) {
                    activeAudioTrack = null
                }
                _isSynthesizing.value = false
                _isSpeaking.value = false
                if (!shouldFallbackToSystem &&
                    (_voiceUiState.value is VoicePlaybackUiState.Speaking ||
                        _voiceUiState.value is VoicePlaybackUiState.Synthesizing)
                ) {
                    _voiceUiState.value = VoicePlaybackUiState.Idle
                }
            }
            if (shouldFallbackToSystem && isActive) {
                speakWithSystemTts(text, "", pitch, speed)
            }
        }
    }

    @OptIn(PublicPreviewAPI::class)
    private fun getOrCreateGeminiTtsModel(voiceId: String): GenerativeModel {
        return synchronized(geminiModelCache) {
            geminiModelCache.getOrPut(voiceId) {
                val config = generationConfig {
                    responseModalities = listOf(ResponseModality.AUDIO)
                    speechConfig = SpeechConfig(
                        voice = GeminiSpeechVoice(voiceId),
                        languageCode = "en-US"
                    )
                }
                Firebase.ai(backend = GenerativeBackend.googleAI()).generativeModel(
                    modelName = GEMINI_TTS_MODEL,
                    generationConfig = config
                )
            }
        }
    }

    private fun speakWithGeminiNeuralVoice(
        text: String,
        voiceKey: String,
        pitch: Float,
        speed: Float
    ) {
        val voiceId = CompanionVoiceHelper.extractGeminiVoiceId(voiceKey)
        val voiceMeta = geminiVoiceCatalog.firstOrNull { it.voiceId.equals(voiceId, ignoreCase = true) }
        val voiceLabel = "Gemini • $voiceId"

        activePlaybackJob = scope.launch {
            var track: AudioTrack? = null
            var receivedAudio = false
            try {
                _isSynthesizing.value = true
                _isSpeaking.value = true
                _voiceUiState.value = VoicePlaybackUiState.Synthesizing(voiceLabel)

                val model = getOrCreateGeminiTtsModel(voiceId)
                val directedPrompt = buildGeminiAudioDirectorPrompt(
                    transcript = text,
                    voiceStyle = voiceMeta?.timbre ?: "natural expressive",
                    archetype = activeArchetypeNote,
                    pitch = pitch,
                    speed = speed
                )

                withTimeout(45_000L) {
                    model.generateContentStream(directedPrompt).collect { chunk ->
                        if (!isActive) return@collect
                        val parts = chunk.candidates.firstOrNull()?.content?.parts.orEmpty()
                        for (part in parts) {
                            if (part is InlineDataPart && part.mimeType.startsWith("audio")) {
                                val pcmData = part.inlineData
                                if (pcmData.isNotEmpty()) {
                                    if (!receivedAudio) {
                                        receivedAudio = true
                                        _isSynthesizing.value = false
                                        _voiceUiState.value = VoicePlaybackUiState.Speaking(
                                            voiceLabel = voiceLabel,
                                            isNeuralGemini = true
                                        )
                                        track = createStreamingAudioTrack()
                                        activeAudioTrack = track
                                        track?.play()
                                    }
                                    writePcmToTrack(track, pcmData)
                                }
                            }
                        }
                    }
                }

                if (!receivedAudio) {
                    val msg = "Gemini Neural Voice returned an empty audio stream."
                    Log.e(TAG, msg)
                    _voiceError.value = msg
                    _voiceUiState.value = VoicePlaybackUiState.Error(msg)
                } else {
                    _voiceUiState.value = VoicePlaybackUiState.Idle
                }
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "Gemini neural speech synthesis timed out", e)
                val msg = "Gemini neural voice timed out. Check connection or try System TTS."
                _voiceError.value = msg
                _voiceUiState.value = VoicePlaybackUiState.Error(msg)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Gemini neural voice synthesis failed", e)
                val msg = e.localizedMessage ?: "Gemini neural voice playback failed."
                _voiceError.value = msg
                _voiceUiState.value = VoicePlaybackUiState.Error(msg)
            } finally {
                withContext(Dispatchers.IO) {
                    try {
                        track?.stop()
                        track?.release()
                    } catch (_: Throwable) {
                    }
                    if (activeAudioTrack === track) {
                        activeAudioTrack = null
                    }
                    _isSynthesizing.value = false
                    _isSpeaking.value = false
                    if (_voiceUiState.value is VoicePlaybackUiState.Speaking ||
                        _voiceUiState.value is VoicePlaybackUiState.Synthesizing
                    ) {
                        _voiceUiState.value = VoicePlaybackUiState.Idle
                    }
                }
            }
        }
    }

    private fun buildGeminiAudioDirectorPrompt(
        transcript: String,
        voiceStyle: String,
        archetype: String,
        pitch: Float,
        speed: Float
    ): String {
        val paceDirective = when {
            speed >= 1.15f -> "Speak at a brisk, crisp, high-momentum pace"
            speed <= 0.85f -> "Speak slowly, deliberately, and reflectively with thoughtful pauses"
            else -> "Speak at a natural conversational pace"
        }
        val toneDirective = when {
            pitch <= 0.85f -> "with deeper chest resonance and grounded authority"
            pitch >= 1.12f -> "with lighter, expressive inflection and dynamic energy"
            else -> "with warm, realistic human intimacy and natural micro-pauses"
        }
        val cleanTranscript = transcript.trim().take(1200)
        return """
            [Audio Profile: $archetype — $voiceStyle voice]
            [Scene: Intimate, high-clarity studio conversation directly with a close confidant]
            [Director's Notes: $paceDirective, $toneDirective. Sound genuinely human, natural, and unhurried.]

            $cleanTranscript
        """.trimIndent()
    }

    private fun createStreamingAudioTrack(): AudioTrack {
        val minBuf = AudioTrack.getMinBufferSize(
            GEMINI_SAMPLE_RATE_HZ,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        val bufferSize = max(minBuf, GEMINI_SAMPLE_RATE_HZ * 2 / 4)
        return AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(GEMINI_SAMPLE_RATE_HZ)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(bufferSize)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
    }

    private fun writePcmToTrack(track: AudioTrack?, pcm: ByteArray) {
        if (track == null || pcm.isEmpty()) return
        var offset = 0
        while (offset < pcm.size) {
            val written = track.write(pcm, offset, pcm.size - offset)
            if (written <= 0) break
            offset += written
        }
    }

    private fun speakWithSystemTts(text: String, voiceName: String, pitch: Float, speed: Float) {
        if (isSystemTtsInitialized) {
            tts?.stop()
            tts?.setPitch(pitch)
            tts?.setSpeechRate(speed)
            applySystemVoiceSelection(voiceName)
            _isSpeaking.value = true
            _voiceUiState.value = VoicePlaybackUiState.Speaking(
                voiceLabel = CompanionVoiceHelper.displayVoiceLabel(voiceName),
                isNeuralGemini = false
            )
            val code = tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "PersonaTTS_${System.currentTimeMillis()}")
            if (code == TextToSpeech.ERROR) {
                _isSpeaking.value = false
                _voiceUiState.value = VoicePlaybackUiState.Error("System TTS failed to speak.")
            }
        } else {
            val msg = "Device System TTS is not initialized on this device."
            _voiceError.value = msg
            _voiceUiState.value = VoicePlaybackUiState.Error(msg)
        }
    }

    fun stop() {
        activePlaybackJob?.cancel()
        activePlaybackJob = null
        bellbirdEngine.cancelActive()
        try {
            activeAudioTrack?.pause()
            activeAudioTrack?.flush()
            activeAudioTrack?.stop()
            activeAudioTrack?.release()
        } catch (_: Throwable) {
        }
        activeAudioTrack = null
        try {
            tts?.stop()
        } catch (_: Throwable) {
        }
        _isSynthesizing.value = false
        _isSpeaking.value = false
        if (_voiceUiState.value !is VoicePlaybackUiState.Error) {
            _voiceUiState.value = VoicePlaybackUiState.Idle
        }
    }

    fun shutdown() {
        stop()
        scope.cancel()
        try {
            tts?.shutdown()
        } catch (_: Throwable) {
        }
    }
}
