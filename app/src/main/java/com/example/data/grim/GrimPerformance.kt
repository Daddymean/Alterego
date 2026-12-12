package com.example.data.grim

import android.os.Process

internal enum class GrimStep {
    MEMORY, PLAN, CONTEXT, BUDGET, GENERATE, REPAIR, CRITIQUE, REVISE, SAVE
}

// Process-local ring. Never records prompts, generated text, topic names or identifiers.
// CPU covers the app process during the interval, including unrelated work but excluding AICore.
internal class GrimPerformance {
    private val steps = arrayOfNulls<GrimStep>(96)
    private val nanos = LongArray(steps.size)
    private val cpu = LongArray(steps.size)
    private var cursor = 0

    @Synchronized
    fun record(step: GrimStep, elapsed: Long, cpuMs: Long) {
        steps[cursor] = step
        nanos[cursor] = elapsed
        cpu[cursor] = cpuMs
        cursor = (cursor + 1) % steps.size
    }

    inline fun <T> measure(step: GrimStep, action: () -> T): T {
        val start = System.nanoTime()
        val before = Process.getElapsedCpuTime()
        return try {
            action()
        } finally {
            record(step, System.nanoTime() - start, Process.getElapsedCpuTime() - before)
        }
    }

    private fun total(step: GrimStep, values: LongArray): Long =
        steps.indices.sumOf { if (steps[it] == step) values[it] else 0L }

    @Synchronized
    fun slowest(): GrimStep? = GrimStep.entries.filter { it in steps }.maxByOrNull { total(it, nanos) }

    @Synchronized
    fun reset() {
        steps.fill(null)
        nanos.fill(0)
        cpu.fill(0)
        cursor = 0
    }

    @Synchronized
    fun report(): String {
        val top = slowest() ?: return "No timed steps yet. Send a message first."
        return buildString {
            appendLine("Most elapsed time: $top. Last ${steps.count { it != null }} steps in this process.")
            val cpuTop = GrimStep.entries.maxByOrNull { total(it, cpu) }
            if (cpuTop != null && total(cpuTop, cpu) > 0) appendLine("Most app CPU time: $cpuTop")
            appendLine("Totals in ms • app CPU includes other app work, excludes external model services.")
            for (step in GrimStep.entries.sortedByDescending { total(it, nanos) }) {
                val count = steps.count { it == step }
                if (count > 0) appendLine("$step ×$count • ${total(step, nanos) / 1_000_000} elapsed • ${total(step, cpu)} CPU")
            }
        }.trim()
    }

    companion object {
        val session = GrimPerformance()
    }
}
