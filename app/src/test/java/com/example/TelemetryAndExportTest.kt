package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.core.ai.CouncilSessionState
import com.example.core.ai.CouncilStatement
import com.example.core.ai.DeliberationPhase
import com.example.core.ai.QueenTelemetryTracker
import com.example.core.ai.QueenVerdict
import com.example.core.ai.SupervisorLog
import com.example.core.model.AuditLog
import com.example.core.security.AtlasExportEngine
import com.example.core.security.GuardianVault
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
class TelemetryAndExportTest {

    @get:Rule
    val tempDir = TemporaryFolder()

    @Test
    fun telemetryTrackerEstimatesTokensPersistsAndComputesP95() {
        val file = File(tempDir.root, "telemetry.json")
        val tracker = QueenTelemetryTracker(file)

        assertEquals(0, QueenTelemetryTracker.estimateTokens("   "))
        assertTrue(QueenTelemetryTracker.estimateTokens("Analyze Kotlin coroutine cancellation safely") >= 5)

        tracker.recordChatRun("p1", "resp one", "CODE", "Engineer", "gemini-4-hydrogen", 120L, false, "VERIFIED (88%)", 88, "ENGLISH")
        tracker.recordChatRun("p2", "resp two", "CODE", "Engineer", "gemini-3.5-flash-lite", 480L, true, "VERIFIED (FALLBACK • 76%)", 76, "HINGLISH")
        tracker.recordChatRun("p3", "resp three", "CHAT", "QUEEN AI", "gemini-4-hydrogen", 200L, false, "VERIFIED (90%)", 90, "ENGLISH")

        val summary = tracker.summarize()
        assertEquals(3, summary.totalRuns)
        assertEquals(480L, summary.p95LatencyMs)
        assertEquals(33, summary.fallbackRatePercent)
        assertEquals(100, summary.verifiedRatePercent)
        assertEquals("Engineer", summary.byAgent.first().agentName)

        val reloaded = QueenTelemetryTracker(file)
        assertEquals(3, reloaded.points.value.size)
    }

    @Test
    fun exportEngineRedactsSecretsAndExportsJsonAndMarkdown() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val vault = GuardianVault(context)
        val exporter = AtlasExportEngine(vault, tempDir.root)

        val fakeSecret = "sk-1234567890abcdefghijklmnop"
        val supLogs = listOf(
            SupervisorLog(id = "l1", taskId = "t1", level = "INFO", tag = "QUEEN", message = "Used key $fakeSecret", timestampMs = 1700000000000L)
        )
        val auditLogs = listOf(
            AuditLog(id = "a1", category = "SECURITY", severity = "INFO", title = "Check", detail = "Token ghp_abcdefghijklmnopqrstuv1234", status = "OK")
        )

        val jsonRedacted = exporter.buildExecutionLogsJson(supLogs, auditLogs, redact = true)
        assertFalse(jsonRedacted.contains(fakeSecret))
        assertFalse(jsonRedacted.contains("ghp_abcdefghijklmnopqrstuv1234"))
        assertTrue(jsonRedacted.contains("[REDACTED_SECRET]"))

        val md = exporter.buildExecutionLogsMarkdown(supLogs, auditLogs, redact = true)
        assertTrue(md.contains("# ATLAS CORE — Decrypted Execution & Audit Logs"))
        assertFalse(md.contains(fakeSecret))

        val archiveRes = exporter.saveEncryptedLogArchive(supLogs, auditLogs)
        assertTrue(archiveRes.isSuccess)
        val decrypted = exporter.decryptStoredLogArchive()
        assertTrue(decrypted.isSuccess)
        assertTrue(decrypted.getOrThrow().contains("supervisorLogs"))

        val council = CouncilSessionState(
            query = "Choose database",
            phase = DeliberationPhase.COMPLETED,
            participatingAgents = listOf("Architect", "Security"),
            statements = listOf(
                CouncilStatement("s1", 1, "Architect", "ENGINEERING", "PROPOSE", "Use encrypted local cache", "gemini-4-hydrogen", false, 100L)
            ),
            verdict = QueenVerdict(
                consensusSummary = "Consensus reached",
                confidencePercent = 89,
                keyAgreements = listOf("Use AES-GCM"),
                unresolvedTradeoffs = listOf("Sync latency"),
                actionPlan = listOf("Step 1"),
                modelUsed = "gemini-4-hydrogen"
            )
        )
        val councilJson = exporter.buildCouncilTranscriptJson(council, redact = true)
        val councilMd = exporter.buildCouncilTranscriptMarkdown(council, redact = true)
        assertTrue(councilJson.contains("Consensus reached"))
        assertTrue(councilMd.contains("## QUEEN Final Verdict (89% confidence)"))
    }
}
