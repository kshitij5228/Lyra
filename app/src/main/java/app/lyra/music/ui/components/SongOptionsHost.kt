package app.lyra.music.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import app.lyra.music.data.Music
import app.lyra.music.data.MusicKind
import app.lyra.music.data.model.Song
import app.lyra.music.data.model.toMusic
import app.lyra.music.data.model.toSong
import app.lyra.music.ui.navigation.openMusic
import app.lyra.music.ui.state.LyraModelAccountAndSettingsFacade
import app.lyra.music.ui.state.LyraModelLibraryFacade
import app.lyra.music.ui.state.PlayerViewModelPlaybackFacade

/** The track sheet, wired for screens outside the player. */
@Composable
fun SongOptionsHost(
    playbackFacade: PlayerViewModelPlaybackFacade,
    libraryFacade: LyraModelLibraryFacade,
    accountFacade: LyraModelAccountAndSettingsFacade,
    navController: NavController,
    selected: Song?,
    context: List<Song>,
    queueName: String,
    onRemoveFromPlaylist: (() -> Unit)? = null,
    onRemoveFromDial: (() -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    val song = selected ?: return
    val saved by libraryFacade.favorites.collectAsStateWithLifecycle()
    val isFavorite = song.id in saved
    SongInfoBottomSheet(
        song = song.copy(isFavorite = isFavorite),
        isFavorite = isFavorite,
        playbackFacade = playbackFacade,
        libraryFacade = libraryFacade,
        accountFacade = accountFacade,
        onToggleFavorite = { playbackFacade.toggleFavoriteSong(song) },
        onDismiss = onDismiss,
        onPlaySong = {
            val queue = context.ifEmpty { listOf(song) }
            if (queue.size <= 1) playbackFacade.playTrack(song.toMusic()) else playbackFacade.playSongs(queue, song, queueName)
        },
        onAddToQueue = { playbackFacade.addSongToQueue(song) },
        onAddNextToQueue = { playbackFacade.addSongNextToQueue(song) },
        onNavigateToAlbum = { onDismiss(); playbackFacade.openAlbumOf(song) },
        onNavigateToArtist = { onDismiss(); playbackFacade.openArtistOf(song) },
        onStartRadio = { onDismiss(); playbackFacade.startRadio(song.toMusic()) { navController.openMusic(playbackFacade, it) } },
        onRemoveFromPlaylist = onRemoveFromPlaylist,
        onRemoveFromDial = onRemoveFromDial,
    )
}

/** The long-press menu of any library element: a track menu, or its album/artist/playlist menu. */
@Composable
fun MusicOptionsHost(
    playbackFacade: PlayerViewModelPlaybackFacade,
    libraryFacade: LyraModelLibraryFacade,
    accountFacade: LyraModelAccountAndSettingsFacade,
    navController: NavController,
    selected: Music?,
    onRemoveFromDial: (() -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    val item = selected ?: return
    if (item.kind == MusicKind.Track) {
        val song = item.toSong()
        SongOptionsHost(
            playbackFacade = playbackFacade,
            libraryFacade = libraryFacade,
            accountFacade = accountFacade,
            navController = navController,
            selected = song,
            context = listOf(song),
            queueName = item.title,
            onRemoveFromPlaylist = null,
            onRemoveFromDial = onRemoveFromDial,
            onDismiss = onDismiss,
        )
    } else {
        EntityOptionsSheet(
            item = item,
            playbackFacade = playbackFacade,
            libraryFacade = libraryFacade,
            accountFacade = accountFacade,
            onOpen = { navController.openMusic(playbackFacade, item) },
            onStartRadio = { onDismiss(); playbackFacade.startRadio(item) { navController.openMusic(playbackFacade, it) } },
            onRemoveFromDial = onRemoveFromDial,
            onDismiss = onDismiss,
        )
    }
}
