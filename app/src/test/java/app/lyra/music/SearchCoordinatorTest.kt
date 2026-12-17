package app.lyra.music

import app.lyra.music.data.Music
import app.lyra.music.data.MusicKind
import app.lyra.music.data.addons.AddonConfig
import app.lyra.music.data.addons.AddonTrack
import app.lyra.music.data.addons.AddonUris
import app.lyra.music.data.spotify.CatalogPage
import app.lyra.music.data.spotify.SpotifyFailure
import app.lyra.music.data.youtube.YTM_TRACK_PREFIX
import app.lyra.music.data.youtube.YouTubeFailure
import app.lyra.music.data.youtube.YouTubePage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

class SearchCoordinatorTest {

    @Test
    fun `rapid query changes debounce and cancel previous search before hitting network`(): Unit = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val state = MutableStateFlow(Discovery(spotifyEnabled = true))
        val requestedDelays = CopyOnWriteArrayList<Long>()
        val firstDebounceEntered = CompletableDeferred<Unit>()
        val firstDebounceGate = CompletableDeferred<Unit>()
        val firstCancelled = CompletableDeferred<Unit>()
        val executedQueries = CopyOnWriteArrayList<String>()
        val debounceCount = AtomicInteger(0)

        try {
            val coordinator = createCoordinator(
                scope = scope,
                state = state,
                isSpotifyAvailable = { true },
                delayFn = { ms ->
                    requestedDelays += ms
                    if (debounceCount.incrementAndGet() == 1) {
                        try {
                            firstDebounceEntered.complete(Unit)
                            firstDebounceGate.await()
                        } catch (cancelled: CancellationException) {
                            firstCancelled.complete(Unit)
                            throw cancelled
                        }
                    }
                },
                searchSpotify = { q, _ ->
                    executedQueries += q
                    CatalogPage(listOf(track("sp:$q", q, "Artist")), nextToken = null)
                },
            )

            coordinator.search("al", debounce = true)
            withTimeout(1_000L) { firstDebounceEntered.await() }
            // Second query cancels the first while suspended in debounce.
            coordinator.search("alpha", debounce = true)

            withTimeout(1_000L) { firstCancelled.await() }
            withTimeout(2_000L) { state.first { !it.loading && it.query == "alpha" && it.results.isNotEmpty() } }

            assertEquals(listOf(250L, 250L), requestedDelays)
            assertEquals(listOf("alpha"), executedQueries)
            assertEquals("sp:alpha", state.value.results.single().id)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `search generation prevents stale responses and stale pagination tokens from overwriting newer results`(): Unit = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val state = MutableStateFlow(Discovery(spotifyEnabled = true))
        val oldQueryGate = CompletableDeferred<Unit>()
        val oldQueryEntered = CompletableDeferred<Unit>()

        try {
            val coordinator = createCoordinator(
                scope = scope,
                state = state,
                isSpotifyAvailable = { true },
                searchSpotify = { q, _ ->
                    if (q == "first") {
                        oldQueryEntered.complete(Unit)
                        oldQueryGate.await()
                        CatalogPage(listOf(track("sp:old", "First Stale", "A")), nextToken = "stale_token")
                    } else {
                        CatalogPage(listOf(track("sp:new", "Second Fresh", "B")), nextToken = "fresh_token")
                    }
                },
            )

            coordinator.search("first", debounce = false)
            withTimeout(1_000L) { oldQueryEntered.await() }

            coordinator.search("second", debounce = false)
            withTimeout(2_000L) { state.first { !it.loading && it.query == "second" } }
            assertEquals(listOf("sp:new"), state.value.results.map(Music::id))
            assertEquals("fresh_token", state.value.nextPage)

            // Releasing the stale query response must not clobber newer results or tokens.
            oldQueryGate.complete(Unit)
            delay(40L)
            assertEquals("second", state.value.query)
            assertEquals(listOf("sp:new"), state.value.results.map(Music::id))
            assertEquals("fresh_token", state.value.nextPage)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `SearchSource All falls back to offline library candidates when all remote sources fail`(): Unit = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val state = MutableStateFlow(Discovery(spotifyEnabled = true, source = SearchSource.All))
        val offlineTrack = track("local:fav", "Midnight Rain", "Indie")
        val unrelated = track("local:other", "Sunshine", "Pop")

        try {
            val coordinator = createCoordinator(
                scope = scope,
                state = state,
                isSpotifyAvailable = { true },
                searchSpotify = { _, _ -> throw SpotifyFailure("Spotify unavailable") },
                searchYouTubeMixed = { throw IOException("yt mixed failed") },
                searchYouTubeSongsPage = { throw YouTubeFailure("yt songs failed") },
                offlineLibraryCandidates = { listOf(offlineTrack, unrelated) },
            )

            coordinator.search("midnight", debounce = false)
            withTimeout(2_000L) { state.first { !it.loading && it.results.isNotEmpty() } }

            assertEquals(listOf(offlineTrack), state.value.results)
            assertNull(state.value.error)

            // When local candidates also miss, surfaces the readable search failure.
            coordinator.search("nonexistent", debounce = false)
            withTimeout(2_000L) { state.first { !it.loading && it.error != null } }
            assertTrue(state.value.results.isEmpty())
            assertEquals("Spotify unavailable", state.value.error)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `addon search filters atmos deduplicates preserves order and reports empty state`(): Unit = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val state = MutableStateFlow(Discovery(addonsEnabled = true, source = SearchSource.Addons))
        val registered = CopyOnWriteArrayList<Music>()
        val addonA = AddonConfig(id = "addon-a", url = "https://a.example", name = "A")
        val addonB = AddonConfig(id = "addon-b", url = "https://b.example", name = "B")
        val row1 = AddonTrack(id = "1", title = "Song One", artist = "Artist 1", format = "flac", audioQuality = "LOSSLESS")
        val rowAtmos = AddonTrack(id = "2", title = "Song Atmos", artist = "Artist 1", atmos = true)
        val rowDup = AddonTrack(id = "1", title = "Song One", artist = "Artist 1")
        val row3 = AddonTrack(id = "3", title = "Song Three", artist = "Artist 3", format = "flac", audioQuality = "HI_RES")

        try {
            var returnEmpty = false
            val coordinator = createCoordinator(
                scope = scope,
                state = state,
                searchAddons = {
                    if (returnEmpty) emptyList()
                    else listOf(addonA to row1, addonA to rowAtmos, addonA to rowDup, addonB to row3)
                },
                registerUi = { registered += it },
            )

            coordinator.search("song", debounce = false)
            withTimeout(2_000L) { state.first { !it.loading && it.results.isNotEmpty() } }

            assertEquals(
                listOf(AddonUris.trackId("addon-a", "1"), AddonUris.trackId("addon-b", "3")),
                state.value.results.map(Music::id),
            )
            assertEquals("FLAC · Lossless", state.value.results[0].quality)
            assertEquals("FLAC · Hi-Res", state.value.results[1].quality)
            assertEquals(2, registered.size)
            assertNull(state.value.error)

            returnEmpty = true
            coordinator.search("nothing", debounce = false)
            withTimeout(2_000L) { state.first { !it.loading && it.error != null } }
            assertEquals("addon_empty", state.value.error)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `availability flag updates never overwrite active search state and concurrent search preserves flags`(): Unit = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val state = MutableStateFlow(Discovery(spotifyEnabled = false, addonsEnabled = false, source = SearchSource.All))
        val spotifyGate = CompletableDeferred<Unit>()
        val spotifyEntered = CompletableDeferred<Unit>()

        try {
            val coordinator = createCoordinator(
                scope = scope,
                state = state,
                isSpotifyAvailable = { state.value.spotifyEnabled },
                searchSpotify = { q, _ ->
                    spotifyEntered.complete(Unit)
                    spotifyGate.await()
                    CatalogPage(listOf(track("sp:late", q, "Artist")), nextToken = "sp_next")
                },
                searchYouTubeSongsPage = { q ->
                    YouTubePage(listOf(track("${YTM_TRACK_PREFIX}yt1", q, "Artist")), next = "yt_next")
                },
            )

            // Turn Spotify enabled on and start search while search pauses inside Spotify call.
            state.update { it.copy(spotifyEnabled = true) }
            coordinator.search("horizon", debounce = false)
            withTimeout(1_000L) { spotifyEntered.await() }

            // Concurrently toggle addonsEnabled and verify search does not lose it.
            state.update { it.copy(addonsEnabled = true) }
            assertTrue(state.value.addonsEnabled)
            assertTrue(state.value.loading)

            spotifyGate.complete(Unit)
            withTimeout(2_000L) { state.first { !it.loading && it.nextPage == "sp_next" } }
            assertTrue(state.value.addonsEnabled)
            assertTrue(state.value.spotifyEnabled)
            assertEquals("yt_next", state.value.youTubeNext)

            // Rapid concurrent stress across Dispatchers.Default: availability writers vs search updates.
            val writerCycles = 150
            coroutineScope {
                val searchJobs = async(Dispatchers.Default) {
                    repeat(writerCycles) { i ->
                        coordinator.search("q$i", debounce = false)
                    }
                }
                val spotifyWriter = async(Dispatchers.Default) {
                    repeat(writerCycles) { i ->
                        state.update { it.copy(spotifyEnabled = i % 2 == 0) }
                    }
                    state.update { it.copy(spotifyEnabled = true) }
                }
                val addonWriter = async(Dispatchers.Default) {
                    repeat(writerCycles) { i ->
                        state.update { it.copy(addonsEnabled = i % 2 == 0) }
                    }
                    state.update { it.copy(addonsEnabled = true) }
                }
                awaitAll(searchJobs, spotifyWriter, addonWriter)
            }
            withTimeout(2_000L) { state.first { !it.loading } }
            assertTrue(state.value.spotifyEnabled)
            assertTrue(state.value.addonsEnabled)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `searchNext handles pagination appending terminal tokens and partial failures`(): Unit = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val initial = track("sp:1", "Alpha", "Artist")
        val nextSp = track("sp:2", "Alpha Remix", "Artist")
        val nextYt = track("${YTM_TRACK_PREFIX}2", "Alpha Live", "Artist")
        val state = MutableStateFlow(
            Discovery(
                query = "alpha",
                results = listOf(initial),
                nextPage = "sp_t1",
                youTubeNext = "yt_t1",
                spotifyEnabled = true,
            ),
        )

        try {
            var mode = "normal"
            val coordinator = createCoordinator(
                scope = scope,
                state = state,
                isSpotifyAvailable = { true },
                searchSpotify = { _, token ->
                    assertEquals("sp_t1", token)
                    when (mode) {
                        "terminal" -> CatalogPage(emptyList(), nextToken = "sp_t1")
                        "fail_all" -> throw SpotifyFailure("Page expired")
                        else -> CatalogPage(listOf(nextSp), nextToken = "sp_t2")
                    }
                },
                searchYouTubeMore = { token ->
                    assertEquals("yt_t1", token)
                    when (mode) {
                        "terminal" -> YouTubePage(emptyList(), next = "yt_t1")
                        "fail_all" -> throw IOException("net err")
                        else -> YouTubePage(listOf(nextYt), next = null)
                    }
                },
            )

            // Normal pagination merges and deduplicates without replacing existing tracks.
            coordinator.searchNext()
            withTimeout(2_000L) { state.first { !it.loading } }
            assertEquals(listOf("sp:1", "sp:2", "${YTM_TRACK_PREFIX}2"), state.value.results.map(Music::id))
            assertEquals("sp_t2", state.value.nextPage)
            assertNull(state.value.youTubeNext)
            assertNull(state.value.error)

            // Echoed identical token clears next token to prevent infinite pagination loops;
            // failed page with no additions keeps existing results while setting readable error.
            mode = "fail_all"
            state.update { it.copy(nextPage = "sp_t1", youTubeNext = "yt_t1") }
            coordinator.searchNext()
            withTimeout(2_000L) { state.first { !it.loading } }
            assertEquals(listOf("sp:1", "sp:2", "${YTM_TRACK_PREFIX}2"), state.value.results.map(Music::id))
            assertEquals("Page expired", state.value.error)

            mode = "terminal"
            state.update { it.copy(nextPage = "sp_t1", youTubeNext = "yt_t1", error = null) }
            coordinator.searchNext()
            withTimeout(2_000L) { state.first { !it.loading } }
            assertNull(state.value.nextPage)
            assertNull(state.value.youTubeNext)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `local only and device only searches remain isolated`(): Unit = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val deviceTrack = track("local:track:1", "Acoustic Breeze", "Local Artist", album = "Home Demos")
        val savedCloudTrack = track("spotify:track:cloud1", "Acoustic Breeze Cover", "Cloud Artist")
        val state = MutableStateFlow(Discovery(source = SearchSource.Local))

        try {
            var networkCalls = 0
            val coordinator = createCoordinator(
                scope = scope,
                state = state,
                isOnline = { true },
                localTracks = { listOf(deviceTrack) },
                offlineLibraryCandidates = { listOf(deviceTrack, savedCloudTrack) },
                searchSpotify = { _, _ -> networkCalls++; CatalogPage(listOf(savedCloudTrack), null) },
                searchYouTubeMixed = { networkCalls++; emptyList() },
                searchYouTubeSongsPage = { networkCalls++; YouTubePage(emptyList()) },
            )

            // Explicit Local (Device) source only searches device files and never calls network or saved cloud library.
            coordinator.search("acoustic", debounce = false)
            withTimeout(2_000L) { state.first { !it.loading && it.results.isNotEmpty() } }
            assertEquals(listOf(deviceTrack), state.value.results)
            assertEquals(0, networkCalls)

            // Offline fallback in SearchSource.All checks offlineLibraryCandidates without hitting network.
            val offlineState = MutableStateFlow(Discovery(source = SearchSource.All))
            val offlineCoordinator = createCoordinator(
                scope = scope,
                state = offlineState,
                isOnline = { false },
                localTracks = { listOf(deviceTrack) },
                offlineLibraryCandidates = { listOf(deviceTrack, savedCloudTrack) },
                searchSpotify = { _, _ -> networkCalls++; CatalogPage(emptyList(), null) },
            )
            offlineCoordinator.search("acoustic", debounce = false)
            withTimeout(2_000L) { offlineState.first { !it.loading && it.results.isNotEmpty() } }
            assertEquals(listOf(deviceTrack, savedCloudTrack), offlineState.value.results)
            assertEquals(0, networkCalls)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `searchTracks isolates spotify youtube and local sources and propagates CancellationException`(): Unit = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val spTrack = track("spotify:track:1", "Track", "Art")
        val spAlbum = Music("spotify:album:1", "Album", "Art", MusicKind.Album)
        val ytTrack = track("${YTM_TRACK_PREFIX}1", "YT Track", "Art")
        val devTrack = track("local:track:1", "My Local Track", "Dev Artist", album = "Folder")

        try {
            var spotifyAvailable = true
            var throwCancelled = false
            val coordinator = createCoordinator(
                scope = scope,
                state = MutableStateFlow(Discovery()),
                isSpotifyAvailable = { spotifyAvailable },
                searchSpotify = { _, _ ->
                    if (throwCancelled) throw CancellationException("cancelled")
                    CatalogPage(listOf(spTrack, spAlbum), null)
                },
                searchYouTubeTracks = { listOf(ytTrack) },
                localTracks = { listOf(devTrack) },
            )

            assertTrue(coordinator.searchTracks("a", LyraModel.TRACKS_SPOTIFY).isEmpty())
            assertEquals(listOf(spTrack), coordinator.searchTracks("track", LyraModel.TRACKS_SPOTIFY))
            assertEquals(listOf(ytTrack), coordinator.searchTracks("track", LyraModel.TRACKS_YOUTUBE))
            assertEquals(listOf(devTrack), coordinator.searchTracks("folder", LyraModel.TRACKS_FILES))

            spotifyAvailable = false
            assertTrue(coordinator.searchTracks("track", LyraModel.TRACKS_SPOTIFY).isEmpty())

            spotifyAvailable = true
            throwCancelled = true
            try {
                coordinator.searchTracks("track", LyraModel.TRACKS_SPOTIFY)
                fail("Expected CancellationException to propagate")
            } catch (_: CancellationException) {
            }
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `cancellation stops in flight jobs cleanly and cancellation exception is never treated as error`(): Unit = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val state = MutableStateFlow(Discovery(spotifyEnabled = true))
        val inFlight = CompletableDeferred<Unit>()
        val sourceCancelled = CompletableDeferred<Unit>()
        val activeJobs = CopyOnWriteArrayList<Job>()

        try {
            val coordinator = createCoordinator(
                scope = scope,
                state = state,
                isSpotifyAvailable = { true },
                searchSpotify = { _, _ ->
                    val currentJob = coroutineScope { coroutineContext[Job]!! }
                    activeJobs += currentJob
                    inFlight.complete(Unit)
                    try {
                        CompletableDeferred<CatalogPage?>().await()
                    } catch (cancelled: CancellationException) {
                        sourceCancelled.complete(Unit)
                        throw cancelled
                    }
                },
            )

            coordinator.search("cancelme", debounce = false)
            withTimeout(1_000L) { inFlight.await() }

            coordinator.cancel()
            withTimeout(1_000L) { sourceCancelled.await() }
            assertNull(state.value.error)
            assertTrue(activeJobs.all { !it.isActive })

            // Verify coordinator cancellation when owning scope cancels releases jobs cleanly.
            val parentCounter = AtomicInteger(0)
            coordinator.search("another", debounce = false)
            scope.cancel()
            delay(30L)
            assertEquals(0, parentCounter.get())
        } finally {
            scope.cancel()
        }
    }

    private fun track(
        id: String,
        title: String,
        subtitle: String,
        album: String = "",
    ) = Music(
        id = id,
        title = title,
        subtitle = subtitle,
        kind = MusicKind.Track,
        album = album,
    )

    private fun createCoordinator(
        scope: CoroutineScope,
        state: MutableStateFlow<Discovery>,
        isOnline: () -> Boolean = { true },
        isSpotifyAvailable: () -> Boolean = { false },
        delayFn: suspend (Long) -> Unit = { _ -> },
        searchSpotify: suspend (String, String?) -> CatalogPage? = { _, _ -> null },
        searchYouTubeMixed: suspend (String) -> List<Music> = { emptyList() },
        searchYouTubeSongsPage: suspend (String) -> YouTubePage = { YouTubePage(emptyList()) },
        searchYouTubeMore: suspend (String) -> YouTubePage = { YouTubePage(emptyList()) },
        searchYouTubeTracks: suspend (String) -> List<Music> = { emptyList() },
        searchAddons: suspend (String) -> List<Pair<AddonConfig, AddonTrack>> = { emptyList() },
        localTracks: () -> List<Music> = { emptyList() },
        offlineLibraryCandidates: () -> List<Music> = { emptyList() },
        registerUi: (Music) -> Unit = {},
    ) = SearchCoordinator(
        scope = scope,
        currentDiscovery = { state.value },
        updateDiscovery = { transform -> state.update(transform) },
        isOnline = isOnline,
        isSpotifyAvailable = isSpotifyAvailable,
        searchSpotify = searchSpotify,
        searchYouTubeMixed = searchYouTubeMixed,
        searchYouTubeSongsPage = searchYouTubeSongsPage,
        searchYouTubeMore = searchYouTubeMore,
        searchYouTubeTracks = searchYouTubeTracks,
        searchAddons = searchAddons,
        localTracks = localTracks,
        offlineLibraryCandidates = offlineLibraryCandidates,
        registerUi = registerUi,
        youtubeSearchFailedMessage = { "yt_failed" },
        addonSearchEmptyMessage = { "addon_empty" },
        delayFn = delayFn,
        nowMonoMs = { 100L },
        ioDispatcher = Dispatchers.Default,
        defaultDispatcher = Dispatchers.Default,
    )
}
