package app.lyra.music.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember

@Composable
internal fun LyraPlayerCompatTheme(
    themePreset: LyraThemePreset = LyraTheme.preset,
    isMidnightActive: Boolean = LyraTheme.isMidnight,
    content: @Composable () -> Unit,
) {
    val compatColors = remember(themePreset, isMidnightActive) {
        if (isMidnightActive) MidnightColorTokens else lyraColorsForPreset(themePreset)
    }
    val compatMaterial = remember(compatColors) { compatColors.toMaterialColorScheme() }

    CompositionLocalProvider(
        LocalLyraThemePreset provides themePreset,
        LocalLyraDarkTheme provides (isMidnightActive || themePreset.isDark),
        LocalLyraMidnightActive provides isMidnightActive,
        LocalLyraColors provides compatColors,
    ) {
        MaterialTheme(
            colorScheme = compatMaterial,
            typography = MaterialTheme.typography,
            shapes = MaterialTheme.shapes,
            content = content,
        )
    }
}
