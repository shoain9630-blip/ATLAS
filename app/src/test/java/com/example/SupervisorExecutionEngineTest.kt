package com.example

import com.example.core.ai.SupervisorExecutionEngine
import com.example.core.ai.SupervisorTaskStatus
import com.example.core.ai.ToolRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class SupervisorExecutionEngineTest {

    @Test
    fun plansAndExecutesSafeMultiStepTaskWithTransientRetryRecovery(): Unit = runBlocking {
        val registry = ToolRegistry()
        var attempts = 0
        registry.bindHandler("memory_search") {
            attempts++
            if (attempts == 1) Result.failure(IllegalStateException("429 rate limit exceeded"))
            else Result.success("Found 2 relevant memories")
        }
        registry.bindHandler("system_diagnostics") {
            Result.success("All core checks healthy")
        }
        registry.bindHandler("workspace_list") {
            Result.success("/workspace/README.md")
        }

        val snapshot = File.createTempFile("atlas_sup_", ".dat").apply { deleteOnExit() }
        val engine = SupervisorExecutionEngine(registry, snapshotFile = snapshot, baseRetryDelayMs = 1L)
        val task = engine.submitAndRun(
            goal = "Run system security audit",
            availableAgentNames = listOf("QUEEN AI", "Security Agent", "Memory Agent")
        )

        assertEquals(SupervisorTaskStatus.COMPLETED, task.status)
        assertEquals("Security Agent", task.primaryAgent)
        assertTrue(task.retryCount >= 1)
        assertEquals(100, task.progressPercent)
        assertTrue(engine.logs.value.any { it.tag == "RETRY" })

        // Verify restart restoration reads persisted tasks & logs
        val restoredEngine = SupervisorExecutionEngine(registry, snapshotFile = snapshot, baseRetryDelayMs = 1L)
        assertTrue(restoredEngine.tasks.value.any { it.id == task.id && it.status == SupervisorTaskStatus.COMPLETED })
        assertTrue(restoredEngine.logs.value.isNotEmpty())
        snapshot.delete()
        return@runBlocking
    }

    @Test
    fun pausesForPermissionApprovalThenResumesOrFailsOnDeny() = runBlocking {
        val registry = ToolRegistry()
        var writes = 0
        registry.bindHandler("memory_search") { Result.success("ok") }
        registry.bindHandler("workspace_write") {
            writes++
            Result.success("saved")
        }
        registry.bindHandler("workspace_read") { Result.success("# README") }
        registry.bindHandler("terminal_command") { Result.success("ls ok") }
        registry.bindHandler("workspace_list") { Result.success("/workspace/README.md") }

        val engine = SupervisorExecutionEngine(registry, baseRetryDelayMs = 1L)
        val paused = engine.submitAndRun("ek nayi file banao workspace mein")

        assertEquals(SupervisorTaskStatus.AWAITING_APPROVAL, paused.status)
        assertTrue(engine.pendingApprovals.value.isNotEmpty())
        val firstApproval = engine.pendingApprovals.value.first()
        assertEquals(0, writes)

        // Approve the pending request(s) until completed
        var current = engine.approveToolRequest(firstApproval.id)
        while (current?.status == SupervisorTaskStatus.AWAITING_APPROVAL && engine.pendingApprovals.value.isNotEmpty()) {
            current = engine.approveToolRequest(engine.pendingApprovals.value.first().id)
        }
        assertNotNull(current)
        assertEquals(SupervisorTaskStatus.COMPLETED, current!!.status)
        assertTrue(writes >= 1)

        // Deny flow
        val second = engine.submitAndRun("file banao test script")
        assertEquals(SupervisorTaskStatus.AWAITING_APPROVAL, second.status)
        val denyReq = engine.pendingApprovals.value.first()
        val deniedTask = engine.denyToolRequest(denyReq.id)
        assertNotNull(deniedTask)
        assertEquals(SupervisorTaskStatus.FAILED, deniedTask!!.status)
        assertTrue(deniedTask.summary.contains("denied", ignoreCase = true))
    }

    @Test
    fun nonRecoverableFailureStopsAndSupportsManualRetryAndCancel() = runBlocking {
        val registry = ToolRegistry()
        var failHard = true
        registry.bindHandler("memory_search") { Result.success("ctx") }
        registry.bindHandler("system_diagnostics") { Result.success("diag ok") }
        registry.bindHandler("terminal_command") { Result.success("ok") }
        registry.bindHandler("github_status") {
            if (failHard) Result.failure(IllegalArgumentException("401 unauthorized token"))
            else Result.success("GitHub connected")
        }

        val engine = SupervisorExecutionEngine(registry, baseRetryDelayMs = 1L)
        val failed = engine.submitAndRun("check github repo status")
        assertEquals(SupervisorTaskStatus.FAILED, failed.status)
        assertEquals(0, failed.retryCount)

        // Fix root cause and retry manually
        failHard = false
        val recovered = engine.retryTask(failed.id, autoApproveTools = true)
        assertNotNull(recovered)
        assertEquals(SupervisorTaskStatus.COMPLETED, recovered!!.status)

        // Cancel flow
        engine.cancelTask(recovered.id)
        val cancelled = engine.tasks.value.first { it.id == recovered.id }
        assertEquals(SupervisorTaskStatus.CANCELLED, cancelled.status)
        engine.clearCompleted()
        assertFalse(engine.tasks.value.any { it.id == recovered.id })
    }
}
