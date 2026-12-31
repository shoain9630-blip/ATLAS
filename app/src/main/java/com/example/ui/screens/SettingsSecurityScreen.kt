package com.example.ui.screens

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.core.content.ContextCompat
import androidx.credentials.CredentialManager
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.core.ai.AtlasWakeWordService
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
    val themeMode by viewModel.themeMode.collectAsStateWithLifecycle()
    val autoMem by viewModel.autoMemoryExtract.collectAsStateWithLifecycle()
    val termApprove by viewModel.requireTerminalApproval.collectAsStateWithLifecycle()
    val autoTts by viewModel.autoSpeakReplies.collectAsStateWithLifecycle()
    var wakeStatus by remember { mutableStateOf("Wake phrase listener is off.") }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val micGranted = grants[Manifest.permission.RECORD_AUDIO] == true ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (micGranted) {
            val start = Intent(context, AtlasWakeWordService::class.java)
            ContextCompat.startForegroundService(context, start)
            wakeStatus = "Wake phrase listener started. A persistent notification is visible while listening."
        } else {
            wakeStatus = "Microphone permission is required to listen for Hey ATLAS."
        }
    }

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
            Text(
                "Optional, user-started microphone listener. Android shows an ongoing notification while it is active. When the phrase is recognized, ATLAS posts a notification; tap it to open the app. Recognition availability and offline behavior depend on the Android speech provider.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(8.dp))
            Text(wakeStatus, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.height(8.dp))
            Button(
                onClick = {
                    val permissions = mutableListOf(Manifest.permission.RECORD_AUDIO)
                    if (Build.VERSION.SDK_INT >= 33) permissions += Manifest.permission.POST_NOTIFICATIONS
                    val missing = permissions.filter {
                        ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
                    }
                    if (missing.isEmpty()) {
                        ContextCompat.startForegroundService(context, Intent(context, AtlasWakeWordService::class.java))
                        wakeStatus = "Wake phrase listener started. Check the ongoing ATLAS notification."
                    } else permissionLauncher.launch(missing.toTypedArray())
                },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            ) { Text("Start Hey ATLAS Listener") }
            Spacer(Modifier.height(6.dp))
            OutlinedButton(
                onClick = {
                    context.stopService(Intent(context, AtlasWakeWordService::class.java))
                    wakeStatus = "Wake phrase listener stopped."
                },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            ) { Text("Stop Wake Phrase Listener") }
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

