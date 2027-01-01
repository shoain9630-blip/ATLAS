package com.example.core.ai

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID
import kotlin.math.ceil

data class RoutingTelemetryPoint(
    val id: String = UUID.randomUUID().toString().take(8),
    val timestampMs: Long = System.currentTimeMillis(),
    val intent: String,
    val selectedAgent: String,
    val modelUsed: String,
    val inputTokensEst: Int,
    val outputTokensEst: Int,
    val latencyMs: Long,
    val fallbackUsed: Boolean,
    val verificationStatus: String,
    val confidenceScore: Int = 80,
    val languageHint: String = "ENGLISH"
) {
    val totalTokensEst: Int get() = inputTokensEst + outputTokensEst
}

data class AgentBenchmarkRow(
    val agentName: String,
    val runs: Int,
    val avgLatencyMs: Long,
    val p95LatencyMs: Long,
    val fallbackRatePercent: Int,
    val totalTokensEst: Int,
    val avgConfidence: Int
)

data class TelemetrySummary(
    val totalRuns: Int = 0,
    val totalInputTokensEst: Int = 0,
    val totalOutputTokensEst: Int = 0,
    val avgLatencyMs: Long = 0L,
    val p95LatencyMs: Long = 0L,
    val fallbackRatePercent: Int = 0,
    val verifiedRatePercent: Int = 0,
    val byAgent: List<AgentBenchmarkRow> = emptyList(),
    val byModel: Map<String, Int> = emptyMap()
)

/**
 * Real-time token usage (calibrated char/word estimator when provider omits usage metadata)
 * and latency telemetry tracker for QUEEN routing, Council debates, and Supervisor steps.
 * Persists metrics locally to survive restarts.
 */
class QueenTelemetryTracker(
    private val storageFile: File? = null
) {
    private val _points = MutableStateFlow<List<RoutingTelemetryPoint>>(emptyList())
    val points: StateFlow<List<RoutingTelemetryPoint>> = _points.asStateFlow()

    init {
        loadFromDisk()
    }

    private fun loadFromDisk() {
        val file = storageFile ?: return
        if (!file.exists()) return
        runCatching {
            val arr = JSONArray(file.readText())
            _points.value = (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                RoutingTelemetryPoint(
                    id = o.optString("id"),
                    timestampMs = o.optLong("timestampMs", 0L),
                    intent = o.optString("intent", "GENERAL"),
                    selectedAgent = o.optString("selectedAgent", "QUEEN AI"),
                    modelUsed = o.optString("modelUsed", "gemini-4-hydrogen"),
                    inputTokensEst = o.optInt("inputTokensEst", 0),
                    outputTokensEst = o.optInt("outputTokensEst", 0),
                    latencyMs = o.optLong("latencyMs", 0L),
                    fallbackUsed = o.optBoolean("fallbackUsed", false),
                    verificationStatus = o.optString("verificationStatus", "VERIFIED"),
                    confidenceScore = o.optInt("confidenceScore", 80),
                    languageHint = o.optString("languageHint", "ENGLISH")
                )
            }
        }
    }

    private fun saveToDisk() {
        val file = storageFile ?: return
        runCatching {
            val arr = JSONArray().apply {
                _points.value.takeLast(200).forEach { p ->
                    put(JSONObject().apply {
                        put("id", p.id)
                        put("timestampMs", p.timestampMs)
                        put("intent", p.intent)
                        put("selectedAgent", p.selectedAgent)
                        put("modelUsed", p.modelUsed)
                        put("inputTokensEst", p.inputTokensEst)
                        put("outputTokensEst", p.outputTokensEst)
                        put("latencyMs", p.latencyMs)
                        put("fallbackUsed", p.fallbackUsed)
                        put("verificationStatus", p.verificationStatus)
                        put("confidenceScore", p.confidenceScore)
                        put("languageHint", p.languageHint)
                    })
                }
            }
            file.writeText(arr.toString(2))
        }
    }

    fun record(point: RoutingTelemetryPoint) {
        _points.value = (_points.value + point).takeLast(200)
        saveToDisk()
    }

    fun recordChatRun(
        prompt: String,
        responseText: String,
        intent: String,
        agentName: String,
        modelUsed: String,
        latencyMs: Long,
        fallbackUsed: Boolean,
        verificationStatus: String,
        confidenceScore: Int,
        languageHint: String
    ) {
        record(
            RoutingTelemetryPoint(
                intent = intent,
                selectedAgent = agentName,
                modelUsed = modelUsed,
                inputTokensEst = estimateTokens(prompt),
                outputTokensEst = estimateTokens(responseText),
                latencyMs = latencyMs.coerceAtLeast(1L),
                fallbackUsed = fallbackUsed,
                verificationStatus = verificationStatus,
                confidenceScore = confidenceScore.coerceIn(0, 100),
                languageHint = languageHint
            )
        )
    }

    fun summarize(subset: List<RoutingTelemetryPoint> = _points.value): TelemetrySummary {
        if (subset.isEmpty()) return TelemetrySummary()
        val sortedLatencies = subset.map { it.latencyMs }.sorted()
        val avgLat = sortedLatencies.average().toLong()
        val p95Idx = ((ceil(0.95 * sortedLatencies.size)).toInt() - 1).coerceIn(0, sortedLatencies.lastIndex)
        val p95Lat = sortedLatencies[p95Idx]
        val fallbacks = subset.count { it.fallbackUsed }
        val verified = subset.count { it.verificationStatus.contains("VERIFIED", ignoreCase = true) }

        val byAgent = subset.groupBy { it.selectedAgent }.map { (agent, rows) ->
            val lats = rows.map { it.latencyMs }.sorted()
            val idx = ((ceil(0.95 * lats.size)).toInt() - 1).coerceIn(0, lats.lastIndex)
            AgentBenchmarkRow(
                agentName = agent,
                runs = rows.size,
                avgLatencyMs = lats.average().toLong(),
                p95LatencyMs = lats[idx],
                fallbackRatePercent = (rows.count { it.fallbackUsed } * 100) / rows.size,
                totalTokensEst = rows.sumOf { it.totalTokensEst },
                avgConfidence = rows.map { it.confidenceScore }.average().toInt()
            )
        }.sortedByDescending { it.runs }

        val byModel = subset.groupingBy { it.modelUsed }.eachCount()

        return TelemetrySummary(
            totalRuns = subset.size,
            totalInputTokensEst = subset.sumOf { it.inputTokensEst },
            totalOutputTokensEst = subset.sumOf { it.outputTokensEst },
            avgLatencyMs = avgLat,
            p95LatencyMs = p95Lat,
            fallbackRatePercent = (fallbacks * 100) / subset.size,
            verifiedRatePercent = (verified * 100) / subset.size,
            byAgent = byAgent,
            byModel = byModel
        )
    }

    fun clear() {
        _points.value = emptyList()
        storageFile?.delete()
    }

    companion object {
        /**
         * Conservative token estimator (~4 chars per token blended with word count).
         */
        fun estimateTokens(text: String): Int {
            if (text.isBlank()) return 0
            val byChars = ceil(text.length / 4.0).toInt()
            val words = text.trim().split(Regex("\\s+")).size
            val byWords = ceil(words * 1.3).toInt()
            return maxOf(byChars, byWords).coerceAtLeast(1)
        }
    }
}
