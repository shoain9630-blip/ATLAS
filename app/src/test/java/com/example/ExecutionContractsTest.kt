package com.example

import com.example.core.ai.QueenOrchestrator
import com.example.core.execution.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ExecutionContractsTest {
    @Test fun registeredToolRequiresPermissionAndExplicitApproval() = runBlocking {
        val queen = QueenOrchestrator()
        queen.registerTool(object : AtlasTool {
            override val descriptor = ToolDescriptor("dangerous.test", "Test tool", "Requires approval", "test.execute")
            override suspend fun execute(context: ToolExecutionContext) = ToolResult(true, "ran")
        })
        val denied = queen.executeRegisteredTool("dangerous.test", ToolExecutionContext(userId = "u", parameters = mapOf("approval_required" to "true")))
        assertEquals(ToolExecutionStatus.PERMISSION_DENIED, denied.status)
        val approval = queen.executeRegisteredTool("dangerous.test", ToolExecutionContext(userId = "u", permissions = setOf("test.execute"), parameters = mapOf("approval_required" to "true")))
        assertEquals(ToolExecutionStatus.REQUIRES_APPROVAL, approval.status)
        val success = queen.executeRegisteredTool("dangerous.test", ToolExecutionContext(userId = "u", permissions = setOf("test.execute"), parameters = mapOf("approval_required" to "true")), approvalGranted = true)
        assertEquals(ToolExecutionStatus.SUCCEEDED, success.status)
    }

    @Test fun missionStateMachineTracksProgressAndRejectsInvalidTransitions() {
        val start = MissionSnapshot("m1", "Build", MissionLifecycleState.QUEUED, listOf(MissionStepSnapshot("s1", "One"), MissionStepSnapshot("s2", "Two")), 1L, 1L)
        val running = MissionStateMachine.transition(start, MissionLifecycleState.RUNNING, 2L)
        val half = MissionStateMachine.updateStep(running, "s1", MissionStepState.COMPLETED, 3L)
        assertEquals(50, half.progressPercent)
        val done = MissionStateMachine.updateStep(half, "s2", MissionStepState.COMPLETED, 4L)
        assertEquals(MissionLifecycleState.COMPLETED, done.state)
        assertEquals(100, done.progressPercent)
        assertThrows(IllegalArgumentException::class.java) { MissionStateMachine.transition(done, MissionLifecycleState.RUNNING, 5L) }
    }
}
