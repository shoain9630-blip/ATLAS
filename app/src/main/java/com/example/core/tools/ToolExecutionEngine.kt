package com.example.core.tools

import java.io.File
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

enum class ToolRisk { READ_ONLY, WRITE, EXTERNAL, DESTRUCTIVE }
enum class ToolPermission { ALLOW, DENY, REQUIRE_APPROVAL }

data class ToolDefinition(
    val id: String, val name: String, val description: String, val category: String,
    val risk: ToolRisk, val requiredArguments: Set<String> = emptySet(), val custom: Boolean = false,
    val enabled: Boolean = true
)
data class ToolRequest(val toolId: String, val arguments: Map<String, String>, val requestedBy: String, val approvalId: String? = null)
data class ToolExecutionContext(val userId: String, val workspaceRoot: File, val attributes: Map<String, String> = emptyMap())
data class ToolExecutionResult(val executionId: String, val toolId: String, val success: Boolean, val output: String, val verified: Boolean, val error: String? = null)
fun interface ToolExecutor { suspend fun execute(context: ToolExecutionContext, arguments: Map<String, String>): Result<String> }
fun interface ToolPermissionPolicy { fun permissionFor(definition: ToolDefinition, request: ToolRequest): ToolPermission }
fun interface ToolApprovalStore {
    fun consume(approvalId: String, toolId: String, fingerprint: String, nowMs: Long): Boolean
    fun issue(toolId: String, fingerprint: String, approvedBy: String, expiresAtMs: Long): String? = null
}
fun interface ToolAuditSink { suspend fun record(event: String, executionId: String, toolId: String, detail: String) }

object ToolRequestFingerprint {
    fun of(arguments: Map<String, String>): String {
        val canonical = arguments.toSortedMap().entries.joinToString("\n") {
            it.key.length.toString() + ":" + it.key + it.value.length.toString() + ":" + it.value
        }
        return MessageDigest.getInstance("SHA-256")
            .digest(canonical.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }
}

class RiskBasedToolPermissionPolicy : ToolPermissionPolicy {
    override fun permissionFor(definition: ToolDefinition, request: ToolRequest): ToolPermission =
        when (definition.risk) {
            ToolRisk.READ_ONLY -> ToolPermission.ALLOW
            ToolRisk.WRITE, ToolRisk.EXTERNAL, ToolRisk.DESTRUCTIVE -> ToolPermission.REQUIRE_APPROVAL
        }
}

/** Allowlisted registry: model output can request tools but cannot create executable code. */
class ToolRegistry {
    private data class Entry(val definition: ToolDefinition, val executor: ToolExecutor)
    private val entries = ConcurrentHashMap<String, Entry>()

    fun register(definition: ToolDefinition, executor: ToolExecutor): Result<Unit> {
        if (!validDefinition(definition)) return Result.failure(IllegalArgumentException("Invalid tool definition."))
        if (entries.putIfAbsent(definition.id, Entry(definition, executor)) != null)
            return Result.failure(IllegalStateException("Tool already registered."))
        return Result.success(Unit)
    }

    fun replaceCustom(definition: ToolDefinition, executor: ToolExecutor): Result<Unit> {
        if (!definition.custom || !validDefinition(definition))
            return Result.failure(IllegalArgumentException("A valid custom tool definition is required."))
        val existing = entries[definition.id]
        if (existing != null && !existing.definition.custom)
            return Result.failure(IllegalArgumentException("A custom tool cannot replace a built-in tool."))
        entries[definition.id] = Entry(definition, executor)
        return Result.success(Unit)
    }

    fun removeCustom(toolId: String): Boolean {
        val entry = entries[toolId] ?: return false
        return entry.definition.custom && entries.remove(toolId, entry)
    }

    fun discover(query: String = "", category: String? = null): List<ToolDefinition> {
        val q = query.trim().lowercase()
        return entries.values.asSequence().map { it.definition }.filter { it.enabled }
            .filter { category.isNullOrBlank() || it.category.equals(category, true) }
            .filter { q.isBlank() || listOf(it.id, it.name, it.description, it.category).any { s -> q in s.lowercase() } }
            .sortedWith(compareBy<ToolDefinition> { it.category }.thenBy { it.name }).toList()
    }

    internal fun resolve(id: String): Pair<ToolDefinition, ToolExecutor>? =
        entries[id]?.let { it.definition to it.executor }

    private fun validDefinition(definition: ToolDefinition): Boolean =
        definition.id.isNotBlank() && definition.id.length <= 100 &&
            definition.id.all { it.isLetterOrDigit() || it in "._-" } &&
            definition.name.isNotBlank() && definition.name.length <= 120 &&
            definition.description.isNotBlank() && definition.description.length <= 1000 &&
            definition.category.isNotBlank() && definition.category.length <= 80 &&
            definition.requiredArguments.size <= 30 &&
            definition.requiredArguments.all { it.isNotBlank() && it.length <= 80 }
}

class ToolExecutionEngine(
    private val registry: ToolRegistry, private val policy: ToolPermissionPolicy,
    private val approvals: ToolApprovalStore, private val audit: ToolAuditSink,
    private val now: () -> Long = System::currentTimeMillis
) {
    fun requestApproval(request: ToolRequest, approvedBy: String, ttlMs: Long = 300_000L): String? {
        val resolved = registry.resolve(request.toolId) ?: return null
        if (!resolved.first.enabled || approvedBy.isBlank() ||
            policy.permissionFor(resolved.first, request) != ToolPermission.REQUIRE_APPROVAL) return null
        if (resolved.first.requiredArguments.any { request.arguments[it].isNullOrBlank() }) return null
        return approvals.issue(request.toolId, ToolRequestFingerprint.of(request.arguments),
            approvedBy, now() + ttlMs.coerceIn(1_000L, 900_000L))
    }

    suspend fun execute(context: ToolExecutionContext, request: ToolRequest): ToolExecutionResult {
        val id = UUID.randomUUID().toString()
        val resolved = registry.resolve(request.toolId)
        if (resolved == null || !resolved.first.enabled) {
            audit.record("REJECTED", id, request.toolId, "Tool unavailable.")
            return ToolExecutionResult(id, request.toolId, false, "", false, "Tool unavailable.")
        }
        val (definition, executor) = resolved
        val missing = definition.requiredArguments.filter { request.arguments[it].isNullOrBlank() }
        if (missing.isNotEmpty()) {
            val error = "Missing arguments: " + missing.joinToString()
            audit.record("REJECTED", id, definition.id, error)
            return ToolExecutionResult(id, definition.id, false, "", false, error)
        }
        val fingerprint = ToolRequestFingerprint.of(request.arguments)
        when (policy.permissionFor(definition, request)) {
            ToolPermission.DENY -> {
                audit.record("DENIED", id, definition.id, "Permission policy denied execution.")
                return ToolExecutionResult(id, definition.id, false, "", false, "Permission denied.")
            }
            ToolPermission.REQUIRE_APPROVAL -> {
                val approvalId = request.approvalId
                if (approvalId.isNullOrBlank() || !approvals.consume(approvalId, definition.id, fingerprint, now())) {
                    audit.record("AWAITING_APPROVAL", id, definition.id, "Explicit approval required.")
                    return ToolExecutionResult(id, definition.id, false, "", false, "Approval required for this exact action.")
                }
            }
            ToolPermission.ALLOW -> Unit
        }
        audit.record("STARTED", id, definition.id, "Execution started.")
        return try {
            val output = executor.execute(context, request.arguments).getOrThrow()
            if (output.isBlank()) {
                audit.record("VERIFICATION_FAILED", id, definition.id, "Empty executor result.")
                ToolExecutionResult(id, definition.id, false, output, false, "No verifiable result returned.")
            } else {
                audit.record("COMPLETED", id, definition.id, "Execution completed.")
                ToolExecutionResult(id, definition.id, true, output, true)
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            audit.record("CANCELLED", id, definition.id, "Execution cancelled.")
            throw e
        } catch (e: Exception) {
            val message = e.message?.take(500) ?: "Execution failed."
            audit.record("FAILED", id, definition.id, message)
            ToolExecutionResult(id, definition.id, false, "", false, message)
        }
    }
}

/** First-party tools are confined to the app-private workspace; no arbitrary shell execution. */
object WorkspaceTools {
    fun register(registry: ToolRegistry): Result<Unit> {
        val definitions = listOf(
            ToolDefinition("workspace.list", "List workspace files", "List entries in a workspace directory.", "workspace", ToolRisk.READ_ONLY, setOf("path")),
            ToolDefinition("workspace.read", "Read workspace file", "Read a text file in the workspace.", "workspace", ToolRisk.READ_ONLY, setOf("path")),
            ToolDefinition("workspace.write", "Write workspace file", "Create or replace a text file.", "workspace", ToolRisk.WRITE, setOf("path", "content")),
            ToolDefinition("workspace.delete", "Delete workspace item", "Delete a workspace item.", "workspace", ToolRisk.DESTRUCTIVE, setOf("path"))
        )
        val executors = listOf<ToolExecutor>(
            ToolExecutor { c, a -> safe(c.workspaceRoot, a.getValue("path")).map { f ->
                require(f.exists()) { "Path not found." }
                if (f.isFile) f.name else f.listFiles()?.sortedBy { it.name }?.joinToString("\n") { if (it.isDirectory) it.name + "/" else it.name }.orEmpty()
            } },
            ToolExecutor { c, a -> safe(c.workspaceRoot, a.getValue("path")).map { f ->
                require(f.exists() && f.isFile) { "File not found." }; f.readText().take(32_000)
            } },
            ToolExecutor { c, a -> safe(c.workspaceRoot, a.getValue("path")).map { f ->
                require(!f.isDirectory) { "Target is a directory." }
                val body = a.getValue("content"); require(body.length <= 100_000) { "Content exceeds 100 KB." }
                f.parentFile?.mkdirs(); f.writeText(body); "Wrote " + body.length + " characters."
            } },
            ToolExecutor { c, a -> safe(c.workspaceRoot, a.getValue("path")).map { f ->
                require(f.canonicalFile != c.workspaceRoot.canonicalFile) { "Workspace root cannot be deleted." }
                require(f.exists() && f.deleteRecursively()) { "Delete failed or target missing." }; "Deleted " + f.name
            } }
        )
        definitions.zip(executors).forEach { (d, e) ->
            val result = registry.register(d, e)
            if (result.isFailure) return result
        }
        return Result.success(Unit)
    }

    private fun safe(rootDir: File, raw: String): Result<File> = runCatching {
        require(raw.isNotBlank()) { "Path is required." }
        val root = rootDir.canonicalFile
        val target = File(root, raw.removePrefix("/workspace/").removePrefix("/")).canonicalFile
        require(target == root || target.path.startsWith(root.path + File.separator)) { "Path escapes workspace." }
        target
    }
}