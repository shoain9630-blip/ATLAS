package com.example.ui.screens

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.core.model.ChatMessage
import com.example.core.model.DefaultCatalog
import com.example.ui.AtlasViewModel
import com.example.ui.components.AtlasCard
import com.example.ui.components.QueenCoreAvatar
import com.example.ui.theme.AtlasMonoFont
import com.example.ui.theme.AtlasOperational

@Composable
fun CentralChatScreen(
    viewModel: AtlasViewModel,
    initialDraft: String = ""
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current

    val messages by viewModel.activeMessages.collectAsStateWithLifecycle()
    val isGenerating by viewModel.isGenerating.collectAsStateWithLifecycle()
    val streamingText by viewModel.streamingText.collectAsStateWithLifecycle()
    val streamingStatus by viewModel.streamingStatus.collectAsStateWithLifecycle()
    val selectedModel by viewModel.selectedModelOverride.collectAsStateWithLifecycle()
    val selectedAgent by viewModel.selectedAgentOverride.collectAsStateWithLifecycle()
    val agents by viewModel.agents.collectAsStateWithLifecycle()
    val attachment by viewModel.pendingAttachment.collectAsStateWithLifecycle()
    val isListening by viewModel.isListeningVoice.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()

    var input by remember(initialDraft) { mutableStateOf(initialDraft) }
    var modelMenuOpen by remember { mutableStateOf(false) }
    var agentMenuOpen by remember { mutableStateOf(false) }
    var editingMessage by remember { mutableStateOf<ChatMessage?>(null) }
    var editText by remember { mutableStateOf("") }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri -> uri?.let { viewModel.attachImageFromUri(it) } }

    val docPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri -> uri?.let { viewModel.attachDocumentFromUri(it) } }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            viewModel.startVoiceCapture { spoken ->
                input = if (input.isBlank()) spoken else "$input $spoken"
            }
        } else {
            viewModel.showBanner("Microphone permission denied. Voice input requires RECORD_AUDIO.")
        }
    }
    val voiceChatPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            viewModel.startVoiceCapture { spoken -> viewModel.sendMessage(spoken) }
        } else {
            viewModel.showBanner("Microphone permission denied. Voice chat requires RECORD_AUDIO.")
        }
    }

    LaunchedEffect(messages.size, streamingText.length) {
        val target = messages.size + if (isGenerating) 1 else 0
        if (target > 0) listState.animateScrollToItem((target - 1).coerceAtLeast(0))
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .imePadding()
            .navigationBarsPadding()
    ) {
        // Compact Model & Agent Control Strip
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box {
                FilterChip(
                    selected = selectedModel != "AUTO",
                    onClick = { modelMenuOpen = true },
                    label = {
                        Text(
                            if (selectedModel == "AUTO") "Model: AUTO" else selectedModel.removePrefix("gemini-"),
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1
                        )
                    },
                    leadingIcon = { Icon(Icons.Outlined.Memory, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    modifier = Modifier.testTag("chat_model_selector")
                )
                DropdownMenu(expanded = modelMenuOpen, onDismissRequest = { modelMenuOpen = false }) {
                    listOf(
                        "AUTO" to "AUTO (QUEEN Smart Routing)",
                        DefaultCatalog.MODEL_GEMINI_HYDROGEN to "Gemini 4 Hydrogen",
                        DefaultCatalog.MODEL_GEMINI_FLASH_LITE to "Gemini 3.5 Flash-Lite",
                        DefaultCatalog.MODEL_GEMINI_FLASH to "Gemini 3.8 Flash"
                    ).forEach { (id, label) ->
                        DropdownMenuItem(
                            text = { Text(label) },
                            onClick = {
                                viewModel.setModelOverride(id)
                                modelMenuOpen = false
                            }
                        )
                    }
                }
            }

            Box {
                FilterChip(
                    selected = selectedAgent != "QUEEN AI",
                    onClick = { agentMenuOpen = true },
                    label = {
                        Text(
                            selectedAgent,
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    leadingIcon = { Icon(Icons.Outlined.Groups, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    modifier = Modifier.testTag("chat_agent_selector")
                )
                DropdownMenu(expanded = agentMenuOpen, onDismissRequest = { agentMenuOpen = false }) {
                    DropdownMenuItem(
                        text = { Text("QUEEN AI (Auto-Delegate)") },
                        onClick = {
                            viewModel.setAgentOverride("QUEEN AI")
                            agentMenuOpen = false
                        }
                    )
                    agents.filter { it.enabled }.take(12).forEach { ag ->
                        DropdownMenuItem(
                            text = { Text(ag.name) },
                            onClick = {
                                viewModel.setAgentOverride(ag.name)
                                agentMenuOpen = false
                            }
                        )
                    }
                }
            }

            Spacer(Modifier.weight(1f))

            if (messages.isNotEmpty()) {
                IconButton(
                    onClick = {
                        val transcript = viewModel.exportActiveChatTranscript()
                        val shareIntent = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_TEXT, transcript)
                        }
                        context.startActivity(Intent.createChooser(shareIntent, "Export ATLAS Chat"))
                    },
                    modifier = Modifier.testTag("chat_export_button")
                ) {
                    Icon(Icons.Outlined.Share, contentDescription = "Share / Export Chat", modifier = Modifier.size(20.dp))
                }
            }
        }

        // Message Stream
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            if (messages.isEmpty() && !isGenerating) {
                LazyColumn(
                    modifier = Modifier.fillMaxSize().padding(horizontal = 20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    contentPadding = PaddingValues(vertical = 28.dp)
                ) {
                    item {
                        QueenCoreAvatar(size = 86.dp)
                        Spacer(Modifier.height(16.dp))
                        Text("QUEEN AI", style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.onSurface)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "One central intelligence layer coordinating agents, models, memory, and tools.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(24.dp))
                    }
                    val starters = listOf(
                        "Architect a modular Kotlin feature with offline caching and clean ViewModel state.",
                        "Audit my authentication and secret storage checklist for mobile security gaps.",
                        "Create a phased mission plan to ship an Android companion with desktop terminal sync.",
                        "Design a crisp dark charcoal and cyan editing brief for a 60-second product launch video."
                    )
                    items(starters) { prompt ->
                        AtlasCard(
                            contentPadding = 14.dp,
                            onClick = { viewModel.sendMessage(prompt) },
                            modifier = Modifier.padding(bottom = 10.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Outlined.AutoAwesome, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(12.dp))
                                Text(prompt, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
                            }
                        }
                    }
                }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(messages, key = { it.id.ifBlank { it.hashCode().toString() } }) { msg ->
                        ChatMessageBubble(
                            message = msg,
                            onCopy = {
                                clipboard.setText(AnnotatedString(msg.content))
                                viewModel.showBanner("Copied to clipboard.")
                            },
                            onSpeak = { viewModel.voiceController.speak(msg.content) },
                            onEdit = if (msg.role == "user") {
                                {
                                    editingMessage = msg
                                    editText = msg.content
                                }
                            } else null,
                            onRegenerate = if (msg.role == "assistant") {
                                { viewModel.regenerateLastResponse() }
                            } else null
                        )
                    }
                    if (isGenerating) {
                        item(key = "streaming_bubble") {
                            StreamingBubble(status = streamingStatus, text = streamingText)
                        }
                    }
                }
            }
        }

        // Attachment Preview Chip
        AnimatedVisibility(visible = attachment != null) {
            attachment?.let { att ->
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 4.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            if (att.imageBitmap != null) Icons.Outlined.Image else Icons.Outlined.Description,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(att.label, style = MaterialTheme.typography.labelSmall, modifier = Modifier.weight(1f))
                        IconButton(onClick = { viewModel.clearAttachment() }) {
                            Icon(Icons.Rounded.Close, contentDescription = "Remove attachment", modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
        }

        // Composer Bar
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainer,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f)),
            shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp)) {
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    placeholder = { Text("Ask QUEEN AI or dispatch agents...") },
                    maxLines = 4,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("chat_input_field"),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = MaterialTheme.colorScheme.primary,
                        unfocusedBorderColor = MaterialTheme.colorScheme.outline
                    )
                )
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = {
                            photoPickerLauncher.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                            )
                        },
                        modifier = Modifier.testTag("attach_image_button")
                    ) {
                        Icon(Icons.Outlined.Image, contentDescription = "Attach image")
                    }
                    IconButton(
                        onClick = { docPickerLauncher.launch(arrayOf("text/*", "application/json", "application/xml")) },
                        modifier = Modifier.testTag("attach_doc_button")
                    ) {
                        Icon(Icons.Outlined.AttachFile, contentDescription = "Attach document or code")
                    }
                    IconButton(
                        onClick = {
                            if (isListening) {
                                viewModel.stopVoiceCapture()
                            } else {
                                val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                                if (granted) {
                                    viewModel.startVoiceCapture { spoken ->
                                        input = if (input.isBlank()) spoken else "$input $spoken"
                                    }
                                } else {
                                    micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                }
                            }
                        },
                        modifier = Modifier.testTag("voice_input_button")
                    ) {
                        Icon(
                            if (isListening) Icons.Rounded.GraphicEq else Icons.Outlined.Mic,
                            contentDescription = "Voice input",
                            tint = if (isListening) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                        )
                    }

                    IconButton(
                        onClick = {
                            if (isListening) {
                                viewModel.stopVoiceCapture()
                            } else {
                                val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                                if (granted) {
                                    viewModel.startVoiceCapture { spoken -> viewModel.sendMessage(spoken) }
                                } else {
                                    voiceChatPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                }
                            }
                        },
                        modifier = Modifier.testTag("voice_chat_button")
                    ) {
                        Icon(
                            Icons.Outlined.HeadsetMic,
                            contentDescription = "Talk to ATLAS",
                            tint = if (isListening) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                        )
                    }

                    Spacer(Modifier.weight(1f))

                    if (isGenerating) {
                        FilledTonalIconButton(
                            onClick = { viewModel.stopGeneration() },
                            modifier = Modifier.testTag("stop_generation_button")
                        ) {
                            Icon(Icons.Rounded.Stop, contentDescription = "Stop generation", tint = MaterialTheme.colorScheme.error)
                        }
                    } else {
                        FilledIconButton(
                            onClick = {
                                val toSend = input
                                input = ""
                                viewModel.sendMessage(toSend)
                            },
                            enabled = input.isNotBlank(),
                            modifier = Modifier.testTag("send_message_button")
                        ) {
                            Icon(Icons.AutoMirrored.Rounded.Send, contentDescription = "Send message")
                        }
                    }
                }
            }
        }
    }

    editingMessage?.let { msg ->
        AlertDialog(
            onDismissRequest = { editingMessage = null },
            title = { Text("Edit Message") },
            text = {
                OutlinedTextField(
                    value = editText,
                    onValueChange = { editText = it },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 3
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.editMessage(msg.id, editText)
                    editingMessage = null
                }) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { editingMessage = null }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun ChatMessageBubble(
    message: ChatMessage,
    onCopy: () -> Unit,
    onSpeak: () -> Unit,
    onEdit: (() -> Unit)?,
    onRegenerate: (() -> Unit)?
) {
    val isUser = message.role == "user"
    val isSystem = message.role == "system"
    var showPlan by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = if (isUser) Alignment.End else Alignment.Start
    ) {
        Surface(
            color = when {
                isUser -> MaterialTheme.colorScheme.primaryContainer
                isSystem -> MaterialTheme.colorScheme.errorContainer
                else -> MaterialTheme.colorScheme.surfaceContainerHigh
            },
            shape = RoundedCornerShape(
                topStart = 16.dp,
                topEnd = 16.dp,
                bottomStart = if (isUser) 16.dp else 4.dp,
                bottomEnd = if (isUser) 4.dp else 16.dp
            ),
            border = BorderStroke(
                1.dp,
                if (isUser) MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)
                else MaterialTheme.colorScheme.outline.copy(alpha = 0.6f)
            ),
            modifier = Modifier.widthIn(max = 340.dp)
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                if (!isUser) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 6.dp)) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(if (isSystem) MaterialTheme.colorScheme.error else AtlasOperational)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            "${message.agentUsed} • ${message.modelUsed}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                if (message.attachmentSummary.isNotBlank()) {
                    Text(
                        "[${message.attachmentSummary}]",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(bottom = 4.dp)
                    )
                }
                Text(
                    text = message.content,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )

                if (message.planSummary.isNotBlank()) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = if (showPlan) "Hide Execution Trace ▲" else "Execution Trace & Verification ▼",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable { showPlan = !showPlan }
                            .padding(vertical = 4.dp)
                    )
                    AnimatedVisibility(visible = showPlan) {
                        Text(
                            text = "${message.planSummary}\nStatus: ${message.verificationStatus}",
                            fontFamily = AtlasMonoFont,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 4.dp)
                                .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(8.dp))
                                .padding(8.dp)
                        )
                    }
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onCopy) {
                Icon(Icons.Outlined.ContentCopy, contentDescription = "Copy message", modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (!isUser && !isSystem) {
                IconButton(onClick = onSpeak) {
                    Icon(Icons.Outlined.VolumeUp, contentDescription = "Read aloud", modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (onEdit != null) {
                IconButton(onClick = onEdit) {
                    Icon(Icons.Outlined.Edit, contentDescription = "Edit message", modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (onRegenerate != null) {
                IconButton(onClick = onRegenerate) {
                    Icon(Icons.Rounded.Refresh, contentDescription = "Regenerate", modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun StreamingBubble(status: String, text: String) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)),
        modifier = Modifier.fillMaxWidth(0.92f)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(8.dp))
                Text(status, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
            }
            if (text.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
            }
        }
    }
}
