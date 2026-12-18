package com.example.data.companion

/**
 * Companion Protocol v1 event contract (Phase 0). See docs/COMPANION_PROTOCOL.md.
 *
 * Pure Kotlin: no Android framework, transport, storage, memory or history access.
 * The contract is deliberately closed. The only watch-to-phone actions are
 * [CompanionAction.Tap], [CompanionAction.Cancel] (barge-in) and [CompanionAction.Ack].
 * There is no field that can carry memory, chat history, audio, sensor or text payloads.
 */

/** Current envelope schema version. Anything else is rejected. */
internal const val COMPANION_SCHEMA_VERSION: Int = 1

/** Maximum encoded envelope size in bytes (one BLE write burst in a later phase). */
internal const val COMPANION_MAX_ENVELOPE_BYTES: Int = 512

/** Maximum length of a pairing-scoped device id. */
internal const val COMPANION_MAX_DEVICE_ID_LENGTH: Int = 64

/** Maximum length of a TAP target token. */
internal const val COMPANION_MAX_TARGET_LENGTH: Int = 32

/** Largest value of an unsigned 32-bit field (epochId, seq, turn). */
internal const val COMPANION_UINT32_MAX: Long = 0xFFFF_FFFFL

/** Largest TTL: ttlMs is a u16 in the wire format. */
internal const val COMPANION_MAX_TTL_MS: Long = 65_535L

/** How far ahead of the receiver clock a sender timestamp may be before it is rejected. */
internal const val COMPANION_MAX_FUTURE_SKEW_MS: Long = 2_000L

/** Closed set of watch-to-phone actions. Unknown types cannot be represented. */
internal sealed interface CompanionAction {
    /** User tapped the watch. [target] is an optional short opaque token, never text or memory. */
    data class Tap(val target: String? = null) : CompanionAction

    /** Barge-in: stop the in-flight turn. [turn] optionally names the phone turn being cancelled. */
    data class Cancel(val turn: Long? = null) : CompanionAction

    /**
     * Watch confirms it displayed the reply for a TAP. [ackedSeq] is the `seq` of that TAP
     * (Phase 0 has no phone-to-watch sequence of its own), so the gate can tell which TAP it completes.
     */
    data class Ack(val ackedSeq: Long) : CompanionAction
}

/**
 * Versioned event envelope.
 *
 * @property schemaVersion must equal [COMPANION_SCHEMA_VERSION].
 * @property deviceId pairing-scoped random id of the sending watch.
 * @property epochId u32 epoch, incremented by the sender on pair or restart. Monotonic per device.
 * @property seq u32 sequence, strictly increasing per (deviceId, epochId).
 * @property timestampMs sender timestamp in epoch milliseconds (diagnostic only; never trusted for staleness).
 * @property ttlMs how long the event stays valid after the receiver receives it, 1..[COMPANION_MAX_TTL_MS].
 */
internal data class CompanionEnvelope(
    val schemaVersion: Int,
    val deviceId: String,
    val epochId: Long,
    val seq: Long,
    val timestampMs: Long,
    val ttlMs: Long,
    val action: CompanionAction,
)

/** Why an envelope failed structural validation. */
internal enum class CompanionRejectReason {
    UNSUPPORTED_SCHEMA_VERSION,
    INVALID_DEVICE_ID,
    EPOCH_OUT_OF_RANGE,
    SEQ_OUT_OF_RANGE,
    INVALID_TIMESTAMP,
    INVALID_TTL,
    INVALID_PAYLOAD,
    OVERSIZE_ENVELOPE,
}

/** Result of [CompanionEnvelopeValidator.validate]. */
internal sealed interface CompanionValidation {
    data object Valid : CompanionValidation
    data class Invalid(val reason: CompanionRejectReason) : CompanionValidation
}

/** Structural validation shared by binding and the gate. Stateless and side-effect free. */
internal object CompanionEnvelopeValidator {
    private val DEVICE_ID = Regex("^[A-Za-z0-9_-]{1,$COMPANION_MAX_DEVICE_ID_LENGTH}$")
    private val TARGET = Regex("^[A-Za-z0-9_.-]{1,$COMPANION_MAX_TARGET_LENGTH}$")

    /** True for a non-blank, bounded device id made only of ASCII letters, digits, '-' and '_'. */
    fun isValidDeviceId(deviceId: String?): Boolean =
        deviceId != null && DEVICE_ID.matches(deviceId)

    fun validate(envelope: CompanionEnvelope): CompanionValidation {
        fun invalid(reason: CompanionRejectReason) = CompanionValidation.Invalid(reason)
        if (envelope.schemaVersion != COMPANION_SCHEMA_VERSION) {
            return invalid(CompanionRejectReason.UNSUPPORTED_SCHEMA_VERSION)
        }
        if (!isValidDeviceId(envelope.deviceId)) return invalid(CompanionRejectReason.INVALID_DEVICE_ID)
        if (envelope.epochId !in 0..COMPANION_UINT32_MAX) return invalid(CompanionRejectReason.EPOCH_OUT_OF_RANGE)
        if (envelope.seq !in 0..COMPANION_UINT32_MAX) return invalid(CompanionRejectReason.SEQ_OUT_OF_RANGE)
        if (envelope.timestampMs < 0) return invalid(CompanionRejectReason.INVALID_TIMESTAMP)
        if (envelope.ttlMs !in 1..COMPANION_MAX_TTL_MS) return invalid(CompanionRejectReason.INVALID_TTL)
        when (val action = envelope.action) {
            is CompanionAction.Tap ->
                if (action.target != null && !TARGET.matches(action.target)) {
                    return invalid(CompanionRejectReason.INVALID_PAYLOAD)
                }
            is CompanionAction.Cancel ->
                if (action.turn != null && action.turn !in 0..COMPANION_UINT32_MAX) {
                    return invalid(CompanionRejectReason.INVALID_PAYLOAD)
                }
            is CompanionAction.Ack ->
                if (action.ackedSeq !in 0..COMPANION_UINT32_MAX) {
                    return invalid(CompanionRejectReason.INVALID_PAYLOAD)
                }
        }
        if (encodedSizeBytes(envelope) > COMPANION_MAX_ENVELOPE_BYTES) {
            return invalid(CompanionRejectReason.OVERSIZE_ENVELOPE)
        }
        return CompanionValidation.Valid
    }

    /**
     * Upper bound on the encoded size, using the widest canonical JSON form:
     * {"v":1,"dev":"<id>","ep":<u32>,"seq":<u32>,"ts":<ms>,"ttl_ms":<u16>,"type":"cancel","body":{"turn":<u32>}}
     * With valid field bounds this stays far below 512 B; the check guards future field growth.
     */
    fun encodedSizeBytes(envelope: CompanionEnvelope): Int {
        val fixed = """{"v":,"dev":"","ep":,"seq":,"ts":,"ttl_ms":,"type":"","body":{}}""".length
        val numbers = envelope.schemaVersion.toString().length +
            envelope.epochId.toString().length +
            envelope.seq.toString().length +
            envelope.timestampMs.toString().length +
            envelope.ttlMs.toString().length
        val body = when (val action = envelope.action) {
            is CompanionAction.Tap -> 3 + """"target":"""".length + (action.target?.length ?: 0)
            is CompanionAction.Cancel -> 6 + """"turn":""".length + (action.turn?.toString()?.length ?: 4)
            is CompanionAction.Ack -> 3 + """"seq":""".length + action.ackedSeq.toString().length
        }
        return fixed + numbers + envelope.deviceId.length + body
    }
}
