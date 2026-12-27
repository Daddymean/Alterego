package com.example.ghostlinklab

import com.example.data.companion.*
import com.example.data.companion.ble.*
import org.junit.Assert.*
import org.junit.Test

class LinkLabTest {
    private val mac = "AA:BB:CC:DD:EE:01"
    private val device = "watch-lab"
    private val gate = CompanionGate()
    private fun session(optIn: Boolean) = CompanionBleSession(
        gate, CompanionDeviceAllowlist(listOf(mac)), exposeLabBindingCandidate = optIn
    ).apply { start(true, true, true, true); connect(this) }
    private fun connect(s: CompanionBleSession) {
        assertTrue(s.onConnecting(mac, true))
        assertTrue(s.onGattConnected(mac))
        assertTrue(s.onServicesDiscovered(mac, true))
        assertTrue(s.onSubscribed(mac))
    }
    private fun event(s: CompanionBleSession, seq: Long, action: CompanionAction = CompanionAction.Tap("lab"), dev: String = device,
                      address: String = mac, timestamp: Long = 0): CompanionBleSession.PacketOutcome {
        val env = CompanionEnvelope(1, dev, 1, seq, timestamp, 5000, action)
        val chunks = CompanionFrameCodec.chunk(CompanionWireCodec.encode(env), seq.toInt(), 20)
        var out: CompanionBleSession.PacketOutcome = CompanionBleSession.PacketOutcome.AwaitingMoreChunks
        chunks.forEach { out = s.onCharacteristicNotification(address, it, 100, 0) }
        return out
    }
    private fun decision(out: CompanionBleSession.PacketOutcome) = out as CompanionBleSession.PacketOutcome.GateDecision
    @Test fun explicitCandidateOptInAndNoAutomaticBinding() {
        assertNull(decision(event(session(false), 1)).labBindingCandidate)
        val s = session(true)
        assertNull(decision(event(s, 1, CompanionAction.Cancel())).labBindingCandidate)
        assertNull(decision(event(s, 2, CompanionAction.Tap("wake"))).labBindingCandidate)
        assertNull(decision(event(s, 3, timestamp = 9000)).labBindingCandidate)
        assertEquals(CompanionBleSession.PacketOutcome.UnexpectedSource, event(s, 4, address = "AA:BB:CC:DD:EE:02"))
        val first = decision(event(s, 5))
        assertEquals(device, first.labBindingCandidate)
        assertTrue(first.decision is CompanionGate.Decision.Dropped)
        assertNull(gate.snapshot().boundDeviceId)
        assertTrue(gate.bind(first.labBindingCandidate!!))
        val tap = decision(event(s, 6)).decision as CompanionGate.Decision.Accepted
        assertEquals(6L, tap.seq)
        val writer = CompanionDownlinkWriter(epoch = 1L)
        val packets = writer.build(device, CompanionDownlinkMessage.Reply(tap.seq, "LAB OK", true), 0, 23)
        assertNotNull(packets)
        assertTrue(packets!!.size > 1)
        assertTrue(decision(event(s, 6)).decision is CompanionGate.Decision.Dropped)
        assertTrue(decision(event(s, 7, dev = "other")).decision is CompanionGate.Decision.Dropped)
        assertNotNull(s.onDisconnectedOrFailed())
        assertTrue(s.onBackoffElapsed())
        connect(s)
        assertTrue(decision(event(s, 6)).decision is CompanionGate.Decision.Dropped)
        assertEquals(8L, (decision(event(s, 8)).decision as CompanionGate.Decision.Accepted).seq)
    }
}
