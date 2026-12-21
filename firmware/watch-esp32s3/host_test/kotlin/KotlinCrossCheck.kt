// Cross-verifies the watch C protocol core against the phone's Kotlin
// CompanionWireCodec / CompanionFrameCodec / CompanionFrameAssembler (main branch).
// Reads the C "--dump" output and regenerates every case with the Kotlin code.
// Test-only; not part of the app or firmware build.
package com.example.data.companion.ble

import com.example.data.companion.CompanionAction
import com.example.data.companion.CompanionEnvelope
import java.io.File

private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it.toInt() and 0xFF) }
private fun unhex(s: String) = ByteArray(s.length / 2) { s.substring(2 * it, 2 * it + 2).toInt(16).toByte() }

private fun env(
    dev: String = "watch-01", ep: Long = 1, seq: Long = 1, ts: Long = 1766000000000L, ttl: Long = 5000,
    action: CompanionAction = CompanionAction.Tap("reply"),
) = CompanionEnvelope(1, dev, ep, seq, ts, ttl, action)

private val dev64 = "Z".repeat(64)
private val tgt32 = "t".repeat(32)

private val envelopes: Map<String, CompanionEnvelope> = mapOf(
    "tap_target" to env(),
    "tap_nobody" to env(action = CompanionAction.Tap(null)),
    "cancel_nobody" to env(action = CompanionAction.Cancel(null)),
    "cancel_turn0" to env(action = CompanionAction.Cancel(0)),
    "cancel_turnmax" to env(action = CompanionAction.Cancel(4294967295L)),
    "ack" to env(seq = 2, action = CompanionAction.Ack(1)),
    "ack_max" to env(seq = 2, action = CompanionAction.Ack(4294967295L)),
    "max_fields" to env(dev = dev64, ep = 4294967295L, seq = 4294967295L, ts = Long.MAX_VALUE, ttl = 65535,
        action = CompanionAction.Tap(tgt32)),
    "charset" to env(dev = "A_b-9", ts = 0, ttl = 1, action = CompanionAction.Tap("reply.v2_ok-1")),
    "bad_dev_empty" to env(dev = ""),
    "bad_target" to env(action = CompanionAction.Tap("a b")),
    "bad_ttl" to env(ttl = 0),
)

private fun clampMtu(mtu: Int) = mtu.coerceIn(COMPANION_BLE_MIN_MTU, COMPANION_BLE_MAX_MTU)

private fun kotlinFrames(payload: ByteArray, frameId: Int, mtu: Int): String? = try {
    CompanionFrameCodec.chunk(payload, frameId, clampMtu(mtu) - COMPANION_ATT_HEADER_BYTES)
        .joinToString(",") { hex(it) }
} catch (e: IllegalArgumentException) {
    null
}

fun main(args: Array<String>) {
    val lines = File(args[0]).readLines().filter { it.isNotBlank() }
    var checks = 0
    var failures = 0
    var framesFed = 0
    fun check(ok: Boolean, msg: String) {
        checks++
        if (!ok) { failures++; println("FAIL " + msg) }
    }

    val encodedByCase = HashMap<String, ByteArray>()
    for (line in lines) {
        val p = line.split("|")
        when (p[0]) {
            "E" -> {
                val name = p[1]
                val e = envelopes[name] ?: error("unknown case " + name)
                val k = try { hex(CompanionWireCodec.encode(e)) } catch (ex: IllegalArgumentException) { null }
                if (p[2].startsWith("ERR")) {
                    check(k == null, name + ": C rejected (" + p[2] + ") but Kotlin encoded " + k)
                } else {
                    check(k == p[2], name + ": C=" + String(unhex(p[2])) + " Kotlin=" + (k?.let { String(unhex(it)) } ?: "rejected"))
                    if (k != null) {
                        encodedByCase[name] = unhex(p[2])
                        val decoded = CompanionWireCodec.decode(unhex(p[2]))
                        check(decoded is CompanionWireCodec.DecodeResult.Ok &&
                            (decoded as CompanionWireCodec.DecodeResult.Ok).envelope == e,
                            name + ": Kotlin decode of C bytes failed or differs: " + decoded)
                    }
                }
            }
            "F" -> {
                val name = p[1]
                val mtu = p[2].toInt()
                val frameId = p[3].toInt()
                val payload: ByteArray? = if (name.startsWith("raw")) {
                    val len = name.removePrefix("raw").toInt()
                    ByteArray(len) { (it * 31 + 17).toByte() }
                } else encodedByCase[name]
                if (payload == null) { check(false, name + ": no payload"); continue }
                val k = kotlinFrames(payload, frameId, mtu)
                if (p[4].startsWith("ERR")) {
                    check(k == null, name + " mtu=" + mtu + ": C rejected but Kotlin framed")
                    continue
                }
                check(k == p[4], name + " mtu=" + mtu + ": frames differ\n  C=" + p[4] + "\n  K=" + k)

                // Feed the C-produced packets through the phone's reassembler.
                val assembler = CompanionFrameAssembler()
                var complete: ByteArray? = null
                var t = 1000L
                for (pktHex in p[4].split(",")) {
                    when (val r = assembler.onChunk(unhex(pktHex), t)) {
                        is CompanionFrameAssembler.Result.Complete -> {
                            check(r.frameId == frameId, name + ": frameId mismatch")
                            complete = r.payload
                        }
                        is CompanionFrameAssembler.Result.Error -> check(false, name + " mtu=" + mtu + ": assembler error " + r.reason)
                        else -> {}
                    }
                    t += 5
                }
                framesFed++
                check(complete != null && complete.contentEquals(payload), name + " mtu=" + mtu + ": reassembled payload differs")
            }
        }
    }
    println((if (failures == 0) "PASSED" else "FAILED") + ": " + checks + " cross-checks, " + framesFed +
        " C frame sequences reassembled by Kotlin CompanionFrameAssembler, " + failures + " failures")
    if (failures != 0) kotlin.system.exitProcess(1)
}
