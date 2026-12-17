package app.lyra.music.ui.screens.primary

import android.Manifest
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.size.Size
import app.lyra.music.R
import app.lyra.music.data.LocalLibrary
import app.lyra.music.data.Music
import app.lyra.music.data.MusicKind
import app.lyra.music.data.model.SortOption
import app.lyra.music.data.model.toSong
import app.lyra.music.data.source
import app.lyra.music.playback.CollectionProgress
import app.lyra.music.playback.downloadProgressText
import app.lyra.music.ui.state.LyraStudioFacades
import app.lyra.music.ui.state.buildLyraAccountStatus
import app.lyra.music.ui.components.LyraBadge
import app.lyra.music.ui.components.LyraBadgeTone
import app.lyra.music.ui.components.LyraButton
import app.lyra.music.ui.components.LyraButtonSize
import app.lyra.music.ui.components.LyraButtonStyle
import app.lyra.music.ui.components.LyraCard
import app.lyra.music.ui.components.LyraChip
import app.lyra.music.ui.components.LyraCoverBox
import app.lyra.music.ui.components.LyraDivider
import app.lyra.music.ui.components.LyraEmptyState
import app.lyra.music.ui.components.LyraErrorState
import app.lyra.music.ui.components.LyraIconButton
import app.lyra.music.ui.components.LyraMediaRow
import app.lyra.music.ui.components.LyraRowSkeleton
import app.lyra.music.ui.components.LyraSearchField
import app.lyra.music.ui.components.LyraSectionHeader
import app.lyra.music.ui.components.LyraTrackRow
import app.lyra.music.ui.theme.LyraIcons
import app.lyra.music.ui.navigation.LyraTab
import app.lyra.music.ui.theme.LyraShapes
import app.lyra.music.ui.theme.LyraTheme
import app.lyra.music.ui.theme.LyraWindowClass
import app.lyra.music.utils.formatSongCount
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * Primary LYRA **Shelf** personal music vault consolidating LYRA's 6 horizontal library tabs into
 * a fast, flat-virtualized 3-mode architecture (`Collections`, `Tracks`, `Offline & Files`):
 * - Zero nested HorizontalPager jank
 * - Persistent inline filter bar & Studio action row (+ New Playlist, Import CSV/Link, Sort & View, Shuffle)
 * - Complete preservation of Spotify playlists/albums/artists/liked tracks, YTM playlists,
 *   local audio files + runtime permissions, offline downloads + progress, and `requestedLibraryTab`.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun LyraShelfScreen(
    facades: LyraStudioFacades,
    hostActions: LyraPrimaryHostActions,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
) {
    val libraryFacade = facades.library
    val discoveryFacade = facades.discovery
    val playbackFacade = facades.playback
    val accountFacade = facades.accountAndSettings

    val library by libraryFacade.library.collectAsStateWithLifecycle()
    val discoveryState by discoveryFacade.discovery.collectAsStateWithLifecycle()
    val online by accountFacade.online.collectAsStateWithLifecycle()
    val guestMode by accountFacade.guestMode.collectAsStateWithLifecycle()
    val spotifyProfile by accountFacade.spotifyProfile.collectAsStateWithLifecycle()
    val youtubeAccount by accountFacade.youtubeAccount.collectAsStateWithLifecycle()
    val settings by accountFacade.settings.collectAsStateWithLifecycle()

    val localPlaylists by libraryFacade.localPlaylists.collectAsStateWithLifecycle()
    val youTubePlaylists by libraryFacade.youTubePlaylists.collectAsStateWithLifecycle()
    val youTubeLoading by libraryFacade.youTubeLoading.collectAsStateWithLifecycle()
    val localTracks by libraryFacade.localTracks.collectAsStateWithLifecycle()
    val favorites by libraryFacade.favorites.collectAsStateWithLifecycle()
    val downloads by libraryFacade.downloads.collectAsStateWithLifecycle()
    val downloadCollections by libraryFacade.downloadCollections.collectAsStateWithLifecycle()
    val downloadPreparations by libraryFacade.downloadPreparations.collectAsStateWithLifecycle()
    val requestedTab by libraryFacade.requestedLibraryTab.collectAsStateWithLifecycle()

    // Leaf-isolated active playing song ID
    val activeSongIdFlow = remember(playbackFacade) {
        playbackFacade.stableState.map { it.currentSong?.id }.distinctUntilChanged()
    }
    val activeSongId by activeSongIdFlow.collectAsStateWithLifecycle(initialValue = null)

    var mode by rememberSaveable { mutableStateOf(LyraShelfMode.COLLECTIONS) }
    var collectionFilter by rememberSaveable { mutableStateOf(LyraCollectionFilter.ALL) }
    var tracksScope by rememberSaveable(discoveryState.spotifyEnabled) {
        mutableStateOf(if (discoveryState.spotifyEnabled) LyraTracksScope.LIKED else LyraTracksScope.LOCAL)
    }
    var filterQuery by rememberSaveable { mutableStateOf("") }
    var showFilterInput by rememberSaveable { mutableStateOf(false) }
    var albumsAsList by rememberSaveable { mutableStateOf(false) }
    var showSortSheet by remember { mutableStateOf(false) }
    var sortKeys by rememberSaveable { mutableStateOf(mapOf<String, String>()) }

    var hasLocalPermission by remember { mutableStateOf(libraryFacade.hasLocalLibraryPermission()) }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        hasLocalPermission = granted
        if (granted) libraryFacade.refreshLocalTracks()
    }

    LaunchedEffect(requestedTab, discoveryState.spotifyEnabled) {
        val mapped = mapRequestedTabToShelfTarget(requestedTab, discoveryState.spotifyEnabled)
        if (mapped != null) {
            mode = mapped.mode
            mapped.collectionFilter?.let { collectionFilter = it }
            mapped.tracksScope?.let { tracksScope = it }
            libraryFacade.requestLibraryTab(null)
        }
    }

    BackHandler(enabled = filterQuery.isNotEmpty() || showFilterInput) {
        if (filterQuery.isNotEmpty()) filterQuery = "" else showFilterInput = false
    }

    val content = library.content
    val trimmedQuery = filterQuery.trim()
    val sortContextKey = "${mode.name}_${collectionFilter.name}_${tracksScope.name}"
    val availableSorts = remember(mode, collectionFilter, tracksScope) {
        sortOptionsForShelfContext(mode, collectionFilter, tracksScope)
    }
    val currentSort = remember(availableSorts, sortKeys, sortContextKey) {
        val storedKey = sortKeys[sortContextKey]
        availableSorts.firstOrNull { it.storageKey == storedKey }
            ?: availableSorts.firstOrNull()
            ?: SortOption.SongDefaultOrder
    }

    val localPlaylistMusic = remember(localPlaylists) { localPlaylists.map { it.asMusic() } }
    val allPlaylists = remember(localPlaylistMusic, youTubePlaylists, content?.playlists) {
        localPlaylistMusic + youTubePlaylists + content?.playlists.orEmpty()
    }
    val filteredLocalShared = remember(localPlaylistMusic, trimmedQuery, currentSort, collectionFilter) {
        val base = if (collectionFilter == LyraCollectionFilter.LOCAL_SHARED) {
            localPlaylistMusic.sortedByOption(currentSort)
        } else localPlaylistMusic
        base.filterShelfItems(trimmedQuery)
    }
    val filteredPlaylists = remember(allPlaylists, trimmedQuery, currentSort, collectionFilter) {
        val base = if (collectionFilter == LyraCollectionFilter.PLAYLISTS || collectionFilter == LyraCollectionFilter.ALL) {
            allPlaylists.sortedByOption(currentSort)
        } else allPlaylists
        base.filterShelfItems(trimmedQuery)
    }
    val filteredAlbums = remember(content?.albums, trimmedQuery, currentSort, collectionFilter) {
        val base = if (collectionFilter == LyraCollectionFilter.ALBUMS || collectionFilter == LyraCollectionFilter.ALL) {
            content?.albums.orEmpty().sortedByOption(currentSort)
        } else content?.albums.orEmpty()
        base.filterShelfItems(trimmedQuery)
    }
    val filteredArtists = remember(content?.artists, trimmedQuery, currentSort, collectionFilter) {
        val base = if (collectionFilter == LyraCollectionFilter.ARTISTS || collectionFilter == LyraCollectionFilter.ALL) {
            content?.artists.orEmpty().sortedByOption(currentSort)
        } else content?.artists.orEmpty()
        base.filterShelfItems(trimmedQuery)
    }

    val filteredLikedTracks = remember(content?.savedTracks, trimmedQuery) {
        content?.savedTracks.orEmpty().filterShelfItems(trimmedQuery)
    }
    LaunchedEffect(trimmedQuery, mode, tracksScope, content?.savedTracksLoaded, content?.savedTrackUris?.size) {
        if (mode == LyraShelfMode.TRACKS &&
            tracksScope == LyraTracksScope.LIKED &&
            trimmedQuery.isNotBlank() &&
            content != null &&
            content.savedTracksLoaded < content.savedTrackUris.size
        ) {
            libraryFacade.loadMoreLikedTracks()
        }
    }

    val filteredLocalTracks = remember(localTracks, trimmedQuery, currentSort, mode, tracksScope) {
        val sorted = if (mode == LyraShelfMode.TRACKS && tracksScope == LyraTracksScope.LOCAL) {
            localTracks.sortedByOption(currentSort)
        } else localTracks
        sorted.filterShelfItems(trimmedQuery)
    }

    val filteredDownloads = remember(downloadCollections, trimmedQuery) {
        filterDownloadEntries(downloadCollections.values, trimmedQuery)
    }

    val totalCollectionsCount = allPlaylists.size + content?.albums.orEmpty().size + content?.artists.orEmpty().size
    val totalTracksCount = maxOf(content?.savedTrackCount ?: 0, favorites.size) + localTracks.size

    val accountStatus = remember(
        discoveryState.spotifyEnabled,
        spotifyProfile,
        youtubeAccount,
        guestMode,
        online,
    ) {
        buildLyraAccountStatus(
            spotifyConnected = discoveryState.spotifyEnabled,
            spotifyProfile = spotifyProfile,
            youtubeAccount = youtubeAccount,
            guestMode = guestMode,
            isOnline = online,
        )
    }
    val statusLabel = resolveAccountStatusString(accountStatus)

    val collectionsListState = rememberLazyListState()
    val tracksListState = rememberLazyListState()
    val offlineListState = rememberLazyListState()
    LaunchedEffect(mode, tracksScope, tracksListState, content?.savedTracksLoaded, content?.savedTrackUris?.size) {
        if (mode != LyraShelfMode.TRACKS || tracksScope != LyraTracksScope.LIKED || content == null) {
            return@LaunchedEffect
        }
        snapshotFlow {
            val info = tracksListState.layoutInfo
            val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: 0
            trimmedQuery.isBlank() &&
                info.totalItemsCount > 0 &&
                lastVisible >= info.totalItemsCount - 10 &&
                content.savedTracksLoaded < content.savedTrackUris.size
        }.distinctUntilChanged().collect { shouldLoadMore ->
            if (shouldLoadMore) libraryFacade.loadMoreLikedTracks()
        }
    }

    val colors = LyraTheme.colors
    val spacing = LyraTheme.spacing
    val typography = LyraTheme.typography
    val windowClass = LyraTheme.windowClass

    val likedTitle = stringResource(R.string.liked_title)
    val localTitle = stringResource(R.string.library_tab_local)
    val downloadsTitle = stringResource(R.string.library_tab_downloads)
    val toggleShelfFilter = {
        if (showFilterInput && filterQuery.isBlank()) showFilterInput = false else showFilterInput = true
    }

    LyraStudioViewport(modifier = modifier) {
        Column(modifier = Modifier.fillMaxSize()) {
            LyraStudioTopBar(
                title = stringResource(R.string.lyra_nav_shelf),
                statusLabel = stringResource(
                    R.string.lyra_shelf_summary_collections_tracks,
                    totalCollectionsCount,
                    totalTracksCount,
                ),
                activeTimerFlow = playbackFacade.activeTimerDisplay,
                onHistoryClick = hostActions.openHistory,
                onSettingsClick = hostActions.openSettings,
                topInsetPadding = contentPadding.calculateTopPadding(),
            )

            // Primary 3-mode architectural switcher (Collections | Tracks | Offline & Files)
            ShelfModeSwitcher(
                mode = mode,
                onSelectMode = { mode = it },
                modifier = Modifier.padding(
                    start = spacing.pageGutter,
                    end = spacing.pageGutter,
                    bottom = spacing.space2,
                ),
            )

            if (showFilterInput) {
                LyraSearchField(
                    query = filterQuery,
                    onQueryChange = { filterQuery = it },
                    placeholder = stringResource(R.string.lyra_shelf_filter_placeholder),
                    clearDescription = stringResource(R.string.common_clear_search),
                    modifier = Modifier.padding(
                        start = spacing.pageGutter,
                        end = spacing.pageGutter,
                        bottom = spacing.space1,
                    ),
                )
            }

            if (mode == LyraShelfMode.COLLECTIONS) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = spacing.pageGutter, vertical = spacing.space1),
                    horizontalArrangement = Arrangement.spacedBy(spacing.space1),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    LyraIconButton(
                        icon = LyraIcons.Search,
                        contentDescription = stringResource(R.string.lyra_shelf_filter_accessibility),
                        onClick = toggleShelfFilter,
                        iconSize = 19.dp,
                        visualSize = 32.dp,
                        containerColor = colors.surfaceLow,
                        contentColor = colors.primaryText,
                    )
                    LyraButton(
                        text = stringResource(R.string.lyra_shelf_new_short),
                        leadingIcon = LyraIcons.Add,
                        style = LyraButtonStyle.Primary,
                        size = LyraButtonSize.Compact,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            hostActions.openCreatePlaylist { created -> created?.let(hostActions::openCollection) }
                        },
                    )
                    LyraButton(
                        text = stringResource(R.string.lyra_shelf_import),
                        leadingIcon = LyraIcons.Link,
                        style = LyraButtonStyle.Outlined,
                        size = LyraButtonSize.Compact,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            hostActions.openImportPlaylist { imported -> hostActions.openCollection(imported) }
                        },
                    )
                    LyraButton(
                        text = stringResource(R.string.lyra_shelf_sort_short),
                        leadingIcon = LyraIcons.Sort,
                        style = LyraButtonStyle.Outlined,
                        size = LyraButtonSize.Compact,
                        modifier = Modifier.weight(1f),
                        onClick = { showSortSheet = true },
                    )
                }
            } else LazyRow(
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = spacing.pageGutter, vertical = spacing.space1),
                horizontalArrangement = Arrangement.spacedBy(spacing.space2),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                item(key = "shelf_action_filter") {
                    LyraIconButton(
                        icon = LyraIcons.Search,
                        contentDescription = stringResource(R.string.lyra_shelf_filter_accessibility),
                        onClick = toggleShelfFilter,
                        iconSize = 19.dp,
                        visualSize = 32.dp,
                        containerColor = colors.surfaceLow,
                        contentColor = colors.primaryText,
                    )
                }
                if (mode == LyraShelfMode.TRACKS) {
                    item(key = "shelf_action_shuffle_tracks") {
                        LyraButton(
                            text = stringResource(R.string.lyra_shelf_shuffle_all),
                            leadingIcon = LyraIcons.Shuffle,
                            style = LyraButtonStyle.Primary,
                            size = LyraButtonSize.Compact,
                            onClick = {
                                if (tracksScope == LyraTracksScope.LIKED) {
                                    playbackFacade.playSongsShuffled(
                                        filteredLikedTracks.map { it.toSong() },
                                        likedTitle,
                                    )
                                } else {
                                    playbackFacade.playSongsShuffled(
                                        filteredLocalTracks.map { it.toSong() },
                                        localTitle,
                                    )
                                }
                            },
                        )
                    }
                } else if (mode == LyraShelfMode.OFFLINE_FILES) {
                    item(key = "shelf_action_shuffle_offline") {
                        LyraButton(
                            text = stringResource(R.string.lyra_shelf_shuffle_all),
                            leadingIcon = LyraIcons.Shuffle,
                            style = LyraButtonStyle.Primary,
                            size = LyraButtonSize.Compact,
                            onClick = {
                                val completedSongs = downloads.values
                                    .filter { it.isComplete && it.track.matchesShelfFilter(trimmedQuery) }
                                    .map { it.track.toSong() }
                                if (completedSongs.isNotEmpty()) {
                                    playbackFacade.playSongsShuffled(completedSongs, downloadsTitle)
                                } else {
                                    playbackFacade.playSongsShuffled(
                                        filteredLocalTracks.map { it.toSong() },
                                        localTitle,
                                    )
                                }
                            },
                        )
                    }
                }

                item(key = "shelf_action_new_playlist") {
                    LyraButton(
                        text = stringResource(R.string.lyra_shelf_new_playlist),
                        leadingIcon = LyraIcons.Add,
                        style = if (mode == LyraShelfMode.COLLECTIONS) LyraButtonStyle.Primary else LyraButtonStyle.Tonal,
                        size = LyraButtonSize.Compact,
                        onClick = {
                            hostActions.openCreatePlaylist { created ->
                                created?.let(hostActions::openCollection)
                            }
                        },
                    )
                }

                item(key = "shelf_action_import") {
                    LyraButton(
                        text = stringResource(R.string.lyra_shelf_import),
                        leadingIcon = LyraIcons.Link,
                        style = LyraButtonStyle.Outlined,
                        size = LyraButtonSize.Compact,
                        onClick = {
                            hostActions.openImportPlaylist { imported ->
                                hostActions.openCollection(imported)
                            }
                        },
                    )
                }

                if (availableSorts.isNotEmpty() || (mode == LyraShelfMode.COLLECTIONS && collectionFilter in setOf(LyraCollectionFilter.ALL, LyraCollectionFilter.ALBUMS))) {
                    item(key = "shelf_action_sort") {
                        LyraButton(
                            text = stringResource(R.string.lyra_shelf_sort_view),
                            leadingIcon = LyraIcons.Sort,
                            style = LyraButtonStyle.Outlined,
                            size = LyraButtonSize.Compact,
                            onClick = { showSortSheet = true },
                        )
                    }
                }

                if (mode == LyraShelfMode.OFFLINE_FILES) {
                    item(key = "shelf_action_rescan") {
                        LyraButton(
                            text = stringResource(R.string.lyra_shelf_rescan_device),
                            leadingIcon = LyraIcons.Refresh,
                            style = LyraButtonStyle.Tonal,
                            size = LyraButtonSize.Compact,
                            onClick = {
                                if (hasLocalPermission) libraryFacade.refreshLocalTracks()
                                else permissionLauncher.launch(LocalLibrary.PERMISSION)
                            },
                        )
                    }
                    item(key = "shelf_action_cache") {
                        LyraButton(
                            text = stringResource(R.string.lyra_shelf_cache_link),
                            leadingIcon = LyraIcons.Storage,
                            style = LyraButtonStyle.Outlined,
                            size = LyraButtonSize.Compact,
                            onClick = hostActions.openAudioCache,
                        )
                    }
                }
            }

            LyraDivider()

            PullToRefreshBox(
                isRefreshing = (library.loading || youTubeLoading) && content != null,
                onRefresh = libraryFacade::refreshLibrary,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .clipToBounds(),
            ) {
                when (mode) {
                    LyraShelfMode.COLLECTIONS -> ShelfCollectionsPane(
                        listState = collectionsListState,
                        spotifyEnabled = discoveryState.spotifyEnabled,
                        collectionFilter = collectionFilter,
                        likedCount = content?.savedTrackCount ?: 0,
                        likedArtworkUrl = content?.savedTracks?.firstOrNull()?.imageUrl,
                        playlists = filteredPlaylists,
                        localSharedPlaylists = filteredLocalShared,
                        albums = filteredAlbums,
                        artists = filteredArtists,
                        albumsAsList = albumsAsList,
                        windowClass = windowClass,
                        showSourceBadges = false,
                        loading = library.loading && content == null && allPlaylists.isEmpty(),
                        error = if (content == null && allPlaylists.isEmpty()) library.error else null,
                        filterQuery = trimmedQuery,
                        contentPadding = contentPadding,
                        onRetry = libraryFacade::refreshLibrary,
                        onCreatePlaylist = {
                            hostActions.openCreatePlaylist { created ->
                                created?.let(hostActions::openCollection)
                            }
                        },
                        onOpenLiked = { hostActions.openCollection(libraryFacade.likedSongsItem) },
                        onPlayLiked = {
                            val first = content?.savedTracks?.firstOrNull()
                            if (first != null) {
                                playbackFacade.playSongs(
                                    content.savedTracks.map { it.toSong() },
                                    first.toSong(),
                                    likedTitle,
                                )
                            } else {
                                hostActions.openCollection(libraryFacade.likedSongsItem)
                            }
                        },
                        onOpenCollection = hostActions::openCollection,
                        onPlayCollection = playbackFacade::playItem,
                        onCollectionOptions = { item -> hostActions.showMusicOptions(item, null) },
                    )

                    LyraShelfMode.TRACKS -> ShelfTracksPane(
                        listState = tracksListState,
                        spotifyEnabled = discoveryState.spotifyEnabled,
                        tracksScope = tracksScope,
                        onSelectScope = { tracksScope = it },
                        likedTracks = filteredLikedTracks,
                        localTracks = filteredLocalTracks,
                        favorites = favorites,
                        activeSongId = activeSongId,
                        showSourceBadges = false,
                        likedTotalCount = content?.savedTrackCount ?: 0,
                        likedLoading = library.loading && content == null,
                        likedWaitingFilter = trimmedQuery.isNotBlank() && content != null &&
                            content.savedTracksLoaded < content.savedTrackUris.size,
                        hasLocalPermission = hasLocalPermission,
                        filterQuery = trimmedQuery,
                        contentPadding = contentPadding,
                        onRequestPermission = { permissionLauncher.launch(LocalLibrary.PERMISSION) },
                        onPlayTracks = { queue, start, queueName ->
                            playbackFacade.playSongs(queue, start, queueName)
                        },
                        onTrackOptions = { song, queue, queueName ->
                            hostActions.showTrackOptions(song, queue, queueName, null)
                        },
                    )

                    LyraShelfMode.OFFLINE_FILES -> ShelfOfflineAndFilesPane(
                        listState = offlineListState,
                        downloads = filteredDownloads,
                        preparations = downloadPreparations,
                        downloadedCount = downloads.size,
                        localTracks = filteredLocalTracks,
                        hasLocalPermission = hasLocalPermission,
                        activeSongId = activeSongId,
                        showSourceBadges = false,
                        filterQuery = trimmedQuery,
                        contentPadding = contentPadding,
                        onRequestPermission = { permissionLauncher.launch(LocalLibrary.PERMISSION) },
                        onOpenCollection = hostActions::openCollection,
                        onRetryDownload = libraryFacade::downloadItem,
                        onCollectionOptions = { item -> hostActions.showMusicOptions(item, null) },
                        onPlayDownloadedTracks = { queue, start ->
                            playbackFacade.playSongs(queue, start, downloadsTitle)
                        },
                        onPlayLocalTracks = { queue, start ->
                            playbackFacade.playSongs(queue, start, localTitle)
                        },
                        onTrackOptions = { song, queue, queueName ->
                            hostActions.showTrackOptions(song, queue, queueName, null)
                        },
                        onBrowseCollections = { mode = LyraShelfMode.COLLECTIONS },
                    )
                }
            }
        }
    }

    if (showSortSheet) {
        LyraShelfSortAndViewSheet(
            options = availableSorts,
            collectionFilters = availableCollectionFilters(discoveryState.spotifyEnabled)
                .takeIf { mode == LyraShelfMode.COLLECTIONS }.orEmpty(),
            selectedCollectionFilter = collectionFilter,
            onSelectCollectionFilter = { collectionFilter = it },
            selectedOption = currentSort,
            showViewToggle = mode == LyraShelfMode.COLLECTIONS &&
                collectionFilter in setOf(LyraCollectionFilter.ALL, LyraCollectionFilter.ALBUMS),
            viewAsList = albumsAsList,
            onViewAsListChange = { albumsAsList = it },
            onSelectOption = { chosen ->
                sortKeys = sortKeys + (sortContextKey to chosen.storageKey)
            },
            onDismiss = { showSortSheet = false },
        )
    }
}

@Composable
private fun ShelfModeSwitcher(
    mode: LyraShelfMode,
    onSelectMode: (LyraShelfMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LyraTheme.colors
    val spacing = LyraTheme.spacing

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(LyraShapes.Control)
            .background(colors.surfaceLow)
            .border(spacing.hairline, colors.hairline, LyraShapes.Control)
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        listOf(
            LyraShelfMode.COLLECTIONS to R.string.lyra_shelf_mode_collections,
            LyraShelfMode.TRACKS to R.string.lyra_shelf_mode_tracks,
            LyraShelfMode.OFFLINE_FILES to R.string.lyra_shelf_mode_offline_short,
        ).forEach { (tabMode, labelRes) ->
            val selected = mode == tabMode
            val selectedBg = if (colors.isDark) colors.irisAccent else colors.interactiveAccent
            val bg = if (selected) selectedBg else androidx.compose.ui.graphics.Color.Transparent
            val fg = if (selected) colors.onInteractiveAccent else colors.secondaryText
            val borderColor = if (selected) selectedBg else androidx.compose.ui.graphics.Color.Transparent

            Box(
                modifier = Modifier
                    .weight(1f)
                    .minimumInteractiveComponentSize()
                    .heightIn(min = 38.dp)
                    .clip(LyraShapes.Control)
                    .background(bg)
                    .border(spacing.hairline, borderColor, LyraShapes.Control)
                    .clickable(role = Role.Tab, onClick = { onSelectMode(tabMode) })
                    .padding(horizontal = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(labelRes),
                    style = LyraTheme.typography.titleCompact,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    color = fg,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ShelfCollectionsPane(
    listState: androidx.compose.foundation.lazy.LazyListState,
    spotifyEnabled: Boolean,
    collectionFilter: LyraCollectionFilter,
    likedCount: Int,
    likedArtworkUrl: String?,
    playlists: List<Music>,
    localSharedPlaylists: List<Music>,
    albums: List<Music>,
    artists: List<Music>,
    albumsAsList: Boolean,
    windowClass: LyraWindowClass,
    showSourceBadges: Boolean,
    loading: Boolean,
    error: String?,
    filterQuery: String,
    contentPadding: PaddingValues,
    onRetry: () -> Unit,
    onCreatePlaylist: () -> Unit,
    onOpenLiked: () -> Unit,
    onPlayLiked: () -> Unit,
    onOpenCollection: (Music) -> Unit,
    onPlayCollection: (Music) -> Unit,
    onCollectionOptions: (Music) -> Unit,
) {
    val spacing = LyraTheme.spacing
    val colors = LyraTheme.colors
    val cols = when (windowClass) {
        LyraWindowClass.COMPACT -> 2
        LyraWindowClass.MEDIUM -> 3
        LyraWindowClass.EXPANDED -> 4
    }

    val playlistsHeading = stringResource(R.string.library_tab_playlists)
    val albumsHeading = stringResource(R.string.library_tab_albums)
    val artistsHeading = stringResource(R.string.library_tab_artists)
    val localSharedHeading = stringResource(R.string.lyra_shelf_filter_local_shared)

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            top = spacing.space2,
            bottom = contentPadding.calculateBottomPadding() + spacing.space5,
        ),
        verticalArrangement = Arrangement.spacedBy(spacing.space2),
    ) {
        if (loading) {
            item(key = "shelf_col_loading", contentType = "skeleton") {
                Column(verticalArrangement = Arrangement.spacedBy(spacing.space2)) {
                    LyraRowSkeleton()
                    LyraRowSkeleton()
                    LyraRowSkeleton()
                }
            }
            return@LazyColumn
        }

        if (error != null && playlists.isEmpty() && albums.isEmpty() && artists.isEmpty()) {
            item(key = "shelf_col_error", contentType = "error_card") {
                LyraErrorState(
                    title = stringResource(R.string.lyra_library_error_title),
                    message = error,
                    onRetry = onRetry,
                    retryLabel = stringResource(R.string.lyra_retry),
                    modifier = Modifier.padding(horizontal = spacing.pageGutter),
                )
            }
            return@LazyColumn
        }

        val showLikedRow = likedCount > 0 &&
            (collectionFilter == LyraCollectionFilter.ALL || collectionFilter == LyraCollectionFilter.PLAYLISTS) &&
            filterQuery.isBlank()
        if (showLikedRow) {
            item(key = "shelf_liked_pin", contentType = "liked_vault") {
                ShelfLikedQuickRow(
                    count = likedCount,
                    artworkUrl = likedArtworkUrl,
                    onOpen = onOpenLiked,
                    onPlay = onPlayLiked,
                    modifier = Modifier.padding(horizontal = spacing.pageGutter),
                )
            }
        }

        val showPlaylists = collectionFilter == LyraCollectionFilter.ALL || collectionFilter == LyraCollectionFilter.PLAYLISTS
        val showLocalShared = collectionFilter == LyraCollectionFilter.LOCAL_SHARED
        val showAlbums = spotifyEnabled && (collectionFilter == LyraCollectionFilter.ALL || collectionFilter == LyraCollectionFilter.ALBUMS)
        val showArtists = spotifyEnabled && (collectionFilter == LyraCollectionFilter.ALL || collectionFilter == LyraCollectionFilter.ARTISTS)

        val anyVisible = showLikedRow ||
            (showPlaylists && playlists.isNotEmpty()) ||
            (showLocalShared && localSharedPlaylists.isNotEmpty()) ||
            (showAlbums && albums.isNotEmpty()) ||
            (showArtists && artists.isNotEmpty())

        if (!anyVisible) {
            item(key = "shelf_col_empty", contentType = "empty_state") {
                if (filterQuery.isNotBlank()) {
                    LyraEmptyState(
                        title = stringResource(R.string.library_search_no_results, filterQuery),
                        message = stringResource(R.string.library_search_no_results_body),
                        icon = LyraIcons.Search,
                    )
                } else {
                    LyraEmptyState(
                        title = stringResource(R.string.lyra_empty_library_title),
                        message = stringResource(R.string.lyra_empty_playlists_body),
                        icon = LyraIcons.ShelfOutline,
                        actionLabel = stringResource(R.string.lyra_create_playlist),
                        onAction = onCreatePlaylist,
                    )
                }
            }
            return@LazyColumn
        }

        if (showLocalShared && localSharedPlaylists.isNotEmpty()) {
            renderCollectionListSection(
                keyPrefix = "shelf_local_shared",
                title = localSharedHeading,
                items = localSharedPlaylists,
                showSourceBadges = showSourceBadges,
                onOpen = onOpenCollection,
                onPlay = onPlayCollection,
                onOptions = onCollectionOptions,
            )
        }

        if (showPlaylists && playlists.isNotEmpty()) {
            renderCollectionListSection(
                keyPrefix = "shelf_playlists",
                title = playlistsHeading,
                items = playlists,
                showSourceBadges = showSourceBadges,
                showHeading = false,
                onOpen = onOpenCollection,
                onPlay = onPlayCollection,
                onOptions = onCollectionOptions,
            )
        }

        if (showAlbums && albums.isNotEmpty()) {
            item(key = "shelf_albums_hdr", contentType = "section_header") {
                LyraSectionHeader(
                    title = albumsHeading,
                    itemCountLabel = stringResource(R.string.lyra_count_items, albums.size),
                )
            }
            if (albumsAsList) {
                items(
                    items = albums,
                    key = { "shelf_alb_row_${it.id}" },
                    contentType = { "media_row" },
                ) { album ->
                    LyraMediaRow(
                        title = album.title,
                        subtitle = album.subtitle.ifBlank { album.kind.label },
                        artworkModel = album.imageUrl,
                        badgeText = null,
                        trailingActionIcon = LyraIcons.Play,
                        trailingActionDescription = stringResource(R.string.common_play_album),
                        onTrailingActionClick = { onPlayCollection(album) },
                        onClick = { onOpenCollection(album) },
                        onLongClick = { onCollectionOptions(album) },
                        onMoreClick = { onCollectionOptions(album) },
                    )
                }
            } else {
                val rows = albums.chunked(cols)
                itemsIndexed(
                    items = rows,
                    key = { rowIdx, row -> "shelf_alb_grid_${rowIdx}_${row.first().id}" },
                    contentType = { _, _ -> "grid_row" },
                ) { _, row ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = spacing.pageGutter),
                        horizontalArrangement = Arrangement.spacedBy(spacing.space3),
                    ) {
                        row.forEach { album ->
                            LyraCollectionCard(
                                item = album,
                                badgeLabel = null,
                                onClick = { onOpenCollection(album) },
                                onLongClick = { onCollectionOptions(album) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                        repeat(cols - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }

        if (showArtists && artists.isNotEmpty()) {
            renderCollectionListSection(
                keyPrefix = "shelf_artists",
                title = artistsHeading,
                items = artists,
                showSourceBadges = showSourceBadges,
                onOpen = onOpenCollection,
                onPlay = onPlayCollection,
                onOptions = onCollectionOptions,
            )
        }
    }
}

private fun LazyListScope.renderCollectionListSection(
    keyPrefix: String,
    title: String,
    items: List<Music>,
    showSourceBadges: Boolean,
    showHeading: Boolean = true,
    onOpen: (Music) -> Unit,
    onPlay: (Music) -> Unit,
    onOptions: (Music) -> Unit,
) {
    if (showHeading) {
        item(key = "${keyPrefix}_hdr", contentType = "section_header") {
            LyraSectionHeader(
                title = title,
                itemCountLabel = stringResource(R.string.lyra_count_items, items.size),
            )
        }
    }
    items(
        items = items,
        key = { "${keyPrefix}_${it.id}" },
        contentType = { "media_row" },
    ) { item ->
        LyraMediaRow(
            title = item.title,
            subtitle = item.subtitle.ifBlank { item.kind.label },
            artworkModel = item.imageUrl,
            isArtist = item.kind == MusicKind.Artist,
            badgeText = null,
            trailingActionIcon = LyraIcons.Play,
            trailingActionDescription = stringResource(R.string.common_play),
            onTrailingActionClick = { onPlay(item) },
            onClick = { onOpen(item) },
            onLongClick = { onOptions(item) },
            onMoreClick = { onOptions(item) },
        )
    }
}

@Composable
private fun ShelfLikedQuickRow(
    count: Int,
    artworkUrl: String?,
    onOpen: () -> Unit,
    onPlay: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    val spacing = LyraTheme.spacing

    LyraCard(
        modifier = modifier.fillMaxWidth(),
        containerColor = colors.surfaceLow,
        borderColor = colors.hairline,
        onClick = onOpen,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = spacing.space3, vertical = spacing.space2),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing.space3),
        ) {
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(LyraShapes.ArtworkSmall)
                    .background(colors.surface)
                    .border(spacing.hairline, colors.hairline, LyraShapes.ArtworkSmall),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = LyraIcons.Favorite,
                    contentDescription = null,
                    tint = colors.highlight,
                    modifier = Modifier.size(20.dp),
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.liked_title),
                    style = typography.titleCard,
                    color = colors.primaryText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = formatSongCount(count).uppercase(),
                    style = typography.studioLabel,
                    color = colors.secondaryText,
                )
            }
            LyraIconButton(
                icon = LyraIcons.Play,
                contentDescription = stringResource(R.string.liked_play),
                onClick = onPlay,
                containerColor = colors.interactiveAccent,
                contentColor = colors.onInteractiveAccent,
            )
        }
    }
}

@Composable
private fun ShelfTracksPane(
    listState: androidx.compose.foundation.lazy.LazyListState,
    spotifyEnabled: Boolean,
    tracksScope: LyraTracksScope,
    onSelectScope: (LyraTracksScope) -> Unit,
    likedTracks: List<Music>,
    localTracks: List<Music>,
    favorites: Set<String>,
    activeSongId: String?,
    showSourceBadges: Boolean,
    likedTotalCount: Int,
    likedLoading: Boolean,
    likedWaitingFilter: Boolean,
    hasLocalPermission: Boolean,
    filterQuery: String,
    contentPadding: PaddingValues,
    onRequestPermission: () -> Unit,
    onPlayTracks: (queue: List<app.lyra.music.data.model.Song>, start: app.lyra.music.data.model.Song, queueName: String) -> Unit,
    onTrackOptions: (song: app.lyra.music.data.model.Song, queue: List<app.lyra.music.data.model.Song>, queueName: String) -> Unit,
) {
    val spacing = LyraTheme.spacing
    val likedTitle = stringResource(R.string.liked_title)
    val localTitle = stringResource(R.string.library_tab_local)
    val queueSongs = remember(likedTracks, favorites) {
        likedTracks.map { it.toSong(it.id in favorites) }
    }
    val localSongs = remember(localTracks) {
        localTracks.map { it.toSong() }
    }

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            top = spacing.space2,
            bottom = contentPadding.calculateBottomPadding() + spacing.space5,
        ),
        verticalArrangement = Arrangement.spacedBy(spacing.space1),
    ) {
        if (spotifyEnabled || likedTotalCount > 0) {
            item(key = "shelf_tracks_scope", contentType = "scope_strip") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = spacing.pageGutter, vertical = spacing.space1),
                    horizontalArrangement = Arrangement.spacedBy(spacing.space2),
                ) {
                    LyraChip(
                        label = "${stringResource(R.string.lyra_shelf_tracks_liked)} ($likedTotalCount)",
                        selected = tracksScope == LyraTracksScope.LIKED,
                        onClick = { onSelectScope(LyraTracksScope.LIKED) },
                    )
                    LyraChip(
                        label = "${stringResource(R.string.lyra_shelf_tracks_local)} (${localTracks.size})",
                        selected = tracksScope == LyraTracksScope.LOCAL,
                        onClick = { onSelectScope(LyraTracksScope.LOCAL) },
                    )
                }
            }
        }

        if (tracksScope == LyraTracksScope.LIKED && spotifyEnabled) {
            if (likedLoading || (likedWaitingFilter && likedTracks.isEmpty())) {
                items(6, key = { "liked_skel_$it" }, contentType = { "skeleton" }) {
                    LyraRowSkeleton()
                }
            } else if (likedTracks.isEmpty()) {
                item(key = "liked_empty", contentType = "empty_state") {
                    if (filterQuery.isNotBlank()) {
                        LyraEmptyState(
                            title = stringResource(R.string.library_search_no_results, filterQuery),
                            message = stringResource(R.string.library_search_no_results_body),
                            icon = LyraIcons.Search,
                        )
                    } else {
                        LyraEmptyState(
                            title = stringResource(R.string.liked_title),
                            message = stringResource(R.string.lyra_empty_library_body),
                            icon = LyraIcons.FavoriteOutline,
                        )
                    }
                }
            } else {
                itemsIndexed(
                    items = queueSongs,
                    key = { index, song -> "shelf_liked_${index}_${song.id}" },
                    contentType = { _, _ -> "track_row" },
                ) { _, song ->
                    LyraTrackRow(
                        title = song.title,
                        subtitle = song.displayArtist,
                        artworkModel = song.albumArtUriString,
                        trailingTimeLabel = lyraFormatDurationCompact(song.duration.toInt()),
                        isPlaying = activeSongId == song.id,
                        swipeSong = song,
                        onClick = { onPlayTracks(queueSongs, song, likedTitle) },
                        onLongClick = { onTrackOptions(song, queueSongs, likedTitle) },
                        onMoreClick = { onTrackOptions(song, queueSongs, likedTitle) },
                    )
                }
            }
        } else {
            if (!hasLocalPermission) {
                item(key = "local_permission", contentType = "empty_state") {
                    LyraEmptyState(
                        title = stringResource(R.string.local_permission_title),
                        message = stringResource(R.string.lyra_shelf_device_files),
                        icon = LyraIcons.AudioFile,
                        actionLabel = stringResource(R.string.local_permission_action),
                        onAction = onRequestPermission,
                    )
                }
            } else if (localTracks.isEmpty()) {
                item(key = "local_empty", contentType = "empty_state") {
                    if (filterQuery.isNotBlank()) {
                        LyraEmptyState(
                            title = stringResource(R.string.library_search_no_results, filterQuery),
                            message = stringResource(R.string.library_search_no_results_body),
                            icon = LyraIcons.Search,
                        )
                    } else {
                        LyraEmptyState(
                            title = stringResource(R.string.lyra_shelf_device_files),
                            message = stringResource(R.string.local_empty),
                            icon = LyraIcons.AudioFile,
                        )
                    }
                }
            } else {
                itemsIndexed(
                    items = localSongs,
                    key = { _, song -> "shelf_local_${song.id}" },
                    contentType = { _, _ -> "track_row" },
                ) { _, song ->
                    LyraTrackRow(
                        title = song.title,
                        subtitle = song.displayArtist,
                        artworkModel = song.albumArtUriString,
                        trailingTimeLabel = lyraFormatDurationCompact(song.duration.toInt()),
                        badgeText = null,
                        isPlaying = activeSongId == song.id,
                        swipeSong = song,
                        onClick = { onPlayTracks(localSongs, song, localTitle) },
                        onLongClick = { onTrackOptions(song, localSongs, localTitle) },
                        onMoreClick = { onTrackOptions(song, localSongs, localTitle) },
                    )
                }
            }
        }
    }
}

@Composable
private fun ShelfOfflineAndFilesPane(
    listState: androidx.compose.foundation.lazy.LazyListState,
    downloads: List<CollectionProgress>,
    preparations: Set<String>,
    downloadedCount: Int,
    localTracks: List<Music>,
    hasLocalPermission: Boolean,
    activeSongId: String?,
    showSourceBadges: Boolean,
    filterQuery: String,
    contentPadding: PaddingValues,
    onRequestPermission: () -> Unit,
    onOpenCollection: (Music) -> Unit,
    onRetryDownload: (Music) -> Unit,
    onCollectionOptions: (Music) -> Unit,
    onPlayDownloadedTracks: (queue: List<app.lyra.music.data.model.Song>, start: app.lyra.music.data.model.Song) -> Unit,
    onPlayLocalTracks: (queue: List<app.lyra.music.data.model.Song>, start: app.lyra.music.data.model.Song) -> Unit,
    onTrackOptions: (song: app.lyra.music.data.model.Song, queue: List<app.lyra.music.data.model.Song>, queueName: String) -> Unit,
    onBrowseCollections: () -> Unit,
) {
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    val spacing = LyraTheme.spacing
    val context = LocalContext.current

    val downloadsTitle = stringResource(R.string.library_tab_downloads)
    val localTitle = stringResource(R.string.library_tab_local)

    val activeCollections = remember(downloads) { downloads.filterNot { it.isComplete } }
    val completedCollections = remember(downloads) {
        downloads.filter { it.isComplete && it.collection.item.kind != MusicKind.Track }
    }
    val downloadedSingles = remember(downloads) {
        downloads.filter { it.collection.item.kind == MusicKind.Track && it.isComplete }
    }
    val completedSingleSongs = remember(downloadedSingles) {
        downloadedSingles.map { it.collection.item.toSong() }
    }
    val localSongs = remember(localTracks) {
        localTracks.map { it.toSong() }
    }

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            top = spacing.space2,
            bottom = contentPadding.calculateBottomPadding() + spacing.space5,
        ),
        verticalArrangement = Arrangement.spacedBy(spacing.space2),
    ) {
        // Offline & Local Storage summary card
        item(key = "offline_summary", contentType = "summary_card") {
            LyraCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = spacing.pageGutter),
                containerColor = colors.surfaceLow,
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(spacing.space4),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(spacing.space3),
                ) {
                    Icon(
                        imageVector = LyraIcons.Downloaded,
                        contentDescription = null,
                        tint = colors.success,
                        modifier = Modifier.size(28.dp),
                    )
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = stringResource(R.string.lyra_shelf_downloaded_collections),
                            style = typography.titleCard,
                            color = colors.primaryText,
                        )
                        Text(
                            text = "${formatSongCount(downloadedCount)} · ${localTracks.size} ${stringResource(R.string.lyra_badge_local).lowercase()}",
                            style = typography.studioLabel,
                            color = colors.secondaryText,
                        )
                    }
                    if (activeCollections.isNotEmpty() || preparations.isNotEmpty()) {
                        LyraBadge(
                            text = "${activeCollections.size + preparations.size} ${stringResource(R.string.lyra_shelf_active_downloads)}",
                            tone = LyraBadgeTone.IrisTonal,
                        )
                    }
                }
            }
        }

        if (activeCollections.isNotEmpty() || preparations.isNotEmpty()) {
            item(key = "offline_active_hdr", contentType = "section_header") {
                LyraSectionHeader(
                    title = stringResource(R.string.lyra_shelf_active_downloads),
                    itemCountLabel = stringResource(R.string.lyra_count_items, activeCollections.size + preparations.size),
                )
            }
            items(
                items = activeCollections,
                key = { "offline_prog_${it.collection.item.id}" },
                contentType = { "download_progress" },
            ) { progress ->
                val item = progress.collection.item
                LyraCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = spacing.pageGutter),
                    containerColor = colors.surfaceLow,
                    onClick = { onOpenCollection(item) },
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(spacing.space3),
                        verticalArrangement = Arrangement.spacedBy(spacing.space2),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(spacing.space2),
                        ) {
                            Text(
                                text = item.title,
                                style = typography.titleCompact,
                                color = colors.primaryText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                text = "${progress.percent}%",
                                style = typography.studioTimecode,
                                color = colors.interactiveAccent,
                            )
                        }
                        LinearProgressIndicator(
                            progress = { (progress.percent / 100f).coerceIn(0f, 1f) },
                            color = colors.irisAccent,
                            trackColor = colors.surfaceHigh,
                            modifier = Modifier.fillMaxWidth().height(4.dp),
                        )
                        Text(
                            text = downloadProgressText(
                                context,
                                progress.percent,
                                progress.completed,
                                progress.total,
                                progress.remainingSeconds,
                            ),
                            style = typography.bodySecondary,
                            color = colors.secondaryText,
                        )
                        if (progress.failed) {
                            LyraButton(
                                text = stringResource(R.string.download_retry_needed),
                                onClick = { onRetryDownload(item) },
                                style = LyraButtonStyle.Outlined,
                            )
                        }
                    }
                }
            }
        }

        if (completedCollections.isNotEmpty()) {
            item(key = "offline_cols_hdr", contentType = "section_header") {
                LyraSectionHeader(
                    title = downloadsTitle,
                    itemCountLabel = stringResource(R.string.lyra_count_items, completedCollections.size),
                )
            }
            items(
                items = completedCollections,
                key = { "offline_col_${it.collection.item.id}" },
                contentType = { "media_row" },
            ) { entry ->
                val item = entry.collection.item
                LyraMediaRow(
                    title = item.title,
                    subtitle = formatSongCount(entry.total),
                    artworkModel = item.imageUrl,
                    badgeText = null,
                    onClick = { onOpenCollection(item) },
                    onLongClick = { onCollectionOptions(item) },
                    onMoreClick = { onCollectionOptions(item) },
                )
            }
        }

        if (downloadedSingles.isNotEmpty()) {
            item(key = "offline_singles_hdr", contentType = "section_header") {
                LyraSectionHeader(
                    title = stringResource(R.string.downloads_singles),
                    itemCountLabel = stringResource(R.string.lyra_count_items, downloadedSingles.size),
                )
            }
            items(
                items = completedSingleSongs,
                key = { "offline_single_${it.id}" },
                contentType = { "track_row" },
            ) { song ->
                LyraTrackRow(
                    title = song.title,
                    subtitle = song.displayArtist,
                    artworkModel = song.albumArtUriString,
                    trailingTimeLabel = lyraFormatDurationCompact(song.duration.toInt()),
                    isDownloaded = true,
                    isPlaying = activeSongId == song.id,
                    swipeSong = song,
                    onClick = { onPlayDownloadedTracks(completedSingleSongs, song) },
                    onLongClick = { onTrackOptions(song, completedSingleSongs, downloadsTitle) },
                    onMoreClick = { onTrackOptions(song, completedSingleSongs, downloadsTitle) },
                )
            }
        }

        if (downloads.isEmpty() && preparations.isEmpty()) {
            item(key = "offline_no_downloads", contentType = "empty_state") {
                LyraEmptyState(
                    title = stringResource(R.string.downloads_empty),
                    message = stringResource(R.string.lyra_empty_library_body),
                    icon = LyraIcons.Download,
                    actionLabel = stringResource(R.string.lyra_shelf_offline_empty_cta),
                    onAction = onBrowseCollections,
                )
            }
        }

        // Local audio section right under Downloads
        item(key = "offline_local_hdr", contentType = "section_header") {
            LyraSectionHeader(
                title = stringResource(R.string.lyra_shelf_device_files),
                itemCountLabel = if (hasLocalPermission) {
                    stringResource(R.string.lyra_count_items, localTracks.size)
                } else null,
            )
        }
        if (!hasLocalPermission) {
            item(key = "offline_local_perm", contentType = "permission_card") {
                LyraErrorState(
                    title = stringResource(R.string.local_permission_title),
                    message = stringResource(R.string.lyra_shelf_device_files),
                    onRetry = onRequestPermission,
                    retryLabel = stringResource(R.string.local_permission_action),
                    icon = LyraIcons.AudioFile,
                    modifier = Modifier.padding(horizontal = spacing.pageGutter),
                )
            }
        } else if (localTracks.isEmpty()) {
            item(key = "offline_local_empty", contentType = "empty_inline") {
                Text(
                    text = if (filterQuery.isNotBlank()) {
                        stringResource(R.string.library_search_no_results, filterQuery)
                    } else {
                        stringResource(R.string.local_empty)
                    },
                    style = typography.bodySecondary,
                    color = colors.secondaryText,
                    modifier = Modifier.padding(horizontal = spacing.pageGutter),
                )
            }
        } else {
            itemsIndexed(
                items = localSongs,
                key = { _, song -> "offline_local_track_${song.id}" },
                contentType = { _, _ -> "track_row" },
            ) { _, song ->
                LyraTrackRow(
                    title = song.title,
                    subtitle = song.displayArtist,
                    artworkModel = song.albumArtUriString,
                    trailingTimeLabel = lyraFormatDurationCompact(song.duration.toInt()),
                    badgeText = null,
                    isPlaying = activeSongId == song.id,
                    swipeSong = song,
                    onClick = { onPlayLocalTracks(localSongs, song) },
                    onLongClick = { onTrackOptions(song, localSongs, localTitle) },
                    onMoreClick = { onTrackOptions(song, localSongs, localTitle) },
                )
            }
        }
    }
}
