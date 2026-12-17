package app.lyra.music.ui.player

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.lyra.music.ui.theme.LyraTheme
import java.util.Locale
import kotlin.math.roundToLong
import kotlinx.coroutines.flow.StateFlow

internal fun lyraFormatPlayerTime(positionMs: Long): String {
    val safeSeconds = (positionMs.coerceAtLeast(0L) / 1000L)
    val hours = safeSeconds / 3600L
    val minutes = (safeSeconds % 3600L) / 60L
    val seconds = safeSeconds % 60L
    return if (hours > 0L) {
        String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format(Locale.US, "%d:%02d", minutes, seconds)
    }
}

internal fun lyraScrubFractionToPosition(fraction: Float, durationMs: Long): Long {
    if (durationMs <= 0L) return 0L
    return (fraction.coerceIn(0f, 1f) * durationMs.toDouble()).roundToLong().coerceIn(0L, durationMs)
}

@Composable
internal fun LyraScrubber(
    positionFlow: StateFlow<Long>,
    totalDurationMs: Long,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = totalDurationMs > 0L,
) {
    val positionState = positionFlow.collectAsStateWithLifecycle()
    val positionProvider = remember(positionState) { { positionState.value } }
    LyraScrubber(
        positionProvider = positionProvider,
        totalDurationMs = totalDurationMs,
        onSeek = onSeek,
        modifier = modifier,
        enabled = enabled,
    )
}

@Composable
internal fun LyraScrubber(
    positionProvider: () -> Long,
    totalDurationMs: Long,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = totalDurationMs > 0L,
) {
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography

    var isDragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(0f) }
    var widthPx by remember { mutableFloatStateOf(1f) }

    val thumbRadiusDp by animateDpAsState(
        targetValue = if (isDragging) 8.dp else 6.dp,
        animationSpec = tween(durationMillis = 120),
        label = "lyraScrubberThumbRadius",
    )
    val totalTimeLabel = remember(totalDurationMs) { lyraFormatPlayerTime(totalDurationMs) }
    val semanticFraction by remember(positionProvider, totalDurationMs) {
        derivedStateOf {
            if (isDragging) {
                dragFraction
            } else if (totalDurationMs > 0L) {
                (positionProvider().coerceIn(0L, totalDurationMs) / 1000L).toFloat() /
                    (totalDurationMs / 1000L).coerceAtLeast(1L).toFloat()
            } else {
                0f
            }.coerceIn(0f, 1f)
        }
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(28.dp)
                .onSizeChanged { size ->
                    if (size.width > 0) widthPx = size.width.toFloat()
                }
                .semantics {
                    progressBarRangeInfo = ProgressBarRangeInfo(semanticFraction, 0f..1f)
                    if (enabled) {
                        setProgress { target ->
                            onSeek(lyraScrubFractionToPosition(target, totalDurationMs))
                            true
                        }
                    }
                }
                .then(
                    if (enabled) {
                        Modifier
                            .pointerInput(totalDurationMs) {
                                detectTapGestures { offset ->
                                    val fraction = (offset.x / widthPx).coerceIn(0f, 1f)
                                    onSeek(lyraScrubFractionToPosition(fraction, totalDurationMs))
                                }
                            }
                            .pointerInput(totalDurationMs) {
                                detectDragGestures(
                                    onDragStart = { startOffset ->
                                        isDragging = true
                                        dragFraction = (startOffset.x / widthPx).coerceIn(0f, 1f)
                                    },
                                    onDragEnd = {
                                        onSeek(lyraScrubFractionToPosition(dragFraction, totalDurationMs))
                                        isDragging = false
                                    },
                                    onDragCancel = {
                                        isDragging = false
                                    },
                                    onDrag = { change, _ ->
                                        change.consume()
                                        dragFraction = (change.position.x / widthPx).coerceIn(0f, 1f)
                                    },
                                )
                            }
                    } else {
                        Modifier
                    }
                ),
        ) {
            val visualFraction = if (isDragging) {
                dragFraction
            } else if (totalDurationMs > 0L) {
                (positionProvider().coerceIn(0L, totalDurationMs).toFloat() / totalDurationMs.toFloat()).coerceIn(0f, 1f)
            } else {
                0f
            }
            val centerY = size.height / 2f
            val thumbRadius = thumbRadiusDp.toPx()
            val trackStartX = thumbRadius
            val trackEndX = (size.width - thumbRadius).coerceAtLeast(trackStartX)
            val trackWidth = trackEndX - trackStartX
            val strokeWidth = 3.5.dp.toPx()
            val thumbX = trackStartX + trackWidth * visualFraction

            drawLine(
                color = colors.dockTrack,
                start = Offset(trackStartX, centerY),
                end = Offset(trackEndX, centerY),
                strokeWidth = strokeWidth,
                cap = StrokeCap.Round,
            )
            if (visualFraction > 0f && enabled) {
                drawLine(
                    color = colors.interactiveAccent,
                    start = Offset(trackStartX, centerY),
                    end = Offset(thumbX, centerY),
                    strokeWidth = strokeWidth,
                    cap = StrokeCap.Round,
                )
            }
            if (enabled) {
                drawCircle(
                    color = colors.interactiveAccent,
                    radius = thumbRadius,
                    center = Offset(thumbX, centerY),
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LyraScrubberCurrentTime(
                positionProvider = positionProvider,
                totalDurationMs = totalDurationMs,
                isDragging = isDragging,
                dragFraction = dragFraction,
            )
            Text(
                text = totalTimeLabel,
                style = typography.studioTimecode,
                color = colors.secondaryText,
            )
        }
    }
}

@Composable
private fun LyraScrubberCurrentTime(
    positionProvider: () -> Long,
    totalDurationMs: Long,
    isDragging: Boolean,
    dragFraction: Float,
) {
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    // Quantize updates to whole displayed seconds so this leaf recomposes at ~1 Hz instead of 3-4 Hz.
    val displayedSecond by remember(positionProvider, totalDurationMs, isDragging) {
        derivedStateOf {
            val ms = if (isDragging) {
                lyraScrubFractionToPosition(dragFraction, totalDurationMs)
            } else {
                positionProvider().coerceAtLeast(0L)
            }
            ms / 1000L
        }
    }
    Text(
        text = lyraFormatPlayerTime(displayedSecond * 1000L),
        style = typography.studioTimecode,
        color = colors.secondaryText,
    )
}
