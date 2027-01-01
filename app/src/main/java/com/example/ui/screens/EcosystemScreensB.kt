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
import com.example.ui.AudioStudioState
import com.example.ui.MediaStudioState
import com.example.ui.VideoCompositionState
import com.example.ui.components.AtlasCard
import com.example.ui.components.AtlasHeroImage
import android.Manifest
import android.os.Build
import com.example.core.automation.AtlasEventType
import com.example.core.automation.AtlasNotificationHelper
import com.example.core.automation.CronScheduleParser
import com.example.ui.components.EmptyStatePanel
import com.example.ui.theme.AtlasMonoFont
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun MemoryUniverseScreen(viewModel: AtlasViewModel) {
    BackHandler { viewModel.navigateTo(AtlasDestination.HOME) }
    val context = LocalContext.current
    val memories by viewModel.memories.collectAsStateWithLifecycle()
    val restoredCache by viewModel.restoredMemoriesCache.collectAsStateWithLifecycle()
    val vectorCount by viewModel.vectorIndexCount.collectAsStateWithLifecycle()
    val restoreSummary by viewModel.lastRestoreSummary.collectAsStateWithLifecycle()
    val duplicates by viewModel.duplicateMemories.collectAsStateWithLifecycle()

    var query by remember { mutableStateOf("") }
    var selectedCategory by remember { mutableStateOf("ALL") }
    var showAdd by remember { mutableStateOf(false) }
    var linkSource by remember { mutableStateOf<MemoryRecord?>(null) }

    val activePool = remember(memories, restoredCache) {
        if (memories.isNotEmpty()) memories else restoredCache
    }
    val memoryTitlesById = remember(activePool) {
        activePool.associate { it.id to it.title }
    }
    val searchHits = remember(activePool, query, selectedCategory) {
        viewModel.semanticSearchMemories(query, categoryFilter = selectedCategory)
    }

    Column(modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        // Local Vector Index & Restart Restoration Card
        AtlasCard(contentPadding = 12.dp, modifier = Modifier.padding(top = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.Hub, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        "Vector & Relational Vault ($vectorCount indexed)",
                        style = MaterialTheme.typography.titleSmall
                    )
                    Text(
                        restoreSummary,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = { viewModel.reindexMemoryVectors() },
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("reindex_vectors_button")
                ) {
                    Text("Re-index")
                }
                OutlinedButton(
                    onClick = { viewModel.restoreMemorySnapshot() },
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("restore_vectors_button")
                ) {
                    Text("Restore")
                }
            }
        }

        if (duplicates.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                val top = duplicates.first()
                Text(
                    "Near-duplicate detected: '${top.first.title}' ↔ '${top.second.title}' (${(top.similarity * 100).toInt()}% cosine)",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.padding(10.dp)
                )
            }
        }

        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            placeholder = { Text("Hybrid semantic vector search...") },
            leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp).testTag("memory_vector_search_input")
        )
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            FilterChip(
                selected = selectedCategory == "ALL",
                onClick = { selectedCategory = "ALL" },
                label = { Text("All") },
                modifier = Modifier.heightIn(min = 48.dp)
            )
            MemoryCategory.entries.forEach { option ->
                FilterChip(
                    selected = selectedCategory == option.name,
                    onClick = { selectedCategory = option.name },
                    label = { Text(option.label) },
                    modifier = Modifier.heightIn(min = 48.dp)
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            Button(onClick = { showAdd = true }, modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("add_memory_button")) {
                Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Add Memory")
            }
            OutlinedButton(
                onClick = {
                    val export = activePool.joinToString("\n\n") {
                        "[${it.category}] ${it.title} (Importance ${it.importance}/10)\nLinks: ${it.relationLinks.joinToString(", ")}\n${it.content}"
                    }
                    context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, export.ifBlank { "No memories recorded." })
                    }, "Export Memory Universe"))
                },
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text("Export")
            }
        }
        Spacer(Modifier.height(10.dp))
        if (searchHits.isEmpty()) {
            EmptyStatePanel(
                icon = Icons.Outlined.Psychology,
                title = "Memory Universe empty",
                subtitle = "Durable project context, preferences, and vector-linked knowledge live here. API keys and passwords are blocked automatically."
            )
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
                items(searchHits, key = { it.record.id.ifBlank { it.record.title } }) { hit ->
                    val mem = hit.record
                    AtlasCard {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(mem.title, style = MaterialTheme.typography.titleMedium)
                                Text(
                                    "${mem.category} • Imp ${mem.importance}/10" +
                                        if (query.isNotBlank()) " • vec ${"%.2f".format(hit.cosineSimilarity)} • score ${"%.2f".format(hit.score)}" else "",
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = AtlasMonoFont),
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                            IconButton(
                                onClick = { linkSource = mem },
                                modifier = Modifier.testTag("link_memory_${mem.id}")
                            ) {
                                Icon(Icons.Outlined.Link, contentDescription = "Link related memory", tint = MaterialTheme.colorScheme.primary)
                            }
                            IconButton(onClick = { viewModel.deleteMemory(mem.id) }) {
                                Icon(Icons.Outlined.DeleteOutline, contentDescription = "Delete memory", tint = MaterialTheme.colorScheme.error)
                            }
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(mem.content, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (mem.tags.isNotEmpty()) {
                            Spacer(Modifier.height(6.dp))
                            Text(mem.tags.joinToString("  ") { "#$it" }, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                        }
                        if (mem.relationLinks.isNotEmpty()) {
                            Spacer(Modifier.height(6.dp))
                            Row(
                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                mem.relationLinks.forEach { linkId ->
                                    InputChip(
                                        selected = false,
                                        onClick = { viewModel.removeMemoryRelation(mem, linkId) },
                                        label = {
                                            Text(
                                                "↔ ${memoryTitlesById[linkId] ?: linkId.take(10)}",
                                                style = MaterialTheme.typography.labelSmall
                                            )
                                        },
                                        trailingIcon = {
                                            Icon(Icons.Rounded.Close, contentDescription = "Remove link", modifier = Modifier.size(14.dp))
                                        },
                                        modifier = Modifier.heightIn(min = 48.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showAdd) {
        var title by remember { mutableStateOf("") }
        var content by remember { mutableStateOf("") }
        var tags by remember { mutableStateOf("") }
        var cat by remember { mutableStateOf(MemoryCategory.LONG_TERM) }
        var importance by remember { mutableIntStateOf(7) }

        AlertDialog(
            onDismissRequest = { showAdd = false },
            title = { Text("Store Persistent Memory") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("Title") }, singleLine = true)
                    OutlinedTextField(value = content, onValueChange = { content = it }, label = { Text("Content (no secrets/keys)") }, minLines = 3)
                    OutlinedTextField(value = tags, onValueChange = { tags = it }, label = { Text("Tags (comma separated)") }, singleLine = true)
                    Text("Importance: $importance/10", style = MaterialTheme.typography.labelSmall)
                    Slider(
                        value = importance.toFloat(),
                        onValueChange = { importance = it.toInt().coerceIn(1, 10) },
                        valueRange = 1f..10f,
                        steps = 8
                    )
                    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        MemoryCategory.entries.forEach { option ->
                            FilterChip(selected = cat == option, onClick = { cat = option }, label = { Text(option.label) })
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (title.isNotBlank() && content.isNotBlank()) {
                        val saved = viewModel.saveMemoryItem(title, content, cat, tags, importance)
                        if (saved) showAdd = false
                    }
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { showAdd = false }) { Text("Cancel") } }
        )
    }

    linkSource?.let { source ->
        val candidates = activePool.filter { it.id.isNotBlank() && it.id != source.id && it.id !in source.relationLinks }
        AlertDialog(
            onDismissRequest = { linkSource = null },
            title = { Text("Link Related Memory") },
            text = {
                if (candidates.isEmpty()) {
                    Text("No other memories available to link.", style = MaterialTheme.typography.bodySmall)
                } else {
                    Column(
                        modifier = Modifier.verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text("Connect '${source.title}' to:", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        candidates.take(12).forEach { target ->
                            OutlinedButton(
                                onClick = {
                                    viewModel.addMemoryRelation(source, target.id)
                                    linkSource = null
                                },
                                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            ) {
                                Text(target.title, maxLines = 1)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { linkSource = null }) { Text("Close") }
            }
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
    val audioState by viewModel.audioStudioState.collectAsStateWithLifecycle()
    val videoState by viewModel.videoCompositionState.collectAsStateWithLifecycle()
    val videoBrief by viewModel.videoBriefOutput.collectAsStateWithLifecycle()

    var tab by remember { mutableIntStateOf(0) }
    var prompt by remember { mutableStateOf("") }
    var selectedImageModel by remember { mutableStateOf(DefaultCatalog.MODEL_NANO_BANANA) }
    var editBitmap by remember { mutableStateOf<Bitmap?>(null) }

    // Audio Studio state
    var audioTopic by remember { mutableStateOf("") }
    var audioTone by remember { mutableStateOf("cinematic, crisp") }
    var audioStyleHint by remember { mutableStateOf("Clear studio narrator") }
    var audioScript by remember { mutableStateOf("") }

    // Video Composer state
    var videoConcept by remember { mutableStateOf("") }
    var aspectRatio by remember { mutableStateOf("16:9") }
    var sceneCount by remember { mutableIntStateOf(4) }
    var refNotes by remember { mutableStateOf("") }
    var clipSummary by remember { mutableStateOf("") }

    val imageModels = listOf(
        DefaultCatalog.MODEL_NANO_BANANA to "Nano Banana 2.1",
        DefaultCatalog.MODEL_PRO_IMAGE to "Gemini 3 Pro Image",
        DefaultCatalog.MODEL_FLASH_LITE_IMAGE to "Flash-Lite Image"
    )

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
        PrimaryTabRow(selectedTabIndex = tab) {
            Tab(
                selected = tab == 0,
                onClick = { tab = 0 },
                text = { Text("Image") },
                modifier = Modifier.testTag("media_tab_image")
            )
            Tab(
                selected = tab == 1,
                onClick = { tab = 1 },
                text = { Text("Audio") },
                modifier = Modifier.testTag("media_tab_audio")
            )
            Tab(
                selected = tab == 2,
                onClick = { tab = 2 },
                text = { Text("Video") },
                modifier = Modifier.testTag("media_tab_video")
            )
        }
        Spacer(Modifier.height(12.dp))

        when (tab) {
            0 -> {
                Text(
                    "Backed by Firebase AI Logic image models (Imagen superseded by Nano Banana; requires Firebase Blaze plan for live image generation).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    imageModels.forEach { (id, label) ->
                        FilterChip(
                            selected = selectedImageModel == id,
                            onClick = { selectedImageModel = id },
                            label = { Text(label, style = MaterialTheme.typography.labelSmall) },
                            modifier = Modifier.heightIn(min = 48.dp)
                        )
                    }
                }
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
                            if (bmp != null) viewModel.editStudioImage(bmp, prompt, selectedImageModel)
                            else viewModel.generateStudioImage(prompt, selectedImageModel)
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
                        Text("Pick a model and enter a prompt to generate, or attach a photo to edit.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    is MediaStudioState.Loading -> AtlasCard {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(12.dp))
                            Text("Synthesizing with $selectedImageModel (30-60s)...", style = MaterialTheme.typography.bodyMedium)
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
                        Text("${s.modelName} • ${s.prompt}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    is MediaStudioState.Error -> Surface(color = MaterialTheme.colorScheme.errorContainer, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                        Text("Error: ${s.message}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onErrorContainer, modifier = Modifier.padding(14.dp))
                    }
                }
            }

            1 -> {
                Text(
                    "Generative Audio Studio powered by Gemini 3.1 Flash TTS preview (+ Gemini 3.5 Flash-Lite script drafter and WAV export to /workspace/media/).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(8.dp))
                AtlasCard(contentPadding = 12.dp) {
                    Text("1. Draft Voiceover Script (Optional)", style = MaterialTheme.typography.titleSmall)
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = audioTopic,
                            onValueChange = { audioTopic = it },
                            label = { Text("Topic") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedButton(
                            onClick = { viewModel.draftStudioAudioScript(audioTopic, audioTone) { audioScript = it } },
                            enabled = audioTopic.isNotBlank(),
                            modifier = Modifier.heightIn(min = 48.dp)
                        ) { Text("Draft") }
                    }
                    Spacer(Modifier.height(6.dp))
                    OutlinedTextField(
                        value = audioTone,
                        onValueChange = { audioTone = it },
                        label = { Text("Tone (e.g. calm documentary, energetic)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = audioStyleHint,
                    onValueChange = { audioStyleHint = it },
                    label = { Text("Delivery Style Hint") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = audioScript,
                    onValueChange = { audioScript = it },
                    label = { Text("Script to synthesize") },
                    minLines = 3,
                    modifier = Modifier.fillMaxWidth().testTag("media_audio_script_input")
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(
                        onClick = { viewModel.generateStudioAudio(audioScript, audioStyleHint) },
                        enabled = audioScript.isNotBlank() && audioState !is AudioStudioState.Loading,
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("media_audio_generate_button")
                    ) {
                        Icon(Icons.Rounded.GraphicEq, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Generate Audio")
                    }
                    OutlinedButton(
                        onClick = { viewModel.voiceController.speak(audioScript) },
                        enabled = audioScript.isNotBlank(),
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) { Text("Device TTS") }
                }
                Spacer(Modifier.height(12.dp))
                when (val a = audioState) {
                    is AudioStudioState.Idle -> AtlasCard {
                        Text("Enter or draft a script above to synthesize studio speech with Gemini Flash TTS.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    is AudioStudioState.Loading -> AtlasCard {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(12.dp))
                            Text("Synthesizing audio via gemini-3.1-flash-tts-preview...", style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                    is AudioStudioState.Success -> AtlasCard(contentPadding = 14.dp) {
                        Text("Audio Asset Ready", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                        Text(
                            "${a.asset.modelUsed} • ${a.asset.mimeType} • ${a.asset.pcmBytes?.size ?: 0} PCM bytes",
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = AtlasMonoFont),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        a.asset.fallbackNote?.let { note ->
                            Spacer(Modifier.height(4.dp))
                            Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                        }
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = { viewModel.playGeneratedAudio(a.asset) },
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                            ) {
                                Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Play")
                            }
                            OutlinedButton(
                                onClick = { viewModel.saveGeneratedAudioWav(a.asset) },
                                enabled = a.asset.pcmBytes != null && a.asset.pcmBytes.isNotEmpty(),
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                            ) { Text("Save WAV") }
                        }
                    }
                    is AudioStudioState.Error -> Surface(color = MaterialTheme.colorScheme.errorContainer, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                        Text("Audio Error: ${a.message}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onErrorContainer, modifier = Modifier.padding(14.dp))
                    }
                }
            }

            2 -> {
                Text(
                    "Structured Video Composition Storyboard (Gemini 4 Hydrogen / 3.5 Flash-Lite) + per-scene Nano Banana keyframes & voiceover preview. Cloud MP4 rendering requires server-side Veo or FFmpeg workers.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = videoConcept,
                    onValueChange = { videoConcept = it },
                    label = { Text("Video concept / product story") },
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth().testTag("media_video_concept_input")
                )
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    listOf("16:9", "9:16", "1:1").forEach { ratio ->
                        FilterChip(
                            selected = aspectRatio == ratio,
                            onClick = { aspectRatio = ratio },
                            label = { Text(ratio) },
                            modifier = Modifier.heightIn(min = 48.dp)
                        )
                    }
                    Spacer(Modifier.weight(1f))
                    Text("$sceneCount scenes", style = MaterialTheme.typography.labelSmall)
                }
                Slider(
                    value = sceneCount.toFloat(),
                    onValueChange = { sceneCount = it.toInt().coerceIn(2, 6) },
                    valueRange = 2f..6f,
                    steps = 3
                )
                Button(
                    onClick = { viewModel.composeVideoStoryboard(videoConcept, aspectRatio, sceneCount) },
                    enabled = videoConcept.isNotBlank() && videoState !is VideoCompositionState.Loading,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("media_compose_video_button")
                ) {
                    Icon(Icons.Rounded.Movie, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Compose Storyboard")
                }
                Spacer(Modifier.height(12.dp))
                when (val v = videoState) {
                    is VideoCompositionState.Idle -> AtlasCard {
                        Text("Enter a concept above to generate a shot-by-shot composition plan with camera direction, transitions, voiceover, and keyframe prompts.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    is VideoCompositionState.Loading -> AtlasCard {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(12.dp))
                            Text("Directing multi-scene storyboard...", style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                    is VideoCompositionState.Error -> Surface(color = MaterialTheme.colorScheme.errorContainer, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                        Text("Storyboard Error: ${v.message}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onErrorContainer, modifier = Modifier.padding(14.dp))
                    }
                    is VideoCompositionState.Success -> {
                        val plan = v.plan
                        AtlasCard(contentPadding = 12.dp) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(plan.title, style = MaterialTheme.typography.titleMedium)
                                    Text(
                                        "${plan.aspectRatio} • ${plan.totalDurationSeconds}s • ${plan.scenes.size} scenes • ${plan.modelUsed}",
                                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = AtlasMonoFont),
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                                OutlinedButton(
                                    onClick = { viewModel.exportVideoCompositionToWorkspace(plan) },
                                    modifier = Modifier.heightIn(min = 48.dp)
                                ) { Text("Export") }
                            }
                            if (plan.styleNotes.isNotBlank()) {
                                Spacer(Modifier.height(4.dp))
                                Text(plan.styleNotes, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        plan.scenes.forEach { scene ->
                            AtlasCard(contentPadding = 12.dp, modifier = Modifier.padding(bottom = 8.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text("Scene ${scene.sceneNumber}: ${scene.title}", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                                    Text("${scene.durationSeconds}s", style = MaterialTheme.typography.labelSmall.copy(fontFamily = AtlasMonoFont), color = MaterialTheme.colorScheme.primary)
                                }
                                Text(
                                    "Camera: ${scene.cameraMove} • Transition: ${scene.transition}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Spacer(Modifier.height(4.dp))
                                Text("Visual: ${scene.visualPrompt}", style = MaterialTheme.typography.bodySmall)
                                if (scene.voiceover.isNotBlank()) {
                                    Text("VO: \"${scene.voiceover}\"", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                                }
                                Text("Audio Cue: ${scene.audioCue}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                scene.keyframeBitmap?.let { bmp ->
                                    Spacer(Modifier.height(6.dp))
                                    Image(
                                        bitmap = bmp.asImageBitmap(),
                                        contentDescription = "Scene ${scene.sceneNumber} keyframe",
                                        contentScale = ContentScale.FillWidth,
                                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                                    )
                                }
                                Spacer(Modifier.height(6.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    FilledTonalButton(
                                        onClick = { viewModel.generateSceneKeyframe(scene.sceneNumber, scene.visualPrompt, selectedImageModel) },
                                        modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                                    ) { Text("Render Keyframe") }
                                    OutlinedButton(
                                        onClick = { viewModel.voiceController.speak(scene.voiceover) },
                                        enabled = scene.voiceover.isNotBlank(),
                                        modifier = Modifier.heightIn(min = 48.dp)
                                    ) { Text("Speak VO") }
                                }
                            }
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))
                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
                Spacer(Modifier.height(10.dp))
                Text("Legacy Editing Brief (Video Editor Agent)", style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(value = refNotes, onValueChange = { refNotes = it }, label = { Text("Reference URL / Style Characteristics") }, minLines = 2, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(value = clipSummary, onValueChange = { clipSummary = it }, label = { Text("Your Clips Summary (durations, subjects)") }, minLines = 2, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(6.dp))
                OutlinedButton(
                    onClick = { viewModel.generateVideoEditingBrief(refNotes, clipSummary) },
                    enabled = refNotes.isNotBlank() || clipSummary.isNotBlank(),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                ) { Text("Generate Editing Brief") }
                if (videoBrief.isNotBlank()) {
                    Spacer(Modifier.height(8.dp))
                    AtlasCard { Text(videoBrief, style = MaterialTheme.typography.bodySmall) }
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
fun AutomationEngineScreen(viewModel: AtlasViewModel) {
    BackHandler { viewModel.navigateTo(AtlasDestination.HOME) }
    val context = LocalContext.current
    val rules by viewModel.scheduledRules.collectAsStateWithLifecycle()
    val history by viewModel.triggerHistory.collectAsStateWithLifecycle()
    val workflows by viewModel.automations.collectAsStateWithLifecycle()
    var tab by remember { mutableIntStateOf(0) }
    var showCreate by remember { mutableStateOf(false) }
    var notifGranted by remember { mutableStateOf(AtlasNotificationHelper.hasNotificationPermission(context)) }
    val timeFmt = remember { SimpleDateFormat("MMM dd HH:mm", Locale.US) }

    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        notifGranted = granted
        viewModel.showBanner(if (granted) "Notifications enabled for background tasks." else "Notification permission denied.")
    }

    LaunchedEffect(Unit) {
        AtlasNotificationHelper.ensureChannels(context)
        viewModel.refreshTriggerHistory()
    }

    Column(modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        if (!notifGranted && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Spacer(Modifier.height(8.dp))
            AtlasCard(contentPadding = 12.dp) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "Enable notifications to receive alerts when cron or event sequences fire.",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(Modifier.width(8.dp))
                    FilledTonalButton(
                        onClick = { notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) },
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) { Text("Enable") }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        PrimaryTabRow(selectedTabIndex = tab) {
            Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("Triggers (${rules.size})") })
            Tab(selected = tab == 1, onClick = { tab = 1; viewModel.refreshTriggerHistory() }, text = { Text("History (${history.size})") })
            Tab(selected = tab == 2, onClick = { tab = 2 }, text = { Text("Cloud (${workflows.size})") })
        }
        Spacer(Modifier.height(10.dp))

        when (tab) {
            0 -> {
                Button(
                    onClick = { showCreate = true },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("add_trigger_rule_button")
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("New Event Trigger / Cron Sequence")
                }
                Spacer(Modifier.height(10.dp))
                if (rules.isEmpty()) {
                    EmptyStatePanel(
                        Icons.Outlined.Schedule,
                        "No automated triggers armed",
                        "Create a background WorkManager cron sequence or event-driven trigger (on Council Consensus, Memory Saved, PR Opened, Model Fallback)."
                    )
                } else {
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
                        items(rules, key = { it.id }) { rule ->
                            val parsed = if (rule.eventType == AtlasEventType.SCHEDULE_CRON) CronScheduleParser.parse(rule.cronExpression) else null
                            AtlasCard(contentPadding = 12.dp) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(rule.name, style = MaterialTheme.typography.titleSmall)
                                        Text(
                                            "${rule.eventType.label}${if (parsed != null && parsed.valid) " • ${parsed.humanLabel}" else ""} • ${rule.lastStatus}",
                                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = AtlasMonoFont),
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                    Switch(checked = rule.enabled, onCheckedChange = { viewModel.toggleScheduledRule(rule.id, it) })
                                }
                                Spacer(Modifier.height(4.dp))
                                Text("Sequence: ${rule.agentSequence.joinToString(" → ")}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(rule.goalPrompt, style = MaterialTheme.typography.bodySmall)
                                if (parsed != null && parsed.valid) {
                                    Text("Next run est.: ${CronScheduleParser.formatNextRun(parsed.intervalMinutes)}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Spacer(Modifier.height(6.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    FilledTonalButton(
                                        onClick = {
                                            if (rule.eventType == AtlasEventType.SCHEDULE_CRON) viewModel.runScheduledRuleNow(rule)
                                            else viewModel.emitTestSystemEvent(rule.eventType)
                                        },
                                        modifier = Modifier.heightIn(min = 48.dp)
                                    ) { Text(if (rule.eventType == AtlasEventType.SCHEDULE_CRON) "Run Worker" else "Test Event") }
                                    IconButton(onClick = { viewModel.deleteScheduledRule(rule.id) }) {
                                        Icon(Icons.Outlined.DeleteOutline, contentDescription = "Delete trigger", tint = MaterialTheme.colorScheme.error)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            1 -> {
                if (history.isEmpty()) {
                    EmptyStatePanel(Icons.Outlined.History, "No trigger runs yet", "Fired WorkManager cron jobs and event-driven sequences will be logged here.")
                } else {
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
                        items(history, key = { it.id }) { rec ->
                            AtlasCard(contentPadding = 12.dp) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(rec.ruleName, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                                    Text(timeFmt.format(Date(rec.timestampMs)), style = MaterialTheme.typography.labelSmall.copy(fontFamily = AtlasMonoFont), color = MaterialTheme.colorScheme.primary)
                                }
                                Text("${rec.eventType} • ${rec.status} • [${rec.sequenceAgents}]", style = MaterialTheme.typography.labelSmall.copy(fontFamily = AtlasMonoFont))
                                Text(rec.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }

            2 -> {
                if (workflows.isEmpty()) {
                    EmptyStatePanel(Icons.Outlined.Cloud, "No Firestore workflows yet", "Create reusable workflow blueprints synced with your account.")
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
        }
    }

    if (showCreate) {
        var name by remember { mutableStateOf("") }
        var eventType by remember { mutableStateOf(AtlasEventType.SCHEDULE_CRON) }
        var cronExpr by remember { mutableStateOf("@daily") }
        var sequenceText by remember { mutableStateOf("QUEEN AI, Security Agent") }
        var prompt by remember { mutableStateOf("") }
        var requireApproval by remember { mutableStateOf(true) }
        val cronCheck = remember(cronExpr) { CronScheduleParser.parse(cronExpr) }

        AlertDialog(
            onDismissRequest = { showCreate = false },
            title = { Text("New Trigger / Cron Sequence") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Rule Name") }, singleLine = true)
                    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        AtlasEventType.entries.forEach { et ->
                            FilterChip(selected = eventType == et, onClick = { eventType = et }, label = { Text(et.label, style = MaterialTheme.typography.labelSmall) }, modifier = Modifier.heightIn(min = 48.dp))
                        }
                    }
                    if (eventType == AtlasEventType.SCHEDULE_CRON) {
                        OutlinedTextField(
                            value = cronExpr,
                            onValueChange = { cronExpr = it },
                            label = { Text("Cron (@hourly, @daily, */30 * * * *)") },
                            supportingText = {
                                Text(if (cronCheck.valid) cronCheck.humanLabel else (cronCheck.error ?: "Invalid cron"))
                            },
                            isError = !cronCheck.valid,
                            singleLine = true
                        )
                    }
                    OutlinedTextField(value = sequenceText, onValueChange = { sequenceText = it }, label = { Text("Agent Sequence (comma separated)") }, singleLine = true)
                    OutlinedTextField(value = prompt, onValueChange = { prompt = it }, label = { Text("Multi-agent goal instruction") }, minLines = 2)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = requireApproval, onCheckedChange = { requireApproval = it })
                        Text("Require approval checkpoint", style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val seq = sequenceText.split(",").map { it.trim() }.filter { it.isNotBlank() }
                    if (viewModel.registerScheduledRule(name, eventType, cronExpr, seq, prompt, requireApproval)) {
                        showCreate = false
                    }
                }) { Text("Arm Rule") }
            },
            dismissButton = { TextButton(onClick = { showCreate = false }) { Text("Cancel") } }
        )
    }
}
