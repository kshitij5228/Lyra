package app.lyra.music.ui.theme

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.core.graphics.ColorUtils
import androidx.core.view.WindowCompat
import app.lyra.music.ui.utils.LocalReducedMotion
import app.lyra.music.ui.utils.observeReducedMotion

val LocalLyraDarkTheme = staticCompositionLocalOf { true }
val LocalLyraThemePreset = staticCompositionLocalOf { LyraThemePreset.OBSIDIAN_BRONZE }
val LocalLyraMidnightActive = staticCompositionLocalOf { false }
val LocalExitMidnightMode = staticCompositionLocalOf<(() -> Unit)?> { null }
val LocalShowScrollbar = staticCompositionLocalOf { true }

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

@Suppress("DEPRECATION")
@Composable
fun LyraStatusBarStyle(
    color: Color,
    useDarkIcons: Boolean = ColorUtils.calculateLuminance(color.toArgb()) > 0.55,
    navigationColor: Color? = null,
    useDarkNavigationIcons: Boolean = navigationColor
        ?.let { ColorUtils.calculateLuminance(it.toArgb()) > 0.55 }
        ?: useDarkIcons,
) {
    val view = LocalView.current
    if (view.isInEditMode) return

    val updateNavigationBar = navigationColor != null
    SideEffect {
        val window = view.context.findActivity()?.window ?: return@SideEffect
        window.statusBarColor = android.graphics.Color.TRANSPARENT
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isStatusBarContrastEnforced = false
        }

        WindowCompat.getInsetsController(window, view).run {
            isAppearanceLightStatusBars = useDarkIcons

            if (updateNavigationBar) {
                window.navigationBarColor = android.graphics.Color.TRANSPARENT
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    window.isNavigationBarContrastEnforced = false
                }
                isAppearanceLightNavigationBars = useDarkNavigationIcons
            }
        }
    }
}

/** Convenience entry point to read active LYRA design tokens inside composables. */
object LyraTheme {
    val colors: LyraColorTokens
        @Composable @ReadOnlyComposable get() = LocalLyraColors.current

    val typography: LyraTypographyTokens
        @Composable @ReadOnlyComposable get() = LocalLyraTypography.current

    val spacing: LyraSpacingTokens
        @Composable @ReadOnlyComposable get() = LocalLyraSpacing.current

    val windowClass: LyraWindowClass
        @Composable @ReadOnlyComposable get() = LocalLyraWindowClass.current

    val isDark: Boolean
        @Composable @ReadOnlyComposable get() = LocalLyraDarkTheme.current

    val preset: LyraThemePreset
        @Composable @ReadOnlyComposable get() = LocalLyraThemePreset.current

    val isMidnight: Boolean
        @Composable @ReadOnlyComposable get() = LocalLyraMidnightActive.current
}

/**
 * Root theme wrapper for redesigned LYRA screens and primitives.
 *
 * Applies one of the three official themes (`Graphite`, `Auric`, `Obsidian Bronze`) cleanly to
 * `LyraTheme.colors` and Material 3's `MaterialTheme` without expensive animated transitions.
 */
@Composable
fun LyraTheme(
    themePreset: LyraThemePreset = if (isSystemInDarkTheme()) LyraThemePreset.OBSIDIAN_BRONZE else LyraThemePreset.GRAPHITE,
    isMidnightActive: Boolean = false,
    windowWidthDp: Int = LocalConfiguration.current.screenWidthDp,
    applySystemBarStyle: Boolean = true,
    content: @Composable () -> Unit,
) {
    val colorTokens = remember(themePreset, isMidnightActive) {
        if (isMidnightActive) MidnightColorTokens else lyraColorsForPreset(themePreset)
    }
    val materialColors = remember(colorTokens) { colorTokens.toMaterialColorScheme() }
    val typographyTokens = DefaultLyraTypographyTokens
    val materialTypography = remember(typographyTokens) { typographyTokens.toMaterialTypography() }
    val windowClass = remember(windowWidthDp) { LyraWindowClass.fromWidthDp(windowWidthDp) }
    val spacingTokens = remember(windowClass) { LyraSpacingTokens.forWindowClass(windowClass) }
    val reducedMotion = observeReducedMotion()

    if (applySystemBarStyle) {
        LyraStatusBarStyle(
            color = colorTokens.canvas,
            navigationColor = colorTokens.dockSurface,
        )
    }

    CompositionLocalProvider(
        LocalLyraThemePreset provides themePreset,
        LocalLyraDarkTheme provides (isMidnightActive || themePreset.isDark),
        LocalLyraMidnightActive provides isMidnightActive,
        LocalLyraColors provides colorTokens,
        LocalLyraTypography provides typographyTokens,
        LocalLyraSpacing provides spacingTokens,
        LocalLyraWindowClass provides windowClass,
        LocalReducedMotion provides reducedMotion,
    ) {
        MaterialTheme(
            colorScheme = materialColors,
            typography = materialTypography,
            shapes = LyraShapes.MaterialShapes,
            content = content,
        )
    }
}
