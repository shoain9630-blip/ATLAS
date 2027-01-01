package com.example.core.tools

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class McpToolInfo(
    val name: String,
    val description: String
)

data class McpServerConfig(
    val id: String,
    val name: String,
    val endpointUrl: String,
    val connected: Boolean = false,
    val tools: List<McpToolInfo> = emptyList(),
    val lastMessage: String = ""
)

data class ComposioAccountSummary(
    val id: String,
    val appName: String,
    val status: String
)

data class ConnectorPluginDescriptor(
    val id: String,
    val name: String,
    val category: String,
    val status: String,
    val hinglishKeywords: List<String>,
    val description: String
)

/**
 * Universal Connectivity Hub providing:
 * - MCP (Model Context Protocol) JSON-RPC 2.0 HTTP client (initialize, tools/list, tools/call)
 * - Composio REST API client (connectedAccounts, actions)
 * - Universal Connector Plugin Discovery (including Hinglish command matching)
 */
class ConnectorHubService {
    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()

    fun validateEndpointUrl(rawUrl: String): Result<String> {
        val clean = rawUrl.trim().trimEnd('/')
        val lower = clean.lowercase()
        val allowed = lower.startsWith("https://") ||
            lower.startsWith("http://localhost") ||
            lower.startsWith("http://127.0.0.1") ||
            lower.startsWith("http://10.0.2.2")
        return if (clean.isNotBlank() && allowed) Result.success(clean)
        else Result.failure(IllegalArgumentException("Endpoint must use HTTPS (or loopback HTTP for local testing)."))
    }

    /**
     * Performs a real MCP JSON-RPC 2.0 `tools/list` call against an HTTP MCP endpoint.
     */
    suspend fun listMcpTools(
        endpointUrl: String,
        bearerToken: String? = null
    ): Result<List<McpToolInfo>> = withContext(Dispatchers.IO) {
        val safeUrl = validateEndpointUrl(endpointUrl).getOrElse { return@withContext Result.failure(it) }
        val payload = JSONObject()
            .put("jsonrpc", "2.0")
            .put("id", 1)
            .put("method", "tools/list")
            .put("params", JSONObject())
        runCatching {
            val req = Request.Builder()
                .url(safeUrl)
                .addHeader("Content-Type", "application/json")
                .addHeader("Accept", "application/json")
                .apply {
                    if (!bearerToken.isNullOrBlank()) addHeader("Authorization", "Bearer $bearerToken")
                }
                .post(payload.toString().toRequestBody(jsonMedia))
                .build()
            client.newCall(req).execute().use { res ->
                val body = res.body?.string().orEmpty()
                if (!res.isSuccessful) error("MCP server HTTP ${res.code}")
                val json = JSONObject(body)
                if (json.has("error")) error(json.getJSONObject("error").optString("message", "MCP error"))
                val toolsArr = json.optJSONObject("result")?.optJSONArray("tools") ?: JSONArray()
                (0 until toolsArr.length()).map { i ->
                    val t = toolsArr.getJSONObject(i)
                    McpToolInfo(
                        name = t.optString("name", "tool_$i"),
                        description = t.optString("description", "")
                    )
                }
            }
        }
    }

    /**
     * Calls a specific tool on an MCP JSON-RPC 2.0 endpoint.
     */
    suspend fun callMcpTool(
        endpointUrl: String,
        toolName: String,
        argumentsJson: String = "{}",
        bearerToken: String? = null
    ): Result<String> = withContext(Dispatchers.IO) {
        val safeUrl = validateEndpointUrl(endpointUrl).getOrElse { return@withContext Result.failure(it) }
        val argsObj = runCatching { JSONObject(argumentsJson.ifBlank { "{}" }) }.getOrElse { JSONObject() }
        val payload = JSONObject()
            .put("jsonrpc", "2.0")
            .put("id", 2)
            .put("method", "tools/call")
            .put("params", JSONObject().put("name", toolName).put("arguments", argsObj))
        runCatching {
            val req = Request.Builder()
                .url(safeUrl)
                .addHeader("Content-Type", "application/json")
                .apply {
                    if (!bearerToken.isNullOrBlank()) addHeader("Authorization", "Bearer $bearerToken")
                }
                .post(payload.toString().toRequestBody(jsonMedia))
                .build()
            client.newCall(req).execute().use { res ->
                val body = res.body?.string().orEmpty()
                if (!res.isSuccessful) error("MCP call HTTP ${res.code}")
                body.take(4000)
            }
        }
    }

    /**
     * Lists connected Composio app integrations via real Composio v1 REST API.
     */
    suspend fun listComposioAccounts(
        apiKey: String,
        baseUrl: String = "https://backend.composio.dev"
    ): Result<List<ComposioAccountSummary>> = withContext(Dispatchers.IO) {
        if (apiKey.isBlank()) return@withContext Result.failure(IllegalArgumentException("Composio API key is required."))
        val safeBase = validateEndpointUrl(baseUrl).getOrElse { return@withContext Result.failure(it) }
        runCatching {
            val req = Request.Builder()
                .url("$safeBase/api/v1/connectedAccounts")
                .addHeader("x-api-key", apiKey)
                .addHeader("Accept", "application/json")
                .get()
                .build()
            client.newCall(req).execute().use { res ->
                val body = res.body?.string().orEmpty()
                if (!res.isSuccessful) error("Composio rejected request (HTTP ${res.code}).")
                val arr = JSONObject(body).optJSONArray("items") ?: JSONArray()
                (0 until arr.length()).map { i ->
                    val o = arr.getJSONObject(i)
                    ComposioAccountSummary(
                        id = o.optString("id"),
                        appName = o.optString("appName", o.optString("integrationId", "app")),
                        status = o.optString("status", "UNKNOWN")
                    )
                }
            }
        }
    }

    fun builtInConnectors(): List<ConnectorPluginDescriptor> = listOf(
        ConnectorPluginDescriptor(
            id = "github", name = "GitHub REST & Actions", category = "SOURCE_CONTROL",
            status = "READY", hinglishKeywords = listOf("github", "repo", "pr", "actions", "ci", "dikhao"),
            description = "Repos, branches, commits, PRs, and Actions workflow failure analysis."
        ),
        ConnectorPluginDescriptor(
            id = "gitlab", name = "GitLab API v4", category = "SOURCE_CONTROL",
            status = "READY", hinglishKeywords = listOf("gitlab", "merge request", "mr"),
            description = "Projects, branches, file inspection, and Merge Requests."
        ),
        ConnectorPluginDescriptor(
            id = "bitbucket", name = "Bitbucket Cloud API 2.0", category = "SOURCE_CONTROL",
            status = "READY", hinglishKeywords = listOf("bitbucket", "bb"),
            description = "Workspace repos, branches, file reads, and Pull Requests."
        ),
        ConnectorPluginDescriptor(
            id = "custom_git", name = "Custom Git (Gitea/Forgejo)", category = "SOURCE_CONTROL",
            status = "READY", hinglishKeywords = listOf("gitea", "forgejo", "custom git"),
            description = "Self-hosted Enterprise Git servers over HTTPS."
        ),
        ConnectorPluginDescriptor(
            id = "mcp_rpc", name = "MCP JSON-RPC 2.0 Bridge", category = "AGENT_PROTOCOL",
            status = "READY", hinglishKeywords = listOf("mcp", "server", "tool list", "protocol"),
            description = "Connect remote or local Model Context Protocol servers for dynamic tools."
        ),
        ConnectorPluginDescriptor(
            id = "composio", name = "Composio Tool Aggregator", category = "AUTOMATION",
            status = "READY", hinglishKeywords = listOf("composio", "slack", "notion", "gmail", "connect"),
            description = "Query connected third-party OAuth tools via Composio API key."
        ),
        ConnectorPluginDescriptor(
            id = "workmanager_cron", name = "WorkManager Cron & Events", category = "SCHEDULER",
            status = "OPERATIONAL", hinglishKeywords = listOf("cron", "schedule", "trigger", "lagao", "reminder"),
            description = "Background periodic multi-agent sequences & event-driven triggers."
        )
    )

    fun discoverConnectorsForQuery(query: String): List<ConnectorPluginDescriptor> {
        val q = query.lowercase().trim()
        if (q.isBlank()) return builtInConnectors()
        return builtInConnectors().filter { c ->
            c.name.lowercase().contains(q) ||
                c.category.lowercase().contains(q) ||
                c.hinglishKeywords.any { kw -> q.contains(kw) }
        }
    }
}
