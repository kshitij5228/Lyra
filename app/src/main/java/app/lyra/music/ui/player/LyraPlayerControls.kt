package app.lyra.music.ui.player

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.snap
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.media3.common.Player
import app.lyra.music.R
import app.lyra.music.ui.components.LyraIconButton
import app.lyra.music.ui.components.lyraPressFeedback
import app.lyra.music.ui.theme.LyraIcons
import app.lyra.music.ui.theme.LyraTheme

@Composable
internal fun LyraPlayerControls(
    isPlaying: Boolean,
    isBuffering: Boolean,
    isShuffleEnabled: Boolean,
    repeatMode: Int,
    onPlayPause: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onToggleShuffle: () -> Unit,
    onCycleRepeat: () -> Unit,
    canControlPlayback: Boolean = true,
    canSkip: Boolean = true,
    isJamActive: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val colors = LyraTheme.colors
    val haptics = LocalHapticFeedback.current
    val playInteraction = remember { MutableInteractionSource() }
    val shuffleRepeatEnabled = !isJamActive
    val nextEnabled = canControlPlayback || canSkip
    val playPauseEnabled = canControlPlayback || isJamActive

    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TransportModeButton(
            icon = LyraIcons.Shuffle,
            contentDescription = stringResource(R.string.common_shuffle),
            active = isShuffleEnabled,
            enabled = shuffleRepeatEnabled,
            onClick = {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onToggleShuffle()
            },
        )

        LyraIconButton(
            icon = LyraIcons.SkipPrevious,
            contentDescription = stringResource(R.string.player_now_playing),
            onClick = {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onPrevious()
            },
            enabled = canControlPlayback,
            contentColor = if (canControlPlayback) colors.primaryText else colors.tertiaryText.copy(alpha = 0.45f),
            iconSize = 30.dp,
            visualSize = 48.dp,
        )

        Surface(
            onClick = {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onPlayPause()
            },
            enabled = playPauseEnabled,
            modifier = Modifier
                .size(66.dp)
                .lyraPressFeedback(playInteraction)
                .semantics { role = Role.Button },
            interactionSource = playInteraction,
            shape = CircleShape,
            color = if (playPauseEnabled) colors.interactiveAccent else colors.surfaceHigh,
            contentColor = if (playPauseEnabled) colors.onInteractiveAccent else colors.tertiaryText,
        ) {
            Box(contentAlignment = Alignment.Center) {
                if (isBuffering) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(56.dp),
                        color = colors.onInteractiveAccent.copy(alpha = 0.4f),
                        strokeWidth = 2.dp,
                    )
                }
                val reducedMotion = app.lyra.music.ui.utils.LocalReducedMotion.current
                AnimatedContent(
                    targetState = isPlaying,
                    transitionSpec = {
                        if (reducedMotion) {
                            fadeIn(snap()) togetherWith fadeOut(snap())
                        } else {
                            (fadeIn(app.lyra.music.ui.theme.LyraMotion.standardSpec()) +
                                scaleIn(initialScale = 0.85f, animationSpec = app.lyra.music.ui.theme.LyraMotion.standardSpec())) togetherWith
                                fadeOut(app.lyra.music.ui.theme.LyraMotion.exitStandardSpec())
                        }
                    },
                    label = "lyraPlayPauseIcon",
                ) { playing ->
                    Icon(
                        imageVector = if (playing) LyraIcons.Pause else LyraIcons.Play,
                        contentDescription = stringResource(R.string.player_cd_play_pause),
                        tint = if (playPauseEnabled) colors.onInteractiveAccent else colors.tertiaryText,
                        modifier = Modifier.size(32.dp),
                    )
                }
            }
        }

        LyraIconButton(
            icon = LyraIcons.SkipNext,
            contentDescription = stringResource(R.string.jam_next),
            onClick = {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onNext()
            },
            enabled = nextEnabled,
            contentColor = if (nextEnabled) colors.primaryText else colors.tertiaryText.copy(alpha = 0.45f),
            iconSize = 30.dp,
            visualSize = 48.dp,
        )

        TransportModeButton(
            icon = if (repeatMode == Player.REPEAT_MODE_ONE) LyraIcons.RepeatOne else LyraIcons.Repeat,
            contentDescription = stringResource(R.string.queue_cd_toggle_repeat_action),
            active = repeatMode != Player.REPEAT_MODE_OFF,
            enabled = shuffleRepeatEnabled,
            onClick = {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onCycleRepeat()
            },
        )
    }
}

@Composable
private fun TransportModeButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String,
    active: Boolean,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val colors = LyraTheme.colors
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        LyraIconButton(
            icon = icon,
            contentDescription = contentDescription,
            onClick = onClick,
            enabled = enabled,
            contentColor = when {
                !enabled -> colors.tertiaryText.copy(alpha = 0.4f)
                active -> colors.interactiveAccent
                else -> colors.secondaryText
            },
            iconSize = 22.dp,
            visualSize = 44.dp,
        )
        Box(
            modifier = Modifier
                .size(4.dp)
                .clip(CircleShape)
                .background(if (active) colors.interactiveAccent else androidx.compose.ui.graphics.Color.Transparent),
        )
    }
}
