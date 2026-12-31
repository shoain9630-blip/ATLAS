package com.example.core.tools

import java.net.URI

/**
 * URL validation & sanitization rules for the embedded ATLAS Browser.
 * Blocks javascript:, data:, file:, and intent: schemes to prevent injection/local leakage.
 */
object BrowserIntelligence {

    private val BLOCKED_SCHEMES = listOf("javascript:", "data:", "file:", "content:", "intent:", "vbscript:", "ftp:")

    fun normalizeAndValidateUrl(input: String): Result<String> {
        val raw = input.trim()
        if (raw.isBlank()) return Result.failure(IllegalArgumentException("URL cannot be empty."))
        val lower = raw.lowercase()
        if (BLOCKED_SCHEMES.any { lower.startsWith(it) }) {
            return Result.failure(IllegalArgumentException("Blocked unsafe URL scheme."))
        }
        val candidate = when {
            raw.startsWith("https://", ignoreCase = true) -> raw
            raw.startsWith("http://", ignoreCase = true) -> raw
            raw.contains(' ') || !raw.contains('.') ->
                "https://duckduckgo.com/?q=" + java.net.URLEncoder.encode(raw, "UTF-8")
            else -> "https://$raw"
        }
        return try {
            val uri = URI(candidate)
            val scheme = uri.scheme?.lowercase().orEmpty()
            val host = uri.host?.lowercase().orEmpty()
            if (scheme == "https") {
                Result.success(candidate)
            } else if (scheme == "http" && (host == "localhost" || host == "127.0.0.1" || host == "10.0.2.2")) {
                Result.success(candidate)
            } else {
                Result.failure(IllegalArgumentException("Blocked unsafe URL scheme or non-HTTPS host: $scheme://$host"))
            }
        } catch (e: Exception) {
            Result.failure(IllegalArgumentException("Invalid URL: ${e.message}"))
        }
    }

    /**
     * Unescapes JSON-encoded string returned by WebView evaluateJavascript().
     */
    fun decodeJsString(raw: String?): String {
        if (raw.isNullOrBlank() || raw == "null") return ""
        return try {
            org.json.JSONArray("[$raw]").optString(0, "").trim()
        } catch (_: Exception) {
            raw.trim('"').trim()
        }
    }
}
