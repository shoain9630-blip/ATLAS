package com.example

import com.example.core.ai.ModelCenterRuntime
import com.example.core.model.IntegrationStatus
import com.example.core.model.ProviderConfig
import org.junit.Assert.*
import org.junit.Test

class ModelCenterRuntimeTest {
    @Test fun orderedProvidersPrioritizesModelOverrideThenPrimaryThenFallback() {
        val primary = ProviderConfig(id = "primary", name = "Primary", baseUrl = "http://localhost:11434/v1", modelId = "qwen-small", defaultProvider = true)
        val fallback = ProviderConfig(id = "fallback", name = "Fallback", baseUrl = "https://example.test/v1", modelId = "gpt-small", fallbackProvider = true)
        val preferred = ProviderConfig(id = "preferred", name = "Preferred", baseUrl = "https://example.test/v1", modelId = "custom-model", status = IntegrationStatus.OPERATIONAL.name)
        val disabled = ProviderConfig(id = "disabled", name = "Disabled", baseUrl = "https://example.test/v1", modelId = "x", enabled = false)
        val ordered = ModelCenterRuntime.orderedProviders(listOf(primary, fallback, preferred, disabled), "custom-model")
        assertEquals(listOf("preferred", "primary", "fallback"), ordered.map { it.id })
    }
}
