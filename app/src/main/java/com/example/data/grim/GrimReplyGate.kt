package com.example.data.grim

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * Per-chat delivery boundary for final engine replies. The engine owns response
 * policy and review. A ticket is valid once, in the issuing screen only.
 * Starting a newer turn retires any waiting result. A claimed disk write is
 * the point of no return, so a new turn must wait until publication finishes.
 */
internal class GrimReplyGate {
    internal class Ticket internal constructor(val sequence: Long)

    private var sequence = 0L
    private var pending: Ticket? = null
    private var saving = false

    @Synchronized
    fun begin(): Ticket {
        check(!saving)
        return Ticket(++sequence).also { pending = it }
    }

    @Synchronized
    fun cancel(ticket: Ticket) {
        if (pending === ticket) pending = null
    }

    @Synchronized
    private fun claim(ticket: Ticket): Boolean {
        if (pending !== ticket) return false
        pending = null
        saving = true
        return true
    }

    suspend fun deliver(
        ticket: Ticket,
        turn: GrimExchange,
        history: List<GrimExchange>,
        save: suspend (List<GrimExchange>) -> Unit,
        publish: (List<GrimExchange>) -> Unit,
    ): Boolean {
        currentCoroutineContext().ensureActive()
        if (!claim(ticket)) return false
        try {
            require(turn.reply.isNotBlank())
            val next = (history + turn).takeLast(GRIM_HISTORY_LIMIT)
            currentCoroutineContext().ensureActive()
            save(next)
            currentCoroutineContext().ensureActive()
            // UI and any future speech output must observe only this callback.
            publish(next)
            return true
        } finally {
            synchronized(this) { saving = false }
        }
    }
}
