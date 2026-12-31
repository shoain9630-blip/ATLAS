package com.example

import com.example.core.tools.AutoDevEngine
import com.example.core.tools.AutoDevSeverity
import org.junit.Assert.*
import org.junit.Test

class AutoDevEngineTest {
    @Test fun reviewFindsCredentialAndRiskyKotlinPatterns() {
        val source = """
            val apiKey = "sk-1234567890abcdefghijklmnop"
            GlobalScope.launch { println("unsafe") }
            val name: String? = null
            println(name!!)
        """.trimIndent()
        val findings = AutoDevEngine.review(source, "Kotlin")
        assertTrue(findings.any { it.ruleId == "SECRET_LITERAL" && it.severity == AutoDevSeverity.ERROR })
        assertTrue(findings.any { it.ruleId == "GLOBAL_SCOPE" })
        assertTrue(findings.any { it.ruleId == "FORCE_UNWRAP" })
    }
    @Test fun safeSlugNormalizesProjectNames() {
        assertEquals("atlas-core-phase-7", AutoDevEngine.safeSlug("ATLAS CORE / Phase 7"))
        assertEquals("new-project", AutoDevEngine.safeSlug(" !!! "))
    }
    @Test fun websiteStarterContainsEntryFiles() {
        val files = AutoDevEngine.starterFiles("Demo Site", "WEBSITE")
        assertTrue(files.containsKey("index.html")); assertTrue(files.containsKey("styles.css")); assertTrue(files.containsKey("app.js"))
        assertTrue(files.getValue("index.html").contains("Demo Site"))
    }
    @Test fun generationPromptIncludesSourceAndHonestVerificationBoundary() {
        val prompt = AutoDevEngine.generationPrompt("DEBUG", "Kotlin", "Fix crash", "throw RuntimeException()")
        assertTrue(prompt.contains("Debug the supplied code")); assertTrue(prompt.contains("throw RuntimeException()"))
        assertTrue(prompt.contains("Do not claim that code was compiled or tested"))
    }
}
