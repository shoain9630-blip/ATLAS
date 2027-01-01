package com.example.ui.screens

import android.annotation.SuppressLint
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.core.model.AtlasDestination
import com.example.core.model.IntegrationStatus
import com.example.core.tools.BrowserIntelligence
import com.example.ui.AtlasViewModel
import com.example.ui.components.AtlasCard
import com.example.ui.components.FloatingExportActionBar
import com.example.ui.components.StatusPill
import com.example.ui.theme.AtlasMonoFont

@Composable
fun GitHubIntegrationScreen(viewModel: AtlasViewModel) {
    BackHandler { viewModel.navigateTo(AtlasDestination.HOME) }
    val gh by viewModel.gitHubState.collectAsStateWithLifecycle()
    var tokenInput by remember { mutableStateOf("") }
    var showCreateRepo by remember { mutableStateOf(false) }
    var issueRepo by remember { mutableStateOf<String?>(null) }

    Column(modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        AtlasCard(modifier = Modifier.padding(vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("GitHub Connection", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                StatusPill(gh.status)
            }
            gh.account?.let { acc ->
                Spacer(Modifier.height(4.dp))
                Text("@${acc.login} • ${acc.publicRepos} public repos", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            }
            gh.message?.let { msg ->
                Spacer(Modifier.height(4.dp))
                Text(msg, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = tokenInput,
                onValueChange = { tokenInput = it },
                label = { Text("Personal Access Token (stored in Keystore)") },
                visualTransformation = PasswordVisualTransformation(),
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("github_token_input")
            )
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = {
                        viewModel.saveGitHubTokenAndVerify(tokenInput)
                        tokenInput = ""
                    },
                    enabled = tokenInput.isNotBlank() && !gh.isLoading,
                    modifier = Modifier.heightIn(min = 48.dp)
                ) { Text("Verify & Connect") }
                if (gh.status == IntegrationStatus.CONNECTED) {
                    OutlinedButton(onClick = { viewModel.refreshGitHub() }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Refresh") }
                    OutlinedButton(onClick = { viewModel.disconnectGitHub() }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Disconnect") }
                }
            }
        }

        if (gh.status == IntegrationStatus.CONNECTED) {
            Button(onClick = { showCreateRepo = true }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Create Repository")
            }
            Spacer(Modifier.height(8.dp))
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
                items(gh.repos, key = { it.fullName }) { repo ->
                    AtlasCard(contentPadding = 12.dp) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(repo.fullName, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                            Text(if (repo.privateRepo) "PRIVATE" else "PUBLIC", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                        }
                        if (repo.description.isNotBlank()) {
                            Text(repo.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Spacer(Modifier.height(6.dp))
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("${repo.language} • ${repo.defaultBranch} • ${repo.openIssues} issues", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                            TextButton(onClick = { issueRepo = repo.fullName }) { Text("New Issue") }
                        }
                    }
                }
            }
        }
    }

    if (showCreateRepo) {
        var rName by remember { mutableStateOf("") }
        var rDesc by remember { mutableStateOf("") }
        var rPriv by remember { mutableStateOf(true) }
        AlertDialog(
            onDismissRequest = { showCreateRepo = false },
            title = { Text("Create GitHub Repository") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = rName, onValueChange = { rName = it }, label = { Text("Name") }, singleLine = true)
                    OutlinedTextField(value = rDesc, onValueChange = { rDesc = it }, label = { Text("Description") }, singleLine = true)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = rPriv, onCheckedChange = { rPriv = it })
                        Text("Private repository")
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (rName.isNotBlank()) { viewModel.createGitHubRepo(rName, rDesc, rPriv); showCreateRepo = false }
                }) { Text("Create") }
            },
            dismissButton = { TextButton(onClick = { showCreateRepo = false }) { Text("Cancel") } }
        )
    }

    issueRepo?.let { fullName ->
        var title by remember { mutableStateOf("") }
        var body by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { issueRepo = null },
            title = { Text("New Issue on $fullName", style = MaterialTheme.typography.titleSmall) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("Title") }, singleLine = true)
                    OutlinedTextField(value = body, onValueChange = { body = it }, label = { Text("Body") }, minLines = 3)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (title.isNotBlank()) { viewModel.createGitHubIssue(fullName, title, body); issueRepo = null }
                }) { Text("Submit") }
            },
            dismissButton = { TextButton(onClick = { issueRepo = null }) { Text("Cancel") } }
        )
    }
}

@Composable
fun AtlasTerminalScreen(viewModel: AtlasViewModel) {
    BackHandler { viewModel.navigateTo(AtlasDestination.HOME) }
    val history by viewModel.terminalHistory.collectAsStateWithLifecycle()
    val currentDir by viewModel.terminalDir.collectAsStateWithLifecycle()
    val requireApproval by viewModel.requireTerminalApproval.collectAsStateWithLifecycle()
    var cmd by remember { mutableStateOf("") }
    var pendingApprovalCmd by remember { mutableStateOf<String?>(null) }

    val dirLabel = remember(currentDir) { viewModel.terminalEngine.relativeLabel(currentDir) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .imePadding()
            .navigationBarsPadding()
            .padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerLowest,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.weight(1f).fillMaxWidth()
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 84.dp),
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
                FloatingExportActionBar(
                    label = "Terminal Session",
                    entryCount = history.size,
                    onExport = { fmt, encrypted, redact ->
                        viewModel.exportTerminalTranscript(fmt, encrypted, redact)
                    },
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(horizontal = 8.dp, vertical = 8.dp)
                )
            }
        }

        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            listOf("help", "ls", "status", "agents", "models", "cat README.md", "clear").forEach { quick ->
                AssistChip(onClick = { viewModel.runTerminalCommand(quick) }, label = { Text(quick, fontFamily = AtlasMonoFont) })
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = cmd,
                onValueChange = { cmd = it },
                placeholder = { Text("$dirLabel $ command...") },
                singleLine = true,
                textStyle = LocalTextStyle.current.copy(fontFamily = AtlasMonoFont),
                modifier = Modifier.weight(1f).testTag("terminal_input_field")
            )
            FilledIconButton(
                onClick = {
                    val toRun = cmd.trim()
                    cmd = ""
                    if (requireApproval && viewModel.terminalEngine.isDestructiveCommand(toRun)) {
                        pendingApprovalCmd = toRun
                    } else {
                        viewModel.runTerminalCommand(toRun)
                    }
                },
                enabled = cmd.isNotBlank(),
                modifier = Modifier.testTag("terminal_run_button")
            ) {
                Icon(Icons.Rounded.PlayArrow, contentDescription = "Execute command")
            }
        }
    }

    pendingApprovalCmd?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingApprovalCmd = null },
            title = { Text("Terminal Approval Required") },
            text = { Text("Allow destructive sandbox command?\n\n$target") },
            confirmButton = {
                TextButton(onClick = { viewModel.runTerminalCommand(target); pendingApprovalCmd = null }) { Text("Approve") }
            },
            dismissButton = { TextButton(onClick = { pendingApprovalCmd = null }) { Text("Deny") } }
        )
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun AtlasBrowserScreen(viewModel: AtlasViewModel) {
    BackHandler { viewModel.navigateTo(AtlasDestination.HOME) }
    val logs by viewModel.browserLogs.collectAsStateWithLifecycle()
    var urlInput by remember { mutableStateOf("https://developer.android.com") }
    var currentUrl by remember { mutableStateOf("https://developer.android.com") }
    var showLogs by remember { mutableStateOf(false) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            IconButton(onClick = { webViewRef?.goBack() }) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
            }
            OutlinedTextField(
                value = urlInput,
                onValueChange = { urlInput = it },
                singleLine = true,
                placeholder = { Text("HTTPS URL or search") },
                modifier = Modifier.weight(1f).testTag("browser_url_input")
            )
            IconButton(onClick = {
                BrowserIntelligence.normalizeAndValidateUrl(urlInput)
                    .onSuccess { safe ->
                        currentUrl = safe
                        webViewRef?.loadUrl(safe)
                        viewModel.logBrowserEvent("NAVIGATE", safe, "User navigation")
                    }
                    .onFailure { viewModel.showBanner(it.localizedMessage ?: "Blocked unsafe URL.") }
            }) {
                Icon(Icons.AutoMirrored.Rounded.ArrowForward, contentDescription = "Go")
            }
            IconButton(onClick = {
                webViewRef?.evaluateJavascript("(function(){return document.body ? document.body.innerText.slice(0,8000) : '';})()") { raw ->
                    val decoded = BrowserIntelligence.decodeJsString(raw)
                    if (decoded.isNotBlank()) viewModel.summarizePageInChat(currentUrl, decoded)
                    else viewModel.showBanner("No readable text extracted from page.")
                }
            }) {
                Icon(Icons.Outlined.AutoAwesome, contentDescription = "Summarize page with QUEEN", tint = MaterialTheme.colorScheme.primary)
            }
            IconButton(onClick = { showLogs = !showLogs }) {
                Icon(Icons.Outlined.History, contentDescription = "Toggle activity log")
            }
        }

        if (showLogs) {
            LazyColumn(
                modifier = Modifier.fillMaxWidth().height(150.dp).background(MaterialTheme.colorScheme.surfaceContainer).padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                items(logs) { log ->
                    Text("[${log.action}] ${log.url} — ${log.detail}", fontFamily = AtlasMonoFont, style = MaterialTheme.typography.labelSmall)
                }
            }
        }

        AndroidView(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            factory = { ctx ->
                WebView(ctx).apply {
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                            val next = request?.url?.toString().orEmpty()
                            return BrowserIntelligence.normalizeAndValidateUrl(next).isFailure
                        }
                        override fun onPageFinished(view: WebView?, url: String?) {
                            if (!url.isNullOrBlank()) {
                                currentUrl = url
                                urlInput = url
                                viewModel.logBrowserEvent("LOADED", url, "Page ready")
                            }
                        }
                    }
                    loadUrl(currentUrl)
                    webViewRef = this
                }
            }
        )
    }
}
