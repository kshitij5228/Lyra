package app.lyra.music

import android.os.SystemClock
import app.lyra.music.data.Music
import app.lyra.music.data.MusicKind
import app.lyra.music.data.addons.AddonConfig
import app.lyra.music.data.addons.AddonResolver
import app.lyra.music.data.addons.AddonTrack
import app.lyra.music.data.addons.AddonUris
import app.lyra.music.data.diagnostics.DiagnosticLog
import app.lyra.music.data.recommendations.SearchRanking
import app.lyra.music.data.recommendations.isPodcastSearchContainer
import app.lyra.music.data.spotify.CatalogPage
import app.lyra.music.data.spotify.SpotifyFailure
import app.lyra.music.data.youtube.YouTubeFailure
import app.lyra.music.data.youtube.YouTubeMusic
import app.lyra.music.data.youtube.YouTubePage
import app.lyra.music.data.youtube.YouTubePages
import app.lyra.music.utils.matchesWords
import com.google.protobuf.InvalidProtocolBufferException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicLong

/**
 * Coordinates multi-source search, debouncing, generation-based stale-result protection,
 * pagination, local/device fallback, add-on search, and single-source track picker lookups
 * on behalf of [LyraModel].
 *
 * Updates only search-owned fields of [Discovery] via [updateDiscovery], preserving concurrent
 * Spotify and Add-on availability updates without overwriting stale snapshots.
 */
internal class SearchCoordinator(
    private val scope: CoroutineScope,
    private val currentDiscovery: () -> Discovery,
    private val updateDiscovery: ((Discovery) -> Discovery) -> Unit,
    private val isOnline: () -> Boolean,
    private val isSpotifyAvailable: () -> Boolean,
    private val searchSpotify: suspend (query: String, pageToken: String?) -> CatalogPage?,
    private val searchYouTubeMixed: suspend (String) -> List<Music> = YouTubePages::searchAll,
    private val searchYouTubeSongsPage: suspend (String) -> YouTubePage = YouTubeMusic::searchSongsPage,
    private val searchYouTubeMore: suspend (String) -> YouTubePage = YouTubeMusic::searchMore,
    private val searchYouTubeTracks: suspend (String) -> List<Music> = { query -> YouTubeMusic.search(query).tracks },
    private val searchAddons: suspend (String) -> List<Pair<AddonConfig, AddonTrack>> = AddonResolver::search,
    private val localTracks: () -> List<Music>,
    private val offlineLibraryCandidates: () -> List<Music>,
    private val registerUi: (Music) -> Unit,
    private val youtubeSearchFailedMessage: () -> String,
    private val addonSearchEmptyMessage: () -> String,
    private val debounceMs: Long = DEFAULT_SEARCH_DEBOUNCE_MS,
    private val maxLocalResults: Int = DEFAULT_MAX_LOCAL_RESULTS,
    private val delayFn: suspend (Long) -> Unit = ::delay,
    private val nowMonoMs: () -> Long = { SystemClock.elapsedRealtime() },
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val defaultDispatcher: CoroutineDispatcher = Dispatchers.Default,
) {
    private var searchJob: Job? = null
    private var addonSearchJob: Job? = null
    private val searchGeneration = AtomicLong(0L)
    @Volatile private var nextSearchPage: String? = null
    @Volatile private var addonSearchQuery: String = ""
    @Volatile private var localMatches: List<Music> = emptyList()

    fun cancel() {
        searchGeneration.incrementAndGet()
        searchJob?.cancel()
        searchJob = null
        addonSearchJob?.cancel()
        addonSearchJob = null
    }

    fun search(query: String, debounce: Boolean = true) {
        val generation = searchGeneration.incrementAndGet()
        searchJob?.cancel()
        addonSearchJob?.cancel()
        val trimmed = query.trim()
        nextSearchPage = null
        if (trimmed.length < 2) {
            addonSearchQuery = ""
            localMatches = emptyList()
        }
        // What is on screen stays until the first source answers for the new text: no blank list while typing.
        updateDiscovery {
            it.copy(
                query = query,
                results = if (trimmed.length < 2) emptyList() else it.results,
                nextPage = null,
                youTubeNext = null,
                error = null,
                loading = trimmed.length >= 2,
            )
        }
        if (trimmed.length < 2) return
        val activeSource = currentDiscovery().activeSource
        if (activeSource == SearchSource.Local) {
            showDeviceResults(trimmed, generation)
            return
        }
        if (!isOnline()) {
            showLocalResults(trimmed, null, generation)
            return
        }
        if (activeSource == SearchSource.Addons) {
            loadAddonResults(trimmed, debounce, generation)
            return
        }
        loadResults(trimmed, debounce, generation)
    }

    /** Rows from every enabled add-on, played straight from the add-on that listed them. */
    private fun loadAddonResults(query: String, debounce: Boolean, generation: Long) {
        addonSearchQuery = query
        addonSearchJob = scope.launch {
            if (debounce) delayFn(debounceMs)
            if (searchGeneration.get() != generation) return@launch
            val rows = try {
                withContext(ioDispatcher) { searchAddons(query) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                DiagnosticLog.record(
                    "search",
                    "add-on lookup failed (${failure.javaClass.simpleName})",
                    DiagnosticLog.Level.WARNING,
                )
                emptyList()
            }
            if (searchGeneration.get() != generation) return@launch
            val results = rows.filterNot { (_, row) -> row.isDolbyAtmos }
                .map { (addon, row) -> addonMusic(addon.id, row) }
                .distinctBy(Music::id)
            results.forEach(registerUi)
            updateDiscovery { current ->
                if (searchGeneration.get() != generation) current
                else current.copy(
                    loading = false,
                    results = results,
                    error = if (results.isEmpty()) addonSearchEmptyMessage() else null,
                )
            }
        }.also { searchJob = it }
    }

    private fun addonMusic(addonId: String, row: AddonTrack) = Music(
        id = AddonUris.trackId(addonId, row.id),
        title = row.title,
        subtitle = row.artist,
        kind = MusicKind.Track,
        imageUrl = row.artwork,
        durationMs = row.durationMsResolved,
        album = row.album,
        quality = listOfNotNull(
            row.format.ifBlank { null }?.uppercase(),
            when {
                row.isHiRes -> "Hi-Res"
                row.isLossless -> "Lossless"
                else -> null
            },
        ).joinToString(" · "),
    )

    fun setSearchSource(source: SearchSource) {
        if (currentDiscovery().source == source) return
        updateDiscovery { it.copy(source = source) }
        search(currentDiscovery().query, debounce = false)
    }

    /** Device files whose title, artists or album hold every word of [query]. */
    private fun matchingDeviceFiles(query: String): List<Music> =
        localTracks().filter { matchesWords(query, it.title, it.subtitle, it.album) }.take(maxLocalResults)

    /**
     * First page: every source of the active choice at once. Each one is shown as soon as it answers,
     * merged with what is already there; a failing one leaves the others.
     */
    private fun loadResults(query: String, debounce: Boolean, generation: Long) {
        val choice = currentDiscovery().activeSource
        searchJob = scope.launch {
            if (debounce) delayFn(debounceMs)
            if (searchGeneration.get() != generation) return@launch
            val started = nowMonoMs()
            val withSpotify = (choice == SearchSource.All || choice == SearchSource.Spotify) && isSpotifyAvailable()
            val withYouTube = choice == SearchSource.All || choice == SearchSource.YouTubeMusic
            val stateLock = Any()
            var spotifyItems: List<Music>? = null
            var youTubeMixed: List<Music>? = null
            var youTubeSongs: List<Music>? = null
            val device = if (choice == SearchSource.All) {
                withContext(defaultDispatcher) { matchingDeviceFiles(query) }
            } else emptyList()
            localMatches = device
            val failures = ArrayList<Throwable>()
            var pending = (if (withSpotify) 1 else 0) + (if (withYouTube) 2 else 0)
            fun publishLocked() {
                if (searchGeneration.get() != generation) return
                val finished = pending == 0
                val youTube = (youTubeMixed.orEmpty() + youTubeSongs.orEmpty()).distinctBy(Music::id)
                val results = (if (choice == SearchSource.Spotify) spotifyItems.orEmpty()
                else SearchRanking.merge(
                    query,
                    listOfNotNull(
                        spotifyItems?.let { SearchRanking.Source(it, 1.0) },
                        SearchRanking.Source(youTube, if (withSpotify) 0.97 else 1.0),
                        SearchRanking.Source(device, 1.02, deduplicated = false),
                    ),
                )).filterNot { it.isPodcastSearchContainer() }
                val firstFailure = failures.firstOrNull()
                if (finished && results.isEmpty() && firstFailure != null) {
                    showLocalResults(query, readableSearchFailure(firstFailure), generation)
                    return
                }
                if (!finished && results.isEmpty()) return
                updateDiscovery { current ->
                    if (searchGeneration.get() != generation) current
                    else current.copy(loading = !finished, results = results, error = null)
                }
            }
            if (device.isNotEmpty()) synchronized(stateLock) { publishLocked() }
            if (pending == 0) {
                // Edge case: e.g. SearchSource.Spotify selected without Spotify available and empty device matches.
                synchronized(stateLock) { publishLocked() }
                return@launch
            }
            fun <T> source(read: suspend () -> T, keep: (T) -> Unit) = launch {
                val result = runCatchingCancellable { read() }
                val failure = result.exceptionOrNull()
                val status = failure?.let { "failed (${it.javaClass.simpleName})" } ?: "ok"
                runCatching {
                    android.util.Log.d("LyraSearch", "search source completed in ${nowMonoMs() - started}ms: $status")
                }
                if (searchGeneration.get() != generation) return@launch
                synchronized(stateLock) {
                    if (searchGeneration.get() != generation) return@launch
                    result.onSuccess(keep).onFailure { failures += it }
                    pending--
                    publishLocked()
                }
            }
            if (withSpotify) {
                source({ searchSpotify(query, null) }) { page ->
                    if (page != null) {
                        spotifyItems = page.items
                        nextSearchPage = page.nextToken
                        updateDiscovery { current ->
                            if (searchGeneration.get() != generation) current
                            else current.copy(nextPage = page.nextToken)
                        }
                    }
                }
            }
            if (withYouTube) {
                source({ withContext(ioDispatcher) { searchYouTubeMixed(query) } }) { youTubeMixed = it }
                source({ withContext(ioDispatcher) { searchYouTubeSongsPage(query) } }) { page ->
                    youTubeSongs = page.tracks
                    updateDiscovery { current ->
                        if (searchGeneration.get() != generation) current
                        else current.copy(youTubeNext = page.next)
                    }
                }
            }
        }
    }

    internal fun readableSearchFailure(failure: Throwable): String = when (failure) {
        is YouTubeFailure -> youtubeSearchFailedMessage()
        is SpotifyFailure -> failure.message.orEmpty()
        is InvalidProtocolBufferException -> "Unexpected Spotify response format."
        else -> "The search was interrupted."
    }

    /** Next pages are added after what is shown, without moving it. */
    fun searchNext() {
        val state = currentDiscovery()
        if (state.loading || !state.hasMore) return
        val query = state.query.trim()
        val spotifyToken = state.nextPage
        val youTubeToken = state.youTubeNext
        val generation = searchGeneration.incrementAndGet()
        nextSearchPage = spotifyToken
        searchJob?.cancel()
        addonSearchJob?.cancel()
        updateDiscovery { it.copy(loading = true, error = null) }
        searchJob = scope.launch {
            val spotify = async {
                spotifyToken?.let { token ->
                    if (!isSpotifyAvailable()) null else runCatchingCancellable { searchSpotify(query, token) }
                }
            }
            val youTube = async(ioDispatcher) {
                youTubeToken?.let { token -> runCatchingCancellable { searchYouTubeMore(token) } }
            }
            val spotifyPage = spotify.await()
            val youTubePage = youTube.await()
            if (searchGeneration.get() != generation) return@launch
            val added = SearchRanking.merge(
                query,
                listOfNotNull(
                    spotifyPage?.getOrNull()?.items?.let { SearchRanking.Source(it) },
                    youTubePage?.getOrNull()?.tracks?.let { SearchRanking.Source(it, 0.97) },
                ),
            ).filterNot { it.isPodcastSearchContainer() }
            val failed = listOfNotNull(spotifyPage?.exceptionOrNull(), youTubePage?.exceptionOrNull()).firstOrNull()
            val nextSpotifyToken = spotifyPage?.getOrNull()?.nextToken?.takeUnless { next -> next == spotifyToken }
            nextSearchPage = nextSpotifyToken
            updateDiscovery { current ->
                if (searchGeneration.get() != generation) current
                else current.copy(
                    loading = false,
                    results = (current.results + added).distinctBy(Music::id),
                    nextPage = nextSpotifyToken,
                    youTubeNext = youTubePage?.getOrNull()?.next?.takeUnless { next -> next == youTubeToken },
                    error = failed?.takeIf { _ -> added.isEmpty() }?.let(::readableSearchFailure),
                )
            }
        }
    }

    /** Without the service, search what the device holds: the library, its pins and listened tracks. */
    private fun showLocalResults(query: String, failure: String?, generation: Long) {
        searchJob = scope.launch {
            val found = withContext(defaultDispatcher) {
                val wanted = query.lowercase()
                offlineLibraryCandidates()
                    .filter { it.title.lowercase().contains(wanted) || it.subtitle.lowercase().contains(wanted) }
                    .distinctBy(Music::id)
                    .take(maxLocalResults)
            }
            localMatches = found
            if (searchGeneration.get() != generation) return@launch
            updateDiscovery { current ->
                if (searchGeneration.get() != generation) current
                else current.copy(loading = false, results = found, nextPage = null, error = failure.takeIf { found.isEmpty() })
            }
        }
    }

    /** The explicit Device source must only return files indexed on this device. */
    private fun showDeviceResults(query: String, generation: Long) {
        searchJob = scope.launch {
            val found = withContext(defaultDispatcher) { matchingDeviceFiles(query) }
            localMatches = found
            if (searchGeneration.get() != generation) return@launch
            updateDiscovery { current ->
                if (searchGeneration.get() != generation) current
                else current.copy(loading = false, results = found, nextPage = null, youTubeNext = null, error = null)
            }
        }
    }

    /** Tracks to add to a playlist, from one source; nothing is kept in the search history. */
    suspend fun searchTracks(query: String, source: String): List<Music> {
        val text = query.trim()
        if (text.length < 2) return emptyList()
        return when (source) {
            LyraModel.TRACKS_SPOTIFY -> {
                if (!isSpotifyAvailable()) return emptyList()
                searchSpotify(text, null)?.items.orEmpty().filter { it.kind == MusicKind.Track }
            }
            LyraModel.TRACKS_YOUTUBE -> withContext(ioDispatcher) { searchYouTubeTracks(text) }
            else -> withContext(defaultDispatcher) {
                val wanted = text.lowercase()
                localTracks().filter {
                    it.title.lowercase().contains(wanted) ||
                        it.subtitle.lowercase().contains(wanted) ||
                        it.album.lowercase().contains(wanted)
                }
            }
        }
    }

    private inline fun <T> runCatchingCancellable(block: () -> T): Result<T> = try {
        Result.success(block())
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        Result.failure(failure)
    }

    companion object {
        private const val DEFAULT_SEARCH_DEBOUNCE_MS = 250L
        private const val DEFAULT_MAX_LOCAL_RESULTS = 60
    }
}
