package app.lyra.music.ui.shell

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import coil.size.Size as CoilSize
import app.lyra.music.R
import app.lyra.music.data.model.Song
import app.lyra.music.data.preferences.AppSettings
import app.lyra.music.ui.state.LyraPlaybackActions
import app.lyra.music.ui.components.LyraArtworkFrame
import app.lyra.music.ui.components.LyraBadge
import app.lyra.music.ui.components.LyraBadgeTone
import app.lyra.music.ui.components.LyraDivider
import app.lyra.music.ui.components.LyraIconButton
import app.lyra.music.ui.theme.LyraIcons
import app.lyra.music.ui.theme.LyraMotion
import app.lyra.music.ui.theme.LyraShapes
import app.lyra.music.ui.theme.LyraTheme
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

enum class MiniPlayerSwipeOutcome {
    NONE,
    PREVIOUS,
    NEXT,
    DISMISS,
}

/**
 * Pure threshold resolver for horizontal mini-player swipes (`Tracks`, `Dismiss`, `Off`).
 */
internal fun resolveMiniPlayerSwipeOutcome(
    deltaPx: Float,
    thresholdPx: Float,
    swipeMode: String,
): MiniPlayerSwipeOutcome {
    if (thresholdPx <= 0f || abs(deltaPx) < thresholdPx) return MiniPlayerSwipeOutcome.NONE
    return when (swipeMode) {
        AppSettings.MINI_SWIPE_OFF -> MiniPlayerSwipeOutcome.NONE
        AppSettings.MINI_SWIPE_DISMISS -> MiniPlayerSwipeOutcome.DISMISS
        AppSettings.MINI_SWIPE_TRACKS -> if (deltaPx < 0f) MiniPlayerSwipeOutcome.NEXT else MiniPlayerSwipeOutcome.PREVIOUS
        else -> if (deltaPx < 0f) MiniPlayerSwipeOutcome.NEXT else MiniPlayerSwipeOutcome.PREVIOUS
    }
}

internal fun computeMiniDockProgressFraction(positionMs: Long, durationMs: Long): Float {
    if (durationMs <= 0L) return 0f
    return (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
}

/**
 * Docked Acoustic Strip Mini Player anchored seamlessly above navigation chrome.
 *
 * Features:
 * - Solid matte architectural container with `1dp` top hairline and `2.5dp` draw-phase linear
 *   `#8B78D6` progress filament (reads [positionProvider] on draw only -> zero recomposition churn).
 * - Tap or drag up to expand the player sheet.
 * - Strict `48dp` transport targets (`Play/Pause`, `Next`, plus `Previous` on widths >= 360dp).
 * - Configurable horizontal swipe gesture ([swipeMode]: track skip vs queue dismiss vs off).
 */
@Composable
fun LyraMiniPlayerDock(
    song: Song,
    isPlaying: Boolean,
    isBuffering: Boolean,
    isCastConnecting: Boolean,
    isPreparingPlayback: Boolean,
    swipeMode: String,
    positionProvider: () -> Long = { 0L },
    durationProvider: () -> Long,
    actions: LyraPlaybackActions,
    onExpand: () -> Unit,
    onVerticalDragStart: () -> Unit = {},
    onVerticalDrag: (Float) -> Unit = {},
    onVerticalDragEnd: (Float) -> Unit = {},
    jamRoomCode: String? = null,
    jamIsHost: Boolean = true,
    jamCanSkip: Boolean = true,
    onOpenJam: (() -> Unit)? = null,
    positionFlow: StateFlow<Long>? = null,
    modifier: Modifier = Modifier,
) {
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    val spacing = LyraTheme.spacing
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()

    val horizontalOffsetPx = remember { Animatable(0f) }
    val currentSwipeMode by rememberUpdatedState(swipeMode)
    val isJamActive = jamRoomCode != null
    val currentJamIsHost by rememberUpdatedState(jamIsHost)
    val currentJamCanSkip by rememberUpdatedState(jamCanSkip)
    val currentIsJamActive by rememberUpdatedState(isJamActive)
    val swipeThresholdPx = remember(density) { with(density) { 88.dp.toPx() } }
    val verticalDragVelocityThresholdPx = remember(density) { with(density) { 450.dp.toPx() } }

    val controlsEnabled = !isCastConnecting && !isPreparingPlayback
    val playPauseEnabled = controlsEnabled
    val previousEnabled = controlsEnabled && (!isJamActive || jamIsHost)
    val nextEnabled = controlsEnabled && (!isJamActive || jamIsHost || jamCanSkip)
    val showSpinner = isBuffering || isPreparingPlayback || isCastConnecting

    val statusText = when {
        isCastConnecting -> stringResource(R.string.lyra_connecting)
        isPreparingPlayback -> stringResource(R.string.lyra_preparing)
        else -> song.displayArtist
    }

    val openPlayerDesc = stringResource(R.string.lyra_mini_open_player)

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .background(colors.dockSurface)
            .then(
                if (positionFlow == null) {
                    Modifier.drawWithContent {
                        drawContent()
                        val filamentHeightPx = 2.dp.toPx()
                        drawRect(
                            color = colors.dockTrack,
                            topLeft = Offset.Zero,
                            size = Size(size.width, filamentHeightPx),
                        )
                        val fraction = computeMiniDockProgressFraction(positionProvider(), durationProvider())
                        if (fraction > 0f) {
                            drawRect(
                                color = colors.irisAccent,
                                topLeft = Offset.Zero,
                                size = Size(size.width * fraction, filamentHeightPx),
                            )
                        }
                    }
                } else {
                    Modifier
                }
            ),
    ) {
        val showPreviousButton = maxWidth >= 360.dp

        Column(modifier = Modifier.fillMaxWidth()) {
            LyraDivider()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(spacing.dockHeight)
                    .offset { IntOffset(horizontalOffsetPx.value.roundToInt(), 0) }
                    .semantics { contentDescription = "$openPlayerDesc: ${song.title}" }
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        role = Role.Button,
                        onClick = onExpand,
                    )
                    .pointerInput(currentSwipeMode) {
                        if (currentSwipeMode == AppSettings.MINI_SWIPE_OFF) return@pointerInput
                        detectHorizontalDragGestures(
                            onHorizontalDrag = { change, dragAmount ->
                                change.consume()
                                scope.launch {
                                    val next = (horizontalOffsetPx.value + dragAmount)
                                        .coerceIn(-swipeThresholdPx * 1.4f, swipeThresholdPx * 1.4f)
                                    horizontalOffsetPx.snapTo(next)
                                }
                            },
                            onDragEnd = {
                                val outcome = resolveMiniPlayerSwipeOutcome(
                                    deltaPx = horizontalOffsetPx.value,
                                    thresholdPx = swipeThresholdPx,
                                    swipeMode = currentSwipeMode,
                                )
                                scope.launch {
                                    when (outcome) {
                                        MiniPlayerSwipeOutcome.NEXT -> {
                                            if (!currentIsJamActive || currentJamIsHost || currentJamCanSkip) {
                                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                actions.nextTrack()
                                            }
                                        }
                                        MiniPlayerSwipeOutcome.PREVIOUS -> {
                                            if (!currentIsJamActive || currentJamIsHost) {
                                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                actions.previousTrackDirect()
                                            }
                                        }
                                        MiniPlayerSwipeOutcome.DISMISS -> {
                                            if (!currentIsJamActive) {
                                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                actions.dismissMiniPlayerAndShowUndo()
                                            }
                                        }
                                        MiniPlayerSwipeOutcome.NONE -> Unit
                                    }
                                    horizontalOffsetPx.animateTo(0f, LyraMotion.dockSpec())
                                }
                            },
                            onDragCancel = {
                                scope.launch {
                                    horizontalOffsetPx.animateTo(0f, LyraMotion.dockSpec())
                                }
                            },
                        )
                    }
                    .pointerInput(Unit) {
                        var accumulatedUp = 0f
                        detectVerticalDragGestures(
                            onDragStart = {
                                accumulatedUp = 0f
                                onVerticalDragStart()
                            },
                            onVerticalDrag = { change, dragAmount ->
                                change.consume()
                                accumulatedUp += dragAmount
                                onVerticalDrag(dragAmount)
                            },
                            onDragEnd = {
                                val velocityEstimate = if (accumulatedUp < -verticalDragVelocityThresholdPx * 0.1f) -1f else 0f
                                onVerticalDragEnd(velocityEstimate)
                                if (accumulatedUp < -48f) {
                                    onExpand()
                                }
                            },
                            onDragCancel = {
                                onVerticalDragEnd(0f)
                            },
                        )
                    }
                    .padding(start = spacing.space3, end = spacing.space1),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LyraArtworkFrame(
                    imageModel = song.albumArtUriString?.takeIf { it.isNotBlank() },
                    contentDescription = stringResource(R.string.lyra_cover_of, song.title),
                    size = spacing.artTiny,
                    shape = LyraShapes.ArtworkSmall,
                    targetSize = CoilSize(128, 128),
                )
                Spacer(Modifier.width(10.dp))
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(1.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = song.title,
                            style = typography.titleCompact,
                            color = colors.primaryText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (jamRoomCode != null) {
                            Box(
                                modifier = Modifier
                                    .clip(LyraShapes.Pill)
                                    .then(if (onOpenJam != null) Modifier.clickable(onClick = onOpenJam) else Modifier),
                            ) {
                                LyraBadge(
                                    text = stringResource(R.string.jam_active_chip, jamRoomCode),
                                    tone = LyraBadgeTone.IrisTonal,
                                )
                            }
                        }
                    }
                    Text(
                        text = statusText,
                        style = typography.bodySecondary,
                        color = colors.secondaryText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    if (showPreviousButton) {
                        LyraIconButton(
                            icon = LyraIcons.SkipPrevious,
                            contentDescription = stringResource(R.string.lyra_mini_previous),
                            onClick = {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                actions.previousTrack()
                            },
                            enabled = previousEnabled,
                            contentColor = if (previousEnabled) colors.primaryText else colors.tertiaryText,
                            iconSize = 20.dp,
                            visualSize = 36.dp,
                        )
                    }
                    if (showSpinner) {
                        Box(
                            modifier = Modifier.size(spacing.minTouchTarget),
                            contentAlignment = Alignment.Center,
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = colors.interactiveAccent,
                            )
                        }
                    } else {
                        LyraIconButton(
                            icon = if (isPlaying) LyraIcons.Pause else LyraIcons.Play,
                            contentDescription = stringResource(
                                if (isPlaying) R.string.lyra_mini_pause else R.string.lyra_mini_play,
                            ),
                            onClick = {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                actions.playPause()
                            },
                            enabled = playPauseEnabled,
                            containerColor = if (playPauseEnabled) colors.tonalAccentContainer else colors.surfaceHigh,
                            contentColor = if (playPauseEnabled) colors.onTonalAccentContainer else colors.tertiaryText,
                            iconSize = 20.dp,
                            visualSize = 36.dp,
                            shape = LyraShapes.Control,
                        )
                    }
                    LyraIconButton(
                        icon = LyraIcons.SkipNext,
                        contentDescription = stringResource(R.string.lyra_mini_next),
                        onClick = {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            actions.nextTrack()
                        },
                        enabled = nextEnabled,
                        contentColor = if (nextEnabled) colors.primaryText else colors.tertiaryText,
                        iconSize = 20.dp,
                        visualSize = 36.dp,
                    )
                }
            }
        }
        if (positionFlow != null) {
            LyraMiniDockProgressFilament(
                positionFlow = positionFlow,
                durationProvider = durationProvider,
                modifier = Modifier.align(Alignment.TopStart),
            )
        }
    }
}

@Composable
private fun LyraMiniDockProgressFilament(
    positionFlow: StateFlow<Long>,
    durationProvider: () -> Long,
    modifier: Modifier = Modifier,
) {
    val colors = LyraTheme.colors
    val positionState = positionFlow.collectAsStateWithLifecycle()
    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(2.dp),
    ) {
        drawRect(
            color = colors.dockTrack,
            topLeft = Offset.Zero,
            size = size,
        )
        val fraction = computeMiniDockProgressFraction(positionState.value, durationProvider())
        if (fraction > 0f) {
            drawRect(
                color = colors.irisAccent,
                topLeft = Offset.Zero,
                size = Size(size.width * fraction, size.height),
            )
        }
    }
}
