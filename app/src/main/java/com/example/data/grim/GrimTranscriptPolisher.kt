package com.example.data.grim

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.core.content.ContextCompat
import java.util.Locale

// V2-08 (georgernstgraf/polished-recognition MIT clean-room pattern):
// Zero-telemetry deterministic transcript polisher + offline-preferred Android
// SpeechRecognizer push-to-talk bridge. Strictly HITL: polished text lands in
// the editable draft field and never auto-submits or auto-writes memory.

internal object GrimTranscriptPolisher {
    private val whitespaceRegex = Regex("""\s+""")
    private val leadingFillerRegex = Regex("""^(?:(?:um+|uh+|erm|ah)\b[,.\s]*)+""", RegexOption.IGNORE_CASE)
    private val duplicateWordRegex = Regex("""\b([a-zA-Z]{2,})\s+\1\b""", RegexOption.IGNORE_CASE)
    private val spokenDecimalRegex = Regex("""\b(\d+)\s+point\s+(\d+)\b""", RegexOption.IGNORE_CASE)
    private val spokenPercentRegex = Regex("""\b(fees?|payout|premium)\s+(\d+(?:\.\d+)?)\s+percent\b""", RegexOption.IGNORE_CASE)
    private val spokenDollarsRegex = Regex("""\b(\d+(?:\.\d+)?)\s+dollars?\b""", RegexOption.IGNORE_CASE)

    private val karatWords: List<Pair<Regex, String>> = listOf(
        Regex("""\btwenty[\s-]*four\s+karats?\b""", RegexOption.IGNORE_CASE) to "24k",
        Regex("""\btwenty[\s-]*two\s+karats?\b""", RegexOption.IGNORE_CASE) to "22k",
        Regex("""\beighteen\s+karats?\b""", RegexOption.IGNORE_CASE) to "18k",
        Regex("""\bfourteen\s+karats?\b""", RegexOption.IGNORE_CASE) to "14k",
        Regex("""\bten\s+karats?\b""", RegexOption.IGNORE_CASE) to "10k",
        Regex("""(?:^|\s)(?:point\s+)?nine\s+two\s+five\b""", RegexOption.IGNORE_CASE) to " .925",
    )

    fun polish(rawTranscript: String): String {
        var text = rawTranscript.trim().replace(whitespaceRegex, " ")
        if (text.isEmpty()) return ""
        text = leadingFillerRegex.replace(text, "").trim()
        // Collapse repeated stutter words across adjacent pairs (up to 2 passes for triple stutters).
        repeat(2) {
            text = duplicateWordRegex.replace(text, "$1")
        }
        for ((pattern, replacement) in karatWords) {
            text = pattern.replace(text, replacement)
        }
        text = spokenDecimalRegex.replace(text, "$1.$2")
        text = spokenPercentRegex.replace(text) { m -> "${m.groupValues[1]} ${m.groupValues[2]}%" }
        text = spokenDollarsRegex.replace(text) { m -> "\$${m.groupValues[1]}" }
        return text.replace(whitespaceRegex, " ").trim()
    }
}

internal interface GrimVoiceDictationBridge {
    val isAvailable: Boolean
    fun startListening(onTranscript: (String) -> Unit, onError: (String) -> Unit)
    fun stopListening()
}

internal class AndroidOfflineVoiceDictationBridge(context: Context) : GrimVoiceDictationBridge {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var activeErrorCb: ((String) -> Unit)? = null

    private val watchdogRunnable = Runnable {
        val cb = activeErrorCb
        stopListening()
        cb?.invoke("Voice input timed out. Tap Voice to try again.")
    }

    override val isAvailable: Boolean
        get() = runCatching { SpeechRecognizer.isRecognitionAvailable(appContext) }.getOrDefault(false)

    override fun startListening(onTranscript: (String) -> Unit, onError: (String) -> Unit) {
        val hasMic = ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasMic) {
            onError("Grant microphone permission to use offline voice input.")
            return
        }
        if (!isAvailable) {
            onError("Offline speech recognition is unavailable on this device.")
            return
        }
        stopListening()
        activeErrorCb = onError
        try {
            val sr = SpeechRecognizer.createSpeechRecognizer(appContext)
            recognizer = sr
            sr.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) = Unit
                override fun onBeginningOfSpeech() = Unit
                override fun onRmsChanged(rmsdB: Float) = Unit
                override fun onBufferReceived(buffer: ByteArray?) = Unit
                override fun onEndOfSpeech() {
                    mainHandler.removeCallbacks(watchdogRunnable)
                }

                override fun onError(error: Int) {
                    stopListening()
                    onError("Voice recognition did not catch speech (code $error).")
                }

                override fun onResults(results: Bundle?) {
                    val raw = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull().orEmpty()
                    stopListening()
                    val polished = GrimTranscriptPolisher.polish(raw)
                    if (polished.isEmpty()) {
                        onError("No speech detected.")
                    } else {
                        onTranscript(polished)
                    }
                }

                override fun onPartialResults(partialResults: Bundle?) = Unit
                override fun onEvent(eventType: Int, params: Bundle?) = Unit
            })
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault())
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            }
            sr.startListening(intent)
            mainHandler.postDelayed(watchdogRunnable, WATCHDOG_TIMEOUT_MS)
        } catch (_: Exception) {
            stopListening()
            onError("Could not start offline voice input.")
        }
    }

    override fun stopListening() {
        mainHandler.removeCallbacks(watchdogRunnable)
        activeErrorCb = null
        try {
            recognizer?.stopListening()
            recognizer?.cancel()
            recognizer?.destroy()
        } catch (_: Exception) {
        }
        recognizer = null
    }

    companion object {
        private const val WATCHDOG_TIMEOUT_MS = 12_000L
    }
}
