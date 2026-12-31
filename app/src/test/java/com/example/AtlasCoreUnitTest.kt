package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.core.ai.QueenOrchestrator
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
    fun queenOrchestrator_doesNotConfuseModelResponseWithIndependentVerification() {
        val queen = QueenOrchestrator()
        assertEquals(
            "RESPONSE_RECEIVED_UNVERIFIED",
            queen.verificationStatusForResponse("A non-empty answer", false, "model-a")
        )
        assertEquals(
            "RESPONSE_RECEIVED_UNVERIFIED (FALLBACK: model-b)",
            queen.verificationStatusForResponse("Fallback answer", true, "model-b")
        )
        assertEquals(
            "FAILED_EMPTY_RESPONSE",
            queen.verificationStatusForResponse("  ", false, "model-a")
        )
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
    fun guardianVault_encryptsRotatesAndDeletesProviderCredentials() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val vault = GuardianVault(context)
        val slot = "provider_api_key_vault_test"
        val prefs = context.getSharedPreferences("atlas_guardian_vault_encrypted", Context.MODE_PRIVATE)
        vault.removeSecret(slot)

        val firstSecret = "atlas-provider-secret-version-one"
        assertTrue(vault.putSecret(slot, firstSecret).isSuccess)
        val firstCiphertext = prefs.getString(slot, null)
        assertNotNull(firstCiphertext)
        assertNotEquals(firstSecret, firstCiphertext)
        assertEquals(firstSecret, vault.getSecret(slot))

        val rotatedSecret = "atlas-provider-secret-version-two"
        assertTrue(vault.putSecret(slot, rotatedSecret).isSuccess)
        val rotatedCiphertext = prefs.getString(slot, null)
        assertNotNull(rotatedCiphertext)
        assertNotEquals(rotatedSecret, rotatedCiphertext)
        assertNotEquals(firstCiphertext, rotatedCiphertext)
        assertEquals(rotatedSecret, vault.getSecret(slot))

        vault.removeSecret(slot)
        assertFalse(vault.hasSecret(slot))
        assertNull(vault.getSecret(slot))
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
