package app.lyra.music.ui.shell

import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import app.lyra.music.LyraModel
import app.lyra.music.R
import app.lyra.music.data.Onboarding
import app.lyra.music.ui.components.LyraDialog
import app.lyra.music.ui.components.MiniPlayerBottomSpacer
import app.lyra.music.ui.components.onboarding.OnboardingHost
import app.lyra.music.ui.navigation.Screen
import app.lyra.music.ui.navigation.navigateToTopLevelSafely
import app.lyra.music.ui.navigation.openMusic
import app.lyra.music.ui.screens.detail.AccountScreen
import app.lyra.music.ui.state.LyraModelAccountAndSettingsFacade
import app.lyra.music.ui.state.rememberLyraStudioFacades
import app.lyra.music.ui.utils.AppHapticsConfig
import app.lyra.music.ui.utils.LocalAppHapticsConfig
import app.lyra.music.ui.utils.NoOpHapticFeedback
import app.lyra.music.ui.utils.createAppHapticFeedback
import app.lyra.music.ui.components.LyraSnackbarBar
import app.lyra.music.ui.theme.LyraIcons
import app.lyra.music.ui.navigation.LyraNavigationGraph
import app.lyra.music.ui.navigation.LyraTab
import app.lyra.music.ui.secrets.MidnightWelcomeOverlay
import app.lyra.music.ui.secrets.NightSkyAtmosphere
import app.lyra.music.ui.theme.LyraMotion
import app.lyra.music.ui.theme.LyraShapes
import app.lyra.music.ui.theme.LyraTheme
import app.lyra.music.ui.theme.LyraWindowClass
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class DismissUndoBannerSlice(
    val isVisible: Boolean = false,
    val message: String = "",
)

/**
 * Primary LYRA Studio application shell replacing LYRA's floating glass bars and ambient blobs.
 *
 * Features:
 * - Adaptive chrome: docked 4-tab [LyraBottomNavBar] on Compact widths (`< 600dp`), or start-edge
 *   [LyraNavRail] on Medium/Expanded tablets and foldables (`>= 600dp`).
 * - Solid matte Editorial surfaces anchored on `#F7F7F5` (Light) and `#151515` (Dark).
 * - Fused [LyraMiniPlayerDock] + smooth [LyraPlayerOverlayHost] above bottom navigation chrome.
 * - Full preservation of sign-in entry, shared Spotify links, background warmup, haptics, and
 *   undo snackbars.
 */
@Composable
fun LyraAppShell(
    model: LyraModel,
    animateLaunchVeil: Boolean,
    showMidnightWelcome: Boolean = false,
    onContinueMidnight: () -> Unit = {},
    onDismissMidnightWelcome: () -> Unit = {},
    pendingSharedLink: String? = null,
    onSharedLinkHandled: () -> Unit = {},
) {
    val preLoginAccountFacade = remember(model) {
        app.lyra.music.ui.state.LyraModelAccountAndSettingsFacade(model)
    }
    val discovery by preLoginAccountFacade.discovery.collectAsStateWithLifecycle()
    val account by preLoginAccountFacade.accountUi.collectAsStateWithLifecycle()
    val guest by preLoginAccountFacade.guestMode.collectAsStateWithLifecycle()
    val online by preLoginAccountFacade.online.collectAsStateWithLifecycle()

    val colors = LyraTheme.colors
    val spacing = LyraTheme.spacing
    val windowClass = LyraTheme.windowClass

    // Keep a single continuous launch screen above login restoration without unmounting/remounting.
    if (!discovery.spotifyEnabled && !guest) {
        Box(Modifier.fillMaxSize().background(colors.canvas)) {
            if (!account.restoring) {
                val preLoginAccountFacade = remember(model) { LyraModelAccountAndSettingsFacade(model) }
                AccountScreen(preLoginAccountFacade, account)
            }
            if (showMidnightWelcome) {
                MidnightWelcomeOverlay(
                    onContinue = onContinueMidnight,
                    onDismissWithoutMidnight = onDismissMidnightWelcome,
                )
            } else {
                LyraLaunchOverlay(
                    animateOnStart = animateLaunchVeil || account.restoring,
                    holdStatic = account.restoring,
                )
            }
        }
        return
    }

    var returnedFromBackground by remember { mutableStateOf(false) }
    var appInForeground by remember { mutableStateOf(true) }
    val facades = rememberLyraStudioFacades(model)
    val playerViewModel = model.ui
    val settingsFacade = facades.accountAndSettings
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) {
        appInForeground = false
        returnedFromBackground = true
        settingsFacade.cancelNavigationWarmup()
        settingsFacade.syncAutoBackupInBackground()
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        appInForeground = true
        if (returnedFromBackground) settingsFacade.refreshLibrary()
        returnedFromBackground = false
    }

    val settings by settingsFacade.settings.collectAsStateWithLifecycle()
    val navController = rememberNavController()
    val snackbarHostState = remember { SnackbarHostState() }
    val message by settingsFacade.message.collectAsStateWithLifecycle()
    val linkUnavailableText = stringResource(R.string.spotify_link_unavailable)

    LaunchedEffect(message) {
        message?.let {
            snackbarHostState.showSnackbar(it)
            settingsFacade.consumeMessage()
        }
    }

    LaunchedEffect(pendingSharedLink) {
        val link = pendingSharedLink ?: return@LaunchedEffect
        try {
            val item = facades.library.resolveSharedLink(link)
            if (item == null) settingsFacade.showMessage(linkUnavailableText)
            else navController.openMusic(facades.playback, item)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            settingsFacade.showMessage(linkUnavailableText)
        } finally {
            onSharedLinkHandled()
        }
    }

    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStackEntry?.destination?.route
    val currentTab = remember(currentRoute) { LyraTab.forRoute(currentRoute) }
    var isSearchFocused by remember { mutableStateOf(false) }

    LaunchedEffect(settingsFacade, online, appInForeground, currentRoute) {
        settingsFacade.cancelNavigationWarmup()
        if (online && appInForeground) {
            val onDiscover = currentTab == LyraTab.DISCOVER
            settingsFacade.scheduleNavigationWarmup(
                includeLastArtist = !onDiscover,
                includeExploreArtwork = !onDiscover,
            )
        }
    }

    val hapticsEnabled = settings.hapticsEnabled
    val rootView = LocalView.current
    val scopedHaptics = remember(rootView, hapticsEnabled) {
        createAppHapticFeedback(rootView, hapticsEnabled)
    }
    LaunchedEffect(hapticsEnabled, rootView) {
        rootView.isHapticFeedbackEnabled = hapticsEnabled
        rootView.rootView?.isHapticFeedbackEnabled = hapticsEnabled
    }

    val showNavigationChrome = LyraTab.shouldShowNavigationChrome(currentRoute, isSearchFocused)
    val hasActiveSong by playerViewModel.derivedHasSong.collectAsStateWithLifecycle()
    val jamState by facades.playback.jamUiState.collectAsStateWithLifecycle()
    val jamActiveRoom = jamState.room?.takeIf {
        jamState.session != null && !jamState.isClosed && it.lifecycle.status == "active"
    }
    val showFloatingJamReturnBar = jamActiveRoom != null && !hasActiveSong && currentRoute != Screen.Jam.route && !isSearchFocused
    val isCompact = windowClass == LyraWindowClass.COMPACT
    val navBarInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    // Height reserved below the page content so scroll lists never sit trapped behind Dock/BottomNav.
    val bottomBarOccupiedHeight = if (isCompact && showNavigationChrome) {
        spacing.bottomNavHeight + navBarInset
    } else {
        navBarInset
    }
    val dockReservedHeight = when {
        hasActiveSong -> spacing.dockHeight + 2.dp
        showFloatingJamReturnBar -> 48.dp
        else -> 0.dp
    }
    val contentBottomPadding = bottomBarOccupiedHeight + dockReservedHeight

    val dismissUndoSlice by remember {
        playerViewModel.playerUiState
            .map { DismissUndoBannerSlice(isVisible = it.showDismissUndoBar) }
            .distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = DismissUndoBannerSlice())

    CompositionLocalProvider(
        LocalAppHapticsConfig provides remember(hapticsEnabled) { AppHapticsConfig(enabled = hapticsEnabled) },
        LocalHapticFeedback provides scopedHaptics,
        app.lyra.music.ui.components.LocalSourceBadges provides false,
    ) {
        val isMidnightActive = LyraTheme.isMidnight
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(colors.canvas),
        ) {
            if (isMidnightActive) {
                NightSkyAtmosphere(
                    isFullIntro = false,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            Row(modifier = Modifier.fillMaxSize()) {
                if (!isCompact && showNavigationChrome) {
                    LyraNavRail(
                        currentTab = currentTab,
                        onSelectTab = { tab ->
                            navController.navigateToTopLevelSafely(tab.route)
                        },
                        windowClass = windowClass,
                    )
                }

                Box(modifier = Modifier.weight(1f).fillMaxSize()) {
                    Scaffold(
                        modifier = Modifier.fillMaxSize(),
                        containerColor = if (isMidnightActive) androidx.compose.ui.graphics.Color.Transparent else colors.canvas,
                        snackbarHost = {
                            SnackbarHost(
                                hostState = snackbarHostState,
                                modifier = Modifier.padding(bottom = contentBottomPadding + 8.dp),
                            ) { data ->
                                LyraSnackbarBar(
                                    message = data.visuals.message,
                                    actionLabel = data.visuals.actionLabel,
                                    onAction = if (data.visuals.actionLabel != null) {
                                        { data.performAction() }
                                    } else {
                                        null
                                    },
                                    modifier = Modifier.padding(horizontal = spacing.pageGutter),
                                )
                            }
                        },
                        bottomBar = {
                            if (isCompact && showNavigationChrome) {
                                LyraBottomNavBar(
                                    currentTab = currentTab,
                                    onSelectTab = { tab ->
                                        navController.navigateToTopLevelSafely(tab.route)
                                    },
                                )
                            }
                        },
                    ) { innerPadding ->
                        val effectiveContentPadding = PaddingValues(
                            top = innerPadding.calculateTopPadding(),
                            bottom = contentBottomPadding,
                        )
                        LyraNavigationGraph(
                            facades = facades,
                            navController = navController,
                            contentPadding = effectiveContentPadding,
                            onSearchActiveChange = { isSearchFocused = it },
                            modifier = Modifier.fillMaxSize(),
                        )
                    }

                    // Docked Mini Player & smooth Full Player expansion host (isolated on compat palette)
                    LyraPlayerOverlayHost(
                        playerViewModel = playerViewModel,
                        playbackFacade = facades.playback,
                        libraryFacade = facades.library,
                        accountFacade = facades.accountAndSettings,
                        navController = navController,
                        dockBottomOffset = bottomBarOccupiedHeight,
                        windowClass = windowClass,
                        modifier = Modifier.fillMaxSize(),
                    )

                    // Empty-queue active Jam return bar (keeps a 1-tap path back to Jam without recreating the room)
                    if (showFloatingJamReturnBar && jamActiveRoom != null) {
                        Surface(
                            onClick = {
                                navController.navigateToTopLevelSafely(Screen.Jam.route)
                            },
                            shape = LyraShapes.Pill,
                            color = colors.surfaceLow,
                            border = BorderStroke(spacing.hairline, colors.hairline),
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(
                                    bottom = bottomBarOccupiedHeight + 8.dp,
                                    start = spacing.pageGutter,
                                    end = spacing.pageGutter,
                                ),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = spacing.space3, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(spacing.space2),
                            ) {
                                Icon(
                                    imageVector = LyraIcons.JamRoomFilled,
                                    contentDescription = null,
                                    tint = colors.interactiveAccent,
                                    modifier = Modifier.size(16.dp),
                                )
                                Text(
                                    text = stringResource(R.string.jam_active_chip, jamActiveRoom.roomCode),
                                    style = LyraTheme.typography.titleCompact,
                                    color = colors.primaryText,
                                )
                                Text(
                                    text = stringResource(
                                        if (jamState.isConnected) R.string.jam_connected else R.string.jam_connecting,
                                    ),
                                    style = LyraTheme.typography.bodySecondary,
                                    color = if (jamState.isConnected) colors.success else colors.secondaryText,
                                )
                                Icon(
                                    imageVector = LyraIcons.ChevronRight,
                                    contentDescription = null,
                                    tint = colors.secondaryText,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                    }

                    // Queue dismiss undo banner cleanly anchored above nav bar
                    androidx.compose.animation.AnimatedVisibility(
                        visible = dismissUndoSlice.isVisible,
                        enter = slideInVertically(LyraMotion.standard()) { it } + fadeIn(LyraMotion.standard()),
                        exit = slideOutVertically(LyraMotion.exitStandard()) { it } + fadeOut(LyraMotion.exitStandard()),
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(
                                bottom = bottomBarOccupiedHeight + MiniPlayerBottomSpacer,
                                start = spacing.pageGutter,
                                end = spacing.pageGutter,
                            ),
                    ) {
                        LyraSnackbarBar(
                            message = stringResource(R.string.playlist_dismissed_message),
                            actionLabel = stringResource(R.string.common_undo),
                            onAction = facades.playback::undoDismissPlaylist,
                            onDismiss = facades.playback::hideDismissUndoBar,
                        )
                    }
                }
            }

            val shellContext = LocalContext.current
            var onboardingPending by remember {
                mutableStateOf(Onboarding.shouldShow(shellContext))
            }
            var suppressedByReplay by remember { mutableStateOf(false) }
            OnboardingHost(
                onSelectTab = { route ->
                    navController.navigateToTopLevelSafely(route)
                },
                onActiveChange = { active ->
                    onboardingPending = active
                },
                onReplayStarted = {
                    suppressedByReplay = true
                },
            )

            HistoryAutoBackupFirstLaunchDialog(
                accountFacade = settingsFacade,
                enabled = !showMidnightWelcome && !onboardingPending && !suppressedByReplay,
            )

            if (showMidnightWelcome) {
                MidnightWelcomeOverlay(
                    onContinue = onContinueMidnight,
                    onDismissWithoutMidnight = onDismissMidnightWelcome,
                )
            } else {
                LyraLaunchOverlay(animateOnStart = animateLaunchVeil)
            }
        }
    }
}

@Composable
private fun HistoryAutoBackupFirstLaunchDialog(
    accountFacade: LyraModelAccountAndSettingsFacade,
    enabled: Boolean,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val savedFolder by accountFacade.historyBackupFolderUri.collectAsStateWithLifecycle()
    val savedMsg = stringResource(R.string.history_auto_backup_saved)
    val restoredMsg = stringResource(R.string.backup_restored)
    val failedMsg = stringResource(R.string.history_auto_backup_failed)
    var showPrompt by remember { mutableStateOf(false) }

    val prefs = remember(context) {
        context.getSharedPreferences("first_launch", Context.MODE_PRIVATE)
    }

    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val persisted = runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                )
            }.isSuccess || runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                )
            }.isSuccess
            if (!persisted) {
                Toast.makeText(context, failedMsg, Toast.LENGTH_SHORT).show()
                return@launch
            }
            val didRestore = runCatching { accountFacade.configureHistoryBackupFolder(uri) }.getOrNull()
            val message = when (didRestore) {
                true -> restoredMsg
                false -> savedMsg
                null -> failedMsg
            }
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        }
    }

    LaunchedEffect(enabled, savedFolder) {
        if (!enabled || savedFolder != null) return@LaunchedEffect
        val alreadyPrompted = withContext(Dispatchers.IO) {
            prefs.getBoolean(KEY_HISTORY_BACKUP_PROMPTED, false)
        }
        if (!alreadyPrompted) {
            delay(500L)
            showPrompt = true
        }
    }

    if (showPrompt) {
        LyraDialog(
            title = stringResource(R.string.history_auto_backup_prompt_title),
            body = stringResource(R.string.history_auto_backup_prompt_body),
            confirmLabel = stringResource(R.string.history_auto_backup_choose),
            dismissLabel = stringResource(R.string.history_auto_backup_prompt_later),
            onConfirm = {
                prefs.edit { putBoolean(KEY_HISTORY_BACKUP_PROMPTED, true) }
                showPrompt = false
                folderPicker.launch(null)
            },
            onDismissRequest = {
                prefs.edit { putBoolean(KEY_HISTORY_BACKUP_PROMPTED, true) }
                showPrompt = false
            },
        )
    }
}

private const val KEY_HISTORY_BACKUP_PROMPTED = "history_backup_prompted"
