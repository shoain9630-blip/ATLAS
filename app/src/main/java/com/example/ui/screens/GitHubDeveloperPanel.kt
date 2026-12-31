package com.example.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.core.security.GuardianVault
import com.example.core.tools.*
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
    var selectedIssue by remember { mutableIntStateOf(0) }
    var issueUpdateTitle by remember { mutableStateOf("") }
    var issueUpdateBody by remember { mutableStateOf("") }
    var issueUpdateState by remember { mutableStateOf("open") }
    var path by remember { mutableStateOf("") }
    var content by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("Choose an operation to query GitHub.") }
    var branches by remember { mutableStateOf(emptyList<GitHubBranchInfo>()) }
    var prs by remember { mutableStateOf(emptyList<GitHubPullRequestInfo>()) }
    var issues by remember { mutableStateOf(emptyList<GitHubIssueInfo>()) }
    var runs by remember { mutableStateOf(emptyList<GitHubWorkflowRunInfo>()) }
    var entries by remember { mutableStateOf(emptyList<GitHubRepoEntry>()) }
    var workflows by remember { mutableStateOf(emptyList<GitHubWorkflowInfo>()) }
    var workflowId by remember { mutableStateOf("") }
    var workflowRef by remember { mutableStateOf("feature/phase-8-github-developer-integration") }
    var artifacts by remember { mutableStateOf(emptyList<GitHubArtifactInfo>()) }
    var checks by remember { mutableStateOf(emptyList<GitHubCheckInfo>()) }
    var compareBase by remember { mutableStateOf("feature/atlas-autonomous-core") }
    var compareHead by remember { mutableStateOf("feature/phase-8-github-developer-integration") }
    var compareResult by remember { mutableStateOf<GitHubCompareInfo?>(null) }
    var conflictCandidates by remember { mutableStateOf<GitHubConflictCandidates?>(null) }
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
            service.requestDeviceAuthorization(oauthClientId).onSuccess {
                deviceAuthorization = it
                status = "Open ${it.verificationUri} and enter code ${it.userCode}"
            }.onFailure { throw it }
        } }) { Text("Start GitHub OAuth") }
        deviceAuthorization?.let { auth ->
            Text("Verification code: ${auth.userCode}", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
            Text("Open: ${auth.verificationUri}", style = MaterialTheme.typography.bodySmall)
            OutlinedButton(enabled = !loading, onClick = { runTask {
                service.pollDeviceAuthorization(oauthClientId, auth.deviceCode, auth.intervalSeconds).onSuccess { accessToken ->
                    viewModel.vault.putSecret(GuardianVault.KEY_GITHUB_TOKEN, accessToken).getOrThrow()
                    deviceAuthorization = null
                    viewModel.refreshGitHub()
                    status = "GitHub authorization saved securely in GuardianVault."
                }.onFailure { throw it }
            } }) { Text("I've authorized — finish connection") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(enabled = !loading && token.isNotBlank(), onClick = { runTask {
                service.validateConnection(token).onSuccess { status = "Connected as @$it" }.onFailure { throw it }
            } }) { Text("Verify connection") }
            OutlinedButton(enabled = !loading, onClick = { deviceAuthorization = null; status = "Pending device authorization cleared. Start a new code if needed." }) { Text("Clear pending code") }
        }
        Divider()
        Text("Developer Workspace", style = MaterialTheme.typography.titleMedium)
        Text("Repository browsing, file edits, branches, pull requests, issues, workflows, CI, artifacts and sync diagnostics.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(owner, { owner = it }, label = { Text("Owner") }, modifier = Modifier.weight(1f), singleLine = true)
            OutlinedTextField(repo, { repo = it }, label = { Text("Repository") }, modifier = Modifier.weight(1f), singleLine = true)
        }
        OutlinedTextField(branch, { branch = it }, label = { Text("Selected branch / ref") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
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
        OutlinedButton(enabled = !loading && issueTitle.isNotBlank(), onClick = { runTask {
            service.createIssue(token, owner, repo, issueTitle, issueBody).onSuccess {
                status = "Issue #${it.number} created: ${it.htmlUrl}"
                issueTitle = ""
                issues = issues + it
            }.onFailure { throw it }
        } }) { Text("Create issue") }
        if (selectedIssue > 0) {
            Text("Update issue #$selectedIssue", style = MaterialTheme.typography.titleSmall)
            OutlinedTextField(issueUpdateTitle, { issueUpdateTitle = it }, label = { Text("Updated issue title") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            OutlinedTextField(issueUpdateBody, { issueUpdateBody = it }, label = { Text("Updated issue description") }, modifier = Modifier.fillMaxWidth(), minLines = 2)
            OutlinedTextField(issueUpdateState, { issueUpdateState = it }, label = { Text("State: open or closed") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            OutlinedButton(enabled = !loading && issueUpdateTitle.isNotBlank(), onClick = { runTask {
                service.updateIssue(token, owner, repo, selectedIssue, issueUpdateTitle, issueUpdateBody, issueUpdateState).onSuccess {
                    status = "Issue #${it.number} updated (${it.state})."
                    issues = issues.map { old -> if (old.number == it.number) it else old }
                }.onFailure { throw it }
            } }) { Text("Save issue update") }
        }
        Divider()
        Text("GitHub Actions", style = MaterialTheme.typography.titleSmall)
        OutlinedButton(enabled = !loading, onClick = { runTask {
            service.listWorkflows(token, owner, repo).onSuccess {
                workflows = it
                if (workflowId.isBlank()) workflowId = it.firstOrNull()?.id?.toString().orEmpty()
                status = "Discovered ${it.size} workflows."
            }.onFailure { throw it }
        } }) { Text("Discover workflows") }
        workflows.forEach { workflow ->
            TextButton(onClick = { workflowId = workflow.id.toString() }) {
                Text("${workflow.name} · ${workflow.path} · ${workflow.state}")
            }
        }
        OutlinedTextField(workflowId, { workflowId = it }, label = { Text("Workflow ID or filename") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
        OutlinedTextField(workflowRef, { workflowRef = it }, label = { Text("Dispatch branch/ref") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
        OutlinedButton(enabled = !loading && workflowId.isNotBlank() && workflowRef.isNotBlank(), onClick = { runTask {
            service.dispatchWorkflow(token, owner, repo, workflowId, workflowRef).onSuccess {
                status = "Workflow dispatch accepted by GitHub. Refresh CI runs to track its result."
            }.onFailure { throw it }
        } }) { Text("Run workflow") }
        OutlinedButton(enabled = !loading && runs.isNotEmpty(), onClick = { runTask {
            service.listArtifacts(token, owner, repo, runs.first().id).onSuccess {
                artifacts = it
                status = "Loaded ${it.size} artifacts for run ${runs.first().id}."
            }.onFailure { throw it }
        } }) { Text("List artifacts for newest run") }
        OutlinedButton(enabled = !loading, onClick = { runTask {
            service.listCheckRuns(token, owner, repo, branch).onSuccess {
                checks = it
                status = "Loaded ${it.size} check runs for $branch."
            }.onFailure { throw it }
        } }) { Text("Check selected branch status") }
        artifacts.forEach { Text("Artifact ${it.id} · ${it.name} · ${it.sizeBytes} bytes · expired=${it.expired}", style = MaterialTheme.typography.bodySmall) }
        checks.forEach { Text("${it.name} · ${it.status}/${it.conclusion}", style = MaterialTheme.typography.bodySmall) }
        Divider()
        Text("Sync & Conflict Diagnostics", style = MaterialTheme.typography.titleSmall)
        OutlinedTextField(compareBase, { compareBase = it }, label = { Text("Base ref") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
        OutlinedTextField(compareHead, { compareHead = it }, label = { Text("Compare ref") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
        OutlinedButton(enabled = !loading, onClick = { runTask {
            service.compareRefs(token, owner, repo, compareBase, compareHead).onSuccess {
                compareResult = it
                status = "Compare complete: ${it.aheadBy} ahead, ${it.behindBy} behind, ${it.changedFiles.size} changed paths."
            }.onFailure { throw it }
        } }) { Text("Compare refs / sync preview") }
        compareResult?.let { result ->
            Text("Status ${result.status} · ahead ${result.aheadBy} · behind ${result.behindBy}", style = MaterialTheme.typography.bodySmall)
            result.changedFiles.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
        }
        OutlinedButton(enabled = !loading, onClick = { runTask {
            service.detectConflictCandidates(token, owner, repo, compareBase, branch, compareHead).onSuccess {
                conflictCandidates = it
                status = "Found ${it.overlappingPaths.size} overlapping changed paths. Review them; this is a candidate list, not GitHub's final merge verdict."
            }.onFailure { throw it }
        } }) { Text("Find possible merge conflicts") }
        conflictCandidates?.let { result ->
            Text("Potentially overlapping paths: ${result.overlappingPaths.size}", style = MaterialTheme.typography.bodySmall)
            result.overlappingPaths.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
        }
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        Text(status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
        entries.forEach { entry ->
            TextButton(onClick = { path = entry.path; if (entry.type == "file") runTask {
                service.readFile(token, owner, repo, entry.path, branch).onSuccess { content = it; showEditor = true; status = "File loaded: ${entry.path}" }.onFailure { throw it }
            } }) { Text("${if (entry.type == "dir") "▸" else "•"} ${entry.path}") }
        }
        branches.forEach { TextButton(onClick = { branch = it.name }) { Text("${it.name} · ${it.sha.take(7)}") } }
        prs.forEach { Text("PR #${it.number} · ${it.state} · ${it.title}", style = MaterialTheme.typography.bodySmall) }
        issues.forEach { issue ->
            TextButton(onClick = {
                selectedIssue = issue.number
                issueUpdateTitle = issue.title
                issueUpdateBody = ""
                issueUpdateState = issue.state
            }) { Text("Issue #${issue.number} · ${issue.state} · ${issue.title}") }
        }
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
