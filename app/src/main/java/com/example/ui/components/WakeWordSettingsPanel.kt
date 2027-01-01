package com.example.ui.components

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.MicOff
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.core.ai.AtlasWakeWordService
import com.example.core.ai.WakeWordMonitorBus
import com.example.core.ai.WakeWordPreferences
import com.example.ui.theme.AtlasDegraded
import com.example.ui.theme.AtlasMonoFont
import com.example.ui.theme.AtlasOperational
import kotlin.math.roundToInt

/**
 * 'Hey ATLAS' Wake-Word sensitivity panel with opt-in foreground background
 * voice listening toggle and live Compose Canvas audio waveform feedback.
 */
@Composable
fun WakeWordSettingsPanel(
    preferences: WakeWordPreferences,
    onPhraseChange: (String) -> Unit,
    onSensitivityChange: (Float) -> Unit,
    onContinuousToggle: (Boolean) -> Unit,
    onChimeToggle: (Boolean) -> Unit,
    onPermissionDenied: (String) -> Unit
) {
    val context = LocalContext.current
    val waveState by WakeWordMonitorBus.state.collectAsStateWithLifecycle()
    var phraseInput by remember(preferences.phrase) { mutableStateOf(preferences.phrase) }
    var draftSensitivity by remember(preferences.sensitivity) { mutableFloatStateOf(preferences.sensitivity) }
    var showBgRationale by remember { mutableStateOf(false) }
    var bgDeniedOnce by remember { mutableStateOf(false) }

    val startServiceIfAllowed = {
        val permsGranted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (permsGranted) {
            onContinuousToggle(true)
            AtlasWakeWordService.start(context, preferences.copy(sensitivity = draftSensitivity))
        }
    }

    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val micOk = results[Manifest.permission.RECORD_AUDIO] == true ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (micOk) {
            bgDeniedOnce = false
            startServiceIfAllowed()
        } else {
            bgDeniedOnce = true
            showBgRationale = true
            onContinuousToggle(false)
            onPermissionDenied("Microphone permission (RECORD_AUDIO) is required for background listening.")
        }
    }

    val requiredPermissions = remember {
        buildList {
            add(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }.toTypedArray()
    }

    if (showBgRationale) {
        MicPermissionRationaleDialog(
            mode = MicPermissionMode.BACKGROUND_LISTENER,
            wasPreviouslyDenied = bgDeniedOnce,
            onContinue = {
                showBgRationale = false
                permLauncher.launch(requiredPermissions)
            },
            onDismiss = { showBgRationale = false }
        )
    }

    AtlasCard(contentPadding = 14.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                Icons.Outlined.GraphicEq,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(22.dp)
            )
            Spacer(Modifier.width(8.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text("Hey ATLAS Wake-Word & Voice", style = MaterialTheme.typography.titleMedium)
                Text(
                    "On-device RMS energy gate + Android SpeechRecognizer (opt-in).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            val badgeColor = when {
                waveState.voiceActivityDetected -> AtlasOperational
                waveState.isMonitoring -> MaterialTheme.colorScheme.primary
                else -> MaterialTheme.colorScheme.onSurfaceVariant
            }
            Surface(
                color = badgeColor.copy(alpha = 0.16f),
                shape = RoundedCornerShape(8.dp)
            ) {
                Text(
                    waveState.statusLabel,
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = AtlasMonoFont, fontWeight = FontWeight.SemiBold),
                    color = badgeColor,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }
        }

        Spacer(Modifier.height(10.dp))

        // Live Audio Waveform Visualizer with Sensitivity Gate Line
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(86.dp)
                .clip(MaterialTheme.shapes.medium)
                .background(MaterialTheme.colorScheme.surfaceContainerLowest)
                .padding(horizontal = 10.dp, vertical = 8.dp)
                .testTag("wake_word_waveform")
        ) {
            val barActiveColor = if (waveState.voiceActivityDetected) AtlasOperational else MaterialTheme.colorScheme.primary
            val barIdleColor = MaterialTheme.colorScheme.outline
            val thresholdColor = AtlasDegraded
            val previewThreshold = WakeWordPreferences(preferences.phrase, draftSensitivity).triggerThreshold

            Canvas(modifier = Modifier.fillMaxSize()) {
                val samples = waveState.samples
                val count = samples.size.coerceAtLeast(1)
                val gap = 4.dp.toPx()
                val barW = ((size.width - gap * (count - 1)) / count).coerceAtLeast(2f)
                val midY = size.height / 2f

                samples.forEachIndexed { idx, amp ->
                    val clamped = amp.coerceIn(0f, 1f)
                    val barH = maxOf(6f, clamped * size.height * 0.92f)
                    val x = idx * (barW + gap)
                    drawRoundRect(
                        color = if (clamped >= previewThreshold) barActiveColor else barIdleColor.copy(alpha = if (waveState.isMonitoring) 0.85f else 0.4f),
                        topLeft = Offset(x, midY - barH / 2f),
                        size = Size(barW, barH),
                        cornerRadius = CornerRadius(barW / 2f, barW / 2f)
                    )
                }

                // Sensitivity trigger threshold lines (symmetric around center)
                val dash = PathEffect.dashPathEffect(floatArrayOf(10f, 8f), 0f)
                val gateHalfH = (previewThreshold * size.height * 0.92f) / 2f
                drawLine(
                    color = thresholdColor.copy(alpha = 0.8f),
                    start = Offset(0f, midY - gateHalfH),
                    end = Offset(size.width, midY - gateHalfH),
                    strokeWidth = 2f,
                    pathEffect = dash
                )
                drawLine(
                    color = thresholdColor.copy(alpha = 0.8f),
                    start = Offset(0f, midY + gateHalfH),
                    end = Offset(size.width, midY + gateHalfH),
                    strokeWidth = 2f,
                    pathEffect = dash
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(
                waveState.detail,
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = AtlasMonoFont),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f)
            )
            Text(
                "${waveState.peakDb} dB • hits: ${waveState.detectionCount}",
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = AtlasMonoFont),
                color = MaterialTheme.colorScheme.primary
            )
        }

        Spacer(Modifier.height(10.dp))
        OutlinedTextField(
            value = phraseInput,
            onValueChange = { if (it.length <= 40) phraseInput = it },
            label = { Text("Wake Phrase Label") },
            singleLine = true,
            trailingIcon = {
                TextButton(
                    onClick = {
                        onPhraseChange(phraseInput)
                        AtlasWakeWordService.updateParams(context, preferences.copy(phrase = phraseInput))
                    },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) { Text("Save") }
            },
            modifier = Modifier.fillMaxWidth().testTag("wake_phrase_input")
        )

        Spacer(Modifier.height(10.dp))
        val previewPrefs = WakeWordPreferences(phraseInput, draftSensitivity)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Sensitivity Threshold", style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
            Text(
                "${(draftSensitivity * 100).roundToInt()}% (${previewPrefs.triggerThresholdDb} dB gate)",
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = AtlasMonoFont),
                color = MaterialTheme.colorScheme.primary
            )
        }
        Slider(
            value = draftSensitivity,
            onValueChange = { draftSensitivity = it },
            onValueChangeFinished = {
                onSensitivityChange(draftSensitivity)
                AtlasWakeWordService.updateParams(context, preferences.copy(sensitivity = draftSensitivity))
            },
            valueRange = 0.15f..1.0f,
            modifier = Modifier.fillMaxWidth().testTag("wake_sensitivity_slider")
        )

        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                if (waveState.isMonitoring) Icons.Outlined.Mic else Icons.Outlined.MicOff,
                contentDescription = null,
                tint = if (waveState.isMonitoring) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp)
            )
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text("Continuous Background Listening", style = MaterialTheme.typography.titleSmall)
                Text(
                    "Runs a visible foreground microphone service with a persistent Stop notification.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(
                checked = preferences.continuousListening && waveState.isMonitoring,
                onCheckedChange = { enable ->
                    if (enable) {
                        val micGranted = ContextCompat.checkSelfPermission(
                            context,
                            Manifest.permission.RECORD_AUDIO
                        ) == PackageManager.PERMISSION_GRANTED
                        if (micGranted) {
                            startServiceIfAllowed()
                        } else {
                            bgDeniedOnce = false
                            showBgRationale = true
                        }
                    } else {
                        onContinuousToggle(false)
                        AtlasWakeWordService.stop(context)
                    }
                },
                modifier = Modifier.testTag("wake_continuous_toggle")
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                Icons.Outlined.NotificationsActive,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp)
            )
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text("Detection Chime Feedback", style = MaterialTheme.typography.titleSmall)
                Text(
                    "Play a subtle beep when audio crosses the sensitivity gate.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(
                checked = preferences.chimeOnDetect,
                onCheckedChange = { enabled ->
                    onChimeToggle(enabled)
                    AtlasWakeWordService.updateParams(context, preferences.copy(chimeOnDetect = enabled))
                },
                modifier = Modifier.testTag("wake_chime_toggle")
            )
        }
    }
}
