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

internal interface GrimEngine : AutoCloseable {
    suspend fun status(): GrimModelStatus
    suspend fun download()
    suspend fun reply(history: List<GrimExchange>, message: String): String
    override fun close() {}
}

internal fun createGrimEngine(): GrimEngine =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) NanoGrimEngine() else UnavailableGrimEngine

private object UnavailableGrimEngine : GrimEngine {
    override suspend fun status() = GrimModelStatus.UNAVAILABLE
    override suspend fun download() = Unit
    override suspend fun reply(history: List<GrimExchange>, message: String): String =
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

    override suspend fun reply(history: List<GrimExchange>, message: String): String {
        check(status() == GrimModelStatus.READY)
        val plan = GrimTurnPlanner.plan(message, history.isNotEmpty())
        val outputBudget = plan.maxOutputTokens
        return generateGrimReply(history, message, plan) { prompt ->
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
