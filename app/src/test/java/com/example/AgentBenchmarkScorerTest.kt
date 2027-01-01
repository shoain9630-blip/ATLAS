package com.example

import com.example.core.ai.AgentBenchmarkScorer
import com.example.core.ai.BenchmarkSortKey
import com.example.core.ai.FeedbackRecord
import com.example.core.ai.RoutingTelemetryPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentBenchmarkScorerTest {

    @Test
    fun emptyTelemetryReturnsEmptyScores() {
        assertTrue(AgentBenchmarkScorer.computeScores(emptyList()).isEmpty())
    }

    @Test
    fun computesLatencyThroughputSuccessAndSortsProperly() {
        val points = listOf(
            RoutingTelemetryPoint(
                intent = "CODE",
                selectedAgent = "FastEngineer",
                modelUsed = "gemini-4-hydrogen",
                inputTokensEst = 100,
                outputTokensEst = 200,
                latencyMs = 2000L,
                fallbackUsed = false,
                verificationStatus = "VERIFIED (90%)"
            ),
            RoutingTelemetryPoint(
                intent = "PLAN",
                selectedAgent = "SlowFallback",
                modelUsed = "gemini-3.5-flash-lite",
                inputTokensEst = 40,
                outputTokensEst = 60,
                latencyMs = 8000L,
                fallbackUsed = true,
                verificationStatus = "NEEDS_REVIEW"
            )
        )
        val feedback = listOf(
            FeedbackRecord(agentName = "FastEngineer", intent = "CODE", positive = true),
            FeedbackRecord(agentName = "SlowFallback", intent = "PLAN", positive = false)
        )

        val byScore = AgentBenchmarkScorer.computeScores(points, feedback, BenchmarkSortKey.SCORE)
        assertEquals("FastEngineer", byScore.first().agentName)
        assertTrue(byScore.first().compositeScore > byScore.last().compositeScore)
        assertEquals(100, byScore.first().successRatePercent)
        assertEquals(0, byScore.last().successRatePercent)
        assertEquals(100, byScore.first().feedbackApprovalPercent)
        assertEquals(150.0, byScore.first().throughputTokPerSec, 0.5)

        assertEquals("FastEngineer", AgentBenchmarkScorer.computeScores(points, feedback, BenchmarkSortKey.LATENCY).first().agentName)
        assertEquals("FastEngineer", AgentBenchmarkScorer.computeScores(points, feedback, BenchmarkSortKey.THROUGHPUT).first().agentName)
        assertEquals("FastEngineer", AgentBenchmarkScorer.computeScores(points, feedback, BenchmarkSortKey.SUCCESS).first().agentName)
    }
}
