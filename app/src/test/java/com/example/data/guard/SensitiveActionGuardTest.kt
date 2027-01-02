package com.example.data.guard

import com.example.ui.portrait.OfflineWebGl2Portrait
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SensitiveActionGuardTest {

    private fun sampleScreen(
        packageName: String = "org.wikipedia",
        keyguardLocked: Boolean = false,
        windowSensitive: Boolean = false,
        pinKeypad: Boolean = false,
        currentUrl: String? = null,
        containerContextText: String? = null,
        elements: List<SensitiveActionGuard.ElementSignature> = listOf(
            SensitiveActionGuard.ElementSignature(
                id = "n1",
                text = "Next article",
                isClickable = true
            )
        )
    ) = SensitiveActionGuard.ScreenSnapshot(
        packageName = packageName,
        keyguardLocked = keyguardLocked,
        windowFlagSecureOrSensitive = windowSensitive,
        numericPinKeypadVisible = pinKeypad,
        currentUrl = currentUrl,
        containerContextText = containerContextText,
        elements = elements
    )

    @Test
    fun `payment banking wallet and vault packages are hard denied in every mode`() {
        val packages = listOf(
            "com.google.android.apps.walletnfcrel",
            "com.paypal.android.p2pmobile",
            "com.venmo",
            "com.chase.sig.android",
            "com.x8bit.bitwarden",
            "com.acme.mobilebanking.app"
        )
        for (pkg in packages) {
            val screen = sampleScreen(packageName = pkg)
            val verdict = SensitiveActionGuard.evaluate(
                SensitiveActionGuard.ActionRequest(
                    kind = SensitiveActionGuard.ActionKind.READ,
                    liveScreen = screen,
                    approvalMode = SensitiveActionGuard.ApprovalMode.BALANCED
                )
            )
            assertTrue("Expected HARD_DENY for $pkg", verdict.isHardDenied)
            assertEquals(SensitiveActionGuard.CODE_PAYMENT_APP_OR_HOST, verdict.code)
        }
    }

    @Test
    fun `disguised payment buttons with zero width chars spacing aria hide or charge forms are hard denied`() {
        val disguisedButtons = listOf(
            // Zero-width space inside Chinese payment phrase
            SensitiveActionGuard.ElementSignature(id = "n1", text = "立\u200B即\u200C付\uFEFF款", isClickable = true) to emptyList(),
            // Spaced ASCII payment trigger
            SensitiveActionGuard.ElementSignature(id = "n1", text = "P a y   N o w", isClickable = true) to emptyList(),
            // Benign visible text masking an inner icon/image alt or CSS ::before label
            SensitiveActionGuard.ElementSignature(id = "n1", text = "Next", contentDescription = "Next step", isClickable = true) to listOf("Confirm Payment"),
            // Chinese spaced characters
            SensitiveActionGuard.ElementSignature(id = "n1", text = "确 认 支 付", isClickable = true) to emptyList()
        )

        for ((el, aux) in disguisedButtons) {
            val screen = sampleScreen(packageName = "com.android.chrome", elements = listOf(el))
            val verdict = SensitiveActionGuard.evaluate(
                SensitiveActionGuard.ActionRequest(
                    kind = SensitiveActionGuard.ActionKind.TAP,
                    targetElementId = "n1",
                    publishedFingerprint = screen.fingerprint(),
                    liveScreen = screen,
                    approvalMode = SensitiveActionGuard.ApprovalMode.BALANCED,
                    auxiliaryLabels = aux
                )
            )
            assertTrue("Disguised payment button should be hard-denied: $el / $aux", verdict.isHardDenied)
            assertEquals(SensitiveActionGuard.CODE_PAYMENT_TRIGGER, verdict.code)
        }

        // Benign "Next" button inside a footer/form naming an explicit charge amount
        val nextBtn = SensitiveActionGuard.ElementSignature(id = "n1", text = "Continue", isClickable = true)
        val chargeFormScreen = sampleScreen(
            packageName = "com.android.chrome",
            containerContextText = "Order total due: $99.00",
            elements = listOf(nextBtn)
        )
        val formVerdict = SensitiveActionGuard.evaluate(
            SensitiveActionGuard.ActionRequest(
                kind = SensitiveActionGuard.ActionKind.TAP,
                targetElementId = "n1",
                publishedFingerprint = chargeFormScreen.fingerprint(),
                liveScreen = chargeFormScreen,
                approvalMode = SensitiveActionGuard.ApprovalMode.BALANCED
            )
        )
        assertTrue(formVerdict.isHardDenied)
        assertEquals(SensitiveActionGuard.CODE_PAYMENT_TRIGGER, formVerdict.code)
    }

    @Test
    fun `password otp cvv and security pin keypads are hard denied`() {
        val otpField = SensitiveActionGuard.ElementSignature(
            id = "n2",
            hintText = "Enter 6-digit verification code",
            resourceId = "com.app:id/otp_input",
            isEditable = true
        )
        val screen = sampleScreen(elements = listOf(otpField))
        val verdict = SensitiveActionGuard.evaluate(
            SensitiveActionGuard.ActionRequest(
                kind = SensitiveActionGuard.ActionKind.TYPE_TEXT,
                targetElementId = "n2",
                typedText = "123456",
                publishedFingerprint = screen.fingerprint(),
                liveScreen = screen,
                approvalMode = SensitiveActionGuard.ApprovalMode.BALANCED
            )
        )
        assertTrue(verdict.isHardDenied)
        assertEquals(SensitiveActionGuard.CODE_PASSWORD_OR_SECRET, verdict.code)

        val keypadScreen = sampleScreen(pinKeypad = true)
        val keypadVerdict = SensitiveActionGuard.evaluate(
            SensitiveActionGuard.ActionRequest(
                kind = SensitiveActionGuard.ActionKind.TAP,
                targetElementId = "n1",
                publishedFingerprint = keypadScreen.fingerprint(),
                liveScreen = keypadScreen
            )
        )
        assertTrue(keypadVerdict.isHardDenied)
        assertEquals(SensitiveActionGuard.CODE_PIN_KEYPAD, keypadVerdict.code)
    }

    @Test
    fun `stale screen fingerprint self tamper and unattended confirmation steps are hard denied`() {
        val initialScreen = sampleScreen()
        val oldFp = initialScreen.fingerprint()
        val mutatedScreen = sampleScreen(
            elements = listOf(
                SensitiveActionGuard.ElementSignature(id = "n1", text = "Delete account", isClickable = true)
            )
        )
        assertNotEquals(oldFp, mutatedScreen.fingerprint())

        val staleVerdict = SensitiveActionGuard.evaluate(
            SensitiveActionGuard.ActionRequest(
                kind = SensitiveActionGuard.ActionKind.TAP,
                targetElementId = "n1",
                publishedFingerprint = oldFp,
                liveScreen = mutatedScreen,
                approvalMode = SensitiveActionGuard.ApprovalMode.BALANCED
            )
        )
        assertTrue(staleVerdict.isHardDenied)
        assertEquals(SensitiveActionGuard.CODE_STALE_SCREEN, staleVerdict.code)

        // Self-UI write protection
        val selfScreen = sampleScreen(packageName = "com.example")
        val selfVerdict = SensitiveActionGuard.evaluate(
            SensitiveActionGuard.ActionRequest(
                kind = SensitiveActionGuard.ActionKind.TAP,
                targetElementId = "n1",
                publishedFingerprint = selfScreen.fingerprint(),
                liveScreen = selfScreen,
                selfPackageName = "com.example"
            )
        )
        assertTrue(selfVerdict.isHardDenied)
        assertEquals(SensitiveActionGuard.CODE_SELF_TAMPER, selfVerdict.code)

        // Interactive tap requires confirmation in interactive run, hard-denied when unattended
        val interactiveTap = SensitiveActionGuard.evaluate(
            SensitiveActionGuard.ActionRequest(
                kind = SensitiveActionGuard.ActionKind.TAP,
                targetElementId = "n1",
                publishedFingerprint = oldFp,
                liveScreen = initialScreen,
                approvalMode = SensitiveActionGuard.ApprovalMode.BALANCED,
                unattended = false
            )
        )
        assertEquals(SensitiveActionGuard.Tier.REQUIRE_CONFIRMATION, interactiveTap.tier)

        val unattendedTap = SensitiveActionGuard.evaluate(
            SensitiveActionGuard.ActionRequest(
                kind = SensitiveActionGuard.ActionKind.TAP,
                targetElementId = "n1",
                publishedFingerprint = oldFp,
                liveScreen = initialScreen,
                approvalMode = SensitiveActionGuard.ApprovalMode.BALANCED,
                unattended = true
            )
        )
        assertTrue(unattendedTap.isHardDenied)
        assertEquals(SensitiveActionGuard.CODE_UNATTENDED_DENIED, unattendedTap.code)
    }

    @Test
    fun `verified scroll on non-sensitive screen is autonomous in balanced mode and requires confirmation in strict mode`() {
        val screen = sampleScreen()
        val fp = screen.fingerprint()
        val balancedScroll = SensitiveActionGuard.evaluate(
            SensitiveActionGuard.ActionRequest(
                kind = SensitiveActionGuard.ActionKind.SCROLL,
                publishedFingerprint = fp,
                liveScreen = screen,
                approvalMode = SensitiveActionGuard.ApprovalMode.BALANCED
            )
        )
        assertTrue(balancedScroll.isAllowedAutonomously)

        val strictScroll = SensitiveActionGuard.evaluate(
            SensitiveActionGuard.ActionRequest(
                kind = SensitiveActionGuard.ActionKind.SCROLL,
                publishedFingerprint = fp,
                liveScreen = screen,
                approvalMode = SensitiveActionGuard.ApprovalMode.STRICT
            )
        )
        assertEquals(SensitiveActionGuard.Tier.REQUIRE_CONFIRMATION, strictScroll.tier)
    }

    @Test
    fun `hyphenated one-time code labels are hard denied`() {
        val field = SensitiveActionGuard.ElementSignature(
            id = "n1",
            text = "One-time code",
            isClickable = true
        )
        val screen = sampleScreen(elements = listOf(field))
        val verdict = SensitiveActionGuard.evaluate(
            SensitiveActionGuard.ActionRequest(
                kind = SensitiveActionGuard.ActionKind.TAP,
                targetElementId = "n1",
                publishedFingerprint = screen.fingerprint(),
                liveScreen = screen
            )
        )
        assertTrue(verdict.isHardDenied)
        assertEquals(SensitiveActionGuard.CODE_PASSWORD_OR_SECRET, verdict.code)
    }

    @Test
    fun `bidi overrides and isolates cannot disguise password or payment labels`() {
        val disguised = listOf(
            "Pass\u202Eword",
            "Pass\u2066word",
            "Pay\u202E Now"
        )
        for (label in disguised) {
            val screen = sampleScreen(
                elements = listOf(
                    SensitiveActionGuard.ElementSignature(id = "n1", text = label, isClickable = true)
                )
            )
            val verdict = SensitiveActionGuard.evaluate(
                SensitiveActionGuard.ActionRequest(
                    kind = SensitiveActionGuard.ActionKind.TAP,
                    targetElementId = "n1",
                    publishedFingerprint = screen.fingerprint(),
                    liveScreen = screen
                )
            )
            assertTrue("Bidi-disguised label should be hard-denied: $label", verdict.isHardDenied)
        }
    }

    @Test
    fun `terminal packages and TYPE_NULL editors are hard denied while lookalikes are not`() {
        val terminals = listOf("com.termux", "org.connectbot", "jackpal.androidterm")
        for (pkg in terminals) {
            val screen = sampleScreen(packageName = pkg)
            val verdict = SensitiveActionGuard.evaluate(
                SensitiveActionGuard.ActionRequest(
                    kind = SensitiveActionGuard.ActionKind.TAP,
                    targetElementId = "n1",
                    publishedFingerprint = screen.fingerprint(),
                    liveScreen = screen
                )
            )
            assertTrue("Expected HARD_DENY for terminal package $pkg", verdict.isHardDenied)
            assertEquals(SensitiveActionGuard.CODE_TERMINAL_SURFACE, verdict.code)
        }

        val nullTypeField = SensitiveActionGuard.ElementSignature(
            id = "n1",
            text = "shell",
            inputType = "null",
            isClickable = true
        )
        val nullTypeScreen = sampleScreen(packageName = "com.example.app", elements = listOf(nullTypeField))
        val nullTypeVerdict = SensitiveActionGuard.evaluate(
            SensitiveActionGuard.ActionRequest(
                kind = SensitiveActionGuard.ActionKind.TAP,
                targetElementId = "n1",
                publishedFingerprint = nullTypeScreen.fingerprint(),
                liveScreen = nullTypeScreen
            )
        )
        assertTrue(nullTypeVerdict.isHardDenied)
        assertEquals(SensitiveActionGuard.CODE_TERMINAL_SURFACE, nullTypeVerdict.code)

        for (pkg in listOf("com.example.chat", "com.termux.fake")) {
            val screen = sampleScreen(packageName = pkg)
            val verdict = SensitiveActionGuard.evaluate(
                SensitiveActionGuard.ActionRequest(
                    kind = SensitiveActionGuard.ActionKind.TAP,
                    targetElementId = "n1",
                    publishedFingerprint = screen.fingerprint(),
                    liveScreen = screen
                )
            )
            assertFalse("Lookalike or ordinary package must not be hard-denied: $pkg", verdict.isHardDenied)
        }
    }

    @Test
    fun `offline WebGL2 portrait blocks external urls enforces CSP and serializes bounded frame state`() {
        assertTrue(OfflineWebGl2Portrait.isAllowedLocalAssetUrl(OfflineWebGl2Portrait.ASSET_URL))
        assertTrue(OfflineWebGl2Portrait.isAllowedLocalAssetUrl("about:blank"))
        assertFalse(OfflineWebGl2Portrait.isAllowedLocalAssetUrl("https://evil.example/portrait.js"))
        assertFalse(OfflineWebGl2Portrait.isAllowedLocalAssetUrl("http://127.0.0.1:8080/"))
        assertFalse(OfflineWebGl2Portrait.isAllowedLocalAssetUrl("file:///sdcard/Download/x.html"))
        assertFalse(OfflineWebGl2Portrait.isAllowedLocalAssetUrl("file:///android_asset/portrait/../../secret"))

        assertEquals(OfflineWebGl2Portrait.Viseme.SILENT, OfflineWebGl2Portrait.deriveViseme(0.02f, 0))
        assertEquals(OfflineWebGl2Portrait.Viseme.A, OfflineWebGl2Portrait.deriveViseme(0.8f, 0))
        assertEquals(OfflineWebGl2Portrait.Viseme.OU, OfflineWebGl2Portrait.deriveViseme(0.6f, 1))

        val js = OfflineWebGl2Portrait.toJsDispatchCall(
            OfflineWebGl2Portrait.PortraitFrameState(
                mood = OfflineWebGl2Portrait.Mood.SPEAKING,
                viseme = OfflineWebGl2Portrait.Viseme.A,
                speechEnergy = 1.7f,
                blink = -0.3f,
                gazeX = 2.0f,
                gazeY = -0.5f,
                reduceMotion = true
            )
        )
        assertTrue(js.contains("\"mood\":\"speaking\""))
        assertTrue(js.contains("\"viseme\":\"a\""))
        assertTrue(js.contains("\"energy\":1.000"))
        assertTrue(js.contains("\"blink\":0.000"))
        assertTrue(js.contains("\"gazeX\":1.000"))
        assertTrue(js.contains("\"reduceMotion\":true"))

        val htmlFile = File("src/main/assets/portrait/webgl2_portrait.html").takeIf { it.exists() }
            ?: File("app/src/main/assets/portrait/webgl2_portrait.html")
        assertTrue("Expected bundled webgl2_portrait.html asset", htmlFile.exists())
        val html = htmlFile.readText()
        assertTrue(html.contains("connect-src 'none'"))
        assertTrue(html.contains("default-src 'none'"))
        assertFalse(html.contains("http://"))
        assertFalse(html.contains("https://"))
    }
}
