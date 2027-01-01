package com.example.ui.screens

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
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
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.core.ai.AtlasWakeWordService
import com.example.core.ai.WakeWordMonitorBus
import com.example.core.model.AtlasDestination
import com.example.core.operator.*
import com.example.core.tools.WebsiteRiskLevel
import com.example.ui.AtlasViewModel
import com.example.ui.components.AtlasCard
import com.example.ui.components.EarsWaveformVisualizer
import com.example.ui.components.MicPermissionMode
import com.example.ui.components.MicPermissionRationaleDialog
import com.example.ui.theme.*
import java.util.Locale

/**
 * Unified Multimodal Phone Operator Hub:
 * 0 -> EYES (MediaProjection consent snapshot + Gemini Vision + Privacy Shield)
 * 1 -> EARS (Real AudioRecord PCM16 DSP: BPM, beats, SNR, clipping, classification)
 * 2 -> HANDS (AccessibilityService + approval gate + atomic Emergency Stop + action log)
 * 3 -> AI Call (Honest in-app two-way STT -> Gemini -> TTS session + barge-in + history)
 * 4 -> Video & Safety (Beat-Sync Edit Planner + Website Safety checker & DataStore blocklist)
 */
@Composable
fun MultimodalOperatorScreen(viewModel: AtlasViewModel) {
    BackHandler { viewModel.navigateTo(AtlasDestination.HOME) }
    var tab by remember { mutableIntStateOf(0) }
    val tabs = listOf("EYES", "EARS", "HANDS", "AI Call", "Video & Safety")

    Column(modifier = Modifier.fillMaxSize()) {
        ScrollableTabRow(selectedTabIndex = tab, edgePadding = 8.dp) {
            tabs.forEachIndexed { idx, label ->
                Tab(
                    selected = tab == idx,
                    onClick = { tab = idx },
                    text = { Text(label) },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("operator_tab_${idx}")
                )
            }
        }
        when (tab) {
            0 -> EyesTab(viewModel)
            1 -> EarsTab(viewModel)
            2 -> HandsTab(viewModel)
            3 -> AiCallTab(viewModel)
            else -> VideoAndSafetyTab(viewModel)
        }
    }
}

@Composable
private fun EyesTab(viewModel: AtlasViewModel) {
    val context = LocalContext.current
    val eyesState by viewModel.eyesState.collectAsStateWithLifecycle()
    val busy by viewModel.eyesBusy.collectAsStateWithLifecycle()
    var question by remember { mutableStateOf("Identify UI elements, errors, or video timeline clips and guide me step-by-step.") }

    val projectionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            AtlasScreenCaptureService.startCapture(context, result.resultCode, result.data!!)
            viewModel.showBanner("Single screen snapshot approved and captured.")
        } else {
            viewModel.showBanner("Screen capture permission cancelled.")
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        DisclosureCard(
            title = "User-Approved Screen Intelligence (EYES)",
            body = "Uses Android MediaProjection foreground consent for a single snapshot only. A persistent Stop notification is shown during capture. Passwords, OTPs, and PINs are redacted by the Privacy Shield prompt guard."
        )

        AtlasCard(contentPadding = 14.dp) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.RemoveRedEye, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(8.dp))
                Text("Capture Controls", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                StatusBadge(eyesState.statusLabel, eyesState.lastCapturedAtMs > 0L)
            }
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Privacy Shield", style = MaterialTheme.typography.titleSmall)
                    Text("Instructs Gemini to mask passwords, OTPs & keys.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(
                    checked = eyesState.privacyShieldEnabled,
                    onCheckedChange = { viewModel.setEyesPrivacyShield(it) },
                    modifier = Modifier.testTag("eyes_privacy_switch")
                )
            }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = {
                        val mgr = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                        projectionLauncher.launch(mgr.createScreenCaptureIntent())
                    },
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("eyes_capture_button")
                ) {
                    Icon(Icons.Rounded.Screenshot, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Capture Screen")
                }
                OutlinedButton(
                    onClick = {
                        AtlasScreenCaptureService.stop(context)
                        viewModel.clearEyesFrame()
                    },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("eyes_clear_button")
                ) {
                    Text("Clear")
                }
            }
            if (eyesState.lastCapturedAtMs > 0L) {
                Spacer(Modifier.height(6.dp))
                Text(
                    "Snapshot ready in memory (not uploaded until you tap Analyze).",
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = AtlasMonoFont),
                    color = AtlasOperational
                )
            }
        }

        AtlasCard(contentPadding = 14.dp) {
            Text("Ask EYES About Current Screen", style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = question,
                onValueChange = { question = it },
                minLines = 2,
                maxLines = 4,
                label = { Text("Guidance prompt") },
                modifier = Modifier.fillMaxWidth().testTag("eyes_question_input")
            )
            Spacer(Modifier.height(10.dp))
            Button(
                onClick = { viewModel.analyzeCurrentScreen(question) },
                enabled = !busy && eyesState.lastCapturedAtMs > 0L,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("eyes_analyze_button")
            ) {
                if (busy) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                } else {
                    Icon(Icons.Outlined.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Analyze with Gemini Vision")
                }
            }
        }

        eyesState.lastDetectedSensitiveWarning?.let { warning ->
            Surface(
                color = AtlasDegradedBg,
                border = BorderStroke(1.dp, AtlasDegraded.copy(alpha = 0.55f)),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.PrivacyTip, contentDescription = "Privacy alert", tint = AtlasDegraded)
                    Spacer(Modifier.width(8.dp))
                    Text(warning, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
                }
            }
        }

        if (eyesState.lastAnalysis.isNotBlank()) {
            AtlasCard(contentPadding = 14.dp) {
                Text("Screen Understanding Output", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.height(6.dp))
                Text(eyesState.lastAnalysis, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
private fun EarsTab(viewModel: AtlasViewModel) {
    val context = LocalContext.current
    val report by viewModel.audioReport.collectAsStateWithLifecycle()
    val busy by viewModel.audioBusy.collectAsStateWithLifecycle()
    val liveWave by viewModel.earsLiveWave.collectAsStateWithLifecycle()
    val wakeState by WakeWordMonitorBus.state.collectAsStateWithLifecycle()
    val wakePrefs by viewModel.wakeWordPreferences.collectAsStateWithLifecycle()
    var durationSec by remember { mutableIntStateOf(4) }
    var micTranscript by remember { mutableStateOf("") }
    var isTranscribing by remember { mutableStateOf(false) }

    // Graceful rationale dialog state before system permission prompts
    var pendingRationaleMode by remember { mutableStateOf<MicPermissionMode?>(null) }
    var permissionDeniedOnce by remember { mutableStateOf(false) }

    val startBackgroundListener = {
        viewModel.setWakeWordContinuousListening(true)
        AtlasWakeWordService.start(context, wakePrefs)
        viewModel.showBanner("EARS background listener started (persistent notification active).")
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            permissionDeniedOnce = false
            viewModel.recordAndAnalyzeAudio(durationSec)
        } else {
            permissionDeniedOnce = true
            pendingRationaleMode = MicPermissionMode.FOREGROUND_CAPTURE
            viewModel.showBanner("Microphone permission denied.")
        }
    }

    val sttPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            permissionDeniedOnce = false
            isTranscribing = true
            viewModel.startVoiceCapture { text ->
                micTranscript = text
                isTranscribing = false
            }
        } else {
            permissionDeniedOnce = true
            pendingRationaleMode = MicPermissionMode.FOREGROUND_TRANSCRIBE
            viewModel.showBanner("Microphone permission denied.")
        }
    }

    val bgPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val micGranted = results[Manifest.permission.RECORD_AUDIO] == true ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (micGranted) {
            permissionDeniedOnce = false
            startBackgroundListener()
        } else {
            permissionDeniedOnce = true
            viewModel.setWakeWordContinuousListening(false)
            pendingRationaleMode = MicPermissionMode.BACKGROUND_LISTENER
            viewModel.showBanner("Microphone permission is required for background listening.")
        }
    }

    val bgRequiredPermissions = remember {
        buildList {
            add(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }.toTypedArray()
    }

    pendingRationaleMode?.let { mode ->
        MicPermissionRationaleDialog(
            mode = mode,
            wasPreviouslyDenied = permissionDeniedOnce,
            onContinue = {
                pendingRationaleMode = null
                when (mode) {
                    MicPermissionMode.FOREGROUND_CAPTURE -> micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                    MicPermissionMode.FOREGROUND_TRANSCRIBE -> sttPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                    MicPermissionMode.BACKGROUND_LISTENER -> bgPermissionLauncher.launch(bgRequiredPermissions)
                }
            },
            onDismiss = { pendingRationaleMode = null }
        )
    }

    // Mirror live background RMS bars smoothly when foreground capture is idle
    val displayedWave = remember(liveWave, wakeState) {
        if (liveWave.isActive || !wakeState.isMonitoring) {
            liveWave
        } else {
            EarsLiveWaveState(
                isActive = wakeState.isMonitoring,
                isClipping = false,
                sourceLabel = if (wakeState.voiceActivityDetected) "VOICE ACTIVE" else "BG LISTENER",
                currentLevel = wakeState.currentLevel,
                peakLevel = maxOf(liveWave.peakLevel, wakeState.currentLevel),
                currentDb = wakeState.peakDb,
                peakDb = maxOf(liveWave.peakDb, wakeState.peakDb),
                samples = (List(maxOf(0, EarsWaveformBus.MAX_BARS - wakeState.samples.size)) { 0f } + wakeState.samples)
                    .takeLast(EarsWaveformBus.MAX_BARS)
            )
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        DisclosureCard(
            title = "Real-Time Audio Intelligence (EARS)",
            body = "Captures PCM 16-bit audio from your microphone on-device ONLY when you press Analyze or enable the visible background listener. Computes real RMS, SNR, clipping, silence ratio, speech/music classification, and beat BPM locally."
        )

        // Real-time Compose Canvas Audio Waveform Visualizer
        EarsWaveformVisualizer(
            waveState = displayedWave,
            bpm = report?.estimatedBpm ?: 0,
            isListeningBackground = wakeState.isMonitoring,
            onResetPeak = { EarsWaveformBus.reset() }
        )

        AtlasCard(contentPadding = 14.dp) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.GraphicEq, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(8.dp))
                Text("Capture & DSP Analyzer", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                Text("${durationSec}s", style = MaterialTheme.typography.labelLarge.copy(fontFamily = AtlasMonoFont), color = MaterialTheme.colorScheme.primary)
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(3, 4, 6).forEach { sec ->
                    FilterChip(
                        selected = durationSec == sec,
                        onClick = { durationSec = sec },
                        label = { Text("${sec}s snippet") },
                        modifier = Modifier.heightIn(min = 48.dp)
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            Button(
                onClick = {
                    val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                    if (granted) viewModel.recordAndAnalyzeAudio(durationSec)
                    else {
                        permissionDeniedOnce = false
                        pendingRationaleMode = MicPermissionMode.FOREGROUND_CAPTURE
                    }
                },
                enabled = !busy,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("ears_record_button")
            ) {
                if (busy) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                    Spacer(Modifier.width(8.dp))
                    Text("Listening (${durationSec}s)...")
                } else {
                    Icon(Icons.Rounded.Mic, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Record & Analyze Audio")
                }
            }
            Spacer(Modifier.height(8.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Background Audio Listener", style = MaterialTheme.typography.titleSmall)
                    Text(
                        "Shows rationale dialog before starting the foreground mic monitor.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = wakeState.isMonitoring,
                    onCheckedChange = { enable ->
                        if (enable) {
                            val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                            if (granted) {
                                startBackgroundListener()
                            } else {
                                permissionDeniedOnce = false
                                pendingRationaleMode = MicPermissionMode.BACKGROUND_LISTENER
                            }
                        } else {
                            viewModel.setWakeWordContinuousListening(false)
                            AtlasWakeWordService.stop(context)
                            EarsWaveformBus.markIdle("STANDBY", preservePeak = true)
                        }
                    },
                    modifier = Modifier.testTag("ears_background_listener_switch")
                )
            }
        }

        report?.let { r ->
            AtlasCard(contentPadding = 14.dp) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(r.detectedClass.label, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    StatusBadge(r.qualityGrade, r.qualityGrade in setOf("STUDIO", "CLEAN"))
                }
                Spacer(Modifier.height(10.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MetricChip("BPM", if (r.estimatedBpm > 0) "${r.estimatedBpm}" else "—", Modifier.weight(1f))
                    MetricChip("SNR", "${r.snrDb} dB", Modifier.weight(1f))
                    MetricChip("RMS", "${r.rmsDb} dB", Modifier.weight(1f))
                    MetricChip("Clip", "${r.clippingRatioPercent}%", Modifier.weight(1f))
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    "Silence: ${r.silencePercent}% • Beats detected: ${r.beatTimestampsMs.size} • Duration: ${String.format(Locale.US, "%.1f", r.durationSec)}s • Noise floor: ${r.noiseFloorDb} dB",
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = AtlasMonoFont),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(6.dp))
                Text(r.notes, style = MaterialTheme.typography.bodySmall)
            }
        }

        AtlasCard(contentPadding = 14.dp) {
            Text("Quick Hinglish / English Transcription", style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.height(8.dp))
            OutlinedButton(
                onClick = {
                    val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                    if (granted) {
                        isTranscribing = true
                        viewModel.startVoiceCapture { text ->
                            micTranscript = text
                            isTranscribing = false
                        }
                    } else {
                        permissionDeniedOnce = false
                        pendingRationaleMode = MicPermissionMode.FOREGROUND_TRANSCRIBE
                    }
                },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("ears_transcribe_button")
            ) {
                Icon(Icons.Outlined.Translate, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(if (isTranscribing) "Listening..." else "Transcribe Speech")
            }
            if (micTranscript.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                Text(micTranscript, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
private fun HandsTab(viewModel: AtlasViewModel) {
    val context = LocalContext.current
    val handsState by viewModel.handsState.collectAsStateWithLifecycle()
    var targetText by remember { mutableStateOf("") }
    var textToType by remember { mutableStateOf("") }
    var operatorApproved by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Always-visible Emergency Stop Kill Switch
        Surface(
            color = if (handsState.emergencyStopped) AtlasErrorBg else MaterialTheme.colorScheme.surfaceContainerHigh,
            border = BorderStroke(1.5.dp, AtlasError.copy(alpha = 0.75f)),
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier.padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(Icons.Rounded.StopCircle, contentDescription = "Emergency Stop", tint = AtlasError, modifier = Modifier.size(28.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        if (handsState.emergencyStopped) "HANDS HALTED" else "Emergency Kill Switch",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                        color = AtlasError
                    )
                    Text(
                        "Blocks banking/payment apps & password fields automatically.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (handsState.emergencyStopped) {
                    FilledTonalButton(
                        onClick = { viewModel.resumeHandsAfterStop() },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("hands_resume_button")
                    ) { Text("Resume") }
                } else {
                    Button(
                        onClick = { viewModel.emergencyStopHands() },
                        colors = ButtonDefaults.buttonColors(containerColor = AtlasError, contentColor = MaterialTheme.colorScheme.onError),
                        modifier = Modifier.heightIn(min = 48.dp).testTag("hands_emergency_stop_button")
                    ) { Text("STOP") }
                }
            }
        }

        AtlasCard(contentPadding = 14.dp) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.TouchApp, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(8.dp))
                Text("Accessibility Service", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                StatusBadge(if (handsState.serviceConnected) "CONNECTED" else "DISABLED", handsState.serviceConnected)
            }
            Spacer(Modifier.height(6.dp))
            Text(
                "Active package: ${handsState.currentPackage.ifBlank { "none" }}",
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = AtlasMonoFont),
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = {
                        runCatching { context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
                    },
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("hands_open_settings_button")
                ) { Text("Open Settings") }
                FilledTonalButton(
                    onClick = { viewModel.dumpHandsUi() },
                    enabled = handsState.serviceConnected && !handsState.emergencyStopped,
                    modifier = Modifier.heightIn(min = 48.dp).testTag("hands_read_ui_button")
                ) { Text("Read UI") }
            }
        }

        AtlasCard(contentPadding = 14.dp) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(
                    checked = operatorApproved,
                    onCheckedChange = { operatorApproved = it },
                    modifier = Modifier.testTag("hands_approval_checkbox")
                )
                Text(
                    "I approve the next single HANDS UI action",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = targetText,
                    onValueChange = { targetText = it },
                    singleLine = true,
                    label = { Text("Button / element label") },
                    modifier = Modifier.weight(1f).testTag("hands_click_input")
                )
                Button(
                    onClick = {
                        viewModel.executeHandsClick(targetText, operatorApproved)
                        operatorApproved = false
                    },
                    enabled = targetText.isNotBlank() && !handsState.emergencyStopped,
                    modifier = Modifier.heightIn(min = 48.dp).testTag("hands_click_button")
                ) { Text("Tap") }
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = textToType,
                    onValueChange = { textToType = it },
                    singleLine = true,
                    label = { Text("Text for focused field") },
                    modifier = Modifier.weight(1f).testTag("hands_type_input")
                )
                Button(
                    onClick = {
                        viewModel.executeHandsType(textToType, operatorApproved)
                        operatorApproved = false
                    },
                    enabled = textToType.isNotBlank() && !handsState.emergencyStopped,
                    modifier = Modifier.heightIn(min = 48.dp).testTag("hands_type_button")
                ) { Text("Type") }
            }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                listOf("BACK", "HOME", "RECENTS").forEach { nav ->
                    OutlinedButton(
                        onClick = {
                            viewModel.executeHandsNav(nav, operatorApproved)
                            operatorApproved = false
                        },
                        enabled = !handsState.emergencyStopped,
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                    ) { Text(nav) }
                }
            }
        }

        AtlasCard(contentPadding = 14.dp) {
            Text("Visible Execution Log (${handsState.logs.size})", style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.height(6.dp))
            if (handsState.logs.isEmpty()) {
                Text("No HANDS actions executed yet.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                handsState.logs.take(15).forEach { log ->
                    val clr = when (log.status) {
                        "OK", "CONNECTED" -> AtlasOperational
                        "BLOCKED", "HALTED" -> AtlasError
                        else -> AtlasCyanBright
                    }
                    Text(
                        "[${log.status}] ${log.action} -> ${log.target}: ${log.detail}",
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = AtlasMonoFont),
                        color = clr,
                        modifier = Modifier.padding(vertical = 2.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun AiCallTab(viewModel: AtlasViewModel) {
    val context = LocalContext.current
    val phase by viewModel.callPhase.collectAsStateWithLifecycle()
    val turns by viewModel.callTurns.collectAsStateWithLifecycle()
    val history by viewModel.callHistory.collectAsStateWithLifecycle()
    var language by remember { mutableStateOf(CallLanguage.HINGLISH) }
    var shareScreen by remember { mutableStateOf(false) }
    var typedLine by remember { mutableStateOf("") }

    val micLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            viewModel.startVoiceCapture { spoken ->
                viewModel.sendAiCallMessage(spoken, language, shareScreen)
            }
        } else viewModel.showBanner("Microphone permission required for voice calling.")
    }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        DisclosureCard(
            title = "In-App Two-Way AI Voice Session",
            body = "Turn-based STT → Gemini → TTS voice dialogue inside ATLAS CORE with barge-in interruption and saved summaries. Note: this is NOT a cellular/PSTN carrier dialer."
        )

        AtlasCard(contentPadding = 14.dp) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.RecordVoiceOver, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(8.dp))
                Text("Call Session", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                StatusBadge(phase.label, phase in setOf(CallPhase.LISTENING, CallPhase.SPEAKING))
            }
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                CallLanguage.entries.forEach { lang ->
                    FilterChip(
                        selected = language == lang,
                        onClick = { language = lang },
                        label = { Text(lang.label) },
                        modifier = Modifier.heightIn(min = 48.dp)
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Share EYES Screen Context", style = MaterialTheme.typography.titleSmall)
                    Text("Only sends last analyzed summary when enabled.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(checked = shareScreen, onCheckedChange = { shareScreen = it })
            }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                Button(
                    onClick = { viewModel.startAiCall(language) },
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("call_start_button")
                ) { Text("Start") }
                FilledTonalButton(
                    onClick = {
                        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                        if (granted) {
                            viewModel.startVoiceCapture { spoken ->
                                viewModel.sendAiCallMessage(spoken, language, shareScreen)
                            }
                        } else micLauncher.launch(Manifest.permission.RECORD_AUDIO)
                    },
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("call_speak_button")
                ) { Text("Speak") }
                OutlinedButton(
                    onClick = { viewModel.interruptAiCall() },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("call_barge_in_button")
                ) { Text("Interrupt") }
                OutlinedButton(
                    onClick = { viewModel.endAiCall(language, shareScreen) },
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = AtlasError),
                    modifier = Modifier.heightIn(min = 48.dp).testTag("call_end_button")
                ) { Text("End") }
            }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = typedLine,
                    onValueChange = { typedLine = it },
                    singleLine = true,
                    label = { Text("Or type a turn (${language.label})") },
                    modifier = Modifier.weight(1f)
                )
                IconButton(
                    onClick = {
                        if (typedLine.isNotBlank()) {
                            viewModel.sendAiCallMessage(typedLine, language, shareScreen)
                            typedLine = ""
                        }
                    },
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(Icons.Rounded.Send, contentDescription = "Send turn", tint = MaterialTheme.colorScheme.primary)
                }
            }
        }

        if (turns.isNotEmpty()) {
            AtlasCard(contentPadding = 14.dp) {
                Text("Live Dialogue (${turns.size})", style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(6.dp))
                turns.forEach { t ->
                    Text(
                        "${t.speaker}: ${t.text}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (t.speaker == "USER") MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(vertical = 3.dp)
                    )
                }
            }
        }

        AtlasCard(contentPadding = 14.dp) {
            Text("Saved Call History (${history.size})", style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.height(6.dp))
            if (history.isEmpty()) {
                Text("Completed calls are saved locally with summaries.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                history.take(8).forEach { rec ->
                    Column(modifier = Modifier.padding(vertical = 4.dp)) {
                        Text("${rec.language} • ${rec.durationSec}s • ${rec.turnCount} turns", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                        Text(rec.summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
            }
        }
    }
}

@Composable
private fun VideoAndSafetyTab(viewModel: AtlasViewModel) {
    val audio by viewModel.audioReport.collectAsStateWithLifecycle()
    val plan by viewModel.videoEditPlan.collectAsStateWithLifecycle()
    val blocked by viewModel.blockedWebsites.collectAsStateWithLifecycle()
    val verdict by viewModel.lastWebsiteVerdict.collectAsStateWithLifecycle()
    var timelineNote by remember { mutableStateOf("") }
    var urlCheck by remember { mutableStateOf("https://developer.android.com") }
    var blockInput by remember { mutableStateOf("") }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Video Beat-Sync Intelligence
        AtlasCard(contentPadding = 14.dp) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.Movie, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(8.dp))
                Text("Video Beat-Sync Planner", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                StatusBadge(if (audio != null) "${audio!!.estimatedBpm} BPM" else "NO AUDIO", audio != null)
            }
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = timelineNote,
                onValueChange = { timelineNote = it },
                minLines = 2,
                label = { Text("Timeline note (optional; uses EYES output if blank)") },
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(10.dp))
            Button(
                onClick = { viewModel.buildVideoEditPlan(timelineNote, 6) },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("video_plan_button")
            ) {
                Icon(Icons.Outlined.AutoFixHigh, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Generate Approval-Gated Cut Plan")
            }

            plan?.let { p ->
                Spacer(Modifier.height(10.dp))
                Text("${p.detectedMode} • Quality: ${p.audioQuality} • ${p.cuts.size} cuts", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                Text(p.soundNotes, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(6.dp))
                p.cuts.forEach { cut ->
                    Text(
                        "Clip #${cut.clipIndex}: ${cut.startMs}ms → ${cut.endMs}ms • ${cut.transition}",
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = AtlasMonoFont),
                        modifier = Modifier.padding(vertical = 2.dp)
                    )
                }
            }
        }

        // Website Safety Checker & Blocklist
        AtlasCard(contentPadding = 14.dp) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.Security, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(8.dp))
                Text("ATLAS Browser Safety Guard", style = MaterialTheme.typography.titleMedium)
            }
            Spacer(Modifier.height(4.dp))
            Text(
                "Protects links inside the embedded ATLAS Browser only (no unauthorized monitoring of external browsers).",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = urlCheck,
                    onValueChange = { urlCheck = it },
                    singleLine = true,
                    label = { Text("Check URL") },
                    modifier = Modifier.weight(1f).testTag("safety_url_input")
                )
                Button(
                    onClick = { viewModel.checkWebsiteSafety(urlCheck) },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("safety_check_button")
                ) { Text("Scan") }
            }
            verdict?.let { v ->
                Spacer(Modifier.height(8.dp))
                val clr = when (v.level) {
                    WebsiteRiskLevel.SAFE -> AtlasOperational
                    WebsiteRiskLevel.WARNING -> AtlasDegraded
                    WebsiteRiskLevel.BLOCKED -> AtlasError
                }
                Text("${v.level.label} (${v.score}/100) • ${v.host}", style = MaterialTheme.typography.labelLarge, color = clr)
                v.reasons.forEach { r ->
                    Text("• $r", style = MaterialTheme.typography.bodySmall)
                }
            }
            Spacer(Modifier.height(10.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Spacer(Modifier.height(10.dp))
            Text("Blocked Domains (${blocked.size})", style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = blockInput,
                    onValueChange = { blockInput = it },
                    singleLine = true,
                    label = { Text("example.com") },
                    modifier = Modifier.weight(1f).testTag("block_domain_input")
                )
                FilledTonalButton(
                    onClick = {
                        if (blockInput.isNotBlank()) {
                            viewModel.addBlockedWebsite(blockInput)
                            blockInput = ""
                        }
                    },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("block_domain_add_button")
                ) { Text("Block") }
            }
            if (blocked.isNotEmpty()) {
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    blocked.sorted().forEach { dom ->
                        InputChip(
                            selected = true,
                            onClick = { viewModel.removeBlockedWebsite(dom) },
                            label = { Text(dom) },
                            trailingIcon = { Icon(Icons.Rounded.Close, contentDescription = "Unblock $dom", modifier = Modifier.size(16.dp)) },
                            modifier = Modifier.heightIn(min = 48.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DisclosureCard(title: String, body: String) {
    Surface(
        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.height(2.dp))
            Text(body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
        }
    }
}

@Composable
private fun StatusBadge(text: String, positive: Boolean) {
    val bg = if (positive) AtlasOperationalBg else AtlasNeutralBg
    val fg = if (positive) AtlasOperational else AtlasMutedSilver
    Surface(color = bg, shape = RoundedCornerShape(6.dp), border = BorderStroke(1.dp, fg.copy(alpha = 0.45f))) {
        Text(text, style = MaterialTheme.typography.labelSmall.copy(fontFamily = AtlasMonoFont), color = fg, modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp))
    }
}

@Composable
private fun MetricChip(label: String, value: String, modifier: Modifier = Modifier) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = RoundedCornerShape(10.dp),
        modifier = modifier
    ) {
        Column(modifier = Modifier.padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, style = MaterialTheme.typography.titleSmall.copy(fontFamily = AtlasMonoFont), color = MaterialTheme.colorScheme.primary)
        }
    }
}
