package app.lyra.music.ui.screens.settings

import app.lyra.music.LibraryUi
import app.lyra.music.data.OnboardingStep
import app.lyra.music.data.preferences.AppSettings
import app.lyra.music.ui.state.buildLyraLibrarySummary
import app.lyra.music.ui.navigation.LyraTab
import app.lyra.music.ui.theme.LyraContrast
import app.lyra.music.ui.theme.LyraThemePreset
import app.lyra.music.ui.theme.lyraColorsForPreset
import app.lyra.music.ui.theme.resolveLyraThemePreset
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LyraCleanupAndSettingsTest {

    @Test
    fun `onboarding step progression covers welcome plus six LYRA studio tour steps including Jam`() {
        val steps = OnboardingStep.entries
        assertEquals(
            listOf(
                OnboardingStep.WELCOME,
                OnboardingStep.LISTEN,
                OnboardingStep.DISCOVER,
                OnboardingStep.SEARCH,
                OnboardingStep.JAM,
                OnboardingStep.SHELF,
                OnboardingStep.FINISH,
            ),
            steps,
        )
        assertEquals(6, OnboardingStep.TOUR_COUNT)
        assertFalse(OnboardingStep.WELCOME.isTourStep)
        assertNull(OnboardingStep.WELCOME.previous())
        assertEquals(OnboardingStep.LISTEN, OnboardingStep.WELCOME.next())
        assertEquals(1, OnboardingStep.LISTEN.tourIndex)
        assertEquals(6, OnboardingStep.FINISH.tourIndex)
        assertEquals(OnboardingStep.WELCOME, OnboardingStep.LISTEN.previous())
        assertNull(OnboardingStep.FINISH.next())

        // Verify tour routes match real active LYRA tabs cleanly
        assertEquals(LyraTab.LISTEN.route, OnboardingStep.LISTEN.tabRoute)
        assertEquals(LyraTab.DISCOVER.route, OnboardingStep.DISCOVER.tabRoute)
        assertEquals(LyraTab.SEARCH.route, OnboardingStep.SEARCH.tabRoute)
        assertEquals(LyraTab.JAM.route, OnboardingStep.JAM.tabRoute)
        assertEquals(LyraTab.SHELF.route, OnboardingStep.SHELF.tabRoute)
        assertEquals(LyraTab.LISTEN.route, OnboardingStep.FINISH.tabRoute)
    }

    @Test
    fun `three LYRA themes keep selected card label and check badge contrast accessible`() {
        LyraThemePreset.entries.forEach { preset ->
            val tokens = lyraColorsForPreset(preset)
            // Selected preview card fills with tonalAccentContainer + onTonalAccentContainer text
            assertTrue(
                "Title on selected tonal card must pass 4.5:1 for $preset",
                LyraContrast.ratio(tokens.onTonalAccentContainer, tokens.tonalAccentContainer) >= 4.5,
            )
            // Selected radio circle fills with interactiveAccent + onInteractiveAccent checkmark
            assertTrue(
                "Badge check contrast must pass 4.5:1 for $preset",
                LyraContrast.ratio(tokens.onInteractiveAccent, tokens.interactiveAccent) >= 4.5,
            )
            // Unselected card sits on surfaceLowest with primaryText
            assertTrue(
                "Title on unselected card must pass 4.5:1 for $preset",
                LyraContrast.ratio(tokens.primaryText, tokens.surfaceLowest) >= 4.5,
            )
        }
        assertEquals(LyraThemePreset.GRAPHITE, resolveLyraThemePreset(AppSettings.THEME_GRAPHITE))
        assertEquals(LyraThemePreset.AURIC, resolveLyraThemePreset(AppSettings.THEME_AURIC))
        assertEquals(LyraThemePreset.OBSIDIAN_BRONZE, resolveLyraThemePreset(AppSettings.THEME_OBSIDIAN_BRONZE))
    }

    @Test
    fun `obsolete App Style and glass keys are never emitted by AppSettings and legacy JSON decodes cleanly`() {
        val serialized = AppSettings().toJson()
        listOf(
            "surfaceStyle",
            "glassTransparency",
            "glassBlur",
            "glassSaturation",
            "glassTint",
            "glassTintDarkness",
        ).forEach { obsoleteKey ->
            assertFalse("AppSettings.toJson must omit removed key $obsoleteKey", serialized.has(obsoleteKey))
        }

        val oldBackup = JSONObject()
            .put("themeMode", AppSettings.THEME_OBSIDIAN_BRONZE)
            .put("surfaceStyle", "glass")
            .put("glassTransparency", 0.5)
            .put("glassBlur", 22.0)
            .put("fullScreenDetailCover", true)

        val restored = AppSettings.fromJson(oldBackup)
        assertEquals(AppSettings.THEME_OBSIDIAN_BRONZE, restored.themeMode)
        assertTrue(restored.fullScreenDetailCover)
        assertFalse(restored.analyticsEnabled)
    }

    @Test
    fun `library summary computes playlist, artist, local audio, and offline counts cleanly`() {
        val summary = buildLyraLibrarySummary(
            libraryUi = LibraryUi(),
            localPlaylists = emptyList(),
            youTubePlaylists = emptyList(),
            localTracks = emptyList(),
            favorites = emptySet(),
            downloads = emptyMap(),
            pins = emptyList(),
        )
        assertEquals(0, summary.playlistCount)
        assertEquals(0, summary.localTrackCount)
        assertEquals(0, summary.downloadedTrackCount)
    }
}
