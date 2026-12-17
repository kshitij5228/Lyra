package app.lyra.music.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.lyra.music.R
import app.lyra.music.data.Music
import app.lyra.music.data.playlist.PlaylistKind
import app.lyra.music.ui.state.LyraDiscoveryActions
import app.lyra.music.ui.state.LyraModelAccountAndSettingsFacade
import app.lyra.music.ui.state.LyraModelDiscoveryFacade
import app.lyra.music.ui.theme.LyraIcons
import app.lyra.music.ui.theme.LyraShapes
import app.lyra.music.ui.theme.LyraTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Searches tracks and adds them to [playlist]. A Spotify playlist takes Spotify tracks and local
 * files; a multi-service playlist also takes YouTube Music tracks.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddTracksSheet(
    discoveryFacade: LyraModelDiscoveryFacade,
    accountFacade: LyraModelAccountAndSettingsFacade,
    playlist: Music,
    target: PlaylistKind,
    onAddLocal: (List<Music>) -> Unit,
    onAddRemote: suspend (List<Music>) -> Unit,
    onDismiss: () -> Unit,
) {
    val discovery by discoveryFacade.discovery.collectAsStateWithLifecycle()
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    val spacing = LyraTheme.spacing

    // A Spotify playlist takes Spotify tracks and local files, a YouTube Music playlist only YouTube Music tracks.
    val remote = target != PlaylistKind.MultiService
    val sources = buildList {
        if (discovery.spotifyEnabled && target != PlaylistKind.YouTubeMusic) add(LyraDiscoveryActions.SOURCE_SPOTIFY to R.string.search_source_spotify)
        if (target != PlaylistKind.Spotify) add(LyraDiscoveryActions.SOURCE_YOUTUBE to R.string.search_source_youtube)
        if (target != PlaylistKind.YouTubeMusic) add(LyraDiscoveryActions.SOURCE_FILES to R.string.library_tab_local)
    }
    var source by remember { mutableStateOf(sources.first().first) }
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<Music>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var added by remember { mutableStateOf<Set<String>>(emptySet()) }
    var adding by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val failed = stringResource(R.string.playlist_add_failed)

    LaunchedEffect(query, source) {
        if (query.trim().length < 2) {
            results = emptyList()
            return@LaunchedEffect
        }
        delay(350)
        loading = true
        results = try {
            discoveryFacade.searchTracks(query, source)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            emptyList()
        }
        loading = false
    }

    LyraModalSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        title = stringResource(R.string.playlist_add_tracks_to, playlist.title),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = spacing.pageGutter)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(spacing.space3),
        ) {
            LyraSearchField(
                query = query,
                onQueryChange = { query = it },
                placeholder = stringResource(R.string.search_placeholder),
            )
            if (sources.size > 1) {
                val selectedOption = sources.firstOrNull { it.first == source } ?: sources.first()
                LyraSegmentedRow(
                    options = sources,
                    selected = selectedOption,
                    onSelect = { source = it.first },
                    labelOf = { stringResource(it.second) },
                )
            }
            if (loading) {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth(),
                    color = colors.interactiveAccent,
                    trackColor = colors.surfaceHigh,
                )
            }
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 240.dp, max = 520.dp),
                verticalArrangement = Arrangement.spacedBy(spacing.space1),
            ) {
                items(results, key = { it.id }) { track ->
                    val done = track.id in added
                    val busy = adding == track.id
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = spacing.space1),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        LyraArtworkFrame(
                            imageModel = track.imageUrl,
                            contentDescription = track.title,
                            size = spacing.artList,
                            shape = LyraShapes.ArtworkSmall,
                            targetSize = SmartImageCompactListTargetSize,
                        )
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .padding(horizontal = spacing.space3),
                        ) {
                            Text(
                                text = track.title,
                                style = typography.titleCard,
                                color = colors.primaryText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = track.subtitle,
                                style = typography.bodySecondary,
                                color = colors.secondaryText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (busy) {
                            CircularProgressIndicator(
                                modifier = Modifier
                                    .padding(spacing.space3)
                                    .size(spacing.iconMedium),
                                strokeWidth = 2.dp,
                                color = colors.interactiveAccent,
                            )
                        } else {
                            LyraIconButton(
                                icon = if (done) LyraIcons.Check else LyraIcons.Add,
                                contentDescription = stringResource(R.string.playlist_add_tracks),
                                enabled = !done && adding == null,
                                containerColor = if (done) colors.interactiveAccent else colors.surfaceHigh,
                                contentColor = if (done) colors.onInteractiveAccent else colors.primaryText,
                                onClick = {
                                    if (!remote) {
                                        onAddLocal(listOf(track))
                                        added = added + track.id
                                    } else {
                                        adding = track.id
                                        scope.launch {
                                            try {
                                                onAddRemote(listOf(track))
                                                added = added + track.id
                                            } catch (cancelled: CancellationException) {
                                                throw cancelled
                                            } catch (failure: Exception) {
                                                accountFacade.showMessage(failure.message ?: failed)
                                            } finally {
                                                adding = null
                                            }
                                        }
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}
