package com.example

import com.example.core.execution.AgentCouncilRuntime
import com.example.core.execution.AtlasExecutionRuntime
import com.example.core.execution.AgentTask
import com.example.core.execution.AgentTaskResult
import com.example.core.execution.AuthorizationDecision
import com.example.core.execution.AtlasTool
import com.example.core.execution.MissionLifecycleState
import com.example.core.execution.MissionSnapshot
import com.example.core.execution.MissionStateMachine
import com.example.core.execution.MissionStepSnapshot
import com.example.core.execution.MissionStepState
import com.example.core.execution.ToolAuthorizationPolicy
import com.example.core.execution.ToolDescriptor
import com.example.core.execution.ToolExecutionContext
import com.example.core.execution.ToolExecutionEngine
import com.example.core.execution.ToolExecutionStatus
import com.example.core.execution.ToolRegistry
import com.example.core.execution.ToolResult
import com.example.core.execution.toFirestoreMissionStatus
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MissionExecutionCoreTest {

    private class EchoTool : AtlasTool {
        override val descriptor = ToolDescriptor(
            id = "workspace.echo",
            name = "Workspace Echo",
            description = "Returns a supplied message.",
            permission = "workspace.read"
        )

        override suspend fun execute(context: ToolExecutionContext) =
            ToolResult(success = true, output = context.parameters["message"].orEmpty())
    }

    @Test
    fun toolRegistryRejectsDuplicateIdsAndSupportsLookup() {
        val registry = ToolRegistry()
        val tool = EchoTool()

        assertTrue(registry.register(tool))
        assertFalse(registry.register(EchoTool()))
        assertEquals(tool, registry.find("workspace.echo"))
        assertTrue(registry.unregister("workspace.echo"))
        assertFalse(registry.contains("workspace.echo"))
    }

    @Test
    fun sharedExecutionRuntimeIsUsedByQueenAndViewModelFacingRegistry() = runBlocking {
        val runtime = AtlasExecutionRuntime(maxParallelAgents = 2)
        val queen = com.example.core.ai.QueenOrchestrator(runtime)
        val tool = EchoTool()

        assertTrue(queen.registerTool(tool))
        assertEquals(listOf("workspace.echo"), runtime.registeredTools().map { it.id })
        val result = runtime.executeTool(
            "workspace.echo",
            ToolExecutionContext("mission-1", "user-1", "/workspace", mapOf("message" to "shared"))
        )
        assertEquals(ToolExecutionStatus.SUCCEEDED, result.status)
        assertEquals("shared", result.output)
    }

    @Test
    fun toolExecutionRequiresApprovalWhenPolicyRequestsIt() = runBlocking {
        val registry = ToolRegistry().apply { register(EchoTool()) }
        val engine = ToolExecutionEngine(
            registry,
            ToolAuthorizationPolicy { _, _ -> AuthorizationDecision.REQUIRE_APPROVAL }
        )
        val context = ToolExecutionContext("mission-1", "user-1", "/workspace", mapOf("message" to "ready"))

        val blocked = engine.execute("workspace.echo", context)
        assertEquals(ToolExecutionStatus.APPROVAL_REQUIRED, blocked.status)

        val approved = engine.execute("workspace.echo", context, approvalGranted = true)
        assertEquals(ToolExecutionStatus.SUCCEEDED, approved.status)
        assertEquals("ready", approved.output)
    }

    @Test
    fun deniedToolNeverRuns() = runBlocking {
        val registry = ToolRegistry().apply { register(EchoTool()) }
        val engine = ToolExecutionEngine(
            registry,
            ToolAuthorizationPolicy { _, _ -> AuthorizationDecision.DENY }
        )
        val result = engine.execute(
            "workspace.echo",
            ToolExecutionContext("mission-1", "user-1", "/workspace")
        )
        assertEquals(ToolExecutionStatus.DENIED, result.status)
    }

    @Test
    fun missionStateMachineAllowsValidAndRejectsInvalidTransitions() {
        val initial = MissionSnapshot(
            id = "mission-1",
            title = "Test mission",
            steps = listOf(MissionStepSnapshot("step-1", "Inspect repository")),
            createdAtMs = 10L
        )
        val planning = MissionStateMachine.transition(initial, MissionLifecycleState.PLANNING, 11L)
        val ready = MissionStateMachine.transition(planning, MissionLifecycleState.READY, 12L)
        val running = MissionStateMachine.transition(ready, MissionLifecycleState.RUNNING, 13L)

        assertEquals(MissionLifecycleState.RUNNING, running.state)
        try {
            MissionStateMachine.transition(running, MissionLifecycleState.QUEUED, 14L)
            throw AssertionError("Expected invalid transition to fail.")
        } catch (_: IllegalArgumentException) {
            // Expected: a running mission cannot jump back to queued.
        }
    }

    @Test
    fun missionStepProgressUpdatesAndCanRetryFailedStep() {
        val initial = MissionSnapshot(
            id = "mission-2",
            title = "Two steps",
            steps = listOf(
                MissionStepSnapshot("one", "First"),
                MissionStepSnapshot("two", "Second")
            ),
            createdAtMs = 1L
        )
        val started = MissionStateMachine.updateStep(initial, "one", MissionStepState.RUNNING, 2L)
        val failed = MissionStateMachine.updateStep(started, "one", MissionStepState.FAILED, 3L, "temporary error")
        assertEquals(50, failed.progressPercent)

        val retry = MissionStateMachine.updateStep(failed, "one", MissionStepState.PENDING, 4L)
        val running = MissionStateMachine.updateStep(retry, "one", MissionStepState.RUNNING, 5L)
        val complete = MissionStateMachine.updateStep(running, "one", MissionStepState.SUCCEEDED, 6L)

        assertEquals(50, complete.progressPercent)
        assertEquals("", complete.steps.first().error)
    }

    @Test
    fun missionLifecycleMapsToStableFirestoreStatuses() {
        assertEquals("QUEUED", MissionLifecycleState.QUEUED.toFirestoreMissionStatus())
        assertEquals("ACTIVE", MissionLifecycleState.PLANNING.toFirestoreMissionStatus())
        assertEquals("ACTIVE", MissionLifecycleState.WAITING_APPROVAL.toFirestoreMissionStatus())
        assertEquals("PAUSED", MissionLifecycleState.PAUSED.toFirestoreMissionStatus())
        assertEquals("COMPLETED", MissionLifecycleState.SUCCEEDED.toFirestoreMissionStatus())
        assertEquals("FAILED", MissionLifecycleState.FAILED.toFirestoreMissionStatus())
        assertEquals("CANCELLED", MissionLifecycleState.CANCELLED.toFirestoreMissionStatus())
    }

    @Test
    fun agentCouncilReturnsResultsInInputOrderAndCapturesWorkerFailures() = runBlocking {
        val runtime = AgentCouncilRuntime(maxParallelAgents = 2)
        val tasks = listOf(
            AgentTask("a", "research", "Find evidence"),
            AgentTask("b", "coder", "Implement module")
        )
        val results = runtime.executeParallel(tasks) { task ->
            if (task.id == "b") error("worker unavailable")
            AgentTaskResult(task.id, task.agentId, true, output = "done")
        }

        assertEquals(listOf("a", "b"), results.map { it.taskId })
        assertTrue(results.first().success)
        assertFalse(results.last().success)
        assertEquals("worker unavailable", results.last().error)
    }
}
