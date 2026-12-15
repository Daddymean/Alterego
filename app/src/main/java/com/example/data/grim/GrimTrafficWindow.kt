package com.example.data.grim

import android.net.TrafficStats
import android.os.Process

internal data class GrimByteCounts(val sent: Long, val received: Long)

/**
 * Two counters on explicit commands only. Nothing runs on the generation path.
 * Android can attribute IP bytes to the app UID, not to a prompt or destination.
 */
internal class GrimTrafficWindow(private val sample: () -> GrimByteCounts) {
    private var started = false
    private var baseline: GrimByteCounts? = null
    private var downloads = 0L

    private fun read(): GrimByteCounts? = try {
        sample().takeIf { it.sent >= 0 && it.received >= 0 }
    } catch (_: RuntimeException) {
        null
    }

    @Synchronized
    fun reset() {
        downloads = 0L
        baseline = read()
        started = true
    }

    @Synchronized
    fun downloadRequested() {
        if (started) downloads++
    }

    @Synchronized
    fun report(): String {
        if (!started) return "App traffic: start a measurement with /stats reset."
        val before = baseline
        val after = if (before != null) read() else null
        val totals = if (before == null || after == null ||
            after.sent < before.sent || after.received < before.received
        ) {
            baseline = null
            "unavailable. Retry /stats reset"
        } else {
            "${after.sent - before.sent} B sent, ${after.received - before.received} B received"
        }
        return "App IP traffic since reset: $totals. Grim model download requests: $downloads. " +
            "Includes other app activity. No destination, Bluetooth or separate service visibility."
    }

    companion object {
        val session = GrimTrafficWindow {
            val uid = Process.myUid()
            GrimByteCounts(TrafficStats.getUidTxBytes(uid), TrafficStats.getUidRxBytes(uid))
        }
    }
}
