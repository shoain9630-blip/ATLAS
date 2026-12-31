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
import kotlinx.coroutines.delay
import com.example.core.model.*
import com.example.core.ai.InstalledLocalModel
import com.example.ui.AtlasViewModel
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
    val councilTasks by viewModel.councilTasks.collectAsStateWithLifecycle()
    val councilMessages by viewModel.councilMessages.collectAsStateWithLifecycle()
    val councilVersions by viewModel.councilVersions.collectAsStateWithLifecycle()
    var selectedCat by remember { mutableStateOf("ALL") }
    var taskTitle by remember { mutableStateOf("") }
    var taskDescription by remember { mutableStateOf("") }
    var taskDependencies by remember { mutableStateOf("") }
    var taskResources by remember { mutableStateOf("") }
    val councilMemories by viewModel.councilMemories.collectAsStateWithLifecycle()
    var selectedAgentId by remember(agents) { mutableStateOf(agents.firstOrNull { it.enabled }?.id.orEmpty()) }
    var taskPriority by remember { mutableStateOf(7L) }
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
        AtlasCard {
            Text("100-role logical workforce", style = MaterialTheme.typography.titleMedium)
            Text("${agents.size}/100 registered • ${agents.count { it.enabled }} enabled • ${agents.count { it.customAgent }} custom", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("Marketplace: ${councilVersions.count { it.published }} published profiles • ${councilVersions.size} immutable version snapshots", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Queued", style = MaterialTheme.typography.labelSmall)
                    Text(councilTasks.count { it.status == "QUEUED" }.toString(), style = MaterialTheme.typography.titleLarge)
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text("Running", style = MaterialTheme.typography.labelSmall)
                    Text(councilTasks.count { it.status == "RUNNING" }.toString(), style = MaterialTheme.typography.titleLarge)
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text("Verified", style = MaterialTheme.typography.labelSmall)
                    Text(councilTasks.count { it.status == "VERIFIED" }.toString(), style = MaterialTheme.typography.titleLarge)
                }
            }
            OutlinedTextField(value = taskTitle, onValueChange = { taskTitle = it }, label = { Text("Task title") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            OutlinedTextField(value = taskDescription, onValueChange = { taskDescription = it }, label = { Text("Task requirements") }, modifier = Modifier.fillMaxWidth(), minLines = 3)
            OutlinedTextField(value = taskDependencies, onValueChange = { taskDependencies = it }, label = { Text("Prerequisite task IDs (comma separated, optional)") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            OutlinedTextField(value = taskResources, onValueChange = { taskResources = it }, label = { Text("Exclusive resource keys (comma separated, optional)") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            var agentMenu by remember { mutableStateOf(false) }
            Box(modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(onClick = { agentMenu = true }, modifier = Modifier.fillMaxWidth()) {
                    Text("Assigned specialist: " + (agents.firstOrNull { it.id == selectedAgentId }?.name ?: "Choose specialist"))
                }
                DropdownMenu(expanded = agentMenu, onDismissRequest = { agentMenu = false }) {
                    agents.filter { it.enabled }.forEach { agent ->
                        DropdownMenuItem(text = { Text(agent.name) }, onClick = { selectedAgentId = agent.id; agentMenu = false })
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(onClick = { taskPriority = (taskPriority - 1).coerceAtLeast(1L) }) { Text("Priority −") }
                Text("P$taskPriority", modifier = Modifier.align(Alignment.CenterVertically))
                OutlinedButton(onClick = { taskPriority = (taskPriority + 1).coerceAtMost(10L) }) { Text("Priority +") }
            }
            Button(
                onClick = {
                    agents.firstOrNull { it.id == selectedAgentId }?.let {
                        viewModel.delegateCouncilTask(
                            it, taskTitle, taskDescription, taskPriority,
                            taskDependencies.split(",").map(String::trim).filter(String::isNotBlank),
                            taskResources.split(",").map(String::trim).filter(String::isNotBlank)
                        )
                    }
                    taskTitle = ""; taskDescription = ""; taskDependencies = ""; taskResources = ""
                },
                enabled = selectedAgentId.isNotBlank() && taskTitle.isNotBlank() && taskDescription.isNotBlank(),
                modifier = Modifier.fillMaxWidth()
            ) { Text("Delegate task to specialist") }
            Button(
                onClick = { viewModel.runQueuedCouncilTasks() },
                enabled = councilTasks.any { it.status == "QUEUED" },
                modifier = Modifier.fillMaxWidth()
            ) { Text("Run queued tasks with QUEEN") }
            OutlinedButton(onClick = { viewModel.runCouncilPlayground() }, modifier = Modifier.fillMaxWidth()) {
                Text("Run Council Testing Playground")
            }
            Text("QUEEN executes specialist model calls in parallel, respects dependencies and resource locks, then requests a separate verification review.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        AtlasCard {
            Text("Collaboration activity", style = MaterialTheme.typography.titleMedium)
            if (councilMessages.isEmpty()) Text("No agent handoffs recorded yet.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            else councilMessages.take(8).forEach { message ->
                Text("${message.fromAgentId} → ${message.toAgentId}: ${message.body.take(180)}", style = MaterialTheme.typography.bodySmall)
            }
        }
        AtlasCard {
            Text("Task ownership & verification", style = MaterialTheme.typography.titleMedium)
            if (councilTasks.isEmpty()) Text("No delegated tasks yet.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            else councilTasks.take(30).forEach { task ->
                Column(modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
                    Text(task.title, style = MaterialTheme.typography.titleSmall)
                    Text("${agents.firstOrNull { it.id == task.agentId }?.name ?: task.agentId} • Owner: ${task.ownerId} • ${task.status}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    if (task.verificationSummary.isNotBlank()) Text(task.verificationSummary.take(240), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Divider()
                }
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
    LaunchedEffect(Unit) {
        viewModel.refreshProviderHealth()
        while (true) {
            delay(5 * 60 * 1000L)
            viewModel.refreshProviderHealth()
        }
    }
    val providers by viewModel.providers.collectAsStateWithLifecycle()
    val localModels by viewModel.localModels.collectAsStateWithLifecycle()
    val localModelStatus by viewModel.localModelStatus.collectAsStateWithLifecycle()
    var localModelName by remember { mutableStateOf("gemma3-1b-it") }
    var localModelUrl by remember { mutableStateOf("") }
    var localModelSha by remember { mutableStateOf("") }
    var editTarget by remember { mutableStateOf<ProviderConfig?>(null) }
    var showAdd by remember { mutableStateOf(false) }

    Column(modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Text(
            "API keys are encrypted exclusively on-device in Android Keystore Guardian Vault and never written to Firestore.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(vertical = 8.dp)
        )
        Text(
            "Native local inference uses Google's LiteRT-LM CPU runtime. Downloaded .litertlm model files stay in ATLAS app-private storage and are not bundled into the APK. Server-based Ollama/OpenAI-compatible providers remain available below.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = 8.dp)
        )
        AtlasCard {
            Text("Native on-device models (.litertlm)", style = MaterialTheme.typography.titleMedium)
            Text("Paste a direct HTTPS model file URL and its published SHA-256 checksum. Keep the model small for low-RAM phones.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedTextField(value = localModelName, onValueChange = { localModelName = it }, label = { Text("Model file name (without extension)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(value = localModelUrl, onValueChange = { localModelUrl = it }, label = { Text("Direct HTTPS .litertlm download URL") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(value = localModelSha, onValueChange = { localModelSha = it }, label = { Text("SHA-256 checksum (64 hex characters)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Button(onClick = { viewModel.downloadLocalModel(localModelName.trim(), localModelUrl.trim(), localModelSha.trim()) }, enabled = localModelName.isNotBlank() && localModelUrl.startsWith("https://") && localModelSha.length == 64, modifier = Modifier.fillMaxWidth()) { Text("Download & Verify Model") }
            Text(localModelStatus, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (localModels.isEmpty()) Text("No native models installed yet.", style = MaterialTheme.typography.bodySmall)
            localModels.forEach { model ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(model.fileName, style = MaterialTheme.typography.bodyMedium)
                        Text("${model.sizeBytes / (1024L * 1024L)} MB", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    TextButton(onClick = { viewModel.loadLocalModel(model.fileName) }) { Text("Load") }
                    IconButton(onClick = { viewModel.deleteLocalModel(model.fileName) }) { Icon(Icons.Outlined.DeleteOutline, contentDescription = "Delete local model", tint = MaterialTheme.colorScheme.error) }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                FilledTonalButton(onClick = { viewModel.setModelOverride("LOCAL") }, modifier = Modifier.weight(1f)) { Text("Use Local") }
                OutlinedButton(onClick = { viewModel.setModelOverride("AUTO") }, modifier = Modifier.weight(1f)) { Text("Auto Route") }
            }
            OutlinedButton(onClick = { viewModel.unloadLocalModel() }, modifier = Modifier.fillMaxWidth()) { Text("Unload active local model") }
        }
        Button(
            onClick = { showAdd = true },
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("add_provider_button")
        ) {
            Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("Add Model Provider / Local Server")
        }
        Spacer(Modifier.height(10.dp))
        LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
            items(providers, key = { it.id }) { p ->
                AtlasCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(p.name, style = MaterialTheme.typography.titleMedium)
                            Text("${p.modelId} • ${p.capability}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                        }
                        StatusPillFromString(p.status)
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Endpoint: ${p.baseUrl.ifBlank { "Not configured" }}${if (p.lastLatencyMs > 0) " • ${p.lastLatencyMs}ms" else ""}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        "Health: ${p.uptimePercent.toInt()}% measured uptime • ${p.totalRequests} requests • ${p.consecutiveFailures} consecutive failures • avg ${p.averageLatencyMs}ms",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        "Task smoke score: ${p.benchmarkScorePercent.toInt()}% • capability: ${p.capability}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (p.lastError.isNotBlank()) {
                        Text("Last error: ${p.lastError}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { viewModel.testProvider(p, runInference = false) }) { Text("Test Connect") }
                        FilledTonalButton(onClick = { viewModel.testProvider(p, runInference = true) }) { Text("Test Inference") }
                        if (p.providerType != ProviderType.FIREBASE_AI.name) {
                            OutlinedButton(onClick = { viewModel.benchmarkProvider(p) }) { Text("Benchmark 3x") }
                            OutlinedButton(onClick = { viewModel.setProviderRoutingRole(p.id, "PRIMARY") }) { Text(if (p.defaultProvider) "Primary ✓" else "Set Primary") }
                            OutlinedButton(onClick = { viewModel.setProviderRoutingRole(p.id, "FALLBACK") }) { Text(if (p.fallbackProvider) "Fallback ✓" else "Set Fallback") }
                            OutlinedButton(onClick = { editTarget = p }) { Text("Configure") }
                            IconButton(onClick = { viewModel.deleteProvider(p.id) }) {
                                Icon(Icons.Outlined.DeleteOutline, contentDescription = "Remove provider", tint = MaterialTheme.colorScheme.error)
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
                        showAdd = false; editTarget = null
                    }
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { showAdd = false; editTarget = null }) { Text("Cancel") } }
        )
    }
}
