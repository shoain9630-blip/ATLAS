package com.example.core.tools

import android.os.Build
import com.example.core.model.AgentDefinition
import com.example.core.model.ProviderConfig
import com.example.core.model.TerminalEntry
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class TerminalCommandResult(
    val entry: TerminalEntry,
    val newWorkingDir: File,
    val shouldClear: Boolean = false
)

/**
 * ATLAS CORE Built-In Sandboxed Workspace Terminal.
 * Strictly confined inside context.filesDir/atlas_workspace/.
 * Does NOT depend on Termux and does NOT claim unrestricted root Android shell access.
 */
class AtlasTerminalEngine(private val workspaceRoot: File) {
    private var nextId = 1L

    fun relativeLabel(dir: File): String {
        val root = workspaceRoot.canonicalFile
        val cur = dir.canonicalFile
        return if (cur == root) "/workspace"
        else "/workspace/" + cur.relativeTo(root).path
    }

    private fun resolveInsideSandbox(currentDir: File, rawPath: String): File? {
        val root = workspaceRoot.canonicalFile
        val target = if (rawPath.startsWith("/workspace")) {
            File(root, rawPath.removePrefix("/workspace").removePrefix("/"))
        } else {
            File(currentDir, rawPath)
        }.canonicalFile
        return if (target == root || target.path.startsWith(root.path + File.separator)) target else null
    }

    fun isDestructiveCommand(rawCommand: String): Boolean {
        val head = rawCommand.trim().split(Regex("\\s+")).firstOrNull()?.lowercase().orEmpty()
        return head == "rm" || head == "rmdir"
    }

    fun execute(
        rawCommand: String,
        currentDir: File,
        agents: List<AgentDefinition>,
        providers: List<ProviderConfig>,
        memoryCount: Int,
        missionCount: Int
    ): TerminalCommandResult {
        val trimmed = rawCommand.trim()
        val label = relativeLabel(currentDir)
        val ts = System.currentTimeMillis()
        if (trimmed.isEmpty()) {
            return TerminalCommandResult(
                TerminalEntry(nextId++, "", "", false, label, ts),
                currentDir
            )
        }

        val parts = trimmed.split(Regex("\\s+"))
        val cmd = parts[0].lowercase()
        val argStr = trimmed.removePrefix(parts[0]).trim()

        var outDir = currentDir
        var isError = false
        var shouldClear = false

        val output = when (cmd) {
            "clear" -> {
                shouldClear = true
                ""
            }
            "help" -> """
                ATLAS CORE Sandboxed Terminal (Workspace Scope)
                Available commands:
                  help                 Show this reference
                  pwd                  Print sandbox working directory
                  ls [path]            List files/folders inside sandbox
                  cd <path>            Change directory inside sandbox
                  mkdir <name>         Create directory
                  touch <file>         Create empty file
                  write <file> <text>  Write text to file
                  cat <file>           Read file contents
                  rm <file>            Delete file (requires approval if enabled)
                  echo <text>          Print text
                  status               Show runtime & subsystem counts
                  agents               List enabled Agent Council members
                  models               List configured AI model providers
                  whoami | uname | date
                  clear                Clear terminal output
                Note: Android app sandbox prevents unrestricted system/root shell execution.
            """.trimIndent()
            "pwd" -> label
            "whoami" -> "atlas-operator (sandbox)"
            "uname" -> "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) • ${Build.SUPPORTED_ABIS.firstOrNull() ?: "arm64"}"
            "date" -> SimpleDateFormat("yyyy-MM-dd HH:mm:ss z", Locale.getDefault()).format(Date(ts))
            "echo" -> argStr
            "status" -> buildString {
                appendLine("ATLAS CORE Sandbox Diagnostics")
                appendLine("  Agents registered : ${agents.size} (${agents.count { it.enabled }} enabled)")
                appendLine("  Model providers   : ${providers.size} (${providers.count { it.status == "OPERATIONAL" || it.status == "CONNECTED" }} live)")
                appendLine("  Memory entries    : $memoryCount")
                appendLine("  Missions tracked  : $missionCount")
                appendLine("  Workspace root    : /workspace")
            }.trimEnd()
            "agents" -> if (agents.isEmpty()) "No agents loaded."
            else agents.joinToString("\n") { "${if (it.enabled) "[ON]" else "[OFF]"} ${it.name} (${it.category}) -> ${it.preferredModel}" }
            "models" -> if (providers.isEmpty()) "No providers loaded."
            else providers.joinToString("\n") { "[${it.status}] ${it.name} | ${it.modelId}" }
            "ls" -> {
                val target = if (argStr.isBlank()) currentDir else resolveInsideSandbox(currentDir, argStr)
                if (target == null) {
                    isError = true
                    "ls: permission denied (outside /workspace sandbox)"
                } else if (!target.exists()) {
                    isError = true
                    "ls: not found: $argStr"
                } else if (target.isFile) {
                    "${target.name} (${target.length()} B)"
                } else {
                    val items = target.listFiles()?.sortedBy { it.name }.orEmpty()
                    if (items.isEmpty()) "(empty directory)"
                    else items.joinToString("\n") {
                        if (it.isDirectory) "${it.name}/" else "${it.name}  (${it.length()} B)"
                    }
                }
            }
            "cd" -> {
                val target = if (argStr.isBlank() || argStr == "~" || argStr == "/") workspaceRoot
                else resolveInsideSandbox(currentDir, argStr)
                if (target == null) {
                    isError = true
                    "cd: restricted to /workspace sandbox"
                } else if (!target.exists() || !target.isDirectory) {
                    isError = true
                    "cd: directory not found: $argStr"
                } else {
                    outDir = target
                    "Moved to ${relativeLabel(target)}"
                }
            }
            "mkdir" -> {
                if (argStr.isBlank()) {
                    isError = true; "mkdir: missing directory name"
                } else {
                    val target = resolveInsideSandbox(currentDir, argStr)
                    if (target == null) {
                        isError = true; "mkdir: restricted to /workspace sandbox"
                    } else if (target.mkdirs() || target.exists()) {
                        "Created ${relativeLabel(target)}"
                    } else {
                        isError = true; "mkdir: failed to create $argStr"
                    }
                }
            }
            "touch" -> {
                if (argStr.isBlank()) {
                    isError = true; "touch: missing file name"
                } else {
                    val target = resolveInsideSandbox(currentDir, argStr)
                    if (target == null) {
                        isError = true; "touch: restricted to /workspace sandbox"
                    } else {
                        target.parentFile?.mkdirs()
                        if (!target.exists()) target.createNewFile()
                        "Ready: ${relativeLabel(target)}"
                    }
                }
            }
            "write" -> {
                val idx = argStr.indexOf(' ')
                if (idx <= 0) {
                    isError = true; "Usage: write <file> <content>"
                } else {
                    val fileName = argStr.substring(0, idx).trim()
                    val body = argStr.substring(idx + 1)
                    val target = resolveInsideSandbox(currentDir, fileName)
                    if (target == null || target.isDirectory) {
                        isError = true; "write: invalid sandbox path"
                    } else {
                        target.parentFile?.mkdirs()
                        target.writeText(body)
                        "Wrote ${body.length} chars to ${relativeLabel(target)}"
                    }
                }
            }
            "cat" -> {
                if (argStr.isBlank()) {
                    isError = true; "cat: missing file name"
                } else {
                    val target = resolveInsideSandbox(currentDir, argStr)
                    if (target == null || !target.exists() || target.isDirectory) {
                        isError = true; "cat: file not found in sandbox: $argStr"
                    } else {
                        target.readText().take(8000)
                    }
                }
            }
            "rm" -> {
                if (argStr.isBlank()) {
                    isError = true; "rm: missing file name"
                } else {
                    val target = resolveInsideSandbox(currentDir, argStr)
                    if (target == null || target.canonicalFile == workspaceRoot.canonicalFile) {
                        isError = true; "rm: cannot remove workspace root or external path"
                    } else if (!target.exists()) {
                        isError = true; "rm: not found: $argStr"
                    } else {
                        val ok = target.deleteRecursively()
                        if (ok) "Removed $argStr" else { isError = true; "rm: failed to remove $argStr" }
                    }
                }
            }
            "git" -> "Git binary execution is not bundled in Android app sandbox. Use the GitHub screen for authenticated REST operations (repos, issues, inspection)."
            else -> {
                isError = true
                "Unknown sandbox command '$cmd'. Type 'help' to see supported built-in commands."
            }
        }

        return TerminalCommandResult(
            entry = TerminalEntry(nextId++, trimmed, output, isError, label, ts),
            newWorkingDir = outDir,
            shouldClear = shouldClear
        )
    }
}
