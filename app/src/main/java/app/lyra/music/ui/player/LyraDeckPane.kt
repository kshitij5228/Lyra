package app.lyra.music.ui.player

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lyra.music.R
import app.lyra.music.data.canvas.CanvasArtwork
import app.lyra.music.data.model.Song
import app.lyra.music.ui.components.LyraIconButton
import app.lyra.music.ui.theme.LyraIcons
import app.lyra.music.ui.theme.LyraShapes
import app.lyra.music.ui.theme.LyraTheme
import kotlinx.coroutines.flow.StateFlow

@Composable
internal fun LyraDeckPane(
    song: Song,
    sourceTitle: String,
    positionFlow: StateFlow<Long>,
    totalDurationMs: Long,
    isPlaying: Boolean,
    isBuffering: Boolean,
    isShuffleEnabled: Boolean,
    repeatMode: Int,
    isFavorite: Boolean,
    isRemoteCastActive: Boolean,
    activeTimerDisplay: String?,
    canvasArtworks: List<CanvasArtwork>,
    isLyricsTabActive: Boolean,
    isQueueTabActive: Boolean,
    isJamActive: Boolean = false,
    jamCanControlPlayback: Boolean = true,
    jamCanSkip: Boolean = true,
    modifier: Modifier = Modifier,
    showMenuButton: Boolean = true,
    onCollapse: () -> Unit,
    onDownloadClick: () -> Unit,
    onMoreClick: () -> Unit,
    onTimerClick: () -> Unit,
    onArtistClick: () -> Unit,
    onTitleClick: () -> Unit,
    onToggleFavorite: () -> Unit,
    onSeek: (Long) -> Unit,
    onPlayPause: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onToggleShuffle: () -> Unit,
    onCycleRepeat: () -> Unit,
    onOpenLyrics: () -> Unit,
    onOpenQueue: () -> Unit,
    onOpenEqualizer: () -> Unit,
    onOpenJam: () -> Unit,
    onOpenCast: () -> Unit,
    onOpenLostSignal: () -> Unit = {},
    onOpenRhythmProtocol: () -> Unit = {},
) {
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    val spacing = LyraTheme.spacing
    val haptics = LocalHapticFeedback.current

    Column(
        modifier = modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.statusBars)
            .navigationBarsPadding(),
    ) {
        LyraPlayerDeckHeader(
            sourceTitle = sourceTitle,
            activeTimerDisplay = activeTimerDisplay,
            onCollapse = onCollapse,
            onDownloadClick = onDownloadClick,
            onMoreClick = onMoreClick,
            showMenuButton = showMenuButton,
            onSourceClick = onOpenQueue,
            onTimerClick = onTimerClick,
        )

        BoxWithConstraints(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = spacing.space5, vertical = spacing.space2),
            contentAlignment = Alignment.Center,
        ) {
            val isShortViewport = maxHeight < 520.dp
            val maxArtworkSize = (maxHeight * 0.46f)
                .coerceAtMost(maxWidth - 8.dp)
                .coerceIn(176.dp, 344.dp)
            val verticalGap = if (isShortViewport) 10.dp else 14.dp

            Column(
                modifier = Modifier
                    .fillMaxHeight()
                    .widthIn(max = 460.dp)
                    .fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .fillMaxWidth()
                        .padding(vertical = if (isShortViewport) 4.dp else 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    LyraPlayerArtwork(
                        songId = song.id,
                        title = song.title,
                        artworkModel = song.albumArtUriString,
                        maxSize = maxArtworkSize,
                        canvasArtworks = canvasArtworks,
                        onFourTapArtwork = onOpenRhythmProtocol,
                    )
                }

                LyraSignalStrip(
                    positionFlow = positionFlow,
                    isPlaying = isPlaying,
                    onOpenLostSignal = onOpenLostSignal,
                )

                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(verticalGap),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(spacing.space2),
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                text = song.title.ifBlank { stringResource(R.string.common_unknown_track) },
                                style = typography.deckTitle,
                                color = colors.primaryText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier
                                    .clip(LyraShapes.Control)
                                    .clickable(onClick = onTitleClick),
                            )
                            Text(
                                text = song.displayArtist.ifBlank { stringResource(R.string.common_unknown_artist) },
                                style = typography.deckSubtitle,
                                color = colors.secondaryText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier
                                    .clip(LyraShapes.Control)
                                    .clickable(onClick = onArtistClick),
                            )
                        }

                        LyraIconButton(
                            icon = if (isFavorite) LyraIcons.Favorite else LyraIcons.FavoriteOutline,
                            contentDescription = stringResource(
                                if (isFavorite) R.string.lyra_player_cd_favorite_remove else R.string.lyra_player_cd_favorite_add,
                            ),
                            onClick = {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onToggleFavorite()
                            },
                            contentColor = if (isFavorite) colors.interactiveAccent else colors.secondaryText,
                            iconSize = 24.dp,
                            visualSize = 48.dp,
                        )
                    }

                    LyraScrubber(
                        positionFlow = positionFlow,
                        totalDurationMs = totalDurationMs,
                        onSeek = onSeek,
                        enabled = totalDurationMs > 0L && (!isJamActive || jamCanControlPlayback),
                    )

                    LyraPlayerControls(
                        isPlaying = isPlaying,
                        isBuffering = isBuffering,
                        isShuffleEnabled = isShuffleEnabled,
                        repeatMode = repeatMode,
                        onPlayPause = onPlayPause,
                        onPrevious = onPrevious,
                        onNext = onNext,
                        onToggleShuffle = onToggleShuffle,
                        onCycleRepeat = onCycleRepeat,
                        canControlPlayback = !isJamActive || jamCanControlPlayback,
                        canSkip = !isJamActive || jamCanSkip,
                        isJamActive = isJamActive,
                    )

                    Spacer(modifier = Modifier.height(2.dp))

                    LyraPlayerActionDock(
                        isLyricsActive = isLyricsTabActive,
                        isQueueActive = isQueueTabActive,
                        isCastActive = isRemoteCastActive,
                        isJamActive = isJamActive,
                        onOpenLyrics = onOpenLyrics,
                        onOpenQueue = onOpenQueue,
                        onOpenEqualizer = onOpenEqualizer,
                        onOpenJam = onOpenJam,
                        onOpenCast = onOpenCast,
                    )
                }
            }
        }
    }
}
