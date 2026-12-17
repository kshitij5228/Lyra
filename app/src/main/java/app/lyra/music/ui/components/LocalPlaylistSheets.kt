package app.lyra.music.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.lyra.music.R
import app.lyra.music.data.Music
import app.lyra.music.data.MusicKind
import app.lyra.music.data.MusicSource
import app.lyra.music.data.source
import app.lyra.music.ui.state.LyraModelAccountAndSettingsFacade
import app.lyra.music.ui.state.LyraModelLibraryFacade
import app.lyra.music.ui.theme.LyraIcons
import app.lyra.music.ui.theme.LyraShapes
import app.lyra.music.ui.theme.LyraTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** The small marker that tells a device-only playlist from a Spotify one. */
@Composable
fun LocalBadge(modifier: Modifier = Modifier) {
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    val spacing = LyraTheme.spacing
    Surface(
        modifier = modifier,
        color = colors.surfaceHigh,
        contentColor = colors.primaryText,
        shape = LyraShapes.Pill,
    ) {
        Text(
            text = stringResource(R.string.badge_local),
            modifier = Modifier.padding(horizontal = spacing.space2, vertical = spacing.space1),
            style = typography.studioLabel,
            fontWeight = FontWeight.Bold,
        )
    }
}

@Composable
fun PlaylistNameDialog(title: String, initial: String = "", onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var name by remember { mutableStateOf(initial) }
    LyraDialog(
        title = title,
        confirmLabel = stringResource(R.string.action_save),
        confirmEnabled = name.isNotBlank(),
        onConfirm = { onConfirm(name) },
        onDismissRequest = onDismiss,
        dismissLabel = stringResource(R.string.action_cancel),
        extraContent = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                singleLine = true,
                label = { Text(stringResource(R.string.playlist_name)) },
                modifier = Modifier.fillMaxWidth(),
            )
        },
    )
}

/** Chooses the playlist that receives [item]: a track, an album, an artist or a playlist. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddToLocalPlaylistSheet(
    item: Music,
    libraryFacade: LyraModelLibraryFacade,
    accountFacade: LyraModelAccountAndSettingsFacade,
    onDismiss: () -> Unit,
) {
    val playlists by libraryFacade.localPlaylists.collectAsStateWithLifecycle()
    val library by libraryFacade.library.collectAsStateWithLifecycle()
    val addedMessage = stringResource(R.string.playlist_added)
    val scope = rememberCoroutineScope()
    var username by remember { mutableStateOf<String?>(null) }
    var adding by remember { mutableStateOf(false) }
    LaunchedEffect(accountFacade) { username = accountFacade.spotifyUsername() }

    val accountPlaylists = library.content?.playlists.orEmpty().filter {
        username == null || it.ownerUsername.isNullOrBlank() || it.ownerUsername == username
    }
    val youTubeEditable by libraryFacade.youTubeEditable.collectAsStateWithLifecycle()
    val youTubeAll by libraryFacade.youTubePlaylists.collectAsStateWithLifecycle()
    val youTubePlaylists = youTubeAll.filter {
        it.id != item.id && (it.id in youTubeEditable || libraryFacade.youTubePlaylistOwned(it) || it.ownerUsername.isNullOrBlank())
    }
    var creating by remember { mutableStateOf(false) }

    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    val spacing = LyraTheme.spacing

    LyraModalSheet(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.playlist_add_to),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = spacing.pageGutter)
                .navigationBarsPadding(),
        ) {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(spacing.space2)) {
                item(key = "new", contentType = "create_playlist") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(LyraShapes.Control)
                            .clickable { creating = true }
                            .padding(spacing.space3),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier.size(44.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(LyraIcons.Add, null, tint = colors.interactiveAccent)
                        }
                        Text(
                            text = stringResource(R.string.spotify_playlist_new),
                            modifier = Modifier.padding(start = spacing.space3),
                            style = typography.titleCompact,
                            color = colors.primaryText,
                        )
                    }
                }
                items(
                    items = accountPlaylists,
                    key = { "sp_${it.id}" },
                    contentType = { "spotify_playlist" },
                ) { playlist ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(LyraShapes.Control)
                            .clickable(enabled = !adding) {
                                adding = true
                                scope.launch {
                                    try {
                                        libraryFacade.addTracksToSpotifyPlaylist(playlist, item)
                                        libraryFacade.notifySpotifyPlaylistChanged(playlist)
                                        accountFacade.showMessage(addedMessage)
                                        onDismiss()
                                    } catch (cancelled: CancellationException) {
                                        throw cancelled
                                    } catch (failure: Exception) {
                                        accountFacade.showMessage(failure.message.orEmpty())
                                    } finally {
                                        adding = false
                                    }
                                }
                            }
                            .padding(spacing.space3),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        SmartImage(
                            model = playlist.imageUrl,
                            contentDescription = null,
                            shape = LyraShapes.ArtworkCard,
                            targetSize = SmartImageCompactListTargetSize,
                            modifier = Modifier.size(44.dp),
                        )
                        Text(
                            text = playlist.title,
                            modifier = Modifier
                                .weight(1f)
                                .padding(horizontal = spacing.space3),
                            style = typography.bodyPrimary,
                            color = colors.primaryText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = stringResource(R.string.search_source_spotify),
                            style = typography.studioLabel,
                            color = colors.secondaryText,
                        )
                    }
                }
                items(
                    items = youTubePlaylists,
                    key = { "ytm_${it.id}" },
                    contentType = { "youtube_playlist" },
                ) { playlist ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(LyraShapes.Control)
                            .clickable(enabled = !adding) {
                                adding = true
                                scope.launch {
                                    try {
                                        libraryFacade.addTracksToYouTubePlaylist(playlist, item)
                                        accountFacade.showMessage(addedMessage)
                                        onDismiss()
                                    } catch (cancelled: CancellationException) {
                                        throw cancelled
                                    } catch (failure: Exception) {
                                        accountFacade.showMessage(failure.message.orEmpty())
                                    } finally {
                                        adding = false
                                    }
                                }
                            }
                            .padding(spacing.space3),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        SmartImage(
                            model = playlist.imageUrl,
                            contentDescription = null,
                            shape = LyraShapes.ArtworkCard,
                            targetSize = SmartImageCompactListTargetSize,
                            modifier = Modifier.size(44.dp),
                        )
                        Text(
                            text = playlist.title,
                            modifier = Modifier
                                .weight(1f)
                                .padding(horizontal = spacing.space3),
                            style = typography.bodyPrimary,
                            color = colors.primaryText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = stringResource(R.string.search_source_youtube),
                            style = typography.studioLabel,
                            color = colors.secondaryText,
                        )
                    }
                }
                items(
                    items = playlists,
                    key = { "loc_${it.id}" },
                    contentType = { "local_playlist" },
                ) { playlist ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(LyraShapes.Control)
                            .clickable {
                                libraryFacade.addToLocalPlaylist(playlist.id, item)
                                onDismiss()
                            }
                            .padding(spacing.space3),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        SmartImage(
                            model = playlist.asMusic().imageUrl,
                            contentDescription = null,
                            shape = LyraShapes.ArtworkCard,
                            contentScale = ContentScale.Crop,
                            targetSize = SmartImageCompactListTargetSize,
                            modifier = Modifier.size(44.dp),
                        )
                        Text(
                            text = playlist.name,
                            modifier = Modifier
                                .weight(1f)
                                .padding(horizontal = spacing.space3),
                            style = typography.titleCompact,
                            color = colors.primaryText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        LocalBadge()
                    }
                }
            }
            Spacer(Modifier.size(spacing.space4))
        }
    }
    if (creating) {
        SpotifyPlaylistEditor(
            libraryFacade = libraryFacade,
            accountFacade = accountFacade,
            initialItem = item,
            onDismiss = {
                creating = false
                onDismiss()
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlaylistSortBottomSheet(
    options: List<Pair<app.lyra.music.ui.viewmodel.PlaylistSort, Int>>,
    selected: app.lyra.music.ui.viewmodel.PlaylistSort,
    onDismiss: () -> Unit,
    onSelected: (app.lyra.music.ui.viewmodel.PlaylistSort) -> Unit,
) {
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    val spacing = LyraTheme.spacing
    LyraModalSheet(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.playlist_sort),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = spacing.pageGutter)
                .padding(bottom = spacing.space4)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(spacing.space2),
        ) {
            options.forEach { (option, labelRes) ->
                val isSelected = option == selected
                app.lyra.music.ui.components.LyraCard(
                    modifier = Modifier.fillMaxWidth(),
                    shape = LyraShapes.Control,
                    containerColor = if (isSelected) colors.tonalAccentContainer else colors.surfaceLow,
                    borderColor = if (isSelected) colors.interactiveAccent else colors.hairline,
                    onClick = { onSelected(option) },
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = spacing.space4, vertical = spacing.space3),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(labelRes),
                            style = typography.bodyPrimary,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (isSelected) colors.onTonalAccentContainer else colors.primaryText,
                            modifier = Modifier.weight(1f),
                        )
                        if (isSelected) {
                            Icon(
                                imageVector = LyraIcons.Check,
                                contentDescription = stringResource(R.string.common_selected),
                                tint = colors.interactiveAccent,
                            )
                        }
                    }
                }
            }
        }
    }
}
