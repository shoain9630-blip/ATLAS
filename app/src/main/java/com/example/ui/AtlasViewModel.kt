package com.example.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.core.ai.AutonomousRepoEngineer
import com.example.core.ai.CouncilDeliberationEngine
import com.example.core.ai.CouncilSessionState
import com.example.core.ai.ExternalProviderAdapter
import com.example.core.ai.FeedbackRecord
import com.example.core.ai.GeneratedAudioAsset
import com.example.core.ai.LearningFeedbackEngine
import com.example.core.ai.MediaStudioAiEngine
import com.example.core.ai.OutputVerificationEngine
import com.example.core.ai.QueenOrchestrator
import com.example.core.ai.QueenTelemetryTracker
import com.example.core.ai.RepoEngineerState
import com.example.core.ai.RoutingTelemetryPoint
import com.example.core.ai.SupervisorExecutionEngine
import com.example.core.ai.SupervisorLog
import com.example.core.ai.SupervisorTask
import com.example.core.ai.ToolApprovalRequest
import com.example.core.ai.ToolDescriptor
import com.example.core.ai.ToolRegistry
import com.example.core.ai.VideoCompositionPlan
import com.example.core.ai.VoiceController
import com.example.core.automation.AtlasEventType
import com.example.core.automation.AtlasNotificationHelper
import com.example.core.automation.AtlasSchedulerEngine
import com.example.core.automation.ScheduledTriggerRule
import com.example.core.automation.TriggerExecutionRecord
import com.example.core.data.AtlasFirestoreRepository
import com.example.core.data.DuplicateMemoryPair
import com.example.core.data.MemorySearchHit
import com.example.core.data.MemoryVectorVault
import com.example.core.data.WorkspacePrefsRepository
import com.example.core.model.*
import com.example.core.security.AtlasExportEngine
import com.example.core.security.CrashBreadcrumb
import com.example.core.security.CrashRecoveryManager
import com.example.core.security.DeviceResourceMonitor
import com.example.core.security.DeviceResourceSnapshot
import com.example.core.security.ExportBundleResult
import com.example.core.security.GuardianVault
import com.example.core.security.PermissionProfile
import com.example.core.ai.LocalInstalledModel
import com.example.core.ai.LocalOllamaManager
import com.example.core.tools.AtlasTerminalEngine
import com.example.core.tools.BrowserIntelligence
import com.example.core.tools.ComposioAccountSummary
import com.example.core.tools.ConnectorHubService
import com.example.core.tools.GitHubAccountInfo
import com.example.core.tools.GitHubService
import com.example.core.tools.GitProviderType
import com.example.core.tools.McpServerConfig
import com.example.core.tools.RepoConnectionConfig
import com.example.core.tools.RepoFileEntry
import com.example.core.tools.UniversalRepoItem
import com.example.core.tools.UniversalRepoService
import com.example.core.tools.WebsiteRiskLevel
import com.example.core.tools.WebsiteSafetyEngine
import com.example.core.tools.WebsiteSafetyVerdict
import com.example.core.tools.WorkflowRunSummary
import com.example.core.operator.AiCallingEngine
import com.example.core.operator.AudioAnalysisReport
import com.example.core.operator.CallHistoryRecord
import com.example.core.operator.CallLanguage
import com.example.core.operator.CallPhase
import com.example.core.operator.CallTurn
import com.example.core.operator.EarsAudioIntelligence
import com.example.core.operator.EarsLiveWaveState
import com.example.core.operator.EarsWaveformBus
import com.example.core.operator.EyesCaptureBus
import com.example.core.operator.EyesSessionState
import com.example.core.operator.EyesVisionAnalyzer
import com.example.core.operator.HandsActionBus
import com.example.core.operator.HandsState
import com.example.core.operator.VideoEditIntelligence
import com.example.core.operator.VideoEditPlan
import com.example.core.ai.WakeWordPreferences
import com.example.ui.theme.AtlasAccentPreset
import com.example.ui.theme.CornerRadiusStyle
import com.example.ui.theme.SurfaceTintStyle
import com.example.ui.theme.ThemePreferences
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

private const val TAG = "AtlasViewModel"

sealed interface MediaStudioState {
    data object Idle : MediaStudioState
    data object Loading : MediaStudioState
    data class Success(
        val bitmap: Bitmap,
        val prompt: String,
        val modelName: String = DefaultCatalog.MODEL_NANO_BANANA
    ) : MediaStudioState
    data class Error(val message: String) : MediaStudioState
}

sealed interface AudioStudioState {
    data object Idle : AudioStudioState
    data object Loading : AudioStudioState
    data class Success(val asset: GeneratedAudioAsset) : AudioStudioState
    data class Error(val message: String) : AudioStudioState
}

sealed interface VideoCompositionState {
    data object Idle : VideoCompositionState
    data object Loading : VideoCompositionState
    data class Success(val plan: VideoCompositionPlan) : VideoCompositionState
    data class Error(val message: String) : VideoCompositionState
}

data class UniversalRepoUiState(
    val activeConnection: RepoConnectionConfig? = null,
    val repos: List<UniversalRepoItem> = emptyList(),
    val files: List<RepoFileEntry> = emptyList(),
    val isLoading: Boolean = false,
    val statusMessage: String? = null
)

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
    val voiceController: VoiceController,
    val toolRegistry: ToolRegistry = ToolRegistry(),
    val vectorVault: MemoryVectorVault = MemoryVectorVault(
        snapshotFile = File(appContext.applicationContext.filesDir, "atlas_memory_vectors.dat"),
        secretChecker = { vault.containsLikelySecret(it) }
    )
) : ViewModel() {

    private val context = appContext.applicationContext
    val terminalEngine = AtlasTerminalEngine(prefs.workspaceRoot)

    val supervisorEngine = SupervisorExecutionEngine(
        toolRegistry = toolRegistry,
        snapshotFile = File(context.filesDir, "atlas_supervisor_state.dat"),
        onAuditEvent = { category, severity, title, detail, status ->
            viewModelScope.launch {
                repository.appendAuditLog(category, severity, title, detail, status)
            }
        }
    )

    val supervisorTasks: StateFlow<List<SupervisorTask>> = supervisorEngine.tasks
    val supervisorLogs: StateFlow<List<SupervisorLog>> = supervisorEngine.logs
    val pendingApprovals: StateFlow<List<ToolApprovalRequest>> = supervisorEngine.pendingApprovals
    val registeredTools: StateFlow<List<ToolDescriptor>> = toolRegistry.tools

    private val _vectorIndexCount = MutableStateFlow(0)
    val vectorIndexCount: StateFlow<Int> = _vectorIndexCount.asStateFlow()

    private val _lastRestoreSummary = MutableStateFlow("Checking local vector vault...")
    val lastRestoreSummary: StateFlow<String> = _lastRestoreSummary.asStateFlow()

    private val _restoredMemoriesCache = MutableStateFlow<List<MemoryRecord>>(emptyList())
    val restoredMemoriesCache: StateFlow<List<MemoryRecord>> = _restoredMemoriesCache.asStateFlow()

    private val _duplicateMemories = MutableStateFlow<List<DuplicateMemoryPair>>(emptyList())
    val duplicateMemories: StateFlow<List<DuplicateMemoryPair>> = _duplicateMemories.asStateFlow()

    val councilEngine = CouncilDeliberationEngine()
    val councilState: StateFlow<CouncilSessionState> = councilEngine.state
    private var councilJob: Job? = null

    val universalRepoService = UniversalRepoService()
    val repoEngineer = AutonomousRepoEngineer(universalRepoService)
    val repoEngineerState: StateFlow<RepoEngineerState> = repoEngineer.state

    val telemetryTracker = QueenTelemetryTracker(File(context.filesDir, "atlas_telemetry.json"))
    val telemetryPoints: StateFlow<List<RoutingTelemetryPoint>> = telemetryTracker.points

    val feedbackEngine = LearningFeedbackEngine(File(context.filesDir, "atlas_feedback.json"))
    val learningFeedback: StateFlow<List<FeedbackRecord>> = feedbackEngine.records

    val exportEngine = AtlasExportEngine(vault, prefs.workspaceRoot)
    val connectorHub = ConnectorHubService()

    val schedulerEngine = AtlasSchedulerEngine(
        context = context,
        onSequenceTriggered = { rule, detail ->
            repository.appendAuditLog(
                category = "AUTOMATION",
                severity = "INFO",
                title = "Trigger Fired: ${rule.name}",
                detail = "${rule.eventType.name} | ${rule.agentSequence.joinToString("->")} | $detail",
                status = if (rule.requireApproval) "AWAITING_APPROVAL" else "TRIGGERED"
            )
        }
    )
    val scheduledRules: StateFlow<List<ScheduledTriggerRule>> = schedulerEngine.rules
    val triggerHistory: StateFlow<List<TriggerExecutionRecord>> = schedulerEngine.history

    private val _mcpServerState = MutableStateFlow(McpServerConfig("default_mcp", "MCP Server", ""))
    val mcpServerState: StateFlow<McpServerConfig> = _mcpServerState.asStateFlow()

    private val _composioAccounts = MutableStateFlow<List<ComposioAccountSummary>>(emptyList())
    val composioAccounts: StateFlow<List<ComposioAccountSummary>> = _composioAccounts.asStateFlow()

    private val _composioStatus = MutableStateFlow("")
    val composioStatus: StateFlow<String> = _composioStatus.asStateFlow()

    private val _workflowRuns = MutableStateFlow<List<WorkflowRunSummary>>(emptyList())
    val workflowRuns: StateFlow<List<WorkflowRunSummary>> = _workflowRuns.asStateFlow()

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
    val devices: StateFlow<List<ConnectedDevice>> = safeListState(repository.observeDevices())

    val themeMode: StateFlow<String> = prefs.themeMode
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), "DARK")
    val themePreferences: StateFlow<ThemePreferences> = prefs.themePreferences
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), ThemePreferences())
    val autoMemoryExtract: StateFlow<Boolean> = prefs.autoMemoryExtract
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), true)
    val requireTerminalApproval: StateFlow<Boolean> = prefs.requireTerminalApproval
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), true)
    val autoSpeakReplies: StateFlow<Boolean> = prefs.autoSpeakReplies
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), false)
    val wakeWordPreferences: StateFlow<WakeWordPreferences> = prefs.wakeWordPreferences
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), WakeWordPreferences())
    val permissionProfile: StateFlow<PermissionProfile> = prefs.permissionProfile
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), PermissionProfile.BALANCED_OPERATOR)

    val blockedWebsites: StateFlow<Set<String>> = prefs.blockedWebsites
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptySet())

    // --- Multimodal Phone Operator ---
    val aiCallingEngine = AiCallingEngine(File(context.filesDir, "atlas_call_history.json"))
    val eyesState: StateFlow<EyesSessionState> = EyesCaptureBus.state
    val handsState: StateFlow<HandsState> = HandsActionBus.state
    val callPhase: StateFlow<CallPhase> = aiCallingEngine.phase
    val callTurns: StateFlow<List<CallTurn>> = aiCallingEngine.turns
    val callHistory: StateFlow<List<CallHistoryRecord>> = aiCallingEngine.history

    private val _eyesBusy = MutableStateFlow(false)
    val eyesBusy: StateFlow<Boolean> = _eyesBusy.asStateFlow()

    private val _audioReport = MutableStateFlow<AudioAnalysisReport?>(null)
    val audioReport: StateFlow<AudioAnalysisReport?> = _audioReport.asStateFlow()

    private val _audioBusy = MutableStateFlow(false)
    val audioBusy: StateFlow<Boolean> = _audioBusy.asStateFlow()

    val earsLiveWave: StateFlow<EarsLiveWaveState> = EarsWaveformBus.state

    private val _videoEditPlan = MutableStateFlow<VideoEditPlan?>(null)
    val videoEditPlan: StateFlow<VideoEditPlan?> = _videoEditPlan.asStateFlow()

    private val _lastWebsiteVerdict = MutableStateFlow<WebsiteSafetyVerdict?>(null)
    val lastWebsiteVerdict: StateFlow<WebsiteSafetyVerdict?> = _lastWebsiteVerdict.asStateFlow()

    val ollamaManager = LocalOllamaManager()
    private val _ollamaModels = MutableStateFlow<List<LocalInstalledModel>>(emptyList())
    val ollamaModels: StateFlow<List<LocalInstalledModel>> = _ollamaModels.asStateFlow()
    private val _ollamaStatus = MutableStateFlow<String?>(null)
    val ollamaStatus: StateFlow<String?> = _ollamaStatus.asStateFlow()
    private val _ollamaBusy = MutableStateFlow(false)
    val ollamaBusy: StateFlow<Boolean> = _ollamaBusy.asStateFlow()

    private val _lastCrash = MutableStateFlow<CrashBreadcrumb?>(CrashRecoveryManager.readLastCrash(context.filesDir))
    val lastCrash: StateFlow<CrashBreadcrumb?> = _lastCrash.asStateFlow()
    private val _deviceResources = MutableStateFlow<DeviceResourceSnapshot>(DeviceResourceMonitor.snapshot(context))
    val deviceResources: StateFlow<DeviceResourceSnapshot> = _deviceResources.asStateFlow()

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

    private val _pendingAttachment = MutableStateFlow<PendingAttachment?>(null)
    val pendingAttachment: StateFlow<PendingAttachment?> = _pendingAttachment.asStateFlow()

    private val _isListeningVoice = MutableStateFlow(false)
    val isListeningVoice: StateFlow<Boolean> = _isListeningVoice.asStateFlow()

    private val _statusBanner = MutableStateFlow<String?>(null)
    val statusBanner: StateFlow<String?> = _statusBanner.asStateFlow()

    private val _mediaState = MutableStateFlow<MediaStudioState>(MediaStudioState.Idle)
    val mediaState: StateFlow<MediaStudioState> = _mediaState.asStateFlow()

    private val _audioStudioState = MutableStateFlow<AudioStudioState>(AudioStudioState.Idle)
    val audioStudioState: StateFlow<AudioStudioState> = _audioStudioState.asStateFlow()

    private val _videoCompositionState = MutableStateFlow<VideoCompositionState>(VideoCompositionState.Idle)
    val videoCompositionState: StateFlow<VideoCompositionState> = _videoCompositionState.asStateFlow()

    private val _videoBriefOutput = MutableStateFlow("")
    val videoBriefOutput: StateFlow<String> = _videoBriefOutput.asStateFlow()

    private val _universalRepoState = MutableStateFlow(UniversalRepoUiState())
    val universalRepoState: StateFlow<UniversalRepoUiState> = _universalRepoState.asStateFlow()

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
        bindToolHandlers()
        // Restore local memory vector index immediately for instant cold-start recall
        val restored = vectorVault.restoreSnapshot()
        if (restored.restoredFromDisk && restored.records.isNotEmpty()) {
            _restoredMemoriesCache.value = restored.records
            _vectorIndexCount.value = restored.vectorsById.size
            _lastRestoreSummary.value = "Restored ${restored.vectorsById.size} vector embeddings from device vault."
        } else {
            _lastRestoreSummary.value = "No prior local snapshot yet; syncing from Firestore."
        }

        // Keep local vector vault & duplicate index synced whenever Firestore memories update
        viewModelScope.launch {
            memories.collect { list ->
                if (list.isNotEmpty()) {
                    val count = withContext(Dispatchers.Default) {
                        vectorVault.persistSnapshot(list).getOrDefault(list.size)
                    }
                    _vectorIndexCount.value = count
                    _duplicateMemories.value = withContext(Dispatchers.Default) {
                        vectorVault.findDuplicates(list)
                    }
                    _lastRestoreSummary.value = "Synced & indexed $count persistent memories (${MemoryVectorVault.VECTOR_DIM}-dim)."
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

    private fun bindToolHandlers() {
        toolRegistry.bindHandler("memory_search") { input ->
            val pool = memories.value.ifEmpty { _restoredMemoriesCache.value }
            val hits = vectorVault.hybridSearch(input, pool, limit = 5)
            if (hits.isEmpty()) {
                Result.success("No matching memories found in vault.")
            } else {
                val summary = hits.joinToString("\n") {
                    "- ${it.record.title} [${it.record.category}] (score ${"%.2f".format(it.score)})"
                }
                Result.success(summary)
            }
        }
        toolRegistry.bindHandler("memory_save") { input ->
            if (vault.containsLikelySecret(input)) {
                Result.failure(SecurityException("Blocked potential secret/key from Memory Universe."))
            } else {
                val saved = repository.saveMemory(
                    MemoryRecord(
                        userId = userId,
                        category = MemoryCategory.WORKING.name,
                        title = input.take(48).ifBlank { "Supervisor Note" },
                        content = input.take(2000),
                        tags = listOf("queen", "supervisor"),
                        importance = 6L
                    )
                )
                saved.map { id -> "Saved persistent memory '$id'." }
            }
        }
        toolRegistry.bindHandler("workspace_list") {
            val files = prefs.listWorkspaceFiles()
            refreshWorkspaceFiles()
            Result.success(
                if (files.isEmpty()) "/workspace is empty."
                else files.joinToString("\n") { "/workspace/${it.relativeTo(prefs.workspaceRoot).path} (${it.length()}B)" }
            )
        }
        toolRegistry.bindHandler("workspace_read") { relPath ->
            val target = prefs.safeResolve(relPath.trim().ifBlank { "README.md" })
                ?: return@bindHandler Result.failure(SecurityException("Path escapes /workspace sandbox."))
            if (!target.exists() || !target.isFile) {
                Result.failure(IllegalArgumentException("File not found: $relPath"))
            } else {
                Result.success(target.readText().take(2000))
            }
        }
        toolRegistry.bindHandler("workspace_write") { payload ->
            val parts = payload.split("\n", limit = 2)
            val relPath = parts.firstOrNull()?.trim().orEmpty().ifBlank { "notes/queen_note.md" }
            val body = parts.getOrNull(1) ?: payload
            prefs.writeWorkspaceFile(relPath, body).map {
                refreshWorkspaceFiles()
                "Wrote ${it.length()} bytes to /workspace/$relPath"
            }
        }
        toolRegistry.bindHandler("terminal_command") { cmd ->
            val result = terminalEngine.execute(
                rawCommand = cmd,
                currentDir = _terminalDir.value,
                agents = agents.value,
                providers = providers.value,
                memoryCount = memories.value.size,
                missionCount = missions.value.size
            )
            _terminalDir.value = result.newWorkingDir
            if (!result.shouldClear) {
                _terminalHistory.value = (_terminalHistory.value + result.entry).takeLast(120)
            }
            refreshWorkspaceFiles()
            if (result.entry.isError) Result.failure(IllegalStateException(result.entry.output))
            else Result.success(result.entry.output.take(1200))
        }
        toolRegistry.bindHandler("github_status") {
            val state = _gitHubState.value
            val summary = if (state.status == IntegrationStatus.CONNECTED) {
                "GitHub connected as @${state.account?.login} with ${state.repos.size} repositories."
            } else {
                "GitHub status: ${state.status.label}. Configure PAT in GitHub screen."
            }
            Result.success(summary)
        }
        toolRegistry.bindHandler("browser_validate_url") { rawUrl ->
            val validated = BrowserIntelligence.normalizeAndValidateUrl(rawUrl)
            validated.map { "Safe URL verified: $it" }
        }
        toolRegistry.bindHandler("model_health_check") {
            val list = providers.value
            val defaultProv = list.firstOrNull { it.defaultProvider }?.name ?: "Gemini 4 Hydrogen (default)"
            val fallbackProv = list.firstOrNull { it.fallbackProvider }?.name ?: "Gemini 3.5 Flash-Lite (fallback)"
            Result.success("Models=${list.size}, Active Default=$defaultProv, Fallback=$fallbackProv")
        }
        toolRegistry.bindHandler("system_diagnostics") {
            runSystemHealthCheck()
            val summary = _healthItems.value.joinToString("\n") { "${it.subsystem}: ${it.status.label}" }
            Result.success(summary)
        }
        toolRegistry.bindHandler("eyes_analyze_screen") { question ->
            val frame = EyesCaptureBus.latestFrame
                ?: return@bindHandler Result.failure(IllegalStateException("No EYES screen snapshot captured yet. Open Phone Operator -> EYES to grant MediaProjection consent."))
            val privacy = EyesCaptureBus.state.value.privacyShieldEnabled
            val warning = EyesVisionAnalyzer.detectSensitiveKeywords(question)
            val result = EyesVisionAnalyzer.analyzeBitmap(frame, question.ifBlank { "Describe this screen and suggest next steps." }, privacy)
            result.onSuccess { EyesCaptureBus.setAnalysis(it, warning) }
            result
        }
        toolRegistry.bindHandler("ears_analyze_audio") {
            val report = _audioReport.value
                ?: return@bindHandler Result.failure(IllegalStateException("No audio analyzed yet. Open Phone Operator -> EARS to record a mic snippet."))
            Result.success("Class=${report.detectedClass.label}, BPM=${report.estimatedBpm}, SNR=${report.snrDb}dB, Grade=${report.qualityGrade}, Clip=${report.clippingRatioPercent}%")
        }
        toolRegistry.bindHandler("hands_execute_action") { payload ->
            val trimmed = payload.trim()
            val lower = trimmed.lowercase()
            when {
                lower.startsWith("type:") -> HandsActionBus.executeTypeText(trimmed.substringAfter(":").trim(), approved = true)
                lower in setOf("back", "home", "recents") -> HandsActionBus.executeGlobalNav(trimmed.uppercase(), approved = true)
                else -> HandsActionBus.executeClickByText(trimmed.removePrefix("click:").trim(), approved = true)
            }
        }
        toolRegistry.bindHandler("video_beat_sync_plan") { timeline ->
            val audio = _audioReport.value
                ?: return@bindHandler Result.failure(IllegalStateException("Record an audio snippet in EARS first to detect BPM and beat peaks."))
            val plan = VideoEditIntelligence.buildBeatSyncPlan(audio, timeline.ifBlank { EyesCaptureBus.state.value.lastAnalysis })
            _videoEditPlan.value = plan
            Result.success("Planned ${plan.cuts.size} cuts (BPM=${plan.bpm}, audio=${plan.audioQuality}). ${plan.soundNotes}")
        }
        toolRegistry.bindHandler("website_safety_check") { url ->
            val verdict = WebsiteSafetyEngine.evaluate(url, blockedWebsites.value)
            _lastWebsiteVerdict.value = verdict
            Result.success("[${verdict.level.label} • score ${verdict.score}/100] ${verdict.host}: ${verdict.reasons.joinToString(" ")}")
        }
        toolRegistry.bindHandler("ai_call_start") {
            aiCallingEngine.startSession()
            _currentDestination.value = AtlasDestination.PHONE_OPERATOR
            Result.success("In-app AI Voice Call session ready in Phone Operator.")
        }
    }

    // --- Multimodal Phone Operator Actions ---
    fun setEyesPrivacyShield(enabled: Boolean) {
        EyesCaptureBus.setPrivacyShield(enabled)
    }

    fun clearEyesFrame() {
        EyesCaptureBus.clearFrame()
        _statusBanner.value = "EYES snapshot cleared from memory."
    }

    fun analyzeCurrentScreen(question: String) {
        val frame = EyesCaptureBus.latestFrame ?: run {
            _statusBanner.value = "Capture a screen frame first using MediaProjection consent."
            return
        }
        val prompt = question.trim().ifBlank {
            "Identify visible UI elements, errors, video timeline tracks if present, and provide step-by-step guidance."
        }
        val privacy = EyesCaptureBus.state.value.privacyShieldEnabled
        val warn = EyesVisionAnalyzer.detectSensitiveKeywords(prompt)
        viewModelScope.launch {
            _eyesBusy.value = true
            EyesVisionAnalyzer.analyzeBitmap(frame, prompt, privacy)
                .onSuccess { analysis ->
                    val postWarn = warn ?: EyesVisionAnalyzer.detectSensitiveKeywords(analysis)
                    EyesCaptureBus.setAnalysis(analysis, postWarn)
                    _statusBanner.value = if (postWarn != null) "EYES analysis ready (Privacy Shield alert)." else "EYES screen analysis complete."
                }
                .onFailure { err ->
                    _statusBanner.value = "EYES analysis failed: ${err.localizedMessage}"
                }
            _eyesBusy.value = false
        }
    }

    fun recordAndAnalyzeAudio(seconds: Int = 4) {
        val hasMic = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (!hasMic) {
            _statusBanner.value = "Grant Microphone permission to analyze real audio."
            return
        }
        if (_audioBusy.value) return
        val durationSec = seconds.coerceIn(2, 8)
        val sampleRate = 16_000
        viewModelScope.launch {
            _audioBusy.value = true
            _statusBanner.value = "EARS listening for ${durationSec}s..."
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val totalSamples = sampleRate * durationSec
                    val minBuf = AudioRecord.getMinBufferSize(
                        sampleRate,
                        AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT
                    ).coerceAtLeast(sampleRate)
                    @Suppress("MissingPermission")
                    val recorder = AudioRecord(
                        MediaRecorder.AudioSource.MIC,
                        sampleRate,
                        AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT,
                        minBuf
                    )
                    check(recorder.state == AudioRecord.STATE_INITIALIZED) { "AudioRecord failed to initialize on this device." }
                    val pcm = ShortArray(totalSamples)
                    var readTotal = 0
                    try {
                        recorder.startRecording()
                        EarsWaveformBus.pushSample(0.05f, -48, sourceLabel = "LIVE MIC")
                        while (readTotal < totalSamples) {
                            val chunkLen = minOf(1024, totalSamples - readTotal)
                            val n = recorder.read(pcm, readTotal, chunkLen)
                            if (n > 0) {
                                val chunk = pcm.copyOfRange(readTotal, readTotal + n)
                                val (level, db, clipping) = EarsWaveformBus.computePcmChunkMetrics(chunk, n)
                                EarsWaveformBus.pushSample(level, db, sourceLabel = if (clipping) "CLIPPING" else "LIVE MIC", isClipping = clipping)
                                readTotal += n
                            } else if (n < 0) break
                        }
                    } finally {
                        runCatching { recorder.stop() }
                        runCatching { recorder.release() }
                        EarsWaveformBus.markIdle("CAPTURED", preservePeak = true)
                    }
                    val actual = if (readTotal < pcm.size) pcm.copyOf(readTotal.coerceAtLeast(0)) else pcm
                    EarsAudioIntelligence.analyzePcm16(actual, sampleRate)
                }
            }
            result.onSuccess { report ->
                _audioReport.value = report
                _statusBanner.value = "EARS: ${report.detectedClass.label} • ${report.estimatedBpm} BPM • SNR ${report.snrDb} dB"
            }.onFailure { err ->
                EarsWaveformBus.markIdle("ERROR", preservePeak = false)
                _statusBanner.value = "EARS capture failed: ${err.localizedMessage}"
            }
            _audioBusy.value = false
        }
    }

    fun executeHandsClick(text: String, approved: Boolean) {
        val res = HandsActionBus.executeClickByText(text.trim(), approved)
        _statusBanner.value = res.getOrElse { it.localizedMessage ?: "HANDS click blocked." }
    }

    fun executeHandsType(text: String, approved: Boolean) {
        val res = HandsActionBus.executeTypeText(text, approved)
        _statusBanner.value = res.getOrElse { it.localizedMessage ?: "HANDS type blocked." }
    }

    fun executeHandsNav(action: String, approved: Boolean) {
        val res = HandsActionBus.executeGlobalNav(action, approved)
        _statusBanner.value = res.getOrElse { it.localizedMessage ?: "HANDS nav blocked." }
    }

    fun dumpHandsUi() {
        val res = HandsActionBus.dumpVisibleUiSummary()
        res.onSuccess { summary ->
            EyesCaptureBus.setAnalysis(summary, EyesVisionAnalyzer.detectSensitiveKeywords(summary))
            _statusBanner.value = "Captured visible UI outline (passwords masked)."
        }.onFailure { err ->
            _statusBanner.value = err.localizedMessage ?: "Could not read active UI."
        }
    }

    fun emergencyStopHands() {
        voiceController.stopSpeaking()
        voiceController.stopListening()
        HandsActionBus.emergencyStop()
        _statusBanner.value = "EMERGENCY STOP activated. All HANDS actions halted."
    }

    fun resumeHandsAfterStop() {
        HandsActionBus.resumeAfterEmergencyStop()
        _statusBanner.value = "HANDS controls re-armed by operator."
    }

    fun startAiCall(language: CallLanguage) {
        voiceController.setLanguage(language.code)
        aiCallingEngine.startSession()
        _statusBanner.value = "In-app AI Voice Call started (${language.label})."
    }

    fun sendAiCallMessage(utterance: String, language: CallLanguage, shareScreenContext: Boolean) {
        val clean = utterance.trim()
        if (clean.isBlank()) return
        voiceController.stopSpeaking()
        viewModelScope.launch {
            val screenSummary = if (shareScreenContext) EyesCaptureBus.state.value.lastAnalysis else null
            aiCallingEngine.processUserUtterance(clean, language, shareScreenContext, screenSummary)
                .onSuccess { reply ->
                    voiceController.setLanguage(language.code)
                    voiceController.speak(reply)
                }
                .onFailure { err ->
                    _statusBanner.value = "Voice reply failed: ${err.localizedMessage}"
                }
        }
    }

    fun interruptAiCall() {
        voiceController.stopSpeaking()
        voiceController.stopListening()
        aiCallingEngine.interruptForBargeIn()
        _statusBanner.value = "Barge-in interrupt: ready for your voice."
    }

    fun endAiCall(language: CallLanguage, shareScreenContext: Boolean) {
        voiceController.stopSpeaking()
        voiceController.stopListening()
        val rec = aiCallingEngine.endSession(language, shareScreenContext)
        _statusBanner.value = if (rec != null) "Call ended & saved (${rec.turnCount} turns)." else "Call ended."
    }

    fun buildVideoEditPlan(timelineNote: String, clipCount: Int = 6) {
        val report = _audioReport.value ?: run {
            _statusBanner.value = "Capture audio in EARS first to detect BPM & beat markers."
            return
        }
        val combinedTimeline = timelineNote.trim().ifBlank { EyesCaptureBus.state.value.lastAnalysis }
        val plan = VideoEditIntelligence.buildBeatSyncPlan(report, combinedTimeline, clipCount)
        _videoEditPlan.value = plan
        _statusBanner.value = "Video plan ready: ${plan.cuts.size} cuts (${plan.bpm} BPM). Approval required."
    }

    fun addBlockedWebsite(domain: String) {
        viewModelScope.launch {
            prefs.addBlockedWebsite(domain)
            _statusBanner.value = "Added '${domain.trim()}' to blocked websites list."
        }
    }

    fun removeBlockedWebsite(domain: String) {
        viewModelScope.launch {
            prefs.removeBlockedWebsite(domain)
            _statusBanner.value = "Removed '$domain' from blocklist."
        }
    }

    fun checkWebsiteSafety(rawUrl: String): WebsiteSafetyVerdict {
        val verdict = WebsiteSafetyEngine.evaluate(rawUrl, blockedWebsites.value)
        _lastWebsiteVerdict.value = verdict
        if (verdict.level != WebsiteRiskLevel.SAFE) {
            logBrowserEvent("SAFETY_${verdict.level.label}", verdict.url, verdict.reasons.joinToString("; "))
        }
        return verdict
    }

    // --- QUEEN Supervisor Orchestration Actions ---
    fun dispatchSupervisorGoal(goal: String) {
        if (goal.isBlank()) return
        viewModelScope.launch {
            val agentNames = agents.value.filter { it.enabled }.map { it.name }
            val result = supervisorEngine.submitAndRun(goal, availableAgentNames = agentNames)
            _statusBanner.value = "QUEEN: ${result.status.label} (${result.primaryAgent})"
        }
    }

    fun approvePendingTool(requestId: String) {
        viewModelScope.launch {
            val result = supervisorEngine.approveToolRequest(requestId)
            result?.let { _statusBanner.value = "Approved • Task now ${it.status.label}" }
        }
    }

    fun denyPendingTool(requestId: String) {
        val result = supervisorEngine.denyToolRequest(requestId)
        result?.let { _statusBanner.value = "Denied • ${it.summary}" }
    }

    fun retrySupervisorTask(taskId: String) {
        viewModelScope.launch {
            val result = supervisorEngine.retryTask(taskId)
            result?.let { _statusBanner.value = "Retry finished: ${it.status.label}" }
        }
    }

    fun cancelSupervisorTask(taskId: String) {
        supervisorEngine.cancelTask(taskId)
        _statusBanner.value = "Task cancelled."
    }

    fun clearCompletedSupervisorTasks() {
        supervisorEngine.clearCompleted()
    }

    fun toggleToolEnabled(toolId: String, enabled: Boolean) {
        toolRegistry.setToolEnabled(toolId, enabled)
    }

    // --- Multi-Agent Council Deliberation Room ---
    fun startCouncilDeliberation(
        query: String,
        selectedAgents: List<AgentDefinition>,
        includeCritique: Boolean = true
    ) {
        if (query.isBlank() || selectedAgents.size < 2) {
            _statusBanner.value = "Enter a query and select at least 2 specialists."
            return
        }
        councilJob?.cancel()
        councilJob = viewModelScope.launch {
            val result = councilEngine.deliberate(
                query = query,
                selectedAgents = selectedAgents,
                includeCrossCritique = includeCritique
            )
            result.verdict?.let { v ->
                telemetryTracker.record(
                    RoutingTelemetryPoint(
                        intent = "COUNCIL_DEBATE",
                        selectedAgent = "Council (${result.participatingAgents.size})",
                        modelUsed = v.modelUsed,
                        inputTokensEst = QueenTelemetryTracker.estimateTokens(query),
                        outputTokensEst = QueenTelemetryTracker.estimateTokens(v.consensusSummary),
                        latencyMs = 1500L,
                        fallbackUsed = result.statements.any { it.fallbackUsed },
                        verificationStatus = "VERIFIED (${v.confidencePercent}%)",
                        confidenceScore = v.confidencePercent
                    )
                )
                schedulerEngine.emitEvent(
                    AtlasEventType.COUNCIL_COMPLETED,
                    "Consensus ready (${v.confidencePercent}%) for '${query.take(60)}'"
                )
            }
            exportEngine.saveEncryptedLogArchive(supervisorLogs.value, auditLogs.value)
            repository.appendAuditLog(
                category = "COUNCIL",
                severity = if (result.errorMessage != null) "WARN" else "INFO",
                title = "Council Deliberation (${result.participatingAgents.size} agents)",
                detail = result.verdict?.consensusSummary?.take(240) ?: result.errorMessage.orEmpty(),
                status = result.phase.name
            )
        }
    }

    fun cancelCouncilDeliberation() {
        councilJob?.cancel()
        councilJob = null
        _statusBanner.value = "Council debate stopped."
    }

    fun resetCouncilDeliberation() {
        councilJob?.cancel()
        councilJob = null
        councilEngine.reset()
    }

    fun sendCouncilVerdictToMission() {
        val current = councilState.value
        val verdict = current.verdict ?: return
        viewModelScope.launch {
            val steps = verdict.actionPlan.mapIndexed { idx, step -> "${idx + 1}. $step" }.joinToString("\n")
                .ifBlank { verdict.consensusSummary }
            repository.saveMission(
                MissionRecord(
                    userId = userId,
                    title = "Council: ${current.query.take(48)}",
                    goal = "${current.query}\n\nConsensus (${verdict.confidencePercent}%): ${verdict.consensusSummary}",
                    status = MissionStatus.ACTIVE.name,
                    assignedAgents = listOf("QUEEN AI") + current.participatingAgents.take(4),
                    stepsSummary = steps,
                    progress = 20L
                )
            ).onSuccess {
                _statusBanner.value = "Council verdict saved as Mission."
                _currentDestination.value = AtlasDestination.MISSIONS
            }.onFailure {
                _statusBanner.value = "Failed to save mission: ${it.localizedMessage}"
            }
        }
    }

    fun exportCouncilTranscript(): String = councilEngine.exportTranscriptMarkdown()

    override fun onCleared() {
        generationJob?.cancel()
        councilJob?.cancel()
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

                val result = queen.executeStreamingChat(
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

                _lastTrace.value = result.trace
                val planText = buildString {
                    appendLine("Intent: ${result.trace.intent} • Complexity: ${result.trace.complexity}")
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

                val evalReport = OutputVerificationEngine.verify(
                    prompt = prompt,
                    output = result.text,
                    fallbackUsed = result.trace.fallbackUsed,
                    toolsActuallyExecuted = false
                )
                telemetryTracker.recordChatRun(
                    prompt = prompt,
                    responseText = result.text,
                    intent = result.trace.intent,
                    agentName = result.trace.selectedAgent,
                    modelUsed = result.trace.selectedModel,
                    latencyMs = result.trace.latencyMs,
                    fallbackUsed = result.trace.fallbackUsed,
                    verificationStatus = result.trace.verificationStatus,
                    confidenceScore = evalReport.confidencePercent,
                    languageHint = if (prompt.any { it.code > 127 } || listOf("karo", "banao", "dikhao", "mera").any { it in prompt.lowercase() }) "HINGLISH" else "ENGLISH"
                )
                if (result.trace.fallbackUsed) {
                    schedulerEngine.emitEvent(
                        AtlasEventType.MODEL_FALLBACK,
                        "Failover to ${result.trace.selectedModel}: ${result.trace.fallbackReason}"
                    )
                }
                exportEngine.saveEncryptedLogArchive(supervisorLogs.value, auditLogs.value)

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
                appendLine("### ${m.role.uppercase()} (${m.agentUsed} • ${m.modelUsed})")
                appendLine(m.content)
                appendLine()
            }
        }
    }

    // --- Voice ---
    fun startVoiceCapture(onTranscribed: (String) -> Unit) {
        _isListeningVoice.value = true
        EarsWaveformBus.pushSample(0.06f, -45, sourceLabel = "SPEECH")
        voiceController.startListening(
            onResult = { text ->
                _isListeningVoice.value = false
                EarsWaveformBus.markIdle("TRANSCRIBED", preservePeak = true)
                onTranscribed(text)
            },
            onError = { msg ->
                _isListeningVoice.value = false
                EarsWaveformBus.markIdle("STANDBY", preservePeak = false)
                _statusBanner.value = msg
            },
            onEnd = {
                _isListeningVoice.value = false
                EarsWaveformBus.markIdle("STANDBY", preservePeak = true)
            },
            onRmsChanged = { rmsdB ->
                val norm = com.example.core.ai.VoiceController.normalizeSpeechRmsDb(rmsdB)
                val approxDb = (-55 + (norm * 50f).toInt()).coerceIn(-60, 0)
                EarsWaveformBus.pushSample(norm, approxDb, sourceLabel = "SPEECH")
            }
        )
    }

    fun stopVoiceCapture() {
        voiceController.stopListening()
        _isListeningVoice.value = false
        EarsWaveformBus.markIdle("STANDBY", preservePeak = true)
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

    fun semanticSearchMemories(query: String, categoryFilter: String? = null): List<MemorySearchHit> {
        val pool = memories.value.ifEmpty { _restoredMemoriesCache.value }
        return vectorVault.hybridSearch(query, pool, limit = 30, categoryFilter = categoryFilter)
    }

    fun addMemoryRelation(source: MemoryRecord, targetId: String) {
        if (source.id == targetId || targetId.isBlank()) return
        val updatedLinks = (source.relationLinks + targetId).distinct().take(10)
        viewModelScope.launch {
            repository.updateMemoryRelations(source.id, updatedLinks)
                .onSuccess { _statusBanner.value = "Relation linked." }
                .onFailure { _statusBanner.value = "Link failed: ${it.localizedMessage}" }
        }
    }

    fun removeMemoryRelation(source: MemoryRecord, targetId: String) {
        val updatedLinks = source.relationLinks.filterNot { it == targetId }
        viewModelScope.launch {
            repository.updateMemoryRelations(source.id, updatedLinks)
        }
    }

    fun reindexMemoryVectors() {
        viewModelScope.launch {
            val pool = memories.value.ifEmpty { _restoredMemoriesCache.value }
            val count = withContext(Dispatchers.Default) {
                vectorVault.persistSnapshot(pool).getOrDefault(0)
            }
            _vectorIndexCount.value = count
            _duplicateMemories.value = withContext(Dispatchers.Default) {
                vectorVault.findDuplicates(pool)
            }
            _lastRestoreSummary.value = "Re-indexed $count embeddings (${MemoryVectorVault.VECTOR_DIM}-dim) to local vault."
            _statusBanner.value = "Memory vector index refreshed ($count records)."
        }
    }

    fun restoreMemorySnapshot() {
        viewModelScope.launch {
            val snap = withContext(Dispatchers.IO) { vectorVault.restoreSnapshot() }
            if (snap.restoredFromDisk) {
                _restoredMemoriesCache.value = snap.records
                _vectorIndexCount.value = snap.vectorsById.size
                _lastRestoreSummary.value = "Restored ${snap.vectorsById.size} memories from local snapshot."
                _statusBanner.value = "Restored ${snap.vectorsById.size} embeddings."
            } else {
                _statusBanner.value = "No local vector snapshot found."
            }
        }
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
                status = MissionStatus.ACTIVE.name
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
                    progress = if (status == MissionStatus.ACTIVE.name) 20L else 0L
                )
            )
            _statusBanner.value = if (status == MissionStatus.ACTIVE.name) "Mission planned & active." else "Mission created with planning error."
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
                repository.appendAuditLog("MODEL", "INFO", "Provider Updated", "$name ($modelId) — key stored in local Keystore vault.", status)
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

    fun setDefaultProvider(provider: ProviderConfig) {
        viewModelScope.launch {
            val allIds = providers.value.map { it.id }
            repository.setProviderRole(provider.id, allIds, asDefault = true)
                .onSuccess {
                    if (provider.modelId.startsWith("gemini-")) {
                        repository.updateProfile(mapOf("preferredModel" to provider.modelId))
                        _selectedModelOverride.value = provider.modelId
                    }
                    repository.appendAuditLog("MODEL", "INFO", "Default Provider Switched", "${provider.name} (${provider.modelId})", "ACTIVE")
                    _statusBanner.value = "${provider.name} set as Default."
                }
        }
    }

    fun setFallbackProvider(provider: ProviderConfig) {
        viewModelScope.launch {
            val allIds = providers.value.map { it.id }
            repository.setProviderRole(provider.id, allIds, asDefault = false)
                .onSuccess {
                    if (provider.modelId.startsWith("gemini-")) {
                        repository.updateProfile(mapOf("fallbackModel" to provider.modelId))
                    }
                    repository.appendAuditLog("MODEL", "INFO", "Fallback Provider Switched", "${provider.name} (${provider.modelId})", "ACTIVE")
                    _statusBanner.value = "${provider.name} set as Fallback."
                }
        }
    }

    fun clearProviderApiKey(providerId: String) {
        vault.removeSecret(GuardianVault.providerKeySlot(providerId))
        viewModelScope.launch {
            repository.appendAuditLog("SECURITY", "INFO", "Provider Key Cleared", "Removed encrypted slot for provider '$providerId'.", "OK")
        }
        _statusBanner.value = "Encrypted API key removed from Guardian Vault."
    }

    fun getProviderKeyPreview(providerId: String): String =
        vault.getMaskedPreview(GuardianVault.providerKeySlot(providerId))

    fun hasProviderApiKey(providerId: String): Boolean =
        vault.hasSecret(GuardianVault.providerKeySlot(providerId))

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

    // --- Media Studio (Image, Audio, Video Composition) ---
    fun generateStudioImage(
        prompt: String,
        modelName: String = DefaultCatalog.MODEL_NANO_BANANA
    ) {
        if (prompt.isBlank()) return
        viewModelScope.launch {
            _mediaState.value = MediaStudioState.Loading
            mediaEngine.generateImage(prompt, modelName)
                .onSuccess { bmp -> _mediaState.value = MediaStudioState.Success(bmp, prompt, modelName) }
                .onFailure { err -> _mediaState.value = MediaStudioState.Error(err.localizedMessage ?: "Generation failed.") }
        }
    }

    fun editStudioImage(
        source: Bitmap,
        instruction: String,
        modelName: String = DefaultCatalog.MODEL_NANO_BANANA
    ) {
        if (instruction.isBlank()) return
        viewModelScope.launch {
            _mediaState.value = MediaStudioState.Loading
            mediaEngine.editImage(source, instruction, modelName)
                .onSuccess { bmp -> _mediaState.value = MediaStudioState.Success(bmp, instruction, modelName) }
                .onFailure { err -> _mediaState.value = MediaStudioState.Error(err.localizedMessage ?: "Edit failed.") }
        }
    }

    fun generateStudioAudio(
        prompt: String,
        styleHint: String = "Clear, studio-quality narrator"
    ) {
        if (prompt.isBlank()) return
        viewModelScope.launch {
            _audioStudioState.value = AudioStudioState.Loading
            mediaEngine.generateAudio(prompt, styleHint)
                .onSuccess { asset ->
                    _audioStudioState.value = AudioStudioState.Success(asset)
                    _statusBanner.value = if (asset.pcmBytes != null) {
                        "Audio generated via ${asset.modelUsed} (${asset.pcmBytes.size} bytes PCM)."
                    } else {
                        asset.fallbackNote ?: "Script ready for on-device TTS playback."
                    }
                }
                .onFailure { err ->
                    _audioStudioState.value = AudioStudioState.Error(err.localizedMessage ?: "Audio synthesis failed.")
                }
        }
    }

    fun draftStudioAudioScript(topic: String, tone: String, onResult: (String) -> Unit) {
        if (topic.isBlank()) return
        viewModelScope.launch {
            _statusBanner.value = "Drafting narration script..."
            mediaEngine.draftAudioScript(topic, tone.ifBlank { "cinematic, concise" })
                .onSuccess { script ->
                    onResult(script)
                    _statusBanner.value = "Script drafted."
                }
                .onFailure { err ->
                    _statusBanner.value = "Script draft failed: ${err.localizedMessage}"
                }
        }
    }

    fun playGeneratedAudio(asset: GeneratedAudioAsset) {
        val pcm = asset.pcmBytes
        if (pcm == null || pcm.isEmpty()) {
            voiceController.speak(asset.scriptText)
            _statusBanner.value = "Playing via on-device Android TTS."
            return
        }
        viewModelScope.launch {
            mediaEngine.playPcmAudio(pcm, asset.sampleRateHz)
                .onSuccess { _statusBanner.value = "Playing Gemini TTS audio (${asset.sampleRateHz}Hz)." }
                .onFailure { err ->
                    voiceController.speak(asset.scriptText)
                    _statusBanner.value = "PCM playback failed (${err.localizedMessage}); using device TTS."
                }
        }
    }

    fun saveGeneratedAudioWav(asset: GeneratedAudioAsset) {
        val pcm = asset.pcmBytes
        if (pcm == null || pcm.isEmpty()) {
            _statusBanner.value = "No cloud audio bytes to export; generate via Gemini TTS first."
            return
        }
        viewModelScope.launch {
            val saved = withContext(Dispatchers.IO) {
                runCatching {
                    val wavBytes = MediaStudioAiEngine.wrapPcmAsWav(pcm, asset.sampleRateHz)
                    val dir = File(prefs.workspaceRoot, "media").apply { mkdirs() }
                    val file = File(dir, "atlas_audio_${System.currentTimeMillis() % 100000}.wav")
                    file.writeBytes(wavBytes)
                    file
                }
            }
            saved.onSuccess { file ->
                refreshWorkspaceFiles()
                _statusBanner.value = "Saved /workspace/media/${file.name} (${file.length()} B)"
            }.onFailure { err ->
                _statusBanner.value = "WAV save failed: ${err.localizedMessage}"
            }
        }
    }

    fun composeVideoStoryboard(concept: String, aspectRatio: String = "16:9", sceneCount: Int = 4) {
        if (concept.isBlank()) return
        viewModelScope.launch {
            _videoCompositionState.value = VideoCompositionState.Loading
            mediaEngine.composeVideoStoryboard(concept, aspectRatio, sceneCount)
                .onSuccess { plan ->
                    _videoCompositionState.value = VideoCompositionState.Success(plan)
                    _statusBanner.value = "Storyboard ready (${plan.scenes.size} scenes, ${plan.totalDurationSeconds}s)."
                }
                .onFailure { err ->
                    _videoCompositionState.value = VideoCompositionState.Error(err.localizedMessage ?: "Storyboard failed.")
                }
        }
    }

    fun generateSceneKeyframe(
        sceneNumber: Int,
        visualPrompt: String,
        modelName: String = DefaultCatalog.MODEL_NANO_BANANA
    ) {
        val current = _videoCompositionState.value as? VideoCompositionState.Success ?: return
        if (visualPrompt.isBlank()) return
        viewModelScope.launch {
            _statusBanner.value = "Rendering Scene $sceneNumber keyframe..."
            mediaEngine.generateImage(visualPrompt, modelName)
                .onSuccess { bmp ->
                    val updatedScenes = current.plan.scenes.map { sc ->
                        if (sc.sceneNumber == sceneNumber) sc.copy(keyframeBitmap = bmp) else sc
                    }
                    _videoCompositionState.value = VideoCompositionState.Success(current.plan.copy(scenes = updatedScenes))
                    _statusBanner.value = "Scene $sceneNumber keyframe ready."
                }
                .onFailure { err ->
                    _statusBanner.value = "Keyframe failed: ${err.localizedMessage}"
                }
        }
    }

    fun exportVideoCompositionToWorkspace(plan: VideoCompositionPlan) {
        val slug = plan.title.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_').ifBlank { "composition" }
        val json = JSONObject().apply {
            put("title", plan.title)
            put("aspectRatio", plan.aspectRatio)
            put("totalDurationSeconds", plan.totalDurationSeconds)
            put("styleNotes", plan.styleNotes)
            put("modelUsed", plan.modelUsed)
            put("scenes", JSONArray().apply {
                plan.scenes.forEach { s ->
                    put(JSONObject().apply {
                        put("sceneNumber", s.sceneNumber)
                        put("title", s.title)
                        put("durationSeconds", s.durationSeconds)
                        put("visualPrompt", s.visualPrompt)
                        put("cameraMove", s.cameraMove)
                        put("transition", s.transition)
                        put("voiceover", s.voiceover)
                        put("audioCue", s.audioCue)
                    })
                }
            })
        }.toString(2)
        val md = buildString {
            appendLine("# ${plan.title}")
            appendLine("- Aspect Ratio: ${plan.aspectRatio}")
            appendLine("- Total Duration: ${plan.totalDurationSeconds}s")
            appendLine("- Model: ${plan.modelUsed}")
            appendLine("- Style Notes: ${plan.styleNotes}")
            appendLine()
            plan.scenes.forEach { s ->
                appendLine("## Scene ${s.sceneNumber}: ${s.title} (${s.durationSeconds}s)")
                appendLine("- Visual: ${s.visualPrompt}")
                appendLine("- Camera: ${s.cameraMove} • Transition: ${s.transition}")
                appendLine("- Voiceover: ${s.voiceover}")
                appendLine("- Audio Cue: ${s.audioCue}")
                appendLine()
            }
        }
        prefs.writeWorkspaceFile("media/${slug}_manifest.json", json)
        prefs.writeWorkspaceFile("media/${slug}_storyboard.md", md)
            .onSuccess {
                refreshWorkspaceFiles()
                _statusBanner.value = "Exported manifest & storyboard to /workspace/media/"
            }
            .onFailure { err ->
                _statusBanner.value = "Export failed: ${err.localizedMessage}"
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

    // --- Universal Repo Connector & Autonomous Repository Engineer ---
    private fun universalRepoSecretKey(provider: GitProviderType): String =
        "universal_repo_${provider.name.lowercase()}"

    fun connectUniversalRepoProvider(provider: GitProviderType, baseUrl: String, token: String) {
        val cleanToken = token.trim()
        if (cleanToken.isBlank()) {
            _statusBanner.value = "Access token is required."
            return
        }
        val baseCheck = universalRepoService.validateBaseUrl(baseUrl, provider)
        if (baseCheck.isFailure) {
            _universalRepoState.value = _universalRepoState.value.copy(
                statusMessage = baseCheck.exceptionOrNull()?.localizedMessage ?: "Invalid base URL."
            )
            return
        }
        val safeBase = baseCheck.getOrThrow()
        val config = RepoConnectionConfig(
            id = provider.name.lowercase(),
            provider = provider,
            displayName = provider.label,
            apiBaseUrl = safeBase
        )
        viewModelScope.launch {
            _universalRepoState.value = _universalRepoState.value.copy(isLoading = true, statusMessage = "Verifying ${provider.label}...")
            val handleRes = universalRepoService.verifyAccount(config, cleanToken)
            if (handleRes.isFailure) {
                val msg = handleRes.exceptionOrNull()?.localizedMessage ?: "Verification failed."
                _universalRepoState.value = _universalRepoState.value.copy(isLoading = false, statusMessage = msg)
                repository.appendAuditLog("REPO", "ERROR", "${provider.label} Auth Failed", msg, IntegrationStatus.FAILED.name)
                return@launch
            }
            val handle = handleRes.getOrThrow()
            vault.putSecret(universalRepoSecretKey(provider), cleanToken)
            val connectedConfig = config.copy(accountHandle = handle, connected = true)
            val repos = universalRepoService.listRepositories(connectedConfig, cleanToken).getOrDefault(emptyList())
            _universalRepoState.value = UniversalRepoUiState(
                activeConnection = connectedConfig,
                repos = repos,
                files = emptyList(),
                isLoading = false,
                statusMessage = "Connected to ${provider.label} as @$handle (${repos.size} repos)."
            )
            repository.appendAuditLog("REPO", "INFO", "${provider.label} Connected", "@$handle • ${repos.size} repos", IntegrationStatus.CONNECTED.name)
        }
    }

    fun disconnectUniversalRepoProvider() {
        val current = _universalRepoState.value.activeConnection
        if (current != null) {
            vault.removeSecret(universalRepoSecretKey(current.provider))
        }
        _universalRepoState.value = UniversalRepoUiState(statusMessage = "Disconnected and removed token from Guardian Vault.")
    }

    fun browseRepoFiles(repoFullName: String, branch: String, path: String) {
        val conn = _universalRepoState.value.activeConnection ?: return
        val token = vault.getSecret(universalRepoSecretKey(conn.provider)) ?: return
        viewModelScope.launch {
            universalRepoService.listFiles(conn, token, repoFullName, branch, path)
                .onSuccess { entries ->
                    _universalRepoState.value = _universalRepoState.value.copy(files = entries)
                }
                .onFailure { err ->
                    _statusBanner.value = "File browse failed: ${err.localizedMessage}"
                }
        }
    }

    fun runRepoEngineerInspectAndPlan(
        repoFullName: String,
        baseBranch: String,
        targetFilePath: String,
        goal: String,
        featureBranch: String
    ) {
        val conn = _universalRepoState.value.activeConnection ?: run {
            _statusBanner.value = "Connect a repository provider first."
            return
        }
        val token = vault.getSecret(universalRepoSecretKey(conn.provider)) ?: run {
            _statusBanner.value = "Missing encrypted access token in Guardian Vault."
            return
        }
        viewModelScope.launch {
            val result = repoEngineer.inspectAndPlan(
                config = conn,
                token = token,
                repoFullName = repoFullName.trim(),
                baseBranch = baseBranch.trim().ifBlank { "main" },
                targetFilePath = targetFilePath.trim(),
                taskGoal = goal.trim(),
                preferredFeatureBranch = featureBranch.trim()
            )
            _statusBanner.value = "Engineer: ${result.phase.label}"
        }
    }

    fun approveRepoEngineerPush() {
        val conn = _universalRepoState.value.activeConnection ?: return
        val token = vault.getSecret(universalRepoSecretKey(conn.provider)) ?: return
        viewModelScope.launch {
            val result = repoEngineer.approveAndPushPullRequest(conn, token)
            repository.appendAuditLog(
                category = "REPO_ENGINEER",
                severity = if (result.errorMessage != null) "ERROR" else "INFO",
                title = "Autonomous PR (${conn.provider.label})",
                detail = result.pullRequestUrl ?: result.errorMessage.orEmpty(),
                status = result.phase.name
            )
            _statusBanner.value = result.pullRequestUrl?.let { "PR opened: $it" } ?: (result.errorMessage ?: result.phase.label)
        }
    }

    fun rejectRepoEngineerProposal() {
        repoEngineer.rejectProposal()
        _statusBanner.value = "Patch rejected; no branch or PR created."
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

    fun setAccentPreset(preset: AtlasAccentPreset) {
        viewModelScope.launch { prefs.setAccentPreset(preset) }
    }

    fun setCustomAccentHex(hex: String) {
        viewModelScope.launch { prefs.setCustomAccentHex(hex) }
    }

    fun setAmoledDark(enabled: Boolean) {
        viewModelScope.launch { prefs.setAmoledDark(enabled) }
    }

    fun setHighContrast(enabled: Boolean) {
        viewModelScope.launch { prefs.setHighContrast(enabled) }
    }

    fun setUseDynamicColor(enabled: Boolean) {
        viewModelScope.launch { prefs.setUseDynamicColor(enabled) }
    }

    fun setSurfaceTint(style: SurfaceTintStyle) {
        viewModelScope.launch { prefs.setSurfaceTint(style) }
    }

    fun setCornerStyle(style: CornerRadiusStyle) {
        viewModelScope.launch { prefs.setCornerStyle(style) }
    }

    fun setFontScale(scale: Float) {
        viewModelScope.launch { prefs.setFontScale(scale) }
    }

    fun resetThemePreferences() {
        viewModelScope.launch {
            prefs.resetThemePreferences()
            repository.updateProfile(mapOf("themeMode" to "DARK"))
            _statusBanner.value = "Appearance reset to Atlas Cyan Dark."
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

    fun setWakeWordPhrase(phrase: String) {
        viewModelScope.launch {
            prefs.setWakeWordPhrase(phrase)
            repository.updateProfile(mapOf("wakeWordLabel" to phrase.trim().take(40).ifBlank { "Hey ATLAS" }))
        }
    }

    fun setWakeWordSensitivity(value: Float) {
        viewModelScope.launch { prefs.setWakeWordSensitivity(value) }
    }

    fun setWakeWordContinuousListening(enabled: Boolean) {
        viewModelScope.launch { prefs.setWakeWordContinuousListening(enabled) }
    }

    fun setWakeWordChime(enabled: Boolean) {
        viewModelScope.launch { prefs.setWakeWordChime(enabled) }
    }

    fun setPermissionProfile(profile: PermissionProfile) {
        viewModelScope.launch {
            prefs.setPermissionProfile(profile)
            _statusBanner.value = "Permission profile set to ${profile.label}."
        }
    }

    fun refreshDeviceResources() {
        _deviceResources.value = DeviceResourceMonitor.snapshot(context)
        _lastCrash.value = CrashRecoveryManager.readLastCrash(context.filesDir)
    }

    fun clearLastCrash() {
        CrashRecoveryManager.clearLastCrash(context.filesDir)
        _lastCrash.value = null
        _statusBanner.value = "Crash recovery notice cleared."
    }

    fun refreshOllamaModels(baseUrl: String) {
        viewModelScope.launch {
            _ollamaBusy.value = true
            _ollamaStatus.value = "Querying $baseUrl/api/tags..."
            ollamaManager.listModels(baseUrl).onSuccess { list ->
                _ollamaModels.value = list
                _ollamaStatus.value = "Connected: ${list.size} local model(s) installed."
            }.onFailure { err ->
                _ollamaModels.value = emptyList()
                _ollamaStatus.value = "Unreachable: ${err.localizedMessage ?: "No Ollama server responding."}"
            }
            _ollamaBusy.value = false
        }
    }

    fun pullOllamaModel(baseUrl: String, modelName: String) {
        viewModelScope.launch {
            _ollamaBusy.value = true
            _ollamaStatus.value = "Starting pull for '$modelName'..."
            ollamaManager.pullModel(baseUrl, modelName) { status, pct ->
                _ollamaStatus.value = if (pct != null) "$status ($pct%)" else status
            }.onSuccess { msg ->
                _ollamaStatus.value = msg
                _statusBanner.value = msg
                refreshOllamaModels(baseUrl)
            }.onFailure { err ->
                _ollamaStatus.value = "Pull failed: ${err.localizedMessage}"
                _ollamaBusy.value = false
            }
        }
    }

    fun deleteOllamaModel(baseUrl: String, modelName: String) {
        viewModelScope.launch {
            _ollamaBusy.value = true
            ollamaManager.deleteModel(baseUrl, modelName).onSuccess { msg ->
                _ollamaStatus.value = msg
                _statusBanner.value = msg
                refreshOllamaModels(baseUrl)
            }.onFailure { err ->
                _ollamaStatus.value = "Delete failed: ${err.localizedMessage}"
                _ollamaBusy.value = false
            }
        }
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
            HealthCheckItem("Firebase AI Logic", if (hasNet) IntegrationStatus.OPERATIONAL else IntegrationStatus.DEGRADED, "Primary: gemini-4-hydrogen • Fallback: gemini-3.5-flash-lite"),
            HealthCheckItem("Guardian Keystore Vault", if (keystoreOk) IntegrationStatus.OPERATIONAL else IntegrationStatus.DEGRADED, if (keystoreOk) "AndroidKeyStore AES-256-GCM active" else "Ephemeral session key fallback"),
            HealthCheckItem("Voice Recognition", if (speechOk) IntegrationStatus.CONFIGURED else IntegrationStatus.NOT_CONFIGURED, if (speechOk) "Requires RECORD_AUDIO on capture" else "Unavailable on this device"),
            HealthCheckItem("GitHub Integration", ghStatus, if (ghStatus == IntegrationStatus.CONNECTED) "@${_gitHubState.value.account?.login}" else "Configure PAT in GitHub screen"),
            HealthCheckItem("ATLAS Terminal", IntegrationStatus.OPERATIONAL, "Sandboxed /workspace (${_workspaceFiles.value.size} files)"),
            HealthCheckItem("ATLAS Browser", IntegrationStatus.OPERATIONAL, "Embedded WebView with scheme filter"),
            HealthCheckItem("Automation Engine", IntegrationStatus.CONFIGURED, "${automations.value.size} workflows (manual trigger; OS WorkManager scheduling optional)")
        )
    }

    // --- Scheduled Triggers, Analytics Export, MCP/Composio & CI ---
    fun registerScheduledRule(
        name: String,
        eventType: AtlasEventType,
        cronExpression: String,
        agentSequence: List<String>,
        goalPrompt: String,
        requireApproval: Boolean
    ): Boolean {
        val rule = ScheduledTriggerRule(
            name = name.trim(),
            eventType = eventType,
            cronExpression = cronExpression.trim(),
            agentSequence = agentSequence.ifEmpty { listOf("QUEEN AI") },
            goalPrompt = goalPrompt.trim(),
            enabled = true,
            requireApproval = requireApproval
        )
        val res = schedulerEngine.registerRule(rule)
        res.onSuccess {
            _statusBanner.value = if (eventType == AtlasEventType.SCHEDULE_CRON) {
                "Scheduled WorkManager task '${it.name}'."
            } else {
                "Event trigger '${it.name}' armed for ${eventType.label}."
            }
        }.onFailure { err ->
            _statusBanner.value = err.localizedMessage ?: "Failed to register rule."
        }
        return res.isSuccess
    }

    fun toggleScheduledRule(ruleId: String, enabled: Boolean) {
        schedulerEngine.toggleRule(ruleId, enabled)
    }

    fun deleteScheduledRule(ruleId: String) {
        schedulerEngine.deleteRule(ruleId)
        _statusBanner.value = "Scheduled rule removed."
    }

    fun runScheduledRuleNow(rule: ScheduledTriggerRule) {
        schedulerEngine.triggerOnceNow(rule)
        _statusBanner.value = "Dispatched '${rule.name}' via WorkManager."
    }

    fun emitTestSystemEvent(eventType: AtlasEventType) {
        viewModelScope.launch {
            val fired = schedulerEngine.emitEvent(eventType, "Manual test event from Automation Console")
            _statusBanner.value = if (fired.isEmpty()) {
                "No enabled triggers listening to ${eventType.label}."
            } else {
                "Fired ${fired.size} trigger(s) for ${eventType.label}."
            }
        }
    }

    fun refreshTriggerHistory() {
        schedulerEngine.refreshHistoryFromDisk()
    }

    fun submitAgentFeedback(agentName: String, intent: String, positive: Boolean, note: String = "") {
        feedbackEngine.submitFeedback(agentName, intent, positive, note)
        _statusBanner.value = if (positive) "Feedback saved (+1 for $agentName)." else "Feedback saved (logged correction for $agentName)."
    }

    fun exportDecryptedExecutionLogs(format: String, redactSecrets: Boolean): Result<ExportBundleResult> {
        exportEngine.saveEncryptedLogArchive(supervisorLogs.value, auditLogs.value)
        val decrypted = exportEngine.decryptStoredLogArchive()
        val content = if (format.equals("json", ignoreCase = true)) {
            if (decrypted.isSuccess && redactSecrets) {
                decrypted.getOrThrow()
            } else {
                exportEngine.buildExecutionLogsJson(supervisorLogs.value, auditLogs.value, redact = redactSecrets)
            }
        } else {
            exportEngine.buildExecutionLogsMarkdown(supervisorLogs.value, auditLogs.value, redact = redactSecrets)
        }
        val res = exportEngine.exportToWorkspace("execution_logs", format.lowercase(), content, redactSecrets)
        res.onSuccess {
            refreshWorkspaceFiles()
            _statusBanner.value = "Exported /workspace/exports/${it.file.name}"
        }.onFailure {
            _statusBanner.value = "Export failed: ${it.localizedMessage}"
        }
        return res
    }

    fun exportTerminalTranscript(
        format: String,
        encrypted: Boolean,
        redactSecrets: Boolean
    ): Result<ExportBundleResult> {
        val ext = if (format.equals("json", ignoreCase = true)) "json" else "md"
        val content = if (ext == "json") {
            exportEngine.buildTerminalTranscriptJson(terminalHistory.value, redact = redactSecrets)
        } else {
            exportEngine.buildTerminalTranscriptMarkdown(terminalHistory.value, redact = redactSecrets)
        }
        val res = exportEngine.exportEncryptedArchive("terminal_session", ext, content, encrypted, redactSecrets)
        res.onSuccess {
            refreshWorkspaceFiles()
            _statusBanner.value = "Exported /workspace/exports/${it.file.name}"
        }.onFailure {
            _statusBanner.value = "Terminal export failed: ${it.localizedMessage}"
        }
        return res
    }

    fun exportExecutionLogsArchive(
        format: String,
        encrypted: Boolean,
        redactSecrets: Boolean
    ): Result<ExportBundleResult> {
        val ext = if (format.equals("json", ignoreCase = true)) "json" else "md"
        val content = if (ext == "json") {
            exportEngine.buildExecutionLogsJson(supervisorLogs.value, auditLogs.value, redact = redactSecrets)
        } else {
            exportEngine.buildExecutionLogsMarkdown(supervisorLogs.value, auditLogs.value, redact = redactSecrets)
        }
        val res = exportEngine.exportEncryptedArchive("execution_logs", ext, content, encrypted, redactSecrets)
        res.onSuccess {
            refreshWorkspaceFiles()
            _statusBanner.value = "Exported /workspace/exports/${it.file.name}"
        }.onFailure {
            _statusBanner.value = "Log export failed: ${it.localizedMessage}"
        }
        return res
    }

    fun exportCouncilDeliberationBundle(format: String, redactSecrets: Boolean): Result<ExportBundleResult> {
        val content = if (format.equals("json", ignoreCase = true)) {
            exportEngine.buildCouncilTranscriptJson(councilState.value, redact = redactSecrets)
        } else {
            exportEngine.buildCouncilTranscriptMarkdown(councilState.value, redact = redactSecrets)
        }
        val res = exportEngine.exportToWorkspace("council_transcript", format.lowercase(), content, redactSecrets)
        res.onSuccess {
            refreshWorkspaceFiles()
            _statusBanner.value = "Exported /workspace/exports/${it.file.name}"
        }.onFailure {
            _statusBanner.value = "Export failed: ${it.localizedMessage}"
        }
        return res
    }

    fun exportTelemetryBundle(): Result<ExportBundleResult> {
        val content = exportEngine.buildTelemetryJson(telemetryPoints.value)
        val res = exportEngine.exportToWorkspace("queen_telemetry", "json", content, true)
        res.onSuccess {
            refreshWorkspaceFiles()
            _statusBanner.value = "Exported /workspace/exports/${it.file.name}"
        }
        return res
    }

    fun connectMcpServer(endpointUrl: String, bearerToken: String) {
        viewModelScope.launch {
            if (bearerToken.isNotBlank()) {
                vault.putSecret(GuardianVault.mcpTokenSlot("default_mcp"), bearerToken.trim())
            }
            val tokenToUse = bearerToken.trim().ifBlank { vault.getSecret(GuardianVault.mcpTokenSlot("default_mcp")).orEmpty() }
            _mcpServerState.value = _mcpServerState.value.copy(endpointUrl = endpointUrl.trim(), lastMessage = "Probing MCP endpoint...")
            connectorHub.listMcpTools(endpointUrl, tokenToUse.ifBlank { null })
                .onSuccess { tools ->
                    _mcpServerState.value = McpServerConfig(
                        id = "default_mcp",
                        name = "MCP Server",
                        endpointUrl = endpointUrl.trim(),
                        connected = true,
                        tools = tools,
                        lastMessage = "Connected • discovered ${tools.size} tool(s)."
                    )
                }
                .onFailure { err ->
                    _mcpServerState.value = _mcpServerState.value.copy(
                        connected = false,
                        tools = emptyList(),
                        lastMessage = "MCP error: ${err.localizedMessage}"
                    )
                }
        }
    }

    fun callMcpTool(toolName: String, argsJson: String, onResult: (String) -> Unit) {
        val endpoint = _mcpServerState.value.endpointUrl
        if (endpoint.isBlank()) return
        val token = vault.getSecret(GuardianVault.mcpTokenSlot("default_mcp"))
        viewModelScope.launch {
            connectorHub.callMcpTool(endpoint, toolName, argsJson, token)
                .onSuccess { onResult(it) }
                .onFailure { onResult("Error: ${it.localizedMessage}") }
        }
    }

    fun connectComposio(apiKey: String) {
        val clean = apiKey.trim()
        if (clean.isBlank()) return
        vault.putSecret(GuardianVault.KEY_COMPOSIO_API_KEY, clean)
        viewModelScope.launch {
            _composioStatus.value = "Verifying Composio accounts..."
            connectorHub.listComposioAccounts(clean)
                .onSuccess { list ->
                    _composioAccounts.value = list
                    _composioStatus.value = "Connected • ${list.size} account(s) active."
                }
                .onFailure { err ->
                    _composioAccounts.value = emptyList()
                    _composioStatus.value = "Composio error: ${err.localizedMessage}"
                }
        }
    }

    fun loadCiWorkflowRuns(repoFullName: String) {
        val conn = _universalRepoState.value.activeConnection ?: return
        val token = vault.getSecret(universalRepoSecretKey(conn.provider)) ?: return
        viewModelScope.launch {
            universalRepoService.listWorkflowRuns(conn, token, repoFullName.trim())
                .onSuccess { runs ->
                    _workflowRuns.value = runs
                    _statusBanner.value = "Loaded ${runs.size} CI workflow run(s)."
                }
                .onFailure { err ->
                    _statusBanner.value = "CI fetch failed: ${err.localizedMessage}"
                }
        }
    }

    companion object {
        fun provideFactory(context: Context, userId: String): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = context.applicationContext
                val vault = GuardianVault(app)
                val toolRegistry = ToolRegistry()
                val vectorVault = MemoryVectorVault(
                    snapshotFile = File(app.filesDir, "atlas_memory_vectors.dat"),
                    secretChecker = { vault.containsLikelySecret(it) }
                )
                AtlasViewModel(
                    appContext = app,
                    userId = userId,
                    repository = AtlasFirestoreRepository(app),
                    prefs = WorkspacePrefsRepository(app),
                    vault = vault,
                    queen = QueenOrchestrator(toolRegistry = toolRegistry, memoryVault = vectorVault),
                    providerAdapter = ExternalProviderAdapter(),
                    mediaEngine = MediaStudioAiEngine(),
                    gitHubService = GitHubService(),
                    voiceController = VoiceController(app),
                    toolRegistry = toolRegistry,
                    vectorVault = vectorVault
                )
            }
        }
    }
}
