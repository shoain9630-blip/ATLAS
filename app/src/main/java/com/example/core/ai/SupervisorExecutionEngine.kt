package com.example.core.ai

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.File
import java.util.UUID

enum class SupervisorTaskStatus(val label: String) {
    QUEUED("QUEUED"),
    RUNNING("RUNNING"),
    AWAITING_APPROVAL("AWAITING APPROVAL"),
    RETRYING("RETRYING"),
    COMPLETED("COMPLETED"),
    FAILED("FAILED"),
    CANCELLED("CANCELLED")
}

enum class SupervisorStepStatus(val label: String) {
    PENDING("PENDING"),
    RUNNING("RUNNING"),
    AWAITING_APPROVAL("APPROVAL"),
    RETRYING("RETRYING"),
    COMPLETED("DONE"),
    FAILED("FAILED"),
    SKIPPED("SKIPPED")
}

data class SupervisorStep(
    val id: String,
    val title: String,
    val assignedAgent: String,
    val toolId: String? = null,
    val toolInput: String = "",
    val status: SupervisorStepStatus = SupervisorStepStatus.PENDING,
    val attempts: Int = 0,
    val output: String = "",
    val error: String = ""
)

data class SupervisorTask(
    val id: String,
    val goal: String,
    val intent: String,
    val complexity: String,
    val languageHint: String,
    val primaryAgent: String,
    val status: SupervisorTaskStatus,
    val steps: List<SupervisorStep>,
    val retryCount: Int = 0,
    val maxRetries: Int = 2,
    val createdAtMs: Long,
    val updatedAtMs: Long,
    val summary: String = ""
) {
    val progressPercent: Int
        get() {
            if (steps.isEmpty()) return 0
            val done = steps.count { it.status == SupervisorStepStatus.COMPLETED }
            return ((done.toFloat() / steps.size) * 100f).toInt().coerceIn(0, 100)
        }
}

data class SupervisorLog(
    val id: String,
    val taskId: String?,
    val level: String,
    val tag: String,
    val message: String,
    val timestampMs: Long
)

data class ToolApprovalRequest(
    val id: String,
    val taskId: String,
    val stepId: String,
    val toolId: String,
    val toolName: String,
    val inputPreview: String,
    val requestedByAgent: String,
    val reason: String,
    val createdAtMs: Long
)

/**
 * Real multi-step planner, specialist agent supervisor, retry/recovery engine,
 * and permission approval coordinator backed by [ToolRegistry].
 * Supports deterministic restart restoration via a lightweight local snapshot file.
 */
class SupervisorExecutionEngine(
    private val toolRegistry: ToolRegistry,
    private val snapshotFile: File? = null,
    private val baseRetryDelayMs: Long = 150L,
    private val onAuditEvent: ((category: String, severity: String, title: String, detail: String, status: String) -> Unit)? = null
) {
    private val _tasks = MutableStateFlow<List<SupervisorTask>>(emptyList())
    val tasks: StateFlow<List<SupervisorTask>> = _tasks.asStateFlow()

    private val _logs = MutableStateFlow<List<SupervisorLog>>(emptyList())
    val logs: StateFlow<List<SupervisorLog>> = _logs.asStateFlow()

    private val _pendingApprovals = MutableStateFlow<List<ToolApprovalRequest>>(emptyList())
    val pendingApprovals: StateFlow<List<ToolApprovalRequest>> = _pendingApprovals.asStateFlow()

    init {
        restoreSnapshot()
    }

    /**
     * Builds a concrete multi-step execution plan for [goal] using [ChatIntentClassifier]
     * and automatic discovery from [ToolRegistry].
     */
    fun planTask(goal: String, availableAgentNames: List<String> = emptyList()): SupervisorTask {
        val now = System.currentTimeMillis()
        val taskId = "task_${shortId()}"
        val classified = ChatIntentClassifier.classify(goal)
        val discovered = toolRegistry.discoverTools(goal, classified.intent, maxResults = 3)

        val resolvedPrimaryAgent = resolveAgentName(classified.preferredAgentName, availableAgentNames)
        val steps = mutableListOf<SupervisorStep>()

        steps.add(
            SupervisorStep(
                id = "${taskId}_s1",
                title = "Classify intent (${classified.intent}) & retrieve context",
                assignedAgent = "QUEEN AI",
                toolId = if (toolRegistry.getTool("memory_search")?.enabled == true) "memory_search" else null,
                toolInput = goal.take(240)
            )
        )

        if (discovered.isEmpty()) {
            steps.add(
                SupervisorStep(
                    id = "${taskId}_s2",
                    title = "Delegate analysis to $resolvedPrimaryAgent",
                    assignedAgent = resolvedPrimaryAgent,
                    toolId = if (toolRegistry.getTool("system_diagnostics")?.enabled == true) "system_diagnostics" else null,
                    toolInput = goal.take(240)
                )
            )
        } else {
            discovered.forEachIndexed { idx, tool ->
                if (tool.id == "memory_search" && idx == 0 && steps.any { it.toolId == "memory_search" }) {
                    return@forEachIndexed
                }
                val stepAgent = when (tool.category) {
                    "Memory" -> resolveAgentName("Memory Agent", availableAgentNames)
                    "Files", "Execution" -> resolveAgentName("Terminal Agent", availableAgentNames)
                    "Integrations" -> resolveAgentName("GitHub Agent", availableAgentNames)
                    "Research" -> resolveAgentName("Research Agent", availableAgentNames)
                    "Diagnostics" -> resolveAgentName("Security Agent", availableAgentNames)
                    else -> resolvedPrimaryAgent
                }
                steps.add(
                    SupervisorStep(
                        id = "${taskId}_t${idx + 1}",
                        title = "Execute ${tool.name} (${tool.riskLevel.label})",
                        assignedAgent = stepAgent,
                        toolId = tool.id,
                        toolInput = deriveToolInput(tool.id, goal)
                    )
                )
            }
        }

        steps.add(
            SupervisorStep(
                id = "${taskId}_final",
                title = "Verify results & record execution trace",
                assignedAgent = "QUEEN AI",
                toolId = null,
                toolInput = ""
            )
        )

        return SupervisorTask(
            id = taskId,
            goal = goal.trim(),
            intent = classified.intent,
            complexity = classified.complexity,
            languageHint = classified.languageHint.name,
            primaryAgent = resolvedPrimaryAgent,
            status = SupervisorTaskStatus.QUEUED,
            steps = steps,
            createdAtMs = now,
            updatedAtMs = now
        )
    }

    /**
     * Submits a goal, builds its plan, and executes steps sequentially with
     * retry/recovery and permission approval pauses for sensitive tools.
     */
    suspend fun submitAndRun(
        goal: String,
        availableAgentNames: List<String> = emptyList(),
        autoApproveTools: Boolean = false
    ): SupervisorTask {
        val cleanGoal = goal.trim()
        require(cleanGoal.isNotBlank()) { "Goal must not be blank." }
        val task = planTask(cleanGoal, availableAgentNames)
        _tasks.update { (listOf(task) + it).take(30) }
        log(task.id, "INFO", "PLANNER", "Planned ${task.steps.size} steps for [${task.intent}] -> ${task.primaryAgent} (${task.languageHint})")
        onAuditEvent?.invoke("MISSION", "INFO", "Supervisor Task Planned", "${task.goal.take(120)} -> ${task.primaryAgent}", "QUEUED")
        persistSnapshot()
        return executeTaskFromFirstIncomplete(task.id, approvedStepId = null, autoApproveTools = autoApproveTools)
    }

    suspend fun approveToolRequest(requestId: String): SupervisorTask? {
        val request = _pendingApprovals.value.firstOrNull { it.id == requestId } ?: return null
        _pendingApprovals.update { list -> list.filterNot { it.id == requestId } }
        log(request.taskId, "INFO", "APPROVAL", "Operator APPROVED tool '${request.toolName}' for step ${request.stepId}")
        onAuditEvent?.invoke("SECURITY", "INFO", "Tool Approved: ${request.toolName}", request.inputPreview.take(200), "APPROVED")
        persistSnapshot()
        return executeTaskFromFirstIncomplete(request.taskId, approvedStepId = request.stepId, autoApproveTools = false)
    }

    fun denyToolRequest(requestId: String): SupervisorTask? {
        val request = _pendingApprovals.value.firstOrNull { it.id == requestId } ?: return null
        _pendingApprovals.update { list -> list.filterNot { it.id == requestId } }
        log(request.taskId, "WARN", "APPROVAL", "Operator DENIED tool '${request.toolName}' for step ${request.stepId}")
        onAuditEvent?.invoke("SECURITY", "WARN", "Tool Denied: ${request.toolName}", request.inputPreview.take(200), "DENIED")

        var updatedTask: SupervisorTask? = null
        _tasks.update { list ->
            list.map { task ->
                if (task.id != request.taskId) task
                else {
                    val newSteps = task.steps.map { step ->
                        if (step.id == request.stepId) {
                            step.copy(status = SupervisorStepStatus.SKIPPED, error = "Denied by operator")
                        } else step
                    }
                    task.copy(
                        steps = newSteps,
                        status = SupervisorTaskStatus.FAILED,
                        summary = "Stopped: operator denied sensitive tool '${request.toolName}'.",
                        updatedAtMs = System.currentTimeMillis()
                    ).also { updatedTask = it }
                }
            }
        }
        persistSnapshot()
        return updatedTask
    }

    suspend fun retryTask(taskId: String, autoApproveTools: Boolean = false): SupervisorTask? {
        val existing = _tasks.value.firstOrNull { it.id == taskId } ?: return null
        if (existing.status == SupervisorTaskStatus.CANCELLED) return existing
        log(taskId, "INFO", "RECOVERY", "Manual retry triggered for task '${existing.goal.take(60)}'")
        updateTask(taskId) { task ->
            task.copy(
                status = SupervisorTaskStatus.QUEUED,
                steps = task.steps.map { step ->
                    if (step.status == SupervisorStepStatus.FAILED || step.status == SupervisorStepStatus.SKIPPED) {
                        step.copy(status = SupervisorStepStatus.PENDING, error = "")
                    } else step
                },
                updatedAtMs = System.currentTimeMillis()
            )
        }
        persistSnapshot()
        return executeTaskFromFirstIncomplete(taskId, approvedStepId = null, autoApproveTools = autoApproveTools)
    }

    fun cancelTask(taskId: String) {
        _pendingApprovals.update { list -> list.filterNot { it.taskId == taskId } }
        updateTask(taskId) { task ->
            task.copy(
                status = SupervisorTaskStatus.CANCELLED,
                summary = "Cancelled by operator.",
                updatedAtMs = System.currentTimeMillis()
            )
        }
        log(taskId, "WARN", "SUPERVISOR", "Task cancelled by operator.")
        persistSnapshot()
    }

    fun clearCompleted() {
        _tasks.update { list ->
            list.filter {
                it.status != SupervisorTaskStatus.COMPLETED &&
                    it.status != SupervisorTaskStatus.CANCELLED
            }
        }
        persistSnapshot()
    }

    private suspend fun executeTaskFromFirstIncomplete(
        taskId: String,
        approvedStepId: String?,
        autoApproveTools: Boolean
    ): SupervisorTask {
        updateTask(taskId) { it.copy(status = SupervisorTaskStatus.RUNNING, updatedAtMs = System.currentTimeMillis()) }

        while (true) {
            val currentTask = _tasks.value.firstOrNull { it.id == taskId } ?: break
            if (currentTask.status == SupervisorTaskStatus.CANCELLED) return currentTask

            val nextStep = currentTask.steps.firstOrNull {
                it.status == SupervisorStepStatus.PENDING || it.status == SupervisorStepStatus.AWAITING_APPROVAL
            } ?: break

            updateStep(taskId, nextStep.id) {
                it.copy(status = SupervisorStepStatus.RUNNING, attempts = it.attempts + 1, error = "")
            }

            if (nextStep.toolId == null) {
                val completedCount = currentTask.steps.count { it.status == SupervisorStepStatus.COMPLETED }
                val summary = "Verified $completedCount/${currentTask.steps.size - 1} execution steps via ${currentTask.primaryAgent}."
                updateStep(taskId, nextStep.id) {
                    it.copy(status = SupervisorStepStatus.COMPLETED, output = summary)
                }
                log(taskId, "INFO", nextStep.assignedAgent, summary)
                continue
            }

            val isApproved = autoApproveTools || nextStep.id == approvedStepId
            val req = ToolExecutionRequest(
                toolId = nextStep.toolId,
                input = nextStep.toolInput,
                callerAgent = nextStep.assignedAgent,
                approved = isApproved
            )

            var finalResult: ToolExecutionResult
            var localRetry = 0
            val maxRetries = currentTask.maxRetries

            while (true) {
                val execResult = toolRegistry.executeSafe(req)
                if (execResult is ToolExecutionResult.Failed && execResult.isTransient && localRetry < maxRetries) {
                    localRetry++
                    log(taskId, "WARN", "RETRY", "Transient failure on ${nextStep.toolId} (attempt $localRetry/$maxRetries): ${execResult.error}")
                    updateStep(taskId, nextStep.id) {
                        it.copy(status = SupervisorStepStatus.RETRYING, attempts = it.attempts + 1, error = execResult.error)
                    }
                    updateTask(taskId) {
                        it.copy(
                            status = SupervisorTaskStatus.RETRYING,
                            retryCount = it.retryCount + 1,
                            updatedAtMs = System.currentTimeMillis()
                        )
                    }
                    if (baseRetryDelayMs > 0L) delay(baseRetryDelayMs * localRetry)
                    continue
                }
                finalResult = execResult
                break
            }

            when (finalResult) {
                is ToolExecutionResult.Success -> {
                    updateStep(taskId, nextStep.id) {
                        it.copy(
                            status = SupervisorStepStatus.COMPLETED,
                            output = finalResult.output.take(600),
                            error = ""
                        )
                    }
                    updateTask(taskId) {
                        it.copy(status = SupervisorTaskStatus.RUNNING, updatedAtMs = System.currentTimeMillis())
                    }
                    log(taskId, "INFO", nextStep.assignedAgent, "✓ ${nextStep.toolId} (${finalResult.durationMs}ms): ${finalResult.output.replace('\n', ' ').take(180)}")
                }

                is ToolExecutionResult.ApprovalRequired -> {
                    updateStep(taskId, nextStep.id) {
                        it.copy(status = SupervisorStepStatus.AWAITING_APPROVAL, error = finalResult.reason)
                    }
                    updateTask(taskId) {
                        it.copy(
                            status = SupervisorTaskStatus.AWAITING_APPROVAL,
                            summary = "Paused waiting for operator approval on ${finalResult.toolName}.",
                            updatedAtMs = System.currentTimeMillis()
                        )
                    }
                    val approval = ToolApprovalRequest(
                        id = "apr_${shortId()}",
                        taskId = taskId,
                        stepId = nextStep.id,
                        toolId = finalResult.toolId,
                        toolName = finalResult.toolName,
                        inputPreview = nextStep.toolInput.ifBlank { "(default action)" },
                        requestedByAgent = nextStep.assignedAgent,
                        reason = finalResult.reason,
                        createdAtMs = System.currentTimeMillis()
                    )
                    _pendingApprovals.update { (listOf(approval) + it.filterNot { existing -> existing.stepId == nextStep.id }).take(20) }
                    log(taskId, "WARN", "APPROVAL", "Paused step ${nextStep.id} — awaiting approval for ${finalResult.toolName}")
                    persistSnapshot()
                    return _tasks.value.first { it.id == taskId }
                }

                is ToolExecutionResult.Failed -> {
                    updateStep(taskId, nextStep.id) {
                        it.copy(status = SupervisorStepStatus.FAILED, error = finalResult.error)
                    }
                    updateTask(taskId) {
                        it.copy(
                            status = SupervisorTaskStatus.FAILED,
                            summary = "Failed at step '${nextStep.title}': ${finalResult.error}",
                            updatedAtMs = System.currentTimeMillis()
                        )
                    }
                    log(taskId, "ERROR", nextStep.assignedAgent, "✗ ${nextStep.toolId} failed: ${finalResult.error}")
                    onAuditEvent?.invoke("MISSION", "ERROR", "Supervisor Step Failed", "${nextStep.toolId}: ${finalResult.error.take(200)}", "FAILED")
                    persistSnapshot()
                    return _tasks.value.first { it.id == taskId }
                }
            }
        }

        val completedTask = _tasks.value.firstOrNull { it.id == taskId }
        if (completedTask != null && completedTask.status != SupervisorTaskStatus.CANCELLED) {
            val allDone = completedTask.steps.all { it.status == SupervisorStepStatus.COMPLETED }
            val finalStatus = if (allDone) SupervisorTaskStatus.COMPLETED else SupervisorTaskStatus.FAILED
            val finalSummary = if (allDone) {
                "Completed ${completedTask.steps.size}/${completedTask.steps.size} steps with ${completedTask.retryCount} recovery retr${if (completedTask.retryCount == 1) "y" else "ies"}."
            } else completedTask.summary
            updateTask(taskId) {
                it.copy(
                    status = finalStatus,
                    summary = finalSummary,
                    updatedAtMs = System.currentTimeMillis()
                )
            }
            log(taskId, if (allDone) "INFO" else "ERROR", "SUPERVISOR", finalSummary)
            onAuditEvent?.invoke("MISSION", if (allDone) "INFO" else "ERROR", "Supervisor Task ${finalStatus.label}", finalSummary, finalStatus.name)
            persistSnapshot()
        }
        return _tasks.value.first { it.id == taskId }
    }

    private fun resolveAgentName(preferred: String, available: List<String>): String {
        if (available.isEmpty()) return preferred
        return available.firstOrNull { it.equals(preferred, ignoreCase = true) }
            ?: available.firstOrNull { it.equals("QUEEN AI", ignoreCase = true) }
            ?: preferred
    }

    private fun deriveToolInput(toolId: String, goal: String): String = when (toolId) {
        "terminal_command" -> when {
            "help" in goal.lowercase() -> "help"
            "agent" in goal.lowercase() -> "agents"
            "model" in goal.lowercase() -> "models"
            "status" in goal.lowercase() -> "status"
            else -> "ls"
        }
        "workspace_list" -> "/"
        "workspace_read" -> "README.md"
        "workspace_write" -> "notes/queen_output_${shortId()}.md\n# QUEEN Output\n\nGoal: ${goal.take(400)}\n"
        "browser_validate_url" -> Regex("""https?://\S+""").find(goal)?.value ?: goal.take(200)
        else -> goal.take(240)
    }

    private fun updateTask(taskId: String, transform: (SupervisorTask) -> SupervisorTask) {
        _tasks.update { list -> list.map { if (it.id == taskId) transform(it) else it } }
    }

    private fun updateStep(taskId: String, stepId: String, transform: (SupervisorStep) -> SupervisorStep) {
        updateTask(taskId) { task ->
            task.copy(
                steps = task.steps.map { if (it.id == stepId) transform(it) else it },
                updatedAtMs = System.currentTimeMillis()
            )
        }
    }

    private fun log(taskId: String?, level: String, tag: String, message: String) {
        val entry = SupervisorLog(
            id = "lg_${shortId()}",
            taskId = taskId,
            level = level,
            tag = tag,
            message = message,
            timestampMs = System.currentTimeMillis()
        )
        _logs.update { (listOf(entry) + it).take(120) }
    }

    private fun shortId(): String = UUID.randomUUID().toString().replace("-", "").take(8)

    // Lightweight pure-Kotlin line-delimited persistence (JVM-test safe, no org.json dependency)
    private fun persistSnapshot() {
        val file = snapshotFile ?: return
        runCatching {
            file.parentFile?.mkdirs()
            val lines = mutableListOf<String>()
            _tasks.value.take(20).forEach { t ->
                lines.add(
                    listOf(
                        "TASK", esc(t.id), esc(t.goal), esc(t.intent), esc(t.complexity),
                        esc(t.languageHint), esc(t.primaryAgent), t.status.name,
                        t.retryCount.toString(), t.createdAtMs.toString(), t.updatedAtMs.toString(), esc(t.summary)
                    ).joinToString("|")
                )
                t.steps.forEach { s ->
                    lines.add(
                        listOf(
                            "STEP", esc(t.id), esc(s.id), esc(s.title), esc(s.assignedAgent),
                            esc(s.toolId.orEmpty()), esc(s.toolInput), s.status.name,
                            s.attempts.toString(), esc(s.output), esc(s.error)
                        ).joinToString("|")
                    )
                }
            }
            _logs.value.take(60).forEach { l ->
                lines.add(
                    listOf("LOG", esc(l.id), esc(l.taskId.orEmpty()), l.level, esc(l.tag), esc(l.message), l.timestampMs.toString())
                        .joinToString("|")
                )
            }
            file.writeText(lines.joinToString("\n"))
        }
    }

    private fun restoreSnapshot() {
        val file = snapshotFile ?: return
        if (!file.exists()) return
        runCatching {
            val taskMap = linkedMapOf<String, SupervisorTask>()
            val restoredLogs = mutableListOf<SupervisorLog>()
            file.readLines().forEach { raw ->
                val parts = raw.split("|")
                when (parts.firstOrNull()) {
                    "TASK" -> if (parts.size >= 12) {
                        val status = runCatching { SupervisorTaskStatus.valueOf(parts[7]) }.getOrDefault(SupervisorTaskStatus.FAILED)
                        // Running/retrying tasks from a previous crash are surfaced safely as FAILED for explicit retry.
                        val safeStatus = if (status == SupervisorTaskStatus.RUNNING || status == SupervisorTaskStatus.RETRYING) {
                            SupervisorTaskStatus.FAILED
                        } else status
                        val t = SupervisorTask(
                            id = unesc(parts[1]),
                            goal = unesc(parts[2]),
                            intent = unesc(parts[3]),
                            complexity = unesc(parts[4]),
                            languageHint = unesc(parts[5]),
                            primaryAgent = unesc(parts[6]),
                            status = safeStatus,
                            steps = emptyList(),
                            retryCount = parts[8].toIntOrNull() ?: 0,
                            createdAtMs = parts[9].toLongOrNull() ?: 0L,
                            updatedAtMs = parts[10].toLongOrNull() ?: 0L,
                            summary = unesc(parts[11]).ifBlank {
                                if (safeStatus != status) "Interrupted by restart; tap Retry to resume." else ""
                            }
                        )
                        taskMap[t.id] = t
                    }
                    "STEP" -> if (parts.size >= 11) {
                        val taskId = unesc(parts[1])
                        val existing = taskMap[taskId]
                        if (existing != null) {
                            val stepStatus = runCatching { SupervisorStepStatus.valueOf(parts[7]) }.getOrDefault(SupervisorStepStatus.PENDING)
                            val safeStepStatus = if (stepStatus == SupervisorStepStatus.RUNNING || stepStatus == SupervisorStepStatus.RETRYING) {
                                SupervisorStepStatus.FAILED
                            } else stepStatus
                            val step = SupervisorStep(
                                id = unesc(parts[2]),
                                title = unesc(parts[3]),
                                assignedAgent = unesc(parts[4]),
                                toolId = unesc(parts[5]).ifBlank { null },
                                toolInput = unesc(parts[6]),
                                status = safeStepStatus,
                                attempts = parts[8].toIntOrNull() ?: 0,
                                output = unesc(parts[9]),
                                error = unesc(parts[10])
                            )
                            taskMap[taskId] = existing.copy(steps = existing.steps + step)
                        }
                    }
                    "LOG" -> if (parts.size >= 7) {
                        restoredLogs.add(
                            SupervisorLog(
                                id = unesc(parts[1]),
                                taskId = unesc(parts[2]).ifBlank { null },
                                level = parts[3],
                                tag = unesc(parts[4]),
                                message = unesc(parts[5]),
                                timestampMs = parts[6].toLongOrNull() ?: 0L
                            )
                        )
                    }
                }
            }
            if (taskMap.isNotEmpty()) _tasks.value = taskMap.values.toList()
            if (restoredLogs.isNotEmpty()) _logs.value = restoredLogs
        }
    }

    private fun esc(value: String): String =
        value.replace("\\", "\\\\").replace("|", "\\p").replace("\n", "\\n").replace("\r", "")

    private fun unesc(value: String): String =
        value.replace("\\n", "\n").replace("\\p", "|").replace("\\\\", "\\")
}
