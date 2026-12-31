package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.core.model.AtlasDestination
import com.example.ui.AtlasViewModel
import com.example.ui.theme.AtlasMonoFont

@Composable
fun TerminalSessionsScreen(viewModel: AtlasViewModel) {
    BackHandler { viewModel.navigateTo(AtlasDestination.HOME) }
    val sessions by viewModel.terminalSessions.collectAsStateWithLifecycle()
    val activeId by viewModel.activeTerminalSessionId.collectAsStateWithLifecycle()
    val history by viewModel.terminalHistory.collectAsStateWithLifecycle()
    val currentDir by viewModel.terminalDir.collectAsStateWithLifecycle()
    val requireApproval by viewModel.requireTerminalApproval.collectAsStateWithLifecycle()
    var command by remember { mutableStateOf("") }
    var pendingApprovalCmd by remember { mutableStateOf<String?>(null) }
    var menuSessionId by remember { mutableStateOf<String?>(null) }
    var renameSessionId by remember { mutableStateOf<String?>(null) }
    var renameValue by remember { mutableStateOf("") }
    val dirLabel = remember(currentDir) { viewModel.terminalEngine.relativeLabel(currentDir) }
    val activeName = sessions.firstOrNull { it.id == activeId }?.name ?: "Terminal"

    Column(
        modifier = Modifier.fillMaxSize().imePadding().navigationBarsPadding().padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Built-in Terminal", style = MaterialTheme.typography.titleLarge)
                Text("${sessions.size} sessions • ${activeName} • ${dirLabel}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            FilledIconButton(onClick = { viewModel.createTerminalSession() }, modifier = Modifier.testTag("terminal_new_session")) {
                Icon(Icons.Rounded.Add, contentDescription = "Create terminal session")
            }
        }

        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp), contentPadding = PaddingValues(vertical = 2.dp)) {
            items(sessions, key = { it.id }) { session ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    FilterChip(
                        selected = session.id == activeId,
                        onClick = { viewModel.selectTerminalSession(session.id) },
                        label = { Text(session.name, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    )
                    Box {
                        IconButton(onClick = { menuSessionId = session.id }, modifier = Modifier.size(36.dp)) {
                            Icon(Icons.Rounded.MoreVert, contentDescription = "Session actions")
                        }
                        DropdownMenu(
                            expanded = menuSessionId == session.id,
                            onDismissRequest = { menuSessionId = null }
                        ) {
                            DropdownMenuItem(
                                text = { Text("Rename") },
                                onClick = {
                                    renameValue = session.name
                                    renameSessionId = session.id
                                    menuSessionId = null
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Close session") },
                                enabled = sessions.size > 1,
                                onClick = {
                                    viewModel.closeTerminalSession(session.id)
                                    menuSessionId = null
                                }
                            )
                        }
                    }
                }
            }
        }

        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerLowest,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.weight(1f).fillMaxWidth()
        ) {
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(history, key = { it.id }) { entry ->
                    Column {
                        if (entry.command.isNotBlank()) {
                            Text(
                                text = "${entry.workingDir} $ ${entry.command}",
                                fontFamily = AtlasMonoFont,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        if (entry.output.isNotBlank()) {
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = entry.output,
                                fontFamily = AtlasMonoFont,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (entry.isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            }
        }

        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            listOf("help", "ls", "status", "agents", "models", "cat README.md", "clear").forEach { quick ->
                AssistChip(onClick = { viewModel.runTerminalCommand(quick) }, label = { Text(quick, fontFamily = AtlasMonoFont) })
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = command,
                onValueChange = { command = it },
                placeholder = { Text("$dirLabel $ command...") },
                singleLine = true,
                textStyle = LocalTextStyle.current.copy(fontFamily = AtlasMonoFont),
                modifier = Modifier.weight(1f).testTag("terminal_input_field")
            )
            FilledIconButton(
                onClick = {
                    val toRun = command.trim()
                    command = ""
                    if (requireApproval && viewModel.terminalEngine.isDestructiveCommand(toRun)) pendingApprovalCmd = toRun
                    else viewModel.runTerminalCommand(toRun)
                },
                enabled = command.isNotBlank(),
                modifier = Modifier.testTag("terminal_run_button")
            ) {
                Icon(Icons.Rounded.PlayArrow, contentDescription = "Execute command")
            }
        }
    }

    renameSessionId?.let { sessionId ->
        AlertDialog(
            onDismissRequest = { renameSessionId = null },
            title = { Text("Rename terminal session") },
            text = {
                OutlinedTextField(
                    value = renameValue,
                    onValueChange = { renameValue = it.take(32) },
                    label = { Text("Session name") },
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.renameTerminalSession(sessionId, renameValue)
                    renameSessionId = null
                }, enabled = renameValue.isNotBlank()) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { renameSessionId = null }) { Text("Cancel") } }
        )
    }

    pendingApprovalCmd?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingApprovalCmd = null },
            title = { Text("Terminal approval required") },
            text = { Text("Allow this destructive workspace command?\n\n$target") },
            confirmButton = {
                TextButton(onClick = { viewModel.runTerminalCommand(target); pendingApprovalCmd = null }) { Text("Approve") }
            },
            dismissButton = { TextButton(onClick = { pendingApprovalCmd = null }) { Text("Deny") } }
        )
    }
}
