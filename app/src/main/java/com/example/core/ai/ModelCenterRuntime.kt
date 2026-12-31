package com.example.core.ai

import com.example.core.model.IntegrationStatus
import com.example.core.model.ProviderConfig
import com.example.core.model.QueenExecutionTrace

/** Result of a real provider inference request; no provider is marked operational before content returns. */
data class ModelCenterResult(
    val text: String,
    val providerId: String,
    val trace: QueenExecutionTrace
)

class ModelCenterRuntime(private val adapter: ExternalProviderAdapter = ExternalProviderAdapter()) {
    suspend fun generate(
        prompt: String,
        candidates: List<ProviderConfig>,
        apiKeyFor: (String) -> String?,
        onAttempt: (String) -> Unit = {}
    ): Result<ModelCenterResult> {
        if (prompt.isBlank()) return Result.failure(IllegalArgumentException("Prompt is empty."))
        val ordered = candidates.filter { it.enabled && it.baseUrl.isNotBlank() && it.modelId.isNotBlank() }
        if (ordered.isEmpty()) return Result.failure(IllegalStateException("No enabled provider has a valid URL and model ID."))
        val failures = mutableListOf<String>()
        ordered.forEachIndexed { index, provider ->
            onAttempt(provider.name.ifBlank { provider.providerType })
            val started = System.currentTimeMillis()
            val generated = adapter.generate(provider.baseUrl, provider.modelId, apiKeyFor(provider.id), prompt)
            val latency = (System.currentTimeMillis() - started).coerceAtLeast(1L)
            if (generated.isSuccess) {
                val responseText = generated.getOrThrow()
                return Result.success(ModelCenterResult(
                    text = responseText,
                    providerId = provider.id,
                    trace = QueenExecutionTrace(
                        intent = "MODEL_CENTER_INFERENCE",
                        complexity = "MEDIUM",
                        selectedModel = provider.modelId,
                        selectedAgent = "Model Center",
                        fallbackUsed = index > 0,
                        fallbackReason = failures.joinToString("; "),
                        planSteps = listOf("Selected ${provider.name.ifBlank { provider.providerType}}", "Received non-empty model response"),
                        verificationStatus = "INFERENCE_RESPONSE_RECEIVED",
                        latencyMs = latency
                    )
                ))
            }
            failures += "${provider.name.ifBlank { provider.providerType}}: ${generated.exceptionOrNull()?.message ?: "inference failed"}"
        }
        return Result.failure(IllegalStateException("All configured providers failed: ${failures.joinToString(" | ").take(1200)}"))
    }

    companion object {
        fun orderedProviders(providers: List<ProviderConfig>, modelOverride: String): List<ProviderConfig> {
            val cleanOverride = modelOverride.trim().takeIf { it.isNotBlank() && it != "AUTO" }
            return providers.asSequence()
                .filter { it.enabled && it.baseUrl.isNotBlank() && it.modelId.isNotBlank() }
                .sortedWith(
                    compareByDescending<ProviderConfig> { cleanOverride != null && (it.modelId.equals(cleanOverride, true) || it.id.equals(cleanOverride, true)) }
                        .thenByDescending { it.defaultProvider }
                        .thenBy { it.fallbackProvider }
                        .thenByDescending { it.status == IntegrationStatus.OPERATIONAL.name }
                        .thenBy { if (it.lastLatencyMs > 0L) it.lastLatencyMs else Long.MAX_VALUE }
                )
                .toList()
        }
    }
}
