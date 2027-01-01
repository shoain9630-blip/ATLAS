package com.example.ui.screens

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.core.ai.CouncilStatement
import com.example.core.ai.DeliberationPhase
import com.example.core.model.AtlasDestination
import com.example.ui.AtlasViewModel
import com.example.ui.components.AtlasCard
import com.example.ui.components.EmptyStatePanel
import com.example.ui.components.QueenCoreAvatar
import com.example.ui.theme.*

@Composable
fun CouncilDeliberationScreen(viewModel: AtlasViewModel) {
    BackHandler { viewModel.navigateTo(AtlasDestination.HOME) }
    val context = LocalContext.current
    val agents by viewModel.agents.collectAsStateWithLifecycle()
    val state by viewModel.councilState.collectAsStateWithLifecycle()

    val enabledAgents = remember(agents) { agents.filter { it.enabled } }
    var selectedIds by remember(enabledAgents) {
        mutableStateOf(
            enabledAgents
                .filter { it.name in listOf("Software Architect", "Security Agent", "Android Developer") }
                .map { it.id }
                .ifEmpty { enabledAgents.take(3).map { it.id } }
                .toSet()
        )
    }
    var query by remember { mutableStateOf("") }
    var includeCritique by remember { mutableStateOf(true) }

    val isRunning = state.phase == DeliberationPhase.ROUND_1_OPENING ||
        state.phase == DeliberationPhase.ROUND_2_CRITIQUE ||
        state.phase == DeliberationPhase.ROUND_3_SYNTHESIS

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp)
    ) {
        AtlasCard(contentPadding = 14.dp, modifier = Modifier.padding(top = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                QueenCoreAvatar(size = 36.dp)
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text("Council Deliberation Room", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "${state.phase.label}${if (state.activeSpeaker.isNotBlank()) " • ${state.activeSpeaker}" else ""}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                if (isRunning) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                }
            }
            Spacer(Modifier.height(8.dp))
            Text("Select 2–5 specialists to debate:", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(4.dp))
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                enabledAgents.forEach { agent ->
                    val chosen = agent.id in selectedIds
                    FilterChip(
                        selected = chosen,
                        onClick = {
                            if (!isRunning) {
                                selectedIds = if (chosen) selectedIds - agent.id
                                else if (selectedIds.size < 5) selectedIds + agent.id
                                else selectedIds
                            }
                        },
                        label = { Text(agent.name, style = MaterialTheme.typography.labelSmall) },
                        modifier = Modifier.heightIn(min = 48.dp)
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("Pose a complex architecture, security, or strategy decision...") },
                minLines = 2,
                maxLines = 4,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth().testTag("council_query_input")
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = includeCritique, onCheckedChange = { if (!isRunning) includeCritique = it })
                Text("Include Round 2 peer cross-critique", style = MaterialTheme.typography.bodySmall)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                Button(
                    onClick = {
                        val chosenAgents = enabledAgents.filter { it.id in selectedIds }
                        viewModel.startCouncilDeliberation(query, chosenAgents, includeCritique)
                    },
                    enabled = query.isNotBlank() && selectedIds.size >= 2 && !isRunning,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("council_start_button")
                ) {
                    Icon(Icons.Rounded.Forum, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Start Debate (${selectedIds.size})")
                }
                if (isRunning) {
                    OutlinedButton(
                        onClick = { viewModel.cancelCouncilDeliberation() },
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) { Text("Stop") }
                } else if (state.statements.isNotEmpty()) {
                    OutlinedButton(
                        onClick = { viewModel.resetCouncilDeliberation() },
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) { Text("Reset") }
                }
            }
        }

        Spacer(Modifier.height(10.dp))

        if (!state.errorMessage.isNullOrBlank()) {
            Surface(
                color = AtlasErrorBg,
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, AtlasError.copy(alpha = 0.5f)),
                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)
            ) {
                Text(state.errorMessage!!, style = MaterialTheme.typography.bodySmall, color = AtlasError, modifier = Modifier.padding(10.dp))
            }
        }

        if (state.statements.isEmpty() && state.verdict == null && !isRunning) {
            EmptyStatePanel(
                icon = Icons.Outlined.Groups,
                title = "Council chamber ready",
                subtitle = "Selected specialist agents present independent positions, debate trade-offs in Round 2, and QUEEN synthesizes the final verdict."
            )
        } else {
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(bottom = 24.dp),
                modifier = Modifier.weight(1f)
            ) {
                state.verdict?.let { v ->
                    item(key = "queen_verdict") {
                        Surface(
                            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                            shape = RoundedCornerShape(16.dp),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.7f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(14.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    QueenCoreAvatar(size = 28.dp)
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        "QUEEN Final Verdict • ${v.confidencePercent}% Confidence",
                                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                                Spacer(Modifier.height(6.dp))
                                Text(v.consensusSummary, style = MaterialTheme.typography.bodyMedium)
                                if (v.keyAgreements.isNotEmpty()) {
                                    Spacer(Modifier.height(8.dp))
                                    Text("Agreements", style = MaterialTheme.typography.labelSmall, color = AtlasOperational)
                                    v.keyAgreements.forEach { Text("• $it", style = MaterialTheme.typography.bodySmall) }
                                }
                                if (v.unresolvedTradeoffs.isNotEmpty()) {
                                    Spacer(Modifier.height(6.dp))
                                    Text("Trade-offs & Dissent", style = MaterialTheme.typography.labelSmall, color = AtlasDegraded)
                                    v.unresolvedTradeoffs.forEach { Text("• $it", style = MaterialTheme.typography.bodySmall) }
                                }
                                if (v.actionPlan.isNotEmpty()) {
                                    Spacer(Modifier.height(6.dp))
                                    Text("Action Plan", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                    v.actionPlan.forEachIndexed { i, step -> Text("${i + 1}. $step", style = MaterialTheme.typography.bodySmall) }
                                }
                                Spacer(Modifier.height(8.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    FilledTonalButton(
                                        onClick = { viewModel.sendCouncilVerdictToMission() },
                                        modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                                    ) { Text("Create Mission") }
                                    OutlinedButton(
                                        onClick = {
                                            val md = viewModel.exportCouncilTranscript()
                                            context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                                                type = "text/plain"
                                                putExtra(Intent.EXTRA_TEXT, md)
                                            }, "Share Council Transcript"))
                                        },
                                        modifier = Modifier.heightIn(min = 48.dp)
                                    ) { Text("Export") }
                                }
                            }
                        }
                    }
                }

                items(state.statements, key = { it.id }) { stmt ->
                    CouncilStatementCard(stmt)
                }
            }
        }
    }
}

@Composable
private fun CouncilStatementCard(stmt: CouncilStatement) {
    val badgeColor = if (stmt.round == 1) AtlasCyanBright else AtlasDegraded
    AtlasCard(contentPadding = 12.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stmt.agentName, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            Surface(
                color = badgeColor.copy(alpha = 0.14f),
                shape = RoundedCornerShape(6.dp),
                border = BorderStroke(1.dp, badgeColor.copy(alpha = 0.45f))
            ) {
                Text(
                    "R${stmt.round} • ${stmt.stance}",
                    style = MaterialTheme.typography.labelSmall,
                    color = badgeColor,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                )
            }
        }
        Text(
            "${stmt.category} • ${stmt.modelUsed}${if (stmt.fallbackUsed) " (fallback)" else ""}",
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = AtlasMonoFont),
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(6.dp))
        Text(stmt.content, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
    }
}
