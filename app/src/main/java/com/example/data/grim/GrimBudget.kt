package com.example.data.grim

// The model supplies a combined input/output limit. The output targets are app choices.
internal data class GrimCapabilities(val totalTokens: Int) {
    init { require(totalTokens > 0) }
}

internal data class GrimRequest(
    val prompt: String,
    val step: GrimStep,
    val target: Int,
    val compact: (() -> String)? = null
)

internal data class GrimAllocation(val prompt: String, val outputTokens: Int)
internal class GrimContextOverflow : Exception()

internal class GrimBudget(
    private val capabilities: GrimCapabilities,
    private val count: suspend (String) -> Int
) {
    suspend fun allocate(request: GrimRequest): GrimAllocation {
        val limit = capabilities.totalTokens
        suspend fun available(text: String): Int {
            // A cheap conservative estimate for short text, with headroom for framing.
            // Near the limit use the provider's actual tokenizer, including for Unicode.
            if (text.length <= (limit - request.target - 96) / 3) return request.target
            val used = count(text)
            check(used > 0)
            return minOf(request.target, limit - used)
        }
        var prompt = request.prompt
        var room = available(prompt)
        if (room < request.target && request.compact != null) {
            val shorter = request.compact.invoke()
            if (shorter.length < prompt.length) {
                val alternative = available(shorter)
                if (alternative > room) {
                    prompt = shorter
                    room = alternative
                }
            }
        }
        if (room < 96) throw GrimContextOverflow()
        return GrimAllocation(prompt, room)
    }
}
