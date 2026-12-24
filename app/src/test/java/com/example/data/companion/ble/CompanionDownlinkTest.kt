package com.example.data.companion.ble

import com.example.data.companion.COMPANION_MAX_ENVELOPE_BYTES
import java.nio.charset.StandardCharsets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CompanionDownlinkTest {

    @Test
    fun encodesAndDecodesAllPhoneToWatchV1EnvelopesStrictly() {
        val state = CompanionDownlinkEnvelope(
            schemaVersion = 1,
            deviceId = "phone-01",
            epochId = 3L,
            seq = 1L,
            timestampMs = 1_766_000_000_000L,
            ttlMs = 5_000L,
            action = CompanionDownlinkAction.State(CompanionWatchState.THINKING)
        )
        val stateJson = CompanionDownlinkCodec.encode(state).toString(StandardCharsets.UTF_8)
        assertEquals(
            """{"v":1,"dev":"phone-01","ep":3,"seq":1,"ts":1766000000000,"ttl_ms":5000,"type":"state","body":{"state":"thinking"}}""",
            stateJson
        )
        assertEquals(CompanionDownlinkCodec.DecodeResult.Ok(state), CompanionDownlinkCodec.decode(stateJson.toByteArray()))

        val reply = state.copy(
            seq = 2L,
            action = CompanionDownlinkAction.Reply(turn = 9L, text = "Buy \"Lot 42\"\nMax $52", final = true)
        )
        val replyBytes = CompanionDownlinkCodec.encode(reply)
        assertTrue(replyBytes.size <= COMPANION_MAX_ENVELOPE_BYTES)
        assertEquals(CompanionDownlinkCodec.DecodeResult.Ok(reply), CompanionDownlinkCodec.decode(replyBytes))

        val supersede = state.copy(
            seq = 3L,
            action = CompanionDownlinkAction.Supersede(turn = 9L)
        )
        val supBytes = CompanionDownlinkCodec.encode(supersede)
        assertEquals(CompanionDownlinkCodec.DecodeResult.Ok(supersede), CompanionDownlinkCodec.decode(supBytes))

        val somatic = state.copy(
            seq = 4L,
            action = CompanionDownlinkAction.Somatic(
                turn = 10L,
                cue = CompanionSomaticCue.BUY,
                haptic = 2,
                edge = "#43A96E",
                label = "BUY <= $52 (+$32)"
            )
        )
        val somBytes = CompanionDownlinkCodec.encode(somatic)
        assertEquals(CompanionDownlinkCodec.DecodeResult.Ok(somatic), CompanionDownlinkCodec.decode(somBytes))
    }

    @Test
    fun rejectsUnknownKeysBadHexColorsOutOfRangeHapticAndOversizeText() {
        val badColor = """{"v":1,"dev":"phone-01","ep":1,"seq":1,"ts":10,"ttl_ms":5000,"type":"somatic","body":{"turn":1,"cue":"buy","haptic":2,"edge":"green","label":"BUY"}}"""
        assertTrue(CompanionDownlinkCodec.decode(badColor.toByteArray()) is CompanionDownlinkCodec.DecodeResult.Error)

        val badHaptic = """{"v":1,"dev":"phone-01","ep":1,"seq":1,"ts":10,"ttl_ms":5000,"type":"somatic","body":{"turn":1,"cue":"buy","haptic":4,"edge":"#43A96E","label":"BUY"}}"""
        assertTrue(CompanionDownlinkCodec.decode(badHaptic.toByteArray()) is CompanionDownlinkCodec.DecodeResult.Error)

        val unknownKey = """{"v":1,"dev":"phone-01","ep":1,"seq":1,"ts":10,"ttl_ms":5000,"type":"state","body":{"state":"idle","extra":1}}"""
        assertTrue(CompanionDownlinkCodec.decode(unknownKey.toByteArray()) is CompanionDownlinkCodec.DecodeResult.Error)

        val longText = "a".repeat(281)
        val tooLongReply = """{"v":1,"dev":"phone-01","ep":1,"seq":1,"ts":10,"ttl_ms":5000,"type":"reply","body":{"turn":1,"text":"$longText","final":true}}"""
        assertTrue(CompanionDownlinkCodec.decode(tooLongReply.toByteArray()) is CompanionDownlinkCodec.DecodeResult.Error)

        val dupKey = """{"v":1,"v":1,"dev":"phone-01","ep":1,"seq":1,"ts":10,"ttl_ms":5000,"type":"supersede","body":{"turn":1}}"""
        assertTrue(CompanionDownlinkCodec.decode(dupKey.toByteArray()) is CompanionDownlinkCodec.DecodeResult.Error)
    }

    @Test
    fun outboundQueueStreamsChunksSequentiallyAndSupersedesStaleTurns() {
        val queue = CompanionOutboundQueue(
            phoneDeviceId = "phone-01",
            wallClock = { 1_766_000_000_000L }
        )
        queue.startNewEpoch()
        val firstChunks = queue.enqueue(
            CompanionDownlinkAction.Reply(turn = 1L, text = "Old answer " + "x".repeat(40), final = true),
            attMtu = 23
        )
        assertTrue("Expected multi-chunk enqueue at MTU 23", firstChunks > 1)

        val inFlight = queue.nextChunkToSend()
        assertNotNull(inFlight)
        assertEquals(COMPANION_FRAME_MAGIC_V1, inFlight!![0])

        // Superseding turn 1 drops any remaining unsent chunks for turn 1.
        queue.enqueue(CompanionDownlinkAction.Supersede(turn = 1L), attMtu = 247)
        val acked = queue.onChunkWritten(success = true)
        assertNotNull("Expected supersede chunk immediately after current chunk finishes", acked)
        val decodedSup = CompanionDownlinkCodec.decode(acked!!.copyOfRange(4, acked.size))
        assertTrue(decodedSup is CompanionDownlinkCodec.DecodeResult.Ok)
        assertTrue((decodedSup as CompanionDownlinkCodec.DecodeResult.Ok).envelope.action is CompanionDownlinkAction.Supersede)

        assertNull(queue.onChunkWritten(success = true))
        assertFalse(queue.hasPending())

        // Disconnect clears everything cleanly.
        queue.enqueue(CompanionDownlinkAction.State(CompanionWatchState.READY), attMtu = 247)
        assertTrue(queue.hasPending())
        queue.reset()
        assertFalse(queue.hasPending())
        assertNull(queue.nextChunkToSend())
    }

    @Test
    fun compSyncCodecChunksAtMtu23And247AndEnqueuesSequentially() {
        val sample = ByteArray(100) { ('A'.code + (it % 26)).toByte() }
        val mtu23Chunks = CompanionCompSyncCodec.chunk(sample, snapshotId = 9, maxNotificationPayloadBytes = 20)
        assertEquals(7, mtu23Chunks.size)
        assertEquals(COMPANION_COMP_SYNC_MAGIC_V1, mtu23Chunks.first()[0])
        assertEquals(9.toByte(), mtu23Chunks.first()[1])
        assertEquals(COMPANION_COMP_FLAG_START.toByte(), mtu23Chunks.first()[2])
        assertEquals(0.toByte(), mtu23Chunks.first()[3])
        assertEquals(COMPANION_COMP_FLAG_END.toByte(), mtu23Chunks.last()[2])
        assertEquals(6.toByte(), mtu23Chunks.last()[3])

        val singleChunk = CompanionCompSyncCodec.chunk(sample, snapshotId = 2, maxNotificationPayloadBytes = 244)
        assertEquals(1, singleChunk.size)
        assertEquals((COMPANION_COMP_FLAG_START or COMPANION_COMP_FLAG_END).toByte(), singleChunk[0][2])

        val queue = CompanionOutboundQueue("phone-01", wallClock = { 1_766_000_000_000L })
        assertEquals(7, queue.enqueueCompSnapshot(sample, attMtu = 23))
        var count = 0
        var chunk = queue.nextChunkToSend()
        while (chunk != null) {
            assertEquals(COMPANION_COMP_SYNC_MAGIC_V1, chunk[0])
            count++
            chunk = queue.onChunkWritten(true)
        }
        assertEquals(7, count)
        assertFalse(queue.hasPending())
    }
}
