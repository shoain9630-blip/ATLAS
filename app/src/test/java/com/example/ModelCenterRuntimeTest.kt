package com.example

import com.example.core.ai.ModelCenterRuntime
import com.example.core.ai.ModelCapabilityBenchmark
import com.example.core.model.IntegrationStatus
import com.example.core.model.ProviderConfig
import com.example.core.model.ProviderType
import org.junit.Assert.assertEquals
import org.junit.Test

class ModelCenterRuntimeTest {
    private fun provider(id: String, primary: Boolean = false, fallback: Boolean = false, latency: Long = 0L) =
        ProviderConfig(
            id = id, name = id, providerType = ProviderType.OPENAI_COMPAT.name,
            baseUrl = "https://models.example.com/v1", modelId = "open-weight-model",
            status = IntegrationStatus.CONFIGURED.name, defaultProvider = primary,
            fallbackProvider = fallback, lastLatencyMs = latency
        )

    @Test fun primaryIsTriedBeforeFallbackAndOrdinaryProviders() {
        val ordered = ModelCenterRuntime.orderedProviders(
            listOf(provider("fallback", fallback = true), provider("normal", latency = 20), provider("primary", primary = true))
        )
        assertEquals(listOf("primary", "normal", "fallback"), ordered.map { it.id })
    }

    @Test fun disabledAndUnconfiguredProvidersAreExcluded() {
        val disabled = provider("disabled").copy(enabled = false)
        val unconfigured = provider("unconfigured").copy(status = IntegrationStatus.NOT_CONFIGURED.name)
        assertEquals(listOf("ready"), ModelCenterRuntime.orderedProviders(listOf(disabled, unconfigured, provider("ready"))).map { it.id })
    }

    @Test fun explicitModelOverrideFiltersOtherModels() {
        val other = provider("other").copy(modelId = "different-model")
        assertEquals(listOf("target"), ModelCenterRuntime.orderedProviders(listOf(other, provider("target")), "open-weight-model").map { it.id })
    }

    @Test fun capabilityMatchWinsWithinSameRoutingPriority() {
        val fastGeneral = provider("general", latency = 5L).copy(capability = "General")
        val slowerCode = provider("code", latency = 50L).copy(capability = "Coding & Reasoning")
        val ordered = ModelCenterRuntime.orderedProviders(listOf(fastGeneral, slowerCode), taskHint = "Debug Kotlin code")
        assertEquals(listOf("code", "general"), ordered.map { it.id })
    }

    @Test fun capabilityBenchmarkScoreReflectsPassedTaskChecks() {
        assertEquals(100, ModelCapabilityBenchmark.score(setOf("reasoning", "coding", "instruction")))
        assertEquals(66, ModelCapabilityBenchmark.score(setOf("reasoning", "coding")))
        assertEquals(0, ModelCapabilityBenchmark.score(emptySet()))
    }
}
