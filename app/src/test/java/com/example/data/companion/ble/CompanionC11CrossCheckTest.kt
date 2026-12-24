package com.example.data.companion.ble

import com.example.data.companion.CompanionAction
import com.example.data.companion.CompanionEnvelope
import com.example.data.grim.GrimFieldSourcing
import com.example.data.grim.grimLocalCommand
import java.io.File
import java.nio.charset.StandardCharsets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Automated byte-for-byte parity check between the portable C11 watch firmware
 * core (`companion_protocol.c` / `companion_downlink.c` / `companion_runtime.c`)
 * and the Android Kotlin codecs (`CompanionWireCodec` / `CompanionFrameCodec` /
 * `CompanionDownlinkCodec` / `CompanionCompSyncCodec`).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CompanionC11CrossCheckTest {

    private fun findRepoRoot(): File {
        var dir = File(System.getProperty("user.dir") ?: ".").absoluteFile
        repeat(4) {
            if (File(dir, "firmware/watch-esp32s3/host_test/test_companion_protocol.c").isFile) return dir
            dir = dir.parentFile ?: return dir
        }
        return dir
    }

    private fun hexToBytes(hex: String): ByteArray = ByteArray(hex.length / 2) { i ->
        hex.substring(i * 2, i * 2 + 2).toInt(16).toByte()
    }

    private fun toHex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it.toInt() and 0xFF) }

    private fun sampleEnv(
        dev: String = "watch-01",
        ep: Long = 1L,
        seq: Long = 1L,
        ts: Long = 1_766_000_000_000L,
        ttl: Long = 5_000L,
        action: CompanionAction = CompanionAction.Tap("reply"),
    ) = CompanionEnvelope(1, dev, ep, seq, ts, ttl, action)

    @Test
    fun c11AndKotlinUplinkAndDownlinkCodecsMatchByteForByte() {
        val root = findRepoRoot()
        val gccCheck = runCatching {
            ProcessBuilder("gcc", "--version").start().waitFor() == 0
        }.getOrDefault(false)
        assumeTrue("gcc not available on host; skipping C11 parity check", gccCheck)

        val buildDir = File(root, "firmware/watch-esp32s3/host_test/build")
        buildDir.mkdirs()
        val hostTest = File(root, "firmware/watch-esp32s3/host_test")
        val inc = File(root, "firmware/watch-esp32s3/components/companion_protocol/include")
        val cpC = File(root, "firmware/watch-esp32s3/components/companion_protocol/companion_protocol.c")
        val dlC = File(root, "firmware/watch-esp32s3/components/companion_protocol/companion_downlink.c")

        val upBin = File(buildDir, "junit_cp_crosscheck")
        val compileUp = ProcessBuilder(
            "gcc", "-std=c11", "-Wall", "-Wextra", "-Werror",
            "-I", inc.absolutePath, cpC.absolutePath,
            File(hostTest, "test_companion_protocol.c").absolutePath,
            "-o", upBin.absolutePath
        ).redirectErrorStream(true).start()
        val compileUpOut = compileUp.inputStream.bufferedReader().readText()
        assertEquals("C11 uplink compile failed: $compileUpOut", 0, compileUp.waitFor())

        val dumpProc = ProcessBuilder(upBin.absolutePath, "--dump").start()
        val lines = dumpProc.inputStream.bufferedReader().readLines().filter { it.isNotBlank() }
        assertEquals("C11 uplink --dump failed", 0, dumpProc.waitFor())
        assertTrue("Expected non-empty C11 vector dump", lines.isNotEmpty())

        val envelopes = mapOf(
            "tap_target" to sampleEnv(),
            "tap_nobody" to sampleEnv(action = CompanionAction.Tap(null)),
            "cancel_nobody" to sampleEnv(action = CompanionAction.Cancel(null)),
            "cancel_turn0" to sampleEnv(action = CompanionAction.Cancel(0L)),
            "cancel_turnmax" to sampleEnv(action = CompanionAction.Cancel(4_294_967_295L)),
            "ack" to sampleEnv(seq = 2L, action = CompanionAction.Ack(1L)),
            "ack_max" to sampleEnv(seq = 2L, action = CompanionAction.Ack(4_294_967_295L)),
            "max_fields" to sampleEnv(
                dev = "Z".repeat(64),
                ep = 4_294_967_295L,
                seq = 4_294_967_295L,
                ts = Long.MAX_VALUE,
                ttl = 65_535L,
                action = CompanionAction.Tap("t".repeat(32)),
            ),
            "charset" to sampleEnv(dev = "A_b-9", ts = 0L, ttl = 1L, action = CompanionAction.Tap("reply.v2_ok-1")),
            "bad_dev_empty" to sampleEnv(dev = ""),
            "bad_target" to sampleEnv(action = CompanionAction.Tap("a b")),
            "bad_ttl" to sampleEnv(ttl = 0L),
        )

        val encodedByCase = HashMap<String, ByteArray>()
        var verifiedEnvelopes = 0
        var verifiedFrames = 0
        var verifiedRejectedFrames = 0
        for (line in lines) {
            val parts = line.split("|")
            when (parts[0]) {
                "E" -> {
                    assertTrue("Malformed E record: $line", parts.size >= 3)
                    val name = parts[1]
                    val spec = parts[2]
                    val expected = envelopes[name] ?: error("Unknown C11 envelope case: $name")
                    val kotlinHex = runCatching { toHex(CompanionWireCodec.encode(expected)) }.getOrNull()
                    if (spec.startsWith("ERR")) {
                        assertEquals("Expected Kotlin to reject $name (C returned $spec)", null, kotlinHex)
                    } else {
                        val cBytes = hexToBytes(spec)
                        assertEquals("Envelope byte-for-byte mismatch for $name", spec, kotlinHex)
                        val decoded = CompanionWireCodec.decode(cBytes)
                        assertTrue("Kotlin failed to decode C11 envelope $name: $decoded", decoded is CompanionWireCodec.DecodeResult.Ok)
                        assertEquals("Decoded envelope mismatch for $name", expected, (decoded as CompanionWireCodec.DecodeResult.Ok).envelope)
                        encodedByCase[name] = cBytes
                    }
                    verifiedEnvelopes++
                }
                "F" -> {
                    assertTrue("Malformed F record: $line", parts.size >= 5)
                    val name = parts[1]
                    val mtu = parts[2].toInt()
                    val frameId = parts[3].toInt()
                    val spec = parts[4]
                    val payload = if (name.startsWith("raw")) {
                        val len = name.removePrefix("raw").toInt()
                        ByteArray(len) { (it * 31 + 17).toByte() }
                    } else {
                        encodedByCase[name] ?: error("Missing payload for C11 frame case: $name")
                    }
                    val clampedMtu = mtu.coerceIn(COMPANION_BLE_MIN_MTU, COMPANION_BLE_MAX_MTU)
                    val kotlinChunks = runCatching {
                        CompanionFrameCodec.chunk(payload, frameId, clampedMtu - COMPANION_ATT_HEADER_BYTES)
                            .joinToString(",") { toHex(it) }
                    }.getOrNull()
                    if (spec.startsWith("ERR")) {
                        assertEquals("Expected Kotlin to reject frame $name mtu=$mtu (C returned $spec)", null, kotlinChunks)
                        verifiedRejectedFrames++
                    } else {
                        assertEquals("Frame chunks mismatch for $name mtu=$mtu", spec, kotlinChunks)
                        val assembler = CompanionFrameAssembler()
                        var complete: ByteArray? = null
                        var ts = 1_000L
                        for (chunkHex in spec.split(",")) {
                            when (val res = assembler.onChunk(hexToBytes(chunkHex), receivedAtMs = ts)) {
                                is CompanionFrameAssembler.Result.Complete -> {
                                    assertEquals("frameId mismatch for $name mtu=$mtu", frameId, res.frameId)
                                    complete = res.payload
                                }
                                is CompanionFrameAssembler.Result.Error -> {
                                    throw AssertionError("Assembler error for $name mtu=$mtu: ${res.reason}")
                                }
                                else -> Unit
                            }
                            ts += 5L
                        }
                        assertTrue("Expected complete reassembly for $name mtu=$mtu", complete != null && complete.contentEquals(payload))
                        if (!name.startsWith("raw")) {
                            val decoded = CompanionWireCodec.decode(complete!!)
                            assertTrue("Reassembled C11 frame $name failed decode: $decoded", decoded is CompanionWireCodec.DecodeResult.Ok)
                        }
                        verifiedFrames++
                    }
                }
            }
        }
        assertTrue("Expected at least 12 verified C11 envelopes, got $verifiedEnvelopes", verifiedEnvelopes >= 12)
        assertTrue("Expected at least 100 reassembled C11 frames, got $verifiedFrames", verifiedFrames >= 100)
        assertTrue("Expected rejected frame vectors, got $verifiedRejectedFrames", verifiedRejectedFrames >= 1)

        // Verify exact byte-for-byte downlink parity across state, reply, somatic, supersede.
        val dlBin = File(buildDir, "junit_dl_crosscheck")
        val compileDl = ProcessBuilder(
            "gcc", "-std=c11", "-Wall", "-Wextra", "-Werror",
            "-I", inc.absolutePath, cpC.absolutePath, dlC.absolutePath,
            File(hostTest, "test_downlink_and_reflex.c").absolutePath,
            "-o", dlBin.absolutePath
        ).redirectErrorStream(true).start()
        val compileDlOut = compileDl.inputStream.bufferedReader().readText()
        assertEquals("C11 downlink compile failed: $compileDlOut", 0, compileDl.waitFor())

        val dlProc = ProcessBuilder(dlBin.absolutePath, "--dump").start()
        val dlLines = dlProc.inputStream.bufferedReader().readLines()
        assertEquals("C11 downlink --dump failed", 0, dlProc.waitFor())
        assertTrue("Expected downlink vectors from C11", dlLines.isNotEmpty())

        var verifiedDl = 0
        for (line in dlLines) {
            if (!line.startsWith("DL ")) continue
            val json = line.removePrefix("DL ")
            val decoded = CompanionDownlinkCodec.decode(json.toByteArray(StandardCharsets.UTF_8))
            assertTrue("Kotlin failed to decode C11 downlink JSON: $json -> $decoded", decoded is CompanionDownlinkCodec.DecodeResult.Ok)
            val reEncoded = CompanionDownlinkCodec.encode((decoded as CompanionDownlinkCodec.DecodeResult.Ok).envelope)
            assertEquals("Downlink byte-for-byte parity mismatch", json, reEncoded.toString(StandardCharsets.UTF_8))
            verifiedDl++
        }
        assertTrue("Expected at least 4 verified downlink vectors, got $verifiedDl", verifiedDl >= 4)

        // Also validate Kotlin uplink encoding decodes identically to expected envelope.
        val sampleTap = CompanionEnvelope(1, "watch-01", 1L, 1L, 1_766_000_000_000L, 5_000L, CompanionAction.Tap("bid.current"))
        assertEquals(
            """{"v":1,"dev":"watch-01","ep":1,"seq":1,"ts":1766000000000,"ttl_ms":5000,"type":"tap","body":{"target":"bid.current"}}""",
            CompanionWireCodec.encode(sampleTap).toString(StandardCharsets.UTF_8)
        )
    }

    @Test
    fun kotlinCompExportSyncsAndVerifiesInsideC11WatchRuntime() {
        val root = findRepoRoot()
        val gccCheck = runCatching {
            ProcessBuilder("gcc", "--version").start().waitFor() == 0
        }.getOrDefault(false)
        assumeTrue("gcc not available on host; skipping C11 comp-sync check", gccCheck)

        GrimFieldSourcing.resetForTest()
        try {
            grimLocalCommand("/comp save 14K Gold Ring Lot 42 | sold=645 low=500 high=750 fees=13% ship=15.65")
            grimLocalCommand("/comp save Sterling Silver Chain | sold=155 low=120 high=180 fees=13% ship=14.85")
            val exportJson = grimLocalCommand("/comp export")!!
            val exportBytes = exportJson.toByteArray(StandardCharsets.UTF_8)
            assertTrue("Export exceeded 4096 B: ${exportBytes.size}", exportBytes.size in 1..COMPANION_MAX_COMP_SNAPSHOT_BYTES)

            // Chunk at minimum BLE MTU 23 (20 B ATT payload = 16 B data/chunk) via Kotlin 0xC2 codec.
            val chunks = CompanionCompSyncCodec.chunk(exportBytes, snapshotId = 5, maxNotificationPayloadBytes = 20)
            assertTrue("Expected multi-chunk 0xC2 stream at MTU 23", chunks.size > 10)

            val buildDir = File(root, "firmware/watch-esp32s3/host_test/build")
            buildDir.mkdirs()
            val hexFile = File(buildDir, "junit_comp_chunks.txt")
            hexFile.writeText(chunks.joinToString("\n") { toHex(it) } + "\n")

            val inc = File(root, "firmware/watch-esp32s3/components/companion_protocol/include")
            val compDir = File(root, "firmware/watch-esp32s3/components/companion_protocol")
            val hostTest = File(root, "firmware/watch-esp32s3/host_test")
            val rtBin = File(buildDir, "junit_rt_crosscheck")

            val compile = ProcessBuilder(
                "gcc", "-std=c11", "-Wall", "-Wextra", "-Werror", "-Wconversion",
                "-I", inc.absolutePath,
                File(compDir, "companion_protocol.c").absolutePath,
                File(compDir, "companion_downlink.c").absolutePath,
                File(compDir, "companion_runtime.c").absolutePath,
                File(hostTest, "test_watch_runtime.c").absolutePath,
                "-o", rtBin.absolutePath
            ).redirectErrorStream(true).start()
            val compileOut = compile.inputStream.bufferedReader().readText()
            assertEquals("C11 runtime compile failed: $compileOut", 0, compile.waitFor())

            val verifyProc = ProcessBuilder(rtBin.absolutePath, "--verify-comp", hexFile.absolutePath)
                .redirectErrorStream(true).start()
            val verifyOut = verifyProc.inputStream.bufferedReader().readText().trim()
            assertEquals("C11 comp verification failed: $verifyOut", 0, verifyProc.waitFor())
            assertTrue("Expected COMP_VERIFIED 2 in output: $verifyOut", verifyOut.startsWith("COMP_VERIFIED 2 "))
        } finally {
            GrimFieldSourcing.resetForTest()
        }
    }
}
