package com.example.data.companion.ble

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CompanionDownlinkTest {
    private fun s(b: ByteArray) = String(b, Charsets.UTF_8)

    @Test
    fun encodesCanonicalStateReplySupersede() {
        assertEquals(
            "{\"v\":1,\"dev\":\"watch-01\",\"ep\":1,\"seq\":1,\"ts\":100,\"ttl_ms\":5000,\"type\":\"state\",\"body\":{\"state\":\"thinking\"}}",
            s(CompanionDownlinkCodec.encode(CompanionDownlinkEnvelope("watch-01", 1, 1, 100, 5000, CompanionDownlinkMessage.State(CompanionPhoneState.THINKING)))),
        )
        assertEquals(
            "{\"v\":1,\"dev\":\"watch-01\",\"ep\":1,\"seq\":2,\"ts\":100,\"ttl_ms\":5000,\"type\":\"reply\",\"body\":{\"turn\":3,\"text\":\"a\\\"b\\\\c\\u000a\",\"final\":true}}",
            s(CompanionDownlinkCodec.encode(CompanionDownlinkEnvelope("watch-01", 1, 2, 100, 5000, CompanionDownlinkMessage.Reply(3, "a\"b\\c\n", true)))),
        )
        assertEquals(
            "{\"v\":1,\"dev\":\"watch-01\",\"ep\":1,\"seq\":3,\"ts\":100,\"ttl_ms\":5000,\"type\":\"supersede\",\"body\":{\"turn\":3}}",
            s(CompanionDownlinkCodec.encode(CompanionDownlinkEnvelope("watch-01", 1, 3, 100, 5000, CompanionDownlinkMessage.Supersede(3)))),
        )
        assertEquals("7b6a0003-4f2d-4c8a-9e31-8b2d5a4c1001", COMPANION_PHONE_CHAR_UUID.toString())
    }

    @Test
    fun rejectsInvalidMessages() {
        fun bad(block: () -> Unit) {
            var threw = false
            try { block() } catch (_: IllegalArgumentException) { threw = true }
            assertTrue(threw)
        }
        bad { CompanionDownlinkCodec.encode(CompanionDownlinkEnvelope("watch-01", 1, 1, 0, 5000, CompanionDownlinkMessage.Reply(1, "x".repeat(281), true))) }
        bad { CompanionDownlinkCodec.encode(CompanionDownlinkEnvelope("bad dev", 1, 1, 0, 5000, CompanionDownlinkMessage.Supersede(1))) }
        bad { CompanionDownlinkCodec.encode(CompanionDownlinkEnvelope("watch-01", 1, 1, 0, 0, CompanionDownlinkMessage.Supersede(1))) }
        bad { CompanionDownlinkCodec.encode(CompanionDownlinkEnvelope("watch-01", -1, 1, 0, 5, CompanionDownlinkMessage.Supersede(1))) }
        bad { CompanionDownlinkCodec.encode(CompanionDownlinkEnvelope("watch-01", 1, 1, 0, 5, CompanionDownlinkMessage.Reply(1, "\udc00", true))) }
    }

    @Test
    fun writerSequencesChunksAndEpochs() {
        val w = CompanionDownlinkWriter(epoch = 4)
        val p1 = w.build("watch-01", CompanionDownlinkMessage.Reply(1, "y".repeat(200), true), 10, 23)!!
        assertTrue(p1.size > 1)
        assertEquals(0, p1[0][2].toInt())
        assertEquals(p1.size, p1[0][3].toInt())
        val asm = CompanionFrameAssembler()
        var payload: ByteArray? = null
        for (p in p1) {
            val r = asm.onChunk(p, 0)
            if (r is CompanionFrameAssembler.Result.Complete) payload = r.payload
        }
        assertNotNull(payload)
        assertTrue(s(payload!!).contains("\"ep\":4,\"seq\":1"))
        val p2 = w.build("watch-01", CompanionDownlinkMessage.State(CompanionPhoneState.READY), 10, 247)!!
        assertEquals(1, p2.size)
        assertTrue(s(p2[0].copyOfRange(4, p2[0].size)).contains("\"seq\":2"))
        assertTrue(w.newEpoch())
        val p3 = w.build("watch-01", CompanionDownlinkMessage.Supersede(1), 10, 247)!!
        assertTrue(s(p3[0].copyOfRange(4, p3[0].size)).contains("\"ep\":5,\"seq\":1"))
        assertNull(w.build("bad dev", CompanionDownlinkMessage.Supersede(1), 10, 247))
    }

    @Test
    fun writeQueueSerializesAndAbortsOnFailure() {
        val q = CompanionDownlinkWriteQueue(maxQueuedFrames = 2)
        val f1 = listOf(byteArrayOf(1), byteArrayOf(2))
        val f2 = listOf(byteArrayOf(3))
        assertTrue(q.enqueue(f1))
        assertTrue(q.enqueue(f2))
        assertFalse(q.enqueue(f2)) // bounded
        assertArrayEquals(byteArrayOf(1), q.nextToWrite())
        assertNull(q.nextToWrite()) // one in flight
        assertTrue(q.onWriteComplete(true))
        assertArrayEquals(byteArrayOf(2), q.nextToWrite())
        assertTrue(q.onWriteComplete(true))
        assertArrayEquals(byteArrayOf(3), q.nextToWrite())
        assertFalse(q.onWriteComplete(true))
        assertTrue(q.isIdle())

        assertTrue(q.enqueue(f1))
        assertTrue(q.enqueue(f2))
        assertArrayEquals(byteArrayOf(1), q.nextToWrite())
        assertFalse(q.onWriteComplete(false)) // failure drops rest of frame and queued frames
        assertTrue(q.isIdle())
        assertNull(q.nextToWrite())
    }
}
