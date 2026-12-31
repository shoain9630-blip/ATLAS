package com.example

import com.example.core.tools.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files

class ToolWorkflowEngineTest {
    private class Audit : ToolAuditSink {
        override suspend fun record(event: String, executionId: String, toolId: String, detail: String) = Unit
    }

    @Test fun workflowRunsDependenciesAndRetriesFailedStep() = runBlocking {
        val root = Files.createTempDirectory("atlas-workflow").toFile()
        val registry = ToolRegistry()
        var attempts = 0
        assertTrue(registry.register(
            ToolDefinition("test.read", "Read", "Test read", "test", ToolRisk.READ_ONLY, setOf("value")),
            ToolExecutor { _, args ->
                if (args.getValue("value") == "retry" && attempts++ == 0) Result.failure(IllegalStateException("temporary"))
                else Result.success("ok")
            }
        ).isSuccess)
        val engine = ToolExecutionEngine(registry, RiskBasedToolPermissionPolicy(), ToolApprovalStore { _, _, _, _ -> false }, Audit())
        val steps = listOf(
            ToolWorkflowStep("one", "First", ToolRequest("test.read", mapOf("value" to "retry"), "user"), maxAttempts = 2),
            ToolWorkflowStep("two", "Second", ToolRequest("test.read", mapOf("value" to "next"), "user"), listOf("one"))
        )
        val result = ToolWorkflowEngine(engine).execute(ToolExecutionContext("user", root), steps)
        assertTrue(result.success)
        assertEquals(2, result.steps.first().attempts)
        assertEquals(1, result.steps.last().attempts)
        root.deleteRecursively()
        Unit
    }

    @Test fun failedDependencyBlocksDownstreamAndCycleIsReported() = runBlocking {
        val root = Files.createTempDirectory("atlas-workflow-fail").toFile()
        val registry = ToolRegistry()
        registry.register(
            ToolDefinition("test.fail", "Fail", "Always fail", "test", ToolRisk.READ_ONLY, setOf("value")),
            ToolExecutor { _, _ -> Result.failure(IllegalStateException("failed")) }
        )
        val engine = ToolExecutionEngine(registry, RiskBasedToolPermissionPolicy(), ToolApprovalStore { _, _, _, _ -> false }, Audit())
        val failed = ToolWorkflowEngine(engine).execute(ToolExecutionContext("user", root), listOf(
            ToolWorkflowStep("a", "A", ToolRequest("test.fail", mapOf("value" to "x"), "user")),
            ToolWorkflowStep("b", "B", ToolRequest("test.fail", mapOf("value" to "y"), "user"), listOf("a"))
        ))
        assertFalse(failed.success)
        assertTrue(failed.steps.last().error.contains("Blocked"))
        val cycle = ToolWorkflowEngine(engine).execute(ToolExecutionContext("user", root), listOf(
            ToolWorkflowStep("a", "A", ToolRequest("test.fail", mapOf("value" to "x"), "user"), listOf("b")),
            ToolWorkflowStep("b", "B", ToolRequest("test.fail", mapOf("value" to "y"), "user"), listOf("a"))
        ))
        assertTrue(cycle.steps.all { it.error.contains("cycle") })
        root.deleteRecursively()
        Unit
    }

    @Test fun fingerprintIsStableAndOrderIndependent() {
        val first = ToolRequestFingerprint.of(mapOf("a" to "1", "b" to "2"))
        val second = ToolRequestFingerprint.of(mapOf("b" to "2", "a" to "1"))
        assertEquals(first, second)
        assertEquals(64, first.length)
        assertNotEquals(first, ToolRequestFingerprint.of(mapOf("a" to "12", "b" to "")))
    }
}