package com.example.core.tools

import java.util.Locale

enum class AutoDevSeverity { ERROR, WARNING, INFO }
data class AutoDevFinding(val severity: AutoDevSeverity, val ruleId: String, val title: String, val detail: String, val line: Int)

/** Deterministic heuristic checks and starter-file helpers; not a compiler or full SAST engine. */
object AutoDevEngine {
    private val secretPatterns = listOf(
        Regex("""(?i)(?:api[_-]?key|access[_-]?token|password|client[_-]?secret)\s*[:=]\s*["'][^"'\r\n]{8,}["']"""),
        Regex("""\b(?:ghp|github_pat|sk)-[A-Za-z0-9_]{18,}\b""")
    )

    fun safeSlug(value: String): String =
        value.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]+"), "-").trim('-').take(48).ifBlank { "new-project" }

    fun review(source: String, language: String): List<AutoDevFinding> {
        if (source.isBlank()) return listOf(AutoDevFinding(AutoDevSeverity.INFO, "EMPTY_SOURCE", "No source to review", "Paste source code before running the review.", 1))
        val findings = mutableListOf<AutoDevFinding>()
        fun add(rule: String, severity: AutoDevSeverity, title: String, detail: String, match: MatchResult) {
            findings += AutoDevFinding(severity, rule, title, detail, source.take(match.range.first).count { it == '\n' } + 1)
        }
        secretPatterns.forEach { pattern -> pattern.findAll(source).forEach {
            add("SECRET_LITERAL", AutoDevSeverity.ERROR, "Possible hard-coded credential", "Move credentials to a secure secret store; rotate any credential that was committed.", it)
        } }
        val checks = listOf(
            Triple(Regex("""\bGlobalScope\b"""), "GLOBAL_SCOPE", "Unstructured coroutine scope", "Prefer lifecycle- or task-owned coroutine scopes so work can be cancelled."),
            Triple(Regex("""\bcatch\s*\(\s*\w+\s*:\s*Exception\s*\)"""), "BROAD_CATCH", "Broad exception handling", "Handle expected failures explicitly and preserve cancellation."),
            Triple(Regex("""\bRuntime\.getRuntime\(\)\.exec\s*\("""), "PROCESS_EXEC", "Direct process execution", "Review command boundaries, arguments, permissions and approval."),
            Triple(Regex("""\bProcessBuilder\s*\("""), "PROCESS_BUILDER", "External process launch", "Constrain executable paths and never pass untrusted text as shell input."),
            Triple(Regex("""\bTODO\b|\bFIXME\b"""), "TODO_MARKER", "Unfinished work marker", "Track this item and ensure it does not leave a required path incomplete.")
        )
        checks.forEach { (pattern, rule, title, detail) -> pattern.findAll(source).forEach {
            add(rule, if (rule == "TODO_MARKER") AutoDevSeverity.INFO else AutoDevSeverity.WARNING, title, detail, it)
        } }
        if (language.equals("Kotlin", ignoreCase = true)) Regex("""(?<![=!])!!""").findAll(source).forEach {
            add("FORCE_UNWRAP", AutoDevSeverity.WARNING, "Non-null assertion", "Replace forced unwrapping with validation or an explicit error path.", it)
        }
        if (Regex("""\bWebView\b""").containsMatchIn(source)) Regex("""(?i)allowFileAccess\s*=\s*true""").findAll(source).forEach {
            add("WEBVIEW_FILE_ACCESS", AutoDevSeverity.ERROR, "WebView file access enabled", "Disable file access unless a narrowly scoped, reviewed requirement exists.", it)
        }
        return findings.sortedWith(compareBy<AutoDevFinding> { it.severity.ordinal }.thenBy { it.line })
    }

    fun generationPrompt(action: String, language: String, request: String, source: String): String {
        val mode = when (action.uppercase(Locale.ROOT)) {
            "DEBUG" -> "Debug the supplied code or build failure. Explain the root cause and return complete corrected files."
            "REVIEW" -> "Review correctness, security, maintainability, performance and accessibility. Prioritize actionable findings."
            "ARCHITECTURE" -> "Analyze module boundaries, data flow, dependencies, risks and a staged refactoring plan."
            else -> "Generate production-minded code with complete files, imports, error handling and tests where appropriate."
        }
        return buildString {
            appendLine("You are the AutoDev software engineering specialist inside ATLAS CORE.")
            appendLine(mode)
            appendLine("Target language or stack: " + language)
            appendLine("User request: " + request)
            if (source.isNotBlank()) { appendLine(); appendLine("Existing source or build output:"); appendLine(source.take(24000)) }
            appendLine()
            appendLine("Do not claim that code was compiled or tested unless an actual test result is provided. State assumptions and verification steps.")
        }
    }

    /** Small workspace starters; these are not complete production build projects. */
    fun starterFiles(projectName: String, type: String): Map<String, String> {
        val name = projectName.trim().ifBlank { "ATLAS Project" }
        val readme = "# " + name + "\n\nStarter workspace created by ATLAS CORE AutoDev.\nReview dependencies, package identifiers, permissions and build configuration before release.\n"
        return when (type.uppercase(Locale.ROOT)) {
            "WEBSITE" -> mapOf(
                "README.md" to readme,
                "index.html" to """<!doctype html>
<html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>$name</title><link rel="stylesheet" href="styles.css"></head>
<body><main class="shell"><p class="eyebrow">PROJECT STARTER</p><h1>$name</h1><p>Replace this introduction with your product's purpose.</p><button id="action" type="button">Get started</button><p id="status" role="status" aria-live="polite"></p></main><script src="app.js"></script></body></html>
""",
                "styles.css" to """*{box-sizing:border-box}body{margin:0;min-height:100vh;display:grid;place-items:center;background:#101820;color:#f4f7fa;font:16px/1.6 system-ui,sans-serif}.shell{width:min(680px,calc(100% - 40px));padding:40px;border:1px solid #34424d;border-radius:20px;background:#18232c}.eyebrow{color:#00d4e8;letter-spacing:.14em;font-size:.75rem}button{border:0;border-radius:10px;padding:12px 18px;background:#00bcd4;color:#07151a;font:inherit;font-weight:700;cursor:pointer}button:focus-visible{outline:3px solid #fff;outline-offset:3px}
""",
                "app.js" to """const action=document.querySelector("#action");const status=document.querySelector("#status");action?.addEventListener("click",()=>{if(status)status.textContent="Your starter project is ready to customize.";});
"""
            )
            "GAME" -> mapOf(
                "README.md" to readme,
                "index.html" to """<!doctype html><html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>$name</title><link rel="stylesheet" href="styles.css"></head><body><main><h1>$name</h1><p>Use arrow keys to move the player.</p><canvas id="game" width="640" height="360" aria-label="Game area"></canvas><p id="status" role="status">Ready</p></main><script src="game.js"></script></body></html>
""",
                "styles.css" to """body{margin:0;padding:24px;background:#101820;color:#f4f7fa;font:16px system-ui,sans-serif;text-align:center}canvas{width:min(100%,640px);height:auto;border:1px solid #00d4e8;border-radius:12px;background:#18232c}
""",
                "game.js" to """const canvas=document.querySelector("#game");const ctx=canvas?.getContext("2d");const player={x:40,y:40,size:24};const keys=new Set();window.addEventListener("keydown",e=>keys.add(e.key));window.addEventListener("keyup",e=>keys.delete(e.key));function frame(){if(!ctx||!canvas)return;if(keys.has("ArrowLeft"))player.x-=2;if(keys.has("ArrowRight"))player.x+=2;if(keys.has("ArrowUp"))player.y-=2;if(keys.has("ArrowDown"))player.y+=2;player.x=Math.max(0,Math.min(canvas.width-player.size,player.x));player.y=Math.max(0,Math.min(canvas.height-player.size,player.y));ctx.clearRect(0,0,canvas.width,canvas.height);ctx.fillStyle="#00d4e8";ctx.fillRect(player.x,player.y,player.size,player.size);requestAnimationFrame(frame)}frame();
"""
            )
            "KOTLIN" -> mapOf("README.md" to readme, "src/main/kotlin/Main.kt" to """fun main() {
    println("$name")
    println("Replace this starter with your application logic.")
}
""")
            else -> mapOf("README.md" to readme, "app/src/main/java/com/example/autodev/FeatureEntry.kt" to """package com.example.autodev

/** Feature starter for $name. Adapt the package and dependencies before use. */
object FeatureEntry {
    const val NAME = "$name"
}
""")
        }
    }
}
