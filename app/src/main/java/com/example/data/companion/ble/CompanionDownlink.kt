package com.example.data.companion.ble

import com.example.data.companion.COMPANION_MAX_ENVELOPE_BYTES
import com.example.data.companion.CompanionEnvelopeValidator
import java.nio.charset.StandardCharsets

/**
 * Companion Protocol v1 — phone-to-watch messages written to characteristic
 * 7b6a0003-4f2d-4c8a-9e31-8b2d5a4c1001 (encrypted WRITE with response).
 *
 * Message set (design reference, Issue #30 P1-B; docs/COMPANION_PROTOCOL.md sections 1, 9, 14):
 *   state{idle|thinking|ready}, reply{turn, text<=280 code points, final}, supersede{turn}.
 * Envelope: {"v":1,"dev":..,"ep":..,"seq":..,"ts":..,"ttl_ms":..,"type":..,"body":{..}}, <= 512 bytes.
 * Frames use the same 4-byte header as watch-to-phone notifications.
 *
 * Pure Kotlin: no Android imports, no logging.
 */
internal val COMPANION_PHONE_CHAR_UUID: java.util.UUID =
    java.util.UUID.fromString("7b6a0003-4f2d-4c8a-9e31-8b2d5a4c1001")

internal const val COMPANION_DOWNLINK_MAX_TEXT_CODEPOINTS: Int = 280

internal enum class CompanionPhoneState(val wire: String) { IDLE("idle"), THINKING("thinking"), READY("ready") }

internal sealed interface CompanionDownlinkMessage {
    data class State(val state: CompanionPhoneState) : CompanionDownlinkMessage
    data class Reply(val turn: Long, val text: String, val final: Boolean) : CompanionDownlinkMessage
    data class Supersede(val turn: Long) : CompanionDownlinkMessage
}

internal data class CompanionDownlinkEnvelope(
    val deviceId: String,
    val epochId: Long,
    val seq: Long,
    val timestampMs: Long,
    val ttlMs: Long,
    val message: CompanionDownlinkMessage,
)

internal object CompanionDownlinkCodec {
    private const val U32_MAX = 0xFFFF_FFFFL

    /** Returns the compact UTF-8 JSON bytes, or throws IllegalArgumentException for invalid input. */
    fun encode(env: CompanionDownlinkEnvelope): ByteArray {
        require(CompanionEnvelopeValidator.isValidDeviceId(env.deviceId)) { "invalid device id" }
        require(env.epochId in 0..U32_MAX && env.seq in 0..U32_MAX) { "ep/seq out of range" }
        require(env.timestampMs >= 0) { "negative timestamp" }
        require(env.ttlMs in 1..65535) { "ttl out of range" }
        val sb = StringBuilder(160)
        sb.append("{\"v\":1,\"dev\":\"").append(env.deviceId)
        sb.append("\",\"ep\":").append(env.epochId)
        sb.append(",\"seq\":").append(env.seq)
        sb.append(",\"ts\":").append(env.timestampMs)
        sb.append(",\"ttl_ms\":").append(env.ttlMs)
        when (val m = env.message) {
            is CompanionDownlinkMessage.State ->
                sb.append(",\"type\":\"state\",\"body\":{\"state\":\"").append(m.state.wire).append("\"}")
            is CompanionDownlinkMessage.Reply -> {
                require(m.turn in 0..U32_MAX) { "turn out of range" }
                require(m.text.codePointCount(0, m.text.length) <= COMPANION_DOWNLINK_MAX_TEXT_CODEPOINTS) {
                    "reply text too long"
                }
                require(wellFormedUtf16(m.text)) { "reply text has unpaired surrogate" }
                sb.append(",\"type\":\"reply\",\"body\":{\"turn\":").append(m.turn)
                sb.append(",\"text\":\"")
                appendEscaped(sb, m.text)
                sb.append("\",\"final\":").append(if (m.final) "true" else "false").append('}')
            }
            is CompanionDownlinkMessage.Supersede -> {
                require(m.turn in 0..U32_MAX) { "turn out of range" }
                sb.append(",\"type\":\"supersede\",\"body\":{\"turn\":").append(m.turn).append('}')
            }
        }
        sb.append('}')
        val bytes = sb.toString().toByteArray(StandardCharsets.UTF_8)
        require(bytes.size <= COMPANION_MAX_ENVELOPE_BYTES) { "envelope exceeds $COMPANION_MAX_ENVELOPE_BYTES bytes" }
        return bytes
    }

    private fun wellFormedUtf16(s: String): Boolean {
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c.isHighSurrogate()) {
                if (i + 1 >= s.length || !s[i + 1].isLowSurrogate()) return false
                i += 2
            } else {
                if (c.isLowSurrogate()) return false
                i++
            }
        }
        return true
    }

    /** Escapes '"', '\\' and control characters (< 0x20) as \u00XX; other characters are raw UTF-8. */
    private fun appendEscaped(sb: StringBuilder, value: String) {
        for (ch in value) {
            when {
                ch == '\\' -> sb.append("\\\\")
                ch == '"' -> sb.append("\\\"")
                ch.code < 0x20 -> sb.append("\\u00").append("%02x".format(ch.code))
                else -> sb.append(ch)
            }
        }
    }
}

/**
 * Phone-side outbound sequencer and framer for phone-to-watch messages.
 * Owns the phone's epoch and seq for this direction (seq starts at 1 per epoch and never wraps).
 */
internal class CompanionDownlinkWriter(
    private var epoch: Long,
    private val ttlMs: Long = 5000L,
) {
    private var nextSeq: Long = 1L
    private var nextFrameId: Int = 0

    @Synchronized
    fun newEpoch(): Boolean {
        if (epoch >= 0xFFFF_FFFFL) return false
        epoch++
        nextSeq = 1L
        return true
    }

    @Synchronized
    fun epoch(): Long = epoch

    /**
     * Encodes [message] and splits it into GATT write packets for the given ATT MTU.
     * Returns null if the sequence space is exhausted or the message is invalid.
     */
    @Synchronized
    fun build(deviceId: String, message: CompanionDownlinkMessage, nowWallMs: Long, mtu: Int): List<ByteArray>? {
        if (nextSeq > 0xFFFF_FFFFL) return null
        val bytes = try {
            CompanionDownlinkCodec.encode(
                CompanionDownlinkEnvelope(deviceId, epoch, nextSeq, nowWallMs.coerceAtLeast(0L), ttlMs, message),
            )
        } catch (_: IllegalArgumentException) {
            return null
        }
        nextSeq++
        val clamped = mtu.coerceIn(COMPANION_BLE_MIN_MTU, COMPANION_BLE_MAX_MTU)
        val packets = CompanionFrameCodec.chunk(bytes, nextFrameId, clamped - COMPANION_ATT_HEADER_BYTES)
        nextFrameId = (nextFrameId + 1) and 0xFF
        return packets
    }
}

/**
 * Sequential GATT write queue: one write-with-response in flight at a time, next chunk only
 * after the previous write completed successfully. A failed write aborts the rest of that frame
 * and all queued frames (a partial frame would only time out on the watch).
 */
internal class CompanionDownlinkWriteQueue(private val maxQueuedFrames: Int = 8) {
    private val frames = ArrayDeque<List<ByteArray>>()
    private var current: List<ByteArray>? = null
    private var index = 0
    var droppedFrames: Int = 0
        private set

    @Synchronized
    fun enqueue(packets: List<ByteArray>): Boolean {
        if (packets.isEmpty()) return false
        val queued = frames.size + (if (current != null) 1 else 0)
        if (queued >= maxQueuedFrames) {
            droppedFrames++
            return false
        }
        frames.addLast(packets)
        return true
    }

    /** Returns the next packet to write, or null if a write is in flight or nothing is queued. */
    @Synchronized
    fun nextToWrite(): ByteArray? {
        if (inFlight) return null
        if (current == null) {
            current = frames.removeFirstOrNull() ?: return null
            index = 0
        }
        inFlight = true
        return current!![index]
    }

    private var inFlight = false

    /** Reports completion of the in-flight write. Returns true if more packets remain. */
    @Synchronized
    fun onWriteComplete(success: Boolean): Boolean {
        if (!inFlight) return false
        inFlight = false
        val cur = current ?: return false
        if (!success) {
            droppedFrames += 1 + frames.size
            current = null
            frames.clear()
            return false
        }
        index++
        if (index >= cur.size) current = null
        return current != null || frames.isNotEmpty()
    }

    @Synchronized
    fun reset() {
        frames.clear()
        current = null
        index = 0
        inFlight = false
    }

    @Synchronized
    fun isIdle(): Boolean = current == null && frames.isEmpty() && !inFlight
}

/**
 * Pure bookkeeping for the phone-to-watch GATT write path (unit-testable without Android):
 * - which GATT handle is the active connection (stale callbacks from older handles are ignored),
 * - generations for the in-flight write timeout (a timeout only acts on the write it was armed for).
 */
internal class CompanionDownlinkLinkGuard<T : Any> {
    var active: T? = null
        private set
    private var generation: Long = 0

    @Synchronized
    fun setActive(gatt: T?) {
        active = gatt
        generation++
    }

    /** True if [gatt] belongs to the current connection. A null active handle accepts nothing. */
    @Synchronized
    fun isCurrent(gatt: T?): Boolean = gatt != null && gatt === active

    /**
     * True if a callback from [gatt] refers to an older connection while a newer one is active.
     * When nothing is active, the callback is treated as belonging to the link being torn down.
     */
    @Synchronized
    fun isStale(gatt: T?): Boolean = active != null && gatt !== active

    /** Arms a timeout for a newly started write; returns its generation. */
    @Synchronized
    fun armTimeout(): Long = ++generation

    /** Cancels any armed timeout (write completed or link reset). */
    @Synchronized
    fun cancelTimeout() {
        generation++
    }

    /** True if the timeout armed with [gen] is still the current one. */
    @Synchronized
    fun timeoutIsCurrent(gen: Long): Boolean = gen == generation
}

/** Result of trying to start the next phone-to-watch chunk write. */
internal enum class CompanionWriteStart { STARTED, BUSY_OR_IDLE, FAILED }

/** sendToWatch() reports success only if the message started or is queued behind an in-flight write. */
internal fun companionDownlinkSendAccepted(start: CompanionWriteStart): Boolean =
    start != CompanionWriteStart.FAILED
