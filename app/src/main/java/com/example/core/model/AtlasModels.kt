package com.example.core.model

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

enum class AtlasDestination(val route: String, val label: String) {
    HOME("home", "Home"),
    HISTORY("history", "Chat History"),
    PINNED("pinned", "Pinned Chats"),
    ARCHIVED("archived", "Archived Chats"),
    SEARCH("search", "Search"),
    MISSIONS("missions", "Missions"),
    AGENTS("agents", "Agents"),
    MODELS("models", "Model Center"),
    MEMORY("memory", "Memory"),
    PROJECTS("projects", "Projects"),
    FILES("files", "Files"),
    MEDIA_STUDIO("media_studio", "Media Studio"),
    AUTOMATION("automation", "Automation"),
    GITHUB("github", "GitHub"),
    TERMINAL("terminal", "Terminal"),
    BROWSER("browser", "Browser"),
    SETTINGS("settings", "Settings"),
    PROFILE("profile", "Profile"),
    SECURITY("security", "Security"),
    SYSTEM_STATUS("system_status", "System Status"),
    GENESIS_LAB("genesis_lab", "Genesis Lab"),
    HELP("help", "Help & Docs")
}

enum class IntegrationStatus(val label: String) {
    NOT_CONFIGURED("NOT CONFIGURED"),
    CONFIGURED("CONFIGURED"),
    CONNECTED("CONNECTED"),
    OPERATIONAL("OPERATIONAL"),
    DEGRADED("DEGRADED"),
    FAILED("FAILED"),
    REQUIRES_PERMISSION("REQUIRES PERMISSION")
}

enum class AgentCategory(val label: String) {
    INTELLIGENCE("Intelligence"),
    DEVELOPMENT("Development"),
    CREATIVE("Creative"),
    OPERATIONS("Operations")
}

enum class MemoryCategory(val label: String) {
    SHORT_TERM("Short-Term"),
    LONG_TERM("Long-Term"),
    WORKING("Working"),
    CONVERSATIONAL("Conversational"),
    PROJECT("Project"),
    AGENT("Agent"),
    KNOWLEDGE("Knowledge"),
    PREFERENCE("Preference")
}

enum class MissionStatus(val label: String) {
    QUEUED("QUEUED"),
    ACTIVE("ACTIVE"),
    PAUSED("PAUSED"),
    COMPLETED("COMPLETED"),
    FAILED("FAILED"),
    CANCELLED("CANCELLED")
}

enum class ProviderType(val label: String) {
    FIREBASE_AI("Firebase AI Logic"),
    OPENAI_COMPAT("OpenAI-Compatible"),
    QWEN_CLOUD("Qwen Cloud API"),
    LOCAL_SERVER("Local Inference"),
    OLLAMA("Ollama Server"),
    CUSTOM("Custom Adapter")
}

@Keep
@IgnoreExtraProperties
data class UserProfile(
    @DocumentId val id: String = "",
    val userId: String = "",
    val displayName: String = "Operator",
    val bio: String = "",
    val preferredModel: String = "gemini-4-hydrogen",
    val fallbackModel: String = "gemini-3.5-flash-lite",
    val themeMode: String = "DARK",
    val language: String = "en",
    val voiceEnabled: Boolean = true,
    val wakeWordLabel: String = "Hey ATLAS",
    val role: String = "operator",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class ChatSession(
    @DocumentId val id: String = "",
    val userId: String = "",
    val title: String = "New Session",
    val pinned: Boolean = false,
    val archived: Boolean = false,
    val activeModel: String = "gemini-4-hydrogen",
    val activeAgent: String = "QUEEN AI",
    val messageCount: Long = 0L,
    val lastMessagePreview: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class ChatMessage(
    @DocumentId val id: String = "",
    val userId: String = "",
    val role: String = "user",
    val content: String = "",
    val modelUsed: String = "gemini-4-hydrogen",
    val agentUsed: String = "QUEEN AI",
    val fallbackUsed: Boolean = false,
    val attachmentSummary: String = "",
    val planSummary: String = "",
    val verificationStatus: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class MemoryRecord(
    @DocumentId val id: String = "",
    val userId: String = "",
    val category: String = MemoryCategory.LONG_TERM.name,
    val title: String = "",
    val content: String = "",
    val tags: List<String> = emptyList(),
    val importance: Long = 5L,
    val sourceChatId: String = "",
    val relationLinks: List<String> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class MissionRecord(
    @DocumentId val id: String = "",
    val userId: String = "",
    val title: String = "",
    val goal: String = "",
    val status: String = MissionStatus.QUEUED.name,
    val assignedAgents: List<String> = emptyList(),
    val stepsSummary: String = "",
    val progress: Long = 0L,
    val errorReport: String = "",
    val executionSnapshotJson: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class AgentTaskRecord(
    @DocumentId val id: String = "",
    val userId: String = "",
    val title: String = "",
    val description: String = "",
    val agentId: String = "",
    val status: String = "QUEUED",
    val priority: Long = 5L,
    val ownerId: String = "QUEEN",
    val dependencies: List<String> = emptyList(),
    val resourceKeys: List<String> = emptyList(),
    val result: String = "",
    val verificationStatus: String = "NOT_RUN",
    val verificationSummary: String = "",
    val latencyMs: Long = 0L,
    val attempt: Long = 0L,
    val createdAt: Timestamp? = null,
    val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class AgentVersionRecord(
    @DocumentId val id: String = "",
    val userId: String = "",
    val agentId: String = "",
    val version: Long = 1L,
    val name: String = "",
    val roleDescription: String = "",
    val systemPrompt: String = "",
    val preferredModel: String = "",
    val published: Boolean = false,
    val createdAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class AgentMessageRecord(
    @DocumentId val id: String = "",
    val userId: String = "",
    val taskId: String = "",
    val fromAgentId: String = "",
    val toAgentId: String = "",
    val body: String = "",
    val messageType: String = "HANDOFF",
    val createdAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class AgentMemoryRecord(
    @DocumentId val id: String = "",
    val userId: String = "",
    val agentId: String = "",
    val memoryKey: String = "",
    val content: String = "",
    val createdAt: Timestamp? = null,
    val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class AgentDefinition(
    @DocumentId val id: String = "",
    val userId: String = "",
    val name: String = "",
    val category: String = AgentCategory.INTELLIGENCE.name,
    val roleDescription: String = "",
    val systemPrompt: String = "",
    val preferredModel: String = "gemini-4-hydrogen",
    val priority: Long = 5L,
    val enabled: Boolean = true,
    val customAgent: Boolean = false,
    val lastStatus: String = "READY",
    val runCount: Long = 0L,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class ProviderConfig(
    @DocumentId val id: String = "",
    val userId: String = "",
    val name: String = "",
    val providerType: String = ProviderType.OPENAI_COMPAT.name,
    val baseUrl: String = "",
    val modelId: String = "",
    val capability: String = "General",
    val status: String = IntegrationStatus.NOT_CONFIGURED.name,
    val defaultProvider: Boolean = false,
    val fallbackProvider: Boolean = false,
    val enabled: Boolean = true,
    val lastLatencyMs: Long = 0L,
    val lastError: String = "",
    val totalRequests: Long = 0L,
    val successfulRequests: Long = 0L,
    val consecutiveFailures: Long = 0L,
    val lastSuccessAtMillis: Long = 0L,
    val lastCheckedAtMillis: Long = 0L,
    val averageLatencyMs: Long = 0L,
    val uptimePercent: Double = 0.0,
    val benchmarkScorePercent: Double = 0.0,
    val lastBenchmarkAtMillis: Long = 0L,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class AutomationWorkflow(
    @DocumentId val id: String = "",
    val userId: String = "",
    val name: String = "",
    val triggerType: String = "MANUAL",
    val scheduleExpression: String = "",
    val naturalLanguagePrompt: String = "",
    val workflowSteps: String = "",
    val enabled: Boolean = true,
    val requireApproval: Boolean = true,
    val lastRunStatus: String = "READY",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class ProjectRecord(
    @DocumentId val id: String = "",
    val userId: String = "",
    val name: String = "",
    val description: String = "",
    val stack: String = "",
    val repoUrl: String = "",
    val status: String = "ACTIVE",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class AuditLog(
    @DocumentId val id: String = "",
    val userId: String = "",
    val category: String = "SYSTEM",
    val severity: String = "INFO",
    val title: String = "",
    val detail: String = "",
    val status: String = IntegrationStatus.OPERATIONAL.name,
    @ServerTimestamp val createdAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class ConnectedDevice(
    @DocumentId val id: String = "",
    val userId: String = "",
    val deviceName: String = "",
    val platform: String = "ANDROID",
    val status: String = "CONNECTED",
    val capabilities: String = "",
    @ServerTimestamp val lastSeenAt: Timestamp? = null,
    @ServerTimestamp val createdAt: Timestamp? = null
)

data class QueenExecutionTrace(
    val intent: String,
    val complexity: String,
    val selectedModel: String,
    val selectedAgent: String,
    val fallbackUsed: Boolean,
    val fallbackReason: String = "",
    val planSteps: List<String>,
    val verificationStatus: String,
    val latencyMs: Long
)

data class HealthCheckItem(
    val subsystem: String,
    val status: IntegrationStatus,
    val detail: String
)

data class TerminalEntry(
    val id: Long,
    val command: String,
    val output: String,
    val isError: Boolean,
    val workingDir: String,
    val timestampMs: Long
)

data class BrowserLogEntry(
    val timestampMs: Long,
    val action: String,
    val url: String,
    val detail: String
)

data class GitHubRepoSummary(
    val name: String,
    val fullName: String,
    val description: String,
    val privateRepo: Boolean,
    val defaultBranch: String,
    val language: String,
    val htmlUrl: String,
    val openIssues: Int
)

data class WatchlistProject(
    val name: String,
    val category: String,
    val purpose: String,
    val recommendation: String,
    val licenseNote: String
)
