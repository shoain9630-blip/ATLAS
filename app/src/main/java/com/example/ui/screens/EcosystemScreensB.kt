package com.example.ui.screens

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.core.model.*
import com.example.ui.AtlasViewModel
import com.example.ui.MediaStudioState
import com.example.ui.components.AtlasCard
import com.example.ui.components.AtlasHeroImage
import com.example.ui.components.EmptyStatePanel
import com.example.ui.theme.AtlasMonoFont
import java.io.File

@Composable
fun MemoryUniverseScreen(viewModel: AtlasViewModel) {
    BackHandler { viewModel.navigateTo(AtlasDestination.HOME) }
    val context = LocalContext.current
    val memories by viewModel.memories.collectAsStateWithLifecycle()
    var query by remember { mutableStateOf("") }
    var showEditor by remember { mutableStateOf(false) }
    var editingMemory by remember { mutableStateOf<MemoryRecord?>(null) }

    val filtered = remember(memories, query) {
        memories.filter {
            query.isBlank() || it.title.contains(query, ignoreCase = true) ||
                it.content.contains(query, ignoreCase = true) ||
                it.tags.any { t -> t.contains(query, ignoreCase = true) } ||
                it.projectId.contains(query, ignoreCase = true)
        }
    }

    Column(modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        OutlinedTextField(
            value = query, onValueChange = { query = it },
            placeholder = { Text("Search Memory Universe, projects & tags...") },
            leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
            singleLine = true, shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            Button(onClick = { editingMemory = null; showEditor = true }, modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("add_memory_button")) {
                Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp)); Text("Add Memory")
            }
            OutlinedButton(onClick = { viewModel.pruneExpiredMemories() }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Clean Expired") }
            OutlinedButton(onClick = {
                val export = memories.joinToString("\n\n") { "[${it.category}/${it.privacy}] ${it.title}\n${it.content}" }
                context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"; putExtra(Intent.EXTRA_TEXT, export.ifBlank { "No memories recorded." })
                }, "Export Memory Universe"))
            }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Export") }
        }
        Spacer(Modifier.height(10.dp))
        if (filtered.isEmpty()) {
            EmptyStatePanel(icon = Icons.Outlined.Psychology, title = "Memory Universe empty",
                subtitle = "Personal, shared and project knowledge lives here. Secrets and API keys are blocked automatically.")
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
                items(filtered, key = { it.id }) { mem ->
                    AtlasCard {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(mem.title, style = MaterialTheme.typography.titleMedium)
                                Text("${mem.category} • ${mem.privacy} • Importance ${mem.importance}/10",
                                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                            }
                            IconButton(onClick = { editingMemory = mem; showEditor = true }) {
                                Icon(Icons.Outlined.Edit, contentDescription = "Edit memory")
                            }
                            IconButton(onClick = { viewModel.deleteMemory(mem.id) }) {
                                Icon(Icons.Outlined.DeleteOutline, contentDescription = "Delete memory", tint = MaterialTheme.colorScheme.error)
                            }
                        }
                        Text(mem.content, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (mem.projectId.isNotBlank() || mem.agentId.isNotBlank()) {
                            Text("Project: ${mem.projectId.ifBlank { "Global" }} • Agent: ${mem.agentId.ifBlank { "All" }}",
                                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.secondary)
                        }
                        if (mem.tags.isNotEmpty()) Text(mem.tags.joinToString("  ") { "#$it" },
                            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }
    }

    if (showEditor) {
        val original = editingMemory
        var title by remember(original) { mutableStateOf(original?.title.orEmpty()) }
        var content by remember(original) { mutableStateOf(original?.content.orEmpty()) }
        var tags by remember(original) { mutableStateOf(original?.tags?.joinToString(", ").orEmpty()) }
        var cat by remember(original) { mutableStateOf(runCatching { MemoryCategory.valueOf(original?.category ?: MemoryCategory.LONG_TERM.name) }.getOrDefault(MemoryCategory.LONG_TERM)) }
        var importance by remember(original) { mutableIntStateOf(original?.importance?.toInt() ?: 7) }
        var privacy by remember(original) { mutableStateOf(original?.privacy ?: "SHARED") }
        var projectId by remember(original) { mutableStateOf(original?.projectId.orEmpty()) }
        var agentId by remember(original) { mutableStateOf(original?.agentId.orEmpty()) }
        var temporary by remember(original) { mutableStateOf((original?.expiresAtEpochMs ?: 0L) > 0L) }

        AlertDialog(
            onDismissRequest = { showEditor = false; editingMemory = null },
            title = { Text(if (original == null) "Store Persistent Memory" else "Edit Memory") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.verticalScroll(rememberScrollState())) {
                    OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("Title") }, singleLine = true)
                    OutlinedTextField(value = content, onValueChange = { content = it }, label = { Text("Content (no secrets/keys)") }, minLines = 3)
                    OutlinedTextField(value = tags, onValueChange = { tags = it }, label = { Text("Tags (comma separated)") }, singleLine = true)
                    Text("Importance: $importance / 10", style = MaterialTheme.typography.labelMedium)
                    Slider(value = importance.toFloat(), onValueChange = { importance = it.toInt().coerceIn(1, 10) },
                        valueRange = 1f..10f, steps = 8)
                    Text("Memory category", style = MaterialTheme.typography.labelMedium)
                    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        MemoryCategory.entries.forEach { option -> FilterChip(selected = cat == option, onClick = { cat = option }, label = { Text(option.label) }) }
                    }
                    Text("Privacy", style = MaterialTheme.typography.labelMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("SHARED", "PRIVATE", "AGENT_ONLY").forEach { option ->
                            FilterChip(selected = privacy == option, onClick = { privacy = option }, label = { Text(option.replace('_', ' ')) })
                        }
                    }
                    OutlinedTextField(value = projectId, onValueChange = { projectId = it }, label = { Text("Project ID (blank = global)") }, singleLine = true)
                    if (privacy == "AGENT_ONLY") OutlinedTextField(value = agentId, onValueChange = { agentId = it }, label = { Text("Agent ID (required)") }, singleLine = true)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = temporary, onCheckedChange = { temporary = it })
                        Text("Expire automatically after 7 days")
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (title.isNotBlank() && content.isNotBlank() && (privacy != "AGENT_ONLY" || agentId.isNotBlank())) {
                        val expiry = if (temporary) System.currentTimeMillis() + 7L * 24 * 60 * 60 * 1000 else 0L
                        if (original == null) {
                            val saved = viewModel.saveMemoryItem(title, content, cat, tags, importance, privacy, projectId, agentId, expiry)
                            if (saved) showEditor = false
                        } else {
                            val updated = original.copy(title = title, content = content, category = cat.name,
                                tags = tags.split(",").map { it.trim() }.filter { it.isNotBlank() }.take(10),
                                importance = importance.toLong().coerceIn(1L, 10L), privacy = privacy,
                                projectId = projectId.trim(), agentId = agentId.trim(), expiresAtEpochMs = expiry,
                                summary = content.take(240), fingerprint = com.example.core.ai.MemoryIntelligence.fingerprint(content))
                            if (viewModel.updateMemoryItem(updated)) { showEditor = false; editingMemory = null }
                        }
                    }
                }) { Text(if (original == null) "Save" else "Update") }
            },
            dismissButton = { TextButton(onClick = { showEditor = false; editingMemory = null }) { Text("Cancel") } }
        )
    }
}
@Composable
fun ProjectsFilesScreen(viewModel: AtlasViewModel, showFilesTabFirst: Boolean) {
    BackHandler { viewModel.navigateTo(AtlasDestination.HOME) }
    val projects by viewModel.projects.collectAsStateWithLifecycle()
    val files by viewModel.workspaceFiles.collectAsStateWithLifecycle()
    var tabIndex by remember { mutableIntStateOf(if (showFilesTabFirst) 1 else 0) }
    var showCreateProj by remember { mutableStateOf(false) }
    var showCreateFile by remember { mutableStateOf(false) }
    var viewingFile by remember { mutableStateOf<File?>(null) }

    Column(modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        TabRow(selectedTabIndex = tabIndex) {
            Tab(selected = tabIndex == 0, onClick = { tabIndex = 0 }, text = { Text("AutoDev Projects") })
            Tab(selected = tabIndex == 1, onClick = { tabIndex = 1; viewModel.refreshWorkspaceFiles() }, text = { Text("Workspace Files") })
        }
        Spacer(Modifier.height(10.dp))

        if (tabIndex == 0) {
            Button(onClick = { showCreateProj = true }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("New AutoDev Project")
            }
            Spacer(Modifier.height(10.dp))
            if (projects.isEmpty()) {
                EmptyStatePanel(Icons.Outlined.AccountTree, "No projects yet", "Track Android, web, and backend specs with AutoDev.")
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
                    items(projects, key = { it.id }) { proj ->
                        AtlasCard {
                            Text(proj.name, style = MaterialTheme.typography.titleMedium)
                            Text(proj.stack, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                            Spacer(Modifier.height(4.dp))
                            Text(proj.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Spacer(Modifier.height(8.dp))
                            FilledTonalButton(onClick = {
                                viewModel.navigateTo(AtlasDestination.HOME)
                                viewModel.sendMessage("As Software Architect and Android Developer, review and scaffold next milestones for project '${proj.name}' (${proj.stack}): ${proj.description}")
                            }) { Text("Run AutoDev Review") }
                        }
                    }
                }
            }
        } else {
            Button(onClick = { showCreateFile = true }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Create File in /workspace")
            }
            Spacer(Modifier.height(10.dp))
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
                items(files, key = { it.absolutePath }) { file ->
                    val rel = file.relativeTo(viewModel.prefs.workspaceRoot).path
                    AtlasCard(onClick = { viewingFile = file }, contentPadding = 12.dp) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Outlined.Description, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(10.dp))
                            Text("/workspace/$rel", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                            Text("${file.length()} B", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }

    if (showCreateProj) {
        var name by remember { mutableStateOf("") }
        var stack by remember { mutableStateOf("Kotlin / Compose / Firebase") }
        var desc by remember { mutableStateOf("") }
        var repo by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showCreateProj = false },
            title = { Text("Create Project") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Project Name") }, singleLine = true)
                    OutlinedTextField(value = stack, onValueChange = { stack = it }, label = { Text("Tech Stack") }, singleLine = true)
                    OutlinedTextField(value = desc, onValueChange = { desc = it }, label = { Text("Description") }, minLines = 2)
                    OutlinedTextField(value = repo, onValueChange = { repo = it }, label = { Text("Repo URL (optional)") }, singleLine = true)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (name.isNotBlank()) { viewModel.createProject(name, desc, stack, repo); showCreateProj = false }
                }) { Text("Create") }
            },
            dismissButton = { TextButton(onClick = { showCreateProj = false }) { Text("Cancel") } }
        )
    }

    if (showCreateFile) {
        var path by remember { mutableStateOf("notes/spec.md") }
        var body by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showCreateFile = false },
            title = { Text("New Workspace File") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = path, onValueChange = { path = it }, label = { Text("Relative path") }, singleLine = true)
                    OutlinedTextField(value = body, onValueChange = { body = it }, label = { Text("File contents") }, minLines = 4)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (path.isNotBlank()) { viewModel.saveWorkspaceFile(path, body); showCreateFile = false }
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { showCreateFile = false }) { Text("Cancel") } }
        )
    }

    viewingFile?.let { file ->
        val rel = file.relativeTo(viewModel.prefs.workspaceRoot).path
        var editable by remember(file) { mutableStateOf(runCatching { file.readText() }.getOrDefault("")) }
        AlertDialog(
            onDismissRequest = { viewingFile = null },
            title = { Text("/workspace/$rel", style = MaterialTheme.typography.titleSmall) },
            text = {
                OutlinedTextField(
                    value = editable,
                    onValueChange = { editable = it },
                    textStyle = LocalTextStyle.current.copy(fontFamily = AtlasMonoFont),
                    minLines = 6,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(onClick = { viewModel.saveWorkspaceFile(rel, editable); viewingFile = null }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { viewingFile = null }) { Text("Close") } }
        )
    }
}

@Composable
fun MediaStudioScreen(viewModel: AtlasViewModel) {
    BackHandler { viewModel.navigateTo(AtlasDestination.HOME) }
    val context = LocalContext.current
    val mediaState by viewModel.mediaState.collectAsStateWithLifecycle()
    val videoBrief by viewModel.videoBriefOutput.collectAsStateWithLifecycle()

    var tab by remember { mutableIntStateOf(0) }
    var prompt by remember { mutableStateOf("") }
    var editBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var refNotes by remember { mutableStateOf("") }
    var clipSummary by remember { mutableStateOf("") }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        uri?.let {
            runCatching {
                context.contentResolver.openInputStream(it)?.use { s -> BitmapFactory.decodeStream(s) }
            }.getOrNull()?.let { bmp -> editBitmap = bmp }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 10.dp)
    ) {
        AtlasHeroImage(R.drawable.img_media_studio_banner, "ATLAS Media Studio", 21f / 9f)
        Spacer(Modifier.height(10.dp))
        TabRow(selectedTabIndex = tab) {
            Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("Image Studio") })
            Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("Video Studio Brief") })
        }
        Spacer(Modifier.height(12.dp))

        if (tab == 0) {
            Text("Powered by gemini-nano-banana-2.1 (requires Firebase Blaze plan for live image generation).", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = prompt,
                onValueChange = { prompt = it },
                label = { Text("Image generation or edit instruction") },
                minLines = 2,
                modifier = Modifier.fillMaxWidth().testTag("media_prompt_input")
            )
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(
                    onClick = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Icon(Icons.Outlined.Image, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (editBitmap != null) "Image Loaded" else "Pick Photo")
                }
                Button(
                    onClick = {
                        val bmp = editBitmap
                        if (bmp != null) viewModel.editStudioImage(bmp, prompt)
                        else viewModel.generateStudioImage(prompt)
                    },
                    enabled = prompt.isNotBlank() && mediaState !is MediaStudioState.Loading,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("media_generate_button")
                ) {
                    Text(if (editBitmap != null) "Edit Image" else "Generate")
                }
            }
            Spacer(Modifier.height(14.dp))
            when (val s = mediaState) {
                is MediaStudioState.Idle -> AtlasCard {
                    Text("Enter a prompt to generate or attach a photo to edit.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                is MediaStudioState.Loading -> AtlasCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(12.dp))
                        Text("Synthesizing with Nano Banana 2.1 (30-60s)...", style = MaterialTheme.typography.bodyMedium)
                    }
                }
                is MediaStudioState.Success -> AtlasCard {
                    Image(
                        bitmap = s.bitmap.asImageBitmap(),
                        contentDescription = s.prompt,
                        contentScale = ContentScale.FillWidth,
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(s.prompt, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                is MediaStudioState.Error -> Surface(color = MaterialTheme.colorScheme.errorContainer, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                    Text("Error: ${s.message}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onErrorContainer, modifier = Modifier.padding(14.dp))
                }
            }
        } else {
            Text(
                "Generate original shot-by-shot editing briefs, color grading notes, transitions, and sound cues. Direct private video scraping and on-device video rendering require external FFmpeg/backend workers.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(value = refNotes, onValueChange = { refNotes = it }, label = { Text("Reference URL / Style Characteristics") }, minLines = 2, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(value = clipSummary, onValueChange = { clipSummary = it }, label = { Text("Your Clips Summary (durations, subjects)") }, minLines = 2, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(8.dp))
            Button(
                onClick = { viewModel.generateVideoEditingBrief(refNotes, clipSummary) },
                enabled = refNotes.isNotBlank() || clipSummary.isNotBlank(),
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            ) { Text("Generate Editing Brief via Video Editor Agent") }
            if (videoBrief.isNotBlank()) {
                Spacer(Modifier.height(12.dp))
                AtlasCard { Text(videoBrief, style = MaterialTheme.typography.bodySmall) }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun ToolRuntimePanel(viewModel: AtlasViewModel) {
    val tools by viewModel.registeredTools.collectAsStateWithLifecycle()
    val pending by viewModel.pendingToolApprovals.collectAsStateWithLifecycle()
    val history by viewModel.toolExecutionHistory.collectAsStateWithLifecycle()
    var path by remember { mutableStateOf(".") }
    var content by remember { mutableStateOf("") }
    var customName by remember { mutableStateOf("") }
    var customPath by remember { mutableStateOf("") }
    var githubRepo by remember { mutableStateOf("") }
    var githubIssueTitle by remember { mutableStateOf("") }
    var githubIssueBody by remember { mutableStateOf("") }
    var scheduleInterval by remember { mutableStateOf("15") }
    AtlasCard {
        Text("QUEEN Tool Registry", style = MaterialTheme.typography.titleMedium)
        Text(tools.size.toString() + " allowlisted tools • writes and destructive actions require approval", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(tools.joinToString("  •  ") { it.id }, style = MaterialTheme.typography.bodySmall)
        OutlinedTextField(value = path, onValueChange = { path = it }, label = { Text("Workspace path") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(value = content, onValueChange = { content = it }, label = { Text("Content for workspace.write") }, minLines = 2, modifier = Modifier.fillMaxWidth())
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
            OutlinedButton(onClick = { viewModel.submitToolRequest("workspace.list", mapOf("path" to ".")) }) { Text("List") }
            OutlinedButton(onClick = { viewModel.submitToolRequest("workspace.read", mapOf("path" to path)) }, enabled = path.isNotBlank()) { Text("Read") }
            OutlinedButton(onClick = { viewModel.submitToolRequest("workspace.write", mapOf("path" to path, "content" to content)) }, enabled = path.isNotBlank() && content.isNotEmpty()) { Text("Write") }
            OutlinedButton(onClick = { viewModel.submitToolRequest("workspace.delete", mapOf("path" to path)) }, enabled = path.isNotBlank()) { Text("Delete") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { viewModel.submitToolRequest("github.verify_account", emptyMap()) }) { Text("Verify GitHub") }
            OutlinedButton(onClick = { viewModel.submitToolRequest("github.list_repositories", emptyMap()) }) { Text("List repos") }
        }
        OutlinedTextField(value = scheduleInterval, onValueChange = { scheduleInterval = it.filter(Char::isDigit).take(4) }, label = { Text("Background repeat interval (minutes; minimum 15)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { viewModel.runWorkspaceInventoryInBackground() }) { Text("Queue once") }
            Button(onClick = { scheduleInterval.toLongOrNull()?.let(viewModel::scheduleWorkspaceInventory) }, enabled = (scheduleInterval.toLongOrNull() ?: 0L) >= 15L) { Text("Schedule") }
            TextButton(onClick = { viewModel.cancelToolWorkflow("atlas-workspace-inventory") }) { Text("Cancel") }
        }
        OutlinedTextField(value = githubRepo, onValueChange = { githubRepo = it }, label = { Text("GitHub owner/repository") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(value = githubIssueTitle, onValueChange = { githubIssueTitle = it }, label = { Text("New issue title") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(value = githubIssueBody, onValueChange = { githubIssueBody = it }, label = { Text("New issue description") }, minLines = 2, modifier = Modifier.fillMaxWidth())
        Button(onClick = { viewModel.submitToolRequest("github.create_issue", mapOf("full_name" to githubRepo, "title" to githubIssueTitle, "body" to githubIssueBody)) }, enabled = githubRepo.contains("/") && githubIssueTitle.isNotBlank()) {
            Text("Request issue creation approval")
        }
        OutlinedTextField(value = customName, onValueChange = { customName = it }, label = { Text("Custom read-only tool name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(value = customPath, onValueChange = { customPath = it }, label = { Text("File path inside /workspace") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Button(onClick = { viewModel.registerCustomWorkspaceReader(customName, customPath) }, enabled = customName.isNotBlank() && customPath.isNotBlank()) {
            Text("Register safe custom reader")
        }
        tools.filter { it.custom }.forEach { tool ->
            TextButton(onClick = { viewModel.submitToolRequest(tool.id, emptyMap()) }) { Text("Run " + tool.name) }
        }
        if (pending.isNotEmpty()) {
            Text("Approval required", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            pending.forEach { request ->
                Text(request.toolName + " • " + (request.request.arguments["path"] ?: request.request.arguments["full_name"] ?: request.request.arguments["name"].orEmpty()), style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { viewModel.approveToolRequest(request.id) }) { Text("Approve & run") }
                    TextButton(onClick = { viewModel.denyToolRequest(request.id) }) { Text("Deny") }
                }
            }
        }
        if (history.isNotEmpty()) {
            Text("Recent execution / audit events", style = MaterialTheme.typography.titleSmall)
            history.take(4).forEach { entry ->
                Text(entry.event + " • " + entry.toolId + " • " + entry.detail, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
fun AutomationEngineScreen(viewModel: AtlasViewModel) {
    BackHandler { viewModel.navigateTo(AtlasDestination.HOME) }
    val workflows by viewModel.automations.collectAsStateWithLifecycle()
    var showCreate by remember { mutableStateOf(false) }

    Column(modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Text(
            "Natural-language workflow planner with approval checkpoints. Background cron scheduling requires OS WorkManager or server runner.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(vertical = 8.dp)
        )
        ToolRuntimePanel(viewModel)
        Button(onClick = { showCreate = true }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("Create Workflow from Natural Language")
        }
        Spacer(Modifier.height(10.dp))
        if (workflows.isEmpty()) {
            EmptyStatePanel(Icons.Outlined.Schedule, "No workflows yet", "Describe a multi-step task and QUEEN will turn it into a reusable workflow.")
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
                items(workflows, key = { it.id }) { wf ->
                    AtlasCard {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(wf.name, style = MaterialTheme.typography.titleMedium)
                                Text("${wf.triggerType} ${wf.scheduleExpression} • ${wf.lastRunStatus}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                            }
                            Switch(checked = wf.enabled, onCheckedChange = { viewModel.toggleAutomation(wf) })
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(wf.workflowSteps, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilledTonalButton(onClick = { viewModel.runAutomationNow(wf) }, enabled = wf.enabled) { Text("Run Now") }
                            IconButton(onClick = { viewModel.deleteAutomation(wf.id) }) {
                                Icon(Icons.Outlined.DeleteOutline, contentDescription = "Delete workflow", tint = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
            }
        }
    }

    if (showCreate) {
        var name by remember { mutableStateOf("") }
        var trigger by remember { mutableStateOf("MANUAL") }
        var schedule by remember { mutableStateOf("0 9 * * *") }
        var prompt by remember { mutableStateOf("") }
        var requireApproval by remember { mutableStateOf(true) }

        AlertDialog(
            onDismissRequest = { showCreate = false },
            title = { Text("New Automation Workflow") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Workflow Name") }, singleLine = true)
                    OutlinedTextField(value = prompt, onValueChange = { prompt = it }, label = { Text("Natural-language instruction") }, minLines = 3)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("MANUAL", "SCHEDULED", "EVENT").forEach { t ->
                            FilterChip(selected = trigger == t, onClick = { trigger = t }, label = { Text(t) })
                        }
                    }
                    if (trigger == "SCHEDULED") {
                        OutlinedTextField(value = schedule, onValueChange = { schedule = it }, label = { Text("Cron Expression") }, singleLine = true)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = requireApproval, onCheckedChange = { requireApproval = it })
                        Text("Require approval checkpoint", style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (prompt.isNotBlank()) {
                        viewModel.createAutomation(name, trigger, if (trigger == "SCHEDULED") schedule else "", prompt, requireApproval)
                        showCreate = false
                    }
                }) { Text("Create") }
            },
            dismissButton = { TextButton(onClick = { showCreate = false }) { Text("Cancel") } }
        )
    }
}
