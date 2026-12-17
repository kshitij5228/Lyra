package app.lyra.music.ui.navigation

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.navArgument
import app.lyra.music.data.Music
import app.lyra.music.data.model.Song
import app.lyra.music.ui.components.ImportPlaylistDialog
import app.lyra.music.ui.components.MusicOptionsHost
import app.lyra.music.ui.components.SongOptionsHost
import app.lyra.music.ui.components.SpotifyPlaylistEditor
import app.lyra.music.ui.screens.detail.AlbumDetailScreen
import app.lyra.music.ui.screens.detail.ArtistDetailScreen
import app.lyra.music.ui.screens.detail.ConvertScreen
import app.lyra.music.ui.screens.detail.GoogleSignInScreen
import app.lyra.music.ui.screens.detail.HistoryScreen
import app.lyra.music.ui.screens.detail.PlaylistDetailScreen
import app.lyra.music.ui.screens.detail.PodcastDetailScreen
import app.lyra.music.ui.screens.settings.SettingsCategoryScreen
import app.lyra.music.ui.screens.settings.SettingsScreen
import app.lyra.music.ui.state.LyraStudioFacades
import app.lyra.music.ui.state.rememberLyraStudioFacades
import app.lyra.music.ui.utils.rememberReducedMotion
import app.lyra.music.ui.screens.primary.LyraDiscoverScreen
import app.lyra.music.ui.screens.equalizer.LyraEqualizerScreen
import app.lyra.music.ui.screens.primary.LyraJamScreen
import app.lyra.music.ui.screens.primary.LyraListenScreen
import app.lyra.music.ui.screens.primary.LyraPrimaryHostActions
import app.lyra.music.ui.screens.primary.LyraSearchScreen
import app.lyra.music.ui.screens.primary.LyraShelfScreen
import java.net.URLDecoder

private data class PendingTrackOptions(
    val song: Song,
    val context: List<Song>,
    val queueName: String,
    val onRemoveFromDial: (() -> Unit)?,
)

private data class PendingMusicOptions(
    val item: Music,
    val onRemoveFromDial: (() -> Unit)?,
)

/**
 * Primary LYRA navigation graph mapping the 4 studio destinations (`Listen`, `Discover`,
 * `Search`, `Shelf`) and preserving all detail, utility, equalizer, and WebView auth routes.
 */
@Composable
fun LyraNavigationGraph(
    facades: LyraStudioFacades,
    navController: NavHostController,
    contentPadding: PaddingValues,
    onSearchActiveChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val startDestination = remember {
        LyraTab.startRouteForPreference(facades.accountAndSettings.settings.value.defaultTab)
    }
    val reducedMotion = rememberReducedMotion()
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val transitions = remember(reducedMotion, density, layoutDirection) {
        LyraNavTransitions(
            reducedMotion = reducedMotion,
            forwardSign = if (layoutDirection == LayoutDirection.Ltr) 1 else -1,
            tabLiftPx = with(density) { 12.dp.roundToPx() },
            detailShiftPx = with(density) { 40.dp.roundToPx() },
        )
    }

    var trackOptions by remember { mutableStateOf<PendingTrackOptions?>(null) }
    var musicOptions by remember { mutableStateOf<PendingMusicOptions?>(null) }
    var playlistCreateCallback by remember { mutableStateOf<((Music?) -> Unit)?>(null) }
    var playlistImportCallback by remember { mutableStateOf<((Music) -> Unit)?>(null) }

    val hostActions = remember(navController, facades) {
        LyraPrimaryHostActions(
            openMusic = { item -> navController.openMusic(facades.playback, item) },
            openRoute = { route -> navController.navigateSafely(route) },
            openTab = { route -> navController.navigateToTopLevelSafely(route) },
            openPodcastShow = { browseId ->
                navController.navigateSafely(Screen.PodcastDetail.createRoute(browseId))
            },
            showTrackOptions = { song, context, queueName, onRemoveFromDial ->
                trackOptions = PendingTrackOptions(song, context, queueName, onRemoveFromDial)
            },
            showMusicOptions = { item, onRemoveFromDial ->
                musicOptions = PendingMusicOptions(item, onRemoveFromDial)
            },
            openCreatePlaylist = { onCreated -> playlistCreateCallback = onCreated },
            openImportPlaylist = { onImported -> playlistImportCallback = onImported },
        )
    }

    NavHost(
        navController = navController,
        startDestination = startDestination,
        modifier = modifier,
        enterTransition = { transitions.enter(initialState.destination.route, targetState.destination.route) },
        exitTransition = { transitions.exit(initialState.destination.route, targetState.destination.route) },
        popEnterTransition = { transitions.enter(initialState.destination.route, targetState.destination.route, isPop = true) },
        popExitTransition = { transitions.exit(initialState.destination.route, targetState.destination.route, isPop = true) },
    ) {
        composable(LyraTab.LISTEN.route) {
            LyraListenScreen(
                facades = facades,
                hostActions = hostActions,
                contentPadding = contentPadding,
            )
        }
        composable(LyraTab.DISCOVER.route) {
            LyraDiscoverScreen(
                facades = facades,
                hostActions = hostActions,
                contentPadding = contentPadding,
                initialMode = DiscoverMode.CATALOG,
            )
        }
        composable(Screen.Podcasts.route) {
            LyraDiscoverScreen(
                facades = facades,
                hostActions = hostActions,
                contentPadding = contentPadding,
                initialMode = DiscoverMode.PODCASTS,
            )
        }
        composable(LyraTab.SEARCH.route) {
            LyraSearchScreen(
                facades = facades,
                hostActions = hostActions,
                contentPadding = contentPadding,
                onSearchActiveChange = onSearchActiveChange,
            )
        }
        composable(LyraTab.SHELF.route) {
            LyraShelfScreen(
                facades = facades,
                hostActions = hostActions,
                contentPadding = contentPadding,
            )
        }
        composable(Screen.Settings.route) {
            SettingsScreen(facades.accountAndSettings, navController)
        }
        composable(Screen.History.route) {
            HistoryScreen(facades.library, facades.playback, facades.accountAndSettings, navController)
        }
        composable(Screen.GoogleSignIn.route) {
            GoogleSignInScreen(facades.accountAndSettings, facades.playback, navController)
        }
        composable(
            route = Screen.Convert.route,
            arguments = listOf(
                navArgument("playlistId") { type = NavType.StringType },
                navArgument("target") { type = NavType.StringType },
            ),
        ) { entry ->
            val playlistId = URLDecoder.decode(entry.arguments?.getString("playlistId").orEmpty(), "UTF-8")
            val target = entry.arguments?.getString("target").orEmpty()
            ConvertScreen(facades.library, facades.discovery, facades.playback, navController, playlistId, target)
        }
        composable(Screen.Equalizer.route) {
            val equalizerFacade = remember(facades) { facades.equalizerFactory() }
            DisposableEffect(equalizerFacade) {
                onDispose { equalizerFacade.release() }
            }
            LyraEqualizerScreen(
                navController = navController,
                equalizerFacade = equalizerFacade,
                contentPadding = contentPadding,
            )
        }
        composable(Screen.Jam.route) {
            val jamFacade = remember(facades) { facades.jamFactory() }
            LyraJamScreen(
                navController = navController,
                jamFacade = jamFacade,
                playbackFacade = facades.playback,
                contentPadding = contentPadding,
            )
        }
        composable(
            route = Screen.PodcastDetail.route,
            arguments = listOf(navArgument("browseId") { type = NavType.StringType }),
        ) { entry ->
            val browseId = URLDecoder.decode(entry.arguments?.getString("browseId").orEmpty(), "UTF-8")
            PodcastDetailScreen(
                discoveryFacade = facades.discovery,
                libraryFacade = facades.library,
                playbackFacade = facades.playback,
                accountFacade = facades.accountAndSettings,
                navController = navController,
                browseId = browseId,
            )
        }
        composable(
            route = Screen.SettingsCategory.route,
            arguments = listOf(navArgument("categoryId") { type = NavType.StringType }),
        ) { entry ->
            val categoryId = entry.arguments?.getString("categoryId").orEmpty()
            SettingsCategoryScreen(facades.accountAndSettings, facades.library, navController, categoryId)
        }
        composable(
            route = Screen.PlaylistDetail.route,
            arguments = listOf(navArgument("playlistId") { type = NavType.StringType }),
        ) { entry ->
            val playlistId = URLDecoder.decode(entry.arguments?.getString("playlistId").orEmpty(), "UTF-8")
            PlaylistDetailScreen(
                libraryFacade = facades.library,
                discoveryFacade = facades.discovery,
                playbackFacade = facades.playback,
                accountFacade = facades.accountAndSettings,
                navController = navController,
                playlistId = playlistId,
            )
        }
        composable(
            route = Screen.AlbumDetail.route,
            arguments = listOf(navArgument("albumId") { type = NavType.LongType }),
        ) { entry ->
            val albumId = entry.arguments?.getLong("albumId") ?: -1L
            AlbumDetailScreen(
                libraryFacade = facades.library,
                playbackFacade = facades.playback,
                accountFacade = facades.accountAndSettings,
                navController = navController,
                albumId = albumId,
            )
        }
        composable(
            route = Screen.ArtistDetail.route,
            arguments = listOf(navArgument("artistId") { type = NavType.LongType }),
        ) { entry ->
            val artistId = entry.arguments?.getLong("artistId") ?: -1L
            ArtistDetailScreen(
                libraryFacade = facades.library,
                playbackFacade = facades.playback,
                accountFacade = facades.accountAndSettings,
                navController = navController,
                artistId = artistId,
            )
        }
    }

    trackOptions?.let { pending ->
        SongOptionsHost(
            playbackFacade = facades.playback,
            libraryFacade = facades.library,
            accountFacade = facades.accountAndSettings,
            navController = navController,
            selected = pending.song,
            context = pending.context,
            queueName = pending.queueName,
            onRemoveFromDial = pending.onRemoveFromDial,
        ) {
            trackOptions = null
        }
    }
    musicOptions?.let { pending ->
        MusicOptionsHost(
            playbackFacade = facades.playback,
            libraryFacade = facades.library,
            accountFacade = facades.accountAndSettings,
            navController = navController,
            selected = pending.item,
            onRemoveFromDial = pending.onRemoveFromDial,
        ) {
            musicOptions = null
        }
    }
    playlistImportCallback?.let { onImported ->
        ImportPlaylistDialog(
            library = facades.library,
            onDismiss = { playlistImportCallback = null },
            onImported = { imported ->
                playlistImportCallback = null
                onImported(imported)
            },
        )
    }
    playlistCreateCallback?.let { onCreated ->
        SpotifyPlaylistEditor(
            libraryFacade = facades.library,
            accountFacade = facades.accountAndSettings,
            onDismiss = { playlistCreateCallback = null },
            onSaved = { created ->
                playlistCreateCallback = null
                onCreated(created)
            },
        )
    }
}
