package app.lyra.music.ui.navigation

import androidx.navigation.NavController
import app.lyra.music.data.Music
import app.lyra.music.data.MusicKind
import app.lyra.music.data.youtube.YTM_PODCAST_PREFIX
import app.lyra.music.ui.state.LyraPlaybackActions
import app.lyra.music.ui.viewmodel.PlayerViewModel

/** Pure route resolver for catalog entities; returns null when tracks should start playback instead. */
internal fun resolveMusicNavigationTarget(item: Music, registeredId: Long): String? = when (item.kind) {
    MusicKind.Album -> Screen.AlbumDetail.createRoute(registeredId)
    MusicKind.Artist -> Screen.ArtistDetail.createRoute(registeredId)
    MusicKind.Playlist -> if (item.id.startsWith(YTM_PODCAST_PREFIX)) {
        Screen.PodcastDetail.createRoute(item.id.removePrefix(YTM_PODCAST_PREFIX))
    } else {
        Screen.PlaylistDetail.createRoute(item.id)
    }
    MusicKind.Radio -> Screen.PlaylistDetail.createRoute(item.id)
    MusicKind.Track -> null
}

/** Opens a music entity via the playback facade without coupling screens to [PlayerViewModel]. */
fun NavController.openMusic(playback: LyraPlaybackActions, item: Music) {
    val id = playback.registerMusic(item)
    val route = resolveMusicNavigationTarget(item, id)
    if (route != null) {
        navigateSafely(route)
    } else {
        playback.playTrack(item)
    }
}

/** Opens a Spotify entity on the screen for its kind. Tracks start playing instead. */
fun NavController.openMusic(ui: PlayerViewModel, item: Music) {
    val id = ui.register(item)
    val route = resolveMusicNavigationTarget(item, id)
    if (route != null) {
        navigateSafely(route)
    } else {
        ui.playTrack(item)
    }
}
