package com.example.core.ai

import com.example.core.model.ChatMessage
import com.example.core.model.IntegrationStatus
import com.example.core.model.ProviderConfig
import com.example.core.model.ProviderType
import com.example.core.model.QueenExecutionTrace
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

/** Result from a real provider call. A configured endpoint is never reported as operational until inference succeeds. */
data class ModelCenterGenerationResult(
    val text: String,
    val providerId: String,
    val trace: QueenExecutionTrace
)

/**
 * Provider routing for OpenAI-compatible endpoints and Ollama's native chat API.
 * Local open-weight models are supported through a reachable local inference server (Ollama,
 * llama.cpp server, or another OpenAI-compatible runtime); this class does not bundle model weights.
 */
class ModelCenterRuntime(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()
) {
    companion object {
        fun orderedProviders(providers: List<ProviderConfig>, modelOverride: String = "AUTO"): List<ProviderConfig> {
            val eligible = providers.filter { provider ->
                provider.enabled && provider.providerType != ProviderType.FIREBASE_AI.name &&
                    provider.status in setOf(
                        IntegrationStatus.CONFIGURED.name,
                        IntegrationStatus.CONNECTED.name,
                        IntegrationStatus.OPERATIONAL.name,
                        IntegrationStatus.DEGRADED.name
                    ) && provider.baseUrl.isNotBlank() && provider.modelId.isNotBlank()
            }.filter { modelOverride == "AUTO" || it.modelId == modelOverride }
            return eligible.sortedWith(
                compareBy<ProviderConfig> {
                    when {
                        it.defaultProvider -> 0
                        it.fallbackProvider -> 2
                        else -> 1
                    }
                }.thenBy { if (it.lastLatencyMs > 0L) it.lastLatencyMs else Long.MAX_VALUE }
            )
        }
    }

    suspend fun generate(
        prompt: String,
        candidates: List<ProviderConfig>,
        apiKeyFor: (String) -> String?,
        onAttempt: (String) -> Unit = {}
    ): Result<ModelCenterGenerationResult> = withContext(Dispatchers.IO) {
        if (prompt.isBlank()) return@withContext Result.failure(IllegalArgumentException("Prompt is empty."))
        if (candidates.isEmpty()) return@withContext Result.failure(IllegalStateException("No configured inference providers are available."))
        val failures = mutableListOf<String>()
        val started = System.currentTimeMillis()
        candidates.forEachIndexed { index, provider ->
            onAttempt(provider.name)
            try {
                val base = validateBaseUrl(provider.baseUrl)
                val ollamaNative = provider.providerType == ProviderType.OLLAMA.name && !base.endsWith("/v1")
                val endpoint = if (ollamaNative) "$base/api/chat" else "$base/chat/completions"
                val messages = JSONArray()
                messages.put(JSONObject().put("role", "system").put("content", "You are QUEEN AI, the central intelligence of ATLAS CORE. Be accurate and concise. Never claim an action was performed unless it was actually performed."))
                // The caller supplies compact conversation history followed by the current prompt.
                messages.put(JSONObject().put("role", "user").put("content", prompt))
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
                    if (!response.isSuccessful) throw IllegalStateException("${provider.name} returned HTTP ${response.code}.")
                    val body = response.body?.string().orEmpty()
                    val json = JSONObject(body)
                    val text = if (ollamaNative) {
                        json.optJSONObject("message")?.optString("content").orEmpty()
                    } else {
                        json.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")?.optString("content").orEmpty()
                    }
                    if (text.isBlank()) throw IllegalStateException("${provider.name} returned an empty assistant response.")
                    val latency = (System.currentTimeMillis() - started).coerceAtLeast(1L)
                    val fallback = index > 0
                    return@withContext Result.success(
                        ModelCenterGenerationResult(
                            text = text,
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
                                latencyMs = latency
                            )
                        )
                    )
                }
            } catch (error: Exception) {
                failures += "${provider.name}: ${error.localizedMessage ?: error.javaClass.simpleName}"
            }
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
}
