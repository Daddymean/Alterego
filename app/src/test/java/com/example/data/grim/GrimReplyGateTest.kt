package com.example.data.grim

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GrimReplyGateTest {
    private val gate = GrimReplyGate()
    private val events = mutableListOf<String>()
    private val current = GrimExchange("Shipping is 20", "$82")
    private val old = GrimExchange("Shipping is 12", "$90")

    private suspend fun send(ticket: GrimReplyGate.Ticket, turn: GrimExchange) =
        gate.deliver(ticket, turn, emptyList(),
            save = { events.add("save " + it.last().reply) },
            publish = { events.add("publish " + it.last().reply) },
        )

    @Test fun lateCompletionAndDuplicateDeliverOnlyTheCorrection() = runBlocking {
        val first = gate.begin()
        val second = gate.begin()
        assertTrue(second.sequence > first.sequence)
        gate.cancel(first)
        assertTrue(send(second, current))
        assertFalse(send(first, old))
        assertFalse(send(second, current))
        assertEquals(listOf("save $82", "publish $82"), events)
    }

    @Test fun newerTicketRetiresLateReplyEvenWithoutExplicitCancellation() = runBlocking {
        val first = gate.begin()
        val oldStarted = CompletableDeferred<Unit>()
        val finishOld = CompletableDeferred<Unit>()
        val late = async {
            oldStarted.complete(Unit)
            finishOld.await()
            send(first, old)
        }
        try {
            oldStarted.await()
            val second = gate.begin()
            assertTrue(send(second, current))
            finishOld.complete(Unit)
            assertFalse(late.await())
            assertFalse(send(second, current))
            assertEquals(listOf("save $82", "publish $82"), events)
        } finally {
            finishOld.complete(Unit)
        }
    }

    @Test fun cancellationAndOtherScreensCannotConsumeTheCurrentTicket() = runBlocking {
        val ticket = gate.begin()
        assertFalse(send(GrimReplyGate().begin(), old))
        gate.cancel(ticket)
        assertFalse(send(ticket, old))
        assertTrue(events.isEmpty())
    }

    @Test fun failureConsumesTicketWithoutPublicationAndFreshRetryWorks() = runBlocking {
        val ticket = gate.begin()
        val failure = runCatching {
            gate.deliver(ticket, old, emptyList(), { error("disk") }, { events.add("published") })
        }
        assertEquals("disk", failure.exceptionOrNull()?.message)
        assertFalse(send(ticket, old))
        assertTrue(events.isEmpty())
        assertTrue(send(gate.begin(), current))
    }

    @Test fun duplicateDuringSuspendedWriteCannotCommitOrStartAnotherTurn() = runBlocking {
        val ticket = gate.begin()
        val entered = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        val result = async {
            gate.deliver(ticket, current, List(GRIM_HISTORY_LIMIT) { old }, {
                entered.complete(Unit)
                finish.await()
            }, {
                assertEquals(GRIM_HISTORY_LIMIT, it.size)
                assertEquals(current, it.last())
                events.add("published")
            })
        }
        try {
            entered.await()
            assertFalse(send(ticket, old))
            assertTrue(runCatching { gate.begin() }.isFailure)
            assertTrue(events.isEmpty())
        } finally {
            finish.complete(Unit)
        }
        assertTrue(result.await())
        assertEquals(listOf("published"), events)
    }

    @Test fun blankOutputNeverReachesStorageOrConsumers() = runBlocking {
        val ticket = gate.begin()
        assertTrue(runCatching { send(ticket, current.copy(reply = " ")) }.isFailure)
        assertFalse(send(ticket, current))
        assertTrue(events.isEmpty())
    }
}
