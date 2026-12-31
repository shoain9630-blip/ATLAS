package com.example.core.data

import android.content.Context
import com.example.core.model.TerminalEntry
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class TerminalSessionRecord(
    val id: String,
    val name: String,
    val workingDirectory: String,
    val history: List<TerminalEntry>,
    val createdAt: Long,
    val updatedAt: Long
)

data class TerminalSessionsSnapshot(
    val sessions: List<TerminalSessionRecord>,
    val activeSessionId: String
)

/** Persists terminal tabs, each tab's sandbox-relative working directory and recent output. */
class TerminalSessionStore(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)

    fun load(workspaceRoot: File): TerminalSessionsSnapshot {
        val raw = preferences.getString(KEY_SNAPSHOT, null)
            ?: return defaultSnapshot()
        return runCatching {
            val root = workspaceRoot.canonicalFile
            val json = JSONObject(raw)
            val array = json.optJSONArray("sessions") ?: JSONArray()
            val sessions = buildList {
                for (index in 0 until array.length()) {
                    val item = array.optJSONObject(index) ?: continue
                    val id = item.optString("id").takeIf { it.isNotBlank() } ?: continue
                    val name = item.optString("name", "Terminal").trim().take(32).ifBlank { "Terminal" }
                    val storedPath = item.optString("workingDirectory", "")
                    val candidate = File(root, storedPath).canonicalFile
                    val safePath = if (
                        (candidate == root || candidate.path.startsWith(root.path + File.separator)) &&
                        candidate.exists() && candidate.isDirectory
                    ) {
                        if (candidate == root) "" else candidate.relativeTo(root).path
                    } else ""
                    val historyJson = item.optJSONArray("history") ?: JSONArray()
                    val history = buildList {
                        val first = (historyJson.length() - 300).coerceAtLeast(0)
                        for (historyIndex in first until historyJson.length()) {
                            val entry = historyJson.optJSONObject(historyIndex) ?: continue
                            add(
                                TerminalEntry(
                                    entry.optLong("id"),
                                    entry.optString("command"),
                                    entry.optString("output"),
                                    entry.optBoolean("isError"),
                                    entry.optString("workingDir", "/workspace"),
                                    entry.optLong("timestamp", System.currentTimeMillis())
                                )
                            )
                        }
                    }
                    add(
                        TerminalSessionRecord(
                            id = id,
                            name = name,
                            workingDirectory = safePath,
                            history = history,
                            createdAt = item.optLong("createdAt", System.currentTimeMillis()),
                            updatedAt = item.optLong("updatedAt", System.currentTimeMillis())
                        )
                    )
                }
            }
            val safeSessions = sessions.take(MAX_SESSIONS).ifEmpty { defaultSnapshot().sessions }
            val active = json.optString("activeSessionId")
                .takeIf { candidate -> safeSessions.any { it.id == candidate } }
                ?: safeSessions.first().id
            TerminalSessionsSnapshot(safeSessions, active)
        }.getOrElse { defaultSnapshot() }
    }

    fun save(sessions: List<TerminalSessionRecord>, activeSessionId: String) {
        val safeSessions = sessions.take(MAX_SESSIONS).ifEmpty { defaultSnapshot().sessions }
        val root = JSONObject()
        root.put("activeSessionId", activeSessionId.takeIf { id -> safeSessions.any { it.id == id } } ?: safeSessions.first().id)
        val array = JSONArray()
        safeSessions.forEach { session ->
            val item = JSONObject()
                .put("id", session.id)
                .put("name", session.name.take(32))
                .put("workingDirectory", session.workingDirectory)
                .put("createdAt", session.createdAt)
                .put("updatedAt", session.updatedAt)
            val history = JSONArray()
            session.history.takeLast(300).forEach { entry ->
                history.put(
                    JSONObject()
                        .put("id", entry.id)
                        .put("command", entry.command)
                        .put("output", entry.output)
                        .put("isError", entry.isError)
                        .put("workingDir", entry.workingDir)
                        .put("timestamp", entry.timestampMs)
                )
            }
            item.put("history", history)
            array.put(item)
        }
        preferences.edit().putString(KEY_SNAPSHOT, root.put("sessions", array).toString()).apply()
    }

    private fun defaultSnapshot(): TerminalSessionsSnapshot {
        val now = System.currentTimeMillis()
        val default = TerminalSessionRecord("default", "Terminal 1", "", emptyList(), now, now)
        return TerminalSessionsSnapshot(listOf(default), default.id)
    }

    private companion object {
        const val PREFERENCES_NAME = "atlas_terminal_sessions"
        const val KEY_SNAPSHOT = "session_snapshot_v1"
        const val MAX_SESSIONS = 12
    }
}
