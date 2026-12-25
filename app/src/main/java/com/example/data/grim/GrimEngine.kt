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
    HELP("/help"), PRIVACY("/privacy"), COUNT("/count"), STATS("/stats"), RESET("/stats reset"), AUDIT("/audit");

    fun result(savedTurns: Int): String = when (this) {
        RESET -> {
            GrimPerformance.session.reset()
            GrimTrafficWindow.session.reset()
            GrimNetworkAuditLog.session.resetWindow()
            "Timing and app traffic window reset. Chat and memories are unchanged."
        }
        STATS -> GrimPerformance.session.report() + "\n" + GrimTrafficWindow.session.report() + "\n" + GrimNetworkAuditLog.session.summaryLine()
        AUDIT -> GrimNetworkAuditLog.session.detailReport()
        HELP -> "/remember topic = fact • /memory [off|on|hygiene] • /correct topic = fact • /forget topic • /review • /calc • /bid • /melt • /comp • /convert • /draft • /margin • /timer • /manifest • /soul • /voice • /morning • /watch • /mesh • /mcp • /stats [reset] • /audit • /privacy • /count"
        PRIVACY -> "Recent chat is used. /memory off pauses note retrieval. Attached topic names stay in chat until cleared. Memory, chat, network audit, and field comps are encrypted on this device with the Android Keystore and stay separate from each other and from the journal. A recovery archive is written only to a destination you choose. No cloud upload or cloud fallback. Up to $GRIM_HISTORY_LIMIT exchanges stay on this device."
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

internal class GrimMeshRoutingEngine(
    private val localEngine: GrimEngine,
    private val meshRouter: GrimLanMeshRouter = GrimLanMeshRouter.session,
    private val auditLog: GrimNetworkAuditLog = GrimNetworkAuditLog.session,
) : GrimEngine {
    override suspend fun status(): GrimModelStatus {
        val local = localEngine.status()
        return if (local == GrimModelStatus.READY || meshRouter.isEnabled()) GrimModelStatus.READY else local
    }

    override suspend fun download() = localEngine.download()

    override suspend fun reply(history: List<GrimExchange>, message: String, memory: String): String {
        if (meshRouter.isEnabled() && message != "/review") {
            val meshReply = meshRouter.tryInfer(history, message, memory)
            if (meshReply != null) {
                auditLog.recordOfflineTurn()
                return meshReply
            }
        }
        return localEngine.reply(history, message, memory)
    }

    override fun close() = localEngine.close()
}

internal fun createGrimEngine(): GrimEngine {
    val base = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) NanoGrimEngine() else UnavailableGrimEngine
    return GrimMeshRoutingEngine(base)
}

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
        GrimNetworkAuditLog.session.record(GrimAuditKind.MODEL_DOWNLOAD_START, "aicore://gemini-nano")
        var totalBytes = 0L
        try {
            client.value.download().collect { update ->
                when (update) {
                    is DownloadStatus.DownloadProgress -> totalBytes = maxOf(totalBytes, update.totalBytesDownloaded)
                    is DownloadStatus.DownloadFailed -> throw update.e
                    else -> Unit
                }
            }
            GrimNetworkAuditLog.session.record(
                GrimAuditKind.MODEL_DOWNLOAD_COMPLETE,
                "aicore://gemini-nano",
                bytes = totalBytes
            )
        } catch (e: Exception) {
            GrimNetworkAuditLog.session.record(
                GrimAuditKind.MODEL_DOWNLOAD_FAILED,
                "aicore://gemini-nano",
                bytes = totalBytes,
                detail = e.javaClass.simpleName
            )
            throw e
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
        val result = if (message == "/review") {
            reviewGrimAnswer(
                history = history,
                memory = memory,
                checkpoints = GrimReviewCheckpointStore.session,
                generate = ::infer
            )
        } else {
            val plan = GrimPerformance.session.measure(GrimStep.PLAN) {
                GrimTurnPlanner.plan(message, history.isNotEmpty())
            }
            generateGrimReply(history, message, plan, memory, generate = ::infer)
        }
        GrimNetworkAuditLog.session.recordOfflineTurn()
        return result
    }

    override fun close() {
        if (client.isInitialized()) client.value.close()
    }
}
