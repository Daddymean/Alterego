package com.example.data.grim

import android.os.Build
import androidx.annotation.RequiresApi
import com.google.mlkit.genai.common.DownloadStatus
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.prompt.Generation
import com.google.mlkit.genai.prompt.TextPart
import com.google.mlkit.genai.prompt.generateContentRequest

internal enum class GrimModelStatus(val label: String) {
    CHECKING("Checking the on-device model…"),
    READY("Ready. Replies are generated on this device."),
    DOWNLOADABLE("Download Gemini Nano once to enable offline replies."),
    DOWNLOADING("The model is downloading. Check again when it finishes."),
    UNAVAILABLE("Gemini Nano is not available yet. Check Android and AICore updates, then try again.")
}

// Exact commands never enter model context or persisted chat.
internal enum class GrimCommand(val command: String) {
    HELP("/help"), PRIVACY("/privacy"), COUNT("/count"), STATS("/stats"), RESET("/stats reset");

    fun result(savedTurns: Int): String = when (this) {
        RESET -> {
            GrimPerformance.session.reset()
            GrimTrafficWindow.session.reset()
            "Timing and app traffic window reset. Chat and memories are unchanged."
        }
        STATS -> GrimPerformance.session.report() + "\n" + GrimTrafficWindow.session.report()
        HELP -> "/remember topic = fact • /memory lists notes • /memory off or on • /correct topic = fact • /forget topic • /review revises the last answer • /calc 120 - 18 - 12 • /bid sell=120 premium=25 • /stats shows cost • /stats reset • /privacy • /count"
        PRIVACY -> "Recent chat is used. /memory off pauses note retrieval. Attached topic names stay in chat until cleared. Memory and chat are encrypted on this device with the Android Keystore and stay separate from each other and from the journal. A recovery archive is written only to a destination you choose. No cloud upload or cloud fallback. Up to $GRIM_HISTORY_LIMIT exchanges stay on this device."
        COUNT -> "$savedTurns of $GRIM_HISTORY_LIMIT exchanges saved on this device."
    }

    companion object {
        fun parse(input: String): GrimCommand? {
            val value = input.trim()
            if (!value.startsWith('/')) return null
            return entries.firstOrNull { it.command.equals(value, ignoreCase = true) }
        }
    }
}

internal interface GrimEngine : AutoCloseable {
    suspend fun status(): GrimModelStatus
    suspend fun download()
    suspend fun reply(history: List<GrimExchange>, message: String, memory: String): String
    override fun close() {}
}

internal fun createGrimEngine(): GrimEngine =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) NanoGrimEngine() else UnavailableGrimEngine

private object UnavailableGrimEngine : GrimEngine {
    override suspend fun status() = GrimModelStatus.UNAVAILABLE
    override suspend fun download() = Unit
    override suspend fun reply(history: List<GrimExchange>, message: String, memory: String): String =
        error("On-device model unavailable")
}

@RequiresApi(Build.VERSION_CODES.O)
private class NanoGrimEngine : GrimEngine {
    private val client = lazy { Generation.getClient() }

    override suspend fun status(): GrimModelStatus = when (client.value.checkStatus()) {
        FeatureStatus.AVAILABLE -> GrimModelStatus.READY
        FeatureStatus.DOWNLOADABLE -> GrimModelStatus.DOWNLOADABLE
        FeatureStatus.DOWNLOADING -> GrimModelStatus.DOWNLOADING
        else -> GrimModelStatus.UNAVAILABLE
    }

    override suspend fun download() {
        GrimTrafficWindow.session.downloadRequested()
        client.value.download().collect { update ->
            if (update is DownloadStatus.DownloadFailed) throw update.e
        }
    }

    private var budget: GrimBudget? = null

    private suspend fun infer(request: GrimRequest): String {
        val performance = GrimPerformance.session
        val allocation = performance.measure(GrimStep.BUDGET) {
            val policy = budget ?: GrimBudget(GrimCapabilities(client.value.getTokenLimit())) { text ->
                client.value.countTokens(generateContentRequest(TextPart(text)) {}).totalTokens
            }.also { budget = it }
            policy.allocate(request)
        }
        return performance.measure(request.step) {
            client.value.generateContent(generateContentRequest(TextPart(allocation.prompt)) {
                maxOutputTokens = allocation.outputTokens
            }).candidates.firstOrNull()?.text.orEmpty()
        }
    }

    override suspend fun reply(history: List<GrimExchange>, message: String, memory: String): String {
        if (message == "/review") return reviewGrimAnswer(history, memory, generate = ::infer)
        val plan = GrimPerformance.session.measure(GrimStep.PLAN) {
            GrimTurnPlanner.plan(message, history.isNotEmpty())
        }
        return generateGrimReply(history, message, plan, memory, generate = ::infer)
    }

    override fun close() {
        if (client.isInitialized()) client.value.close()
    }
}
