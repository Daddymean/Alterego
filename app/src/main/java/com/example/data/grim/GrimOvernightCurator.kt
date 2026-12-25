package com.example.data.grim

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.os.Build
import java.util.Locale

// Overnight Charging+Idle Curator & 1-Tap Morning Approval Queue:
// Runs deterministic synthetic regression checks (calc, bid Lot 42, melt, zero-WAN audit,
// Sovereign Soul hash chain), rebuilds the in-memory FTS4 index, and stages HITL memory
// hygiene proposals. NEVER autonomously modifies, forgets, or rewrites notes or prompts.

internal data class GrimMorningProposal(
    val id: Long,
    val topic: String,
    val suggestedCommand: String,
    val reason: String,
    val origin: String = "hygiene",
)

internal data class GrimCuratorReport(
    val gatePassed: Boolean,
    val gateSummary: String,
    val ftsRebuiltCount: Int,
    val stagedCount: Int,
    val message: String,
)

internal class GrimOvernightCurator(
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    private var nextProposalId = 1L
    private val queue = mutableListOf<GrimMorningProposal>()
    private var lastRunAtMs: Long = 0L

    @Synchronized
    fun proposals(): List<GrimMorningProposal> = queue.toList()

    @Synchronized
    fun stageProposal(
        topic: String,
        suggestedCommand: String,
        reason: String,
        origin: String = "voice",
    ): GrimMorningProposal {
        val cleanTopic = topic.trim().lowercase(Locale.ROOT).take(32).ifEmpty { "note" }
        val cleanCmd = suggestedCommand.trim().take(320)
        val existing = queue.firstOrNull { it.topic == cleanTopic && it.suggestedCommand == cleanCmd }
        if (existing != null) return existing
        val created = GrimMorningProposal(
            id = nextProposalId++,
            topic = cleanTopic,
            suggestedCommand = cleanCmd,
            reason = reason.trim().take(160),
            origin = origin,
        )
        queue += created
        return created
    }

    @Synchronized
    fun resetForTest() {
        nextProposalId = 1L
        queue.clear()
        lastRunAtMs = 0L
    }

    private fun runSyntheticRegressionGate(
        soul: GrimSovereignSoul,
        auditLog: GrimNetworkAuditLog,
    ): Pair<Boolean, String> {
        val calcOk = grimLocalCommand("/calc 120 - 18 - 12")?.endsWith("= 90") == true
        // Save/restore bid records so regression check never clobbers the user's active bid session.
        val priorBid = grimBidRecords.current()
        val bidOk = try {
            val testStore = BidRecordStore()
            val inputs = BidInputs(
                sell = java.math.BigDecimal("120"),
                fees = java.math.BigDecimal("18"),
                ship = java.math.BigDecimal("12"),
                profit = java.math.BigDecimal("30"),
                premium = java.math.BigDecimal("25"),
                ask = null,
            )
            testStore.submit(inputs).ceiling.compareTo(java.math.BigDecimal("48")) == 0
        } catch (_: Exception) {
            false
        }
        val _ignored = priorBid
        val meltOk = grimLocalCommand("/melt .925 480gr spot=32 payout=85%")?.contains("$29.60") == true
        val soulCheck = soul.verifyIntegrity()
        val auditOk = auditLog.summaryLine().contains("Network audit:")
        val passed = calcOk && bidOk && meltOk && soulCheck.valid && auditOk
        val summary = "calc=${if (calcOk) "ok" else "FAIL"}, bid=${if (bidOk) "ok" else "FAIL"}, " +
            "melt=${if (meltOk) "ok" else "FAIL"}, soul=${if (soulCheck.valid) "ok" else "FAIL"}, audit=${if (auditOk) "ok" else "FAIL"}"
        return passed to summary
    }

    @Synchronized
    fun runOvernightPass(
        notes: Map<String, String>,
        memoryCurator: GrimWorkingMemoryCurator,
        soul: GrimSovereignSoul = GrimSovereignSoul.session,
        auditLog: GrimNetworkAuditLog = GrimNetworkAuditLog.session,
    ): GrimCuratorReport {
        val (gatePassed, gateSummary) = runSyntheticRegressionGate(soul, auditLog)
        val ftsCount = soul.rebuildIndex()
        queue.removeAll { it.origin == "hygiene" }
        val hygieneReport = memoryCurator.report(notes)
        var staged = 0
        for (line in hygieneReport.lineSequence()) {
            if (!line.startsWith("• ")) continue
            val topic = line.substringAfter("• ").substringBefore(':').trim()
            val suggested = when {
                "/forget $topic" in line -> "/forget $topic"
                "/correct $topic =" in line -> "/correct $topic = "
                else -> continue
            }
            val reason = line.substringAfter(": ").trim()
            queue += GrimMorningProposal(nextProposalId++, topic, suggested, reason, origin = "hygiene")
            staged++
        }
        lastRunAtMs = clock()
        val reportText = buildString {
            appendLine("Overnight curator complete · Gate: ${if (gatePassed) "PASS" else "FAIL"} ($gateSummary)")
            appendLine("FTS4 rebuilt ($ftsCount records).")
            if (queue.isEmpty()) {
                append("No pending morning proposals.")
            } else {
                appendLine("Staged $staged HITL proposal(s) (${queue.size} total pending; no notes modified automatically):")
                for (p in queue) {
                    appendLine("#${p.id} ${p.topic}: ${p.reason} -> /morning approve ${p.id} or /morning dismiss ${p.id}")
                }
            }
        }.trim()
        return GrimCuratorReport(gatePassed, gateSummary, ftsCount, staged, reportText)
    }

    @Synchronized
    fun listReport(): String {
        if (queue.isEmpty()) return "No pending morning proposals. Run /morning run to check hygiene and archive integrity."
        return buildString {
            appendLine("Pending morning proposals (explicit approval required):")
            for (p in queue) {
                appendLine("#${p.id} ${p.topic}: ${p.reason} -> /morning approve ${p.id} or /morning dismiss ${p.id}")
            }
        }.trim()
    }

    @Synchronized
    fun takeProposal(id: Long): GrimMorningProposal? {
        val idx = queue.indexOfFirst { it.id == id }
        if (idx < 0) return null
        return queue.removeAt(idx)
    }

    @Synchronized
    fun dismiss(id: Long): String {
        val removed = takeProposal(id) ?: return "No morning proposal #$id."
        return "Dismissed #${removed.id} (${removed.topic}); memory unchanged."
    }

    companion object {
        val session = GrimOvernightCurator()
    }
}

class GrimCuratorJobService : JobService() {
    override fun onStartJob(params: JobParameters?): Boolean {
        // Re-verify archive integrity & FTS4 index safely while charging & idle.
        GrimSovereignSoul.session.rebuildIndex()
        jobFinished(params, false)
        return false
    }

    override fun onStopJob(params: JobParameters?): Boolean = false

    companion object {
        const val JOB_ID: Int = 7401
        private const val INTERVAL_MS: Long = 24L * 60L * 60L * 1000L

        fun buildJobInfo(context: Context): JobInfo {
            val component = ComponentName(context, GrimCuratorJobService::class.java)
            val builder = JobInfo.Builder(JOB_ID, component)
                .setRequiresCharging(true)
                .setRequiresDeviceIdle(true)
                .setPeriodic(INTERVAL_MS)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                builder.setRequiredNetworkType(JobInfo.NETWORK_TYPE_NONE)
            }
            return builder.build()
        }
    }
}
