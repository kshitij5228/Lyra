package app.lyra.music

import android.app.Application
import androidx.core.content.edit
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.google.protobuf.InvalidProtocolBufferException
import app.lyra.music.data.spotify.CatalogDetail
import app.lyra.music.data.CatalogStore
import app.lyra.music.data.spotify.FavoriteChange
import app.lyra.music.data.NetworkMonitor
import app.lyra.music.data.spotify.SpotifyAuthRequired
import app.lyra.music.data.spotify.applyFavoriteChanges
import app.lyra.music.data.spotify.playlistMosaic
import app.lyra.music.data.decodePins
import app.lyra.music.data.encodePins
import app.lyra.music.data.spotify.HomeLibrary
import app.lyra.music.data.recommendations.HomeMood
import app.lyra.music.data.recommendations.HomeRecommendationPick
import app.lyra.music.data.recommendations.HomeRecommendationState
import app.lyra.music.data.recommendations.HomeRecommendationType
import app.lyra.music.data.recommendations.HomeRecommendationEngine
import app.lyra.music.data.recommendations.YouTubeHomeChip
import app.lyra.music.data.recommendations.YouTubeHomeState
import app.lyra.music.data.recommendations.YouTubeExploreCategory
import app.lyra.music.data.recommendations.YouTubeExploreState
import app.lyra.music.data.HistoryExternalBackup
import app.lyra.music.data.LOCAL_PLAYLIST_PREFIX
import app.lyra.music.data.LocalLibrary
import app.lyra.music.data.LocalPlaylistStore
import app.lyra.music.data.MusicKind
import app.lyra.music.data.isLocalPlaylist
import app.lyra.music.data.isLocalTrack
import app.lyra.music.data.source
import app.lyra.music.data.PinnedStore
import app.lyra.music.data.recommendations.RecommendationScorer
import app.lyra.music.data.recommendations.TasteFeedbackStore
import app.lyra.music.data.spotify.SpotifyAccount
import app.lyra.music.data.spotify.spotifyAttribute
import app.lyra.music.data.model.toSong
import app.lyra.music.ui.viewmodel.PlayerViewModel
import app.lyra.music.data.spotify.SpotifyCatalog
import app.lyra.music.data.playlist.SpotifyPlaylists
import app.lyra.music.data.spotify.SpotifyLibrary
import app.lyra.music.data.spotify.SpotifyLyricsSource
import app.lyra.music.data.spotify.SpotifyRadio
import app.lyra.music.playback.SpotifyPlayer
import app.lyra.music.playback.Playback
import app.lyra.music.data.spotify.SessionVault
import app.lyra.music.data.Music
import app.lyra.music.data.spotify.SpotifyFailure
import app.lyra.music.data.spotify.SpotifyUserProfile
import app.lyra.music.data.spotify.SpotifyUserProfileCodec
import app.lyra.music.data.spotify.spotifyCurrentUserProfile
import app.lyra.music.data.spotify.BackgroundRequests
import app.lyra.music.data.spotify.SpotifySearch
import app.lyra.music.data.spotify.SpotifySession
import app.lyra.music.data.spotify.SpotifyTransport
import app.lyra.music.data.youtube.YTM_PLAYLIST_PREFIX
import app.lyra.music.data.youtube.YTM_TRACK_PREFIX
import app.lyra.music.data.youtube.isYouTubeTrack
import app.lyra.music.data.youtube.YouTubeAccount
import app.lyra.music.data.youtube.YouTubeAccountInfo
import app.lyra.music.data.youtube.YouTubeAccountPlaylist
import app.lyra.music.data.youtube.YouTubeAuthRequired
import app.lyra.music.data.youtube.YouTubeFailure
import app.lyra.music.data.youtube.YouTubeLibrary
import app.lyra.music.data.youtube.YouTubeMusic
import app.lyra.music.data.youtube.YouTubePages
import app.lyra.music.data.youtube.YouTubePodcastFeed
import app.lyra.music.data.youtube.YouTubePodcastFeedState
import app.lyra.music.data.youtube.YouTubePodcasts
import app.lyra.music.data.youtube.YTM_ARTIST_PREFIX
import app.lyra.music.data.youtube.YTM_ALBUM_PREFIX
import app.lyra.music.data.youtube.youTubeVideoId
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.Locale
import java.util.UUID
import app.lyra.music.utils.parseSongCount
import app.lyra.music.utils.formatSongCount
import app.lyra.music.data.AudioIndex
import app.lyra.music.data.HistoryEntry
import app.lyra.music.data.LOCAL_TRACK_PREFIX
import app.lyra.music.data.ListeningHistoryStore
import app.lyra.music.data.LocalFileIndex as StoredLocalFileIndex
import app.lyra.music.data.MusicSource
import app.lyra.music.data.playlist.PlaylistKind
import app.lyra.music.data.playlist.SpotifyPublicPlaylist
import app.lyra.music.data.recommendations.YouTubeHomeShelf
import app.lyra.music.data.addons.AddonResolver
import app.lyra.music.data.addons.AddonStore
import app.lyra.music.data.collapseRepeats
import app.lyra.music.data.diagnostics.DiagnosticLog
import app.lyra.music.data.diagnostics.buildDiagnosticReport
import app.lyra.music.data.mergeHistory
import app.lyra.music.data.spotifyRecentPlays
import app.lyra.music.data.storage.LocalTrackIntegrity
import app.lyra.music.data.youtube.MatchQuery
import app.lyra.music.data.youtube.TrackMatcher
import app.lyra.music.playback.DownloadCenter

/**
 * What a search reads. [All], the default, mixes Spotify (with an account), YouTube Music and device files.
 * [Addons] reads the listener's add-ons only, and only when one is enabled.
 */
enum class SearchSource { All, Spotify, YouTubeMusic, Local, Addons }

data class Discovery(
    val query: String = "",
    val loading: Boolean = false,
    val results: List<Music> = emptyList(),
    /** Spotify's next page token. */
    val nextPage: String? = null,
    /** YouTube Music's continuation token. */
    val youTubeNext: String? = null,
    val error: String? = null,
    val spotifyEnabled: Boolean = false,
    val source: SearchSource = SearchSource.All,
    val addonsEnabled: Boolean = false,
) {
    /** The source actually searched: Spotify needs an account, add-ons an enabled add-on. */
    val activeSource: SearchSource get() = when {
        !spotifyEnabled && source == SearchSource.Spotify -> SearchSource.All
        !addonsEnabled && source == SearchSource.Addons -> SearchSource.All
        else -> source
    }
    val hasMore: Boolean get() = nextPage != null || youTubeNext != null
}

data class AccountUi(
    val working: Boolean = false,
    val codeLength: Int? = null,
    val codeEmail: String? = null,
    val error: String? = null,
    val restoring: Boolean = false,
)

data class LibraryUi(val content: HomeLibrary? = null, val loading: Boolean = false, val error: String? = null) {
    val items: List<Music> get() = content?.let { it.playlists + it.albums + it.artists }.orEmpty()
    val tracks: List<Music> get() = content?.savedTracks.orEmpty()
}
data class DetailUi(val content: CatalogDetail? = null, val loading: Boolean = false, val error: String? = null)

class LyraModel(private val app: Application) : AndroidViewModel(app) {
    val player = SpotifyPlayer(app, viewModelScope)
    private val pinnedStore = PinnedStore(app, deferLoad = true)
    val pins = pinnedStore.pins
    fun togglePin(item: Music) = pinnedStore.toggle(item)
    val hiddenFromDial = pinnedStore.hiddenFromDial
    fun removeFromDial(item: Music) = pinnedStore.removeFromDial(item)
    fun savedDial(name: String) = editorialFeed.savedDial(name)
    fun saveDial(name: String, key: String, items: List<Music>) = editorialFeed.saveDial(name, key, items)
    fun movePin(from: Int, to: Int) = pinnedStore.move(from, to)
    private val uiDelegate = lazy { PlayerViewModel(this, viewModelScope) }
    val ui by uiDelegate
    val localLibrary = LocalLibrary(app)
    private val mutableLocalTracks = MutableStateFlow<List<Music>>(emptyList())
    val localTracks = mutableLocalTracks.asStateFlow()
    @Volatile private var localLibraryScanned = false
    val localPlaylistStore = LocalPlaylistStore(app, deferLoad = true)
    val listeningHistory = ListeningHistoryStore(app)
    val historyExternalBackup = HistoryExternalBackup(app)
    private var historyBackupSyncJob: Job? = null
    val tasteFeedback = TasteFeedbackStore(app)
    init {
        listeningHistory.onChanged = { scheduleHistoryExternalBackupSync() }
    }

    internal fun scheduleHistoryExternalBackupSync() {
        if (historyExternalBackup.folderUri.value == null) return
        historyBackupSyncJob?.cancel()
        historyBackupSyncJob = viewModelScope.launch(Dispatchers.IO) {
            delay(2_000L)
            syncFullAutoBackupNow()
        }
    }

    internal suspend fun syncFullAutoBackupNow(): Boolean {
        val uri = historyExternalBackup.folderUri.value ?: return false
        return runCatching {
            val fullJson = ui.exportBackup()
            if (fullJson.isNotBlank()) historyExternalBackup.saveSnapshot(fullJson, uri) else false
        }.getOrDefault(false)
    }
    val localPlaylists = localPlaylistStore.playlists
    fun refreshLocalTracks() {
        viewModelScope.launch {
            val permitted = localLibrary.hasPermission()
            val loaded = localLibrary.load()
            localLibraryScanned = permitted
            mutableLocalTracks.value = loaded
        }
    }
    val pinnedStoreForBackup get() = pinnedStore
    private val preferences by lazy { app.getSharedPreferences("music_library", 0) }
    private val mutableSpotifyAccountProfile = MutableStateFlow<SpotifyUserProfile?>(null)
    val spotifyAccountProfile = mutableSpotifyAccountProfile.asStateFlow()
    private var lastOpenedArtist: Music? = null
    private val savedIds = MutableStateFlow<Set<String>>(emptySet())
    val favorites = savedIds.asStateFlow()
    /**
     * YouTube Music tracks the user liked, newest first. Spotify's liked songs cannot hold them, so
     * they are kept on the device and shown at the top of the liked songs; with a Google account they
     * are also liked on YouTube Music.
     */
    private val youTubeLikes = MutableStateFlow<List<Music>>(emptyList())
    private var youTubeLikesDirty = false

    internal fun youTubeLikesSnapshot(): List<Music> = youTubeLikes.value

    internal fun restoreYouTubeLikes(items: List<Music>) {
        val sanitized = items.filter { it.kind == MusicKind.Track }.distinctBy(Music::id)
        youTubeLikesDirty = true
        youTubeLikes.value = sanitized
        viewModelScope.launch(Dispatchers.IO) {
            preferences.edit { putString(KEY_YOUTUBE_LIKES, encodePins(sanitized)) }
        }
        val current = mutableLibrary.value
        if (current.content != null) installLibrary(current.content, current.loading)
        else {
            val ids = sanitized.mapTo(HashSet(), Music::id)
            savedIds.update { existing -> existing.filterNot { it.startsWith(YTM_TRACK_PREFIX) }.toSet() + ids }
        }
    }

    private val mutableDiscovery = MutableStateFlow(Discovery())
    val discovery = mutableDiscovery.asStateFlow()
    private var accountJob: Job? = null
    private val mutableAccount = MutableStateFlow(AccountUi())
    val account = mutableAccount.asStateFlow()
    /** The app is used without a Spotify account: local files, YouTube Music and multi-service playlists. */
    private val mutableGuest = MutableStateFlow(false)
    private var guestDirty = false
    val guest = mutableGuest.asStateFlow()
    fun continueWithoutAccount() {
        guestDirty = true
        preferences.edit { putBoolean(KEY_GUEST, true) }
        mutableGuest.value = true
        if (remote == null) installLibrary(emptyLibrary(), false)
        search(discovery.value.query)
    }
    /** Back to the sign-in screen, from the settings of a guest. */
    fun showSignIn() {
        guestDirty = true
        preferences.edit { putBoolean(KEY_GUEST, false) }
        mutableGuest.value = false
    }
    private val transport = SpotifyTransport()
    private val vault = SessionVault(app)
    private val devicePreferences by lazy { app.getSharedPreferences("spotify_device", 0) }
    private val deviceId by lazy {
        devicePreferences.getString("id", null) ?: UUID.randomUUID().toString().also { id ->
            devicePreferences.edit { putString("id", id) }
        }
    }
    private var pendingCode: CompletableDeferred<String>? = null
    private val loginFlowId by lazy { UUID.randomUUID().toString() }
    private var remote: SpotifySearch? = null
    private var catalog: SpotifyCatalog? = null
    private var collections: SpotifyLibrary? = null
    private var radio: SpotifyRadio? = null
    private var spotifyProfileJob: Job? = null
    private var libraryJob: Job? = null
    private val detailJobs = mutableMapOf<String, Job>()
    private val pendingMutations = mutableSetOf<String>()
    private val store = CatalogStore(app)
    internal val catalogStore get() = store
    /** Likes the library read does not show yet. Main thread only. */
    private val favoriteChanges = LinkedHashMap<String, FavoriteChange>()
    /** Mosaic covers of playlists without their own picture, from their stored pages. Main thread only. */
    private val playlistCovers = HashMap<String, String>()
    private fun rememberCover(detail: CatalogDetail) {
        val item = detail.item
        if (item.kind != MusicKind.Playlist || item.imageUrl == null || playlistCovers[item.id] == item.imageUrl) return
        val shown = mutableLibrary.value.content?.playlists?.firstOrNull { it.id == item.id } ?: return
        if (shown.imageUrl != null && shown.id !in playlistCovers) return
        playlistCovers[item.id] = item.imageUrl
        saveCovers()
        mutableLibrary.value.content?.let { installLibrary(it, mutableLibrary.value.loading) }
    }
    private val coverLookups = HashSet<String>()
    /** A playlist without picture whose page is on the device gets its mosaic without a request. */
    private fun coverFromStoredPage(id: String) {
        if (!coverLookups.add(id)) return
        viewModelScope.launch {
            val detail = withContext(Dispatchers.IO) { store.loadDetail(id) } ?: return@launch
            val cover = playlistMosaic(detail.tracks) ?: return@launch
            playlistCovers[id] = cover
            saveCovers()
            mutableLibrary.value.content?.let { installLibrary(it, mutableLibrary.value.loading) }
        }
    }
    private fun saveCovers() = preferences.edit { putString(KEY_PLAYLIST_COVERS, org.json.JSONObject(playlistCovers as Map<*, *>).toString()) }
    private fun loadCovers() {
        val json = runCatching { org.json.JSONObject(preferences.getString(KEY_PLAYLIST_COVERS, null) ?: return) }.getOrNull() ?: return
        json.keys().forEach { playlistCovers[it] = json.getString(it) }
    }
    private var offlineSyncJob: Job? = null
    val online = NetworkMonitor.online
    private val mutableLibrary = MutableStateFlow(LibraryUi())
    val library = mutableLibrary.asStateFlow()
    private val mutableDetails = MutableStateFlow<Map<String, DetailUi>>(emptyMap())
    val details = mutableDetails.asStateFlow()
    private val mutableRecent = MutableStateFlow<List<Music>>(emptyList())
    val recent = mutableRecent.asStateFlow()
    private val mutableMessage = MutableStateFlow<String?>(null)
    val message = mutableMessage.asStateFlow()

    // YouTube Music account ----------------------------------------------------------------------

    val youTubeAccount = YouTubeAccount.info
    private val mutableYouTubePlaylists = MutableStateFlow<List<Music>>(emptyList())
    /** The Google account's YouTube Music playlists, as last read; kept on the device between starts. */
    val youTubePlaylists = mutableYouTubePlaylists.asStateFlow()
    private val mutableYouTubeLoading = MutableStateFlow(false)
    val youTubeLoading = mutableYouTubeLoading.asStateFlow()
    private val mutableYouTubeEditable = MutableStateFlow<Set<String>>(emptySet())
    /** Playlists whose page showed the owner's editing header. */
    val youTubeEditable = mutableYouTubeEditable.asStateFlow()
    /** Row identifiers of the account's playlists as last read, to remove one row. Main thread only. */
    private val youTubeRows = HashMap<String, YouTubeAccountPlaylist>()
    private var youTubeJob: Job? = null

    /** Checks the cookies of Google's sign-in page, keeps them, then reads the library. */
    suspend fun connectGoogle(cookie: String, visitorData: String?, dataSyncId: String?): YouTubeAccountInfo {
        val info = withContext(Dispatchers.IO) { YouTubeAccount.connect(cookie, visitorData, dataSyncId) }
        // The cookies are now kept encrypted: the WebView's own copy is removed.
        runCatching { android.webkit.CookieManager.getInstance().apply { removeAllCookies(null); flush() } }
        refreshYouTubeLibrary()
        loadPodcastFeed(force = true)
        return info
    }

    /** Forgets the Google account on this device. Its playlists stay on YouTube Music. */
    fun disconnectGoogle() {
        youTubeJob?.cancel()
        YouTubeAccount.clear()
        runCatching { android.webkit.CookieManager.getInstance().apply { removeAllCookies(null); flush() } }
        val ids = mutableYouTubePlaylists.value.map(Music::id).toSet()
        ids.forEach { detailJobs.remove(it)?.cancel() }
        mutableYouTubePlaylists.value = emptyList()
        mutableYouTubeEditable.value = emptySet()
        youTubeRows.clear()
        preferences.edit { remove(KEY_YOUTUBE_PLAYLISTS); remove(KEY_YOUTUBE_EDITABLE) }
        mutableDetails.update { it - ids }
        // Pages read with the account (private playlists included) do not stay on the device.
        viewModelScope.launch(Dispatchers.IO) { ids.forEach(store::removeDetail) }
        loadPodcastFeed(force = true)
    }

    private fun youTubeAccountLost(failure: YouTubeAuthRequired) {
        disconnectGoogle()
        mutableMessage.value = app.getString(R.string.google_session_closed)
        DiagnosticLog.recordFailure("youtube-account", failure)
    }

    fun refreshYouTubeLibrary() {
        if (!YouTubeAccount.signedIn || !online.value || youTubeJob?.isActive == true) return
        youTubeJob = viewModelScope.launch {
            mutableYouTubeLoading.value = true
            try {
                val playlists = withContext(Dispatchers.IO) { YouTubeLibrary.libraryPlaylists() }
                installYouTubePlaylists(playlists)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (auth: YouTubeAuthRequired) { youTubeAccountLost(auth) }
            catch (failure: Exception) {
                DiagnosticLog.recordFailure("youtube-library", failure)
            } finally { mutableYouTubeLoading.value = false }
        }
    }

    private fun installYouTubePlaylists(playlists: List<Music>) {
        // A playlist without a cover of its own shows the covers of its tracks, once its page is known.
        val shown = playlists.map { playlist ->
            if (playlist.imageUrl != null) playlist
            else mutableDetails.value[playlist.id]?.content?.item?.imageUrl?.let { playlist.copy(imageUrl = it) } ?: playlist
        }
        shown.forEach { ui.register(it) }
        mutableYouTubePlaylists.value = shown
        preferences.edit { putString(KEY_YOUTUBE_PLAYLISTS, encodePins(shown)) }
    }

    private fun markYouTubeEditable(id: String, editable: Boolean) {
        val next = if (editable) mutableYouTubeEditable.value + id else mutableYouTubeEditable.value - id
        if (next == mutableYouTubeEditable.value) return
        mutableYouTubeEditable.value = next
        preferences.edit { putStringSet(KEY_YOUTUBE_EDITABLE, next) }
    }

    /** Whether the signed-in account can change this YouTube Music playlist. */
    fun youTubePlaylistOwned(item: Music): Boolean {
        if (!item.id.startsWith(YTM_PLAYLIST_PREFIX) || youTubeAccount.value == null) return false
        if (item.id in youTubeEditable.value) return true
        val listed = mutableYouTubePlaylists.value.firstOrNull { it.id == item.id } ?: item
        return item.id != YTM_PLAYLIST_PREFIX + "LM" && listed.ownerUsername != null && listed.ownerUsername == youTubeAccount.value?.name
    }

    /** Reads a YouTube Music playlist: with the account when there is one (private playlists, row ids), anonymously otherwise. */
    private suspend fun fetchYouTubePlaylist(item: Music): CatalogDetail {
        val id = item.id.removePrefix(YTM_PLAYLIST_PREFIX)
        val (title, image, tracks) = if (YouTubeAccount.signedIn) {
            val playlist = withContext(Dispatchers.IO) { YouTubeLibrary.playlist(id) }
            youTubeRows[item.id] = playlist
            markYouTubeEditable(item.id, playlist.editable)
            Triple(playlist.title, playlist.imageUrl, playlist.tracks)
        } else {
            val playlist = withContext(Dispatchers.IO) { YouTubeMusic.playlist(id) }
            Triple(playlist.title, playlist.imageUrl, playlist.tracks)
        }
        val music = item.copy(title = title.ifBlank { item.title }, subtitle = formatSongCount(tracks.size),
            imageUrl = image ?: playlistMosaic(tracks) ?: item.imageUrl, tracks = tracks.map(Music::id))
        val detail = CatalogDetail(music, tracks, total = tracks.size)
        installYouTubeDetail(detail)
        return detail
    }

    private suspend fun installYouTubeDetail(detail: CatalogDetail) {
        val item = detail.item
        ui.register(item)
        mutableDetails.update { it + (item.id to DetailUi(detail)) }
        withContext(Dispatchers.IO) { store.saveDetail(item.id, detail) }
        val listed = mutableYouTubePlaylists.value
        if (listed.any { it.id == item.id }) installYouTubePlaylists(listed.map {
            if (it.id == item.id) it.copy(title = item.title, imageUrl = it.imageUrl ?: item.imageUrl) else it
        })
    }

    private fun loadYouTubePlaylist(item: Music, refresh: Boolean) {
        val shown = mutableDetails.value[item.id]
        if (!refresh && shown?.content != null && shown.error == null) return
        if (shown?.loading == true && !refresh) return
        detailJobs[item.id]?.cancel()
        detailJobs[item.id] = viewModelScope.launch {
            var known = shown?.content
            if (known == null) known = withContext(Dispatchers.IO) { store.loadDetail(item.id) }
            mutableDetails.update { it + (item.id to DetailUi(known, loading = online.value)) }
            if (!online.value) {
                if (known == null) mutableDetails.update { it + (item.id to DetailUi(error = app.getString(R.string.youtube_playlist_failed))) }
                return@launch
            }
            try { fetchYouTubePlaylist(item) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (auth: YouTubeAuthRequired) { youTubeAccountLost(auth); mutableDetails.update { it + (item.id to DetailUi(known)) } }
            catch (failure: Exception) {
                DiagnosticLog.recordFailure("youtube-playlist", failure)
                mutableDetails.update { it + (item.id to if (known != null) DetailUi(known)
                    else DetailUi(error = app.getString(R.string.youtube_playlist_failed))) }
            }
        }
    }

    /** YouTube Music album and artist pages: kept on the device like Spotify's, read again when older than a day. */
    private fun loadYouTubePage(item: Music, refresh: Boolean) {
        val shown = mutableDetails.value[item.id]
        if (!refresh && shown?.content != null && shown.error == null) return
        if (shown?.loading == true && !refresh) return
        detailJobs[item.id]?.cancel()
        detailJobs[item.id] = viewModelScope.launch {
            val known = shown?.content ?: withContext(Dispatchers.IO) { store.loadDetail(item.id) }
            val age = withContext(Dispatchers.IO) { store.detailAgeMs(item.id) }
            if (known != null && (!online.value || (!refresh && age < YOUTUBE_PAGE_TTL_MS))) {
                mutableDetails.update { it + (item.id to DetailUi(known)) }
                return@launch
            }
            mutableDetails.update { it + (item.id to DetailUi(known, loading = true)) }
            try {
                val page = withContext(Dispatchers.IO) {
                    if (item.id.startsWith(YTM_ALBUM_PREFIX))
                        YouTubePages.album(item.id.removePrefix(YTM_ALBUM_PREFIX))
                    else YouTubePages.artist(item.id.removePrefix(YTM_ARTIST_PREFIX))
                }
                (page.related + page.item).forEach(ui::register)
                mutableDetails.update { it + (item.id to DetailUi(page)) }
                withContext(Dispatchers.IO) { store.saveDetail(item.id, page) }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) {
                DiagnosticLog.recordFailure("youtube-page-${item.kind.name.lowercase()}", failure)
                mutableDetails.update { it + (item.id to if (known != null) DetailUi(known) else DetailUi(error = readable(failure))) }
            }
        }
    }

    private suspend fun youTubeTracks(item: Music): List<Music> {
        mutableDetails.value[item.id]?.content?.takeIf { it.nextPage == null }?.let { return it.tracks }
        if (online.value) try { return fetchYouTubePlaylist(item).tracks }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (auth: YouTubeAuthRequired) { youTubeAccountLost(auth) }
        catch (_: IOException) { /* What the device has is used. */ }
        return withContext(Dispatchers.IO) { store.loadDetail(item.id) }?.tracks.orEmpty()
    }

    /** Creates a playlist on the Google account. Only YouTube Music tracks go in. */
    internal suspend fun createYouTubePlaylist(name: String, tracks: List<Music>, public: Boolean): Music {
        val wanted = tracks.filter { it.youTubeVideoId != null }
        val result = try {
            withContext(Dispatchers.IO) {
                YouTubeLibrary.create(name, wanted.mapNotNull { it.youTubeVideoId }, if (public) YouTubeLibrary.PUBLIC else YouTubeLibrary.PRIVATE)
            }
        } catch (auth: YouTubeAuthRequired) { youTubeAccountLost(auth); throw auth }
        val id = result.id
        val kept = wanted.filterNot { it.youTubeVideoId in result.refused }
        reportRefused(result.refused.size)
        val created = Music(YTM_PLAYLIST_PREFIX + id, name.trim(), formatSongCount(kept.size), MusicKind.Playlist,
            imageUrl = playlistMosaic(kept) ?: kept.firstNotNullOfOrNull(Music::imageUrl), tracks = kept.map(Music::id),
            ownerUsername = youTubeAccount.value?.name)
        markYouTubeEditable(created.id, true)
        installYouTubePlaylists(listOf(created) + mutableYouTubePlaylists.value.filterNot { it.id == created.id })
        installYouTubeDetail(CatalogDetail(created, kept))
        return created
    }

    internal suspend fun addYouTubePlaylistTracks(playlist: Music, tracks: List<Music>) {
        val kept = withContext(Dispatchers.IO) {
            tracks.mapNotNull { track ->
                if (track.youTubeVideoId != null) track
                else TrackMatcher.resolve(MatchQuery(track.id, track.title, track.subtitle, track.durationMs))?.let { videoId ->
                    track.copy(id = "$YTM_TRACK_PREFIX$videoId")
                }
            }
        }
        if (kept.isEmpty()) throw IllegalArgumentException(app.getString(R.string.youtube_playlist_only_youtube))
        val refused = try { withContext(Dispatchers.IO) { YouTubeLibrary.add(playlist.id, kept.mapNotNull { it.youTubeVideoId }) } }
        catch (auth: YouTubeAuthRequired) { youTubeAccountLost(auth); throw auth }
        reportRefused(refused.size)
        detailJobs.remove(playlist.id)?.cancel()
        // New rows have ids only the page knows: the next removal reads it again.
        youTubeRows.remove(playlist.id)
        val content = mutableDetails.value[playlist.id]?.content ?: CatalogDetail(playlist, emptyList())
        val tracksNow = content.tracks + kept.filterNot { it.youTubeVideoId in refused }
        installYouTubeDetail(content.copy(item = content.item.copy(subtitle = formatSongCount(tracksNow.size),
            imageUrl = content.item.imageUrl ?: playlistMosaic(tracksNow)), tracks = tracksNow, total = tracksNow.size))
    }

    private fun reportRefused(count: Int) {
        if (count > 0) mutableMessage.value = app.resources.getQuantityString(R.plurals.youtube_tracks_refused, count, count)
    }

    /** Removes the row at [index] of the playlist as shown; other copies of the same track stay. */
    internal suspend fun removeYouTubePlaylistTrack(playlist: Music, index: Int) {
        val content = mutableDetails.value[playlist.id]?.content ?: return
        val track = content.tracks.getOrNull(index) ?: return
        val videoId = track.youTubeVideoId ?: return
        val occurrence = content.tracks.take(index).count { it.id == track.id }
        fun rowOf(rows: YouTubeAccountPlaylist) = rows.tracks.withIndex().filter { it.value.id == track.id }.getOrNull(occurrence)?.index
        try {
            var rows = youTubeRows[playlist.id]?.takeIf { it.tracks.map(Music::id) == content.tracks.map(Music::id) }
            if (rows == null) rows = withContext(Dispatchers.IO) { YouTubeLibrary.playlist(playlist.id) }
            val row = rowOf(rows) ?: throw YouTubeFailure(app.getString(R.string.youtube_playlist_row_gone))
            val setVideoId = rows.setVideoIds[row] ?: throw YouTubeFailure(app.getString(R.string.youtube_playlist_row_gone))
            withContext(Dispatchers.IO) { YouTubeLibrary.remove(playlist.id, videoId, setVideoId) }
            detailJobs.remove(playlist.id)?.cancel()
            val remaining = rows.copy(tracks = rows.tracks.filterIndexed { i, _ -> i != row },
                setVideoIds = rows.setVideoIds.filterIndexed { i, _ -> i != row })
            youTubeRows[playlist.id] = remaining
            val item = content.item.copy(subtitle = formatSongCount(remaining.tracks.size), tracks = remaining.tracks.map(Music::id))
            installYouTubeDetail(content.copy(item = item, tracks = remaining.tracks, total = remaining.tracks.size))
        } catch (auth: YouTubeAuthRequired) { youTubeAccountLost(auth); throw auth }
    }

    /** Whether the playlist is public, read from its page. */
    internal suspend fun youTubePlaylistPublic(playlist: Music): Boolean {
        val rows = youTubeRows[playlist.id] ?: withContext(Dispatchers.IO) { YouTubeLibrary.playlist(playlist.id) }.also { youTubeRows[playlist.id] = it }
        return rows.privacy == YouTubeLibrary.PUBLIC
    }

    internal suspend fun editYouTubePlaylist(playlist: Music, name: String, public: Boolean) {
        try {
            withContext(Dispatchers.IO) {
                if (name.trim() != playlist.title) YouTubeLibrary.rename(playlist.id, name)
                YouTubeLibrary.setPrivacy(playlist.id, if (public) YouTubeLibrary.PUBLIC else YouTubeLibrary.PRIVATE)
            }
        } catch (auth: YouTubeAuthRequired) { youTubeAccountLost(auth); throw auth }
        youTubeRows[playlist.id]?.let { youTubeRows[playlist.id] = it.copy(title = name.trim(), privacy = if (public) YouTubeLibrary.PUBLIC else YouTubeLibrary.PRIVATE) }
        val renamed = playlist.copy(title = name.trim())
        ui.register(renamed)
        installYouTubePlaylists(mutableYouTubePlaylists.value.map { if (it.id == playlist.id) it.copy(title = renamed.title) else it })
        mutableDetails.value[playlist.id]?.content?.let { installYouTubeDetail(it.copy(item = it.item.copy(title = renamed.title))) }
    }

    /** Keep the Podcasts tab warm and show its last matching feed before a network refresh finishes. */
    fun loadPodcastFeed(force: Boolean = false) = editorialFeed.loadPodcastFeed(force)

    fun refreshPodcastFeed() = editorialFeed.refreshPodcastFeed()

    fun loadMorePodcastFeed() = editorialFeed.loadMorePodcastFeed()

    /*
     * Everything the start-up work below can reach is declared above it. Kotlin sets properties in
     * the order they are written, and the coroutines `init` starts run at once on the main thread:
     * one that reached a property written further down found it still null, and `ui`, built then
     * for a saved local playlist, kept that null and crashed the player's queue.
     */
    private val requestedCovers = HashSet<String>()
    private var coversRequested = 0
    private var upNextJob: Job? = null
    private var radioRefreshJob: Job? = null
    private var radioAutoRefillJob: Job? = null
    private var lastRadioAutoRefillTrackId: String? = null
    private var radioAutoNoFreshSeedKey: String? = null
    private val mutableRadioRefreshInProgress = MutableStateFlow(false)
    val radioRefreshInProgress = mutableRadioRefreshInProgress.asStateFlow()
    internal val spotifyPlaylists = SpotifyPlaylists(app)
    private var lyrics: SpotifyLyricsSource? = null
    private val editorialFeed = EditorialFeedDelegate(
        scope = viewModelScope,
        preferences = preferences,
        isOnline = { online.value },
        isPlaybackBuffering = { player.state.value.buffering },
        isNavigationWarmupAllowed = {
            if (!online.value) false
            else {
                val connectivity = app.getSystemService(android.net.ConnectivityManager::class.java)
                val activityManager = app.getSystemService(android.app.ActivityManager::class.java)
                connectivity?.isActiveNetworkMetered == false && activityManager?.isLowRamDevice != true
            }
        },
        isExternalStartupBusy = {
            mutableAccount.value.restoring || mutableLibrary.value.loading || (youTubeJob?.isActive == true)
        },
        readYouTubeAccount = { YouTubeAccount.info.value to YouTubeAccount.signedIn },
        refreshLibrary = ::refreshLibrary,
        savedTrackUris = { mutableLibrary.value.content?.savedTrackUris.orEmpty() },
        youTubeLikedTrackIds = { youTubeLikes.value.map(Music::id) },
        pinnedIds = { pins.value.mapTo(HashSet(), Music::id) },
        readSavedDial = pinnedStore::savedDial,
        writeSavedDial = pinnedStore::saveDial,
        loadListeningHistory = { listeningHistory.load() },
        listeningHistoryEntries = { listeningHistory.entries.value },
        loadTasteFeedback = { tasteFeedback.load() },
        tasteFeedbackSnapshot = { tasteFeedback.snapshot.value },
        onYouTubeAuthRequired = ::youTubeAccountLost,
        readableError = ::readable,
        offlinePodcastMessage = { app.getString(R.string.podcasts_offline_message) },
        podcastLoadErrorMessage = { app.getString(R.string.podcasts_load_error_message) },
        preloadLastOpenedArtist = {
            val artist = lastOpenedArtist?.takeIf { it.kind == MusicKind.Artist }
            if (artist != null && !(artist.id.startsWith("spotify:") && (catalog == null || offlineSyncJob?.isActive == true))) {
                loadDetail(artist)
                detailJobs[artist.id]?.join()
            }
        },
        prefetchImage = { art ->
            val request = coil.request.ImageRequest.Builder(app)
                .data(art)
                .size(coil.size.Size(300, 300))
                .memoryCachePolicy(coil.request.CachePolicy.ENABLED)
                .diskCachePolicy(coil.request.CachePolicy.ENABLED)
                .allowHardware(false)
                .build()
            coil.Coil.imageLoader(app).execute(request)
        },
        cachedPodcasts = { identity, region -> YouTubePodcasts.cached(app, identity, region) },
        savePodcastCache = { identity, region, feed, savedAtMs ->
            YouTubePodcasts.saveCache(app, identity, region, feed, savedAtMs)
        },
    )
    val homeRecommendations = editorialFeed.homeRecommendations
    val youTubeHome = editorialFeed.youTubeHome
    val youTubeExplore = editorialFeed.youTubeExplore
    val podcastFeed = editorialFeed.podcastFeed
    private val playlistTransfer = PlaylistTransferDelegate(
        scope = viewModelScope,
        coversDir = java.io.File(app.filesDir, "playlist-covers"),
        readLocalPlaylistCover = { id -> localPlaylistStore.get(id)?.cover },
        writeLocalPlaylistCover = { id, cover -> localPlaylistStore.setCover(id, cover) },
        createLocalPlaylist = { name, tracks, cover -> localPlaylistStore.create(name, tracks, cover) },
        updateLocalPlaylistTracks = localPlaylistStore::updateTracks,
        getLocalPlaylist = localPlaylistStore::get,
        createSpotifyPlaylist = ::createSpotifyPlaylist,
        addSpotifyPlaylistTracks = ::addSpotifyPlaylistTracks,
        createYouTubePlaylist = ::createYouTubePlaylist,
        isSpotifySignedIn = { remote != null },
        isYouTubeSignedIn = { YouTubeAccount.signedIn },
        isCatalogAvailable = { catalog != null },
        isOnline = { online.value },
        resolveTracks = ::tracksOf,
        withLocalFiles = ::withLocalFiles,
        searchSpotifyTracks = { text ->
            val search = remote ?: throw SpotifyFailure("Sign in to Spotify first.")
            val locale = app.resources.configuration.locales.get(0) ?: Locale.getDefault()
            search.search(text, locale, null).items.filter { it.kind == MusicKind.Track }
        },
        readFullSpotifyDetail = { item -> catalog?.let { fullDetail(it, item, pageLimit = Int.MAX_VALUE) } },
        hydrateSpotifyTracks = { ids -> catalog?.hydrate(ids).orEmpty() },
        registerUi = { music -> ui.register(music) },
        updateLocalDetail = { playlistId, detail ->
            mutableDetails.update { details ->
                if (details.containsKey(playlistId)) details + (playlistId to DetailUi(detail)) else details
            }
        },
        showMessage = ::showMessage,
        noTracksMessage = { app.getString(R.string.import_no_tracks) },
        unknownLinkMessage = { app.getString(R.string.import_unknown_link) },
        defaultImportName = { app.getString(R.string.import_default_name) },
        importDoneMessage = { title, count -> app.getString(R.string.import_done, title, count) },
    )
    /** The conversion shown by the converter, kept while its screen is open. */
    val conversion = playlistTransfer.conversion
    private val searchCoordinator = SearchCoordinator(
        scope = viewModelScope,
        currentDiscovery = { mutableDiscovery.value },
        updateDiscovery = { transform -> mutableDiscovery.update(transform) },
        isOnline = { online.value },
        isSpotifyAvailable = { remote != null },
        searchSpotify = { query, pageToken ->
            val source = remote
            if (source == null) null
            else {
                val locale = app.resources.configuration.locales.get(0) ?: Locale.getDefault()
                source.search(query, locale, pageToken)
            }
        },
        localTracks = { mutableLocalTracks.value },
        offlineLibraryCandidates = {
            val content = mutableLibrary.value.content
            val listened = AudioIndex.get(app).all().map { it.track }.filter { it.title.isNotEmpty() }
            pins.value + content?.playlists.orEmpty() + content?.albums.orEmpty() +
                content?.artists.orEmpty() + content?.savedTracks.orEmpty() + listened +
                localPlaylistStore.playlists.value.map { it.asMusic() } + mutableLocalTracks.value
        },
        registerUi = { music -> ui.register(music) },
        youtubeSearchFailedMessage = { app.getString(R.string.youtube_search_failed) },
        addonSearchEmptyMessage = { app.getString(R.string.addon_search_empty) },
    )

    init {
        AddonResolver.init(app)
        viewModelScope.launch {
            val addonStore = withContext(Dispatchers.IO) { AddonStore.get(app) }
            addonStore.addons.collect { list ->
                mutableDiscovery.update { it.copy(addonsEnabled = list.any { addon -> addon.enabled }) }
            }
        }
        viewModelScope.launch {
            localPlaylistStore.playlists.collect { playlists ->
                playlists.forEach { ui.register(it.asMusic()) }
                val known = mutableDetails.value.keys.filter { it.startsWith(LOCAL_PLAYLIST_PREFIX) }
                known.forEach(::installLocalPlaylist)
            }
        }
        viewModelScope.launch {
            hydrateStartupCaches()
            if (mutableGuest.value && remote == null && mutableLibrary.value.content == null) {
                installLibrary(emptyLibrary(), false)
            }
            refreshYouTubeLibrary()
            loadPodcastFeed()
        }
        refreshLocalTracks()
        viewModelScope.launch {
            // One history entry each time a queue position starts playing, plus implicit skip/completion feedback.
            var counted: String? = null
            var activeFeedbackKey: String? = null
            var activeFeedbackTrack: Music? = null
            var activeStartMonoMs = 0L
            var activePlayAccumMs = 0L
            var wasPlayingPrev = false

            fun flushFeedback(track: Music, playedMs: Long) {
                val dur = track.durationMs
                when {
                    RecommendationScorer.shouldRecordCompletion(playedMs, dur) -> {
                        viewModelScope.launch(Dispatchers.IO) { tasteFeedback.recordCompletion(track) }
                    }
                    RecommendationScorer.shouldRecordSkip(playedMs, dur) -> {
                        viewModelScope.launch(Dispatchers.IO) { tasteFeedback.recordSkip(track) }
                    }
                }
            }

            player.state.collect { playback ->
                val nowMono = android.os.SystemClock.elapsedRealtime()
                if (wasPlayingPrev && activeStartMonoMs > 0L) {
                    activePlayAccumMs += (nowMono - activeStartMonoMs).coerceAtLeast(0L)
                }
                val track = playback.track
                val position = track?.let { "${playback.index}:${it.id}" }
                if (position != activeFeedbackKey) {
                    activeFeedbackTrack?.let { prev -> flushFeedback(prev, activePlayAccumMs) }
                    activeFeedbackKey = position
                    activeFeedbackTrack = track
                    activePlayAccumMs = 0L
                }
                activeStartMonoMs = if (playback.playing) nowMono else 0L
                wasPlayingPrev = playback.playing

                if (position == null) counted = null
                else if (playback.playing && position != counted) {
                    counted = position
                    withContext(Dispatchers.IO) { listeningHistory.record(track) }
                }
                if (track != null && playback.playing && mutableRecent.value.firstOrNull()?.id != track.id) {
                    mutableRecent.update { (listOf(track) + it.filterNot { previous -> previous.id == track.id }).take(12) }
                }
            }
        }
        viewModelScope.launch {
            player.state.collect(::considerRadioAutoRefill)
        }
        viewModelScope.launch {
            var wasOnline = online.value
            online.collect { now ->
                if (now) considerRadioAutoRefill(player.state.value)
                if (now) loadPodcastFeed()
                if (now && !wasOnline) refreshYouTubeLibrary()
                if (now && !wasOnline && collections != null) {
                    refreshSpotifyAccountProfile()
                    sendPendingFavorites()
                    val age = withContext(Dispatchers.IO) { store.libraryAgeMs() }
                    if (age > LIBRARY_TTL_MS) refreshLibrary()
                }
                wasOnline = now
            }
        }
        accountJob = viewModelScope.launch {
            mutableAccount.value = AccountUi(working = true, restoring = true)
            try {
                val saved = withContext(Dispatchers.IO) {
                    vault.removeLegacySession()
                    runCatching { vault.load() }.getOrNull()
                }
                if (saved != null) {
                    // Activity recreation must keep the session that owns active audio handles.
                    SpotifyAccount.restore(app)?.let(::finishAccount)
                }
                mutableAccount.value = AccountUi()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                showAccountError(failure)
            }
        }
    }

    private suspend fun hydrateStartupCaches() {
        val snapshot = withContext(Dispatchers.IO) {
            pinnedStore.ensureLoaded()
            localPlaylistStore.ensureLoaded()
            listeningHistory.load()
            YouTubeAccount.init(app)
            val region = YouTubeMusic.contentRegion()
            StartupCacheSnapshot(
                isGuest = preferences.getBoolean(KEY_GUEST, false),
                lastOpenedArtist = decodePins(preferences.getString(KEY_LAST_OPEN_ARTIST, null))
                    .firstOrNull { it.kind == MusicKind.Artist },
                youTubeLikes = decodePins(preferences.getString(KEY_YOUTUBE_LIKES, null)).distinctBy(Music::id),
                youTubePlaylists = decodePins(preferences.getString(KEY_YOUTUBE_PLAYLISTS, null)),
                youTubeEditable = preferences.getStringSet(KEY_YOUTUBE_EDITABLE, null).orEmpty().toSet(),
                editorial = editorialFeed.readStartupCacheSnapshot(region),
            )
        }
        if (!guestDirty) {
            mutableGuest.value = snapshot.isGuest
        }
        if (lastOpenedArtist == null) {
            lastOpenedArtist = snapshot.lastOpenedArtist
        }
        if (!youTubeLikesDirty && snapshot.youTubeLikes.isNotEmpty()) {
            youTubeLikes.value = snapshot.youTubeLikes
            val current = mutableLibrary.value
            installLibrary(current.content ?: emptyGuestLibrary(), current.loading)
        } else if (mutableLibrary.value.content == null && favoriteChanges.isNotEmpty()) {
            installLibrary(emptyGuestLibrary(), loading = false)
        }
        if (youTubeJob == null && mutableYouTubePlaylists.value.isEmpty() && snapshot.youTubePlaylists.isNotEmpty()) {
            snapshot.youTubePlaylists.forEach { ui.register(it) }
            mutableYouTubePlaylists.value = snapshot.youTubePlaylists
        }
        if (mutableYouTubeEditable.value.isEmpty() && snapshot.youTubeEditable.isNotEmpty()) {
            mutableYouTubeEditable.value = snapshot.youTubeEditable
        }
        editorialFeed.applyStartupCacheSnapshot(snapshot.editorial)
    }

    private data class StartupCacheSnapshot(
        val isGuest: Boolean,
        val lastOpenedArtist: Music?,
        val youTubeLikes: List<Music>,
        val youTubePlaylists: List<Music>,
        val youTubeEditable: Set<String>,
        val editorial: EditorialStartupCacheSnapshot,
    )

    fun toggleFavorite(item: Music) {
        if (item.kind == MusicKind.Track && item.isYouTubeTrack) { toggleYouTubeLike(item); return }
        if (item.isLocalTrack || item.isLocalPlaylist || item.source != MusicSource.Spotify || item.id.startsWith("ytm:")) return
        if (item.kind != MusicKind.Track && item.kind != MusicKind.Album && item.kind != MusicKind.Artist) {
            mutableMessage.value = "This item cannot be changed in your favorites."
            return
        }
        val source = collections
        val saved = item.id !in savedIds.value
        if (source == null) {
            changeFavorite(FavoriteChange(item, saved))
            return
        }
        if (!pendingMutations.add(item.id)) return
        changeFavorite(FavoriteChange(item, saved))
        viewModelScope.launch {
            try { sendFavorite(source, item, saved) } finally { pendingMutations.remove(item.id) }
        }
    }

    private fun toggleYouTubeLike(item: Music) {
        val liked = youTubeLikes.value.none { it.id == item.id }
        val next = (if (liked) listOf(item.copy(mediaUri = null)) + youTubeLikes.value.filterNot { it.id == item.id }
        else youTubeLikes.value.filterNot { it.id == item.id }).distinctBy(Music::id)
        youTubeLikes.value = next
        preferences.edit { putString(KEY_YOUTUBE_LIKES, encodePins(next)) }
        val current = mutableLibrary.value
        installLibrary(current.content ?: emptyGuestLibrary(), current.loading)
        val videoId = item.youTubeVideoId ?: return
        if (!YouTubeAccount.signedIn || !online.value) return
        viewModelScope.launch {
            try { withContext(Dispatchers.IO) { YouTubeLibrary.like(videoId, liked) } }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (auth: YouTubeAuthRequired) { youTubeAccountLost(auth) }
            // The like stays on the device; YouTube Music gets it the next time it is changed.
            catch (failure: IOException) {
                DiagnosticLog.recordFailure("youtube-library-like", failure)
            }
        }
    }

    private fun emptyGuestLibrary(): HomeLibrary = HomeLibrary(
        playlists = emptyList(),
        albums = emptyList(),
        artists = emptyList(),
        savedTracks = emptyList(),
        savedTrackCount = 0,
    )

    /** The liked songs with the YouTube Music likes on top, replacing those an earlier merge put there. */
    private fun withYouTubeLikes(library: HomeLibrary): HomeLibrary {
        val likes = youTubeLikes.value
        val spotifyUris = library.savedTrackUris.filterNot { it.startsWith(YTM_TRACK_PREFIX) }
        val removed = library.savedTrackUris.size - spotifyUris.size
        return library.copy(
            savedTracks = likes + library.savedTracks.filterNot { it.isYouTubeTrack },
            savedTrackUris = likes.map(Music::id) + spotifyUris,
            savedTrackCount = (library.savedTrackCount - removed).coerceAtLeast(0) + likes.size,
            savedTracksLoaded = (library.savedTracksLoaded - removed).coerceAtLeast(0) + likes.size,
        )
    }

    private fun changeFavorite(change: FavoriteChange) {
        favoriteChanges[change.item.id] = change
        savePendingFavorites()
        val current = mutableLibrary.value
        installLibrary(current.content ?: emptyGuestLibrary(), current.loading)
    }

    /** Refused by the service: undone. Not reached: kept and sent with the next connection. */
    private suspend fun sendFavorite(source: SpotifyLibrary, item: Music, saved: Boolean) {
        try {
            source.setSaved(item, saved)
            if (favoriteChanges[item.id]?.saved == saved) {
                favoriteChanges[item.id] = FavoriteChange(item, saved, System.currentTimeMillis())
            }
            savePendingFavorites()
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (auth: SpotifyAuthRequired) { accountLost(auth) }
        catch (failure: SpotifyFailure) {
            if (failure.status == null) return
            favoriteChanges.remove(item.id)
            savePendingFavorites()
            val current = mutableLibrary.value
            savedIds.update { if (saved) it - item.id else it + item.id }
            if (current.content != null) installLibrary(current.content, current.loading)
            mutableMessage.value = readable(failure)
        } catch (failure: IOException) {
            // Kept for the next connection.
            DiagnosticLog.record(
                "library", "favorite change deferred (${failure.javaClass.simpleName})", DiagnosticLog.Level.WARNING,
            )
        }
    }

    private fun savePendingFavorites() {
        val pending = favoriteChanges.values.filter { it.confirmedAtMs == null }
        preferences.edit {
            putString(KEY_PENDING_LIKES, encodePins(pending.filter { it.saved }.map { it.item }))
            putString(KEY_PENDING_UNLIKES, encodePins(pending.filterNot { it.saved }.map { it.item }))
        }
    }

    private fun loadPendingFavorites() {
        decodePins(preferences.getString(KEY_PENDING_LIKES, null)).forEach { favoriteChanges[it.id] = FavoriteChange(it, true) }
        decodePins(preferences.getString(KEY_PENDING_UNLIKES, null)).forEach { favoriteChanges[it.id] = FavoriteChange(it, false) }
    }

    private fun sendPendingFavorites() {
        val source = collections ?: return
        favoriteChanges.values.filter { it.confirmedAtMs == null }.forEach { change ->
            if (pendingMutations.add(change.item.id)) viewModelScope.launch {
                try { sendFavorite(source, change.item, change.saved) } finally { pendingMutations.remove(change.item.id) }
            }
        }
    }

    fun refreshLibrary() {
        refreshYouTubeLibrary()
        val source = collections ?: return
        if (!online.value && mutableLibrary.value.content != null) return
        libraryJob?.cancel()
        libraryJob = viewModelScope.launch {
            mutableLibrary.update { it.copy(loading = true, error = null) }
            val previous = mutableLibrary.value.content
            try {
                val result = source.load(previous) { installLibrary(it, true) }
                installLibrary(result, false)
                saveLibrary()
                withContext(BackgroundRequests) { completeSavedTracks(source) }
                keepCatalogAvailable()
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (auth: SpotifyAuthRequired) { accountLost(auth) }
            catch (failure: Exception) {
                DiagnosticLog.recordFailure("library", failure)
                // What was last read stays on screen, without an error for what the connection prevented.
                mutableLibrary.update { it.copy(loading = false, error = if (it.content == null) readable(failure) else null) }
            }
        }
    }
    private fun saveLibrary() {
        val content = mutableLibrary.value.content ?: return
        viewModelScope.launch(Dispatchers.IO) { store.saveLibrary(content) }
    }
    /** Fetches, page by page, the metadata of liked songs this device does not have yet. */
    private suspend fun completeSavedTracks(source: SpotifyLibrary) {
        var pages = 0
        while (online.value) {
            val content = mutableLibrary.value.content ?: return
            if (content.savedTracksLoaded >= content.savedTrackUris.size) break
            val before = content.savedTracksLoaded
            val next = source.loadMore(content)
            if (next.savedTracksLoaded == before) break
            installLibrary(next, false)
            if (++pages % SAVE_EVERY_PAGES == 0) saveLibrary()
            delay(BACKGROUND_REQUEST_GAP_MS)
        }
        if (pages > 0) saveLibrary()
    }
    /**
     * Keeps every page of the library readable without network, a little at a time. Pages come back
     * with what the device already knows, so only what actually changed costs a metadata request.
     */
    private fun keepCatalogAvailable() {
        val catalogSource = catalog ?: return
        offlineSyncJob?.cancel()
        offlineSyncJob = viewModelScope.launch(BackgroundRequests) {
            val content = mutableLibrary.value.content ?: return@launch
            val pinned = pins.value.filter { it.id.startsWith("spotify:") && it.id != LIKED_SONGS && it.kind != MusicKind.Track }
            val items = (pinned + content.playlists + content.albums + content.artists).distinctBy(Music::id).take(MAX_BACKGROUND_PAGES)
            items.forEach { item ->
                if (!online.value) return@launch
                val age = withContext(Dispatchers.IO) { store.detailAgeMs(item.id) }
                if (age < revalidateAfterMs(item) || detailJobs[item.id]?.isActive == true) return@forEach
                try {
                    val known = withContext(Dispatchers.IO) { store.loadDetail(item.id) }
                    known?.let { catalogSource.seed(it.tracks + it.related) }
                    val full = fullDetail(catalogSource, item)
                    withContext(Dispatchers.IO) { store.saveDetail(item.id, full) }
                    rememberCover(full)
                    keepCovers(full)
                    delay(BACKGROUND_REQUEST_GAP_MS)
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (_: IOException) { /* The next start tries again. */ }
            }
        }
    }
    /** On an unmetered network, the covers a stored page shows, so it looks the same without network. */
    private fun keepCovers(detail: CatalogDetail) {
        val network = app.getSystemService(android.net.ConnectivityManager::class.java)
        if (network.isActiveNetworkMetered || coversRequested >= MAX_BACKGROUND_COVERS) return
        val loader = coil.Coil.imageLoader(app)
        (listOf(detail.item) + detail.tracks.take(COVERS_PER_PAGE)).mapNotNull(Music::imageUrl).distinct()
            .filter(requestedCovers::add).forEach { url ->
                if (coversRequested++ < MAX_BACKGROUND_COVERS) loader.enqueue(
                    coil.request.ImageRequest.Builder(app).data(url).memoryCachePolicy(coil.request.CachePolicy.DISABLED).build(),
                )
            }
    }
    private suspend fun fullDetail(source: SpotifyCatalog, item: Music, atLeast: Int = Int.MAX_VALUE, pageLimit: Int = MAX_DETAIL_PAGES): CatalogDetail {
        var detail = source.detail(item)
        var pages = 1
        val cursors = HashSet<String>()
        while (detail.nextPage != null && detail.tracks.size < atLeast && pages < pageLimit) {
            val cursor = checkNotNull(detail.nextPage)
            if (!cursors.add(cursor)) throw SpotifyFailure("Spotify returned a repeated page. Try again.")
            val next = source.detail(item, cursor)
            detail = next.copy(tracks = detail.tracks + next.tracks)
            pages++
        }
        return detail
    }
    private fun revalidateAfterMs(item: Music): Long = when (item.kind) {
        MusicKind.Playlist, MusicKind.Radio -> PLAYLIST_TTL_MS
        MusicKind.Artist -> ARTIST_TTL_MS
        else -> ALBUM_TTL_MS
    }
    private fun installLibrary(content: HomeLibrary, loading: Boolean) {
        val previous = mutableLibrary.value.content
        val merged = if (loading && content.savedTracksLoaded == 0 && previous != null) content.copy(
            playlists = content.playlists.ifEmpty { previous.playlists },
            albums = previous.albums, artists = previous.artists, savedTracks = previous.savedTracks,
            savedTrackCount = previous.savedTrackCount, savedTrackUris = previous.savedTrackUris,
            savedTracksLoaded = previous.savedTracksLoaded,
        ) else content
        // A read can predate a like: confirmed changes stay on top for as long as the service may lag.
        val now = System.currentTimeMillis()
        favoriteChanges.values.removeAll { it.confirmedAtMs != null && now - it.confirmedAtMs > FAVORITE_LAG_MS }
        val visible = withYouTubeLikes(applyFavoriteChanges(merged, favoriteChanges.values)).let { library ->
            library.copy(playlists = library.playlists.map { playlist ->
                val mosaic = playlistCovers[playlist.id]
                when {
                    playlist.imageUrl == null -> mosaic?.let { playlist.copy(imageUrl = it) } ?: playlist.also { coverFromStoredPage(it.id) }
                    mosaic != null && playlist.imageUrl != mosaic -> {
                        // The playlist got a picture of its own.
                        playlistCovers.remove(playlist.id); saveCovers(); playlist
                    }
                    else -> playlist
                }
            })
        }
        // Rootlist refreshes carry the latest playlist title and other metadata. Keep the entity
        // cache and any already-open detail page in step with those refreshed library records;
        // otherwise the track list updates while a cached detail continues showing the old name.
        val refreshedPlaylists = visible.playlists.associateBy(Music::id)
        refreshedPlaylists.values.forEach(ui::register)
        if (refreshedPlaylists.isNotEmpty()) {
            mutableDetails.update { details ->
                details.mapValues { (id, state) ->
                    val latest = refreshedPlaylists[id]
                    val detail = state.content
                    if (latest == null || detail == null) return@mapValues state
                    val latestTrackCount = parseSongCount(latest.subtitle) ?: detail.total
                    if (detail.item != latest || detail.total != latestTrackCount) {
                        state.copy(content = detail.copy(item = latest, total = latestTrackCount))
                    } else state
                }
            }
        }
        val warning = visible.warning.takeIf { online.value && visible.playlists.isEmpty() }
        mutableLibrary.value = LibraryUi(visible, loading, warning)
        savedIds.value = (visible.savedTrackUris + (visible.albums + visible.artists + visible.playlists).map(Music::id)).toSet()
        val liked = mutableDetails.value[LIKED_SONGS]?.content
        if (liked != null) mutableDetails.update { it + (LIKED_SONGS to DetailUi(liked.copy(
            tracks = visible.savedTracks,
            nextPage = visible.savedTracksLoaded.takeIf { size -> size < visible.savedTrackUris.size }?.toString(),
            total = visible.savedTrackCount,
        ))) }
    }
    fun loadMoreSavedTracks() {
        val source = collections ?: return
        val current = mutableLibrary.value.content ?: return
        if (mutableLibrary.value.loading || current.savedTracksLoaded >= current.savedTrackUris.size) return
        libraryJob = viewModelScope.launch {
            mutableLibrary.update { it.copy(loading = true, error = null) }
            try { installLibrary(source.loadMore(current), false) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { mutableLibrary.update { it.copy(loading = false, error = readable(failure)) } }
        }
    }
    fun loadDetail(item: Music, refresh: Boolean = false, more: Boolean = false) {
        if (item.kind == MusicKind.Artist && !more) {
            if (lastOpenedArtist != item) {
                lastOpenedArtist = item
                preferences.edit { putString(KEY_LAST_OPEN_ARTIST, encodePins(listOf(item))) }
            }
        }
        if (item.isLocalPlaylist) { installLocalPlaylist(item.id); return }
        if (item.id.startsWith(YTM_PLAYLIST_PREFIX)) { loadYouTubePlaylist(item, refresh || more); return }
        if (item.id.startsWith(YTM_ALBUM_PREFIX) || item.id.startsWith(YTM_ARTIST_PREFIX)) {
            loadYouTubePage(item, refresh); return
        }
        if (catalog == null && item.id != LIKED_SONGS && item.id.startsWith("spotify:") && item.kind != MusicKind.Track) {
            loadPublicSpotifyDetail(item, refresh)
            return
        }
        if (item.id == LIKED_SONGS && catalog == null) {
            // Without a Spotify account the liked songs are the YouTube Music likes kept on the device.
            val saved = mutableLibrary.value.content ?: return
            mutableDetails.update { it + (item.id to DetailUi(CatalogDetail(item, saved.savedTracks, total = saved.savedTrackCount))) }
            return
        }
        val source = catalog ?: return
        val shown = mutableDetails.value[item.id]
        if (shown?.loading == true && !refresh) return
        detailJobs[item.id]?.cancel()
        detailJobs[item.id] = viewModelScope.launch {
            mutableDetails.update { it + (item.id to (shown ?: DetailUi()).copy(loading = true, error = null)) }
            // What the device knows is on screen at once; the service is only asked when it is old.
            var stored: CatalogDetail? = null
            if (shown?.content == null && item.id != LIKED_SONGS) {
                stored = withContext(Dispatchers.IO) { store.loadDetail(item.id) }?.let { page ->
                    // Pages stored before mosaics took the first track's cover for a playlist without picture.
                    val bare = mutableLibrary.value.content?.playlists?.firstOrNull { it.id == item.id }?.let { it.id in playlistCovers } == true
                    if (bare) page.copy(item = page.item.copy(imageUrl = playlistMosaic(page.tracks) ?: page.item.imageUrl)) else page
                }
                stored?.let {
                    source.seed(it.tracks + it.related)
                    mutableDetails.update { all -> all + (item.id to DetailUi(it, loading = true)) }
                }
            }
            val previous = stored?.let { DetailUi(it) } ?: shown
            if (!more && !refresh && item.id != LIKED_SONGS && previous?.content != null) {
                val age = withContext(Dispatchers.IO) { store.detailAgeMs(item.id) }
                // An artist page stored by the library sync has no profile yet: read it once opened.
                val incomplete = item.kind == MusicKind.Artist && previous.content.artist == null
                // Opened by the user, an artist page shows current figures (monthly listeners): it is read again
                // after an hour, while the background sync keeps its weekly pace.
                val fresh = age < if (item.kind == MusicKind.Artist) ARTIST_OPEN_TTL_MS else revalidateAfterMs(item)
                if (!online.value || (fresh && !incomplete)) {
                    mutableDetails.update { it + (item.id to DetailUi(previous.content)) }
                    return@launch
                }
            }
            try {
                val page = if (more) previous?.content?.nextPage else null
                val result = if (item.id == LIKED_SONGS) {
                    val saved = mutableLibrary.value.content
                    val from = page?.toIntOrNull() ?: 0
                    val uris = saved?.savedTrackUris.orEmpty()
                    val tracks = if (from == 0) saved?.savedTracks.orEmpty() else source.hydrate(uris.drop(from).take(100))
                    val next = if (from == 0) saved?.savedTracksLoaded ?: tracks.size else from + 100
                    CatalogDetail(item.copy(note = "${saved?.savedTrackCount ?: 0} saved tracks"), tracks,
                        nextPage = next.takeIf { it < uris.size }?.toString(), total = saved?.savedTrackCount ?: 0)
                } else if (more) source.detail(item, page)
                // Revalidating must not shorten what was already read in several pages. If the
                // previously loaded list ended at its last page, follow the refreshed page tokens
                // to the new end too; an external addition may have created a new final page.
                else {
                    val wasFullyLoaded = refresh && previous?.content?.nextPage == null
                    fullDetail(
                        source,
                        item,
                        atLeast = if (wasFullyLoaded) Int.MAX_VALUE else previous?.content?.tracks?.size ?: 0,
                        pageLimit = if (wasFullyLoaded) Int.MAX_VALUE else MAX_DETAIL_PAGES,
                    )
                }
                val merged = if (more && previous?.content != null) result.copy(tracks = previous.content.tracks + result.tracks) else result
                mutableDetails.update { it + (item.id to DetailUi(merged)) }
                if (item.id.startsWith("spotify:playlist:")) syncSpotifyPlaylistSummary(merged.item, merged.total)
                rememberCover(merged)
                if (item.id != LIKED_SONGS) withContext(Dispatchers.IO) { store.saveDetail(item.id, merged) }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (auth: SpotifyAuthRequired) { accountLost(auth) }
            catch (failure: Exception) {
                val known = previous?.content
                DiagnosticLog.record("catalog",
                    "${item.kind.name.lowercase()} page=${if (more) "next" else "first"} stored=${known != null} ${failure.javaClass.simpleName}")
                // Known pages stay readable; only what cannot be shown at all is an error.
                mutableDetails.update { it + (item.id to if (known != null) DetailUi(known) else DetailUi(error = readable(failure))) }
            }
        }
    }

    private fun loadPublicSpotifyDetail(item: Music, refresh: Boolean) {
        val shown = mutableDetails.value[item.id]
        if (shown?.loading == true && !refresh) return
        if (shown?.content != null && !refresh) return
        detailJobs[item.id]?.cancel()
        detailJobs[item.id] = viewModelScope.launch {
            mutableDetails.update { it + (item.id to (shown ?: DetailUi()).copy(loading = true, error = null)) }
            val stored = shown?.content ?: withContext(Dispatchers.IO) { store.loadDetail(item.id) }
            if (stored != null) {
                mutableDetails.update { it + (item.id to DetailUi(stored, loading = online.value && refresh)) }
                if (!refresh || !online.value) return@launch
            }
            if (!online.value) {
                if (stored == null) mutableDetails.update { it + (item.id to DetailUi(error = app.getString(R.string.spotify_link_unavailable))) }
                return@launch
            }
            try {
                val kind = item.id.substringAfter("spotify:").substringBefore(':')
                val id = item.id.substringAfterLast(':')
                val public = withContext(Dispatchers.IO) { SpotifyPublicPlaylist.readEntity(kind, id) }
                val resolved = item.copy(
                    title = public.name.ifBlank { item.title },
                    imageUrl = public.imageUrl ?: playlistMosaic(public.tracks),
                    subtitle = if (item.kind == MusicKind.Playlist) formatSongCount(public.tracks.size) else item.subtitle,
                )
                if (public.tracks.isEmpty() && item.kind != MusicKind.Artist) {
                    throw java.io.IOException(app.getString(R.string.spotify_link_unavailable))
                }
                val detail = CatalogDetail(resolved, public.tracks, total = public.tracks.size)
                ui.register(resolved)
                mutableDetails.update { it + (item.id to DetailUi(detail)) }
                withContext(Dispatchers.IO) { store.saveDetail(item.id, detail) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                mutableDetails.update { it + (item.id to if (stored != null) DetailUi(stored) else DetailUi(error = readable(failure))) }
            }
        }
    }
    /** Keeps playlist counts aligned across the detail page, library cards and the disk cache. */
    private fun syncSpotifyPlaylistSummary(item: Music, total: Int) {
        if (!item.id.startsWith("spotify:playlist:")) return
        val latest = item.copy(subtitle = formatSongCount(total))
        ui.register(latest)
        mutableDetails.update { details ->
            val state = details[latest.id] ?: return@update details
            val detail = state.content ?: return@update details
            details + (latest.id to state.copy(content = detail.copy(item = latest, total = total)))
        }
        val current = mutableLibrary.value.content ?: return
        if (current.playlists.none { it.id == latest.id }) return
        val playlists = current.playlists.map { if (it.id == latest.id) latest else it }
        mutableLibrary.update { state ->
            val content = state.content ?: return@update state
            state.copy(content = content.copy(playlists = content.playlists.map { if (it.id == latest.id) latest else it }))
        }
        if (playlists != current.playlists) saveLibrary()
    }
    private fun installLocalPlaylist(id: String) {
        val playlist = localPlaylistStore.get(id) ?: return
        val music = playlist.asMusic()
        ui.register(music)
        mutableDetails.update { it + (id to DetailUi(CatalogDetail(music, playlist.tracks))) }
        if (playlist.tracks.any { it.id.startsWith("spotify:track:") && it.imageUrl == null }) {
            playlistTransfer.enrichImportedPlaylistThumbnails(id, playlist.tracks)
        }
    }
    fun refreshHomeRecommendations(force: Boolean = false) = editorialFeed.refreshHomeRecommendations(force)

    /** Pull-to-refresh updates the library, recommendation dial, Home feed, and selected category. */
    fun refreshHome() = editorialFeed.refreshHome()

    /** Reads the personalized Home page and category chips, then appends discovery shelves. */
    fun refreshYouTubeHomeCategories(force: Boolean = false) = editorialFeed.refreshYouTubeHomeCategories(force)

    /** Selects a Home category; tapping the active chip restores the ordinary Home page. */
    fun selectYouTubeHomeCategory(chip: YouTubeHomeChip) = editorialFeed.selectYouTubeHomeCategory(chip)

    /**
     * What the Mixes Dial deals from besides Home's loaded shelves, read afresh for each deal:
     * YouTube Music's "Mixed for you" page; Home's further pages when
     * the loaded ones lack "From the community", up to [MixesDial.COMMUNITY_PAGES] of them; and
     * the playlists of Explore's "Decades" category. A source that fails is left empty.
     */
    suspend fun mixesDialSources(loaded: List<YouTubeHomeShelf>): MixesDialSources =
        editorialFeed.mixesDialSources(loaded)

    /** Loads the selected category's next Home page as the list approaches its end. */
    fun loadMoreYouTubeHomeCategory() = editorialFeed.loadMoreYouTubeHomeCategory()

    /** Continue the default YouTube Music Home feed as its last shelves approach the viewport. */
    fun loadMoreYouTubeHomeFeed() = editorialFeed.loadMoreYouTubeHomeFeed()

    /** Loads cached Explore categories immediately, then refreshes them when their six-hour cache expires. */
    fun refreshYouTubeExplore(force: Boolean = false) = editorialFeed.refreshYouTubeExplore(force)

    /** Queues one quiet-start pass for Explore and the last artist the user opened. */
    fun scheduleNavigationWarmup(
        includeLastArtist: Boolean = true,
        includeExploreArtwork: Boolean = true,
    ) = editorialFeed.scheduleNavigationWarmup(includeLastArtist, includeExploreArtwork)

    fun cancelNavigationWarmup() = editorialFeed.cancelNavigationWarmup()

    /** Starts a category's playlist shelves and keeps the category card's artwork for later visits. */
    fun selectYouTubeExploreCategory(category: YouTubeExploreCategory) = editorialFeed.selectYouTubeExploreCategory(category)

    fun closeYouTubeExploreCategory() = editorialFeed.closeYouTubeExploreCategory()

    /** Fetches artwork for visible Explore cards without competing with Home's first load. */
    fun loadYouTubeExploreArtwork(category: YouTubeExploreCategory) = editorialFeed.loadYouTubeExploreArtwork(category)

    fun playHomeMood(mood: HomeMood) {
        val title = mood.name.lowercase(Locale.ROOT).replace('_', ' ')
        val item = Music("lyra:home-mood:${mood.name}", title, "", MusicKind.Playlist)
        playHomeRecommendation(HomeRecommendationPick(
            item = item,
            type = HomeRecommendationType.MOOD,
            title = title,
            mood = mood,
        ))
    }

    fun playHomeRecommendation(pick: HomeRecommendationPick): Job? {
        if (!online.value) {
            mutableMessage.value = app.getString(R.string.home_mood_offline)
            return null
        }
        return viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    listeningHistory.load()
                    tasteFeedback.load()
                }
                val localHistory = listeningHistory.entries.value.map { it.track }
                val likedIds = (mutableLibrary.value.content?.savedTrackUris.orEmpty() +
                    youTubeLikes.value.map(Music::id)).toSet()
                val tracks = HomeRecommendationEngine.queue(
                    pick = pick,
                    localHistory = localHistory,
                    feedback = tasteFeedback.snapshot.value,
                    likedTrackIds = likedIds,
                )
                if (tracks.isEmpty()) throw YouTubeFailure("YouTube Music did not return tracks for this recommendation.")
                play(tracks)
                // Top Picks starts from a generated recommendation queue. Mark that context so
                // the player can extend it with another radio batch before the queue runs out.
                if ((app as? LyraApplication)?.jamSession?.isJamActive != true) {
                    player.markRadioContext()
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (auth: YouTubeAuthRequired) {
                youTubeAccountLost(auth)
            } catch (failure: Exception) {
                mutableMessage.value = readable(failure)
            }
        }
    }


    /**
     * A track chosen on its own plays at once and its radio follows it, as in YouTube Music and Spotify,
     * instead of leaving a queue of one. The song never waits for the network: a radio that cannot be
     * loaded is not worth a message, the track simply plays alone.
     */
    fun playWithRadio(track: Music) {
        if ((app as? LyraApplication)?.jamSession?.isJamActive == true) {
            play(listOf(track), 0)
            return
        }
        play(listOf(track), 0)
        if (track.isLocalTrack || !online.value) return
        upNextJob = viewModelScope.launch {
            try {
                player.extendContext(track.id, upNext(track))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) { }
        }
    }

    /** The tracks that follow [seed] when nothing else was chosen: its radio, without the seed itself. */
    private suspend fun upNext(seed: Music): List<Music> {
        if (seed.source == MusicSource.YouTubeMusic ||
            (seed.source == MusicSource.Spotify && catalog == null)) {
            val videoId = seed.youTubeVideoId ?: withContext(Dispatchers.IO) {
                TrackMatcher.resolve(MatchQuery(
                    key = seed.id, title = seed.title, artists = seed.subtitle,
                    durationMs = seed.durationMs, album = seed.album,
                ))
            } ?: return emptyList()
            return withContext(Dispatchers.IO) {
                YouTubeMusic.watchQueue("RDAMVM$videoId", videoId, limit = 50)
            }.filterNot { it.id == seed.id || it.youTubeVideoId == videoId }
        }
        return radio?.station(seed)?.tracks.orEmpty().filterNot { it.id == seed.id }
    }

    private fun considerRadioAutoRefill(playback: Playback) {
        if ((app as? LyraApplication)?.jamSession?.isJamActive == true) return
        val currentId = playback.track?.id
        val tailId = playback.contextTailId
        if (!playback.canRefreshRecommendations || currentId == null || tailId == null ||
            playback.remainingContextTracks > RADIO_REFILL_THRESHOLD
        ) {
            lastRadioAutoRefillTrackId = null
            return
        }
        if (currentId == lastRadioAutoRefillTrackId) return
        if (!online.value) return
        if (startRadioAutoRefill(tailId)) lastRadioAutoRefillTrackId = currentId
    }

    /** Starts the next radio fetch while several tracks are still queued. */
    private fun startRadioAutoRefill(expectedTailId: String): Boolean {
        if (!online.value || radioAutoRefillJob?.isActive == true) return false
        val (context, _) = player.context()
        if (context.lastOrNull()?.id != expectedTailId) return false
        val seeds = context.asReversed().asSequence()
            .filter { it.kind == MusicKind.Track && !it.isLocalTrack }
            .distinctBy(Music::id)
            .take(RADIO_REFILL_SEED_COUNT)
            .toList()
        if (seeds.isEmpty()) return true
        val seedKey = seeds.joinToString("\u001f") { it.id }
        if (seedKey == radioAutoNoFreshSeedKey) return true
        val excludedIds = context.mapTo(HashSet(), Music::id).apply {
            addAll(player.seenRadioRecommendationIds())
        }

        radioAutoRefillJob = viewModelScope.launch {
            try {
                val recommendations = freshRadioBatch(seeds, excludedIds)
                if (recommendations.isNotEmpty()) {
                    if (player.appendRadioRecommendations(expectedTailId, recommendations)) {
                        radioAutoNoFreshSeedKey = null
                    }
                } else if (player.context().first.lastOrNull()?.id == expectedTailId) {
                    radioAutoNoFreshSeedKey = seedKey
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (auth: YouTubeAuthRequired) {
                youTubeAccountLost(auth)
            } catch (_: Exception) {
                // Playback continues through the existing queue; another track can retry.
            }
        }
        return true
    }

    /** Merge up to three nearby radio seeds into one deduplicated batch. */
    private suspend fun freshRadioBatch(seeds: List<Music>, excludedIds: Set<String>): List<Music> {
        val excluded = excludedIds.toMutableSet()
        val fresh = linkedMapOf<String, Music>()
        for (seed in seeds) {
            for (track in upNext(seed)) {
                if (track.kind == MusicKind.Track && !track.isLocalTrack && excluded.add(track.id)) {
                    fresh.putIfAbsent(track.id, track)
                }
                if (fresh.size >= RADIO_REFILL_BATCH_SIZE) break
            }
            if (fresh.size >= RADIO_REFILL_BATCH_SIZE) break
        }
        return fresh.values.toList()
    }

    /** Fetches a fresh radio tail while keeping the current song and the user's queued tracks. */
    fun refreshRadioRecommendations() {
        if (radioRefreshJob?.isActive == true || !player.state.value.canRefreshRecommendations) return
        radioAutoRefillJob?.cancel()
        val playback = player.state.value
        val seed = playback.track ?: return
        if (seed.isLocalTrack || !online.value) {
            if (!online.value) mutableMessage.value = app.getString(R.string.queue_recommendations_offline)
            return
        }

        mutableRadioRefreshInProgress.value = true
        radioRefreshJob = viewModelScope.launch {
            try {
                val (context, currentIndex) = player.context()
                val excludedIds = context.mapTo(HashSet(), Music::id).apply {
                    addAll(player.seenRadioRecommendationIds())
                }
                val alternateSeeds = context.drop((currentIndex + 1 + playback.queuedCount).coerceAtLeast(0))
                    .asSequence()
                    .filter { it.kind == MusicKind.Track && !it.isLocalTrack }
                    .distinctBy(Music::id)
                    .take(RADIO_REFILL_SEED_COUNT - 1)
                    .toList()

                val recommendations = freshRadioBatch(
                    (listOf(seed) + alternateSeeds).distinctBy(Music::id),
                    excludedIds,
                )

                if (player.state.value.track?.id != seed.id) return@launch
                if (recommendations.isEmpty()) {
                    mutableMessage.value = app.getString(R.string.queue_recommendations_no_new)
                    return@launch
                }
                if (!player.replaceRadioRecommendations(seed.id, recommendations) &&
                    player.state.value.track?.id == seed.id
                ) {
                    mutableMessage.value = app.getString(R.string.queue_recommendations_no_new)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (auth: YouTubeAuthRequired) {
                youTubeAccountLost(auth)
            } catch (failure: Exception) {
                mutableMessage.value = readable(failure)
            } finally {
                mutableRadioRefreshInProgress.value = false
            }
        }
    }

    fun loadRadio(seed: Music, open: (Music) -> Unit) {
        if ((app as? LyraApplication)?.jamSession?.isJamActive == true) {
            if (seed.kind == MusicKind.Track) {
                play(listOf(seed), 0)
            }
            return
        }
        if (seed.source == MusicSource.YouTubeMusic ||
            (seed.source == MusicSource.Spotify && catalog == null)) {
            if (!online.value || seed.source == MusicSource.Local) return
            viewModelScope.launch {
                try {
                    val videoId = seed.youTubeVideoId ?: withContext(Dispatchers.IO) {
                        TrackMatcher.resolve(MatchQuery(
                            key = seed.id, title = seed.title, artists = seed.subtitle,
                            durationMs = seed.durationMs, album = seed.album,
                        ))
                    } ?: throw YouTubeFailure("YouTube Music could not find this radio seed.")
                    val tracks = withContext(Dispatchers.IO) {
                        YouTubeMusic.watchQueue("RDAMVM$videoId", videoId, limit = 100)
                    }
                    val firstTrack = tracks.indexOfFirst { it.kind == MusicKind.Track }
                    if (firstTrack >= 0) {
                        play(tracks, firstTrack)
                        if ((app as? LyraApplication)?.jamSession?.isJamActive != true) {
                            player.markRadioContext()
                        }
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    mutableMessage.value = readable(failure)
                }
            }
            return
        }
        val source = radio ?: return
        viewModelScope.launch {
            try {
                val result = source.station(seed)
                mutableDetails.update { it + (result.item.id to DetailUi(result)) }
                open(result.item)
                val firstTrack = result.tracks.indexOfFirst { it.kind == MusicKind.Track }
                if (firstTrack >= 0) {
                    play(result.tracks, firstTrack)
                    player.markRadioContext()
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { mutableMessage.value = readable(failure) }
        }
    }
    /** Album and artists of a track, read through the catalogue contract used by detail pages. */
    /**
     * The album and artists of a track. Spotify tracks use Spotify's pages when an account is signed in;
     * YouTube Music tracks, and Spotify tracks without an account, use YouTube Music's.
     */
    suspend fun trackRelations(track: Music): List<Music> {
        if (track.isLocalTrack) return emptyList()
        if (track.source == MusicSource.Spotify && catalog != null) return detailForActions(track)?.related.orEmpty()
        if (!online.value) return emptyList()
        val videoId = track.youTubeVideoId ?: withContext(Dispatchers.IO) {
            TrackMatcher.resolve(MatchQuery(
                key = track.id, title = track.title, artists = track.subtitle, durationMs = track.durationMs, album = track.album,
            ))
        } ?: return emptyList()
        val found = withContext(Dispatchers.IO) { YouTubePages.relations(videoId, track.title, track.subtitle) }
            ?: return emptyList()
        return listOfNotNull(found.album) + found.artists
    }
    /** Menu actions read the stored page first, so they work the same without network. */
    private suspend fun detailForActions(item: Music): CatalogDetail? {
        mutableDetails.value[item.id]?.content?.let { return it }
        withContext(Dispatchers.IO) { store.loadDetail(item.id) }?.let { return it }
        val fetched = when {
            item.id.startsWith(YTM_ALBUM_PREFIX) -> withContext(Dispatchers.IO) {
                YouTubePages.album(item.id.removePrefix(YTM_ALBUM_PREFIX))
            }
            item.id.startsWith(YTM_ARTIST_PREFIX) -> withContext(Dispatchers.IO) {
                YouTubePages.artist(item.id.removePrefix(YTM_ARTIST_PREFIX))
            }
            else -> catalog?.detail(item)
        } ?: return null
        withContext(Dispatchers.IO) { store.saveDetail(item.id, fetched) }
        return fetched
    }
    internal suspend fun createSpotifyPlaylist(name: String, tracks: List<Music>, published: Boolean): Music {
        val created = spotifyPlaylists.create(name, tracks, published)
        ui.register(created)
        val current = mutableLibrary.value.content
        if (current != null) installLibrary(current.copy(playlists = listOf(created) + current.playlists.filterNot { it.id == created.id }), false)
        mutableDetails.update { it + (created.id to DetailUi(CatalogDetail(created, tracks, total = tracks.size))) }
        withContext(Dispatchers.IO) { store.saveDetail(created.id, CatalogDetail(created, tracks, total = tracks.size)) }
        return created
    }
    internal fun spotifyPlaylistChanged(playlist: Music) {
        ui.register(playlist)
        mutableLibrary.value.content?.let { content ->
            installLibrary(content.copy(playlists = content.playlists.map { if (it.id == playlist.id) playlist else it }), false)
        }
        loadDetail(playlist, refresh = true)
    }
    internal suspend fun playlistSuggestions(playlist: Music, tracks: List<Music>): List<Music> =
        spotifyPlaylists.recommendations(playlist.id, tracks, mutableLibrary.value.content?.savedTracks.orEmpty())

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    internal suspend fun addSpotifyPlaylistTracks(playlist: Music, tracks: List<Music>) {
        val resolvedTracks = withContext(Dispatchers.IO) {
            tracks.mapNotNull { track ->
                if (track.id.startsWith("spotify:track:") || track.isLocalTrack) {
                    track
                } else {
                    val q = listOf(track.title, track.subtitle).filter(String::isNotBlank).joinToString(" ")
                    remote?.search(q, Locale.getDefault(), null)?.items?.firstOrNull { it.id.startsWith("spotify:track:") }
                }
            }
        }
        if (resolvedTracks.isEmpty()) {
            throw SpotifyFailure("No matching Spotify track found for \"${tracks.firstOrNull()?.title.orEmpty()}\".")
        }
        val before = tracksOf(playlist)
        spotifyPlaylists.add(playlist.id, resolvedTracks) {
            detailJobs.remove(playlist.id)?.cancel()
            val content = mutableDetails.value[playlist.id]?.content ?: CatalogDetail(playlist, before)
            val total = content.total + resolvedTracks.size
            val updated = content.copy(item = content.item.copy(subtitle = formatSongCount(total)),
                tracks = before + resolvedTracks, total = total, nextPage = null)
            mutableDetails.update { it + (playlist.id to DetailUi(updated)) }
            syncSpotifyPlaylistSummary(updated.item, updated.total)
            withContext(Dispatchers.IO) { store.saveDetail(playlist.id, updated) }
            if (DownloadCenter.collections.value.containsKey(playlist.id)) {
                DownloadCenter.enqueue(app, updated.item, updated.tracks)
            }
        }
    }

    /** LYRA's plays merged with the tracks Spotify reports for the account's other apps and devices. */
    internal suspend fun fullListeningHistory(): List<HistoryEntry> {
        withContext(Dispatchers.IO) { listeningHistory.load() }
        val local = listeningHistory.entries.value
        val source = catalog ?: return collapseRepeats(local)
        if (!online.value) return collapseRepeats(local)
        val remote = runCatching {
            val plays = spotifyRecentPlays(SpotifyAccount.require(app))
            val tracks = source.hydrate(plays.map { it.track }).associateBy(Music::id)
            plays.mapNotNull { play -> tracks[play.track]?.let { HistoryEntry(it, play.playedAt, fromSpotify = true) } }
        }.getOrElse { failure -> if (failure is kotlinx.coroutines.CancellationException) throw failure; emptyList() }
        return mergeHistory(local, remote)
    }

    /** Removes the track at [index] of the playlist as loaded, leaving other copies of it in place. */
    internal suspend fun removeSpotifyPlaylistTrack(playlist: Music, index: Int) {
        val content = mutableDetails.value[playlist.id]?.content ?: return
        val track = content.tracks.getOrNull(index) ?: return
        val occurrence = content.tracks.take(index).count { it.id == track.id }
        spotifyPlaylists.remove(playlist.id, track.id, occurrence) {
            detailJobs.remove(playlist.id)?.cancel()
            val latest = mutableDetails.value[playlist.id]?.content ?: content
            val position = if (latest.tracks.getOrNull(index)?.id == track.id) index
                else latest.tracks.withIndex().filter { it.value.id == track.id }.getOrNull(occurrence)?.index ?: return@remove
            // The next page starts at a row offset, which moves back by the removed row.
            val total = (latest.total - 1).coerceAtLeast(0)
            val updated = latest.copy(item = latest.item.copy(subtitle = formatSongCount(total)),
                tracks = latest.tracks.toMutableList().apply { removeAt(position) }, total = total,
                nextPage = latest.nextPage?.toIntOrNull()?.let { (it - 1).coerceAtLeast(0).toString() } ?: latest.nextPage)
            mutableDetails.update { it + (playlist.id to DetailUi(updated)) }
            syncSpotifyPlaylistSummary(updated.item, updated.total)
            withContext(Dispatchers.IO) { store.saveDetail(playlist.id, updated) }
        }
    }

    /** Downloads follow the account's own right to keep music offline. */
    suspend fun offlineAllowed(): Boolean {
        val session = SpotifyAccount.require(getApplication())
        val offline = spotifyAttribute(transport, session, "offline")
        return offline == null && spotifyAttribute(transport, session, "type") == "premium" || offline == "true" || offline == "1"
    }
    fun lyricsSource(): SpotifyLyricsSource? = lyrics
    fun showMessage(text: String) { mutableMessage.value = text }
    suspend fun tracksOf(item: Music): List<Music> { return when {
        item.id == LIKED_SONGS -> {
            if (online.value) collections?.let { completeSavedTracks(it) }
            mutableLibrary.value.content?.savedTracks.orEmpty()
        }
        item.isLocalPlaylist -> withLocalFiles(localPlaylistStore.get(item.id)?.tracks.orEmpty())
        item.id.startsWith(YTM_PLAYLIST_PREFIX) -> youTubeTracks(item)
        item.isLocalTrack || item.kind == MusicKind.Track -> withLocalFiles(listOf(item))
        else -> {
            val known = detailForActions(item) ?: return emptyList()
            withLocalFiles(if (known.nextPage == null || !online.value) known.tracks
            else {
                val source = catalog ?: return withLocalFiles(known.tracks)
                val complete = fullDetail(source, item, pageLimit = Int.MAX_VALUE)
                mutableDetails.update { it + (item.id to DetailUi(complete)) }
                withContext(Dispatchers.IO) { store.saveDetail(item.id, complete) }
                complete.tracks
            })
        }
    }
    }
    /** Without a Spotify account, Spotify tracks play through their YouTube Music match. */
    fun play(queue: List<Music>, index: Int = 0) {
        val tracks = withLocalFiles(queue)
        val jam = (app as? LyraApplication)?.jamSession
        if (jam != null && jam.isJamActive) {
            jam.handleBrowsePlayRequested(tracks.map { it.toSong() }, index)
            return
        }
        upNextJob?.cancel()
        upNextJob = null
        radioRefreshJob?.cancel()
        radioAutoRefillJob?.cancel()
        mutableRadioRefreshInProgress.value = false
        lastRadioAutoRefillTrackId = null
        radioAutoNoFreshSeedKey = null
        val selected = tracks.getOrNull(index)
        if (selected != null && selected.isLocalTrack && selected.mediaUri == null) {
            mutableMessage.value = app.getString(R.string.local_file_missing, selected.title); return
        }
        player.play(tracks, index)
    }

    /** Local file references with the device file they point to, clearing stale dead URIs when missing. */
    fun withLocalFiles(tracks: List<Music>): List<Music> {
        val files = mutableLocalTracks.value
        return LocalTrackIntegrity.reconcileLocalTracks(
            tracks = tracks,
            files = files,
            deviceScanReady = localLibraryScanned,
            cachedIndex = localFileIndex(files),
        )
    }
    @Volatile private var cachedFileIndex: StoredLocalFileIndex? = null
    /** Built once per list of device files, reused by every playlist and queue. */
    private fun localFileIndex(files: List<Music>): StoredLocalFileIndex =
        cachedFileIndex?.takeIf { it.files === files } ?: StoredLocalFileIndex(files).also { cachedFileIndex = it }
    fun consumeMessage() { mutableMessage.value = null }

    fun search(query: String, debounce: Boolean = true) = searchCoordinator.search(query, debounce)

    fun setSearchSource(source: SearchSource) = searchCoordinator.setSearchSource(source)

    /** Next pages are added after what is shown, without moving it. */
    fun searchNext() = searchCoordinator.searchNext()

    fun connectSpotify(username: String, password: String) {
        if (username.isBlank() || password.isEmpty()) return
        connect { session -> session.connect(username.trim(), password, ::requestCode) }
    }

    fun connectSpotifyEmail(address: String) {
        val email = address.trim()
        if (email.isBlank()) return
        connect { session -> session.connectEmail(email, loginFlowId) { requestCode(it, email) } }
    }

    /** What Google returned for Spotify's client (code and ID token), read from the redirect before it loads. */
    fun connectSpotifyGoogle(authCode: String?, idToken: String?, redirectUri: String) {
        if (authCode.isNullOrBlank() && idToken.isNullOrBlank()) return
        connect { session -> session.connectGoogle(authCode?.takeIf(String::isNotBlank), idToken?.takeIf(String::isNotBlank), redirectUri, ::requestCode) }
    }

    private fun connect(authenticate: suspend (SpotifySession) -> Unit) {
        if (mutableAccount.value.working || remote != null) return
        accountJob = viewModelScope.launch {
            mutableAccount.value = AccountUi(working = true)
            try {
                val session = SpotifySession(app, transport, vault, deviceId)
                authenticate(session)
                finishAccount(session)
                mutableAccount.value = AccountUi()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                showAccountError(failure)
            }
        }
    }

    private suspend fun requestCode(length: Int, email: String? = null): String {
        val deferred = CompletableDeferred<String>()
        pendingCode = deferred
        mutableAccount.value = AccountUi(working = false, codeLength = length, codeEmail = email)
        return try {
            deferred.await().also { mutableAccount.value = AccountUi(working = true) }
        } finally {
            if (pendingCode === deferred) pendingCode = null
        }
    }

    fun submitCode(code: String) {
        if (code.length == mutableAccount.value.codeLength && code.all { it in '0'..'9' }) {
            pendingCode?.complete(code)
        }
    }

    private fun finishAccount(session: SpotifySession) {
        SpotifyAccount.attach(session)
        spotifyProfileJob?.cancel()
        mutableSpotifyAccountProfile.value = null
        // A guest who signs in keeps the multi-service playlists; the library now comes from Spotify.
        if (mutableLibrary.value.content?.let { it.playlists.isEmpty() && it.savedTrackCount == 0 } == true) mutableLibrary.value = LibraryUi()
        // Without the native core, refused playlist pages fall back to the public embed page.
        catalog = SpotifyCatalog(transport, session, nativePlaylist = null, nativeMetadata = null)
        collections = SpotifyLibrary(transport, session, requireNotNull(catalog))
        radio = SpotifyRadio(transport, session)
        remote = SpotifySearch(transport, session)
        lyrics = SpotifyLyricsSource(transport, session)
        mutableDiscovery.update { it.copy(spotifyEnabled = true) }
        refreshSpotifyAccountProfile(session)
        search(discovery.value.query)
        viewModelScope.launch { openCatalog() }
    }

    private fun refreshSpotifyAccountProfile(session: SpotifySession? = SpotifyAccount.current()) {
        val activeSession = session ?: return
        if (spotifyProfileJob?.isActive == true) return
        spotifyProfileJob = viewModelScope.launch {
            try {
                val username = activeSession.username()
                if (SpotifyAccount.current() !== activeSession) return@launch
                val cached = SpotifyUserProfileCodec.decode(preferences.getString(KEY_SPOTIFY_PROFILE, null))
                    ?.takeIf { it.username.equals(username, ignoreCase = true) }
                mutableSpotifyAccountProfile.value = cached
                if (!online.value) return@launch

                val fresh = spotifyCurrentUserProfile(transport, activeSession)
                if (SpotifyAccount.current() !== activeSession || !fresh.username.equals(username, ignoreCase = true)) return@launch
                val profile = fresh.copy(
                    displayName = fresh.displayName ?: cached?.displayName,
                    imageUrl = fresh.imageUrl ?: cached?.imageUrl,
                )
                mutableSpotifyAccountProfile.value = profile
                preferences.edit { putString(KEY_SPOTIFY_PROFILE, SpotifyUserProfileCodec.encode(profile)) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                DiagnosticLog.record(
                    "spotify-account",
                    "profile unavailable (${failure.javaClass.simpleName})",
                )
            }
        }
    }

    /** The library on disk comes first. The service is asked afterwards, and only when it can add something. */
    private suspend fun openCatalog() {
        val stored = withContext(Dispatchers.IO) { store.loadLibrary() }
        loadPendingFavorites()
        // Covers for playlists without a picture, from pages already on the device.
        loadCovers()
        stored?.playlists?.let { playlists ->
            val covers = withContext(Dispatchers.IO) {
                playlists.mapNotNull { playlist ->
                    val detail = store.loadDetail(playlist.id) ?: return@mapNotNull null
                    // Earlier versions filled a playlist without picture with its first track's cover.
                    val firstCover = detail.tracks.firstNotNullOfOrNull(Music::imageUrl)
                    val bare = playlist.imageUrl == null || playlist.id in playlistCovers ||
                        (playlist.imageUrl == detail.item.imageUrl && playlist.imageUrl == firstCover)
                    if (bare) playlist.id to (playlistMosaic(detail.tracks) ?: firstCover) else null
                }
            }
            covers.forEach { (id, url) -> if (url != null) playlistCovers[id] = url }
            saveCovers()
        }
        if (stored != null) installLibrary(stored.copy(playlists = stored.playlists.map {
            // A stored cover filled in by an earlier start yields to the mosaic computed now.
            if (it.id in playlistCovers) it.copy(imageUrl = null) else it
        }), false)
        else if (favoriteChanges.isNotEmpty()) savedIds.update { ids ->
            favoriteChanges.values.fold(ids) { all, change -> if (change.saved) all + change.item.id else all - change.item.id }
        }
        sendPendingFavorites()
        val age = withContext(Dispatchers.IO) { store.libraryAgeMs() }
        when {
            stored == null -> refreshLibrary()
            online.value && (age > LIBRARY_TTL_MS || stored.playlists.any { it.ownerUsername == null }) -> refreshLibrary()
            online.value -> collections?.let { source ->
                libraryJob = viewModelScope.launch {
                    try { withContext(BackgroundRequests) { completeSavedTracks(source) }; keepCatalogAvailable() }
                    catch (cancelled: CancellationException) { throw cancelled }
                    catch (auth: SpotifyAuthRequired) { accountLost(auth) }
                    catch (_: IOException) { /* The next connection completes it. */ }
                }
            }
        }
    }

    /** Only a refusal of the saved account leads back to the sign-in screen. */
    private fun accountLost(failure: SpotifyAuthRequired) {
        disconnectSpotify()
        mutableAccount.value = AccountUi(error = failure.message)
    }

    private fun showAccountError(failure: Exception) {
        if (failure is SpotifyAuthRequired) vault.clear()
        DiagnosticLog.record("login", "account-error type=${failure.javaClass.simpleName} status=${(failure as? SpotifyFailure)?.status ?: -1}")
        mutableAccount.value = AccountUi(
            error = when (failure) {
                is SpotifyFailure -> if (failure.message?.startsWith("ClientToken:") == true) {
                    app.getString(R.string.lyra_spotify_client_token_error)
                } else {
                    failure.message
                }
                is InvalidProtocolBufferException -> "Unexpected Android login response."
                is IOException -> "The connection to Spotify was interrupted."
                else -> "Could not open the Spotify session on this device."
            },
        )
    }

    fun disconnectSpotify() {
        accountJob?.cancel()
        spotifyProfileJob?.cancel()
        spotifyProfileJob = null
        mutableSpotifyAccountProfile.value = null
        pendingCode?.cancel()
        pendingCode = null
        searchCoordinator.cancel()
        libraryJob?.cancel()
        detailJobs.values.forEach { it.cancel() }; detailJobs.clear()
        offlineSyncJob?.cancel()
        favoriteChanges.clear(); savePendingFavorites()
        player.stop(); SpotifyAccount.clear()
        vault.clear()
        preferences.edit { remove(KEY_SPOTIFY_PROFILE) }
        viewModelScope.launch(Dispatchers.IO) { store.clear() }
        remote = null
        catalog = null; collections = null; radio = null; lyrics = null
        mutableDetails.value = emptyMap()
        savedIds.value = emptySet(); mutableRecent.value = emptyList()
        if (mutableGuest.value) installLibrary(emptyLibrary(), false) else mutableLibrary.value = LibraryUi()
        mutableAccount.value = AccountUi()
        mutableDiscovery.update { it.copy(spotifyEnabled = false) }
        search(discovery.value.query)
    }

    /** Builds a local diagnostic report without exporting account or library details. */
    suspend fun diagnosticReport(): String {
        return withContext(Dispatchers.IO) { buildDiagnosticReport(app) }
    }
    fun clearDiagnostics() = DiagnosticLog.clear()

    override fun onCleared() {
        if (uiDelegate.isInitialized()) {
            ui.release()
        }
        spotifyPlaylists.close()
        player.close()
    }
    private fun readable(failure: Exception): String = when (failure) {
        is SpotifyFailure -> failure.message ?: "Spotify is unavailable. Try again."
        is YouTubeFailure -> failure.message?.takeIf { it.isNotBlank() } ?: "The connection to YouTube Music was interrupted. Try again."
        is InvalidProtocolBufferException -> "The Spotify response could not be read."
        is IOException -> "The connection to Spotify was interrupted. Try again."
        else -> "This operation could not be completed. Try again."
    }
    /** Tracks to add to a playlist, from one source; nothing is kept in the search history. */
    suspend fun searchTracks(query: String, source: String): List<Music> = searchCoordinator.searchTracks(query, source)

    /** Saves [jpeg] as the cover of a multi-service playlist, or removes the cover when null. */
    suspend fun setLocalPlaylistCover(id: String, jpeg: ByteArray?) =
        playlistTransfer.setLocalPlaylistCover(id, jpeg)

    private fun emptyLibrary() = HomeLibrary(emptyList(), emptyList(), emptyList(), emptyList(), 0)

    // Playlists: deletion, import, export --------------------------------------------------------

    /** A multi-service playlist is removed from the device; a Spotify playlist from the account's library. */
    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    fun deletePlaylist(item: Music) {
        if (item.isLocalPlaylist) {
            localPlaylistStore.delete(item.id)
            DownloadCenter.remove(app, item.id)
            pinnedStore.pins.value.firstOrNull { it.id == item.id }?.let(pinnedStore::toggle)
            mutableDetails.update { it - item.id }
            return
        }
        if (item.id.startsWith(YTM_PLAYLIST_PREFIX)) { deleteYouTubePlaylist(item); return }
        if (item.kind != MusicKind.Playlist || item.id == LIKED_SONGS || !item.id.startsWith("spotify:playlist:")) return
        viewModelScope.launch {
            try {
                spotifyPlaylists.unfollow(item.id)
                mutableLibrary.value.content?.let { content ->
                    installLibrary(content.copy(playlists = content.playlists.filterNot { it.id == item.id }), false)
                    saveLibrary()
                }
                pinnedStore.pins.value.firstOrNull { it.id == item.id }?.let(pinnedStore::toggle)
                DownloadCenter.remove(app, item.id)
                mutableDetails.update { it - item.id }
                mutableMessage.value = app.getString(R.string.playlist_deleted, item.title)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (auth: SpotifyAuthRequired) { accountLost(auth) }
            catch (failure: Exception) { mutableMessage.value = (failure as? SpotifyFailure)?.message ?: readable(failure) }
        }
    }

    // Converter ----------------------------------------------------------------------------------

    /** Kinds a playlist can be converted to now: Spotify needs its account, YouTube Music a Google account. */
    fun conversionTargets(source: Music): Map<PlaylistKind, Boolean> = playlistTransfer.conversionTargets(source)

    fun startConversion(source: Music, target: PlaylistKind) = playlistTransfer.startConversion(source, target)

    fun endConversion() = playlistTransfer.endConversion()

    /** Creates the converted playlist in its destination. */
    internal suspend fun createConverted(target: PlaylistKind, name: String, tracks: List<Music>): Music =
        playlistTransfer.createConverted(target, name, tracks)

    /** The account's own playlist is deleted; a saved one only leaves the library. */
    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    private fun deleteYouTubePlaylist(item: Music) {
        if (!YouTubeAccount.signedIn) return
        val owned = youTubePlaylistOwned(item)
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { if (owned) YouTubeLibrary.delete(item.id) else YouTubeLibrary.removeFromLibrary(item.id) }
                installYouTubePlaylists(mutableYouTubePlaylists.value.filterNot { it.id == item.id })
                markYouTubeEditable(item.id, false)
                youTubeRows.remove(item.id)
                pinnedStore.pins.value.firstOrNull { it.id == item.id }?.let(pinnedStore::toggle)
                DownloadCenter.remove(app, item.id)
                mutableDetails.update { it - item.id }
                withContext(Dispatchers.IO) { store.removeDetail(item.id) }
                mutableMessage.value = app.getString(R.string.playlist_deleted, item.title)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (auth: YouTubeAuthRequired) { youTubeAccountLost(auth) }
            catch (failure: Exception) { mutableMessage.value = failure.message ?: app.getString(R.string.youtube_playlist_failed) }
        }
    }

    /** The playlist as CSV, with every track's source and reference. */
    suspend fun exportCsv(item: Music): String = playlistTransfer.exportCsv(item)

    suspend fun importCsv(text: String, fileName: String): Music = playlistTransfer.importCsv(text, fileName)

    /** A YouTube, YouTube Music or Spotify playlist link, copied as a multi-service playlist. */
    suspend fun importLink(link: String): Music = playlistTransfer.importLink(link)

    /** Resolves a Spotify share link before LYRA opens its detail page or starts its track. */
    suspend fun resolveSpotifySharedLink(link: String): Music? = playlistTransfer.resolveSpotifySharedLink(link)

    companion object {
        const val LIKED_SONGS = "spotify:collection:tracks"
        private const val YOUTUBE_PAGE_TTL_MS = 24L * 60 * 60 * 1000
        const val TRACKS_SPOTIFY = "spotify"
        const val TRACKS_YOUTUBE = "youtube"
        const val TRACKS_FILES = "files"
        private const val KEY_GUEST = "guest"
        private const val KEY_PENDING_LIKES = "pending_likes"
        private const val KEY_SPOTIFY_PROFILE = "spotify_account_profile"
        private const val KEY_YOUTUBE_LIKES = "youtube_likes"
        private const val KEY_PLAYLIST_COVERS = "playlist_covers"
        private const val KEY_PENDING_UNLIKES = "pending_unlikes"
        private const val KEY_YOUTUBE_PLAYLISTS = "youtube_playlists"
        private const val KEY_YOUTUBE_EDITABLE = "youtube_editable"
        private const val FAVORITE_LAG_MS = 2 * 60 * 1000L
        private const val LIBRARY_TTL_MS = 10 * 60 * 1000L
        private const val PLAYLIST_TTL_MS = 12 * 60 * 60 * 1000L
        private const val ARTIST_TTL_MS = 7 * 24 * 60 * 60 * 1000L
        private const val ARTIST_OPEN_TTL_MS = 60 * 60 * 1000L
        private const val ALBUM_TTL_MS = 30 * 24 * 60 * 60 * 1000L
        /** Large libraries are read in the background for offline use; Spotify answers 429 to bursts. */
        private const val BACKGROUND_REQUEST_GAP_MS = 1_000L
        private const val SAVE_EVERY_PAGES = 5
        private const val MAX_BACKGROUND_PAGES = 400
        private const val MAX_DETAIL_PAGES = 30
        private const val COVERS_PER_PAGE = 60
        /** Keep disk artwork warming useful but bounded while catalog pages sync in the background. */
        private const val MAX_BACKGROUND_COVERS = 120
        private const val KEY_LAST_OPEN_ARTIST = "last_opened_artist"
        private const val RADIO_REFILL_THRESHOLD = 5
        private const val RADIO_REFILL_SEED_COUNT = 3
        private const val RADIO_REFILL_BATCH_SIZE = 50
    }
}
