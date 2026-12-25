package com.example.data.companion

import com.example.data.companion.ble.COMPANION_BLE_REQUESTED_MTU
import com.example.data.companion.ble.CompanionDownlinkAction
import com.example.data.companion.ble.CompanionOutboundQueue
import com.example.data.companion.ble.CompanionSomaticCue
import com.example.data.grim.GrimAuditKind
import com.example.data.grim.GrimNetworkAuditLog
import com.example.data.grim.GrimSomaticBridge
import com.example.data.grim.GrimSomaticCue
import com.example.data.grim.GrimSourcingSignal
import com.example.data.grim.bidCurrentResult
import com.example.data.grim.grimLocalCommand

/**
 * Closed-loop Reflex-to-Cortex router bridging:
 * - GrimSomaticBridge (/bid, /bid correct, /melt, /comp verdicts) -> Watch somatic HUD cues + supersede
 * - Watch TAP / CANCEL / ACK (via CompanionGate) -> zero-LLM local intents & draft confirmation
 * - GrimNetworkAuditLog -> sanitized LOCAL_BLE proof (zero WAN events)
 */
internal class CompanionReflexRouter(
    private val gate: CompanionGate,
    private val auditLog: GrimNetworkAuditLog = GrimNetworkAuditLog.session,
    private val outboundQueue: CompanionOutboundQueue = CompanionOutboundQueue("phone-01"),
    private val attMtuProvider: () -> Int = { COMPANION_BLE_REQUESTED_MTU },
    private val watchAddressProvider: () -> String = { "watch-ble" },
    private val onBargeIn: () -> Unit = {},
    private val onDownlinkEnqueued: (CompanionDownlinkAction) -> Unit = {},
    private val onCompSyncRequested: () -> String? = { null },
) {
    private var nextTurnId = 1L
    private var lastSignalTurn: Long? = null
    private var lastSignalId: Long? = null
    private var active = false

    private val signalListener: (GrimSourcingSignal) -> Unit = { signal ->
        handleSourcingSignal(signal)
    }

    @Synchronized
    fun start() {
        if (active) return
        active = true
        GrimSomaticBridge.subscribe(signalListener)
    }

    @Synchronized
    fun stop() {
        if (!active) return
        active = false
        GrimSomaticBridge.unsubscribe(signalListener)
    }

    private fun toWatchCue(cue: GrimSomaticCue): CompanionSomaticCue = when (cue) {
        GrimSomaticCue.BUY -> CompanionSomaticCue.BUY
        GrimSomaticCue.NEGOTIATE -> CompanionSomaticCue.NEGOTIATE
        GrimSomaticCue.PASS -> CompanionSomaticCue.PASS
        GrimSomaticCue.CAUTION -> CompanionSomaticCue.CAUTION
    }

    @Synchronized
    private fun handleSourcingSignal(signal: GrimSourcingSignal) {
        if (signal.supersededSignalId != null && signal.supersededSignalId == lastSignalId) {
            lastSignalTurn?.let { oldTurn ->
                dispatchDownlink(CompanionDownlinkAction.Supersede(oldTurn), detail = "supersede")
            }
        }
        val watchCue = toWatchCue(signal.cue)
        val turn = nextTurnId++
        lastSignalId = signal.signalId
        lastSignalTurn = turn
        dispatchDownlink(
            CompanionDownlinkAction.Somatic(
                turn = turn,
                cue = watchCue,
                haptic = watchCue.defaultHaptic,
                edge = watchCue.defaultEdge,
                label = signal.hudLabel.ifBlank { signal.ceilingLabel }.take(48),
            ),
            detail = "somatic:${watchCue.wire}"
        )
    }

    internal fun onGateDecision(decision: CompanionGate.Decision) {
        when (decision) {
            is CompanionGate.Decision.Accepted -> handleAcceptedAction(decision.action)
            is CompanionGate.Decision.Rejected -> auditLog.record(
                GrimAuditKind.BLE_SECURITY_DROP,
                watchAddressProvider(),
                detail = "reject:${decision.reason.name}"
            )
            is CompanionGate.Decision.Dropped -> auditLog.record(
                GrimAuditKind.BLE_SECURITY_DROP,
                watchAddressProvider(),
                detail = "drop:${decision.reason.name}"
            )
        }
    }

    fun onWatchEnvelope(
        envelope: CompanionEnvelope,
        receivedAtMs: Long,
        nowWallMs: Long,
    ): CompanionGate.Decision {
        val decision = gate.receive(envelope, receivedAtMs, receivedAtMs, nowWallMs)
        onGateDecision(decision)
        return decision
    }

    private fun handleAcceptedAction(action: CompanionAction) {
        when (action) {
            is CompanionAction.Cancel -> {
                onBargeIn()
            }
            is CompanionAction.Tap -> {
                val target = action.target ?: return
                val replyText = when (target) {
                    "bid.current" -> bidCurrentResult().lineSequence().first().take(240)
                    "lot.confirm" -> grimLocalCommand("/draft confirm watch-tap").orEmpty().take(240)
                    "lot.pass" -> "Passed on current lot."
                    "comp.sync" -> (onCompSyncRequested() ?: "Comp cache ready on phone.").take(240)
                    else -> return
                }
                val turn = synchronized(this) { nextTurnId++ }
                dispatchDownlink(
                    CompanionDownlinkAction.Reply(turn = turn, text = replyText, final = true),
                    detail = "tap:$target"
                )
            }
            is CompanionAction.Ack -> Unit
        }
    }

    private fun dispatchDownlink(action: CompanionDownlinkAction, detail: String) {
        val chunks = outboundQueue.enqueue(action, attMtuProvider())
        auditLog.record(
            GrimAuditKind.BLE_DOWNLINK_SENT,
            watchAddressProvider(),
            bytes = (chunks * 20).toLong(),
            detail = detail,
        )
        onDownlinkEnqueued(action)
    }
}
