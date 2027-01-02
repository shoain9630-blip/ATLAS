package com.example.core.ai

import android.graphics.Bitmap
import com.example.core.execution.AtlasTool
import com.example.core.execution.ToolExecutionContext
import org.json.JSONObject
import android.util.Log
import com.example.core.data.MemoryVectorVault
import com.example.core.model.AgentDefinition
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
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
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
    val planSteps: List<String>,
    val languageHint: String = "ENGLISH",
    val discoveredTools: List<String> = emptyList(),
    val confidence: Float = 0.5f
)

data class QueenOrchestrationResult(
    val text: String,
    val trace: QueenExecutionTrace
)

/**
 * QUEEN AI Central Intelligence & BrainCore Orchestrator.
 * Executes Intent (English/Hinglish) -> Vector Memory Retrieval -> Tool Discovery ->
 * Planning -> Model/Agent Selection -> Streaming Execution -> Retry & Failover Recovery ->
 * Verification -> Result Synthesis.
 */
class QueenOrchestrator(
    private val toolRegistry: ToolRegistry = ToolRegistry(),
    private val memoryVault: MemoryVectorVault = MemoryVectorVault()
) {
    /** Exposes an approved runtime tool to QUEEN discovery and delegates execution to its existing guarded handler. */
    fun registerTool(tool: AtlasTool, userId: String, workspaceRoot: String) {
        val source = tool.descriptor
        toolRegistry.registerTool(
            ToolDescriptor(
                id = source.id,
                name = source.name,
                category = "Tools",
                description = source.description,
                keywords = source.name.lowercase().split(Regex("\\s+")).filter { it.length > 1 },
                intents = listOf("TOOL_EXECUTION"),
                riskLevel = ToolRiskLevel.REQUIRES_APPROVAL
            )
        ) { raw ->
            runCatching {
                val json = JSONObject(raw)
                val parameters = buildMap {
                    val keys = json.keys()
                    while (keys.hasNext()) {
                        val key = keys.next()
                        put(key, json.opt(key)?.toString().orEmpty())
                    }
                }
                val result = tool.execute(
                    ToolExecutionContext(
                        userId = userId,
                        workspaceRoot = workspaceRoot,
                        parameters = parameters,
                        permissions = setOf(source.permission)
                    )
                )
                check(result.success) { result.error.ifBlank { result.output } }
                result.output
            }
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
        val classified = ChatIntentClassifier.classify(prompt)
        val intent = classified.intent
        val complexity = classified.complexity
        val preferredAgentName = classified.preferredAgentName
        val discoveredTools = toolRegistry.discoverTools(prompt, intent, maxResults = 3).map { it.id }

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

        val toolsLabel = if (discoveredTools.isEmpty()) "none" else discoveredTools.joinToString(", ")
        val planSteps = listOf(
            "Intent: $intent ($complexity • ${classified.languageHint.name})",
            "Vector Memory Universe retrieval & context check",
            "Discovered tools: $toolsLabel",
            "Delegate to $finalAgentName using $selectedModel",
            "Verify output clarity, constraints, and secret hygiene"
        )

        return QueenRouteDecision(
            intent = intent,
            complexity = complexity,
            selectedModel = selectedModel,
            selectedAgent = resolvedAgent,
            agentName = finalAgentName,
            planSteps = planSteps,
            languageHint = classified.languageHint.name,
            discoveredTools = discoveredTools,
            confidence = classified.confidence
        )
    }

    fun selectRelevantMemories(prompt: String, memories: List<MemoryRecord>, limit: Int = 5): List<MemoryRecord> {
        if (memories.isEmpty()) return emptyList()
        return memoryVault.hybridSearch(prompt, memories, limit = limit).map { it.record }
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
        if (route.discoveredTools.isNotEmpty()) {
            sb.append("\n\nDiscovered ATLAS Tools (do not claim executed unless operator ran them): ")
            sb.append(route.discoveredTools.joinToString(", "))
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
        val relevantMemories = selectRelevantMemories(userPrompt, memories)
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
            try {
                runStream(primaryModelName, false, PRIMARY_TIMEOUT_MS)
            } catch (e: CancellationException) {
                if (e is TimeoutCancellationException) throw e
                throw e
            } catch (e: Exception) {
                if (!isTransientFailure(e)) throw e
                Log.w(TAG, "Primary transient error; retrying once before failover", e)
                delay(350L)
                runStream(primaryModelName, false, PRIMARY_TIMEOUT_MS)
            }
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
        val report = OutputVerificationEngine.verify(
            prompt = userPrompt,
            output = finalText,
            fallbackUsed = fallbackUsed,
            toolsActuallyExecuted = false
        )
        val enrichedSteps = if (report.warnings.isEmpty()) route.planSteps
        else route.planSteps + report.warnings.map { "Verifier Note: $it" }

        return QueenOrchestrationResult(
            text = finalText,
            trace = QueenExecutionTrace(
                intent = route.intent,
                complexity = route.complexity,
                selectedModel = finalModelUsed,
                selectedAgent = route.agentName,
                fallbackUsed = fallbackUsed,
                fallbackReason = fallbackReason,
                planSteps = enrichedSteps,
                verificationStatus = report.statusLabel,
                latencyMs = latency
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
