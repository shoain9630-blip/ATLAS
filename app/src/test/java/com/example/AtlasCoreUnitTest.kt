package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.core.ai.QueenOrchestrator
import com.example.core.ai.MemoryIntelligence
import com.example.core.model.DefaultCatalog
import com.example.core.model.MemoryRecord
import com.example.core.security.GuardianVault
import com.example.core.tools.AtlasTerminalEngine
import com.example.core.tools.BrowserIntelligence
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.nio.file.Files

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AtlasCoreUnitTest {

    @Test
    fun appName_matchesAtlasCore() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertEquals("Atlas Core", context.getString(R.string.app_name))
    }

    @Test
    fun queenOrchestrator_routesCodingAndSecurityProperly() {
        val queen = QueenOrchestrator()
        val agents = DefaultCatalog.seedAgents("uid_test")

        val codeRoute = queen.classifyAndRoute("Debug this Kotlin Compose crash", "AUTO", null, agents)
        assertEquals("SOFTWARE_ENGINEERING", codeRoute.intent)
        assertEquals("Debugging Agent", codeRoute.agentName)
        assertEquals(DefaultCatalog.MODEL_GEMINI_HYDROGEN, codeRoute.selectedModel)

        val secRoute = queen.classifyAndRoute("Audit my auth secret storage", "AUTO", null, agents)
        assertEquals("SECURITY_AUDIT", secRoute.intent)
        assertEquals("Security Agent", secRoute.agentName)

        val simpleRoute = queen.classifyAndRoute("Hi there", "AUTO", null, agents)
        assertEquals(DefaultCatalog.MODEL_GEMINI_FLASH_LITE, simpleRoute.selectedModel)
    }

    @Test
    fun queenOrchestrator_ranksRelevantMemoriesFirst() {
        val queen = QueenOrchestrator()
        val memories = listOf(
            MemoryRecord(id = "1", title = "Groceries", content = "Buy apples and milk", importance = 4L),
            MemoryRecord(id = "2", title = "ATLAS Theme", content = "Obsidian charcoal with cyan accent", tags = listOf("palette", "ui"), importance = 9L)
        )
        val top = queen.selectRelevantMemories("Update cyan palette theme", memories, limit = 1)
        assertEquals("2", top.first().id)
    }

    @Test
    fun memoryIntelligence_extractsOnlyExplicitRememberRequests() {
        assertNull(MemoryIntelligence.extractCandidate("The app should use a cyan theme."))
        val candidate = MemoryIntelligence.extractCandidate("Please remember that I prefer the ATLAS dark cyan interface.")
        assertNotNull(candidate)
        assertEquals("PREFERENCE", candidate!!.category)
        assertEquals(64, candidate.fingerprint.length)
    }

    @Test
    fun memoryIntelligence_detectsNearDuplicates() {
        val candidate = MemoryIntelligence.extractCandidate("Remember that ATLAS uses a dark cyan interface.")!!
        val existing = MemoryRecord(id = "m1", title = "ATLAS theme", content = "ATLAS uses a dark cyan interface", fingerprint = candidate.fingerprint)
        assertEquals("m1", MemoryIntelligence.findDuplicate(candidate, listOf(existing))?.id)
        val similar = MemoryRecord(id = "m2", title = "ATLAS theme", content = "ATLAS uses a dark cyan interface", fingerprint = "different")
        assertEquals("m2", MemoryIntelligence.findDuplicate(candidate, listOf(similar))?.id)
    }

    @Test
    fun memoryIntelligence_enforcesPrivacyAgentAndExpiry() {
        val shared = MemoryRecord(id = "shared", title = "ATLAS theme", content = "cyan interface")
        val privateMemory = MemoryRecord(id = "private", title = "ATLAS theme", content = "cyan interface", privacy = "PRIVATE")
        val agentMemory = MemoryRecord(id = "agent", title = "ATLAS theme", content = "cyan interface", privacy = "AGENT_ONLY", agentId = "coder")
        val expired = MemoryRecord(id = "expired", title = "ATLAS theme", content = "cyan interface", expiresAtEpochMs = 10L)
        val all = listOf(shared, privateMemory, agentMemory, expired)
        val withoutAgent = MemoryIntelligence.retrieve("ATLAS cyan interface", all, nowEpochMs = 20L)
        assertEquals(listOf("shared"), withoutAgent.map { it.id })
        val withAgent = MemoryIntelligence.retrieve("ATLAS cyan interface", all, agentId = "coder", nowEpochMs = 20L)
        assertEquals(setOf("shared", "agent"), withAgent.map { it.id }.toSet())
    }

    @Test
    fun memoryIntelligence_scopesProjectMemoriesButKeepsGlobalKnowledge() {
        val global = MemoryRecord(id = "global", title = "ATLAS", content = "global cyan design")
        val projectA = MemoryRecord(id = "a", title = "ATLAS", content = "cyan design", projectId = "project-a")
        val projectB = MemoryRecord(id = "b", title = "ATLAS", content = "cyan design", projectId = "project-b")
        val found = MemoryIntelligence.retrieve("ATLAS cyan design", listOf(global, projectA, projectB), projectId = "project-a")
        assertEquals(setOf("global", "a"), found.map { it.id }.toSet())
    }

    @Test
    fun guardianVault_blocksLikelySecretsFromMemory() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val vault = GuardianVault(context)
        assertTrue(vault.containsLikelySecret("my key is sk-1234567890abcdefghijklmnop"))
        assertTrue(vault.containsLikelySecret("ghp_123456789012345678901234567890"))
        assertFalse(vault.containsLikelySecret("My preferred color accent is cyan."))
    }

    @Test
    fun terminalEngine_enforcesWorkspaceSandbox() {
        val tempDir: File = Files.createTempDirectory("atlas_sandbox_test").toFile()
        try {
            val engine = AtlasTerminalEngine(tempDir)
            val escape = engine.execute("cd ../../etc", tempDir, emptyList(), emptyList(), 0, 0)
            assertTrue(escape.entry.isError)
            assertEquals(tempDir.canonicalPath, escape.newWorkingDir.canonicalPath)

            val mk = engine.execute("mkdir demo", tempDir, emptyList(), emptyList(), 0, 0)
            assertFalse(mk.entry.isError)

            val wr = engine.execute("write demo/hello.txt ATLAS_OK", tempDir, emptyList(), emptyList(), 0, 0)
            assertFalse(wr.entry.isError)

            val cat = engine.execute("cat demo/hello.txt", tempDir, emptyList(), emptyList(), 0, 0)
            assertEquals("ATLAS_OK", cat.entry.output)
            assertTrue(engine.isDestructiveCommand("rm demo/hello.txt"))
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun browserIntelligence_blocksUnsafeSchemes() {
        assertTrue(BrowserIntelligence.normalizeAndValidateUrl("javascript:alert(1)").isFailure)
        assertTrue(BrowserIntelligence.normalizeAndValidateUrl("file:///etc/passwd").isFailure)
        assertTrue(BrowserIntelligence.normalizeAndValidateUrl("http://example.com").isFailure)
        assertTrue(BrowserIntelligence.normalizeAndValidateUrl("https://developer.android.com").isSuccess)
        assertTrue(BrowserIntelligence.normalizeAndValidateUrl("http://127.0.0.1:11434").isSuccess)
    }
}
