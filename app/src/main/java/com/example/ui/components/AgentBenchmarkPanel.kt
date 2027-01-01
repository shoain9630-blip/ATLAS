package com.example.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.core.ai.AgentBenchmarkScorer
import com.example.core.ai.AgentPerformanceScore
import com.example.core.ai.BenchmarkSortKey
import com.example.core.ai.FeedbackRecord
import com.example.core.ai.RoutingTelemetryPoint
import com.example.ui.theme.AtlasDegraded
import com.example.ui.theme.AtlasError
import com.example.ui.theme.AtlasMonoFont
import com.example.ui.theme.AtlasOperational
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Agent benchmark & performance score comparison view inside Model Center.
 * Evaluates real recorded telemetry: latency, throughput (tok/s), success rate,
 * verification rate, and operator feedback across specialized agents.
 */
@Composable
fun AgentBenchmarkPanel(
    telemetryPoints: List<RoutingTelemetryPoint>,
    feedbackRecords: List<FeedbackRecord>,
    onDispatchRun: () -> Unit
) {
    var sortKey by remember { mutableStateOf(BenchmarkSortKey.SCORE) }
    val scores = remember(telemetryPoints, feedbackRecords, sortKey) {
        AgentBenchmarkScorer.computeScores(telemetryPoints, feedbackRecords, sortKey)
    }

    if (scores.isEmpty()) {
        Column(
            modifier = Modifier.fillMaxSize().padding(top = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            EmptyStatePanel(
                icon = Icons.Outlined.Speed,
                title = "No agent benchmark telemetry yet",
                subtitle = "Send prompts in Chat or run tasks in QUEEN Orchestrator. Real latency, throughput (tok/s), and success rates will appear here automatically."
            )
            Button(
                onClick = onDispatchRun,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("benchmark_dispatch_cta")
            ) {
                Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Open QUEEN Orchestrator")
            }
        }
        return
    }

    val totalRuns = remember(scores) { scores.sumOf { it.runs } }
    val avgLatency = remember(scores) {
        (scores.sumOf { it.avgLatencyMs * it.runs } / totalRuns.coerceAtLeast(1))
    }
    val avgThroughput = remember(scores) { scores.map { it.throughputTokPerSec }.average() }
    val avgSuccess = remember(scores) { scores.map { it.successRatePercent }.average().roundToInt() }

    LazyColumn(
        modifier = Modifier.fillMaxSize().testTag("agent_benchmark_panel"),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(bottom = 24.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                BenchmarkKpi("RUNS", "$totalRuns", Modifier.weight(1f))
                BenchmarkKpi("AVG LAT", "${avgLatency}ms", Modifier.weight(1f))
                BenchmarkKpi("TOK/S", String.format(Locale.US, "%.1f", avgThroughput), Modifier.weight(1f))
                BenchmarkKpi("SUCCESS", "$avgSuccess%", Modifier.weight(1f))
            }
        }

        item {
            AtlasCard(contentPadding = 12.dp) {
                Text("Performance Score Comparison", style = MaterialTheme.typography.titleSmall)
                Text(
                    "Composite Score (0–100) vs Latency, Throughput & Reliability scores",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(10.dp))
                AgentScoreComparisonChart(scores = scores.take(6))
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    LegendDot("Score", MaterialTheme.colorScheme.primary)
                    LegendDot("Latency", AtlasDegraded)
                    LegendDot("Throughput", Color(0xFF3B9BFF))
                    LegendDot("Success", AtlasOperational)
                }
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Sort:", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                BenchmarkSortKey.entries.forEach { key ->
                    FilterChip(
                        selected = sortKey == key,
                        onClick = { sortKey = key },
                        label = { Text(key.label) },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("benchmark_sort_${key.name.lowercase()}")
                    )
                }
            }
        }

        items(scores, key = { it.agentName }) { row ->
            AgentBenchmarkScoreCard(row)
        }
    }
}

@Composable
private fun BenchmarkKpi(label: String, value: String, modifier: Modifier = Modifier) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = MaterialTheme.shapes.medium,
        modifier = modifier
    ) {
        Column(modifier = Modifier.padding(vertical = 8.dp, horizontal = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(
                value,
                style = MaterialTheme.typography.titleSmall.copy(fontFamily = AtlasMonoFont, fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.primary
            )
        }
    }
}

@Composable
private fun LegendDot(label: String, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Canvas(modifier = Modifier.size(8.dp)) { drawCircle(color = color) }
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun AgentScoreComparisonChart(scores: List<AgentPerformanceScore>) {
    val primaryColor = MaterialTheme.colorScheme.primary
    val trackColor = MaterialTheme.colorScheme.surfaceContainerHighest

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        scores.forEach { row ->
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(row.agentName, style = MaterialTheme.typography.labelMedium, maxLines = 1)
                    Text(
                        "Score ${row.compositeScore} • ${String.format(Locale.US, "%.1f", row.throughputTokPerSec)} tok/s",
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = AtlasMonoFont),
                        color = primaryColor
                    )
                }
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(22.dp)
                ) {
                    val values = listOf(
                        row.compositeScore to primaryColor,
                        row.latencyScore to AtlasDegraded,
                        row.throughputScore to Color(0xFF3B9BFF),
                        row.reliabilityScore to AtlasOperational
                    )
                    val barH = (size.height - 6f) / 4f
                    values.forEachIndexed { idx, (pct, clr) ->
                        val top = idx * (barH + 2f)
                        drawRoundRect(
                            color = trackColor,
                            topLeft = Offset(0f, top),
                            size = Size(size.width, barH),
                            cornerRadius = CornerRadius(barH / 2f, barH / 2f)
                        )
                        val w = (pct.coerceIn(0, 100) / 100f) * size.width
                        if (w > 1f) {
                            drawRoundRect(
                                color = clr,
                                topLeft = Offset(0f, top),
                                size = Size(w, barH),
                                cornerRadius = CornerRadius(barH / 2f, barH / 2f)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AgentBenchmarkScoreCard(row: AgentPerformanceScore) {
    val ringColor = when {
        row.compositeScore >= 80 -> AtlasOperational
        row.compositeScore >= 55 -> AtlasDegraded
        else -> AtlasError
    }
    val trackColor = MaterialTheme.colorScheme.surfaceContainerHighest

    AtlasCard(contentPadding = 12.dp) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(modifier = Modifier.size(52.dp), contentAlignment = Alignment.Center) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val stroke = Stroke(width = 5.dp.toPx())
                    drawArc(trackColor, startAngle = 0f, sweepAngle = 360f, useCenter = false, style = stroke)
                    drawArc(
                        ringColor,
                        startAngle = -90f,
                        sweepAngle = (row.compositeScore.coerceIn(0, 100) / 100f) * 360f,
                        useCenter = false,
                        style = stroke
                    )
                }
                Text(
                    "${row.compositeScore}",
                    style = MaterialTheme.typography.titleSmall.copy(fontFamily = AtlasMonoFont, fontWeight = FontWeight.Bold),
                    color = ringColor
                )
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(row.agentName, style = MaterialTheme.typography.titleSmall)
                Text(
                    "${row.runs} run${if (row.runs == 1) "" else "s"} • avg ${row.avgLatencyMs}ms (P95 ${row.p95LatencyMs}ms)",
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = AtlasMonoFont),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    "Throughput: ${String.format(Locale.US, "%.1f", row.throughputTokPerSec)} tok/s • Success: ${row.successRatePercent}% • Verified: ${row.verifiedRatePercent}%",
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = AtlasMonoFont),
                    color = MaterialTheme.colorScheme.onSurface
                )
                row.feedbackApprovalPercent?.let { fb ->
                    Text(
                        "Operator Feedback: $fb% positive",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = ringColor.copy(alpha = 0.14f)
            ) {
                Text(
                    when {
                        row.compositeScore >= 80 -> "FAST"
                        row.compositeScore >= 55 -> "STEADY"
                        else -> "TUNING"
                    },
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = AtlasMonoFont),
                    color = ringColor,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }
        }
    }
}
