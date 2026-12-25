package com.example.data.grim

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class GrimVoiceCaptureTest {

    @Before
    fun setUp() {
        GrimFieldSourcing.resetForTest()
        GrimSomaticBridge.resetForTest()
        GrimSovereignSoul.session.resetForTest()
        GrimOvernightCurator.session.resetForTest()
    }

    @Test
    fun spokenSourcingParserTranslatesFieldQueriesWithoutHijackingNormalChat() {
        assertEquals(
            "/melt 14k 12.4g spot=2650 payout=80% ask=450",
            GrimSpokenSourcingParser.toDeterministicCommand(
                "melt check 14 karat 12.4 grams spot 2650 payout 80 percent asking 450"
            )
        )
        assertEquals(
            "/melt .925 480gr spot=32 payout=85%",
            GrimSpokenSourcingParser.toDeterministicCommand(
                "melt sterling 480 grains spot 32 payout 85"
            )
        )
        assertEquals(
            "/comp Sony Walkman ask=280",
            GrimSpokenSourcingParser.toDeterministicCommand("deal check Sony Walkman asking 280")
        )
        assertEquals(
            "/convert 10 dwt to g",
            GrimSpokenSourcingParser.toDeterministicCommand("convert 10 pennyweights to grams")
        )
        assertEquals(
            "/bid current",
            GrimSpokenSourcingParser.toDeterministicCommand("what is my current max bid?")
        )
        // Normal conversational chat must not be hijacked.
        assertNull(GrimSpokenSourcingParser.toDeterministicCommand("I feel golden today and wanted to reflect"))
        assertNull(GrimSpokenSourcingParser.toDeterministicCommand("tell me about vintage gold coins"))

        // End-to-end deterministic execution of parsed melt command.
        val cmd = GrimSpokenSourcingParser.toDeterministicCommand(
            "melt check sterling 480 grains spot 32 payout 85 percent"
        )!!
        val result = grimLocalCommand(cmd)
        assertNotNull(result)
        assertTrue("Expected \$29.60 melt calculation: $result", result!!.contains("\$29.60"))
    }

    @Test
    fun voiceNoteStructurerArchivesVerbatimAndStagesHitlProposalsWithoutMutatingMemoryOrCatalog() {
        val soul = GrimSovereignSoul(store = InMemoryGrimSovereignSoulStore(), clock = { 1_766_300_000_000L })
        val curator = GrimOvernightCurator(clock = { 1_766_300_000_000L })

        val result = GrimVoiceNoteStructurer.capture(
            transcript = "Sony Walkman TPS-L2 sold for \$650. I prefer concise sterling comps. Remind me to inspect clasp hinge.",
            soul = soul,
            curator = curator,
        )

        assertEquals(GrimVerbatimKind.VOICE_NOTE, result.soulRecord.kind)
        assertEquals(1, soul.records().size)
        assertTrue(soul.verifyIntegrity().valid)
        assertEquals(3, result.proposals.size)
        assertTrue(result.proposals.any { it.suggestedCommand == "/comp save Sony Walkman TPS-L2 | sold=650" && it.origin == "voice" })
        assertTrue(result.proposals.any { it.topic == "always" && it.suggestedCommand.startsWith("/remember always = I prefer concise") })
        assertTrue(result.proposals.any { it.topic == "task_inspect" && it.suggestedCommand.startsWith("/remember task_inspect = ") })

        // Zero automatic mutations to catalog or memory before explicit /morning approve <id>.
        val catalog = GrimFieldSourcing.exportCatalogSnapshot()
        assertTrue("Comp catalog must stay untouched before HITL approval", catalog.comps.isEmpty())

        // Overnight hygiene pass must preserve unreviewed voice proposals.
        val report = curator.runOvernightPass(
            notes = emptyMap(),
            memoryCurator = GrimWorkingMemoryCurator(),
            soul = soul,
            auditLog = GrimNetworkAuditLog(store = InMemoryGrimNetworkAuditStore()),
        )
        assertTrue(report.gatePassed)
        assertEquals("Voice proposals must survive overnight hygiene pass", 3, curator.proposals().size)

        // Dispatch via /voice command works cleanly too.
        val cmdOut = grimLocalCommand("/voice Tudor Submariner sold for \$4200")!!
        assertTrue(cmdOut.contains("Staged 1 /morning HITL proposal"))
        assertTrue(cmdOut.contains("Zero memory modified"))
    }
}
