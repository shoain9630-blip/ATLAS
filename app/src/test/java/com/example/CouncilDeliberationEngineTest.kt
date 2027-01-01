package com.example

import com.example.core.ai.CouncilDeliberationEngine
import com.example.core.ai.DeliberationPhase
import com.example.core.ai.QueenVerdict
import com.example.core.model.AgentDefinition
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CouncilDeliberationEngineTest {

    private fun sampleAgents(): List<AgentDefinition> = listOf(
        AgentDefinition(
            id = "a1",
            name = "Software Architect",
            category = "ARCHITECTURE",
            systemPrompt = "Evaluate modularity.",
            preferredModel = "gemini-4-hydrogen"
        ),
        AgentDefinition(
            id = "a2",
            name = "Security Agent",
            category = "SECURITY",
            systemPrompt = "Evaluate threats.",
            preferredModel = "gemini-4-hydrogen"
        )
    )

    @Test
    fun deliberationRunsAllThreeRoundsAndExportsMarkdown(): Unit = runBlocking {
        var turnCalls = 0
        val engine = CouncilDeliberationEngine(
            turnRunner = { _, prompt, _ ->
                turnCalls++
                if (prompt.contains("Round 1 Statements")) {
                    "Critique: add rate limiting and key rotation." to false
                } else {
                    "Position: keep modular boundaries clear." to (turnCalls == 2)
                }
            },
            verdictRunner = { _, query ->
                QueenVerdict(
                    consensusSummary = "Adopt modular architecture with strict Keystore auth for: $query",
                    confidencePercent = 88,
                    keyAgreements = listOf("Use Keystore AES-256-GCM", "Keep clean module seams"),
                    unresolvedTradeoffs = listOf("Latency vs extra verification"),
                    actionPlan = listOf("Design interface", "Add unit tests"),
                    modelUsed = "gemini-4-hydrogen"
                )
            }
        )

        val result = engine.deliberate(
            query = "How should we isolate plugin credentials?",
            selectedAgents = sampleAgents(),
            includeCrossCritique = true
        )

        assertEquals(DeliberationPhase.COMPLETED, result.phase)
        assertEquals(4, result.statements.size) // 2 agents x 2 rounds
        assertEquals(4, turnCalls)
        assertNotNull(result.verdict)
        assertEquals(88, result.verdict?.confidencePercent)
        assertTrue(result.statements.any { it.fallbackUsed })

        val md = engine.exportTranscriptMarkdown()
        assertTrue(md.contains("# ATLAS CORE Council Deliberation"))
        assertTrue(md.contains("Round 1 — Software Architect"))
        assertTrue(md.contains("Round 2 — Security Agent"))
        assertTrue(md.contains("QUEEN Final Verdict (Confidence 88%)"))
        return@runBlocking
    }

    @Test
    fun parseVerdictJsonClampsConfidenceAndExtractsLists() {
        val raw = """
            {
              "consensusSummary": "Ship incrementally behind feature flag.",
              "confidencePercent": 145,
              "keyAgreements": ["Use canary rollout"],
              "unresolvedTradeoffs": ["Higher config complexity"],
              "actionPlan": ["Add flag", "Monitor errors"]
            }
        """.trimIndent()
        val parsed = CouncilDeliberationEngine.parseVerdictJson(raw, "gemini-4-hydrogen")
        assertEquals("Ship incrementally behind feature flag.", parsed.consensusSummary)
        assertEquals(100, parsed.confidencePercent)
        assertEquals(listOf("Use canary rollout"), parsed.keyAgreements)
        assertEquals(listOf("Add flag", "Monitor errors"), parsed.actionPlan)
    }

    @Test
    fun requiresAtLeastTwoAgentsAndPropagatesErrors(): Unit = runBlocking {
        val engine = CouncilDeliberationEngine(
            turnRunner = { _, _, _ -> throw IllegalStateException("Backend offline") },
            verdictRunner = { _, _ -> error("unreachable") }
        )

        var threw = false
        try {
            engine.deliberate("Solo?", sampleAgents().take(1))
        } catch (_: IllegalArgumentException) {
            threw = true
        }
        assertTrue("Expected guard for < 2 agents", threw)

        val errState = engine.deliberate("Test error?", sampleAgents(), includeCrossCritique = false)
        assertEquals(DeliberationPhase.ERROR, errState.phase)
        assertTrue(errState.errorMessage.orEmpty().contains("Backend offline"))

        engine.reset()
        assertEquals(DeliberationPhase.IDLE, engine.state.value.phase)
        return@runBlocking
    }
}
