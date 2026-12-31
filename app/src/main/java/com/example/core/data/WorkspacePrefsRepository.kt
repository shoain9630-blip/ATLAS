package com.example.core.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import org.json.JSONObject
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.io.File

private val Context.atlasPrefs by preferencesDataStore(name = "atlas_core_prefs")

class WorkspacePrefsRepository(context: Context) {
    private val appContext = context.applicationContext

    val workspaceRoot: File by lazy {
        File(appContext.filesDir, "atlas_workspace").apply {
            if (!exists()) mkdirs()
            val readme = File(this, "README.md")
            if (!readme.exists()) {
                readme.writeText(
                    "# ATLAS CORE Sandboxed Workspace\n\n" +
                        "Local files created through Files, AutoDev, and the built-in Terminal live securely inside this app sandbox.\n"
                )
            }
            val notesDir = File(this, "notes")
            if (!notesDir.exists()) notesDir.mkdirs()
            val projectsDir = File(this, "projects")
            if (!projectsDir.exists()) projectsDir.mkdirs()
        }
    }

    val themeMode: Flow<String> = appContext.atlasPrefs.data.map { it[KEY_THEME] ?: "DARK" }
    val autoMemoryExtract: Flow<Boolean> = appContext.atlasPrefs.data.map { it[KEY_AUTO_MEM] ?: true }
    val requireTerminalApproval: Flow<Boolean> = appContext.atlasPrefs.data.map { it[KEY_TERM_APPROVAL] ?: true }
    val autoSpeakReplies: Flow<Boolean> = appContext.atlasPrefs.data.map { it[KEY_AUTO_TTS] ?: false }
    val learningFeedback: Flow<Map<String, Long>> = appContext.atlasPrefs.data.map { values ->
        val json = runCatching { JSONObject(values[KEY_LEARNING_FEEDBACK] ?: "{}") }.getOrElse { JSONObject() }
        val result = linkedMapOf<String, Long>()
        val keys = json.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            if (key.matches(Regex("[A-Za-z0-9_.-]{1,64}"))) result[key] = json.optLong(key).coerceIn(-10_000L, 10_000L)
        }
        result
    }

    suspend fun recordLearningFeedback(category: String, helpful: Boolean) {
        require(category.matches(Regex("[A-Za-z0-9_.-]{1,64}"))) { "Feedback category is invalid." }
        appContext.atlasPrefs.edit { values ->
            val json = runCatching { JSONObject(values[KEY_LEARNING_FEEDBACK] ?: "{}") }.getOrElse { JSONObject() }
            val next = (json.optLong(category) + if (helpful) 1L else -1L).coerceIn(-10_000L, 10_000L)
            json.put(category, next)
            while (json.length() > MAX_FEEDBACK_CATEGORIES) {
                val oldestKey = json.keys().asSequence().sorted().firstOrNull() ?: break
                json.remove(oldestKey)
            }
            values[KEY_LEARNING_FEEDBACK] = json.toString()
        }
    }

    suspend fun setThemeMode(mode: String) {
        appContext.atlasPrefs.edit { it[KEY_THEME] = mode }
    }

    suspend fun setAutoMemoryExtract(enabled: Boolean) {
        appContext.atlasPrefs.edit { it[KEY_AUTO_MEM] = enabled }
    }

    suspend fun setRequireTerminalApproval(required: Boolean) {
        appContext.atlasPrefs.edit { it[KEY_TERM_APPROVAL] = required }
    }

    suspend fun setAutoSpeakReplies(enabled: Boolean) {
        appContext.atlasPrefs.edit { it[KEY_AUTO_TTS] = enabled }
    }

    fun listWorkspaceFiles(): List<File> {
        return workspaceRoot.walkTopDown()
            .filter { it.isFile }
            .sortedBy { it.relativeTo(workspaceRoot).path }
            .toList()
    }

    fun safeResolve(relativePath: String): File? {
        val candidate = File(workspaceRoot, relativePath).canonicalFile
        val rootCanonical = workspaceRoot.canonicalFile
        return if (candidate.path == rootCanonical.path || candidate.path.startsWith(rootCanonical.path + File.separator)) {
            candidate
        } else {
            null
        }
    }

    fun writeWorkspaceFile(relativePath: String, content: String): Result<File> {
        return try {
            val clean = relativePath.trim().removePrefix("/")
            require(clean.isNotBlank()) { "Filename must not be empty." }
            val target = safeResolve(clean) ?: return Result.failure(SecurityException("Path escapes workspace sandbox."))
            target.parentFile?.mkdirs()
            target.writeText(content)
            Result.success(target)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    companion object {
        private val KEY_THEME = stringPreferencesKey("theme_mode")
        private val KEY_AUTO_MEM = booleanPreferencesKey("auto_memory_extract")
        private val KEY_TERM_APPROVAL = booleanPreferencesKey("require_terminal_approval")
        private val KEY_AUTO_TTS = booleanPreferencesKey("auto_speak_replies")
        private val KEY_LEARNING_FEEDBACK = stringPreferencesKey("learning_feedback_scores")
        private const val MAX_FEEDBACK_CATEGORIES = 500
    }
}
