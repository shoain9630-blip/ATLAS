package com.example.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.core.ai.EngineerPhase
import com.example.core.model.AtlasDestination
import com.example.core.tools.GitProviderType
import com.example.ui.AtlasViewModel
import com.example.ui.components.AtlasCard
import com.example.ui.components.EmptyStatePanel
import com.example.ui.theme.*

@Composable
fun RepoEngineeringScreen(viewModel: AtlasViewModel, initialTab: Int = 0) {
    BackHandler { viewModel.navigateTo(AtlasDestination.HOME) }
    val context = LocalContext.current
    val repoState by viewModel.universalRepoState.collectAsStateWithLifecycle()
    val engineerState by viewModel.repoEngineerState.collectAsStateWithLifecycle()
    val workflowRuns by viewModel.workflowRuns.collectAsStateWithLifecycle()

    var activeTab by remember(initialTab) { mutableIntStateOf(initialTab) }
    var selectedProvider by remember { mutableStateOf(GitProviderType.GITHUB) }
    var baseUrlInput by remember(selectedProvider) { mutableStateOf(selectedProvider.defaultBaseUrl) }
    var tokenInput by remember { mutableStateOf("") }

    // Autonomous engineer form state
    var targetRepo by remember { mutableStateOf("") }
    var baseBranch by remember { mutableStateOf("main") }
    var featureBranch by remember { mutableStateOf("feature/chat-task-progress") }
    var targetFilePath by remember { mutableStateOf("") }
    var goalInput by remember { mutableStateOf("") }

    Column(modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        PrimaryTabRow(selectedTabIndex = activeTab) {
            Tab(
                selected = activeTab == 0,
                onClick = { activeTab = 0 },
                text = { Text("Repos (${repoState.repos.size})") },
                modifier = Modifier.testTag("repo_tab_connector")
            )
            Tab(
                selected = activeTab == 1,
                onClick = { activeTab = 1 },
                text = { Text("Auto Engineer") },
                modifier = Modifier.testTag("repo_tab_engineer")
            )
        }
        Spacer(Modifier.height(10.dp))

        when (activeTab) {
            0 -> {
                Column(modifier = Modifier.fillMaxSize()) {
                    AtlasCard(contentPadding = 12.dp) {
                        Text("Universal Repository Connector", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Connect GitHub, GitLab, Bitbucket, or custom Git servers (Gitea/Enterprise). Tokens stay encrypted in Guardian Vault.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(8.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            GitProviderType.entries.forEach { pt ->
                                FilterChip(
                                    selected = selectedProvider == pt,
                                    onClick = { selectedProvider = pt },
                                    label = { Text(pt.label) },
                                    modifier = Modifier.heightIn(min = 48.dp)
                                )
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        OutlinedTextField(
                            value = baseUrlInput,
                            onValueChange = { baseUrlInput = it },
                            label = { Text("API Base URL (HTTPS)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(Modifier.height(6.dp))
                        OutlinedTextField(
                            value = tokenInput,
                            onValueChange = { tokenInput = it },
                            label = { Text("${selectedProvider.label} Personal Access Token") },
                            visualTransformation = PasswordVisualTransformation(),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth().testTag("universal_repo_token_input")
                        )
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = {
                                    viewModel.connectUniversalRepoProvider(selectedProvider, baseUrlInput, tokenInput)
                                    tokenInput = ""
                                },
                                enabled = tokenInput.isNotBlank() && !repoState.isLoading,
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("universal_repo_connect_btn")
                            ) {
                                Text(if (repoState.isLoading) "Connecting..." else "Verify & Connect")
                            }
                            if (repoState.activeConnection != null) {
                                OutlinedButton(
                                    onClick = { viewModel.disconnectUniversalRepoProvider() },
                                    modifier = Modifier.heightIn(min = 48.dp)
                                ) { Text("Disconnect") }
                            }
                        }
                        repoState.statusMessage?.let { msg ->
                            Spacer(Modifier.height(6.dp))
                            Text(msg, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    if (repoState.repos.isEmpty()) {
                        EmptyStatePanel(
                            icon = Icons.Outlined.Code,
                            title = "No repositories loaded",
                            subtitle = "Verify a GitHub, GitLab, Bitbucket, or Custom Git token above to browse repos and launch Autonomous Engineer."
                        )
                    } else {
                        LazyColumn(
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            contentPadding = PaddingValues(bottom = 24.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            items(repoState.repos, key = { "${it.provider.name}_${it.fullName}" }) { repo ->
                                AtlasCard(contentPadding = 12.dp) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(repo.fullName, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                                        Text(
                                            "${repo.provider.label} • ${if (repo.privateRepo) "PRIV" else "PUB"}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                    if (repo.description.isNotBlank()) {
                                        Text(repo.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    Spacer(Modifier.height(6.dp))
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Text("branch: ${repo.defaultBranch}", style = MaterialTheme.typography.labelSmall.copy(fontFamily = AtlasMonoFont), modifier = Modifier.weight(1f))
                                        FilledTonalButton(
                                            onClick = {
                                                targetRepo = repo.fullName
                                                baseBranch = repo.defaultBranch
                                                activeTab = 1
                                                viewModel.browseRepoFiles(repo.fullName, repo.defaultBranch, "")
                                            },
                                            modifier = Modifier.heightIn(min = 48.dp)
                                        ) { Text("Inspect & Fix") }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            1 -> {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    AtlasCard(contentPadding = 12.dp) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Autonomous Repo Engineer", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                            Text(engineerState.phase.label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                        }
                        Text(
                            "Inspects target file, drafts bug fix + unit test via Gemini, requires approval, commits ONLY to a feature branch, and opens a PR/MR (never merges main).",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = targetRepo,
                            onValueChange = { targetRepo = it },
                            label = { Text("Repository (owner/repo)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = baseBranch,
                                onValueChange = { baseBranch = it },
                                label = { Text("Base Branch") },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                            OutlinedTextField(
                                value = featureBranch,
                                onValueChange = { featureBranch = it },
                                label = { Text("Target Feature Branch") },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        OutlinedTextField(
                            value = targetFilePath,
                            onValueChange = { targetFilePath = it },
                            label = { Text("Target File Path (e.g. src/App.kt)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth().testTag("engineer_file_path_input")
                        )
                        if (repoState.files.isNotEmpty()) {
                            Spacer(Modifier.height(4.dp))
                            Row(
                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                repoState.files.take(12).forEach { f ->
                                    SuggestionChip(
                                        onClick = {
                                            if (f.type == "dir") viewModel.browseRepoFiles(targetRepo, baseBranch, f.path)
                                            else targetFilePath = f.path
                                        },
                                        label = { Text(if (f.type == "dir") "${f.path}/" else f.path.substringAfterLast('/'), style = MaterialTheme.typography.labelSmall) },
                                        modifier = Modifier.heightIn(min = 48.dp)
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        OutlinedTextField(
                            value = goalInput,
                            onValueChange = { goalInput = it },
                            label = { Text("Bug fix / feature / test instruction") },
                            minLines = 2,
                            modifier = Modifier.fillMaxWidth().testTag("engineer_goal_input")
                        )
                        Spacer(Modifier.height(8.dp))
                        Button(
                            onClick = {
                                viewModel.runRepoEngineerInspectAndPlan(
                                    repoFullName = targetRepo,
                                    baseBranch = baseBranch,
                                    targetFilePath = targetFilePath,
                                    goal = goalInput,
                                    featureBranch = featureBranch
                                )
                            },
                            enabled = repoState.activeConnection != null &&
                                targetRepo.isNotBlank() &&
                                targetFilePath.isNotBlank() &&
                                goalInput.isNotBlank() &&
                                engineerState.phase != EngineerPhase.INSPECTING &&
                                engineerState.phase != EngineerPhase.PLANNING &&
                                engineerState.phase != EngineerPhase.EXECUTING,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("engineer_plan_button")
                        ) {
                            Icon(Icons.Rounded.AutoFixHigh, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Inspect & Draft Fix + Test")
                        }
                        Spacer(Modifier.height(6.dp))
                        OutlinedButton(
                            onClick = { viewModel.loadCiWorkflowRuns(targetRepo) },
                            enabled = repoState.activeConnection != null && targetRepo.isNotBlank(),
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("engineer_fetch_ci_button")
                        ) {
                            Icon(Icons.Outlined.PlaylistPlay, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Fetch CI Workflow Runs (Actions / GitLab)")
                        }
                    }

                    if (workflowRuns.isNotEmpty()) {
                        AtlasCard(contentPadding = 12.dp) {
                            Text("CI Workflow Runs (${workflowRuns.size})", style = MaterialTheme.typography.titleSmall)
                            Spacer(Modifier.height(6.dp))
                            workflowRuns.take(8).forEach { run ->
                                val isFailure = run.conclusion.equals("failure", ignoreCase = true) ||
                                    run.conclusion.equals("failed", ignoreCase = true)
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(run.name, style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium))
                                        Text(
                                            "${run.headBranch} • ${run.status} / ${run.conclusion.ifBlank { "pending" }}",
                                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = AtlasMonoFont),
                                            color = if (isFailure) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    if (isFailure) {
                                        SuggestionChip(
                                            onClick = {
                                                goalInput = "Analyze and fix failing CI workflow '${run.name}' on branch '${run.headBranch}' (${run.conclusion})"
                                            },
                                            label = { Text("Analyze Failure", style = MaterialTheme.typography.labelSmall) },
                                            modifier = Modifier.heightIn(min = 48.dp).testTag("analyze_ci_failure_chip")
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Approval Review Card
                    engineerState.proposal?.let { p ->
                        Surface(
                            color = AtlasDegradedBg,
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(1.dp, AtlasDegraded.copy(alpha = 0.6f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text("Review Patch Proposal", style = MaterialTheme.typography.titleSmall, color = AtlasDegraded)
                                Text("Branch: ${p.featureBranch} → PR into ${p.baseBranch} (no auto-merge)", style = MaterialTheme.typography.labelSmall.copy(fontFamily = AtlasMonoFont))
                                Text("Diagnosis: ${p.diagnosis}", style = MaterialTheme.typography.bodySmall)
                                Text("Commit: ${p.commitMessage}", style = MaterialTheme.typography.labelSmall.copy(fontFamily = AtlasMonoFont))
                                if (p.testFilePath.isNotBlank()) {
                                    Text("Unit Test: ${p.testFilePath}", style = MaterialTheme.typography.labelSmall.copy(fontFamily = AtlasMonoFont), color = MaterialTheme.colorScheme.primary)
                                }
                                Text("PR Title: ${p.prTitle}", style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold))
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(
                                        onClick = { viewModel.approveRepoEngineerPush() },
                                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("engineer_approve_pr_button")
                                    ) { Text("Approve & Push PR") }
                                    OutlinedButton(
                                        onClick = { viewModel.rejectRepoEngineerProposal() },
                                        modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                                    ) { Text("Reject") }
                                }
                            }
                        }
                    }

                    engineerState.pullRequestUrl?.let { prUrl ->
                        AtlasCard(contentPadding = 12.dp) {
                            Text("Pull Request Created", style = MaterialTheme.typography.titleSmall, color = AtlasOperational)
                            Text(prUrl, style = MaterialTheme.typography.labelSmall.copy(fontFamily = AtlasMonoFont))
                            Spacer(Modifier.height(6.dp))
                            FilledTonalButton(
                                onClick = {
                                    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(prUrl))) }
                                },
                                modifier = Modifier.heightIn(min = 48.dp)
                            ) { Text("Open PR in Browser") }
                        }
                    }

                    if (engineerState.logs.isNotEmpty()) {
                        AtlasCard(contentPadding = 12.dp) {
                            Text("Engineer Trace", style = MaterialTheme.typography.titleSmall)
                            Spacer(Modifier.height(4.dp))
                            engineerState.logs.forEach {
                                Text(it, style = MaterialTheme.typography.labelSmall.copy(fontFamily = AtlasMonoFont))
                            }
                        }
                    }
                    Spacer(Modifier.height(24.dp))
                }
            }
        }
    }
}
