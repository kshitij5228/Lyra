package app.lyra.music.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import app.lyra.music.R

/**
 * Bundled Android-native editorial and studio typography for LYRA.
 *
 * Uses three SIL OFL 1.1 variable font resources (`plus_jakarta_sans.ttf`, `newsreader.ttf`,
 * `jetbrains_mono.ttf`) bundled in `res/font/`, requiring zero network access or SF Pro assets.
 */
@OptIn(ExperimentalTextApi::class)
val PlusJakartaSans = FontFamily(
    Font(
        resId = R.font.plus_jakarta_sans,
        weight = FontWeight.Normal,
        variationSettings = FontVariation.Settings(FontVariation.weight(400)),
    ),
    Font(
        resId = R.font.plus_jakarta_sans,
        weight = FontWeight.Medium,
        variationSettings = FontVariation.Settings(FontVariation.weight(500)),
    ),
    Font(
        resId = R.font.plus_jakarta_sans,
        weight = FontWeight.SemiBold,
        variationSettings = FontVariation.Settings(FontVariation.weight(600)),
    ),
    Font(
        resId = R.font.plus_jakarta_sans,
        weight = FontWeight.Bold,
        variationSettings = FontVariation.Settings(FontVariation.weight(700)),
    ),
)

@OptIn(ExperimentalTextApi::class)
val NewsreaderEditorial = FontFamily(
    Font(
        resId = R.font.newsreader,
        weight = FontWeight.Normal,
        variationSettings = FontVariation.Settings(
            FontVariation.weight(450),
            FontVariation.opticalSizing(24.sp),
        ),
    ),
    Font(
        resId = R.font.newsreader,
        weight = FontWeight.Medium,
        variationSettings = FontVariation.Settings(
            FontVariation.weight(520),
            FontVariation.opticalSizing(28.sp),
        ),
    ),
    Font(
        resId = R.font.newsreader,
        weight = FontWeight.SemiBold,
        variationSettings = FontVariation.Settings(
            FontVariation.weight(620),
            FontVariation.opticalSizing(34.sp),
        ),
    ),
)

@OptIn(ExperimentalTextApi::class)
val JetBrainsMonoStudio = FontFamily(
    Font(
        resId = R.font.jetbrains_mono,
        weight = FontWeight.Normal,
        variationSettings = FontVariation.Settings(FontVariation.weight(400)),
    ),
    Font(
        resId = R.font.jetbrains_mono,
        weight = FontWeight.Medium,
        variationSettings = FontVariation.Settings(FontVariation.weight(500)),
    ),
    Font(
        resId = R.font.jetbrains_mono,
        weight = FontWeight.SemiBold,
        variationSettings = FontVariation.Settings(FontVariation.weight(600)),
    ),
)

private fun sansStyle(
    sizeSp: Int,
    lineHeightSp: Int,
    weight: FontWeight = FontWeight.Normal,
    letterSpacingSp: Float = 0f,
): TextStyle = TextStyle(
    fontFamily = PlusJakartaSans,
    fontSize = sizeSp.sp,
    lineHeight = lineHeightSp.sp,
    fontWeight = weight,
    letterSpacing = letterSpacingSp.sp,
    platformStyle = PlatformTextStyle(includeFontPadding = false),
)

private fun editorialStyle(
    sizeSp: Int,
    lineHeightSp: Int,
    weight: FontWeight = FontWeight.SemiBold,
    letterSpacingSp: Float = -0.35f,
): TextStyle = TextStyle(
    fontFamily = NewsreaderEditorial,
    fontSize = sizeSp.sp,
    lineHeight = lineHeightSp.sp,
    fontWeight = weight,
    letterSpacing = letterSpacingSp.sp,
    platformStyle = PlatformTextStyle(includeFontPadding = false),
)

private fun studioMonoStyle(
    sizeSp: Int,
    lineHeightSp: Int,
    weight: FontWeight = FontWeight.Medium,
    letterSpacingSp: Float = 0.6f,
): TextStyle = TextStyle(
    fontFamily = JetBrainsMonoStudio,
    fontSize = sizeSp.sp,
    lineHeight = lineHeightSp.sp,
    fontWeight = weight,
    letterSpacing = letterSpacingSp.sp,
    fontFeatureSettings = "tnum",
    platformStyle = PlatformTextStyle(includeFontPadding = false),
)

@Immutable
data class LyraTypographyTokens(
    val displayEditorial: TextStyle = editorialStyle(26, 31, FontWeight.SemiBold, -0.3f),
    val displayEditorialQuote: TextStyle = editorialStyle(20, 26, FontWeight.Medium, -0.2f),
    val launchWordmark: TextStyle = sansStyle(28, 34, FontWeight.Bold, -0.3f),
    val headlinePage: TextStyle = sansStyle(22, 27, FontWeight.Bold, -0.3f),
    val subHeaderTitle: TextStyle = sansStyle(20, 25, FontWeight.SemiBold, -0.15f),
    val headlineSection: TextStyle = sansStyle(17, 22, FontWeight.SemiBold, -0.15f),
    val deckTitle: TextStyle = sansStyle(21, 26, FontWeight.Bold, -0.3f),
    val deckSubtitle: TextStyle = sansStyle(14, 19, FontWeight.Normal, 0f),
    val titleCard: TextStyle = sansStyle(15, 20, FontWeight.SemiBold, -0.1f),
    val titleCompact: TextStyle = sansStyle(14, 18, FontWeight.SemiBold, 0f),
    val lyricActive: TextStyle = sansStyle(24, 32, FontWeight.Bold, -0.3f),
    val lyricCompactActive: TextStyle = sansStyle(19, 26, FontWeight.Bold, -0.2f),
    val lyricPassive: TextStyle = sansStyle(18, 26, FontWeight.Medium, -0.1f),
    val lyricCompactPassive: TextStyle = sansStyle(17, 25, FontWeight.Normal, 0f),
    val bodyPrimary: TextStyle = sansStyle(15, 21, FontWeight.Normal, 0f),
    val bodySecondary: TextStyle = sansStyle(13, 18, FontWeight.Normal, 0f),
    val actionLabel: TextStyle = sansStyle(13, 17, FontWeight.SemiBold, 0.1f),
    val studioLabel: TextStyle = studioMonoStyle(10, 13, FontWeight.Medium, 0.65f),
    val studioTimecode: TextStyle = studioMonoStyle(11, 15, FontWeight.Medium, 0.25f),
    val studioTelemetry: TextStyle = studioMonoStyle(9, 12, FontWeight.SemiBold, 0.7f),
)

val DefaultLyraTypographyTokens = LyraTypographyTokens()

fun LyraTypographyTokens.toMaterialTypography(): Typography = Typography(
    displayLarge = displayEditorial,
    displayMedium = displayEditorialQuote,
    displaySmall = headlinePage,
    headlineLarge = headlinePage,
    headlineMedium = headlineSection,
    headlineSmall = headlineSection,
    titleLarge = headlineSection,
    titleMedium = titleCard,
    titleSmall = titleCompact,
    bodyLarge = bodyPrimary,
    bodyMedium = bodySecondary,
    bodySmall = studioTimecode,
    labelLarge = actionLabel,
    labelMedium = studioTimecode,
    labelSmall = studioLabel,
)

val LocalLyraTypography = staticCompositionLocalOf { DefaultLyraTypographyTokens }
