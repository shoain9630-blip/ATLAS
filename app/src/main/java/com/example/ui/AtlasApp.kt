package com.example.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.core.data.WorkspacePrefsRepository
import com.example.core.model.AtlasDestination
import com.example.ui.components.AtlasDrawerContent
import com.example.ui.components.AtlasTopBar
import com.example.ui.components.ToolsHubSheet
import com.example.ui.screens.*
import com.example.ui.theme.AtlasCoreTheme
import com.example.ui.theme.ThemePreferences
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import kotlinx.coroutines.launch

@Composable
fun AtlasApp() {
    var currentUser by remember { mutableStateOf(Firebase.auth.currentUser) }
    DisposableEffect(Unit) {
        val listener = FirebaseAuth.AuthStateListener { auth ->
            currentUser = auth.currentUser
        }
        Firebase.auth.addAuthStateListener(listener)
        onDispose { Firebase.auth.removeAuthStateListener(listener) }
    }

    val context = LocalContext.current
    val sharedPrefsRepo = remember(context) { WorkspacePrefsRepository(context.applicationContext) }
    val preAuthTheme by sharedPrefsRepo.themePreferences.collectAsStateWithLifecycle(initialValue = ThemePreferences())

    if (currentUser == null) {
        AtlasCoreTheme(preferences = preAuthTheme) {
            AuthScreen(onAuthSuccess = { currentUser = Firebase.auth.currentUser })
        }
    } else {
        val uid = currentUser!!.uid
        val context = LocalContext.current
        key(uid) {
            val viewModel: AtlasViewModel = viewModel(
                key = uid,
                factory = AtlasViewModel.provideFactory(context, uid)
            )
            AtlasWorkspaceShell(viewModel = viewModel)
        }
    }
}

@Composable
private fun AtlasWorkspaceShell(viewModel: AtlasViewModel) {
    val themePrefs by viewModel.themePreferences.collectAsStateWithLifecycle()
    val destination by viewModel.currentDestination.collectAsStateWithLifecycle()
    val profile by viewModel.profile.collectAsStateWithLifecycle()
    val selectedModel by viewModel.selectedModelOverride.collectAsStateWithLifecycle()
    val statusBanner by viewModel.statusBanner.collectAsStateWithLifecycle()

    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var showToolsHub by remember { mutableStateOf(false) }
    var draftPrompt by remember { mutableStateOf("") }

    LaunchedEffect(statusBanner) {
        statusBanner?.let { msg ->
            snackbarHostState.showSnackbar(msg, duration = SnackbarDuration.Short)
            viewModel.clearBanner()
        }
    }

    AtlasCoreTheme(preferences = themePrefs) {
        ModalNavigationDrawer(
            drawerState = drawerState,
            drawerContent = {
                AtlasDrawerContent(
                    current = destination,
                    userEmail = Firebase.auth.currentUser?.email.orEmpty(),
                    displayName = profile?.displayName ?: Firebase.auth.currentUser?.displayName ?: "Operator",
                    onSelect = { dest ->
                        viewModel.navigateTo(dest)
                        scope.launch { drawerState.close() }
                    },
                    onNewChat = {
                        draftPrompt = ""
                        viewModel.startNewChat()
                        scope.launch { drawerState.close() }
                    }
                )
            }
        ) {
            Scaffold(
                contentWindowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
                snackbarHost = { SnackbarHost(snackbarHostState) },
                topBar = {
                    val subtitle = if (destination == AtlasDestination.HOME) {
                        "QUEEN • ${if (selectedModel == "AUTO") "Smart Routing" else selectedModel}"
                    } else {
                        "ATLAS CORE"
                    }
                    AtlasTopBar(
                        title = if (destination == AtlasDestination.HOME) "ATLAS CORE" else destination.label,
                        subtitle = subtitle,
                        onMenuClick = { scope.launch { drawerState.open() } },
                        onToolsHubClick = { showToolsHub = true },
                        onNewChatClick = if (destination == AtlasDestination.HOME) {
                            { draftPrompt = ""; viewModel.startNewChat() }
                        } else null
                    )
                }
            ) { innerPadding ->
                Box(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
                    when (destination) {
                        AtlasDestination.HOME -> CentralChatScreen(viewModel, initialDraft = draftPrompt)
                        AtlasDestination.QUEEN_DASHBOARD -> QueenDashboardScreen(viewModel)
                        AtlasDestination.ANALYTICS -> QueenAnalyticsScreen(viewModel)
                        AtlasDestination.HISTORY -> ChatListScreen(viewModel, "ALL")
                        AtlasDestination.PINNED -> ChatListScreen(viewModel, "PINNED")
                        AtlasDestination.ARCHIVED -> ChatListScreen(viewModel, "ARCHIVED")
                        AtlasDestination.SEARCH -> ChatListScreen(viewModel, "SEARCH")
                        AtlasDestination.MISSIONS -> MissionControlScreen(viewModel)
                        AtlasDestination.AGENTS -> AgentCouncilScreen(viewModel)
                        AtlasDestination.COUNCIL_ROOM -> CouncilDeliberationScreen(viewModel)
                        AtlasDestination.MODELS -> ModelCenterScreen(viewModel)
                        AtlasDestination.MEMORY -> MemoryUniverseScreen(viewModel)
                        AtlasDestination.PROJECTS -> ProjectsFilesScreen(viewModel, showFilesTabFirst = false)
                        AtlasDestination.FILES -> ProjectsFilesScreen(viewModel, showFilesTabFirst = true)
                        AtlasDestination.MEDIA_STUDIO -> MediaStudioScreen(viewModel)
                        AtlasDestination.AUTOMATION -> AutomationEngineScreen(viewModel)
                        AtlasDestination.CONNECTIVITY -> ConnectivityHubScreen(viewModel)
                        AtlasDestination.GITHUB -> RepoEngineeringScreen(viewModel, initialTab = 0)
                        AtlasDestination.PHONE_OPERATOR -> MultimodalOperatorScreen(viewModel)
                        AtlasDestination.TERMINAL -> DevWorkbenchScreen(viewModel, initialTab = 0)
                        AtlasDestination.BROWSER -> DevWorkbenchScreen(viewModel, initialTab = 1)
                        AtlasDestination.SETTINGS -> SettingsScreen(viewModel)
                        AtlasDestination.PROFILE -> ProfileScreen(viewModel)
                        AtlasDestination.SECURITY -> SecurityVaultScreen(viewModel)
                        AtlasDestination.SYSTEM_STATUS -> SystemStatusScreen(viewModel)
                        AtlasDestination.GENESIS_LAB -> GenesisLabScreen(viewModel)
                        AtlasDestination.HELP -> HelpAndDocsScreen(viewModel)
                    }
                }
            }
        }

        if (showToolsHub) {
            ToolsHubSheet(
                onDismiss = { showToolsHub = false },
                onSelectTool = { action ->
                    showToolsHub = false
                    if (!action.seedPrompt.isNullOrBlank()) draftPrompt = action.seedPrompt
                    viewModel.navigateTo(action.destination)
                }
            )
        }
    }
}
