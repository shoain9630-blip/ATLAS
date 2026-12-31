package com.example.core.ai

import android.text.Html
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** Real, keyless MediaWiki search provider. Retrieved pages are evidence, not guaranteed facts. */
class WikipediaKnowledgeResearchProvider(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .callTimeout(10, TimeUnit.SECONDS)
        .build()
) : KnowledgeResearchProvider {
    override suspend fun search(query: String, limit: Int): List<ResearchEvidence> = withContext(Dispatchers.IO) {
        require(query.isNotBlank()) { "Research query must not be blank." }
        require(limit in 1..20) { "Evidence limit must be between 1 and 20." }
        val url = SEARCH_ENDPOINT.toHttpUrl().newBuilder()
            .addQueryParameter("action", "query")
            .addQueryParameter("list", "search")
            .addQueryParameter("srsearch", query.take(300))
            .addQueryParameter("format", "json")
            .addQueryParameter("srlimit", limit.toString())
            .addQueryParameter("utf8", "1")
            .build()
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "application/json")
            .get()
            .build()
        client.newCall(request).execute().use { response ->
            check(response.isSuccessful) { "Wikipedia search failed with HTTP ${response.code}." }
            val body = response.body?.string().orEmpty()
            check(body.isNotBlank()) { "Wikipedia returned an empty response." }
            parseSearchResponse(body).take(limit)
        }
    }

    internal fun parseSearchResponse(json: String, retrievedAtMs: Long = System.currentTimeMillis()): List<ResearchEvidence> {
        val search = JSONObject(json).optJSONObject("query")?.optJSONArray("search") ?: return emptyList()
        return buildList {
            for (index in 0 until search.length()) {
                val item = search.optJSONObject(index) ?: continue
                val pageId = item.optLong("pageid", -1L)
                val title = item.optString("title").trim()
                val htmlSnippet = item.optString("snippet")
                val excerpt = Html.fromHtml(htmlSnippet, Html.FROM_HTML_MODE_LEGACY).toString()
                    .replace(Regex("\\s+"), " ").trim()
                if (pageId <= 0L || title.isBlank() || excerpt.isBlank()) continue
                add(
                    ResearchEvidence(
                        sourceId = "wikipedia:$pageId",
                        title = title,
                        excerpt = excerpt.take(1200),
                        uri = "https://en.wikipedia.org/?curid=$pageId",
                        retrievedAtMs = retrievedAtMs,
                        trust = 0.5 // Neutral provider score; this is not a factual-confidence claim.
                    )
                )
            }
        }
    }

    private companion object {
        const val SEARCH_ENDPOINT = "https://en.wikipedia.org/w/api.php"
        const val USER_AGENT = "ATLAS-CORE/1.0 (Android knowledge research; contact via app settings)"
    }
}
