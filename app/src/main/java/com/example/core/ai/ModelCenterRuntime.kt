package com.example.core.ai

import com.example.core.model.IntegrationStatus
import com.example.core.model.ProviderConfig
import com.example.core.model.ProviderType
import com.example.core.model.QueenExecutionTrace
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URI
import java.util.concurrent.TimeUnit

data class ModelCenterGenerationResult(
    val text: String,
    val providerId: String,
    val trace: QueenExecutionTrace
)

/** Central routing for OpenAI-compatible endpoints and Ollama's native chat API. */
class ModelCenterRuntime(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()
) {
    companion object {
        fun orderedProviders(
            providers: List<ProviderConfig>,
            modelOverride: String = "AUTO",
            taskHint: String = ""
        ): List<ProviderConfig> {
            val hint = taskHint.lowercase()
            val eligible = providers.filter { provider ->
                provider.enabled && provider.providerType != ProviderType.FIREBASE_AI.name &&
                    provider.status in setOf(
                        IntegrationStatus.CONFIGURED.name,
                        IntegrationStatus.CONNECTED.name,
                        IntegrationStatus.OPERATIONAL.name,
                        IntegrationStatus.DEGRADED.name
                    ) && provider.baseUrl.isNotBlank() && provider.modelId.isNotBlank()
            }.filter { modelOverride == "AUTO" || it.modelId == modelOverride }
            fun capabilityRank(provider: ProviderConfig): Int {
                val capability = provider.capability.lowercase()
                return when {
                    hint.contains("code") || hint.contains("debug") || hint.contains("kotlin") || hint.contains("python") ->
                        if ("cod" in capability || "program" in capability || "developer" in capability) 0 else 1
                    hint.contains("reason") || hint.contains("plan") || hint.contains("analy") ->
                        if ("reason" in capability || "analysis" in capability || "planning" in capability) 0 else 1
                    hint.contains("vision") || hint.contains("image") ->
                        if ("vision" in capability || "image" in capability || "multimodal" in capability) 0 else 1
                    else -> 0
                }
            }
            return eligible.sortedWith(
                compareBy<ProviderConfig> { when { it.defaultProvider -> 0; it.fallbackProvider -> 2; else -> 1 } }
                    .thenBy(::capabilityRank)
                    .thenBy { if (it.lastLatencyMs > 0L) it.lastLatencyMs else Long.MAX_VALUE }
            )
        }
    }

    suspend fun generate(
        prompt: String,
        candidates: List<ProviderConfig>,
        apiKeyFor: (String) -> String?,
        onAttempt: (String) -> Unit = {},
        onFailure: (providerId: String, detail: String, latencyMs: Long) -> Unit = { _, _, _ -> }
    ): Result<ModelCenterGenerationResult> = withContext(Dispatchers.IO) {
        if (prompt.isBlank()) return@withContext Result.failure(IllegalArgumentException("Prompt is empty."))
        if (candidates.isEmpty()) return@withContext Result.failure(IllegalStateException("No configured inference providers are available."))
        val failures = mutableListOf<String>()
        val overallStarted = System.currentTimeMillis()
        candidates.forEachIndexed { index, provider ->
            onAttempt(provider.name)
            val providerStarted = System.currentTimeMillis()
            var lastError: Exception? = null
            var attempt = 0
            while (attempt < 2) {
                attempt++
                try {
                    val base = validateBaseUrl(provider.baseUrl)
                    val ollamaNative = provider.providerType == ProviderType.OLLAMA.name && !base.endsWith("/v1")
                    val endpoint = if (ollamaNative) "$base/api/chat" else "$base/chat/completions"
                    val messages = JSONArray()
                        .put(JSONObject().put("role", "system").put("content", "You are QUEEN AI, the central intelligence of ATLAS CORE. Be accurate and concise. Never claim an action was performed unless it was actually performed."))
                        .put(JSONObject().put("role", "user").put("content", prompt))
                    val payload = if (ollamaNative) {
                        JSONObject().put("model", provider.modelId).put("messages", messages).put("stream", false)
                    } else {
                        JSONObject().put("model", provider.modelId).put("messages", messages)
                            .put("max_tokens", 2048).put("temperature", 0.4)
                    }
                    val request = Request.Builder().url(endpoint)
                        .post(payload.toString().toRequestBody("application/json".toMediaType()))
                        .apply { apiKeyFor(provider.id)?.takeIf { it.isNotBlank() }?.let { header("Authorization", "Bearer $it") } }
                        .build()
                    client.newCall(request).execute().use { response ->
                        if (!response.isSuccessful) {
                            val body = response.body?.string().orEmpty().take(180)
                            throw ProviderHttpException(response.code, "${provider.name} returned HTTP ${response.code}. $body")
                        }
                        val json = JSONObject(response.body?.string().orEmpty())
                        val answer = if (ollamaNative) {
                            json.optJSONObject("message")?.optString("content").orEmpty()
                        } else {
                            json.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")?.optString("content").orEmpty()
                        }
                        if (answer.isBlank()) throw IllegalStateException("${provider.name} returned an empty assistant response.")
                        val fallback = index > 0
                        return@withContext Result.success(
                            ModelCenterGenerationResult(
                                text = answer,
                                providerId = provider.id,
                                trace = QueenExecutionTrace(
                                    intent = "MODEL_CENTER_ROUTING",
                                    complexity = if (prompt.length > 500) "HIGH" else "MEDIUM",
                                    selectedModel = "${provider.name} / ${provider.modelId}",
                                    selectedAgent = "QUEEN AI",
                                    fallbackUsed = fallback,
                                    fallbackReason = if (fallback) "Earlier provider(s) failed: ${failures.joinToString("; ")}" else "",
                                    planSteps = emptyList(),
                                    verificationStatus = "RESPONSE_RECEIVED_UNVERIFIED",
                                    latencyMs = (System.currentTimeMillis() - overallStarted).coerceAtLeast(1L)
                                )
                            )
                        )
                    }
                } catch (error: Exception) {
                    if (error is CancellationException) throw error
                    lastError = error
                    val retryable = when (error) {
                        is ProviderHttpException -> error.statusCode >= 500
                        is IOException -> true
                        else -> false
                    }
                    if (!retryable || attempt >= 2) break
                    delay(250L * attempt)
                }
            }
            val detail = lastError?.localizedMessage ?: "Provider request failed."
            val latency = (System.currentTimeMillis() - providerStarted).coerceAtLeast(1L)
            failures += "${provider.name}: $detail"
            onFailure(provider.id, detail, latency)
        }
        Result.failure(IllegalStateException("All configured model providers failed. ${failures.joinToString(" | ")}"))
    }

    private fun validateBaseUrl(value: String): String {
        val base = value.trim().trimEnd('/')
        val uri = URI(base)
        val scheme = uri.scheme?.lowercase().orEmpty()
        val host = uri.host?.lowercase().orEmpty()
        require(host.isNotBlank()) { "Invalid provider URL host." }
        val loopback = host in setOf("localhost", "127.0.0.1", "10.0.2.2", "::1")
        require(scheme == "https" || (scheme == "http" && loopback)) {
            "Remote model endpoints must use HTTPS. HTTP is allowed only for loopback local inference servers."
        }
        return base
    }

    private class ProviderHttpException(val statusCode: Int, message: String) : IOException(message)
}
