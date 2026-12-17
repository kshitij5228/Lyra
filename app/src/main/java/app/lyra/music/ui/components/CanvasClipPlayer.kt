package app.lyra.music.ui.components

import android.graphics.Matrix
import android.view.TextureView
import android.view.View
import androidx.annotation.OptIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import app.lyra.music.data.canvas.CanvasArtwork

/**
 * A song's moving cover, muted and looping, cropped to fill its box. Reuses a single muted
 * ExoPlayer across clip changes, pauses cleanly with lifecycle, and cleans up all view listeners.
 */
@OptIn(UnstableApi::class)
@Composable
internal fun CanvasClipPlayer(
    clips: List<CanvasArtwork>,
    modifier: Modifier = Modifier,
    onFirstFrameRendered: () -> Unit = {},
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val onFirstFrame by rememberUpdatedState(onFirstFrameRendered)
    val urls = remember(clips) {
        clips.flatMap { clip -> listOfNotNull(clip.url, clip.fallbackUrl) }.distinct()
    }
    val player = remember {
        ExoPlayer.Builder(context.applicationContext).build().apply {
            volume = 0f
            repeatMode = Player.REPEAT_MODE_ONE
            trackSelectionParameters = trackSelectionParameters.buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true)
                .build()
        }
    }
    var textureView by remember { mutableStateOf<TextureView?>(null) }

    LaunchedEffect(player, urls) {
        if (urls.isNotEmpty()) {
            player.setMediaItems(urls.map(MediaItem::fromUri))
            player.playWhenReady = lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
            player.prepare()
        } else {
            player.playWhenReady = false
            player.stop()
            player.clearMediaItems()
        }
    }

    DisposableEffect(player, lifecycleOwner) {
        val listener = object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                if (player.hasNextMediaItem()) {
                    player.seekToNextMediaItem()
                    player.prepare()
                }
            }

            override fun onVideoSizeChanged(videoSize: VideoSize) {
                textureView?.cropTo(videoSize)
            }

            override fun onRenderedFirstFrame() {
                onFirstFrame()
            }
        }
        val lifecycleObserver = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> player.playWhenReady = false
                Lifecycle.Event.ON_RESUME -> player.playWhenReady = urls.isNotEmpty()
                else -> Unit
            }
        }
        player.addListener(listener)
        lifecycleOwner.lifecycle.addObserver(lifecycleObserver)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(lifecycleObserver)
            player.removeListener(listener)
            textureView?.let { player.clearVideoTextureView(it) }
        }
    }

    DisposableEffect(player) {
        onDispose {
            player.release()
        }
    }

    AndroidView(
        factory = { viewContext ->
            TextureView(viewContext).also { view ->
                textureView = view
                player.setVideoTextureView(view)
                view.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                    val layoutListener = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
                        view.cropTo(player.videoSize)
                    }

                    override fun onViewAttachedToWindow(v: View) {
                        v.addOnLayoutChangeListener(layoutListener)
                    }

                    override fun onViewDetachedFromWindow(v: View) {
                        v.removeOnLayoutChangeListener(layoutListener)
                    }
                })
            }
        },
        modifier = modifier,
    )
}

/** Scales the frame to cover the view, centred, rather than stretching it to the view's shape. */
private fun TextureView.cropTo(video: VideoSize) {
    val viewW = width.toFloat()
    val viewH = height.toFloat()
    if (viewW <= 0f || viewH <= 0f || video.width <= 0 || video.height <= 0) return
    val videoW = video.width * video.pixelWidthHeightRatio
    val videoH = video.height.toFloat()
    val cover = maxOf(viewW / videoW, viewH / videoH)
    // The texture is stretched to the view first; undo that, then cover.
    val sx = videoW * cover / viewW
    val sy = videoH * cover / viewH
    setTransform(Matrix().apply { setScale(sx, sy, viewW / 2f, viewH / 2f) })
}
