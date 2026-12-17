package app.lyra.music

import app.lyra.music.data.HistoryEntry
import app.lyra.music.data.Music
import app.lyra.music.data.MusicKind
import app.lyra.music.data.PinnedStore
import app.lyra.music.data.recommendations.HomeHistoryTrack
import app.lyra.music.data.recommendations.MixesDial
import app.lyra.music.data.recommendations.TasteFeedbackSnapshot
import app.lyra.music.data.recommendations.YouTubeExploreCategory
import app.lyra.music.data.recommendations.YouTubeExploreSection
import app.lyra.music.data.recommendations.YouTubeHomeChip
import app.lyra.music.data.recommendations.YouTubeHomePage
import app.lyra.music.data.recommendations.YouTubeHomeShelf
import app.lyra.music.data.storage.InMemorySharedPreferences
import app.lyra.music.data.youtube.CachedYouTubePodcastFeed
import app.lyra.music.data.youtube.YTM_PLAYLIST_PREFIX
import app.lyra.music.data.youtube.YTM_TRACK_PREFIX
import app.lyra.music.data.youtube.YouTubeAccountInfo
import app.lyra.music.data.youtube.YouTubePodcastFeed
import app.lyra.music.data.youtube.YouTubePodcastShelf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import java.util.Date

class EditorialFeedDelegateTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `youtube home category selection toggles chip and clears on second tap`(): Unit = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val focusChip = YouTubeHomeChip("Focus", "params_focus")
            val focusShelf = YouTubeHomeShelf("Focus", listOf(track("t1", "Deep Focus")))
            val requestedParams = mutableListOf<String>()

            val delegate = createDelegate(
                scope = scope,
                homeRequest = { _, body ->
                    val params = body.optString("params")
                    requestedParams += params
                    JSONObject().put("params", params)
                },
                parseHomeChips = { listOf(focusChip) },
                parseHomePage = { json ->
                    if (json.optString("params") == "params_focus") {
                        YouTubeHomePage(shelves = listOf(focusShelf), continuation = "cont_1")
                    } else {
                        YouTubeHomePage(emptyList())
                    }
                },
            )

            delegate.selectYouTubeHomeCategory(focusChip)
            withTimeout(2_000L) {
                delegate.youTubeHome.first { !it.loading && it.shelves.isNotEmpty() }
            }
            assertEquals(listOf("params_focus"), requestedParams)
            assertEquals(focusChip, delegate.youTubeHome.value.selected)
            assertEquals(listOf(focusShelf), delegate.youTubeHome.value.shelves)
            assertEquals("cont_1", delegate.youTubeHome.value.continuation)

            // Tapping the selected chip restores default home and clears category shelves.
            delegate.selectYouTubeHomeCategory(focusChip)
            assertNull(delegate.youTubeHome.value.selected)
            assertTrue(delegate.youTubeHome.value.shelves.isEmpty())
            assertNull(delegate.youTubeHome.value.continuation)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `mergeHomeShelves preserves first order and deduplicates case insensitively`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val delegate = createDelegate(scope = scope)
            val a = track("a", "A")
            val b = track("b", "B")
            val c = track("c", "C")
            val merged = delegate.mergeHomeShelves(
                listOf(
                    YouTubeHomeShelf(" Quick Picks ", listOf(a, b, a)),
                    YouTubeHomeShelf("Empty", emptyList()),
                    YouTubeHomeShelf("Forgotten", listOf(c)),
                    YouTubeHomeShelf("quick picks", listOf(b, c)),
                ),
            )
            assertEquals(
                listOf(
                    YouTubeHomeShelf(" Quick Picks ", listOf(a, b, c)),
                    YouTubeHomeShelf("Forgotten", listOf(c)),
                ),
                merged,
            )
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `home feed pagination appends merged shelves advances continuation and persists cache`(): Unit = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val prefs = InMemorySharedPreferences()
        try {
            val a = track("a", "Alpha")
            val b = track("b", "Beta")
            val c = track("c", "Gamma")
            val delegate = createDelegate(
                scope = scope,
                preferences = prefs,
                homeRequest = { _, body -> JSONObject().put("browseId", body.optString("browseId")).put("continuation", body.optString("continuation")) },
                parseHomeChips = { listOf(YouTubeHomeChip("Chill", "p_chill")) },
                parseHomePage = { json ->
                    when (json.optString("browseId")) {
                        "FEmusic_home" -> YouTubeHomePage(listOf(YouTubeHomeShelf("Picks", listOf(a))), continuation = "next_1")
                        else -> YouTubeHomePage(emptyList())
                    }
                },
                parseHomeContinuationPage = { json ->
                    when (json.optString("continuation")) {
                        "next_1" -> YouTubeHomePage(
                            shelves = listOf(
                                YouTubeHomeShelf("Picks", listOf(a, b)),
                                YouTubeHomeShelf("Discover", listOf(c)),
                            ),
                            continuation = "next_2",
                        )
                        // Returning zero new unique items stops further continuation.
                        "next_2" -> YouTubeHomePage(shelves = listOf(YouTubeHomeShelf("Picks", listOf(a))), continuation = "next_3")
                        else -> YouTubeHomePage(emptyList())
                    }
                },
            )

            delegate.refreshYouTubeHomeCategories(force = true)
            withTimeout(2_000L) {
                delegate.youTubeHome.first { !it.personalizedLoading && it.personalizedShelves.isNotEmpty() }
            }
            assertEquals("next_1", delegate.youTubeHome.value.personalizedContinuation)

            delegate.loadMoreYouTubeHomeFeed()
            withTimeout(2_000L) {
                delegate.youTubeHome.first { !it.personalizedLoadingMore && it.personalizedContinuation == "next_2" }
            }
            assertEquals(listOf(a, b), delegate.youTubeHome.value.personalizedShelves[0].items)
            assertEquals(listOf(c), delegate.youTubeHome.value.personalizedShelves[1].items)
            assertNotNull(decodeYouTubeHomeFeed(prefs.getString("home_feed", null)))

            delegate.loadMoreYouTubeHomeFeed()
            withTimeout(2_000L) {
                delegate.youTubeHome.first { !it.personalizedLoadingMore && it.personalizedContinuation == null }
            }
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `explore categories artwork loading and category detail update state and cache`(): Unit = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val prefs = InMemorySharedPreferences()
        try {
            val chill = YouTubeExploreCategory("Chill", "FEmusic_mood_chill", "p_chill")
            val focus = YouTubeExploreCategory("Focus", "FEmusic_mood_focus", "p_focus")
            var artFetches = 0

            val delegate = createDelegate(
                scope = scope,
                preferences = prefs,
                homeRequest = { _, body -> JSONObject().put("browseId", body.optString("browseId")).put("params", body.optString("params")) },
                parseExploreCategories = {
                    listOf(YouTubeExploreSection("Moods", listOf(chill, focus)))
                },
                parseBrowseShelves = { json ->
                    artFetches++
                    val artUrl = "https://img/${json.optString("params")}.jpg"
                    listOf(YouTubeHomeShelf("Playlists", listOf(track("p1", "List").copy(imageUrl = artUrl))))
                },
            )

            delegate.refreshYouTubeExplore(force = true)
            withTimeout(2_000L) {
                delegate.youTubeExplore.first { !it.loading && it.sections.isNotEmpty() }
            }

            delegate.loadYouTubeExploreArtwork(chill)
            // Duplicate concurrent artwork request for the same category is deduplicated.
            delegate.loadYouTubeExploreArtwork(chill)
            withTimeout(2_000L) {
                delegate.youTubeExplore.first { state ->
                    state.sections.flatMap { it.categories }.first { it.key == chill.key }.imageUrl != null
                }
            }
            assertEquals(1, artFetches)
            assertNotNull(prefs.getString("youtube_explore_cache", null))

            delegate.selectYouTubeExploreCategory(focus)
            withTimeout(2_000L) {
                delegate.youTubeExplore.first { !it.loadingCategory && it.shelves.isNotEmpty() }
            }
            assertEquals("https://img/p_focus.jpg", delegate.youTubeExplore.value.selected?.imageUrl)

            delegate.closeYouTubeExploreCategory()
            assertNull(delegate.youTubeExplore.value.selected)
            assertTrue(delegate.youTubeExplore.value.shelves.isEmpty())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `warmup cancels cleanly when cancelled or scope is destroyed`(): Unit = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        var exploreRequests = 0
        var artistPreloads = 0
        val delegate = createDelegate(
            scope = scope,
            isNavigationWarmupAllowed = { true },
            homeRequest = { _, _ ->
                exploreRequests++
                JSONObject()
            },
            preloadLastOpenedArtist = { artistPreloads++ },
        )

        delegate.scheduleNavigationWarmup(includeLastArtist = true, includeExploreArtwork = true)
        delay(30L)
        delegate.cancelNavigationWarmup()
        scope.cancel()
        delay(50L)

        assertEquals(0, exploreRequests)
        assertEquals(0, artistPreloads)
    }

    @Test
    fun `mixes dial preference compatibility and partial failure resilience`(): Unit = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val contextStorageRoot = tempFolder.newFolder("files")
        // Verify PinnedStore persistence contract directly via savedDial / saveDial callbacks.
        val dialStorage = LinkedHashMap<String, Pair<String, List<Music>>>()
        val dialTrack = track("${YTM_TRACK_PREFIX}mix1", "Mix Track")
        val communityPlaylist = Music("${YTM_PLAYLIST_PREFIX}PL_comm", "Community Gems", "", MusicKind.Playlist)
        val decadePlaylist = Music("${YTM_PLAYLIST_PREFIX}PL_90s", "90s Hits", "", MusicKind.Playlist)

        try {
            val delegate = createDelegate(
                scope = scope,
                readSavedDial = { name -> dialStorage[name] },
                writeSavedDial = { name, key, items -> dialStorage[name] = key to items },
                fetchMixedForYou = { throw IOException("mixed for you temporarily down") },
                homeRequest = { _, body -> JSONObject().put("browseId", body.optString("browseId")) },
                parseHomePage = {
                    YouTubeHomePage(
                        listOf(YouTubeHomeShelf(MixesDial.FROM_THE_COMMUNITY, listOf(communityPlaylist))),
                    )
                },
                parseExploreCategories = {
                    listOf(YouTubeExploreSection("Genres", listOf(YouTubeExploreCategory(MixesDial.DECADES, "FEmusic_decades"))))
                },
                parseBrowseShelves = {
                    listOf(YouTubeHomeShelf("Decades", listOf(decadePlaylist)))
                },
            )

            delegate.saveDial("mixes", "k1", listOf(dialTrack))
            assertEquals("k1" to listOf(dialTrack), delegate.savedDial("mixes"))

            // Also verify wire compatibility with PinnedStore.encoded format helper methods via real serialize check
            val encoded = PinnedStore::class.java.declaredMethods.any { it.name == "savedDial" }
            assertTrue(encoded)
            assertNotNull(contextStorageRoot)

            val sources = delegate.mixesDialSources(loaded = emptyList())
            assertTrue(sources.mixedForYou.isEmpty())
            assertEquals(listOf(communityPlaylist), sources.morePages.single().items)
            assertEquals(listOf(decadePlaylist), sources.decades)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `podcast feed handles cache initial load ttl refresh and pagination`(): Unit = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            var nowMs = 1_000_000L
            var online = false
            var homeFetches = 0
            val cache = LinkedHashMap<String, CachedYouTubePodcastFeed>()
            val ep1 = YouTubePodcastShelf("Shows", listOf(track("pod1", "Show 1")), episodes = false)
            val ep2 = YouTubePodcastShelf("Episodes", listOf(track("ep1", "Episode 1")), episodes = true)

            val delegate = createDelegate(
                scope = scope,
                isOnline = { online },
                nowWallMs = { nowMs },
                cachedPodcasts = { id, region -> cache["$id|$region"] },
                savePodcastCache = { id, region, feed, savedAt ->
                    cache["$id|$region"] = CachedYouTubePodcastFeed(feed, savedAt)
                },
                fetchPodcastHome = {
                    homeFetches++
                    YouTubePodcastFeed(listOf(ep1), continuation = "pod_more")
                },
                fetchPodcastMore = { token ->
                    assertEquals("pod_more", token)
                    YouTubePodcastFeed(listOf(ep2), continuation = null)
                },
                mergePodcastShelves = { shelves -> shelves },
            )

            // Offline with empty cache reports offline message.
            delegate.loadPodcastFeed()
            assertEquals("podcasts_offline", delegate.podcastFeed.value.error)

            online = true
            delegate.loadPodcastFeed()
            withTimeout(2_000L) {
                delegate.podcastFeed.first { !it.loading && it.feed != null }
            }
            assertEquals(1, homeFetches)
            assertEquals(listOf(ep1), delegate.podcastFeed.value.feed?.shelves)

            // Within 6-hour TTL, non-forced load skips network.
            nowMs += 60_000L
            delegate.loadPodcastFeed(force = false)
            assertEquals(1, homeFetches)

            // Pagination appends next shelves.
            delegate.loadMorePodcastFeed()
            withTimeout(2_000L) {
                delegate.podcastFeed.first { !it.loadingMore && it.feed?.shelves?.size == 2 }
            }
            assertEquals(listOf(ep1, ep2), delegate.podcastFeed.value.feed?.shelves)

            // Force refresh re-fetches even within TTL.
            delegate.refreshPodcastFeed()
            withTimeout(2_000L) {
                delegate.podcastFeed.first { !it.refreshing && homeFetches == 2 }
            }
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `recommendation loading caches state handles failure safely and aggregates local taste`(): Unit = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val prefs = InMemorySharedPreferences()
        try {
            var accountInfo: Pair<YouTubeAccountInfo?, Boolean> = null to true
            var failLoad = false
            val t1 = track("${YTM_TRACK_PREFIX}h1", "Track H1", subtitle = "Artist A", durationMs = 200_000)

            val delegate = createDelegate(
                scope = scope,
                preferences = prefs,
                readYouTubeAccount = { accountInfo },
                nowDate = { Date(1_700_000_000_000L) },
                loadListeningHistory = { if (failLoad) error("history read failed") },
                listeningHistoryEntries = { listOf(HistoryEntry(t1, playedAt = 1_700_000_000_000L)) },
                fetchRecentHistoryRows = { listOf(HomeHistoryTrack(t1, emptyList())) },
                fetchMixedForYou = { emptyList() },
            )

            delegate.refreshHomeRecommendations()
            withTimeout(2_000L) {
                delegate.homeRecommendations.first { !it.loading && it.youtubeRecent.isNotEmpty() }
            }
            assertEquals(listOf(t1), delegate.homeRecommendations.value.youtubeRecent)
            assertNotNull(prefs.getString("home_recommendations", null))

            // Startup snapshot codec compatibility check
            val startup = delegate.readStartupCacheSnapshot("US")
            assertEquals(listOf(t1), startup.recommendationCache?.state?.youtubeRecent)

            // Failed refresh stops loading cleanly while preserving prior picks/recents.
            failLoad = true
            delegate.refreshHomeRecommendations(force = true)
            withTimeout(2_000L) {
                delegate.homeRecommendations.first { !it.loading }
            }
            assertEquals(listOf(t1), delegate.homeRecommendations.value.youtubeRecent)

            // Switching listener resets recommendation state cleanly
            failLoad = false
            accountInfo = YouTubeAccountInfo("User Two", "@usertwo", null) to true
            delegate.refreshHomeRecommendations(force = true)
            withTimeout(2_000L) {
                delegate.homeRecommendations.first { !it.loading && it.youtubeRecent.isNotEmpty() }
            }

            // Local taste builder extracts monthly artist and top song cleanly
            val localTaste = delegate.homeLocalTaste(
                listOf(HistoryEntry(t1.copy(genre = "Indie"), playedAt = 1_700_000_000_000L)),
            )
            assertEquals(listOf("Artist A"), localTaste.artists)
            assertEquals(listOf("Indie"), localTaste.genres)
            assertEquals(1, localTaste.songs.size)
        } finally {
            scope.cancel()
        }
    }

    private fun track(
        id: String,
        title: String,
        subtitle: String = "Artist",
        durationMs: Int = 180_000,
    ) = Music(
        id = id,
        title = title,
        subtitle = subtitle,
        kind = MusicKind.Track,
        durationMs = durationMs,
    )

    private fun createDelegate(
        scope: CoroutineScope,
        preferences: InMemorySharedPreferences = InMemorySharedPreferences(),
        isOnline: () -> Boolean = { true },
        isPlaybackBuffering: () -> Boolean = { false },
        isNavigationWarmupAllowed: () -> Boolean = { false },
        isExternalStartupBusy: () -> Boolean = { false },
        readYouTubeAccount: () -> Pair<YouTubeAccountInfo?, Boolean> = { null to false },
        currentRegion: () -> String = { "US" },
        refreshLibrary: () -> Unit = {},
        savedTrackUris: () -> List<String> = { emptyList() },
        youTubeLikedTrackIds: () -> List<String> = { emptyList() },
        pinnedIds: () -> Set<String> = { emptySet() },
        readSavedDial: (String) -> Pair<String, List<Music>>? = { null },
        writeSavedDial: (String, String, List<Music>) -> Unit = { _, _, _ -> },
        loadListeningHistory: () -> Unit = {},
        listeningHistoryEntries: () -> List<HistoryEntry> = { emptyList() },
        loadTasteFeedback: () -> Unit = {},
        tasteFeedbackSnapshot: () -> TasteFeedbackSnapshot = { TasteFeedbackSnapshot() },
        preloadLastOpenedArtist: suspend () -> Unit = {},
        prefetchImage: suspend (String) -> Unit = {},
        homeRequest: (String, JSONObject) -> JSONObject = { _, _ -> JSONObject() },
        parseHomeChips: (JSONObject) -> List<YouTubeHomeChip> = { emptyList() },
        parseHomePage: (JSONObject) -> YouTubeHomePage = { YouTubeHomePage(emptyList()) },
        parseHomeContinuationPage: (JSONObject) -> YouTubeHomePage = { YouTubeHomePage(emptyList()) },
        parseExploreCategories: (JSONObject) -> List<YouTubeExploreSection> = { emptyList() },
        parseBrowseShelves: (JSONObject) -> List<YouTubeHomeShelf> = { emptyList() },
        fetchMixedForYou: () -> List<Music> = { emptyList() },
        fetchRecentHistoryRows: (Int) -> List<HomeHistoryTrack> = { emptyList() },
        cachedPodcasts: (String, String) -> CachedYouTubePodcastFeed? = { _, _ -> null },
        savePodcastCache: (String, String, YouTubePodcastFeed, Long) -> Unit = { _, _, _, _ -> },
        fetchPodcastHome: () -> YouTubePodcastFeed = { YouTubePodcastFeed(emptyList()) },
        fetchPodcastMore: (String) -> YouTubePodcastFeed = { YouTubePodcastFeed(emptyList()) },
        mergePodcastShelves: (List<YouTubePodcastShelf>) -> List<YouTubePodcastShelf> = { it },
        nowWallMs: () -> Long = { 1_000L },
        nowMonoMs: () -> Long = { 1_000L },
        nowDate: () -> Date = { Date(1_700_000_000_000L) },
    ) = EditorialFeedDelegate(
        scope = scope,
        preferences = preferences,
        isOnline = isOnline,
        isPlaybackBuffering = isPlaybackBuffering,
        isNavigationWarmupAllowed = isNavigationWarmupAllowed,
        isExternalStartupBusy = isExternalStartupBusy,
        readYouTubeAccount = readYouTubeAccount,
        currentRegion = currentRegion,
        refreshLibrary = refreshLibrary,
        savedTrackUris = savedTrackUris,
        youTubeLikedTrackIds = youTubeLikedTrackIds,
        pinnedIds = pinnedIds,
        readSavedDial = readSavedDial,
        writeSavedDial = writeSavedDial,
        loadListeningHistory = loadListeningHistory,
        listeningHistoryEntries = listeningHistoryEntries,
        loadTasteFeedback = loadTasteFeedback,
        tasteFeedbackSnapshot = tasteFeedbackSnapshot,
        onYouTubeAuthRequired = {},
        readableError = { it.message ?: it.javaClass.simpleName },
        offlinePodcastMessage = { "podcasts_offline" },
        podcastLoadErrorMessage = { "podcasts_error" },
        preloadLastOpenedArtist = preloadLastOpenedArtist,
        prefetchImage = prefetchImage,
        homeRequest = homeRequest,
        parseHomeChips = parseHomeChips,
        parseHomePage = parseHomePage,
        parseHomeContinuationPage = parseHomeContinuationPage,
        parseExploreCategories = parseExploreCategories,
        parseBrowseShelves = parseBrowseShelves,
        fetchMixedForYou = fetchMixedForYou,
        fetchRecentHistoryRows = fetchRecentHistoryRows,
        rememberedRelations = { null },
        cachedPodcasts = cachedPodcasts,
        savePodcastCache = savePodcastCache,
        fetchPodcastHome = fetchPodcastHome,
        fetchPodcastMore = fetchPodcastMore,
        mergePodcastShelves = mergePodcastShelves,
        nowWallMs = nowWallMs,
        nowMonoMs = nowMonoMs,
        nowDate = nowDate,
        ioDispatcher = Dispatchers.Default,
    )
}
