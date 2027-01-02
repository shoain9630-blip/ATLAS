package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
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
    val history by viewModel.terminalHistory.collectAsStateWithLifecycle()
    val currentDir by viewModel.terminalDir.collectAsStateWithLifecycle()
    val requireApproval by viewModel.requireTerminalApproval.collectAsStateWithLifecycle()
    var command by remember { mutableStateOf("") }
    var pendingApprovalCmd by remember { mutableStateOf<String?>(null) }
    val dirLabel = remember(currentDir) { viewModel.terminalEngine.relativeLabel(currentDir) }

    Column(
        modifier = Modifier.fillMaxSize().imePadding().navigationBarsPadding().padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Column {
            Text("Built-in Terminal", style = MaterialTheme.typography.titleLarge)
            Text("Sandboxed workspace • $dirLabel • ${history.size} entries", style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
                        if (entry.command.isNotBlank()) Text(
                            text = "${entry.workingDir} $ ${entry.command}",
                            fontFamily = AtlasMonoFont,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                        if (entry.output.isNotBlank()) Text(
                            text = entry.output,
                            fontFamily = AtlasMonoFont,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (entry.isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("help", "ls", "status", "agents", "models", "clear").forEach { quick ->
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
            ) { Icon(Icons.Rounded.PlayArrow, contentDescription = "Execute command") }
        }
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
