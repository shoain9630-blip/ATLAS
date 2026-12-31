package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.core.model.AtlasDestination
import com.example.core.security.GuardianVault
import com.example.core.tools.AutoDevEngine
import com.example.core.tools.AutoDevFinding
import com.example.core.tools.AutoDevSeverity
import com.example.core.tools.GitHubFileCommitter
import com.example.ui.AtlasViewModel
import com.example.ui.components.AtlasCard
import com.example.ui.theme.AtlasMonoFont
import kotlinx.coroutines.launch

@Composable
fun AutoDevStudioScreen(viewModel: AtlasViewModel) {
    var showProjects by remember { mutableStateOf(false) }
    BackHandler(enabled = !showProjects) { viewModel.navigateTo(AtlasDestination.HOME) }
    if (showProjects) {
        ProjectsFilesScreen(viewModel, showFilesTabFirst = false)
        return
    }
    val scope = rememberCoroutineScope()
    var projectName by remember { mutableStateOf("New ATLAS Project") }
    var projectDescription by remember { mutableStateOf("") }
    var projectType by remember { mutableStateOf("ANDROID") }
    var action by remember { mutableStateOf("GENERATE") }
    var language by remember { mutableStateOf("Kotlin") }
    var fileName by remember { mutableStateOf("Feature.kt") }
    var request by remember { mutableStateOf("") }
    var source by remember { mutableStateOf("") }
    var repoName by remember { mutableStateOf("shoain9630-blip/ATLAS") }
    var findings by remember { mutableStateOf<List<AutoDevFinding>>(emptyList()) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        AtlasCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.Code, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text("AutoDev Studio", style = MaterialTheme.typography.titleLarge)
                    Text("AI-assisted software engineering workspace", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Spacer(Modifier.height(8.dp))
            Text("QUEEN handles generation, debugging, architecture analysis and deep reviews through central chat. This workspace adds local source checks, project starters and GitHub pull requests.", style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { showProjects = true }) { Text("Projects & Files") }
                OutlinedButton(onClick = { viewModel.navigateTo(AtlasDestination.GITHUB) }) { Text("GitHub") }
                OutlinedButton(onClick = { viewModel.navigateTo(AtlasDestination.TERMINAL) }) { Text("Terminal") }
            }
        }
        AtlasCard {
            Text("Engineering task", style = MaterialTheme.typography.titleMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                listOf("GENERATE", "DEBUG", "REVIEW", "ARCHITECTURE").forEach { mode ->
                    FilterChip(selected = action == mode, onClick = { action = mode }, label = { Text(mode.lowercase().replaceFirstChar { it.uppercase() }) })
                }
            }
            OutlinedTextField(value = language, onValueChange = { language = it }, label = { Text("Language / stack") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(value = request, onValueChange = { request = it }, label = { Text("Feature, bug, build error or architecture question") }, minLines = 3, modifier = Modifier.fillMaxWidth())
            Button(onClick = {
                viewModel.sendMessage(AutoDevEngine.generationPrompt(action, language, request, source))
                viewModel.navigateTo(AtlasDestination.HOME)
            }, enabled = request.isNotBlank(), modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Icon(Icons.Outlined.AutoAwesome, contentDescription = null); Spacer(Modifier.width(8.dp)); Text("Run with QUEEN in Central Chat")
            }
            Text("QUEEN's answer appears in the central conversation. Paste the reviewed output into the editor below before saving or committing.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        AtlasCard {
            Text("Source editor", style = MaterialTheme.typography.titleMedium)
            OutlinedTextField(value = fileName, onValueChange = { fileName = it }, label = { Text("File name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(value = source, onValueChange = { source = it; findings = emptyList() }, label = { Text("Paste or edit source code") }, minLines = 10, modifier = Modifier.fillMaxWidth(), textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = AtlasMonoFont))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { findings = AutoDevEngine.review(source, language) }, enabled = source.isNotBlank()) {
                    Icon(Icons.Outlined.Search, contentDescription = null); Spacer(Modifier.width(5.dp)); Text("Review code")
                }
                OutlinedButton(onClick = {
                    val safeName = fileName.substringAfterLast('/').ifBlank { "GeneratedCode.txt" }
                    viewModel.saveWorkspaceFile("autodev/" + safeName, source)
                }, enabled = source.isNotBlank()) { Text("Save to workspace") }
            }
            if (findings.isNotEmpty()) {
                HorizontalDivider()
                Text("Static review • " + findings.size + " finding(s)", style = MaterialTheme.typography.titleSmall)
                findings.forEach { finding ->
                    val color = when (finding.severity) {
                        AutoDevSeverity.ERROR -> MaterialTheme.colorScheme.error
                        AutoDevSeverity.WARNING -> MaterialTheme.colorScheme.tertiary
                        AutoDevSeverity.INFO -> MaterialTheme.colorScheme.primary
                    }
                    Column(Modifier.padding(vertical = 5.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(finding.severity.name, color = color, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.width(8.dp))
                            Text(finding.ruleId + " • line " + finding.line, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Text(finding.title, style = MaterialTheme.typography.titleSmall)
                        Text(finding.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
                Text("Heuristic findings only; run compiler, tests and security checks before merging.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        AtlasCard {
            Text("GitHub • Commit & open pull request", style = MaterialTheme.typography.titleMedium)
            OutlinedTextField(value = repoName, onValueChange = { repoName = it }, label = { Text("Repository owner/name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Button(onClick = {
                val token = viewModel.vault.getSecret(GuardianVault.KEY_GITHUB_TOKEN)
                if (token.isNullOrBlank()) {
                    viewModel.showBanner("Connect the app's GitHub token in the GitHub screen first.")
                } else {
                    scope.launch {
                        viewModel.showBanner("Creating branch, commit and pull request…")
                        GitHubFileCommitter().commitFileAndOpenPullRequest(
                            token = token, fullName = repoName, path = fileName, content = source,
                            commitMessage = "feat(autodev): update " + fileName,
                            pullRequestTitle = "AutoDev: " + fileName
                        ).onSuccess { viewModel.showBanner("Pull request created: " + it) }
                            .onFailure { viewModel.showBanner(it.localizedMessage ?: "GitHub operation failed.") }
                    }
                }
            }, enabled = source.isNotBlank() && repoName.contains('/'), modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Icon(Icons.Outlined.Merge, contentDescription = null); Spacer(Modifier.width(8.dp)); Text("Create feature branch & PR")
            }
            Text("Creates a new branch and pull request; it does not merge into main. The app's GitHub token needs repository contents and pull-request permissions.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        AtlasCard {
            Text("Create a starter project", style = MaterialTheme.typography.titleMedium)
            OutlinedTextField(value = projectName, onValueChange = { projectName = it }, label = { Text("Project name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(value = projectDescription, onValueChange = { projectDescription = it }, label = { Text("Purpose / requirements") }, minLines = 2, modifier = Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                listOf("ANDROID", "WEBSITE", "GAME", "KOTLIN").forEach { kind ->
                    FilterChip(selected = projectType == kind, onClick = { projectType = kind }, label = { Text(kind) })
                }
            }
            Button(onClick = {
                val slug = AutoDevEngine.safeSlug(projectName)
                viewModel.createProject(projectName, projectDescription, projectType, "")
                AutoDevEngine.starterFiles(projectName, projectType).forEach { (path, text) ->
                    viewModel.saveWorkspaceFile("projects/" + slug + "/" + path, text)
                }
            }, enabled = projectName.isNotBlank(), modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Icon(Icons.Outlined.CreateNewFolder, contentDescription = null); Spacer(Modifier.width(8.dp)); Text("Create project & starter files")
            }
            Text("Starter files are saved under /workspace/projects. Android starters are feature-module seeds, not standalone APK projects.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
