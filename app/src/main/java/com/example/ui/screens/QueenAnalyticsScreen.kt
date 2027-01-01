package com.example.ui.screens

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.core.ai.AgentBenchmarkRow
import com.example.core.ai.RoutingTelemetryPoint
import com.example.core.model.AtlasDestination
import com.example.ui.AtlasViewModel
import com.example.ui.components.AtlasCard
import com.example.ui.components.EmptyStatePanel
import com.example.ui.theme.*

/**
 * Native Jetpack Compose Canvas analytics dashboard for QUEEN agent routing:
 * latency trends, token usage (calibrated estimates), fallback ratio, agent
 * benchmarking, learning feedback, and decrypted JSON/Markdown log export.
 * (Recharts is React/JS web-only; rendered natively here for Android.)
 */
@Composable
fun QueenAnalyticsScreen(viewModel: AtlasViewModel) {
    BackHandler { viewModel.navigateTo(AtlasDestination.HOME) }
    val context = LocalContext.current
    val allPoints by viewModel.telemetryPoints.collectAsStateWithLifecycle()
    val feedback by viewModel.learningFeedback.collectAsStateWithLifecycle()

    var filterMode by remember { mutableStateOf("ALL") }
    var selectedPointIdx by remember { mutableStateOf<Int?>(null) }
    var redactSecrets by remember { mutableStateOf(true) }
    var pendingExportAction by remember { mutableStateOf<Pair<String, String>?>(null) } // (type, format)

    val filteredPoints = remember(allPoints, filterMode) {
        when (filterMode) {
            "LAST_10" -> allPoints.takeLast(10)
            "LAST_25" -> allPoints.takeLast(25)
            "FALLBACKS" -> allPoints.filter { it.fallbackUsed }
            else -> allPoints
        }
    }
    val summary = remember(filteredPoints) {
        viewModel.telemetryTracker.summarize(filteredPoints)
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(vertical = 10.dp)
    ) {
        item {
            AtlasCard(contentPadding = 12.dp) {
                Text("QUEEN Routing & Telemetry Analytics", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Native Compose Canvas charts (Recharts is web-only). Token counts are calibrated estimates when provider omits usage metadata.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf("ALL" to "All Runs", "LAST_10" to "Last 10", "LAST_25" to "Last 25", "FALLBACKS" to "Fallbacks Only").forEach { (id, label) ->
                        FilterChip(
                            selected = filterMode == id,
                            onClick = { filterMode = id; selectedPointIdx = null },
                            label = { Text(label) },
                            modifier = Modifier.heightIn(min = 48.dp)
                        )
                    }
                }
            }
        }

        // KPI Summary Strip
        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AnalyticsKpiCard("RUNS", summary.totalRuns.toString(), "${summary.verifiedRatePercent}% verified", Modifier.weight(1f))
                AnalyticsKpiCard(
                    "TOKENS (EST)",
                    (summary.totalInputTokensEst + summary.totalOutputTokensEst).toString(),
                    "${summary.totalInputTokensEst} in / ${summary.totalOutputTokensEst} out",
                    Modifier.weight(1f)
                )
            }
            Spacer(Modifier.height(8.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AnalyticsKpiCard("AVG LATENCY", "${summary.avgLatencyMs}ms", "P95: ${summary.p95LatencyMs}ms", Modifier.weight(1f))
                AnalyticsKpiCard("FALLBACKS", "${summary.fallbackRatePercent}%", "${summary.byModel.size} models", Modifier.weight(1f), warn = summary.fallbackRatePercent > 25)
            }
        }

        if (filteredPoints.isEmpty()) {
            item {
                EmptyStatePanel(
                    icon = Icons.Outlined.Analytics,
                    title = "No routing telemetry yet",
                    subtitle = "Send a message in Central Chat or run a Council debate to populate live latency, token estimates, and model routing charts."
                )
            }
        } else {
            // 1. Latency Trend Line + Area Chart
            item {
                AtlasCard(contentPadding = 14.dp) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Latency Trend (ms)", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                        Text("Tap point", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    }
                    Spacer(Modifier.height(8.dp))
                    LatencyAreaChart(
                        points = filteredPoints,
                        p95LatencyMs = summary.p95LatencyMs,
                        selectedIndex = selectedPointIdx,
                        onSelect = { selectedPointIdx = it }
                    )
                    selectedPointIdx?.let { idx ->
                        filteredPoints.getOrNull(idx)?.let { p ->
                            Spacer(Modifier.height(8.dp))
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    "#${idx + 1} • ${p.selectedAgent} (${p.modelUsed}) • ${p.latencyMs}ms • ${p.totalTokensEst} tok est${if (p.fallbackUsed) " • FALLBACK" else ""}",
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = AtlasMonoFont),
                                    color = if (p.fallbackUsed) AtlasDegraded else MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.padding(8.dp)
                                )
                            }
                        }
                    }
                }
            }

            // 2. Stacked Token Usage Bar Chart by Agent
            item {
                AtlasCard(contentPadding = 14.dp) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Token Usage by Agent (Est.)", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                        Text("Cyan=In • Silver=Out", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Spacer(Modifier.height(10.dp))
                    TokenStackedBarChart(points = filteredPoints)
                }
            }

            // 3. Routing & Fallback Donut Chart
            item {
                AtlasCard(contentPadding = 14.dp) {
                    Text("Model Routing & Fallback Split", style = MaterialTheme.typography.titleSmall)
                    Spacer(Modifier.height(10.dp))
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        FallbackDonutChart(
                            fallbackPercent = summary.fallbackRatePercent,
                            modifier = Modifier.size(96.dp)
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.weight(1f)) {
                            Text("Primary: ${100 - summary.fallbackRatePercent}%", style = MaterialTheme.typography.bodySmall, color = AtlasCyanBright)
                            Text("Fallback: ${summary.fallbackRatePercent}%", style = MaterialTheme.typography.bodySmall, color = AtlasDegraded)
                            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
                            summary.byModel.entries.take(4).forEach { (model, count) ->
                                Text("$model: $count runs", style = MaterialTheme.typography.labelSmall.copy(fontFamily = AtlasMonoFont))
                            }
                        }
                    }
                }
            }

            // 4. Agent Benchmarking Rows
            item {
                Text("Agent Benchmarking (${summary.byAgent.size})", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            }
            items(summary.byAgent, key = { it.agentName }) { row ->
                BenchmarkRowCard(row, feedbackApproval = viewModel.feedbackEngine.agentApprovalRate(row.agentName))
            }
        }

        // 5. Decrypted Log & Transcript Export Hub
        item {
            AtlasCard(contentPadding = 14.dp) {
                Text("Export Decrypted Logs & Transcripts", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Decrypts locally stored AES-256-GCM log archive on demand and exports clean JSON or Markdown to /workspace/exports/ + Share Sheet.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = redactSecrets, onCheckedChange = { redactSecrets = it })
                    Text("Redact likely API keys/tokens (recommended)", style = MaterialTheme.typography.bodySmall)
                }
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { pendingExportAction = "LOGS" to "json" },
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("export_logs_json_btn")
                    ) { Text("Logs JSON") }
                    OutlinedButton(
                        onClick = { pendingExportAction = "LOGS" to "md" },
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("export_logs_md_btn")
                    ) { Text("Logs MD") }
                }
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(
                        onClick = { pendingExportAction = "COUNCIL" to "json" },
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                    ) { Text("Council JSON") }
                    OutlinedButton(
                        onClick = { pendingExportAction = "COUNCIL" to "md" },
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                    ) { Text("Council MD") }
                }
                Spacer(Modifier.height(6.dp))
                OutlinedButton(
                    onClick = { pendingExportAction = "TELEMETRY" to "json" },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                ) { Text("Export Telemetry JSON") }
                if (feedback.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "Operator Feedback Logged: ${feedback.count { it.positive }} positive / ${feedback.count { !it.positive }} negative",
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = AtlasMonoFont),
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }
        item { Spacer(Modifier.height(20.dp)) }
    }

    pendingExportAction?.let { (kind, fmt) ->
        AlertDialog(
            onDismissRequest = { pendingExportAction = null },
            title = { Text("Confirm Decrypted Export") },
            text = {
                Text(
                    "This exports $kind as .$fmt in readable plaintext to /workspace/exports/ and opens the Share Sheet." +
                        if (redactSecrets) " Secret redaction is ENABLED." else " WARNING: Secret redaction is DISABLED."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val result = when (kind) {
                        "LOGS" -> viewModel.exportDecryptedExecutionLogs(fmt, redactSecrets)
                        "COUNCIL" -> viewModel.exportCouncilDeliberationBundle(fmt, redactSecrets)
                        else -> viewModel.exportTelemetryBundle()
                    }
                    result.onSuccess { bundle ->
                        context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                            type = if (fmt == "json") "application/json" else "text/markdown"
                            putExtra(Intent.EXTRA_TEXT, bundle.content.take(50000))
                        }, "Share $kind (.$fmt)"))
                    }
                    pendingExportAction = null
                }) { Text("Decrypt & Export") }
            },
            dismissButton = { TextButton(onClick = { pendingExportAction = null }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun AnalyticsKpiCard(
    label: String,
    value: String,
    sub: String,
    modifier: Modifier = Modifier,
    warn: Boolean = false
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, if (warn) AtlasDegraded.copy(alpha = 0.6f) else MaterialTheme.colorScheme.outline.copy(alpha = 0.55f)),
        modifier = modifier
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(
                value,
                style = MaterialTheme.typography.titleLarge.copy(fontFamily = AtlasMonoFont, fontWeight = FontWeight.Bold),
                color = if (warn) AtlasDegraded else MaterialTheme.colorScheme.primary
            )
            Text(sub, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun LatencyAreaChart(
    points: List<RoutingTelemetryPoint>,
    p95LatencyMs: Long,
    selectedIndex: Int?,
    onSelect: (Int) -> Unit
) {
    val lineColor = AtlasCyanBright
    val gridColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f)
    val warnColor = AtlasDegraded

    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(160.dp)
            .pointerInput(points.size) {
                detectTapGestures { offset ->
                    if (points.isNotEmpty()) {
                        val step = if (points.size == 1) size.width.toFloat() else size.width.toFloat() / (points.size - 1)
                        val idx = ((offset.x / step) + 0.5f).toInt().coerceIn(0, points.lastIndex)
                        onSelect(idx)
                    }
                }
            }
    ) {
        val maxVal = (points.maxOfOrNull { it.latencyMs } ?: 100L).coerceAtLeast(100L).toFloat()
        val padTop = 14f
        val padBottom = 14f
        val h = size.height - padTop - padBottom

        // Horizontal gridlines
        for (i in 0..3) {
            val y = padTop + (h * i / 3f)
            drawLine(gridColor, Offset(0f, y), Offset(size.width, y), strokeWidth = 1f)
        }
        // P95 dashed reference line
        val p95Y = padTop + h * (1f - (p95LatencyMs / maxVal).coerceIn(0f, 1f))
        drawLine(warnColor.copy(alpha = 0.55f), Offset(0f, p95Y), Offset(size.width, p95Y), strokeWidth = 2f)

        val linePath = Path()
        val areaPath = Path()
        points.forEachIndexed { idx, p ->
            val x = if (points.size == 1) size.width / 2f else (size.width * idx / (points.size - 1))
            val y = padTop + h * (1f - (p.latencyMs / maxVal).coerceIn(0f, 1f))
            if (idx == 0) {
                linePath.moveTo(x, y)
                areaPath.moveTo(x, size.height - padBottom)
                areaPath.lineTo(x, y)
            } else {
                linePath.lineTo(x, y)
                areaPath.lineTo(x, y)
            }
        }
        areaPath.lineTo(size.width, size.height - padBottom)
        areaPath.close()

        drawPath(
            areaPath,
            brush = Brush.verticalGradient(listOf(lineColor.copy(alpha = 0.35f), Color.Transparent))
        )
        drawPath(linePath, color = lineColor, style = Stroke(width = 4f, cap = StrokeCap.Round))

        points.forEachIndexed { idx, p ->
            val x = if (points.size == 1) size.width / 2f else (size.width * idx / (points.size - 1))
            val y = padTop + h * (1f - (p.latencyMs / maxVal).coerceIn(0f, 1f))
            val dotColor = if (p.fallbackUsed) warnColor else lineColor
            val radius = if (selectedIndex == idx) 10f else 5.5f
            drawCircle(dotColor, radius = radius, center = Offset(x, y))
        }
    }
}

@Composable
private fun TokenStackedBarChart(points: List<RoutingTelemetryPoint>) {
    val grouped = remember(points) {
        points.groupBy { it.selectedAgent }
            .map { (name, list) ->
                Triple(name, list.sumOf { it.inputTokensEst }, list.sumOf { it.outputTokensEst })
            }
            .sortedByDescending { it.second + it.third }
            .take(5)
    }
    val maxTokens = (grouped.maxOfOrNull { it.second + it.third } ?: 1).coerceAtLeast(1).toFloat()

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        grouped.forEach { (agent, inTok, outTok) ->
            val inRatio = inTok / maxTokens
            val outRatio = outTok / maxTokens
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(agent, style = MaterialTheme.typography.labelSmall, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${inTok + outTok} tok", style = MaterialTheme.typography.labelSmall.copy(fontFamily = AtlasMonoFont), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Spacer(Modifier.height(3.dp))
                Canvas(modifier = Modifier.fillMaxWidth().height(12.dp)) {
                    val inW = size.width * inRatio
                    val outW = size.width * outRatio
                    drawRoundRect(
                        color = AtlasSurfaceVariantFallback,
                        cornerRadius = CornerRadius(6f, 6f),
                        size = size
                    )
                    if (inW > 0f) {
                        drawRoundRect(
                            color = AtlasCyanBright,
                            cornerRadius = CornerRadius(6f, 6f),
                            size = Size(inW, size.height)
                        )
                    }
                    if (outW > 0f) {
                        drawRoundRect(
                            color = AtlasMutedSilver,
                            topLeft = Offset(inW, 0f),
                            cornerRadius = CornerRadius(6f, 6f),
                            size = Size(outW.coerceAtMost(size.width - inW), size.height)
                        )
                    }
                }
            }
        }
    }
}

private val AtlasSurfaceVariantFallback = Color(0xFF1E262F)

@Composable
private fun FallbackDonutChart(fallbackPercent: Int, modifier: Modifier = Modifier) {
    val fbSweep = (fallbackPercent.coerceIn(0, 100) / 100f) * 360f
    val okSweep = 360f - fbSweep
    Canvas(modifier = modifier) {
        val stroke = Stroke(width = 16f, cap = StrokeCap.Butt)
        if (okSweep > 0f) {
            drawArc(
                color = AtlasCyanBright,
                startAngle = -90f,
                sweepAngle = okSweep,
                useCenter = false,
                style = stroke
            )
        }
        if (fbSweep > 0f) {
            drawArc(
                color = AtlasDegraded,
                startAngle = -90f + okSweep,
                sweepAngle = fbSweep,
                useCenter = false,
                style = stroke
            )
        }
    }
}

@Composable
private fun BenchmarkRowCard(row: AgentBenchmarkRow, feedbackApproval: Int?) {
    AtlasCard(contentPadding = 12.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(row.agentName, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            Text("${row.runs} runs", style = MaterialTheme.typography.labelSmall.copy(fontFamily = AtlasMonoFont), color = MaterialTheme.colorScheme.primary)
        }
        Spacer(Modifier.height(4.dp))
        Text(
            "Avg ${row.avgLatencyMs}ms • P95 ${row.p95LatencyMs}ms • FB ${row.fallbackRatePercent}% • ${row.totalTokensEst} tok est • Conf ${row.avgConfidence}%" +
                (feedbackApproval?.let { " • Approval $it%" } ?: ""),
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = AtlasMonoFont),
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
