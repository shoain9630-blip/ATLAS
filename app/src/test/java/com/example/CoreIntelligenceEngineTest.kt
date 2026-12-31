package com.example

import com.example.core.ai.*
import org.junit.Assert.*
import org.junit.Test

class CoreIntelligenceEngineTest {
    @Test fun contextRanksRelevantAndExcludesSensitive() {
        val engine = ContextIntelligenceEngine()
        val docs = listOf(ContextDocument("a", "ATLAS project", "Kotlin reasoning engine", setOf("atlas"), 8), ContextDocument("b", "Secrets", "Kotlin API token", sensitive = true), ContextDocument("c", "Other", "gardening"))
        val result = engine.rank("ATLAS Kotlin engine", docs)
        assertEquals(listOf("a"), result.map { it.document.id })
    }
    @Test fun plannerOrdersDependenciesAndRejectsCycles() {
        val engine = PlanningIntelligenceEngine()
        val valid = engine.validateAndOrder(listOf(PlanStep("b", "Build", setOf("a")), PlanStep("a", "Audit")))
        assertTrue(valid.valid); assertEquals(listOf("a", "b"), valid.orderedSteps.map { it.id })
        assertFalse(engine.validateAndOrder(listOf(PlanStep("a", "A", setOf("b")), PlanStep("b", "B", setOf("a")))).valid)
    }
    @Test fun reasoningAndEvaluationDetectMissingRequirements() {
        assertFalse(AdvancedReasoningEngine().check("done", listOf("verified")).passed)
        assertFalse(SelfEvaluationEngine().evaluate("short", listOf("sources")).passed)
    }
    @Test fun uncertaintyIncreasesWithoutEvidence() {
        val engine = UncertaintyDetectionEngine()
        assertTrue(engine.assess("answer", 0).score > engine.assess("answer", 3, true).score)
    }
    @Test fun learningFeedbackIsBoundedAndRejectsUntrustedCategory() {
        val engine = LearningFeedbackEngine(10)
        engine.record("reasoning", true); engine.record("reasoning", false)
        assertEquals(0L, engine.score("reasoning"))
        try { engine.record("token=secret", true); fail("invalid category accepted") } catch (_: IllegalArgumentException) { }
    }
    @Test fun feedbackSnapshotRestoresBoundedScores() {
        val engine = LearningFeedbackEngine(2)
        engine.restore(mapOf("reasoning" to 15_000L, "planning" to -4L, "bad key!" to 8L))
        assertEquals(10_000L, engine.score("reasoning"))
        assertEquals(-4L, engine.score("planning"))
        assertEquals(0L, engine.score("bad key!"))
    }

    @Test fun errorsRetryOnlyTransientFailuresWithinLimit() {
        val engine = ErrorDetectionCorrectionEngine(1)
        assertTrue(engine.diagnose("HTTP 503 timeout", 0).retryable)
        assertFalse(engine.diagnose("HTTP 503 timeout", 1).retryable)
        assertFalse(engine.diagnose("401 unauthorized", 0).retryable)
        assertEquals(ErrorKind.INVALID_INPUT, engine.diagnose("400 invalid payload").kind)
    }
    @Test fun researchRequiresHttpsAndDeduplicatesSources() = kotlinx.coroutines.test.runTest {
        val provider = KnowledgeResearchProvider { _, _ -> listOf(ResearchEvidence("1", "A", "evidence", "https://example.org/a", 1, .8), ResearchEvidence("2", "Duplicate", "evidence", "https://example.org/a", 1, .7), ResearchEvidence("3", "Unsafe", "evidence", "http://example.org", 1, .9)) }
        val result = KnowledgeResearchEngine(provider).research("query").getOrThrow()
        assertEquals(1, result.size); assertEquals("https://example.org/a", result.single().evidence.single().uri)
    }
    @Test fun plannerRejectsMissingDependenciesAndDuplicateIds() {
        val engine = PlanningIntelligenceEngine()
        assertFalse(engine.validateAndOrder(listOf(PlanStep("a", "A", setOf("missing")))).valid)
        assertFalse(engine.validateAndOrder(listOf(PlanStep("a", "A"), PlanStep("a", "B"))).valid)
    }

    @Test fun uncertaintyAndErrorDiagnosisAreExposedAsActionableSignals() {
        val uncertainty = UncertaintyDetectionEngine().assess("A plausible answer", evidenceCount = 0)
        assertEquals("MEDIUM", uncertainty.level)
        assertTrue(uncertainty.reasons.isNotEmpty())

        val errors = ErrorDetectionCorrectionEngine(maxRetries = 1)
        assertTrue(errors.diagnose("HTTP 503 service unavailable", 0).retryable)
        assertFalse(errors.diagnose("HTTP 401 unauthorized", 0).retryable)
        assertEquals("REQUEST_PERMISSION_OR_REAUTHENTICATE", errors.diagnose("401 unauthorized").safeAction)
    }

    @Test fun learningFeedbackCanBeSnapshottedAndRestored() {
        val first = LearningFeedbackEngine()
        first.record("planning", true)
        first.record("planning", true)
        first.record("reasoning", false)
        val second = LearningFeedbackEngine()
        second.restore(first.snapshot())
        assertEquals(2L, second.score("planning"))
        assertEquals(-1L, second.score("reasoning"))
    }

    @Test fun reasoningFlagsMissingRequiredConstraintsAndForbiddenClaims() {
        val result = AdvancedReasoningEngine().check("The task is complete.", listOf("source links"), listOf("verified externally"))
        assertFalse(result.passed)
        assertEquals(1, result.findings.size)
    }

}
