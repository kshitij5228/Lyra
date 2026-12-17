package app.lyra.music.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.lyra.music.R
import app.lyra.music.data.model.Song
import app.lyra.music.ui.theme.LyraIcons
import app.lyra.music.ui.theme.LyraTheme
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs

/** What swiping a track row does. The key is what the settings store. */
enum class TrackSwipeAction(val key: String) {
    NONE("none"), ADD_TO_QUEUE("queue"), PLAY_NEXT("next"), LIKE("like"), REMOVE("remove");

    companion object {
        fun of(key: String): TrackSwipeAction = entries.firstOrNull { it.key == key } ?: NONE
    }
}

/** The swipe settings and how to run an action on a track; removal is handled by the list that allows it. */
@Immutable
class TrackSwipeConfig(
    val right: TrackSwipeAction,
    val left: TrackSwipeAction,
    val perform: (TrackSwipeAction, Song) -> Unit,
)

val LocalTrackSwipe = staticCompositionLocalOf<TrackSwipeConfig?> { null }

internal fun resolveSwipeReleaseAction(
    offsetPx: Float,
    thresholdPx: Float,
    right: TrackSwipeAction?,
    left: TrackSwipeAction?,
    alreadyTriggered: Boolean,
): TrackSwipeAction? {
    if (alreadyTriggered || thresholdPx <= 0f || abs(offsetPx) < thresholdPx) return null
    return if (offsetPx > 0f) right else left
}

internal fun resolveUsableSwipeAction(
    action: TrackSwipeAction?,
    enabled: Boolean,
    canRemove: Boolean,
): TrackSwipeAction? {
    if (!enabled) return null
    return when (action) {
        null, TrackSwipeAction.NONE -> null
        TrackSwipeAction.REMOVE -> action.takeIf { canRemove }
        else -> action
    }
}

/**
 * Lets a track row be swiped horizontally without fighting vertical list scrolling or parent
 * pagers. Pointer capture lives on a stationary host container while only the foreground row
 * translates on GPU layers, guaranteeing zero coordinate drift and at most one trigger per gesture.
 */
@Composable
fun TrackSwipeBox(
    song: Song,
    shape: Shape,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onRemove: (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val config = LocalTrackSwipe.current
    val right = resolveUsableSwipeAction(config?.right, enabled, onRemove != null)
    val left = resolveUsableSwipeAction(config?.left, enabled, onRemove != null)
    if (config == null || (right == null && left == null)) {
        Box(modifier) { content() }
        return
    }

    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    val spacing = LyraTheme.spacing
    val offset = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val threshold = with(LocalDensity.current) { 72.dp.toPx() }
    val currentSong by rememberUpdatedState(song)
    val currentRemove by rememberUpdatedState(onRemove)
    val currentConfig by rememberUpdatedState(config)

    val shown = when {
        offset.value > 0.5f -> right
        offset.value < -0.5f -> left
        else -> null
    }
    val reached = abs(offset.value) >= threshold
    val iconScale by animateFloatAsState(
        targetValue = if (reached) 1.12f else 0.9f,
        animationSpec = spring(Spring.DampingRatioMediumBouncy),
        label = "swipeIconScale",
    )
    val background = when {
        shown == null -> Color.Transparent
        shown == TrackSwipeAction.REMOVE -> {
            if (reached) colors.errorContainer else colors.errorContainer.copy(alpha = 0.65f)
        }
        reached -> colors.interactiveAccent
        else -> colors.tonalAccentContainer
    }
    val foregroundTint = when {
        shown == TrackSwipeAction.REMOVE -> colors.error
        reached -> colors.onInteractiveAccent
        else -> colors.onTonalAccentContainer
    }

    Box(
        modifier = modifier.pointerInput(right, left, threshold) {
            var activeAnimJob: Job? = null
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val touchSlop = viewConfiguration.touchSlop
                var totalX = 0f
                var totalY = 0f
                var draggingHorizontal = false
                var dragPosition = 0f
                var armed = false
                var triggered = false

                fun clampDrag(value: Float): Float {
                    val minBound = if (left != null) -size.width.toFloat() * 0.65f else 0f
                    val maxBound = if (right != null) size.width.toFloat() * 0.65f else 0f
                    return value.coerceIn(minBound, maxBound)
                }

                while (true) {
                    val event = awaitPointerEvent()
                    val change = event.changes.firstOrNull { it.id == down.id }
                        ?: event.changes.firstOrNull()
                        ?: break
                    if (!change.pressed) {
                        break
                    }
                    val delta = change.positionChange()
                    if (!draggingHorizontal) {
                        totalX += delta.x
                        totalY += delta.y
                        val absX = abs(totalX)
                        val absY = abs(totalY)
                        if (absY > touchSlop && absY > absX * 1.15f) {
                            // Vertical scroll owns this gesture.
                            return@awaitEachGesture
                        }
                        if (absX > touchSlop && absX >= absY) {
                            val allowedDirection = (totalX > 0f && right != null) || (totalX < 0f && left != null)
                            if (!allowedDirection) {
                                return@awaitEachGesture
                            }
                            draggingHorizontal = true
                            activeAnimJob?.cancel()
                            dragPosition = clampDrag(totalX)
                            change.consume()
                            val past = abs(dragPosition) >= threshold
                            if (past) {
                                armed = true
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            }
                            val snapTarget = dragPosition
                            activeAnimJob = scope.launch { offset.snapTo(snapTarget) }
                        }
                    } else {
                        if (delta.x != 0f) {
                            dragPosition = clampDrag(dragPosition + delta.x)
                            change.consume()
                            val past = abs(dragPosition) >= threshold
                            if (past != armed) {
                                armed = past
                                if (past) haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            }
                            val snapTarget = dragPosition
                            activeAnimJob = scope.launch { offset.snapTo(snapTarget) }
                        }
                    }
                }

                if (draggingHorizontal) {
                    val action = resolveSwipeReleaseAction(
                        offsetPx = dragPosition,
                        thresholdPx = threshold,
                        right = right,
                        left = left,
                        alreadyTriggered = triggered,
                    )
                    if (action != null) {
                        triggered = true
                        when (action) {
                            TrackSwipeAction.REMOVE -> currentRemove?.invoke()
                            else -> currentConfig.perform(action, currentSong)
                        }
                    }
                    activeAnimJob?.cancel()
                    activeAnimJob = scope.launch {
                        offset.animateTo(
                            targetValue = 0f,
                            animationSpec = spring(
                                dampingRatio = Spring.DampingRatioLowBouncy,
                                stiffness = Spring.StiffnessMediumLow,
                            ),
                        )
                    }
                }
            }
        },
    ) {
        if (shown != null) {
            val isRightSwipe = offset.value > 0f
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .clip(shape)
                    .background(background)
                    .padding(horizontal = spacing.space5),
                contentAlignment = if (isRightSwipe) Alignment.CenterStart else Alignment.CenterEnd,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(spacing.space2),
                    modifier = Modifier.graphicsLayer {
                        scaleX = iconScale
                        scaleY = iconScale
                    },
                ) {
                    if (!isRightSwipe) {
                        Text(
                            text = shown.label(),
                            style = typography.actionLabel,
                            fontWeight = FontWeight.SemiBold,
                            color = foregroundTint,
                        )
                    }
                    Icon(
                        imageVector = shown.icon(),
                        contentDescription = shown.label(),
                        tint = foregroundTint,
                        modifier = Modifier.size(20.dp),
                    )
                    if (isRightSwipe) {
                        Text(
                            text = shown.label(),
                            style = typography.actionLabel,
                            fontWeight = FontWeight.SemiBold,
                            color = foregroundTint,
                        )
                    }
                }
            }
        }
        Box(
            modifier = Modifier.graphicsLayer { translationX = offset.value },
        ) {
            content()
        }
    }
}

private fun TrackSwipeAction.icon() = when (this) {
    TrackSwipeAction.ADD_TO_QUEUE -> LyraIcons.Queue
    TrackSwipeAction.PLAY_NEXT -> LyraIcons.PlaylistPlay
    TrackSwipeAction.LIKE -> LyraIcons.Favorite
    TrackSwipeAction.REMOVE, TrackSwipeAction.NONE -> LyraIcons.Delete
}

@Composable
private fun TrackSwipeAction.label() = stringResource(
    when (this) {
        TrackSwipeAction.ADD_TO_QUEUE -> R.string.swipe_action_queue
        TrackSwipeAction.PLAY_NEXT -> R.string.swipe_action_next
        TrackSwipeAction.LIKE -> R.string.swipe_action_like
        TrackSwipeAction.REMOVE, TrackSwipeAction.NONE -> R.string.swipe_action_remove
    },
)
