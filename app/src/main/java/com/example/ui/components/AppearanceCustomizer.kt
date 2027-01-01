package com.example.ui.components

import android.os.Build
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.ui.theme.*
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Interactive Dark/Light, Accent Color, Custom Hex, Surface Tint, Corner Radius,
 * Font Scale, AMOLED, High Contrast, and Dynamic Color customizer backed by DataStore.
 */
@Composable
fun AppearanceCustomizerSection(
    preferences: ThemePreferences,
    onModeChange: (ThemeModeOption) -> Unit,
    onAccentPresetChange: (AtlasAccentPreset) -> Unit,
    onCustomHexApply: (String) -> Unit,
    onAmoledChange: (Boolean) -> Unit,
    onHighContrastChange: (Boolean) -> Unit,
    onDynamicColorChange: (Boolean) -> Unit,
    onSurfaceTintChange: (SurfaceTintStyle) -> Unit,
    onCornerStyleChange: (CornerRadiusStyle) -> Unit,
    onFontScaleChange: (Float) -> Unit,
    onReset: () -> Unit
) {
    val effectiveDark = when (preferences.themeMode) {
        ThemeModeOption.DARK -> true
        ThemeModeOption.LIGHT -> false
        ThemeModeOption.SYSTEM -> isSystemInDarkTheme()
    }
    val dynamicSupported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    var showCustomHexEditor by remember(preferences.accentPreset) {
        mutableStateOf(preferences.accentPreset == AtlasAccentPreset.CUSTOM)
    }
    var hexInput by remember(preferences.customAccentHex) { mutableStateOf(preferences.customAccentHex) }
    val normalizedHex = AccentColorUtils.normalizeHex(hexInput)
    val customColor = AccentColorUtils.parseHexColor(hexInput) ?: preferences.resolvedAccentColor(effectiveDark)

    var sliderR by remember(preferences.customAccentHex) { mutableFloatStateOf(customColor.red) }
    var sliderG by remember(preferences.customAccentHex) { mutableFloatStateOf(customColor.green) }
    var sliderB by remember(preferences.customAccentHex) { mutableFloatStateOf(customColor.blue) }

    val activeAccent = MaterialTheme.colorScheme.primary
    val onAccent = MaterialTheme.colorScheme.onPrimary
    val onAccentRatio = AccentColorUtils.contrastRatio(onAccent, activeAccent)
    val onBgRatio = AccentColorUtils.contrastRatio(activeAccent, MaterialTheme.colorScheme.background)

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // 1. Live Interactive Preview Card
        Surface(
            shape = MaterialTheme.shapes.large,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier.fillMaxWidth().testTag("theme_live_preview_card")
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.linearGradient(
                            listOf(
                                MaterialTheme.colorScheme.primary.copy(alpha = if (effectiveDark) 0.16f else 0.10f),
                                Color.Transparent
                            )
                        )
                    )
                    .padding(16.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(MaterialTheme.shapes.small)
                                .background(MaterialTheme.colorScheme.primary),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                Icons.Rounded.Palette,
                                contentDescription = "Live theme preview",
                                tint = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                "Live Preview",
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold)
                            )
                            Text(
                                "${preferences.themeMode.label} • ${if (preferences.useDynamicColor && dynamicSupported) "Material You" else preferences.accentPreset.label} • ${preferences.cornerStyle.label}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Surface(
                            color = MaterialTheme.colorScheme.primaryContainer,
                            shape = MaterialTheme.shapes.small
                        ) {
                            Text(
                                "${(preferences.fontScale * 100).roundToInt()}%",
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = AtlasMonoFont),
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(10.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(
                                Brush.horizontalGradient(
                                    listOf(
                                        MaterialTheme.colorScheme.primary,
                                        MaterialTheme.colorScheme.primary.copy(alpha = 0.72f),
                                        MaterialTheme.colorScheme.secondary,
                                        MaterialTheme.colorScheme.primaryContainer
                                    )
                                )
                            )
                            .testTag("theme_live_accent_strip")
                    )

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            color = MaterialTheme.colorScheme.primary,
                            shape = MaterialTheme.shapes.small
                        ) {
                            Text(
                                "Primary Action",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                            )
                        }
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            shape = MaterialTheme.shapes.small,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                        ) {
                            Text(
                                "Btn ${String.format(Locale.US, "%.1f", onAccentRatio)}:1 ${AccentColorUtils.contrastGrade(onAccentRatio)}",
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = AtlasMonoFont),
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
                            )
                        }
                        Surface(
                            color = AtlasOperationalBg,
                            shape = MaterialTheme.shapes.small,
                            border = BorderStroke(1.dp, AtlasOperational.copy(alpha = 0.45f)),
                            modifier = Modifier.testTag("theme_saved_datastore_pill")
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
                            ) {
                                Icon(
                                    Icons.Rounded.Check,
                                    contentDescription = "Persisted to DataStore",
                                    tint = AtlasOperational,
                                    modifier = Modifier.size(12.dp)
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    "Saved",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = AtlasOperational
                                )
                            }
                        }
                    }
                    Text(
                        "Live accent ${AccentColorUtils.toHexString(activeAccent)} • Contrast vs background: ${String.format(Locale.US, "%.1f", onBgRatio)}:1 (${AccentColorUtils.contrastGrade(onBgRatio)}). Persisted in DataStore.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        // 2. Dark / Light / System Mode Selector
        AtlasCard(contentPadding = 14.dp) {
            Text("Theme Mode", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(4.dp))
            Text(
                "Persisted locally with Jetpack DataStore across restarts.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(10.dp))
            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                ThemeModeOption.entries.forEachIndexed { idx, mode ->
                    val icon = when (mode) {
                        ThemeModeOption.DARK -> Icons.Outlined.DarkMode
                        ThemeModeOption.LIGHT -> Icons.Outlined.LightMode
                        ThemeModeOption.SYSTEM -> Icons.Outlined.BrightnessAuto
                    }
                    SegmentedButton(
                        selected = preferences.themeMode == mode,
                        onClick = { onModeChange(mode) },
                        shape = SegmentedButtonDefaults.itemShape(idx, ThemeModeOption.entries.size),
                        icon = { Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp)) },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("theme_mode_${mode.storageKey.lowercase()}")
                    ) {
                        Text(mode.label)
                    }
                }
            }
        }

        // 3. Accent Color Swatches & Custom Hex Lab
        AtlasCard(contentPadding = 14.dp) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Accent Color", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                Text(
                    if (preferences.useDynamicColor && dynamicSupported) "Dynamic Override"
                    else AccentColorUtils.toHexString(activeAccent),
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = AtlasMonoFont),
                    color = MaterialTheme.colorScheme.primary
                )
            }
            Spacer(Modifier.height(10.dp))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                AtlasAccentPreset.selectablePresets().forEach { preset ->
                    val swatchColor = Color(if (effectiveDark) preset.darkPrimaryHex else preset.lightPrimaryHex)
                    val isSelected = !preferences.useDynamicColor && preferences.accentPreset == preset
                    val scale by animateFloatAsState(
                        targetValue = if (isSelected) 1.08f else 1.0f,
                        animationSpec = spring(dampingRatio = 0.6f, stiffness = 400f),
                        label = "swatch_scale"
                    )
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .clip(MaterialTheme.shapes.small)
                            .clickable {
                                onDynamicColorChange(false)
                                onAccentPresetChange(preset)
                                showCustomHexEditor = false
                            }
                            .padding(horizontal = 4.dp, vertical = 4.dp)
                            .semantics { contentDescription = "${preset.label} accent color" }
                            .testTag("accent_preset_${preset.storageKey.lowercase()}")
                    ) {
                        Box(
                            modifier = Modifier
                                .scale(scale)
                                .size(44.dp)
                                .clip(CircleShape)
                                .background(swatchColor)
                                .border(
                                    width = if (isSelected) 3.dp else 1.dp,
                                    color = if (isSelected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outline,
                                    shape = CircleShape
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            if (isSelected) {
                                Icon(
                                    Icons.Rounded.Check,
                                    contentDescription = "Selected",
                                    tint = AccentColorUtils.bestOnColor(swatchColor),
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(
                            preset.label.substringBefore(' '),
                            style = MaterialTheme.typography.labelSmall,
                            color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                // Custom Hex chip trigger
                val isCustomSelected = !preferences.useDynamicColor && preferences.accentPreset == AtlasAccentPreset.CUSTOM
                val customSwatch = AccentColorUtils.parseHexColor(preferences.customAccentHex) ?: AtlasCyan
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .clip(MaterialTheme.shapes.small)
                        .clickable {
                            showCustomHexEditor = !showCustomHexEditor
                            if (showCustomHexEditor) onDynamicColorChange(false)
                        }
                        .padding(horizontal = 4.dp, vertical = 4.dp)
                        .semantics { contentDescription = "Custom hex accent color" }
                        .testTag("accent_preset_custom")
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(
                                Brush.sweepGradient(
                                    listOf(
                                        Color(0xFF00D4E8),
                                        Color(0xFF1ED6A0),
                                        Color(0xFFF5A524),
                                        Color(0xFFFF6B5E),
                                        Color(0xFF3B9BFF),
                                        Color(0xFF00D4E8)
                                    )
                                )
                            )
                            .border(
                                width = if (isCustomSelected) 3.dp else 1.dp,
                                color = if (isCustomSelected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outline,
                                shape = CircleShape
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .size(24.dp)
                                .clip(CircleShape)
                                .background(customSwatch),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                Icons.Rounded.Tune,
                                contentDescription = null,
                                tint = AccentColorUtils.bestOnColor(customSwatch),
                                modifier = Modifier.size(14.dp)
                            )
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Custom",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (isCustomSelected || showCustomHexEditor) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            AnimatedVisibility(visible = showCustomHexEditor) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .clip(MaterialTheme.shapes.small)
                                .background(customColor)
                                .border(1.dp, MaterialTheme.colorScheme.outline, MaterialTheme.shapes.small)
                        )
                        OutlinedTextField(
                            value = hexInput,
                            onValueChange = { raw ->
                                if (raw.length <= 7) {
                                    hexInput = raw
                                    AccentColorUtils.parseHexColor(raw)?.let { c ->
                                        sliderR = c.red
                                        sliderG = c.green
                                        sliderB = c.blue
                                    }
                                }
                            },
                            label = { Text("Hex Accent (#RRGGBB)") },
                            isError = hexInput.isNotBlank() && normalizedHex == null,
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = AtlasMonoFont),
                            modifier = Modifier.weight(1f).testTag("custom_hex_input")
                        )
                    }

                    RgbChannelSlider("Red", sliderR, Color(0xFFEF5350)) {
                        sliderR = it
                        hexInput = AccentColorUtils.fromRgb(sliderR, sliderG, sliderB)
                    }
                    RgbChannelSlider("Green", sliderG, Color(0xFF1ED6A0)) {
                        sliderG = it
                        hexInput = AccentColorUtils.fromRgb(sliderR, sliderG, sliderB)
                    }
                    RgbChannelSlider("Blue", sliderB, Color(0xFF3B9BFF)) {
                        sliderB = it
                        hexInput = AccentColorUtils.fromRgb(sliderR, sliderG, sliderB)
                    }

                    Button(
                        onClick = {
                            normalizedHex?.let { validHex ->
                                onDynamicColorChange(false)
                                onCustomHexApply(validHex)
                            }
                        },
                        enabled = normalizedHex != null,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("apply_custom_hex_button")
                    ) {
                        Text(if (normalizedHex != null) "Apply $normalizedHex" else "Enter valid #RRGGBB hex")
                    }
                }
            }
        }

        // 4. Advanced Display, Surfaces, Shapes & Typography Scale
        AtlasCard(contentPadding = 14.dp) {
            Text("Advanced Display", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(6.dp))

            CustomizerToggleRow(
                title = "True Black (AMOLED)",
                subtitle = "Pure #000000 void background in Dark mode.",
                checked = preferences.amoledDark,
                enabled = true,
                tag = "toggle_amoled_dark",
                onChange = onAmoledChange
            )
            CustomizerToggleRow(
                title = "High Contrast",
                subtitle = "Stronger text ink and crisper component borders.",
                checked = preferences.highContrast,
                enabled = true,
                tag = "toggle_high_contrast",
                onChange = onHighContrastChange
            )
            CustomizerToggleRow(
                title = "Dynamic Color (Material You)",
                subtitle = if (dynamicSupported) "Use Android wallpaper palette instead of preset accent."
                else "Requires Android 12 (API 31) or newer.",
                checked = preferences.useDynamicColor && dynamicSupported,
                enabled = dynamicSupported,
                tag = "toggle_dynamic_color",
                onChange = onDynamicColorChange
            )

            Spacer(Modifier.height(8.dp))
            Text("Surface Tint", style = MaterialTheme.typography.labelLarge)
            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SurfaceTintStyle.entries.forEach { style ->
                    FilterChip(
                        selected = preferences.surfaceTint == style,
                        onClick = { onSurfaceTintChange(style) },
                        label = { Text(style.label) },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("surface_tint_${style.storageKey.lowercase()}")
                    )
                }
            }

            Spacer(Modifier.height(8.dp))
            Text("Corner Radius Style", style = MaterialTheme.typography.labelLarge)
            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                CornerRadiusStyle.entries.forEach { style ->
                    FilterChip(
                        selected = preferences.cornerStyle == style,
                        onClick = { onCornerStyleChange(style) },
                        label = { Text("${style.label} (${style.mediumDp}dp)") },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("corner_style_${style.storageKey.lowercase()}")
                    )
                }
            }

            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Typography Scale", style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
                Text(
                    "${(preferences.fontScale * 100).roundToInt()}%",
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = AtlasMonoFont),
                    color = MaterialTheme.colorScheme.primary
                )
            }
            var draftScale by remember(preferences.fontScale) { mutableFloatStateOf(preferences.fontScale) }
            Slider(
                value = draftScale,
                onValueChange = { draftScale = (it * 20f).roundToInt() / 20f },
                onValueChangeFinished = { onFontScaleChange(draftScale) },
                valueRange = 0.85f..1.20f,
                steps = 6,
                modifier = Modifier.fillMaxWidth().testTag("font_scale_slider")
            )

            Spacer(Modifier.height(4.dp))
            OutlinedButton(
                onClick = onReset,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("reset_theme_button")
            ) {
                Icon(Icons.Rounded.RestartAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Reset Appearance to Defaults")
            }
        }
    }
}

@Composable
private fun RgbChannelSlider(
    label: String,
    value: Float,
    tint: Color,
    onValueChange: (Float) -> Unit
) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            label.take(1),
            style = MaterialTheme.typography.labelMedium.copy(fontFamily = AtlasMonoFont, fontWeight = FontWeight.Bold),
            color = tint,
            modifier = Modifier.width(16.dp)
        )
        Slider(
            value = value,
            onValueChange = onValueChange,
            colors = SliderDefaults.colors(thumbColor = tint, activeTrackColor = tint),
            modifier = Modifier.weight(1f)
        )
        Text(
            "${(value * 255f).roundToInt()}",
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = AtlasMonoFont),
            modifier = Modifier.width(30.dp)
        )
    }
}

@Composable
private fun CustomizerToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean,
    tag: String,
    onChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.titleSmall,
                color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(Modifier.width(8.dp))
        Switch(
            checked = checked,
            enabled = enabled,
            onCheckedChange = onChange,
            modifier = Modifier.testTag(tag)
        )
    }
}
