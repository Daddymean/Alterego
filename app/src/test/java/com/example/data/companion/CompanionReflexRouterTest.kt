package com.example.data.companion

import com.example.data.companion.ble.CompanionDownlinkAction
import com.example.data.companion.ble.CompanionDownlinkCodec
import com.example.data.companion.ble.CompanionOutboundQueue
import com.example.data.companion.ble.CompanionSomaticCue
import com.example.data.grim.EncryptedFileGrimFieldCatalog
import com.example.data.grim.GrimAuditKind
import com.example.data.grim.GrimAuditScope
import com.example.data.grim.GrimFieldSourcing
import com.example.data.grim.GrimNetworkAuditLog
import com.example.data.grim.GrimSomaticBridge
import com.example.data.grim.InMemoryGrimNetworkAuditStore
import com.example.data.grim.grimLocalCommand
import com.example.data.grim.grimResetBidRecordsForTest
import java.nio.file.Files
import javax.crypto.KeyGenerator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CompanionReflexRouterTest {
    @Before
    fun setUp() {
        grimResetBidRecordsForTest()
        GrimFieldSourcing.resetForTest()
        GrimSomaticBridge.resetForTest()
    }

    @org.junit.After
    fun tearDown() {
        GrimFieldSourcing.resetForTest()
        GrimSomaticBridge.resetForTest()
        grimResetBidRecordsForTest()
    }

    @Test
    fun bidCorrectionSupersedesOldBuyVerdictAndWatchTapDraftsZeroLlm() {
        val dir = Files.createTempDirectory("grim_reflex_test").toFile()
        try {
            val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
            GrimFieldSourcing.attachCatalogStore(EncryptedFileGrimFieldCatalog(dir, keyProvider = { key }))

            var nowMono = 1_000L
            val nowWall = 1_766_000_000_000L
            val gate = CompanionGate(clock = { nowMono }, wallClock = { nowWall })
            assertTrue(gate.bind("watch-01"))

            val sentActions = mutableListOf<CompanionDownlinkAction>()
            val audit = GrimNetworkAuditLog(store = InMemoryGrimNetworkAuditStore(), clock = { nowWall })
            val outbound = CompanionOutboundQueue(phoneDeviceId = "phone-01", wallClock = { nowWall })
            var bargeInCount = 0

            val router = CompanionReflexRouter(
                gate = gate,
                auditLog = audit,
                outboundQueue = outbound,
                watchAddressProvider = { "AA:BB:CC:DD:EE:FF" },
                onBargeIn = { bargeInCount++ },
                onDownlinkEnqueued = { sentActions += it }
            )
            router.start()
            try {
                // 1. User runs /bid -> BUY signal pushes somatic cue to watch.
                grimLocalCommand("/bid sell=120 fees=18 ship=12 profit=30 premium=25 ask=48")
                assertEquals(1, sentActions.size)
                val first = sentActions.first() as CompanionDownlinkAction.Somatic
                assertEquals(CompanionSomaticCue.BUY, first.cue)
                assertEquals(2, first.haptic)
                assertTrue(first.label.contains("BUY"))

                // 2. User corrects premium to 35% -> ceiling drops to $44, ask $48 becomes PASS!
                // Router MUST emit supersede for the old BUY turn before pushing the new PASS cue.
                grimLocalCommand("/bid correct premium=35")
                assertEquals(3, sentActions.size)
                val sup = sentActions[1] as CompanionDownlinkAction.Supersede
                assertEquals(first.turn, sup.turn)
                val second = sentActions[2] as CompanionDownlinkAction.Somatic
                assertEquals(CompanionSomaticCue.PASS, second.cue)
                assertEquals(3, second.haptic)

                // 3. Watch sends TAP("bid.current") -> compact reply over BLE, zero LLM calls.
                val tapBid = CompanionEnvelope(1, "watch-01", 1L, 1L, nowWall, 5_000L, CompanionAction.Tap("bid.current"))
                val bidOutcome = router.onWatchEnvelope(tapBid, nowMono, nowWall)
                assertTrue(bidOutcome is CompanionGate.Decision.Accepted)
                val bidReply = sentActions.last() as CompanionDownlinkAction.Reply
                assertTrue("Expected current ceiling $44 in watch reply: ${bidReply.text}", bidReply.text.contains("$44"))

                // 4. Watch sends TAP("lot.confirm") -> commits latest sourcing signal into draft queue.
                nowMono += 100
                val tapConfirm = CompanionEnvelope(1, "watch-01", 1L, 2L, nowWall, 5_000L, CompanionAction.Tap("lot.confirm"))
                router.onWatchEnvelope(tapConfirm, nowMono, nowWall)
                val confirmReply = sentActions.last() as CompanionDownlinkAction.Reply
                assertTrue("Expected draft confirmation: ${confirmReply.text}", confirmReply.text.contains("Draft #1"))
                assertTrue(grimLocalCommand("/draft list")!!.contains("Draft #1"))

                // 5. Watch sends CANCEL -> immediate phone barge-in.
                nowMono += 100
                val cancel = CompanionEnvelope(1, "watch-01", 1L, 3L, nowWall, 5_000L, CompanionAction.Cancel())
                router.onWatchEnvelope(cancel, nowMono, nowWall)
                assertEquals(1, bargeInCount)

                // 6. Audit proof: zero WAN events, all BLE actions logged with redacted MAC.
                assertTrue(audit.summaryLine().contains("0 WAN events"))
                assertTrue(audit.entries().all { it.kind.scope == GrimAuditScope.LOCAL_BLE })
                assertTrue(audit.entries().any { it.kind == GrimAuditKind.BLE_DOWNLINK_SENT })
                assertTrue(audit.entries().none { it.endpoint.contains("AA:BB:CC") })

                // Confirm outbound queue actually holds decodable wire packets.
                val pkt = outbound.nextChunkToSend()
                assertTrue(pkt != null)
                assertTrue(CompanionDownlinkCodec.decode(pkt!!.copyOfRange(4, pkt.size)) is CompanionDownlinkCodec.DecodeResult.Ok)
            } finally {
                router.stop()
            }
        } finally {
            dir.deleteRecursively()
        }
    }
}
