package com.example

import com.example.core.ai.ToolDescriptor
import com.example.core.ai.ToolExecutionRequest
import com.example.core.ai.ToolExecutionResult
import com.example.core.ai.ToolRegistry
import com.example.core.ai.ToolRiskLevel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolRegistryTest {

    @Test
    fun discoversRelevantToolsAutomatically() {
        val registry = ToolRegistry()
        val ghTools = registry.discoverTools("check my github repo ci failure", "GITHUB_OPERATIONS")
        assertTrue(ghTools.any { it.id == "github_status" })

        val memTools = registry.discoverTools("yaad rakho save memory preference", "MEMORY_OPERATION")
        assertTrue(memTools.any { it.id == "memory_save" })
        assertTrue(memTools.any { it.id == "memory_search" })
    }

    @Test
    fun blocksSensitiveToolWithoutApprovalAndRunsWhenApproved() = runBlocking {
        val registry = ToolRegistry()
        var executed = false
        registry.bindHandler("workspace_write") {
            executed = true
            Result.success("written ok")
        }

        val blocked = registry.executeSafe(
            ToolExecutionRequest(toolId = "workspace_write", input = "notes/a.md\nhello", approved = false)
        )
        assertTrue(blocked is ToolExecutionResult.ApprovalRequired)
        assertFalse(executed)

        val allowed = registry.executeSafe(
            ToolExecutionRequest(toolId = "workspace_write", input = "notes/a.md\nhello", approved = true)
        )
        assertTrue(allowed is ToolExecutionResult.Success)
        assertEquals("written ok", (allowed as ToolExecutionResult.Success).output)
        assertTrue(executed)
    }

    @Test
    fun disabledToolAndTransientErrorsHandledSafely() = runBlocking {
        val registry = ToolRegistry()
        registry.bindHandler("memory_search") {
            Result.failure(IllegalStateException("503 service temporarily unavailable"))
        }
        val failed = registry.executeSafe(ToolExecutionRequest(toolId = "memory_search", input = "atlas"))
        assertTrue(failed is ToolExecutionResult.Failed)
        assertTrue((failed as ToolExecutionResult.Failed).isTransient)

        registry.setToolEnabled("memory_search", false)
        val disabled = registry.executeSafe(ToolExecutionRequest(toolId = "memory_search", input = "atlas"))
        assertTrue(disabled is ToolExecutionResult.Failed)
        assertFalse((disabled as ToolExecutionResult.Failed).isTransient)
        assertTrue(disabled.error.contains("disabled", ignoreCase = true))
    }

    @Test
    fun supportsCustomToolRegistration() = runBlocking {
        val registry = ToolRegistry(emptyList())
        registry.registerTool(
            ToolDescriptor(
                id = "ping_tool",
                name = "Ping",
                category = "Net",
                description = "Connectivity probe",
                keywords = listOf("ping"),
                intents = listOf("MODEL_DIAGNOSTICS"),
                riskLevel = ToolRiskLevel.SAFE
            )
        ) { Result.success("pong") }

        val discovered = registry.discoverTools("ping server")
        assertEquals(1, discovered.size)
        val res = registry.executeSafe(ToolExecutionRequest("ping_tool", ""))
        assertTrue(res is ToolExecutionResult.Success)
        assertEquals("pong", (res as ToolExecutionResult.Success).output)
    }
}
