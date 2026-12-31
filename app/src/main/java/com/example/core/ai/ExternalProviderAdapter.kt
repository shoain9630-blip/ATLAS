package com.example.core.ai

import com.example.core.model.IntegrationStatus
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
        apiKey: String?
    ): ProviderTestResult = withContext(Dispatchers.IO) {
        val validated = validateEndpoint(baseUrl).getOrElse {
            return@withContext ProviderTestResult(IntegrationStatus.FAILED, 0L, it.message ?: "Invalid URL")
        }
        val start = System.currentTimeMillis()
        try {
            val reqBuilder = Request.Builder().url(modelsUrl(validated)).get()
            if (!apiKey.isNullOrBlank()) {
                reqBuilder.addHeader("Authorization", "Bearer $apiKey")
            }
            client.newCall(reqBuilder.build()).execute().use { res ->
                val latency = (System.currentTimeMillis() - start).coerceAtLeast(1L)
                val body = res.body?.string().orEmpty()
                when {
                    res.isSuccessful -> {
                        val count = try {
                            JSONObject(body).optJSONArray("data")?.length() ?: 0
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

    private fun chatCompletionsUrl(baseUrl: String): String {
        val clean = baseUrl.trim().trimEnd('/')
        return when {
            clean.endsWith("/chat/completions") -> clean
            clean.endsWith("/v1") -> "$clean/chat/completions"
            else -> "$clean/v1/chat/completions"
        }
    }

    private fun modelsUrl(baseUrl: String): String {
        val clean = baseUrl.trim().trimEnd('/')
        return if (clean.endsWith("/v1")) "$clean/models" else "$clean/v1/models"
    }

    suspend fun testInference(
        baseUrl: String,
        modelId: String,
        apiKey: String?,
        prompt: String = "Respond with exactly: ATLAS_OK"
    ): ProviderTestResult = withContext(Dispatchers.IO) {
        val validated = validateEndpoint(baseUrl).getOrElse {
            return@withContext ProviderTestResult(IntegrationStatus.FAILED, 0L, it.message ?: "Invalid URL")
        }
        if (modelId.isBlank()) {
            return@withContext ProviderTestResult(IntegrationStatus.FAILED, 0L, "Model identifier is required.")
        }
        val payload = JSONObject().apply {
            put("model", modelId)
            put("messages", JSONArray().put(JSONObject().apply {
                put("role", "user")
                put("content", prompt)
            }))
            put("max_tokens", 64)
        }
        val start = System.currentTimeMillis()
        try {
            val reqBuilder = Request.Builder()
                .url(chatCompletionsUrl(validated))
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
                    JSONObject(body)
                        .optJSONArray("choices")
                        ?.optJSONObject(0)
                        ?.optJSONObject("message")
                        ?.optString("content")
                        .orEmpty()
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

    /** Executes one real OpenAI-compatible chat completion request. */
    suspend fun generate(
        baseUrl: String,
        modelId: String,
        apiKey: String?,
        prompt: String,
        maxTokens: Int = 2048
    ): Result<String> = withContext(Dispatchers.IO) {
        val validated = validateEndpoint(baseUrl).getOrElse { return@withContext Result.failure(it) }
        if (modelId.isBlank()) return@withContext Result.failure(IllegalArgumentException("Model identifier is required."))
        if (prompt.isBlank()) return@withContext Result.failure(IllegalArgumentException("Prompt is empty."))
        val payload = JSONObject().apply {
            put("model", modelId)
            put("messages", JSONArray().put(JSONObject().apply {
                put("role", "user")
                put("content", prompt.take(24000))
            }))
            put("max_tokens", maxTokens.coerceIn(64, 8192))
        }
        try {
            val request = Request.Builder()
                .url(chatCompletionsUrl(validated))
                .post(payload.toString().toRequestBody("application/json".toMediaType()))
                .apply { if (!apiKey.isNullOrBlank()) addHeader("Authorization", "Bearer $apiKey") }
                .build()
            client.newCall(request).execute().use { response ->
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    return@withContext Result.failure(IllegalStateException("Provider returned HTTP ${response.code}: ${body.take(180)}"))
                }
                val content = runCatching {
                    val choice = JSONObject(body).optJSONArray("choices")?.optJSONObject(0)
                    choice?.optJSONObject("message")?.optString("content")
                        ?.takeIf { it.isNotBlank() }
                        ?: choice?.optString("text").orEmpty()
                }.getOrDefault("")
                if (content.isBlank()) Result.failure(IllegalStateException("Provider response contained no assistant content."))
                else Result.success(content)
            }
        } catch (e: Exception) {
            Result.failure(IllegalStateException("Inference request failed: ${e.localizedMessage ?: e.javaClass.simpleName}", e))
        }
    }

}
