package app.lyra.music.ui.screens.detail

import androidx.compose.ui.focus.focusRequester
import app.lyra.music.ui.components.LyraIconButton
import app.lyra.music.ui.theme.LyraIcons
import app.lyra.music.ui.theme.LyraTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import app.lyra.music.ui.navigation.navigateSafely
import app.lyra.music.data.preferences.DetailAction
import app.lyra.music.data.preferences.DetailPage
import app.lyra.music.ui.utils.shareMusic
import app.lyra.music.ui.utils.spotifyShareUrl
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.IconButton
import androidx.compose.material3.TextButton
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.navigation.NavHostController
import app.lyra.music.R
import app.lyra.music.data.LOCAL_PLAYLIST_PREFIX
import app.lyra.music.ui.state.LyraModelAccountAndSettingsFacade
import app.lyra.music.ui.state.LyraModelDiscoveryFacade
import app.lyra.music.ui.state.LyraModelLibraryFacade
import app.lyra.music.ui.state.PlayerViewModelPlaybackFacade
import app.lyra.music.ui.components.PlaylistNameDialog
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState
import app.lyra.music.data.model.Song
import app.lyra.music.data.model.toSong
import app.lyra.music.ui.components.PlaylistSortBottomSheet
import app.lyra.music.ui.viewmodel.PlaylistSort
import app.lyra.music.ui.viewmodel.sortedForPlaylist
import app.lyra.music.ui.components.SongOptionsHost
import app.lyra.music.ui.components.subcomps.EnhancedSongListItem
import app.lyra.music.ui.navigation.openMusic
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException
import app.lyra.music.data.Music
import app.lyra.music.ui.components.SpotifyPlaylistEditor
import app.lyra.music.utils.parseSongCount

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun PlaylistDetailScreen(
    libraryFacade: LyraModelLibraryFacade,
    discoveryFacade: LyraModelDiscoveryFacade,
    playbackFacade: PlayerViewModelPlaybackFacade,
    accountFacade: LyraModelAccountAndSettingsFacade,
    navController: NavHostController,
    playlistId: String,
) {
    val item = remember(playlistId) { playbackFacade.resolveEntity(playlistId) }
    if (item == null) {
        LaunchedEffect(Unit) { navController.popBackStack() }
        return
    }
    val discovery by accountFacade.discovery.collectAsStateWithLifecycle()
    val online by libraryFacade.online.collectAsStateWithLifecycle()
    val isSpotifyPlaylist = playlistId.startsWith("spotify:playlist:")
    val details by libraryFacade.details.collectAsStateWithLifecycle()
    val pins by libraryFacade.pins.collectAsStateWithLifecycle()
    val saved by libraryFacade.favorites.collectAsStateWithLifecycle()
    val stable by playbackFacade.stableState.collectAsStateWithLifecycle()
    LaunchedEffect(playlistId, discovery.spotifyEnabled, online) {
        libraryFacade.loadCollectionDetail(item, refresh = isSpotifyPlaylist && discovery.spotifyEnabled && online)
    }
    var returnedFromBackground by remember(playlistId) { mutableStateOf(false) }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { returnedFromBackground = true }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (returnedFromBackground && isSpotifyPlaylist && discovery.spotifyEnabled && online) {
            libraryFacade.loadCollectionDetail(item, refresh = true)
        }
        returnedFromBackground = false
    }
    val detail = details[playlistId]
    val content = detail?.content
    val current = content?.item ?: item
    var sort by remember(playlistId) { mutableStateOf(playbackFacade.playlistSort(playlistId)) }
    var sortMenu by remember { mutableStateOf(false) }
    val localFiles by libraryFacade.localTracks.collectAsStateWithLifecycle()
    val exportCsv = app.lyra.music.ui.components.rememberPlaylistCsvExport(libraryFacade)
    // Positions in the stored playlist, so removing a track still targets the right one once sorted.
    val ordered = remember(content?.tracks, saved, sort, localFiles) {
        libraryFacade.withLocalFiles(content?.tracks.orEmpty()).mapIndexed { index, music -> index to music.toSong(music.id in saved) }
            .sortedForPlaylist(sort) { it.second.title }
    }
    // Search inside this playlist, opened from the play row's round button.
    var filter by remember(playlistId) { mutableStateOf("") }
    val visible = remember(ordered, filter) { ordered.filter { it.second.matchesPlaylistFilter(filter) } }
    val songs = remember(visible) { visible.map { it.second } }
    val isPinned = pins.any { it.id == playlistId }
    val isLiked = playlistId == libraryFacade.likedSongsItem.id
    val isLocalList = playlistId.startsWith(LOCAL_PLAYLIST_PREFIX)
    val isYouTubeList = playlistId.startsWith(app.lyra.music.data.youtube.YTM_PLAYLIST_PREFIX)
    val google by accountFacade.youtubeAccount.collectAsStateWithLifecycle()
    val youTubeEditable by libraryFacade.youTubeEditable.collectAsStateWithLifecycle()
    val youTubePlaylists by libraryFacade.youTubePlaylists.collectAsStateWithLifecycle()
    // The Google account's own playlist: its page showed the editing header, or the library names the account as its owner.
    val ownsYouTube = isYouTubeList && google != null && (playlistId in youTubeEditable || libraryFacade.youTubePlaylistOwned(current))
    val inYouTubeLibrary = isYouTubeList && google != null && youTubePlaylists.any { it.id == playlistId }
    val playlistKind = app.lyra.music.data.playlist.playlistKindOf(current)
    val library by libraryFacade.library.collectAsStateWithLifecycle()
    val inSpotifyLibrary = discovery.spotifyEnabled && library.content?.playlists?.any { it.id == playlistId } == true
    val libraryPlaylist = library.content?.playlists?.firstOrNull { it.id == playlistId }
    val displayedTrackCount = content?.total ?: libraryPlaylist?.subtitle?.let(::parseSongCount) ?: ordered.size
    val scope = rememberCoroutineScope()
    var isOwned by remember(playlistId) { mutableStateOf(false) }
    var suggestions by remember(playlistId) { mutableStateOf<List<Music>>(emptyList()) }
    var suggestionsLoading by remember { mutableStateOf(false) }
    var suggestionError by remember { mutableStateOf<String?>(null) }
    var addingSuggestion by remember { mutableStateOf<String?>(null) }
    var suggestionRevision by remember { mutableStateOf(0) }
    LaunchedEffect(playlistId, current.ownerUsername, online) {
        if (!isLocalList && !isYouTubeList && !isLiked && online) {
            isOwned = runCatching {
                libraryFacade.isSpotifyPlaylistOwned(current)
            }.getOrDefault(false)
        }
    }
    LaunchedEffect(isOwned, content?.tracks, online, suggestionRevision) {
        if (!isOwned || !online || content == null) return@LaunchedEffect
        suggestionsLoading = true; suggestionError = null
        try { suggestions = libraryFacade.playlistSuggestions(current, content.tracks).let { list ->
            val offset = if (list.isEmpty()) 0 else (suggestionRevision * 5) % list.size
            list.drop(offset) + list.take(offset)
        } }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (failure: Exception) { suggestionError = failure.message }
        finally { suggestionsLoading = false }
    }
    var renaming by remember { mutableStateOf(false) }
    var reordering by remember(playlistId) { mutableStateOf(false) }
    var addingTracks by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var converting by remember { mutableStateOf(false) }
    var selectedIndex by remember { mutableStateOf(-1) }
    var selected by remember { mutableStateOf<Song?>(null) }
    val listState = rememberLazyListState()
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    // Stable identities let a track appearing twice be dragged without the list jumping.
    val rowKeys = remember(songs) {
        val seen = HashMap<String, Int>()
        songs.map { song -> val occurrence = seen.merge(song.id, 1, Int::plus) ?: 1; "${song.id}#$occurrence" }
    }
    var removing by remember(playlistId) { mutableStateOf(false) }
    // Removes the row shown at a position of the displayed (possibly sorted) list.
    val removeAt: ((Int) -> Unit)? = when {
        isLocalList -> { index -> visible.getOrNull(index)?.let { libraryFacade.removeLocalPlaylistTrackAt(playlistId, it.first) } }
        (isOwned && !isLiked || ownsYouTube) && online -> { index ->
            visible.getOrNull(index)?.let { (position, _) ->
                if (!removing) {
                    removing = true
                    scope.launch {
                        try {
                            if (isYouTubeList) libraryFacade.removeYouTubePlaylistTrackAt(current, position)
                            else libraryFacade.removeSpotifyPlaylistTrackAt(current, position)
                        }
                        catch (cancelled: CancellationException) { throw cancelled }
                        catch (failure: Exception) { libraryFacade.showMessage(failure.message.orEmpty()) }
                        finally { removing = false }
                    }
                }
            }
        }
        else -> null
    }
    val reorderState = rememberReorderableLazyListState(listState) { from, to ->
        // The songs start after the header item.
        val first = 1
        if (from.index >= first && to.index >= first) libraryFacade.moveLocalPlaylistTrack(playlistId, from.index - first, to.index - first)
    }

    // Another order only means something once the whole playlist is there.
    LaunchedEffect(sort, filter.isBlank(), content?.nextPage, detail?.loading) {
        if ((sort != PlaylistSort.DEFAULT || filter.isNotBlank()) && content?.nextPage != null && detail?.loading != true) libraryFacade.loadCollectionDetail(item, loadMore = true)
    }
    LaunchedEffect(sort) { listState.scrollToItem(0) }

    LaunchedEffect(listState, songs.size, content?.nextPage) {
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }
            .distinctUntilChanged()
            .collect { last -> if (content?.nextPage != null && last >= songs.size - 12) libraryFacade.loadCollectionDetail(item, loadMore = true) }
    }

    CollectionDetailLayout(
        current.copy(subtitle = ""),
        displayedTrackCount, playbackFacade, navController, listState,
    ) {
        item(key = "playlist_actions") {
            DetailPlayRow(
                onPlay = { playbackFacade.playItem(current) },
                onShuffle = { playbackFacade.shuffleItem(current) },
                enabled = content == null || ordered.isNotEmpty(),
                search = if (reordering) null else PlayRowSearch(filter) { filter = it },
            )
            val shareContext = LocalContext.current
            val editable = isLocalList || isOwned || ownsYouTube
            val actions = buildList {
                add(downloadAction(playbackFacade, current))
                if (editable) add(ActionSpec(DetailAction.ADD_TRACKS, LyraIcons.Add, stringResource(R.string.playlist_add_tracks),
                    { addingTracks = true }, enabled = isLocalList || online))
                if (!isLocalList && !isYouTubeList && !isLiked && discovery.spotifyEnabled) add(ActionSpec(DetailAction.SAVE,
                    if (playlistId in saved) LyraIcons.Favorite else LyraIcons.FavoriteOutline,
                    stringResource(if (playlistId in saved) R.string.saved_remove else R.string.saved_add), { libraryFacade.toggleFavorite(current) },
                    selected = playlistId in saved))
                add(ActionSpec(DetailAction.PIN, if (isPinned) LyraIcons.Pin else LyraIcons.PinOutline,
                    stringResource(if (isPinned) R.string.pin_remove else R.string.pin_add_home), { playbackFacade.togglePin(current) }, selected = isPinned))
                add(ActionSpec(DetailAction.SORT, LyraIcons.Sort, stringResource(R.string.playlist_sort), { sortMenu = true }))
                if (isLocalList) add(ActionSpec(DetailAction.REORDER, LyraIcons.Sort, stringResource(R.string.reorder),
                    { reordering = !reordering; if (reordering) filter = ""; if (reordering && sort != PlaylistSort.DEFAULT) { sort = PlaylistSort.DEFAULT; playbackFacade.setPlaylistSort(playlistId, sort) } },
                    selected = reordering))
                if (editable) add(ActionSpec(DetailAction.EDIT, LyraIcons.Edit, stringResource(R.string.detail_edit), { renaming = true },
                    enabled = isLocalList || online))
                if (!isLocalList && !isYouTubeList && discovery.spotifyEnabled) add(ActionSpec(DetailAction.RADIO, LyraIcons.Radio, stringResource(R.string.radio_related),
                    { playbackFacade.startRadio(current) { navController.openMusic(playbackFacade, it) } }))
                if (current.spotifyShareUrl() != null) add(ActionSpec(DetailAction.SHARE, LyraIcons.Share, stringResource(R.string.detail_share),
                    { shareContext.shareMusic(current) }))
                add(ActionSpec(DetailAction.EXPORT, LyraIcons.TableChart, stringResource(R.string.playlist_export_csv), { exportCsv(current) },
                    enabled = content != null))
                if (playlistKind != null) add(ActionSpec(DetailAction.CONVERT, LyraIcons.Transfer, stringResource(R.string.convert_to),
                    { converting = true }, enabled = content != null && !content.tracks.isEmpty()))
                if (isLocalList || (inSpotifyLibrary && !isLiked) || inYouTubeLibrary) add(ActionSpec(DetailAction.DELETE, LyraIcons.Delete,
                    stringResource(R.string.playlist_delete), { deleting = true }, destructive = true))
            }
            DetailActionBar(DetailPage.PLAYLIST, actions, playbackFacade)
            if (reordering) Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = 16.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.playlist_reorder_hint), Modifier.weight(1f).padding(start = 8.dp), style = MaterialTheme.typography.bodyMedium)
                TextButton(onClick = { reordering = false }) { Text(stringResource(R.string.playlist_reorder_done)) }
            }
            app.lyra.music.ui.components.CollectionDownloadProgress(playbackFacade, current)
        }
        if (songs.isEmpty() && detail?.loading != false) item {
            Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) { ContainedLoadingIndicator() }
        }
        if (detail?.error != null) item { Text(detail.error, color = MaterialTheme.colorScheme.error) }
                    // A playlist whose count is known but whose tracks did not come is not empty: say so and offer a retry.
                    val unread = ordered.isEmpty() && (content?.total ?: 0) > 0 && detail?.loading == false
                    if (unread) item {
                        Column(Modifier.fillMaxWidth().padding(16.dp)) {
                            Text(stringResource(R.string.playlist_tracks_unavailable))
                            TextButton(onClick = {
                                if (isLiked) libraryFacade.refreshLibrary()
                                libraryFacade.loadCollectionDetail(item, refresh = true)
                            }, enabled = online) { Text(stringResource(R.string.google_signin_retry)) }
                        }
                    } else if (ordered.isEmpty() && detail?.loading == false) item { Text(stringResource(R.string.playlist_empty_title), Modifier.padding(16.dp)) }
                    else if (songs.isEmpty() && filter.isNotBlank()) item {
                        Text(stringResource(if (content?.nextPage != null) R.string.playlist_filter_loading else R.string.playlist_filter_empty), Modifier.padding(16.dp))
                    }
                    itemsIndexed(songs, key = { index, song -> rowKeys.getOrElse(index) { "$index-${song.id}" } }, contentType = { _, _ -> "playlist_song" }) { index, song ->
                        val isCurrent = stable.currentSong?.id == song.id
                        val row: @Composable (Modifier) -> Unit = { modifier ->
                            EnhancedSongListItem(
                                modifier = modifier,
                                song = song,
                                isPlaying = isCurrent && stable.isPlaying,
                                isCurrentSong = isCurrent,
                                onMoreOptionsClick = { selected = it; selectedIndex = index },
                                onLongPress = { selected = song; selectedIndex = index },
                                onClick = { playbackFacade.playSongs(songs, song, current.title) },
                                showSourceBadge = false,
                                onSwipeRemove = removeAt?.let { remove -> { remove(index) } },
                                swipeEnabled = !reordering,
                            )
                        }
                        // Drag handles only appear in reorder mode, chosen from the page's buttons.
                        if (reordering && isLocalList && sort == PlaylistSort.DEFAULT && filter.isBlank()) {
                            ReorderableItem(reorderState, key = rowKeys[index]) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    IconButton(onClick = {}, modifier = Modifier.draggableHandle()) {
                                        Icon(LyraIcons.DragHandle, stringResource(R.string.reorder))
                                    }
                                    row(Modifier.weight(1f))
                                }
                            }
                        } else row(Modifier)
                    }
                    if (isOwned) {
                        item(key = "recommendation_heading") {
                            Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(stringResource(R.string.spotify_playlist_suggestions), style = MaterialTheme.typography.titleMedium)
                                    Text(stringResource(R.string.spotify_playlist_suggestions_description), style = MaterialTheme.typography.bodySmall)
                                }
                                TextButton(onClick = { suggestionRevision++ }, enabled = online && !suggestionsLoading) { Text(stringResource(R.string.spotify_playlist_refresh)) }
                            }
                        }
                        if (suggestionsLoading) item { androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth().padding(12.dp)) }
                        if (suggestionError != null) item { Text(suggestionError.orEmpty(), Modifier.padding(12.dp), color = MaterialTheme.colorScheme.error) }
                        itemsIndexed(
                            items = suggestions.take(5),
                            key = { _, track -> "suggestion:${track.id}" },
                            contentType = { _, _ -> "playlist_suggestion" },
                        ) { _, track ->
                            Row(Modifier.fillMaxWidth().padding(LyraTheme.spacing.space3), verticalAlignment = Alignment.CenterVertically) {
                                coil.compose.AsyncImage(track.imageUrl, null, Modifier.size(48.dp))
                                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                                    Text(track.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(track.subtitle, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                LyraIconButton(LyraIcons.Add, stringResource(R.string.spotify_playlist_add_suggestion), onClick = {
                                    addingSuggestion = track.id
                                    scope.launch {
                                        try {
                                            libraryFacade.addRawTracksToSpotifyPlaylist(current, listOf(track))
                                            suggestions = suggestions.filterNot { it.id == track.id }
                                        } catch (cancelled: CancellationException) { throw cancelled }
                                        catch (failure: Exception) { libraryFacade.showMessage(failure.message.orEmpty()) }
                                        finally { addingSuggestion = null }
                                    }
                                }, enabled = online && addingSuggestion == null)
                            }
                        }
                    }
    }
    if (sortMenu) PlaylistSortBottomSheet(
        options = listOf(
            PlaylistSort.DEFAULT to R.string.sort_display_default_order,
            PlaylistSort.REVERSED to R.string.playlist_sort_reversed,
            PlaylistSort.TITLE to R.string.sort_display_title_az,
        ),
        selected = sort,
        onDismiss = { sortMenu = false },
    ) { option ->
        sortMenu = false
        sort = option
        playbackFacade.setPlaylistSort(playlistId, option)
    }
    SongOptionsHost(
        playbackFacade = playbackFacade,
        libraryFacade = libraryFacade,
        accountFacade = accountFacade,
        navController = navController,
        selected = selected,
        context = songs,
        queueName = current.title,
        onRemoveFromPlaylist = removeAt?.let { remove -> { remove(selectedIndex) } },
    ) { selected = null }
    if (renaming && isOwned) SpotifyPlaylistEditor(libraryFacade = libraryFacade, accountFacade = accountFacade, playlist = current, onDismiss = { renaming = false })
    if (addingTracks) app.lyra.music.ui.components.AddTracksSheet(discoveryFacade, accountFacade, current,
        target = playlistKind ?: app.lyra.music.data.playlist.PlaylistKind.MultiService,
        onAddLocal = { tracks -> libraryFacade.addTracksToLocalPlaylist(playlistId, tracks) },
        onAddRemote = { tracks ->
            if (isYouTubeList) libraryFacade.addRawTracksToYouTubePlaylist(current, tracks) else libraryFacade.addRawTracksToSpotifyPlaylist(current, tracks)
        },
        onDismiss = { addingTracks = false })
    if (renaming && ownsYouTube) app.lyra.music.ui.components.YouTubePlaylistEditor(libraryFacade, current) { renaming = false }
    if (converting) ConvertTargetSheet(libraryFacade, accountFacade, current, onDismiss = { converting = false }) { kind ->
        converting = false
        playbackFacade.registerMusic(current)
        navController.navigateSafely(app.lyra.music.ui.navigation.Screen.Convert.createRoute(playlistId, kind.key))
    }
    if (renaming && isLocalList) app.lyra.music.ui.components.LocalPlaylistEditor(libraryFacade, current) { renaming = false }
    if (deleting) app.lyra.music.ui.components.DeletePlaylistDialog(libraryFacade, current, onDismiss = { deleting = false }) {
        navController.popBackStack()
    }
}

/** Title, artists or album contain every word of [query], ignoring case and accents. */
internal fun Song.matchesPlaylistFilter(query: String): Boolean = app.lyra.music.utils.matchesWords(query, title, displayArtist, album)
