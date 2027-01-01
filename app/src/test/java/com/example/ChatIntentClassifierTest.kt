package com.example

import com.example.core.ai.ChatIntentClassifier
import com.example.core.ai.IntentLanguageHint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatIntentClassifierTest {

    @Test
    fun hinglishCommandsAreRecognized() {
        val fileCmd = ChatIntentClassifier.classify("ek nayi file banao workspace mein")
        assertEquals("TERMINAL_OPERATIONS", fileCmd.intent)
        assertEquals(IntentLanguageHint.HINGLISH, fileCmd.languageHint)
        assertTrue(fileCmd.recommendedTools.contains("workspace_write"))

        val debugCmd = ChatIntentClassifier.classify("mera kotlin code debug karo error fix karo")
        assertEquals("SOFTWARE_ENGINEERING", debugCmd.intent)
        assertEquals("Debugging Agent", debugCmd.preferredAgentName)
        assertEquals("HIGH", debugCmd.complexity)

        val memoryCmd = ChatIntentClassifier.classify("yeh baat memory mein yaad rakho")
        assertEquals("MEMORY_OPERATION", memoryCmd.intent)
        assertTrue(memoryCmd.recommendedTools.contains("memory_save"))

        val githubCmd = ChatIntentClassifier.classify("mere github repo dikhao aur ci fail check karo")
        assertEquals("GITHUB_OPERATIONS", githubCmd.intent)
        assertEquals("GitHub Agent", githubCmd.preferredAgentName)

        val securityCmd = ChatIntentClassifier.classify("app ka security audit karo aur token leak check karo")
        assertEquals("SECURITY_AUDIT", securityCmd.intent)
        assertEquals("Security Agent", securityCmd.preferredAgentName)

        val imageCmd = ChatIntentClassifier.classify("ek futuristic logo image bana do")
        assertEquals("VISUAL_DESIGN", imageCmd.intent)
        assertEquals("Image Designer", imageCmd.preferredAgentName)

        val researchCmd = ChatIntentClassifier.classify("is website summarize karo aur compare karo")
        assertEquals("RESEARCH_ANALYSIS", researchCmd.intent)

        val automationCmd = ChatIntentClassifier.classify("daily automation chalu karo schedule banao")
        assertEquals("AUTOMATION_PLANNING", automationCmd.intent)

        val planCmd = ChatIntentClassifier.classify("atlas core ka poora mission plan banao")
        assertEquals("COMPLEX_REASONING", planCmd.intent)

        val greeting = ChatIntentClassifier.classify("namaste kaise ho")
        assertEquals("GENERAL_CONVERSATION", greeting.intent)
        assertEquals("QUEEN AI", greeting.preferredAgentName)
        assertTrue(greeting.confidence >= 0.8f)
    }

    @Test
    fun englishCommandsRouteToSpecialistAgents() {
        val sec = ChatIntentClassifier.classify("Perform an OWASP security audit on authentication secrets")
        assertEquals("SECURITY_AUDIT", sec.intent)
        assertEquals("Security Agent", sec.preferredAgentName)
        assertEquals(IntentLanguageHint.ENGLISH, sec.languageHint)

        val code = ChatIntentClassifier.classify("Refactor this Jetpack Compose Kotlin function and write unit tests")
        assertEquals("SOFTWARE_ENGINEERING", code.intent)
        assertEquals("Android Developer", code.preferredAgentName)

        val model = ChatIntentClassifier.classify("Switch fallback model and check Ollama provider health")
        assertEquals("MODEL_DIAGNOSTICS", model.intent)
        assertTrue(model.recommendedTools.contains("model_health_check"))
    }

    @Test
    fun blankPromptFallsBackSafely() {
        val res = ChatIntentClassifier.classify("   ")
        assertEquals("GENERAL_CONVERSATION", res.intent)
        assertEquals("LOW", res.complexity)
        assertEquals("QUEEN AI", res.preferredAgentName)
    }
}
