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
    HELP("/help"), PRIVACY("/privacy"), COUNT("/count"), STATS("/stats");

    fun result(savedTurns: Int): String = when (this) {
        STATS -> GrimPerformance.session.report()
        HELP -> "/remember topic = fact • /memory • /correct topic = fact • /forget topic • /review revises the last answer • /stats shows cost • /privacy • /count"
        PRIVACY -> "Recent chat and matching saved topics are used. Memory is local, unencrypted and separate from chat. No journal access or cloud fallback. Up to $GRIM_HISTORY_LIMIT exchanges stay on this device."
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
        client.value.download().collect { update ->
            if (update is DownloadStatus.DownloadFailed) throw update.e
        }
    }

    override suspend fun reply(history: List<GrimExchange>, message: String, memory: String): String {
        if (message == "/review") return reviewGrimAnswer(history, memory) { prompt ->
            client.value.generateContent(prompt).candidates.firstOrNull()?.text.orEmpty()
        }
        val plan = GrimPerformance.session.measure(GrimStep.PLAN) {
            GrimTurnPlanner.plan(message, history.isNotEmpty())
        }
        val outputBudget = plan.maxOutputTokens
        return generateGrimReply(history, message, plan, memory) { prompt ->
            val response = if (outputBudget != null) {
                client.value.generateContent(generateContentRequest(TextPart(prompt)) {
                    maxOutputTokens = outputBudget
                })
            } else {
                client.value.generateContent(prompt)
            }
            response.candidates.firstOrNull()?.text.orEmpty()
        }
    }

    override fun close() {
        if (client.isInitialized()) client.value.close()
    }
}
