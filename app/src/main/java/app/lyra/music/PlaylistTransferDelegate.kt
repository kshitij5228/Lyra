package app.lyra.music

import app.lyra.music.data.LOCAL_TRACK_PREFIX
import app.lyra.music.data.LocalPlaylist
import app.lyra.music.data.Music
import app.lyra.music.data.MusicKind
import app.lyra.music.data.playlist.ConversionMatching
import app.lyra.music.data.playlist.MatchSearch
import app.lyra.music.data.playlist.PlaylistConversion
import app.lyra.music.data.playlist.PlaylistCsv
import app.lyra.music.data.playlist.PlaylistKind
import app.lyra.music.data.playlist.SpotifyPublicPlaylist
import app.lyra.music.data.playlist.playlistKindOf
import app.lyra.music.data.playlist.spotifyPlaylistId
import app.lyra.music.data.spotify.CatalogDetail
import app.lyra.music.data.spotify.SpotifyFailure
import app.lyra.music.data.spotify.resolveSpotifyDeepLink
import app.lyra.music.data.youtube.YouTubeMusic
import app.lyra.music.data.youtube.YouTubePlaylist
import app.lyra.music.data.youtube.youTubePlaylistId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.withContext
import java.io.File
import java.net.URI
import java.util.Collections
import java.util.UUID

/**
 * Coordinates playlist conversion, CSV export/import, shared playlist/track link imports,
 * cover file persistence, and background thumbnail enrichment on behalf of [LyraModel].
 */
internal class PlaylistTransferDelegate(
    private val scope: CoroutineScope,
    private val coversDir: File,
    private val readLocalPlaylistCover: (String) -> String?,
    private val writeLocalPlaylistCover: (String, String?) -> Unit,
    private val createLocalPlaylist: (name: String, tracks: List<Music>, cover: String?) -> LocalPlaylist,
    private val updateLocalPlaylistTracks: (id: String, tracks: List<Music>) -> Unit,
    private val getLocalPlaylist: (String) -> LocalPlaylist?,
    private val createSpotifyPlaylist: suspend (name: String, tracks: List<Music>, published: Boolean) -> Music,
    private val addSpotifyPlaylistTracks: suspend (playlist: Music, tracks: List<Music>) -> Unit,
    private val createYouTubePlaylist: suspend (name: String, tracks: List<Music>, public: Boolean) -> Music,
    private val isSpotifySignedIn: () -> Boolean,
    private val isYouTubeSignedIn: () -> Boolean,
    private val isCatalogAvailable: () -> Boolean,
    private val isOnline: () -> Boolean,
    private val resolveTracks: suspend (Music) -> List<Music>,
    private val withLocalFiles: (List<Music>) -> List<Music>,
    private val searchSpotifyTracks: suspend (String) -> List<Music>,
    private val searchYouTubeSongs: suspend (String) -> List<Music> = YouTubeMusic::searchSongs,
    private val searchYouTubeVideos: suspend (String) -> List<Music> = YouTubeMusic::searchVideos,
    private val youtubeCooldownMs: () -> Long = YouTubeMusic::cooldownMs,
    private val readYouTubePlaylist: suspend (String) -> YouTubePlaylist = YouTubeMusic::playlist,
    private val readFullSpotifyDetail: suspend (Music) -> CatalogDetail?,
    private val hydrateSpotifyTracks: suspend (List<String>) -> List<Music>,
    private val resolveDeepLink: suspend (String) -> Music? = ::resolveSpotifyDeepLink,
    private val readPublicSpotifyPlaylist: suspend (String) -> SpotifyPublicPlaylist.Content = SpotifyPublicPlaylist::read,
    private val readPublicSpotifyTrack: suspend (String) -> Music? = SpotifyPublicPlaylist::readTrack,
    private val readPublicTrackThumbnail: suspend (String) -> String? = SpotifyPublicPlaylist::readTrackThumbnail,
    private val registerUi: (Music) -> Unit,
    private val updateLocalDetail: (playlistId: String, detail: CatalogDetail) -> Unit,
    private val showMessage: (String) -> Unit,
    private val noTracksMessage: () -> String,
    private val unknownLinkMessage: () -> String,
    private val defaultImportName: () -> String,
    private val importDoneMessage: (title: String, count: Int) -> String,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val defaultDispatcher: CoroutineDispatcher = Dispatchers.Default,
) {
    private val mutableConversion = MutableStateFlow<PlaylistConversion?>(null)

    /** The conversion shown by the converter, kept while its screen is open. */
    val conversion: StateFlow<PlaylistConversion?> = mutableConversion.asStateFlow()

    private val playlistEnrichmentInFlight = Collections.synchronizedSet(HashSet<String>())

    /** Saves [jpeg] as the cover of a multi-service playlist, or removes the cover when null. */
    suspend fun setLocalPlaylistCover(id: String, jpeg: ByteArray?) {
        val previous = readLocalPlaylistCover(id)
        val cover = if (jpeg == null) null else withContext(ioDispatcher) {
            coversDir.mkdirs()
            File(coversDir, "${UUID.randomUUID()}.jpg").apply { writeBytes(jpeg) }.toURI().toString()
        }
        writeLocalPlaylistCover(id, cover)
        // A new address for every change, so cached thumbnails never show the old picture.
        previous?.takeIf { it.startsWith("file:") }?.let { old ->
            withContext(ioDispatcher) { runCatching { File(URI(old)).takeIf { it.parentFile == coversDir }?.delete() } }
        }
    }

    /** Kinds a playlist can be converted to now: Spotify needs its account, YouTube Music a Google account. */
    fun conversionTargets(source: Music): Map<PlaylistKind, Boolean> {
        val from = playlistKindOf(source) ?: return emptyMap()
        return PlaylistKind.entries.filter { it != from }.associateWith { kind ->
            when (kind) {
                PlaylistKind.Spotify -> isSpotifySignedIn()
                PlaylistKind.YouTubeMusic -> isYouTubeSignedIn()
                PlaylistKind.MultiService -> true
            }
        }
    }

    fun startConversion(source: Music, target: PlaylistKind) {
        val current = mutableConversion.value
        if (current != null && current.source.id == source.id && current.target == target && current.state.value.created == null) return
        current?.cancel()
        val conversion = PlaylistConversion(
            scope = scope,
            source = source,
            target = target,
            loadTracks = { resolveTracks(source) },
            search = conversionSearch(target),
            // A device file can stay in a Spotify playlist as Spotify's own local file reference.
            fallback = { track -> track.takeIf { target == PlaylistKind.Spotify && it.id.startsWith(LOCAL_TRACK_PREFIX) } },
            parallelism = if (target == PlaylistKind.Spotify) 2 else 4,
            cooldownMs = { if (target == PlaylistKind.Spotify) 0L else youtubeCooldownMs() },
        )
        mutableConversion.value = conversion
        conversion.start()
    }

    fun endConversion() {
        mutableConversion.value?.cancel()
        mutableConversion.value = null
    }

    private fun conversionSearch(target: PlaylistKind) = MatchSearch { track ->
        val text = ConversionMatching.searchText(track)
        when (target) {
            PlaylistKind.Spotify -> {
                if (!isSpotifySignedIn()) throw SpotifyFailure("Sign in to Spotify first.")
                searchSpotifyTracks(text)
            }
            PlaylistKind.YouTubeMusic -> withContext(ioDispatcher) {
                // Songs first; videos only when no song is close, as for playback without a Spotify account.
                val songs = searchYouTubeSongs(text)
                val best = ConversionMatching.rank(track, songs).firstOrNull()?.second ?: 0.0
                if (best >= ConversionMatching.CONFIDENT) songs
                else songs + runCatching { searchYouTubeVideos(text) }.getOrDefault(emptyList())
            }
            PlaylistKind.MultiService -> emptyList()
        }
    }

    /** Creates the converted playlist in its destination. */
    suspend fun createConverted(target: PlaylistKind, name: String, tracks: List<Music>): Music = when (target) {
        PlaylistKind.MultiService -> createLocalPlaylist(name, tracks, null).asMusic().also(registerUi)
        PlaylistKind.YouTubeMusic -> createYouTubePlaylist(name, tracks, false)
        PlaylistKind.Spotify -> {
            // One creation request stays small; the rest is added in batches.
            val created = createSpotifyPlaylist(name, tracks.take(100), false)
            if (tracks.size > 100) addSpotifyPlaylistTracks(created, tracks.drop(100))
            created
        }
    }

    /** The playlist as CSV, with every track's source and reference. */
    suspend fun exportCsv(item: Music): String {
        val tracks = resolveTracks(item)
        return PlaylistCsv.export(item.title, tracks)
    }

    suspend fun importCsv(text: String, fileName: String): Music {
        val imported = withContext(defaultDispatcher) { PlaylistCsv.import(text, fileName.substringBeforeLast('.')) }
        if (imported.tracks.isEmpty()) throw IllegalArgumentException(noTracksMessage())
        return createImported(imported.name, completeSpotifyTracks(imported.tracks))
    }

    /** A YouTube, YouTube Music or Spotify playlist link, copied as a multi-service playlist. */
    suspend fun importLink(link: String): Music {
        youTubePlaylistId(link)?.let { id ->
            val playlist = withContext(ioDispatcher) { readYouTubePlaylist(id) }
            return createImported(playlist.title, playlist.tracks, playlist.imageUrl)
        }
        val spotifyId = spotifyPlaylistId(link)
            ?: throw IllegalArgumentException(unknownLinkMessage())
        val item = Music("spotify:playlist:$spotifyId", "", "", MusicKind.Playlist)
        val detail = readFullSpotifyDetail(item)
        if (detail != null) {
            val tracks = completeSpotifyTracks(detail.tracks)
            val created = createImported(detail.item.title.ifBlank { "Spotify" }, tracks, detail.item.imageUrl)
            if (tracks.any { it.id.startsWith("spotify:track:") && it.imageUrl == null }) {
                enrichImportedPlaylistThumbnails(created.id, tracks)
            }
            return created
        }
        val content = withContext(ioDispatcher) { readPublicSpotifyPlaylist(spotifyId) }
        if (content.tracks.isEmpty()) throw IllegalArgumentException(noTracksMessage())
        val created = createImported(content.name.ifBlank { "Spotify" }, content.tracks, content.imageUrl)
        if (content.tracks.any { it.id.startsWith("spotify:track:") && it.imageUrl == null }) {
            enrichImportedPlaylistThumbnails(created.id, content.tracks)
        }
        return created
    }

    /** Resolves a Spotify share link before LYRA opens its detail page or starts its track. */
    suspend fun resolveSpotifySharedLink(link: String): Music? {
        val item = resolveDeepLink(link) ?: return null
        if (item.kind != MusicKind.Track) return item

        val hasCatalog = isCatalogAvailable()
        if (hasCatalog) {
            try { hydrateSpotifyTracks(listOf(item.id)).firstOrNull()?.let { return it } }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { }
        }
        val publicTrack = try {
            withContext(ioDispatcher) { readPublicSpotifyTrack(item.id.substringAfterLast(':')) }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { null }
        return publicTrack ?: item.takeIf { hasCatalog }
    }

    /** With an account, Spotify tracks read from a file get their covers and current metadata. */
    internal suspend fun completeSpotifyTracks(tracks: List<Music>): List<Music> {
        if (!isCatalogAvailable()) return tracks
        val ids = tracks.filter { it.id.startsWith("spotify:track:") && it.imageUrl == null }.map(Music::id)
        if (ids.isEmpty() || !isOnline()) return tracks
        val known = try { hydrateSpotifyTracks(ids).associateBy(Music::id) }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { emptyMap() }
        return tracks.map { known[it.id] ?: it }
    }

    private fun createImported(name: String, tracks: List<Music>, cover: String? = null): Music {
        val playlist = createLocalPlaylist(name.ifBlank { defaultImportName() }, withLocalFiles(tracks), cover)
        val music = playlist.asMusic()
        registerUi(music)
        showMessage(importDoneMessage(music.title, playlist.tracks.size))
        return music
    }

    internal fun enrichImportedPlaylistThumbnails(playlistId: String, tracks: List<Music>) {
        if (!isOnline() || !playlistEnrichmentInFlight.add(playlistId)) return
        scope.launch {
            try {
                val hydrated = completeSpotifyTracks(tracks)
                val missing = hydrated.filter { it.id.startsWith("spotify:track:") && it.imageUrl == null }
                val resolvedCovers: Map<String, String> = if (missing.isEmpty()) {
                    emptyMap()
                } else {
                    withContext(ioDispatcher) {
                        val gate = Semaphore(8)
                        coroutineScope {
                            val batchScope = this
                            missing.map { track ->
                                batchScope.async {
                                    gate.acquire()
                                    try {
                                        val cover = readPublicTrackThumbnail(track.id)
                                        if (cover != null) track.id to cover else null
                                    } finally {
                                        gate.release()
                                    }
                                }
                            }.let { jobs -> awaitAll(*jobs.toTypedArray()) }
                                .filterNotNull()
                                .toMap()
                        }
                    }
                }
                val finalTracks = hydrated.map { track ->
                    val resolved = resolvedCovers[track.id]
                    if (track.imageUrl == null && resolved != null) track.copy(imageUrl = resolved) else track
                }
                if (finalTracks != tracks) {
                    updateLocalPlaylistTracks(playlistId, finalTracks)
                    val updated = getLocalPlaylist(playlistId)
                    if (updated != null) {
                        val updatedMusic = updated.asMusic()
                        registerUi(updatedMusic)
                        updateLocalDetail(playlistId, CatalogDetail(updatedMusic, updated.tracks))
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
            } finally {
                playlistEnrichmentInFlight.remove(playlistId)
            }
        }
    }
}
