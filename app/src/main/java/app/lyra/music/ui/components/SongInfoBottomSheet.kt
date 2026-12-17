package app.lyra.music.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.Surface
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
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
import app.lyra.music.data.isLocalPlaylist
import app.lyra.music.data.isLocalPlaylist
import app.lyra.music.data.model.Song
import app.lyra.music.data.model.toMusic
import app.lyra.music.ui.components.subcomps.TightWrapText
import app.lyra.music.ui.state.LyraModelAccountAndSettingsFacade
import app.lyra.music.ui.state.LyraModelLibraryFacade
import app.lyra.music.ui.state.PlayerViewModelPlaybackFacade
import app.lyra.music.ui.utils.shareMusic
import app.lyra.music.ui.utils.spotifyShareUrl
import app.lyra.music.ui.theme.LyraIcons
import app.lyra.music.ui.theme.LyraShapes
import app.lyra.music.ui.theme.LyraTheme
import app.lyra.music.utils.formatDuration
import kotlinx.coroutines.launch
import racra.compose.smooth_corner_rect_library.AbsoluteSmoothCornerShape


@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun SongInfoBottomSheet(
    song: Song,
    isFavorite: Boolean,
    playbackFacade: PlayerViewModelPlaybackFacade,
    libraryFacade: LyraModelLibraryFacade,
    accountFacade: LyraModelAccountAndSettingsFacade,
    onToggleFavorite: () -> Unit,
    onDismiss: () -> Unit,
    onPlaySong: () -> Unit,
    onAddToQueue: () -> Unit,
    onAddNextToQueue: () -> Unit,
    onNavigateToAlbum: () -> Unit,
    onNavigateToArtist: () -> Unit,
    onStartRadio: () -> Unit,
    removeFromListTrigger: (() -> Unit)? = null,
    onRemoveFromPlaylist: (() -> Unit)? = null,
    onRemoveFromDial: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val colors = LyraTheme.colors
    val spacing = LyraTheme.spacing
    val infoShape = LyraShapes.Card
    val discovery by accountFacade.discovery.collectAsStateWithLifecycle()
    // Likes and radios are Spotify features: they need a Spotify track and an account.
    val spotifyPages = song.source == app.lyra.music.data.MusicSource.Spotify && discovery.spotifyEnabled
    // Albums and artists open on Spotify with an account, on YouTube Music otherwise (issue #8).
    val catalogPages = !song.isLocal
    LyraModalSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = spacing.pageGutter)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(spacing.space3),
        ) {
            OptionsSheetHeader(song.albumArtUriString, song.title, song.displayArtist)
            Row1Actions(
                isFavorite = isFavorite,
                onPlaySong = { onPlaySong(); onDismiss() },
                // YouTube Music tracks are liked on the device (and on the Google account when there is one).
                onToggleFavorite = if (spotifyPages || song.source == app.lyra.music.data.MusicSource.YouTubeMusic) onToggleFavorite else null,
                onShareClick = if (song.isLocal) null else ({ context.shareMusic(song.toMusic()) }),
                playButtonShape = LyraShapes.Pill,
                evenCornerRadiusElems = 26.dp,
            )
            Row2Actions(onAddToQueue = onAddToQueue, onAddNextToQueue = onAddNextToQueue)
            UpgradeQualityButton(song.id, onDismiss)
            RadioAndPinRow(
                item = song.toMusic(),
                playbackFacade = playbackFacade,
                libraryFacade = libraryFacade,
                accountFacade = accountFacade,
                onStartRadio = if (spotifyPages) onStartRadio else null,
            )
            onRemoveFromPlaylist?.let { remove ->
                LyraButton(
                    text = stringResource(R.string.playlist_remove_track),
                    onClick = { remove(); onDismiss() },
                    modifier = Modifier.fillMaxWidth(),
                    size = LyraButtonSize.Medium,
                    style = LyraButtonStyle.Ghost,
                )
            }
            onRemoveFromDial?.let { remove ->
                LyraButton(
                    text = stringResource(R.string.home_dial_remove),
                    onClick = { remove(); onDismiss() },
                    modifier = Modifier.fillMaxWidth(),
                    size = LyraButtonSize.Medium,
                    style = LyraButtonStyle.Ghost,
                )
            }
            LyraCard(shape = LyraShapes.Card) {
                SongInfoSegmentedListItem(
                    headline = stringResource(R.string.song_info_duration_label),
                    supporting = formatDuration(song.duration),
                    icon = LyraIcons.Schedule,
                    iconDescription = stringResource(R.string.song_info_duration_label),
                    shape = infoShape,
                )
                HorizontalDivider(color = colors.hairline)
                SongInfoSegmentedListItem(
                    headline = stringResource(R.string.song_info_album_label),
                    supporting = song.album.ifBlank { stringResource(R.string.open_album) },
                    icon = LyraIcons.Album,
                    iconDescription = stringResource(R.string.song_info_album_label),
                    shape = infoShape,
                    onClick = if (catalogPages) onNavigateToAlbum else null,
                )
                HorizontalDivider(color = colors.hairline)
                SongInfoSegmentedListItem(
                    headline = stringResource(R.string.song_info_artist_label),
                    supporting = song.displayArtist,
                    icon = LyraIcons.Person,
                    iconDescription = stringResource(R.string.song_info_artist_label),
                    shape = infoShape,
                    onClick = if (catalogPages) onNavigateToArtist else null,
                )
            }
            if (removeFromListTrigger != null) {
                LyraButton(
                    text = stringResource(R.string.remove_from_queue),
                    onClick = removeFromListTrigger,
                    modifier = Modifier.fillMaxWidth(),
                    size = LyraButtonSize.Medium,
                    style = LyraButtonStyle.Ghost,
                )
            }
            Spacer(Modifier.height(spacing.space3))
        }
    }
}

/** For the playing track while it is on YouTube Music's copy: look for a better one now. */
@Composable
private fun UpgradeQualityButton(songId: String, onDismiss: () -> Unit) {
    val offerable by app.lyra.music.playback.LosslessUpgrade.offerable.collectAsStateWithLifecycle()
    val searching by app.lyra.music.playback.LosslessUpgrade.searching.collectAsStateWithLifecycle()
    if (offerable != songId) return
    val looking = searching == songId
    LyraButton(
        text = stringResource(if (looking) R.string.upgrade_searching else R.string.upgrade_quality),
        onClick = { app.lyra.music.playback.LosslessUpgrade.askByHand(songId); onDismiss() },
        modifier = Modifier.fillMaxWidth(),
        leadingIcon = LyraIcons.HighQuality,
        enabled = !looking,
        style = LyraButtonStyle.Tonal,
    )
}

@Composable
private fun OptionsSheetHeader(artwork: String?, title: String, subtitle: String, artShape: Shape = LyraShapes.ArtworkCard) {
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    val spacing = LyraTheme.spacing
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 72.dp),
        horizontalArrangement = Arrangement.spacedBy(spacing.space4),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SmartImage(
            model = artwork,
            contentDescription = stringResource(R.string.common_album_art),
            shape = artShape,
            modifier = Modifier.size(72.dp).border(spacing.hairline, colors.artworkHairline, artShape),
            contentScale = ContentScale.Crop,
        )
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                style = typography.headlineSection,
                color = colors.primaryText,
                fontWeight = FontWeight.Bold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle.isNotBlank()) Text(
                text = subtitle,
                modifier = Modifier.padding(top = spacing.space1),
                style = typography.bodySecondary,
                color = colors.secondaryText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun RadioAndPinRow(
    item: Music,
    playbackFacade: PlayerViewModelPlaybackFacade,
    libraryFacade: LyraModelLibraryFacade,
    accountFacade: LyraModelAccountAndSettingsFacade,
    onStartRadio: (() -> Unit)?,
) {
    val spacing = LyraTheme.spacing
    val pins by libraryFacade.pins.collectAsStateWithLifecycle()
    val isPinned = pins.any { it.id == item.id }
    val downloads by libraryFacade.downloadCollections.collectAsStateWithLifecycle()
    val preparations by libraryFacade.downloadPreparations.collectAsStateWithLifecycle()
    val isLocal = app.lyra.music.data.isLocalTrackId(item.id)
    if (!isLocal) {
        val entry = downloads[item.id]
        LyraButton(
            text = when {
                item.id in preparations -> stringResource(R.string.download_cancel)
                entry == null -> stringResource(R.string.download_action)
                entry.failed -> stringResource(R.string.download_cancel)
                entry.isComplete -> stringResource(R.string.download_remove)
                else -> stringResource(R.string.download_progress, entry.percent.toInt().coerceAtLeast(0))
            },
            onClick = { playbackFacade.toggleDownloadItem(item) },
            modifier = Modifier.fillMaxWidth(),
            leadingIcon = if (entry?.isComplete == true) LyraIcons.Downloaded else LyraIcons.Download,
            style = LyraButtonStyle.Tonal,
        )
    }
    var addingToPlaylist by remember { mutableStateOf(false) }
    if (addingToPlaylist) AddToLocalPlaylistSheet(item, libraryFacade, accountFacade) { addingToPlaylist = false }
    LyraButton(
        text = stringResource(R.string.playlist_add_to),
        onClick = { addingToPlaylist = true },
        modifier = Modifier.fillMaxWidth(),
        leadingIcon = LyraIcons.PlaylistAdd,
        style = LyraButtonStyle.Tonal,
    )
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(spacing.space3)) {
        if (onStartRadio != null) LyraButton(
            text = stringResource(R.string.radio),
            onClick = onStartRadio,
            modifier = Modifier.weight(1f),
            leadingIcon = LyraIcons.Radio,
            size = LyraButtonSize.Medium,
            style = LyraButtonStyle.Tonal,
        )
        LyraButton(
            text = if (isPinned) stringResource(R.string.pin_remove) else stringResource(R.string.pin_add),
            onClick = { playbackFacade.togglePin(item) },
            modifier = Modifier.weight(if (onStartRadio != null) 1.4f else 1f),
            leadingIcon = if (isPinned) LyraIcons.Pin else LyraIcons.PinOutline,
            size = LyraButtonSize.Medium,
            style = LyraButtonStyle.Tonal,
        )
    }
}

/** The same menu as a track, for an album, artist or playlist of the library. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun EntityOptionsSheet(
    item: Music,
    playbackFacade: PlayerViewModelPlaybackFacade,
    libraryFacade: LyraModelLibraryFacade,
    accountFacade: LyraModelAccountAndSettingsFacade,
    onOpen: () -> Unit,
    onStartRadio: () -> Unit,
    onRemoveFromDial: (() -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val spacing = LyraTheme.spacing
    val saved by libraryFacade.favorites.collectAsStateWithLifecycle()
    val isLiked = item.id == libraryFacade.likedSongsItem.id
    val canSave = item.kind == MusicKind.Album || item.kind == MusicKind.Artist
    LyraModalSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = spacing.pageGutter)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(spacing.space3),
        ) {
            OptionsSheetHeader(
                artwork = item.imageUrl,
                title = item.title,
                subtitle = item.subtitle.ifBlank { item.kind.label },
                artShape = if (item.kind == MusicKind.Artist) CircleShape else LyraShapes.ArtworkCard,
            )
            Row1Actions(
                isFavorite = item.id in saved,
                onPlaySong = { playbackFacade.playItem(item); onDismiss() },
                onToggleFavorite = if (canSave) ({ libraryFacade.toggleFavorite(item) }) else null,
                onShareClick = if (item.spotifyShareUrl() != null) ({ context.shareMusic(item) }) else null,
                playButtonShape = LyraShapes.Pill,
                evenCornerRadiusElems = 26.dp,
            )
            Row2Actions(
                onAddToQueue = { playbackFacade.addItemToQueue(item); onDismiss() },
                onAddNextToQueue = { playbackFacade.addItemNextToQueue(item); onDismiss() },
            )
            LyraButton(
                text = stringResource(R.string.common_shuffle),
                onClick = { playbackFacade.shuffleItem(item); onDismiss() },
                modifier = Modifier.fillMaxWidth(),
                leadingIcon = LyraIcons.Shuffle,
                style = LyraButtonStyle.Tonal,
            )
            RadioAndPinRow(item, playbackFacade, libraryFacade, accountFacade, if (isLiked || item.id.startsWith("local:")) null else onStartRadio)
            LyraButton(
                text = when (item.kind) {
                    MusicKind.Artist -> stringResource(R.string.open_artist)
                    MusicKind.Album -> stringResource(R.string.open_album)
                    else -> stringResource(R.string.open_playlist)
                },
                onClick = { onDismiss(); onOpen() },
                modifier = Modifier.fillMaxWidth(),
                leadingIcon = when (item.kind) {
                    MusicKind.Artist -> LyraIcons.Person
                    MusicKind.Album -> LyraIcons.Album
                    else -> LyraIcons.Queue
                },
                style = LyraButtonStyle.Tonal,
            )
            if (item.kind == MusicKind.Playlist) {
                val library by libraryFacade.library.collectAsStateWithLifecycle()
                val discovery by accountFacade.discovery.collectAsStateWithLifecycle()
                val export = rememberPlaylistCsvExport(libraryFacade)
                var deleting by remember { mutableStateOf(false) }
                val youTubePlaylists by libraryFacade.youTubePlaylists.collectAsStateWithLifecycle()
                val inLibrary = item.isLocalPlaylist || (discovery.spotifyEnabled && item.id.startsWith("spotify:playlist:") &&
                    library.content?.playlists?.any { it.id == item.id } == true) || youTubePlaylists.any { it.id == item.id }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(spacing.space3)) {
                    LyraButton(
                        text = stringResource(R.string.playlist_export_csv_short),
                        onClick = { export(item) },
                        modifier = Modifier.weight(1f),
                        leadingIcon = LyraIcons.TableChart,
                        size = LyraButtonSize.Medium,
                        style = LyraButtonStyle.Tonal,
                    )
                    if (inLibrary) LyraButton(
                        text = stringResource(R.string.action_delete),
                        onClick = { deleting = true },
                        modifier = Modifier.weight(1f),
                        leadingIcon = LyraIcons.Delete,
                        size = LyraButtonSize.Medium,
                        style = LyraButtonStyle.Destructive,
                    )
                }
                if (deleting) DeletePlaylistDialog(libraryFacade, item, onDismiss = { deleting = false; onDismiss() })
            }
            onRemoveFromDial?.let { remove ->
                LyraButton(
                    text = stringResource(R.string.home_dial_remove),
                    onClick = { remove(); onDismiss() },
                    modifier = Modifier.fillMaxWidth(),
                    size = LyraButtonSize.Medium,
                    style = LyraButtonStyle.Ghost,
                )
            }
            Spacer(Modifier.height(spacing.space3))
        }
    }
}

@Composable
private fun SongInfoSegmentedListItem(
    headline: String,
    supporting: String,
    icon: ImageVector,
    iconDescription: String,
    shape: Shape,
    onClick: (() -> Unit)? = null,
) {
    val modifier = Modifier
        .fillMaxWidth()
        .let { baseModifier ->
            if (onClick != null) {
                baseModifier.clickable(onClick = onClick)
            } else {
                baseModifier
            }
        }

    Surface(
        modifier = modifier,
        shape = shape,
        color = Color.Transparent,
    ) {
        ListItem(
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            headlineContent = { Text(headline) },
            supportingContent = { Text(supporting) },
            leadingContent = {
                Icon(
                    imageVector = icon,
                    contentDescription = iconDescription,
                )
            }
        )
    }
}

@Composable
private fun Row1Actions(
    isFavorite: Boolean,
    onPlaySong: () -> Unit,
    onToggleFavorite: (() -> Unit)?,
    onShareClick: (() -> Unit)?,
    playButtonShape: Shape,
    evenCornerRadiusElems: androidx.compose.ui.unit.Dp
) {
    val coroutineScope = androidx.compose.runtime.rememberCoroutineScope()
    var clickPending by remember { mutableStateOf(false) }

    val playInteractionSource = remember { MutableInteractionSource() }
    val isPlayPressed by playInteractionSource.collectIsPressedAsState()
    var playVisualPressed by remember { mutableStateOf(false) }
    LaunchedEffect(isPlayPressed) {
        if (isPlayPressed) {
            playVisualPressed = true
        } else {
            kotlinx.coroutines.delay(180)
            playVisualPressed = false
        }
    }

    val favoriteInteractionSource = remember { MutableInteractionSource() }
    val isFavoritePressed by favoriteInteractionSource.collectIsPressedAsState()
    var favoriteVisualPressed by remember { mutableStateOf(false) }
    LaunchedEffect(isFavoritePressed) {
        if (isFavoritePressed) {
            favoriteVisualPressed = true
        } else {
            kotlinx.coroutines.delay(180)
            favoriteVisualPressed = false
        }
    }

    val shareInteractionSource = remember { MutableInteractionSource() }
    val isSharePressed by shareInteractionSource.collectIsPressedAsState()
    var shareVisualPressed by remember { mutableStateOf(false) }
    LaunchedEffect(isSharePressed) {
        if (isSharePressed) {
            shareVisualPressed = true
        } else {
            kotlinx.coroutines.delay(180)
            shareVisualPressed = false
        }
    }

    val pressSpec = spring<Float>(
        dampingRatio = 0.8f,
        stiffness = 300f
    )

    val pressFractionPlay by animateFloatAsState(
        targetValue = if (playVisualPressed) 1f else 0f,
        animationSpec = pressSpec,
        label = "PlayPressFraction"
    )
    val pressFractionFavorite by animateFloatAsState(
        targetValue = if (favoriteVisualPressed) 1f else 0f,
        animationSpec = pressSpec,
        label = "FavoritePressFraction"
    )
    val pressFractionShare by animateFloatAsState(
        targetValue = if (shareVisualPressed) 1f else 0f,
        animationSpec = pressSpec,
        label = "SharePressFraction"
    )

    val weightPlay = (0.5f + 0.08f * pressFractionPlay - 0.05f * pressFractionFavorite - 0.05f * pressFractionShare).coerceAtLeast(0.1f)
    val weightFavorite = (0.25f + 0.08f * pressFractionFavorite - 0.04f * pressFractionPlay - 0.03f * pressFractionShare).coerceAtLeast(0.05f)
    val weightShare = (0.25f + 0.08f * pressFractionShare - 0.04f * pressFractionPlay - 0.03f * pressFractionFavorite).coerceAtLeast(0.05f)

    val colors = LyraTheme.colors
    // Local favorite button animations
    val favoriteButtonCornerRadius by animateDpAsState(
        targetValue = if (isFavorite) evenCornerRadiusElems else 60.dp,
        animationSpec = tween(durationMillis = 300), label = "FavoriteCornerAnimation"
    )
    val favoriteButtonContainerColor by animateColorAsState(
        targetValue = if (isFavorite) colors.interactiveAccent else colors.surfaceHigh,
        animationSpec = tween(durationMillis = 300), label = "FavoriteContainerColorAnimation"
    )
    val favoriteButtonContentColor by animateColorAsState(
        targetValue = if (isFavorite) colors.onInteractiveAccent else colors.primaryText,
        animationSpec = tween(durationMillis = 300), label = "FavoriteContentColorAnimation"
    )

    val favoriteButtonShape = remember(favoriteButtonCornerRadius) {
        AbsoluteSmoothCornerShape(
            cornerRadiusTR = favoriteButtonCornerRadius, smoothnessAsPercentBR = 60, cornerRadiusBR = favoriteButtonCornerRadius,
            smoothnessAsPercentTL = 60, cornerRadiusTL = favoriteButtonCornerRadius, smoothnessAsPercentBL = 60,
            cornerRadiusBL = favoriteButtonCornerRadius, smoothnessAsPercentTR = 60
        )
    }

    val spacing = LyraTheme.spacing
    val typography = LyraTheme.typography
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(spacing.space3)
    ) {
        FilledTonalButton(
            modifier = Modifier
                .weight(weightPlay)
                .heightIn(min = 80.dp),
            colors = ButtonDefaults.filledTonalButtonColors(
                containerColor = colors.interactiveAccent,
                contentColor = colors.onInteractiveAccent,
            ),
            contentPadding = PaddingValues(horizontal = spacing.space3),
            shape = playButtonShape,
            interactionSource = playInteractionSource,
            onClick = {
                if (clickPending) return@FilledTonalButton
                clickPending = true
                playVisualPressed = true
                coroutineScope.launch {
                    kotlinx.coroutines.delay(180)
                    playVisualPressed = false
                    clickPending = false
                    onPlaySong()
                }
            }
        ) {
            Icon(
                LyraIcons.Play,
                contentDescription = stringResource(R.string.song_info_cd_play),
            )
            Spacer(Modifier.width(spacing.space2))
            TightWrapText(
                text = stringResource(R.string.song_info_action_play),
                modifier = Modifier.padding(end = 4.dp),
                overflow = TextOverflow.Ellipsis,
                maxLines = 2,
                lineHeight = typography.titleCard.lineHeight,
                style = typography.headlineSection,
            )
        }

        if (onToggleFavorite != null) FilledIconButton(
            modifier = Modifier
                .weight(weightFavorite)
                .fillMaxHeight(),
            onClick = {
                if (clickPending) return@FilledIconButton
                clickPending = true
                favoriteVisualPressed = true
                coroutineScope.launch {
                    kotlinx.coroutines.delay(180)
                    favoriteVisualPressed = false
                    clickPending = false
                    onToggleFavorite()
                }
            },
            shape = favoriteButtonShape,
            interactionSource = favoriteInteractionSource,
            colors = IconButtonDefaults.filledIconButtonColors(
                containerColor = favoriteButtonContainerColor,
                contentColor = favoriteButtonContentColor
            )
        ) {
            Icon(
                modifier = Modifier.size(FloatingActionButtonDefaults.LargeIconSize),
                imageVector = if (isFavorite) LyraIcons.Favorite else LyraIcons.FavoriteOutline,
                contentDescription = stringResource(
                    if (isFavorite) R.string.song_info_cd_remove_from_favorites else R.string.song_info_cd_add_to_favorites
                )
            )
        }

        if (onShareClick != null) FilledTonalIconButton(
            modifier = Modifier
                .weight(weightShare)
                .fillMaxHeight(),
            onClick = {
                if (clickPending) return@FilledTonalIconButton
                clickPending = true
                shareVisualPressed = true
                coroutineScope.launch {
                    kotlinx.coroutines.delay(180)
                    shareVisualPressed = false
                    clickPending = false
                    onShareClick()
                }
            },
            shape = CircleShape,
            colors = IconButtonDefaults.filledTonalIconButtonColors(
                containerColor = colors.surfaceHigh,
                contentColor = colors.primaryText,
            ),
            interactionSource = shareInteractionSource
        ) {
            Icon(
                modifier = Modifier.size(FloatingActionButtonDefaults.LargeIconSize),
                imageVector = LyraIcons.Share,
                contentDescription = stringResource(R.string.song_info_cd_share_song_file)
            )
        }
    }
}

@Composable
private fun Row2Actions(
    onAddToQueue: () -> Unit,
    onAddNextToQueue: () -> Unit
) {
    val coroutineScope = androidx.compose.runtime.rememberCoroutineScope()
    var clickPending by remember { mutableStateOf(false) }

    val queueInteractionSource = remember { MutableInteractionSource() }
    val isQueuePressed by queueInteractionSource.collectIsPressedAsState()
    var queueVisualPressed by remember { mutableStateOf(false) }
    LaunchedEffect(isQueuePressed) {
        if (isQueuePressed) {
            queueVisualPressed = true
        } else {
            kotlinx.coroutines.delay(180)
            queueVisualPressed = false
        }
    }

    val nextInteractionSource = remember { MutableInteractionSource() }
    val isNextPressed by nextInteractionSource.collectIsPressedAsState()
    var nextVisualPressed by remember { mutableStateOf(false) }
    LaunchedEffect(isNextPressed) {
        if (isNextPressed) {
            nextVisualPressed = true
        } else {
            kotlinx.coroutines.delay(180)
            nextVisualPressed = false
        }
    }

    val pressSpec = spring<Float>(
        dampingRatio = 0.8f,
        stiffness = 300f
    )

    val pressFractionQueue by animateFloatAsState(
        targetValue = if (queueVisualPressed) 1f else 0f,
        animationSpec = pressSpec,
        label = "QueuePressFraction"
    )
    val pressFractionNext by animateFloatAsState(
        targetValue = if (nextVisualPressed) 1f else 0f,
        animationSpec = pressSpec,
        label = "NextPressFraction"
    )

    val weightQueue = (0.6f + 0.08f * pressFractionQueue - 0.08f * pressFractionNext).coerceAtLeast(0.1f)
    val weightNext = (0.4f + 0.08f * pressFractionNext - 0.08f * pressFractionQueue).coerceAtLeast(0.1f)

    val colors = LyraTheme.colors
    val spacing = LyraTheme.spacing
    val typography = LyraTheme.typography
    val rowTonalColors = ButtonDefaults.filledTonalButtonColors(
        containerColor = colors.surfaceHigh,
        contentColor = colors.primaryText,
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(spacing.space3)
    ) {
        FilledTonalButton(
            modifier = Modifier
                .weight(weightQueue)
                .heightIn(min = 66.dp),
            colors = rowTonalColors,
            contentPadding = PaddingValues(horizontal = spacing.space3),
            shape = CircleShape,
            interactionSource = queueInteractionSource,
            onClick = {
                if (clickPending) return@FilledTonalButton
                clickPending = true
                queueVisualPressed = true
                coroutineScope.launch {
                    kotlinx.coroutines.delay(180)
                    queueVisualPressed = false
                    clickPending = false
                    onAddToQueue()
                }
            }
        ) {
            Icon(
                LyraIcons.Queue,
                contentDescription = stringResource(R.string.song_info_cd_add_to_queue),
            )
            Spacer(Modifier.width(spacing.space2))
            TightWrapText(
                text = stringResource(R.string.song_info_action_add_to_queue),
                modifier = Modifier.padding(end = 4.dp),
                overflow = TextOverflow.Ellipsis,
                maxLines = 2,
                lineHeight = typography.titleCompact.lineHeight,
            )
        }

        FilledTonalButton(
            modifier = Modifier
                .weight(weightNext)
                .heightIn(min = 66.dp),
            colors = rowTonalColors,
            contentPadding = PaddingValues(horizontal = spacing.space3),
            shape = CircleShape,
            interactionSource = nextInteractionSource,
            onClick = {
                if (clickPending) return@FilledTonalButton
                clickPending = true
                nextVisualPressed = true
                coroutineScope.launch {
                    kotlinx.coroutines.delay(180)
                    nextVisualPressed = false
                    clickPending = false
                    onAddNextToQueue()
                }
            }
        ) {
            Icon(
                LyraIcons.Queue,
                contentDescription = stringResource(R.string.song_info_cd_queue_next)
            )
            Spacer(Modifier.width(spacing.space2))
            TightWrapText(
                text = stringResource(R.string.song_info_action_queue_next),
                modifier = Modifier.padding(end = 4.dp),
                overflow = TextOverflow.Ellipsis,
                maxLines = 2,
                lineHeight = typography.titleCompact.lineHeight,
            )
        }
    }
}
