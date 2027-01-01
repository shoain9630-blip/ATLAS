package com.example.core.ai

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

// --- 1. Independent Output Verification & Uncertainty/Self-Evaluation ---

data class VerificationReport(
    val passed: Boolean,
    val confidencePercent: Int,
    val uncertaintyLevel: String, // LOW, MEDIUM, HIGH
    val warnings: List<String>,
    val statusLabel: String
)

object OutputVerificationEngine {
    private val FABRICATED_CLAIMS = listOf(
        "successfully pushed to github",
        "merged into main",
        "deployed to production",
        "i have executed git push",
        "created a live api key"
    )
    private val UNCERTAINTY_MARKERS = listOf(
        "i'm not sure", "i am not sure", "cannot verify", "might be wrong",
        "possibly", "unclear", "unable to confirm", "hypothetically", "guessing"
    )
    private val SECRET_REGEXES = listOf(
        Regex("""sk-[A-Za-z0-9_\-]{16,}"""),
        Regex("""ghp_[A-Za-z0-9]{20,}"""),
        Regex("""github_pat_[A-Za-z0-9_]{20,}"""),
        Regex("""glpat-[A-Za-z0-9_\-]{16,}"""),
        Regex("""AIza[0-9A-Za-z_\-]{25,}""")
    )

    /**
     * Evaluates an AI output independently for secret leaks, unverified action claims,
     * truncated Markdown code fences, and calibrated uncertainty.
     */
    fun verify(
        prompt: String,
        output: String,
        fallbackUsed: Boolean = false,
        toolsActuallyExecuted: Boolean = false
    ): VerificationReport {
        val warnings = mutableListOf<String>()
        var confidence = if (fallbackUsed) 76 else 88

        val clean = output.trim()
        if (clean.isBlank()) {
            return VerificationReport(false, 0, "HIGH", listOf("Output is empty."), "FAILED (EMPTY)")
        }

        if (SECRET_REGEXES.any { it.containsMatchIn(clean) }) {
            warnings.add("Potential secret or API key detected in response.")
            confidence -= 40
        }

        val lower = clean.lowercase()
        if (!toolsActuallyExecuted && FABRICATED_CLAIMS.any { it in lower }) {
            warnings.add("Response may imply an external action executed without an active tool run.")
            confidence -= 25
        }

        val fenceCount = Regex("```").findAll(clean).count()
        if (fenceCount % 2 != 0) {
            warnings.add("Unclosed code block detected (possible truncated generation).")
            confidence -= 12
        }

        val hedgeHits = UNCERTAINTY_MARKERS.count { it in lower }
        if (hedgeHits > 0) {
            warnings.add("Uncertainty markers detected ($hedgeHits phrase${if (hedgeHits == 1) "" else "s"}). Verify critical facts.")
            confidence -= (hedgeHits * 7).coerceAtMost(21)
        }

        if (clean.length < 24 && prompt.length > 40) {
            warnings.add("Very short response relative to prompt complexity.")
            confidence -= 10
        }

        val clamped = confidence.coerceIn(5, 98)
        val uncertainty = when {
            clamped >= 80 -> "LOW"
            clamped >= 60 -> "MEDIUM"
            else -> "HIGH"
        }
        val passed = warnings.none { it.contains("secret", ignoreCase = true) } && clamped >= 40
        val label = when {
            !passed -> "NEEDS_REVIEW"
            fallbackUsed -> "VERIFIED (FALLBACK • $clamped%)"
            warnings.isNotEmpty() -> "VERIFIED_WARN ($clamped%)"
            else -> "VERIFIED ($clamped%)"
        }
        return VerificationReport(passed, clamped, uncertainty, warnings, label)
    }
}

// --- 2. Agent Dependency Graph Executor & Dynamic Replanner ---

enum class DagNodeStatus { PENDING, RUNNING, COMPLETED, REPLANNED, FAILED, SKIPPED }

data class DependentTaskNode(
    val id: String,
    val title: String,
    val assignedAgent: String,
    val fallbackAgent: String = "QUEEN AI",
    val dependsOn: List<String> = emptyList(),
    val status: DagNodeStatus = DagNodeStatus.PENDING,
    val output: String = "",
    val error: String = ""
)

data class DagExecutionReport(
    val orderedIds: List<String>,
    val nodes: List<DependentTaskNode>,
    val replannedCount: Int,
    val cycleDetected: Boolean,
    val summary: String
)

object DependencyGraphExecutor {

    /**
     * Kahn's algorithm topological sort with explicit cycle detection.
     */
    fun topologicalSort(nodes: List<DependentTaskNode>): Result<List<DependentTaskNode>> {
        val byId = nodes.associateBy { it.id }
        val inDegree = nodes.associate { n ->
            n.id to n.dependsOn.count { dep -> dep in byId }
        }.toMutableMap()
        val children = mutableMapOf<String, MutableList<String>>()
        nodes.forEach { n ->
            n.dependsOn.filter { it in byId }.forEach { dep ->
                children.getOrPut(dep) { mutableListOf() }.add(n.id)
            }
        }
        val queue = ArrayDeque(inDegree.filterValues { it == 0 }.keys)
        val ordered = mutableListOf<DependentTaskNode>()
        while (queue.isNotEmpty()) {
            val id = queue.removeFirst()
            byId[id]?.let { ordered.add(it) }
            children[id].orEmpty().forEach { childId ->
                val next = (inDegree[childId] ?: 1) - 1
                inDegree[childId] = next
                if (next == 0) queue.addLast(childId)
            }
        }
        return if (ordered.size != nodes.size) {
            Result.failure(IllegalStateException("Circular agent dependency detected in task graph."))
        } else {
            Result.success(ordered)
        }
    }

    /**
     * Executes nodes respecting dependency order. On node failure, dynamically replans
     * by re-executing once with fallbackAgent; if still failing, skips dependents safely.
     */
    suspend fun executeWithReplanning(
        nodes: List<DependentTaskNode>,
        runner: suspend (node: DependentTaskNode, agentToUse: String, upstreamContext: String) -> Result<String>
    ): DagExecutionReport {
        val sortedRes = topologicalSort(nodes)
        if (sortedRes.isFailure) {
            return DagExecutionReport(
                orderedIds = emptyList(),
                nodes = nodes.map { it.copy(status = DagNodeStatus.FAILED, error = "Cycle detected") },
                replannedCount = 0,
                cycleDetected = true,
                summary = sortedRes.exceptionOrNull()?.message ?: "Dependency cycle."
            )
        }
        val ordered = sortedRes.getOrThrow()
        val stateMap = linkedMapOf<String, DependentTaskNode>()
        ordered.forEach { stateMap[it.id] = it }
        var replannedCount = 0

        for (node in ordered) {
            val depStates = node.dependsOn.mapNotNull { stateMap[it] }
            if (depStates.any { it.status == DagNodeStatus.FAILED || it.status == DagNodeStatus.SKIPPED }) {
                stateMap[node.id] = node.copy(
                    status = DagNodeStatus.SKIPPED,
                    error = "Skipped because upstream dependency failed."
                )
                continue
            }
            val upstreamCtx = depStates.joinToString("\n") { "[${it.id}:${it.assignedAgent}] ${it.output.take(300)}" }
            val firstTry = runner(node, node.assignedAgent, upstreamCtx)
            if (firstTry.isSuccess) {
                stateMap[node.id] = node.copy(status = DagNodeStatus.COMPLETED, output = firstTry.getOrThrow())
            } else {
                // Dynamic replanning via fallback agent
                replannedCount++
                val replanTry = runner(node, node.fallbackAgent, "$upstreamCtx\n[REPLAN_REASON] ${firstTry.exceptionOrNull()?.message}")
                if (replanTry.isSuccess) {
                    stateMap[node.id] = node.copy(
                        assignedAgent = node.fallbackAgent,
                        status = DagNodeStatus.REPLANNED,
                        output = replanTry.getOrThrow()
                    )
                } else {
                    stateMap[node.id] = node.copy(
                        status = DagNodeStatus.FAILED,
                        error = replanTry.exceptionOrNull()?.message ?: "Execution failed after replan."
                    )
                }
            }
        }
        val finalNodes = stateMap.values.toList()
        val ok = finalNodes.count { it.status == DagNodeStatus.COMPLETED || it.status == DagNodeStatus.REPLANNED }
        val failed = finalNodes.count { it.status == DagNodeStatus.FAILED }
        return DagExecutionReport(
            orderedIds = ordered.map { it.id },
            nodes = finalNodes,
            replannedCount = replannedCount,
            cycleDetected = false,
            summary = "DAG finished: $ok/${finalNodes.size} succeeded ($replannedCount replanned, $failed failed)."
        )
    }

    /**
     * Executes independent DAG nodes concurrently wave-by-wave while respecting
     * upstream dependencies and automatic fallback-agent replanning on failure.
     */
    suspend fun executeParallelWaves(
        nodes: List<DependentTaskNode>,
        runner: suspend (node: DependentTaskNode, agentToUse: String, upstreamContext: String) -> Result<String>
    ): DagExecutionReport {
        val sortedRes = topologicalSort(nodes)
        if (sortedRes.isFailure) {
            return DagExecutionReport(
                orderedIds = emptyList(),
                nodes = nodes.map { it.copy(status = DagNodeStatus.FAILED, error = "Cycle detected") },
                replannedCount = 0,
                cycleDetected = true,
                summary = sortedRes.exceptionOrNull()?.message ?: "Dependency cycle."
            )
        }
        val ordered = sortedRes.getOrThrow()
        val remaining = ordered.associateBy { it.id }.toMutableMap()
        val completed = linkedMapOf<String, DependentTaskNode>()
        var replannedCount = 0
        var waveCount = 0

        while (remaining.isNotEmpty()) {
            val ready = remaining.values.filter { n -> n.dependsOn.all { it !in remaining } }
            if (ready.isEmpty()) break
            waveCount++
            val waveResults = coroutineScope {
                ready.map { node ->
                    async {
                        val depStates = node.dependsOn.mapNotNull { completed[it] }
                        if (depStates.any { it.status == DagNodeStatus.FAILED || it.status == DagNodeStatus.SKIPPED }) {
                            node.copy(status = DagNodeStatus.SKIPPED, error = "Skipped due to upstream failure.") to false
                        } else {
                            val ctx = depStates.joinToString("\n") { "[${it.id}:${it.assignedAgent}] ${it.output.take(300)}" }
                            val first = runner(node, node.assignedAgent, ctx)
                            if (first.isSuccess) {
                                node.copy(status = DagNodeStatus.COMPLETED, output = first.getOrThrow()) to false
                            } else {
                                val retry = runner(node, node.fallbackAgent, "$ctx\n[REPLAN] ${first.exceptionOrNull()?.message}")
                                if (retry.isSuccess) {
                                    node.copy(
                                        assignedAgent = node.fallbackAgent,
                                        status = DagNodeStatus.REPLANNED,
                                        output = retry.getOrThrow()
                                    ) to true
                                } else {
                                    node.copy(
                                        status = DagNodeStatus.FAILED,
                                        error = retry.exceptionOrNull()?.message ?: "Failed after replan."
                                    ) to true
                                }
                            }
                        }
                    }
                }.awaitAll()
            }
            waveResults.forEach { (updated, didReplan) ->
                if (didReplan) replannedCount++
                remaining.remove(updated.id)
                completed[updated.id] = updated
            }
        }
        val finalNodes = completed.values.toList()
        val ok = finalNodes.count { it.status == DagNodeStatus.COMPLETED || it.status == DagNodeStatus.REPLANNED }
        return DagExecutionReport(
            orderedIds = ordered.map { it.id },
            nodes = finalNodes,
            replannedCount = replannedCount,
            cycleDetected = false,
            summary = "Parallel DAG finished in $waveCount wave(s): $ok/${finalNodes.size} succeeded ($replannedCount replanned)."
        )
    }
}

// --- 2b. Agent Conflict Resolution Engine ---

data class ConflictCandidate(
    val agentName: String,
    val content: String,
    val verificationPassed: Boolean,
    val confidencePercent: Int,
    val fallbackUsed: Boolean
)

data class ConflictResolutionResult(
    val winnerAgent: String,
    val winnerContent: String,
    val winningScore: Int,
    val dissentNotes: List<String>
)

object AgentConflictResolver {
    fun resolve(candidates: List<ConflictCandidate>): ConflictResolutionResult? {
        if (candidates.isEmpty()) return null
        val scored = candidates.map { c ->
            var score = c.confidencePercent.coerceIn(0, 100)
            if (c.verificationPassed) score += 20 else score -= 35
            if (c.fallbackUsed) score -= 12
            if (c.content.length >= 60) score += 8
            c to score
        }.sortedByDescending { it.second }

        val (winner, winScore) = scored.first()
        val dissents = scored.drop(1).map { (c, sc) ->
            "${c.agentName} (score $sc, ${if (c.verificationPassed) "verified" else "unverified"}): ${c.content.take(90)}"
        }
        return ConflictResolutionResult(
            winnerAgent = winner.agentName,
            winnerContent = winner.content,
            winningScore = winScore,
            dissentNotes = dissents
        )
    }
}

// --- 3. Learning Feedback Engine ---

data class FeedbackRecord(
    val id: String = UUID.randomUUID().toString().take(8),
    val agentName: String,
    val intent: String,
    val positive: Boolean,
    val note: String = "",
    val timestampMs: Long = System.currentTimeMillis()
)

class LearningFeedbackEngine(
    private val storageFile: File? = null
) {
    private val _records = MutableStateFlow<List<FeedbackRecord>>(emptyList())
    val records: StateFlow<List<FeedbackRecord>> = _records.asStateFlow()

    init {
        loadFromDisk()
    }

    private fun loadFromDisk() {
        val file = storageFile ?: return
        if (!file.exists()) return
        runCatching {
            val arr = JSONArray(file.readText())
            _records.value = (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                FeedbackRecord(
                    id = o.optString("id"),
                    agentName = o.optString("agentName"),
                    intent = o.optString("intent"),
                    positive = o.optBoolean("positive", true),
                    note = o.optString("note"),
                    timestampMs = o.optLong("timestampMs", 0L)
                )
            }
        }
    }

    private fun saveToDisk() {
        val file = storageFile ?: return
        runCatching {
            val arr = JSONArray().apply {
                _records.value.takeLast(150).forEach { r ->
                    put(JSONObject().apply {
                        put("id", r.id)
                        put("agentName", r.agentName)
                        put("intent", r.intent)
                        put("positive", r.positive)
                        put("note", r.note)
                        put("timestampMs", r.timestampMs)
                    })
                }
            }
            file.writeText(arr.toString(2))
        }
    }

    fun submitFeedback(agentName: String, intent: String, positive: Boolean, note: String = "") {
        _records.value = (listOf(
            FeedbackRecord(agentName = agentName, intent = intent, positive = positive, note = note.take(300))
        ) + _records.value).take(150)
        saveToDisk()
    }

    fun agentApprovalRate(agentName: String): Int? {
        val subset = _records.value.filter { it.agentName == agentName }
        if (subset.isEmpty()) return null
        return (subset.count { it.positive } * 100) / subset.size
    }
}
