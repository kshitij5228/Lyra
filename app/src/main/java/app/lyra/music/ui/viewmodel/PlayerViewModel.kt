package app.lyra.music.ui.viewmodel

import android.content.Context
import android.net.Uri
import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.Stable
import androidx.media3.common.Player
import app.lyra.music.R
import app.lyra.music.LyraModel
import app.lyra.music.data.BackupManager
import app.lyra.music.data.Music
import app.lyra.music.data.isLocalTrack
import app.lyra.music.playback.AudioCache
import app.lyra.music.playback.CachedAudio
import app.lyra.music.playback.DownloadCenter
import app.lyra.music.playback.DownloadedTrack
import app.lyra.music.playback.JamPlaybackHooks
import app.lyra.music.utils.AppLocales
import app.lyra.music.data.MusicKind
import app.lyra.music.data.model.Artist
import app.lyra.music.data.model.Song
import app.lyra.music.data.model.spotifyLongId
import app.lyra.music.data.model.toArtist
import app.lyra.music.data.model.toMusic
import app.lyra.music.data.model.toSong
import app.lyra.music.data.preferences.AlbumArtPaletteStyle
import app.lyra.music.data.preferences.AppSettings
import app.lyra.music.data.preferences.lyricsProviderList
import app.lyra.music.data.preferences.SettingsStore
import app.lyra.music.data.preferences.AlbumArtQuality
import app.lyra.music.data.preferences.CarouselStyle
import app.lyra.music.data.preferences.FullPlayerLoadingTweaks
import app.lyra.music.data.preferences.NavBarStyle
import app.lyra.music.data.preferences.ThemePreference
import app.lyra.music.data.lyrics.LyricsRepository
import app.lyra.music.data.lyrics.LyricsSearchResult
import app.lyra.music.utils.ValidatedLyricsImport
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import java.util.concurrent.ConcurrentHashMap

/**
 * The surface the composables expect from their PlayerViewModel, implemented on top of
 * LYRA's Spotify session and Media3 player. It owns no audio, network or credential logic.
 */
private fun formatTimerLeft(ms: Long): String {
    val seconds = (ms + 999) / 1000
    val h = seconds / 3600
    val m = seconds / 60 % 60
    val sec = seconds % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Stable
class PlayerViewModel(internal val model: LyraModel, private val scope: CoroutineScope) {
    private val context: Context get() = model.getApplication()
    private val colorProcessor by lazy { ColorSchemeProcessor(context) }
    private val uiPrefs = context.getSharedPreferences("ui_settings", Context.MODE_PRIVATE)
    private val metadataPrefsDelegate = PlayerMetadataAndPrefsDelegate(
        uiPrefs = uiPrefs,
        scope = scope,
        generateColorScheme = { uri, style -> colorProcessor.getOrGenerateColorScheme(uri, style) },
        loadTrackRelations = { track -> model.trackRelations(track) },
        onRegisterTrack = ::register,
        onToast = ::sendToast,
        localNoAlbumMessage = { context.getString(R.string.local_no_album) },
        albumNotFoundMessage = { context.getString(R.string.album_not_found) },
        localNoArtistMessage = { context.getString(R.string.local_no_artist) },
        artistNotFoundMessage = { context.getString(R.string.artist_not_found) },
    )
    private val queueUndoDelegate = PlayerQueueUndoDelegate(
        uiPrefs = uiPrefs,
        scope = scope,
    )
    private val lyricsRepository by lazy { LyricsRepository(context) }
    private val lyricsCoordinator = PlayerLyricsCoordinator(
        uiPrefs = uiPrefs,
        scope = scope,
        currentSong = { stablePlayerState.value.currentSong },
        enabledProviders = { settings.value.lyricsProviderList() },
        cachedLyrics = { songId -> lyricsRepository.cached(songId) },
        findLyrics = { song, enabled, onEarly ->
            lyricsRepository.find(song, model.lyricsSource(), enabled, onEarly)
        },
        searchLyrics = { title, artist -> lyricsRepository.search(title, artist) },
        storeLyrics = { songId, raw -> lyricsRepository.store(songId, raw) },
        forgetLyrics = { songId -> lyricsRepository.forget(songId) },
        clearLyrics = { lyricsRepository.clear() },
        notFoundMessage = { context.getString(R.string.lyrics_not_found) },
    )
    private val downloadCoordinator = PlayerDownloadCoordinator(
        uiPrefs = uiPrefs,
        scope = scope,
        downloads = DownloadCenter.downloads,
        downloadCollections = DownloadCenter.collections,
        downloadsStoredBytes = DownloadCenter.storedBytes,
        startDownloads = { coroutineScope -> DownloadCenter.startAsync(context, coroutineScope) },
        resolveTracks = { item -> model.tracksOf(item) },
        isSpotifySignedIn = { app.lyra.music.data.spotify.SpotifyAccount.signedIn },
        isSpotifyOfflineAllowed = { true },
        enqueueDownload = { item, tracks, onFailure -> DownloadCenter.enqueue(context, item, tracks, onFailure) },
        exportToFolder = { tracks, folderUri -> DownloadCenter.exportToFolder(context, tracks, folderUri) },
        removeCompletedDownload = { id -> DownloadCenter.remove(context, id) },
        cancelActiveDownload = { id -> DownloadCenter.cancel(context, id) },
        removeAllDownloadsStorage = { DownloadCenter.removeAll(context) },
        queryDownloadsSizeBytes = { DownloadCenter.sizeBytes(context) },
        queryAudioCacheEntries = { AudioCache.entries(context) },
        queryAudioCacheBytes = { AudioCache.usedBytes(context) },
        removeAudioCacheIds = { ids -> AudioCache.remove(context, ids) },
        clearAudioCacheStorage = { AudioCache.clear(context) },
        persistAudioCacheLimitMb = { megabytes -> updateSettings { it.copy(audioCacheLimitMb = megabytes) } },
        applyAudioCacheLimitMb = { megabytes -> AudioCache.setLimit(context, megabytes) },
        queryCatalogBytes = { model.catalogStore.sizeBytes() + app.lyra.music.data.AudioIndex.get(context).sizeBytes() },
        clearCatalogStorage = { model.catalogStore.clear() },
        queryFreeStorageBytes = { context.noBackupFilesDir.usableSpace },
        onToast = ::sendToast,
        noTracksMessage = { title -> context.getString(R.string.no_tracks_for, title) },
        downloadNotAllowedMessage = { context.getString(R.string.download_not_allowed) },
        downloadStartedMessage = { context.getString(R.string.download_started) },
        downloadFailedMessage = { title -> context.getString(R.string.download_failed, title) },
        exportStartedMessage = { context.getString(R.string.download_export_started) },
        exportSavedMessage = { count -> context.getString(R.string.download_export_saved, count) },
        exportFailedMessage = { title -> context.getString(R.string.download_export_failed, title) },
    )
    /** Track order chosen for one playlist, kept on this device. */
    fun playlistSort(id: String): PlaylistSort = metadataPrefsDelegate.playlistSort(id)
    fun setPlaylistSort(id: String, sort: PlaylistSort) = metadataPrefsDelegate.setPlaylistSort(id, sort)
    private val entities = ConcurrentHashMap<Long, Music>()

    /** Resolves the Long id the navigation carries back to its Spotify entity. */
    fun register(item: Music): Long = spotifyLongId(item.id).also { entities[it] = item }
    fun entity(id: Long): Music? = entities[id]
    fun entity(uri: String): Music? = entities[spotifyLongId(uri)]
    val likedSongs by lazy { Music(LyraModel.LIKED_SONGS, context.getString(R.string.liked_title), context.getString(R.string.liked_subtitle), MusicKind.Playlist) }

    val cast = CastController(model) { sendToast(it) }
    val castRoutes get() = cast.castRoutes
    val selectedRoute get() = cast.selectedRoute
    val isRefreshingRoutes get() = cast.isRefreshingRoutes
    val isCastConnecting get() = cast.isCastConnecting
    val isRemotePlaybackActive get() = cast.isRemotePlaybackActive
    val routeVolume get() = cast.routeVolume
    val isWifiEnabled get() = cast.isWifiEnabled
    val isWifiRadioOn get() = cast.isWifiRadioOn
    val wifiName get() = cast.wifiName
    val isBluetoothEnabled get() = cast.isBluetoothEnabled
    val bluetoothName get() = cast.bluetoothName
    val bluetoothAudioDeviceStates get() = cast.bluetoothAudioDeviceStates
    fun refreshCastRoutes() = cast.refreshCastRoutes()
    fun stopCastDiscovery() = cast.stopDiscovery()
    fun release() {
        metadataPrefsDelegate.cancel()
        queueUndoDelegate.cancel()
        lyricsCoordinator.cancel()
        downloadCoordinator.cancel()
        cast.release()
    }
    fun refreshLocalConnectionInfo(@Suppress("UNUSED_PARAMETER") refreshBluetoothDevices: Boolean = false) = cast.refreshConnectivity()
    fun selectRoute(route: androidx.mediarouter.media.MediaRouter.RouteInfo) = cast.selectRoute(route)
    fun disconnect() = cast.disconnect()
    fun setRouteVolume(volume: Int) = cast.setRouteVolume(volume)
    private val mutableTrackVolume = MutableStateFlow(1f)
    val trackVolume: StateFlow<Float> = mutableTrackVolume.asStateFlow()
    fun setTrackVolume(volume: Float) {
        mutableTrackVolume.value = volume
        model.player.setVolume(volume)
    }

    private val mutableQueueName = MutableStateFlow("")

    private val playbackSongs = model.player.state.map { it.queue }.distinctUntilChanged()

    private val jamController: JamViewModel?
        get() = (context as? app.lyra.music.LyraApplication)?.jamSession

    val jamUiState: StateFlow<JamUiState> =
        jamController?.uiState ?: MutableStateFlow(JamUiState()).asStateFlow()

    val isJamActive: StateFlow<Boolean> = jamUiState
        .map { jam ->
            jam.session != null && jam.room != null && !jam.isClosed && jam.room.lifecycle.status == "active"
        }
        .distinctUntilChanged()
        .stateIn(scope, SharingStarted.Eagerly, false)

    val queueFlow: StateFlow<ImmutableList<Song>> = combine(
        playbackSongs,
        model.favorites,
        jamUiState,
    ) { songs, saved, jam ->
        val room = jam.room
        val jamActive = jam.session != null && room != null && !jam.isClosed && room.lifecycle.status == "active"
        if (jamActive && room != null) {
            val resolvedById = songs.associateBy(Music::id)
            val localById = model.localTracks.value.associateBy(Music::id)
            room.queue.map { item ->
                val t = item.track
                val existing = resolvedById[t.id] ?: localById[t.id]
                val resolvedDur = t.durationMs.takeIf { it > 0L }
                    ?: existing?.durationMs?.toLong()?.takeIf { it > 0L }
                    ?: model.player.resolvedDurationFor(t.id).toLong().takeIf { it > 0L }
                    ?: 0L
                val effectiveId = existing?.id ?: t.id
                Song(
                    id = effectiveId,
                    title = t.title,
                    artist = t.artist,
                    album = t.album ?: existing?.album.orEmpty(),
                    albumArtUriString = existing?.imageUrl ?: t.artworkUrl,
                    duration = resolvedDur,
                    isFavorite = effectiveId in saved,
                    mediaUri = existing?.mediaUri,
                    quality = existing?.quality.orEmpty(),
                )
            }.toImmutableList()
        } else {
            songs.map { it.toSong(it.id in saved) }.toImmutableList()
        }
    }.distinctUntilChanged().stateIn(scope, SharingStarted.Eagerly, persistentListOf())

    private data class DiscretePlayback(
        val queue: List<Music>,
        val index: Int,
        val playing: Boolean,
        val playWhenReady: Boolean,
        val durationMs: Int,
        val shuffle: Boolean,
        val repeat: Int,
        val buffering: Boolean,
    )

    private data class DiscreteRemote(
        val index: Int,
        val isPlaying: Boolean,
        val durationMs: Long,
    )

    private val discretePlayback = model.player.state.map { state ->
        DiscretePlayback(
            queue = state.queue,
            index = state.index,
            playing = state.playing,
            playWhenReady = state.playWhenReady,
            durationMs = state.durationMs,
            shuffle = state.shuffle,
            repeat = state.repeat,
            buffering = state.buffering,
        )
    }.distinctUntilChanged()

    private val discreteRemote = cast.remotePlayback.map { remote ->
        remote?.let { DiscreteRemote(it.index, it.isPlaying, it.durationMs) }
    }.distinctUntilChanged()

    val stablePlayerState: StateFlow<StablePlayerState> =
        combine(discretePlayback, model.favorites, lyricsCoordinator.state, discreteRemote, jamUiState) { state, saved, lyrics, remote, jam ->
            val room = jam.room
            val jamActive = jam.session != null && room != null && !jam.isClosed && room.lifecycle.status == "active"
            val remoteTrack = remote?.let { state.queue.filter(Music::isLocalTrack).getOrNull(it.index) }
            val activePlayerTrack = remoteTrack ?: state.queue.getOrNull(state.index)
            val jamFallbackTrack = if (jamActive && room != null && activePlayerTrack == null) {
                room.currentTrack?.let { t ->
                    Music(
                        id = t.id,
                        title = t.title,
                        subtitle = t.artist,
                        album = t.album.orEmpty(),
                        imageUrl = t.artworkUrl,
                        kind = MusicKind.Track,
                        durationMs = t.durationMs.coerceIn(0L, Int.MAX_VALUE.toLong()).toInt(),
                    )
                }
            } else {
                null
            }
            val track = activePlayerTrack ?: jamFallbackTrack
            val current = lyrics.takeIf { it.songId == track?.id }
            val effectiveIndex = when {
                remoteTrack != null -> state.queue.indexOfFirst { it.id == remoteTrack.id }
                jamActive && room != null && room.currentIndex in room.queue.indices -> room.currentIndex
                else -> state.index
            }
            StablePlayerState(
                lyrics = current?.lyrics,
                isLoadingLyrics = current?.loading == true,
                currentSong = track?.let { it.toSong(it.id in saved) },
                currentMediaItemIndex = effectiveIndex,
                isPlaying = remote?.isPlaying ?: state.playing,
                playWhenReady = state.playWhenReady,
                totalDuration = remote?.durationMs ?: state.durationMs.toLong().takeIf { it > 0L }
                    ?: (jamFallbackTrack?.durationMs?.toLong() ?: 0L),
                isShuffleEnabled = if (jamActive) false else state.shuffle,
                repeatMode = if (jamActive) Player.REPEAT_MODE_OFF else state.repeat,
                isBuffering = if (jamActive && activePlayerTrack == null && jam.unavailableTrackId != null) false else state.buffering,
            )
        }.distinctUntilChanged().stateIn(scope, SharingStarted.Eagerly, StablePlayerState())

    val derivedHasSong: StateFlow<Boolean> = stablePlayerState.map { it.currentSong != null }.distinctUntilChanged()
        .stateIn(scope, SharingStarted.Eagerly, false)

    val currentPlaybackPosition: StateFlow<Long> = combine(model.player.state, cast.remotePlayback) { state, remote ->
        remote?.positionMs ?: state.positionMs.toLong()
    }.distinctUntilChanged()
        .stateIn(scope, SharingStarted.Eagerly, 0L)

    val isCurrentSongFavorite: StateFlow<Boolean> = stablePlayerState
        .map { it.currentSong?.isFavorite == true }.distinctUntilChanged()
        .stateIn(scope, SharingStarted.Eagerly, false)

    val playerUiState: StateFlow<PlayerUiState> =
        combine(queueUndoDelegate.uiState, mutableQueueName, queueFlow, jamUiState) { ui, name, queue, jam ->
            val room = jam.room
            val jamActive = jam.session != null && room != null && !jam.isClosed && room.lifecycle.status == "active"
            val effectiveSourceName = if (jamActive && room != null) {
                context.getString(R.string.lyra_jam_room_heading, room.roomCode)
            } else {
                name
            }
            ui.copy(currentQueueSourceName = effectiveSourceName, currentPlaybackQueue = queue)
        }.stateIn(scope, SharingStarted.Eagerly, PlayerUiState())

    // Sheet state -------------------------------------------------------------------------------
    private val mutableSheetState = MutableStateFlow(PlayerSheetState.COLLAPSED)
    val sheetState: StateFlow<PlayerSheetState> = mutableSheetState.asStateFlow()
    val playerContentExpansionFraction = Animatable(0f)
    private val mutablePredictiveBack = MutableStateFlow(0f)
    val predictiveBackCollapseFraction: StateFlow<Float> = mutablePredictiveBack.asStateFlow()
    private val mutableSwipeEdge = MutableStateFlow<Int?>(null)
    val predictiveBackSwipeEdge: StateFlow<Int?> = mutableSwipeEdge.asStateFlow()
    private val mutableMiniDismissing = MutableStateFlow(false)
    val isMiniPlayerDismissing: StateFlow<Boolean> = mutableMiniDismissing.asStateFlow()

    fun expandPlayerSheet() { mutableSheetState.value = PlayerSheetState.EXPANDED }
    fun collapsePlayerSheet() { mutableSheetState.value = PlayerSheetState.COLLAPSED }
    fun togglePlayerSheetState() {
        mutableSheetState.update { if (it == PlayerSheetState.COLLAPSED) PlayerSheetState.EXPANDED else PlayerSheetState.COLLAPSED }
    }
    fun updatePredictiveBackCollapseFraction(value: Float) { mutablePredictiveBack.value = value }
    fun updatePredictiveBackSwipeEdge(edge: Int?) { mutableSwipeEdge.value = edge }
    fun setMiniPlayerDismissing(value: Boolean) { mutableMiniDismissing.value = value }
    fun updateQueueSheetVisibility(@Suppress("UNUSED_PARAMETER") visible: Boolean) = Unit
    fun setSliderUiMounted(@Suppress("UNUSED_PARAMETER") mounted: Boolean) = Unit

    // Appearance --------------------------------------------------------------------------------
    data class PlayerConfigSlice(
        val navBarStyle: String = NavBarStyle.DEFAULT,
        val carouselStyle: String = CarouselStyle.NO_PEEK,
        val fullPlayerLoadingTweaks: FullPlayerLoadingTweaks = FullPlayerLoadingTweaks(),
        val tapBackgroundClosesPlayer: Boolean = false,
        val useSmoothCorners: Boolean = true,
        val playerThemePreference: String = ThemePreference.ALBUM_ART,
    )
    val settingsStore = SettingsStore.get(context)
    val settings: StateFlow<AppSettings> = settingsStore.settings
    fun updateSettings(change: (AppSettings) -> AppSettings) = settingsStore.update(change)
    val playerConfigSlice: StateFlow<PlayerConfigSlice> = settings.map { s ->
        PlayerConfigSlice(
            navBarStyle = s.navBarStyle,
            carouselStyle = s.carouselStyle,
            tapBackgroundClosesPlayer = s.tapBackgroundClosesPlayer,
            playerThemePreference = s.playerTheme,
        )
    }.distinctUntilChanged().stateIn(scope, SharingStarted.Eagerly, PlayerConfigSlice())
    val navBarCompactMode: StateFlow<Boolean> = settings.map { it.navBarCompact }.distinctUntilChanged()
        .stateIn(scope, SharingStarted.Eagerly, settings.value.navBarCompact)
    val disableBlurAllOver: StateFlow<Boolean> = settings.map { it.disableBlur }.distinctUntilChanged()
        .stateIn(scope, SharingStarted.Eagerly, settings.value.disableBlur)

    /** Palette of an artwork, generated once and shared by every card that shows it. */
    fun getAlbumColorSchemeFlow(uri: String): StateFlow<ColorSchemePair?> =
        metadataPrefsDelegate.getAlbumColorSchemeFlow(uri) { AlbumArtPaletteStyle.fromStorageKey(settings.value.palette) }

    val activePlayerColorSchemePair: StateFlow<ColorSchemePair?> = metadataPrefsDelegate.activePlayerColorSchemePair
    val currentThemedAlbumArtUri: StateFlow<String?> = metadataPrefsDelegate.currentThemedAlbumArtUri

    // Current track relations --------------------------------------------------------------------
    data class FullPlayerSlice(
        val currentSongArtists: List<Artist> = emptyList(),
        val currentSongAlbum: Music? = null,
        val albumArtQuality: AlbumArtQuality = AlbumArtQuality.HIGH,
        val audioMetaText: String? = null,
        /** A better copy of the playing track is being looked for. */
        val qualityUpgrading: Boolean = false,
    )
    val fullPlayerSlice: StateFlow<FullPlayerSlice> =
        combine(
            metadataPrefsDelegate.baseSlice, model.player.state.map { it.audioFormat to it.track?.id }.distinctUntilChanged(), settings,
            app.lyra.music.playback.LosslessUpgrade.searching,
        ) { slice, (format, id), s, searching ->
            slice.copy(
                audioMetaText = format.takeIf { s.showPlayerFileInfo && it.isNotBlank() },
                qualityUpgrading = s.showPlayerFileInfo && id != null && searching == id,
            )
        }.distinctUntilChanged().stateIn(scope, SharingStarted.Eagerly, FullPlayerSlice())

    val qualityRevision: StateFlow<Int> = metadataPrefsDelegate.qualityRevision
    fun qualityOf(song: Song): String? = metadataPrefsDelegate.qualityOf(song)
    /** Snapshot-aware variant so rows reading quality observe revisions without root recomposition. */
    fun qualityOfObserved(song: Song): String? = metadataPrefsDelegate.qualityOfObserved(song)

    val artistNavigationRequests: SharedFlow<Long> = metadataPrefsDelegate.artistNavigationRequests
    val albumNavigationRequests: SharedFlow<Long> = metadataPrefsDelegate.albumNavigationRequests

    fun triggerArtistNavigationFromPlayer(artistId: Long) = metadataPrefsDelegate.triggerArtistNavigationFromPlayer(artistId)
    fun openAlbumOf(song: Song) = metadataPrefsDelegate.openAlbumOf(song)
    fun openArtistOf(song: Song) = metadataPrefsDelegate.openArtistOf(song)

    init {
        register(likedSongs)
        downloadCoordinator.start()
        scope.launch(Dispatchers.IO) {
            metadataPrefsDelegate.loadPersistedQuality()
            queueUndoDelegate.loadInitialHistory()
        }
        scope.launch {
            model.player.state.map { it.track?.id to it.audioFormat }.distinctUntilChanged().collect { (id, format) ->
                metadataPrefsDelegate.recordMeasuredQuality(id, format)
            }
        }
        scope.launch {
            stablePlayerState.map { it.currentSong }.distinctUntilChanged { a, b -> a?.id == b?.id }.collect { song ->
                metadataPrefsDelegate.onCurrentSongChanged(
                    song = song,
                    paletteStyle = { AlbumArtPaletteStyle.fromStorageKey(settings.value.palette) },
                    currentSongId = { stablePlayerState.value.currentSong?.id },
                    currentSongArtUri = { stablePlayerState.value.currentSong?.albumArtUriString },
                )
            }
        }
    }

    // Transport ---------------------------------------------------------------------------------
    private val casting: Boolean get() = cast.isRemotePlaybackActive.value
    fun playPause() {
        jamController?.takeIf { it.isJamActive }?.let { jam ->
            jam.toggleLocalPause()
            return
        }
        if (casting) cast.togglePlayback() else model.player.toggle()
    }
    /** How many tracks the user queued after the current one, for the queue's sections. */
    val queuedCount: StateFlow<Int> = model.player.state.map { it.queuedCount }.distinctUntilChanged()
        .stateIn(scope, SharingStarted.Eagerly, 0)
    val canRefreshRecommendations: StateFlow<Boolean> = model.player.state
        .map { it.canRefreshRecommendations }
        .distinctUntilChanged()
        .stateIn(scope, SharingStarted.Eagerly, model.player.state.value.canRefreshRecommendations)
    val isRefreshingRecommendations: StateFlow<Boolean> get() = model.radioRefreshInProgress
    fun refreshRecommendations() = model.refreshRadioRecommendations()
    fun nextSong() {
        jamController?.takeIf { it.isJamActive }?.let { it.nextRoomTrack(); return }
        if (casting) cast.next() else model.player.next()
    }
    fun previousSong() {
        jamController?.takeIf { it.isJamActive }?.let { it.previousRoomTrack(); return }
        if (casting) cast.previous() else model.player.previous()
    }
    /** The previous track itself, whatever the position in the current one (mini player swipe). */
    fun previousTrack() {
        jamController?.takeIf { it.isJamActive }?.let { it.previousRoomTrack(); return }
        if (casting) cast.previous() else model.player.previousTrack()
    }
    fun seekTo(position: Long) {
        jamController?.takeIf { it.isJamActive }?.let { it.seekRoom(position); return }
        if (casting) cast.seek(position) else model.player.seek(position.coerceIn(0, Int.MAX_VALUE.toLong()).toInt())
    }
    fun toggleShuffle() {
        jamController?.takeIf { it.isJamActive }?.let { sendToast(context.getString(R.string.jam_shuffle_locked)); return }
        model.player.shuffle()
    }
    fun cycleRepeatMode() {
        jamController?.takeIf { it.isJamActive }?.let { sendToast(context.getString(R.string.jam_shuffle_locked)); return }
        model.player.repeat()
    }
    val playbackSpeed: StateFlow<Float> = model.player.state.map { it.speed }.distinctUntilChanged()
        .stateIn(scope, SharingStarted.Eagerly, 1f)
    fun setPlaybackSpeed(speed: Float) {
        jamController?.takeIf { it.isJamActive }?.let { sendToast(context.getString(R.string.jam_error_host_only_playback)); return }
        model.player.setPlaybackSpeed(speed)
    }

    fun toggleFavorite() { stablePlayerState.value.currentSong?.let(::toggleFavoriteSpecificSong) }
    fun toggleFavoriteSpecificSong(song: Song) {
        if (song.isLocal) sendToast(context.getString(R.string.local_no_favorite))
        else model.toggleFavorite(song.toMusic())
    }

    /** Adds whatever [item] holds to a local playlist, which accepts Spotify and local tracks alike. */
    fun addToLocalPlaylist(playlistId: String, item: Music) = withTracks(item) { tracks ->
        model.localPlaylistStore.add(playlistId, tracks)
        sendToast(context.getString(R.string.playlist_added))
    }
    fun createLocalPlaylist(name: String, item: Music? = null) {
        val playlist = model.localPlaylistStore.create(name)
        if (item != null) addToLocalPlaylist(playlist.id, item)
    }
    fun saveQueueAsPlaylist(name: String, songs: List<Song>) {
        val cleanName = name.trim()
        if (cleanName.isBlank() || songs.isEmpty()) return
        val playlist = model.localPlaylistStore.create(cleanName)
        model.localPlaylistStore.add(playlist.id, songs.map(Song::toMusic))
        sendToast(context.getString(R.string.playlist_added))
    }

    fun playSongs(songsToPlay: List<Song>, startSong: Song, queueName: String = "") {
        val index = songsToPlay.indexOfFirst { it.id == startSong.id }.coerceAtLeast(0)
        jamController?.takeIf { it.isJamActive }?.let { jam ->
            jam.handleBrowsePlayRequested(songsToPlay, index)
            return
        }
        mutableQueueName.value = queueName
        model.play(songsToPlay.map(Song::toMusic), index)
    }

    /** Synchronizes collaborative Jam queue tracks onto the single Media3 engine cleanly. */
    fun syncJamPlayback(
        tracks: List<Music>,
        index: Int,
        positionMs: Long,
        playWhenReady: Boolean,
        playbackRate: Float = 1f,
        forceSeekPositionMs: Long? = null,
    ) {
        val resolved = model.withLocalFiles(tracks)
        mutableQueueName.value = "LYRA Jam"
        model.player.syncJamPlayback(
            tracks = resolved,
            index = index,
            positionMs = positionMs,
            playWhenReady = playWhenReady,
            playbackRate = playbackRate,
            forceSeekPositionMs = forceSeekPositionMs,
        )
    }

    fun playJamTracks(
        tracks: List<Music>,
        index: Int,
        positionMs: Long,
        playWhenReady: Boolean,
    ) = syncJamPlayback(tracks, index, positionMs, playWhenReady, 1f)

    fun setJamPlaying(playing: Boolean) {
        val direct = JamPlaybackHooks.directControl
        if (direct != null) direct.setPlayWhenReadyDirect(playing) else model.player.setPlaying(playing)
    }

    fun seekJamPlayerDirect(positionMs: Long) {
        val direct = JamPlaybackHooks.directControl
        if (direct != null) direct.seekToExact(positionMs) else model.player.seek(positionMs.coerceIn(0, Int.MAX_VALUE.toLong()).toInt())
    }

    fun setJamPlaybackSpeedDirect(speed: Float) {
        val direct = JamPlaybackHooks.directControl
        if (direct != null) direct.setPlaybackSpeedDirect(speed) else model.player.setPlaybackSpeed(speed)
    }

    fun livePlaybackPositionMs(): Long =
        JamPlaybackHooks.directControl?.currentPositionMs() ?: model.player.livePositionMs()

    fun currentPlaybackSpeed(): Float =
        JamPlaybackHooks.directControl?.currentPlaybackSpeed() ?: model.player.currentPlaybackSpeed()

    fun isPlayerBufferingNow(): Boolean =
        JamPlaybackHooks.directControl?.isBufferingNow() ?: model.player.isBufferingNow()

    fun isPlayerReadyNow(): Boolean =
        JamPlaybackHooks.directControl?.isPlayerReadyNow()
            ?: (model.player.hasLoadedMedia() && !model.player.isBufferingNow() && !model.player.isEndedNow() && model.player.state.value.error == null)

    fun isAudioPlayoutAdvancingNow(): Boolean =
        JamPlaybackHooks.directControl?.isAudioPlayoutAdvancingNow() ?: isPlayerActuallyPlayingNow()

    fun audioPlayoutAdvancingAgeMs(): Long =
        JamPlaybackHooks.directControl?.audioPlayoutAdvancingAgeMs() ?: if (isPlayerActuallyPlayingNow()) 500L else 0L

    fun estimatedAudioStartLagMs(): Long =
        JamPlaybackHooks.directControl?.estimatedAudioStartLagMs() ?: 0L

    fun isPlayerActuallyPlayingNow(): Boolean =
        JamPlaybackHooks.directControl?.isActuallyPlayingNow() ?: model.player.state.value.playing

    fun hasLoadedPlayerMedia(): Boolean =
        JamPlaybackHooks.directControl?.hasLoadedMedia() ?: model.player.hasLoadedMedia()

    fun isPlayerEndedNow(): Boolean =
        JamPlaybackHooks.directControl?.isEndedNow() ?: model.player.isEndedNow()

    fun jamPlayWhenReadyNow(): Boolean =
        JamPlaybackHooks.directControl?.playWhenReadyNow() ?: stablePlayerState.value.playWhenReady

    fun currentLoadedMediaId(): String? =
        JamPlaybackHooks.directControl?.currentMediaId() ?: model.player.state.value.track?.id

    fun hasPlayerErrorNow(): Boolean =
        JamPlaybackHooks.directControl?.hasPlayerError() ?: (model.player.state.value.error != null)

    fun resolvedDurationMs(trackId: String): Long = model.player.resolvedDurationFor(trackId).toLong()

    fun isJamModeActive(): Boolean = model.player.isJamModeActive()

    fun capturePreJamSnapshot(): Triple<List<Music>, Int, Long> = model.player.captureLocalSnapshot()

    fun exitJamPlayback(tracks: List<Music>, index: Int, positionMs: Long) =
        model.player.exitJamPlayback(tracks, index, positionMs)

    suspend fun searchCatalogForJam(query: String): List<Song> {
        val clean = query.trim()
        if (clean.isBlank()) return emptyList()
        val yt = runCatching { model.searchTracks(clean, LyraModel.TRACKS_YOUTUBE) }.getOrDefault(emptyList())
        val sp = runCatching { model.searchTracks(clean, LyraModel.TRACKS_SPOTIFY) }.getOrDefault(emptyList())
        val local = runCatching { model.searchTracks(clean, LyraModel.TRACKS_FILES) }.getOrDefault(emptyList())
        return (sp + yt + local)
            .sortedByDescending { it.durationMs > 0 }
            .distinctBy(Music::id)
            .map { it.toSong() }
    }

    /** One track chosen on its own, from search, history or a link: it plays now and its radio follows. */
    fun playTrack(item: Music) {
        jamController?.takeIf { it.isJamActive }?.let { jam ->
            jam.handleBrowsePlayRequested(listOf(item.toSong()), 0)
            return
        }
        mutableQueueName.value = item.title
        model.playWithRadio(item)
    }

    fun playSongsShuffled(songsToPlay: List<Song>, queueName: String = "") {
        if (songsToPlay.isEmpty()) return
        jamController?.takeIf { it.isJamActive }?.let { jam ->
            jam.handleBrowsePlayRequested(songsToPlay.shuffled(), 0)
            return
        }
        if (!model.player.state.value.shuffle) model.player.shuffle()
        playSongs(songsToPlay, songsToPlay.random(), queueName)
    }

    /** Opens the sheet content in place: tapping inside the live queue must not rebuild it. */
    fun showAndPlaySong(song: Song, contextSongs: List<Song>, queueName: String = "", indexInQueue: Int? = null) {
        jamController?.takeIf { it.isJamActive }?.let { jam ->
            val room = jam.uiState.value.room
            val idx = indexInQueue?.takeIf { room != null && it in room.queue.indices }
                ?: room?.queue?.indexOfFirst { it.track.id == song.id }?.takeIf { it >= 0 }
            if (idx != null) {
                jam.selectRoomTrack(idx)
            } else {
                jam.handleBrowsePlayRequested(listOf(song), 0)
            }
            return
        }
        val state = model.player.state.value
        val displayIndex = indexInQueue ?: contextSongs.indexOfFirst { it.id == song.id }
        // The live queue sheet shows the player's window: a tap in it moves within that window.
        if (displayIndex >= 0 && state.queue.size == contextSongs.size && state.queue.map(Music::id) == contextSongs.map(Song::id)) {
            model.player.seekToItem(displayIndex)
            return
        }
        mutableQueueName.value = queueName
        model.play(contextSongs.map(Song::toMusic), displayIndex.coerceAtLeast(0))
    }

    /** Random playback of a whole entity: album, artist or playlist of the library. */
    fun shuffleItem(item: Music) { scope.launch {
        val tracks = try { model.tracksOf(item) }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { emptyList() }
        if (tracks.isEmpty()) sendToast(context.getString(R.string.no_tracks_for, item.title))
        else playSongsShuffled(tracks.map { it.toSong() }, item.title)
    } }

    private fun withTracks(item: Music, action: (List<Music>) -> Unit) { scope.launch {
        val tracks = try { model.tracksOf(item) }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { emptyList() }
        if (tracks.isEmpty()) sendToast(context.getString(R.string.no_tracks_for, item.title))
        else action(tracks)
    } }

    fun playItem(item: Music) = withTracks(item) { tracks ->
        jamController?.takeIf { it.isJamActive }?.let { jam ->
            jam.handleBrowsePlayRequested(tracks.map { it.toSong() }, 0)
            return@withTracks
        }
        if (model.player.state.value.shuffle) model.player.shuffle()
        playSongs(tracks.map { it.toSong() }, tracks.first().toSong(), item.title)
    }
    fun addItemToQueue(item: Music) = withTracks(item) { tracks ->
        jamController?.takeIf { it.isJamActive }?.let { jam ->
            jam.handleAddSongsFromApp(tracks.map { it.toSong() }, insertNext = false)
            return@withTracks
        }
        model.player.addToQueue(tracks)
        sendToast(context.getString(R.string.queue_added))
    }
    fun addItemNext(item: Music) = withTracks(item) { tracks ->
        jamController?.takeIf { it.isJamActive }?.let { jam ->
            jam.handleAddSongsFromApp(tracks.map { it.toSong() }, insertNext = true)
            return@withTracks
        }
        model.player.playNext(tracks)
        sendToast(context.getString(R.string.queue_next))
    }

    /** Generating a radio takes a moment: say so, then open it once it starts playing. */
    fun startRadio(item: Music, open: (Music) -> Unit) {
        sendToast(context.getString(R.string.radio_preparing))
        model.loadRadio(item, open)
    }

    fun togglePin(item: Music) {
        val pinned = model.pins.value.any { it.id == item.id }
        model.togglePin(item)
        sendToast(if (pinned) context.getString(R.string.pin_removed) else context.getString(R.string.pin_added))
    }

    // Search history ----------------------------------------------------------------------------
    val searchHistory: StateFlow<List<Music>> = queueUndoDelegate.searchHistory
    fun rememberSearchResult(item: Music) = queueUndoDelegate.rememberSearchResult(item)
    fun forgetSearch(item: Music) = queueUndoDelegate.forgetSearch(item)
    fun clearSearchHistory() = queueUndoDelegate.clearSearchHistory()

    // Queue -------------------------------------------------------------------------------------
    fun addSongToQueue(song: Song) {
        jamController?.takeIf { it.isJamActive }?.let { jam ->
            jam.handleAddSongsFromApp(listOf(song), insertNext = false)
            return
        }
        model.player.addToQueue(listOf(song.toMusic()))
        sendToast(context.getString(R.string.queue_added))
    }
    fun addSongNextToQueue(song: Song) {
        jamController?.takeIf { it.isJamActive }?.let { jam ->
            jam.handleAddSongsFromApp(listOf(song), insertNext = true)
            return
        }
        model.player.playNext(listOf(song.toMusic()))
        sendToast(context.getString(R.string.queue_next))
    }

    fun removeSongFromQueue(songId: String) {
        jamController?.takeIf { it.isJamActive }?.let { jam ->
            jam.removeQueueItemBySongId(songId)
            return
        }
        val state = model.player.state.value
        val index = state.queue.indices.firstOrNull { it > state.index && state.queue[it].id == songId }
            ?: state.queue.indices.firstOrNull { state.queue[it].id == songId && it != state.index }
            ?: return
        val removed = state.queue[index]
        val wasQueued = model.player.isQueuedAt(index)
        model.player.removeAt(index)
        queueUndoDelegate.recordQueueRemovalForUndo(removed.toSong(), index, wasQueued)
    }
    fun removeSongFromQueueAt(queueIndex: Int, songId: String) {
        jamController?.takeIf { it.isJamActive }?.let { jam ->
            jam.removeQueueItemBySongId(songId)
            return
        }
        val state = model.player.state.value
        val index = if (queueIndex in state.queue.indices && queueIndex != state.index && state.queue[queueIndex].id == songId) {
            queueIndex
        } else {
            state.queue.indices.firstOrNull { it > state.index && state.queue[it].id == songId }
                ?: state.queue.indices.firstOrNull { state.queue[it].id == songId && it != state.index }
                ?: return
        }
        val removed = state.queue[index]
        val wasQueued = model.player.isQueuedAt(index)
        model.player.removeAt(index)
        queueUndoDelegate.recordQueueRemovalForUndo(removed.toSong(), index, wasQueued)
    }
    fun undoRemoveSongFromQueue() {
        val (song, index, wasQueued) = queueUndoDelegate.consumeQueueRemoveUndoWithFlag() ?: return
        model.player.insert(index, listOf(song.toMusic()), queued = wasQueued)
    }
    fun hideQueueItemUndoBar() = queueUndoDelegate.hideQueueItemUndoBar()
    fun reorderQueueItem(from: Int, to: Int) {
        jamController?.takeIf { it.isJamActive }?.let { jam ->
            jam.reorder(from, to)
            return
        }
        model.player.move(from, to)
    }
    fun clearQueueExceptCurrent() {
        jamController?.takeIf { it.isJamActive }?.let { jam ->
            jam.clearQueue()
            return
        }
        model.player.clearExceptCurrent()
    }

    // Mini player dismissal ----------------------------------------------------------------------
    fun dismissPlaylistAndShowUndo() {
        jamController?.takeIf { it.isJamActive }?.let {
            sendToast(context.getString(R.string.jam_error_host_only_queue))
            mutableMiniDismissing.value = false
            return
        }
        val state = model.player.state.value
        val (contextQueue, index) = model.player.context()
        model.player.stop()
        mutableMiniDismissing.value = false
        queueUndoDelegate.recordDismissedPlaylist(contextQueue, index, state.positionMs)
    }
    fun undoDismissPlaylist() {
        queueUndoDelegate.consumeDismissUndo()?.let { (queue, index, position) ->
            model.play(queue, index)
            scope.launch { delay(UNDO_SEEK_DELAY_MS); model.player.seek(position) }
        }
    }
    fun hideDismissUndoBar() = queueUndoDelegate.hideDismissUndoBar()

    // Sleep timer -------------------------------------------------------------------------------
    // The timer itself lives with playback (SleepTimer, watched by the playback service), so it
    // keeps running when these screens are gone. Here it is only shown and set.
    private val timer = app.lyra.music.playback.SleepTimer

    /** The time left as m:ss, or the songs left, or null when no timer is set. */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val activeTimerValueDisplay: StateFlow<String?> =
        kotlinx.coroutines.flow.combine(timer.deadline, timer.songsLeft) { deadline, songs -> deadline to songs }
            .transformLatest { (deadline, songs) ->
                when {
                    deadline != null -> while (true) {
                        val left = timer.remainingMs() ?: break
                        emit(formatTimerLeft(left))
                        if (left <= 0) break
                        delay(left % 1000 + 1)
                    }
                    songs == 1 -> emit(context.getString(R.string.timer_end_track))
                    songs > 1 -> emit(context.getString(R.string.sleep_timer_songs_left, songs))
                    else -> emit(null)
                }
            }
            .stateIn(scope, SharingStarted.Eagerly, null)
    val activeTimerDurationMinutes: StateFlow<Int?> = timer.minutes.asStateFlow()
    val isEndOfTrackTimerActive: StateFlow<Boolean> =
        timer.songsLeft.map { it == 1 }.stateIn(scope, SharingStarted.Eagerly, false)

    fun setSleepTimer(minutes: Int) = timer.start(minutes)
    fun setEndOfTrackTimer(enable: Boolean) = if (enable) timer.startAfterSongs(1) else timer.cancel()

    /** Songs still to finish before pausing, the playing one included; 0 when off. */
    val playCount: StateFlow<Float> =
        timer.songsLeft.map { it.toFloat() }.stateIn(scope, SharingStarted.Eagerly, 0f)

    /** Pauses once [count] songs have finished, the playing one first. */
    fun playCounted(count: Int) = if (count > 0) timer.startAfterSongs(count) else timer.cancel()
    fun cancelCountedPlay() { if (timer.songsLeft.value > 0) timer.cancel() }
    fun cancelSleepTimer() = timer.cancel()

    // Downloads ---------------------------------------------------------------------------------
    val downloads: StateFlow<Map<String, DownloadedTrack>> = downloadCoordinator.downloads
    val downloadCollections = downloadCoordinator.downloadCollections
    val requestedLibraryTab: MutableStateFlow<String?> = downloadCoordinator.requestedLibraryTab
    val downloadDestinationRequests: SharedFlow<Music> = downloadCoordinator.downloadDestinationRequests
    val downloadFolderSelectionRequests: SharedFlow<Unit> = downloadCoordinator.downloadFolderSelectionRequests
    val downloadFolderUri: StateFlow<Uri?> = downloadCoordinator.downloadFolderUri
    @Volatile internal var pendingFolderExportItem: Music? = null
    val downloadPreparations = downloadCoordinator.downloadPreparations

    /** Keeps the Spotify tracks of [item] on this device, stored as delivered: encrypted. */
    fun downloadItem(item: Music) = downloadCoordinator.downloadItem(item)
    fun toggleDownloadItem(item: Music) = downloadCoordinator.toggleDownloadItem(item)
    fun toggleDownloadSong(song: Song) = downloadCoordinator.toggleDownloadSong(song)
    fun requestDownloadFolderSelection() = downloadCoordinator.requestDownloadFolderSelection()
    fun rememberDownloadFolder(folderUri: Uri) = downloadCoordinator.rememberDownloadFolder(folderUri)

    /** Exports an item to the folder the user selected with Android's system document picker. */
    fun exportItemToFolder(item: Music, folderUri: Uri) = downloadCoordinator.exportItemToFolder(item, folderUri)
    fun removeDownloads(item: Music) = downloadCoordinator.removeDownloads(item)
    fun removeAllDownloads() = downloadCoordinator.removeAllDownloads()
    fun downloadsSizeBytes(): Long = downloadCoordinator.downloadsSizeBytes()
    val downloadsStoredBytes = downloadCoordinator.downloadsStoredBytes

    // Recent audio and catalogue kept on the device ----------------------------------------------
    fun audioCacheEntries(): List<CachedAudio> = downloadCoordinator.audioCacheEntries()
    fun audioCacheBytes(): Long = downloadCoordinator.audioCacheBytes()
    fun removeFromAudioCache(ids: Collection<String>) = downloadCoordinator.removeFromAudioCache(ids)
    fun clearAudioCache() = downloadCoordinator.clearAudioCache()
    fun setAudioCacheLimit(megabytes: Int) = downloadCoordinator.setAudioCacheLimit(megabytes)
    fun catalogBytes(): Long = downloadCoordinator.catalogBytes()
    fun clearCatalog() = downloadCoordinator.clearCatalog()
    fun freeStorageBytes(): Long = downloadCoordinator.freeStorageBytes()

    // Backup ------------------------------------------------------------------------------------
    private val backups by lazy {
        BackupManager(
            context = context,
            pins = model.pinnedStoreForBackup,
            playlists = model.localPlaylistStore,
            listeningHistory = model.listeningHistory,
            readYouTubeLikes = model::youTubeLikesSnapshot,
            writeYouTubeLikes = model::restoreYouTubeLikes,
        )
    }
    suspend fun exportBackup(): String = backups.export(searchHistory.value)
    suspend fun restoreBackup(content: String) {
        restoreBackupWithReport(content)
    }
    suspend fun restoreBackupWithReport(content: String): BackupManager.RestoreReport {
        val report = backups.restoreWithReport(content)
        queueUndoDelegate.writeHistory(report.searchHistory)
        AppLocales.apply(context, settings.value.language)
        return report
    }

    // Lyrics ------------------------------------------------------------------------------------
    val lyricsSearchUiState: StateFlow<LyricsSearchUiState> = lyricsCoordinator.lyricsSearchUiState
    val lyricsSyncOffset: StateFlow<Int> = lyricsCoordinator.lyricsSyncOffset
    val isImmersiveTemporarilyDisabled: StateFlow<Boolean> = lyricsCoordinator.isImmersiveTemporarilyDisabled

    /** Loads the current track's lyrics: saved ones, then Spotify and the lyrics providers left on in Settings. */
    fun loadLyricsForCurrentSong() = lyricsCoordinator.loadLyricsForCurrentSong()

    /** Called by the "fetch" dialog: the source chain, then its picker when asked for. */
    fun fetchLyricsForCurrentSong(forcePick: Boolean) = lyricsCoordinator.fetchLyricsForCurrentSong(forcePick)
    fun searchLyricsManually(title: String, artist: String?) = lyricsCoordinator.searchLyricsManually(title, artist)
    fun acceptLyricsSearchResultForCurrentSong(result: LyricsSearchResult) =
        lyricsCoordinator.acceptLyricsSearchResultForCurrentSong(result)
    fun importLyricsFromFile(import: ValidatedLyricsImport) = lyricsCoordinator.importLyricsFromFile(import)
    fun resetLyricsForCurrentSong() = lyricsCoordinator.resetLyricsForCurrentSong()

    /** Clears any cached lyrics for the active song and re-runs version-validated provider lookup. */
    fun refreshLyricsForCurrentSong() = lyricsCoordinator.refreshLyricsForCurrentSong()
    fun resetLyricsSearchState() = lyricsCoordinator.resetLyricsSearchState()
    fun setLyricsSyncOffset(songId: String, offset: Int) = lyricsCoordinator.setLyricsSyncOffset(songId, offset)
    fun setImmersiveTemporarilyDisabled(value: Boolean) = lyricsCoordinator.setImmersiveTemporarilyDisabled(value)
    fun clearSavedLyrics() = lyricsCoordinator.clearSavedLyrics()

    // Messages ----------------------------------------------------------------------------------
    private val mutableToasts = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val toastEvents: SharedFlow<String> = mutableToasts.asSharedFlow()
    fun sendToast(message: String) { mutableToasts.tryEmit(message) }

    companion object {
        const val KEY_PLAYLIST_SORT = "playlist_sort_"
        private const val UNDO_SEEK_DELAY_MS = 600L
    }
}

enum class PlaylistSort { DEFAULT, REVERSED, TITLE }

/** Title order follows the reader's language: accents, case and leading punctuation do not split the alphabet. */
fun <T> List<T>.sortedForPlaylist(sort: PlaylistSort, title: (T) -> String): List<T> = when (sort) {
    PlaylistSort.DEFAULT -> this
    PlaylistSort.REVERSED -> asReversed().toList()
    PlaylistSort.TITLE -> {
        val collator = java.text.Collator.getInstance().apply { strength = java.text.Collator.PRIMARY }
        sortedWith { first, second -> collator.compare(sortableTitle(title(first)), sortableTitle(title(second))) }
    }
}

/** Leading quotes, brackets and punctuation do not decide where a title files. */
fun sortableTitle(title: String): String = title.dropWhile { !it.isLetterOrDigit() }.ifEmpty { title }
