package com.example.util

data class SanitizationResult(
    val sanitizedText: String,
    val totalRedactions: Int,
    val breakdown: Map<String, Int>
) {
    fun breakdownSummary(): String {
        if (totalRedactions == 0) return "0 sensitive tokens detected"
        return breakdown.entries
            .filter { it.value > 0 }
            .joinToString(", ") { "${it.value} ${it.key}" }
    }
}

/**
 * Deterministic on-device PII scrubber ensuring sensitive personal details
 * (emails, phone numbers, URLs, SSNs, card numbers, street addresses, handles,
 * IP addresses, and long numeric IDs) never leave the device in raw form.
 */
object PiiRedactor {

    private val EMAIL_REGEX = Regex("""[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}""")
    private val URL_REGEX = Regex("""https?://[^\s)\]>]+|www\.[^\s)\]>]+""", RegexOption.IGNORE_CASE)
    private val PHONE_REGEX = Regex("""(?<!\w)(?:\+?\d{1,3}[\s.-]?)?(?:\(\d{3}\)|\d{3})[\s.-]?\d{3}[\s.-]?\d{4}(?!\w)""")
    private val SSN_REGEX = Regex("""\b\d{3}-\d{2}-\d{4}\b""")
    private val CARD_REGEX = Regex("""\b(?:\d[ -]*?){13,19}\b""")
    private val IP_REGEX = Regex("""\b(?:\d{1,3}\.){3}\d{1,3}\b""")
    private val ADDRESS_REGEX = Regex(
        """\b\d{1,6}\s+[A-Za-z0-9.\s]{2,35}\s+(?:Street|St|Avenue|Ave|Boulevard|Blvd|Road|Rd|Drive|Dr|Lane|Ln|Way|Court|Ct|Place|Pl|Circle|Cir)\b\.?""",
        RegexOption.IGNORE_CASE
    )
    private val HANDLE_REGEX = Regex("""(?<!\w)@[A-Za-z0-9_]{2,30}\b""")
    private val LONG_DIGIT_ID_REGEX = Regex("""\b\d{6,}\b""")

    fun scrub(rawText: String, strictMode: Boolean = true): SanitizationResult {
        if (rawText.isBlank()) {
            return SanitizationResult("", 0, emptyMap())
        }

        val counts = linkedMapOf<String, Int>()
        var current = rawText

        fun replaceAndCount(regex: Regex, replacement: String, label: String) {
            val matches = regex.findAll(current).count()
            if (matches > 0) {
                counts[label] = (counts[label] ?: 0) + matches
                current = regex.replace(current, replacement)
            }
        }

        replaceAndCount(EMAIL_REGEX, "[EMAIL_REDACTED]", "emails")
        replaceAndCount(URL_REGEX, "[URL_REDACTED]", "links")
        replaceAndCount(SSN_REGEX, "[ID_REDACTED]", "IDs")
        replaceAndCount(CARD_REGEX, "[CARD_REDACTED]", "card numbers")
        replaceAndCount(PHONE_REGEX, "[PHONE_REDACTED]", "phone numbers")
        replaceAndCount(IP_REGEX, "[IP_REDACTED]", "IPs")

        if (strictMode) {
            replaceAndCount(ADDRESS_REGEX, "[ADDRESS_REDACTED]", "addresses")
            replaceAndCount(HANDLE_REGEX, "[HANDLE_REDACTED]", "handles")
            replaceAndCount(LONG_DIGIT_ID_REGEX, "[NUMBER_REDACTED]", "long IDs")
        }

        val total = counts.values.sum()
        return SanitizationResult(
            sanitizedText = current.trim(),
            totalRedactions = total,
            breakdown = counts
        )
    }
}
