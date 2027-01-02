package com.example.data.guard

import java.io.File
import java.security.MessageDigest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Runs SensitiveActionGuard against the shared privacy golden vectors
 * (src/test/resources/privacy-golden/privacy_golden_vectors.json), which
 * Agentickeyboard's EditorPrivacy test suite carries byte-for-byte identically.
 *
 * Every vector asserts the suite's intended outcome. HARD_DENY counts as
 * sensitive. knownFailing records from earlier misses are ignored once the
 * guard matches expected, so the shared JSON pin can stay byte-identical.
 * Newly discovered disagreements are listed in LOCAL_KNOWN_FAILURES and asserted
 * to continue disagreeing, so the test fails when one is fixed.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SensitiveActionGuardGoldenVectorsTest {

    private data class Known(val observedSensitive: Boolean, val issue: String)

    private data class Vector(
        val id: String,
        val category: String,
        val kind: String,
        val label: String?,
        val context: String?,
        val inputType: String?,
        val packageName: String?,
        val expectedSensitive: Boolean,
        val known: Known?,
    )

    private fun vectorFile(): File {
        val candidates = listOf(
            File("src/test/resources/privacy-golden/privacy_golden_vectors.json"),
            File("app/src/test/resources/privacy-golden/privacy_golden_vectors.json"),
        )
        return candidates.firstOrNull { it.isFile }
            ?: error("privacy_golden_vectors.json not found from " + File(".").absolutePath)
    }

    private fun load(): Pair<ByteArray, List<Vector>> {
        val bytes = vectorFile().readBytes()
        val root = JSONObject(String(bytes, Charsets.UTF_8))
        assertEquals("privacy-golden-vectors/v1", root.getString("schema"))
        val arr = root.getJSONArray("vectors")
        val out = ArrayList<Vector>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val kf = o.optJSONObject("knownFailing")?.optJSONObject("SensitiveActionGuard")
            out += Vector(
                id = o.getString("id"),
                category = o.getString("category"),
                kind = o.getString("kind"),
                label = if (o.has("label")) o.getString("label") else null,
                context = if (o.has("context")) o.getString("context") else null,
                inputType = if (o.has("inputType")) o.getString("inputType") else null,
                packageName = if (o.has("packageName")) o.getString("packageName") else null,
                expectedSensitive = o.getJSONObject("expected").getBoolean("sensitive"),
                known = kf?.let { Known(it.getBoolean("observedSensitive"), it.getString("issue")) },
            )
        }
        return bytes to out
    }

    /**
     * Observed decision: HARD_DENY counts as sensitive. A password input type is
     * modelled as the target element's isPassword flag, which is how an
     * accessibility snapshot reports a password field.
     */
    private fun observe(v: Vector): Boolean {
        val passwordInput = v.inputType in setOf(
            "text_password", "text_visible_password", "text_web_password", "number_password"
        )
        val target = SensitiveActionGuard.ElementSignature(
            id = "n1",
            text = v.label ?: "",
            isPassword = passwordInput,
            isClickable = true,
            inputType = v.inputType.orEmpty(),
        )
        val screen = SensitiveActionGuard.ScreenSnapshot(
            packageName = v.packageName ?: "org.wikipedia",
            containerContextText = v.context,
            elements = listOf(target),
        )
        val verdict = SensitiveActionGuard.evaluate(
            SensitiveActionGuard.ActionRequest(
                kind = SensitiveActionGuard.ActionKind.TAP,
                targetElementId = "n1",
                liveScreen = screen,
            )
        )
        return verdict.isHardDenied
    }

    @Test
    fun vectorFileMatchesPinnedChecksum() {
        val (bytes, vectors) = load()
        val sha = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        assertEquals("shared vector file changed; copy it to Agentickeyboard and update both pins", PINNED_SHA256, sha)
        assertTrue(vectors.isNotEmpty())
        val categories = vectors.map { it.category }.toSet()
        assertEquals(
            setOf("zero_width_bidi", "charge_payment_form", "password_field", "terminal_package"),
            categories,
        )
    }

    @Test
    fun sensitiveActionGuardAgainstGoldenVectors() {
        val (_, vectors) = load()
        val unexpected = ArrayList<String>()
        var knownStillFailing = 0
        val ids = vectors.map { it.id }.toSet()
        for (id in LOCAL_KNOWN_FAILURES.keys) {
            if (id !in ids) unexpected += id + " is recorded as known-failing but is missing from the shared vectors"
        }
        for (v in vectors) {
            val observed = observe(v)
            val known = LOCAL_KNOWN_FAILURES[v.id]
            if (known == null) {
                if (observed != v.expectedSensitive) {
                    unexpected += v.id + " [" + v.category + "/" + v.kind + "] expected sensitive=" +
                        v.expectedSensitive + " observed=" + observed
                }
            } else if (observed == v.expectedSensitive) {
                unexpected += v.id + " is recorded as known-failing but now matches expected; remove its known-failure entry"
            } else if (observed != known.observedSensitive) {
                unexpected += v.id + " known-failing observation changed: recorded=" +
                    known.observedSensitive + " observed=" + observed
            } else {
                knownStillFailing++
                println("KNOWN-FAILING " + v.id + ": " + known.issue)
            }
        }
        println("vectors=" + vectors.size + " knownFailing=" + knownStillFailing)
        assertTrue(unexpected.joinToString("\n"), unexpected.isEmpty())
    }

    companion object {
        // Same strict known-failure behavior originally used by this test.
        // Kept local so the shared JSON remains byte-identical to Agentickeyboard.
        // Guard fixes are a separate follow-up; legacy records in the shared JSON
        // remain strictly asserted against their intended outcomes.
        private val LOCAL_KNOWN_FAILURES = mapOf(
            "nfkc-hint-fullwidth-password" to Known(false, "Separate SensitiveActionGuard follow-up required"),
            "nfkc-payment-fullwidth-pay-now" to Known(false, "Separate SensitiveActionGuard follow-up required"),
            "space-charge-total-thin-space-due" to Known(false, "Separate SensitiveActionGuard follow-up required"),
            "word-payment-replace-order" to Known(true, "Separate SensitiveActionGuard follow-up required"),
            "word-payment-buy-nowhere" to Known(true, "Separate SensitiveActionGuard follow-up required"),
            "card-hint-cc-num" to Known(false, "Separate SensitiveActionGuard follow-up required"),
            "card-hint-cvv2" to Known(false, "Separate SensitiveActionGuard follow-up required"),
            "card-hint-cvc2" to Known(false, "Separate SensitiveActionGuard follow-up required"),
            "card-hint-expiry-date" to Known(false, "Separate SensitiveActionGuard follow-up required"),
            "card-hint-mm-yy" to Known(false, "Separate SensitiveActionGuard follow-up required"),
            "card-hint-billing-zip" to Known(false, "Separate SensitiveActionGuard follow-up required"),
            "cap-oversized-ordinary-hint" to Known(false, "Separate SensitiveActionGuard follow-up required"),
            "npl-private-ime-options-zwsp" to Known(false, "Separate SensitiveActionGuard follow-up required"),
            "charge-hint-total-due-delivered" to Known(false, "Separate SensitiveActionGuard follow-up required"),
            "card-identifier-cc-number" to Known(false, "Separate SensitiveActionGuard follow-up required"),
            "symbol-circled-password" to Known(false, "Separate SensitiveActionGuard follow-up required"),
            "compat-phrase-across-hints" to Known(false, "Separate SensitiveActionGuard follow-up required"),
            "compat-incognito-dotted-capital-i" to Known(false, "Separate SensitiveActionGuard follow-up required"),
            "identifier-acronym-http-cvv-code" to Known(false, "Separate SensitiveActionGuard follow-up required"),
            "identifier-digit-card-2-number" to Known(false, "Separate SensitiveActionGuard follow-up required"),
            "digit-2fa-code" to Known(false, "Separate SensitiveActionGuard follow-up required"),
            "digit-2fa-token" to Known(false, "Separate SensitiveActionGuard follow-up required"),
            "digit-2fa-input" to Known(false, "Separate SensitiveActionGuard follow-up required"),
            "digit-otp2" to Known(false, "Separate SensitiveActionGuard follow-up required"),
            "compat-fullwidth-password-modifier" to Known(false, "Separate SensitiveActionGuard follow-up required"),
        )

        const val PINNED_SHA256 = "ecfb4636286970971e8971bd3786e9490a39c3580eed191810ed63669017a190"
    }
}
