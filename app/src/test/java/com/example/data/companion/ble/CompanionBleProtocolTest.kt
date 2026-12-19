package com.example.data.companion.ble

import com.example.data.companion.COMPANION_MAX_ENVELOPE_BYTES
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.StandardCharsets

class CompanionBleProtocolTest {

    @Test
    fun singleChunkRoundTripFastPath() {
        val payload = """{"v":1,"dev":"watch-01","ep":1,"seq":1,"ts":1000,"ttl_ms":5000,"type":"tap"}"""
            .toByteArray(StandardCharsets.UTF_8)
        val chunks = CompanionFrameCodec.chunk(payload, frameId = 7, maxNotificationPayloadBytes = 244)
        assertEquals(1, chunks.size)

        val assembler = CompanionFrameAssembler()
        val result = assembler.onChunk(chunks[0], receivedAtMs = 100L)
        assertTrue(result is CompanionFrameAssembler.Result.Complete)
        val complete = result as CompanionFrameAssembler.Result.Complete
        assertEquals(7, complete.frameId)
        assertArrayEquals(payload, complete.payload)
        assertFalse(assembler.hasPendingFrame())
    }

    @Test
    fun multiChunkRoundTripAtMinAttPayloadUpTo512Bytes() {
        val payload = ByteArray(COMPANION_MAX_ENVELOPE_BYTES) { (it % 97).toByte() }
        // Minimum BLE ATT notification payload = 20 bytes -> 16 data bytes per chunk -> 32 chunks for 512 bytes.
        val chunks = CompanionFrameCodec.chunk(payload, frameId = 42, maxNotificationPayloadBytes = 20)
        assertEquals(32, chunks.size)

        val assembler = CompanionFrameAssembler()
        for (i in 0 until chunks.lastIndex) {
            assertEquals(CompanionFrameAssembler.Result.Incomplete, assembler.onChunk(chunks[i], receivedAtMs = 1_000L + i))
            assertTrue(assembler.hasPendingFrame())
        }
        val finalResult = assembler.onChunk(chunks.last(), receivedAtMs = 1_050L)
        assertTrue(finalResult is CompanionFrameAssembler.Result.Complete)
        val complete = finalResult as CompanionFrameAssembler.Result.Complete
        assertEquals(42, complete.frameId)
        assertArrayEquals(payload, complete.payload)
        assertFalse(assembler.hasPendingFrame())
    }

    @Test
    fun rejectsMalformedHeadersAndBounds() {
        val assembler = CompanionFrameAssembler()
        assertEquals(
            CompanionFrameAssembler.Result.Error(CompanionFrameAssembler.ErrorReason.PACKET_TOO_SHORT),
            assembler.onChunk(byteArrayOf(COMPANION_FRAME_MAGIC_V1, 1, 0, 1), 10L),
        )
        assertEquals(
            CompanionFrameAssembler.Result.Error(CompanionFrameAssembler.ErrorReason.PACKET_TOO_LARGE),
            assembler.onChunk(ByteArray(COMPANION_MAX_FRAME_PACKET_BYTES + 1), 10L),
        )
        assertEquals(
            CompanionFrameAssembler.Result.Error(CompanionFrameAssembler.ErrorReason.INVALID_MAGIC),
            assembler.onChunk(byteArrayOf(0x00, 1, 0, 1, 65), 10L),
        )
        assertEquals(
            CompanionFrameAssembler.Result.Error(CompanionFrameAssembler.ErrorReason.INVALID_CHUNK_HEADER),
            assembler.onChunk(byteArrayOf(COMPANION_FRAME_MAGIC_V1, 1, 0, 0, 65), 10L),
        )
        assertEquals(
            CompanionFrameAssembler.Result.Error(CompanionFrameAssembler.ErrorReason.INVALID_CHUNK_HEADER),
            assembler.onChunk(byteArrayOf(COMPANION_FRAME_MAGIC_V1, 1, 0, (COMPANION_MAX_CHUNKS + 1).toByte(), 65), 10L),
        )
        assertEquals(
            CompanionFrameAssembler.Result.Error(CompanionFrameAssembler.ErrorReason.INVALID_CHUNK_HEADER),
            assembler.onChunk(byteArrayOf(COMPANION_FRAME_MAGIC_V1, 1, 2, 2, 65), 10L),
        )
    }

    @Test
    fun rejectsOutOfOrderAndFrameMismatchAndPayloadOverflow() {
        val assembler = CompanionFrameAssembler(maxPayloadBytes = 10)
        // Start frame 1 of 3 chunks (5 bytes)
        val c0 = byteArrayOf(COMPANION_FRAME_MAGIC_V1, 1, 0, 3, 1, 2, 3, 4, 5)
        assertEquals(CompanionFrameAssembler.Result.Incomplete, assembler.onChunk(c0, 100L))

        // Wrong frameId resets buffer
        val wrongId = byteArrayOf(COMPANION_FRAME_MAGIC_V1, 2, 1, 3, 6, 7)
        assertEquals(
            CompanionFrameAssembler.Result.Error(CompanionFrameAssembler.ErrorReason.FRAME_MISMATCH),
            assembler.onChunk(wrongId, 110L),
        )
        assertFalse(assembler.hasPendingFrame())

        // Out-of-order chunk index resets buffer
        assertEquals(CompanionFrameAssembler.Result.Incomplete, assembler.onChunk(c0, 200L))
        val skipped = byteArrayOf(COMPANION_FRAME_MAGIC_V1, 1, 2, 3, 6, 7)
        assertEquals(
            CompanionFrameAssembler.Result.Error(CompanionFrameAssembler.ErrorReason.UNEXPECTED_CHUNK_INDEX),
            assembler.onChunk(skipped, 210L),
        )
        assertFalse(assembler.hasPendingFrame())

        // Cumulative payload overflow (> 10 bytes) resets buffer
        assertEquals(CompanionFrameAssembler.Result.Incomplete, assembler.onChunk(c0, 300L))
        val overflow = byteArrayOf(COMPANION_FRAME_MAGIC_V1, 1, 1, 3, 1, 2, 3, 4, 5, 6)
        assertEquals(
            CompanionFrameAssembler.Result.Error(CompanionFrameAssembler.ErrorReason.PAYLOAD_TOO_LARGE),
            assembler.onChunk(overflow, 310L),
        )
        assertFalse(assembler.hasPendingFrame())
    }

    @Test
    fun stalledPartialFrameExpiresAfterTimeoutAndNewFrameSupersedes() {
        val assembler = CompanionFrameAssembler(frameTimeoutMs = 500L)
        val f1c0 = byteArrayOf(COMPANION_FRAME_MAGIC_V1, 1, 0, 2, 10, 20)
        val f1c1 = byteArrayOf(COMPANION_FRAME_MAGIC_V1, 1, 1, 2, 30, 40)

        assertEquals(CompanionFrameAssembler.Result.Incomplete, assembler.onChunk(f1c0, 1_000L))
        // Arrives after timeout (1600 - 1000 > 500): stale frame was cleared so continuation fails with FRAME_MISMATCH
        assertEquals(
            CompanionFrameAssembler.Result.Error(CompanionFrameAssembler.ErrorReason.FRAME_MISMATCH),
            assembler.onChunk(f1c1, 1_600L),
        )

        // New frame chunk 0 cleanly supersedes an unfinished prior frame
        assertEquals(CompanionFrameAssembler.Result.Incomplete, assembler.onChunk(f1c0, 2_000L))
        val f2c0 = byteArrayOf(COMPANION_FRAME_MAGIC_V1, 2, 0, 2, 70, 71)
        val f2c1 = byteArrayOf(COMPANION_FRAME_MAGIC_V1, 2, 1, 2, 72, 73)
        assertEquals(CompanionFrameAssembler.Result.Incomplete, assembler.onChunk(f2c0, 2_050L))
        val res = assembler.onChunk(f2c1, 2_100L) as CompanionFrameAssembler.Result.Complete
        assertEquals(2, res.frameId)
        assertArrayEquals(byteArrayOf(70, 71, 72, 73), res.payload)
    }
}
