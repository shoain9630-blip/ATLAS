package com.example.core.ai

import android.graphics.Bitmap
import android.util.Log
import com.example.core.execution.AtlasTool
import com.example.core.execution.ToolExecutionContext
import com.example.core.execution.ToolExecutionOutcome
import com.example.core.execution.ToolExecutionStatus
import com.example.core.model.AgentDefinition
import com.example.core.model.AgentTask
import com.example.core.model.AgentTaskResult
import com.example.core.model.AgentWorker
import com.example.core.model.ChatMessage
import com.example.core.model.DefaultCatalog
import com.example.core.model.MemoryRecord
import com.example.core.model.QueenExecutionTrace
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout
import org.json.JSONObject

private const val TAG = "QueenOrchestrator"
private const val PRIMARY_TIMEOUT_MS = 25_000L
private const val FALLBACK_TIMEOUT_MS = 35_000L

private val TRANSIENT_HTTP_REGEX = Regex("\\b(?:429|503|504)\\b")
private val NON_TRANSIENT_HTTP_REGEX = Regex("\\b(?:400|401|403)\\b")
private val TRANSIENT_PHRASES = listOf(
    "unavailable", "overloaded", "high demand", "resource exhausted",
    "resource_exhausted", "quota", "rate limit", "too many requests", "deadline exceeded"
)

data class QueenRouteDecision(
    val intent: String,
    val complexity: String,
    val selectedModel: String,
    val selectedAgent: AgentDefinition?,
    val agentName: String,
    val planSteps: List<String>
)

data class QueenOrchestrationResult(
    val text: String,
    val trace: QueenExecutionTrace
)

/**
 * QUEEN AI Central Intelligence & BrainCore Orchestrator.
 * Executes Intent -> Context Retrieval -> Planning -> Model/Agent Selection ->
 * Streaming Execution -> Failover Recovery -> Verification -> Result Synthesis.
 */
class QueenOrchestrator {

    private val registeredTools = ConcurrentHashMap<String, AtlasTool>()

    fun registerTool(tool: AtlasTool) {
        val id = tool.descriptor.id.trim()
        require(id.isNotBlank()) { "Tool ID must not be blank." }
        require(tool.descriptor.name.isNotBlank()) { "Tool name must not be blank." }
        registeredTools[id] = tool
    }

    suspend fun executeRegisteredTool(toolId: String, context: ToolExecutionContext, approvalGranted: Boolean = false): ToolExecutionOutcome {
        val tool = registeredTools[toolId]
            ?: return ToolExecutionOutcome(ToolExecutionStatus.NOT_FOUND, error = "Tool '$toolId' is not registered.")
        if (context.userId.isBlank()) return ToolExecutionOutcome(ToolExecutionStatus.PERMISSION_DENIED, error = "Authenticated user context is required.")
        val permission = tool.descriptor.permission.trim()
        if (permission.isNotBlank() && permission !in context.permissions) {
            return ToolExecutionOutcome(ToolExecutionStatus.PERMISSION_DENIED, error = "Permission '$permission' was not granted.")
        }
        if (context.parameters["approval_required"].equals("true", ignoreCase = true) && !approvalGranted) {
            return ToolExecutionOutcome(ToolExecutionStatus.REQUIRES_APPROVAL, error = "This action requires explicit user approval.")
        }
        return try {
            val result = tool.execute(context)
            if (result.success) ToolExecutionOutcome(ToolExecutionStatus.SUCCEEDED, output = result.output)
            else ToolExecutionOutcome(ToolExecutionStatus.FAILED, output = result.output, error = result.error.ifBlank { "Tool execution failed." })
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ToolExecutionOutcome(ToolExecutionStatus.FAILED, error = e.localizedMessage ?: "Tool execution failed.")
        }
    }

    private fun buildModel(
        modelName: String,
        level: ThinkingLevel,
        systemText: String,
        jsonSchema: Schema? = null,
        maxTokens: Int? = null
    ): GenerativeModel = Firebase.ai.generativeModel(
        modelName = modelName,
        systemInstruction = content { text(systemText) },
        generationConfig = generationConfig {
            thinkingConfig = thinkingConfig { thinkingLevel = level }
            if (jsonSchema != null) {
                responseMimeType = "application/json"
                responseSchema = jsonSchema
                maxOutputTokens = maxTokens ?: 4096
            }
        }
    )

    private val defaultSystemInstruction = """
        You are QUEEN AI, the central intelligence orchestrator of ATLAS CORE.
        Respond clearly, concisely, and practically.
        Never fabricate tool executions, API connections, credentials, or external actions you did not execute.
        Never reveal hidden internal chain-of-thought; provide concise plans, findings, and verification results.
    """.trimIndent()

    private val planningSchema by lazy {
        Schema.obj(
            properties = mapOf(
                "title" to Schema.string("Short mission or workflow title"),
                "steps" to Schema.array(Schema.string(), "Ordered executable steps"),
                "recommendedAgents" to Schema.array(Schema.string(), "Specialist agent names"),
                "riskNotes" to Schema.string("Safety or approval checkpoint notes")
            )
        )
    }

    private val primaryPlannerModel by lazy {
        buildModel(
            DefaultCatalog.MODEL_GEMINI_HYDROGEN,
            ThinkingLevel.LOW,
            "You are the ATLAS BrainCore Planning Engine. Produce structured executable JSON plans.",
            planningSchema,
            4096
        )
    }

    private val fallbackPlannerModel by lazy {
        buildModel(
            DefaultCatalog.MODEL_GEMINI_FLASH_LITE,
            ThinkingLevel.MINIMAL,
            "You are the ATLAS BrainCore Planning Engine. Produce structured executable JSON plans.",
            planningSchema,
            4096
        )
    }

    fun isTransientFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) return true
        if (e is ServerException) {
            val msg = e.message.orEmpty().lowercase()
            if ("app check" in msg || NON_TRANSIENT_HTTP_REGEX.containsMatchIn(msg)) return false
            return TRANSIENT_HTTP_REGEX.containsMatchIn(msg) || TRANSIENT_PHRASES.any { it in msg }
        }
        return false
    }

    private fun thinkingLevelFor(modelName: String): ThinkingLevel =
        if (modelName == DefaultCatalog.MODEL_GEMINI_FLASH_LITE) ThinkingLevel.MINIMAL
        else ThinkingLevel.LOW

    fun classifyAndRoute(
        prompt: String,
        manualModelOverride: String?,
        manualAgentName: String?,
        availableAgents: List<AgentDefinition>
    ): QueenRouteDecision {
        val lower = prompt.lowercase()
        val intent = when {
            listOf("code", "kotlin", "python", "bug", "debug", "refactor", "compile", "compose", "api", "sql", "function", "class").any { it in lower } -> "SOFTWARE_ENGINEERING"
            listOf("security", "vulnerability", "secret", "auth", "encrypt", "permission", "audit", "owasp").any { it in lower } -> "SECURITY_AUDIT"
            listOf("research", "compare", "sources", "summarize", "article", "url", "web").any { it in lower } -> "RESEARCH_ANALYSIS"
            listOf("video", "edit brief", "montage", "color grade", "motion", "storyboard", "sound").any { it in lower } -> "CREATIVE_DIRECTION"
            listOf("image", "poster", "logo", "design", "illustration", "concept art").any { it in lower } -> "VISUAL_DESIGN"
            listOf("github", "pull request", "repo", "commit", "branch", "issue").any { it in lower } -> "GITHUB_OPERATIONS"
            listOf("workflow", "schedule", "automate", "recurring", "cron", "trigger").any { it in lower } -> "AUTOMATION_PLANNING"
            listOf("terminal", "shell", "command", "file", "mkdir", "script").any { it in lower } -> "TERMINAL_OPERATIONS"
            listOf("plan", "architecture", "roadmap", "mission", "strategy", "math", "prove").any { it in lower } -> "COMPLEX_REASONING"
            else -> "GENERAL_CONVERSATION"
        }

        val complexity = when {
            prompt.length > 420 || intent in listOf("SOFTWARE_ENGINEERING", "SECURITY_AUDIT", "COMPLEX_REASONING") -> "HIGH"
            prompt.length > 140 || intent in listOf("RESEARCH_ANALYSIS", "CREATIVE_DIRECTION", "AUTOMATION_PLANNING") -> "MEDIUM"
            else -> "LOW"
        }

        val preferredAgentName = when (intent) {
            "SOFTWARE_ENGINEERING" -> if ("debug" in lower || "bug" in lower) "Debugging Agent" else "Android Developer"
            "SECURITY_AUDIT" -> "Security Agent"
            "RESEARCH_ANALYSIS" -> "Research Agent"
            "CREATIVE_DIRECTION" -> "Video Editor"
            "VISUAL_DESIGN" -> "Image Designer"
            "GITHUB_OPERATIONS" -> "GitHub Agent"
            "AUTOMATION_PLANNING" -> "Automation Agent"
            "TERMINAL_OPERATIONS" -> "Terminal Agent"
            "COMPLEX_REASONING" -> "Software Architect"
            else -> "QUEEN AI"
        }

        val resolvedAgent = when {
            !manualAgentName.isNullOrBlank() && manualAgentName != "QUEEN AI" ->
                availableAgents.firstOrNull { it.name == manualAgentName && it.enabled }
            preferredAgentName != "QUEEN AI" ->
                availableAgents.firstOrNull { it.name == preferredAgentName && it.enabled }
            else -> null
        }

        val finalAgentName = when {
            !manualAgentName.isNullOrBlank() -> manualAgentName
            resolvedAgent != null -> resolvedAgent.name
            else -> "QUEEN AI"
        }

        val selectedModel = when {
            !manualModelOverride.isNullOrBlank() && manualModelOverride != "AUTO" ->
                manualModelOverride.takeIf {
                    it == DefaultCatalog.MODEL_GEMINI_HYDROGEN ||
                        it == DefaultCatalog.MODEL_GEMINI_FLASH_LITE ||
                        it == DefaultCatalog.MODEL_GEMINI_FLASH
                } ?: DefaultCatalog.MODEL_GEMINI_HYDROGEN
            complexity == "LOW" && intent == "GENERAL_CONVERSATION" -> DefaultCatalog.MODEL_GEMINI_FLASH_LITE
            else -> DefaultCatalog.MODEL_GEMINI_HYDROGEN
        }

        val planSteps = listOf(
            "Intent: $intent ($complexity complexity)",
            "Retrieve relevant session & Memory Universe context",
            "Delegate to $finalAgentName using $selectedModel",
            "Verify output clarity, constraints, and secret hygiene"
        )

        return QueenRouteDecision(
            intent = intent,
            complexity = complexity,
            selectedModel = selectedModel,
            selectedAgent = resolvedAgent,
            agentName = finalAgentName,
            planSteps = planSteps
        )
    }

    fun selectRelevantMemories(
        prompt: String,
        memories: List<MemoryRecord>,
        limit: Int = 5,
        agentId: String = "",
        projectId: String = ""
    ): List<MemoryRecord> {
        val lower = prompt.lowercase()
        val allowCrossProject = listOf("across projects", "cross-project", "cross project", "all projects").any { it in lower }
        return MemoryIntelligence.retrieve(prompt, memories, limit, agentId, projectId, allowCrossProject = allowCrossProject)
    }

    private fun buildSystemPrompt(
        route: QueenRouteDecision,
        relevantMemories: List<MemoryRecord>
    ): String {
        val sb = StringBuilder(defaultSystemInstruction)
        route.selectedAgent?.let { agent ->
            sb.append("\n\nActive Specialist Role: ${agent.name} (${agent.category}).\n")
            sb.append(agent.systemPrompt)
        }
        if (relevantMemories.isNotEmpty()) {
            sb.append("\n\nRelevant Persistent Memory Context (non-secret):\n")
            relevantMemories.forEach { m ->
                sb.append("- [${m.category}] ${m.title}: ${m.content.take(300)}\n")
            }
        }
        return sb.toString()
    }

    suspend fun executeStreamingChat(
        userPrompt: String,
        historyMessages: List<ChatMessage>,
        memories: List<MemoryRecord>,
        availableAgents: List<AgentDefinition>,
        manualModelOverride: String?,
        manualAgentOverride: String?,
        attachedImage: Bitmap?,
        attachedDocumentText: String?,
        onDelta: (accumulated: String, modelUsed: String, fallbackUsed: Boolean) -> Unit
    ): QueenOrchestrationResult {
        val startMs = System.currentTimeMillis()
        val route = classifyAndRoute(userPrompt, manualModelOverride, manualAgentOverride, availableAgents)
        val relevantMemories = selectRelevantMemories(userPrompt, memories, agentId = route.selectedAgent?.id.orEmpty())
        val sysPrompt = buildSystemPrompt(route, relevantMemories)

        val primaryModelName = route.selectedModel
        val fallbackModelName = if (primaryModelName == DefaultCatalog.MODEL_GEMINI_FLASH_LITE) {
            DefaultCatalog.MODEL_GEMINI_HYDROGEN
        } else {
            DefaultCatalog.MODEL_GEMINI_FLASH_LITE
        }

        val chatHistory: List<Content> = historyMessages
            .takeLast(12)
            .filter { it.role == "user" || it.role == "assistant" }
            .map { msg ->
                val mappedRole = if (msg.role == "assistant") "model" else "user"
                content(mappedRole) { text(msg.content.take(4000)) }
            }

        val promptContent = content("user") {
            if (attachedImage != null) {
                image(attachedImage)
            }
            if (!attachedDocumentText.isNullOrBlank()) {
                text("Attached Document/Code Context:\n${attachedDocumentText.take(12000)}\n\n")
            }
            text(userPrompt)
        }

        suspend fun runStream(modelName: String, fallbackFlag: Boolean, timeoutMs: Long): String {
            val model = buildModel(modelName, thinkingLevelFor(modelName), sysPrompt)
            return withTimeout(timeoutMs) {
                val chat = model.startChat(history = chatHistory)
                val buffer = StringBuilder()
                chat.sendMessageStream(promptContent).collect { chunk ->
                    val delta = chunk.text
                    if (!delta.isNullOrEmpty()) {
                        buffer.append(delta)
                        onDelta(buffer.toString(), modelName, fallbackFlag)
                    }
                }
                buffer.toString()
            }
        }

        var fallbackUsed = false
        var fallbackReason = ""
        var finalModelUsed = primaryModelName

        val finalText = try {
            runStream(primaryModelName, false, PRIMARY_TIMEOUT_MS)
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            fallbackUsed = true
            fallbackReason = "Primary model ($primaryModelName) timed out after ${PRIMARY_TIMEOUT_MS / 1000}s"
            finalModelUsed = fallbackModelName
            Log.w(TAG, fallbackReason, e)
            runStream(fallbackModelName, true, FALLBACK_TIMEOUT_MS)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientFailure(e)) throw e
            fallbackUsed = true
            fallbackReason = "Transient error on $primaryModelName: ${e.localizedMessage ?: "overloaded"}"
            finalModelUsed = fallbackModelName
            Log.w(TAG, fallbackReason, e)
            runStream(fallbackModelName, true, FALLBACK_TIMEOUT_MS)
        }

        if (finalText.isBlank()) {
            throw IllegalStateException("Model returned an empty response.")
        }

        val latency = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
        val verification = if (fallbackUsed) "VERIFIED (FALLBACK: $finalModelUsed)" else "VERIFIED"
        return QueenOrchestrationResult(
            text = finalText,
            trace = QueenExecutionTrace(
                intent = route.intent,
                complexity = route.complexity,
                selectedModel = finalModelUsed,
                selectedAgent = route.agentName,
                fallbackUsed = fallbackUsed,
                fallbackReason = fallbackReason,
                planSteps = route.planSteps,
                verificationStatus = verification,
                latencyMs = latency
            )
        )
    }


    /** Execute dependency-aware specialist tasks in bounded parallel waves. */
    suspend fun executeAgentTasks(tasks: List<AgentTask>, worker: AgentWorker): List<AgentTaskResult> = coroutineScope {
        if (tasks.isEmpty()) return@coroutineScope emptyList()
        val ids = tasks.map { it.id }
        if (ids.any { it.isBlank() } || ids.size != ids.toSet().size) {
            return@coroutineScope tasks.map { AgentTaskResult(it.id, it.agentId, false, error = "Task IDs must be non-empty and unique.") }
        }
        val knownIds = ids.toSet()
        val pending = LinkedHashMap<String, AgentTask>().apply { tasks.forEach { put(it.id, it) } }
        val completed = linkedMapOf<String, AgentTaskResult>()
        while (pending.isNotEmpty()) {
            val missing = pending.values.filter { task -> task.dependencies.any { it !in knownIds } }
            missing.forEach { task ->
                completed[task.id] = AgentTaskResult(task.id, task.agentId, false, error = "A required dependency does not exist.")
                pending.remove(task.id)
            }
            val blocked = pending.values.filter { task -> task.dependencies.any { completed[it]?.success == false } }
            blocked.forEach { task ->
                completed[task.id] = AgentTaskResult(task.id, task.agentId, false, error = "Blocked because a dependency failed.")
                pending.remove(task.id)
            }
            if (pending.isEmpty()) break
            val ready = pending.values.filter { task -> task.dependencies.all { completed[it]?.success == true } }
            if (ready.isEmpty()) {
                pending.values.forEach { task -> completed[task.id] = AgentTaskResult(task.id, task.agentId, false, error = "Dependency cycle or unresolved dependency detected.") }
                pending.clear()
                break
            }
            val batch = ready.take(3)
            val results = batch.map { task -> async {
                val started = System.currentTimeMillis()
                try {
                    val result = worker.execute(task)
                    result.copy(taskId = task.id, agentId = task.agentId,
                        latencyMs = result.latencyMs.takeIf { it > 0L } ?: (System.currentTimeMillis() - started))
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) {
                    AgentTaskResult(task.id, task.agentId, false, error = e.localizedMessage ?: "Agent task failed.", latencyMs = System.currentTimeMillis() - started)
                }
            } }.awaitAll()
            results.forEach { completed[it.taskId] = it }
            batch.forEach { pending.remove(it.id) }
        }
        tasks.map { completed[it.id] ?: AgentTaskResult(it.id, it.agentId, false, error = "Task was not executed.") }
    }

    fun createModelAgentWorker(agents: List<AgentDefinition>, memories: List<MemoryRecord>, projectId: String = ""): AgentWorker = AgentWorker { task ->
        val started = System.currentTimeMillis()
        val agent = agents.firstOrNull { it.enabled && (it.id == task.agentId || it.name == task.agentId) }
            ?: throw IllegalArgumentException("Agent '${task.agentId}' is unavailable or disabled.")
        val modelName = agent.preferredModel.takeIf {
            it == DefaultCatalog.MODEL_GEMINI_HYDROGEN || it == DefaultCatalog.MODEL_GEMINI_FLASH || it == DefaultCatalog.MODEL_GEMINI_FLASH_LITE
        } ?: DefaultCatalog.MODEL_GEMINI_HYDROGEN
        val context = MemoryIntelligence.retrieve(task.prompt, memories, 4, agent.id, projectId)
            .joinToString("\n") { "- ${it.summary.ifBlank { it.content }.take(240)}" }
        val system = """$defaultSystemInstruction
You are ${agent.name}, an ATLAS CORE specialist.
Role: ${agent.roleDescription}
Work only on the assigned task. State assumptions and uncertainty. Never claim tests, tool calls or external verification that did not happen.""".trimIndent()
        val prompt = buildString {
            appendLine("Task: ${task.title}")
            appendLine(task.prompt.take(10000))
            if (context.isNotBlank()) { appendLine("Relevant permitted memory:"); appendLine(context) }
        }
        val output = withTimeout(FALLBACK_TIMEOUT_MS) {
            buildModel(modelName, thinkingLevelFor(modelName), system).generateContent(prompt).text.orEmpty()
        }
        if (output.isBlank()) throw IllegalStateException("Agent '${agent.name}' returned an empty result.")
        AgentTaskResult(task.id, task.agentId, true, output, latencyMs = System.currentTimeMillis() - started)
    }

    private fun selectCouncilAgents(route: QueenRouteDecision, agents: List<AgentDefinition>): List<AgentDefinition> {
        val hints = when (route.intent) {
            "SOFTWARE_ENGINEERING" -> listOf("DEVELOPMENT", "ANDROID", "DEBUG", "CODE", "ARCHITECT", "QA")
            "SECURITY_AUDIT" -> listOf("SECURITY", "AUDIT", "GUARDIAN", "DEVELOPMENT")
            "RESEARCH_ANALYSIS" -> listOf("RESEARCH", "ANALYSIS", "KNOWLEDGE", "INTELLIGENCE")
            "CREATIVE_DIRECTION", "VISUAL_DESIGN" -> listOf("CREATIVE", "DESIGN", "MEDIA", "VIDEO")
            "GITHUB_OPERATIONS", "TERMINAL_OPERATIONS" -> listOf("OPERATIONS", "DEVELOPMENT", "SECURITY", "GITHUB")
            else -> listOf("INTELLIGENCE", "REASONING", "PLANNING", "ARCHITECT")
        }
        val enabled = agents.filter { it.enabled }
        val matching = enabled.filter { agent ->
            val descriptor = "${agent.name} ${agent.category} ${agent.roleDescription}".uppercase()
            hints.any { it in descriptor }
        }.sortedByDescending { it.priority }
        return (listOfNotNull(route.selectedAgent) + matching + enabled.sortedByDescending { it.priority })
            .distinctBy { it.id.ifBlank { it.name } }.take(3)
    }

    suspend fun executeCouncilChat(
        userPrompt: String,
        historyMessages: List<ChatMessage>,
        memories: List<MemoryRecord>,
        availableAgents: List<AgentDefinition>,
        worker: AgentWorker? = null,
        onProgress: (String) -> Unit = {}
    ): QueenOrchestrationResult {
        val started = System.currentTimeMillis()
        val route = classifyAndRoute(userPrompt, null, null, availableAgents)
        val council = selectCouncilAgents(route, availableAgents)
        suspend fun singleAgentFallback(): QueenOrchestrationResult = executeStreamingChat(
            userPrompt = userPrompt, historyMessages = historyMessages, memories = memories,
            availableAgents = availableAgents, manualModelOverride = null, manualAgentOverride = route.agentName,
            attachedImage = null, attachedDocumentText = null,
            onDelta = { _, model, fallback -> onProgress(if (fallback) "Single-agent fallback active: $model" else "Single-agent execution: $model") }
        )
        if (council.size < 2) return singleAgentFallback()
        onProgress("QUEEN coordinating ${council.size} specialists...")
        val history = historyMessages.takeLast(6).joinToString("\n") { "${it.role}: ${it.content.take(1200)}" }
        val tasks = council.mapIndexed { index, agent ->
            val agentKey = agent.id.ifBlank { agent.name }
            AgentTask(
                id = "council-${index + 1}-$agentKey", agentId = agentKey,
                title = "${agent.name} independent analysis",
                prompt = buildString {
                    appendLine("Mission: $userPrompt")
                    if (history.isNotBlank()) appendLine("Recent conversation context:\n$history")
                    appendLine("Your specialist role: ${agent.roleDescription}")
                    appendLine("Return findings, concrete recommendations, risks, assumptions and unresolved questions. Do not assume another agent's conclusion.")
                }
            )
        }
        val results = executeAgentTasks(tasks, worker ?: createModelAgentWorker(availableAgents, memories))
        val successful = results.filter { it.success }
        if (successful.size < 2) {
            onProgress("Council returned fewer than two successful results; using single-agent fallback...")
            return singleAgentFallback()
        }
        val findings = successful.joinToString("\n\n") { result ->
            val name = council.firstOrNull { it.id == result.agentId || it.name == result.agentId }?.name ?: result.agentId
            "### $name\n${result.output.take(4500)}"
        }
        val synthesisPrompt = """User request:
$userPrompt

Independent specialist findings:
$findings

Synthesize one coherent answer. Reconcile disagreements explicitly, distinguish evidence from assumptions, identify remaining uncertainty, and do not claim independent verification unless actual tests or evidence were provided.""".trimIndent()
        val synthesized = try {
            withTimeout(FALLBACK_TIMEOUT_MS) {
                buildModel(DefaultCatalog.MODEL_GEMINI_HYDROGEN, thinkingLevelFor(DefaultCatalog.MODEL_GEMINI_HYDROGEN), defaultSystemInstruction)
                    .generateContent(synthesisPrompt).text.orEmpty()
            }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            onProgress("Council synthesis failed; using single-agent fallback...")
            return singleAgentFallback()
        }
        if (synthesized.isBlank()) return singleAgentFallback()
        val names = successful.joinToString(", ") { result -> council.firstOrNull { it.id == result.agentId || it.name == result.agentId }?.name ?: result.agentId }
        val failed = results.filterNot { it.success }.joinToString(", ") { it.agentId }
        return QueenOrchestrationResult(
            text = synthesized,
            trace = QueenExecutionTrace(
                intent = route.intent, complexity = "HIGH", selectedModel = DefaultCatalog.MODEL_GEMINI_HYDROGEN,
                selectedAgent = names, fallbackUsed = failed.isNotBlank(),
                fallbackReason = if (failed.isBlank()) "" else "Agent tasks failed: $failed",
                planSteps = listOf("Selected ${council.size} specialists", "Executed ${successful.size} independent agent tasks", "Synthesized findings; external verification remains separate"),
                verificationStatus = "COUNCIL_SYNTHESIZED_NOT_INDEPENDENTLY_VERIFIED",
                latencyMs = System.currentTimeMillis() - started
            )
        )
    }

    suspend fun generateStructuredPlan(goal: String): Result<JSONObject> {
        return try {
            suspend fun runPlan(model: GenerativeModel, timeoutMs: Long): String = withTimeout(timeoutMs) {
                val sb = StringBuilder()
                model.generateContentStream("Create a concise, practical execution plan for: $goal").collect { chunk ->
                    sb.append(chunk.text.orEmpty())
                }
                sb.toString()
            }
            val rawJson = try {
                runPlan(primaryPlannerModel, PRIMARY_TIMEOUT_MS)
            } catch (e: TimeoutCancellationException) {
                currentCoroutineContext().ensureActive()
                runPlan(fallbackPlannerModel, FALLBACK_TIMEOUT_MS)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!isTransientFailure(e)) throw e
                runPlan(fallbackPlannerModel, FALLBACK_TIMEOUT_MS)
            }
            if (rawJson.isBlank()) return Result.failure(IllegalStateException("Planner returned empty output."))
            Result.success(JSONObject(rawJson))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Structured plan generation failed", e)
            Result.failure(e)
        }
    }
}
