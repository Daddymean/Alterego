package com.example.data.companion

import android.content.Context
import android.os.SystemClock
import com.example.data.companion.ble.AndroidCompanionBleTransport
import com.example.data.companion.ble.COMPANION_BLE_MIN_MTU
import com.example.data.companion.ble.CompanionBleSession
import com.example.data.companion.ble.CompanionDeviceAllowlist
import com.example.data.companion.ble.CompanionDownlinkAction
import com.example.data.companion.ble.CompanionWatchState
import com.example.data.grim.GrimFieldSourcing
import com.example.data.grim.GrimNetworkAuditLog
import com.example.data.grim.sanitizeGrimAuditEndpoint
import com.example.ui.screens.GrimCompanionUiBridge
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

// Production Pixel-to-Watch BLE bridge coordinator backing /watch commands and
// OfflineGrimScreen's GrimCompanionUiBridge. Strictly fail-closed when unbound:
// zero BLE scans or radio traffic occur until /watch bind <id> <mac> succeeds.

internal interface WatchBleLink {
    fun stateSummary(): String
    fun currentMtu(): Int
    fun start()
    fun stop()
    fun sendDownlink(action: CompanionDownlinkAction): Boolean
    fun sendCompSnapshot(snapshotJson: String): Boolean
}

internal class AndroidWatchBleLinkAdapter(
    context: Context,
    gate: CompanionGate,
    allowlist: CompanionDeviceAllowlist,
    private val scope: CoroutineScope,
    private val onGateDecision: (CompanionGate.Decision) -> Unit,
) : WatchBleLink {
    private val transport = AndroidCompanionBleTransport(
        context = context,
        gate = gate,
        allowlist = allowlist,
        scope = scope,
    )
    private var collectorJob: Job? = null

    override fun stateSummary(): String = when (val st = transport.state.value) {
        is CompanionBleSession.State.Stopped -> "stopped"
        is CompanionBleSession.State.Unavailable -> "unavailable:${st.reason.name.lowercase(Locale.ROOT)}"
        is CompanionBleSession.State.Scanning -> "scanning"
        is CompanionBleSession.State.Connecting -> "connecting"
        is CompanionBleSession.State.DiscoveringServices -> "discovering"
        is CompanionBleSession.State.Subscribing -> "subscribing"
        is CompanionBleSession.State.Connected -> "connected(mtu=${st.mtu})"
        is CompanionBleSession.State.Backoff -> "backoff(attempt=${st.attempt})"
    }

    override fun currentMtu(): Int = when (val st = transport.state.value) {
        is CompanionBleSession.State.Connected -> st.mtu
        else -> COMPANION_BLE_MIN_MTU
    }

    override fun start() {
        if (collectorJob?.isActive != true) {
            collectorJob = scope.launch {
                transport.outcomes.collect { outcome ->
                    if (outcome is CompanionBleSession.PacketOutcome.GateDecision) {
                        onGateDecision(outcome.decision)
                    }
                }
            }
        }
        transport.start()
    }

    override fun stop() {
        collectorJob?.cancel()
        collectorJob = null
        transport.stop()
    }

    override fun sendDownlink(action: CompanionDownlinkAction): Boolean = transport.sendToWatch(action)

    override fun sendCompSnapshot(snapshotJson: String): Boolean = transport.sendCompSnapshotToWatch(snapshotJson)
}

internal typealias WatchBleLinkFactory = (
    gate: CompanionGate,
    allowlist: CompanionDeviceAllowlist,
    onDecision: (CompanionGate.Decision) -> Unit,
) -> WatchBleLink

internal class GrimWatchBridgeCoordinator(
    private val monotonicClock: () -> Long = { SystemClock.elapsedRealtime() },
    private val wallClock: () -> Long = { System.currentTimeMillis() },
    private val auditLog: GrimNetworkAuditLog = GrimNetworkAuditLog.session,
) : GrimCompanionUiBridge {
    private val gate = CompanionGate(clock = monotonicClock, wallClock = wallClock)

    @Volatile
    private var boundDeviceId: String? = null

    @Volatile
    private var allowlistedMac: String? = null

    @Volatile
    private var linkFactory: WatchBleLinkFactory? = null

    @Volatile
    private var activeLink: WatchBleLink? = null

    @Volatile
    private var cancelHandler: (() -> Unit)? = null

    private val router = CompanionReflexRouter(
        gate = gate,
        auditLog = auditLog,
        attMtuProvider = { activeLink?.currentMtu() ?: COMPANION_BLE_MIN_MTU },
        watchAddressProvider = { allowlistedMac ?: "watch-ble" },
        onBargeIn = { cancelHandler?.invoke() },
        onDownlinkEnqueued = { action -> activeLink?.sendDownlink(action) },
        onCompSyncRequested = { performCompSyncInternal() },
    )

    @Synchronized
    fun attachAndroidLinkFactory(factory: WatchBleLinkFactory) {
        linkFactory = factory
        if (boundDeviceId != null && allowlistedMac != null && activeLink == null) {
            startLinkLocked(allowlistedMac!!)
        }
    }

    @Synchronized
    fun detachAndroidLinkFactory() {
        activeLink?.stop()
        activeLink = null
        linkFactory = null
    }

    private fun startLinkLocked(mac: String) {
        activeLink?.stop()
        val factory = linkFactory ?: return
        val link = factory(gate, CompanionDeviceAllowlist(listOf(mac))) { decision ->
            router.onGateDecision(decision)
        }
        activeLink = link
        link.start()
        router.start()
    }

    @Synchronized
    fun injectGateDecisionForTest(decision: CompanionGate.Decision) {
        router.onGateDecision(decision)
    }

    fun onWatchEnvelope(envelope: CompanionEnvelope, receivedAtMs: Long, nowWallMs: Long): CompanionGate.Decision =
        router.onWatchEnvelope(envelope, receivedAtMs, nowWallMs)

    override fun bindCancelHandler(onCancel: () -> Unit) {
        cancelHandler = onCancel
    }

    override fun unbindCancelHandler() {
        cancelHandler = null
    }

    override fun onTurnStarted() {
        val link = synchronized(this) { if (boundDeviceId != null) activeLink else null } ?: return
        link.sendDownlink(CompanionDownlinkAction.State(CompanionWatchState.THINKING))
    }

    override fun onTurnCommitted(turnSeq: Long, reply: String) {
        val link = synchronized(this) { if (boundDeviceId != null) activeLink else null } ?: return
        link.sendDownlink(
            CompanionDownlinkAction.Reply(
                turn = turnSeq,
                text = reply.take(240),
                final = true,
            )
        )
    }

    @Synchronized
    private fun performCompSyncInternal(): String {
        val json = GrimFieldSourcing.execute("/comp", "export")
        val byteCount = json.toByteArray(Charsets.UTF_8).size
        val link = activeLink
        return if (boundDeviceId != null && link != null && link.sendCompSnapshot(json)) {
            "Queued 0xC2 /comp export ($byteCount B) to $boundDeviceId."
        } else {
            "Staged /comp export ($byteCount B) offline; bind and connect watch to send over 0xC2."
        }
    }

    @Synchronized
    fun executeCommand(args: String): String {
        val trimmed = args.trim()
        val sub = trimmed.substringBefore(' ').lowercase(Locale.ROOT)
        val rest = trimmed.substringAfter(' ', "").trim()
        return when (sub) {
            "", "status" -> {
                val id = boundDeviceId
                val mac = allowlistedMac
                if (id == null || mac == null) {
                    "Watch: UNBOUND (fail-closed; zero BLE scans). Use /watch bind <device-id> <AA:BB:CC:DD:EE:FF>."
                } else {
                    val linkDesc = activeLink?.stateSummary() ?: "standby(no-ui-host)"
                    val phase = gate.snapshot().phase.name.lowercase(Locale.ROOT)
                    "Watch: BOUND ($id @ ${sanitizeGrimAuditEndpoint(mac)} · $linkDesc · gate=$phase)."
                }
            }
            "bind" -> {
                val parts = rest.split(Regex("""\s+""")).filter { it.isNotEmpty() }
                if (parts.size != 2) {
                    return "Use /watch bind <device-id> <AA:BB:CC:DD:EE:FF>."
                }
                val id = parts[0]
                val mac = CompanionDeviceAllowlist.normalizeAddress(parts[1])
                    ?: return "Refused: invalid Bluetooth MAC address."
                if (!gate.bind(id)) {
                    return "Refused: invalid watch device ID '$id'."
                }
                boundDeviceId = id
                allowlistedMac = mac
                router.start()
                startLinkLocked(mac)
                val linkDesc = activeLink?.stateSummary() ?: "standby(no-ui-host)"
                "Watch bound: $id @ ${sanitizeGrimAuditEndpoint(mac)} ($linkDesc; LE SC encrypted only)."
            }
            "sync" -> performCompSyncInternal()
            "unbind" -> {
                router.stop()
                activeLink?.stop()
                activeLink = null
                boundDeviceId = null
                allowlistedMac = null
                gate.unbind()
                "Watch unbound; BLE link stopped."
            }
            else -> "Use /watch [status|bind <device-id> <MAC>|sync|unbind]."
        }
    }

    @Synchronized
    fun resetForTest() {
        router.stop()
        activeLink?.stop()
        activeLink = null
        linkFactory = null
        cancelHandler = null
        boundDeviceId = null
        allowlistedMac = null
        gate.unbind()
    }

    companion object {
        val session = GrimWatchBridgeCoordinator()
    }
}
