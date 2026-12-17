package app.lyra.music.ui.state

import androidx.compose.runtime.Immutable
import app.lyra.music.DetailUi
import app.lyra.music.LibraryUi
import app.lyra.music.LyraModel
import app.lyra.music.data.HistoryEntry
import app.lyra.music.data.recommendations.HomeMood
import app.lyra.music.data.recommendations.HomeRecommendationPick
import app.lyra.music.data.recommendations.HomeRecommendationState
import app.lyra.music.data.LocalPlaylist
import app.lyra.music.data.Music
import app.lyra.music.data.playlist.PlaylistConversion
import app.lyra.music.data.playlist.PlaylistKind
import app.lyra.music.data.recommendations.YouTubeHomeChip
import app.lyra.music.data.recommendations.YouTubeHomeShelf
import app.lyra.music.data.recommendations.YouTubeHomeState
import app.lyra.music.data.spotify.SpotifyAccount
import app.lyra.music.playback.CollectionProgress
import app.lyra.music.playback.DownloadedTrack
import kotlinx.coroutines.CancellationException
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.flow.StateFlow

@Immutable
data class LyraMixesSources(
    val mixedForYou: List<Music> = emptyList(),
    val morePages: List<YouTubeHomeShelf> = emptyList(),
    val decades: List<Music> = emptyList(),
)

/**
 * Consolidated immutable Shelf / Listen state snapshot summarizing counts & availability flags
 * without exposing mutable domain containers to Compose UI.
 */
@Immutable
data class LyraLibrarySummary(
    val playlistCount: Int = 0,
    val savedAlbumCount: Int = 0,
    val followedArtistCount: Int = 0,
    val likedTrackCount: Int = 0,
    val localTrackCount: Int = 0,
    val downloadedTrackCount: Int = 0,
    val pinCount: Int = 0,
    val isLoading: Boolean = false,
    val error: String? = null,
    val pins: ImmutableList<Music> = persistentListOf(),
)

fun buildLyraLibrarySummary(
    libraryUi: LibraryUi,
    localPlaylists: List<LocalPlaylist>,
    youTubePlaylists: List<Music>,
    localTracks: List<Music>,
    favorites: Set<String>,
    downloads: Map<String, DownloadedTrack>,
    pins: List<Music>,
): LyraLibrarySummary {
    val content = libraryUi.content
    val playlistTotal = localPlaylists.size + youTubePlaylists.size + (content?.playlists?.size ?: 0)
    return LyraLibrarySummary(
        playlistCount = playlistTotal,
        savedAlbumCount = content?.albums?.size ?: 0,
        followedArtistCount = content?.artists?.size ?: 0,
        likedTrackCount = maxOf(content?.savedTrackCount ?: 0, favorites.size),
        localTrackCount = localTracks.size,
        downloadedTrackCount = downloads.size,
        pinCount = pins.size,
        isLoading = libraryUi.loading,
        error = libraryUi.error,
        pins = pins.toImmutableList(),
    )
}

/**
 * Library, Listen shelves, Playlists, Downloads, History, and Playlist Transfer contract.
 */
interface LyraLibraryActions {
    fun refreshHome()
    fun refreshHomeRecommendations(force: Boolean = false)
    fun refreshHomeCategories(force: Boolean = false)
    fun selectHomeCategory(chip: YouTubeHomeChip)
    fun loadMoreHomeCategory()
    fun loadMoreHomeFeed()
    fun refreshLibrary()
    fun refreshYouTubeLibrary()
    fun refreshLocalTracks()
    fun loadMoreLikedTracks()
    fun loadCollectionDetail(item: Music, refresh: Boolean = false, loadMore: Boolean = false)
    fun hasLocalLibraryPermission(): Boolean

    fun togglePin(item: Music)
    fun movePin(fromIndex: Int, toIndex: Int)
    fun removeFromDial(item: Music)
    fun toggleFavorite(item: Music)

    fun playHomeMood(mood: HomeMood)
    fun playHomeRecommendation(pick: HomeRecommendationPick)
    fun loadRadio(seed: Music, onReady: (Music) -> Unit)
    fun startRadio(seed: Music, onReady: (Music) -> Unit)
    fun savedDial(name: String): Pair<String, List<Music>>?
    fun saveDial(name: String, key: String, items: List<Music>)
    suspend fun mixesSources(loaded: List<YouTubeHomeShelf>): LyraMixesSources
    suspend fun loadSpotifyHistory(): List<Music>
    suspend fun loadListeningHistoryCache()
    fun requestLibraryTab(tabKey: String?)

    fun createLocalPlaylist(name: String, initialItem: Music? = null)
    fun createLocalPlaylistWithTracks(name: String, tracks: List<Music>): LocalPlaylist
    fun findLocalPlaylist(id: String): LocalPlaylist?
    fun addToLocalPlaylist(playlistId: String, item: Music)
    fun deletePlaylist(item: Music)
    suspend fun setLocalPlaylistCover(playlistId: String, jpegBytes: ByteArray?)
    fun youTubePlaylistOwned(item: Music): Boolean
    suspend fun tracksOf(item: Music): List<Music>
    suspend fun createYouTubePlaylist(name: String, tracks: List<Music>, public: Boolean): Music
    suspend fun addTracksToYouTubePlaylist(playlist: Music, item: Music)
    suspend fun isSpotifyPlaylistPublished(playlistId: String): Boolean
    suspend fun createSpotifyPlaylist(name: String, tracks: List<Music>, published: Boolean): Music
    suspend fun renameSpotifyPlaylist(playlistId: String, name: String)
    suspend fun setSpotifyPlaylistPublished(playlistId: String, published: Boolean)
    suspend fun setSpotifyPlaylistCover(playlistId: String, jpegBytes: ByteArray)
    fun notifySpotifyPlaylistChanged(playlist: Music)
    suspend fun addTracksToSpotifyPlaylist(playlist: Music, item: Music)
    suspend fun playlistSuggestions(playlist: Music, tracks: List<Music>): List<Music>

    fun downloadItem(item: Music)
    fun toggleDownloadItem(item: Music)
    fun removeDownloads(item: Music)
    fun removeAllDownloads()

    fun conversionTargets(source: Music): Map<PlaylistKind, Boolean>
    fun startConversion(source: Music, target: PlaylistKind)
    fun endConversion()
    suspend fun exportCsv(item: Music): String
    suspend fun importCsv(text: String, fileName: String): Music
    suspend fun importLink(link: String): Music
    suspend fun resolveSharedLink(link: String): Music?
    suspend fun loadFullHistory(): List<HistoryEntry>

    fun withLocalFiles(tracks: List<Music>): List<Music>
    fun moveLocalPlaylistTrack(playlistId: String, fromIndex: Int, toIndex: Int)
    fun addTracksToLocalPlaylist(playlistId: String, tracks: List<Music>)
    fun renameLocalPlaylist(playlistId: String, name: String)
    fun removeLocalPlaylistTrackAt(playlistId: String, index: Int)
    suspend fun isSpotifyPlaylistOwned(playlist: Music): Boolean
    suspend fun addRawTracksToSpotifyPlaylist(playlist: Music, tracks: List<Music>)
    suspend fun addRawTracksToYouTubePlaylist(playlist: Music, tracks: List<Music>)
    suspend fun removeSpotifyPlaylistTrackAt(playlist: Music, index: Int)
    suspend fun removeYouTubePlaylistTrackAt(playlist: Music, index: Int)
    suspend fun isYouTubePlaylistPublic(playlist: Music): Boolean
    suspend fun editYouTubePlaylist(playlist: Music, name: String, public: Boolean)
    suspend fun createConvertedPlaylist(target: PlaylistKind, name: String, tracks: List<Music>): Music
    fun clearListeningHistory()
    fun playTracks(tracks: List<Music>, index: Int = 0)
    fun showMessage(text: String)
}

/** Bridge binding [LyraModel] library/collection/transfer flows into clean LYRA state contracts. */
class LyraModelLibraryFacade(
    private val model: LyraModel,
) : LyraLibraryActions {
    val library: StateFlow<LibraryUi> = model.library
    val details: StateFlow<Map<String, DetailUi>> = model.details
    val pins: StateFlow<List<Music>> = model.pins
    val hiddenFromDial: StateFlow<Set<String>> = model.hiddenFromDial
    val recent: StateFlow<List<Music>> = model.recent
    val favorites: StateFlow<Set<String>> = model.favorites
    val localTracks: StateFlow<List<Music>> = model.localTracks
    val localPlaylists: StateFlow<List<LocalPlaylist>> = model.localPlaylists
    val youTubePlaylists: StateFlow<List<Music>> = model.youTubePlaylists
    val youTubeLoading: StateFlow<Boolean> = model.youTubeLoading
    val youTubeEditable: StateFlow<Set<String>> = model.youTubeEditable
    val youTubeHome: StateFlow<YouTubeHomeState> = model.youTubeHome
    val homeRecommendations: StateFlow<HomeRecommendationState> = model.homeRecommendations
    val listeningHistory: StateFlow<List<HistoryEntry>> = model.listeningHistory.entries
    val downloads: StateFlow<Map<String, DownloadedTrack>> = model.ui.downloads
    val downloadCollections: StateFlow<Map<String, CollectionProgress>> = model.ui.downloadCollections
    val downloadPreparations: StateFlow<Set<String>> = model.ui.downloadPreparations
    val requestedLibraryTab: StateFlow<String?> = model.ui.requestedLibraryTab
    val likedSongsItem: Music get() = model.ui.likedSongs
    val online: StateFlow<Boolean> = model.online
    val conversion: StateFlow<PlaylistConversion?> = model.conversion

    override fun refreshHome() = model.refreshHome()
    override fun refreshHomeRecommendations(force: Boolean) {
        model.refreshHomeRecommendations(force)
    }

    override fun refreshHomeCategories(force: Boolean) = model.refreshYouTubeHomeCategories(force)
    override fun selectHomeCategory(chip: YouTubeHomeChip) = model.selectYouTubeHomeCategory(chip)
    override fun loadMoreHomeCategory() = model.loadMoreYouTubeHomeCategory()
    override fun loadMoreHomeFeed() = model.loadMoreYouTubeHomeFeed()

    override fun refreshLibrary() = model.refreshLibrary()
    override fun refreshYouTubeLibrary() = model.refreshYouTubeLibrary()
    override fun refreshLocalTracks() = model.refreshLocalTracks()
    override fun loadMoreLikedTracks() = model.loadMoreSavedTracks()
    override fun loadCollectionDetail(item: Music, refresh: Boolean, loadMore: Boolean) =
        model.loadDetail(item, refresh, loadMore)

    override fun hasLocalLibraryPermission(): Boolean = model.localLibrary.hasPermission()

    override fun togglePin(item: Music) = model.ui.togglePin(item)
    override fun movePin(fromIndex: Int, toIndex: Int) = model.movePin(fromIndex, toIndex)
    override fun removeFromDial(item: Music) = model.removeFromDial(item)
    override fun toggleFavorite(item: Music) = model.toggleFavorite(item)

    override fun playHomeMood(mood: HomeMood) = model.playHomeMood(mood)
    override fun playHomeRecommendation(pick: HomeRecommendationPick) {
        model.playHomeRecommendation(pick)
    }

    override fun loadRadio(seed: Music, onReady: (Music) -> Unit) = model.loadRadio(seed, onReady)
    override fun startRadio(seed: Music, onReady: (Music) -> Unit) = model.ui.startRadio(seed, onReady)
    override fun savedDial(name: String): Pair<String, List<Music>>? = model.savedDial(name)
    override fun saveDial(name: String, key: String, items: List<Music>) = model.saveDial(name, key, items)

    override suspend fun mixesSources(loaded: List<YouTubeHomeShelf>): LyraMixesSources {
        val raw = model.mixesDialSources(loaded)
        return LyraMixesSources(
            mixedForYou = raw.mixedForYou,
            morePages = raw.morePages,
            decades = raw.decades,
        )
    }

    override suspend fun loadSpotifyHistory(): List<Music> {
        if (!model.discovery.value.spotifyEnabled || !model.online.value) return emptyList()
        return try {
            model.fullListeningHistory().map { it.track }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            emptyList()
        }
    }

    override suspend fun loadListeningHistoryCache() {
        model.listeningHistory.load()
    }

    override fun requestLibraryTab(tabKey: String?) {
        model.ui.requestedLibraryTab.value = tabKey
    }

    override fun createLocalPlaylist(name: String, initialItem: Music?) =
        model.ui.createLocalPlaylist(name, initialItem)

    override fun createLocalPlaylistWithTracks(name: String, tracks: List<Music>): LocalPlaylist =
        model.localPlaylistStore.create(name.trim()).also { created ->
            if (tracks.isNotEmpty()) model.localPlaylistStore.add(created.id, tracks)
        }

    override fun findLocalPlaylist(id: String): LocalPlaylist? =
        model.localPlaylistStore.get(id)

    override fun addToLocalPlaylist(playlistId: String, item: Music) =
        model.ui.addToLocalPlaylist(playlistId, item)

    override fun deletePlaylist(item: Music) = model.deletePlaylist(item)
    override suspend fun setLocalPlaylistCover(playlistId: String, jpegBytes: ByteArray?) =
        model.setLocalPlaylistCover(playlistId, jpegBytes)

    override fun youTubePlaylistOwned(item: Music): Boolean = model.youTubePlaylistOwned(item)
    override suspend fun tracksOf(item: Music): List<Music> = model.tracksOf(item)
    override suspend fun createYouTubePlaylist(name: String, tracks: List<Music>, public: Boolean): Music =
        model.createYouTubePlaylist(name, tracks, public)

    override suspend fun addTracksToYouTubePlaylist(playlist: Music, item: Music) =
        model.addYouTubePlaylistTracks(playlist, model.tracksOf(item))

    override suspend fun isSpotifyPlaylistPublished(playlistId: String): Boolean =
        model.spotifyPlaylists.published(playlistId)

    override suspend fun createSpotifyPlaylist(name: String, tracks: List<Music>, published: Boolean): Music =
        model.createSpotifyPlaylist(name, tracks, published)

    override suspend fun renameSpotifyPlaylist(playlistId: String, name: String) =
        model.spotifyPlaylists.rename(playlistId, name)

    override suspend fun setSpotifyPlaylistPublished(playlistId: String, published: Boolean) =
        model.spotifyPlaylists.setPublished(playlistId, published)

    override suspend fun setSpotifyPlaylistCover(playlistId: String, jpegBytes: ByteArray) =
        model.spotifyPlaylists.setCover(playlistId, jpegBytes)

    override fun notifySpotifyPlaylistChanged(playlist: Music) =
        model.spotifyPlaylistChanged(playlist)

    override suspend fun addTracksToSpotifyPlaylist(playlist: Music, item: Music) {
        model.addSpotifyPlaylistTracks(playlist, model.tracksOf(item))
    }

    override suspend fun playlistSuggestions(playlist: Music, tracks: List<Music>): List<Music> =
        model.playlistSuggestions(playlist, tracks)

    override fun downloadItem(item: Music) = model.ui.downloadItem(item)
    override fun toggleDownloadItem(item: Music) = model.ui.toggleDownloadItem(item)
    override fun removeDownloads(item: Music) = model.ui.removeDownloads(item)
    override fun removeAllDownloads() = model.ui.removeAllDownloads()

    override fun conversionTargets(source: Music): Map<PlaylistKind, Boolean> = model.conversionTargets(source)
    override fun startConversion(source: Music, target: PlaylistKind) = model.startConversion(source, target)
    override fun endConversion() = model.endConversion()
    override suspend fun exportCsv(item: Music): String = model.exportCsv(item)
    override suspend fun importCsv(text: String, fileName: String): Music = model.importCsv(text, fileName)
    override suspend fun importLink(link: String): Music = model.importLink(link)
    override suspend fun resolveSharedLink(link: String): Music? = model.resolveSpotifySharedLink(link)
    override suspend fun loadFullHistory(): List<HistoryEntry> = model.fullListeningHistory()

    override fun withLocalFiles(tracks: List<Music>): List<Music> = model.withLocalFiles(tracks)
    override fun moveLocalPlaylistTrack(playlistId: String, fromIndex: Int, toIndex: Int) =
        model.localPlaylistStore.move(playlistId, fromIndex, toIndex)

    override fun addTracksToLocalPlaylist(playlistId: String, tracks: List<Music>) =
        model.localPlaylistStore.add(playlistId, tracks)

    override fun renameLocalPlaylist(playlistId: String, name: String) =
        model.localPlaylistStore.rename(playlistId, name)

    override fun removeLocalPlaylistTrackAt(playlistId: String, index: Int) =
        model.localPlaylistStore.removeAt(playlistId, index)

    override suspend fun isSpotifyPlaylistOwned(playlist: Music): Boolean {
        val currentUsername = runCatching { SpotifyAccount.require(model.getApplication()).username() }.getOrNull()
        return playlist.ownerUsername?.let { it == currentUsername } ?: model.spotifyPlaylists.isOwned(playlist.id)
    }

    override suspend fun addRawTracksToSpotifyPlaylist(playlist: Music, tracks: List<Music>) =
        model.addSpotifyPlaylistTracks(playlist, tracks)

    override suspend fun addRawTracksToYouTubePlaylist(playlist: Music, tracks: List<Music>) =
        model.addYouTubePlaylistTracks(playlist, tracks)

    override suspend fun removeSpotifyPlaylistTrackAt(playlist: Music, index: Int) =
        model.removeSpotifyPlaylistTrack(playlist, index)

    override suspend fun removeYouTubePlaylistTrackAt(playlist: Music, index: Int) =
        model.removeYouTubePlaylistTrack(playlist, index)

    override suspend fun isYouTubePlaylistPublic(playlist: Music): Boolean =
        model.youTubePlaylistPublic(playlist)

    override suspend fun editYouTubePlaylist(playlist: Music, name: String, public: Boolean) =
        model.editYouTubePlaylist(playlist, name, public)

    override suspend fun createConvertedPlaylist(target: PlaylistKind, name: String, tracks: List<Music>): Music =
        model.createConverted(target, name, tracks)

    override fun clearListeningHistory() {
        model.listeningHistory.clear()
    }

    override fun playTracks(tracks: List<Music>, index: Int) = model.play(tracks, index)
    override fun showMessage(text: String) = model.showMessage(text)
}
