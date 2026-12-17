package app.lyra.music.ui.player

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.lyra.music.R
import app.lyra.music.data.canvas.CanvasArtwork
import app.lyra.music.data.canvas.CanvasSource
import app.lyra.music.data.model.Song
import app.lyra.music.data.secrets.EasterEggId
import app.lyra.music.ui.screens.settings.collectSelectedAsState
import app.lyra.music.ui.state.PlayerViewModelPlaybackFacade
import app.lyra.music.ui.utils.LocalReducedMotion
import app.lyra.music.ui.secrets.LostSignalOverlay
import app.lyra.music.ui.secrets.NightSkyAtmosphere
import app.lyra.music.ui.secrets.RhythmProtocolOverlay
import app.lyra.music.ui.theme.LyraShapes
import app.lyra.music.ui.theme.LyraTheme
import app.lyra.music.ui.theme.LyraWindowClass
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

enum class LyraPlayerSurfaceMode {
    DECK,
    LYRICS,
    QUEUE,
}

@Composable
internal fun LyraPlayerOverlay(
    playbackFacade: PlayerViewModelPlaybackFacade,
    windowClass: LyraWindowClass,
    onCollapse: () -> Unit,
    onNavigateToEqualizer: () -> Unit,
    onNavigateToJam: () -> Unit,
    onNavigateToSearch: () -> Unit,
    onOpenSongOptions: (Song) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    val spacing = LyraTheme.spacing
    val reducedMotion = LocalReducedMotion.current

    val stableState by playbackFacade.stableState.collectAsStateWithLifecycle()
    val uiState by playbackFacade.playerUiState.collectAsStateWithLifecycle()
    val fullSlice by playbackFacade.fullPlayerSlice.collectAsStateWithLifecycle()
    val playbackSpeed by playbackFacade.playbackSpeed.collectAsStateWithLifecycle()
    val isFavorite by playbackFacade.isCurrentFavorite.collectAsStateWithLifecycle()
    val isRemoteCastActive by playbackFacade.isRemotePlaybackActive.collectAsStateWithLifecycle()
    val activeTimerDisplay by playbackFacade.activeTimerDisplay.collectAsStateWithLifecycle()
    val activeTimerMinutes by playbackFacade.activeTimerDurationMinutes.collectAsStateWithLifecycle()
    val isEndOfTrackActive by playbackFacade.isEndOfTrackTimerActive.collectAsStateWithLifecycle()
    val playCount by playbackFacade.playCount.collectAsStateWithLifecycle()
    val showPlayerMenuButton by playbackFacade.settings.collectSelectedAsState { it.showPlayerMenuButton }
    val tapBackgroundClosesPlayer by playbackFacade.settings.collectSelectedAsState { it.tapBackgroundClosesPlayer }
    val jamState by playbackFacade.jamUiState.collectAsStateWithLifecycle()
    val jamActiveRoom = jamState.room?.takeIf {
        jamState.session != null && !jamState.isClosed && it.lifecycle.status == "active"
    }
    val isJamActive = jamActiveRoom != null
    val jamIsHost = jamActiveRoom != null && jamState.session?.participantId == jamActiveRoom.hostId
    val jamCanSkip = jamActiveRoom != null && jamIsHost

    val currentSong = stableState.currentSong ?: return
    var surfaceMode by rememberSaveable { mutableStateOf(LyraPlayerSurfaceMode.DECK) }

    var showDeckOverflowSheet by remember { mutableStateOf(false) }
    var showSleepTimerSheet by remember { mutableStateOf(false) }
    var showCastSheet by remember { mutableStateOf(false) }
    var showPipelineSheet by remember { mutableStateOf(false) }
    var showArtistPicker by remember { mutableStateOf(false) }
    var showLostSignal by rememberSaveable { mutableStateOf(false) }
    var showRhythmProtocol by rememberSaveable { mutableStateOf(false) }

    val openLostSignal = remember(playbackFacade) {
        {
            playbackFacade.recordEasterEggDiscovery(EasterEggId.LOST_SIGNAL)
            showLostSignal = true
        }
    }
    val openRhythmProtocol = remember(playbackFacade) {
        {
            playbackFacade.recordEasterEggDiscovery(EasterEggId.RHYTHM_PROTOCOL)
            showRhythmProtocol = true
        }
    }

    var canvasArtworks by remember(currentSong.id) { mutableStateOf<List<CanvasArtwork>>(emptyList()) }
    LaunchedEffect(currentSong.id) {
        canvasArtworks = emptyList()
        // Retry transient provider/auth failures during playback; empty misses are not cached.
        repeat(3) { attempt ->
            val found = runCatching { playbackFacade.loadCanvasClips(currentSong) }
                .getOrDefault(emptyMap())
                .values
                .sortedBy { clip ->
                    when (clip.source) {
                        CanvasSource.SPOTIFY -> 0
                        CanvasSource.APPLE -> 1
                        CanvasSource.OTHER -> 2
                    }
                }
            if (found.isNotEmpty()) {
                canvasArtworks = found
                return@LaunchedEffect
            }
            if (attempt < 2) delay(if (attempt == 0) 2_500L else 6_000L)
        }
    }

    val isTabletDualPane = windowClass != LyraWindowClass.COMPACT

    BackHandler(enabled = !isTabletDualPane && surfaceMode != LyraPlayerSurfaceMode.DECK) {
        surfaceMode = LyraPlayerSurfaceMode.DECK
    }

    val onArtistClick = {
        val artists = fullSlice.currentSongArtists
        if (artists.size > 1) {
            showArtistPicker = true
        } else {
            onCollapse()
            playbackFacade.openArtistOf(currentSong)
        }
    }

    val sourceTitle = remember(uiState.currentQueueSourceName, currentSong.album) {
        uiState.currentQueueSourceName.takeIf { it.isNotBlank() }
            ?: currentSong.album.takeIf { it.isNotBlank() }
            ?: ""
    }

    var verticalDragOffsetPx by remember { mutableFloatStateOf(0f) }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas)
            .clickable(
                enabled = tapBackgroundClosesPlayer,
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onCollapse,
            )
            .offset { IntOffset(0, verticalDragOffsetPx.roundToInt().coerceAtLeast(0)) },
    ) {
        if (LyraTheme.isMidnight) {
            NightSkyAtmosphere(
                isFullIntro = false,
                modifier = Modifier.matchParentSize(),
            )
        }
        if (isTabletDualPane) {
            val sidePaneMode = if (surfaceMode == LyraPlayerSurfaceMode.QUEUE) {
                LyraPlayerSurfaceMode.QUEUE
            } else {
                LyraPlayerSurfaceMode.LYRICS
            }
            Row(modifier = Modifier.fillMaxSize()) {
                LyraDeckPane(
                    song = currentSong,
                    sourceTitle = sourceTitle,
                    positionFlow = playbackFacade.playbackPositionMs,
                    totalDurationMs = stableState.totalDuration,
                    isPlaying = stableState.isPlaying,
                    isBuffering = stableState.isBuffering || uiState.preparingSongId == currentSong.id,
                    isShuffleEnabled = stableState.isShuffleEnabled,
                    repeatMode = stableState.repeatMode,
                    isFavorite = isFavorite,
                    isRemoteCastActive = isRemoteCastActive,
                    activeTimerDisplay = activeTimerDisplay,
                    canvasArtworks = canvasArtworks,
                    isLyricsTabActive = sidePaneMode == LyraPlayerSurfaceMode.LYRICS,
                    isQueueTabActive = sidePaneMode == LyraPlayerSurfaceMode.QUEUE,
                    isJamActive = isJamActive,
                    jamCanControlPlayback = !isJamActive || jamIsHost,
                    jamCanSkip = !isJamActive || jamCanSkip,
                    showMenuButton = showPlayerMenuButton,
                    onCollapse = onCollapse,
                    onDownloadClick = { playbackFacade.toggleDownloadSong(currentSong) },
                    onMoreClick = { showDeckOverflowSheet = true },
                    onTimerClick = { showSleepTimerSheet = true },
                    onArtistClick = onArtistClick,
                    onTitleClick = { showDeckOverflowSheet = true },
                    onToggleFavorite = playbackFacade::toggleFavorite,
                    onSeek = playbackFacade::seekTo,
                    onPlayPause = playbackFacade::playPause,
                    onPrevious = playbackFacade::previousTrack,
                    onNext = playbackFacade::nextTrack,
                    onToggleShuffle = playbackFacade::toggleShuffle,
                    onCycleRepeat = playbackFacade::cycleRepeatMode,
                    onOpenLyrics = { surfaceMode = LyraPlayerSurfaceMode.LYRICS },
                    onOpenQueue = { surfaceMode = LyraPlayerSurfaceMode.QUEUE },
                    onOpenEqualizer = {
                        onCollapse()
                        onNavigateToEqualizer()
                    },
                    onOpenJam = {
                        onCollapse()
                        onNavigateToJam()
                    },
                    onOpenCast = { showCastSheet = true },
                    onOpenLostSignal = openLostSignal,
                    onOpenRhythmProtocol = openRhythmProtocol,
                    modifier = Modifier.weight(1f),
                )

                Box(
                    modifier = Modifier
                        .width(spacing.hairline)
                        .fillMaxHeight()
                        .background(colors.hairline),
                )

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .windowInsetsPadding(WindowInsets.statusBars)
                        .navigationBarsPadding(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = spacing.pageGutter, vertical = spacing.space2)
                            .clip(LyraShapes.Control)
                            .background(colors.surface)
                            .padding(4.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        SideSwitcherPill(
                            label = stringResource(R.string.lyrics_title),
                            selected = sidePaneMode == LyraPlayerSurfaceMode.LYRICS,
                            onClick = { surfaceMode = LyraPlayerSurfaceMode.LYRICS },
                            modifier = Modifier.weight(1f),
                        )
                        SideSwitcherPill(
                            label = stringResource(R.string.queue_title),
                            selected = sidePaneMode == LyraPlayerSurfaceMode.QUEUE,
                            onClick = { surfaceMode = LyraPlayerSurfaceMode.QUEUE },
                            modifier = Modifier.weight(1f),
                        )
                    }

                    if (sidePaneMode == LyraPlayerSurfaceMode.QUEUE) {
                        LyraQueuePane(
                            playbackFacade = playbackFacade,
                            onBack = { surfaceMode = LyraPlayerSurfaceMode.LYRICS },
                            onAddSongs = {
                                onCollapse()
                                onNavigateToSearch()
                            },
                            onOpenSongOptions = onOpenSongOptions,
                            onOpenSleepTimer = { showSleepTimerSheet = true },
                            showBackHeader = false,
                        )
                    } else {
                        LyraLyricsPane(
                            song = currentSong,
                            playbackFacade = playbackFacade,
                            onBack = { surfaceMode = LyraPlayerSurfaceMode.QUEUE },
                            showBackHeader = false,
                        )
                    }
                }
            }
        } else {
            val deckDragModifier = if (surfaceMode == LyraPlayerSurfaceMode.DECK) {
                Modifier.pointerInput(surfaceMode) {
                    detectVerticalDragGestures(
                        onDragEnd = {
                            if (verticalDragOffsetPx > 140f) {
                                verticalDragOffsetPx = 0f
                                onCollapse()
                            } else {
                                verticalDragOffsetPx = 0f
                            }
                        },
                        onDragCancel = { verticalDragOffsetPx = 0f },
                        onVerticalDrag = { _, dragAmount ->
                            verticalDragOffsetPx = (verticalDragOffsetPx + dragAmount).coerceAtLeast(0f)
                        },
                    )
                }
            } else {
                Modifier
            }

            AnimatedContent(
                targetState = surfaceMode,
                modifier = Modifier
                    .fillMaxSize()
                    .then(deckDragModifier),
                transitionSpec = {
                    if (reducedMotion) {
                        fadeIn() togetherWith fadeOut()
                    } else if (targetState == LyraPlayerSurfaceMode.DECK) {
                        (slideInHorizontally { -it / 4 } + fadeIn()) togetherWith
                            (slideOutHorizontally { it / 4 } + fadeOut())
                    } else {
                        (slideInHorizontally { it / 4 } + fadeIn()) togetherWith
                            (slideOutHorizontally { -it / 4 } + fadeOut())
                    }
                },
                label = "lyraPlayerSurfaceMode",
            ) { mode ->
                when (mode) {
                    LyraPlayerSurfaceMode.DECK -> {
                        LyraDeckPane(
                            song = currentSong,
                            sourceTitle = sourceTitle,
                            positionFlow = playbackFacade.playbackPositionMs,
                            totalDurationMs = stableState.totalDuration,
                            isPlaying = stableState.isPlaying,
                            isBuffering = stableState.isBuffering || uiState.preparingSongId == currentSong.id,
                            isShuffleEnabled = stableState.isShuffleEnabled,
                            repeatMode = stableState.repeatMode,
                            isFavorite = isFavorite,
                            isRemoteCastActive = isRemoteCastActive,
                            activeTimerDisplay = activeTimerDisplay,
                            canvasArtworks = canvasArtworks,
                            isLyricsTabActive = false,
                            isQueueTabActive = false,
                            isJamActive = isJamActive,
                            jamCanControlPlayback = !isJamActive || jamIsHost,
                            jamCanSkip = !isJamActive || jamCanSkip,
                            showMenuButton = showPlayerMenuButton,
                            onCollapse = onCollapse,
                            onDownloadClick = { playbackFacade.toggleDownloadSong(currentSong) },
                            onMoreClick = { showDeckOverflowSheet = true },
                            onTimerClick = { showSleepTimerSheet = true },
                            onArtistClick = onArtistClick,
                            onTitleClick = { showDeckOverflowSheet = true },
                            onToggleFavorite = playbackFacade::toggleFavorite,
                            onSeek = playbackFacade::seekTo,
                            onPlayPause = playbackFacade::playPause,
                            onPrevious = playbackFacade::previousTrack,
                            onNext = playbackFacade::nextTrack,
                            onToggleShuffle = playbackFacade::toggleShuffle,
                            onCycleRepeat = playbackFacade::cycleRepeatMode,
                            onOpenLyrics = { surfaceMode = LyraPlayerSurfaceMode.LYRICS },
                            onOpenQueue = { surfaceMode = LyraPlayerSurfaceMode.QUEUE },
                            onOpenEqualizer = {
                                onCollapse()
                                onNavigateToEqualizer()
                            },
                            onOpenJam = {
                                onCollapse()
                                onNavigateToJam()
                            },
                            onOpenCast = { showCastSheet = true },
                            onOpenLostSignal = openLostSignal,
                            onOpenRhythmProtocol = openRhythmProtocol,
                        )
                    }

                    LyraPlayerSurfaceMode.LYRICS -> {
                        LyraLyricsPane(
                            song = currentSong,
                            playbackFacade = playbackFacade,
                            onBack = { surfaceMode = LyraPlayerSurfaceMode.DECK },
                            showBackHeader = true,
                        )
                    }

                    LyraPlayerSurfaceMode.QUEUE -> {
                        LyraQueuePane(
                            playbackFacade = playbackFacade,
                            onBack = { surfaceMode = LyraPlayerSurfaceMode.DECK },
                            onAddSongs = {
                                onCollapse()
                                onNavigateToSearch()
                            },
                            onOpenSongOptions = onOpenSongOptions,
                            onOpenSleepTimer = { showSleepTimerSheet = true },
                            showBackHeader = true,
                        )
                    }
                }
            }
        }
    }

    if (showDeckOverflowSheet) {
        LyraDeckOverflowSheet(
            song = currentSong,
            playbackSpeed = playbackSpeed,
            activeTimerDisplay = activeTimerDisplay,
            audioMetaText = fullSlice.audioMetaText,
            onDismiss = { showDeckOverflowSheet = false },
            onSelectSpeed = playbackFacade::setPlaybackSpeed,
            onOpenSleepTimer = { showSleepTimerSheet = true },
            onOpenAudioPipeline = { showPipelineSheet = true },
            onOpenSongOptions = { onOpenSongOptions(currentSong) },
            onGoToAlbum = {
                onCollapse()
                playbackFacade.openAlbumOf(currentSong)
            },
            onGoToArtist = onArtistClick,
            onOpenEqualizer = {
                onCollapse()
                onNavigateToEqualizer()
            },
            onOpenJam = {
                onCollapse()
                onNavigateToJam()
            },
            onChooseDownloadFolder = playbackFacade::requestDownloadFolderSelection,
        )
    }

    if (showSleepTimerSheet) {
        LyraSleepTimerSheet(
            activeTimerMinutes = activeTimerMinutes,
            activeTimerDisplay = activeTimerDisplay,
            isEndOfTrackActive = isEndOfTrackActive,
            activePlayCount = playCount,
            onSelectMinutes = playbackFacade::setSleepTimer,
            onToggleEndOfTrack = playbackFacade::setEndOfTrackTimer,
            onPlayCounted = playbackFacade::playCounted,
            onCancelTimer = playbackFacade::cancelSleepTimer,
            onDismiss = { showSleepTimerSheet = false },
        )
    }

    if (showCastSheet) {
        LyraCastSheet(
            playbackFacade = playbackFacade,
            onOpenAudioPipeline = { showPipelineSheet = true },
            onDismiss = { showCastSheet = false },
        )
    }

    if (showPipelineSheet) {
        LyraAudioPipelineSheet(
            onDismiss = { showPipelineSheet = false },
        )
    }

    if (showArtistPicker) {
        LyraArtistPickerSheet(
            artists = fullSlice.currentSongArtists,
            onSelectArtist = { artist ->
                showArtistPicker = false
                onCollapse()
                playbackFacade.triggerArtistNavigation(artist.id)
            },
            onDismiss = { showArtistPicker = false },
        )
    }

    if (showLostSignal) {
        LostSignalOverlay(
            onDismiss = { showLostSignal = false },
        )
    }

    if (showRhythmProtocol) {
        RhythmProtocolOverlay(
            onDismiss = { showRhythmProtocol = false },
        )
    }
}

@Composable
private fun SideSwitcherPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography

    Box(
        modifier = modifier
            .clip(LyraShapes.Control)
            .background(if (selected) colors.interactiveAccent else androidx.compose.ui.graphics.Color.Transparent)
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = typography.actionLabel.copy(
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            ),
            color = if (selected) colors.onInteractiveAccent else colors.secondaryText,
        )
    }
}
