package com.example.data.companion

/**
 * Phone-side receiver gate for Companion Protocol v1 (Phase 0). See docs/COMPANION_PROTOCOL.md.
 *
 * Deterministic: time only enters through the explicit [receive] parameters, or injected clocks:
 * [clock] (receiver monotonic milliseconds, used for receipt age and TTL) and [wallClock]
 * (receiver wall-clock epoch milliseconds, used only for the future-skew check). The gate holds no references to memory stores,
 * chat history, storage, radios or Android APIs; accepted events are returned to the caller,
 * which decides what a TAP means.
 *
 * All public members are synchronized, so concurrent callers observe one serial order.
 */
internal class CompanionGate(
    private val clock: () -> Long = { 0L },
    private val wallClock: () -> Long = { 0L },
    private val maxFutureSkewMs: Long = COMPANION_MAX_FUTURE_SKEW_MS,
) {
    /** Lifecycle of the bound device's current epoch. */
    enum class Phase {
        /** No device bound. Every event is dropped. */
        UNBOUND,
        /** Device bound, no epoch seen yet. */
        IDLE,
        /** A TAP is the latest accepted action of the current epoch. */
        ACTIVE,
        /** The current epoch was cancelled by barge-in; later events of that epoch are dropped. */
        CANCELLED,
    }

    /** Immutable view of the gate state. */
    data class Snapshot(
        val boundDeviceId: String?,
        val phase: Phase,
        val currentEpochId: Long?,
        /** Highest seq accepted in [currentEpochId]; null if none accepted yet. */
        val lastAcceptedSeq: Long?,
        val activeTapEpochId: Long?,
        val activeTapSeq: Long?,
    )

    /** Why an otherwise valid event was dropped by the gate. */
    enum class DropReason {
        NO_DEVICE_BOUND,
        DEVICE_MISMATCH,
        INVALID_RECEIPT_TIME,
        FUTURE_TIMESTAMP,
        EXPIRED_TTL,
        OLD_EPOCH,
        DUPLICATE,
        OUT_OF_ORDER,
        EPOCH_CANCELLED,
        ACK_WITHOUT_ACTIVE_TAP,
        /** The ACK names a seq other than the active TAP's seq (for example a late ACK for a superseded TAP). */
        ACK_MISMATCH,
    }

    /** Outcome of one received event, with the state after processing. */
    sealed interface Decision {
        val snapshot: Snapshot

        /** Accepted. [supersededEpochId] is set when this event started a newer epoch. */
        data class Accepted(
            val action: CompanionAction,
            val epochId: Long,
            val seq: Long,
            val supersededEpochId: Long?,
            override val snapshot: Snapshot,
        ) : Decision

        /** Failed structural validation. State unchanged. */
        data class Rejected(val reason: CompanionRejectReason, override val snapshot: Snapshot) : Decision

        /** Valid but not applicable now. State unchanged. */
        data class Dropped(val reason: DropReason, override val snapshot: Snapshot) : Decision
    }

    private var boundDeviceId: String? = null
    private var phase = Phase.UNBOUND
    private var currentEpochId: Long? = null
    private var lastAcceptedSeq: Long? = null
    private var activeTapEpochId: Long? = null
    private var activeTapSeq: Long? = null

    /**
     * Binds the single companion device. Rebinding (same or different id) resets all epoch,
     * sequence and cancellation state, so no state carries across a pairing.
     * @return false, with state unchanged, if [deviceId] is invalid.
     */
    @Synchronized
    fun bind(deviceId: String): Boolean {
        if (!CompanionEnvelopeValidator.isValidDeviceId(deviceId)) return false
        boundDeviceId = deviceId
        resetEpochState(Phase.IDLE)
        return true
    }

    /** Unbinds the device and forgets all per-device state. */
    @Synchronized
    fun unbind() {
        boundDeviceId = null
        resetEpochState(Phase.UNBOUND)
    }

    @Synchronized
    fun snapshot(): Snapshot = Snapshot(
        boundDeviceId, phase, currentEpochId, lastAcceptedSeq, activeTapEpochId, activeTapSeq,
    )

    /** Receives [envelope] using the injected monotonic clock for receipt/processing and [wallClock] for skew. */
    fun receive(envelope: CompanionEnvelope): Decision = clock().let { receive(envelope, it, it, wallClock()) }

    /**
     * Processes one event.
     *
     * @param receivedAtMs receiver monotonic time when the event arrived.
     * @param nowMs receiver monotonic time when it is processed (defaults to [receivedAtMs]).
     * @param nowWallMs receiver wall-clock time in epoch milliseconds, used only for the
     *   future-skew check against the sender's epoch-ms [CompanionEnvelope.timestampMs].
     */
    @Synchronized
    fun receive(
        envelope: CompanionEnvelope,
        receivedAtMs: Long,
        nowMs: Long = receivedAtMs,
        nowWallMs: Long,
    ): Decision {
        fun dropped(reason: DropReason) = Decision.Dropped(reason, snapshot())

        // 1. Structure.
        val validation = CompanionEnvelopeValidator.validate(envelope)
        if (validation is CompanionValidation.Invalid) return Decision.Rejected(validation.reason, snapshot())

        // 2. Device isolation.
        val bound = boundDeviceId ?: return dropped(DropReason.NO_DEVICE_BOUND)
        if (envelope.deviceId != bound) return dropped(DropReason.DEVICE_MISMATCH)

        // 3. Freshness. Receipt age and TTL use the receiver's monotonic clock; the future-skew
        // guard compares the sender's epoch-ms timestamp with the receiver's wall clock.
        if (receivedAtMs < 0 || nowMs < receivedAtMs) return dropped(DropReason.INVALID_RECEIPT_TIME)
        if (envelope.timestampMs - nowWallMs > maxFutureSkewMs) return dropped(DropReason.FUTURE_TIMESTAMP)
        if (nowMs - receivedAtMs > envelope.ttlMs) return dropped(DropReason.EXPIRED_TTL)

        // 4. Epoch and sequence ordering.
        val current = currentEpochId
        val startsNewEpoch = current == null || envelope.epochId > current
        if (current != null && envelope.epochId < current) return dropped(DropReason.OLD_EPOCH)
        if (!startsNewEpoch) {
            val last = lastAcceptedSeq
            if (last != null && envelope.seq == last) return dropped(DropReason.DUPLICATE)
            if (last != null && envelope.seq < last) return dropped(DropReason.OUT_OF_ORDER)
            if (phase == Phase.CANCELLED && envelope.action !is CompanionAction.Cancel) {
                return dropped(DropReason.EPOCH_CANCELLED)
            }
        }
        if (envelope.action is CompanionAction.Ack && (startsNewEpoch || activeTapEpochId != envelope.epochId)) {
            return dropped(DropReason.ACK_WITHOUT_ACTIVE_TAP)
        }
        if (envelope.action is CompanionAction.Ack && envelope.action.ackedSeq != activeTapSeq) {
            return dropped(DropReason.ACK_MISMATCH)
        }

        // 5. Apply.
        val superseded = if (startsNewEpoch) current else null
        if (startsNewEpoch) {
            currentEpochId = envelope.epochId
            activeTapEpochId = null
            activeTapSeq = null
        }
        lastAcceptedSeq = envelope.seq
        when (envelope.action) {
            is CompanionAction.Tap -> {
                phase = Phase.ACTIVE
                activeTapEpochId = envelope.epochId
                activeTapSeq = envelope.seq
            }
            is CompanionAction.Cancel -> {
                phase = Phase.CANCELLED
                activeTapEpochId = null
                activeTapSeq = null
            }
            is CompanionAction.Ack -> {
                // The watch displayed the reply; the tap is complete.
                phase = Phase.IDLE
                activeTapEpochId = null
                activeTapSeq = null
            }
        }
        return Decision.Accepted(envelope.action, envelope.epochId, envelope.seq, superseded, snapshot())
    }

    private fun resetEpochState(newPhase: Phase) {
        phase = newPhase
        currentEpochId = null
        lastAcceptedSeq = null
        activeTapEpochId = null
        activeTapSeq = null
    }
}
