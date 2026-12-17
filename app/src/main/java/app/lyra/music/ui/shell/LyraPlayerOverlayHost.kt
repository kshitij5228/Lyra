package app.lyra.music.ui.shell

import android.widget.Toast
import androidx.annotation.OptIn
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.snap
import androidx.compose.foundation.MutatorMutex
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.util.lerp
import androidx.compose.ui.zIndex
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.common.util.UnstableApi
import androidx.navigation.NavHostController
import androidx.navigation.compose.currentBackStackEntryAsState
import app.lyra.music.R
import app.lyra.music.data.model.Song
import app.lyra.music.ui.components.ANIMATION_DURATION_MS
import app.lyra.music.ui.components.SongOptionsHost
import app.lyra.music.ui.components.scoped.PlayerAlbumNavigationEffect
import app.lyra.music.ui.components.scoped.PlayerArtistNavigationEffect
import app.lyra.music.ui.components.scoped.PlayerSheetPredictiveBackHandler
import app.lyra.music.ui.components.scoped.SheetMotionController
import app.lyra.music.ui.navigation.Screen
import app.lyra.music.ui.navigation.navigateToTopLevelSafely
import app.lyra.music.ui.state.LyraModelAccountAndSettingsFacade
import app.lyra.music.ui.state.LyraModelLibraryFacade
import app.lyra.music.ui.state.PlayerViewModelPlaybackFacade
import app.lyra.music.ui.utils.rememberReducedMotion
import app.lyra.music.ui.viewmodel.PlayerSheetState
import app.lyra.music.ui.viewmodel.PlayerViewModel
import app.lyra.music.ui.player.LyraPlayerOverlay
import app.lyra.music.ui.theme.LyraMotion
import app.lyra.music.ui.theme.LyraPlayerCompatTheme
import app.lyra.music.ui.theme.LyraTheme
import app.lyra.music.ui.theme.LyraWindowClass
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Coordinates the docked [LyraMiniPlayerDock] and full-viewport LYRA [LyraPlayerOverlay]
 * across all three solid themes without frosted glass framebuffers or Material overlay overrides.
 */
@OptIn(UnstableApi::class)
@Composable
fun LyraPlayerOverlayHost(
    playerViewModel: PlayerViewModel,
    playbackFacade: PlayerViewModelPlaybackFacade,
    libraryFacade: LyraModelLibraryFacade,
    accountFacade: LyraModelAccountAndSettingsFacade,
    navController: NavHostController,
    dockBottomOffset: Dp,
    windowClass: LyraWindowClass,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val latestContext by rememberUpdatedState(context)
    LaunchedEffect(playerViewModel, lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            playerViewModel.toastEvents.collect { msg ->
                Toast.makeText(latestContext, msg, Toast.LENGTH_SHORT).show()
            }
        }
    }

    val stableState by playerViewModel.stablePlayerState.collectAsStateWithLifecycle()
    val currentSong = stableState.currentSong
    val sheetState by playerViewModel.sheetState.collectAsStateWithLifecycle()
    val settings by playerViewModel.settings.collectAsStateWithLifecycle()
    val isRemoteCastActive by playbackFacade.isRemotePlaybackActive.collectAsStateWithLifecycle()
    val isCastConnecting by playbackFacade.isCastConnecting.collectAsStateWithLifecycle()
    val jamState by playbackFacade.jamUiState.collectAsStateWithLifecycle()
    val jamActiveRoom = jamState.room?.takeIf {
        jamState.session != null && !jamState.isClosed && it.lifecycle.status == "active"
    }
    val jamIsHost = jamActiveRoom != null && jamState.session?.participantId == jamActiveRoom.hostId
    val jamCanSkip = jamActiveRoom != null && jamIsHost
    val predictiveBackProgress by playerViewModel.predictiveBackCollapseFraction.collectAsStateWithLifecycle()
    val currentBackStackEntry by navController.currentBackStackEntryAsState()
    val uiSlice by remember {
        playerViewModel.playerUiState
            .map { it.currentQueueSourceName to it.preparingSongId }
            .distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = "" to null)
    val currentQueueSourceName = uiSlice.first
    val preparingSongId = uiSlice.second
    val isPreparingPlayback = preparingSongId != null && preparingSongId == currentSong?.id

    val spacing = LyraTheme.spacing
    val reducedMotion = rememberReducedMotion()
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()

    val imeVisible = WindowInsets.ime.getBottom(density) > 0
    val hasActiveSong = currentSong != null

    val dockTotalHeightPx = remember(density, spacing.dockHeight) {
        with(density) { (spacing.dockHeight + 2.dp).toPx() }
    }
    val dockBottomOffsetPx = remember(density, dockBottomOffset) {
        with(density) { dockBottomOffset.toPx() }
    }

    var selectedSongForInfo by remember { mutableStateOf<Song?>(null) }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val containerHeight = maxHeight
        val screenHeightPx = remember(containerHeight, density) {
            with(density) { containerHeight.toPx() }
        }
        val collapsedTargetY = remember(screenHeightPx, dockTotalHeightPx, dockBottomOffsetPx, hasActiveSong) {
            if (!hasActiveSong) screenHeightPx
            else (screenHeightPx - dockTotalHeightPx - dockBottomOffsetPx).coerceAtLeast(0f)
        }

        val expansionFraction = playerViewModel.playerContentExpansionFraction
        val animationSpec = remember(reducedMotion) {
            if (reducedMotion) snap() else LyraMotion.dockSpec<Float>()
        }
        val mutex = remember { MutatorMutex() }
        val sheetTranslationY = remember {
            Animatable(if (sheetState == PlayerSheetState.COLLAPSED) collapsedTargetY else 0f)
        }
        val controller = remember(sheetTranslationY, expansionFraction, mutex, animationSpec) {
            SheetMotionController(
                translationY = sheetTranslationY,
                expansionFraction = expansionFraction,
                mutex = mutex,
                defaultAnimationSpec = animationSpec,
                expandedY = 0f,
            )
        }

        PlayerArtistNavigationEffect(
            navController = navController,
            sheetCollapsedTargetY = collapsedTargetY,
            sheetMotionController = controller,
            playerViewModel = playerViewModel,
        )
        PlayerAlbumNavigationEffect(
            navController = navController,
            sheetCollapsedTargetY = collapsedTargetY,
            sheetMotionController = controller,
            playerViewModel = playerViewModel,
        )

        val playerExpandedVisible by remember(hasActiveSong, expansionFraction) {
            derivedStateOf { hasActiveSong && expansionFraction.value > 0.005f }
        }

        DisposableEffect(playerExpandedVisible) {
            playerViewModel.setSliderUiMounted(playerExpandedVisible)
            onDispose { playerViewModel.setSliderUiMounted(false) }
        }

        suspend fun animateSheet(targetExpanded: Boolean, initialVelocity: Float = 0f) {
            controller.animateTo(
                targetExpanded = targetExpanded,
                canExpand = hasActiveSong,
                collapsedY = collapsedTargetY,
                animationSpec = animationSpec,
                initialVelocity = initialVelocity,
            )
        }

        val targetExpanded by rememberUpdatedState(hasActiveSong && sheetState == PlayerSheetState.EXPANDED)
        LaunchedEffect(collapsedTargetY, controller) {
            if (controller.isAnimating) {
                scope.launch { animateSheet(targetExpanded) }
            } else {
                controller.syncToExpansion(collapsedTargetY)
            }
        }
        LaunchedEffect(hasActiveSong, sheetState, reducedMotion) {
            animateSheet(hasActiveSong && sheetState == PlayerSheetState.EXPANDED)
        }

        val canHandlePlayerBack by remember(hasActiveSong, sheetState, selectedSongForInfo) {
            derivedStateOf { hasActiveSong && sheetState == PlayerSheetState.EXPANDED && selectedSongForInfo == null }
        }
        PlayerSheetPredictiveBackHandler(
            enabled = canHandlePlayerBack,
            playerViewModel = playerViewModel,
            sheetCollapsedTargetY = collapsedTargetY,
            sheetExpandedTargetY = 0f,
            sheetMotionController = controller,
            animationDurationMs = ANIMATION_DURATION_MS,
            onSwipeEdgeChanged = { playerViewModel.updatePredictiveBackSwipeEdge(it) },
            registrationKey = currentBackStackEntry?.id,
        )

        // Collapsed Docked Mini Player
        val showDockedMini by remember(hasActiveSong, imeVisible, expansionFraction) {
            derivedStateOf { hasActiveSong && !imeVisible && expansionFraction.value < 0.9f }
        }
        if (currentSong != null && showDockedMini) {
            val maxDockWidth = if (windowClass == LyraWindowClass.COMPACT) Dp.Unspecified else 720.dp
            var dragDeltaSum by remember { mutableFloatStateOf(0f) }
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = dockBottomOffset)
                    .fillMaxWidth()
                    .graphicsLayer {
                        alpha = (1f - expansionFraction.value / 0.25f).coerceIn(0f, 1f)
                    },
                contentAlignment = Alignment.Center,
            ) {
                LyraMiniPlayerDock(
                    song = currentSong,
                    isPlaying = stableState.isPlaying,
                    isBuffering = stableState.isBuffering,
                    isCastConnecting = isCastConnecting && isRemoteCastActive,
                    isPreparingPlayback = isPreparingPlayback,
                    swipeMode = settings.miniPlayerSwipe,
                    positionFlow = playerViewModel.currentPlaybackPosition,
                    durationProvider = { stableState.totalDuration },
                    actions = playbackFacade,
                    onExpand = { playbackFacade.expandPlayer() },
                    onVerticalDragStart = { dragDeltaSum = 0f },
                    onVerticalDrag = { dy ->
                        dragDeltaSum += dy
                        if (dragDeltaSum < 0f && collapsedTargetY > 0f) {
                            val progress = (-dragDeltaSum / collapsedTargetY).coerceIn(0f, 1f)
                            scope.launch {
                                expansionFraction.snapTo(progress)
                                sheetTranslationY.snapTo((collapsedTargetY + dragDeltaSum).coerceAtLeast(0f))
                            }
                        }
                    },
                    onVerticalDragEnd = {
                        scope.launch {
                            val expand = expansionFraction.value >= 0.18f || dragDeltaSum < -110f
                            if (expand) playbackFacade.expandPlayer() else playbackFacade.collapsePlayer()
                            animateSheet(expand)
                        }
                    },
                    jamRoomCode = jamActiveRoom?.roomCode,
                    jamIsHost = jamActiveRoom == null || jamIsHost,
                    jamCanSkip = jamActiveRoom == null || jamCanSkip,
                    onOpenJam = {
                        navController.navigateToTopLevelSafely(Screen.Jam.route)
                    },
                    modifier = if (maxDockWidth != Dp.Unspecified) {
                        Modifier.widthIn(max = maxDockWidth)
                    } else {
                        Modifier
                    },
                )
            }
        }

        // Expanded LYRA Player Experience (Deck + Lyrics + Queue)
        if (currentSong != null && playerExpandedVisible) {
            val playerDesc = stringResource(R.string.lyra_player_description, currentSong.title)
            val cornerDp = lerp(24.dp, 0.dp, (expansionFraction.value - 0.85f).coerceIn(0f, 0.15f) / 0.15f)
            val predictiveScale = lerp(1f, 0.94f, predictiveBackProgress)

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .zIndex(if (expansionFraction.value > 0.01f) 5f else -1f)
                    .offset {
                        if (expansionFraction.value <= 0.005f) IntOffset(0, (screenHeightPx * 2).roundToInt())
                        else IntOffset(0, sheetTranslationY.value.roundToInt())
                    }
                    .graphicsLayer {
                        scaleX = predictiveScale
                        scaleY = predictiveScale
                        alpha = (expansionFraction.value * 4f).coerceIn(0f, 1f)
                        if (cornerDp > 0.dp) {
                            clip = true
                            shape = RoundedCornerShape(topStart = cornerDp, topEnd = cornerDp)
                        }
                    }
                    .semantics { contentDescription = playerDesc },
            ) {
                LyraPlayerOverlay(
                    playbackFacade = playbackFacade,
                    windowClass = windowClass,
                    onCollapse = {
                        playbackFacade.collapsePlayer()
                        scope.launch { animateSheet(false) }
                    },
                    onNavigateToEqualizer = {
                        playbackFacade.collapsePlayer()
                        scope.launch { animateSheet(false) }
                        navController.navigate(Screen.Equalizer.route)
                    },
                    onNavigateToJam = {
                        playbackFacade.collapsePlayer()
                        scope.launch { animateSheet(false) }
                        navController.navigateToTopLevelSafely(Screen.Jam.route)
                    },
                    onNavigateToSearch = {
                        playbackFacade.collapsePlayer()
                        scope.launch { animateSheet(false) }
                        navController.navigate(Screen.Search.route)
                    },
                    onOpenSongOptions = { song -> selectedSongForInfo = song },
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }

        if (selectedSongForInfo != null) {
            val queue by playerViewModel.queueFlow.collectAsStateWithLifecycle()
            LyraPlayerCompatTheme(themePreset = LyraTheme.preset) {
                SongOptionsHost(
                    playbackFacade = playbackFacade,
                    libraryFacade = libraryFacade,
                    accountFacade = accountFacade,
                    navController = navController,
                    selected = selectedSongForInfo,
                    context = queue,
                    queueName = currentQueueSourceName,
                    onDismiss = { selectedSongForInfo = null },
                )
            }
        }
    }
}
