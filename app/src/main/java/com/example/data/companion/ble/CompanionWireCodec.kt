package com.example.data.companion.ble

import com.example.data.companion.COMPANION_MAX_ENVELOPE_BYTES
import com.example.data.companion.CompanionAction
import com.example.data.companion.CompanionEnvelope
import com.example.data.companion.CompanionEnvelopeValidator
import com.example.data.companion.CompanionRejectReason
import com.example.data.companion.CompanionValidation
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets

/**
 * Strict wire JSON codec for Companion Protocol v1 envelopes.
 *
 * Pure Kotlin: no Android or reflection dependencies. Rejects oversize bytes, invalid UTF-8,
 * unknown fields, duplicate keys, wrong JSON types, floats where integers are required,
 * nesting deeper than the closed v1 schema, and trailing garbage before running
 * [CompanionEnvelopeValidator.validate].
 */
internal object CompanionWireCodec {

    enum class DecodeErrorReason {
        OVERSIZE_PAYLOAD,
        INVALID_UTF8,
        MALFORMED_JSON,
        UNKNOWN_FIELD,
        DUPLICATE_FIELD,
        MISSING_FIELD,
        INVALID_TYPE,
        UNKNOWN_ACTION,
        VALIDATION_FAILED,
    }

    sealed interface DecodeResult {
        data class Ok(val envelope: CompanionEnvelope) : DecodeResult
        data class Error(
            val reason: DecodeErrorReason,
            val rejectReason: CompanionRejectReason? = null,
        ) : DecodeResult
    }

    /** Encodes a validated [CompanionEnvelope] into compact UTF-8 JSON bytes. */
    fun encode(envelope: CompanionEnvelope): ByteArray {
        val validation = CompanionEnvelopeValidator.validate(envelope)
        require(validation is CompanionValidation.Valid) {
            "Cannot encode invalid envelope: $validation"
        }
        val sb = StringBuilder(160)
        sb.append("{\"v\":")
        sb.append(envelope.schemaVersion)
        sb.append(",\"dev\":\"")
        appendEscapedString(sb, envelope.deviceId)
        sb.append("\",\"ep\":")
        sb.append(envelope.epochId)
        sb.append(",\"seq\":")
        sb.append(envelope.seq)
        sb.append(",\"ts\":")
        sb.append(envelope.timestampMs)
        sb.append(",\"ttl_ms\":")
        sb.append(envelope.ttlMs)
        when (val action = envelope.action) {
            is CompanionAction.Tap -> {
                sb.append(",\"type\":\"tap\"")
                if (action.target != null) {
                    sb.append(",\"body\":{\"target\":\"")
                    appendEscapedString(sb, action.target)
                    sb.append("\"}")
                }
            }
            is CompanionAction.Cancel -> {
                sb.append(",\"type\":\"cancel\"")
                if (action.turn != null) {
                    sb.append(",\"body\":{\"turn\":")
                    sb.append(action.turn)
                    sb.append('}')
                }
            }
            is CompanionAction.Ack -> {
                sb.append(",\"type\":\"ack\",\"body\":{\"acked_seq\":")
                sb.append(action.ackedSeq)
                sb.append('}')
            }
        }
        sb.append('}')
        val bytes = sb.toString().toByteArray(StandardCharsets.UTF_8)
        require(bytes.size <= COMPANION_MAX_ENVELOPE_BYTES) {
            "Encoded envelope exceeds $COMPANION_MAX_ENVELOPE_BYTES bytes"
        }
        return bytes
    }

    /** Decodes and structurally validates a UTF-8 JSON wire payload. */
    fun decode(bytes: ByteArray): DecodeResult {
        if (bytes.size > COMPANION_MAX_ENVELOPE_BYTES) {
            return DecodeResult.Error(DecodeErrorReason.OVERSIZE_PAYLOAD)
        }
        val text = try {
            StandardCharsets.UTF_8
                .newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
                .toString()
        } catch (_: CharacterCodingException) {
            return DecodeResult.Error(DecodeErrorReason.INVALID_UTF8)
        }

        val parser = StrictJsonParser(text)
        val root = try {
            parser.parseRootObject()
        } catch (e: ParseFailure) {
            return DecodeResult.Error(e.reason)
        }

        val schemaVersion = requireInt(root, "v") ?: return typeOrMissingError(root, "v")
        val deviceId = requireString(root, "dev") ?: return typeOrMissingError(root, "dev")
        val epochId = requireLong(root, "ep") ?: return typeOrMissingError(root, "ep")
        val seq = requireLong(root, "seq") ?: return typeOrMissingError(root, "seq")
        val timestampMs = requireLong(root, "ts") ?: return typeOrMissingError(root, "ts")
        val ttlMs = requireLong(root, "ttl_ms") ?: return typeOrMissingError(root, "ttl_ms")
        val type = requireString(root, "type") ?: return typeOrMissingError(root, "type")

        val bodyValue = root["body"]
        val body: Map<String, JsonVal>? = when (bodyValue) {
            null -> null
            is JsonVal.Obj -> bodyValue.fields
            else -> return DecodeResult.Error(DecodeErrorReason.INVALID_TYPE)
        }

        val action = when (type) {
            "tap" -> {
                if (body != null) {
                    for (k in body.keys) {
                        if (k != "target") return DecodeResult.Error(DecodeErrorReason.UNKNOWN_FIELD)
                    }
                }
                val target = when (val t = body?.get("target")) {
                    null -> null
                    is JsonVal.Str -> t.value
                    else -> return DecodeResult.Error(DecodeErrorReason.INVALID_TYPE)
                }
                CompanionAction.Tap(target)
            }
            "cancel" -> {
                if (body != null) {
                    for (k in body.keys) {
                        if (k != "turn") return DecodeResult.Error(DecodeErrorReason.UNKNOWN_FIELD)
                    }
                }
                val turn = when (val t = body?.get("turn")) {
                    null -> null
                    is JsonVal.IntNum -> t.value
                    else -> return DecodeResult.Error(DecodeErrorReason.INVALID_TYPE)
                }
                CompanionAction.Cancel(turn)
            }
            "ack" -> {
                if (body == null) return DecodeResult.Error(DecodeErrorReason.MISSING_FIELD)
                for (k in body.keys) {
                    if (k != "acked_seq") return DecodeResult.Error(DecodeErrorReason.UNKNOWN_FIELD)
                }
                val ackedSeq = when (val a = body["acked_seq"]) {
                    null -> return DecodeResult.Error(DecodeErrorReason.MISSING_FIELD)
                    is JsonVal.IntNum -> a.value
                    else -> return DecodeResult.Error(DecodeErrorReason.INVALID_TYPE)
                }
                CompanionAction.Ack(ackedSeq)
            }
            else -> return DecodeResult.Error(DecodeErrorReason.UNKNOWN_ACTION)
        }

        val envelope = CompanionEnvelope(
            schemaVersion = schemaVersion,
            deviceId = deviceId,
            epochId = epochId,
            seq = seq,
            timestampMs = timestampMs,
            ttlMs = ttlMs,
            action = action,
        )

        return when (val v = CompanionEnvelopeValidator.validate(envelope)) {
            is CompanionValidation.Valid -> DecodeResult.Ok(envelope)
            is CompanionValidation.Invalid -> DecodeResult.Error(DecodeErrorReason.VALIDATION_FAILED, v.reason)
        }
    }

    private fun requireInt(map: Map<String, JsonVal>, key: String): Int? {
        val v = map[key] as? JsonVal.IntNum ?: return null
        if (v.value < Int.MIN_VALUE || v.value > Int.MAX_VALUE) return null
        return v.value.toInt()
    }

    private fun requireLong(map: Map<String, JsonVal>, key: String): Long? =
        (map[key] as? JsonVal.IntNum)?.value

    private fun requireString(map: Map<String, JsonVal>, key: String): String? =
        (map[key] as? JsonVal.Str)?.value

    private fun typeOrMissingError(map: Map<String, JsonVal>, key: String): DecodeResult.Error =
        if (key in map) DecodeResult.Error(DecodeErrorReason.INVALID_TYPE)
        else DecodeResult.Error(DecodeErrorReason.MISSING_FIELD)

    private fun appendEscapedString(sb: StringBuilder, value: String) {
        for (ch in value) {
            when (ch) {
                '\\' -> sb.append("\\\\")
                '"' -> sb.append("\\\"")
                else -> sb.append(ch)
            }
        }
    }

    private val ALLOWED_TOP_LEVEL_KEYS = setOf("v", "dev", "ep", "seq", "ts", "ttl_ms", "type", "body")

    private sealed interface JsonVal {
        data class Str(val value: String) : JsonVal
        data class IntNum(val value: Long) : JsonVal
        data class Obj(val fields: Map<String, JsonVal>) : JsonVal
        data object Other : JsonVal
    }

    private class ParseFailure(val reason: DecodeErrorReason) : Exception()

    private class StrictJsonParser(private val src: String) {
        private var pos = 0

        fun parseRootObject(): Map<String, JsonVal> {
            skipWhitespace()
            val obj = parseObject(depth = 0)
            skipWhitespace()
            if (pos != src.length) throw ParseFailure(DecodeErrorReason.MALFORMED_JSON)
            return obj
        }

        private fun parseObject(depth: Int): Map<String, JsonVal> {
            if (depth > 1) throw ParseFailure(DecodeErrorReason.MALFORMED_JSON)
            expect('{')
            skipWhitespace()
            val map = LinkedHashMap<String, JsonVal>()
            if (peek() == '}') {
                pos++
                return map
            }
            while (true) {
                skipWhitespace()
                val key = parseString()
                if (depth == 0 && key !in ALLOWED_TOP_LEVEL_KEYS) {
                    throw ParseFailure(DecodeErrorReason.UNKNOWN_FIELD)
                }
                if (key in map) {
                    throw ParseFailure(DecodeErrorReason.DUPLICATE_FIELD)
                }
                skipWhitespace()
                expect(':')
                skipWhitespace()
                val value = parseValue(depth)
                map[key] = value
                skipWhitespace()
                when (peek()) {
                    ',' -> pos++
                    '}' -> {
                        pos++
                        return map
                    }
                    else -> throw ParseFailure(DecodeErrorReason.MALFORMED_JSON)
                }
            }
        }

        private fun parseValue(depth: Int): JsonVal {
            val ch = peek() ?: throw ParseFailure(DecodeErrorReason.MALFORMED_JSON)
            return when {
                ch == '"' -> JsonVal.Str(parseString())
                ch == '{' -> JsonVal.Obj(parseObject(depth + 1))
                ch == '-' || ch in '0'..'9' -> parseInteger()
                ch == 't' -> { expectLiteral("true"); JsonVal.Other }
                ch == 'f' -> { expectLiteral("false"); JsonVal.Other }
                ch == 'n' -> { expectLiteral("null"); JsonVal.Other }
                ch == '[' -> throw ParseFailure(DecodeErrorReason.INVALID_TYPE)
                else -> throw ParseFailure(DecodeErrorReason.MALFORMED_JSON)
            }
        }

        private fun parseString(): String {
            expect('"')
            val sb = StringBuilder()
            while (pos < src.length) {
                val ch = src[pos++]
                when {
                    ch == '"' -> return sb.toString()
                    ch == '\\' -> {
                        if (pos >= src.length) throw ParseFailure(DecodeErrorReason.MALFORMED_JSON)
                        when (val esc = src[pos++]) {
                            '"', '\\', '/' -> sb.append(esc)
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (pos + 4 > src.length) throw ParseFailure(DecodeErrorReason.MALFORMED_JSON)
                                val hex = src.substring(pos, pos + 4)
                                val code = hex.toIntOrNull(16) ?: throw ParseFailure(DecodeErrorReason.MALFORMED_JSON)
                                sb.append(code.toChar())
                                pos += 4
                            }
                            else -> throw ParseFailure(DecodeErrorReason.MALFORMED_JSON)
                        }
                    }
                    ch.code < 0x20 -> throw ParseFailure(DecodeErrorReason.MALFORMED_JSON)
                    else -> sb.append(ch)
                }
            }
            throw ParseFailure(DecodeErrorReason.MALFORMED_JSON)
        }

        private fun parseInteger(): JsonVal {
            val start = pos
            if (peek() == '-') pos++
            val digitsStart = pos
            val first = peek() ?: throw ParseFailure(DecodeErrorReason.MALFORMED_JSON)
            if (first == '0') {
                pos++
                val next = peek()
                if (next != null && next in '0'..'9') {
                    // RFC 8259 forbids leading zeros.
                    throw ParseFailure(DecodeErrorReason.MALFORMED_JSON)
                }
            } else if (first in '1'..'9') {
                while (pos < src.length && src[pos] in '0'..'9') pos++
            } else {
                throw ParseFailure(DecodeErrorReason.MALFORMED_JSON)
            }
            if (pos == digitsStart) throw ParseFailure(DecodeErrorReason.MALFORMED_JSON)
            val after = peek()
            if (after == '.' || after == 'e' || after == 'E') {
                // Floats/scientific notation are not valid integer fields in v1.
                throw ParseFailure(DecodeErrorReason.INVALID_TYPE)
            }
            val parsed = src.substring(start, pos).toLongOrNull()
                ?: throw ParseFailure(DecodeErrorReason.INVALID_TYPE)
            return JsonVal.IntNum(parsed)
        }

        private fun expectLiteral(lit: String) {
            if (!src.startsWith(lit, pos)) throw ParseFailure(DecodeErrorReason.MALFORMED_JSON)
            pos += lit.length
        }

        private fun expect(expected: Char) {
            if (pos >= src.length || src[pos] != expected) {
                throw ParseFailure(DecodeErrorReason.MALFORMED_JSON)
            }
            pos++
        }

        private fun skipWhitespace() {
            while (pos < src.length) {
                when (src[pos]) {
                    ' ', '\t', '\r', '\n' -> pos++
                    else -> return
                }
            }
        }

        private fun peek(): Char? = if (pos < src.length) src[pos] else null
    }
}
