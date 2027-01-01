package com.example.core.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.core.ai.WakeWordPreferences
import com.example.core.security.PermissionProfile
import com.example.ui.theme.AtlasAccentPreset
import com.example.ui.theme.CornerRadiusStyle
import com.example.ui.theme.SurfaceTintStyle
import com.example.ui.theme.ThemeModeOption
import com.example.ui.theme.ThemePreferences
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

    val themePreferences: Flow<ThemePreferences> = appContext.atlasPrefs.data.map { prefs ->
        ThemePreferences(
            themeMode = ThemeModeOption.fromKey(prefs[KEY_THEME]),
            accentPreset = AtlasAccentPreset.fromKey(prefs[KEY_ACCENT_PRESET]),
            customAccentHex = prefs[KEY_CUSTOM_ACCENT_HEX] ?: "#00D4E8",
            amoledDark = prefs[KEY_AMOLED_DARK] ?: false,
            highContrast = prefs[KEY_HIGH_CONTRAST] ?: false,
            useDynamicColor = prefs[KEY_DYNAMIC_COLOR] ?: false,
            surfaceTint = SurfaceTintStyle.fromKey(prefs[KEY_SURFACE_TINT]),
            cornerStyle = CornerRadiusStyle.fromKey(prefs[KEY_CORNER_STYLE]),
            fontScale = (prefs[KEY_FONT_SCALE] ?: 1.0f).coerceIn(0.85f, 1.25f)
        )
    }

    val autoMemoryExtract: Flow<Boolean> = appContext.atlasPrefs.data.map { it[KEY_AUTO_MEM] ?: true }
    val requireTerminalApproval: Flow<Boolean> = appContext.atlasPrefs.data.map { it[KEY_TERM_APPROVAL] ?: true }
    val autoSpeakReplies: Flow<Boolean> = appContext.atlasPrefs.data.map { it[KEY_AUTO_TTS] ?: false }

    val wakeWordPreferences: Flow<WakeWordPreferences> = appContext.atlasPrefs.data.map { prefs ->
        WakeWordPreferences(
            phrase = prefs[KEY_WAKE_PHRASE]?.takeIf { it.isNotBlank() } ?: "Hey ATLAS",
            sensitivity = (prefs[KEY_WAKE_SENSITIVITY] ?: 0.65f).coerceIn(0.15f, 1.0f),
            continuousListening = prefs[KEY_WAKE_CONTINUOUS] ?: false,
            chimeOnDetect = prefs[KEY_WAKE_CHIME] ?: true
        )
    }

    val permissionProfile: Flow<PermissionProfile> = appContext.atlasPrefs.data.map { prefs ->
        PermissionProfile.fromKey(prefs[KEY_PERMISSION_PROFILE])
    }

    val blockedWebsites: Flow<Set<String>> = appContext.atlasPrefs.data.map { prefs ->
        prefs[KEY_BLOCKED_WEBSITES] ?: emptySet()
    }

    suspend fun setThemeMode(mode: String) {
        appContext.atlasPrefs.edit { it[KEY_THEME] = ThemeModeOption.fromKey(mode).storageKey }
    }

    suspend fun setAccentPreset(preset: AtlasAccentPreset) {
        appContext.atlasPrefs.edit { it[KEY_ACCENT_PRESET] = preset.storageKey }
    }

    suspend fun setCustomAccentHex(hex: String) {
        val clean = com.example.ui.theme.AccentColorUtils.normalizeHex(hex) ?: return
        appContext.atlasPrefs.edit {
            it[KEY_CUSTOM_ACCENT_HEX] = clean
            it[KEY_ACCENT_PRESET] = AtlasAccentPreset.CUSTOM.storageKey
        }
    }

    suspend fun setAmoledDark(enabled: Boolean) {
        appContext.atlasPrefs.edit { it[KEY_AMOLED_DARK] = enabled }
    }

    suspend fun setHighContrast(enabled: Boolean) {
        appContext.atlasPrefs.edit { it[KEY_HIGH_CONTRAST] = enabled }
    }

    suspend fun setUseDynamicColor(enabled: Boolean) {
        appContext.atlasPrefs.edit { it[KEY_DYNAMIC_COLOR] = enabled }
    }

    suspend fun setSurfaceTint(style: SurfaceTintStyle) {
        appContext.atlasPrefs.edit { it[KEY_SURFACE_TINT] = style.storageKey }
    }

    suspend fun setCornerStyle(style: CornerRadiusStyle) {
        appContext.atlasPrefs.edit { it[KEY_CORNER_STYLE] = style.storageKey }
    }

    suspend fun setFontScale(scale: Float) {
        appContext.atlasPrefs.edit { it[KEY_FONT_SCALE] = scale.coerceIn(0.85f, 1.25f) }
    }

    suspend fun resetThemePreferences() {
        appContext.atlasPrefs.edit {
            it[KEY_THEME] = ThemeModeOption.DARK.storageKey
            it[KEY_ACCENT_PRESET] = AtlasAccentPreset.CYAN.storageKey
            it[KEY_CUSTOM_ACCENT_HEX] = "#00D4E8"
            it[KEY_AMOLED_DARK] = false
            it[KEY_HIGH_CONTRAST] = false
            it[KEY_DYNAMIC_COLOR] = false
            it[KEY_SURFACE_TINT] = SurfaceTintStyle.COOL.storageKey
            it[KEY_CORNER_STYLE] = CornerRadiusStyle.STANDARD.storageKey
            it[KEY_FONT_SCALE] = 1.0f
        }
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

    suspend fun setWakeWordPhrase(phrase: String) {
        val clean = phrase.trim().take(40).ifBlank { "Hey ATLAS" }
        appContext.atlasPrefs.edit { it[KEY_WAKE_PHRASE] = clean }
    }

    suspend fun setWakeWordSensitivity(value: Float) {
        appContext.atlasPrefs.edit { it[KEY_WAKE_SENSITIVITY] = value.coerceIn(0.15f, 1.0f) }
    }

    suspend fun setWakeWordContinuousListening(enabled: Boolean) {
        appContext.atlasPrefs.edit { it[KEY_WAKE_CONTINUOUS] = enabled }
    }

    suspend fun setWakeWordChime(enabled: Boolean) {
        appContext.atlasPrefs.edit { it[KEY_WAKE_CHIME] = enabled }
    }

    suspend fun setPermissionProfile(profile: PermissionProfile) {
        appContext.atlasPrefs.edit {
            it[KEY_PERMISSION_PROFILE] = profile.storageKey
            it[KEY_TERM_APPROVAL] = profile.requireTerminalApproval
        }
    }

    suspend fun addBlockedWebsite(domain: String) {
        val clean = domain.trim().lowercase()
            .removePrefix("https://")
            .removePrefix("http://")
            .substringBefore("/")
            .removePrefix("www.")
        if (clean.isBlank()) return
        appContext.atlasPrefs.edit { prefs ->
            val current = prefs[KEY_BLOCKED_WEBSITES] ?: emptySet()
            prefs[KEY_BLOCKED_WEBSITES] = current + clean
        }
    }

    suspend fun removeBlockedWebsite(domain: String) {
        val clean = domain.trim().lowercase()
        appContext.atlasPrefs.edit { prefs ->
            val current = prefs[KEY_BLOCKED_WEBSITES] ?: emptySet()
            prefs[KEY_BLOCKED_WEBSITES] = current - clean
        }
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
        private val KEY_ACCENT_PRESET = stringPreferencesKey("theme_accent_preset")
        private val KEY_CUSTOM_ACCENT_HEX = stringPreferencesKey("theme_custom_accent_hex")
        private val KEY_AMOLED_DARK = booleanPreferencesKey("theme_amoled_dark")
        private val KEY_HIGH_CONTRAST = booleanPreferencesKey("theme_high_contrast")
        private val KEY_DYNAMIC_COLOR = booleanPreferencesKey("theme_dynamic_color")
        private val KEY_SURFACE_TINT = stringPreferencesKey("theme_surface_tint")
        private val KEY_CORNER_STYLE = stringPreferencesKey("theme_corner_style")
        private val KEY_FONT_SCALE = floatPreferencesKey("theme_font_scale")
        private val KEY_AUTO_MEM = booleanPreferencesKey("auto_memory_extract")
        private val KEY_TERM_APPROVAL = booleanPreferencesKey("require_terminal_approval")
        private val KEY_AUTO_TTS = booleanPreferencesKey("auto_speak_replies")
        private val KEY_WAKE_PHRASE = stringPreferencesKey("wake_word_phrase")
        private val KEY_WAKE_SENSITIVITY = floatPreferencesKey("wake_word_sensitivity")
        private val KEY_WAKE_CONTINUOUS = booleanPreferencesKey("wake_word_continuous")
        private val KEY_WAKE_CHIME = booleanPreferencesKey("wake_word_chime")
        private val KEY_PERMISSION_PROFILE = stringPreferencesKey("security_permission_profile")
        private val KEY_BLOCKED_WEBSITES = stringSetPreferencesKey("browser_blocked_websites")
    }
}
