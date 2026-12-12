package com.example.data.grim

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class GrimReplyCleanupTest {
    private val clause = "Morgan did not know the hinge was broken because nobody told them"

    @Test fun removesVerbatimAdjacentClauseWithoutAnotherModelCall() = runTest {
        val opening = "The seller said, \"The latch works.\"\n\n"
        val closing = " The test covered the latch, not the hinge."
        var calls = 0
        val reply = generateGrimReply(emptyList(), "Give me an example of omission.") {
            calls++
            "$opening$clause, and $clause.$closing"
        }
        assertEquals("${opening}$clause.$closing", reply)
        assertEquals(1, calls)
    }

    @Test fun preservesQuotedShortAndNonidenticalClauses() = runTest {
        val changed = clause.replace("did not", "did")
        val samples = listOf(
            "\"$clause, and $clause.\"",
            "Never give up, and never give up.",
            "$clause, and $changed.",
            "$clause. There is a difference. $clause.",
            "```text\n$clause, and $clause.\n```",
            "- $clause, and $clause."
        )
        for (sample in samples) {
            assertEquals(sample, generateGrimReply(emptyList(), "Keep the wording.") { sample })
        }
    }
}
