package com.example.data.companion.ble

import com.example.data.companion.CompanionGate
import com.example.data.companion.CompanionReflexRouter
import com.example.data.grim.GrimFieldSourcing
import com.example.data.grim.GrimNetworkAuditLog
import com.example.data.grim.GrimSomaticBridge
import com.example.data.grim.InMemoryGrimNetworkAuditStore
import com.example.data.grim.grimLocalCommand
import com.example.data.grim.grimResetBidRecordsForTest
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * End-to-end 250-turn bidirectional Kotlin <-> C11 soak test exercising real
 * `GrimFieldSourcing` (/comp seed, /comp export, /melt, /bid, /bid correct,
 * /margin, /manifest), `CompanionOutboundQueue` (0xC1 + 0xC2 at MTU 23 & 247),
 * `CompanionBleSession`, `CompanionGate`, `CompanionReflexRouter`, and the
 * compiled C11 `test_cross_project_soak --replay-stream` watch runtime.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CompanionEndToEndSoakTest {

    @Before
    fun setUp() {
        grimResetBidRecordsForTest()
        GrimFieldSourcing.resetForTest()
        GrimSomaticBridge.resetForTest()
    }

    @After
    fun tearDown() {
        grimResetBidRecordsForTest()
        GrimFieldSourcing.resetForTest()
        GrimSomaticBridge.resetForTest()
    }

    private fun findRepoRoot(): File {
        var dir = File(System.getProperty("user.dir") ?: ".").absoluteFile
        repeat(4) {
            if (File(dir, "firmware/watch-esp32s3/host_test/test_cross_project_soak.c").isFile) return dir
            dir = dir.parentFile ?: return dir
        }
        return dir
    }

    private fun toHex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it.toInt() and 0xFF) }
    private fun hexToBytes(hex: String): ByteArray = ByteArray(hex.length / 2) { i ->
        hex.substring(i * 2, i * 2 + 2).toInt(16).toByte()
    }

    @Test
    fun bidirectional250TurnPhoneWatchSoakCompletesWithZeroWanAndVerifiedCompCache() {
        val root = findRepoRoot()
        val gccOk = runCatching { ProcessBuilder("gcc", "--version").start().waitFor() == 0 }.getOrDefault(false)
        assumeTrue("gcc not available on host; skipping C11 soak replay", gccOk)

        val buildDir = File(root, "firmware/watch-esp32s3/host_test/build").apply { mkdirs() }
        val inc = File(root, "firmware/watch-esp32s3/components/companion_protocol/include")
        val hudInc = File(root, "firmware/watch-esp32s3/components/somatic_hud/include")
        val compDir = File(root, "firmware/watch-esp32s3/components/companion_protocol")
        val hudDir = File(root, "firmware/watch-esp32s3/components/somatic_hud")
        val soakBin = File(buildDir, "junit_cross_project_soak")

        val compile = ProcessBuilder(
            "gcc", "-std=c11", "-Wall", "-Wextra", "-Werror", "-Wconversion",
            "-I", inc.absolutePath, "-I", hudInc.absolutePath,
            File(compDir, "companion_protocol.c").absolutePath,
            File(compDir, "companion_downlink.c").absolutePath,
            File(compDir, "companion_runtime.c").absolutePath,
            File(hudDir, "somatic_hud.c").absolutePath,
            File(root, "firmware/watch-esp32s3/host_test/test_cross_project_soak.c").absolutePath,
            "-o", soakBin.absolutePath,
        ).redirectErrorStream(true).start()
        val compileOut = compile.inputStream.bufferedReader().readText()
        assertEquals("C11 soak compile failed: $compileOut", 0, compile.waitFor())

        // Seed 6 reference comps and generate a real 250-turn bidirectional script.
        val seedMsg = grimLocalCommand("/comp seed")!!
        assertTrue(seedMsg.contains("Seeded 6"))
        val exportJson = grimLocalCommand("/comp export")!!.toByteArray(Charsets.UTF_8)
        assertTrue(exportJson.size <= COMPANION_MAX_COMP_SNAPSHOT_BYTES)

        var nowMono = 1_000L
        var nowWall = 1_766_000_000_000L
        val audit = GrimNetworkAuditLog(store = InMemoryGrimNetworkAuditStore(), clock = { nowWall })
        val gate = CompanionGate(clock = { nowMono }, wallClock = { nowWall }).also { it.bind("watch-soak01") }
        val allowlist = CompanionDeviceAllowlist(listOf("AA:BB:CC:DD:EE:99"))
        val bleSession = CompanionBleSession(
            gate = gate,
            allowlist = allowlist,
            monotonicClock = { nowMono },
            wallClock = { nowWall },
        )
        bleSession.start(bleSupported = true, adapterEnabled = true, hasConnectPermission = true, hasScanPermission = true)
        bleSession.onConnecting("AA:BB:CC:DD:EE:99", isBonded = true)
        bleSession.onGattConnected("AA:BB:CC:DD:EE:99")
        bleSession.onMtuNegotiated("AA:BB:CC:DD:EE:99", 247)
        bleSession.onServicesDiscovered("AA:BB:CC:DD:EE:99", hasEventCharacteristic = true)
        bleSession.onSubscribed("AA:BB:CC:DD:EE:99")

        val outbound = CompanionOutboundQueue("phone-01", wallClock = { nowWall })
        val scriptFile = File(buildDir, "junit_soak_stream.txt")
        val sb = StringBuilder()
        sb.appendLine("WALL $nowWall")

        fun drainQueue(tag: String) {
            var chunk = outbound.nextChunkToSend()
            while (chunk != null) {
                sb.appendLine("$tag ${toHex(chunk)}")
                chunk = outbound.onChunkWritten(true)
            }
        }

        // Stream 0xC2 /comp export snapshot at minimum BLE MTU 23 first.
        sb.appendLine("MTU 23")
        outbound.enqueueCompSnapshot(exportJson, 23)
        drainQueue("C2")

        // 250 mixed turns across MTU 23 and 247 with local verdicts, corrections, and TAP->Reply->ACK.
        val router = CompanionReflexRouter(
            gate = gate,
            auditLog = audit,
            outboundQueue = outbound,
            attMtuProvider = { 247 },
            watchAddressProvider = { "AA:BB:CC:DD:EE:99" },
            onDownlinkEnqueued = { drainQueue("C1") },
        )
        router.start()
        try {
            var tapsSent = 0
            for (turn in 1..250) {
                val mtu = if (turn % 2 == 0) 23 else 247
                sb.appendLine("MTU $mtu")
                sb.appendLine("TICK 120")
                nowMono += 120L
                nowWall += 120L
                when (turn % 5) {
                    0 -> {
                        sb.appendLine("TAP bid.current")
                        tapsSent++
                        // Enqueue matching final reply so watch emits automatic ACK(tap_seq).
                        outbound.enqueue(CompanionDownlinkAction.Reply(turn.toLong(), "Limit is \$48", final = true), mtu)
                    }
                    1 -> grimLocalCommand("/bid sell=120 fees=18 ship=12 profit=30 premium=25 ask=48")
                    2 -> grimLocalCommand("/bid correct premium=30")
                    3 -> grimLocalCommand("/margin cost=180 sell=320 fees=13.25% ship=14")
                    else -> grimLocalCommand("/manifest 2x Walkman @ 200; 2x Seiko @ 200 | ask=500 fees=10%")
                }
                drainQueue("C1")
            }
            scriptFile.writeText(sb.toString())

            val proc = ProcessBuilder(soakBin.absolutePath, "--replay-stream", scriptFile.absolutePath)
                .redirectErrorStream(true).start()
            val outLines = proc.inputStream.bufferedReader().readLines()
            val exit = proc.waitFor()
            val summary = outLines.lastOrNull { it.startsWith("SOAK_REPLAY_OK") }.orEmpty()
            assertEquals("C11 soak replay failed (exit=$exit): ${outLines.takeLast(5)}", 0, exit)
            assertTrue("Expected comps=6 in C11 soak summary: $summary", summary.contains("comps=6 "))
            assertTrue("Expected acks=$tapsSent in C11 soak summary: $summary", summary.contains("acks=$tapsSent "))

            // Feed every UP chunk emitted by C11 watch back through Kotlin BLE session + gate!
            var acceptedUplinks = 0
            for (line in outLines) {
                if (!line.startsWith("UP ")) continue
                val bytes = hexToBytes(line.removePrefix("UP "))
                val outcome = bleSession.onCharacteristicNotification("AA:BB:CC:DD:EE:99", bytes)
                assertTrue(
                    "Unexpected BLE outcome: $outcome",
                    outcome is CompanionBleSession.PacketOutcome.AwaitingMoreChunks ||
                        outcome is CompanionBleSession.PacketOutcome.GateDecision,
                )
                if (outcome is CompanionBleSession.PacketOutcome.GateDecision) {
                    assertTrue(
                        "Expected Accepted uplink from C11 watch, got ${outcome.decision}",
                        outcome.decision is CompanionGate.Decision.Accepted,
                    )
                    acceptedUplinks++
                    nowMono += 150L
                    nowWall += 150L
                }
            }
            // Expect 50 TAPs + 50 automatic ACKs = 100 accepted uplinks.
            assertEquals(tapsSent * 2, acceptedUplinks)
            assertTrue("Expected 0 WAN events in audit: ${audit.summaryLine()}", audit.summaryLine().contains("0 WAN events"))
        } finally {
            router.stop()
        }
    }
}
