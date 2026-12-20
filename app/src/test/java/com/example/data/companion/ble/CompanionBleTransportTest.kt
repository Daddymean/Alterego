package com.example.data.companion.ble

import com.example.data.companion.CompanionAction
import com.example.data.companion.CompanionEnvelope
import com.example.data.companion.CompanionGate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CompanionBleTransportTest {

    private val watchMac = "AA:BB:CC:DD:EE:01"
    private val watchDev = "watch-01"
    private val wallBaseMs = 1_766_000_000_000L

    private fun packetize(
        envelope: CompanionEnvelope,
        frameId: Int = 1,
        maxNotificationPayloadBytes: Int = 20,
    ): List<ByteArray> = CompanionFrameCodec.chunk(
        payload = CompanionWireCodec.encode(envelope),
        frameId = frameId,
        maxNotificationPayloadBytes = maxNotificationPayloadBytes,
    )

    @Test
    fun allowlistEnforcesValidMacAllowlistAndBondedState() {
        val empty = CompanionDeviceAllowlist()
        assertTrue(empty.isEmpty())
        assertFalse(empty.isAllowed(watchMac, isBonded = true))

        val list = CompanionDeviceAllowlist(listOf("aa:bb:cc:dd:ee:01", "not-a-mac"))
        assertEquals(setOf(watchMac), list.addresses())
        assertTrue(list.isAllowed("aa:bb:cc:dd:ee:01", isBonded = true))
        assertFalse(list.isAllowed("aa:bb:cc:dd:ee:01", isBonded = false))
        assertFalse(list.isAllowed("11:22:33:44:55:66", isBonded = true))
        assertFalse(list.isAllowed(null, isBonded = true))
    }

    @Test
    fun rateLimiterEnforcesSlidingWindowBudget() {
        val limiter = CompanionRateLimiter(maxEventsPerWindow = 10, windowMs = 1_000L)
        repeat(10) { i ->
            assertTrue(limiter.tryAcquire(1_000L + i * 50L))
        }
        // 11th event inside the 1-second window is dropped
        assertFalse(limiter.tryAcquire(1_900L))
        // Once the first event ages out (>= 1_000 + 1_000 = 2_000), budget opens again
        assertTrue(limiter.tryAcquire(2_000L))
        limiter.reset()
        assertTrue(limiter.tryAcquire(2_000L))
    }

    @Test
    fun startFailsClosedWhenBlePermissionAdapterOrAllowlistMissing() {
        val gate = CompanionGate().apply { bind(watchDev) }
        val allowlist = CompanionDeviceAllowlist(listOf(watchMac))
        val session = CompanionBleSession(gate = gate, allowlist = allowlist)

        assertEquals(
            CompanionBleSession.StartDirective.Unavailable(CompanionBleSession.UnavailableReason.BLE_UNSUPPORTED),
            session.start(bleSupported = false, adapterEnabled = true, hasConnectPermission = true, hasScanPermission = true),
        )
        assertEquals(
            CompanionBleSession.StartDirective.Unavailable(CompanionBleSession.UnavailableReason.PERMISSION_DENIED),
            session.start(bleSupported = true, adapterEnabled = true, hasConnectPermission = false, hasScanPermission = true),
        )
        assertEquals(
            CompanionBleSession.StartDirective.Unavailable(CompanionBleSession.UnavailableReason.ADAPTER_OFF),
            session.start(bleSupported = true, adapterEnabled = false, hasConnectPermission = true, hasScanPermission = true),
        )

        val emptySession = CompanionBleSession(gate = gate, allowlist = CompanionDeviceAllowlist())
        assertEquals(
            CompanionBleSession.StartDirective.Unavailable(CompanionBleSession.UnavailableReason.NO_ALLOWLISTED_DEVICE),
            emptySession.start(bleSupported = true, adapterEnabled = true, hasConnectPermission = true, hasScanPermission = true),
        )
    }

    @Test
    fun endToEndChunkedNotificationsFeedCompanionGateWithTwoClockDomains() {
        var monotonicNow = 5_000L
        var wallNow = wallBaseMs
        val gate = CompanionGate(clock = { monotonicNow }, wallClock = { wallNow }).apply { bind(watchDev) }
        val session = CompanionBleSession(
            gate = gate,
            allowlist = CompanionDeviceAllowlist(listOf(watchMac)),
            monotonicClock = { monotonicNow },
            wallClock = { wallNow },
        )

        // Start & connect
        assertEquals(
            CompanionBleSession.StartDirective.ConnectOrScan(canScan = true),
            session.start(bleSupported = true, adapterEnabled = true, hasConnectPermission = true, hasScanPermission = true),
        )
        assertFalse(session.canConnectCandidate("11:22:33:44:55:66", isBonded = true))
        assertFalse(session.canConnectCandidate(watchMac, isBonded = false))
        assertFalse(session.canConnectCandidate(watchMac, isBonded = true, advertisesCompanionService = false))
        assertTrue(session.canConnectCandidate(watchMac, isBonded = true))

        assertTrue(session.onConnecting(watchMac, isBonded = true))
        assertTrue(session.onGattConnected(watchMac))
        assertEquals(247, session.onMtuNegotiated(watchMac, 247))
        assertTrue(session.onServicesDiscovered(watchMac, hasEventCharacteristic = true))
        assertTrue(session.onSubscribed(watchMac))
        assertEquals(CompanionBleSession.State.Connected(watchMac, 247), session.state())

        // Send chunked TAP over 20-byte ATT payload
        val tapEnv = CompanionEnvelope(1, watchDev, 1L, 1L, wallNow, 5_000L, CompanionAction.Tap("reply"))
        val tapChunks = packetize(tapEnv, frameId = 1, maxNotificationPayloadBytes = 20)
        assertTrue(tapChunks.size > 1)
        for (i in 0 until tapChunks.lastIndex) {
            assertEquals(
                CompanionBleSession.PacketOutcome.AwaitingMoreChunks,
                session.onCharacteristicNotification(watchMac, tapChunks[i], monotonicNow, wallNow),
            )
            monotonicNow += 10L
        }
        val tapOutcome = session.onCharacteristicNotification(watchMac, tapChunks.last(), monotonicNow, wallNow)
        assertTrue(tapOutcome is CompanionBleSession.PacketOutcome.GateDecision)
        val tapDecision = (tapOutcome as CompanionBleSession.PacketOutcome.GateDecision).decision
        assertTrue(tapDecision is CompanionGate.Decision.Accepted)
        assertEquals(CompanionGate.Phase.ACTIVE, tapDecision.snapshot.phase)

        // Future-skewed packet (using wall clock, NOT monotonic clock) is dropped by CompanionGate
        val futureEnv = CompanionEnvelope(1, watchDev, 1L, 2L, wallNow + 10_000L, 5_000L, CompanionAction.Ack(1L))
        val futureChunk = packetize(futureEnv, frameId = 2, maxNotificationPayloadBytes = 244).single()
        val futureOutcome = session.onCharacteristicNotification(watchMac, futureChunk, monotonicNow + 20L, wallNow)
        val futureDecision = (futureOutcome as CompanionBleSession.PacketOutcome.GateDecision).decision
        assertEquals(CompanionGate.DropReason.FUTURE_TIMESTAMP, (futureDecision as CompanionGate.Decision.Dropped).reason)

        // Valid ACK completes the TAP
        val ackEnv = CompanionEnvelope(1, watchDev, 1L, 2L, wallNow, 5_000L, CompanionAction.Ack(1L))
        val ackChunk = packetize(ackEnv, frameId = 3, maxNotificationPayloadBytes = 244).single()
        val ackOutcome = session.onCharacteristicNotification(watchMac, ackChunk, monotonicNow + 30L, wallNow)
        val ackDecision = (ackOutcome as CompanionBleSession.PacketOutcome.GateDecision).decision
        assertTrue(ackDecision is CompanionGate.Decision.Accepted)
        assertEquals(CompanionGate.Phase.IDLE, ackDecision.snapshot.phase)

        // Unexpected source address is dropped without mutating gate
        val spoofOutcome = session.onCharacteristicNotification("11:22:33:44:55:66", ackChunk, monotonicNow + 40L, wallNow)
        assertEquals(CompanionBleSession.PacketOutcome.UnexpectedSource, spoofOutcome)
    }

    @Test
    fun rateLimitingAndMalformedPacketsDoNotMutateGateState() {
        var monotonicNow = 10_000L
        val wallNow = wallBaseMs
        val gate = CompanionGate(clock = { monotonicNow }, wallClock = { wallNow }).apply { bind(watchDev) }
        val session = CompanionBleSession(
            gate = gate,
            allowlist = CompanionDeviceAllowlist(listOf(watchMac)),
            rateLimiter = CompanionRateLimiter(maxEventsPerWindow = 2, windowMs = 1_000L),
            monotonicClock = { monotonicNow },
            wallClock = { wallNow },
        )
        session.start(bleSupported = true, adapterEnabled = true, hasConnectPermission = true, hasScanPermission = true)
        session.onConnecting(watchMac, isBonded = true)
        session.onGattConnected(watchMac)
        session.onServicesDiscovered(watchMac, hasEventCharacteristic = true)
        session.onSubscribed(watchMac)

        // Send 2 valid events (within rate limit)
        for (seq in 1L..2L) {
            val env = CompanionEnvelope(1, watchDev, 1L, seq, wallNow, 5_000L, CompanionAction.Tap())
            val pkt = packetize(env, frameId = seq.toInt(), maxNotificationPayloadBytes = 244).single()
            val out = session.onCharacteristicNotification(watchMac, pkt, monotonicNow, wallNow)
            assertTrue((out as CompanionBleSession.PacketOutcome.GateDecision).decision is CompanionGate.Decision.Accepted)
            monotonicNow += 10L
        }

        // 3rd event in same 1-second window is rate-limited; gate watermark stays at 2
        val burstEnv = CompanionEnvelope(1, watchDev, 1L, 3L, wallNow, 5_000L, CompanionAction.Tap())
        val burstPkt = packetize(burstEnv, frameId = 3, maxNotificationPayloadBytes = 244).single()
        assertEquals(
            CompanionBleSession.PacketOutcome.RateLimited,
            session.onCharacteristicNotification(watchMac, burstPkt, monotonicNow, wallNow),
        )
        assertEquals(2L, gate.snapshot().lastAcceptedSeq)

        // Malformed frame does not touch gate
        val badFrame = session.onCharacteristicNotification(watchMac, byteArrayOf(0x00, 1, 0, 1, 99), monotonicNow + 2_000L, wallNow)
        assertEquals(
            CompanionBleSession.PacketOutcome.FrameError(CompanionFrameAssembler.ErrorReason.INVALID_MAGIC),
            badFrame,
        )
        assertEquals(2L, gate.snapshot().lastAcceptedSeq)
    }

    @Test
    fun reconnectBackoffIsExponentialAndCappedAndResetsOnConnectedOrStop() {
        var now = 1_000L
        val gate = CompanionGate().apply { bind(watchDev) }
        val session = CompanionBleSession(
            gate = gate,
            allowlist = CompanionDeviceAllowlist(listOf(watchMac)),
            monotonicClock = { now },
            initialBackoffMs = 1_000L,
            maxBackoffMs = 8_000L,
        )
        session.start(bleSupported = true, adapterEnabled = true, hasConnectPermission = true, hasScanPermission = true)

        assertEquals(1_000L, session.onDisconnectedOrFailed())
        assertEquals(CompanionBleSession.State.Backoff(1, 1_000L, 2_000L), session.state())
        assertTrue(session.onBackoffElapsed())

        assertEquals(2_000L, session.onDisconnectedOrFailed())
        assertEquals(4_000L, session.onDisconnectedOrFailed())
        assertEquals(8_000L, session.onDisconnectedOrFailed())
        assertEquals(8_000L, session.onDisconnectedOrFailed()) // capped at maxBackoffMs

        // Successful subscription resets backoff counter
        session.onBackoffElapsed()
        session.onConnecting(watchMac, isBonded = true)
        session.onGattConnected(watchMac)
        session.onServicesDiscovered(watchMac, hasEventCharacteristic = true)
        session.onSubscribed(watchMac)
        assertEquals(1_000L, session.onDisconnectedOrFailed())

        // Adapter off -> Unavailable(ADAPTER_OFF); adapter on -> resumes scanning
        assertFalse(session.onAdapterStateChanged(enabled = false))
        assertEquals(
            CompanionBleSession.State.Unavailable(CompanionBleSession.UnavailableReason.ADAPTER_OFF),
            session.state(),
        )
        assertTrue(session.onAdapterStateChanged(enabled = true))
        assertEquals(CompanionBleSession.State.Scanning, session.state())

        // Permission revoked stops retries
        session.onPermissionRevoked()
        assertEquals(
            CompanionBleSession.State.Unavailable(CompanionBleSession.UnavailableReason.PERMISSION_DENIED),
            session.state(),
        )
        assertFalse(session.isStarted())

        // Stop resets cleanly and does not schedule reconnect
        session.stop()
        assertEquals(CompanionBleSession.State.Stopped, session.state())
        assertNull(session.onDisconnectedOrFailed())
    }
}
