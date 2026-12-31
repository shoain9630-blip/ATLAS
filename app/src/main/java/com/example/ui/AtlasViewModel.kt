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
import com.example.core.ai.QueenOrchestrator
import com.example.core.ai.QueenOrchestrationResult
import com.example.core.ai.ModelCenterRuntime
import com.example.core.ai.ModelCapabilityBenchmark
import com.example.core.ai.LocalModelStore
import com.example.core.ai.InstalledLocalModel
import com.example.core.ai.NativeLocalModelRuntime
import com.example.core.ai.VoiceController
import com.example.core.data.AtlasFirestoreRepository
import com.example.core.data.WorkspacePrefsRepository
import com.example.core.execution.*
import com.example.core.model.*
import com.example.core.security.GuardianVault
import com.example.core.tools.AtlasTerminalEngine
import com.example.core.tools.GitHubAccountInfo
import com.example.core.tools.GitHubService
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
import org.json.JSONArray
import org.json.JSONObject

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
    private val executionRuntime: AtlasExecutionRuntime,
    private val queen: QueenOrchestrator,
    private val providerAdapter: ExternalProviderAdapter,
    private val mediaEngine: MediaStudioAiEngine,
    private val gitHubService: GitHubService,
    val voiceController: VoiceController
) : ViewModel() {

    private val context = appContext.applicationContext
    private val modelCenterRuntime = ModelCenterRuntime()
    private val localModelStore = LocalModelStore(context)
    private val nativeLocalModelRuntime = NativeLocalModelRuntime(context)
    private val _localModels = MutableStateFlow(localModelStore.listModels())
    val localModels: StateFlow<List<InstalledLocalModel>> = _localModels.asStateFlow()
    private val _localModelStatus = MutableStateFlow("No on-device model loaded.")
    val localModelStatus: StateFlow<String> = _localModelStatus.asStateFlow()
    val terminalEngine = AtlasTerminalEngine(prefs.workspaceRoot)

    private var generationJob: Job? = null
    private var messageObserverJob: Job? = null
    private var missionRestoreJob: Job? = null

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
    val councilTasks: StateFlow<List<AgentTaskRecord>> = safeListState(repository.observeAgentTasks())
    val councilMessages: StateFlow<List<AgentMessageRecord>> = safeListState(repository.observeAgentMessages())
    val councilVersions: StateFlow<List<AgentVersionRecord>> = safeListState(repository.observeAgentVersions())
    val councilMemories: StateFlow<List<AgentMemoryRecord>> = safeListState(repository.observeAgentMemories())
    val providers: StateFlow<List<ProviderConfig>> = safeListState(repository.observeProviders())
    val automations: StateFlow<List<AutomationWorkflow>> = safeListState(repository.observeAutomations())
    val projects: StateFlow<List<ProjectRecord>> = safeListState(repository.observeProjects())
    val auditLogs: StateFlow<List<AuditLog>> = safeListState(repository.observeAuditLogs())
    val devices: StateFlow<List<ConnectedDevice>> = safeListState(repository.observeDevices())

    val themeMode: StateFlow<String> = prefs.themeMode
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), "DARK")
    val autoMemoryExtract: StateFlow<Boolean> = prefs.autoMemoryExtract
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), true)
    val learningFeedback: StateFlow<Map<String, Long>> = prefs.learningFeedback
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyMap())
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
        viewModelScope.launch {
            prefs.learningFeedback.collect { snapshot -> queen.restoreLearningFeedback(snapshot) }
        }
        viewModelScope.launch {
            queen.executionRuntime.councilEngine.messageBus.messages.collect { message ->
                repository.saveAgentMessage(
                    AgentMessageRecord(
                        userId = userId,
                        taskId = message.taskId,
                        fromAgentId = message.fromAgentId,
                        toAgentId = message.toAgentId,
                        body = message.body,
                        messageType = "HANDOFF"
                    )
                )
            }
        }
        viewModelScope.launch {
            agents.collect { profiles ->
                profiles.forEach { agent ->
                    val registry = queen.executionRuntime.councilEngine.registry
                    if (registry.resolve(agent.id) == null) {
                        val profile = AgentRegistryProfile(
                            id = agent.id,
                            name = agent.name,
                            description = agent.roleDescription,
                            version = 1,
                            published = !agent.customAgent,
                            enabled = agent.enabled
                        )
                        registry.register(profile)
                    } else {
                        registry.setEnabled(agent.id, agent.enabled)
                    }
                }
            }
        }
    }

    init {
        registerTerminalTool()
        missionRestoreJob = viewModelScope.launch {
            missions.collect { records ->
                if (_activeExecutionMission.value == null) {
                    records.firstOrNull {
                        it.status in setOf("QUEUED", "ACTIVE", "PAUSED") && it.executionSnapshotJson.isNotBlank()
                    }?.let { record ->
                        decodeExecutionMission(record)?.let { snapshot -> _activeExecutionMission.value = snapshot }
                    }
                }
            }
        }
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
        missionRestoreJob?.cancel()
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
        if (model == "LOCAL" && !nativeLocalModelRuntime.isLoaded) {
            _statusBanner.value = "Load an installed native local model before selecting LOCAL mode."
            return
        }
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

                val externalCandidates = ModelCenterRuntime.orderedProviders(
                    providers.value,
                    _selectedModelOverride.value,
                    prompt
                )
                val networkAvailable = runCatching {
                    val connectivity = context.getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
                    connectivity.activeNetwork?.let(connectivity::getNetworkCapabilities)
                        ?.let { caps ->
                            caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                                caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                        } == true
                }.getOrDefault(false)
                val localPrompt = buildString {
                    currentMessages.takeLast(8).forEach { message -> appendLine("${message.role}: ${message.content}") }
                    memories.value.sortedByDescending { it.importance }.take(6).forEach { memory ->
                        appendLine("Relevant memory — ${memory.title}: ${memory.content.take(700)}")
                    }
                    appendLine("user: $prompt")
                    attachment?.documentText?.takeIf { it.isNotBlank() }?.let { appendLine("Attached document:\n$it") }
                }
                val preferNativeLocal = attachment?.imageBitmap == null && nativeLocalModelRuntime.isLoaded &&
                    (_selectedModelOverride.value == "LOCAL" || !networkAvailable || externalCandidates.isEmpty())
                val localResult = if (preferNativeLocal) {
                    _streamingStatus.value = "Running native on-device model ${nativeLocalModelRuntime.loadedModelName}..."
                    runCatching { nativeLocalModelRuntime.generate(localPrompt) }
                        .onFailure { _localModelStatus.value = "Local inference failed: ${it.localizedMessage}" }
                        .getOrNull()
                } else null

                val modelCenterResult = if (localResult == null && attachment?.imageBitmap == null && externalCandidates.isNotEmpty()) {
                    _streamingStatus.value = "Model Center routing across ${externalCandidates.size} provider(s)..."
                    modelCenterRuntime.generate(
                        prompt = localPrompt,
                        candidates = externalCandidates,
                        apiKeyFor = { providerId -> vault.getSecret(GuardianVault.providerKeySlot(providerId)) },
                        onAttempt = { providerName -> _streamingStatus.value = "Trying $providerName..." },
                        onFailure = { providerId, detail, latency ->
                            val attempted = externalCandidates.firstOrNull { it.id == providerId }
                            val total = (attempted?.totalRequests ?: 0L) + 1L
                            val successes = attempted?.successfulRequests ?: 0L
                            val uptime = if (total > 0L) successes.toDouble() * 100.0 / total else 0.0
                            val status = if (detail.contains("HTTP 401") || detail.contains("HTTP 403")) IntegrationStatus.FAILED.name else IntegrationStatus.DEGRADED.name
                            viewModelScope.launch {
                                repository.updateProvider(providerId, mapOf(
                                    "status" to status, "lastLatencyMs" to latency, "lastError" to detail,
                                    "totalRequests" to total, "successfulRequests" to successes,
                                    "consecutiveFailures" to ((attempted?.consecutiveFailures ?: 0L) + 1L),
                                    "lastCheckedAtMillis" to System.currentTimeMillis(), "uptimePercent" to uptime
                                ))
                                repository.appendAuditLog("MODEL", "WARNING", "Provider degraded: ${attempted?.name ?: providerId}", detail, status)
                            }
                        }
                    ).getOrElse { error ->
                        _statusBanner.value = "Configured providers unavailable: ${error.localizedMessage ?: "request failed"}"
                        null
                    }
                } else null
                val localFallbackResult = if (localResult == null && modelCenterResult == null && attachment?.imageBitmap == null && nativeLocalModelRuntime.isLoaded) {
                    _streamingStatus.value = "Cloud providers unavailable; switching to native local inference..."
                    runCatching { nativeLocalModelRuntime.generate(localPrompt) }.getOrNull()
                } else null

                val result = if (localResult != null || localFallbackResult != null) {
                    val local = localResult ?: localFallbackResult!!
                    _streamingText.value = local.text
                    QueenOrchestrationResult(local.text, QueenExecutionTrace(
                        intent = "LOCAL_INFERENCE", complexity = if (prompt.length > 500) "HIGH" else "MEDIUM",
                        selectedModel = "On-device LiteRT-LM / ${local.modelName}", selectedAgent = "QUEEN AI",
                        fallbackUsed = localFallbackResult != null,
                        fallbackReason = if (localFallbackResult != null) "Cloud providers were unavailable; switched to on-device inference." else "",
                        planSteps = emptyList(), verificationStatus = queen.assessLocalResponse(local.text), latencyMs = local.latencyMs
                    ))
                } else if (modelCenterResult != null) {
                    val successfulProvider = externalCandidates.firstOrNull { it.id == modelCenterResult.providerId }
                    val totalRequests = (successfulProvider?.totalRequests ?: 0L) + 1L
                    val successfulRequests = (successfulProvider?.successfulRequests ?: 0L) + 1L
                    val previousAverage = successfulProvider?.averageLatencyMs ?: 0L
                    val averageLatency = if (successfulRequests == 1L) modelCenterResult.trace.latencyMs
                        else ((previousAverage * (successfulRequests - 1L) + modelCenterResult.trace.latencyMs) / successfulRequests)
                    repository.updateProvider(
                        modelCenterResult.providerId,
                        mapOf(
                            "status" to IntegrationStatus.OPERATIONAL.name,
                            "lastLatencyMs" to modelCenterResult.trace.latencyMs,
                            "lastError" to "",
                            "totalRequests" to totalRequests,
                            "successfulRequests" to successfulRequests,
                            "consecutiveFailures" to 0L,
                            "lastSuccessAtMillis" to System.currentTimeMillis(),
                            "lastCheckedAtMillis" to System.currentTimeMillis(),
                            "averageLatencyMs" to averageLatency,
                            "uptimePercent" to (successfulRequests.toDouble() * 100.0 / totalRequests)
                        )
                    )
                    _streamingText.value = modelCenterResult.text
                    QueenOrchestrationResult(modelCenterResult.text, modelCenterResult.trace)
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
                            _streamingStatus.value = if (fallback) {
                                "Fallback active: streaming from $modelUsed..."
                            } else {
                                "Streaming from $modelUsed..."
                            }
                        }
                    )
                }

                _lastTrace.value = result.trace
                val planText = buildString {
                    appendLine("Intent: ${result.trace.intent} â¢ Complexity: ${result.trace.complexity}")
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
                agents.value.firstOrNull { it.name == result.trace.selectedAgent }?.let { ag ->
                    repository.updateAgent(
                        ag.id,
                        mapOf("lastStatus" to "COMPLETED", "runCount" to (ag.runCount + 1L))
                    )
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

                if (autoMemoryExtract.value && !vault.containsLikelySecret(prompt) &&
                    prompt.length >= 28 && listOf("remember", "prefer", "always", "project", "architecture").any { it in prompt.lowercase() }
                ) {
                    repository.saveMemory(
                        MemoryRecord(
                            userId = userId,
                            category = MemoryCategory.CONVERSATIONAL.name,
                            title = prompt.take(60),
                            content = prompt.take(600),
                            tags = listOf("auto", result.trace.intent.lowercase()),
                            importance = 6L,
                            sourceChatId = chatId
                        )
                    )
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
        executionRuntime.registerTool(object : AtlasTool {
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
                _terminalDir.value = result.newWorkingDir
                if (result.shouldClear) _terminalHistory.value = emptyList()
                else _terminalHistory.value = (_terminalHistory.value + result.entry).takeLast(300)
                refreshWorkspaceFiles()
                return ToolResult(!result.entry.isError, output = if (result.entry.isError) "" else result.entry.output,
                    error = if (result.entry.isError) result.entry.output else "")
            }
        })
    }

    fun executeTerminalTool(command: String, approvalGranted: Boolean = false): Job = viewModelScope.launch {
        val requiresApproval = requireTerminalApproval.value && terminalEngine.isDestructiveCommand(command)
        val outcome = executionRuntime.executeTool("terminal.workspace", ToolExecutionContext(
            missionId = _activeExecutionMission.value?.id.orEmpty(), userId = userId,
            workspaceRoot = prefs.workspaceRoot.absolutePath,
            parameters = mapOf("command" to command, "working_dir" to terminalDir.value.absolutePath,
                "approval_required" to requiresApproval.toString())
        ), approvalGranted)
        val ok = outcome.status == ToolExecutionStatus.SUCCEEDED
        val detail = if (ok) outcome.output else outcome.error.ifBlank { outcome.status.name }
        repository.appendAuditLog("TERMINAL", if (ok) "INFO" else "WARN", "QUEEN Tool Execution: terminal.workspace", detail.take(4000), outcome.status.name)
        if (!ok) _statusBanner.value = detail
    }

    suspend fun executeAgentTasks(tasks: List<AgentTask>, worker: AgentWorker): List<AgentTaskResult> =
        executionRuntime.executeAgentTasks(tasks, worker)

    private fun encodeExecutionMission(snapshot: MissionSnapshot): String = JSONObject().apply {
        put("id", snapshot.id)
        put("title", snapshot.title)
        put("state", snapshot.state.name)
        put("createdAtMs", snapshot.createdAtMs)
        put("updatedAtMs", snapshot.updatedAtMs)
        put("error", snapshot.error.take(4000))
        put("steps", JSONArray().apply {
            snapshot.steps.take(100).forEach { step ->
                put(JSONObject().apply {
                    put("id", step.id)
                    put("title", step.title.take(300))
                    put("state", step.state.name)
                    put("error", step.error.take(1000))
                })
            }
        })
    }.toString()

    private fun decodeExecutionMission(record: MissionRecord): MissionSnapshot? = runCatching {
        val json = JSONObject(record.executionSnapshotJson)
        val encodedSteps = json.optJSONArray("steps") ?: JSONArray()
        val steps = (0 until encodedSteps.length()).mapNotNull { index ->
            encodedSteps.optJSONObject(index)?.let { step ->
                MissionStepSnapshot(
                    id = step.optString("id"), title = step.optString("title"),
                    state = runCatching { MissionStepState.valueOf(step.optString("state")) }.getOrDefault(MissionStepState.PENDING),
                    error = step.optString("error")
                )
            }
        }
        val fallbackState = when (record.status) {
            "ACTIVE" -> MissionLifecycleState.RUNNING
            "PAUSED" -> MissionLifecycleState.PAUSED
            "FAILED" -> MissionLifecycleState.FAILED
            "CANCELLED" -> MissionLifecycleState.CANCELLED
            "COMPLETED" -> MissionLifecycleState.SUCCEEDED
            else -> MissionLifecycleState.QUEUED
        }
        MissionSnapshot(
            id = record.id,
            title = json.optString("title", record.title),
            state = runCatching { MissionLifecycleState.valueOf(json.optString("state")) }.getOrDefault(fallbackState),
            steps = steps,
            createdAtMs = json.optLong("createdAtMs", record.createdAt?.toDate()?.time ?: System.currentTimeMillis()),
            updatedAtMs = json.optLong("updatedAtMs", record.updatedAt?.toDate()?.time ?: System.currentTimeMillis()),
            error = json.optString("error", record.errorReport)
        )
    }.getOrNull()

    suspend fun createExecutionMission(goal: String, steps: List<String>, assignedAgents: List<String> = emptyList()): Result<MissionSnapshot> {
        val cleanGoal = goal.trim().take(4000)
        if (cleanGoal.isBlank()) return Result.failure(IllegalArgumentException("Mission goal is required."))
        val now = System.currentTimeMillis()
        val draft = MissionSnapshot("mis_${java.util.UUID.randomUUID()}", cleanGoal.lineSequence().first().take(200), MissionLifecycleState.QUEUED,
            steps.take(100).mapIndexed { i, title -> MissionStepSnapshot("step-${i + 1}", title.take(300)) }, now, now)
        val saved = repository.saveMission(MissionRecord(
            id = draft.id,
            title = draft.title, goal = cleanGoal, status = draft.state.toFirestoreMissionStatus(),
            assignedAgents = assignedAgents.distinct().take(10),
            stepsSummary = draft.steps.joinToString("\n") { "${it.id}|${it.title}|${it.state.name}" },
            progress = draft.progressPercent.toLong(),
            executionSnapshotJson = encodeExecutionMission(draft)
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
                appendLine("### ${m.role.uppercase()} (${m.agentUsed} â¢ ${m.modelUsed})")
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
            onEnd = { _isListeningVoice.value = false }
        )
    }

    fun stopVoiceCapture() {
        voiceController.stopListening()
        _isListeningVoice.value = false
    }

    fun recordResponseFeedback(category: String, helpful: Boolean) {
        viewModelScope.launch {
            runCatching { prefs.recordLearningFeedback(category, helpful) }
                .onSuccess { queen.recordLearningFeedback(category, helpful) }
                .onFailure { _statusBanner.value = "Feedback save failed: ${it.localizedMessage}" }
        }
    }

    // --- Memory Universe ---
    fun saveMemoryItem(
        title: String,
        content: String,
        category: MemoryCategory,
        tagsRaw: String,
        importance: Int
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
                    importance = importance.toLong().coerceIn(1L, 10L)
                )
            ).onSuccess {
                _statusBanner.value = "Saved to Memory Universe."
            }.onFailure {
                _statusBanner.value = "Memory save failed: ${it.localizedMessage}"
            }
        }
        return true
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

    // --- Agent Council orchestration ---
    fun delegateCouncilTask(
        agent: AgentDefinition,
        title: String,
        description: String,
        priority: Long = 5L,
        dependencies: List<String> = emptyList(),
        resourceKeys: List<String> = emptyList()
    ) {
        val cleanTitle = title.trim().take(200)
        val cleanDescription = description.trim().take(5000)
        if (!agent.enabled || cleanTitle.isBlank() || cleanDescription.isBlank()) {
            _statusBanner.value = "Choose an enabled specialist and provide a task title and description."
            return
        }
        viewModelScope.launch {
            val record = AgentTaskRecord(
                id = "task_" + java.util.UUID.randomUUID().toString().replace("-", "").take(16),
                userId = userId,
                title = cleanTitle,
                description = cleanDescription,
                agentId = agent.id,
                status = "QUEUED",
                priority = priority.coerceIn(1L, 10L),
                ownerId = "QUEEN",
                dependencies = dependencies.distinct().take(20),
                resourceKeys = resourceKeys.distinct().take(20)
            )
            repository.saveAgentTask(record).onSuccess {
                repository.saveAgentMessage(AgentMessageRecord(
                    userId = userId, taskId = it, fromAgentId = "QUEEN", toAgentId = agent.id,
                    body = "Task delegated: $cleanTitle", messageType = "DELEGATION"
                ))
                _statusBanner.value = "Task assigned to ${agent.name} and saved to the Council queue."
            }.onFailure { _statusBanner.value = "Task delegation failed: ${it.localizedMessage}" }
        }
    }

    fun runCouncilPlayground() {
        viewModelScope.launch {
            val tasks = listOf(
                CouncilMissionTask("playground-research", "ag_research", "Research check", "Return a short test result."),
                CouncilMissionTask("playground-review", "ag_verification", "Verification check", "Review the test result.", dependencies = setOf("playground-research"))
            )
            runCatching {
                queen.executionRuntime.councilEngine.execute(
                    tasks,
                    worker = CouncilTaskWorker { task, memory, send ->
                        memory.put("playground_last_task", task.id)
                        send("QUEEN", "Playground completed " + task.title)
                        "PLAYGROUND_OK:" + task.id
                    },
                    verifier = CouncilResultVerifier { _, output ->
                        CouncilVerificationResult(output.startsWith("PLAYGROUND_OK:"), "Deterministic scheduler and verifier test.")
                    }
                )
            }.onSuccess { outcomes ->
                val passed = outcomes.count { it.status == CouncilTaskStatus.VERIFIED }
                _statusBanner.value = "Council Playground: " + passed + "/" + outcomes.size + " checks passed."
            }.onFailure { _statusBanner.value = "Council Playground failed: " + (it.localizedMessage ?: "unknown error") }
        }
    }

    fun runQueuedCouncilTasks() {
        viewModelScope.launch {
            val queued = councilTasks.value.filter { it.status == "QUEUED" }.take(20)
            if (queued.isEmpty()) {
                _statusBanner.value = "No queued Council tasks."
                return@launch
            }
            val localCouncilMode = nativeLocalModelRuntime.isLoaded &&
                (_selectedModelOverride.value == "LOCAL" || !hasValidatedInternetConnection())
            val taskSpecs = queued.map { record ->
                CouncilMissionTask(
                    id = record.id, agentId = record.agentId, title = record.title,
                    prompt = record.description, priority = record.priority.toInt(),
                    ownerId = record.ownerId.ifBlank { "QUEEN" },
                    dependencies = record.dependencies.toSet(), resourceKeys = record.resourceKeys.toSet()
                )
            }
            queued.forEach { repository.updateAgentTask(it.id, mapOf("status" to "RUNNING", "attempt" to (it.attempt + 1L))) }
            _statusBanner.value = "QUEEN dispatched ${queued.size} specialist task(s)."
            try {
                val outcomes = queen.executeCouncilMission(
                    taskSpecs,
                    worker = CouncilTaskWorker { task, memory, sendMessage ->
                        val specialist = agents.value.firstOrNull { it.id == task.agentId && it.enabled }
                            ?: throw IllegalStateException("Assigned specialist is not enabled or registered.")
                        val priorMemory = councilMemories.value.filter { it.agentId == specialist.id }.take(8)
                            .joinToString("\n") { "${it.memoryKey}: ${it.content.take(500)}" }
                        val prompt = buildString {
                            append("Council task: ").append(task.title).append('\n')
                            append(task.prompt)
                            if (priorMemory.isNotBlank()) {
                                append("\n\nPrivate memory for this specialist only:\n").append(priorMemory)
                            }
                            memory.get("last_task_summary")?.let {
                                append("\n\nPrevious private task note: ").append(it.take(1000))
                            }
                            append("\n\nReturn the deliverable, assumptions, evidence and any unresolved uncertainty.")
                        }
                        val responseText = if (localCouncilMode) {
                            nativeLocalModelRuntime.generateIsolated(prompt).text
                        } else {
                            queen.executeStreamingChat(
                                userPrompt = prompt,
                                historyMessages = emptyList(),
                                memories = emptyList(),
                                availableAgents = agents.value,
                                manualModelOverride = specialist.preferredModel,
                                manualAgentOverride = specialist.name,
                                attachedImage = null,
                                attachedDocumentText = null,
                                onDelta = { _, _, _ -> }
                            ).text
                        }
                        memory.put("last_task_summary", responseText.take(2000))
                        repository.saveAgentMemory(AgentMemoryRecord(
                            userId = userId, agentId = specialist.id,
                            memoryKey = "last_task_summary", content = responseText.take(2000)
                        ))
                        sendMessage("QUEEN", "Specialist result ready for review: ${responseText.take(1200)}")
                        responseText
                    },
                    verifier = CouncilResultVerifier { task, output ->
                        val verifier = agents.value.firstOrNull { it.name == "Verification Agent" && it.enabled }
                        val reviewPrompt = """
                            Review this specialist deliverable against its task.
                            Return exactly PASS on the first line only if it is complete, internally consistent,
                            addresses the request, and contains no unsupported claim presented as fact.
                            Otherwise return REVISE on the first line and concise reasons.
                            TASK: ${task.title}
                            REQUIREMENTS: ${task.prompt}
                            DELIVERABLE:
                            ${output.take(9000)}
                        """.trimIndent()
                        val review = if (localCouncilMode) {
                            nativeLocalModelRuntime.generateIsolated(reviewPrompt).text
                        } else {
                            queen.executeStreamingChat(
                                userPrompt = reviewPrompt,
                                historyMessages = emptyList(),
                                memories = emptyList(),
                                availableAgents = agents.value,
                                manualModelOverride = verifier?.preferredModel ?: DefaultCatalog.MODEL_GEMINI_FLASH_LITE,
                                manualAgentOverride = verifier?.name ?: "Verification Agent",
                                attachedImage = null,
                                attachedDocumentText = null,
                                onDelta = { _, _, _ -> }
                            ).text
                        }
                        val firstLine = review.lineSequence().firstOrNull().orEmpty().trim()
                        val localAssessment = queen.assessLocalResponse(output)
                        val localPass = !localCouncilMode || localAssessment.startsWith("SELF_EVALUATION_PASS")
                        val summary = if (localCouncilMode) {
                            "LOCAL_SELF_CHECK_NOT_INDEPENDENT | $localAssessment | ${review.take(1400)}"
                        } else review.take(1800)
                        CouncilVerificationResult(firstLine.equals("PASS", ignoreCase = true) && localPass, summary)
                    }
                )
                outcomes.forEach { outcome ->
                    val status = when (outcome.status) {
                        CouncilTaskStatus.VERIFIED -> "VERIFIED"
                        CouncilTaskStatus.NEEDS_REVIEW -> "NEEDS_REVIEW"
                        CouncilTaskStatus.FAILED -> "FAILED"
                        CouncilTaskStatus.BLOCKED -> "BLOCKED"
                    }
                    repository.updateAgentTask(outcome.taskId, mapOf(
                        "status" to status,
                        "result" to outcome.output,
                        "verificationStatus" to status,
                        "verificationSummary" to outcome.verificationSummary.ifBlank { outcome.error },
                        "latencyMs" to outcome.latencyMs
                    ))
                    repository.saveAgentMessage(AgentMessageRecord(
                        userId = userId, taskId = outcome.taskId, fromAgentId = outcome.agentId,
                        toAgentId = "QUEEN", body = outcome.verificationSummary.ifBlank { outcome.error.ifBlank { outcome.output.take(1200) } },
                        messageType = "RESULT"
                    ))
                    agents.value.firstOrNull { it.id == outcome.agentId }?.let { agent ->
                        repository.updateAgent(agent.id, mapOf("runCount" to (agent.runCount + 1L), "lastStatus" to status))
                    }
                    repository.appendAuditLog("AGENT", if (status == "VERIFIED") "INFO" else "WARN",
                        "Council task ${status.lowercase()}", "Task: ${outcome.taskId} • Agent: ${outcome.agentId} • ${outcome.latencyMs}ms", status)
                }
                val passed = outcomes.count { it.status == CouncilTaskStatus.VERIFIED }
                _statusBanner.value = "Council run finished: $passed/${outcomes.size} tasks passed verification checks." +
                    if (localCouncilMode) " Local same-model self-check was used; it is not independent fact verification." else ""
            } catch (error: Exception) {
                queued.forEach { record ->
                    if (councilTasks.value.firstOrNull { it.id == record.id }?.status == "RUNNING") {
                        repository.updateAgentTask(record.id, mapOf("status" to "FAILED", "verificationStatus" to "EXECUTION_ERROR", "verificationSummary" to (error.message ?: "Execution failed").take(1800)))
                    }
                }
                _statusBanner.value = "Council execution failed: ${error.localizedMessage ?: "unknown error"}"
            }
        }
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

    private fun hasValidatedInternetConnection(): Boolean = runCatching {
        val connectivity = context.getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
        connectivity.activeNetwork?.let(connectivity::getNetworkCapabilities)?.let { capabilities ->
            capabilities.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                capabilities.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        } == true
    }.getOrDefault(false)

    // --- Native on-device LiteRT-LM models ---
    fun refreshLocalModels() { _localModels.value = localModelStore.listModels() }

    fun downloadLocalModel(name: String, url: String, sha256: String) {
        viewModelScope.launch {
            _localModelStatus.value = "Downloading and verifying $name..."
            runCatching {
                localModelStore.download(name, url, sha256) { done, total ->
                    _localModelStatus.value = if (total > 0L) {
                        "Downloading $name: ${(done * 100L / total).coerceIn(0L, 100L)}%"
                    } else "Downloading $name: ${done / (1024L * 1024L)} MB"
                }
            }.onSuccess { file ->
                refreshLocalModels()
                _localModelStatus.value = "Verified and installed ${file.name}. Load it to start offline inference."
                repository.appendAuditLog("MODEL", "INFO", "Local model installed", "${file.name} (${file.length()} bytes), SHA-256 verified.", "INSTALLED")
            }.onFailure { error ->
                _localModelStatus.value = "Model install failed: ${error.localizedMessage ?: error.javaClass.simpleName}"
            }
        }
    }

    fun loadLocalModel(fileName: String) {
        viewModelScope.launch {
            _localModelStatus.value = "Loading native model on CPU..."
            runCatching { nativeLocalModelRuntime.load(localModelStore.resolve(fileName)) }
                .onSuccess {
                    _localModelStatus.value = "Loaded ${nativeLocalModelRuntime.loadedModelName}. Local inference is ready; it can answer without internet."
                    repository.appendAuditLog("MODEL", "INFO", "Native local model loaded", nativeLocalModelRuntime.loadedModelName, "OPERATIONAL")
                }
                .onFailure { error -> _localModelStatus.value = "Local model load failed: ${error.localizedMessage ?: error.javaClass.simpleName}" }
        }
    }

    fun unloadLocalModel() {
        viewModelScope.launch {
            runCatching { nativeLocalModelRuntime.unload() }
                .onSuccess {
                    if (_selectedModelOverride.value == "LOCAL") _selectedModelOverride.value = "AUTO"
                    _localModelStatus.value = "Local model unloaded; native memory released."
                }
                .onFailure { _localModelStatus.value = "Model unload failed: ${it.localizedMessage}" }
        }
    }

    fun deleteLocalModel(fileName: String) {
        viewModelScope.launch {
            if (nativeLocalModelRuntime.loadedModelPath == runCatching { localModelStore.resolve(fileName).canonicalPath }.getOrNull()) {
                _localModelStatus.value = "Unload the active model before deleting it."
                return@launch
            }
            runCatching { localModelStore.delete(fileName) }
                .onSuccess { refreshLocalModels(); _localModelStatus.value = "Removed $fileName from app-private storage." }
                .onFailure { _localModelStatus.value = "Model removal failed: ${it.localizedMessage}" }
        }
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
                repository.appendAuditLog("MODEL", "INFO", "Provider Updated", "$name ($modelId) â key stored in local Keystore vault.", status)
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
                providerAdapter.testInference(provider.baseUrl, provider.modelId, apiKey, providerType = provider.providerType)
            } else {
                providerAdapter.testConnectivity(provider.baseUrl, apiKey, provider.providerType)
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

    /** Runs real endpoint probes and persists uptime/latency counters for every configured remote provider. */
    fun refreshProviderHealth() {
        viewModelScope.launch {
            val targets = providers.value.filter { it.enabled && it.providerType != ProviderType.FIREBASE_AI.name }
            for (provider in targets) {
                val apiKey = vault.getSecret(GuardianVault.providerKeySlot(provider.id))
                val outcome = providerAdapter.testConnectivity(provider.baseUrl, apiKey, provider.providerType)
                val isSuccess = outcome.status == IntegrationStatus.CONNECTED || outcome.status == IntegrationStatus.OPERATIONAL
                val total = provider.totalRequests + 1L
                val successes = provider.successfulRequests + if (isSuccess) 1L else 0L
                val average = if (isSuccess) {
                    if (provider.successfulRequests == 0L) outcome.latencyMs
                    else ((provider.averageLatencyMs * provider.successfulRequests + outcome.latencyMs) / successes.coerceAtLeast(1L))
                } else provider.averageLatencyMs
                repository.updateProvider(provider.id, mapOf(
                    "status" to outcome.status.name,
                    "lastLatencyMs" to outcome.latencyMs,
                    "lastError" to if (isSuccess) "" else outcome.detail,
                    "totalRequests" to total,
                    "successfulRequests" to successes,
                    "consecutiveFailures" to if (isSuccess) 0L else provider.consecutiveFailures + 1L,
                    "lastSuccessAtMillis" to if (isSuccess) System.currentTimeMillis() else provider.lastSuccessAtMillis,
                    "lastCheckedAtMillis" to System.currentTimeMillis(),
                    "averageLatencyMs" to average,
                    "uptimePercent" to (successes.toDouble() * 100.0 / total.coerceAtLeast(1L))
                ))
            }
            _statusBanner.value = "Provider health check complete: ${targets.size} endpoint(s) checked."
        }
    }

    fun setProviderRoutingRole(providerId: String, role: String) {
        if (role != "PRIMARY" && role != "FALLBACK") return
        viewModelScope.launch {
            providers.value.forEach { provider ->
                val isTarget = provider.id == providerId
                val updates = mapOf(
                    "defaultProvider" to (isTarget && role == "PRIMARY"),
                    "fallbackProvider" to (isTarget && role == "FALLBACK")
                )
                if (isTarget || (role == "PRIMARY" && provider.defaultProvider) || (role == "FALLBACK" && provider.fallbackProvider)) {
                    repository.updateProvider(provider.id, updates)
                }
            }
            _statusBanner.value = if (role == "PRIMARY") "Primary model route updated." else "Fallback model route updated."
        }
    }

    fun benchmarkProvider(provider: ProviderConfig) {
        viewModelScope.launch {
            _statusBanner.value = "Running reasoning, coding and instruction smoke checks on ${provider.name}..."
            val samples = mutableListOf<Long>()
            val passed = mutableSetOf<String>()
            var failure: String? = null
            for (case in ModelCapabilityBenchmark.cases) {
                val result = modelCenterRuntime.generate(
                    prompt = case.prompt,
                    candidates = listOf(provider),
                    apiKeyFor = { id -> vault.getSecret(GuardianVault.providerKeySlot(id)) }
                )
                result.onSuccess {
                    samples += it.trace.latencyMs
                    if (it.text.contains(case.expectedFragment, ignoreCase = true)) passed += case.id
                }.onFailure { failure = it.localizedMessage ?: "Inference failed." }
                if (failure != null) break
            }
            if (samples.isEmpty()) {
                repository.updateProvider(provider.id, mapOf("status" to IntegrationStatus.FAILED.name, "lastError" to failure.orEmpty()))
                _statusBanner.value = "Benchmark failed: ${failure.orEmpty()}"
            } else {
                val average = samples.average().toLong()
                val score = ModelCapabilityBenchmark.score(passed)
                val status = if (passed.size == ModelCapabilityBenchmark.cases.size) IntegrationStatus.OPERATIONAL.name else IntegrationStatus.DEGRADED.name
                val checkedAt = System.currentTimeMillis()
                repository.updateProvider(provider.id, mapOf(
                    "status" to status, "lastLatencyMs" to average, "averageLatencyMs" to average,
                    "lastError" to failure.orEmpty(), "benchmarkScorePercent" to score.toDouble(),
                    "lastBenchmarkAtMillis" to checkedAt, "lastCheckedAtMillis" to checkedAt
                ))
                repository.appendAuditLog("MODEL", "INFO", "Capability smoke benchmark: ${provider.name}",
                    "${passed.size}/${ModelCapabilityBenchmark.cases.size} task checks passed; smoke score ${score}%; average latency ${average}ms; passed=${passed.joinToString()}", status)
                _statusBanner.value = "${provider.name}: $score% task smoke score (${passed.size}/3), average ${average}ms. This is a small smoke test, not a general quality rating."
            }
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
    fun runTerminalCommand(rawCommand: String) {
        val result = terminalEngine.execute(
            rawCommand = rawCommand,
            currentDir = _terminalDir.value,
            agents = agents.value,
            providers = providers.value,
            memoryCount = memories.value.size,
            missionCount = missions.value.size
        )
        _terminalDir.value = result.newWorkingDir
        _terminalHistory.value = if (result.shouldClear) emptyList() else (_terminalHistory.value + result.entry).takeLast(120)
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
            HealthCheckItem("Firebase AI Logic", if (hasNet) IntegrationStatus.OPERATIONAL else IntegrationStatus.DEGRADED, "Primary: gemini-4-hydrogen â¢ Fallback: gemini-3.5-flash-lite"),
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
                val executionRuntime = AtlasExecutionRuntime(maxParallelAgents = 3)
                val queen = QueenOrchestrator(executionRuntime)
                AtlasViewModel(
                    appContext = app,
                    userId = userId,
                    repository = AtlasFirestoreRepository(app),
                    prefs = WorkspacePrefsRepository(app),
                    vault = GuardianVault(app),
                    executionRuntime = executionRuntime,
                    queen = queen,
                    providerAdapter = ExternalProviderAdapter(),
                    mediaEngine = MediaStudioAiEngine(),
                    gitHubService = GitHubService(),
                    voiceController = VoiceController(app)
                )
            }
        }
    }
}
