package com.example.core.execution

import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

enum class CouncilTaskStatus { VERIFIED, NEEDS_REVIEW, FAILED, BLOCKED }

data class CouncilMissionTask(
    val id: String,
    val agentId: String,
    val title: String,
    val prompt: String,
    val priority: Int = 5,
    val ownerId: String = "QUEEN",
    val dependencies: Set<String> = emptySet(),
    val resourceKeys: Set<String> = emptySet()
)

data class CouncilVerificationResult(val passed: Boolean, val summary: String)

data class CouncilTaskOutcome(
    val taskId: String,
    val agentId: String,
    val status: CouncilTaskStatus,
    val output: String = "",
    val error: String = "",
    val verificationSummary: String = "",
    val latencyMs: Long = 0L
)

data class CouncilAgentMessage(
    val taskId: String,
    val fromAgentId: String,
    val toAgentId: String,
    val body: String,
    val createdAtMs: Long = System.currentTimeMillis()
)

data class AgentPerformanceSnapshot(
    val agentId: String,
    val completed: Long,
    val failed: Long,
    val verified: Long,
    val totalLatencyMs: Long
) {
    val averageLatencyMs: Long get() = if (completed + failed == 0L) 0L else totalLatencyMs / (completed + failed)
}

data class AgentRegistryProfile(
    val id: String,
    val name: String,
    val description: String,
    val version: Int = 1,
    val published: Boolean = false,
    val enabled: Boolean = true
)

/** Versioned logical-agent registry and opt-in marketplace catalogue. */
class AgentCouncilRegistry {
    private val profiles = ConcurrentHashMap<String, AgentRegistryProfile>()
    private val history = ConcurrentHashMap<String, MutableList<AgentRegistryProfile>>()
    private val lock = Mutex()

    suspend fun register(profile: AgentRegistryProfile): Boolean = lock.withLock {
        require(profile.id.isNotBlank() && profile.name.isNotBlank())
        require(profile.version > 0)
        val current = profiles[profile.id]
        if (current != null && profile.version <= current.version) return@withLock false
        history.computeIfAbsent(profile.id) { mutableListOf() }.add(profile)
        profiles[profile.id] = profile
        true
    }

    fun setEnabled(id: String, enabled: Boolean): Boolean {
        val current = profiles[id] ?: return false
        profiles[id] = current.copy(enabled = enabled)
        return true
    }

    fun resolve(id: String): AgentRegistryProfile? = profiles[id]
    fun list(): List<AgentRegistryProfile> = profiles.values.sortedBy { it.id }
    fun marketplace(): List<AgentRegistryProfile> = profiles.values.filter { it.published && it.enabled }.sortedBy { it.name }
    fun versions(id: String): List<AgentRegistryProfile> = history[id]?.toList().orEmpty()
}

/** Each specialist receives a namespace that cannot read another agent's memory. */
class AgentMemoryVault {
    private val namespaces = ConcurrentHashMap<String, ConcurrentHashMap<String, String>>()

    fun scope(agentId: String): AgentMemoryScope {
        require(agentId.isNotBlank())
        val namespace = namespaces.computeIfAbsent(agentId) { ConcurrentHashMap() }
        return AgentMemoryScope(agentId, namespace)
    }

    fun clear(agentId: String) { namespaces.remove(agentId) }
    fun agentCount(): Int = namespaces.size
}

class AgentMemoryScope internal constructor(
    val agentId: String,
    private val values: ConcurrentHashMap<String, String>
) {
    fun get(key: String): String? = values[key]
    fun put(key: String, value: String) {
        require(key.isNotBlank() && key.length <= 120)
        require(value.length <= 8000)
        values[key] = value
    }
    fun keys(): Set<String> = values.keys.toSet()
    fun clear() = values.clear()
}

class AgentMessageBus {
    private val mutableMessages = MutableSharedFlow<CouncilAgentMessage>(extraBufferCapacity = 256)
    val messages: SharedFlow<CouncilAgentMessage> = mutableMessages.asSharedFlow()
    fun send(message: CouncilAgentMessage): Boolean = mutableMessages.tryEmit(message)
}

fun interface CouncilTaskWorker {
    suspend fun execute(
        task: CouncilMissionTask,
        memory: AgentMemoryScope,
        sendMessage: suspend (toAgentId: String, body: String) -> Unit
    ): String
}

fun interface CouncilResultVerifier {
    suspend fun verify(task: CouncilMissionTask, output: String): CouncilVerificationResult
}

/**
 * Dependency-aware scheduler with bounded parallelism, exclusive resource claims,
 * per-agent memory namespaces, agent messaging, versioned registry and metrics.
 * A task is VERIFIED only when the supplied verifier explicitly passes it.
 */
class AgentCouncilEngine(private val maxParallelAgents: Int = 3) {
    init { require(maxParallelAgents > 0) }

    val registry = AgentCouncilRegistry()
    val memoryVault = AgentMemoryVault()
    val messageBus = AgentMessageBus()
    private val performance = ConcurrentHashMap<String, MutablePerformance>()
    private val performanceLock = Mutex()

    private data class MutablePerformance(var completed: Long = 0, var failed: Long = 0, var verified: Long = 0, var totalLatencyMs: Long = 0)

    fun performanceSnapshot(): List<AgentPerformanceSnapshot> = performance.map { (id, p) ->
        AgentPerformanceSnapshot(id, p.completed, p.failed, p.verified, p.totalLatencyMs)
    }.sortedBy { it.agentId }

    fun validatePlan(tasks: List<CouncilMissionTask>) {
        require(tasks.isNotEmpty()) { "Council mission requires at least one task." }
        require(tasks.map { it.id }.distinct().size == tasks.size) { "Task IDs must be unique." }
        val ids = tasks.map { it.id }.toSet()
        tasks.forEach { task ->
            require(task.id.isNotBlank() && task.agentId.isNotBlank() && task.ownerId.isNotBlank())
            require(task.title.isNotBlank() && task.prompt.isNotBlank())
            require(task.dependencies.none { it == task.id }) { "A task cannot depend on itself." }
            require(task.dependencies.all { it in ids }) { "Task ${task.id} has an unknown dependency." }
            require(task.resourceKeys.all { it.isNotBlank() && it.length <= 120 })
        }
        val remaining = tasks.associate { it.id to it.dependencies.size }.toMutableMap()
        val ready = ArrayDeque<String>().apply { addAll(remaining.filterValues { it == 0 }.keys) }
        var visited = 0
        while (ready.isNotEmpty()) {
            val done = ready.removeFirst()
            visited++
            tasks.filter { done in it.dependencies }.forEach { dependent ->
                val next = (remaining[dependent.id] ?: 0) - 1
                remaining[dependent.id] = next
                if (next == 0) ready.addLast(dependent.id)
            }
        }
        require(visited == tasks.size) { "Council task dependency graph contains a cycle." }
    }

    suspend fun execute(
        tasks: List<CouncilMissionTask>,
        worker: CouncilTaskWorker,
        verifier: CouncilResultVerifier
    ): List<CouncilTaskOutcome> {
        validatePlan(tasks)
        val pending = tasks.associateBy { it.id }.toMutableMap()
        val completed = linkedMapOf<String, CouncilTaskOutcome>()

        while (pending.isNotEmpty()) {
            val blocked = pending.values.filter { task ->
                task.dependencies.any { dep -> completed[dep]?.status in setOf(CouncilTaskStatus.FAILED, CouncilTaskStatus.BLOCKED, CouncilTaskStatus.NEEDS_REVIEW) }
            }
            blocked.forEach { task ->
                completed[task.id] = CouncilTaskOutcome(task.id, task.agentId, CouncilTaskStatus.BLOCKED, error = "A prerequisite task did not pass verification.")
                pending.remove(task.id)
            }

            val ready = pending.values.filter { task -> task.dependencies.all { completed[it]?.status == CouncilTaskStatus.VERIFIED } }
                .sortedWith(compareByDescending<CouncilMissionTask> { it.priority }.thenBy { it.id })
            if (ready.isEmpty()) {
                if (pending.isNotEmpty()) throw IllegalStateException("No executable task remains; dependency graph is blocked.")
                continue
            }

            val batch = mutableListOf<CouncilMissionTask>()
            val claimedResources = mutableSetOf<String>()
            val claimedAgents = mutableSetOf<String>()
            ready.forEach { task ->
                if (batch.size < maxParallelAgents &&
                    task.agentId !in claimedAgents &&
                    task.resourceKeys.none { it in claimedResources }) {
                    batch += task
                    claimedAgents += task.agentId
                    claimedResources += task.resourceKeys
                }
            }
            if (batch.isEmpty()) batch += ready.first()
            ready.filterNot { candidate -> batch.any { it.id == candidate.id } }.forEach { deferred ->
                val conflict = deferred.resourceKeys.intersect(claimedResources).firstOrNull()
                val reason = if (conflict != null) "Exclusive resource '" + conflict + "' is busy; task was safely serialized."
                    else "The assigned specialist is already executing another task; task was queued for the next batch."
                messageBus.send(CouncilAgentMessage(deferred.id, "QUEEN", deferred.agentId, reason))
            }

            val outcomes = coroutineScope {
                batch.map { task ->
                    async {
                        val started = System.currentTimeMillis()
                        try {
                            val memory = memoryVault.scope(task.agentId)
                            val dependencyContext = task.dependencies.mapNotNull { dependencyId ->
                                completed[dependencyId]?.output?.takeIf { it.isNotBlank() }?.let { "Verified output from " + dependencyId + ":\n" + it }
                            }.joinToString("\n\n")
                            val executionTask = if (dependencyContext.isBlank()) task else task.copy(
                                prompt = task.prompt + "\n\nCollaborative handoff from verified prerequisite agents:\n" + dependencyContext
                            )
                            val output = worker.execute(executionTask, memory) { to, body ->
                                messageBus.send(CouncilAgentMessage(task.id, task.agentId, to, body.take(4000)))
                            }
                            if (output.isBlank()) {
                                CouncilTaskOutcome(task.id, task.agentId, CouncilTaskStatus.FAILED, error = "Agent returned an empty result.", latencyMs = System.currentTimeMillis() - started)
                            } else {
                                val review = try { verifier.verify(task, output) }
                                catch (cancelled: CancellationException) { throw cancelled }
                                catch (error: Exception) { CouncilVerificationResult(false, "Verifier error: ${error.message ?: "unknown"}") }
                                CouncilTaskOutcome(
                                    task.id, task.agentId,
                                    if (review.passed) CouncilTaskStatus.VERIFIED else CouncilTaskStatus.NEEDS_REVIEW,
                                    output = output.take(12000),
                                    error = if (review.passed) "" else "Independent review did not pass.",
                                    verificationSummary = review.summary.take(2000),
                                    latencyMs = System.currentTimeMillis() - started
                                )
                            }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (error: Exception) {
                            CouncilTaskOutcome(task.id, task.agentId, CouncilTaskStatus.FAILED, error = error.message ?: error::class.java.simpleName, latencyMs = System.currentTimeMillis() - started)
                        }
                    }
                }.awaitAll()
            }

            outcomes.forEach { outcome ->
                completed[outcome.taskId] = outcome
                pending.remove(outcome.taskId)
                performanceLock.withLock {
                    val metric = performance.computeIfAbsent(outcome.agentId) { MutablePerformance() }
                    metric.totalLatencyMs += outcome.latencyMs
                    if (outcome.status == CouncilTaskStatus.VERIFIED) {
                        metric.completed++; metric.verified++
                    } else {
                        metric.failed++
                    }
                }
            }
        }
        return tasks.map { completed.getValue(it.id) }
    }
}
