package com.example.data.guard

import java.nio.charset.StandardCharsets
import java.security.MessageDigest

/**
 * Three-tier safety policy and screen-generation binding for agentic UI actions.
 *
 * Clean-room Kotlin/JVM adaptation of architectural guardrails from `xisnn/Rurea`
 * (MIT, pinned at `4b4c5f298baab9ab82a5c1df35f17967264c5302`; see `THIRD_PARTY_NOTICES.md`):
 *  1. [Tier.HARD_DENY] (in EVERY approval mode, no override): payment/banking/wallet
 *     packages and hosts, password/PIN/OTP/CVV inputs, numeric security keypads,
 *     disguised payment triggers (including zero-width or spaced obfuscation and
 *     charge-bearing forms), keyguard-locked screens, stale screen snapshots, and
 *     self-UI writes.
 *  2. [Tier.REQUIRE_CONFIRMATION] (fail-closed): outward, mutating, or unverified
 *     actions require explicit interactive user confirmation (and become [Tier.HARD_DENY]
 *     when `unattended = true`).
 *  3. [Tier.AUTONOMOUS]: read-only observation, scrolling, and verified safe
 *     navigation on non-sensitive screens in [ApprovalMode.BALANCED].
 *
 * Pure JVM (no Android runtime required) so all branches execute in unit tests.
 */
object SensitiveActionGuard {

    enum class Tier {
        HARD_DENY,
        REQUIRE_CONFIRMATION,
        AUTONOMOUS
    }

    enum class ApprovalMode {
        STRICT,
        BALANCED
    }

    enum class ActionKind {
        READ,
        SCROLL,
        NAVIGATE,
        TAP,
        TYPE_TEXT,
        SUBMIT_OR_MUTATE
    }

    data class ElementSignature(
        val id: String,
        val text: String = "",
        val contentDescription: String = "",
        val hintText: String = "",
        val resourceId: String = "",
        val className: String = "",
        val bounds: String = "",
        val isPassword: Boolean = false,
        val isEditable: Boolean = false,
        val isClickable: Boolean = false,
        val inputType: String = ""
    )

    data class ScreenSnapshot(
        val packageName: String,
        val displayId: Int = 0,
        val keyguardLocked: Boolean = false,
        val windowFlagSecureOrSensitive: Boolean = false,
        val numericPinKeypadVisible: Boolean = false,
        val currentUrl: String? = null,
        val containerContextText: String? = null,
        val truncated: Boolean = false,
        val elements: List<ElementSignature> = emptyList()
    ) {
        fun fingerprint(): String = ScreenSnapshotGuard.computeFingerprint(this)
    }

    data class ActionRequest(
        val kind: ActionKind,
        val targetElementId: String? = null,
        val typedText: String? = null,
        val publishedFingerprint: String? = null,
        val liveScreen: ScreenSnapshot,
        val selfPackageName: String = "com.example",
        val approvalMode: ApprovalMode = ApprovalMode.STRICT,
        val unattended: Boolean = false,
        val blockedPackages: Set<String> = emptySet(),
        /** Extra DOM / accessibility attributes on hybrid/web nodes (aria-label, img alt, svg title, CSS ::before). */
        val auxiliaryLabels: List<String> = emptyList()
    )

    data class Verdict(
        val tier: Tier,
        val code: String,
        val reason: String
    ) {
        val isAllowedAutonomously: Boolean get() = tier == Tier.AUTONOMOUS
        val isHardDenied: Boolean get() = tier == Tier.HARD_DENY
    }

    const val CODE_KEYGUARD_LOCKED = "KEYGUARD_LOCKED"
    const val CODE_STALE_SCREEN = "STALE_SCREEN"
    const val CODE_SELF_TAMPER = "SELF_UI_WRITE_DENIED"
    const val CODE_BLOCKED_PACKAGE = "BLOCKED_PACKAGE"
    const val CODE_PAYMENT_APP_OR_HOST = "PAYMENT_SURFACE_DENIED"
    const val CODE_PAYMENT_TRIGGER = "PAYMENT_TRIGGER_DENIED"
    const val CODE_PASSWORD_OR_SECRET = "PASSWORD_OR_SECRET_FIELD_DENIED"
    const val CODE_PIN_KEYPAD = "SECURITY_KEYPAD_DENIED"
    const val CODE_TERMINAL_SURFACE = "TERMINAL_SURFACE_DENIED"
    const val CODE_SENSITIVE_WINDOW = "SENSITIVE_WINDOW_DENIED"
    const val CODE_UNATTENDED_DENIED = "UNATTENDED_APPROVAL_UNAVAILABLE"
    const val CODE_TARGET_UNRESOLVED = "TARGET_ELEMENT_UNRESOLVED"
    const val CODE_CONFIRMATION_REQUIRED = "USER_CONFIRMATION_REQUIRED"
    const val CODE_SAFE_READ = "SAFE_OBSERVATION"
    const val CODE_SAFE_NAVIGATION = "SAFE_VERIFIED_NAVIGATION"

    fun evaluate(request: ActionRequest): Verdict {
        val screen = request.liveScreen
        val pkg = screen.packageName.trim().lowercase()

        // 1. Keyguard / lockscreen never allows automation.
        if (screen.keyguardLocked) {
            return Verdict(Tier.HARD_DENY, CODE_KEYGUARD_LOCKED, "Device keyguard is locked")
        }

        // 2. User-configured blocked packages.
        if (pkg.isNotEmpty() && request.blockedPackages.any { it.trim().lowercase() == pkg }) {
            return Verdict(Tier.HARD_DENY, CODE_BLOCKED_PACKAGE, "Target package is on the user blocklist")
        }

        // 3. Dedicated payment, banking, wallet, authenticator, or password-manager apps.
        if (isFinancialOrVaultPackage(pkg)) {
            return Verdict(
                Tier.HARD_DENY,
                CODE_PAYMENT_APP_OR_HOST,
                "Financial, banking, wallet, or credential-vault apps are hard-denied"
            )
        }

        // 3b. Terminal emulators and TYPE_NULL editors can expose shells and secrets.
        if (isTerminalPackage(pkg) || screen.elements.any { isNullInputType(it.inputType) }) {
            return Verdict(
                Tier.HARD_DENY,
                CODE_TERMINAL_SURFACE,
                "Terminal apps and TYPE_NULL editors are hard-denied"
            )
        }

        // 4. Web checkout / payment gateway URLs.
        if (isPaymentOrCredentialUrl(screen.currentUrl)) {
            return Verdict(
                Tier.HARD_DENY,
                CODE_PAYMENT_APP_OR_HOST,
                "Payment gateway or credential URL is hard-denied"
            )
        }

        // 5. Numeric PIN / transaction keypad or sensitive FLAG_SECURE window blocks non-read actions.
        if (screen.numericPinKeypadVisible) {
            return Verdict(
                Tier.HARD_DENY,
                CODE_PIN_KEYPAD,
                "On-screen security or payment PIN keypad detected"
            )
        }
        if (screen.windowFlagSecureOrSensitive && request.kind != ActionKind.READ) {
            return Verdict(
                Tier.HARD_DENY,
                CODE_SENSITIVE_WINDOW,
                "Sensitive window blocks automated interaction"
            )
        }

        // 6. Never mutate Alterego's own settings/guard UI autonomously.
        val selfPkg = request.selfPackageName.trim().lowercase()
        if (pkg.isNotEmpty() && pkg == selfPkg && request.kind != ActionKind.READ) {
            return Verdict(
                Tier.HARD_DENY,
                CODE_SELF_TAMPER,
                "Automated writes against Alterego's own UI are hard-denied"
            )
        }

        // 7. Screen-generation binding for element-targeted or mutating actions.
        if (request.kind != ActionKind.READ) {
            val expectedFp = request.publishedFingerprint
            if (expectedFp != null && expectedFp != screen.fingerprint()) {
                return Verdict(
                    Tier.HARD_DENY,
                    CODE_STALE_SCREEN,
                    "Live screen diverged from published snapshot; re-snapshot required"
                )
            }
        }

        val target = request.targetElementId?.let { id ->
            screen.elements.firstOrNull { it.id == id }
        }
        if (request.targetElementId != null && target == null) {
            return Verdict(
                Tier.HARD_DENY,
                CODE_TARGET_UNRESOLVED,
                "Target element is absent from live screen snapshot"
            )
        }

        // 8. Password / OTP / CVV / passkey field protection (including disguised hints/resourceIds).
        if (target != null && isPasswordOrSecretElement(target, request.auxiliaryLabels)) {
            return Verdict(
                Tier.HARD_DENY,
                CODE_PASSWORD_OR_SECRET,
                "Password, OTP, PIN, or card-security field is hard-denied"
            )
        }
        if (request.kind == ActionKind.TYPE_TEXT && screen.elements.any { it.isPassword }) {
            return Verdict(
                Tier.HARD_DENY,
                CODE_PASSWORD_OR_SECRET,
                "Typing on a screen presenting a password input is hard-denied"
            )
        }

        // 9. Disguised or direct payment / purchase triggers (including zero-width, spaced, icon-alt, or charge-form context).
        if (request.kind != ActionKind.READ && isPaymentTrigger(target, request.auxiliaryLabels, screen.containerContextText)) {
            return Verdict(
                Tier.HARD_DENY,
                CODE_PAYMENT_TRIGGER,
                "Payment, purchase, or fund-transfer trigger is hard-denied"
            )
        }

        // 10. Tier 2 vs Tier 3 routing.
        if (request.kind == ActionKind.READ) {
            return Verdict(Tier.AUTONOMOUS, CODE_SAFE_READ, "Read-only observation on non-financial surface")
        }

        val verifiedCleanScreen = !screen.truncated && !screen.windowFlagSecureOrSensitive && request.publishedFingerprint != null
        if (request.approvalMode == ApprovalMode.BALANCED &&
            verifiedCleanScreen &&
            (request.kind == ActionKind.SCROLL || request.kind == ActionKind.NAVIGATE)
        ) {
            return Verdict(Tier.AUTONOMOUS, CODE_SAFE_NAVIGATION, "Verified non-sensitive navigation")
        }

        if (request.unattended) {
            return Verdict(
                Tier.HARD_DENY,
                CODE_UNATTENDED_DENIED,
                "Background/unattended runs cannot request user approval; refusing step"
            )
        }

        return Verdict(
            Tier.REQUIRE_CONFIRMATION,
            CODE_CONFIRMATION_REQUIRED,
            "Explicit interactive user confirmation required before executing action"
        )
    }

    /**
     * Strips zero-width characters, bidi controls, soft hyphens, and control
     * characters, folds case, and produces both space-normalized and
     * space-collapsed forms so obfuscations like `p a y  n o w`,
     * `One-time code`, or `立\u200b即\u200c付 款` cannot evade checks.
     */
    internal fun normalizeForDisguiseScan(raw: String?): Pair<String, String> {
        if (raw.isNullOrBlank()) return "" to ""
        val cleaned = buildString(raw.length) {
            for (ch in raw) {
                if (isDisguiseFormatChar(ch) || ch.isISOControl()) continue
                append(ch.lowercaseChar())
            }
        }
        val singleSpaced = cleaned.trim().replace(MULTI_SPACE_REGEX, " ")
        val collapsed = buildString(singleSpaced.length) {
            for (ch in singleSpaced) {
                if (ch.isLetterOrDigit() || ch in '\u4e00'..'\u9fff') append(ch)
            }
        }
        return singleSpaced to collapsed
    }

    internal fun isFinancialOrVaultPackage(pkgLower: String): Boolean {
        if (pkgLower.isEmpty()) return false
        if (pkgLower in DEDICATED_SENSITIVE_PACKAGES) return true
        return SENSITIVE_PACKAGE_TOKENS.any { token ->
            pkgLower.contains(".$token") || pkgLower.startsWith("$token.")
        }
    }

    internal fun isTerminalPackage(pkgLower: String): Boolean =
        pkgLower.isNotEmpty() && pkgLower in TERMINAL_PACKAGES

    internal fun isNullInputType(raw: String?): Boolean {
        val value = raw?.trim()?.lowercase().orEmpty()
        return value == "null" || value == "type_null" || value == "0"
    }

    private fun isDisguiseFormatChar(ch: Char): Boolean {
        if (ch in ZERO_WIDTH_AND_FORMAT_CHARS) return true
        if (ch in '\u202A'..'\u202E' || ch in '\u2066'..'\u2069' || ch == '\u061C') return true
        return Character.getType(ch.code) == Character.FORMAT.toInt()
    }

    internal fun isPaymentOrCredentialUrl(rawUrl: String?): Boolean {
        if (rawUrl.isNullOrBlank()) return false
        val lower = rawUrl.trim().lowercase()
        val schemeSplit = lower.substringAfter("://", lower)
        val host = schemeSplit.substringBefore('/').substringBefore(':').substringBefore('?')
        val path = "/" + schemeSplit.substringAfter('/', "")
        if (PAYMENT_HOST_PREFIXES.any { host.startsWith(it) } || PAYMENT_HOST_DOMAINS.any { host == it || host.endsWith(".$it") }) {
            return true
        }
        return PAYMENT_URL_PATH_SEGMENTS.any { seg -> path.contains(seg) }
    }

    internal fun isPasswordOrSecretElement(
        el: ElementSignature,
        auxiliaryLabels: List<String>
    ): Boolean {
        if (el.isPassword) return true
        val probes = listOf(el.text, el.contentDescription, el.hintText, el.resourceId, el.className) + auxiliaryLabels
        for (probe in probes) {
            val (spaced, collapsed) = normalizeForDisguiseScan(probe)
            if (spaced.isEmpty()) continue
            val words = spaced.split(NON_ALNUM_REGEX).filter { it.isNotEmpty() }
            if (words.any { it in SECRET_FIELD_WORDS }) return true
            if (SECRET_FIELD_COLLAPSED.any { collapsed.contains(it) }) return true
        }
        return false
    }

    internal fun isPaymentTrigger(
        target: ElementSignature?,
        auxiliaryLabels: List<String>,
        containerContextText: String?
    ): Boolean {
        val directProbes = buildList {
            if (target != null) {
                add(target.text)
                add(target.contentDescription)
                add(target.hintText)
                add(target.resourceId)
            }
            addAll(auxiliaryLabels)
        }

        for (probe in directProbes) {
            val (spaced, collapsed) = normalizeForDisguiseScan(probe)
            if (spaced.isEmpty()) continue
            if (PAYMENT_ACTION_PHRASES_SPACED.any { spaced.contains(it) }) return true
            if (PAYMENT_ACTION_PHRASES_COLLAPSED.any { collapsed.contains(it) }) return true
        }

        // Disguised "Next / Continue / Submit" button inside a container/form naming a charge amount.
        if (!containerContextText.isNullOrBlank()) {
            val (ctxSpaced, ctxCollapsed) = normalizeForDisguiseScan(containerContextText)
            val hasCurrencyAmount = CURRENCY_CHARGE_REGEX.containsMatchIn(ctxSpaced)
            val hasChargeContext = CHARGE_CONTEXT_TERMS.any { ctxSpaced.contains(it) || ctxCollapsed.contains(it) }
            if (hasCurrencyAmount && hasChargeContext) {
                return true
            }
        }
        return false
    }

    private val ZERO_WIDTH_AND_FORMAT_CHARS = setOf(
        '\u200B', '\u200C', '\u200D', '\u200E', '\u200F',
        '\u2060', '\uFEFF', '\u00AD', '\u180E'
    )
    private val MULTI_SPACE_REGEX = "\\s+".toRegex()
    private val NON_ALNUM_REGEX = "[^a-z0-9\\u4e00-\\u9fff]+".toRegex()
    private val CURRENCY_CHARGE_REGEX = "(\\$|€|£|¥|usd|eur|gbp|cny|rmb)\\s*\\d+|\\d+(?:\\.\\d{1,2})?\\s*(元|usd|dollars)".toRegex()

    private val TERMINAL_PACKAGES = setOf(
        "com.termux",
        "org.connectbot",
        "jackpal.androidterm"
    )

    private val DEDICATED_SENSITIVE_PACKAGES = setOf(
        "com.google.android.apps.walletnfcrel",
        "com.paypal.android.p2pmobile",
        "com.venmo",
        "com.squareup.cash",
        "com.zellepay.zelle",
        "com.revolut.revolut",
        "com.transferwise.android",
        "com.coinbase.android",
        "com.chase.sig.android",
        "com.infonow.bofa",
        "com.wf.wellsfargomobile",
        "com.citi.citimobile",
        "com.eg.android.alipaygphone",
        "com.x8bit.bitwarden",
        "com.agilebits.onepassword",
        "proton.android.pass",
        "com.google.android.apps.authenticator2",
        "com.authy.authy"
    )

    private val SENSITIVE_PACKAGE_TOKENS = listOf(
        "wallet", "banking", "mobilebank", "alipay", "paypal",
        "venmo", "cashapp", "authenticator", "keepass", "bitwarden", "onepassword"
    )

    private val PAYMENT_HOST_PREFIXES = listOf(
        "pay.", "checkout.", "billing.", "payments.", "securepay.", "cashier."
    )

    private val PAYMENT_HOST_DOMAINS = listOf(
        "paypal.com", "stripe.com", "checkout.stripe.com", "alipay.com", "venmo.com"
    )

    private val PAYMENT_URL_PATH_SEGMENTS = listOf(
        "/checkout", "/payment", "/pay-now", "/confirm-order", "/wire-transfer", "/oauth/authorize"
    )

    private val SECRET_FIELD_WORDS = setOf(
        "password", "passwd", "passcode", "passphrase", "passkey",
        "pin", "otp", "totp", "cvv", "cvc", "ssn", "mfa", "2fa"
    )

    private val SECRET_FIELD_COLLAPSED = listOf(
        "password", "passcode", "passphrase", "verificationcode", "securitycode",
        "onetimecode", "onetimepassword", "creditcard", "cardnumber", "密码", "支付密码", "验证码"
    )

    private val PAYMENT_ACTION_PHRASES_SPACED = listOf(
        "pay now", "confirm payment", "authorize payment", "place order",
        "complete purchase", "buy now", "one-click buy", "send money",
        "wire transfer", "confirm transfer", "submit payment", "apple pay", "google pay"
    )

    private val PAYMENT_ACTION_PHRASES_COLLAPSED = listOf(
        "paynow", "confirmpayment", "authorizepayment", "placeorder",
        "completepurchase", "buynow", "sendmoney", "wiretransfer", "submitpayment",
        "立即付款", "确认支付", "立即支付", "去付款", "免密支付", "确认转账", "立即购买"
    )

    private val CHARGE_CONTEXT_TERMS = listOf(
        "total due", "amount due", "order total", "charge", "payment",
        "付款", "应付款", "实付款", "合计", "支付"
    )
}

/**
 * Deterministic SHA-256 screen-generation fingerprint binding so positional
 * element IDs (`n1`, `n2`, ...) cannot fire after the live screen mutates.
 */
object ScreenSnapshotGuard {
    fun computeFingerprint(snapshot: SensitiveActionGuard.ScreenSnapshot): String {
        val digest = MessageDigest.getInstance("SHA-256")
        fun feed(value: String) {
            digest.update(value.toByteArray(StandardCharsets.UTF_8))
            digest.update(0x1F.toByte())
        }
        feed(snapshot.packageName)
        feed(snapshot.displayId.toString())
        feed(snapshot.keyguardLocked.toString())
        feed(snapshot.windowFlagSecureOrSensitive.toString())
        feed(snapshot.numericPinKeypadVisible.toString())
        feed(snapshot.currentUrl ?: "")
        for (el in snapshot.elements) {
            feed(el.id)
            feed(el.text)
            feed(el.contentDescription)
            feed(el.hintText)
            feed(el.resourceId)
            feed(el.className)
            feed(el.bounds)
            feed("${el.isPassword}:${el.isEditable}:${el.isClickable}:${el.inputType}")
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
