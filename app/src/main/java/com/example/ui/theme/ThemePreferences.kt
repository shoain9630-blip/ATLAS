package com.example.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

enum class ThemeModeOption(val storageKey: String, val label: String) {
    DARK("DARK", "Dark"),
    LIGHT("LIGHT", "Light"),
    SYSTEM("SYSTEM", "System");

    companion object {
        fun fromKey(key: String?): ThemeModeOption =
            entries.firstOrNull { it.storageKey.equals(key, ignoreCase = true) } ?: DARK
    }
}

enum class AtlasAccentPreset(
    val storageKey: String,
    val label: String,
    val darkPrimaryHex: Long,
    val lightPrimaryHex: Long,
    val darkContainerHex: Long
) {
    CYAN("CYAN", "Atlas Cyan", 0xFF00D4E8, 0xFF007D8C, 0xFF0E2C35),
    EMERALD("EMERALD", "Emerald", 0xFF1ED6A0, 0xFF007A5B, 0xFF0D2E28),
    AMBER("AMBER", "Amber Gold", 0xFFF5A524, 0xFFA66300, 0xFF332611),
    COBALT("COBALT", "Cobalt Blue", 0xFF3B9BFF, 0xFF0B5DC2, 0xFF102844),
    CORAL("CORAL", "Signal Coral", 0xFFFF6B5E, 0xFFC0352B, 0xFF381A18),
    SILVER("SILVER", "Titanium", 0xFFB8C7D6, 0xFF3D5166, 0xFF1E2936),
    CUSTOM("CUSTOM", "Custom Hex", 0xFF00D4E8, 0xFF007D8C, 0xFF0E2C35);

    companion object {
        fun fromKey(key: String?): AtlasAccentPreset =
            entries.firstOrNull { it.storageKey.equals(key, ignoreCase = true) } ?: CYAN

        fun selectablePresets(): List<AtlasAccentPreset> = entries.filterNot { it == CUSTOM }
    }
}

enum class SurfaceTintStyle(val storageKey: String, val label: String) {
    NEUTRAL("NEUTRAL", "Neutral"),
    COOL("COOL", "Obsidian Cool"),
    ACCENT("ACCENT", "Accent Tint");

    companion object {
        fun fromKey(key: String?): SurfaceTintStyle =
            entries.firstOrNull { it.storageKey.equals(key, ignoreCase = true) } ?: COOL
    }
}

enum class CornerRadiusStyle(
    val storageKey: String,
    val label: String,
    val smallDp: Int,
    val mediumDp: Int,
    val largeDp: Int
) {
    SHARP("SHARP", "Sharp", 4, 6, 10),
    STANDARD("STANDARD", "Standard", 10, 14, 20),
    SOFT("SOFT", "Soft", 14, 20, 28);

    companion object {
        fun fromKey(key: String?): CornerRadiusStyle =
            entries.firstOrNull { it.storageKey.equals(key, ignoreCase = true) } ?: STANDARD
    }
}

data class ThemePreferences(
    val themeMode: ThemeModeOption = ThemeModeOption.DARK,
    val accentPreset: AtlasAccentPreset = AtlasAccentPreset.CYAN,
    val customAccentHex: String = "#00D4E8",
    val amoledDark: Boolean = false,
    val highContrast: Boolean = false,
    val useDynamicColor: Boolean = false,
    val surfaceTint: SurfaceTintStyle = SurfaceTintStyle.COOL,
    val cornerStyle: CornerRadiusStyle = CornerRadiusStyle.STANDARD,
    val fontScale: Float = 1.0f
) {
    fun resolvedAccentColor(useDark: Boolean): Color {
        if (accentPreset == AtlasAccentPreset.CUSTOM) {
            val parsed = AccentColorUtils.parseHexColor(customAccentHex)
            if (parsed != null) return parsed
        }
        return Color(if (useDark) accentPreset.darkPrimaryHex else accentPreset.lightPrimaryHex)
    }

    fun resolvedPrimaryContainer(useDark: Boolean): Color {
        val accent = resolvedAccentColor(useDark)
        return if (accentPreset == AtlasAccentPreset.CUSTOM) {
            if (useDark) lerp(AtlasObsidian, accent, 0.22f)
            else lerp(Color.White, accent, 0.14f)
        } else {
            if (useDark) Color(accentPreset.darkContainerHex)
            else lerp(Color.White, accent, 0.14f)
        }
    }
}

object AccentColorUtils {
    private val HEX_6_REGEX = Regex("^#?[0-9A-Fa-f]{6}$")

    fun normalizeHex(raw: String): String? {
        val trimmed = raw.trim()
        if (!HEX_6_REGEX.matches(trimmed)) return null
        val digits = trimmed.removePrefix("#").uppercase()
        return "#$digits"
    }

    fun parseHexColor(raw: String): Color? {
        val normalized = normalizeHex(raw) ?: return null
        val rgb = normalized.removePrefix("#").toLongOrNull(16) ?: return null
        return Color(0xFF000000L or rgb)
    }

    fun toHexString(color: Color): String {
        val r = (color.red * 255f).toInt().coerceIn(0, 255)
        val g = (color.green * 255f).toInt().coerceIn(0, 255)
        val b = (color.blue * 255f).toInt().coerceIn(0, 255)
        return String.format("#%02X%02X%02X", r, g, b)
    }

    fun fromRgb(r: Float, g: Float, b: Float): String {
        val ri = (r.coerceIn(0f, 1f) * 255f).toInt()
        val gi = (g.coerceIn(0f, 1f) * 255f).toInt()
        val bi = (b.coerceIn(0f, 1f) * 255f).toInt()
        return String.format("#%02X%02X%02X", ri, gi, bi)
    }

    fun relativeLuminance(color: Color): Double {
        fun linearize(channel: Float): Double {
            val c = channel.toDouble().coerceIn(0.0, 1.0)
            return if (c <= 0.03928) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * linearize(color.red) +
            0.7152 * linearize(color.green) +
            0.0722 * linearize(color.blue)
    }

    fun contrastRatio(foreground: Color, background: Color): Double {
        val l1 = relativeLuminance(foreground)
        val l2 = relativeLuminance(background)
        val lighter = max(l1, l2)
        val darker = min(l1, l2)
        return (lighter + 0.05) / (darker + 0.05)
    }

    /**
     * Picks highest-contrast foreground ink (near-black vs near-white) for any accent color.
     */
    fun bestOnColor(background: Color): Color {
        val darkInk = Color(0xFF070A0E)
        val lightInk = Color(0xFFF6F9FC)
        return if (contrastRatio(darkInk, background) >= contrastRatio(lightInk, background)) {
            darkInk
        } else {
            lightInk
        }
    }

    fun contrastGrade(ratio: Double): String = when {
        ratio >= 7.0 -> "AAA"
        ratio >= 4.5 -> "AA"
        ratio >= 3.0 -> "AA Large"
        else -> "Low"
    }
}
