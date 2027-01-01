package com.example.ui.theme

import android.app.Activity
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat

val AtlasShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

fun buildAtlasColorScheme(
    preferences: ThemePreferences,
    useDark: Boolean,
    dynamicScheme: ColorScheme? = null
): ColorScheme {
    if (preferences.useDynamicColor && dynamicScheme != null) {
        return if (useDark && preferences.amoledDark) {
            dynamicScheme.copy(
                background = Color.Black,
                surface = Color(0xFF050505),
                surfaceContainerLowest = Color.Black,
                surfaceContainerLow = Color(0xFF080808)
            )
        } else {
            dynamicScheme
        }
    }

    val accent = preferences.resolvedAccentColor(useDark)
    val onAccent = AccentColorUtils.bestOnColor(accent)
    val container = preferences.resolvedPrimaryContainer(useDark)

    return if (useDark) {
        val baseBg = when {
            preferences.amoledDark -> Color(0xFF000000)
            preferences.surfaceTint == SurfaceTintStyle.NEUTRAL -> Color(0xFF09090B)
            preferences.surfaceTint == SurfaceTintStyle.ACCENT -> lerp(AtlasVoidBlack, accent, 0.05f)
            else -> AtlasVoidBlack
        }
        val baseSurface = when {
            preferences.amoledDark -> Color(0xFF050608)
            preferences.surfaceTint == SurfaceTintStyle.NEUTRAL -> Color(0xFF101114)
            preferences.surfaceTint == SurfaceTintStyle.ACCENT -> lerp(AtlasObsidian, accent, 0.06f)
            else -> AtlasObsidian
        }
        val charcoal = when {
            preferences.amoledDark -> Color(0xFF0C0E12)
            preferences.surfaceTint == SurfaceTintStyle.NEUTRAL -> Color(0xFF16181D)
            preferences.surfaceTint == SurfaceTintStyle.ACCENT -> lerp(AtlasCharcoal, accent, 0.07f)
            else -> AtlasCharcoal
        }
        val card = when {
            preferences.amoledDark -> Color(0xFF12151B)
            preferences.surfaceTint == SurfaceTintStyle.NEUTRAL -> Color(0xFF1B1E24)
            preferences.surfaceTint == SurfaceTintStyle.ACCENT -> lerp(AtlasSlateCard, accent, 0.09f)
            else -> AtlasSlateCard
        }
        val cardHigh = if (preferences.highContrast) lerp(card, Color.White, 0.08f) else AtlasSlateHigh
        val border = when {
            preferences.highContrast -> lerp(accent, Color.White, 0.45f)
            preferences.surfaceTint == SurfaceTintStyle.ACCENT -> lerp(AtlasSlateBorder, accent, 0.25f)
            preferences.surfaceTint == SurfaceTintStyle.NEUTRAL -> Color(0xFF2D313A)
            else -> AtlasSlateBorder
        }
        val textPrimary = if (preferences.highContrast) Color(0xFFFFFFFF) else AtlasWhite
        val textMuted = if (preferences.highContrast) Color(0xFFD5E0EA) else AtlasMutedSilver
        val onContainer = if (preferences.highContrast) Color.White else lerp(accent, Color.White, 0.35f)

        darkColorScheme(
            primary = accent,
            onPrimary = onAccent,
            primaryContainer = container,
            onPrimaryContainer = onContainer,
            secondary = if (preferences.highContrast) Color(0xFFE4ECF4) else AtlasSilver,
            onSecondary = baseBg,
            secondaryContainer = cardHigh,
            onSecondaryContainer = textPrimary,
            tertiary = AtlasOperational,
            onTertiary = AtlasVoidBlack,
            tertiaryContainer = AtlasOperationalBg,
            onTertiaryContainer = AtlasOperational,
            background = baseBg,
            onBackground = textPrimary,
            surface = baseSurface,
            onSurface = textPrimary,
            surfaceVariant = card,
            onSurfaceVariant = textMuted,
            surfaceContainerLowest = baseBg,
            surfaceContainerLow = baseSurface,
            surfaceContainer = charcoal,
            surfaceContainerHigh = card,
            surfaceContainerHighest = cardHigh,
            outline = border,
            outlineVariant = if (preferences.highContrast) border.copy(alpha = 0.7f) else cardHigh,
            error = AtlasError,
            onError = AtlasVoidBlack,
            errorContainer = AtlasErrorBg,
            onErrorContainer = AtlasError
        )
    } else {
        val baseBg = when (preferences.surfaceTint) {
            SurfaceTintStyle.NEUTRAL -> Color(0xFFF5F5F6)
            SurfaceTintStyle.ACCENT -> lerp(Color(0xFFF7F9FB), accent, 0.05f)
            SurfaceTintStyle.COOL -> AtlasLightBg
        }
        val baseSurface = when (preferences.surfaceTint) {
            SurfaceTintStyle.ACCENT -> lerp(Color.White, accent, 0.02f)
            else -> AtlasLightSurface
        }
        val card = when (preferences.surfaceTint) {
            SurfaceTintStyle.NEUTRAL -> Color(0xFFECEEEF)
            SurfaceTintStyle.ACCENT -> lerp(Color(0xFFF1F4F7), accent, 0.07f)
            SurfaceTintStyle.COOL -> AtlasLightCard
        }
        val border = when {
            preferences.highContrast -> Color(0xFF1C2634)
            preferences.surfaceTint == SurfaceTintStyle.ACCENT -> lerp(AtlasLightBorder, accent, 0.22f)
            else -> AtlasLightBorder
        }
        val ink = if (preferences.highContrast) Color(0xFF000000) else AtlasLightInk
        val subInk = if (preferences.highContrast) Color(0xFF1F2A36) else AtlasLightSubInk
        val onContainer = lerp(accent, Color(0xFF070A0E), 0.35f)

        lightColorScheme(
            primary = accent,
            onPrimary = onAccent,
            primaryContainer = container,
            onPrimaryContainer = onContainer,
            secondary = subInk,
            onSecondary = Color.White,
            secondaryContainer = card,
            onSecondaryContainer = ink,
            tertiary = Color(0xFF0A8766),
            onTertiary = Color.White,
            background = baseBg,
            onBackground = ink,
            surface = baseSurface,
            onSurface = ink,
            surfaceVariant = card,
            onSurfaceVariant = subInk,
            surfaceContainerLowest = baseSurface,
            surfaceContainerLow = baseBg,
            surfaceContainer = card,
            surfaceContainerHigh = card,
            surfaceContainerHighest = border,
            outline = border,
            outlineVariant = border.copy(alpha = 0.6f),
            error = Color(0xFFB3261E),
            onError = Color.White
        )
    }
}

fun buildAtlasShapes(cornerStyle: CornerRadiusStyle): Shapes = Shapes(
    small = RoundedCornerShape(cornerStyle.smallDp.dp),
    medium = RoundedCornerShape(cornerStyle.mediumDp.dp),
    large = RoundedCornerShape(cornerStyle.largeDp.dp),
    extraLarge = RoundedCornerShape((cornerStyle.largeDp + 8).dp)
)

private fun TextStyle.scaled(factor: Float): TextStyle =
    if (factor == 1.0f || !fontSize.isSp) this
    else copy(
        fontSize = fontSize * factor,
        lineHeight = if (lineHeight.isSp) lineHeight * factor else lineHeight
    )

fun buildAtlasTypography(fontScale: Float): Typography {
    val clamped = fontScale.coerceIn(0.85f, 1.25f)
    if (clamped == 1.0f) return AtlasTypography
    return Typography(
        displayLarge = AtlasTypography.displayLarge.scaled(clamped),
        displayMedium = AtlasTypography.displayMedium.scaled(clamped),
        displaySmall = AtlasTypography.displaySmall.scaled(clamped),
        headlineLarge = AtlasTypography.headlineLarge.scaled(clamped),
        headlineMedium = AtlasTypography.headlineMedium.scaled(clamped),
        headlineSmall = AtlasTypography.headlineSmall.scaled(clamped),
        titleLarge = AtlasTypography.titleLarge.scaled(clamped),
        titleMedium = AtlasTypography.titleMedium.scaled(clamped),
        titleSmall = AtlasTypography.titleSmall.scaled(clamped),
        bodyLarge = AtlasTypography.bodyLarge.scaled(clamped),
        bodyMedium = AtlasTypography.bodyMedium.scaled(clamped),
        bodySmall = AtlasTypography.bodySmall.scaled(clamped),
        labelLarge = AtlasTypography.labelLarge.scaled(clamped),
        labelMedium = AtlasTypography.labelMedium.scaled(clamped),
        labelSmall = AtlasTypography.labelSmall.scaled(clamped)
    )
}

@Composable
fun AtlasCoreTheme(
    preferences: ThemePreferences = ThemePreferences(),
    content: @Composable () -> Unit
) {
    val useDark = when (preferences.themeMode) {
        ThemeModeOption.LIGHT -> false
        ThemeModeOption.SYSTEM -> isSystemInDarkTheme()
        ThemeModeOption.DARK -> true
    }

    val context = LocalContext.current
    val dynamicScheme = if (preferences.useDynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        if (useDark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    } else null

    val colorScheme = remember(preferences, useDark, dynamicScheme) {
        buildAtlasColorScheme(preferences, useDark, dynamicScheme)
    }
    val shapes = remember(preferences.cornerStyle) { buildAtlasShapes(preferences.cornerStyle) }
    val typography = remember(preferences.fontScale) { buildAtlasTypography(preferences.fontScale) }

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            val controller = WindowCompat.getInsetsController(window, view)
            controller.isAppearanceLightStatusBars = !useDark
            controller.isAppearanceLightNavigationBars = !useDark
        }
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = typography,
        shapes = shapes,
        content = content
    )
}

@Composable
fun AtlasCoreTheme(
    themeMode: String = "DARK",
    content: @Composable () -> Unit
) {
    AtlasCoreTheme(
        preferences = ThemePreferences(themeMode = ThemeModeOption.fromKey(themeMode)),
        content = content
    )
}
