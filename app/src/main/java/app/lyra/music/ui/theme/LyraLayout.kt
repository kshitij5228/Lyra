package app.lyra.music.ui.theme

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

enum class LyraWindowClass {
    COMPACT,
    MEDIUM,
    EXPANDED;

    companion object {
        fun fromWidthDp(widthDp: Int): LyraWindowClass = when {
            widthDp >= 840 -> EXPANDED
            widthDp >= 600 -> MEDIUM
            else -> COMPACT
        }
    }
}

/**
 * Spacing, sizing, corner, and elevation tokens calibrated for an 8dp / 4dp studio grid.
 *
 * Notice all interactive targets respect Android's `48.dp` minimum hit area and adjacent
 * control clearance >= `8.dp`.
 */
@Immutable
data class LyraSpacingTokens(
    val space1: Dp = 4.dp,
    val space2: Dp = 8.dp,
    val space3: Dp = 12.dp,
    val space4: Dp = 16.dp,
    val space5: Dp = 20.dp,
    val space6: Dp = 24.dp,
    val space8: Dp = 28.dp,
    val space12: Dp = 44.dp,
    val pageGutter: Dp = 16.dp,
    val sectionGap: Dp = 20.dp,
    val itemGap: Dp = 8.dp,
    val contentMaxWidth: Dp = 1160.dp,
    val minTouchTarget: Dp = 48.dp,
    val targetGap: Dp = 8.dp,
    val hairline: Dp = 1.dp,
    val dockHeight: Dp = 56.dp,
    val bottomNavHeight: Dp = 60.dp,
    val railWidthCompact: Dp = 80.dp,
    val railWidthExpanded: Dp = 220.dp,
    val artTiny: Dp = 40.dp,
    val artList: Dp = 46.dp,
    val artCardMinWidth: Dp = 136.dp,
    val rowMinHeight: Dp = 58.dp,
    val iconSmall: Dp = 16.dp,
    val iconMedium: Dp = 20.dp,
    val iconDefault: Dp = 22.dp,
    val iconLarge: Dp = 28.dp,
    val playSquircleSize: Dp = 68.dp,
    val skipButtonSize: Dp = 56.dp,
) {
    companion object {
        fun forWindowClass(windowClass: LyraWindowClass): LyraSpacingTokens = when (windowClass) {
            LyraWindowClass.COMPACT -> LyraSpacingTokens(pageGutter = 16.dp, sectionGap = 20.dp)
            LyraWindowClass.MEDIUM -> LyraSpacingTokens(pageGutter = 20.dp, sectionGap = 24.dp)
            LyraWindowClass.EXPANDED -> LyraSpacingTokens(pageGutter = 28.dp, sectionGap = 28.dp)
        }
    }
}

object LyraShapes {
    val MicroIndicator = RoundedCornerShape(2.dp)
    val MicroCard = RoundedCornerShape(4.dp)
    val ArtworkSmall = RoundedCornerShape(6.dp)
    val ArtworkCard = RoundedCornerShape(10.dp)
    val ArtworkHero = RoundedCornerShape(14.dp)
    val ArtistCircle = CircleShape
    val Control = RoundedCornerShape(10.dp)
    val LargeControl = RoundedCornerShape(16.dp)
    val PlaySquircle = RoundedCornerShape(18.dp)
    val Card = RoundedCornerShape(14.dp)
    val Dialog = RoundedCornerShape(18.dp)
    val OverlayDock = RoundedCornerShape(22.dp)
    val Sheet = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
    val Pill = CircleShape

    val MaterialShapes = Shapes(
        extraSmall = ArtworkSmall,
        small = Control,
        medium = Card,
        large = PlaySquircle,
        extraLarge = RoundedCornerShape(24.dp),
    )
}

/**
 * Tonal elevation levels matching LYRA's matte, shadow-restrained editorial style.
 */
object LyraElevation {
    val Flat: Dp = 0.dp
    val Subtle: Dp = 1.dp
    val Dock: Dp = 2.dp
    val Sheet: Dp = 4.dp
    val Dialog: Dp = 6.dp
}

val LocalLyraSpacing = staticCompositionLocalOf { LyraSpacingTokens() }
val LocalLyraWindowClass = staticCompositionLocalOf { LyraWindowClass.COMPACT }
