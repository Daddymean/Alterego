package com.example.data.companion

import com.example.data.companion.CompanionRejectReason as R
import com.example.data.companion.CompanionRejectReason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Synthetic data only. */
class CompanionEnvelopeValidatorTest {
    private fun env(
        v: Int = 1,
        dev: String = "watch-A1",
        ep: Long = 1,
        seq: Long = 0,
        ts: Long = 1_000,
        ttl: Long = 500,
        action: CompanionAction = CompanionAction.Tap(),
    ) = CompanionEnvelope(v, dev, ep, seq, ts, ttl, action)

    private fun reason(e: CompanionEnvelope): CompanionRejectReason? =
        (CompanionEnvelopeValidator.validate(e) as? CompanionValidation.Invalid)?.reason

    @Test fun validEnvelopesForAllThreeActionsPass() {
        assertEquals(CompanionValidation.Valid, CompanionEnvelopeValidator.validate(env(action = CompanionAction.Tap("reply"))))
        assertEquals(CompanionValidation.Valid, CompanionEnvelopeValidator.validate(env(action = CompanionAction.Cancel(3))))
        assertEquals(CompanionValidation.Valid, CompanionEnvelopeValidator.validate(env(action = CompanionAction.Ack(7))))
    }

    @Test fun boundaryValuesPass() {
        val max = env(dev = "d".repeat(64), ep = COMPANION_UINT32_MAX, seq = COMPANION_UINT32_MAX, ts = 0, ttl = COMPANION_MAX_TTL_MS)
        assertEquals(CompanionValidation.Valid, CompanionEnvelopeValidator.validate(max))
        assertEquals(CompanionValidation.Valid, CompanionEnvelopeValidator.validate(env(ttl = 1)))
    }

    @Test fun unsupportedSchemaVersionsAreRejected() {
        for (v in listOf(0, 2, -1, Int.MAX_VALUE)) assertEquals(R.UNSUPPORTED_SCHEMA_VERSION, reason(env(v = v)))
    }

    @Test fun invalidDeviceIdsAreRejected() {
        val bad = listOf("", " ", "watch A", "watch\n", "watch\u0000", "wåtch", "a/b", "d".repeat(65))
        for (d in bad) assertEquals("device id: " + d.length, R.INVALID_DEVICE_ID, reason(env(dev = d)))
        for (d in bad) assertFalse(CompanionEnvelopeValidator.isValidDeviceId(d))
        assertFalse(CompanionEnvelopeValidator.isValidDeviceId(null))
        assertTrue(CompanionEnvelopeValidator.isValidDeviceId("Watch_01-x"))
    }

    @Test fun epochAndSeqMustBeUint32() {
        assertEquals(R.EPOCH_OUT_OF_RANGE, reason(env(ep = -1)))
        assertEquals(R.EPOCH_OUT_OF_RANGE, reason(env(ep = COMPANION_UINT32_MAX + 1)))
        assertEquals(R.SEQ_OUT_OF_RANGE, reason(env(seq = -1)))
        assertEquals(R.SEQ_OUT_OF_RANGE, reason(env(seq = COMPANION_UINT32_MAX + 1)))
    }

    @Test fun timestampAndTtlBounds() {
        assertEquals(R.INVALID_TIMESTAMP, reason(env(ts = -1)))
        assertEquals(R.INVALID_TTL, reason(env(ttl = 0)))
        assertEquals(R.INVALID_TTL, reason(env(ttl = -5)))
        assertEquals(R.INVALID_TTL, reason(env(ttl = COMPANION_MAX_TTL_MS + 1)))
    }

    @Test fun payloadBoundsAreStrict() {
        assertEquals(R.INVALID_PAYLOAD, reason(env(action = CompanionAction.Tap(""))))
        assertEquals(R.INVALID_PAYLOAD, reason(env(action = CompanionAction.Tap("a".repeat(33)))))
        assertEquals(R.INVALID_PAYLOAD, reason(env(action = CompanionAction.Tap("/remember secret"))))
        assertEquals(R.INVALID_PAYLOAD, reason(env(action = CompanionAction.Tap("line\nbreak"))))
        assertEquals(R.INVALID_PAYLOAD, reason(env(action = CompanionAction.Cancel(-1))))
        assertEquals(R.INVALID_PAYLOAD, reason(env(action = CompanionAction.Cancel(COMPANION_UINT32_MAX + 1))))
        assertEquals(R.INVALID_PAYLOAD, reason(env(action = CompanionAction.Ack(-1))))
        assertEquals(null, reason(env(action = CompanionAction.Tap("a".repeat(32)))))
    }

    @Test fun schemaMismatchIsReportedBeforeOtherProblems() {
        assertEquals(R.UNSUPPORTED_SCHEMA_VERSION, reason(env(v = 9, dev = "", ttl = 0)))
    }

    @Test fun everyValidEnvelopeFitsOneBurst() {
        val widest = env(
            dev = "d".repeat(64), ep = COMPANION_UINT32_MAX, seq = COMPANION_UINT32_MAX,
            ts = Long.MAX_VALUE, ttl = COMPANION_MAX_TTL_MS, action = CompanionAction.Tap("a".repeat(32)),
        )
        assertTrue(CompanionEnvelopeValidator.encodedSizeBytes(widest) <= COMPANION_MAX_ENVELOPE_BYTES)
    }

    @Test fun actionSetIsClosedToTapCancelAck() {
        val kinds = CompanionAction::class.sealedSubclasses.map { it.simpleName }.toSet()
        assertEquals(setOf("Tap", "Cancel", "Ack"), kinds)
    }
}
