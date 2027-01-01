package com.example

import com.example.core.ai.DagNodeStatus
import com.example.core.ai.DependencyGraphExecutor
import com.example.core.ai.DependentTaskNode
import com.example.core.ai.LearningFeedbackEngine
import com.example.core.ai.OutputVerificationEngine
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class IntelligenceEnginesTest {

    @get:Rule
    val tempDir = TemporaryFolder()

    @Test
    fun outputVerifierDetectsLeaksFabricationAndUncertainty() {
        val empty = OutputVerificationEngine.verify("hi", "  ")
        assertFalse(empty.passed)

        val leaked = OutputVerificationEngine.verify("key", "Here is sk-1234567890abcdefghijklmnop")
        assertFalse(leaked.passed)
        assertEquals("NEEDS_REVIEW", leaked.statusLabel)

        val fabricated = OutputVerificationEngine.verify("push", "I have successfully pushed to GitHub.", toolsActuallyExecuted = false)
        assertTrue(fabricated.warnings.any { it.contains("external action", ignoreCase = true) })

        val uncertain = OutputVerificationEngine.verify("check", "I'm not sure and possibly it might be wrong due to unclear logs.")
        assertTrue(uncertain.uncertaintyLevel == "MEDIUM" || uncertain.uncertaintyLevel == "HIGH")

        val clean = OutputVerificationEngine.verify("explain flow", "Kotlin Flow emits values sequentially and respects structured concurrency.")
        assertTrue(clean.passed)
        assertEquals("LOW", clean.uncertaintyLevel)
    }

    @Test
    fun dagExecutorHandlesTopologicalOrderCyclesAndReplanning() = runTest {
        val cycleNodes = listOf(
            DependentTaskNode("a", "A", "Agent1", dependsOn = listOf("b")),
            DependentTaskNode("b", "B", "Agent2", dependsOn = listOf("a"))
        )
        val cycleReport = DependencyGraphExecutor.executeWithReplanning(cycleNodes) { _, _, _ -> Result.success("ok") }
        assertTrue(cycleReport.cycleDetected)

        val dag = listOf(
            DependentTaskNode("inspect", "Inspect", "RepoAgent", fallbackAgent = "QUEEN AI"),
            DependentTaskNode("patch", "Patch", "CodeAgent", fallbackAgent = "QUEEN AI", dependsOn = listOf("inspect")),
            DependentTaskNode("verify", "Verify", "TestAgent", fallbackAgent = "BackupTest", dependsOn = listOf("patch"))
        )
        val report = DependencyGraphExecutor.executeWithReplanning(dag) { node, agent, _ ->
            when {
                node.id == "patch" && agent == "CodeAgent" -> Result.failure(RuntimeException("Timeout"))
                node.id == "verify" -> Result.failure(RuntimeException("Persistent failure"))
                else -> Result.success("Done by $agent")
            }
        }
        assertFalse(report.cycleDetected)
        assertEquals(listOf("inspect", "patch", "verify"), report.orderedIds)
        val patchNode = report.nodes.first { it.id == "patch" }
        assertEquals(DagNodeStatus.REPLANNED, patchNode.status)
        assertEquals("QUEEN AI", patchNode.assignedAgent)
        assertEquals(DagNodeStatus.FAILED, report.nodes.first { it.id == "verify" }.status)
    }

    @Test
    fun learningFeedbackPersistsAndCalculatesApprovalRate() {
        val file = File(tempDir.root, "feedback.json")
        val engine = LearningFeedbackEngine(file)
        engine.submitFeedback("QUEEN AI", "CODE", true)
        engine.submitFeedback("QUEEN AI", "CODE", true)
        engine.submitFeedback("QUEEN AI", "CHAT", false)

        assertEquals(66, engine.agentApprovalRate("QUEEN AI"))
        assertEquals(null, engine.agentApprovalRate("Unknown"))

        val reloaded = LearningFeedbackEngine(file)
        assertEquals(3, reloaded.records.value.size)
    }
}
