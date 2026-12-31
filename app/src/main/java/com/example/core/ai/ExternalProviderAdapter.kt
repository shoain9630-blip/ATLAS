package com.example.core.ai

import com.example.core.model.IntegrationStatus
import com.example.core.model.ProviderType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.util.concurrent.TimeUnit

data class ProviderTestResult(
    val status: IntegrationStatus,
    val latencyMs: Long,
    val detail: String,
    val responsePreview: String = ""
)

/**
 * Real adapter for OpenAI-compatible, Qwen Cloud, Ollama, and Local inference servers.
 * Validates endpoint scheme, reachability, model availability, and actual inference.
 * Never claims a local/remote endpoint is operational until a real request succeeds.
 */
class ExternalProviderAdapter {

    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build()

    private fun validateEndpoint(baseUrl: String): Result<String> {
        val trimmed = baseUrl.trim().trimEnd('/')
        if (trimmed.isBlank()) return Result.failure(IllegalArgumentException("Endpoint URL is not configured."))
        return try {
            val uri = URI(trimmed)
            val scheme = uri.scheme?.lowercase() ?: ""
            val host = uri.host?.lowercase() ?: ""
            if (host.isBlank()) return Result.failure(IllegalArgumentException("Invalid endpoint host."))
            val isLoopback = host == "localhost" || host == "127.0.0.1" || host == "10.0.2.2"
            if (scheme == "https") {
                Result.success(trimmed)
            } else if (scheme == "http" && isLoopback) {
                Result.success(trimmed)
            } else {
                Result.failure(IllegalArgumentException("HTTPS is required for remote endpoints (HTTP allowed only for localhost/127.0.0.1/10.0.2.2)."))
            }
        } catch (e: Exception) {
            Result.failure(IllegalArgumentException("Malformed endpoint URL: ${e.message}"))
        }
    }

    suspend fun testConnectivity(
        baseUrl: String,
        apiKey: String?,
        providerType: String? = null
    ): ProviderTestResult = withContext(Dispatchers.IO) {
        val validated = validateEndpoint(baseUrl).getOrElse {
            return@withContext ProviderTestResult(IntegrationStatus.FAILED, 0L, it.message ?: "Invalid URL")
        }
        val start = System.currentTimeMillis()
        try {
            val ollamaNative = providerType == ProviderType.OLLAMA.name && !validated.endsWith("/v1")
            val probeUrl = if (ollamaNative) "$validated/api/tags" else "$validated/models"
            val reqBuilder = Request.Builder().url(probeUrl).get()
            if (!apiKey.isNullOrBlank()) {
                reqBuilder.addHeader("Authorization", "Bearer $apiKey")
            }
            client.newCall(reqBuilder.build()).execute().use { res ->
                val latency = (System.currentTimeMillis() - start).coerceAtLeast(1L)
                val body = res.body?.string().orEmpty()
                when {
                    res.isSuccessful -> {
                        val count = try {
                            val json = JSONObject(body)
                            json.optJSONArray(if (ollamaNative) "models" else "data")?.length() ?: 0
                        } catch (_: Exception) { 0 }
                        ProviderTestResult(
                            IntegrationStatus.CONNECTED,
                            latency,
                            "Reachable (${res.code}). Discovered $count model(s)."
                        )
                    }
                    res.code == 401 || res.code == 403 ->
                        ProviderTestResult(IntegrationStatus.FAILED, latency, "Authentication rejected (HTTP ${res.code}). Check API key in Guardian Vault.")
                    else ->
                        ProviderTestResult(IntegrationStatus.DEGRADED, latency, "Endpoint returned HTTP ${res.code}.")
                }
            }
        } catch (e: Exception) {
            val latency = (System.currentTimeMillis() - start).coerceAtLeast(1L)
            ProviderTestResult(
                IntegrationStatus.FAILED,
                latency,
                "Unreachable: ${e.localizedMessage ?: e.javaClass.simpleName}"
            )
        }
    }

    suspend fun testInference(
        baseUrl: String,
        modelId: String,
        apiKey: String?,
        prompt: String = "Respond with exactly: ATLAS_OK",
        providerType: String? = null
    ): ProviderTestResult = withContext(Dispatchers.IO) {
        val validated = validateEndpoint(baseUrl).getOrElse {
            return@withContext ProviderTestResult(IntegrationStatus.FAILED, 0L, it.message ?: "Invalid URL")
        }
        if (modelId.isBlank()) {
            return@withContext ProviderTestResult(IntegrationStatus.FAILED, 0L, "Model identifier is required.")
        }
        val ollamaNative = providerType == ProviderType.OLLAMA.name && !validated.endsWith("/v1")
        val payload = JSONObject().apply {
            put("model", modelId)
            put("messages", JSONArray().put(JSONObject().apply {
                put("role", "user")
                put("content", prompt)
            }))
            if (ollamaNative) put("stream", false) else put("max_tokens", 64)
        }
        val start = System.currentTimeMillis()
        try {
            val reqBuilder = Request.Builder()
                .url(if (ollamaNative) "$validated/api/chat" else "$validated/chat/completions")
                .post(payload.toString().toRequestBody("application/json".toMediaType()))
            if (!apiKey.isNullOrBlank()) {
                reqBuilder.addHeader("Authorization", "Bearer $apiKey")
            }
            client.newCall(reqBuilder.build()).execute().use { res ->
                val latency = (System.currentTimeMillis() - start).coerceAtLeast(1L)
                val body = res.body?.string().orEmpty()
                if (!res.isSuccessful) {
                    return@withContext ProviderTestResult(
                        IntegrationStatus.FAILED,
                        latency,
                        "Inference rejected (HTTP ${res.code}). ${body.take(180)}"
                    )
                }
                val content = try {
                    val json = JSONObject(body)
                    if (ollamaNative) json.optJSONObject("message")?.optString("content").orEmpty()
                    else json.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")?.optString("content").orEmpty()
                } catch (_: Exception) { "" }

                if (content.isNotBlank()) {
                    ProviderTestResult(
                        IntegrationStatus.OPERATIONAL,
                        latency,
                        "Inference verified on '$modelId' (${latency}ms).",
                        responsePreview = content.take(200)
                    )
                } else {
                    ProviderTestResult(
                        IntegrationStatus.DEGRADED,
                        latency,
                        "HTTP ${res.code} received but no assistant content returned."
                    )
                }
            }
        } catch (e: Exception) {
            val latency = (System.currentTimeMillis() - start).coerceAtLeast(1L)
            ProviderTestResult(
                IntegrationStatus.FAILED,
                latency,
                "Inference error: ${e.localizedMessage ?: e.javaClass.simpleName}"
            )
        }
    }
}
