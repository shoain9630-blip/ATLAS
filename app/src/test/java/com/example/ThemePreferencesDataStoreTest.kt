package com.example

import android.content.Context
import androidx.compose.ui.graphics.Color
import androidx.test.core.app.ApplicationProvider
import com.example.core.data.WorkspacePrefsRepository
import com.example.ui.theme.AccentColorUtils
import com.example.ui.theme.AtlasAccentPreset
import com.example.ui.theme.CornerRadiusStyle
import com.example.ui.theme.SurfaceTintStyle
import com.example.ui.theme.ThemeModeOption
import com.example.ui.theme.ThemePreferences
import com.example.ui.theme.buildAtlasColorScheme
import com.example.ui.theme.buildAtlasTypography
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ThemePreferencesDataStoreTest {

    @Test
    fun accentColorUtilsValidatesHexAndComputesContrast() {
        assertEquals("#00D4E8", AccentColorUtils.normalizeHex("00d4e8"))
        assertEquals("#FF6B5E", AccentColorUtils.normalizeHex(" #ff6b5e "))
        assertNull(AccentColorUtils.normalizeHex("#12345"))
        assertNull(AccentColorUtils.normalizeHex("not-a-color"))

        val brightCyan = AccentColorUtils.parseHexColor("#00D4E8")!!
        val darkInk = AccentColorUtils.bestOnColor(brightCyan)
        assertTrue(AccentColorUtils.contrastRatio(darkInk, brightCyan) >= 4.5)

        val deepNavy = AccentColorUtils.parseHexColor("#0A1A3A")!!
        val lightInk = AccentColorUtils.bestOnColor(deepNavy)
        assertEquals(Color(0xFFF6F9FC), lightInk)

        assertEquals("AAA", AccentColorUtils.contrastGrade(8.2))
        assertEquals("AA", AccentColorUtils.contrastGrade(5.0))
        assertEquals("Low", AccentColorUtils.contrastGrade(2.1))
    }

    @Test
    fun buildColorSchemeRespectsAmoledContrastCustomHexAndTypographyScale() {
        val defaultDark = buildAtlasColorScheme(ThemePreferences(), useDark = true)
        val amoledDark = buildAtlasColorScheme(
            ThemePreferences(
                amoledDark = true,
                highContrast = true,
                accentPreset = AtlasAccentPreset.CUSTOM,
                customAccentHex = "#FF8C00"
            ),
            useDark = true
        )

        assertEquals(Color.Black, amoledDark.background)
        assertNotEquals(defaultDark.background, amoledDark.background)
        assertEquals(Color(0xFFFF8C00), amoledDark.primary)
        assertEquals(Color.White, amoledDark.onBackground)

        val lightScheme = buildAtlasColorScheme(
            ThemePreferences(
                themeMode = ThemeModeOption.LIGHT,
                accentPreset = AtlasAccentPreset.EMERALD,
                surfaceTint = SurfaceTintStyle.ACCENT
            ),
            useDark = false
        )
        assertEquals(Color(AtlasAccentPreset.EMERALD.lightPrimaryHex), lightScheme.primary)
        assertTrue(AccentColorUtils.relativeLuminance(lightScheme.background) > 0.8)

        val baseBody = buildAtlasTypography(1.0f).bodyMedium.fontSize.value
        val largeBody = buildAtlasTypography(1.2f).bodyMedium.fontSize.value
        assertTrue(largeBody > baseBody)
    }

    @Test
    fun dataStorePersistsAndResetsAllAppearancePreferences() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = WorkspacePrefsRepository(context)

        repo.setThemeMode("LIGHT")
        repo.setAccentPreset(AtlasAccentPreset.AMBER)
        repo.setCustomAccentHex("1ed6a0")
        repo.setAmoledDark(true)
        repo.setHighContrast(true)
        repo.setUseDynamicColor(true)
        repo.setSurfaceTint(SurfaceTintStyle.ACCENT)
        repo.setCornerStyle(CornerRadiusStyle.SHARP)
        repo.setFontScale(1.15f)

        val saved = repo.themePreferences.first()
        assertEquals(ThemeModeOption.LIGHT, saved.themeMode)
        assertEquals(AtlasAccentPreset.CUSTOM, saved.accentPreset)
        assertEquals("#1ED6A0", saved.customAccentHex)
        assertTrue(saved.amoledDark)
        assertTrue(saved.highContrast)
        assertTrue(saved.useDynamicColor)
        assertEquals(SurfaceTintStyle.ACCENT, saved.surfaceTint)
        assertEquals(CornerRadiusStyle.SHARP, saved.cornerStyle)
        assertEquals(1.15f, saved.fontScale, 0.001f)

        // Ensure invalid hex is ignored and preserves previous valid color
        repo.setCustomAccentHex("ZZZ")
        assertEquals("#1ED6A0", repo.themePreferences.first().customAccentHex)

        repo.resetThemePreferences()
        val reset = repo.themePreferences.first()
        assertEquals(ThemeModeOption.DARK, reset.themeMode)
        assertEquals(AtlasAccentPreset.CYAN, reset.accentPreset)
        assertEquals("#00D4E8", reset.customAccentHex)
        assertEquals(false, reset.amoledDark)
        assertEquals(false, reset.highContrast)
        assertEquals(false, reset.useDynamicColor)
        assertEquals(SurfaceTintStyle.COOL, reset.surfaceTint)
        assertEquals(CornerRadiusStyle.STANDARD, reset.cornerStyle)
        assertEquals(1.0f, reset.fontScale, 0.001f)
    }
}
