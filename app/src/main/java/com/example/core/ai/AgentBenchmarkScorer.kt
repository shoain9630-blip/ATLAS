package com.example.core.ai

import kotlin.math.roundToInt

enum class BenchmarkSortKey(val label: String) {
    SCORE("Score"),
    LATENCY("Latency"),
    THROUGHPUT("Throughput"),
    SUCCESS("Success %")
}

data class AgentPerformanceScore(
    val agentName: String,
    val runs: Int,
    val avgLatencyMs: Long,
    val p95LatencyMs: Long,
    val throughputTokPerSec: Double,
    val successRatePercent: Int,
    val verifiedRatePercent: Int,
    val feedbackApprovalPercent: Int?,
    val totalTokensEst: Int,
    val latencyScore: Int,
    val throughputScore: Int,
    val reliabilityScore: Int,
    val compositeScore: Int
)

/**
 * Pure deterministic scoring engine comparing specialized agents on real telemetry:
 * latency (lower is better), token throughput (tok/s), fallback/verification reliability,
 * and operator thumbs-up/down feedback.
 */
object AgentBenchmarkScorer {
    fun computeScores(
        points: List<RoutingTelemetryPoint>,
        feedback: List<FeedbackRecord> = emptyList(),
        sortBy: BenchmarkSortKey = BenchmarkSortKey.SCORE
    ): List<AgentPerformanceScore> {
        if (points.isEmpty()) return emptyList()

        val rawRows = points.groupBy { it.selectedAgent }.map { (agent, rows) ->
            val lats = rows.map { it.latencyMs.coerceAtLeast(1L) }.sorted()
            val avgLat = lats.average().toLong().coerceAtLeast(1L)
            val p95Idx = (kotlin.math.ceil(0.95 * lats.size).toInt() - 1).coerceIn(0, lats.lastIndex)
            val p95Lat = lats[p95Idx]
            val totalTokens = rows.sumOf { it.totalTokensEst }
            val totalSec = (rows.sumOf { it.latencyMs.coerceAtLeast(10L) } / 1000.0).coerceAtLeast(0.05)
            val tokPerSec = totalTokens / totalSec
            val successPct = ((rows.count { !it.fallbackUsed } * 100) / rows.size).coerceIn(0, 100)
            val verifiedPct = ((rows.count { it.verificationStatus.contains("VERIFIED", ignoreCase = true) } * 100) / rows.size).coerceIn(0, 100)
            val fbRows = feedback.filter { it.agentName == agent }
            val fbPct = if (fbRows.isEmpty()) null else ((fbRows.count { it.positive } * 100) / fbRows.size)

            // Latency score: 100 at <= 250ms, decays smoothly to 15 at >= 10s
            val latencyScore = (100.0 - ((avgLat - 250L).coerceAtLeast(0L) / 115.0)).roundToInt().coerceIn(15, 100)
            // Throughput score: 100 at >= 120 tok/s
            val throughputScore = ((tokPerSec / 120.0) * 100.0).roundToInt().coerceIn(10, 100)
            // Reliability blends non-fallback success + verifier pass rate
            val reliabilityScore = (successPct * 0.55 + verifiedPct * 0.45).roundToInt().coerceIn(0, 100)
            val composite = if (fbPct != null) {
                (reliabilityScore * 0.35 + latencyScore * 0.30 + throughputScore * 0.20 + fbPct * 0.15)
            } else {
                (reliabilityScore * 0.42 + latencyScore * 0.35 + throughputScore * 0.23)
            }.roundToInt().coerceIn(0, 100)

            AgentPerformanceScore(
                agentName = agent,
                runs = rows.size,
                avgLatencyMs = avgLat,
                p95LatencyMs = p95Lat,
                throughputTokPerSec = tokPerSec,
                successRatePercent = successPct,
                verifiedRatePercent = verifiedPct,
                feedbackApprovalPercent = fbPct,
                totalTokensEst = totalTokens,
                latencyScore = latencyScore,
                throughputScore = throughputScore,
                reliabilityScore = reliabilityScore,
                compositeScore = composite
            )
        }

        return when (sortBy) {
            BenchmarkSortKey.SCORE -> rawRows.sortedByDescending { it.compositeScore }
            BenchmarkSortKey.LATENCY -> rawRows.sortedBy { it.avgLatencyMs }
            BenchmarkSortKey.THROUGHPUT -> rawRows.sortedByDescending { it.throughputTokPerSec }
            BenchmarkSortKey.SUCCESS -> rawRows.sortedByDescending { it.successRatePercent }
        }
    }
}
