package com.example.data.companion.ble

import com.example.data.companion.COMPANION_MAX_ENVELOPE_BYTES
import java.util.UUID

/**
 * Companion Protocol v1 — Phase 1 BLE GATT profile and bounded frame chunking.
 *
 * Pure Kotlin: no Android framework imports, no logging of payloads, deterministic on JVM.
 */

/** Dedicated 128-bit GATT Service UUID advertised by the Waveshare ESP32-S3 companion watch. */
internal val COMPANION_SERVICE_UUID: UUID =
    UUID.fromString("7b6a0001-4f2d-4c8a-9e31-8b2d5a4c1001")

/** Watch-to-phone event notification characteristic (NOTIFY). */
internal val COMPANION_EVENT_CHAR_UUID: UUID =
    UUID.fromString("7b6a0002-4f2d-4c8a-9e31-8b2d5a4c1001")

/** Standard Bluetooth SIG Client Characteristic Configuration Descriptor (CCCD). */
internal val COMPANION_CCCD_UUID: UUID =
    UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

/** Minimum BLE ATT MTU per Bluetooth Core Spec. */
internal const val COMPANION_BLE_MIN_MTU: Int = 23

/** Requested BLE ATT MTU (leaves 244 bytes of ATT notification payload; fits most v1 envelopes in 1 chunk). */
internal const val COMPANION_BLE_REQUESTED_MTU: Int = 247

/** Maximum ATT MTU accepted/tracked by the transport. */
internal const val COMPANION_BLE_MAX_MTU: Int = 517

/** ATT notification overhead (1 byte opcode + 2 bytes handle). */
internal const val COMPANION_ATT_HEADER_BYTES: Int = 3

/** Fixed binary frame header size: [magic, frameId, chunkIndex, totalChunks]. */
internal const val COMPANION_FRAME_HEADER_BYTES: Int = 4

/** Frame header magic/version byte for Companion Protocol v1. */
internal const val COMPANION_FRAME_MAGIC_V1: Byte = 0xC1.toByte()

/**
 * Maximum chunks per frame.
 * At minimum ATT MTU (23 -> 20 payload bytes -> 16 data bytes after 4-byte header),
 * 32 chunks carry exactly 512 bytes (COMPANION_MAX_ENVELOPE_BYTES).
 */
internal const val COMPANION_MAX_CHUNKS: Int = 32

/** Maximum bytes accepted in any single BLE notification packet. */
internal const val COMPANION_MAX_FRAME_PACKET_BYTES: Int =
    COMPANION_FRAME_HEADER_BYTES + COMPANION_MAX_ENVELOPE_BYTES

/** Default monotonic timeout for completing a multi-chunk frame before discarding it. */
internal const val COMPANION_DEFAULT_FRAME_TIMEOUT_MS: Long = 2_000L

/** Encodes a bounded envelope payload into 1..[COMPANION_MAX_CHUNKS] BLE notification chunks. */
internal object CompanionFrameCodec {

    /**
     * Splits [payload] into framed notification packets that fit within [maxNotificationPayloadBytes].
     *
     * @param maxNotificationPayloadBytes ATT MTU minus 3 (must be at least 5; minimum standard BLE is 20).
     */
    fun chunk(
        payload: ByteArray,
        frameId: Int,
        maxNotificationPayloadBytes: Int = COMPANION_BLE_MIN_MTU - COMPANION_ATT_HEADER_BYTES,
    ): List<ByteArray> {
        require(payload.isNotEmpty()) { "Payload must not be empty" }
        require(payload.size <= COMPANION_MAX_ENVELOPE_BYTES) {
            "Payload exceeds maximum envelope size of $COMPANION_MAX_ENVELOPE_BYTES bytes"
        }
        require(frameId in 0..0xFF) { "frameId must be in 0..255" }
        require(maxNotificationPayloadBytes > COMPANION_FRAME_HEADER_BYTES) {
            "maxNotificationPayloadBytes must exceed frame header size"
        }

        val maxChunkData = (maxNotificationPayloadBytes - COMPANION_FRAME_HEADER_BYTES)
            .coerceAtMost(COMPANION_MAX_ENVELOPE_BYTES)
        val totalChunks = (payload.size + maxChunkData - 1) / maxChunkData
        require(totalChunks in 1..COMPANION_MAX_CHUNKS) {
            "Payload requires $totalChunks chunks, exceeding limit $COMPANION_MAX_CHUNKS"
        }

        val result = ArrayList<ByteArray>(totalChunks)
        var offset = 0
        for (chunkIndex in 0 until totalChunks) {
            val len = minOf(maxChunkData, payload.size - offset)
            val packet = ByteArray(COMPANION_FRAME_HEADER_BYTES + len)
            packet[0] = COMPANION_FRAME_MAGIC_V1
            packet[1] = frameId.toByte()
            packet[2] = chunkIndex.toByte()
            packet[3] = totalChunks.toByte()
            payload.copyInto(packet, destinationOffset = COMPANION_FRAME_HEADER_BYTES, startIndex = offset, endIndex = offset + len)
            result.add(packet)
            offset += len
        }
        return result
    }
}

/**
 * Bounded, deterministic reassembler for chunked BLE notification frames.
 *
 * Thread-safe via [@Synchronized]. Buffers at most [COMPANION_MAX_ENVELOPE_BYTES] bytes for
 * one in-flight frame at a time; oversized, malformed, out-of-order, or timed-out frames are
 * dropped immediately and clear the buffer.
 */
internal class CompanionFrameAssembler(
    private val maxPayloadBytes: Int = COMPANION_MAX_ENVELOPE_BYTES,
    private val frameTimeoutMs: Long = COMPANION_DEFAULT_FRAME_TIMEOUT_MS,
) {
    enum class ErrorReason {
        PACKET_TOO_SHORT,
        PACKET_TOO_LARGE,
        INVALID_MAGIC,
        INVALID_CHUNK_HEADER,
        UNEXPECTED_CHUNK_INDEX,
        FRAME_MISMATCH,
        PAYLOAD_TOO_LARGE,
    }

    sealed interface Result {
        data class Complete(val frameId: Int, val payload: ByteArray) : Result
        data object Incomplete : Result
        data class Error(val reason: ErrorReason) : Result
    }

    private var activeFrameId: Int = -1
    private var expectedTotalChunks: Int = 0
    private var nextChunkIndex: Int = 0
    private var startedAtMs: Long = 0L
    private val buffer = ByteArray(maxPayloadBytes)
    private var bufferedBytes: Int = 0

    @Synchronized
    fun reset() {
        activeFrameId = -1
        expectedTotalChunks = 0
        nextChunkIndex = 0
        startedAtMs = 0L
        bufferedBytes = 0
    }

    @Synchronized
    fun hasPendingFrame(): Boolean = activeFrameId >= 0

    @Synchronized
    fun onChunk(packet: ByteArray, receivedAtMs: Long): Result {
        if (packet.size <= COMPANION_FRAME_HEADER_BYTES) {
            return Result.Error(ErrorReason.PACKET_TOO_SHORT)
        }
        if (packet.size > COMPANION_FRAME_HEADER_BYTES + maxPayloadBytes) {
            reset()
            return Result.Error(ErrorReason.PACKET_TOO_LARGE)
        }
        if (packet[0] != COMPANION_FRAME_MAGIC_V1) {
            return Result.Error(ErrorReason.INVALID_MAGIC)
        }

        val frameId = packet[1].toInt() and 0xFF
        val chunkIndex = packet[2].toInt() and 0xFF
        val totalChunks = packet[3].toInt() and 0xFF
        val dataLen = packet.size - COMPANION_FRAME_HEADER_BYTES

        if (totalChunks < 1 || totalChunks > COMPANION_MAX_CHUNKS || chunkIndex >= totalChunks) {
            return Result.Error(ErrorReason.INVALID_CHUNK_HEADER)
        }

        // Discard any stalled partial frame once its monotonic timeout has elapsed.
        if (activeFrameId >= 0 && (receivedAtMs < startedAtMs || receivedAtMs - startedAtMs > frameTimeoutMs)) {
            reset()
        }

        // Fast path for single-chunk messages: avoid mutating or waiting on multi-chunk buffer.
        if (totalChunks == 1) {
            if (chunkIndex != 0) return Result.Error(ErrorReason.UNEXPECTED_CHUNK_INDEX)
            reset()
            return Result.Complete(frameId, packet.copyOfRange(COMPANION_FRAME_HEADER_BYTES, packet.size))
        }

        if (chunkIndex == 0) {
            // Starting a new multi-chunk frame supersedes any prior partial frame.
            reset()
            if (dataLen > maxPayloadBytes) {
                return Result.Error(ErrorReason.PAYLOAD_TOO_LARGE)
            }
            packet.copyInto(buffer, destinationOffset = 0, startIndex = COMPANION_FRAME_HEADER_BYTES, endIndex = packet.size)
            activeFrameId = frameId
            expectedTotalChunks = totalChunks
            nextChunkIndex = 1
            startedAtMs = receivedAtMs
            bufferedBytes = dataLen
            return Result.Incomplete
        }

        // Continuation chunk must match the active frame.
        if (activeFrameId != frameId || expectedTotalChunks != totalChunks) {
            reset()
            return Result.Error(ErrorReason.FRAME_MISMATCH)
        }
        if (chunkIndex != nextChunkIndex) {
            reset()
            return Result.Error(ErrorReason.UNEXPECTED_CHUNK_INDEX)
        }
        if (bufferedBytes + dataLen > maxPayloadBytes) {
            reset()
            return Result.Error(ErrorReason.PAYLOAD_TOO_LARGE)
        }

        packet.copyInto(buffer, destinationOffset = bufferedBytes, startIndex = COMPANION_FRAME_HEADER_BYTES, endIndex = packet.size)
        bufferedBytes += dataLen
        nextChunkIndex++

        if (nextChunkIndex == expectedTotalChunks) {
            val completed = buffer.copyOf(bufferedBytes)
            val completedId = activeFrameId
            reset()
            return Result.Complete(completedId, completed)
        }
        return Result.Incomplete
    }
}
