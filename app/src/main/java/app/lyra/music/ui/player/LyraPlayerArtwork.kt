package app.lyra.music.ui.player

import android.os.SystemClock
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.size.Size
import app.lyra.music.R
import app.lyra.music.data.canvas.CanvasArtwork
import app.lyra.music.data.secrets.FourTapDetector
import app.lyra.music.ui.components.CanvasClipPlayer
import app.lyra.music.ui.utils.LocalAppHapticsConfig
import app.lyra.music.ui.utils.LocalReducedMotion
import app.lyra.music.ui.components.LyraCoverBox
import app.lyra.music.ui.theme.LyraShapes
import app.lyra.music.ui.theme.LyraTheme

@Composable
internal fun LyraPlayerArtwork(
    songId: String?,
    title: String,
    artworkModel: Any?,
    modifier: Modifier = Modifier,
    maxSize: Dp = 360.dp,
    canvasArtworks: List<CanvasArtwork> = emptyList(),
    onFourTapArtwork: (() -> Unit)? = null,
) {
    val colors = LyraTheme.colors
    val reducedMotion = LocalReducedMotion.current
    val hapticsEnabled = LocalAppHapticsConfig.current.enabled
    val haptics = LocalHapticFeedback.current
    val tapDetector = remember { FourTapDetector(clockMs = { SystemClock.elapsedRealtime() }) }
    val artDescription = if (title.isNotBlank()) {
        stringResource(R.string.common_album_art_for_title, title)
    } else {
        stringResource(R.string.common_album_art)
    }
    var hasSeenCanvas by remember { mutableStateOf(false) }
    if (canvasArtworks.isNotEmpty()) hasSeenCanvas = true
    var canvasReady by remember(canvasArtworks) { mutableStateOf(false) }
    val canvasAlpha by animateFloatAsState(
        targetValue = if (canvasArtworks.isNotEmpty() && canvasReady) 1f else 0f,
        animationSpec = tween(durationMillis = if (reducedMotion) 0 else 220),
        label = "lyraCanvasAlpha",
    )

    Surface(
        modifier = modifier
            .sizeIn(maxWidth = maxSize, maxHeight = maxSize)
            .aspectRatio(1f),
        shape = LyraShapes.ArtworkHero,
        color = colors.surfaceLow,
        border = BorderStroke(LyraTheme.spacing.hairline, colors.artworkHairline),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clip(LyraShapes.ArtworkHero)
                .background(colors.surfaceLow)
                .then(
                    if (onFourTapArtwork != null) {
                        Modifier.pointerInput(onFourTapArtwork, hapticsEnabled) {
                            detectTapGestures(
                                onTap = {
                                    if (tapDetector.onTap()) {
                                        if (hapticsEnabled) {
                                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                        }
                                        onFourTapArtwork()
                                    }
                                },
                            )
                        }
                    } else {
                        Modifier
                    },
                ),
            contentAlignment = Alignment.Center,
        ) {
            // Static artwork stays underneath until the Canvas video has rendered its first frame.
            Crossfade(
                targetState = songId to artworkModel,
                animationSpec = tween(durationMillis = if (reducedMotion) 0 else 220),
                label = "lyraArtworkCrossfade",
            ) { (_, currentModel) ->
                LyraCoverBox(
                    imageModel = playerArtworkModel(currentModel),
                    contentDescription = artDescription,
                    modifier = Modifier.fillMaxSize(),
                    shape = LyraShapes.ArtworkHero,
                    targetSize = Size(1080, 1080),
                    crossfadeMillis = 0,
                    contentScale = ContentScale.Crop,
                )
            }
            if (hasSeenCanvas) {
                CanvasClipPlayer(
                    clips = canvasArtworks,
                    onFirstFrameRendered = { canvasReady = true },
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer { alpha = canvasAlpha },
                )
            }
        }
    }
}

/** Request the largest documented YouTube Music square rendition for the full player. */
private fun playerArtworkModel(model: Any?): Any? {
    val url = model as? String ?: return model
    if (!url.contains("googleusercontent.com") && !url.contains("ggpht.com")) return model
    return url.replace(Regex("=w\\d+-h\\d+.*$"), "=w1200-h1200-l90-rj")
}
