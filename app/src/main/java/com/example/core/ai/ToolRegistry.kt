package com.example.core.ai

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class ToolRiskLevel(val label: String) {
    SAFE("SAFE"),
    REQUIRES_APPROVAL("APPROVAL")
}

data class ToolDescriptor(
    val id: String,
    val name: String,
    val category: String,
    val description: String,
    val keywords: List<String>,
    val intents: List<String>,
    val riskLevel: ToolRiskLevel,
    val enabled: Boolean = true
)

data class ToolExecutionRequest(
    val toolId: String,
    val input: String,
    val callerAgent: String = "QUEEN AI",
    val approved: Boolean = false
)

sealed interface ToolExecutionResult {
    data class Success(
        val toolId: String,
        val output: String,
        val durationMs: Long
    ) : ToolExecutionResult

    data class ApprovalRequired(
        val toolId: String,
        val toolName: String,
        val reason: String
    ) : ToolExecutionResult

    data class Failed(
        val toolId: String,
        val error: String,
        val isTransient: Boolean = false
    ) : ToolExecutionResult
}

/**
 * Central Tool Registry connected to QUEEN AI and the Supervisor Execution Engine.
 * Provides automatic tool discovery, risk classification, permission gating,
 * and safe execution wrapped around real ATLAS CORE services.
 */
class ToolRegistry(
    initialTools: List<ToolDescriptor> = defaultTools()
) {
    private val _tools = MutableStateFlow(initialTools)
    val tools: StateFlow<List<ToolDescriptor>> = _tools.asStateFlow()

    private val handlers = mutableMapOf<String, suspend (String) -> Result<String>>()

    fun registerTool(descriptor: ToolDescriptor, handler: (suspend (String) -> Result<String>)? = null) {
        _tools.update { current ->
            val without = current.filterNot { it.id == descriptor.id }
            (without + descriptor).sortedBy { it.category + it.name }
        }
        if (handler != null) {
            handlers[descriptor.id] = handler
        }
    }

    fun bindHandler(toolId: String, handler: suspend (String) -> Result<String>) {
        handlers[toolId] = handler
    }

    fun setToolEnabled(toolId: String, enabled: Boolean) {
        _tools.update { list ->
            list.map { if (it.id == toolId) it.copy(enabled = enabled) else it }
        }
    }

    fun getTool(toolId: String): ToolDescriptor? =
        _tools.value.firstOrNull { it.id == toolId }

    /**
     * Automatically discovers relevant enabled tools for a given prompt and classified intent.
     */
    fun discoverTools(
        query: String,
        intent: String? = null,
        maxResults: Int = 4
    ): List<ToolDescriptor> {
        val lower = query.lowercase()
        val tokens = lower.split(Regex("[^a-z0-9]+")).filter { it.length >= 2 }.toSet()

        return _tools.value
            .filter { it.enabled }
            .map { tool ->
                var score = 0
                if (intent != null && intent in tool.intents) score += 5
                for (kw in tool.keywords) {
                    if (kw in tokens || (kw.length >= 4 && kw in lower)) {
                        score += 3
                    }
                }
                if (tool.id.replace("_", " ") in lower) score += 4
                tool to score
            }
            .filter { it.second > 0 }
            .sortedByDescending { it.second }
            .take(maxResults)
            .map { it.first }
    }

    fun requiresApproval(request: ToolExecutionRequest): Boolean {
        val tool = getTool(request.toolId) ?: return true
        return tool.riskLevel == ToolRiskLevel.REQUIRES_APPROVAL && !request.approved
    }

    /**
     * Executes a registered tool safely. Unapproved sensitive tools are blocked
     * and return [ToolExecutionResult.ApprovalRequired].
     */
    suspend fun executeSafe(request: ToolExecutionRequest): ToolExecutionResult {
        val tool = getTool(request.toolId)
            ?: return ToolExecutionResult.Failed(request.toolId, "Unknown tool '${request.toolId}'.")

        if (!tool.enabled) {
            return ToolExecutionResult.Failed(tool.id, "Tool '${tool.name}' is currently disabled.")
        }

        if (requiresApproval(request)) {
            return ToolExecutionResult.ApprovalRequired(
                toolId = tool.id,
                toolName = tool.name,
                reason = "Sensitive tool '${tool.name}' (${tool.riskLevel.label}) requires operator approval before execution."
            )
        }

        val handler = handlers[tool.id]
            ?: return ToolExecutionResult.Failed(
                toolId = tool.id,
                error = "No live execution handler bound for '${tool.name}'."
            )

        val start = System.currentTimeMillis()
        return try {
            val result = handler(request.input)
            val elapsed = (System.currentTimeMillis() - start).coerceAtLeast(1L)
            result.fold(
                onSuccess = { output -> ToolExecutionResult.Success(tool.id, output, elapsed) },
                onFailure = { err ->
                    val msg = err.message ?: "Tool execution failed."
                    val transient = isTransientError(msg)
                    ToolExecutionResult.Failed(tool.id, msg, transient)
                }
            )
        } catch (e: Exception) {
            val msg = e.message ?: "Unexpected tool error."
            ToolExecutionResult.Failed(tool.id, msg, isTransientError(msg))
        }
    }

    private fun isTransientError(message: String): Boolean {
        val lower = message.lowercase()
        return listOf("timeout", "429", "503", "504", "temporar", "unavailable", "rate limit", "overloaded")
            .any { it in lower }
    }

    companion object {
        fun defaultTools(): List<ToolDescriptor> = listOf(
            ToolDescriptor(
                id = "memory_search",
                name = "Memory Vector Search",
                category = "Memory",
                description = "Runs hybrid vector & lexical search across persistent Memory Universe entries.",
                keywords = listOf("memory", "remember", "recall", "yaad", "note", "context", "history"),
                intents = listOf("MEMORY_OPERATION", "RESEARCH_ANALYSIS", "COMPLEX_REASONING"),
                riskLevel = ToolRiskLevel.SAFE
            ),
            ToolDescriptor(
                id = "memory_save",
                name = "Memory Vault Save",
                category = "Memory",
                description = "Saves a secret-checked persistent entry into Memory Universe.",
                keywords = listOf("save", "store", "remember", "yaad", "rakho", "persist"),
                intents = listOf("MEMORY_OPERATION"),
                riskLevel = ToolRiskLevel.SAFE
            ),
            ToolDescriptor(
                id = "workspace_list",
                name = "Workspace File Lister",
                category = "Files",
                description = "Lists files inside the sandboxed /workspace directory.",
                keywords = listOf("file", "files", "list", "workspace", "folder", "dikhao", "ls"),
                intents = listOf("TERMINAL_OPERATIONS", "SECURITY_AUDIT"),
                riskLevel = ToolRiskLevel.SAFE
            ),
            ToolDescriptor(
                id = "workspace_read",
                name = "Workspace File Reader",
                category = "Files",
                description = "Reads a text file confined strictly within /workspace.",
                keywords = listOf("read", "open", "padho", "cat", "file", "inspect"),
                intents = listOf("TERMINAL_OPERATIONS", "SOFTWARE_ENGINEERING"),
                riskLevel = ToolRiskLevel.SAFE
            ),
            ToolDescriptor(
                id = "workspace_write",
                name = "Workspace File Writer",
                category = "Files",
                description = "Creates or overwrites a file inside /workspace (requires operator approval).",
                keywords = listOf("write", "create", "banao", "likho", "save", "file", "script"),
                intents = listOf("TERMINAL_OPERATIONS", "SOFTWARE_ENGINEERING", "CREATIVE_DIRECTION", "VISUAL_DESIGN", "AUTOMATION_PLANNING"),
                riskLevel = ToolRiskLevel.REQUIRES_APPROVAL
            ),
            ToolDescriptor(
                id = "terminal_command",
                name = "Sandboxed Terminal",
                category = "Execution",
                description = "Runs a sandboxed ATLAS terminal command (requires operator approval).",
                keywords = listOf("terminal", "shell", "command", "chalao", "mkdir", "bash", "cli"),
                intents = listOf("TERMINAL_OPERATIONS", "SOFTWARE_ENGINEERING", "GITHUB_OPERATIONS"),
                riskLevel = ToolRiskLevel.REQUIRES_APPROVAL
            ),
            ToolDescriptor(
                id = "github_status",
                name = "GitHub Inspector",
                category = "Integrations",
                description = "Checks connected GitHub account and repository summary.",
                keywords = listOf("github", "repo", "repository", "issue", "commit", "pr", "ci"),
                intents = listOf("GITHUB_OPERATIONS"),
                riskLevel = ToolRiskLevel.SAFE
            ),
            ToolDescriptor(
                id = "browser_validate_url",
                name = "Browser URL Guard",
                category = "Research",
                description = "Validates and normalizes URLs against unsafe schemes before navigation.",
                keywords = listOf("url", "website", "web", "link", "browser", "http", "summarize"),
                intents = listOf("RESEARCH_ANALYSIS"),
                riskLevel = ToolRiskLevel.SAFE
            ),
            ToolDescriptor(
                id = "model_health_check",
                name = "Model Router Health",
                category = "Diagnostics",
                description = "Inspects configured cloud/local AI models, active default, and fallback readiness.",
                keywords = listOf("model", "provider", "ollama", "health", "latency", "switch", "fallback"),
                intents = listOf("MODEL_DIAGNOSTICS"),
                riskLevel = ToolRiskLevel.SAFE
            ),
            ToolDescriptor(
                id = "system_diagnostics",
                name = "System Diagnostics",
                category = "Diagnostics",
                description = "Checks network, auth, vault, memory index, and tool runtime health.",
                keywords = listOf("system", "status", "health", "security", "audit", "check", "diagnostics"),
                intents = listOf("SECURITY_AUDIT", "MODEL_DIAGNOSTICS", "AUTOMATION_PLANNING", "COMPLEX_REASONING"),
                riskLevel = ToolRiskLevel.SAFE
            ),
            ToolDescriptor(
                id = "eyes_analyze_screen",
                name = "EYES Screen Intelligence",
                category = "Operator",
                description = "Analyzes a user-approved MediaProjection screenshot for UI elements, errors, and video timelines.",
                keywords = listOf("screen", "eyes", "screenshot", "ui", "dekho", "timeline", "capture"),
                intents = listOf("SCREEN_ANALYSIS"),
                riskLevel = ToolRiskLevel.SAFE
            ),
            ToolDescriptor(
                id = "ears_analyze_audio",
                name = "EARS Audio Intelligence",
                category = "Operator",
                description = "Runs PCM16 DSP analysis for BPM, beat peaks, SNR, clipping, silence, speech, and music classification.",
                keywords = listOf("audio", "ears", "beat", "bpm", "music", "noise", "snr", "sunao", "mic"),
                intents = listOf("AUDIO_ANALYSIS"),
                riskLevel = ToolRiskLevel.SAFE
            ),
            ToolDescriptor(
                id = "hands_execute_action",
                name = "HANDS App Operator",
                category = "Operator",
                description = "Performs approval-gated click, type, or navigation actions via AtlasHandsAccessibilityService with Emergency Stop.",
                keywords = listOf("tap", "click", "type", "hands", "accessibility", "button", "dabao"),
                intents = listOf("PHONE_CONTROL"),
                riskLevel = ToolRiskLevel.REQUIRES_APPROVAL
            ),
            ToolDescriptor(
                id = "video_beat_sync_plan",
                name = "Video Beat-Sync Planner",
                category = "Operator",
                description = "Fuses EARS BPM/beats and EYES timeline context into an approval-gated video cut plan.",
                keywords = listOf("video", "edit", "sync", "cut", "transition", "reel", "beat"),
                intents = listOf("VIDEO_EDITING"),
                riskLevel = ToolRiskLevel.SAFE
            ),
            ToolDescriptor(
                id = "website_safety_check",
                name = "Website Safety Guard",
                category = "Safety",
                description = "Scores URLs against the DataStore blocked-domain list, HTTP, punycode, raw IP, and phishing patterns.",
                keywords = listOf("website", "phishing", "url", "link", "scam", "blocked", "domain"),
                intents = listOf("WEBSITE_SAFETY"),
                riskLevel = ToolRiskLevel.SAFE
            ),
            ToolDescriptor(
                id = "ai_call_start",
                name = "AI Voice Call Session",
                category = "Operator",
                description = "Starts an in-app two-way STT -> Gemini -> TTS voice session supporting Hinglish, Hindi, and English.",
                keywords = listOf("call", "voice", "talk", "baat", "hinglish", "hindi", "speak"),
                intents = listOf("AI_CALL"),
                riskLevel = ToolRiskLevel.SAFE
            )
        )
    }
}
