package com.example.core.security

import com.example.core.ai.CouncilSessionState
import com.example.core.ai.RoutingTelemetryPoint
import com.example.core.ai.SupervisorLog
import com.example.core.model.AuditLog
import com.example.core.model.TerminalEntry
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class ExportBundleResult(
    val file: File,
    val content: String,
    val format: String,
    val redactedSecrets: Boolean
)

/**
 * Encrypts execution log archives at rest using GuardianVault (AES-256-GCM),
 * and decrypts them only on explicit operator export into JSON or Markdown
 * with optional secret redaction enabled by default.
 */
class AtlasExportEngine(
    private val vault: GuardianVault?,
    private val workspaceRoot: File,
    private val encryptedArchiveFile: File = File(workspaceRoot.parentFile ?: workspaceRoot, "atlas_encrypted_logs.enc")
) {
    private fun sanitize(text: String, redact: Boolean): String {
        return if (redact && vault != null) vault.redactSecrets(text) else text
    }

    fun saveEncryptedLogArchive(logs: List<SupervisorLog>, auditLogs: List<AuditLog>): Result<File> {
        val v = vault ?: return Result.failure(IllegalStateException("GuardianVault unavailable."))
        val payload = buildExecutionLogsJson(logs, auditLogs, redact = true)
        return v.encryptPayload(payload).mapCatching { cipherText ->
            encryptedArchiveFile.parentFile?.mkdirs()
            encryptedArchiveFile.writeText(cipherText)
            encryptedArchiveFile
        }
    }

    fun decryptStoredLogArchive(): Result<String> {
        val v = vault ?: return Result.failure(IllegalStateException("GuardianVault unavailable."))
        if (!encryptedArchiveFile.exists()) {
            return Result.failure(IllegalStateException("No encrypted log archive saved yet."))
        }
        return v.decryptPayload(encryptedArchiveFile.readText())
    }

    fun buildExecutionLogsJson(
        supervisorLogs: List<SupervisorLog>,
        auditLogs: List<AuditLog>,
        redact: Boolean = true
    ): String {
        val root = JSONObject().apply {
            put("exportedAt", isoNow())
            put("redactedSecrets", redact)
            put("supervisorLogCount", supervisorLogs.size)
            put("auditLogCount", auditLogs.size)
            put("supervisorLogs", JSONArray().apply {
                supervisorLogs.forEach { l ->
                    put(JSONObject().apply {
                        put("id", l.id)
                        put("timestampMs", l.timestampMs)
                        put("level", l.level)
                        put("tag", l.tag)
                        put("message", sanitize(l.message, redact))
                    })
                }
            })
            put("auditLogs", JSONArray().apply {
                auditLogs.forEach { a ->
                    put(JSONObject().apply {
                        put("id", a.id)
                        put("category", a.category)
                        put("severity", a.severity)
                        put("title", sanitize(a.title, redact))
                        put("detail", sanitize(a.detail, redact))
                        put("status", a.status)
                    })
                }
            })
        }
        return root.toString(2)
    }

    fun buildExecutionLogsMarkdown(
        supervisorLogs: List<SupervisorLog>,
        auditLogs: List<AuditLog>,
        redact: Boolean = true
    ): String = buildString {
        appendLine("# ATLAS CORE — Decrypted Execution & Audit Logs")
        appendLine("- Exported: ${isoNow()}")
        appendLine("- Secret Redaction: ${if (redact) "ENABLED" else "DISABLED"}")
        appendLine()
        appendLine("## Supervisor Execution Logs (${supervisorLogs.size})")
        if (supervisorLogs.isEmpty()) {
            appendLine("_No supervisor logs recorded._")
        } else {
            val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
            supervisorLogs.forEach { l ->
                appendLine("- `${fmt.format(Date(l.timestampMs))}` **[${l.level}] ${l.tag}**: ${sanitize(l.message, redact)}")
            }
        }
        appendLine()
        appendLine("## Security & Cloud Audit Logs (${auditLogs.size})")
        if (auditLogs.isEmpty()) {
            appendLine("_No audit logs recorded._")
        } else {
            auditLogs.forEach { a ->
                appendLine("- **[${a.severity}] ${a.category}** — ${sanitize(a.title, redact)} (`${a.status}`): ${sanitize(a.detail, redact)}")
            }
        }
    }

    fun buildCouncilTranscriptJson(
        state: CouncilSessionState,
        redact: Boolean = true
    ): String {
        val root = JSONObject().apply {
            put("exportedAt", isoNow())
            put("query", sanitize(state.query, redact))
            put("phase", state.phase.name)
            put("participatingAgents", JSONArray(state.participatingAgents))
            put("statements", JSONArray().apply {
                state.statements.forEach { st ->
                    put(JSONObject().apply {
                        put("id", st.id)
                        put("round", st.round)
                        put("agentName", st.agentName)
                        put("category", st.category)
                        put("stance", st.stance)
                        put("modelUsed", st.modelUsed)
                        put("fallbackUsed", st.fallbackUsed)
                        put("timestampMs", st.timestampMs)
                        put("content", sanitize(st.content, redact))
                    })
                }
            })
            state.verdict?.let { v ->
                put("verdict", JSONObject().apply {
                    put("consensusSummary", sanitize(v.consensusSummary, redact))
                    put("confidencePercent", v.confidencePercent)
                    put("modelUsed", v.modelUsed)
                    put("keyAgreements", JSONArray(v.keyAgreements.map { sanitize(it, redact) }))
                    put("unresolvedTradeoffs", JSONArray(v.unresolvedTradeoffs.map { sanitize(it, redact) }))
                    put("actionPlan", JSONArray(v.actionPlan.map { sanitize(it, redact) }))
                })
            }
        }
        return root.toString(2)
    }

    fun buildCouncilTranscriptMarkdown(
        state: CouncilSessionState,
        redact: Boolean = true
    ): String = buildString {
        appendLine("# ATLAS CORE — Council Deliberation Transcript")
        appendLine("- Exported: ${isoNow()}")
        appendLine("- Query: ${sanitize(state.query.ifBlank { "(none)" }, redact)}")
        appendLine("- Agents: ${state.participatingAgents.joinToString(", ")}")
        appendLine("- Phase: ${state.phase.label}")
        appendLine()
        state.statements.forEach { st ->
            appendLine("### Round ${st.round} — ${st.agentName} (${st.stance})")
            appendLine("_Model: ${st.modelUsed}${if (st.fallbackUsed) " (fallback)" else ""}_")
            appendLine()
            appendLine(sanitize(st.content, redact))
            appendLine()
        }
        state.verdict?.let { v ->
            appendLine("## QUEEN Final Verdict (${v.confidencePercent}% confidence)")
            appendLine(sanitize(v.consensusSummary, redact))
            if (v.keyAgreements.isNotEmpty()) {
                appendLine("\n**Agreements:**")
                v.keyAgreements.forEach { appendLine("- ${sanitize(it, redact)}") }
            }
            if (v.unresolvedTradeoffs.isNotEmpty()) {
                appendLine("\n**Trade-offs & Dissent:**")
                v.unresolvedTradeoffs.forEach { appendLine("- ${sanitize(it, redact)}") }
            }
            if (v.actionPlan.isNotEmpty()) {
                appendLine("\n**Action Plan:**")
                v.actionPlan.forEachIndexed { idx, step -> appendLine("${idx + 1}. ${sanitize(step, redact)}") }
            }
        }
    }

    fun buildTelemetryJson(points: List<RoutingTelemetryPoint>): String {
        val root = JSONObject().apply {
            put("exportedAt", isoNow())
            put("note", "Token counts are calibrated estimates when provider omits usage metadata.")
            put("count", points.size)
            put("events", JSONArray().apply {
                points.forEach { p ->
                    put(JSONObject().apply {
                        put("id", p.id)
                        put("timestampMs", p.timestampMs)
                        put("intent", p.intent)
                        put("selectedAgent", p.selectedAgent)
                        put("modelUsed", p.modelUsed)
                        put("inputTokensEst", p.inputTokensEst)
                        put("outputTokensEst", p.outputTokensEst)
                        put("latencyMs", p.latencyMs)
                        put("fallbackUsed", p.fallbackUsed)
                        put("verificationStatus", p.verificationStatus)
                        put("confidenceScore", p.confidenceScore)
                        put("languageHint", p.languageHint)
                    })
                }
            })
        }
        return root.toString(2)
    }

    fun buildTerminalTranscriptJson(
        entries: List<TerminalEntry>,
        redact: Boolean = true
    ): String {
        val root = JSONObject().apply {
            put("exportedAt", isoNow())
            put("source", "ATLAS_SANDBOXED_TERMINAL")
            put("redactedSecrets", redact)
            put("entryCount", entries.size)
            put("entries", JSONArray().apply {
                entries.forEach { e ->
                    put(JSONObject().apply {
                        put("id", e.id)
                        put("timestampMs", e.timestampMs)
                        put("workingDir", e.workingDir)
                        put("command", sanitize(e.command, redact))
                        put("output", sanitize(e.output, redact))
                        put("isError", e.isError)
                    })
                }
            })
        }
        return root.toString(2)
    }

    fun buildTerminalTranscriptMarkdown(
        entries: List<TerminalEntry>,
        redact: Boolean = true
    ): String = buildString {
        appendLine("# ATLAS CORE — Sandboxed Terminal Transcript")
        appendLine("- Exported: ${isoNow()}")
        appendLine("- Secret Redaction: ${if (redact) "ENABLED" else "DISABLED"}")
        appendLine("- Commands Recorded: ${entries.size}")
        appendLine()
        if (entries.isEmpty()) {
            appendLine("_No terminal session entries recorded._")
        } else {
            val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
            entries.forEach { e ->
                appendLine("### `${fmt.format(Date(e.timestampMs))}` — `${e.workingDir}`")
                if (e.command.isNotBlank()) {
                    appendLine("```sh")
                    appendLine("$ ${sanitize(e.command, redact)}")
                    appendLine("```")
                }
                if (e.output.isNotBlank()) {
                    appendLine(if (e.isError) "**ERROR OUTPUT:**" else "**OUTPUT:**")
                    appendLine("```text")
                    appendLine(sanitize(e.output, redact))
                    appendLine("```")
                }
                appendLine()
            }
        }
    }

    /**
     * Writes either an AES-256-GCM encrypted archive (`.<ext>.enc`) backed by GuardianVault
     * or a plaintext redacted export (`.<ext>`) into `/workspace/exports/`.
     */
    fun exportEncryptedArchive(
        prefix: String,
        extension: String,
        plainContent: String,
        encrypted: Boolean,
        redacted: Boolean
    ): Result<ExportBundleResult> {
        return runCatching {
            val payloadToWrite = if (encrypted) {
                val v = vault ?: error("GuardianVault unavailable for encryption.")
                v.encryptPayload(plainContent).getOrThrow()
            } else {
                plainContent
            }
            val dir = File(workspaceRoot, "exports").apply { mkdirs() }
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val safePrefix = prefix.lowercase().replace(Regex("[^a-z0-9_\\-]"), "_")
            val ext = extension.lowercase().trimStart('.')
            val fileName = if (encrypted) "${safePrefix}_$stamp.$ext.enc" else "${safePrefix}_$stamp.$ext"
            val file = File(dir, fileName)
            file.writeText(payloadToWrite)
            val formatLabel = if (encrypted) "${ext.uppercase()} (AES-256-GCM)" else ext.uppercase()
            ExportBundleResult(file, payloadToWrite, formatLabel, redacted)
        }
    }

    fun exportToWorkspace(prefix: String, extension: String, content: String, redacted: Boolean): Result<ExportBundleResult> {
        return exportEncryptedArchive(prefix, extension, content, encrypted = false, redacted = redacted)
    }

    private fun isoNow(): String =
        SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).format(Date())
}
