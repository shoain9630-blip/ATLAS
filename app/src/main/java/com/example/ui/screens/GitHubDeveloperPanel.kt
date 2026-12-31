package com.example.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.core.security.GuardianVault
import com.example.core.tools.GitHubDeveloperService
import com.example.core.tools.GitHubDeviceAuthorization
import com.example.ui.AtlasViewModel
import kotlinx.coroutines.launch

@Composable
internal fun GitHubDeveloperPanel(viewModel: AtlasViewModel) {
    val scope = rememberCoroutineScope()
    val service = remember { GitHubDeveloperService() }
    val token = viewModel.vault.getSecret(GuardianVault.KEY_GITHUB_TOKEN).orEmpty()
    var owner by remember { mutableStateOf("shoain9630-blip") }
    var repo by remember { mutableStateOf("ATLAS") }
    var branch by remember { mutableStateOf("feature/atlas-autonomous-core") }
    var newBranch by remember { mutableStateOf("feature/atlas-change") }
    var prBase by remember { mutableStateOf("feature/atlas-autonomous-core") }
    var prTitle by remember { mutableStateOf("") }
    var prBody by remember { mutableStateOf("") }
    var issueTitle by remember { mutableStateOf("") }
    var issueBody by remember { mutableStateOf("") }
    var path by remember { mutableStateOf("") }
    var content by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("Choose an operation to query GitHub.") }
    var branches by remember { mutableStateOf(emptyList<com.example.core.tools.GitHubBranchInfo>()) }
    var prs by remember { mutableStateOf(emptyList<com.example.core.tools.GitHubPullRequestInfo>()) }
    var issues by remember { mutableStateOf(emptyList<com.example.core.tools.GitHubIssueInfo>()) }
    var runs by remember { mutableStateOf(emptyList<com.example.core.tools.GitHubWorkflowRunInfo>()) }
    var entries by remember { mutableStateOf(emptyList<com.example.core.tools.GitHubRepoEntry>()) }
    var loading by remember { mutableStateOf(false) }
    var showEditor by remember { mutableStateOf(false) }
    var oauthClientId by remember { mutableStateOf("") }
    var deviceAuthorization by remember { mutableStateOf<GitHubDeviceAuthorization?>(null) }

    fun runTask(task: suspend () -> Unit) {
        scope.launch {
            loading = true
            try { task() } catch (e: Exception) { status = e.localizedMessage ?: "GitHub request failed." }
            finally { loading = false }
        }
    }

    Column(
        Modifier.fillMaxWidth().padding(top = 12.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text("GitHub OAuth Device Authorization", style = MaterialTheme.typography.titleSmall)
        Text("Create a GitHub OAuth App with Device Flow enabled, then enter its public Client ID. Do not put an OAuth client secret in the Android app.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        OutlinedTextField(oauthClientId, { oauthClientId = it }, label = { Text("OAuth App Client ID") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
        OutlinedButton(enabled = !loading && oauthClientId.isNotBlank(), onClick = { runTask {
            service.requestDeviceAuthorization(oauthClientId).onSuccess { deviceAuthorization = it; status = "Open ${it.verificationUri} and enter code ${it.userCode}" }.onFailure { throw it }
        } }) { Text("Start GitHub OAuth") }
        deviceAuthorization?.let { auth ->
            Text("Verification code: ${auth.userCode}", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
            Text("Open: ${auth.verificationUri}", style = MaterialTheme.typography.bodySmall)
            OutlinedButton(enabled = !loading, onClick = { runTask {
                service.pollDeviceAuthorization(oauthClientId, auth.deviceCode, auth.intervalSeconds).onSuccess { accessToken ->
                    viewModel.vault.putSecret(GuardianVault.KEY_GITHUB_TOKEN, accessToken)
                    deviceAuthorization = null
                    viewModel.refreshGitHub()
                    status = "GitHub OAuth token received and saved in GuardianVault."
                }.onFailure { throw it }
            } }) { Text("I've authorized — finish connection") }
        }
        Divider()
        Text("Developer Workspace", style = MaterialTheme.typography.titleMedium)
        Text("Repository browsing, branch management, commits, pull requests, issues and CI status.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(owner, { owner = it }, label = { Text("Owner") }, modifier = Modifier.weight(1f), singleLine = true)
            OutlinedTextField(repo, { repo = it }, label = { Text("Repository") }, modifier = Modifier.weight(1f), singleLine = true)
        }
        OutlinedTextField(branch, { branch = it }, label = { Text("Branch / ref") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
        OutlinedTextField(path, { path = it }, label = { Text("File or folder path (blank = root)") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedButton(enabled = !loading, onClick = { runTask {
                service.listContents(token, owner, repo, path, branch).onSuccess { entries = it; status = "Loaded ${it.size} entries." }.onFailure { throw it }
            } }) { Text("Browse") }
            OutlinedButton(enabled = !loading && path.isNotBlank(), onClick = { runTask {
                service.readFile(token, owner, repo, path, branch).onSuccess { content = it; showEditor = true; status = "File loaded: $path" }.onFailure { throw it }
            } }) { Text("Read file") }
            OutlinedButton(enabled = !loading, onClick = { runTask {
                service.listBranches(token, owner, repo).onSuccess { branches = it; status = "Loaded ${it.size} branches." }.onFailure { throw it }
            } }) { Text("Branches") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedButton(enabled = !loading, onClick = { runTask {
                service.listPullRequests(token, owner, repo).onSuccess { prs = it; status = "Loaded ${it.size} pull requests." }.onFailure { throw it }
            } }) { Text("Pull requests") }
            OutlinedButton(enabled = !loading, onClick = { runTask {
                service.listIssues(token, owner, repo).onSuccess { issues = it; status = "Loaded ${it.size} issues." }.onFailure { throw it }
            } }) { Text("Issues") }
            OutlinedButton(enabled = !loading, onClick = { runTask {
                service.listWorkflowRuns(token, owner, repo).onSuccess { runs = it; status = "Loaded ${it.size} workflow runs." }.onFailure { throw it }
            } }) { Text("CI runs") }
        }
        OutlinedTextField(newBranch, { newBranch = it }, label = { Text("New branch name") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
        OutlinedButton(enabled = !loading && newBranch.isNotBlank(), onClick = { runTask {
            service.createBranch(token, owner, repo, newBranch, branch).onSuccess { branch = newBranch; status = "Created branch $it" }.onFailure { throw it }
        } }) { Text("Create branch from selected ref") }
        OutlinedTextField(prBase, { prBase = it }, label = { Text("Pull request base branch") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
        OutlinedTextField(prTitle, { prTitle = it }, label = { Text("Pull request title") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
        OutlinedTextField(prBody, { prBody = it }, label = { Text("Pull request description") }, modifier = Modifier.fillMaxWidth(), minLines = 2)
        OutlinedButton(enabled = !loading && prTitle.isNotBlank(), onClick = { runTask {
            service.createPullRequest(token, owner, repo, prTitle, prBody, branch, prBase).onSuccess { status = "Pull request created: $it"; prTitle = "" }.onFailure { throw it }
        } }) { Text("Create pull request") }
        OutlinedTextField(issueTitle, { issueTitle = it }, label = { Text("New issue title") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
        OutlinedTextField(issueBody, { issueBody = it }, label = { Text("New issue description") }, modifier = Modifier.fillMaxWidth(), minLines = 2)
        OutlinedButton(enabled = !loading && issueTitle.isNotBlank(), onClick = {
            viewModel.createGitHubIssue("$owner/$repo", issueTitle, issueBody)
            status = "Issue creation requested; verify the returned status banner."
            issueTitle = ""
        }) { Text("Create issue") }
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        Text(status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
        entries.forEach { entry ->
            TextButton(onClick = { path = entry.path; if (entry.type == "file") runTask {
                service.readFile(token, owner, repo, entry.path, branch).onSuccess { content = it; showEditor = true; status = "File loaded: ${entry.path}" }.onFailure { throw it }
            } }) { Text("${if (entry.type == "dir") "▸" else "•"} ${entry.path}") }
        }
        branches.forEach { TextButton(onClick = { branch = it.name }) { Text("${it.name} · ${it.sha.take(7)}") } }
        prs.forEach { Text("PR #${it.number} · ${it.state} · ${it.title}", style = MaterialTheme.typography.bodySmall) }
        issues.forEach { Text("Issue #${it.number} · ${it.state} · ${it.title}", style = MaterialTheme.typography.bodySmall) }
        runs.forEach { Text("${it.name} · ${it.branch} · ${it.status}/${it.conclusion}", style = MaterialTheme.typography.bodySmall) }
        if (showEditor) {
            OutlinedTextField(content, { content = it }, label = { Text("File content") }, modifier = Modifier.fillMaxWidth(), minLines = 8)
            Button(enabled = !loading && path.isNotBlank() && content.isNotEmpty(), onClick = { runTask {
                service.commitFiles(token, owner, repo, branch, "feat(github): update $path from ATLAS developer workspace", mapOf(path to content))
                    .onSuccess { status = "Committed and pushed $it"; showEditor = false }
                    .onFailure { throw it }
            } }) { Text("Commit & Push file") }
        }
    }
}
