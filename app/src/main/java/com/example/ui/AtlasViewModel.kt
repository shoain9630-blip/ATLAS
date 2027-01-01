package com.example.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.core.ai.ExternalProviderAdapter
import com.example.core.ai.MediaStudioAiEngine
import com.example.core.ai.MemoryIntelligence
import com.example.core.ai.ModelCenterRuntime
import com.example.core.ai.QueenOrchestrationResult
import com.example.core.ai.QueenOrchestrator
import com.example.core.ai.VoiceController
import com.example.core.data.AtlasFirestoreRepository
import com.example.core.data.WorkspacePrefsRepository
import com.example.core.data.TerminalSessionStore
import com.example.core.data.TerminalSessionRecord
import com.example.core.execution.*
import com.example.core.model.*
import com.example.core.security.GuardianVault
import com.example.core.tools.AtlasTerminalEngine
import com.example.core.tools.GitHubAccountInfo
import com.example.core.tools.GitHubService
import com.example.core.tools.ToolDefinition
import com.example.core.tools.PendingToolApproval
import com.example.core.tools.ToolExecutionAuditRecord
import com.example.core.tools.ToolRuntimeCoordinator
import com.example.core.tools.ToolWorkflowScheduler
import com.example.core.tools.ToolWorkflowStep
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

private const val TAG = "AtlasViewModel"

sealed interface MediaStudioState {
    data object Idle : MediaStudioState
    data object Loading : MediaStudioState
    data class Success(val bitmap: Bitmap, val prompt: String) : MediaStudioState
    data class Error(val message: String) : MediaStudioState
}

data class GitHubUiState(
    val status: IntegrationStatus = IntegrationStatus.NOT_CONFIGURED,
    val account: GitHubAccountInfo? = null,
    val repos: List<GitHubRepoSummary> = emptyList(),
    val isLoading: Boolean = false,
    val message: String? = null
)

data class PendingAttachment(
    val label: String,
    val imageBitmap: Bitmap? = null,
    val documentText: String? = null
)

class AtlasViewModel(
    appContext: Context,
    private val userId: String,
    private val repository: AtlasFirestoreRepository,
    val prefs: WorkspacePrefsRepository,
    val vault: GuardianVault,
    private val queen: QueenOrchestrator,
    private val providerAdapter: ExternalProviderAdapter,
    private val mediaEngine: MediaStudioAiEngine,
    private val gitHubService: GitHubService,
    val voiceController: VoiceController
) : ViewModel() {

    private val context = appContext.applicationContext
    private val modelCenterRuntime = ModelCenterRuntime()
    val terminalEngine = AtlasTerminalEngine(prefs.workspaceRoot)
    private val terminalSessionStore = TerminalSessionStore(context)
    private val toolRuntime = ToolRuntimeCoordinator(context, queen, prefs.workspaceRoot, userId, gitHubService) { vault.getSecret(GuardianVault.KEY_GITHUB_TOKEN) }
    private val toolWorkflowScheduler = ToolWorkflowScheduler(context)
    private val chatMissionScheduler = ChatMissionScheduler(context)
    private val chatMissionScheduler = ChatMissionScheduler(context)
    val registeredTools: StateFlow<List<ToolDefinition>> = toolRuntime.tools
    val pendingToolApprovals: StateFlow<List<PendingToolApproval>> = toolRuntime.pendingApprovals
    val toolExecutionHistory: StateFlow<List<ToolExecutionAuditRecord>> = toolRuntime.history
    private val _terminalSessions = MutableStateFlow<List<TerminalSessionRecord>>(emptyList())
    val terminalSessions: StateFlow<List<TerminalSessionRecord>> = _terminalSessions.asStateFlow()
    private val _activeTerminalSessionId = MutableStateFlow("")
    val activeTerminalSessionId: StateFlow<String> = _activeTerminalSessionId.asStateFlow()

    private var generationJob: Job? = null
    private var messageObserverJob: Job? = null

    private fun <T> safeListState(flow: Flow<List<T>>): StateFlow<List<T>> =
        flow
            .catch { error ->
                val fsErr = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (fsErr == null && error is CancellationException) throw error
                Log.e(TAG, "Stream error", fsErr ?: error)
                _statusBanner.value = (fsErr ?: error).localizedMessage ?: "Cloud sync unavailable."
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val profile: StateFlow<UserProfile?> = repository.observeProfile()
        .catch { error ->
            val fsErr = generateSequence(error) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>().firstOrNull()
            if (fsErr == null && error is CancellationException) throw error
            Log.e(TAG, "Profile stream error", fsErr ?: error)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), null)

    val chats: StateFlow<List<ChatSession>> = safeListState(repository.observeChats())
    val memories: StateFlow<List<MemoryRecord>> = safeListState(repository.observeMemories())
    val missions: StateFlow<List<MissionRecord>> = safeListState(repository.observeMissions())
    val agents: StateFlow<List<AgentDefinition>> = safeListState(repository.observeAgents())
    val providers: StateFlow<List<ProviderConfig>> = safeListState(repository.observeProviders())
    val automations: StateFlow<List<AutomationWorkflow>> = safeListState(repository.observeAutomations())
    val projects: StateFlow<List<ProjectRecord>> = safeListState(repository.observeProjects())
    val auditLogs: StateFlow<List<AuditLog>> = safeListState(repository.observeAuditLogs())

    init {
        // Expired short-term/working memories are pruned on app-session startup.
        viewModelScope.launch { repository.pruneExpiredMemories() }
    }
    val devices: StateFlow<List<ConnectedDevice>> = safeListState(repository.observeDevices())

    val themeMode: StateFlow<String> = prefs.themeMode
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), "DARK")
    val autoMemoryExtract: StateFlow<Boolean> = prefs.autoMemoryExtract
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), true)
    val requireTerminalApproval: StateFlow<Boolean> = prefs.requireTerminalApproval
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), true)
    val autoSpeakReplies: StateFlow<Boolean> = prefs.autoSpeakReplies
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), false)

    private val _currentDestination = MutableStateFlow(AtlasDestination.HOME)
    val currentDestination: StateFlow<AtlasDestination> = _currentDestination.asStateFlow()

    private val _activeChatId = MutableStateFlow<String?>(null)
    val activeChatId: StateFlow<String?> = _activeChatId.asStateFlow()

    private val _activeMessages = MutableStateFlow<List<ChatMessage>>(emptyList())
    val activeMessages: StateFlow<List<ChatMessage>> = _activeMessages.asStateFlow()

    private val _selectedModelOverride = MutableStateFlow("AUTO")
    val selectedModelOverride: StateFlow<String> = _selectedModelOverride.asStateFlow()

    private val _selectedAgentOverride = MutableStateFlow("QUEEN AI")
    val selectedAgentOverride: StateFlow<String> = _selectedAgentOverride.asStateFlow()

    private val _isGenerating = MutableStateFlow(false)
    val isGenerating: StateFlow<Boolean> = _isGenerating.asStateFlow()

    private val _streamingText = MutableStateFlow("")
    val streamingText: StateFlow<String> = _streamingText.asStateFlow()

    private val _streamingStatus = MutableStateFlow("")
    val streamingStatus: StateFlow<String> = _streamingStatus.asStateFlow()

    private val _lastTrace = MutableStateFlow<QueenExecutionTrace?>(null)
    val lastTrace: StateFlow<QueenExecutionTrace?> = _lastTrace.asStateFlow()
    private val _activeExecutionMission = MutableStateFlow<MissionSnapshot?>(null)
    val activeExecutionMission: StateFlow<MissionSnapshot?> = _activeExecutionMission.asStateFlow()

    private val _pendingAttachment = MutableStateFlow<PendingAttachment?>(null)
    val pendingAttachment: StateFlow<PendingAttachment?> = _pendingAttachment.asStateFlow()

    private val _isListeningVoice = MutableStateFlow(false)
    val isListeningVoice: StateFlow<Boolean> = _isListeningVoice.asStateFlow()

    private val _statusBanner = MutableStateFlow<String?>(null)
    val statusBanner: StateFlow<String?> = _statusBanner.asStateFlow()

    private val _mediaState = MutableStateFlow<MediaStudioState>(MediaStudioState.Idle)
    val mediaState: StateFlow<MediaStudioState> = _mediaState.asStateFlow()

    private val _videoBriefOutput = MutableStateFlow("")
    val videoBriefOutput: StateFlow<String> = _videoBriefOutput.asStateFlow()

    private val _gitHubState = MutableStateFlow(GitHubUiState())
    val gitHubState: StateFlow<GitHubUiState> = _gitHubState.asStateFlow()

    private val _terminalDir = MutableStateFlow(prefs.workspaceRoot)
    val terminalDir: StateFlow<File> = _terminalDir.asStateFlow()

    private val _terminalHistory = MutableStateFlow<List<TerminalEntry>>(
        listOf(
            TerminalEntry(
                0L, "status",
                "ATLAS CORE Sandboxed Terminal ready at /workspace. Type 'help' for built-in commands.",
                false, "/workspace", System.currentTimeMillis()
            )
        )
    )
    val terminalHistory: StateFlow<List<TerminalEntry>> = _terminalHistory.asStateFlow()

    private val _browserLogs = MutableStateFlow<List<BrowserLogEntry>>(emptyList())
    val browserLogs: StateFlow<List<BrowserLogEntry>> = _browserLogs.asStateFlow()

    private val _workspaceFiles = MutableStateFlow<List<File>>(emptyList())
    val workspaceFiles: StateFlow<List<File>> = _workspaceFiles.asStateFlow()

    private val _healthItems = MutableStateFlow<List<HealthCheckItem>>(emptyList())
    val healthItems: StateFlow<List<HealthCheckItem>> = _healthItems.asStateFlow()

    private val _genesisOutput = MutableStateFlow("")
    val genesisOutput: StateFlow<String> = _genesisOutput.asStateFlow()

    init {
        restoreTerminalSessions()
        registerTerminalTool()
        viewModelScope.launch {
            val displayName = Firebase.auth.currentUser?.displayName ?: "Operator"
            repository.ensureWorkspaceBootstrapped(displayName)
            refreshWorkspaceFiles()
            runSystemHealthCheck()
            if (vault.hasSecret(GuardianVault.KEY_GITHUB_TOKEN)) {
                refreshGitHub()
            }
        }
    }

    override fun onCleared() {
        generationJob?.cancel()
        messageObserverJob?.cancel()
        voiceController.release()
        super.onCleared()
    }

    fun navigateTo(destination: AtlasDestination) {
        _currentDestination.value = destination
        if (destination == AtlasDestination.FILES || destination == AtlasDestination.PROJECTS) {
            refreshWorkspaceFiles()
        }
        if (destination == AtlasDestination.SYSTEM_STATUS) {
            runSystemHealthCheck()
        }
    }

    fun clearBanner() {
        _statusBanner.value = null
    }

    fun showBanner(msg: String) {
        _statusBanner.value = msg
    }

    fun setModelOverride(model: String) {
        _selectedModelOverride.value = model
    }

    fun setAgentOverride(agentName: String) {
        _selectedAgentOverride.value = agentName
    }

    // --- Chat Management ---
    fun startNewChat() {
        generationJob?.cancel()
        _isGenerating.value = false
        _streamingText.value = ""
        _streamingStatus.value = ""
        _lastTrace.value = null
        _activeChatId.value = null
        _activeMessages.value = emptyList()
        messageObserverJob?.cancel()
        _currentDestination.value = AtlasDestination.HOME
    }

    fun openChat(chatId: String) {
        if (_activeChatId.value == chatId && _currentDestination.value == AtlasDestination.HOME) return
        _activeChatId.value = chatId
        _currentDestination.value = AtlasDestination.HOME
        messageObserverJob?.cancel()
        messageObserverJob = viewModelScope.launch {
            repository.observeMessages(chatId)
                .catch { error ->
                    val fsErr = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>().firstOrNull()
                    if (fsErr == null && error is CancellationException) throw error
                    _statusBanner.value = "Could not load conversation messages."
                }
                .collect { msgs ->
                    _activeMessages.value = msgs
                }
        }
    }

    fun renameChat(chatId: String, newTitle: String) {
        viewModelScope.launch {
            repository.updateChat(chatId, mapOf("title" to newTitle.trim().take(200)))
        }
    }

    fun togglePinChat(chat: ChatSession) {
        viewModelScope.launch {
            repository.updateChat(chat.id, mapOf("pinned" to !chat.pinned))
        }
    }

    fun toggleArchiveChat(chat: ChatSession) {
        viewModelScope.launch {
            repository.updateChat(chat.id, mapOf("archived" to !chat.archived))
        }
    }

    fun deleteChat(chatId: String) {
        viewModelScope.launch {
            repository.deleteChat(chatId)
            if (_activeChatId.value == chatId) startNewChat()
        }
    }

    fun attachImageFromUri(uri: Uri) {
        viewModelScope.launch {
            val bitmap = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
                }.getOrNull()
            }
            if (bitmap != null) {
                // Scale down to keep inline payload compact and fast
                val maxSide = 1280
                val scale = minOf(1f, maxSide.toFloat() / maxOf(bitmap.width, bitmap.height).coerceAtLeast(1))
                val scaled = if (scale < 1f) {
                    Bitmap.createScaledBitmap(bitmap, (bitmap.width * scale).toInt(), (bitmap.height * scale).toInt(), true)
                } else bitmap
                _pendingAttachment.value = PendingAttachment("Image attached (${scaled.width}x${scaled.height})", imageBitmap = scaled)
            } else {
                _statusBanner.value = "Failed to decode selected image."
            }
        }
    }

    fun attachDocumentFromUri(uri: Uri) {
        viewModelScope.launch {
            val text = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText().take(12000) }
                }.getOrNull()
            }
            if (!text.isNullOrBlank()) {
                _pendingAttachment.value = PendingAttachment("Document attached (${text.length} chars)", documentText = text)
            } else {
                _statusBanner.value = "Selected file is empty or unreadable as text."
            }
        }
    }

    fun clearAttachment() {
        _pendingAttachment.value = null
    }

    fun sendMessage(rawPrompt: String) {
        val prompt = rawPrompt.trim()
        if (prompt.isBlank() || _isGenerating.value) return
        val attachment = _pendingAttachment.value
        _pendingAttachment.value = null

        val currentMessages = _activeMessages.value
        val routePreview = queen.classifyAndRoute(
            prompt, _selectedModelOverride.value, _selectedAgentOverride.value, agents.value
        )

        generationJob?.cancel()
        generationJob = viewModelScope.launch {
            _isGenerating.value = true
            _streamingText.value = ""
            _streamingStatus.value = "QUEEN routing -> ${routePreview.agentName} (${routePreview.selectedModel})..."
            try {
                val chatId = _activeChatId.value ?: repository.createChat(
                    title = prompt.take(48).ifBlank { "New Session" },
                    model = routePreview.selectedModel,
                    agent = routePreview.agentName
                ).getOrElse {
                    _statusBanner.value = "Failed to create session: ${it.localizedMessage}"
                    _isGenerating.value = false
                    return@launch
                }.also { createdId ->
                    openChat(createdId)
                }

                repository.addMessage(
                    chatId = chatId,
                    role = "user",
                    content = prompt,
                    modelUsed = routePreview.selectedModel,
                    agentUsed = routePreview.agentName,
                    attachmentSummary = attachment?.label
                )

                if (attachment == null && ChatIntentClassifier.isActionRequest(prompt)) {
                    val mission = createExecutionMission(
                        goal = prompt,
                        steps = listOf("QUEEN planning", "Specialist agent execution", "Result verification")
                    ).getOrElse { throw it }
                    chatMissionScheduler.enqueue(chatId, mission.id, prompt)
                    repository.addMessage(
                        chatId = chatId,
                        role = "system",
                        content = "Task queued for background QUEEN execution. Mission: ${mission.id}. Progress and the final result will appear in this chat.",
                        modelUsed = routePreview.selectedModel,
                        agentUsed = "QUEEN AI",
                        planSummary = "QUEUED; WorkManager owns execution; no agent step has started yet.",
                        verificationStatus = "QUEUED"
                    )
                    _streamingStatus.value = "Task queued for background execution..."
                    _statusBanner.value = "Task queued. QUEEN will report progress in this chat."
                    return@launch
                }

                if (attachment == null && ChatIntentClassifier.isActionRequest(prompt)) {
                    val mission = createExecutionMission(prompt, listOf("QUEEN planning", "Specialist agent execution", "Result verification")).getOrElse { throw it }
                    chatMissionScheduler.enqueue(chatId, mission.id, prompt)
                    repository.addMessage(chatId, "system", "Task queued for background QUEEN execution. Mission: ${mission.id}. Progress and the final result will appear in this chat.", routePreview.selectedModel, "QUEEN AI", planSummary = "QUEUED; WorkManager owns execution; no agent step has started yet.", verificationStatus = "QUEUED")
                    _streamingStatus.value = "Task queued for background execution..."
                    _statusBanner.value = "Task queued. QUEEN will report progress in this chat."
                    return@launch
                }

                val externalCandidates = ModelCenterRuntime.orderedProviders(
                    providers.value,
                    _selectedModelOverride.value
                )
                val modelCenterResult = if (attachment?.imageBitmap == null && externalCandidates.isNotEmpty()) {
                    _streamingStatus.value = "Model Center routing across ${externalCandidates.size} provider(s)..."
                    modelCenterRuntime.generate(
                        prompt = buildString {
                            currentMessages.takeLast(8).forEach { message ->
                                appendLine("${message.role}: ${message.content}")
                            }
                            appendLine("user: $prompt")
                            attachment?.documentText?.takeIf { it.isNotBlank() }?.let { appendLine("Attached document:\n$it") }
                        },
                        candidates = externalCandidates,
                        apiKeyFor = { providerId -> vault.getSecret(GuardianVault.providerKeySlot(providerId)) },
                        onAttempt = { providerName -> _streamingStatus.value = "Trying $providerName..." }
                    ).getOrElse { error ->
                        _statusBanner.value = "Configured providers unavailable; QUEEN cloud fallback: ${error.localizedMessage ?: "request failed"}"
                        null
                    }
                } else null

                val result = if (modelCenterResult != null) {
                    repository.updateProvider(
                        modelCenterResult.providerId,
                        mapOf(
                            "status" to IntegrationStatus.OPERATIONAL.name,
                            "lastLatencyMs" to modelCenterResult.trace.latencyMs,
                            "lastError" to ""
                        )
                    )
                    _streamingText.value = modelCenterResult.text
                    QueenOrchestrationResult(modelCenterResult.text, modelCenterResult.trace)
                } else {
                    val useCouncil = routePreview.complexity == "HIGH" && attachment == null &&
                        _selectedAgentOverride.value == "QUEEN AI" && agents.value.count { it.enabled } >= 2
                    if (useCouncil) {
                        queen.executeCouncilChat(
                            userPrompt = prompt,
                            historyMessages = currentMessages,
                            memories = memories.value,
                            availableAgents = agents.value,
                            onProgress = { _streamingStatus.value = it }
                        ).also { _streamingText.value = it.text }
                    } else {
                        queen.executeStreamingChat(
                            userPrompt = prompt,
                            historyMessages = currentMessages,
                            memories = memories.value,
                            availableAgents = agents.value,
                            manualModelOverride = _selectedModelOverride.value,
                            manualAgentOverride = _selectedAgentOverride.value,
                            attachedImage = attachment?.imageBitmap,
                            attachedDocumentText = attachment?.documentText,
                            onDelta = { accumulated, modelUsed, fallback ->
                                _streamingText.value = accumulated
                                _streamingStatus.value = if (fallback) "Fallback active: streaming from $modelUsed..." else "Streaming from $modelUsed..."
                            }
                        )
                    }
                }

                _lastTrace.value = result.trace
                val planText = buildString {
                    appendLine("Intent: ${result.trace.intent} Ã¢ÂÂ¢ Complexity: ${result.trace.complexity}")
                    appendLine("Latency: ${result.trace.latencyMs}ms")
                    if (result.trace.fallbackUsed) appendLine("Fallback: ${result.trace.fallbackReason}")
                    result.trace.planSteps.forEachIndexed { idx, s -> appendLine("${idx + 1}. $s") }
                }.trim()

                repository.addMessage(
                    chatId = chatId,
                    role = "assistant",
                    content = result.text,
                    modelUsed = result.trace.selectedModel,
                    agentUsed = result.trace.selectedAgent,
                    fallbackUsed = result.trace.fallbackUsed,
                    planSummary = planText,
                    verificationStatus = result.trace.verificationStatus
                )

                // Update agent stats if a council agent was selected
                val completedAgentNames = result.trace.selectedAgent.split(",").map { it.trim() }.filter { it.isNotBlank() }.toSet()
                agents.value.filter { it.name in completedAgentNames }.forEach { ag ->
                    repository.updateAgent(ag.id, mapOf("lastStatus" to "COMPLETED", "runCount" to (ag.runCount + 1L)))
                }

                repository.appendAuditLog(
                    category = "MODEL",
                    severity = if (result.trace.fallbackUsed) "WARN" else "INFO",
                    title = "QUEEN Execution (${result.trace.intent})",
                    detail = "Model: ${result.trace.selectedModel} | Agent: ${result.trace.selectedAgent} | ${result.trace.latencyMs}ms",
                    status = result.trace.verificationStatus
                )

                if (autoSpeakReplies.value) {
                    voiceController.speak(result.text)
                }

                if (autoMemoryExtract.value && !vault.containsLikelySecret(prompt)) {
                    val candidate = MemoryIntelligence.extractCandidate(
                        text = prompt,
                        sourceChatId = chatId,
                        agentId = agents.value.firstOrNull { it.name == result.trace.selectedAgent }?.id.orEmpty()
                    )
                    if (candidate != null) {
                        val duplicate = MemoryIntelligence.findDuplicate(candidate, memories.value)
                        if (duplicate != null) {
                            repository.updateMemory(duplicate.copy(
                                title = candidate.title,
                                content = candidate.content,
                                category = candidate.category,
                                tags = (duplicate.tags + candidate.tags).distinct().take(10),
                                importance = maxOf(duplicate.importance, candidate.importance),
                                summary = candidate.summary,
                                fingerprint = candidate.fingerprint,
                                expiresAtEpochMs = candidate.expiresAtEpochMs,
                                sourceChatId = chatId
                            ))
                        } else {
                            repository.saveMemory(MemoryRecord(
                                userId = userId,
                                category = candidate.category,
                                title = candidate.title,
                                content = candidate.content,
                                tags = candidate.tags,
                                importance = candidate.importance,
                                sourceChatId = chatId,
                                projectId = candidate.projectId,
                                agentId = candidate.agentId,
                                privacy = candidate.privacy,
                                summary = candidate.summary,
                                expiresAtEpochMs = candidate.expiresAtEpochMs,
                                fingerprint = candidate.fingerprint
                            ))
                        }
                    }
                }
            } catch (e: CancellationException) {
                _streamingStatus.value = "Generation stopped."
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "QUEEN generation error", e)
                val msg = e.localizedMessage ?: "AI generation failed."
                _statusBanner.value = msg
                _activeChatId.value?.let { cid ->
                    repository.addMessage(
                        chatId = cid,
                        role = "system",
                        content = "Execution Error: $msg",
                        modelUsed = routePreview.selectedModel,
                        agentUsed = routePreview.agentName,
                        verificationStatus = "FAILED"
                    )
                }
                repository.appendAuditLog(
                    category = "MODEL",
                    severity = "ERROR",
                    title = "QUEEN Generation Failure",
                    detail = msg,
                    status = IntegrationStatus.FAILED.name
                )
            } finally {
                _isGenerating.value = false
                _streamingText.value = ""
            }
        }
    }


    private fun registerTerminalTool() {
        queen.registerTool(object : AtlasTool {
            override val descriptor = ToolDescriptor(
                id = "terminal.workspace", name = "ATLAS Workspace Terminal",
                description = "Executes commands in the built-in workspace-confined terminal.",
                permission = "terminal.execute"
            )
            override suspend fun execute(context: ToolExecutionContext): ToolResult {
                val command = context.parameters["command"].orEmpty()
                if (command.isBlank()) return ToolResult(false, error = "Terminal command is empty.")
                val workingDir = File(context.parameters["working_dir"] ?: context.workspaceRoot)
                val result = terminalEngine.execute(command, workingDir, agents.value, providers.value, memories.value.size, missions.value.size)
                val nextHistory = if (result.shouldClear) emptyList() else (_terminalHistory.value + result.entry).takeLast(300)
                _terminalDir.value = result.newWorkingDir
                _terminalHistory.value = nextHistory
                persistActiveTerminalSession(result.newWorkingDir, nextHistory)
                refreshWorkspaceFiles()
                return ToolResult(!result.entry.isError, output = if (result.entry.isError) "" else result.entry.output,
                    error = if (result.entry.isError) result.entry.output else "")
            }
        })
    }

    fun submitToolRequest(toolId: String, arguments: Map<String, String>) = viewModelScope.launch {
        val result = toolRuntime.submit(toolId, arguments)
        _statusBanner.value = if (result.success && result.verified) "Tool " + result.toolId + " completed and returned a verifiable result." else result.error ?: "Tool request submitted."
    }

    fun approveToolRequest(requestId: String) = viewModelScope.launch {
        val result = toolRuntime.approve(requestId)
        _statusBanner.value = when {
            result == null -> "Approval request is no longer available."
            result.success && result.verified -> "Approved tool " + result.toolId + " executed successfully."
            else -> result.error ?: "Approved tool execution failed."
        }
    }

    fun denyToolRequest(requestId: String) = viewModelScope.launch {
        _statusBanner.value = if (toolRuntime.deny(requestId)) "Tool request denied; no action was executed." else "Approval request is no longer available."
    }

    fun registerCustomWorkspaceReader(name: String, path: String) {
        val result = toolRuntime.registerCustomWorkspaceReader(name, path)
        _statusBanner.value = result.fold(
            { "Custom read-only tool registered: " + it.name },
            { it.message ?: "Custom tool registration failed." }
        )
    }

    fun scheduleToolWorkflow(uniqueName: String, steps: List<ToolWorkflowStep>, intervalMinutes: Long): UUID? = runCatching {
        toolWorkflowScheduler.enqueuePeriodic(uniqueName, userId, prefs.workspaceRoot, steps, intervalMinutes)
    }.onFailure { _statusBanner.value = it.message ?: "Could not schedule workflow." }.getOrNull()

    fun enqueueToolWorkflow(uniqueName: String, steps: List<ToolWorkflowStep>): UUID? = runCatching {
        toolWorkflowScheduler.enqueueOnce(uniqueName, userId, prefs.workspaceRoot, steps)
    }.onFailure { _statusBanner.value = it.message ?: "Could not enqueue workflow." }.getOrNull()

    fun cancelToolWorkflow(uniqueName: String) {
        toolWorkflowScheduler.cancel(uniqueName)
    }

    fun scheduleWorkspaceInventory(intervalMinutes: Long) {
        val steps = listOf(ToolWorkflowStep(
            id = "workspace-inventory",
            title = "List workspace files",
            request = com.example.core.tools.ToolRequest("workspace.list", mapOf("path" to "."), userId)
        ))
        runCatching { toolWorkflowScheduler.enqueuePeriodic("atlas-workspace-inventory", userId, prefs.workspaceRoot, steps, intervalMinutes) }
            .onSuccess { _statusBanner.value = "Workspace inventory scheduled every " + intervalMinutes + " minutes." }
            .onFailure { _statusBanner.value = it.message ?: "Could not schedule workspace inventory." }
    }

    fun runWorkspaceInventoryInBackground() {
        val steps = listOf(ToolWorkflowStep(
            id = "workspace-inventory",
            title = "List workspace files",
            request = com.example.core.tools.ToolRequest("workspace.list", mapOf("path" to "."), userId)
        ))
        runCatching { toolWorkflowScheduler.enqueueOnce("atlas-workspace-inventory-once", userId, prefs.workspaceRoot, steps) }
            .onSuccess { _statusBanner.value = "Background workspace inventory queued." }
            .onFailure { _statusBanner.value = it.message ?: "Could not queue workspace inventory." }
    }

    fun executeTerminalTool(command: String, approvalGranted: Boolean = false): Job = viewModelScope.launch {
        val requiresApproval = requireTerminalApproval.value && terminalEngine.isDestructiveCommand(command)
        val outcome = queen.executeRegisteredTool("terminal.workspace", ToolExecutionContext(
            missionId = _activeExecutionMission.value?.id.orEmpty(), userId = userId,
            workspaceRoot = prefs.workspaceRoot.absolutePath,
            parameters = mapOf("command" to command, "working_dir" to terminalDir.value.absolutePath,
                "approval_required" to requiresApproval.toString()),
            permissions = setOf("terminal.execute")
        ), approvalGranted)
        val ok = outcome.status == ToolExecutionStatus.SUCCEEDED
        val detail = if (ok) outcome.output else outcome.error.ifBlank { outcome.status.name }
        repository.appendAuditLog("TERMINAL", if (ok) "INFO" else "WARN", "QUEEN Tool Execution: terminal.workspace", detail.take(4000), outcome.status.name)
        if (!ok) _statusBanner.value = detail
    }

    suspend fun executeAgentTasks(tasks: List<AgentTask>, worker: AgentWorker): List<AgentTaskResult> =
        queen.executeAgentTasks(tasks, worker)

    suspend fun createExecutionMission(goal: String, steps: List<String>, assignedAgents: List<String> = emptyList()): Result<MissionSnapshot> {
        val cleanGoal = goal.trim().take(4000)
        if (cleanGoal.isBlank()) return Result.failure(IllegalArgumentException("Mission goal is required."))
        val now = System.currentTimeMillis()
        val draft = MissionSnapshot("", cleanGoal.lineSequence().first().take(200), MissionLifecycleState.QUEUED,
            steps.take(100).mapIndexed { i, title -> MissionStepSnapshot("step-${i + 1}", title.take(300)) }, now, now)
        val saved = repository.saveMission(MissionRecord(
            title = draft.title, goal = cleanGoal, status = draft.state.toFirestoreMissionStatus(),
            assignedAgents = assignedAgents.distinct().take(10),
            stepsSummary = draft.steps.joinToString("\n") { "${it.id}|${it.title}|${it.state.name}" },
            progress = draft.progressPercent.toLong()
        ))
        return saved.map { id -> draft.copy(id = id).also { _activeExecutionMission.value = it } }
    }

    suspend fun persistExecutionMission(snapshot: MissionSnapshot): Result<Unit> {
        if (snapshot.id.isBlank()) return Result.failure(IllegalArgumentException("Mission must be saved before updating."))
        val updates = mapOf(
            "status" to snapshot.state.toFirestoreMissionStatus(),
            "stepsSummary" to snapshot.steps.joinToString("\n") { "${it.id}|${it.title}|${it.state.name}|${it.error}".take(500) }.take(8000),
            "progress" to snapshot.progressPercent.toLong(), "errorReport" to snapshot.error.take(4000)
        )
        val result = repository.updateMission(snapshot.id, updates)
        if (result.isSuccess) _activeExecutionMission.value = snapshot
        return result
    }

    suspend fun transitionExecutionMission(next: MissionLifecycleState, error: String = ""): Result<MissionSnapshot> {
        val current = _activeExecutionMission.value ?: return Result.failure(IllegalStateException("No active execution mission."))
        val updated = MissionStateMachine.transition(current, next, System.currentTimeMillis(), error)
        return persistExecutionMission(updated).map { updated }
    }

    suspend fun updateExecutionMissionStep(stepId: String, next: MissionStepState, error: String = ""): Result<MissionSnapshot> {
        val current = _activeExecutionMission.value ?: return Result.failure(IllegalStateException("No active execution mission."))
        val updated = MissionStateMachine.updateStep(current, stepId, next, System.currentTimeMillis(), error)
        return persistExecutionMission(updated).map { updated }
    }

    fun stopGeneration() {
        generationJob?.cancel()
        generationJob = null
        _isGenerating.value = false
        _streamingStatus.value = "Stopped by user."
    }

    fun editMessage(messageId: String, newContent: String) {
        val cid = _activeChatId.value ?: return
        viewModelScope.launch {
            repository.updateMessageContent(cid, messageId, newContent)
        }
    }

    fun regenerateLastResponse() {
        val lastUser = _activeMessages.value.lastOrNull { it.role == "user" } ?: return
        sendMessage(lastUser.content)
    }

    fun exportActiveChatTranscript(): String {
        val title = chats.value.firstOrNull { it.id == _activeChatId.value }?.title ?: "ATLAS CORE Chat"
        return buildString {
            appendLine("# $title")
            appendLine()
            _activeMessages.value.forEach { m ->
                appendLine("### ${m.role.uppercase()} (${m.agentUsed} Ã¢ÂÂ¢ ${m.modelUsed})")
                appendLine(m.content)
                appendLine()
            }
        }
    }

    // --- Voice ---
    fun startVoiceCapture(onTranscribed: (String) -> Unit) {
        _isListeningVoice.value = true
        voiceController.startListening(
            onResult = { text ->
                _isListeningVoice.value = false
                onTranscribed(text)
            },
            onError = { msg ->
                _isListeningVoice.value = false
                _statusBanner.value = msg
            },
            onEnd = { _isListeningVoice.value = false },
            onPartialResult = { partial -> _streamingStatus.value = "Listening: $partial" }
        )
    }

    fun stopVoiceCapture() {
        voiceController.stopListening()
        _isListeningVoice.value = false
    }

    // --- Memory Universe ---
    fun saveMemoryItem(
        title: String,
        content: String,
        category: MemoryCategory,
        tagsRaw: String,
        importance: Int,
        privacy: String = "SHARED",
        projectId: String = "",
        agentId: String = "",
        expiresAtEpochMs: Long = 0L
    ): Boolean {
        if (vault.containsLikelySecret(content) || vault.containsLikelySecret(title)) {
            _statusBanner.value = "Blocked: secrets/API keys cannot be stored in Memory Universe. Use Guardian Vault."
            return false
        }
        val tags = tagsRaw.split(",").map { it.trim() }.filter { it.isNotBlank() }.take(10)
        viewModelScope.launch {
            repository.saveMemory(
                MemoryRecord(
                    userId = userId,
                    category = category.name,
                    title = title,
                    content = content,
                    tags = tags,
                    importance = importance.toLong().coerceIn(1L, 10L),
                    projectId = projectId.trim().take(128),
                    agentId = agentId.trim().take(128),
                    privacy = privacy,
                    summary = content.trim().take(240),
                    expiresAtEpochMs = expiresAtEpochMs.coerceAtLeast(0L),
                    fingerprint = MemoryIntelligence.fingerprint(content, projectId.trim(), agentId.trim())
                )
            ).onSuccess {
                _statusBanner.value = "Saved to Memory Universe."
            }.onFailure {
                _statusBanner.value = "Memory save failed: ${it.localizedMessage}"
            }
        }
        return true
    }

    fun updateMemoryItem(memory: MemoryRecord): Boolean {
        if (memory.id.isBlank() || vault.containsLikelySecret(memory.content) || vault.containsLikelySecret(memory.title)) {
            _statusBanner.value = "Memory update blocked: invalid ID or secret-like content."
            return false
        }
        viewModelScope.launch {
            repository.updateMemory(memory).onSuccess {
                _statusBanner.value = "Memory updated."
            }.onFailure {
                _statusBanner.value = "Memory update failed: ${it.localizedMessage}"
            }
        }
        return true
    }

    fun pruneExpiredMemories() {
        viewModelScope.launch {
            repository.pruneExpiredMemories().onSuccess { removed ->
                _statusBanner.value = if (removed > 0) "Removed $removed expired memories." else "No expired memories found."
            }.onFailure { _statusBanner.value = "Memory cleanup failed: ${it.localizedMessage}" }
        }
    }

    fun deleteMemory(id: String) {
        viewModelScope.launch { repository.deleteDoc("memories", id) }
    }

    // --- Missions ---
    fun createMissionWithQueen(title: String, goal: String) {
        viewModelScope.launch {
            _statusBanner.value = "BrainCore planning mission..."
            val planResult = queen.generateStructuredPlan(goal)
            val stepsText: String
            val assigned: List<String>
            val status: String
            if (planResult.isSuccess) {
                val json = planResult.getOrThrow()
                val arr = json.optJSONArray("steps")
                stepsText = if (arr != null) {
                    (0 until arr.length()).joinToString("\n") { "${it + 1}. ${arr.optString(it)}" }
                } else "1. Analyze goal\n2. Execute tasks\n3. Verify output"
                val agArr = json.optJSONArray("recommendedAgents")
                assigned = if (agArr != null) {
                    (0 until agArr.length()).map { agArr.optString(it) }.take(5)
                } else listOf("QUEEN AI", "Planning Agent")
                status = MissionStatus.QUEUED.name
            } else {
                stepsText = "Planning error: ${planResult.exceptionOrNull()?.localizedMessage}"
                assigned = listOf("QUEEN AI")
                status = MissionStatus.FAILED.name
            }

            repository.saveMission(
                MissionRecord(
                    userId = userId,
                    title = title.ifBlank { goal.take(60) },
                    goal = goal,
                    status = status,
                    assignedAgents = assigned,
                    stepsSummary = stepsText,
                    // Planning creates a queued mission; no task executor has run any step yet.
                    progress = 0L
                )
            )
            _statusBanner.value = if (status == MissionStatus.QUEUED.name) {
                "Mission planned and queued; execution has not started."
            } else {
                "Mission created with planning error."
            }
        }
    }

    fun updateMissionStatus(id: String, newStatus: MissionStatus, progress: Long) {
        viewModelScope.launch {
            repository.updateMission(id, mapOf("status" to newStatus.name, "progress" to progress.coerceIn(0L, 100L)))
        }
    }

    fun deleteMission(id: String) {
        viewModelScope.launch { repository.deleteDoc("missions", id) }
    }

    // --- Agents ---
    fun toggleAgent(agent: AgentDefinition) {
        viewModelScope.launch {
            repository.updateAgent(agent.id, mapOf("enabled" to !agent.enabled))
        }
    }

    fun saveCustomAgent(name: String, category: AgentCategory, role: String, prompt: String, model: String) {
        viewModelScope.launch {
            repository.saveAgent(
                AgentDefinition(
                    userId = userId,
                    name = name,
                    category = category.name,
                    roleDescription = role,
                    systemPrompt = prompt,
                    preferredModel = model,
                    priority = 8L,
                    enabled = true,
                    customAgent = true,
                    lastStatus = "READY"
                )
            ).onSuccess {
                _statusBanner.value = "Agent '$name' registered in Council."
            }
        }
    }

    fun deleteAgent(id: String) {
        viewModelScope.launch { repository.deleteDoc("agents", id) }
    }

    fun invokeAgentInChat(agent: AgentDefinition) {
        setAgentOverride(agent.name)
        setModelOverride(if (agent.preferredModel.startsWith("gemini-")) agent.preferredModel else "AUTO")
        _currentDestination.value = AtlasDestination.HOME
        _statusBanner.value = "Delegation locked to ${agent.name}."
    }

    // --- Model Center / Providers ---
    fun saveProviderConfig(
        existingId: String?,
        name: String,
        type: ProviderType,
        baseUrl: String,
        modelId: String,
        capability: String,
        apiKeyInput: String
    ) {
        viewModelScope.launch {
            val status = if (baseUrl.isNotBlank() && modelId.isNotBlank()) {
                IntegrationStatus.CONFIGURED.name
            } else {
                IntegrationStatus.NOT_CONFIGURED.name
            }
            val res = repository.saveProvider(
                ProviderConfig(
                    id = existingId.orEmpty(),
                    userId = userId,
                    name = name,
                    providerType = type.name,
                    baseUrl = baseUrl,
                    modelId = modelId,
                    capability = capability,
                    status = status,
                    enabled = true
                )
            )
            res.onSuccess { provId ->
                if (apiKeyInput.isNotBlank()) {
                    vault.putSecret(GuardianVault.providerKeySlot(provId), apiKeyInput.trim())
                }
                repository.appendAuditLog("MODEL", "INFO", "Provider Updated", "$name ($modelId) Ã¢ÂÂ key stored in local Keystore vault.", status)
                _statusBanner.value = "Provider saved (credentials stored locally in Guardian Vault)."
            }.onFailure {
                _statusBanner.value = "Provider save failed: ${it.localizedMessage}"
            }
        }
    }

    fun testProvider(provider: ProviderConfig, runInference: Boolean) {
        viewModelScope.launch {
            if (provider.providerType == ProviderType.FIREBASE_AI.name) {
                _statusBanner.value = "Testing Gemini via Firebase AI Logic..."
                val result = queen.generateStructuredPlan("Health ping: verify readiness in 1 step.")
                val ok = result.isSuccess
                repository.updateProvider(
                    provider.id,
                    mapOf(
                        "status" to if (ok) IntegrationStatus.OPERATIONAL.name else IntegrationStatus.FAILED.name,
                        "lastError" to (result.exceptionOrNull()?.localizedMessage ?: "")
                    )
                )
                _statusBanner.value = if (ok) "${provider.name}: OPERATIONAL" else "Test failed: ${result.exceptionOrNull()?.localizedMessage}"
                return@launch
            }

            val apiKey = vault.getSecret(GuardianVault.providerKeySlot(provider.id))
            _statusBanner.value = if (runInference) "Testing inference on ${provider.name}..." else "Testing connectivity..."
            val outcome = if (runInference) {
                providerAdapter.testInference(provider.baseUrl, provider.modelId, apiKey)
            } else {
                providerAdapter.testConnectivity(provider.baseUrl, apiKey)
            }
            repository.updateProvider(
                provider.id,
                mapOf(
                    "status" to outcome.status.name,
                    "lastLatencyMs" to outcome.latencyMs,
                    "lastError" to if (outcome.status == IntegrationStatus.OPERATIONAL || outcome.status == IntegrationStatus.CONNECTED) "" else outcome.detail
                )
            )
            repository.appendAuditLog(
                "MODEL",
                if (outcome.status == IntegrationStatus.FAILED) "ERROR" else "INFO",
                "Provider Test: ${provider.name}",
                outcome.detail,
                outcome.status.name
            )
            _statusBanner.value = outcome.detail
        }
    }

    fun deleteProvider(id: String) {
        vault.removeSecret(GuardianVault.providerKeySlot(id))
        viewModelScope.launch { repository.deleteDoc("providers", id) }
    }

    // --- Projects & Workspace Files ---
    fun refreshWorkspaceFiles() {
        _workspaceFiles.value = prefs.listWorkspaceFiles()
    }

    fun createProject(name: String, description: String, stack: String, repoUrl: String) {
        viewModelScope.launch {
            repository.saveProject(
                ProjectRecord(
                    userId = userId,
                    name = name,
                    description = description,
                    stack = stack,
                    repoUrl = repoUrl
                )
            ).onSuccess {
                prefs.writeWorkspaceFile("projects/${name.lowercase().replace(Regex("[^a-z0-9]+"), "_")}.md", "# $name\n\nStack: $stack\n\n$description\n")
                refreshWorkspaceFiles()
                _statusBanner.value = "Project created in workspace."
            }
        }
    }

    fun saveWorkspaceFile(path: String, content: String) {
        prefs.writeWorkspaceFile(path, content)
            .onSuccess {
                refreshWorkspaceFiles()
                _statusBanner.value = "Saved /workspace/$path"
            }
            .onFailure {
                _statusBanner.value = it.localizedMessage ?: "File write failed."
            }
    }

    // --- Media Studio ---
    fun generateStudioImage(prompt: String) {
        if (prompt.isBlank()) return
        viewModelScope.launch {
            _mediaState.value = MediaStudioState.Loading
            mediaEngine.generateImage(prompt)
                .onSuccess { bmp -> _mediaState.value = MediaStudioState.Success(bmp, prompt) }
                .onFailure { err -> _mediaState.value = MediaStudioState.Error(err.localizedMessage ?: "Generation failed.") }
        }
    }

    fun editStudioImage(source: Bitmap, instruction: String) {
        if (instruction.isBlank()) return
        viewModelScope.launch {
            _mediaState.value = MediaStudioState.Loading
            mediaEngine.editImage(source, instruction)
                .onSuccess { bmp -> _mediaState.value = MediaStudioState.Success(bmp, instruction) }
                .onFailure { err -> _mediaState.value = MediaStudioState.Error(err.localizedMessage ?: "Edit failed.") }
        }
    }

    fun generateVideoEditingBrief(referenceNotes: String, clipSummary: String) {
        viewModelScope.launch {
            _videoBriefOutput.value = "Generating original editing brief via QUEEN Video Editor..."
            try {
                val res = queen.executeStreamingChat(
                    userPrompt = "Create an original detailed video editing brief (pacing, shot structure, transitions, beat sync, color grading, typography, audio mix, export specs).\nReference notes/URL: $referenceNotes\nUser clips: $clipSummary\nNote: Do not claim access to private video streams.",
                    historyMessages = emptyList(),
                    memories = emptyList(),
                    availableAgents = agents.value,
                    manualModelOverride = DefaultCatalog.MODEL_GEMINI_HYDROGEN,
                    manualAgentOverride = "Video Editor",
                    attachedImage = null,
                    attachedDocumentText = null,
                    onDelta = { text, _, _ -> _videoBriefOutput.value = text }
                )
                _videoBriefOutput.value = res.text
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                _videoBriefOutput.value = "Brief generation failed: ${e.localizedMessage}"
            }
        }
    }

    // --- Automation Engine ---
    fun createAutomation(name: String, trigger: String, schedule: String, nlPrompt: String, requireApproval: Boolean) {
        viewModelScope.launch {
            val plan = queen.generateStructuredPlan(nlPrompt)
            val steps = plan.getOrNull()?.optJSONArray("steps")?.let { arr ->
                (0 until arr.length()).joinToString("\n") { "${it + 1}. ${arr.optString(it)}" }
            } ?: "1. Review prompt\n2. Run via QUEEN AI"
            repository.saveAutomation(
                AutomationWorkflow(
                    userId = userId,
                    name = name.ifBlank { nlPrompt.take(40) },
                    triggerType = trigger,
                    scheduleExpression = schedule,
                    naturalLanguagePrompt = nlPrompt,
                    workflowSteps = steps,
                    enabled = true,
                    requireApproval = requireApproval,
                    lastRunStatus = "READY"
                )
            ).onSuccess {
                _statusBanner.value = "Automation workflow saved."
            }
        }
    }

    fun runAutomationNow(workflow: AutomationWorkflow) {
        viewModelScope.launch {
            repository.updateAutomation(workflow.id, mapOf("lastRunStatus" to "RUNNING"))
            sendMessage("Execute automation workflow '${workflow.name}':\n${workflow.naturalLanguagePrompt}\nSteps:\n${workflow.workflowSteps}")
            repository.updateAutomation(workflow.id, mapOf("lastRunStatus" to "DISPATCHED_TO_QUEEN"))
            _currentDestination.value = AtlasDestination.HOME
        }
    }

    fun toggleAutomation(workflow: AutomationWorkflow) {
        viewModelScope.launch {
            repository.updateAutomation(workflow.id, mapOf("enabled" to !workflow.enabled))
        }
    }

    fun deleteAutomation(id: String) {
        viewModelScope.launch { repository.deleteDoc("automations", id) }
    }

    // --- GitHub ---
    fun saveGitHubTokenAndVerify(token: String) {
        viewModelScope.launch {
            vault.putSecret(GuardianVault.KEY_GITHUB_TOKEN, token.trim())
            refreshGitHub()
        }
    }

    fun disconnectGitHub() {
        vault.removeSecret(GuardianVault.KEY_GITHUB_TOKEN)
        _gitHubState.value = GitHubUiState(status = IntegrationStatus.NOT_CONFIGURED, message = "Token removed from Guardian Vault.")
    }

    fun refreshGitHub() {
        val token = vault.getSecret(GuardianVault.KEY_GITHUB_TOKEN)
        if (token.isNullOrBlank()) {
            _gitHubState.value = GitHubUiState(status = IntegrationStatus.NOT_CONFIGURED, message = "No GitHub token stored.")
            return
        }
        viewModelScope.launch {
            _gitHubState.value = _gitHubState.value.copy(isLoading = true, message = null)
            val accountRes = gitHubService.verifyAccount(token)
            if (accountRes.isFailure) {
                val msg = accountRes.exceptionOrNull()?.localizedMessage ?: "Auth failed."
                _gitHubState.value = GitHubUiState(status = IntegrationStatus.FAILED, isLoading = false, message = msg)
                repository.appendAuditLog("GITHUB", "ERROR", "GitHub Verification Failed", msg, IntegrationStatus.FAILED.name)
                return@launch
            }
            val reposRes = gitHubService.listRepositories(token)
            val account = accountRes.getOrThrow()
            val repos = reposRes.getOrDefault(emptyList())
            _gitHubState.value = GitHubUiState(
                status = IntegrationStatus.CONNECTED,
                account = account,
                repos = repos,
                isLoading = false,
                message = "Connected as @${account.login}"
            )
            repository.appendAuditLog("GITHUB", "INFO", "GitHub Connected", "Verified @${account.login} (${repos.size} repos)", IntegrationStatus.CONNECTED.name)
        }
    }

    fun createGitHubRepo(name: String, desc: String, isPrivate: Boolean) {
        val token = vault.getSecret(GuardianVault.KEY_GITHUB_TOKEN) ?: return
        viewModelScope.launch {
            gitHubService.createRepository(token, name, desc, isPrivate)
                .onSuccess {
                    _statusBanner.value = "Created repository ${it.fullName}"
                    refreshGitHub()
                }
                .onFailure {
                    _statusBanner.value = it.localizedMessage ?: "Repo creation failed."
                }
        }
    }

    fun createGitHubIssue(fullName: String, title: String, body: String) {
        val token = vault.getSecret(GuardianVault.KEY_GITHUB_TOKEN) ?: return
        viewModelScope.launch {
            gitHubService.createIssue(token, fullName, title, body)
                .onSuccess { url -> _statusBanner.value = "Issue created: $url" }
                .onFailure { _statusBanner.value = it.localizedMessage ?: "Issue creation failed." }
        }
    }

    // --- Terminal ---
    private fun initialTerminalHistory(): List<TerminalEntry> = listOf(
        TerminalEntry(
            0L, "status",
            "ATLAS CORE Sandboxed Terminal ready at /workspace. Type 'help' for built-in commands.",
            false, "/workspace", System.currentTimeMillis()
        )
    )

    private fun restoreTerminalSessions() {
        val snapshot = terminalSessionStore.load(prefs.workspaceRoot)
        val restored = snapshot.sessions.ifEmpty {
            listOf(TerminalSessionRecord("default", "Terminal 1", "", initialTerminalHistory(), System.currentTimeMillis(), System.currentTimeMillis()))
        }.map { session ->
            if (session.history.isEmpty()) session.copy(history = initialTerminalHistory()) else session
        }
        _terminalSessions.value = restored
        _activeTerminalSessionId.value = snapshot.activeSessionId.takeIf { id -> restored.any { it.id == id } } ?: restored.first().id
        syncActiveTerminalSession()
        persistTerminalSessions()
    }

    private fun syncActiveTerminalSession() {
        val session = _terminalSessions.value.firstOrNull { it.id == _activeTerminalSessionId.value } ?: return
        val root = prefs.workspaceRoot.canonicalFile
        val candidate = File(root, session.workingDirectory).canonicalFile
        val safeDir = if ((candidate == root || candidate.path.startsWith(root.path + File.separator)) && candidate.isDirectory) candidate else root
        _terminalDir.value = safeDir
        _terminalHistory.value = session.history
    }

    private fun persistTerminalSessions() {
        terminalSessionStore.save(_terminalSessions.value, _activeTerminalSessionId.value)
    }

    private fun persistActiveTerminalSession(directory: File, history: List<TerminalEntry>) {
        val root = prefs.workspaceRoot.canonicalFile
        val current = directory.canonicalFile
        val relative = if (current == root) "" else if (current.path.startsWith(root.path + File.separator)) current.relativeTo(root).path else ""
        val now = System.currentTimeMillis()
        _terminalSessions.value = _terminalSessions.value.map { session ->
            if (session.id == _activeTerminalSessionId.value) session.copy(
                workingDirectory = relative,
                history = history.takeLast(300),
                updatedAt = now
            ) else session
        }
        persistTerminalSessions()
    }

    fun selectTerminalSession(sessionId: String) {
        if (_terminalSessions.value.none { it.id == sessionId }) return
        _activeTerminalSessionId.value = sessionId
        syncActiveTerminalSession()
        persistTerminalSessions()
    }

    fun createTerminalSession(): Boolean {
        val current = _terminalSessions.value
        if (current.size >= 12) {
            _statusBanner.value = "Maximum of 12 terminal sessions reached."
            return false
        }
        val now = System.currentTimeMillis()
        val session = TerminalSessionRecord(
            id = UUID.randomUUID().toString(),
            name = "Terminal ${current.size + 1}",
            workingDirectory = "",
            history = initialTerminalHistory(),
            createdAt = now,
            updatedAt = now
        )
        _terminalSessions.value = current + session
        _activeTerminalSessionId.value = session.id
        syncActiveTerminalSession()
        persistTerminalSessions()
        return true
    }

    fun renameTerminalSession(sessionId: String, newName: String) {
        val cleanName = newName.trim().take(32)
        if (cleanName.isBlank()) return
        _terminalSessions.value = _terminalSessions.value.map { session ->
            if (session.id == sessionId) session.copy(name = cleanName, updatedAt = System.currentTimeMillis()) else session
        }
        persistTerminalSessions()
    }

    fun closeTerminalSession(sessionId: String) {
        val current = _terminalSessions.value
        if (current.size <= 1) {
            _statusBanner.value = "At least one terminal session must remain open."
            return
        }
        val remaining = current.filterNot { it.id == sessionId }
        if (remaining.size == current.size) return
        _terminalSessions.value = remaining
        if (_activeTerminalSessionId.value == sessionId) {
            _activeTerminalSessionId.value = remaining.first().id
            syncActiveTerminalSession()
        }
        persistTerminalSessions()
    }

    fun runTerminalCommand(rawCommand: String) {
        val result = terminalEngine.execute(
            rawCommand = rawCommand,
            currentDir = _terminalDir.value,
            agents = agents.value,
            providers = providers.value,
            memoryCount = memories.value.size,
            missionCount = missions.value.size
        )
        val nextHistory = if (result.shouldClear) emptyList() else (_terminalHistory.value + result.entry).takeLast(120)
        _terminalDir.value = result.newWorkingDir
        _terminalHistory.value = nextHistory
        persistActiveTerminalSession(result.newWorkingDir, nextHistory)
        refreshWorkspaceFiles()
        viewModelScope.launch {
            repository.appendAuditLog(
                "TERMINAL",
                if (result.entry.isError) "WARN" else "INFO",
                "Terminal: ${rawCommand.take(60)}",
                result.entry.output.take(300),
                if (result.entry.isError) "ERROR" else "OK"
            )
        }
    }

    // --- Browser ---
    fun logBrowserEvent(action: String, url: String, detail: String) {
        _browserLogs.value = (listOf(BrowserLogEntry(System.currentTimeMillis(), action, url, detail)) + _browserLogs.value).take(50)
    }

    fun summarizePageInChat(url: String, pageText: String) {
        logBrowserEvent("SUMMARIZE", url, "Sent ${pageText.length} chars to QUEEN AI")
        _currentDestination.value = AtlasDestination.HOME
        sendMessage("Summarize the key points from $url based ONLY on this extracted page text:\n\n${pageText.take(8000)}")
    }

    // --- Genesis Lab ---
    fun runGenesisExperiment(mode: String, prompt: String) {
        viewModelScope.launch {
            _genesisOutput.value = "Running $mode via QUEEN..."
            try {
                val res = queen.executeStreamingChat(
                    userPrompt = "[$mode] $prompt\nExplicitly list assumptions, trade-offs, and verification criteria. Do not claim consciousness or autonomous OS control.",
                    historyMessages = emptyList(),
                    memories = memories.value,
                    availableAgents = agents.value,
                    manualModelOverride = DefaultCatalog.MODEL_GEMINI_HYDROGEN,
                    manualAgentOverride = "Reasoning Agent",
                    attachedImage = null,
                    attachedDocumentText = null,
                    onDelta = { text, _, _ -> _genesisOutput.value = text }
                )
                _genesisOutput.value = res.text
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                _genesisOutput.value = "Experiment error: ${e.localizedMessage}"
            }
        }
    }

    // --- Settings / Profile / Health ---
    fun setThemeMode(mode: String) {
        viewModelScope.launch {
            prefs.setThemeMode(mode)
            repository.updateProfile(mapOf("themeMode" to mode))
        }
    }

    fun setAutoMemoryExtract(enabled: Boolean) {
        viewModelScope.launch { prefs.setAutoMemoryExtract(enabled) }
    }

    fun setRequireTerminalApproval(required: Boolean) {
        viewModelScope.launch { prefs.setRequireTerminalApproval(required) }
    }

    fun setAutoSpeakReplies(enabled: Boolean) {
        viewModelScope.launch { prefs.setAutoSpeakReplies(enabled) }
    }

    fun saveProfile(displayName: String, bio: String, language: String, wakeWord: String) {
        viewModelScope.launch {
            repository.updateProfile(
                mapOf(
                    "displayName" to displayName.trim().take(100),
                    "bio" to bio.trim().take(500),
                    "language" to language.trim().take(20).ifBlank { "en" },
                    "wakeWordLabel" to wakeWord.trim().take(40).ifBlank { "Hey ATLAS" }
                )
            ).onSuccess {
                voiceController.setLanguage(language)
                _statusBanner.value = "Profile saved."
            }
        }
    }

    fun runSystemHealthCheck() {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val hasNet = cm?.getNetworkCapabilities(cm.activeNetwork)
            ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
        val keystoreOk = vault.isHardwareKeystoreAvailable()
        val speechOk = voiceController.isSpeechRecognitionAvailable()
        val ghStatus = _gitHubState.value.status

        _healthItems.value = listOf(
            HealthCheckItem("Network Connectivity", if (hasNet) IntegrationStatus.OPERATIONAL else IntegrationStatus.FAILED, if (hasNet) "Internet capability active" else "Offline / No active network"),
            HealthCheckItem("Firebase Auth", if (Firebase.auth.currentUser != null) IntegrationStatus.OPERATIONAL else IntegrationStatus.FAILED, Firebase.auth.currentUser?.email ?: "Unauthenticated"),
            HealthCheckItem("Cloud Firestore", IntegrationStatus.OPERATIONAL, "Named DB synced for $userId"),
            HealthCheckItem("Firebase AI Logic", if (hasNet) IntegrationStatus.OPERATIONAL else IntegrationStatus.DEGRADED, "Primary: gemini-4-hydrogen Ã¢ÂÂ¢ Fallback: gemini-3.5-flash-lite"),
            HealthCheckItem("Guardian Keystore Vault", if (keystoreOk) IntegrationStatus.OPERATIONAL else IntegrationStatus.DEGRADED, if (keystoreOk) "AndroidKeyStore AES-256-GCM active" else "Ephemeral session key fallback"),
            HealthCheckItem("Voice Recognition", if (speechOk) IntegrationStatus.CONFIGURED else IntegrationStatus.NOT_CONFIGURED, if (speechOk) "Requires RECORD_AUDIO on capture" else "Unavailable on this device"),
            HealthCheckItem("GitHub Integration", ghStatus, if (ghStatus == IntegrationStatus.CONNECTED) "@${_gitHubState.value.account?.login}" else "Configure PAT in GitHub screen"),
            HealthCheckItem("ATLAS Terminal", IntegrationStatus.OPERATIONAL, "Sandboxed /workspace (${_workspaceFiles.value.size} files)"),
            HealthCheckItem("ATLAS Browser", IntegrationStatus.OPERATIONAL, "Embedded WebView with scheme filter"),
            HealthCheckItem("Automation Engine", IntegrationStatus.CONFIGURED, "${automations.value.size} workflows (manual trigger; OS WorkManager scheduling optional)")
        )
    }

    companion object {
        fun provideFactory(context: Context, userId: String): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = context.applicationContext
                AtlasViewModel(
                    appContext = app,
                    userId = userId,
                    repository = AtlasFirestoreRepository(app),
                    prefs = WorkspacePrefsRepository(app),
                    vault = GuardianVault(app),
                    queen = QueenOrchestrator(),
                    providerAdapter = ExternalProviderAdapter(),
                    mediaEngine = MediaStudioAiEngine(),
                    gitHubService = GitHubService(),
                    voiceController = VoiceController(app)
                )
            }
        }
    }
}
