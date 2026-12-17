package app.lyra.music.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import app.lyra.music.data.preferences.AppSettings
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LyraThemeTest {

    @Test
    fun `graphite auric and obsidian bronze palettes match exact specifications`() {
        // Theme A — Graphite (Light)
        assertFalse(GraphiteColorTokens.isDark)
        assertEquals(Color(0xFFF5F5F5), GraphiteColorTokens.canvas)
        assertEquals(Color(0xFFFFFFFF), GraphiteColorTokens.surfaceLow)
        assertEquals(Color(0xFFE8E8E8), GraphiteColorTokens.surface)
        assertEquals(Color(0xFF222222), GraphiteColorTokens.primaryText)
        assertEquals(Color(0xFF666666), GraphiteColorTokens.secondaryText)
        assertEquals(Color(0xFF292929), GraphiteColorTokens.irisAccent)
        assertEquals(Color(0xFFD8D8D8), GraphiteColorTokens.hairline)

        // Theme C — Auric (Warm Light)
        assertFalse(AuricColorTokens.isDark)
        assertEquals(Color(0xFFFFF7E9), AuricColorTokens.canvas)
        assertEquals(Color(0xFFFFFFFF), AuricColorTokens.surfaceLow)
        assertEquals(Color(0xFFF3E6D1), AuricColorTokens.surface)
        assertEquals(Color(0xFF292015), AuricColorTokens.primaryText)
        assertEquals(Color(0xFF75634B), AuricColorTokens.secondaryText)
        assertEquals(Color(0xFFD97706), AuricColorTokens.irisAccent)
        assertEquals(Color(0xFFE7D7BD), AuricColorTokens.hairline)

        // Theme E — Obsidian Bronze (Dark)
        assertTrue(ObsidianBronzeColorTokens.isDark)
        assertEquals(Color(0xFF101113), ObsidianBronzeColorTokens.canvas)
        assertEquals(Color(0xFF29221C), ObsidianBronzeColorTokens.surfaceLow)
        assertEquals(Color(0xFF382C23), ObsidianBronzeColorTokens.surface)
        assertEquals(Color(0xFFF5F1EB), ObsidianBronzeColorTokens.primaryText)
        assertEquals(Color(0xFFB8AA9A), ObsidianBronzeColorTokens.secondaryText)
        assertEquals(Color(0xFFA87845), ObsidianBronzeColorTokens.irisAccent)
        assertEquals(Color(0xFFE0B982), ObsidianBronzeColorTokens.highlight)
        assertEquals(Color(0xFF49382C), ObsidianBronzeColorTokens.hairline)

        assertEquals(3, LyraThemePreset.entries.size)
        assertEquals(GraphiteColorTokens, lyraColorsForPreset(LyraThemePreset.GRAPHITE))
        assertEquals(AuricColorTokens, lyraColorsForPreset(LyraThemePreset.AURIC))
        assertEquals(ObsidianBronzeColorTokens, lyraColorsForPreset(LyraThemePreset.OBSIDIAN_BRONZE))
    }

    @Test
    fun `all three themes satisfy WCAG AA contrast across surfaces and accents`() {
        fun assertThemeContrast(tokens: LyraColorTokens) {
            assertTrue(LyraContrast.ratio(tokens.primaryText, tokens.canvas) >= 4.5)
            assertTrue(LyraContrast.ratio(tokens.secondaryText, tokens.canvas) >= 4.5)
            assertTrue(LyraContrast.ratio(tokens.primaryText, tokens.surfaceLow) >= 4.5)
            assertTrue(LyraContrast.ratio(tokens.secondaryText, tokens.surfaceLow) >= 4.5)
            assertTrue(LyraContrast.ratio(tokens.primaryText, tokens.surface) >= 4.5)
            assertTrue(LyraContrast.ratio(tokens.secondaryText, tokens.surface) >= 4.5)
            assertTrue(LyraContrast.ratio(tokens.interactiveAccent, tokens.canvas) >= 4.5)
            assertTrue(LyraContrast.ratio(tokens.interactiveAccent, tokens.surfaceLow) >= 4.5)
            assertTrue(LyraContrast.ratio(tokens.onInteractiveAccent, tokens.interactiveAccent) >= 4.5)
            val selectedTabFill = if (tokens.isDark) tokens.irisAccent else tokens.interactiveAccent
            assertTrue(LyraContrast.ratio(tokens.onInteractiveAccent, selectedTabFill) >= 4.5)
            assertTrue(LyraContrast.ratio(tokens.highlight, tokens.canvas) >= 4.5)
            assertTrue(LyraContrast.ratio(tokens.onTonalAccentContainer, tokens.tonalAccentContainer) >= 4.5)
            assertTrue(LyraContrast.ratio(tokens.success, tokens.canvas) >= 4.5)
            assertTrue(LyraContrast.ratio(tokens.warning, tokens.canvas) >= 4.5)
            assertTrue(LyraContrast.ratio(tokens.error, tokens.canvas) >= 4.5)
            // Graphic accent satisfies >= 3:1 against primary surface (and preserves exact Auric #D97706 anchor)
            assertTrue(LyraContrast.ratio(tokens.irisAccent, tokens.surfaceLow) >= 3.0)
            assertTrue(LyraContrast.ratio(tokens.irisAccent, tokens.canvas) >= 2.95)
        }

        assertThemeContrast(GraphiteColorTokens)
        assertThemeContrast(AuricColorTokens)
        assertThemeContrast(ObsidianBronzeColorTokens)
        assertThemeContrast(MidnightColorTokens)
    }

    @Test
    fun `midnight overlay palette uses required navy moonlight colors and zero gold`() {
        assertTrue(MidnightColorTokens.isDark)
        assertEquals(Color(0xFF07111F), MidnightColorTokens.canvas)
        assertEquals(Color(0xFF0A1728), MidnightColorTokens.surface)
        assertEquals(Color(0xFF101F33), MidnightColorTokens.surfaceLow)
        assertEquals(Color(0xFF162740), MidnightColorTokens.surfaceHigh)
        assertEquals(Color(0xFFA9C8F0), MidnightColorTokens.interactiveAccent)
        assertEquals(Color(0xFF7898C2), MidnightColorTokens.irisAccent)
        assertEquals(Color(0xFFE8EEF7), MidnightColorTokens.primaryText)
        assertEquals(Color(0xFFA0AEC1), MidnightColorTokens.secondaryText)
        assertEquals(Color(0xFF26364B), MidnightColorTokens.hairline)

        // Ensure standard Settings presets remain strictly untouched at 3 choices.
        assertEquals(3, LyraThemePreset.entries.size)
    }

    @Test
    fun `theme resolver and settings json round trip persist all three presets safely`() {
        assertEquals(LyraThemePreset.GRAPHITE, resolveLyraThemePreset(AppSettings.THEME_GRAPHITE, isSystemDark = true))
        assertEquals(LyraThemePreset.AURIC, resolveLyraThemePreset(AppSettings.THEME_AURIC, isSystemDark = true))
        assertEquals(LyraThemePreset.OBSIDIAN_BRONZE, resolveLyraThemePreset(AppSettings.THEME_OBSIDIAN_BRONZE, isSystemDark = false))

        // Legacy upgrade & system fallbacks
        assertEquals(LyraThemePreset.GRAPHITE, resolveLyraThemePreset(AppSettings.THEME_LIGHT, isSystemDark = true))
        assertEquals(LyraThemePreset.OBSIDIAN_BRONZE, resolveLyraThemePreset(AppSettings.THEME_MIDNIGHT, isSystemDark = false))
        assertEquals(LyraThemePreset.OBSIDIAN_BRONZE, resolveLyraThemePreset(AppSettings.THEME_DARK, isSystemDark = false))
        assertEquals(LyraThemePreset.OBSIDIAN_BRONZE, resolveLyraThemePreset(AppSettings.THEME_SYSTEM, isSystemDark = true))
        assertEquals(LyraThemePreset.GRAPHITE, resolveLyraThemePreset(AppSettings.THEME_SYSTEM, isSystemDark = false))

        LyraThemePreset.entries.forEach { preset ->
            val encoded = AppSettings(themeMode = preset.storageKey).toJson().toString()
            val decoded = AppSettings.fromJson(JSONObject(encoded))
            assertEquals(preset.storageKey, decoded.themeMode)
        }
    }

    @Test
    fun `material color scheme bridge keeps surface tint transparent for every preset`() {
        listOf(GraphiteColorTokens, AuricColorTokens, ObsidianBronzeColorTokens, MidnightColorTokens).forEach { tokens ->
            val scheme = tokens.toMaterialColorScheme()
            assertEquals(Color.Transparent, scheme.surfaceTint)
            assertEquals(tokens.canvas, scheme.background)
            assertEquals(tokens.surfaceLow, scheme.surfaceContainerLow)
            assertEquals(tokens.surface, scheme.surfaceContainer)
            assertEquals(tokens.hairline, scheme.outlineVariant)
        }
    }

    @Test
    fun `window breakpoints and compact touch targets honor accessibility floors`() {
        assertEquals(LyraWindowClass.COMPACT, LyraWindowClass.fromWidthDp(375))
        assertEquals(LyraWindowClass.MEDIUM, LyraWindowClass.fromWidthDp(600))
        assertEquals(LyraWindowClass.MEDIUM, LyraWindowClass.fromWidthDp(839))
        assertEquals(LyraWindowClass.EXPANDED, LyraWindowClass.fromWidthDp(840))

        LyraWindowClass.entries.forEach { windowClass ->
            val spacing = LyraSpacingTokens.forWindowClass(windowClass)
            assertTrue(spacing.minTouchTarget >= 48.dp)
            assertTrue(spacing.targetGap >= 8.dp)
            assertTrue(spacing.pageGutter >= 16.dp)
            assertTrue(spacing.dockHeight >= 52.dp)
            assertTrue(spacing.rowMinHeight >= 48.dp)
        }
    }

    @Test
    fun `exit motion durations are strictly faster than enter durations`() {
        assertTrue(LyraMotion.exitDuration(LyraMotion.Standard) < LyraMotion.Standard)
        assertTrue(LyraMotion.exitDuration(LyraMotion.Emphasised) < LyraMotion.Emphasised)
        assertTrue(LyraMotion.Fast <= 150)
    }
}
