package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ReceiptLong
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.core.ai.*
import com.example.core.model.AtlasDestination
import com.example.ui.AtlasViewModel
import com.example.ui.components.AtlasCard
import com.example.ui.components.EmptyStatePanel
import com.example.ui.components.FloatingExportActionBar
import com.example.ui.components.QueenCoreAvatar
import com.example.ui.theme.*
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun QueenDashboardScreen(viewModel: AtlasViewModel) {
    BackHandler { viewModel.navigateTo(AtlasDestination.HOME) }
    val tasks by viewModel.supervisorTasks.collectAsStateWithLifecycle()
    val logs by viewModel.supervisorLogs.collectAsStateWithLifecycle()
    val approvals by viewModel.pendingApprovals.collectAsStateWithLifecycle()
    val tools by viewModel.registeredTools.collectAsStateWithLifecycle()

    var goalInput by remember { mutableStateOf("") }
    var selectedTab by remember { mutableIntStateOf(0) }
    val timeFormatter = remember { SimpleDateFormat("HH:mm:ss", Locale.US) }

    val activeTaskCount = remember(tasks) {
        tasks.count {
            it.status == SupervisorTaskStatus.RUNNING ||
                it.status == SupervisorTaskStatus.RETRYING ||
                it.status == SupervisorTaskStatus.AWAITING_APPROVAL
        }
    }
    val enabledToolsCount = remember(tools) { tools.count { it.enabled } }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp)
    ) {
        // Header status & goal dispatcher
        AtlasCard(contentPadding = 14.dp, modifier = Modifier.padding(top = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                QueenCoreAvatar(size = 38.dp)
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        "QUEEN Orchestrator",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        "Multi-Agent Supervisor • Tool Discovery • Recovery",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                DashboardMetricChip("ACTIVE", activeTaskCount.toString(), Modifier.weight(1f))
                DashboardMetricChip("APPROVALS", approvals.size.toString(), Modifier.weight(1f), highlight = approvals.isNotEmpty())
                DashboardMetricChip("TOOLS", "$enabledToolsCount/${tools.size}", Modifier.weight(1f))
                DashboardMetricChip("LOGS", logs.size.toString(), Modifier.weight(1f))
            }
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = goalInput,
                onValueChange = { goalInput = it },
                placeholder = { Text("Dispatch goal (English or Hinglish)...") },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("queen_goal_input")
            )
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = {
                        if (goalInput.isNotBlank()) {
                            viewModel.dispatchSupervisorGoal(goalInput)
                            goalInput = ""
                        }
                    },
                    enabled = goalInput.isNotBlank(),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("queen_dispatch_button")
                ) {
                    Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Dispatch Supervisor")
                }
                if (tasks.any { it.status == SupervisorTaskStatus.COMPLETED || it.status == SupervisorTaskStatus.CANCELLED }) {
                    OutlinedButton(
                        onClick = { viewModel.clearCompletedSupervisorTasks() },
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) {
                        Text("Clear")
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                listOf(
                    "Run system security audit",
                    "file banao workspace check karo",
                    "github repo status dikhao",
                    "memory yaad rakho check karo"
                ).forEach { sample ->
                    SuggestionChip(
                        onClick = { goalInput = sample },
                        label = { Text(sample, style = MaterialTheme.typography.labelSmall) },
                        modifier = Modifier.heightIn(min = 48.dp)
                    )
                }
            }
        }

        // Pending Approvals Alert Queue
        if (approvals.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Text(
                "Pending Permission Approvals (${approvals.size})",
                style = MaterialTheme.typography.labelMedium,
                color = AtlasDegraded
            )
            Spacer(Modifier.height(6.dp))
            approvals.take(2).forEach { req ->
                ApprovalRequestCard(
                    request = req,
                    onApprove = { viewModel.approvePendingTool(req.id) },
                    onDeny = { viewModel.denyPendingTool(req.id) }
                )
                Spacer(Modifier.height(6.dp))
            }
        }

        Spacer(Modifier.height(8.dp))
        PrimaryTabRow(selectedTabIndex = selectedTab) {
            Tab(
                selected = selectedTab == 0,
                onClick = { selectedTab = 0 },
                text = { Text("Tasks (${tasks.size})") },
                modifier = Modifier.testTag("queen_tab_tasks")
            )
            Tab(
                selected = selectedTab == 1,
                onClick = { selectedTab = 1 },
                text = { Text("Tools (${tools.size})") },
                modifier = Modifier.testTag("queen_tab_tools")
            )
            Tab(
                selected = selectedTab == 2,
                onClick = { selectedTab = 2 },
                text = { Text("Logs (${logs.size})") },
                modifier = Modifier.testTag("queen_tab_logs")
            )
        }
        Spacer(Modifier.height(8.dp))

        when (selectedTab) {
            0 -> {
                if (tasks.isEmpty()) {
                    EmptyStatePanel(
                        icon = Icons.Outlined.Hub,
                        title = "Supervisor queue is idle",
                        subtitle = "Dispatch an English or Hinglish goal above to see multi-step planning, specialist delegation, tool discovery, and retry monitoring."
                    )
                } else {
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        contentPadding = PaddingValues(bottom = 24.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        items(tasks, key = { it.id }) { task ->
                            SupervisorTaskCard(
                                task = task,
                                onRetry = { viewModel.retrySupervisorTask(task.id) },
                                onCancel = { viewModel.cancelSupervisorTask(task.id) }
                            )
                        }
                    }
                }
            }

            1 -> {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(bottom = 24.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    items(tools, key = { it.id }) { tool ->
                        AtlasCard(contentPadding = 12.dp) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Text(tool.name, style = MaterialTheme.typography.titleSmall)
                                        RiskBadge(tool.riskLevel)
                                    }
                                    Text(
                                        "${tool.category} • id: ${tool.id}",
                                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = AtlasMonoFont),
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                                Switch(
                                    checked = tool.enabled,
                                    onCheckedChange = { viewModel.toggleToolEnabled(tool.id, it) },
                                    modifier = Modifier.testTag("tool_toggle_${tool.id}")
                                )
                            }
                            Spacer(Modifier.height(4.dp))
                            Text(
                                tool.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            2 -> {
                if (logs.isEmpty()) {
                    EmptyStatePanel(
                        icon = Icons.AutoMirrored.Outlined.ReceiptLong,
                        title = "No execution logs yet",
                        subtitle = "Every plan, tool run, approval decision, and retry attempt is recorded here."
                    )
                } else {
                    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                        LazyColumn(
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                            contentPadding = PaddingValues(bottom = 86.dp),
                            modifier = Modifier.fillMaxSize()
                        ) {
                            items(logs, key = { it.id }) { entry ->
                                val color = when (entry.level) {
                                    "ERROR" -> AtlasError
                                    "WARN" -> AtlasDegraded
                                    else -> AtlasCyanBright
                                }
                                Surface(
                                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    shape = RoundedCornerShape(10.dp),
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(modifier = Modifier.padding(10.dp)) {
                                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                            Text(
                                                timeFormatter.format(Date(entry.timestampMs)),
                                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = AtlasMonoFont),
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                            Text(
                                                "[${entry.level}] ${entry.tag}",
                                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = AtlasMonoFont, fontWeight = FontWeight.SemiBold),
                                                color = color
                                            )
                                        }
                                        Spacer(Modifier.height(2.dp))
                                        Text(
                                            entry.message,
                                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = AtlasMonoFont),
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                    }
                                }
                            }
                        }
                        FloatingExportActionBar(
                            label = "Execution Logs",
                            entryCount = logs.size,
                            onExport = { fmt, encrypted, redact ->
                                viewModel.exportExecutionLogsArchive(fmt, encrypted, redact)
                            },
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(bottom = 12.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DashboardMetricChip(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    highlight: Boolean = false
) {
    Surface(
        color = if (highlight) AtlasDegradedBg else MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, if (highlight) AtlasDegraded.copy(alpha = 0.6f) else MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(vertical = 6.dp, horizontal = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                value,
                style = MaterialTheme.typography.titleSmall.copy(fontFamily = AtlasMonoFont),
                color = if (highlight) AtlasDegraded else MaterialTheme.colorScheme.primary
            )
            Text(
                label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun RiskBadge(risk: ToolRiskLevel) {
    val (bg, fg) = if (risk == ToolRiskLevel.REQUIRES_APPROVAL) {
        AtlasDegradedBg to AtlasDegraded
    } else {
        AtlasOperationalBg to AtlasOperational
    }
    Surface(
        color = bg,
        shape = RoundedCornerShape(4.dp),
        border = BorderStroke(1.dp, fg.copy(alpha = 0.4f))
    ) {
        Text(
            risk.label,
            style = MaterialTheme.typography.labelSmall,
            color = fg,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
        )
    }
}

@Composable
private fun ApprovalRequestCard(
    request: ToolApprovalRequest,
    onApprove: () -> Unit,
    onDeny: () -> Unit
) {
    Surface(
        color = AtlasDegradedBg,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, AtlasDegraded.copy(alpha = 0.55f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.Security, contentDescription = null, tint = AtlasDegraded, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    "Approval Needed: ${request.toolName}",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
            Spacer(Modifier.height(4.dp))
            Text(
                "Requested by ${request.requestedByAgent} • ${request.toolId}",
                style = MaterialTheme.typography.labelSmall,
                color = AtlasDegraded
            )
            Spacer(Modifier.height(4.dp))
            Text(
                request.inputPreview,
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = AtlasMonoFont),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = onApprove,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("approve_tool_${request.id}")
                ) {
                    Text("Approve & Run")
                }
                OutlinedButton(
                    onClick = onDeny,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("deny_tool_${request.id}")
                ) {
                    Text("Deny")
                }
            }
        }
    }
}

@Composable
private fun SupervisorTaskCard(
    task: SupervisorTask,
    onRetry: () -> Unit,
    onCancel: () -> Unit
) {
    val (badgeBg, badgeFg) = when (task.status) {
        SupervisorTaskStatus.COMPLETED -> AtlasOperationalBg to AtlasOperational
        SupervisorTaskStatus.FAILED, SupervisorTaskStatus.CANCELLED -> AtlasErrorBg to AtlasError
        SupervisorTaskStatus.AWAITING_APPROVAL, SupervisorTaskStatus.RETRYING -> AtlasDegradedBg to AtlasDegraded
        else -> AtlasCyanSoft to AtlasCyanBright
    }

    AtlasCard(contentPadding = 14.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                task.goal,
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.weight(1f),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.width(8.dp))
            Surface(
                color = badgeBg,
                shape = RoundedCornerShape(6.dp),
                border = BorderStroke(1.dp, badgeFg.copy(alpha = 0.4f))
            ) {
                Text(
                    task.status.label,
                    style = MaterialTheme.typography.labelSmall,
                    color = badgeFg,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp)
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            "${task.intent} • ${task.primaryAgent} • ${task.languageHint}${if (task.retryCount > 0) " • retries: ${task.retryCount}" else ""}",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary
        )
        Spacer(Modifier.height(8.dp))
        LinearProgressIndicator(
            progress = { (task.progressPercent / 100f).coerceIn(0f, 1f) },
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(8.dp))
        task.steps.forEach { step ->
            val icon = when (step.status) {
                SupervisorStepStatus.COMPLETED -> Icons.Rounded.CheckCircle
                SupervisorStepStatus.FAILED -> Icons.Rounded.Error
                SupervisorStepStatus.AWAITING_APPROVAL -> Icons.Rounded.PauseCircle
                SupervisorStepStatus.RETRYING -> Icons.Rounded.Refresh
                else -> Icons.Outlined.RadioButtonUnchecked
            }
            val tint = when (step.status) {
                SupervisorStepStatus.COMPLETED -> AtlasOperational
                SupervisorStepStatus.FAILED -> AtlasError
                SupervisorStepStatus.AWAITING_APPROVAL, SupervisorStepStatus.RETRYING -> AtlasDegraded
                else -> MaterialTheme.colorScheme.onSurfaceVariant
            }
            Row(
                verticalAlignment = Alignment.Top,
                modifier = Modifier.padding(vertical = 2.dp)
            ) {
                Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(16.dp).padding(top = 2.dp))
                Spacer(Modifier.width(6.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        "${step.title} [${step.assignedAgent}]",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    if (step.output.isNotBlank()) {
                        Text(
                            step.output.replace('\n', ' ').take(140),
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = AtlasMonoFont),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (step.error.isNotBlank()) {
                        Text(
                            step.error,
                            style = MaterialTheme.typography.labelSmall,
                            color = AtlasError,
                            maxLines = 2
                        )
                    }
                }
            }
        }
        if (task.summary.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            Text(task.summary, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (task.status == SupervisorTaskStatus.FAILED || task.status == SupervisorTaskStatus.RUNNING || task.status == SupervisorTaskStatus.AWAITING_APPROVAL) {
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (task.status == SupervisorTaskStatus.FAILED) {
                    FilledTonalButton(
                        onClick = onRetry,
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) {
                        Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Retry")
                    }
                }
                if (task.status != SupervisorTaskStatus.FAILED) {
                    OutlinedButton(
                        onClick = onCancel,
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) {
                        Text("Cancel")
                    }
                }
            }
        }
    }
}
