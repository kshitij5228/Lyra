package app.lyra.music.ui.secrets

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import app.lyra.music.R
import app.lyra.music.ui.utils.LocalReducedMotion
import app.lyra.music.ui.theme.LyraPalette
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlinx.coroutines.isActive

private data class NightStarSeed(
    val xFrac: Float,
    val yFrac: Float,
    val radiusDp: Float,
    val driftSpeedFracPerSec: Float,
    val twinkleFreqRad: Float,
    val twinklePhase: Float,
    val hasGlint: Boolean = false,
)

private data class MistClusterSeed(
    val startXFrac: Float,
    val yFrac: Float,
    val widthFrac: Float,
    val heightFrac: Float,
    val speedFracPerSec: Float,
    val alpha: Float,
    val isLitMist: Boolean,
)

private val NightStars = listOf(
    NightStarSeed(0.06f, 0.06f, 0.9f, 0.0022f, 1.3f, 0.2f),
    NightStarSeed(0.14f, 0.12f, 1.2f, 0.0028f, 1.6f, 1.1f, hasGlint = true),
    NightStarSeed(0.22f, 0.05f, 0.8f, 0.0019f, 1.1f, 2.4f),
    NightStarSeed(0.31f, 0.16f, 1.0f, 0.0025f, 1.5f, 0.9f),
    NightStarSeed(0.41f, 0.08f, 1.3f, 0.0023f, 1.8f, 3.1f, hasGlint = true),
    NightStarSeed(0.49f, 0.14f, 0.8f, 0.0026f, 1.2f, 1.8f),
    NightStarSeed(0.58f, 0.06f, 1.2f, 0.0020f, 1.7f, 2.7f),
    NightStarSeed(0.67f, 0.18f, 0.9f, 0.0027f, 1.4f, 0.5f),
    NightStarSeed(0.84f, 0.10f, 1.2f, 0.0022f, 1.6f, 3.8f, hasGlint = true),
    NightStarSeed(0.93f, 0.17f, 0.9f, 0.0024f, 1.2f, 1.4f),
    NightStarSeed(0.10f, 0.24f, 0.8f, 0.0025f, 1.4f, 2.0f),
    NightStarSeed(0.27f, 0.28f, 1.1f, 0.0021f, 1.7f, 4.1f, hasGlint = true),
    NightStarSeed(0.46f, 0.26f, 0.9f, 0.0027f, 1.3f, 0.7f),
    NightStarSeed(0.63f, 0.29f, 0.8f, 0.0023f, 1.6f, 1.1f),
    NightStarSeed(0.88f, 0.25f, 1.0f, 0.0025f, 1.2f, 2.9f),
    NightStarSeed(0.18f, 0.37f, 0.9f, 0.0023f, 1.5f, 0.4f),
    NightStarSeed(0.38f, 0.42f, 1.1f, 0.0027f, 1.7f, 3.5f, hasGlint = true),
    NightStarSeed(0.55f, 0.39f, 0.8f, 0.0021f, 1.2f, 2.2f),
    NightStarSeed(0.76f, 0.44f, 0.9f, 0.0024f, 1.4f, 1.6f),
    NightStarSeed(0.92f, 0.38f, 0.8f, 0.0022f, 1.5f, 4.4f),
)

private val DriftingMistLayers = listOf(
    // Very slow, calm upper atmospheric mist
    MistClusterSeed(0.12f, 0.14f, 0.72f, 0.20f, 0.0045f, 0.14f, isLitMist = true),
    MistClusterSeed(0.64f, 0.18f, 0.80f, 0.22f, 0.0036f, 0.17f, isLitMist = false),
    // Subtle mid-sky cloud wisps gliding peacefully past the moon & header
    MistClusterSeed(0.32f, 0.28f, 0.78f, 0.21f, 0.0065f, 0.18f, isLitMist = true),
    MistClusterSeed(0.84f, 0.25f, 0.68f, 0.18f, 0.0055f, 0.15f, isLitMist = false),
    // Calm lower intro cloud bank drift
    MistClusterSeed(0.20f, 0.77f, 0.85f, 0.24f, 0.0058f, 0.17f, isLitMist = true),
    MistClusterSeed(0.75f, 0.83f, 0.90f, 0.26f, 0.0070f, 0.20f, isLitMist = false),
)

/**
 * Natural animated midnight sky using realistic volumetric cloud & moon imagery layered with
 * continuous multi-layer parallax cloud wisps, twinkling drifting stars, and calm moon motion.
 * Pauses cleanly when lifecycle leaves `STARTED` and respects reduced-motion settings.
 */
@Composable
fun NightSkyAtmosphere(
    isFullIntro: Boolean,
    modifier: Modifier = Modifier,
) {
    val reducedMotion = LocalReducedMotion.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var elapsedSeconds by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(lifecycleOwner, reducedMotion) {
        if (reducedMotion) return@LaunchedEffect
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            var lastNanos = 0L
            while (isActive) {
                withFrameNanos { frameNanos ->
                    if (lastNanos != 0L) {
                        val dtSec = ((frameNanos - lastNanos) / 1_000_000_000f).coerceIn(0f, 0.1f)
                        elapsedSeconds = (elapsedSeconds + dtSec) % 3600f
                    }
                    lastNanos = frameNanos
                }
            }
        }
    }

    val skyRes = if (isFullIntro) {
        R.drawable.midnight_intro_sky
    } else {
        R.drawable.midnight_header_sky
    }

    // Calm, subtle sinusoidal motion cycle (~34s X sway, ~28s Y float)
    val panXNorm = if (reducedMotion) 0f else sin(elapsedSeconds * (2.0 * PI / 34.0)).toFloat()
    val panYNorm = if (reducedMotion) 0f else cos(elapsedSeconds * (2.0 * PI / 28.0)).toFloat()
    val breathNorm = if (reducedMotion) 0f else sin(elapsedSeconds * (2.0 * PI / 22.0)).toFloat()

    Box(
        modifier = modifier.background(LyraPalette.MidnightMainBackground),
    ) {
        Image(
            painter = painterResource(id = skyRes),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val baseScale = if (isFullIntro) 1.08f else 1.06f
                    val scaleDelta = breathNorm * 0.010f
                    scaleX = baseScale + scaleDelta
                    scaleY = baseScale + scaleDelta
                    translationX = panXNorm * 9.dp.toPx()
                    translationY = panYNorm * 4.dp.toPx()
                },
        )

        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            if (w <= 0f || h <= 0f) return@Canvas

            // Soft breathing moonlight aura tracking the cratered moon during intro
            if (isFullIntro) {
                val moonCenter = Offset(
                    x = w * 0.72f + panXNorm * 9.dp.toPx(),
                    y = h * 0.30f + panYNorm * 4.dp.toPx(),
                )
                val coronaAlpha = 0.14f + 0.06f * (0.5f + 0.5f * breathNorm)
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            LyraPalette.MidnightPrimaryAccent.copy(alpha = coronaAlpha),
                            LyraPalette.MidnightSecondaryAccent.copy(alpha = coronaAlpha * 0.35f),
                            Color.Transparent,
                        ),
                        center = moonCenter,
                        radius = w * 0.34f,
                    ),
                    center = moonCenter,
                    radius = w * 0.34f,
                )
            }

            // Drifting translucent mist/cloud wisps gliding continuously across the sky & moon
            for (mist in DriftingMistLayers) {
                if (!isFullIntro && mist.yFrac > 0.36f) continue
                val puffW = w * mist.widthFrac
                val puffH = h * mist.heightFrac
                val span = w + puffW
                val cx = ((mist.startXFrac * span + elapsedSeconds * mist.speedFracPerSec * w) % span) - (puffW * 0.5f)
                val cy = h * mist.yFrac
                val mistColor = if (mist.isLitMist) {
                    Color(0xFF1D3554).copy(alpha = mist.alpha)
                } else {
                    Color(0xFF06101E).copy(alpha = mist.alpha)
                }
                drawOval(
                    brush = Brush.radialGradient(
                        colors = listOf(mistColor, Color.Transparent),
                        center = Offset(cx, cy),
                        radius = puffW * 0.52f,
                    ),
                    topLeft = Offset(cx - puffW * 0.5f, cy - puffH * 0.5f),
                    size = Size(puffW, puffH),
                )
            }

            // Seamless vertical transition into solid #07111F app background for regular screens
            if (!isFullIntro) {
                drawRect(
                    brush = Brush.verticalGradient(
                        0.00f to Color.Transparent,
                        0.26f to LyraPalette.MidnightMainBackground.copy(alpha = 0.24f),
                        0.46f to LyraPalette.MidnightMainBackground.copy(alpha = 0.78f),
                        0.64f to LyraPalette.MidnightMainBackground,
                        1.00f to LyraPalette.MidnightMainBackground,
                    ),
                )
            } else {
                drawRect(
                    brush = Brush.verticalGradient(
                        0.00f to Color.Transparent,
                        0.36f to LyraPalette.MidnightMainBackground.copy(alpha = 0.16f),
                        0.58f to LyraPalette.MidnightMainBackground.copy(alpha = 0.16f),
                        0.82f to Color.Transparent,
                        1.00f to Color.Transparent,
                    ),
                )
            }

            // Crisp drifting & twinkling stars
            val maxStarY = if (isFullIntro) 0.56f else 0.36f
            for (star in NightStars) {
                if (star.yFrac > maxStarY) continue
                val wrapX = ((star.xFrac + elapsedSeconds * star.driftSpeedFracPerSec) % 1.0f) * w
                val cy = h * star.yFrac
                val twinkle = if (reducedMotion) {
                    0.55f
                } else {
                    0.16f + 0.76f * (0.5f + 0.5f * sin(elapsedSeconds * star.twinkleFreqRad + star.twinklePhase).toFloat())
                }
                val r = star.radiusDp.dp.toPx()
                drawCircle(
                    color = LyraPalette.MidnightPrimaryText.copy(alpha = twinkle),
                    radius = r,
                    center = Offset(wrapX, cy),
                )
                if (star.hasGlint && twinkle > 0.65f) {
                    val arm = r * 3.1f * ((twinkle - 0.5f) * 2f)
                    val glintColor = LyraPalette.MidnightPrimaryAccent.copy(alpha = twinkle * 0.55f)
                    drawLine(glintColor, Offset(wrapX - arm, cy), Offset(wrapX + arm, cy), strokeWidth = 0.7.dp.toPx())
                    drawLine(glintColor, Offset(wrapX, cy - arm), Offset(wrapX, cy + arm), strokeWidth = 0.7.dp.toPx())
                }
            }
        }
    }
}
