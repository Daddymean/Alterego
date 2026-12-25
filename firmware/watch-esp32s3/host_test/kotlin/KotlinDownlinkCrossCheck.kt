package com.example.data.companion.ble

import java.io.File

/**
 * Byte-for-byte cross-check: the Android phone-to-watch encoder (CompanionDownlinkCodec /
 * CompanionDownlinkWriter / CompanionFrameCodec) against the watch C decoder and receive path
 * (companion_downlink.c). Writes vectors, the C tool decodes them, and results are compared
 * with what the Kotlin encoder intended. Test-only.
 */
private fun hex(b: ByteArray) = if (b.isEmpty()) "-" else b.joinToString("") { "%02x".format(it.toInt() and 0xFF) }
private fun strHex(s: String) = hex(s.toByteArray(Charsets.UTF_8))

private class Case(val name: String, val bytes: ByteArray, val expected: CompanionDownlinkEnvelope?)

fun main(args: Array<String>) {
    val dir = File(args[0])
    val exe = args[1]
    var checks = 0
    var failures = 0
    fun check(ok: Boolean, msg: String) { checks++; if (!ok) { failures++; println("FAIL " + msg) } }

    val cases = ArrayList<Case>()
    fun enc(name: String, dev: String = "watch-01", ep: Long = 1, seq: Long = 1, ts: Long = 1766000000000L,
            ttl: Long = 5000, m: CompanionDownlinkMessage) {
        val e = CompanionDownlinkEnvelope(dev, ep, seq, ts, ttl, m)
        cases.add(Case(name, CompanionDownlinkCodec.encode(e), e))
    }
    fun raw(name: String, json: String) = cases.add(Case(name, json.toByteArray(Charsets.UTF_8), null))

    enc("state_idle", m = CompanionDownlinkMessage.State(CompanionPhoneState.IDLE))
    enc("state_thinking", seq = 2, m = CompanionDownlinkMessage.State(CompanionPhoneState.THINKING))
    enc("state_ready", seq = 3, ep = 4294967295L, m = CompanionDownlinkMessage.State(CompanionPhoneState.READY))
    enc("reply_simple", m = CompanionDownlinkMessage.Reply(7, "Hello watch", true))
    enc("reply_partial", m = CompanionDownlinkMessage.Reply(7, "Hello", false))
    enc("reply_escapes", m = CompanionDownlinkMessage.Reply(8, "say \"hi\" \\ ok\nnext\tend", true))
    enc("reply_unicode", m = CompanionDownlinkMessage.Reply(9, "caf\u00e9 \u2014 \u65e5\u672c\u8a9e \ud83d\ude00", true))
    enc("reply_empty", m = CompanionDownlinkMessage.Reply(0, "", false))
    enc("reply_280", m = CompanionDownlinkMessage.Reply(4294967295L, "x".repeat(280), true))
    enc("reply_280_escaped", m = CompanionDownlinkMessage.Reply(1, "\"".repeat(70), true))
    enc("reply_controls", m = CompanionDownlinkMessage.Reply(2, "a\u0001b\u0001c\u001fd", false))
    enc("supersede", m = CompanionDownlinkMessage.Supersede(7))
    enc("supersede_max", dev = "Z".repeat(64), ttl = 65535, ts = 0, m = CompanionDownlinkMessage.Supersede(4294967295L))
    enc("dev_charset", dev = "A_b-9", m = CompanionDownlinkMessage.State(CompanionPhoneState.IDLE))

    fun rejects(name: String, block: () -> Unit) {
        checks++
        try { block(); failures++; println("FAIL encoder accepted " + name) } catch (_: IllegalArgumentException) {}
    }
    rejects("text 281") { enc("x", m = CompanionDownlinkMessage.Reply(1, "x".repeat(281), true)) }
    rejects("bad dev") { enc("x", dev = "bad id", m = CompanionDownlinkMessage.Supersede(1)) }
    rejects("turn overflow") { enc("x", m = CompanionDownlinkMessage.Supersede(4294967296L)) }
    rejects("unpaired surrogate") { enc("x", m = CompanionDownlinkMessage.Reply(1, "\ud83d", true)) }
    rejects("envelope > 512") { enc("x", m = CompanionDownlinkMessage.Reply(1, "\u0001".repeat(90), true)) }

    raw("bad_truncated", "{\"v\":1,\"dev\":\"watch-01\"")
    raw("bad_unknown_type", "{\"v\":1,\"dev\":\"watch-01\",\"ep\":1,\"seq\":1,\"ts\":0,\"ttl_ms\":5,\"type\":\"haptic\",\"body\":{}}")
    raw("bad_dup", "{\"v\":1,\"v\":1,\"dev\":\"watch-01\",\"ep\":1,\"seq\":1,\"ts\":0,\"ttl_ms\":5,\"type\":\"state\",\"body\":{\"state\":\"idle\"}}")
    raw("bad_extra", "{\"v\":1,\"dev\":\"watch-01\",\"ep\":1,\"seq\":1,\"ts\":0,\"ttl_ms\":5,\"type\":\"state\",\"body\":{\"state\":\"idle\"},\"z\":1}")
    raw("bad_version", "{\"v\":2,\"dev\":\"watch-01\",\"ep\":1,\"seq\":1,\"ts\":0,\"ttl_ms\":5,\"type\":\"state\",\"body\":{\"state\":\"idle\"}}")
    raw("bad_state", "{\"v\":1,\"dev\":\"watch-01\",\"ep\":1,\"seq\":1,\"ts\":0,\"ttl_ms\":5,\"type\":\"state\",\"body\":{\"state\":\"asleep\"}}")
    raw("bad_final_type", "{\"v\":1,\"dev\":\"watch-01\",\"ep\":1,\"seq\":1,\"ts\":0,\"ttl_ms\":5,\"type\":\"reply\",\"body\":{\"turn\":1,\"text\":\"a\",\"final\":\"yes\"}}")
    raw("bad_missing_body", "{\"v\":1,\"dev\":\"watch-01\",\"ep\":1,\"seq\":1,\"ts\":0,\"ttl_ms\":5,\"type\":\"supersede\"}")
    raw("bad_float", "{\"v\":1,\"dev\":\"watch-01\",\"ep\":1.5,\"seq\":1,\"ts\":0,\"ttl_ms\":5,\"type\":\"supersede\",\"body\":{\"turn\":1}}")
    raw("bad_trailing", "{\"v\":1,\"dev\":\"watch-01\",\"ep\":1,\"seq\":1,\"ts\":0,\"ttl_ms\":5,\"type\":\"supersede\",\"body\":{\"turn\":1}}{}")
    raw("bad_text_281", "{\"v\":1,\"dev\":\"watch-01\",\"ep\":1,\"seq\":1,\"ts\":0,\"ttl_ms\":5,\"type\":\"reply\",\"body\":{\"turn\":1,\"text\":\"" + "y".repeat(281) + "\",\"final\":true}}")
    raw("bad_nul_in_text", "{\"v\":1,\"dev\":\"watch-01\",\"ep\":1,\"seq\":1,\"ts\":0,\"ttl_ms\":5,\"type\":\"reply\",\"body\":{\"turn\":1,\"text\":\"a\\u0000b\",\"final\":true}}")
    raw("bad_nul_in_type", "{\"v\":1,\"dev\":\"watch-01\",\"ep\":1,\"seq\":1,\"ts\":0,\"ttl_ms\":5,\"type\":\"reply\\u0000\",\"body\":{\"turn\":1,\"text\":\"a\",\"final\":true}}")
    raw("bad_nul_in_state", "{\"v\":1,\"dev\":\"watch-01\",\"ep\":1,\"seq\":1,\"ts\":0,\"ttl_ms\":5,\"type\":\"state\",\"body\":{\"state\":\"idle\\u0000\"}}")
    raw("bad_unpaired_surrogate", "{\"v\":1,\"dev\":\"watch-01\",\"ep\":1,\"seq\":1,\"ts\":0,\"ttl_ms\":5,\"type\":\"reply\",\"body\":{\"turn\":1,\"text\":\"\\ud800\",\"final\":true}}")
    cases.add(Case("bad_utf8", byteArrayOf(0x7b, 0xff.toByte(), 0x7d), null))
    cases.add(Case("bad_oversize", ByteArray(513) { ' '.code.toByte() }, null))
    cases.add(Case("reordered", "{\"type\":\"supersede\",\"body\":{\"turn\":3},\"ttl_ms\":5,\"ts\":0,\"seq\":4,\"ep\":2,\"dev\":\"watch-01\",\"v\":1}".toByteArray(),
        CompanionDownlinkEnvelope("watch-01", 2, 4, 0, 5, CompanionDownlinkMessage.Supersede(3))))

    val vec = File(dir, "down_vectors.txt")
    vec.writeText(cases.joinToString("\n") { "D|" + it.name + "|" + hex(it.bytes) } + "\n")

    class W(val name: String, val secured: Boolean, val now: Long, val packets: List<ByteArray>, val expectDecision: Int, val expectAccepted: Int)
    val ws = ArrayList<W>()
    val msgs = listOf(
        CompanionDownlinkMessage.State(CompanionPhoneState.THINKING),
        CompanionDownlinkMessage.Reply(1, "Framed reply with \"quotes\" and unicode \u00e9\ud83d\ude00", true),
        CompanionDownlinkMessage.Supersede(1),
    )
    for (mtu in listOf(23, 24, 50, 185, 247, 517)) {
        val writer = CompanionDownlinkWriter(epoch = 1)
        msgs.forEachIndexed { i, m ->
            val packets = writer.build("watch-01", m, 1766000000000L, mtu)!!
            check(packets.all { it[0] == COMPANION_FRAME_MAGIC_V1 }, "mtu=" + mtu + " header magic")
            ws.add(W("mtu" + mtu, true, 1000L + i, packets, 0, i + 1))
        }
    }
    run {
        val w = CompanionDownlinkWriter(1)
        ws.add(W("unsecured", false, 1000, w.build("watch-01", msgs[0], 0, 247)!!, 1, 0))
    }
    run {
        val w = CompanionDownlinkWriter(1)
        ws.add(W("wrongdev", true, 1000, w.build("watch-02", msgs[0], 0, 247)!!, 2, 0))
    }
    run {
        val w = CompanionDownlinkWriter(3)
        val p1 = w.build("watch-01", msgs[0], 0, 247)!!
        ws.add(W("dup", true, 1000, p1, 0, 1))
        ws.add(W("dup", true, 1001, p1, 4, 1))
        val old = CompanionFrameCodec.chunk(CompanionDownlinkCodec.encode(
            CompanionDownlinkEnvelope("watch-01", 2, 9, 0, 5000, msgs[0])), 77)
        ws.add(W("dup", true, 1002, old, 3, 1))
    }
    run {
        val w = CompanionDownlinkWriter(1)
        val packets = w.build("watch-01", msgs[1], 0, 23)!!
        check(packets.size > 2, "expected multi-chunk at mtu 23")
        val bad = packets.map { it.copyOf() }
        bad[0][0] = 0xC2.toByte()
        ws.add(W("badmagic", true, 1000, bad, 8, 0))
        ws.add(W("outoforder", true, 1000, listOf(packets[0], packets[2]), 8, 0))
        ws.add(W("truncatedchunk", true, 1000, listOf(packets[0]), -1, 0))
        ws.add(W("oversizepkt", true, 1000, listOf(ByteArray(600) { if (it == 0) 0xC1.toByte() else if (it == 3) 1.toByte() else 0x61 }), 8, 0))
    }

    val wvec = File(dir, "down_writes.txt")
    wvec.writeText(ws.joinToString("\n") { w -> "W|" + w.name + "|" + (if (w.secured) 1 else 0) + "|" + w.now + "|" + w.packets.joinToString(",") { hex(it) } } + "\n")

    fun run(file: File): List<String> {
        val p = ProcessBuilder(exe, "--vectors", file.path).redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readLines()
        check(p.waitFor() == 0, "C tool exit code for " + file.name)
        return out
    }

    val dres = run(vec).filter { it.startsWith("D|") }.associateBy { it.split("|")[1] }
    check(dres.size == cases.size, "C returned " + dres.size + " decode results for " + cases.size + " cases")
    var decodedOk = 0
    for (c in cases) {
        val r = dres[c.name]?.split("|") ?: run { check(false, c.name + ": missing"); continue }
        val e = c.expected
        if (e == null) {
            check(r[2].startsWith("ERR"), c.name + ": expected C rejection, got " + r.drop(2))
            continue
        }
        if (r[2] != "OK") { check(false, c.name + ": C rejected valid Kotlin encoding: " + r[2]); continue }
        decodedOk++
        check(r[3] == e.deviceId, c.name + ": dev")
        check(r[4].toLong() == e.epochId, c.name + ": ep")
        check(r[5].toLong() == e.seq, c.name + ": seq")
        check(r[6].toLong() == e.timestampMs, c.name + ": ts")
        check(r[7].toLong() == e.ttlMs, c.name + ": ttl")
        when (val m = e.message) {
            is CompanionDownlinkMessage.State -> check(r[8] == "state" && r[9].toInt() == m.state.ordinal, c.name + ": state")
            is CompanionDownlinkMessage.Supersede -> check(r[8] == "supersede" && r[9].toLong() == m.turn, c.name + ": supersede")
            is CompanionDownlinkMessage.Reply -> {
                check(r[8] == "reply" && r[9].toLong() == m.turn, c.name + ": reply turn")
                check(r[10] == (if (m.text.isEmpty()) "" else strHex(m.text)), c.name + ": reply text bytes differ")
                check((r[11] == "1") == m.final, c.name + ": final")
                check(r[12].toInt() == m.text.codePointCount(0, m.text.length), c.name + ": code points")
                check(CompanionDownlinkCodec.encode(e).contentEquals(c.bytes), c.name + ": re-encode differs")
            }
        }
    }

    val wres = run(wvec).filter { it.startsWith("W|") }
    check(wres.size == ws.size, "C returned " + wres.size + " write results for " + ws.size)
    for ((w, line) in ws.zip(wres)) {
        val r = line.split("|")
        check(r[1] == w.name, "write order " + w.name)
        if (w.expectDecision >= 0) check(r[2].toInt() == w.expectDecision, w.name + ": decision " + r[2] + " expected " + w.expectDecision)
        else check(r[2].toInt() == 9, w.name + ": expected incomplete, got " + r[2])
        check(r[4].toInt() == w.expectAccepted, w.name + ": accepted count " + r[4] + " expected " + w.expectAccepted)
    }

    println((if (failures == 0) "PASSED" else "FAILED") + ": downlink cross-check: " + checks + " checks, " +
        cases.size + " Kotlin-encoded payloads decoded by C (" + decodedOk + " valid), " + ws.size +
        " Kotlin-framed write sequences fed to the C receiver, " + failures + " failures")
    if (failures != 0) kotlin.system.exitProcess(1)
}
