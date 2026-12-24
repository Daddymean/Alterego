package com.example.data.companion.ble

import com.example.data.companion.COMPANION_MAX_ENVELOPE_BYTES
import com.example.data.companion.COMPANION_MAX_TTL_MS
import com.example.data.companion.COMPANION_SCHEMA_VERSION
import com.example.data.companion.COMPANION_UINT32_MAX
import com.example.data.companion.CompanionEnvelopeValidator
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.util.UUID

/** Phone -> watch GATT characteristic (WRITE with encryption). */
internal val COMPANION_PHONE_CHAR_UUID: UUID =
    UUID.fromString("7b6a0003-4f2d-4c8a-9e31-8b2d5a4c1001")

internal const val COMPANION_MAX_REPLY_CODEPOINTS: Int = 280
internal const val COMPANION_MAX_SOMATIC_LABEL_LEN: Int = 48

internal enum class CompanionWatchState(val wire: String) {
    IDLE("idle"),
    LISTENING("listening"),
    THINKING("thinking"),
    READY("ready");

    companion object {
        fun fromWire(value: String): CompanionWatchState? = entries.firstOrNull { it.wire == value }
    }
}

internal enum class CompanionSomaticCue(val wire: String, val defaultEdge: String, val defaultHaptic: Int) {
    BUY("buy", "#43A96E", 2),
    NEGOTIATE("negotiate", "#D6A11E", 1),
    PASS("pass", "#D64545", 3),
    CAUTION("caution", "#4299DC", 1);

    companion object {
        fun fromWire(value: String): CompanionSomaticCue? = entries.firstOrNull { it.wire == value }
    }
}

internal sealed interface CompanionDownlinkAction {
    data class State(val state: CompanionWatchState) : CompanionDownlinkAction
    data class Reply(val turn: Long, val text: String, val final: Boolean) : CompanionDownlinkAction
    data class Supersede(val turn: Long) : CompanionDownlinkAction
    data class Somatic(
        val turn: Long,
        val cue: CompanionSomaticCue,
        val haptic: Int,
        val edge: String,
        val label: String,
    ) : CompanionDownlinkAction
}

internal data class CompanionDownlinkEnvelope(
    val schemaVersion: Int,
    val deviceId: String,
    val epochId: Long,
    val seq: Long,
    val timestampMs: Long,
    val ttlMs: Long,
    val action: CompanionDownlinkAction,
)

internal object CompanionDownlinkCodec {
    private val HEX_COLOR = Regex("^#[0-9A-Fa-f]{6}$")

    sealed interface DecodeResult {
        data class Ok(val envelope: CompanionDownlinkEnvelope) : DecodeResult
        data class Error(val message: String) : DecodeResult
    }

    private fun validate(env: CompanionDownlinkEnvelope): String? {
        if (env.schemaVersion != COMPANION_SCHEMA_VERSION) return "unsupported schema version"
        if (!CompanionEnvelopeValidator.isValidDeviceId(env.deviceId)) return "invalid deviceId"
        if (env.epochId !in 0..COMPANION_UINT32_MAX) return "epoch out of range"
        if (env.seq !in 0..COMPANION_UINT32_MAX) return "seq out of range"
        if (env.timestampMs < 0L) return "invalid timestamp"
        if (env.ttlMs !in 1..COMPANION_MAX_TTL_MS) return "invalid ttl"
        when (val a = env.action) {
            is CompanionDownlinkAction.State -> Unit
            is CompanionDownlinkAction.Reply -> {
                if (a.turn !in 0..COMPANION_UINT32_MAX) return "turn out of range"
                if (a.text.codePointCount(0, a.text.length) > COMPANION_MAX_REPLY_CODEPOINTS) return "reply text too long"
            }
            is CompanionDownlinkAction.Supersede -> {
                if (a.turn !in 0..COMPANION_UINT32_MAX) return "turn out of range"
            }
            is CompanionDownlinkAction.Somatic -> {
                if (a.turn !in 0..COMPANION_UINT32_MAX) return "turn out of range"
                if (a.haptic !in 1..3) return "haptic out of range"
                if (!HEX_COLOR.matches(a.edge)) return "invalid edge color"
                if (a.label.isEmpty() || a.label.length > COMPANION_MAX_SOMATIC_LABEL_LEN) return "invalid label"
            }
        }
        return null
    }

    fun encode(env: CompanionDownlinkEnvelope): ByteArray {
        val err = validate(env)
        require(err == null) { "Invalid downlink envelope: $err" }
        val sb = StringBuilder(192)
        sb.append("{\"v\":").append(env.schemaVersion)
        sb.append(",\"dev\":\"").appendEscapedJson(env.deviceId)
        sb.append("\",\"ep\":").append(env.epochId)
        sb.append(",\"seq\":").append(env.seq)
        sb.append(",\"ts\":").append(env.timestampMs)
        sb.append(",\"ttl_ms\":").append(env.ttlMs)
        when (val a = env.action) {
            is CompanionDownlinkAction.State -> {
                sb.append(",\"type\":\"state\",\"body\":{\"state\":\"").append(a.state.wire).append("\"}")
            }
            is CompanionDownlinkAction.Reply -> {
                sb.append(",\"type\":\"reply\",\"body\":{\"turn\":").append(a.turn)
                sb.append(",\"text\":\"").appendEscapedJson(a.text)
                sb.append("\",\"final\":").append(a.final).append('}')
            }
            is CompanionDownlinkAction.Supersede -> {
                sb.append(",\"type\":\"supersede\",\"body\":{\"turn\":").append(a.turn).append('}')
            }
            is CompanionDownlinkAction.Somatic -> {
                sb.append(",\"type\":\"somatic\",\"body\":{\"turn\":").append(a.turn)
                sb.append(",\"cue\":\"").append(a.cue.wire)
                sb.append("\",\"haptic\":").append(a.haptic)
                sb.append(",\"edge\":\"").append(a.edge)
                sb.append("\",\"label\":\"").appendEscapedJson(a.label).append("\"}")
            }
        }
        sb.append('}')
        val bytes = sb.toString().toByteArray(StandardCharsets.UTF_8)
        require(bytes.size <= COMPANION_MAX_ENVELOPE_BYTES) { "Downlink envelope exceeds $COMPANION_MAX_ENVELOPE_BYTES bytes" }
        return bytes
    }

    fun decode(bytes: ByteArray): DecodeResult {
        if (bytes.isEmpty() || bytes.size > COMPANION_MAX_ENVELOPE_BYTES) {
            return DecodeResult.Error("oversize payload")
        }
        val text = try {
            StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
                .toString()
        } catch (_: CharacterCodingException) {
            return DecodeResult.Error("invalid utf8")
        }

        val root = try {
            StrictObjectParser(text).parseRoot()
        } catch (e: IllegalArgumentException) {
            return DecodeResult.Error(e.message ?: "malformed json")
        }

        val allowedTop = setOf("v", "dev", "ep", "seq", "ts", "ttl_ms", "type", "body")
        for (k in root.keys) {
            if (k !in allowedTop) return DecodeResult.Error("unknown field $k")
        }
        val v = (root["v"] as? JVal.IntNum)?.value?.toInt() ?: return DecodeResult.Error("missing/invalid v")
        val dev = (root["dev"] as? JVal.Str)?.value ?: return DecodeResult.Error("missing/invalid dev")
        val ep = (root["ep"] as? JVal.IntNum)?.value ?: return DecodeResult.Error("missing/invalid ep")
        val seq = (root["seq"] as? JVal.IntNum)?.value ?: return DecodeResult.Error("missing/invalid seq")
        val ts = (root["ts"] as? JVal.IntNum)?.value ?: return DecodeResult.Error("missing/invalid ts")
        val ttl = (root["ttl_ms"] as? JVal.IntNum)?.value ?: return DecodeResult.Error("missing/invalid ttl_ms")
        val type = (root["type"] as? JVal.Str)?.value ?: return DecodeResult.Error("missing/invalid type")
        val body = (root["body"] as? JVal.Obj)?.fields ?: return DecodeResult.Error("missing/invalid body")

        val action: CompanionDownlinkAction = when (type) {
            "state" -> {
                if (body.keys != setOf("state")) return DecodeResult.Error("invalid state body fields")
                val stateStr = (body["state"] as? JVal.Str)?.value ?: return DecodeResult.Error("invalid state")
                val st = CompanionWatchState.fromWire(stateStr) ?: return DecodeResult.Error("unknown state")
                CompanionDownlinkAction.State(st)
            }
            "reply" -> {
                if (body.keys != setOf("turn", "text", "final")) return DecodeResult.Error("invalid reply body fields")
                val turn = (body["turn"] as? JVal.IntNum)?.value ?: return DecodeResult.Error("invalid turn")
                val replyText = (body["text"] as? JVal.Str)?.value ?: return DecodeResult.Error("invalid text")
                val isFinal = (body["final"] as? JVal.Bool)?.value ?: return DecodeResult.Error("invalid final")
                CompanionDownlinkAction.Reply(turn, replyText, isFinal)
            }
            "supersede" -> {
                if (body.keys != setOf("turn")) return DecodeResult.Error("invalid supersede body fields")
                val turn = (body["turn"] as? JVal.IntNum)?.value ?: return DecodeResult.Error("invalid turn")
                CompanionDownlinkAction.Supersede(turn)
            }
            "somatic" -> {
                if (body.keys != setOf("turn", "cue", "haptic", "edge", "label")) {
                    return DecodeResult.Error("invalid somatic body fields")
                }
                val turn = (body["turn"] as? JVal.IntNum)?.value ?: return DecodeResult.Error("invalid turn")
                val cueStr = (body["cue"] as? JVal.Str)?.value ?: return DecodeResult.Error("invalid cue")
                val cue = CompanionSomaticCue.fromWire(cueStr) ?: return DecodeResult.Error("unknown cue")
                val haptic = (body["haptic"] as? JVal.IntNum)?.value?.toInt() ?: return DecodeResult.Error("invalid haptic")
                val edge = (body["edge"] as? JVal.Str)?.value ?: return DecodeResult.Error("invalid edge")
                val label = (body["label"] as? JVal.Str)?.value ?: return DecodeResult.Error("invalid label")
                CompanionDownlinkAction.Somatic(turn, cue, haptic, edge, label)
            }
            else -> return DecodeResult.Error("unknown type $type")
        }

        val env = CompanionDownlinkEnvelope(v, dev, ep, seq, ts, ttl, action)
        val err = validate(env)
        if (err != null) return DecodeResult.Error(err)
        return DecodeResult.Ok(env)
    }

    private fun StringBuilder.appendEscapedJson(s: String): StringBuilder {
        for (ch in s) {
            when (ch) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\b' -> append("\\b")
                '\u000C' -> append("\\f")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (ch.code < 0x20) {
                    append(String.format("\\u%04x", ch.code))
                } else append(ch)
            }
        }
        return this
    }

    private sealed interface JVal {
        data class Str(val value: String) : JVal
        data class IntNum(val value: Long) : JVal
        data class Bool(val value: Boolean) : JVal
        data class Obj(val fields: Map<String, JVal>) : JVal
    }

    private class StrictObjectParser(private val src: String) {
        private var pos = 0

        fun parseRoot(): Map<String, JVal> {
            skipWs()
            val obj = parseObj(depth = 1)
            skipWs()
            require(pos == src.length) { "trailing content" }
            return obj.fields
        }

        private fun parseObj(depth: Int): JVal.Obj {
            require(depth <= 2) { "nesting too deep" }
            expect('{')
            skipWs()
            val map = LinkedHashMap<String, JVal>()
            if (peek() == '}') {
                pos++
                return JVal.Obj(map)
            }
            while (true) {
                skipWs()
                val key = parseStr().value
                require(!map.containsKey(key)) { "duplicate field $key" }
                skipWs()
                expect(':')
                skipWs()
                val value = when (peek()) {
                    '"' -> parseStr()
                    '{' -> parseObj(depth + 1)
                    't', 'f' -> parseBool()
                    in '0'..'9' -> parseNonNegInt()
                    else -> throw IllegalArgumentException("unexpected token")
                }
                map[key] = value
                skipWs()
                when (peek()) {
                    ',' -> pos++
                    '}' -> {
                        pos++
                        return JVal.Obj(map)
                    }
                    else -> throw IllegalArgumentException("expected comma or }")
                }
            }
        }

        private fun parseStr(): JVal.Str {
            expect('"')
            val sb = StringBuilder()
            while (pos < src.length) {
                val ch = src[pos++]
                when {
                    ch == '"' -> return JVal.Str(sb.toString())
                    ch.code < 0x20 -> throw IllegalArgumentException("unescaped control char")
                    ch == '\\' -> {
                        require(pos < src.length) { "truncated escape" }
                        when (val esc = src[pos++]) {
                            '"', '\\', '/' -> sb.append(esc)
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                require(pos + 4 <= src.length) { "truncated unicode escape" }
                                val code = src.substring(pos, pos + 4).toIntOrNull(16)
                                    ?: throw IllegalArgumentException("invalid hex escape")
                                pos += 4
                                sb.append(code.toChar())
                            }
                            else -> throw IllegalArgumentException("invalid escape")
                        }
                    }
                    else -> sb.append(ch)
                }
            }
            throw IllegalArgumentException("unterminated string")
        }

        private fun parseNonNegInt(): JVal.IntNum {
            val start = pos
            while (pos < src.length && src[pos] in '0'..'9') pos++
            require(pos > start) { "expected integer" }
            val next = peek()
            require(next != '.' && next != 'e' && next != 'E') { "floats not allowed" }
            val raw = src.substring(start, pos)
            if (raw.length > 1 && raw[0] == '0') throw IllegalArgumentException("leading zero")
            val num = raw.toLongOrNull() ?: throw IllegalArgumentException("integer overflow")
            return JVal.IntNum(num)
        }

        private fun parseBool(): JVal.Bool = when {
            src.startsWith("true", pos) -> {
                pos += 4
                JVal.Bool(true)
            }
            src.startsWith("false", pos) -> {
                pos += 5
                JVal.Bool(false)
            }
            else -> throw IllegalArgumentException("invalid boolean")
        }

        private fun peek(): Char? = src.getOrNull(pos)

        private fun expect(ch: Char) {
            require(peek() == ch) { "expected $ch" }
            pos++
        }

        private fun skipWs() {
            while (pos < src.length && (src[pos] == ' ' || src[pos] == '\t' || src[pos] == '\n' || src[pos] == '\r')) {
                pos++
            }
        }
    }
}

/**
 * Sequential GATT chunk write queue for phone-to-watch downlink frames.
 * Only one chunk is in flight at a time; advancing happens on onCharacteristicWrite.
 */
internal class CompanionOutboundQueue(
    private val phoneDeviceId: String,
    private val wallClock: () -> Long = { System.currentTimeMillis() },
    private val defaultTtlMs: Long = 5_000L,
) {
    private data class QueuedChunk(val turn: Long?, val bytes: ByteArray)

    private var epoch = 1L
    private var seq = 0L
    private var frameId = 0
    private var snapshotId = 0
    private val pending = ArrayDeque<QueuedChunk>()
    private var inFlight = false

    @Synchronized
    fun startNewEpoch() {
        epoch++
        seq = 0L
        pending.clear()
        inFlight = false
    }

    @Synchronized
    fun enqueueCompSnapshot(
        snapshotUtf8: ByteArray,
        attMtu: Int = COMPANION_BLE_REQUESTED_MTU,
    ): Int {
        val clampedMtu = attMtu.coerceIn(COMPANION_BLE_MIN_MTU, COMPANION_BLE_MAX_MTU)
        val chunks = CompanionCompSyncCodec.chunk(
            payload = snapshotUtf8,
            snapshotId = snapshotId and 0xFF,
            maxNotificationPayloadBytes = clampedMtu - COMPANION_ATT_HEADER_BYTES,
        )
        snapshotId = (snapshotId + 1) and 0xFF
        for (chunk in chunks) {
            pending.addLast(QueuedChunk(turn = null, bytes = chunk))
        }
        return chunks.size
    }

    @Synchronized
    fun enqueue(action: CompanionDownlinkAction, attMtu: Int = COMPANION_BLE_REQUESTED_MTU): Int {
        val turn = when (action) {
            is CompanionDownlinkAction.Reply -> action.turn
            is CompanionDownlinkAction.Somatic -> action.turn
            is CompanionDownlinkAction.Supersede -> action.turn
            is CompanionDownlinkAction.State -> null
        }
        if (action is CompanionDownlinkAction.Supersede) {
            val iterator = pending.iterator()
            var isFirst = true
            while (iterator.hasNext()) {
                val item = iterator.next()
                // Never drop the chunk currently in flight; drop any remaining unsent chunks for the superseded turn.
                if (!(isFirst && inFlight) && item.turn == action.turn) {
                    iterator.remove()
                }
                isFirst = false
            }
        }
        val env = CompanionDownlinkEnvelope(
            schemaVersion = COMPANION_SCHEMA_VERSION,
            deviceId = phoneDeviceId,
            epochId = epoch,
            seq = ++seq,
            timestampMs = wallClock(),
            ttlMs = defaultTtlMs,
            action = action,
        )
        val payload = CompanionDownlinkCodec.encode(env)
        val clampedMtu = attMtu.coerceIn(COMPANION_BLE_MIN_MTU, COMPANION_BLE_MAX_MTU)
        val chunks = CompanionFrameCodec.chunk(
            payload = payload,
            frameId = frameId and 0xFF,
            maxNotificationPayloadBytes = clampedMtu - COMPANION_ATT_HEADER_BYTES,
        )
        frameId = (frameId + 1) and 0xFF
        for (chunk in chunks) {
            pending.addLast(QueuedChunk(turn, chunk))
        }
        return chunks.size
    }

    @Synchronized
    fun nextChunkToSend(): ByteArray? {
        if (inFlight) return null
        val first = pending.firstOrNull() ?: return null
        inFlight = true
        return first.bytes
    }

    @Synchronized
    fun onChunkWritten(success: Boolean): ByteArray? {
        if (!inFlight) return null
        inFlight = false
        if (!success) {
            pending.clear()
            return null
        }
        if (pending.isNotEmpty()) pending.removeFirst()
        val next = pending.firstOrNull() ?: return null
        inFlight = true
        return next.bytes
    }

    @Synchronized
    fun hasPending(): Boolean = pending.isNotEmpty()

    @Synchronized
    fun reset() {
        pending.clear()
        inFlight = false
    }
}

internal const val COMPANION_COMP_SYNC_MAGIC_V1: Byte = 0xC2.toByte()
internal const val COMPANION_COMP_FLAG_START: Int = 0x01
internal const val COMPANION_COMP_FLAG_END: Int = 0x02
internal const val COMPANION_MAX_COMP_SNAPSHOT_BYTES: Int = 4096

/**
 * 0xC2 chunked framing for pushing `/comp export` offline triage snapshots
 * (up to 4096 UTF-8 bytes) to the watch over encrypted `7b6a0003-...` writes.
 *
 * Header: `[0xC2, snapshotId, flags, seq]`. At MTU 23 (16 B/chunk), 256 chunks
 * (`seq = 0..255`) carry the full 4096-byte snapshot budget.
 */
internal object CompanionCompSyncCodec {
    fun chunk(
        payload: ByteArray,
        snapshotId: Int,
        maxNotificationPayloadBytes: Int,
    ): List<ByteArray> {
        require(payload.isNotEmpty()) { "comp snapshot payload must not be empty" }
        require(payload.size <= COMPANION_MAX_COMP_SNAPSHOT_BYTES) {
            "comp snapshot exceeds $COMPANION_MAX_COMP_SNAPSHOT_BYTES bytes"
        }
        require(snapshotId in 0..255) { "snapshotId out of range" }
        val dataCap = maxNotificationPayloadBytes - COMPANION_FRAME_HEADER_BYTES
        require(dataCap >= 1) { "MTU too small for 0xC2 header" }

        val totalChunks = (payload.size + dataCap - 1) / dataCap
        require(totalChunks in 1..256) { "comp snapshot exceeds 256-chunk limit" }

        val result = ArrayList<ByteArray>(totalChunks)
        var offset = 0
        for (i in 0 until totalChunks) {
            val len = minOf(dataCap, payload.size - offset)
            var flags = 0
            if (i == 0) flags = flags or COMPANION_COMP_FLAG_START
            if (i == totalChunks - 1) flags = flags or COMPANION_COMP_FLAG_END
            val pkt = ByteArray(COMPANION_FRAME_HEADER_BYTES + len)
            pkt[0] = COMPANION_COMP_SYNC_MAGIC_V1
            pkt[1] = snapshotId.toByte()
            pkt[2] = flags.toByte()
            pkt[3] = i.toByte()
            System.arraycopy(payload, offset, pkt, COMPANION_FRAME_HEADER_BYTES, len)
            result.add(pkt)
            offset += len
        }
        return result
    }
}
