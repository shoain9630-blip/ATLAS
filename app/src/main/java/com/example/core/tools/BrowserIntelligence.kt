package com.example.core.tools

import java.net.URI

data class DomInspectionSnapshot(
    val title: String = "",
    val url: String = "",
    val elementCount: Int = 0,
    val linkCount: Int = 0,
    val imageCount: Int = 0,
    val formCount: Int = 0,
    val scriptCount: Int = 0,
    val stylesheetCount: Int = 0,
    val headings: List<String> = emptyList(),
    val metaTags: List<String> = emptyList(),
    val topLinks: List<String> = emptyList()
)

data class DevConsoleMessage(
    val id: Long,
    val level: String,
    val message: String,
    val source: String,
    val lineNumber: Int,
    val timestampMs: Long
)

/**
 * URL validation, DevTools console formatting, and DOM inspection scripts/parsers
 * for the embedded ATLAS Browser. Blocks javascript:, data:, file:, content:,
 * intent:, vbscript:, and ftp: schemes to prevent injection and local leakage.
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

    val DOM_INSPECT_SCRIPT: String = """
        (function(){
          try {
            var headings = Array.prototype.slice.call(document.querySelectorAll('h1,h2,h3')).slice(0,15)
              .map(function(h){ return h.tagName + ': ' + (h.innerText || '').trim().replace(/\s+/g,' ').slice(0,80); });
            var metas = Array.prototype.slice.call(document.querySelectorAll('meta[name],meta[property]')).slice(0,12)
              .map(function(m){ return (m.getAttribute('name')||m.getAttribute('property')) + '=' + (m.getAttribute('content')||'').slice(0,80); });
            var links = Array.prototype.slice.call(document.querySelectorAll('a[href]')).slice(0,12)
              .map(function(a){ return ((a.innerText||a.getAttribute('href')||'').trim().slice(0,40)) + ' -> ' + (a.getAttribute('href')||'').slice(0,80); });
            return JSON.stringify({
              title: document.title || '',
              url: location.href || '',
              elementCount: document.querySelectorAll('*').length,
              linkCount: document.querySelectorAll('a').length,
              imageCount: document.querySelectorAll('img').length,
              formCount: document.querySelectorAll('form').length,
              scriptCount: document.querySelectorAll('script').length,
              stylesheetCount: document.querySelectorAll('link[rel="stylesheet"]').length,
              headings: headings,
              metaTags: metas,
              topLinks: links
            });
          } catch(e) {
            return JSON.stringify({ title: 'DOM Error', url: String(e), elementCount: 0 });
          }
        })();
    """.trimIndent()

    fun buildSelectorQueryScript(cssSelector: String): String {
        val escaped = cssSelector.replace("\\", "\\\\").replace("'", "\\'").replace("\n", "")
        return """
            (function(){
              try {
                var nodes = Array.prototype.slice.call(document.querySelectorAll('$escaped')).slice(0,25);
                var lines = nodes.map(function(n, i){
                  var txt = (n.innerText || n.textContent || n.getAttribute('content') || n.getAttribute('href') || '').trim().replace(/\s+/g,' ').slice(0,90);
                  var cls = (n.className && typeof n.className === 'string') ? '.' + n.className.trim().split(/\s+/).slice(0,2).join('.') : '';
                  var id = n.id ? '#' + n.id : '';
                  return (i+1) + '. <' + n.tagName.toLowerCase() + id + cls + '> ' + txt;
                });
                return lines.length ? lines.join('\n') : '(0 elements matched "$escaped")';
              } catch(e) {
                return 'Selector error: ' + String(e);
              }
            })();
        """.trimIndent()
    }

    fun parseDomSnapshot(rawJsonOrString: String): DomInspectionSnapshot {
        val clean = decodeJsString(rawJsonOrString).ifBlank { rawJsonOrString.trim() }
        return try {
            val obj = org.json.JSONObject(clean)
            fun listOf(key: String): List<String> {
                val arr = obj.optJSONArray(key) ?: return emptyList()
                return (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotBlank() } }
            }
            DomInspectionSnapshot(
                title = obj.optString("title", ""),
                url = obj.optString("url", ""),
                elementCount = obj.optInt("elementCount", 0),
                linkCount = obj.optInt("linkCount", 0),
                imageCount = obj.optInt("imageCount", 0),
                formCount = obj.optInt("formCount", 0),
                scriptCount = obj.optInt("scriptCount", 0),
                stylesheetCount = obj.optInt("stylesheetCount", 0),
                headings = listOf("headings"),
                metaTags = listOf("metaTags"),
                topLinks = listOf("topLinks")
            )
        } catch (_: Exception) {
            DomInspectionSnapshot(title = "Unable to parse DOM snapshot", url = clean.take(120))
        }
    }

    /**
     * Pure-Kotlin line-safe parser fallback for unit testing without Android org.json stubs.
     */
    fun parseSimpleSummary(
        title: String,
        url: String,
        elements: Int,
        links: Int,
        images: Int,
        forms: Int
    ): String = "DOM[$title] $url • $elements nodes, $links links, $images imgs, $forms forms"
}
