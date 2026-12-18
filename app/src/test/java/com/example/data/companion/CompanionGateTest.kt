package com.example.data.companion

import com.example.data.companion.CompanionGate.Decision
import com.example.data.companion.CompanionGate.DropReason as D
import com.example.data.companion.CompanionGate.Phase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import kotlin.concurrent.thread

/** Synthetic data only. Time is passed explicitly, so no test sleeps or reads a real clock. */
class CompanionGateTest {
    private val dev = "watch-A1"
    private val other = "watch-B2"
    private val gate = CompanionGate().apply { bind(dev) }

    private fun env(
        ep: Long = 1,
        seq: Long = 0,
        action: CompanionAction = CompanionAction.Tap(),
        device: String = dev,
        v: Int = 1,
        ts: Long = 1_000,
        ttl: Long = 500,
    ) = CompanionEnvelope(v, device, ep, seq, ts, ttl, action)

    private fun Decision.drop(): D? = (this as? Decision.Dropped)?.reason
    private fun Decision.accepted() = this as Decision.Accepted

    // ---- actions ----

    @Test fun tapIsAcceptedAndBecomesActive() {
        val d = gate.receive(env(ep = 1, seq = 0), 100, nowWallMs = 1_000).accepted()
        assertEquals(CompanionAction.Tap(), d.action)
        assertNull(d.supersededEpochId)
        assertEquals(Phase.ACTIVE, d.snapshot.phase)
        assertEquals(1L, d.snapshot.activeTapEpochId)
        assertEquals(0L, d.snapshot.lastAcceptedSeq)
    }

    @Test fun ackCompletesTheActiveTap() {
        gate.receive(env(seq = 0), 100, nowWallMs = 1_000)
        val d = gate.receive(env(seq = 1, action = CompanionAction.Ack(0)), 110, nowWallMs = 1_000).accepted()
        assertEquals(Phase.IDLE, d.snapshot.phase)
        assertNull(d.snapshot.activeTapEpochId)
    }

    @Test fun ackWithoutActiveTapOrRepeatedAckIsDropped() {
        assertEquals(D.ACK_WITHOUT_ACTIVE_TAP, gate.receive(env(seq = 0, action = CompanionAction.Ack(0)), 100, nowWallMs = 1_000).drop())
        gate.receive(env(seq = 1), 100, nowWallMs = 1_000)
        gate.receive(env(seq = 2, action = CompanionAction.Ack(1)), 100, nowWallMs = 1_000)
        val before = gate.snapshot()
        assertEquals(D.ACK_WITHOUT_ACTIVE_TAP, gate.receive(env(seq = 3, action = CompanionAction.Ack(1)), 100, nowWallMs = 1_000).drop())
        assertEquals(before, gate.snapshot())
    }

    @Test fun ackInAnotherEpochDoesNotSupersede() {
        gate.receive(env(ep = 1, seq = 0), 100, nowWallMs = 1_000)
        val before = gate.snapshot()
        assertEquals(D.ACK_WITHOUT_ACTIVE_TAP, gate.receive(env(ep = 5, seq = 0, action = CompanionAction.Ack(0)), 100, nowWallMs = 1_000).drop())
        assertEquals(before, gate.snapshot())
        assertEquals(Phase.ACTIVE, gate.snapshot().phase)
    }

    @Test fun newerTapInSameEpochReplacesActiveTap() {
        gate.receive(env(seq = 0), 100, nowWallMs = 1_000)
        val d = gate.receive(env(seq = 1), 100, nowWallMs = 1_000).accepted()
        assertEquals(1L, d.snapshot.activeTapSeq)
    }

    // ---- barge-in ----

    @Test fun cancelStopsActiveTapAndLateEventsOfCancelledEpochAreDropped() {
        gate.receive(env(ep = 3, seq = 0), 100, nowWallMs = 1_000)
        val c = gate.receive(env(ep = 3, seq = 1, action = CompanionAction.Cancel(turn = 9)), 100, nowWallMs = 1_000).accepted()
        assertEquals(Phase.CANCELLED, c.snapshot.phase)
        assertNull(c.snapshot.activeTapEpochId)
        assertEquals(D.EPOCH_CANCELLED, gate.receive(env(ep = 3, seq = 2), 100, nowWallMs = 1_000).drop())
        assertEquals(D.EPOCH_CANCELLED, gate.receive(env(ep = 3, seq = 3, action = CompanionAction.Ack(0)), 100, nowWallMs = 1_000).drop())
        assertEquals(Phase.CANCELLED, gate.snapshot().phase)
    }

    @Test fun repeatedCancelInCancelledEpochIsAcceptedIdempotently() {
        gate.receive(env(seq = 0, action = CompanionAction.Cancel()), 100, nowWallMs = 1_000)
        val d = gate.receive(env(seq = 1, action = CompanionAction.Cancel()), 100, nowWallMs = 1_000).accepted()
        assertEquals(Phase.CANCELLED, d.snapshot.phase)
    }

    @Test fun newerEpochLiftsCancellation() {
        gate.receive(env(ep = 1, seq = 0, action = CompanionAction.Cancel()), 100, nowWallMs = 1_000)
        val d = gate.receive(env(ep = 2, seq = 0), 100, nowWallMs = 1_000).accepted()
        assertEquals(1L, d.supersededEpochId)
        assertEquals(Phase.ACTIVE, d.snapshot.phase)
    }

    @Test fun cancelAsFirstEventOfNewEpochSupersedesAndCancels() {
        gate.receive(env(ep = 1, seq = 0), 100, nowWallMs = 1_000)
        val d = gate.receive(env(ep = 2, seq = 0, action = CompanionAction.Cancel()), 100, nowWallMs = 1_000).accepted()
        assertEquals(1L, d.supersededEpochId)
        assertEquals(Phase.CANCELLED, d.snapshot.phase)
    }

    // ---- supersession ----

    @Test fun higherEpochSupersedesActiveEpochAndResetsSeqWatermark() {
        gate.receive(env(ep = 4, seq = 50), 100, nowWallMs = 1_000)
        val d = gate.receive(env(ep = 5, seq = 0), 100, nowWallMs = 1_000).accepted()
        assertEquals(4L, d.supersededEpochId)
        assertEquals(5L, d.snapshot.currentEpochId)
        assertEquals(0L, d.snapshot.lastAcceptedSeq)
        assertEquals(5L, d.snapshot.activeTapEpochId)
        // Old epoch events are now stale.
        assertEquals(D.OLD_EPOCH, gate.receive(env(ep = 4, seq = 51), 100, nowWallMs = 1_000).drop())
    }

    @Test fun epochMayStartAtAnyValueAndSkip() {
        assertEquals(100L, gate.receive(env(ep = 100, seq = 7), 100, nowWallMs = 1_000).accepted().epochId)
        assertEquals(1_000L, gate.receive(env(ep = 1_000, seq = 0), 100, nowWallMs = 1_000).accepted().epochId)
    }

    // ---- duplicates and ordering ----

    @Test fun duplicateAndOutOfOrderSeqAreDropped() {
        gate.receive(env(seq = 5), 100, nowWallMs = 1_000)
        val before = gate.snapshot()
        assertEquals(D.DUPLICATE, gate.receive(env(seq = 5), 100, nowWallMs = 1_000).drop())
        assertEquals(D.OUT_OF_ORDER, gate.receive(env(seq = 4), 100, nowWallMs = 1_000).drop())
        assertEquals(D.DUPLICATE, gate.receive(env(seq = 5, action = CompanionAction.Cancel()), 100, nowWallMs = 1_000).drop())
        assertEquals(before, gate.snapshot())
        assertTrue(gate.receive(env(seq = 9), 100, nowWallMs = 1_000) is Decision.Accepted) // gaps allowed
    }

    @Test fun oldEpochIsDropped() {
        gate.receive(env(ep = 2, seq = 0), 100, nowWallMs = 1_000)
        assertEquals(D.OLD_EPOCH, gate.receive(env(ep = 1, seq = 99), 100, nowWallMs = 1_000).drop())
        assertEquals(D.OLD_EPOCH, gate.receive(env(ep = 0, seq = 0, action = CompanionAction.Cancel()), 100, nowWallMs = 1_000).drop())
    }

    @Test fun droppedEventsDoNotAdvanceWatermark() {
        gate.receive(env(seq = 1), 100, nowWallMs = 1_000)
        assertEquals(D.EXPIRED_TTL, gate.receive(env(seq = 10), receivedAtMs = 100, nowMs = 1_000, nowWallMs = 1_000).drop())
        assertTrue(gate.receive(env(seq = 2), 100, nowWallMs = 1_000) is Decision.Accepted)
    }

    // ---- freshness ----

    @Test fun ttlExpiryBoundary() {
        assertTrue(gate.receive(env(seq = 0, ttl = 500), receivedAtMs = 1_000, nowMs = 1_500, nowWallMs = 1_000) is Decision.Accepted)
        assertEquals(D.EXPIRED_TTL, gate.receive(env(seq = 1, ttl = 500), receivedAtMs = 1_000, nowMs = 1_501, nowWallMs = 1_000).drop())
    }

    @Test fun futureSkewBoundary() {
        // now = 1_000, guard = 2_000
        assertTrue(gate.receive(env(seq = 0, ts = 3_000), 1_000, nowWallMs = 1_000) is Decision.Accepted)
        assertEquals(D.FUTURE_TIMESTAMP, gate.receive(env(seq = 1, ts = 3_001), 1_000, nowWallMs = 1_000).drop())
    }

    @Test fun oldSenderTimestampDoesNotExpireEventBecauseReceiverClockDecides() {
        assertTrue(gate.receive(env(seq = 0, ts = 0), 1_000_000, nowWallMs = 1_000) is Decision.Accepted)
    }

    @Test fun invalidReceiptTimesAreDropped() {
        assertEquals(D.INVALID_RECEIPT_TIME, gate.receive(env(), receivedAtMs = -1, nowMs = 10, nowWallMs = 1_000).drop())
        assertEquals(D.INVALID_RECEIPT_TIME, gate.receive(env(), receivedAtMs = 20, nowMs = 10, nowWallMs = 1_000).drop())
    }

    @Test fun injectedClockIsUsedBySingleArgumentReceive() {
        var now = 0L
        val g = CompanionGate(clock = { now }).apply { bind(dev) }
        assertTrue(g.receive(env(seq = 0, ttl = 10)) is Decision.Accepted)
        now = 5
        assertTrue(g.receive(env(seq = 1, ttl = 10)) is Decision.Accepted)
    }

    // ---- review fixes: wall-clock skew and ACK correlation ----

    @Test fun realisticEpochMsTimestampWithMonotonicClockNearZeroIsAccepted() {
        val wall = 1_766_000_000_000L // synthetic epoch ms, Dec 2025
        for ((i, action) in listOf<CompanionAction>(CompanionAction.Tap(), CompanionAction.Ack(0), CompanionAction.Cancel()).withIndex()) {
            val d = gate.receive(env(seq = i.toLong(), ts = wall + 50, action = action), receivedAtMs = 10, nowMs = 12, nowWallMs = wall)
            assertTrue("action $action should be accepted, got $d", d is Decision.Accepted)
        }
    }

    @Test fun futureSkewIsJudgedOnWallClockOnly() {
        val wall = 1_766_000_000_000L
        assertTrue(gate.receive(env(seq = 0, ts = wall + 2_000), receivedAtMs = 5, nowWallMs = wall) is Decision.Accepted)
        val before = gate.snapshot()
        assertEquals(D.FUTURE_TIMESTAMP, gate.receive(env(seq = 1, ts = wall + 2_001), receivedAtMs = 5, nowWallMs = wall).drop())
        assertEquals(before, gate.snapshot())
        // Monotonic time advancing within the TTL does not affect the wall-clock skew check.
        assertTrue(gate.receive(env(seq = 1, ts = wall, ttl = 500), receivedAtMs = 5, nowMs = 400, nowWallMs = wall) is Decision.Accepted)
    }

    @Test fun ttlStillUsesMonotonicTimeWhenWallClockDiffers() {
        val wall = 1_766_000_000_000L
        assertTrue(gate.receive(env(seq = 0, ts = wall, ttl = 500), receivedAtMs = 1_000, nowMs = 1_500, nowWallMs = wall) is Decision.Accepted)
        assertEquals(D.EXPIRED_TTL, gate.receive(env(seq = 1, ts = wall, ttl = 500), receivedAtMs = 1_000, nowMs = 1_501, nowWallMs = wall).drop())
    }

    @Test fun injectedWallClockIsUsedBySingleArgumentReceive() {
        val wall = 1_766_000_000_000L
        val g = CompanionGate(clock = { 3L }, wallClock = { wall }).apply { bind(dev) }
        assertTrue(g.receive(env(seq = 0, ts = wall)) is Decision.Accepted)
        assertEquals(D.FUTURE_TIMESTAMP, g.receive(env(seq = 1, ts = wall + 2_001)).drop())
    }

    @Test fun lateAckForSupersededTapInSameEpochIsDroppedAndNewerTapStaysActive() {
        gate.receive(env(seq = 0), 100, nowWallMs = 1_000) // TAP A, seq 0
        gate.receive(env(seq = 1), 100, nowWallMs = 1_000) // TAP B supersedes A
        val before = gate.snapshot()
        assertEquals(D.ACK_MISMATCH, gate.receive(env(seq = 2, action = CompanionAction.Ack(0)), 100, nowWallMs = 1_000).drop())
        assertEquals(before, gate.snapshot())
        assertEquals(Phase.ACTIVE, gate.snapshot().phase)
        assertEquals(1L, gate.snapshot().activeTapSeq)
        // The mismatched ACK did not advance the watermark, and the correct ACK completes B.
        val d = gate.receive(env(seq = 2, action = CompanionAction.Ack(1)), 100, nowWallMs = 1_000).accepted()
        assertEquals(Phase.IDLE, d.snapshot.phase)
        assertNull(d.snapshot.activeTapSeq)
    }

    @Test fun ackNamingUnknownTapSeqIsDropped() {
        gate.receive(env(seq = 4), 100, nowWallMs = 1_000)
        assertEquals(D.ACK_MISMATCH, gate.receive(env(seq = 5, action = CompanionAction.Ack(3)), 100, nowWallMs = 1_000).drop())
        assertEquals(D.ACK_MISMATCH, gate.receive(env(seq = 5, action = CompanionAction.Ack(9)), 100, nowWallMs = 1_000).drop())
        assertEquals(4L, gate.snapshot().activeTapSeq)
    }

    // ---- validation passthrough ----

    @Test fun unsupportedSchemaAndMalformedEnvelopesAreRejectedWithoutStateChange() {
        val before = gate.snapshot()
        val r = gate.receive(env(v = 2), 100, nowWallMs = 1_000) as Decision.Rejected
        assertEquals(CompanionRejectReason.UNSUPPORTED_SCHEMA_VERSION, r.reason)
        val r2 = gate.receive(env(ttl = 0), 100, nowWallMs = 1_000) as Decision.Rejected
        assertEquals(CompanionRejectReason.INVALID_TTL, r2.reason)
        assertEquals(before, gate.snapshot())
    }

    // ---- device isolation ----

    @Test fun unboundGateDropsEverything() {
        val g = CompanionGate()
        assertEquals(Phase.UNBOUND, g.snapshot().phase)
        assertEquals(D.NO_DEVICE_BOUND, g.receive(env(), 100, nowWallMs = 1_000).drop())
    }

    @Test fun bindingRejectsInvalidIds() {
        val g = CompanionGate()
        assertFalse(g.bind(""))
        assertFalse(g.bind("bad id"))
        assertEquals(Phase.UNBOUND, g.snapshot().phase)
    }

    @Test fun wrongDeviceIsDroppedAndCannotContaminateEpochOrSeq() {
        gate.receive(env(ep = 1, seq = 0), 100, nowWallMs = 1_000)
        val before = gate.snapshot()
        assertEquals(D.DEVICE_MISMATCH, gate.receive(env(ep = 99, seq = 99, device = other), 100, nowWallMs = 1_000).drop())
        assertEquals(D.DEVICE_MISMATCH, gate.receive(env(ep = 1, seq = 1, device = other, action = CompanionAction.Cancel()), 100, nowWallMs = 1_000).drop())
        assertEquals(before, gate.snapshot())
        assertTrue(gate.receive(env(ep = 1, seq = 1), 100, nowWallMs = 1_000) is Decision.Accepted)
    }

    @Test fun rebindingResetsStateAndSwitchesDevice() {
        gate.receive(env(ep = 7, seq = 3, action = CompanionAction.Cancel()), 100, nowWallMs = 1_000)
        assertTrue(gate.bind(other))
        val s = gate.snapshot()
        assertEquals(other, s.boundDeviceId)
        assertEquals(Phase.IDLE, s.phase)
        assertNull(s.currentEpochId)
        assertEquals(D.DEVICE_MISMATCH, gate.receive(env(ep = 8, seq = 0), 100, nowWallMs = 1_000).drop())
        // The new device starts fresh, even with a lower epoch and after the old cancellation.
        val d = gate.receive(env(ep = 0, seq = 0, device = other), 100, nowWallMs = 1_000).accepted()
        assertEquals(Phase.ACTIVE, d.snapshot.phase)
    }

    @Test fun rebindingSameDeviceResetsPairing() {
        gate.receive(env(ep = 7, seq = 3), 100, nowWallMs = 1_000)
        gate.bind(dev)
        assertTrue(gate.receive(env(ep = 1, seq = 0), 100, nowWallMs = 1_000) is Decision.Accepted)
    }

    @Test fun unbindForgetsState() {
        gate.receive(env(ep = 7, seq = 3), 100, nowWallMs = 1_000)
        gate.unbind()
        assertEquals(CompanionGate.Snapshot(null, Phase.UNBOUND, null, null, null, null), gate.snapshot())
        assertEquals(D.NO_DEVICE_BOUND, gate.receive(env(ep = 7, seq = 4), 100, nowWallMs = 1_000).drop())
    }

    // ---- concurrency ----

    @Test fun concurrentIdenticalEventsAreAcceptedExactlyOnce() {
        val threads = 16
        val start = CountDownLatch(1)
        val results = ConcurrentLinkedQueue<Decision>()
        val workers = (1..threads).map { thread { start.await(); results += gate.receive(env(seq = 1), 100, nowWallMs = 1_000) } }
        start.countDown()
        workers.forEach { it.join() }
        assertEquals(1, results.count { it is Decision.Accepted })
        assertEquals(threads - 1, results.count { it.drop() == D.DUPLICATE })
    }

    @Test fun concurrentIncreasingSeqKeepsWatermarkMonotonicAndAcceptsEachOnce() {
        val results = ConcurrentLinkedQueue<Decision>()
        val workers = (1..8).map { t ->
            thread { for (s in 1L..200L) results += gate.receive(env(seq = s * 8 + t), 100, nowWallMs = 1_000) }
        }
        workers.forEach { it.join() }
        val accepted = results.filterIsInstance<Decision.Accepted>().map { it.seq }
        assertEquals(accepted.size, accepted.toSet().size)
        assertEquals(accepted.max(), gate.snapshot().lastAcceptedSeq)
        // Every rejection is a legitimate ordering drop, never an error.
        assertTrue(results.filterIsInstance<Decision.Dropped>().all { it.reason == D.OUT_OF_ORDER || it.reason == D.DUPLICATE })
        assertEquals(1_608L, accepted.max())
    }

    @Test fun concurrentCancelAndTapNeverLeaveActiveTapInCancelledEpoch() {
        repeat(200) { i ->
            val ep = i + 1L
            val a = thread { gate.receive(env(ep = ep, seq = 0), 100, nowWallMs = 1_000) }
            val b = thread { gate.receive(env(ep = ep, seq = 1, action = CompanionAction.Cancel()), 100, nowWallMs = 1_000) }
            a.join(); b.join()
            val s = gate.snapshot()
            if (s.phase == Phase.CANCELLED) assertNull(s.activeTapEpochId)
        }
    }
}
