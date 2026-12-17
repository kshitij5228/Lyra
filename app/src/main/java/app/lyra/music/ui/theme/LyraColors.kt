package app.lyra.music.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import app.lyra.music.data.preferences.AppSettings
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * The three official visual identities supported by LYRA:
 * - [GRAPHITE]: neutral, crisp daylight studio theme without purple accents.
 * - [AURIC]: warm ivory parchment light theme using amber strictly for key actions & active states.
 * - [OBSIDIAN_BRONZE]: deep obsidian dark theme with warm bronze surfaces and sand highlights.
 */
enum class LyraThemePreset(
    val storageKey: String,
    val isDark: Boolean,
) {
    GRAPHITE(storageKey = AppSettings.THEME_GRAPHITE, isDark = false),
    AURIC(storageKey = AppSettings.THEME_AURIC, isDark = false),
    OBSIDIAN_BRONZE(storageKey = AppSettings.THEME_OBSIDIAN_BRONZE, isDark = true),
}

/**
 * Resolves any saved [AppSettings.themeMode] value (including legacy `"midnight"`, `"light"`, `"dark"`,
 * or `"system"` settings restored from older backups) onto one of the three official LYRA presets.
 */
fun resolveLyraThemePreset(
    themeMode: String?,
    isSystemDark: Boolean = true,
): LyraThemePreset = when (themeMode) {
    AppSettings.THEME_GRAPHITE -> LyraThemePreset.GRAPHITE
    AppSettings.THEME_AURIC -> LyraThemePreset.AURIC
    AppSettings.THEME_OBSIDIAN_BRONZE -> LyraThemePreset.OBSIDIAN_BRONZE
    AppSettings.THEME_MIDNIGHT -> LyraThemePreset.OBSIDIAN_BRONZE
    AppSettings.THEME_LIGHT -> LyraThemePreset.GRAPHITE
    AppSettings.THEME_DARK -> LyraThemePreset.OBSIDIAN_BRONZE
    else -> if (isSystemDark) LyraThemePreset.OBSIDIAN_BRONZE else LyraThemePreset.GRAPHITE
}

/** Exact color definitions for the three official LYRA themes. */
object LyraPalette {
    // Theme A — Graphite (Light, neutral)
    val GraphiteBackground = Color(0xFFF5F5F5)
    val GraphitePrimarySurface = Color(0xFFFFFFFF)
    val GraphiteSecondarySurface = Color(0xFFE8E8E8)
    val GraphiteSurfaceHigh = Color(0xFFE0E0E0)
    val GraphiteSurfaceHighest = Color(0xFFD8D8D8)
    val GraphitePrimaryText = Color(0xFF222222)
    val GraphiteSecondaryText = Color(0xFF666666)
    val GraphiteTertiaryText = Color(0xFF616161)
    val GraphiteAccent = Color(0xFF292929)
    val GraphiteBorder = Color(0xFFD8D8D8)
    val GraphiteOutlineStrong = Color(0xFF9E9E9E)

    // Theme C — Auric (Warm Light, restrained amber)
    val AuricBackground = Color(0xFFFFF7E9)
    val AuricPrimarySurface = Color(0xFFFFFFFF)
    val AuricSecondarySurface = Color(0xFFF3E6D1)
    val AuricSurfaceHigh = Color(0xFFEDE0C8)
    val AuricSurfaceHighest = Color(0xFFE7D7BD)
    val AuricPrimaryText = Color(0xFF292015)
    val AuricSecondaryText = Color(0xFF75634B)
    val AuricTertiaryText = Color(0xFF6E5C45)
    val AuricAccent = Color(0xFFD97706)
    val AuricAccentInteractive = Color(0xFFB45309)
    val AuricBorder = Color(0xFFE7D7BD)
    val AuricOutlineStrong = Color(0xFFAE997B)

    // Theme E — Obsidian Bronze (Dark, warm charcoal & brushed bronze)
    val ObsidianBronzeBackground = Color(0xFF101113)
    val ObsidianBronzeSurfaceLowest = Color(0xFF101113)
    val ObsidianBronzePrimarySurface = Color(0xFF29221C)
    val ObsidianBronzeSecondarySurface = Color(0xFF382C23)
    val ObsidianBronzeSurfaceHigh = Color(0xFF382C23)
    val ObsidianBronzeSurfaceHighest = Color(0xFF49382C)
    val ObsidianBronzePrimaryText = Color(0xFFF5F1EB)
    val ObsidianBronzeSecondaryText = Color(0xFFB8AA9A)
    val ObsidianBronzeTertiaryText = Color(0xFFA89989)
    val ObsidianBronzeAccent = Color(0xFFA87845)
    val ObsidianBronzeHighlight = Color(0xFFE0B982)
    val ObsidianBronzeBorder = Color(0xFF49382C)
    val ObsidianBronzeOutlineStrong = Color(0xFF8C6E58)
    val ObsidianBronzeSelectedContainer = Color(0xFF382C23)

    // Calibrated semantic feedback roles meeting WCAG AA >= 4.5:1 per theme
    val GraphiteSuccess = Color(0xFF236842)
    val GraphiteSuccessContainer = Color(0xFFE2EFE7)
    val GraphiteWarning = Color(0xFF8A510A)
    val GraphiteWarningContainer = Color(0xFFF5EBDC)
    val GraphiteError = Color(0xFFB03030)
    val GraphiteErrorContainer = Color(0xFFF7E4E4)

    val AuricSuccess = Color(0xFF286C44)
    val AuricSuccessContainer = Color(0xFFE8F1E4)
    val AuricWarning = Color(0xFF8E5209)
    val AuricWarningContainer = Color(0xFFF5E6CC)
    val AuricError = Color(0xFFB23434)
    val AuricErrorContainer = Color(0xFFFCE6E2)

    val ObsidianBronzeSuccess = Color(0xFF75C398)
    val ObsidianBronzeSuccessContainer = Color(0xFF1C2E24)
    val ObsidianBronzeWarning = Color(0xFFE0B982)
    val ObsidianBronzeWarningContainer = Color(0xFF382C23)
    val ObsidianBronzeError = Color(0xFFEF7E7E)
    val ObsidianBronzeErrorContainer = Color(0xFF3B2120)

    // Theme M — Natural Night (Midnight Mode seasonal nocturnal palette, zero gold)
    val MidnightMainBackground = Color(0xFF07111F)
    val MidnightSecondaryBackground = Color(0xFF0A1728)
    val MidnightPrimarySurface = Color(0xFF101F33)
    val MidnightElevatedSurface = Color(0xFF162740)
    val MidnightPrimaryAccent = Color(0xFFA9C8F0)
    val MidnightSecondaryAccent = Color(0xFF7898C2)
    val MidnightPrimaryText = Color(0xFFE8EEF7)
    val MidnightSecondaryText = Color(0xFFA0AEC1)
    val MidnightBorder = Color(0xFF26364B)
    val MidnightOutlineStrong = Color(0xFF3E536E)
    val MidnightSuccess = Color(0xFF75C398)
    val MidnightSuccessContainer = Color(0xFF102826)
    val MidnightError = Color(0xFFEF8E8E)
    val MidnightErrorContainer = Color(0xFF341C24)
}

@Immutable
data class LyraColorTokens(
    val isDark: Boolean,
    val canvas: Color,
    val surfaceLowest: Color,
    val surfaceLow: Color,
    val surface: Color,
    val surfaceHigh: Color,
    val surfaceHighest: Color,
    val primaryText: Color,
    val secondaryText: Color,
    val tertiaryText: Color,
    val irisAccent: Color,
    val interactiveAccent: Color,
    val highlight: Color = interactiveAccent,
    val onInteractiveAccent: Color,
    val tonalAccentContainer: Color,
    val onTonalAccentContainer: Color,
    val hairline: Color,
    val outlineStrong: Color,
    val scrim: Color,
    val artworkHairline: Color,
    val pressedOverlay: Color,
    val dockSurface: Color,
    val dockTrack: Color,
    val success: Color,
    val successContainer: Color,
    val warning: Color,
    val warningContainer: Color,
    val error: Color,
    val errorContainer: Color,
) {
    val accent: Color get() = irisAccent
}

val GraphiteColorTokens = LyraColorTokens(
    isDark = false,
    canvas = LyraPalette.GraphiteBackground,
    surfaceLowest = LyraPalette.GraphitePrimarySurface,
    surfaceLow = LyraPalette.GraphitePrimarySurface,
    surface = LyraPalette.GraphiteSecondarySurface,
    surfaceHigh = LyraPalette.GraphiteSurfaceHigh,
    surfaceHighest = LyraPalette.GraphiteSurfaceHighest,
    primaryText = LyraPalette.GraphitePrimaryText,
    secondaryText = LyraPalette.GraphiteSecondaryText,
    tertiaryText = LyraPalette.GraphiteTertiaryText,
    irisAccent = LyraPalette.GraphiteAccent,
    interactiveAccent = LyraPalette.GraphiteAccent,
    highlight = LyraPalette.GraphiteAccent,
    onInteractiveAccent = LyraPalette.GraphitePrimarySurface,
    tonalAccentContainer = LyraPalette.GraphiteSecondarySurface,
    onTonalAccentContainer = LyraPalette.GraphitePrimaryText,
    hairline = LyraPalette.GraphiteBorder,
    outlineStrong = LyraPalette.GraphiteOutlineStrong,
    scrim = Color(0x88222222),
    artworkHairline = LyraPalette.GraphitePrimaryText.copy(alpha = 0.12f),
    pressedOverlay = LyraPalette.GraphitePrimaryText.copy(alpha = 0.06f),
    dockSurface = LyraPalette.GraphitePrimarySurface,
    dockTrack = LyraPalette.GraphiteSecondarySurface,
    success = LyraPalette.GraphiteSuccess,
    successContainer = LyraPalette.GraphiteSuccessContainer,
    warning = LyraPalette.GraphiteWarning,
    warningContainer = LyraPalette.GraphiteWarningContainer,
    error = LyraPalette.GraphiteError,
    errorContainer = LyraPalette.GraphiteErrorContainer,
)

val AuricColorTokens = LyraColorTokens(
    isDark = false,
    canvas = LyraPalette.AuricBackground,
    surfaceLowest = LyraPalette.AuricPrimarySurface,
    surfaceLow = LyraPalette.AuricPrimarySurface,
    surface = LyraPalette.AuricSecondarySurface,
    surfaceHigh = LyraPalette.AuricSurfaceHigh,
    surfaceHighest = LyraPalette.AuricSurfaceHighest,
    primaryText = LyraPalette.AuricPrimaryText,
    secondaryText = LyraPalette.AuricSecondaryText,
    tertiaryText = LyraPalette.AuricTertiaryText,
    irisAccent = LyraPalette.AuricAccent,
    interactiveAccent = LyraPalette.AuricAccentInteractive,
    highlight = LyraPalette.AuricAccentInteractive,
    onInteractiveAccent = LyraPalette.AuricPrimarySurface,
    tonalAccentContainer = LyraPalette.AuricSecondarySurface,
    onTonalAccentContainer = LyraPalette.AuricPrimaryText,
    hairline = LyraPalette.AuricBorder,
    outlineStrong = LyraPalette.AuricOutlineStrong,
    scrim = Color(0x88292015),
    artworkHairline = LyraPalette.AuricPrimaryText.copy(alpha = 0.12f),
    pressedOverlay = LyraPalette.AuricPrimaryText.copy(alpha = 0.06f),
    dockSurface = LyraPalette.AuricPrimarySurface,
    dockTrack = LyraPalette.AuricSecondarySurface,
    success = LyraPalette.AuricSuccess,
    successContainer = LyraPalette.AuricSuccessContainer,
    warning = LyraPalette.AuricWarning,
    warningContainer = LyraPalette.AuricWarningContainer,
    error = LyraPalette.AuricError,
    errorContainer = LyraPalette.AuricErrorContainer,
)

val ObsidianBronzeColorTokens = LyraColorTokens(
    isDark = true,
    canvas = LyraPalette.ObsidianBronzeBackground,
    surfaceLowest = LyraPalette.ObsidianBronzeSurfaceLowest,
    surfaceLow = LyraPalette.ObsidianBronzePrimarySurface,
    surface = LyraPalette.ObsidianBronzeSecondarySurface,
    surfaceHigh = LyraPalette.ObsidianBronzeSurfaceHigh,
    surfaceHighest = LyraPalette.ObsidianBronzeSurfaceHighest,
    primaryText = LyraPalette.ObsidianBronzePrimaryText,
    secondaryText = LyraPalette.ObsidianBronzeSecondaryText,
    tertiaryText = LyraPalette.ObsidianBronzeTertiaryText,
    irisAccent = LyraPalette.ObsidianBronzeAccent,
    interactiveAccent = LyraPalette.ObsidianBronzeHighlight,
    highlight = LyraPalette.ObsidianBronzeHighlight,
    onInteractiveAccent = LyraPalette.ObsidianBronzeBackground,
    tonalAccentContainer = LyraPalette.ObsidianBronzeSelectedContainer,
    onTonalAccentContainer = LyraPalette.ObsidianBronzePrimaryText,
    hairline = LyraPalette.ObsidianBronzeBorder,
    outlineStrong = LyraPalette.ObsidianBronzeOutlineStrong,
    scrim = Color(0xA6000000),
    artworkHairline = LyraPalette.ObsidianBronzePrimaryText.copy(alpha = 0.14f),
    pressedOverlay = LyraPalette.ObsidianBronzePrimaryText.copy(alpha = 0.08f),
    dockSurface = LyraPalette.ObsidianBronzePrimarySurface,
    dockTrack = LyraPalette.ObsidianBronzeSurfaceHighest,
    success = LyraPalette.ObsidianBronzeSuccess,
    successContainer = LyraPalette.ObsidianBronzeSuccessContainer,
    warning = LyraPalette.ObsidianBronzeWarning,
    warningContainer = LyraPalette.ObsidianBronzeWarningContainer,
    error = LyraPalette.ObsidianBronzeError,
    errorContainer = LyraPalette.ObsidianBronzeErrorContainer,
)

val MidnightColorTokens = LyraColorTokens(
    isDark = true,
    canvas = LyraPalette.MidnightMainBackground,
    surfaceLowest = LyraPalette.MidnightMainBackground,
    surfaceLow = LyraPalette.MidnightPrimarySurface,
    surface = LyraPalette.MidnightSecondaryBackground,
    surfaceHigh = LyraPalette.MidnightElevatedSurface,
    surfaceHighest = LyraPalette.MidnightElevatedSurface,
    primaryText = LyraPalette.MidnightPrimaryText,
    secondaryText = LyraPalette.MidnightSecondaryText,
    tertiaryText = LyraPalette.MidnightSecondaryText,
    irisAccent = LyraPalette.MidnightSecondaryAccent,
    interactiveAccent = LyraPalette.MidnightPrimaryAccent,
    highlight = LyraPalette.MidnightPrimaryAccent,
    onInteractiveAccent = LyraPalette.MidnightMainBackground,
    tonalAccentContainer = LyraPalette.MidnightElevatedSurface,
    onTonalAccentContainer = LyraPalette.MidnightPrimaryText,
    hairline = LyraPalette.MidnightBorder,
    outlineStrong = LyraPalette.MidnightOutlineStrong,
    scrim = Color(0xB8030812),
    artworkHairline = LyraPalette.MidnightBorder,
    pressedOverlay = LyraPalette.MidnightPrimaryText.copy(alpha = 0.08f),
    dockSurface = LyraPalette.MidnightSecondaryBackground,
    dockTrack = LyraPalette.MidnightElevatedSurface,
    success = LyraPalette.MidnightSuccess,
    successContainer = LyraPalette.MidnightSuccessContainer,
    warning = LyraPalette.MidnightPrimaryAccent,
    warningContainer = LyraPalette.MidnightElevatedSurface,
    error = LyraPalette.MidnightError,
    errorContainer = LyraPalette.MidnightErrorContainer,
)

fun lyraColorsForPreset(preset: LyraThemePreset): LyraColorTokens = when (preset) {
    LyraThemePreset.GRAPHITE -> GraphiteColorTokens
    LyraThemePreset.AURIC -> AuricColorTokens
    LyraThemePreset.OBSIDIAN_BRONZE -> ObsidianBronzeColorTokens
}

fun LyraColorTokens.toMaterialColorScheme(): ColorScheme = if (isDark) {
    darkColorScheme(
        primary = interactiveAccent,
        onPrimary = onInteractiveAccent,
        primaryContainer = tonalAccentContainer,
        onPrimaryContainer = onTonalAccentContainer,
        secondary = secondaryText,
        onSecondary = onInteractiveAccent,
        secondaryContainer = surfaceHigh,
        onSecondaryContainer = primaryText,
        tertiary = irisAccent,
        onTertiary = onInteractiveAccent,
        tertiaryContainer = tonalAccentContainer,
        onTertiaryContainer = onTonalAccentContainer,
        background = canvas,
        onBackground = primaryText,
        surface = canvas,
        onSurface = primaryText,
        surfaceVariant = surface,
        onSurfaceVariant = secondaryText,
        surfaceContainerLowest = surfaceLowest,
        surfaceContainerLow = surfaceLow,
        surfaceContainer = surface,
        surfaceContainerHigh = surfaceHigh,
        surfaceContainerHighest = surfaceHighest,
        surfaceBright = surfaceHigh,
        surfaceDim = surfaceLowest,
        surfaceTint = Color.Transparent,
        outline = outlineStrong,
        outlineVariant = hairline,
        inverseSurface = LyraPalette.GraphiteBackground,
        inverseOnSurface = LyraPalette.ObsidianBronzeBackground,
        inversePrimary = LyraPalette.GraphiteAccent,
        error = error,
        onError = LyraPalette.ObsidianBronzeBackground,
        errorContainer = errorContainer,
        onErrorContainer = primaryText,
        scrim = scrim,
    )
} else {
    lightColorScheme(
        primary = interactiveAccent,
        onPrimary = onInteractiveAccent,
        primaryContainer = tonalAccentContainer,
        onPrimaryContainer = onTonalAccentContainer,
        secondary = secondaryText,
        onSecondary = surfaceLowest,
        secondaryContainer = surfaceHigh,
        onSecondaryContainer = primaryText,
        tertiary = irisAccent,
        onTertiary = surfaceLowest,
        tertiaryContainer = tonalAccentContainer,
        onTertiaryContainer = onTonalAccentContainer,
        background = canvas,
        onBackground = primaryText,
        surface = canvas,
        onSurface = primaryText,
        surfaceVariant = surface,
        onSurfaceVariant = secondaryText,
        surfaceContainerLowest = surfaceLowest,
        surfaceContainerLow = surfaceLow,
        surfaceContainer = surface,
        surfaceContainerHigh = surfaceHigh,
        surfaceContainerHighest = surfaceHighest,
        surfaceBright = surfaceLowest,
        surfaceDim = surfaceHigh,
        surfaceTint = Color.Transparent,
        outline = outlineStrong,
        outlineVariant = hairline,
        inverseSurface = LyraPalette.ObsidianBronzePrimarySurface,
        inverseOnSurface = LyraPalette.ObsidianBronzePrimaryText,
        inversePrimary = LyraPalette.ObsidianBronzeAccent,
        error = error,
        onError = surfaceLowest,
        errorContainer = errorContainer,
        onErrorContainer = primaryText,
        scrim = scrim,
    )
}

val LocalLyraColors = staticCompositionLocalOf { ObsidianBronzeColorTokens }

/** Pure WCAG 2.1 contrast helper so tests can assert AA contrast invariants across theme changes. */
object LyraContrast {
    fun relativeLuminance(color: Color): Double {
        fun linear(channel: Float): Double {
            val c = channel.toDouble().coerceIn(0.0, 1.0)
            return if (c <= 0.04045) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * linear(color.red) + 0.7152 * linear(color.green) + 0.0722 * linear(color.blue)
    }

    fun ratio(foreground: Color, background: Color): Double {
        val l1 = relativeLuminance(foreground)
        val l2 = relativeLuminance(background)
        val lighter = max(l1, l2)
        val darker = min(l1, l2)
        return (lighter + 0.05) / (darker + 0.05)
    }
}
