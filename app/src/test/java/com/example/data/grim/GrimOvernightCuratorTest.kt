package com.example.data.grim

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.test.runTest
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
class GrimOvernightCuratorTest {
    @Before
    fun setUp() {
        grimResetBidRecordsForTest()
        GrimFieldSourcing.resetForTest()
        GrimSomaticBridge.resetForTest()
        GrimSovereignSoul.session.resetForTest()
        GrimOvernightCurator.session.resetForTest()
    }

    @After
    fun tearDown() {
        grimResetBidRecordsForTest()
        GrimFieldSourcing.resetForTest()
        GrimSomaticBridge.resetForTest()
        GrimSovereignSoul.session.resetForTest()
        GrimOvernightCurator.session.resetForTest()
    }

    @Test
    fun curatorRunsSyntheticRegressionGateStagesMorningProposalsAndExecutesOnlyOnExplicitApprove() = runTest {
        val prefs = ApplicationProvider.getApplicationContext<Context>()
            .getSharedPreferences("grim_overnight_test", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()

        val memCurator = GrimWorkingMemoryCurator(staleRecallThreshold = 3)
        val overnight = GrimOvernightCurator.session
        val memory = GrimMemory(prefs, curator = memCurator, overnightCurator = overnight)

        memory.execute("/remember stale_topic = old unused auction note")
        memory.execute("/remember bias = always assume everyone never pays")
        memory.execute("/remember active = compare sold comps first")
        repeat(3) { memory.recall("compare active lots") }

        GrimSovereignSoul.session.append(
            kind = GrimVerbatimKind.VOICE_NOTE,
            title = "Morning test note",
            body = "Checked brass lamp base weight",
        )

        val runReport = memory.execute("/morning run").message
        assertTrue("Expected regression gate PASS: $runReport", runReport.contains("Gate: PASS"))
        assertTrue("Expected FTS rebuild mention: $runReport", runReport.contains("FTS4 rebuilt"))
        assertTrue("Expected proposal staged for stale_topic: $runReport", runReport.contains("stale_topic"))
        assertTrue("Expected proposal staged for bias: $runReport", runReport.contains("bias"))

        // Zero autonomous mutations allowed before explicit approval.
        val beforeListing = memory.execute("/memory").message
        assertTrue(beforeListing.contains("stale_topic ="))
        assertTrue(beforeListing.contains("bias ="))

        val pending = overnight.proposals()
        val staleId = pending.first { it.topic == "stale_topic" }.id
        val biasId = pending.first { it.topic == "bias" }.id

        val approvedMsg = memory.execute("/morning approve $staleId").message
        assertTrue("Expected approval execution: $approvedMsg", approvedMsg.contains("stale_topic"))
        val afterApprove = memory.execute("/memory").message
        assertFalse("Approved /forget should remove stale_topic", afterApprove.contains("stale_topic ="))
        assertTrue("Dismissed/unapproved bias must remain", afterApprove.contains("bias ="))

        val dismissedMsg = memory.execute("/morning dismiss $biasId").message
        assertTrue(dismissedMsg.contains("Dismissed #$biasId"))
        assertTrue("Dismissing must leave bias intact", memory.execute("/memory").message.contains("bias ="))
        assertTrue(memory.execute("/morning").message.contains("No pending morning proposals"))
    }

    @Test
    fun jobSchedulerConfiguresChargingAndDeviceIdleConstraints() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val jobInfo = GrimCuratorJobService.buildJobInfo(context)
        assertTrue("Overnight job must require charging", jobInfo.isRequireCharging)
        assertTrue("Overnight job must require device idle", jobInfo.isRequireDeviceIdle)
        assertTrue("Overnight job must be periodic", jobInfo.isPeriodic)
        assertEquals(GrimCuratorJobService.JOB_ID, jobInfo.id)
    }
}
