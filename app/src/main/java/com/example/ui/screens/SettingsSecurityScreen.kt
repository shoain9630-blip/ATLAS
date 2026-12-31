package com.example.ui.screens

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import com.example.core.ai.AndroidDeviceActions
import com.example.core.ai.AtlasWakeWordService
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.core.model.AtlasDestination
import com.example.core.model.DefaultCatalog
import com.example.core.security.signOutAtlas
import com.example.ui.AtlasViewModel
import com.example.ui.components.AtlasCard
import com.example.ui.components.StatusPill
import com.example.ui.theme.AtlasMonoFont
import com.google.firebase.Firebase
import com.google.firebase.auth.auth

@Composable
fun SettingsScreen(viewModel: AtlasViewModel) {
    BackHandler { viewModel.navigateTo(AtlasDestination.HOME) }
    val context = LocalContext.current
    var wakeStatus by remember { mutableStateOf("Wake phrase listener is off.") }
    var phoneNumber by remember { mutableStateOf("") }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
        val micGranted = grants[Manifest.permission.RECORD_AUDIO] == true ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (micGranted) {
            ContextCompat.startForegroundService(context, Intent(context, AtlasWakeWordService::class.java))
            wakeStatus = "Wake phrase listener started. Android displays an ongoing notification while listening."
        } else wakeStatus = "Microphone permission is required."
    }
    val themeMode by viewModel.themeMode.collectAsStateWithLifecycle()
    val autoMem by viewModel.autoMemoryExtract.collectAsStateWithLifecycle()
    val termApprove by viewModel.requireTerminalApproval.collectAsStateWithLifecycle()
    val autoTts by viewModel.autoSpeakReplies.collectAsStateWithLifecycle()

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        AtlasCard {
            Text("Appearance Theme", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("DARK", "LIGHT", "SYSTEM").forEach { mode ->
                    FilterChip(selected = themeMode == mode, onClick = { viewModel.setThemeMode(mode) }, label = { Text(mode) })
                }
            }
        }
        AtlasCard {
            Text("Intelligence & Voice", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(6.dp))
            SettingToggleRow("Auto-extract Memory", "Save durable non-secret project context.", autoMem) { viewModel.setAutoMemoryExtract(it) }
            SettingToggleRow("Auto-speak QUEEN Replies", "Use on-device Text-to-Speech.", autoTts) { viewModel.setAutoSpeakReplies(it) }
            SettingToggleRow("Terminal Destructive Approval", "Confirm before 'rm' inside /workspace.", termApprove) { viewModel.setRequireTerminalApproval(it) }
        }
        AtlasCard {
            Text("Hey ATLAS Wake Phrase", style = MaterialTheme.typography.titleMedium)
            Text("Optional, user-started microphone listener. Android displays an ongoing notification while active. When Hey ATLAS is recognized, a notification appears; tap it to open the app. Speech provider availability and offline behavior vary by device.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(8.dp))
            Text(wakeStatus, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
            Button(onClick = {
                val required = mutableListOf(Manifest.permission.RECORD_AUDIO)
                if (Build.VERSION.SDK_INT >= 33) required += Manifest.permission.POST_NOTIFICATIONS
                val missing = required.filter { ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED }
                if (missing.isEmpty()) {
                    ContextCompat.startForegroundService(context, Intent(context, AtlasWakeWordService::class.java))
                    wakeStatus = "Listener started. Check the ATLAS ongoing notification."
                } else permissionLauncher.launch(missing.toTypedArray())
            }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Start Hey ATLAS Listener") }
            OutlinedButton(onClick = {
                context.stopService(Intent(context, AtlasWakeWordService::class.java))
                wakeStatus = "Wake phrase listener stopped."
            }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Stop Wake Phrase Listener") }
        }
        AtlasCard {
            Text("Android Device Actions", style = MaterialTheme.typography.titleMedium)
            Text("ATLAS opens Android system screens. You stay in control of calls and permission changes.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedTextField(value = phoneNumber, onValueChange = { phoneNumber = it.take(24) }, label = { Text("Phone number") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Button(onClick = {
                AndroidDeviceActions.openDialer(context, phoneNumber).onFailure {
                    viewModel.showBanner(it.localizedMessage ?: "Could not open dialer.")
                }
            }, enabled = phoneNumber.count { it.isDigit() } in 3..20, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Icon(Icons.Outlined.Call, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("Open Phone Dialer")
            }
            OutlinedButton(onClick = {
                AndroidDeviceActions.openNotificationSettings(context).onFailure {
                    viewModel.showBanner(it.localizedMessage ?: "Could not open notification settings.")
                }
            }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Notification Settings") }
            OutlinedButton(onClick = {
                AndroidDeviceActions.openAppSettings(context).onFailure {
                    viewModel.showBanner(it.localizedMessage ?: "Could not open app settings.")
                }
            }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("App Permissions & Settings") }
        }
        AtlasCard(onClick = { viewModel.navigateTo(AtlasDestination.SYSTEM_STATUS) }) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.MonitorHeart, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(12.dp))
                Column {
                    Text("System Status & Diagnostics", style = MaterialTheme.typography.titleSmall)
                    Text("Live checks for Auth, Firestore, AI Logic, Keystore, GitHub.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun SettingToggleRow(title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
fun ProfileScreen(viewModel: AtlasViewModel) {
    BackHandler { viewModel.navigateTo(AtlasDestination.HOME) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember { CredentialManager.create(context) }
    val profile by viewModel.profile.collectAsStateWithLifecycle()
    val devices by viewModel.devices.collectAsStateWithLifecycle()

    var displayName by remember(profile) { mutableStateOf(profile?.displayName ?: Firebase.auth.currentUser?.displayName ?: "Operator") }
    var bio by remember(profile) { mutableStateOf(profile?.bio.orEmpty()) }
    var language by remember(profile) { mutableStateOf(profile?.language ?: "en") }
    var wakeWord by remember(profile) { mutableStateOf(profile?.wakeWordLabel ?: "Hey ATLAS") }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        AtlasCard {
            Text("Operator Profile", style = MaterialTheme.typography.titleMedium)
            Text(Firebase.auth.currentUser?.email.orEmpty(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(value = displayName, onValueChange = { displayName = it }, label = { Text("Display Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(value = bio, onValueChange = { bio = it }, label = { Text("Bio") }, maxLines = 2, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(value = language, onValueChange = { language = it }, label = { Text("Language Code (en, es, hi...)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(value = wakeWord, onValueChange = { wakeWord = it }, label = { Text("Wake-Word Label") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(10.dp))
            Button(onClick = { viewModel.saveProfile(displayName, bio, language, wakeWord) }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Text("Save Profile")
            }
        }
        AtlasCard {
            Text("Connected Devices (${devices.size})", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(6.dp))
            devices.forEach { d ->
                Text("• ${d.deviceName} [${d.platform}] — ${d.status}", style = MaterialTheme.typography.bodySmall)
                Text(d.capabilities, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        OutlinedButton(
            onClick = { signOutAtlas(credentialManager, scope) },
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("sign_out_button")
        ) {
            Icon(Icons.Outlined.Logout, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("Sign Out")
        }
    }
}

@Composable
fun SecurityVaultScreen(viewModel: AtlasViewModel) {
    BackHandler { viewModel.navigateTo(AtlasDestination.HOME) }
    val logs by viewModel.auditLogs.collectAsStateWithLifecycle()
    val vaultKeys = remember { viewModel.vault.listSecretKeys() }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(vertical = 12.dp)
    ) {
        item {
            AtlasCard {
                Text("Guardian Security Vault", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(4.dp))
                Text(
                    if (viewModel.vault.isHardwareKeystoreAvailable()) "AndroidKeyStore AES-256-GCM hardware encryption active."
                    else "Ephemeral session key fallback active.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary
                )
                Spacer(Modifier.height(8.dp))
                if (vaultKeys.isEmpty()) {
                    Text("No external API keys stored yet.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    vaultKeys.forEach { k ->
                        Text("• $k : ${viewModel.vault.getMaskedPreview(k)}", fontFamily = AtlasMonoFont, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
        item {
            Text("Append-Only Audit Logs (${logs.size})", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
        }
        items(logs, key = { it.id }) { log ->
            AtlasCard(contentPadding = 12.dp) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("[${log.category}] ${log.title}", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                    Text(log.severity, style = MaterialTheme.typography.labelSmall, color = if (log.severity == "ERROR") MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
                }
                if (log.detail.isNotBlank()) {
                    Text(log.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
fun SystemStatusScreen(viewModel: AtlasViewModel) {
    BackHandler { viewModel.navigateTo(AtlasDestination.HOME) }
    val items by viewModel.healthItems.collectAsStateWithLifecycle()

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(vertical = 12.dp)
    ) {
        item {
            Button(
                onClick = { viewModel.runSystemHealthCheck() },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            ) { Text("Re-run Live Health Checks") }
        }
        items(items, key = { it.subsystem }) { h ->
            AtlasCard(contentPadding = 12.dp) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(h.subsystem, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                    StatusPill(h.status)
                }
                Spacer(Modifier.height(4.dp))
                Text(h.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
fun GenesisLabScreen(viewModel: AtlasViewModel) {
    BackHandler { viewModel.navigateTo(AtlasDestination.HOME) }
    val output by viewModel.genesisOutput.collectAsStateWithLifecycle()
    var mode by remember { mutableStateOf("Parallel Universe Lab") }
    var prompt by remember { mutableStateOf("") }

    val modes = listOf("Parallel Universe Lab", "Future Simulator", "Idea DNA", "Capability Forge", "Recovery Brain", "Knowledge Radar")

    Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            "Controlled experimental modules powered by live QUEEN reasoning. Explicitly surfaces assumptions and requires approval before modifying critical workflows.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            modes.forEach { m -> FilterChip(selected = mode == m, onClick = { mode = m }, label = { Text(m) }) }
        }
        OutlinedTextField(value = prompt, onValueChange = { prompt = it }, label = { Text("Problem, hypothesis, or architecture question") }, minLines = 3, modifier = Modifier.fillMaxWidth())
        Button(onClick = { viewModel.runGenesisExperiment(mode, prompt) }, enabled = prompt.isNotBlank(), modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Text("Run $mode")
        }
        if (output.isNotBlank()) {
            AtlasCard { Text(output, style = MaterialTheme.typography.bodySmall) }
        }
    }
}

@Composable
fun HelpAndDocsScreen(viewModel: AtlasViewModel) {
    BackHandler { viewModel.navigateTo(AtlasDestination.HOME) }
    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(vertical = 12.dp)
    ) {
        item {
            AtlasCard {
                Text("ATLAS CORE Architecture", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(6.dp))
                Text(
                    "• Live AI: Firebase AI Logic (gemini-4-hydrogen + gemini-3.5-flash-lite failover + gemini-nano-banana-2.1 image studio)\n" +
                        "• Cloud Persistence: User-isolated Firestore collections with hardened zero-trust rules\n" +
                        "• Secrets: Local AndroidKeyStore AES-256-GCM Guardian Vault\n" +
                        "• External Providers: Configure Qwen/Ollama/OpenAI-compatible endpoints in Model Center\n" +
                        "• Desktop / Headless Companion: Pair via HTTPS APIs; mobile app never fakes OS root access",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        item {
            Text("Open-Source Research & Watchlist", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
        }
        items(DefaultCatalog.openSourceWatchlist, key = { it.name }) { proj ->
            AtlasCard(contentPadding = 12.dp) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(proj.name, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                    Text(proj.licenseNote, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                }
                Text(proj.purpose, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(2.dp))
                Text("Decision: ${proj.recommendation}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurface)
            }
        }
    }
}
