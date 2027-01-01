package com.example.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.operator.EarsLiveWaveState
import com.example.ui.theme.*
import kotlin.math.sin

/**
 * Real-time Jetpack Compose Canvas audio waveform visualizer for the EARS Audio Intelligence screen.
 * Displays symmetric amplitude bars, peak-hold envelope markers, center baseline, live dB telemetry,
 * and semantic color coding (Cyan live, Emerald speech/active, Red clipping, Silver standby).
 */
@Composable
fun EarsWaveformVisualizer(
    waveState: EarsLiveWaveState,
    bpm: Int = 0,
    isListeningBackground: Boolean = false,
    onResetPeak: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val active = waveState.isActive || isListeningBackground
    val accentTarget = when {
        waveState.isClipping -> AtlasError
        waveState.sourceLabel == "SPEECH" -> AtlasOperational
        active -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.outline
    }
    val accentColor by animateColorAsState(accentTarget, tween(180), label = "ears_wave_accent")
    val borderColor = if (active) accentColor.copy(alpha = 0.55f) else MaterialTheme.colorScheme.outline.copy(alpha = 0.6f)
    val statusText = when {
        waveState.isClipping -> "CLIPPING"
        isListeningBackground && !waveState.isActive -> "BG LISTENER"
        else -> waveState.sourceLabel
    }

    // Subtle idle breathing pulse only when active so the visualizer clearly reads as live
    val transition = rememberInfiniteTransition(label = "ears_pulse")
    val pulsePhase by transition.animateFloat(
        initialValue = 0f,
        targetValue = (Math.PI * 2.0).toFloat(),
        animationSpec = infiniteRepeatable(tween(1400, easing = LinearEasing), RepeatMode.Restart),
        label = "ears_pulse_phase"
    )
    val desc = stringResource(R.string.ears_waveform_content_desc)

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, borderColor),
        modifier = modifier
            .fillMaxWidth()
            .semantics { contentDescription = "$desc. Status $statusText, ${waveState.currentDb} dB" }
            .testTag("ears_waveform_visualizer")
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(if (active) accentColor else MaterialTheme.colorScheme.outlineVariant)
                )
                Icon(
                    Icons.Outlined.GraphicEq,
                    contentDescription = null,
                    tint = if (active) accentColor else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = "Live Waveform",
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    modifier = Modifier.weight(1f)
                )
                if (bpm > 0) {
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = RoundedCornerShape(6.dp)
                    ) {
                        Text(
                            "$bpm BPM",
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = AtlasMonoFont),
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                        )
                    }
                }
                Surface(
                    color = accentColor.copy(alpha = if (active) 0.16f else 0.08f),
                    shape = RoundedCornerShape(6.dp),
                    border = BorderStroke(1.dp, accentColor.copy(alpha = 0.4f))
                ) {
                    Text(
                        statusText,
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = AtlasMonoFont, fontWeight = FontWeight.SemiBold),
                        color = if (active) accentColor else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }

            // Symmetric Canvas Waveform
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(104.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerLowest)
                    .padding(horizontal = 10.dp, vertical = 8.dp)
            ) {
                val baseLineColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)
                val peakColor = AtlasDegraded.copy(alpha = 0.85f)
                val idleBarColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)

                Canvas(modifier = Modifier.fillMaxSize()) {
                    val samples = waveState.samples
                    val count = samples.size.coerceAtLeast(1)
                    val gap = 3.dp.toPx()
                    val barW = ((size.width - gap * (count - 1)) / count).coerceAtLeast(2f)
                    val midY = size.height / 2f
                    val maxHalf = midY * 0.92f

                    // Center reference axis
                    drawLine(
                        color = baseLineColor,
                        start = Offset(0f, midY),
                        end = Offset(size.width, midY),
                        strokeWidth = 1.5f
                    )

                    // Subtle peak-hold ceiling lines when audio has been captured
                    if (waveState.peakLevel > 0.05f) {
                        val peakOffset = waveState.peakLevel.coerceIn(0f, 1f) * maxHalf
                        drawLine(
                            color = peakColor.copy(alpha = 0.55f),
                            start = Offset(0f, midY - peakOffset),
                            end = Offset(size.width, midY - peakOffset),
                            strokeWidth = 1.5f
                        )
                        drawLine(
                            color = peakColor.copy(alpha = 0.55f),
                            start = Offset(0f, midY + peakOffset),
                            end = Offset(size.width, midY + peakOffset),
                            strokeWidth = 1.5f
                        )
                    }

                    val barBrush = Brush.verticalGradient(
                        colors = listOf(
                            accentColor.copy(alpha = 0.95f),
                            accentColor.copy(alpha = 0.58f),
                            accentColor.copy(alpha = 0.95f)
                        ),
                        startY = 0f,
                        endY = size.height
                    )

                    samples.forEachIndexed { idx, rawAmp ->
                        val idleRipple = if (active && rawAmp < 0.04f) {
                            (0.04f + 0.03f * (sin(pulsePhase + idx * 0.45f) + 1f) * 0.5f)
                        } else 0f
                        val amp = maxOf(rawAmp.coerceIn(0f, 1f), idleRipple)
                        val barH = maxOf(4.dp.toPx(), amp * size.height * 0.92f)
                        val x = idx * (barW + gap)

                        val barColorOverride: Color? = when {
                            amp >= 0.88f -> AtlasError
                            !active && rawAmp < 0.02f -> idleBarColor
                            else -> null
                        }

                        if (barColorOverride != null) {
                            drawRoundRect(
                                color = barColorOverride,
                                topLeft = Offset(x, midY - barH / 2f),
                                size = Size(barW, barH),
                                cornerRadius = CornerRadius(barW / 2f, barW / 2f)
                            )
                        } else {
                            drawRoundRect(
                                brush = barBrush,
                                topLeft = Offset(x, midY - barH / 2f),
                                size = Size(barW, barH),
                                cornerRadius = CornerRadius(barW / 2f, barW / 2f)
                            )
                        }
                    }
                }
            }

            // Live dB Telemetry Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    "Live: ${waveState.currentDb} dB • Peak: ${waveState.peakDb} dB",
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = AtlasMonoFont),
                    color = if (waveState.isClipping) AtlasError else MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (onResetPeak != null) {
                    TextButton(
                        onClick = onResetPeak,
                        modifier = Modifier.heightIn(min = 48.dp).testTag("ears_waveform_reset_peak_button")
                    ) {
                        Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Reset Peak")
                    }
                }
            }
        }
    }
}
