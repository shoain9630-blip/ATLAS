package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.core.model.*
import com.example.ui.AtlasViewModel
import com.example.ui.components.AgentBenchmarkPanel
import com.example.ui.components.AtlasCard
import com.example.ui.components.EmptyStatePanel
import com.example.ui.components.StatusPillFromString

@Composable
fun ChatListScreen(
    viewModel: AtlasViewModel,
    filterMode: String // "ALL", "PINNED", "ARCHIVED", "SEARCH"
) {
    BackHandler { viewModel.navigateTo(AtlasDestination.HOME) }
    val chats by viewModel.chats.collectAsStateWithLifecycle()
    val memories by viewModel.memories.collectAsStateWithLifecycle()
    var query by remember { mutableStateOf("") }
    var renameTarget by remember { mutableStateOf<ChatSession?>(null) }
    var renameInput by remember { mutableStateOf("") }

    val filteredChats = remember(chats, filterMode, query) {
        chats.filter { chat ->
            val modeMatch = when (filterMode) {
                "PINNED" -> chat.pinned && !chat.archived
                "ARCHIVED" -> chat.archived
                "SEARCH" -> true
                else -> !chat.archived
            }
            val qMatch = query.isBlank() ||
                chat.title.contains(query, ignoreCase = true) ||
                chat.lastMessagePreview.contains(query, ignoreCase = true)
            modeMatch && qMatch
        }
    }

    Column(modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        if (filterMode == "SEARCH" || filterMode == "ALL") {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("Search sessions, memories...") },
                leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp).testTag("global_search_input")
            )
        }

        if (filteredChats.isEmpty()) {
            EmptyStatePanel(
                icon = Icons.Outlined.ChatBubbleOutline,
                title = "No matching conversations",
                subtitle = "Start a new QUEEN AI session to populate this list.",
                actionLabel = "New Chat",
                onAction = { viewModel.startNewChat() }
            )
        } else {
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(vertical = 8.dp)
            ) {
                items(filteredChats, key = { it.id }) { chat ->
                    AtlasCard(onClick = { viewModel.openChat(chat.id) }) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                if (chat.pinned) Icons.Rounded.PushPin else Icons.Outlined.ChatBubbleOutline,
                                contentDescription = null,
                                tint = if (chat.pinned) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(chat.title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("${chat.messageCount} msgs", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (chat.lastMessagePreview.isNotBlank()) {
                            Spacer(Modifier.height(4.dp))
                            Text(chat.lastMessagePreview, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                        Spacer(Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            IconButton(onClick = { viewModel.togglePinChat(chat) }) {
                                Icon(Icons.Outlined.PushPin, contentDescription = "Pin or unpin", modifier = Modifier.size(18.dp))
                            }
                            IconButton(onClick = {
                                renameTarget = chat
                                renameInput = chat.title
                            }) {
                                Icon(Icons.Outlined.Edit, contentDescription = "Rename", modifier = Modifier.size(18.dp))
                            }
                            IconButton(onClick = { viewModel.toggleArchiveChat(chat) }) {
                                Icon(Icons.Outlined.Inventory2, contentDescription = "Archive", modifier = Modifier.size(18.dp))
                            }
                            IconButton(onClick = { viewModel.deleteChat(chat.id) }) {
                                Icon(Icons.Outlined.DeleteOutline, contentDescription = "Delete", tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
                if (filterMode == "SEARCH" && query.isNotBlank()) {
                    val matchedMem = memories.filter {
                        it.title.contains(query, ignoreCase = true) || it.content.contains(query, ignoreCase = true)
                    }
                    if (matchedMem.isNotEmpty()) {
                        item {
                            Text("Matching Memories (${matchedMem.size})", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 12.dp))
                        }
                        items(matchedMem, key = { it.id }) { mem ->
                            AtlasCard(onClick = { viewModel.navigateTo(AtlasDestination.MEMORY) }) {
                                Text(mem.title, style = MaterialTheme.typography.titleSmall)
                                Text(mem.content, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
                            }
                        }
                    }
                }
            }
        }
    }

    renameTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text("Rename Chat") },
            text = { OutlinedTextField(value = renameInput, onValueChange = { renameInput = it }, singleLine = true) },
            confirmButton = {
                TextButton(onClick = {
                    if (renameInput.isNotBlank()) viewModel.renameChat(target.id, renameInput)
                    renameTarget = null
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { renameTarget = null }) { Text("Cancel") } }
        )
    }
}

@Composable
fun MissionControlScreen(viewModel: AtlasViewModel) {
    BackHandler { viewModel.navigateTo(AtlasDestination.HOME) }
    val missions by viewModel.missions.collectAsStateWithLifecycle()
    var showCreate by remember { mutableStateOf(false) }
    var title by remember { mutableStateOf("") }
    var goal by remember { mutableStateOf("") }

    Column(modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("${missions.count { it.status == "ACTIVE" }} Active • ${missions.size} Total", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary, modifier = Modifier.weight(1f))
            Button(onClick = { showCreate = true }, modifier = Modifier.heightIn(min = 48.dp).testTag("create_mission_button")) {
                Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("New Mission")
            }
        }

        if (missions.isEmpty()) {
            EmptyStatePanel(
                icon = Icons.Outlined.RocketLaunch,
                title = "No missions queued",
                subtitle = "Give QUEEN AI a multi-step goal and BrainCore will decompose it into tracked steps.",
                actionLabel = "Plan Mission",
                onAction = { showCreate = true }
            )
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
                items(missions, key = { it.id }) { m ->
                    AtlasCard {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(m.title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                            StatusPillFromString(
                                when (m.status) {
                                    "ACTIVE", "COMPLETED" -> IntegrationStatus.OPERATIONAL.name
                                    "PAUSED", "QUEUED" -> IntegrationStatus.CONFIGURED.name
                                    "FAILED", "CANCELLED" -> IntegrationStatus.FAILED.name
                                    else -> IntegrationStatus.CONFIGURED.name
                                }
                            )
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(m.goal, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (m.assignedAgents.isNotEmpty()) {
                            Spacer(Modifier.height(6.dp))
                            Text("Agents: ${m.assignedAgents.joinToString(", ")}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                        }
                        Spacer(Modifier.height(8.dp))
                        LinearProgressIndicator(
                            progress = { (m.progress / 100f).coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(m.stepsSummary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (m.status != "COMPLETED") {
                                OutlinedButton(onClick = { viewModel.updateMissionStatus(m.id, MissionStatus.COMPLETED, 100L) }) { Text("Complete") }
                            }
                            if (m.status == "ACTIVE") {
                                OutlinedButton(onClick = { viewModel.updateMissionStatus(m.id, MissionStatus.PAUSED, m.progress) }) { Text("Pause") }
                            } else if (m.status == "PAUSED" || m.status == "FAILED") {
                                OutlinedButton(onClick = { viewModel.updateMissionStatus(m.id, MissionStatus.ACTIVE, m.progress.coerceAtLeast(20L)) }) { Text("Resume") }
                            }
                            IconButton(onClick = { viewModel.deleteMission(m.id) }) {
                                Icon(Icons.Outlined.DeleteOutline, contentDescription = "Delete mission", tint = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
            }
        }
    }

    if (showCreate) {
        AlertDialog(
            onDismissRequest = { showCreate = false },
            title = { Text("Create QUEEN Mission") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("Title") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = goal, onValueChange = { goal = it }, label = { Text("Goal / Objective") }, minLines = 3, modifier = Modifier.fillMaxWidth())
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (goal.isNotBlank()) {
                        viewModel.createMissionWithQueen(title, goal)
                        title = ""; goal = ""
                        showCreate = false
                    }
                }) { Text("Plan with QUEEN") }
            },
            dismissButton = { TextButton(onClick = { showCreate = false }) { Text("Cancel") } }
        )
    }
}

@Composable
fun AgentCouncilScreen(viewModel: AtlasViewModel) {
    BackHandler { viewModel.navigateTo(AtlasDestination.HOME) }
    val agents by viewModel.agents.collectAsStateWithLifecycle()
    var selectedCat by remember { mutableStateOf("ALL") }
    var showCreate by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    var role by remember { mutableStateOf("") }
    var sysPrompt by remember { mutableStateOf("") }
    var cat by remember { mutableStateOf(AgentCategory.DEVELOPMENT) }

    val filtered = remember(agents, selectedCat) {
        if (selectedCat == "ALL") agents else agents.filter { it.category == selectedCat }
    }

    Column(modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            listOf("ALL", "INTELLIGENCE", "DEVELOPMENT", "CREATIVE", "OPERATIONS").forEach { c ->
                FilterChip(selected = selectedCat == c, onClick = { selectedCat = c }, label = { Text(c) })
            }
        }
        Button(
            onClick = { showCreate = true },
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("create_agent_button")
        ) {
            Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("Register Custom Specialist Agent")
        }
        Spacer(Modifier.height(10.dp))
        LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
            items(filtered, key = { it.id }) { ag ->
                AtlasCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(ag.name, style = MaterialTheme.typography.titleMedium)
                            Text("${ag.category} • ${ag.preferredModel} • ${ag.runCount} runs", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                        }
                        Switch(checked = ag.enabled, onCheckedChange = { viewModel.toggleAgent(ag) })
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(ag.roleDescription, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilledTonalButton(onClick = { viewModel.invokeAgentInChat(ag) }, enabled = ag.enabled) {
                            Text("Delegate in Chat")
                        }
                        if (ag.customAgent) {
                            IconButton(onClick = { viewModel.deleteAgent(ag.id) }) {
                                Icon(Icons.Outlined.DeleteOutline, contentDescription = "Remove custom agent", tint = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
            }
        }
    }

    if (showCreate) {
        AlertDialog(
            onDismissRequest = { showCreate = false },
            title = { Text("Register Specialist Agent") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Agent Name") }, singleLine = true)
                    OutlinedTextField(value = role, onValueChange = { role = it }, label = { Text("Role Description") }, maxLines = 2)
                    OutlinedTextField(value = sysPrompt, onValueChange = { sysPrompt = it }, label = { Text("System Prompt") }, minLines = 3)
                    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        AgentCategory.entries.forEach { option ->
                            FilterChip(selected = cat == option, onClick = { cat = option }, label = { Text(option.label) })
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (name.isNotBlank() && role.isNotBlank()) {
                        viewModel.saveCustomAgent(name, cat, role, sysPrompt, DefaultCatalog.MODEL_GEMINI_HYDROGEN)
                        name = ""; role = ""; sysPrompt = ""
                        showCreate = false
                    }
                }) { Text("Register") }
            },
            dismissButton = { TextButton(onClick = { showCreate = false }) { Text("Cancel") } }
        )
    }
}

@Composable
fun ModelCenterScreen(viewModel: AtlasViewModel) {
    BackHandler { viewModel.navigateTo(AtlasDestination.HOME) }
    val providers by viewModel.providers.collectAsStateWithLifecycle()
    val telemetryPoints by viewModel.telemetryPoints.collectAsStateWithLifecycle()
    val feedbackRecords by viewModel.learningFeedback.collectAsStateWithLifecycle()
    val ollamaModels by viewModel.ollamaModels.collectAsStateWithLifecycle()
    val ollamaStatus by viewModel.ollamaStatus.collectAsStateWithLifecycle()
    val ollamaBusy by viewModel.ollamaBusy.collectAsStateWithLifecycle()
    var editTarget by remember { mutableStateOf<ProviderConfig?>(null) }
    var showAdd by remember { mutableStateOf(false) }
    var filterMode by remember { mutableStateOf("ALL") }
    var activeTab by remember { mutableIntStateOf(0) }
    var vaultRefreshTick by remember { mutableIntStateOf(0) }
    var ollamaUrlInput by remember { mutableStateOf("http://10.0.2.2:11434") }
    var ollamaModelPull by remember { mutableStateOf("qwen2.5:3b") }
    var showOllamaManager by remember { mutableStateOf(false) }

    val localTypes = remember { setOf(ProviderType.OLLAMA.name, ProviderType.LOCAL_SERVER.name) }
    val filteredProviders = remember(providers, filterMode) {
        providers.filter { p ->
            when (filterMode) {
                "LOCAL" -> p.providerType in localTypes
                "CLOUD" -> p.providerType !in localTypes
                else -> true
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        PrimaryTabRow(selectedTabIndex = activeTab) {
            Tab(
                selected = activeTab == 0,
                onClick = { activeTab = 0 },
                text = { Text("Providers (${providers.size})") },
                modifier = Modifier.testTag("model_center_tab_providers")
            )
            Tab(
                selected = activeTab == 1,
                onClick = { activeTab = 1 },
                text = { Text("Benchmarks (${telemetryPoints.map { it.selectedAgent }.distinct().size})") },
                modifier = Modifier.testTag("model_center_tab_benchmarks")
            )
        }
        Spacer(Modifier.height(8.dp))

        if (activeTab == 1) {
            AgentBenchmarkPanel(
                telemetryPoints = telemetryPoints,
                feedbackRecords = feedbackRecords,
                onDispatchRun = { viewModel.navigateTo(AtlasDestination.QUEEN_DASHBOARD) }
            )
        } else {
        Text(
            "Configure and switch between local & cloud AI models. API keys are encrypted exclusively on-device in Android Keystore Guardian Vault.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp, bottom = 6.dp)
        )
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            listOf("ALL" to "All (${providers.size})", "CLOUD" to "Cloud", "LOCAL" to "Local / Ollama").forEach { (key, label) ->
                FilterChip(
                    selected = filterMode == key,
                    onClick = { filterMode = key },
                    label = { Text(label) },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("model_filter_${key.lowercase()}")
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Button(
            onClick = { showAdd = true },
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("add_provider_button")
        ) {
            Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("Add Model Provider / Local Server")
        }
        Spacer(Modifier.height(6.dp))
        OutlinedButton(
            onClick = { showOllamaManager = !showOllamaManager },
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("toggle_ollama_manager_button")
        ) {
            Icon(Icons.Outlined.Download, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(if (showOllamaManager) "Hide Local Ollama Manager" else "Manage Local Ollama Models (Pull / List / Delete)")
        }
        if (showOllamaManager) {
            Spacer(Modifier.height(6.dp))
            AtlasCard(contentPadding = 12.dp) {
                Text("Local Ollama Model Manager", style = MaterialTheme.typography.titleSmall)
                Text(
                    "Connect to a real Ollama daemon (loopback HTTP or HTTPS tunnel). No models are faked if unreachable.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = ollamaUrlInput,
                    onValueChange = { ollamaUrlInput = it },
                    label = { Text("Ollama Server URL") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("ollama_url_input")
                )
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = ollamaModelPull,
                        onValueChange = { ollamaModelPull = it },
                        label = { Text("Model Tag (e.g. qwen2.5:3b)") },
                        singleLine = true,
                        modifier = Modifier.weight(1f).testTag("ollama_pull_input")
                    )
                    FilledTonalButton(
                        onClick = { viewModel.pullOllamaModel(ollamaUrlInput, ollamaModelPull) },
                        enabled = !ollamaBusy && ollamaModelPull.isNotBlank(),
                        modifier = Modifier.heightIn(min = 48.dp).testTag("ollama_pull_button")
                    ) { Text("Pull") }
                }
                Spacer(Modifier.height(6.dp))
                OutlinedButton(
                    onClick = { viewModel.refreshOllamaModels(ollamaUrlInput) },
                    enabled = !ollamaBusy,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("ollama_list_button")
                ) { Text(if (ollamaBusy) "Working..." else "List Installed Models (/api/tags)") }
                ollamaStatus?.let { st ->
                    Spacer(Modifier.height(6.dp))
                    Text(st, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                }
                if (ollamaModels.isNotEmpty()) {
                    Spacer(Modifier.height(6.dp))
                    ollamaModels.forEach { m ->
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(m.name, style = MaterialTheme.typography.bodySmall)
                                Text(
                                    "${m.sizeGbLabel}${if (m.parameterSize.isNotBlank()) " • ${m.parameterSize}" else ""}${if (m.quantization.isNotBlank()) " • ${m.quantization}" else ""}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            IconButton(onClick = { viewModel.deleteOllamaModel(ollamaUrlInput, m.name) }) {
                                Icon(Icons.Outlined.DeleteOutline, contentDescription = "Delete local model", tint = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        if (filteredProviders.isEmpty()) {
            EmptyStatePanel(
                icon = Icons.Outlined.Memory,
                title = "No matching providers",
                subtitle = "Add a local Ollama server or cloud OpenAI-compatible provider."
            )
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
                items(filteredProviders, key = { it.id }) { p ->
                    val isLocal = p.providerType in localTypes
                    val hasKey = remember(p.id, vaultRefreshTick) { viewModel.hasProviderApiKey(p.id) }
                    val keyPreview = remember(p.id, vaultRefreshTick) { viewModel.getProviderKeyPreview(p.id) }
                    AtlasCard {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(p.name, style = MaterialTheme.typography.titleMedium)
                                Text(
                                    "${if (isLocal) "LOCAL" else "CLOUD"} • ${p.modelId} • ${p.capability}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                            StatusPillFromString(p.status)
                        }
                        if (p.defaultProvider || p.fallbackProvider) {
                            Spacer(Modifier.height(6.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                if (p.defaultProvider) {
                                    Surface(
                                        color = MaterialTheme.colorScheme.primaryContainer,
                                        shape = RoundedCornerShape(6.dp)
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                        ) {
                                            Icon(Icons.Rounded.Star, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(14.dp))
                                            Spacer(Modifier.width(4.dp))
                                            Text("ACTIVE DEFAULT", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                        }
                                    }
                                }
                                if (p.fallbackProvider) {
                                    Surface(
                                        color = MaterialTheme.colorScheme.surfaceContainerHighest,
                                        shape = RoundedCornerShape(6.dp)
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                        ) {
                                            Icon(Icons.Outlined.Security, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(14.dp))
                                            Spacer(Modifier.width(4.dp))
                                            Text("FALLBACK", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "Endpoint: ${p.baseUrl.ifBlank { "Managed by Firebase AI Logic" }}${if (p.lastLatencyMs > 0) " • ${p.lastLatencyMs}ms" else ""}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (p.providerType != ProviderType.FIREBASE_AI.name) {
                            Text(
                                "Vault Key: $keyPreview",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (hasKey) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (p.lastError.isNotBlank()) {
                            Text("Last error: ${p.lastError}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                        }
                        Spacer(Modifier.height(8.dp))
                        Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (!p.defaultProvider) {
                                FilledTonalButton(
                                    onClick = { viewModel.setDefaultProvider(p) },
                                    modifier = Modifier.heightIn(min = 48.dp)
                                ) { Text("Set Default") }
                            }
                            if (!p.fallbackProvider) {
                                OutlinedButton(
                                    onClick = { viewModel.setFallbackProvider(p) },
                                    modifier = Modifier.heightIn(min = 48.dp)
                                ) { Text("Set Fallback") }
                            }
                            OutlinedButton(
                                onClick = { viewModel.testProvider(p, runInference = false) },
                                modifier = Modifier.heightIn(min = 48.dp)
                            ) { Text("Test Connect") }
                            FilledTonalButton(
                                onClick = { viewModel.testProvider(p, runInference = true) },
                                modifier = Modifier.heightIn(min = 48.dp)
                            ) { Text("Test Inference") }
                            if (p.providerType != ProviderType.FIREBASE_AI.name) {
                                OutlinedButton(
                                    onClick = { editTarget = p },
                                    modifier = Modifier.heightIn(min = 48.dp)
                                ) { Text("Configure") }
                                if (hasKey) {
                                    OutlinedButton(
                                        onClick = {
                                            viewModel.clearProviderApiKey(p.id)
                                            vaultRefreshTick++
                                        },
                                        modifier = Modifier.heightIn(min = 48.dp)
                                    ) { Text("Clear Key") }
                                }
                                IconButton(onClick = { viewModel.deleteProvider(p.id); vaultRefreshTick++ }) {
                                    Icon(Icons.Outlined.DeleteOutline, contentDescription = "Remove provider", tint = MaterialTheme.colorScheme.error)
                                }
                            }
                        }
                    }
                }
            }
        }
        }
    }

    if (showAdd || editTarget != null) {
        val current = editTarget
        var name by remember(current) { mutableStateOf(current?.name ?: "") }
        var baseUrl by remember(current) { mutableStateOf(current?.baseUrl ?: "") }
        var modelId by remember(current) { mutableStateOf(current?.modelId ?: "") }
        var capability by remember(current) { mutableStateOf(current?.capability ?: "Coding & Reasoning") }
        var apiKey by remember(current) { mutableStateOf("") }
        var type by remember(current) {
            mutableStateOf(
                enumValues<ProviderType>().firstOrNull { it.name == current?.providerType } ?: ProviderType.OPENAI_COMPAT
            )
        }

        AlertDialog(
            onDismissRequest = { showAdd = false; editTarget = null },
            title = { Text(if (current == null) "Add AI Provider" else "Configure Provider") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Provider Name") }, singleLine = true)
                    OutlinedTextField(value = baseUrl, onValueChange = { baseUrl = it }, label = { Text("Base URL (HTTPS or localhost HTTP)") }, singleLine = true)
                    OutlinedTextField(value = modelId, onValueChange = { modelId = it }, label = { Text("Model ID (e.g., qwen3:8b)") }, singleLine = true)
                    OutlinedTextField(value = capability, onValueChange = { capability = it }, label = { Text("Capability") }, singleLine = true)
                    OutlinedTextField(
                        value = apiKey,
                        onValueChange = { apiKey = it },
                        label = { Text("API Key (stored locally in Keystore)") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true
                    )
                    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(ProviderType.OPENAI_COMPAT, ProviderType.QWEN_CLOUD, ProviderType.OLLAMA, ProviderType.LOCAL_SERVER).forEach { pt ->
                            FilterChip(selected = type == pt, onClick = { type = pt }, label = { Text(pt.label) })
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (name.isNotBlank() && modelId.isNotBlank()) {
                        viewModel.saveProviderConfig(current?.id, name, type, baseUrl, modelId, capability, apiKey)
                        vaultRefreshTick++
                        showAdd = false; editTarget = null
                    }
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { showAdd = false; editTarget = null }) { Text("Cancel") } }
        )
    }
}
