package com.example.data.companion.ble

import com.example.data.companion.COMPANION_MAX_ENVELOPE_BYTES
import com.example.data.companion.CompanionAction
import com.example.data.companion.CompanionEnvelope
import com.example.data.companion.CompanionRejectReason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.StandardCharsets
import java.util.Random

class CompanionWireCodecTest {

    private fun decodeStr(json: String): CompanionWireCodec.DecodeResult =
        CompanionWireCodec.decode(json.toByteArray(StandardCharsets.UTF_8))

    @Test
    fun roundTripsAllClosedActionTypes() {
        val samples = listOf(
            CompanionEnvelope(1, "watch_01", 1L, 1L, 1_766_000_000_000L, 5_000L, CompanionAction.Tap()),
            CompanionEnvelope(1, "watch_01", 1L, 2L, 1_766_000_000_100L, 5_000L, CompanionAction.Tap("reply.ok")),
            CompanionEnvelope(1, "watch_01", 1L, 3L, 1_766_000_000_200L, 5_000L, CompanionAction.Cancel()),
            CompanionEnvelope(1, "watch_01", 1L, 4L, 1_766_000_000_300L, 5_000L, CompanionAction.Cancel(99L)),
            CompanionEnvelope(1, "watch_01", 1L, 5L, 1_766_000_000_400L, 5_000L, CompanionAction.Ack(2L)),
        )
        for (env in samples) {
            val encoded = CompanionWireCodec.encode(env)
            assertTrue(encoded.size <= COMPANION_MAX_ENVELOPE_BYTES)
            val decoded = CompanionWireCodec.decode(encoded)
            assertEquals(CompanionWireCodec.DecodeResult.Ok(env), decoded)
        }
    }

    @Test
    fun rejectsUnknownDuplicateMissingAndWrongTypedFields() {
        // Unknown top-level field (e.g. attempting to smuggle memory/audio/text)
        assertEquals(
            CompanionWireCodec.DecodeResult.Error(CompanionWireCodec.DecodeErrorReason.UNKNOWN_FIELD),
            decodeStr("""{"v":1,"dev":"w1","ep":1,"seq":1,"ts":10,"ttl_ms":1000,"type":"tap","memory":"secret"}"""),
        )
        // Unknown body field
        assertEquals(
            CompanionWireCodec.DecodeResult.Error(CompanionWireCodec.DecodeErrorReason.UNKNOWN_FIELD),
            decodeStr("""{"v":1,"dev":"w1","ep":1,"seq":1,"ts":10,"ttl_ms":1000,"type":"tap","body":{"target":"ok","extra":1}}"""),
        )
        // Duplicate key
        assertEquals(
            CompanionWireCodec.DecodeResult.Error(CompanionWireCodec.DecodeErrorReason.DUPLICATE_FIELD),
            decodeStr("""{"v":1,"v":1,"dev":"w1","ep":1,"seq":1,"ts":10,"ttl_ms":1000,"type":"tap"}"""),
        )
        // Missing required field
        assertEquals(
            CompanionWireCodec.DecodeResult.Error(CompanionWireCodec.DecodeErrorReason.MISSING_FIELD),
            decodeStr("""{"v":1,"dev":"w1","ep":1,"ts":10,"ttl_ms":1000,"type":"tap"}"""),
        )
        // ACK missing body / acked_seq
        assertEquals(
            CompanionWireCodec.DecodeResult.Error(CompanionWireCodec.DecodeErrorReason.MISSING_FIELD),
            decodeStr("""{"v":1,"dev":"w1","ep":1,"seq":2,"ts":10,"ttl_ms":1000,"type":"ack"}"""),
        )
        // Wrong type: float for integer, string for integer
        assertEquals(
            CompanionWireCodec.DecodeResult.Error(CompanionWireCodec.DecodeErrorReason.INVALID_TYPE),
            decodeStr("""{"v":1,"dev":"w1","ep":1.5,"seq":1,"ts":10,"ttl_ms":1000,"type":"tap"}"""),
        )
        assertEquals(
            CompanionWireCodec.DecodeResult.Error(CompanionWireCodec.DecodeErrorReason.INVALID_TYPE),
            decodeStr("""{"v":"1","dev":"w1","ep":1,"seq":1,"ts":10,"ttl_ms":1000,"type":"tap"}"""),
        )
        // Unknown action
        assertEquals(
            CompanionWireCodec.DecodeResult.Error(CompanionWireCodec.DecodeErrorReason.UNKNOWN_ACTION),
            decodeStr("""{"v":1,"dev":"w1","ep":1,"seq":1,"ts":10,"ttl_ms":1000,"type":"remember"}"""),
        )
    }

    @Test
    fun rejectsOversizeInvalidUtf8TrailingGarbageAndStructuralViolations() {
        // Oversize (> 512 bytes)
        assertEquals(
            CompanionWireCodec.DecodeResult.Error(CompanionWireCodec.DecodeErrorReason.OVERSIZE_PAYLOAD),
            CompanionWireCodec.decode(ByteArray(COMPANION_MAX_ENVELOPE_BYTES + 1) { ' '.code.toByte() }),
        )
        // Invalid UTF-8
        assertEquals(
            CompanionWireCodec.DecodeResult.Error(CompanionWireCodec.DecodeErrorReason.INVALID_UTF8),
            CompanionWireCodec.decode(byteArrayOf(0xFF.toByte(), 0xFE.toByte())),
        )
        // Trailing garbage
        assertEquals(
            CompanionWireCodec.DecodeResult.Error(CompanionWireCodec.DecodeErrorReason.MALFORMED_JSON),
            decodeStr("""{"v":1,"dev":"w1","ep":1,"seq":1,"ts":10,"ttl_ms":1000,"type":"tap"} trailing"""),
        )
        // Delegates structural validation (slash command in tap target)
        assertEquals(
            CompanionWireCodec.DecodeResult.Error(
                CompanionWireCodec.DecodeErrorReason.VALIDATION_FAILED,
                CompanionRejectReason.INVALID_PAYLOAD,
            ),
            decodeStr("""{"v":1,"dev":"w1","ep":1,"seq":1,"ts":10,"ttl_ms":1000,"type":"tap","body":{"target":"/remember secret"}}"""),
        )
        // Unsupported schema version
        assertEquals(
            CompanionWireCodec.DecodeResult.Error(
                CompanionWireCodec.DecodeErrorReason.VALIDATION_FAILED,
                CompanionRejectReason.UNSUPPORTED_SCHEMA_VERSION,
            ),
            decodeStr("""{"v":2,"dev":"w1","ep":1,"seq":1,"ts":10,"ttl_ms":1000,"type":"tap"}"""),
        )
    }

    @Test
    fun deterministicFuzzNeverThrowsUncaught() {
        val rng = Random(20261219L)
        repeat(500) {
            val len = rng.nextInt(600)
            val buf = ByteArray(len)
            rng.nextBytes(buf)
            val res = CompanionWireCodec.decode(buf)
            assertTrue(res is CompanionWireCodec.DecodeResult.Error || res is CompanionWireCodec.DecodeResult.Ok)
        }
    }
}
