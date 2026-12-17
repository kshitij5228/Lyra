package app.lyra.music.ui.player

import android.os.SystemClock
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import app.lyra.music.R
import app.lyra.music.ui.utils.LocalAppHapticsConfig
import app.lyra.music.ui.utils.LocalReducedMotion
import app.lyra.music.ui.theme.LyraMotion
import app.lyra.music.ui.theme.LyraTheme
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.abs
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

private const val SIGNAL_STRIP_LONG_PRESS_MS = 600L
private const val SIGNAL_STRIP_GRACE_MS = 140L
private const val SIGNAL_BAR_COUNT = 25

/**
 * Minimal studio stereo signal filament rendered subtly between album artwork and track metadata.
 *
 * Responds smoothly to playback state without tapping or altering the audio pipeline, and serves
 * as the sole entry point for **The Lost Signal** via a deliberate 600ms long-press.
 */
@Composable
internal fun LyraSignalStrip(
    positionProvider: () -> Long = { 0L },
    isPlaying: Boolean,
    onOpenLostSignal: () -> Unit,
    modifier: Modifier = Modifier,
    positionFlow: StateFlow<Long>? = null,
) {
    val colors = LyraTheme.colors
    val spacing = LyraTheme.spacing
    val reducedMotion = LocalReducedMotion.current
    val hapticsEnabled = LocalAppHapticsConfig.current.enabled
    val hapticFeedback = LocalHapticFeedback.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val coroutineScope = rememberCoroutineScope()

    var signalEnergy by remember { mutableFloatStateOf(0.14f) }
    val targetBars = remember { FloatArray(SIGNAL_BAR_COUNT) }
    val displayBars = remember { FloatArray(SIGNAL_BAR_COUNT) }
    var barFrameTick by remember { mutableStateOf(0L) }
    var holdProgress by remember { mutableFloatStateOf(0f) }
    var isHolding by remember { mutableStateOf(false) }

    LaunchedEffect(lifecycleOwner, isPlaying, reducedMotion) {
        if (!isPlaying || reducedMotion) {
            signalEnergy = 0.14f
            for (i in 0 until SIGNAL_BAR_COUNT) displayBars[i] = 0f
            barFrameTick += 1L
            return@LaunchedEffect
        }
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (isActive) {
                withFrameNanos { frameNanos ->
                    app.lyra.music.playback.LiveAudioLevels.readInto(targetBars, active = true)
                    var energySum = 0f
                    for (i in 0 until SIGNAL_BAR_COUNT) {
                        val target = targetBars[i]
                        val current = displayBars[i]
                        val next = current + (target - current) * if (target > current) 0.55f else 0.20f
                        displayBars[i] = next
                        energySum += next
                    }
                    val avgEnergy = (energySum / SIGNAL_BAR_COUNT).coerceIn(0f, 1f)
                    signalEnergy = (0.14f + avgEnergy * 0.86f).coerceIn(0.14f, 1f)
                    barFrameTick = frameNanos
                }
            }
        }
    }

    val activeTint by animateColorAsState(
        targetValue = if (isHolding) colors.accent else colors.secondaryText.copy(alpha = 0.65f),
        animationSpec = LyraMotion.fast(),
        label = "signalStripTint",
    )

    val stripDescription = stringResource(R.string.lyra_signal_strip_cd)
    val stripLongClickAction = stringResource(R.string.lyra_signal_strip_action)

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .fillMaxWidth()
            .height(spacing.minTouchTarget)
            .semantics {
                contentDescription = stripDescription
                onLongClick(label = stripLongClickAction) {
                    onOpenLostSignal()
                    true
                }
            }
            .pointerInput(hapticsEnabled, onOpenLostSignal) {
                val touchSlop = viewConfiguration.touchSlop
                awaitPointerEventScope {
                    while (true) {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val startTime = SystemClock.elapsedRealtime()
                        var releasedOrDragged = false
                        var triggered = false

                        isHolding = true
                        val timerJob = coroutineScope.launch {
                            delay(SIGNAL_STRIP_GRACE_MS)
                            while (isActive && !releasedOrDragged && !triggered) {
                                val elapsed = SystemClock.elapsedRealtime() - startTime
                                if (elapsed >= SIGNAL_STRIP_LONG_PRESS_MS) {
                                    holdProgress = 1f
                                    triggered = true
                                    if (hapticsEnabled) {
                                        hapticFeedback.performHapticFeedback(HapticFeedbackType.LongPress)
                                    }
                                    onOpenLostSignal()
                                    break
                                }
                                holdProgress = ((elapsed - SIGNAL_STRIP_GRACE_MS).toFloat() /
                                    (SIGNAL_STRIP_LONG_PRESS_MS - SIGNAL_STRIP_GRACE_MS).toFloat())
                                    .coerceIn(0f, 1f)
                                delay(16L)
                            }
                        }

                        try {
                            while (!triggered) {
                                val event = awaitPointerEvent()
                                val primary = event.changes.firstOrNull { it.id == down.id }
                                    ?: event.changes.firstOrNull()
                                if (primary == null || !primary.pressed || primary.isConsumed) {
                                    releasedOrDragged = true
                                    break
                                }
                                if ((primary.position - down.position).getDistance() > touchSlop) {
                                    // Yield cleanly to vertical deck drag / scrubbing
                                    releasedOrDragged = true
                                    break
                                }
                            }
                        } finally {
                            timerJob.cancel()
                            isHolding = false
                            holdProgress = 0f
                        }
                    }
                }
            },
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(20.dp),
        ) {
            val midY = size.height / 2f
            val maxBarHeight = size.height * 0.85f
            val barWidth = 1.75.dp.toPx()
            val slotWidth = size.width / SIGNAL_BAR_COUNT
            val corner = CornerRadius(barWidth / 2f, barWidth / 2f)
            val baseColor = colors.hairline

            // Restrained hairline horizon across the strip
            drawLine(
                color = baseColor.copy(alpha = 0.55f),
                start = Offset(0f, midY),
                end = Offset(size.width, midY),
                strokeWidth = 0.8.dp.toPx(),
            )

            // Read tick in draw scope so frame updates redraw Canvas without recomposing parent.
            val unusedTick = barFrameTick
            val centerIndex = (SIGNAL_BAR_COUNT - 1) / 2f
            for (i in 0 until SIGNAL_BAR_COUNT) {
                val distNorm = abs(i - centerIndex) / centerIndex
                val liveLevel = if (isPlaying && !reducedMotion) displayBars[i] else 0f
                val idleBase = 0.12f + 0.04f * (1f - distNorm)
                val heightScale = (idleBase + liveLevel * 0.88f + holdProgress * 0.35f)
                    .coerceIn(0.12f, 1f)
                val barH = (maxBarHeight * heightScale).coerceAtLeast(2.5.dp.toPx())
                val x = i * slotWidth + (slotWidth - barWidth) / 2f
                val barAlpha = (0.34f + 0.56f * liveLevel + 0.2f * holdProgress).coerceIn(0f, 1f)
                drawRoundRect(
                    color = activeTint.copy(alpha = barAlpha),
                    topLeft = Offset(x, midY - barH / 2f),
                    size = Size(barWidth, barH),
                    cornerRadius = corner,
                )
            }

            // Subtle bronze charge track while holding cleanly toward 600ms
            if (holdProgress > 0f) {
                val halfProgressWidth = (size.width / 2f) * holdProgress
                drawLine(
                    color = colors.accent.copy(alpha = 0.90f),
                    start = Offset(size.width / 2f - halfProgressWidth, midY),
                    end = Offset(size.width / 2f + halfProgressWidth, midY),
                    strokeWidth = 1.6.dp.toPx(),
                )
            }
        }
    }
}
