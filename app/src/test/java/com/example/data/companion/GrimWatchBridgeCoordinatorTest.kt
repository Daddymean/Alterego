package com.example.data.companion

import com.example.data.companion.ble.CompanionDeviceAllowlist
import com.example.data.companion.ble.CompanionDownlinkAction
import com.example.data.companion.ble.CompanionWatchState
import com.example.data.grim.GrimFieldSourcing
import com.example.data.grim.GrimNetworkAuditLog
import com.example.data.grim.GrimSomaticBridge
import com.example.data.grim.InMemoryGrimNetworkAuditStore
import com.example.data.grim.grimLocalCommand
import com.example.data.grim.grimResetBidRecordsForTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class GrimWatchBridgeCoordinatorTest {

    private class FakeWatchBleLink(val allowlist: CompanionDeviceAllowlist) : WatchBleLink {
        var started = false
        var stopped = false
        val downlinks = mutableListOf<CompanionDownlinkAction>()
        val compSnapshots = mutableListOf<String>()

        override fun stateSummary(): String = if (started && !stopped) "connected(mtu=247)" else "stopped"
        override fun currentMtu(): Int = 247
        override fun start() { started = true }
        override fun stop() { stopped = true }
        override fun sendDownlink(action: CompanionDownlinkAction): Boolean {
            downlinks += action
            return true
        }
        override fun sendCompSnapshot(snapshotJson: String): Boolean {
            compSnapshots += snapshotJson
            return true
        }
    }

    @Before
    fun setUp() {
        grimResetBidRecordsForTest()
        GrimFieldSourcing.resetForTest()
        GrimSomaticBridge.resetForTest()
        GrimWatchBridgeCoordinator.session.resetForTest()
    }

    @After
    fun tearDown() {
        grimResetBidRecordsForTest()
        GrimFieldSourcing.resetForTest()
        GrimSomaticBridge.resetForTest()
        GrimWatchBridgeCoordinator.session.resetForTest()
    }

    @Test
    fun unboundCoordinatorIsFailClosedAndRejectsMalformedIdentifiers() {
        val audit = GrimNetworkAuditLog(store = InMemoryGrimNetworkAuditStore(), clock = { 1_766_500_000_000L })
        var factoryCalls = 0
        val coordinator = GrimWatchBridgeCoordinator(monotonicClock = { 1_000L }, wallClock = { 1_766_500_000_000L }, auditLog = audit)
        coordinator.attachAndroidLinkFactory { _, allowlist, _ ->
            factoryCalls++
            FakeWatchBleLink(allowlist)
        }

        assertTrue(coordinator.executeCommand("status").contains("UNBOUND"))
        assertEquals(0, factoryCalls)
        assertTrue(audit.entries().isEmpty())

        assertTrue(coordinator.executeCommand("bind bad!id AA:BB:CC:DD:EE:FF").startsWith("Refused:"))
        assertTrue(coordinator.executeCommand("bind watch-01 NOT-A-MAC").startsWith("Refused:"))
        assertEquals(0, factoryCalls)

        coordinator.onTurnStarted()
        coordinator.onTurnCommitted(1L, "Ignored while unbound")
        assertTrue(audit.entries().isEmpty())
    }

    @Test
    fun bindForwardsSomaticVerdictsTurnLifecycleBargeInCompSyncAndUnbindCleanly() {
        val audit = GrimNetworkAuditLog(store = InMemoryGrimNetworkAuditStore(), clock = { 1_766_500_000_000L })
        val coordinator = GrimWatchBridgeCoordinator(monotonicClock = { 1_000L }, wallClock = { 1_766_500_000_000L }, auditLog = audit)
        var fakeLink: FakeWatchBleLink? = null
        coordinator.attachAndroidLinkFactory { _, allowlist, _ ->
            FakeWatchBleLink(allowlist).also { fakeLink = it }
        }

        val bindMsg = coordinator.executeCommand("bind watch-01 AA:BB:CC:DD:EE:FF")
        assertTrue("Expected redacted MAC in bind reply: $bindMsg", bindMsg.contains("bt:..:EE:FF"))
        assertFalse("Raw MAC must never appear in reply: $bindMsg", bindMsg.contains("AA:BB:CC:DD:EE:FF"))
        assertTrue(fakeLink?.started == true)

        // Bind cancel handler and verify watch CANCEL triggers barge-in callback.
        var cancelled = false
        coordinator.bindCancelHandler { cancelled = true }
        val env = CompanionEnvelope(
            schemaVersion = COMPANION_SCHEMA_VERSION,
            deviceId = "watch-01",
            epochId = 1L,
            seq = 1L,
            timestampMs = 1_766_500_000_000L,
            ttlMs = 5_000L,
            action = CompanionAction.Cancel(),
        )
        val decision = coordinator.onWatchEnvelope(env, receivedAtMs = 1_000L, nowWallMs = 1_766_500_000_000L)
        assertTrue(decision is CompanionGate.Decision.Accepted)
        assertTrue(cancelled)

        // Turn lifecycle + somatic bridge forwarding.
        coordinator.onTurnStarted()
        coordinator.onTurnCommitted(7L, "Limit is \$48.")
        grimLocalCommand("/bid sell=120 fees=18 ship=12 profit=30 premium=25 ask=48")
        assertTrue(fakeLink!!.downlinks.any { it is CompanionDownlinkAction.State && it.state == CompanionWatchState.THINKING })
        assertTrue(fakeLink!!.downlinks.any { it is CompanionDownlinkAction.Reply && it.turn == 7L })
        assertTrue(fakeLink!!.downlinks.any { it is CompanionDownlinkAction.Somatic })

        // /watch sync queues bounded /comp export JSON over 0xC2.
        grimLocalCommand("/comp save Sony Walkman TPS-L2 | sold=650")
        val syncMsg = coordinator.executeCommand("sync")
        assertTrue("Expected queued 0xC2 confirmation: $syncMsg", syncMsg.contains("Queued 0xC2"))
        assertEquals(1, fakeLink!!.compSnapshots.size)
        assertTrue(fakeLink!!.compSnapshots.first().toByteArray(Charsets.UTF_8).size <= 4096)

        // Unbind stops link and clears state.
        assertEquals("Watch unbound; BLE link stopped.", coordinator.executeCommand("unbind"))
        assertTrue(fakeLink!!.stopped)
        assertTrue(coordinator.executeCommand("status").contains("UNBOUND"))
        assertTrue(audit.summaryLine().contains("0 WAN events"))
    }
}
