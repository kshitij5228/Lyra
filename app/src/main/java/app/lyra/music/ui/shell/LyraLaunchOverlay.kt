package app.lyra.music.ui.shell

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lyra.music.R
import app.lyra.music.ui.utils.LocalReducedMotion
import app.lyra.music.ui.theme.LyraIcons
import app.lyra.music.ui.theme.LyraMotion
import app.lyra.music.ui.theme.LyraShapes
import app.lyra.music.ui.theme.LyraTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val LyraBrandCanvas = Color(0xFF08090F)
private val LyraBrandTile = Color(0xFF0D0F17)
private val LyraBrandCream = Color(0xFFF5F0E7)
private const val LaunchHoldMs = 320L

/**
 * Single unified startup screen matching official LYRA visual identity (`#08090F` dark canvas,
 * `#F5F0E7` emblem/wordmark, and `Listen Your Rhythm Anywhere` tagline), avoiding any separate
 * logo-only pre-splash or flash.
 */
@Composable
fun LyraLaunchOverlay(
    animateOnStart: Boolean,
    modifier: Modifier = Modifier,
    holdStatic: Boolean = false,
) {
    val reducedMotion = LocalReducedMotion.current
    var visible by remember(animateOnStart) {
        mutableStateOf(holdStatic || (animateOnStart && !reducedMotion))
    }
    LaunchedEffect(holdStatic) {
        if (holdStatic) visible = true
    }
    if (!visible) return

    val alpha = remember { Animatable(1f) }
    val scale = remember { Animatable(1f) }

    LaunchedEffect(animateOnStart, holdStatic, reducedMotion) {
        if (holdStatic) {
            alpha.snapTo(1f)
            scale.snapTo(1f)
            return@LaunchedEffect
        }
        if (reducedMotion) {
            visible = false
            return@LaunchedEffect
        }
        delay(LaunchHoldMs)
        val fadeJob = launch {
            alpha.animateTo(
                targetValue = 0f,
                animationSpec = tween(durationMillis = LyraMotion.Emphasised, easing = LyraMotion.ExitEasing),
            )
        }
        scale.animateTo(
            targetValue = 1.015f,
            animationSpec = tween(durationMillis = LyraMotion.Emphasised, easing = LyraMotion.ExitEasing),
        )
        fadeJob.join()
        visible = false
    }

    val typography = LyraTheme.typography
    Box(
        modifier = modifier
            .fillMaxSize()
            .graphicsLayer {
                this.alpha = alpha.value
                scaleX = scale.value
                scaleY = scale.value
            }
            .background(LyraBrandCanvas)
            .padding(horizontal = 24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Surface(
                modifier = Modifier.size(72.dp),
                shape = LyraShapes.PlaySquircle,
                color = LyraBrandTile,
                border = BorderStroke(1.dp, LyraBrandCream.copy(alpha = 0.08f)),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Image(
                        painter = painterResource(LyraIcons.BrandMarkRes),
                        contentDescription = stringResource(R.string.lyra_splash_name),
                        colorFilter = ColorFilter.tint(LyraBrandCream),
                        modifier = Modifier.size(44.dp),
                    )
                }
            }
            Spacer(Modifier.height(16.dp))
            Text(
                text = stringResource(R.string.lyra_splash_name),
                style = typography.launchWordmark.copy(
                    fontWeight = FontWeight.Medium,
                    letterSpacing = 5.sp,
                ),
                color = LyraBrandCream,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = stringResource(R.string.lyra_splash_tagline),
                style = typography.bodySecondary,
                color = LyraBrandCream.copy(alpha = 0.72f),
                textAlign = TextAlign.Center,
            )
        }
    }
}
