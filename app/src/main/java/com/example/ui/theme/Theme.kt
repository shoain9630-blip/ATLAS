package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val AtlasDarkColorScheme = darkColorScheme(
    primary = AtlasCyan,
    onPrimary = AtlasVoidBlack,
    primaryContainer = AtlasCyanSoft,
    onPrimaryContainer = AtlasCyanBright,
    secondary = AtlasSilver,
    onSecondary = AtlasVoidBlack,
    secondaryContainer = AtlasSlateHigh,
    onSecondaryContainer = AtlasWhite,
    tertiary = AtlasOperational,
    onTertiary = AtlasVoidBlack,
    tertiaryContainer = AtlasOperationalBg,
    onTertiaryContainer = AtlasOperational,
    background = AtlasVoidBlack,
    onBackground = AtlasWhite,
    surface = AtlasObsidian,
    onSurface = AtlasWhite,
    surfaceVariant = AtlasSlateCard,
    onSurfaceVariant = AtlasMutedSilver,
    surfaceContainerLowest = AtlasVoidBlack,
    surfaceContainerLow = AtlasObsidian,
    surfaceContainer = AtlasCharcoal,
    surfaceContainerHigh = AtlasSlateCard,
    surfaceContainerHighest = AtlasSlateHigh,
    outline = AtlasSlateBorder,
    outlineVariant = AtlasSlateHigh,
    error = AtlasError,
    onError = AtlasVoidBlack,
    errorContainer = AtlasErrorBg,
    onErrorContainer = AtlasError
)

private val AtlasLightColorScheme = lightColorScheme(
    primary = AtlasLightCyan,
    onPrimary = AtlasLightSurface,
    primaryContainer = AtlasLightCard,
    onPrimaryContainer = AtlasLightCyan,
    secondary = AtlasLightSubInk,
    onSecondary = AtlasLightSurface,
    secondaryContainer = AtlasLightCard,
    onSecondaryContainer = AtlasLightInk,
    tertiary = AtlasOperational,
    onTertiary = AtlasLightInk,
    background = AtlasLightBg,
    onBackground = AtlasLightInk,
    surface = AtlasLightSurface,
    onSurface = AtlasLightInk,
    surfaceVariant = AtlasLightCard,
    onSurfaceVariant = AtlasLightSubInk,
    surfaceContainerLowest = AtlasLightSurface,
    surfaceContainerLow = AtlasLightBg,
    surfaceContainer = AtlasLightCard,
    surfaceContainerHigh = AtlasLightCard,
    surfaceContainerHighest = AtlasLightBorder,
    outline = AtlasLightBorder,
    error = AtlasError,
    onError = AtlasLightSurface
)

val AtlasShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun AtlasCoreTheme(
    themeMode: String = "DARK",
    content: @Composable () -> Unit
) {
    val useDark = when (themeMode.uppercase()) {
        "LIGHT" -> false
        "SYSTEM" -> isSystemInDarkTheme()
        else -> true
    }
    MaterialTheme(
        colorScheme = if (useDark) AtlasDarkColorScheme else AtlasLightColorScheme,
        typography = AtlasTypography,
        shapes = AtlasShapes,
        content = content
    )
}
