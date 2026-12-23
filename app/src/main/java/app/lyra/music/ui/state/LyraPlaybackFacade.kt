package app.lyra.music.ui.state

import androidx.compose.runtime.Immutable
import app.lyra.music.data.Music
import app.lyra.music.data.canvas.CanvasArtwork
import app.lyra.music.data.canvas.CanvasRepository
import app.lyra.music.data.canvas.CanvasSource
import app.lyra.music.data.model.Song
import app.lyra.music.data.preferences.AppSettings
import app.lyra.music.data.lyrics.LyricsSearchResult
import app.lyra.music.data.secrets.EasterEggId
import app.lyra.music.data.secrets.EasterEggStore
import app.lyra.music.playback.CollectionProgress
import app.lyra.music.playback.DownloadedTrack
import app.lyra.music.ui.viewmodel.BluetoothAudioDeviceState
import app.lyra.music.ui.viewmodel.ColorSchemePair
import app.lyra.music.ui.viewmodel.LyricsSearchUiState
import app.lyra.music.ui.viewmodel.PlayerSheetState
import app.lyra.music.ui.viewmodel.PlayerUiState
import app.lyra.music.ui.viewmodel.PlayerViewModel
import app.lyra.music.ui.viewmodel.PlaylistSort
import app.lyra.music.ui.viewmodel.StablePlayerState
import app.lyra.music.utils.ValidatedLyricsImport
import androidx.mediarouter.media.MediaRouter
import kotlinx.collections.immutable.ImmutableList
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Immutable playback & queue snapshot consumed by LYRA Player/MiniDock UI layers.
 * Decouples UI composables from `PlayerViewModel` and `LyraModel` internals.
 */
@Immutable
data class LyraPlaybackSnapshot(
    val stableState: StablePlayerState = StablePlayerState(),
    val uiState: PlayerUiState = PlayerUiState(),
    val sheetState: PlayerSheetState = PlayerSheetState.COLLAPSED,
    val isCurrentFavorite: Boolean = false,
    val queuedCount: Int = 0,
    val canRefreshRecommendations: Boolean = false,
    val activeTimerDisplay: String? = null,
    val isEndOfTrackTimerActive: Boolean = false,
    val lyricsSearchState: LyricsSearchUiState = LyricsSearchUiState.Idle,
    val lyricsSyncOffsetMs: Int = 0,
)

/**
 * Pure playback, queue, lyrics, and timer command contract.
 * Keeps UI components independent from ExoPlayer / `PlayerViewModel` concrete implementations
 * and naturally supports future session-level transport/queue coordination (Milestone 5 Jam).
 */
interface LyraPlaybackActions {
    fun playPause()
    fun nextTrack()
    fun previousTrack()
    fun previousTrackDirect()
    fun seekTo(positionMs: Long)
    fun setPlaybackSpeed(speed: Float)
    fun toggleShuffle()
    fun cycleRepeatMode()
    fun toggleFavorite()
    fun toggleFavoriteSong(song: Song)

    fun expandPlayer()
    fun collapsePlayer()
    fun togglePlayerExpansion()

    fun playSongs(songs: List<Song>, startSong: Song, queueTitle: String = "")
    fun playSongsShuffled(songs: List<Song>, queueTitle: String = "")
    fun showAndPlaySong(song: Song, contextSongs: List<Song>, queueName: String = "", indexInQueue: Int? = null)
    fun saveQueueAsPlaylist(name: String, songs: List<Song>)
    fun playTrack(item: Music)
    fun playItem(item: Music)
    fun shuffleItem(item: Music)
    fun registerMusic(item: Music): Long = 0L
    fun resolveEntity(id: Long): Music? = null
    fun resolveEntity(uri: String): Music? = null
    fun toggleDownloadItem(item: Music) = Unit
    fun downloadItem(item: Music) = Unit
    fun togglePin(item: Music) = Unit
    fun startRadio(item: Music, onReady: (Music) -> Unit) = Unit
    fun playlistSort(id: String): PlaylistSort = PlaylistSort.DEFAULT
    fun setPlaylistSort(id: String, sort: PlaylistSort) = Unit
    fun createLocalPlaylist(name: String, item: Music? = null) = Unit
    fun addToLocalPlaylist(playlistId: String, item: Music) = Unit

    fun addSongToQueue(song: Song)
    fun addSongNextToQueue(song: Song)
    fun addItemToQueue(item: Music)
    fun addItemNextToQueue(item: Music)
    fun removeSongFromQueue(songId: String)
    fun removeSongFromQueueAt(queueIndex: Int, songId: String)
    fun undoRemoveSongFromQueue()
    fun hideQueueItemUndoBar()
    fun reorderQueueItem(fromIndex: Int, toIndex: Int)
    fun clearQueueExceptCurrent()
    fun refreshRecommendations()
    fun dismissMiniPlayerAndShowUndo()
    fun undoDismissPlaylist()
    fun hideDismissUndoBar()

    fun loadLyricsForCurrentSong()
    fun fetchLyricsForCurrentSong(forcePicker: Boolean)
    fun searchLyricsManually(title: String, artist: String?)
    fun acceptLyricsSearchResult(result: LyricsSearchResult)
    fun importLyricsFromFile(validated: ValidatedLyricsImport)
    fun resetLyricsForCurrentSong()
    fun refreshLyricsForCurrentSong() {}
    fun resetLyricsSearchState()
    fun setLyricsSyncOffset(songId: String, offsetMs: Int)

    fun setSleepTimer(minutes: Int)
    fun setEndOfTrackTimer(enabled: Boolean)
    fun playCounted(count: Int)
    fun cancelCountedPlay()
    fun cancelSleepTimer()

    fun setTrackVolume(volume: Float)
    fun refreshCastRoutes()
    fun stopCastDiscovery() = Unit
    fun refreshLocalConnectionInfo(refreshBluetoothDevices: Boolean = false)
    fun selectRoute(route: MediaRouter.RouteInfo)
    fun disconnectCast()
    fun setRouteVolume(volume: Int)

    fun setImmersiveTemporarilyDisabled(disabled: Boolean)
    fun updateSettings(change: (AppSettings) -> AppSettings)
    fun triggerArtistNavigation(artistId: Long)
    fun openAlbumOf(song: Song)
    fun openArtistOf(song: Song)
    fun notifyUser(message: String)
    suspend fun loadCanvasClips(song: Song): Map<CanvasSource, CanvasArtwork> = emptyMap()
    fun recordEasterEggDiscovery(id: EasterEggId): Boolean = false
}

/** Reactive facade binding [PlayerViewModel] flows and commands for LYRA presentation components. */
class PlayerViewModelPlaybackFacade(
    private val playerViewModel: PlayerViewModel,
) : LyraPlaybackActions {
    val stableState: StateFlow<StablePlayerState> = playerViewModel.stablePlayerState
    val playbackPositionMs: StateFlow<Long> = playerViewModel.currentPlaybackPosition
    val playbackSpeed: StateFlow<Float> = playerViewModel.playbackSpeed
    val queueFlow: StateFlow<ImmutableList<Song>> = playerViewModel.queueFlow
    val playerUiState: StateFlow<PlayerUiState> = playerViewModel.playerUiState
    val fullPlayerSlice: StateFlow<PlayerViewModel.FullPlayerSlice> = playerViewModel.fullPlayerSlice
    val settings: StateFlow<AppSettings> = playerViewModel.settings
    val downloads: StateFlow<Map<String, DownloadedTrack>> = playerViewModel.downloads
    val downloadCollections: StateFlow<Map<String, CollectionProgress>> = playerViewModel.downloadCollections
    val downloadPreparations: StateFlow<Set<String>> = playerViewModel.downloadPreparations
    val likedSongsItem: Music get() = playerViewModel.likedSongs
    val favorites: StateFlow<Set<String>> = playerViewModel.model.favorites
    val discovery = playerViewModel.model.discovery
    val sheetState: StateFlow<PlayerSheetState> = playerViewModel.sheetState
    val hasActiveSong: StateFlow<Boolean> = playerViewModel.derivedHasSong
    val isCurrentFavorite: StateFlow<Boolean> = playerViewModel.isCurrentSongFavorite
    val queuedCount: StateFlow<Int> = playerViewModel.queuedCount
    val canRefreshRecommendations: StateFlow<Boolean> = playerViewModel.canRefreshRecommendations
    val isRefreshingRecommendations: StateFlow<Boolean> = playerViewModel.isRefreshingRecommendations
    val activeTimerDisplay: StateFlow<String?> = playerViewModel.activeTimerValueDisplay
    val activeTimerDurationMinutes: StateFlow<Int?> = playerViewModel.activeTimerDurationMinutes
    val isEndOfTrackTimerActive: StateFlow<Boolean> = playerViewModel.isEndOfTrackTimerActive
    val playCount: StateFlow<Float> = playerViewModel.playCount
    val trackVolume: StateFlow<Float> = playerViewModel.trackVolume
    val castRoutes: StateFlow<List<MediaRouter.RouteInfo>> = playerViewModel.castRoutes
    val selectedRoute: StateFlow<MediaRouter.RouteInfo?> = playerViewModel.selectedRoute
    val routeVolume: StateFlow<Int> = playerViewModel.routeVolume
    val isRefreshingRoutes: StateFlow<Boolean> = playerViewModel.isRefreshingRoutes
    val isWifiEnabled: StateFlow<Boolean> = playerViewModel.isWifiEnabled
    val isWifiRadioOn: StateFlow<Boolean> = playerViewModel.isWifiRadioOn
    val wifiName: StateFlow<String?> = playerViewModel.wifiName
    val isBluetoothEnabled: StateFlow<Boolean> = playerViewModel.isBluetoothEnabled
    val bluetoothName: StateFlow<String?> = playerViewModel.bluetoothName
    val bluetoothAudioDeviceStates: StateFlow<List<BluetoothAudioDeviceState>> = playerViewModel.bluetoothAudioDeviceStates
    val isRemotePlaybackActive: StateFlow<Boolean> = playerViewModel.isRemotePlaybackActive
    val isCastConnecting: StateFlow<Boolean> = playerViewModel.isCastConnecting
    val lyricsSearchState: StateFlow<LyricsSearchUiState> = playerViewModel.lyricsSearchUiState
    val lyricsSyncOffsetMs: StateFlow<Int> = playerViewModel.lyricsSyncOffset
    val isImmersiveTemporarilyDisabled: StateFlow<Boolean> = playerViewModel.isImmersiveTemporarilyDisabled
    val jamUiState: StateFlow<app.lyra.music.ui.viewmodel.JamUiState> = playerViewModel.jamUiState
    val isJamActive: StateFlow<Boolean> = playerViewModel.isJamActive
    val toastEvents: SharedFlow<String> = playerViewModel.toastEvents
    val albumNavigationRequests: SharedFlow<Long> = playerViewModel.albumNavigationRequests
    val artistNavigationRequests: SharedFlow<Long> = playerViewModel.artistNavigationRequests

    override fun playPause() = playerViewModel.playPause()
    override fun nextTrack() = playerViewModel.nextSong()
    override fun previousTrack() = playerViewModel.previousSong()
    override fun previousTrackDirect() = playerViewModel.previousTrack()
    override fun seekTo(positionMs: Long) = playerViewModel.seekTo(positionMs)
    override fun setPlaybackSpeed(speed: Float) = playerViewModel.setPlaybackSpeed(speed)
    override fun toggleShuffle() = playerViewModel.toggleShuffle()
    override fun cycleRepeatMode() = playerViewModel.cycleRepeatMode()
    override fun toggleFavorite() = playerViewModel.toggleFavorite()
    override fun toggleFavoriteSong(song: Song) = playerViewModel.toggleFavoriteSpecificSong(song)
    fun toggleDownloadSong(song: Song) = playerViewModel.toggleDownloadSong(song)
    fun requestDownloadFolderSelection() = playerViewModel.requestDownloadFolderSelection()

    override fun expandPlayer() = playerViewModel.expandPlayerSheet()
    override fun collapsePlayer() = playerViewModel.collapsePlayerSheet()
    override fun togglePlayerExpansion() = playerViewModel.togglePlayerSheetState()

    override fun playSongs(songs: List<Song>, startSong: Song, queueTitle: String) =
        playerViewModel.playSongs(songs, startSong, queueTitle)

    override fun playSongsShuffled(songs: List<Song>, queueTitle: String) =
        playerViewModel.playSongsShuffled(songs, queueTitle)

    override fun showAndPlaySong(song: Song, contextSongs: List<Song>, queueName: String, indexInQueue: Int?) =
        playerViewModel.showAndPlaySong(song, contextSongs, queueName, indexInQueue)

    override fun saveQueueAsPlaylist(name: String, songs: List<Song>) =
        playerViewModel.saveQueueAsPlaylist(name, songs)

    override fun playTrack(item: Music) = playerViewModel.playTrack(item)
    override fun playItem(item: Music) = playerViewModel.playItem(item)
    override fun shuffleItem(item: Music) = playerViewModel.shuffleItem(item)
    override fun registerMusic(item: Music): Long = playerViewModel.register(item)
    override fun resolveEntity(id: Long): Music? = playerViewModel.entity(id)
    override fun resolveEntity(uri: String): Music? = playerViewModel.entity(uri)
    override fun toggleDownloadItem(item: Music) = playerViewModel.toggleDownloadItem(item)
    override fun downloadItem(item: Music) = playerViewModel.downloadItem(item)
    override fun togglePin(item: Music) = playerViewModel.togglePin(item)
    override fun startRadio(item: Music, onReady: (Music) -> Unit) = playerViewModel.startRadio(item, onReady)
    override fun playlistSort(id: String): PlaylistSort = playerViewModel.playlistSort(id)
    override fun setPlaylistSort(id: String, sort: PlaylistSort) = playerViewModel.setPlaylistSort(id, sort)
    override fun createLocalPlaylist(name: String, item: Music?) = playerViewModel.createLocalPlaylist(name, item)
    override fun addToLocalPlaylist(playlistId: String, item: Music) = playerViewModel.addToLocalPlaylist(playlistId, item)
    fun albumColorSchemeFlow(artworkUrl: String): StateFlow<ColorSchemePair?> =
        playerViewModel.getAlbumColorSchemeFlow(artworkUrl)

    override fun addSongToQueue(song: Song) = playerViewModel.addSongToQueue(song)
    override fun addSongNextToQueue(song: Song) = playerViewModel.addSongNextToQueue(song)
    override fun addItemToQueue(item: Music) = playerViewModel.addItemToQueue(item)
    override fun addItemNextToQueue(item: Music) = playerViewModel.addItemNext(item)
    override fun removeSongFromQueue(songId: String) = playerViewModel.removeSongFromQueue(songId)
    override fun removeSongFromQueueAt(queueIndex: Int, songId: String) = playerViewModel.removeSongFromQueueAt(queueIndex, songId)
    override fun undoRemoveSongFromQueue() = playerViewModel.undoRemoveSongFromQueue()
    override fun hideQueueItemUndoBar() = playerViewModel.hideQueueItemUndoBar()
    override fun reorderQueueItem(fromIndex: Int, toIndex: Int) = playerViewModel.reorderQueueItem(fromIndex, toIndex)
    override fun clearQueueExceptCurrent() = playerViewModel.clearQueueExceptCurrent()
    override fun refreshRecommendations() = playerViewModel.refreshRecommendations()
    override fun dismissMiniPlayerAndShowUndo() = playerViewModel.dismissPlaylistAndShowUndo()
    override fun undoDismissPlaylist() = playerViewModel.undoDismissPlaylist()
    override fun hideDismissUndoBar() = playerViewModel.hideDismissUndoBar()

    override fun loadLyricsForCurrentSong() = playerViewModel.loadLyricsForCurrentSong()
    override fun fetchLyricsForCurrentSong(forcePicker: Boolean) = playerViewModel.fetchLyricsForCurrentSong(forcePicker)
    override fun searchLyricsManually(title: String, artist: String?) = playerViewModel.searchLyricsManually(title, artist)
    override fun acceptLyricsSearchResult(result: LyricsSearchResult) =
        playerViewModel.acceptLyricsSearchResultForCurrentSong(result)

    override fun importLyricsFromFile(validated: ValidatedLyricsImport) = playerViewModel.importLyricsFromFile(validated)
    override fun resetLyricsForCurrentSong() = playerViewModel.resetLyricsForCurrentSong()
    override fun refreshLyricsForCurrentSong() = playerViewModel.refreshLyricsForCurrentSong()
    override fun resetLyricsSearchState() = playerViewModel.resetLyricsSearchState()
    override fun setLyricsSyncOffset(songId: String, offsetMs: Int) = playerViewModel.setLyricsSyncOffset(songId, offsetMs)

    override fun setSleepTimer(minutes: Int) = playerViewModel.setSleepTimer(minutes)
    override fun setEndOfTrackTimer(enabled: Boolean) = playerViewModel.setEndOfTrackTimer(enabled)
    override fun playCounted(count: Int) = playerViewModel.playCounted(count)
    override fun cancelCountedPlay() = playerViewModel.cancelCountedPlay()
    override fun cancelSleepTimer() = playerViewModel.cancelSleepTimer()

    override fun setTrackVolume(volume: Float) = playerViewModel.setTrackVolume(volume)
    override fun refreshCastRoutes() = playerViewModel.refreshCastRoutes()
    override fun stopCastDiscovery() = playerViewModel.stopCastDiscovery()
    override fun refreshLocalConnectionInfo(refreshBluetoothDevices: Boolean) =
        playerViewModel.refreshLocalConnectionInfo(refreshBluetoothDevices)

    override fun selectRoute(route: MediaRouter.RouteInfo) = playerViewModel.selectRoute(route)
    override fun disconnectCast() = playerViewModel.disconnect()
    override fun setRouteVolume(volume: Int) = playerViewModel.setRouteVolume(volume)

    override fun setImmersiveTemporarilyDisabled(disabled: Boolean) =
        playerViewModel.setImmersiveTemporarilyDisabled(disabled)

    override fun updateSettings(change: (AppSettings) -> AppSettings) =
        playerViewModel.updateSettings(change)

    override fun triggerArtistNavigation(artistId: Long) = playerViewModel.triggerArtistNavigationFromPlayer(artistId)
    override fun openAlbumOf(song: Song) = playerViewModel.openAlbumOf(song)
    override fun openArtistOf(song: Song) = playerViewModel.openArtistOf(song)
    override fun notifyUser(message: String) = playerViewModel.sendToast(message)
    override suspend fun loadCanvasClips(song: Song): Map<CanvasSource, CanvasArtwork> =
        CanvasRepository.shareClipsFor(song)

    override fun recordEasterEggDiscovery(id: EasterEggId): Boolean =
        EasterEggStore.get(playerViewModel.model.getApplication()).recordDiscoveryOrRevisit(id)
}
