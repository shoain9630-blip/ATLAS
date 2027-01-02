package com.example.core.tools

import android.content.Context
import com.example.core.ai.QueenOrchestrator
import com.example.core.execution.AtlasTool
import com.example.core.execution.ToolDescriptor
import com.example.core.execution.ToolResult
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

data class ToolExecutionAuditRecord(
    val event: String,
    val executionId: String,
    val toolId: String,
    val detail: String,
    val timestampMs: Long
)

class SharedPreferencesToolAuditSink(context: Context) : ToolAuditSink {
    private val prefs = context.applicationContext.getSharedPreferences("atlas_tool_execution_history", Context.MODE_PRIVATE)

    override suspend fun record(event: String, executionId: String, toolId: String, detail: String) {
        synchronized(this) {
            val records = readRecords()
            records.put(JSONObject()
                .put("event", event.take(40))
                .put("executionId", executionId.take(80))
                .put("toolId", toolId.take(100))
                .put("detail", detail.take(500))
                .put("timestampMs", System.currentTimeMillis()))
            val bounded = JSONArray()
            val start = (records.length() - MAX_RECORDS).coerceAtLeast(0)
            for (index in start until records.length()) bounded.put(records.getJSONObject(index))
            check(prefs.edit().putString(KEY_RECORDS, bounded.toString()).commit()) {
                "Could not persist tool audit record."
            }
        }
    }

    @Synchronized
    fun snapshot(): List<ToolExecutionAuditRecord> {
        val records = readRecords()
        return (0 until records.length()).mapNotNull { index ->
            records.optJSONObject(index)?.let { item ->
                ToolExecutionAuditRecord(
                    event = item.optString("event"),
                    executionId = item.optString("executionId"),
                    toolId = item.optString("toolId"),
                    detail = item.optString("detail"),
                    timestampMs = item.optLong("timestampMs")
                )
            }
        }.asReversed()
    }

    private fun readRecords(): JSONArray = runCatching {
        JSONArray(prefs.getString(KEY_RECORDS, "[]"))
    }.getOrDefault(JSONArray())

    private companion object {
        const val KEY_RECORDS = "records"
        const val MAX_RECORDS = 250
    }
}

data class PendingToolApproval(
    val id: String,
    val request: ToolRequest,
    val toolName: String,
    val createdAtMs: Long
)

/** QUEEN-connected allowlisted runtime with explicit approval and audit paths. */
class ToolRuntimeCoordinator(
    context: Context,
    private val queen: QueenOrchestrator,
    private val workspaceRoot: File,
    private val userId: String,
    private val gitHubService: GitHubService? = null,
    private val githubTokenProvider: () -> String? = { null }
) {
    val registry = ToolRegistry()
    private val audit = SharedPreferencesToolAuditSink(context)
    private val customPrefs = context.applicationContext.getSharedPreferences("atlas_custom_tool_registry", Context.MODE_PRIVATE)
    private val engine = ToolExecutionEngine(
        registry, RiskBasedToolPermissionPolicy(), SharedPreferencesToolApprovalStore(context), audit
    )
    private val executionContext = ToolExecutionContext(userId, workspaceRoot)
    private val _tools = MutableStateFlow<List<ToolDefinition>>(emptyList())
    val tools: StateFlow<List<ToolDefinition>> = _tools.asStateFlow()
    private val _pendingApprovals = MutableStateFlow<List<PendingToolApproval>>(emptyList())
    val pendingApprovals: StateFlow<List<PendingToolApproval>> = _pendingApprovals.asStateFlow()
    private val _history = MutableStateFlow(audit.snapshot())
    val history: StateFlow<List<ToolExecutionAuditRecord>> = _history.asStateFlow()

    init {
        require(userId.isNotBlank()) { "Authenticated user is required for the tool runtime." }
        WorkspaceTools.register(registry).getOrThrow()
        registerGitHubConnector()
        restoreCustomWorkspaceReaders()
        _tools.value = registry.discover()
        registry.discover().forEach(::connectToolToQueen)
    }

    private fun registerGitHubConnector() {
        val service = gitHubService ?: return
        fun token(): Result<String> = githubTokenProvider()?.takeIf { it.isNotBlank() }?.let { Result.success(it) }
            ?: Result.failure(IllegalStateException("Connect GitHub in ATLAS settings before using GitHub tools."))

        registry.register(
            ToolDefinition("github.verify_account", "Verify GitHub account", "Verify the connected GitHub account without exposing its token.", "github", ToolRisk.READ_ONLY),
            ToolExecutor { _, _ -> token().fold(
                onSuccess = { value -> service.verifyAccount(value).map { "Connected as @" + it.login + " • " + it.publicRepos + " public repositories." } },
                onFailure = { Result.failure(it) }
            ) }
        ).getOrThrow()
        registry.register(
            ToolDefinition("github.list_repositories", "List GitHub repositories", "List repositories visible to the connected GitHub account.", "github", ToolRisk.READ_ONLY),
            ToolExecutor { _, _ -> token().fold(
                onSuccess = { value -> service.listRepositories(value).map { repos ->
                    repos.take(30).joinToString("\n") { it.fullName + " • " + it.description.take(180) }.ifBlank { "No repositories found." }
                } },
                onFailure = { Result.failure(it) }
            ) }
        ).getOrThrow()
        registry.register(
            ToolDefinition("github.create_repository", "Create GitHub repository", "Create a repository in the connected GitHub account.", "github", ToolRisk.WRITE, setOf("name", "description", "private")),
            ToolExecutor { _, args -> token().fold(
                onSuccess = { value -> service.createRepository(value, args.getValue("name"), args.getValue("description"), args.getValue("private").toBoolean()).map { "Created " + it.fullName + " • " + it.htmlUrl } },
                onFailure = { Result.failure(it) }
            ) }
        ).getOrThrow()
        registry.register(
            ToolDefinition("github.create_issue", "Create GitHub issue", "Create an issue in a repository the connected account can access.", "github", ToolRisk.WRITE, setOf("full_name", "title", "body")),
            ToolExecutor { _, args -> token().fold(
                onSuccess = { value -> service.createIssue(value, args.getValue("full_name"), args.getValue("title"), args.getValue("body")) },
                onFailure = { Result.failure(it) }
            ) }
        ).getOrThrow()
    }

    fun discover(query: String = "", category: String? = null): List<ToolDefinition> =
        registry.discover(query, category)

    fun registerCustomTool(definition: ToolDefinition, executor: ToolExecutor): Result<Unit> {
        val custom = definition.copy(custom = true)
        val result = registry.replaceCustom(custom, executor)
        if (result.isSuccess) {
            connectToolToQueen(custom)
            _tools.value = registry.discover()
        }
        return result
    }

    /** Registers a persistent, read-only alias to one existing workspace text file. */
    fun registerCustomWorkspaceReader(name: String, rawPath: String): Result<ToolDefinition> = runCatching {
        val cleanName = name.trim().take(80)
        require(cleanName.isNotBlank()) { "Custom tool name is required." }
        val slug = cleanName.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').take(40)
        require(slug.isNotBlank()) { "Custom tool name must contain letters or numbers." }
        val relative = rawPath.trim().removePrefix("/workspace/").removePrefix("/")
        require(relative.isNotBlank() && relative.split('/').none { it == ".." }) { "Choose a file inside /workspace." }
        val root = workspaceRoot.canonicalFile
        val target = File(root, relative).canonicalFile
        require(target.path.startsWith(root.path + File.separator) && target.isFile && target.canRead()) {
            "Custom reader must point to a readable file inside /workspace."
        }
        val definition = ToolDefinition(
            id = "custom.workspace.read." + slug,
            name = cleanName,
            description = "Read-only custom tool for the approved workspace file " + relative,
            category = "custom",
            risk = ToolRisk.READ_ONLY,
            custom = true
        )
        val executor = ToolExecutor { context, _ -> runCatching {
            val currentRoot = context.workspaceRoot.canonicalFile
            val current = File(currentRoot, relative).canonicalFile
            require(current.path.startsWith(currentRoot.path + File.separator) && current.isFile && current.canRead()) {
                "Custom tool target is no longer a readable workspace file."
            }
            current.readText().take(32_000)
        } }
        registry.replaceCustom(definition, executor).getOrThrow()
        connectToolToQueen(definition)
        _tools.value = registry.discover()
        persistCustomWorkspaceReader(cleanName, relative, definition.id)
        definition
    }

    private fun restoreCustomWorkspaceReaders() {
        val saved = runCatching { JSONArray(customPrefs.getString(KEY_CUSTOM_READERS, "[]")) }.getOrDefault(JSONArray())
        for (index in 0 until saved.length()) {
            val item = saved.optJSONObject(index) ?: continue
            registerCustomWorkspaceReader(item.optString("name"), item.optString("path"))
        }
    }

    private fun persistCustomWorkspaceReader(name: String, path: String, id: String) {
        val saved = runCatching { JSONArray(customPrefs.getString(KEY_CUSTOM_READERS, "[]")) }.getOrDefault(JSONArray())
        val next = JSONArray()
        for (index in 0 until saved.length()) {
            val item = saved.optJSONObject(index) ?: continue
            if (item.optString("id") != id) next.put(item)
        }
        next.put(JSONObject().put("name", name).put("path", path).put("id", id))
        check(customPrefs.edit().putString(KEY_CUSTOM_READERS, next.toString()).commit()) {
            "Could not persist custom tool registration."
        }
    }

    suspend fun submit(toolId: String, arguments: Map<String, String>): ToolExecutionResult {
        val definition = registry.discover().firstOrNull { it.id == toolId }
            ?: return ToolExecutionResult(UUID.randomUUID().toString(), toolId, false, "", false, "Tool unavailable.")
        val request = ToolRequest(toolId, arguments.toMap(), userId)
        if (RiskBasedToolPermissionPolicy().permissionFor(definition, request) == ToolPermission.REQUIRE_APPROVAL) {
            val pending = PendingToolApproval(UUID.randomUUID().toString(), request, definition.name, System.currentTimeMillis())
            _pendingApprovals.value = _pendingApprovals.value + pending
            audit.record("AWAITING_APPROVAL", pending.id, toolId, "Approval requested for " + definition.name)
            refreshHistory()
            return ToolExecutionResult(pending.id, toolId, false, "", false, "Approval requested. Execution has not started.")
        }
        val result = engine.execute(executionContext, request)
        refreshHistory()
        return result
    }

    suspend fun approve(pendingId: String): ToolExecutionResult? {
        val pending = _pendingApprovals.value.firstOrNull { it.id == pendingId } ?: return null
        val token = engine.requestApproval(pending.request, userId) ?: return ToolExecutionResult(
            pending.id, pending.request.toolId, false, "", false, "Approval could not be issued."
        )
        _pendingApprovals.value = _pendingApprovals.value.filterNot { it.id == pendingId }
        val result = engine.execute(executionContext, pending.request.copy(approvalId = token))
        refreshHistory()
        return result
    }

    suspend fun deny(pendingId: String): Boolean {
        val pending = _pendingApprovals.value.firstOrNull { it.id == pendingId } ?: return false
        _pendingApprovals.value = _pendingApprovals.value.filterNot { it.id == pendingId }
        audit.record("DENIED_BY_USER", pending.id, pending.request.toolId, "User denied the pending tool request.")
        refreshHistory()
        return true
    }

    suspend fun executeWorkflow(steps: List<ToolWorkflowStep>): ToolWorkflowResult {
        val result = ToolWorkflowEngine(engine).execute(executionContext, steps)
        refreshHistory()
        return result
    }

    private fun refreshHistory() {
        _history.value = audit.snapshot()
    }

    private fun connectToolToQueen(definition: ToolDefinition) {
        if (registry.resolve(definition.id) == null) return
        queen.registerTool(object : AtlasTool {
            override val descriptor = ToolDescriptor(
                id = definition.id, name = definition.name, description = definition.description,
                permission = "tool.execute"
            )

            override suspend fun execute(context: com.example.core.execution.ToolExecutionContext): ToolResult {
                val args = context.parameters.filterKeys { it != "approval_token" && it != "approval_required" }
                val request = ToolRequest(definition.id, args, context.userId, context.parameters["approval_token"])
                val result = engine.execute(
                    ToolExecutionContext(
                        context.userId,
                        File(context.workspaceRoot.ifBlank { workspaceRoot.absolutePath }),
                        mapOf("missionId" to context.missionId)
                    ),
                    request
                )
                refreshHistory()
                return ToolResult(result.success, result.output, result.error.orEmpty())
            }
        }, userId, workspaceRoot.absolutePath)
    }

    private companion object {
        const val KEY_CUSTOM_READERS = "custom_workspace_readers"
    }
}

data class ToolWorkflowStep(
    val id: String,
    val title: String,
    val request: ToolRequest,
    val dependencies: List<String> = emptyList(),
    val maxAttempts: Int = 2
)
data class ToolWorkflowStepResult(
    val stepId: String,
    val success: Boolean,
    val attempts: Int,
    val execution: ToolExecutionResult?,
    val error: String = ""
)
data class ToolWorkflowResult(val steps: List<ToolWorkflowStepResult>) {
    val success: Boolean get() = steps.isNotEmpty() && steps.all { it.success }
}

/** Dependency-aware, bounded-retry workflow runner. Approval-required steps stop for user action. */
class ToolWorkflowEngine(private val engine: ToolExecutionEngine) {
    suspend fun execute(context: ToolExecutionContext, steps: List<ToolWorkflowStep>): ToolWorkflowResult = coroutineScope {
        if (steps.isEmpty()) return@coroutineScope ToolWorkflowResult(emptyList())
        val ids = steps.map { it.id }
        require(ids.all { it.isNotBlank() } && ids.size == ids.toSet().size) { "Workflow step IDs must be unique and non-empty." }
        val known = ids.toSet()
        require(steps.all { step -> step.dependencies.all { it in known && it != step.id } }) {
            "Workflow contains an unknown or self dependency."
        }

        val pending = steps.associateBy { it.id }.toMutableMap()
        val completed = linkedMapOf<String, ToolWorkflowStepResult>()
        while (pending.isNotEmpty()) {
            val blocked = pending.values.filter { step -> step.dependencies.any { dep -> completed[dep]?.success == false } }
            blocked.forEach { step ->
                completed[step.id] = ToolWorkflowStepResult(step.id, false, 0, null, "Blocked by a failed dependency.")
                pending.remove(step.id)
            }
            val ready = pending.values.filter { step -> step.dependencies.all { it in completed } }
            if (ready.isEmpty()) {
                if (pending.isNotEmpty()) {
                    pending.values.forEach { step ->
                        completed[step.id] = ToolWorkflowStepResult(step.id, false, 0, null, "Workflow dependency cycle detected.")
                    }
                    pending.clear()
                }
                continue
            }
            val wave = ready.map { step ->
                async {
                    var attempt = 0
                    var last: ToolExecutionResult? = null
                    val limit = step.maxAttempts.coerceIn(1, 3)
                    while (attempt < limit) {
                        attempt++
                        last = engine.execute(context, step.request)
                        if (last.success || last.error?.contains("Approval required", ignoreCase = true) == true) break
                    }
                    ToolWorkflowStepResult(step.id, last?.success == true, attempt, last, last?.error.orEmpty())
                }
            }.awaitAll()
            wave.forEach { result ->
                completed[result.stepId] = result
                pending.remove(result.stepId)
            }
        }
        ToolWorkflowResult(steps.map { completed.getValue(it.id) })
    }
}