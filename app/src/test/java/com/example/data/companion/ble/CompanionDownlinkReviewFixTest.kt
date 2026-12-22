package com.example.data.companion.ble

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** PR #40 review fixes: send result, stale GATT callbacks, write timeout generations. */
class CompanionDownlinkReviewFixTest {
    private class Handle(val name: String)

    @Test
    fun sendResultIsFalseOnlyWhenWriteFailedToStart() {
        assertTrue(companionDownlinkSendAccepted(CompanionWriteStart.STARTED))
        assertTrue(companionDownlinkSendAccepted(CompanionWriteStart.BUSY_OR_IDLE))
        assertFalse(companionDownlinkSendAccepted(CompanionWriteStart.FAILED))
    }

    @Test
    fun staleGattCallbacksAreIgnored() {
        val g = CompanionDownlinkLinkGuard<Handle>()
        val old = Handle("old")
        val new = Handle("new")
        assertFalse(g.isCurrent(old)) // nothing active
        g.setActive(old)
        assertTrue(g.isCurrent(old))
        assertFalse(g.isStale(old))
        // Reconnect: new handle active, callbacks from the old handle are stale.
        g.setActive(new)
        assertFalse(g.isCurrent(old))
        assertTrue(g.isStale(old))
        assertTrue(g.isCurrent(new))
        assertFalse(g.isStale(new))
        assertFalse(g.isCurrent(null))
        // Torn down: no active handle, late callbacks are not treated as stale teardown triggers.
        g.setActive(null)
        assertFalse(g.isCurrent(new))
        assertFalse(g.isStale(new))
    }

    @Test
    fun writeTimeoutOnlyActsOnItsOwnWrite() {
        val g = CompanionDownlinkLinkGuard<Handle>()
        val first = g.armTimeout()
        assertTrue(g.timeoutIsCurrent(first))
        g.cancelTimeout() // write completed
        assertFalse(g.timeoutIsCurrent(first))
        val second = g.armTimeout()
        assertFalse(g.timeoutIsCurrent(first))
        assertTrue(g.timeoutIsCurrent(second))
        g.setActive(Handle("reconnect")) // reconnect invalidates pending timeouts
        assertFalse(g.timeoutIsCurrent(second))
    }

    @Test
    fun timeoutResetClearsStuckInFlightWrite() {
        val q = CompanionDownlinkWriteQueue()
        assertTrue(q.enqueue(listOf(byteArrayOf(1), byteArrayOf(2))))
        assertEquals(1.toByte(), q.nextToWrite()!![0])
        assertTrue(q.enqueue(listOf(byteArrayOf(3))))
        assertEquals(null, q.nextToWrite()) // stuck: callback never arrived
        q.reset() // timeout
        assertTrue(q.isIdle())
        assertTrue(q.enqueue(listOf(byteArrayOf(4))))
        assertEquals(4.toByte(), q.nextToWrite()!![0])
    }
}
