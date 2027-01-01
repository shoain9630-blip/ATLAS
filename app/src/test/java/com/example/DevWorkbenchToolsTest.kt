package com.example

import com.example.core.tools.AtlasTerminalEngine
import com.example.core.tools.BrowserIntelligence
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class DevWorkbenchToolsTest {

    @Test
    fun terminalDeveloperCommandsWorkInsideSandbox() {
        val root = Files.createTempDirectory("atlas_dev_term_test").toFile()
        try {
            val engine = AtlasTerminalEngine(root)
            var dir = root

            fun run(cmd: String) = engine.execute(
                rawCommand = cmd,
                currentDir = dir,
                agents = emptyList(),
                providers = emptyList(),
                memoryCount = 3,
                missionCount = 2
            ).also { dir = it.newWorkingDir }.entry

            // env
            val envOut = run("env")
            assertFalse(envOut.isError)
            assertTrue(envOut.output.contains("WORKSPACE=/workspace"))

            // write & wc & head & tail & grep
            val f1 = root.resolve("notes.txt")
            f1.writeText("alpha line\nbeta target\ngamma line\ndelta target\n")

            val wcOut = run("wc notes.txt")
            assertFalse(wcOut.isError)
            assertTrue(wcOut.output.contains("words"))

            val headOut = run("head notes.txt 2")
            assertFalse(headOut.isError)
            assertTrue(headOut.output.contains("alpha line"))
            assertFalse(headOut.output.contains("delta target"))

            val tailOut = run("tail notes.txt 1")
            assertFalse(tailOut.isError)
            assertTrue(tailOut.output.contains("delta target"))

            val grepOut = run("grep target notes.txt")
            assertFalse(grepOut.isError)
            assertTrue(grepOut.output.contains("2: beta target"))
            assertTrue(grepOut.output.contains("4: delta target"))

            // cp, diff, find, tree, mv
            val cpOut = run("cp notes.txt copy.txt")
            assertFalse(cpOut.isError)
            assertEquals("Files are identical.", run("diff notes.txt copy.txt").output)

            root.resolve("copy.txt").writeText("alpha line\nbeta changed\n")
            val diffOut = run("diff notes.txt copy.txt")
            assertTrue(diffOut.output.contains("-2: beta target"))
            assertTrue(diffOut.output.contains("+2: beta changed"))

            assertTrue(run("find copy").output.contains("copy.txt"))
            assertTrue(run("tree").output.contains("notes.txt"))

            val mvOut = run("mv copy.txt archive/moved.txt")
            assertFalse(mvOut.isError)
            assertTrue(root.resolve("archive/moved.txt").exists())
            assertFalse(root.resolve("copy.txt").exists())

            // git redirects to Universal Repo Connector
            val gitOut = run("git status")
            assertTrue(gitOut.output.contains("Universal Repo Connector"))

            // Sandbox escape remains blocked
            val escape = run("grep secret ../../etc/passwd")
            assertTrue(escape.isError)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun browserIntelligenceBlocksUnsafeSchemesAndBuildsDevToolsScripts() {
        assertTrue(BrowserIntelligence.normalizeAndValidateUrl("javascript:alert(1)").isFailure)
        assertTrue(BrowserIntelligence.normalizeAndValidateUrl("file:///etc/passwd").isFailure)
        assertTrue(BrowserIntelligence.normalizeAndValidateUrl("data:text/html,hi").isFailure)
        assertEquals(
            "https://developer.android.com",
            BrowserIntelligence.normalizeAndValidateUrl("developer.android.com").getOrNull()
        )
        assertEquals(
            "http://127.0.0.1:8080/app",
            BrowserIntelligence.normalizeAndValidateUrl("http://127.0.0.1:8080/app").getOrNull()
        )

        val domScript = BrowserIntelligence.DOM_INSPECT_SCRIPT
        assertTrue(domScript.contains("document.querySelectorAll('h1,h2,h3')"))
        assertTrue(domScript.contains("elementCount"))

        val selectorScript = BrowserIntelligence.buildSelectorQueryScript("div.card'test")
        assertTrue(selectorScript.contains("\\'"))

        val summary = BrowserIntelligence.parseSimpleSummary("Docs", "https://example.com", 42, 5, 2, 1)
        assertTrue(summary.contains("42 nodes"))
        assertTrue(summary.contains("5 links"))
    }
}
