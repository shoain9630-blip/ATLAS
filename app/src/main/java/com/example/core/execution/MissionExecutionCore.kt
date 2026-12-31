package com.example.core.execution

import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/**
 * Platform-neutral execution contracts for ATLAS CORE.
 *
 * Android, Electron and future workers can implement AtlasTool and AgentWorker
 * without coupling QUEEN to a particular UI or external provider.
 */
data class ToolDescriptor(
    val id: String,
    val name: String,
    val description: String,
    val permission: String,
    val requiresApproval: Boolean = false,
    val destructive: Boolean = false
)

data class ToolExecutionContext(
    val missionId: String,
    val userId: String,
    val workspaceRoot: String,
    val parameters: Map<String, String> = emptyMap()
)

data class ToolResult(
    val success: Boolean,
    val output: String = "",
    val error: String = ""
)

interface AtlasTool {
    val descriptor: ToolDescriptor
    suspend fun execute(context: ToolExecutionContext): ToolResult
}

class ToolRegistry {
    private val tools = ConcurrentHashMap<String, AtlasTool>()

    fun register(tool: AtlasTool): Boolean {
        require(tool.descriptor.id.isNotBlank()) { "Tool id must not be blank." }
        require(tool.descriptor.name.isNotBlank()) { "Tool name must not be blank." }
        return tools.putIfAbsent(tool.descriptor.id, tool) == null
    }

    fun unregister(toolId: String): Boolean = tools.remove(toolId) != null

    fun find(toolId: String): AtlasTool? = tools[toolId]

    fun descriptors(): List<ToolDescriptor> =
        tools.values.map { it.descriptor }.sortedBy { it.id }

    fun contains(toolId: String): Boolean = tools.containsKey(toolId)
}

enum class AuthorizationDecision {
    ALLOW,
    REQUIRE_APPROVAL,
    DENY
}

fun interface ToolAuthorizationPolicy {
    suspend fun authorize(tool: ToolDescriptor, context: ToolExecutionContext): AuthorizationDecision
}

enum class ToolExecutionStatus {
    SUCCEEDED,
    FAILED,
    NOT_FOUND,
    DENIED,
    APPROVAL_REQUIRED
}

data class ToolExecutionOutcome(
    val toolId: String,
    val status: ToolExecutionStatus,
    val output: String = "",
    val error: String = ""
)

class ToolExecutionEngine(
    private val registry: ToolRegistry,
    private val authorization: ToolAuthorizationPolicy
) {
    suspend fun execute(
        toolId: String,
        context: ToolExecutionContext,
        approvalGranted: Boolean = false
    ): ToolExecutionOutcome {
        val tool = registry.find(toolId)
            ?: return ToolExecutionOutcome(toolId, ToolExecutionStatus.NOT_FOUND, error = "Tool is not registered.")

        val decision = authorization.authorize(tool.descriptor, context)
        if (decision == AuthorizationDecision.DENY) {
            return ToolExecutionOutcome(toolId, ToolExecutionStatus.DENIED, error = "Permission denied.")
        }
        if ((tool.descriptor.requiresApproval || decision == AuthorizationDecision.REQUIRE_APPROVAL) && !approvalGranted) {
            return ToolExecutionOutcome(
                toolId,
                ToolExecutionStatus.APPROVAL_REQUIRED,
                error = "User approval is required before this tool can run."
            )
        }
        return runTool(tool, context)
    }

    private suspend fun runTool(tool: AtlasTool, context: ToolExecutionContext): ToolExecutionOutcome {
        return try {
            val result = tool.execute(context)
            if (result.success) {
                ToolExecutionOutcome(tool.descriptor.id, ToolExecutionStatus.SUCCEEDED, output = result.output)
            } else {
                ToolExecutionOutcome(tool.descriptor.id, ToolExecutionStatus.FAILED, output = result.output, error = result.error)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            ToolExecutionOutcome(
                tool.descriptor.id,
                ToolExecutionStatus.FAILED,
                error = error.message ?: error::class.java.simpleName
            )
        }
    }
}


/** Shared execution runtime used by QUEEN and Android presentation layers. */
class AtlasExecutionRuntime(
    maxParallelAgents: Int = 3,
    authorizationPolicy: ToolAuthorizationPolicy = ToolAuthorizationPolicy { tool, context ->
        if (tool.requiresApproval || context.parameters["approval_required"] == "true") {
            AuthorizationDecision.REQUIRE_APPROVAL
        } else {
            AuthorizationDecision.ALLOW
        }
    }
) {
    private val registry = ToolRegistry()
    private val toolEngine = ToolExecutionEngine(registry, authorizationPolicy)
    private val agentRuntime = AgentCouncilRuntime(maxParallelAgents)
    val councilEngine = AgentCouncilEngine(maxParallelAgents)

    fun registerTool(tool: AtlasTool): Boolean = registry.register(tool)
    fun registeredTools(): List<ToolDescriptor> = registry.descriptors()

    suspend fun executeTool(
        toolId: String,
        context: ToolExecutionContext,
        approvalGranted: Boolean = false
    ): ToolExecutionOutcome = toolEngine.execute(toolId, context, approvalGranted)

    suspend fun executeAgentTasks(
        tasks: List<AgentTask>,
        worker: AgentWorker
    ): List<AgentTaskResult> = agentRuntime.executeParallel(tasks, worker)

    suspend fun executeCouncilMission(
        tasks: List<CouncilMissionTask>,
        worker: CouncilTaskWorker,
        verifier: CouncilResultVerifier
    ): List<CouncilTaskOutcome> = councilEngine.execute(tasks, worker, verifier)
}

enum class MissionLifecycleState {
    QUEUED,
    PLANNING,
    READY,
    RUNNING,
    WAITING_APPROVAL,
    VERIFYING,
    PAUSED,
    SUCCEEDED,
    FAILED,
    CANCELLED
}

enum class MissionStepState {
    PENDING,
    RUNNING,
    SUCCEEDED,
    FAILED,
    SKIPPED
}

data class MissionStepSnapshot(
    val id: String,
    val title: String,
    val state: MissionStepState = MissionStepState.PENDING,
    val error: String = ""
)

data class MissionSnapshot(
    val id: String,
    val title: String,
    val state: MissionLifecycleState = MissionLifecycleState.QUEUED,
    val steps: List<MissionStepSnapshot> = emptyList(),
    val createdAtMs: Long,
    val updatedAtMs: Long = createdAtMs,
    val error: String = ""
) {
    val progressPercent: Int
        get() {
            if (steps.isEmpty()) return if (state == MissionLifecycleState.SUCCEEDED) 100 else 0
            val finished = steps.count {
                it.state == MissionStepState.SUCCEEDED ||
                    it.state == MissionStepState.FAILED ||
                    it.state == MissionStepState.SKIPPED
            }
            return (finished * 100 / steps.size).coerceIn(0, 100)
        }
}

object MissionStateMachine {
    private val allowedTransitions = mapOf(
        MissionLifecycleState.QUEUED to setOf(
            MissionLifecycleState.PLANNING, MissionLifecycleState.CANCELLED, MissionLifecycleState.PAUSED
        ),
        MissionLifecycleState.PLANNING to setOf(
            MissionLifecycleState.READY, MissionLifecycleState.FAILED, MissionLifecycleState.CANCELLED
        ),
        MissionLifecycleState.READY to setOf(
            MissionLifecycleState.RUNNING, MissionLifecycleState.WAITING_APPROVAL,
            MissionLifecycleState.CANCELLED, MissionLifecycleState.PAUSED
        ),
        MissionLifecycleState.RUNNING to setOf(
            MissionLifecycleState.WAITING_APPROVAL, MissionLifecycleState.VERIFYING,
            MissionLifecycleState.FAILED, MissionLifecycleState.CANCELLED, MissionLifecycleState.PAUSED
        ),
        MissionLifecycleState.WAITING_APPROVAL to setOf(
            MissionLifecycleState.RUNNING, MissionLifecycleState.CANCELLED, MissionLifecycleState.PAUSED
        ),
        MissionLifecycleState.VERIFYING to setOf(
            MissionLifecycleState.SUCCEEDED, MissionLifecycleState.FAILED,
            MissionLifecycleState.RUNNING, MissionLifecycleState.CANCELLED
        ),
        MissionLifecycleState.PAUSED to setOf(
            MissionLifecycleState.QUEUED, MissionLifecycleState.CANCELLED
        ),
        MissionLifecycleState.FAILED to setOf(MissionLifecycleState.QUEUED),
        MissionLifecycleState.SUCCEEDED to emptySet(),
        MissionLifecycleState.CANCELLED to emptySet()
    )

    fun transition(
        mission: MissionSnapshot,
        next: MissionLifecycleState,
        nowMs: Long,
        error: String = ""
    ): MissionSnapshot {
        require(next in allowedTransitions.getValue(mission.state)) {
            "Invalid mission transition: ${mission.state} -> $next"
        }
        return mission.copy(
            state = next,
            updatedAtMs = nowMs,
            error = if (next == MissionLifecycleState.FAILED) error else ""
        )
    }

    fun updateStep(
        mission: MissionSnapshot,
        stepId: String,
        next: MissionStepState,
        nowMs: Long,
        error: String = ""
    ): MissionSnapshot {
        val index = mission.steps.indexOfFirst { it.id == stepId }
        require(index >= 0) { "Mission step not found: $stepId" }
        val current = mission.steps[index]
        val allowed = when (current.state) {
            MissionStepState.PENDING -> setOf(MissionStepState.RUNNING, MissionStepState.SKIPPED)
            MissionStepState.RUNNING -> setOf(MissionStepState.SUCCEEDED, MissionStepState.FAILED, MissionStepState.SKIPPED)
            MissionStepState.FAILED -> setOf(MissionStepState.PENDING)
            MissionStepState.SUCCEEDED, MissionStepState.SKIPPED -> emptySet()
        }
        require(next in allowed) { "Invalid step transition: ${current.state} -> $next" }
        val updated = mission.steps.toMutableList()
        updated[index] = current.copy(
            state = next,
            error = if (next == MissionStepState.FAILED) error else ""
        )
        return mission.copy(steps = updated, updatedAtMs = nowMs)
    }
}

data class AgentTask(
    val id: String,
    val agentId: String,
    val description: String,
    val priority: Int = 0
)

data class AgentTaskResult(
    val taskId: String,
    val agentId: String,
    val success: Boolean,
    val output: String = "",
    val error: String = ""
)

fun interface AgentWorker {
    suspend fun execute(task: AgentTask): AgentTaskResult
}

/**
 * Runs independent specialist tasks concurrently with a configurable upper bound.
 * Task dependencies must be resolved by the mission planner before dispatch.
 */
class AgentCouncilRuntime(maxParallelAgents: Int = 3) {
    private val semaphore = Semaphore(maxParallelAgents.also {
        require(it > 0) { "maxParallelAgents must be greater than zero." }
    })

    suspend fun executeParallel(tasks: List<AgentTask>, worker: AgentWorker): List<AgentTaskResult> =
        coroutineScope {
            tasks.map { task ->
                async {
                    semaphore.withPermit {
                        try {
                            worker.execute(task)
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (error: Exception) {
                            AgentTaskResult(
                                taskId = task.id,
                                agentId = task.agentId,
                                success = false,
                                error = error.message ?: error::class.java.simpleName
                            )
                        }
                    }
                }
            }.awaitAll()
        }
}


fun MissionLifecycleState.toFirestoreMissionStatus(): String = when (this) {
    MissionLifecycleState.QUEUED -> "QUEUED"
    MissionLifecycleState.PLANNING, MissionLifecycleState.READY, MissionLifecycleState.RUNNING,
    MissionLifecycleState.WAITING_APPROVAL, MissionLifecycleState.VERIFYING -> "ACTIVE"
    MissionLifecycleState.PAUSED -> "PAUSED"
    MissionLifecycleState.SUCCEEDED -> "COMPLETED"
    MissionLifecycleState.FAILED -> "FAILED"
    MissionLifecycleState.CANCELLED -> "CANCELLED"
}
