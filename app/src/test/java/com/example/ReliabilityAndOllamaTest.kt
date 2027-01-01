package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.core.ai.AgentConflictResolver
import com.example.core.ai.ConflictCandidate
import com.example.core.ai.DagNodeStatus
import com.example.core.ai.DependencyGraphExecutor
import com.example.core.ai.DependentTaskNode
import com.example.core.ai.LocalOllamaManager
import com.example.core.data.WorkspacePrefsRepository
import com.example.core.security.CrashRecoveryManager
import com.example.core.security.DeviceResourceMonitor
import com.example.core.security.PermissionProfile
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
class ReliabilityAndOllamaTest {

    @get:Rule
    val tempDir = TemporaryFolder()

    @Test
    fun permissionProfilePersistsInDataStore() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = WorkspacePrefsRepository(context)
        repo.setPermissionProfile(PermissionProfile.STRICT_SANDBOX)
        assertEquals(PermissionProfile.STRICT_SANDBOX, repo.permissionProfile.first())
        assertTrue(repo.requireTerminalApproval.first())

        repo.setPermissionProfile(PermissionProfile.FULL_LOCAL_DEV)
        assertEquals(PermissionProfile.FULL_LOCAL_DEV, repo.permissionProfile.first())
        assertFalse(repo.requireTerminalApproval.first())
    }

    @Test
    fun crashRecoveryBreadcrumbRoundTripsAndClears() {
        val file = File(tempDir.root, "atlas_last_crash.json")
        assertNull(CrashRecoveryManager.readCrashFile(file))

        CrashRecoveryManager.recordCrash(
            file = file,
            threadName = "main",
            exceptionType = "IllegalStateException",
            message = "Test crash recovery",
            stackPreview = "at com.example.Main.test(Main.kt:10)"
        )
        val read = CrashRecoveryManager.readCrashFile(file)
        assertNotNull(read)
        assertEquals("IllegalStateException", read!!.exceptionType)
        assertEquals("main", read.threadName)

        CrashRecoveryManager.clearLastCrash(tempDir.root)
        assertNull(CrashRecoveryManager.readCrashFile(file))
    }

    @Test
    fun deviceResourceMonitorReturnsValidMemoryMetrics() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val snap = DeviceResourceMonitor.snapshot(context)
        assertTrue(snap.heapMaxMb > 0L)
        assertTrue(snap.heapPercent in 0..100)
    }

    @Test
    fun ollamaManagerValidatesSecureOrLoopbackUrls() {
        val mgr = LocalOllamaManager()
        assertTrue(mgr.validateBaseUrl("http://127.0.0.1:11434").isSuccess)
        assertTrue(mgr.validateBaseUrl("http://10.0.2.2:11434").isSuccess)
        assertTrue(mgr.validateBaseUrl("https://ollama.example.com").isSuccess)
        assertTrue(mgr.validateBaseUrl("http://public.example.com:11434").isFailure)
        assertTrue(mgr.validateBaseUrl("   ").isFailure)
    }

    @Test
    fun parallelDagWavesAndConflictResolverWorkCorrectly() = runTest {
        val nodes = listOf(
            DependentTaskNode("a", "Task A", "Research"),
            DependentTaskNode("b", "Task B", "Security"),
            DependentTaskNode("c", "Synthesize", "QUEEN AI", dependsOn = listOf("a", "b"))
        )
        val report = DependencyGraphExecutor.executeParallelWaves(nodes) { node, agent, _ ->
            if (node.id == "b" && agent == "Security") Result.failure(RuntimeException("Transient"))
            else Result.success("OK:$agent")
        }
        assertFalse(report.cycleDetected)
        assertTrue(report.summary.contains("2 wave(s)"))
        assertEquals(1, report.replannedCount)
        assertEquals(DagNodeStatus.REPLANNED, report.nodes.first { it.id == "b" }.status)
        assertEquals(DagNodeStatus.COMPLETED, report.nodes.first { it.id == "c" }.status)

        val resolved = AgentConflictResolver.resolve(
            listOf(
                ConflictCandidate("Fallback", "Short guess", false, 80, true),
                ConflictCandidate("Architect", "Verified detailed architecture recommendation covering AES-256-GCM encryption and zero-trust rules.", true, 88, false)
            )
        )
        assertNotNull(resolved)
        assertEquals("Architect", resolved!!.winnerAgent)
        assertEquals(1, resolved.dissentNotes.size)
    }
}
