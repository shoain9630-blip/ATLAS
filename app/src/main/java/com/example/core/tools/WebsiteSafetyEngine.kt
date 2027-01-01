package com.example.core.tools

import java.net.URI

enum class WebsiteRiskLevel(val label: String) {
    SAFE("SAFE"),
    WARNING("WARNING"),
    BLOCKED("BLOCKED")
}

data class WebsiteSafetyVerdict(
    val url: String,
    val host: String,
    val level: WebsiteRiskLevel,
    val score: Int, // 0 (safe) .. 100 (critical risk)
    val reasons: List<String>
)

/**
 * User-controlled website protection engine for the embedded ATLAS Browser.
 * Checks blocked domains, insecure HTTP, punycode/IDN homographs, raw IP hosts,
 * suspicious TLDs, excessive subdomains, and phishing keywords.
 * Zero unauthorized monitoring of external device browsers.
 */
object WebsiteSafetyEngine {
    private val SUSPICIOUS_TLDS = setOf(".zip", ".mov", ".tk", ".ml", ".ga", ".cf", ".gq", ".xyz", ".top", ".click")
    private val PHISHING_KEYWORDS = listOf(
        "verify-account", "login-update", "free-crypto", "claim-airdrop", "seed-phrase",
        "urgent-kyc", "wallet-connect", "banking-alert", "reset-pin", "password-expired"
    )
    private val IPV4_REGEX = Regex("""^\d{1,3}(\.\d{1,3}){3}$""")

    fun evaluate(rawUrl: String, blockedDomains: Set<String> = emptySet()): WebsiteSafetyVerdict {
        val clean = rawUrl.trim()
        val parsed = runCatching { URI(if ("://" in clean) clean else "https://$clean") }.getOrNull()
        val scheme = parsed?.scheme?.lowercase().orEmpty()
        val host = parsed?.host?.lowercase().orEmpty().removePrefix("www.")
        val fullLower = clean.lowercase()
        val reasons = mutableListOf<String>()
        var score = 0

        if (host.isBlank()) {
            return WebsiteSafetyVerdict(clean, "", WebsiteRiskLevel.BLOCKED, 100, listOf("Malformed or missing hostname."))
        }

        val normalizedBlocked = blockedDomains.map { it.trim().lowercase().removePrefix("www.") }.filter { it.isNotBlank() }
        val matchedBlock = normalizedBlocked.firstOrNull { domain -> host == domain || host.endsWith(".$domain") }
        if (matchedBlock != null) {
            return WebsiteSafetyVerdict(
                url = clean,
                host = host,
                level = WebsiteRiskLevel.BLOCKED,
                score = 100,
                reasons = listOf("Domain '$host' is in your configured Blocked Websites list (matched '$matchedBlock').")
            )
        }

        if (scheme == "http" && host !in setOf("localhost", "127.0.0.1", "10.0.2.2")) {
            score += 45
            reasons.add("Insecure unencrypted HTTP connection.")
        }
        if (host.contains("xn--")) {
            score += 55
            reasons.add("Punycode/IDN domain detected (possible lookalike homograph attack).")
        }
        if (IPV4_REGEX.matches(host) && host !in setOf("127.0.0.1", "10.0.2.2")) {
            score += 40
            reasons.add("Direct raw IP address host instead of a verified domain name.")
        }
        if (SUSPICIOUS_TLDS.any { host.endsWith(it) }) {
            score += 30
            reasons.add("Uses a high-risk top-level domain frequently seen in spam/phishing.")
        }
        if (host.count { it == '.' } >= 4) {
            score += 25
            reasons.add("Unusually deep subdomain nesting (often used to spoof brands).")
        }
        val hitKeywords = PHISHING_KEYWORDS.filter { it in fullLower }
        if (hitKeywords.isNotEmpty()) {
            score += 40
            reasons.add("Contains suspicious phishing keyword(s): ${hitKeywords.joinToString(", ")}.")
        }
        if (clean.contains("@") && !clean.contains("mailto:")) {
            score += 45
            reasons.add("URL contains '@' which can disguise the real destination host.")
        }

        val clamped = score.coerceIn(0, 100)
        val level = when {
            clamped >= 70 -> WebsiteRiskLevel.BLOCKED
            clamped >= 30 -> WebsiteRiskLevel.WARNING
            else -> WebsiteRiskLevel.SAFE
        }
        if (reasons.isEmpty()) reasons.add("HTTPS verified with no common phishing or blocklist indicators.")
        return WebsiteSafetyVerdict(clean, host, level, clamped, reasons)
    }
}
