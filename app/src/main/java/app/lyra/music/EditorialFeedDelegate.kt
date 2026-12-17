package app.lyra.music

import android.content.SharedPreferences
import android.os.SystemClock
import androidx.core.content.edit
import app.lyra.music.data.HistoryEntry
import app.lyra.music.data.Music
import app.lyra.music.data.MusicKind
import app.lyra.music.data.YouTubeExploreCache
import app.lyra.music.data.YouTubeExploreCacheCodec
import app.lyra.music.data.diagnostics.DiagnosticLog
import app.lyra.music.data.recommendations.HomeHistoryTrack
import app.lyra.music.data.recommendations.HomeLocalTaste
import app.lyra.music.data.recommendations.HomeRecommendationCache
import app.lyra.music.data.recommendations.HomeRecommendationCacheCodec
import app.lyra.music.data.recommendations.HomeRecommendationEngine
import app.lyra.music.data.recommendations.HomeRecommendationState
import app.lyra.music.data.recommendations.MixesDial
import app.lyra.music.data.recommendations.TasteFeedbackSnapshot
import app.lyra.music.data.recommendations.YouTubeExploreCategory
import app.lyra.music.data.recommendations.YouTubeExploreSection
import app.lyra.music.data.recommendations.YouTubeExploreState
import app.lyra.music.data.recommendations.YouTubeHomeChip
import app.lyra.music.data.recommendations.YouTubeHomePage
import app.lyra.music.data.recommendations.YouTubeHomeShelf
import app.lyra.music.data.recommendations.YouTubeHomeState
import app.lyra.music.data.youtube.CachedYouTubePodcastFeed
import app.lyra.music.data.youtube.YouTubeAccountInfo
import app.lyra.music.data.youtube.YouTubeAuthRequired
import app.lyra.music.data.youtube.YouTubeLibrary
import app.lyra.music.data.youtube.YouTubeMusic
import app.lyra.music.data.youtube.YouTubePages
import app.lyra.music.data.youtube.YouTubePodcastFeed
import app.lyra.music.data.youtube.YouTubePodcastFeedState
import app.lyra.music.data.youtube.YouTubePodcastShelf
import app.lyra.music.data.youtube.YouTubePodcasts
import app.lyra.music.data.youtube.YouTubeRelations
import app.lyra.music.data.youtube.youTubeVideoId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

internal data class YouTubeHomeFeedCache(
    val listener: String,
    val shelves: List<YouTubeHomeShelf>,
    val continuation: String?,
)

internal data class HomeRecommendationRequest(
    val key: String,
    val listener: String,
    val hour: String,
    val online: Boolean,
    val youtubeAvailable: Boolean,
)

internal data class EditorialStartupCacheSnapshot(
    val listenerKey: String,
    val hourKey: String,
    val recommendationCache: HomeRecommendationCache?,
    val homeChips: List<YouTubeHomeChip>,
    val homeFeed: YouTubeHomeFeedCache?,
    val exploreRegion: String,
    val exploreCache: YouTubeExploreCache?,
    val podcastIdentity: String,
    val podcastCache: CachedYouTubePodcastFeed?,
)

/** What [LyraModel.mixesDialSources] read for one deal of the Mixes Dial. */
data class MixesDialSources(
    val mixedForYou: List<Music>,
    /** Home's further pages, read for the community's shelves; empty when the loaded ones had them. */
    val morePages: List<YouTubeHomeShelf>,
    val decades: List<Music>,
)

/** How many of the account's YouTube history songs Home keeps: the speed dial's size. */
internal const val HOME_YOUTUBE_RECENT = 36

internal fun decodeYouTubeHomeChips(raw: String?): List<YouTubeHomeChip> {
    if (raw.isNullOrBlank()) return emptyList()
    return runCatching {
        val chips = JSONArray(raw)
        (0 until chips.length()).mapNotNull { index ->
            val chip = chips.optJSONObject(index) ?: return@mapNotNull null
            val title = chip.optString("title")
            val params = chip.optString("params")
            if (title.isBlank() || params.isBlank()) null else YouTubeHomeChip(title, params)
        }
    }.getOrDefault(emptyList())
}

internal fun encodeYouTubeHomeChips(chips: List<YouTubeHomeChip>): String = JSONArray().apply {
    chips.forEach { put(JSONObject().put("title", it.title).put("params", it.params)) }
}.toString()

internal fun encodeYouTubeHomeFeed(cache: YouTubeHomeFeedCache): String = JSONObject()
    .put("version", 1)
    .put("listener", cache.listener)
    .put("continuation", cache.continuation)
    .put("shelves", JSONArray().apply {
        cache.shelves.take(40).forEach { shelf ->
            put(JSONObject()
                .put("title", shelf.title)
                .put("items", JSONArray().apply {
                    shelf.items.take(24).forEach { item ->
                        put(JSONObject()
                            .put("id", item.id)
                            .put("title", item.title)
                            .put("subtitle", item.subtitle)
                            .put("kind", item.kind.name)
                            .put("image", item.imageUrl)
                            .put("duration", item.durationMs)
                            .put("album", item.album)
                            .put("note", item.note))
                    }
                }))
        }
    }).toString()

internal fun decodeYouTubeHomeFeed(raw: String?): YouTubeHomeFeedCache? = runCatching {
    val json = JSONObject(raw ?: return null)
    if (json.optInt("version") != 1) return null
    val shelvesJson = json.optJSONArray("shelves") ?: return null
    val shelves = (0 until shelvesJson.length()).mapNotNull { index ->
        val shelf = shelvesJson.optJSONObject(index) ?: return@mapNotNull null
        val rows = shelf.optJSONArray("items") ?: return@mapNotNull null
        val items = (0 until rows.length()).mapNotNull { itemIndex ->
            val item = rows.optJSONObject(itemIndex) ?: return@mapNotNull null
            val kind = MusicKind.entries.firstOrNull { it.name == item.optString("kind") } ?: return@mapNotNull null
            Music(
                id = item.optString("id"), title = item.optString("title"), subtitle = item.optString("subtitle"),
                kind = kind, imageUrl = item.optString("image").takeIf(String::isNotBlank),
                durationMs = item.optInt("duration"), album = item.optString("album"), note = item.optString("note"),
            ).takeIf { it.id.isNotBlank() && it.title.isNotBlank() }
        }
        YouTubeHomeShelf(shelf.optString("title"), items).takeIf { it.title.isNotBlank() && items.isNotEmpty() }
    }
    YouTubeHomeFeedCache(
        listener = json.optString("listener"),
        shelves = shelves,
        continuation = json.optString("continuation").takeIf(String::isNotBlank),
    )
}.getOrNull()

/**
 * Coordinates Home recommendations, YouTube Home categories/shelves/pagination,
 * YouTube Explore categories/artwork/warmup, Mixes Dial sources/saved dials,
 * and Podcasts feed state/pagination on behalf of [LyraModel].
 *
 * Keeps playback/radio actions (`playHomeMood`, `playHomeRecommendation`) in [LyraModel].
 */
internal class EditorialFeedDelegate(
    private val scope: CoroutineScope,
    private val preferences: SharedPreferences,
    private val isOnline: () -> Boolean,
    private val isPlaybackBuffering: () -> Boolean,
    private val isNavigationWarmupAllowed: () -> Boolean,
    private val isExternalStartupBusy: () -> Boolean,
    private val readYouTubeAccount: () -> Pair<YouTubeAccountInfo?, Boolean>,
    private val currentRegion: () -> String = YouTubeMusic::contentRegion,
    private val refreshLibrary: () -> Unit,
    private val savedTrackUris: () -> List<String>,
    private val youTubeLikedTrackIds: () -> List<String>,
    private val pinnedIds: () -> Set<String>,
    private val readSavedDial: (String) -> Pair<String, List<Music>>?,
    private val writeSavedDial: (String, String, List<Music>) -> Unit,
    private val loadListeningHistory: () -> Unit,
    private val listeningHistoryEntries: () -> List<HistoryEntry>,
    private val loadTasteFeedback: () -> Unit,
    private val tasteFeedbackSnapshot: () -> TasteFeedbackSnapshot,
    private val onYouTubeAuthRequired: (YouTubeAuthRequired) -> Unit,
    private val readableError: (Exception) -> String,
    private val offlinePodcastMessage: () -> String,
    private val podcastLoadErrorMessage: () -> String,
    private val preloadLastOpenedArtist: suspend () -> Unit,
    private val prefetchImage: suspend (String) -> Unit,
    private val homeRequest: (endpoint: String, body: JSONObject) -> JSONObject = YouTubeLibrary::homeRequest,
    private val parseHomeChips: (JSONObject) -> List<YouTubeHomeChip> = YouTubePages::homeChips,
    private val parseHomePage: (JSONObject) -> YouTubeHomePage = YouTubePages::homePage,
    private val parseHomeContinuationPage: (JSONObject) -> YouTubeHomePage = YouTubePages::homeContinuationPage,
    private val parseExploreCategories: (JSONObject) -> List<YouTubeExploreSection> = YouTubePages::exploreCategories,
    private val parseBrowseShelves: (JSONObject) -> List<YouTubeHomeShelf> = YouTubePages::browseShelves,
    private val fetchMixedForYou: () -> List<Music> = YouTubeLibrary::mixedForYou,
    private val fetchRecentHistoryRows: (Int) -> List<HomeHistoryTrack> = { limit -> YouTubeLibrary.recentHistoryRows(limit) },
    private val rememberedRelations: (String) -> YouTubeRelations? = YouTubePages::rememberedRelations,
    private val cachedPodcasts: (listener: String, region: String) -> CachedYouTubePodcastFeed?,
    private val savePodcastCache: (listener: String, region: String, feed: YouTubePodcastFeed, savedAtMs: Long) -> Unit,
    private val fetchPodcastHome: () -> YouTubePodcastFeed = YouTubePodcasts::home,
    private val fetchPodcastMore: (String) -> YouTubePodcastFeed = YouTubePodcasts::more,
    private val mergePodcastShelves: (List<YouTubePodcastShelf>) -> List<YouTubePodcastShelf> = YouTubePodcasts::mergeShelves,
    private val nowWallMs: () -> Long = System::currentTimeMillis,
    private val nowMonoMs: () -> Long = { SystemClock.elapsedRealtime() },
    private val nowDate: () -> Date = ::Date,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val mutableHomeRecommendations = MutableStateFlow(HomeRecommendationState())
    val homeRecommendations: StateFlow<HomeRecommendationState> = mutableHomeRecommendations.asStateFlow()
    private var homeRecommendationKey: String? = null
    private var activeHomeRecommendationListener: String? = null
    private var homeRecommendationJob: Job? = null
    private var pendingHomeRecommendationRequest: HomeRecommendationRequest? = null

    private val mutableYouTubeHome = MutableStateFlow(YouTubeHomeState())
    val youTubeHome: StateFlow<YouTubeHomeState> = mutableYouTubeHome.asStateFlow()
    private var homeCategoriesJob: Job? = null
    private var homeCategoryJob: Job? = null
    private var homeCategoryMoreJob: Job? = null
    private var homeFeedMoreJob: Job? = null
    private var homeCategoryIdentity: String? = null

    private var exploreRegion = ""
    private var exploreLoadedAt = 0L
    private val mutableYouTubeExplore = MutableStateFlow(YouTubeExploreState())
    val youTubeExplore: StateFlow<YouTubeExploreState> = mutableYouTubeExplore.asStateFlow()
    private var exploreJob: Job? = null
    private var exploreCategoryJob: Job? = null
    private var navigationWarmupJob: Job? = null
    private var homeStartupSettled = false
    private val exploreArtworkSemaphore = Semaphore(1)
    private val exploreArtRequests = HashSet<String>()
    @Volatile private var decadesCategory: YouTubeExploreCategory? = null

    private var podcastFeedIdentity = ""
    private var podcastFeedRegion = ""
    private var podcastFeedLoadedAt = 0L
    private val mutablePodcastFeed = MutableStateFlow(YouTubePodcastFeedState())
    val podcastFeed: StateFlow<YouTubePodcastFeedState> = mutablePodcastFeed.asStateFlow()
    private var podcastFeedJob: Job? = null
    private var podcastMoreJob: Job? = null

    fun readStartupCacheSnapshot(region: String): EditorialStartupCacheSnapshot {
        val listener = recommendationListenerKey()
        val hour = recommendationHourKey()
        val podIdentity = podcastListenerKey()
        val recCache = HomeRecommendationCacheCodec.decode(
            preferences.getString(KEY_HOME_RECOMMENDATIONS, null),
        )?.takeIf { it.listener == listener }
        val feedCache = decodeYouTubeHomeFeed(preferences.getString(KEY_HOME_FEED, null))
            ?.takeIf { it.listener == listener }
        val exploreCache = YouTubeExploreCacheCodec.decode(
            preferences.getString(KEY_YOUTUBE_EXPLORE_CACHE, null),
        )?.takeIf { it.region == region }
        return EditorialStartupCacheSnapshot(
            listenerKey = listener,
            hourKey = hour,
            recommendationCache = recCache,
            homeChips = decodeYouTubeHomeChips(preferences.getString(KEY_HOME_CATEGORY_CHIPS, null)),
            homeFeed = feedCache,
            exploreRegion = region,
            exploreCache = exploreCache,
            podcastIdentity = podIdentity,
            podcastCache = cachedPodcasts(podIdentity, region),
        )
    }

    fun applyStartupCacheSnapshot(snapshot: EditorialStartupCacheSnapshot) {
        if (homeRecommendationJob == null && homeRecommendationKey == null && snapshot.recommendationCache != null) {
            mutableHomeRecommendations.value = snapshot.recommendationCache.state
            activeHomeRecommendationListener = snapshot.listenerKey
            if (snapshot.recommendationCache.hour == snapshot.hourKey) {
                homeRecommendationKey = "${snapshot.listenerKey}|${snapshot.hourKey}"
            }
        }
        if (homeCategoriesJob == null && homeFeedMoreJob == null &&
            mutableYouTubeHome.value.chips.isEmpty() && mutableYouTubeHome.value.personalizedShelves.isEmpty()
        ) {
            mutableYouTubeHome.value = YouTubeHomeState(
                chips = snapshot.homeChips,
                personalizedShelves = snapshot.homeFeed?.shelves.orEmpty(),
                personalizedContinuation = snapshot.homeFeed?.continuation,
            )
        }
        if (exploreJob == null && mutableYouTubeExplore.value.sections.isEmpty()) {
            exploreRegion = snapshot.exploreRegion
            exploreLoadedAt = snapshot.exploreCache?.savedAtMs ?: 0L
            snapshot.exploreCache?.let { cache ->
                mutableYouTubeExplore.value = YouTubeExploreState(sections = cache.sections)
            }
        }
        if (podcastFeedJob == null && mutablePodcastFeed.value.feed == null) {
            podcastFeedIdentity = snapshot.podcastIdentity
            podcastFeedRegion = snapshot.exploreRegion
            podcastFeedLoadedAt = snapshot.podcastCache?.savedAtMs ?: 0L
            snapshot.podcastCache?.let { cache ->
                mutablePodcastFeed.value = YouTubePodcastFeedState(feed = cache.feed)
            }
        }
    }

    /** Keep the Podcasts tab warm and show its last matching feed before a network refresh finishes. */
    fun loadPodcastFeed(force: Boolean = false) {
        val identity = podcastListenerKey()
        val region = currentRegion()
        if (identity != podcastFeedIdentity || region != podcastFeedRegion) {
            podcastFeedJob?.cancel()
            podcastMoreJob?.cancel()
            podcastFeedIdentity = identity
            podcastFeedRegion = region
            val cached = cachedPodcasts(identity, region)
            podcastFeedLoadedAt = cached?.savedAtMs ?: 0L
            mutablePodcastFeed.value = YouTubePodcastFeedState(feed = cached?.feed)
        }

        if (podcastFeedJob?.isActive == true) return
        val current = mutablePodcastFeed.value
        if (!force && current.feed != null && nowWallMs() - podcastFeedLoadedAt < PODCAST_FEED_TTL_MS) return
        if (!isOnline()) {
            if (current.feed == null) mutablePodcastFeed.update { it.copy(error = offlinePodcastMessage()) }
            return
        }

        mutablePodcastFeed.update {
            it.copy(loading = it.feed == null, refreshing = it.feed != null, error = null)
        }
        val requestIdentity = podcastFeedIdentity
        val requestRegion = podcastFeedRegion
        podcastFeedJob = scope.launch {
            try {
                val loaded = withContext(ioDispatcher) { fetchPodcastHome() }
                if (requestIdentity != podcastFeedIdentity || requestRegion != podcastFeedRegion) return@launch
                val now = nowWallMs()
                podcastFeedLoadedAt = now
                savePodcastCache(requestIdentity, requestRegion, loaded, now)
                mutablePodcastFeed.value = YouTubePodcastFeedState(feed = loaded)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (requestIdentity == podcastFeedIdentity && requestRegion == podcastFeedRegion) {
                    mutablePodcastFeed.update { it.copy(error = failure.message ?: podcastLoadErrorMessage()) }
                }
            } finally {
                if (requestIdentity == podcastFeedIdentity && requestRegion == podcastFeedRegion &&
                    currentCoroutineContext().isActive
                ) {
                    mutablePodcastFeed.update { it.copy(loading = false, refreshing = false) }
                }
            }
        }
    }

    fun refreshPodcastFeed() = loadPodcastFeed(force = true)

    fun loadMorePodcastFeed() {
        val current = mutablePodcastFeed.value
        val feed = current.feed ?: return
        val token = feed.continuation ?: return
        if (current.loadingMore || podcastMoreJob?.isActive == true) return
        val identity = podcastFeedIdentity
        val region = podcastFeedRegion
        mutablePodcastFeed.update { it.copy(loadingMore = true) }
        podcastMoreJob = scope.launch {
            try {
                val next = withContext(ioDispatcher) { fetchPodcastMore(token) }
                val latest = mutablePodcastFeed.value.feed
                if (identity != podcastFeedIdentity || region != podcastFeedRegion || latest?.continuation != token) return@launch
                val merged = YouTubePodcastFeed(
                    shelves = mergePodcastShelves(latest.shelves + next.shelves),
                    continuation = next.continuation,
                )
                mutablePodcastFeed.update { it.copy(feed = merged, error = null) }
                savePodcastCache(identity, region, merged, podcastFeedLoadedAt)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (identity == podcastFeedIdentity && region == podcastFeedRegion) {
                    mutablePodcastFeed.update { it.copy(error = failure.message ?: podcastLoadErrorMessage()) }
                }
            } finally {
                if (identity == podcastFeedIdentity && region == podcastFeedRegion &&
                    currentCoroutineContext().isActive
                ) mutablePodcastFeed.update { it.copy(loadingMore = false) }
            }
        }
    }

    internal fun podcastListenerKey(): String {
        val (info, signedIn) = readYouTubeAccount()
        return info?.let { account ->
            account.handle.ifBlank { account.name }
        }?.lowercase(Locale.ROOT) ?: if (signedIn) "signed-in" else "anonymous"
    }

    fun refreshHomeRecommendations(force: Boolean = false) {
        val onlineNow = isOnline()
        if (!onlineNow) return
        val listener = recommendationListenerKey()
        val hour = recommendationHourKey()
        val key = "$listener|$hour"
        if (!force && key == homeRecommendationKey) return
        if (activeHomeRecommendationListener != listener) {
            mutableHomeRecommendations.value = HomeRecommendationState()
            activeHomeRecommendationListener = listener
        }
        homeRecommendationKey = key
        val (_, youtubeSignedIn) = readYouTubeAccount()
        pendingHomeRecommendationRequest = HomeRecommendationRequest(
            key = key,
            listener = listener,
            hour = hour,
            online = onlineNow,
            youtubeAvailable = youtubeSignedIn,
        )
        if (homeRecommendationJob?.isActive == true) return
        homeRecommendationJob = scope.launch {
            try {
                while (true) {
                    val request = pendingHomeRecommendationRequest ?: break
                    pendingHomeRecommendationRequest = null
                    mutableHomeRecommendations.update { it.copy(loading = true) }
                    val result = try {
                        buildHomeRecommendations(request)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        null
                    }
                    if (request.key == homeRecommendationKey) {
                        if (result != null) {
                            val cache = HomeRecommendationCache(
                                request.listener,
                                request.hour,
                                result.copy(youtubeRecent = result.youtubeRecent.take(HOME_YOUTUBE_RECENT)),
                            )
                            preferences.edit { putString(KEY_HOME_RECOMMENDATIONS, HomeRecommendationCacheCodec.encode(cache)) }
                            mutableHomeRecommendations.value = result
                        } else {
                            homeRecommendationKey = null
                            mutableHomeRecommendations.update { it.copy(loading = false) }
                        }
                    }
                }
            } finally {
                homeRecommendationJob = null
                if (pendingHomeRecommendationRequest != null && isOnline()) {
                    refreshHomeRecommendations(force = true)
                }
            }
        }
    }

    /** Pull-to-refresh updates the library, recommendation dial, Home feed, and selected category. */
    fun refreshHome() {
        refreshLibrary()
        refreshHomeRecommendations(force = true)
        refreshYouTubeHomeCategories(force = true)
    }

    /** Reads the personalized Home page and category chips, then appends discovery shelves. */
    fun refreshYouTubeHomeCategories(force: Boolean = false) {
        if (!isOnline()) return
        val identity = prepareHomeCategoryIdentity()
        if (!force && (mutableYouTubeHome.value.chips.isNotEmpty() || mutableYouTubeHome.value.personalizedShelves.isNotEmpty() ||
                homeCategoriesJob?.isActive == true)
        ) return
        homeCategoriesJob?.cancel()
        mutableYouTubeHome.update {
            it.copy(loadingCategories = true, personalizedLoading = true, error = null, personalizedError = null)
        }
        homeCategoriesJob = scope.launch {
            try {
                val (response, supplements) = withContext(ioDispatcher) {
                    coroutineScope {
                        val home = async { homeRequest("browse", JSONObject().put("browseId", "FEmusic_home")) }
                        val extraPages = listOf("FEmusic_new_releases", "FEmusic_explore").map { browseId ->
                            async {
                                try {
                                    val page = homeRequest("browse", JSONObject().put("browseId", browseId))
                                    parseHomePage(page).shelves
                                } catch (cancelled: CancellationException) {
                                    throw cancelled
                                } catch (_: Exception) {
                                    emptyList()
                                }
                            }
                        }
                        home.await() to extraPages.map { it.await() }.flatten()
                    }
                }
                if (identity != recommendationListenerKey()) return@launch
                val fetchedChips = parseHomeChips(response)
                val basePage = parseHomePage(response)
                val chips = fetchedChips.ifEmpty { mutableYouTubeHome.value.chips }
                if (chips.isNotEmpty()) preferences.edit { putString(KEY_HOME_CATEGORY_CHIPS, encodeYouTubeHomeChips(chips)) }
                val before = mutableYouTubeHome.value
                val selected = before.selected?.let { old -> chips.firstOrNull { it.params == old.params } ?: old }
                val fullFeed = mergeHomeShelves(basePage.shelves + supplements)
                preferences.edit {
                    putString(KEY_HOME_FEED, encodeYouTubeHomeFeed(YouTubeHomeFeedCache(identity, fullFeed, basePage.continuation)))
                }
                mutableYouTubeHome.update {
                    it.copy(
                        chips = chips,
                        selected = selected,
                        personalizedShelves = fullFeed,
                        personalizedContinuation = basePage.continuation,
                        personalizedLoading = false,
                        personalizedLoadingMore = false,
                        personalizedError = null,
                        loadingCategories = false,
                        error = null,
                        personalizedLoadedAt = nowWallMs(),
                    )
                }
                if (selected != null) loadYouTubeHomeCategory(selected, identity, keepExisting = true)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (identity == recommendationListenerKey()) {
                    mutableYouTubeHome.update {
                        it.copy(
                            loadingCategories = false,
                            personalizedLoading = false,
                            error = readableError(failure),
                            personalizedError = readableError(failure),
                        )
                    }
                }
            }
        }
    }

    /** Selects a Home category; tapping the active chip restores the ordinary Home page. */
    fun selectYouTubeHomeCategory(chip: YouTubeHomeChip) {
        val current = mutableYouTubeHome.value
        if (current.selected?.params == chip.params) {
            homeCategoryJob?.cancel()
            homeCategoryMoreJob?.cancel()
            mutableYouTubeHome.update {
                it.copy(
                    selected = null,
                    shelves = emptyList(),
                    continuation = null,
                    loading = false,
                    loadingMore = false,
                    error = null,
                )
            }
            return
        }
        val identity = prepareHomeCategoryIdentity()
        val selected = current.chips.firstOrNull { it.params == chip.params } ?: chip
        mutableYouTubeHome.update {
            it.copy(
                selected = selected,
                shelves = emptyList(),
                continuation = null,
                loading = true,
                loadingMore = false,
                error = null,
            )
        }
        loadYouTubeHomeCategory(selected, identity, keepExisting = false)
    }

    /** Reloads the selected category after a pull, retaining its current rows until the new page arrives. */
    private fun loadYouTubeHomeCategory(chip: YouTubeHomeChip, identity: String, keepExisting: Boolean) {
        homeCategoryJob?.cancel()
        homeCategoryMoreJob?.cancel()
        mutableYouTubeHome.update {
            it.copy(
                selected = chip,
                loading = true,
                loadingMore = false,
                error = null,
                shelves = if (keepExisting) it.shelves else emptyList(),
                continuation = if (keepExisting) it.continuation else null,
            )
        }
        homeCategoryJob = scope.launch {
            try {
                val page = withContext(ioDispatcher) {
                    val response = homeRequest(
                        "browse",
                        JSONObject().put("browseId", "FEmusic_home").put("params", chip.params),
                    )
                    parseHomePage(response)
                }
                if (identity != recommendationListenerKey() || mutableYouTubeHome.value.selected?.params != chip.params) return@launch
                mutableYouTubeHome.update {
                    it.copy(
                        shelves = mergeHomeShelves(page.shelves),
                        continuation = page.continuation,
                        loading = false,
                        error = null,
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (identity == recommendationListenerKey() && mutableYouTubeHome.value.selected?.params == chip.params) {
                    mutableYouTubeHome.update { it.copy(loading = false, error = readableError(failure)) }
                }
            }
        }
    }

    /**
     * What the Mixes Dial deals from besides Home's loaded shelves, read afresh for each deal:
     * YouTube Music's "Mixed for you" page; Home's further pages when
     * the loaded ones lack "From the community", up to [MixesDial.COMMUNITY_PAGES] of them; and
     * the playlists of Explore's "Decades" category. A source that fails is left empty.
     */
    suspend fun mixesDialSources(loaded: List<YouTubeHomeShelf>): MixesDialSources =
        withContext(ioDispatcher) {
            coroutineScope {
                val mixed = async { mixesDialRead { fetchMixedForYou() } }
                val more = async {
                    if (MixesDial.shelfPlaylists(loaded, MixesDial.FROM_THE_COMMUNITY).isNotEmpty()) {
                        emptyList()
                    } else mixesDialRead { communityPages() }
                }
                val decades = async { mixesDialRead { decadesPlaylists() } }
                MixesDialSources(mixed.await(), more.await(), decades.await())
            }
        }

    fun savedDial(name: String): Pair<String, List<Music>>? = readSavedDial(name)

    fun saveDial(name: String, key: String, items: List<Music>) = writeSavedDial(name, key, items)

    private suspend fun <T> mixesDialRead(read: suspend () -> List<T>): List<T> = try {
        read().also { runCatching { android.util.Log.d("MixesDial", "mix section loaded") } }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        DiagnosticLog.record(
            "mixes",
            "mix section unavailable (${failure.javaClass.simpleName})",
            DiagnosticLog.Level.WARNING,
        )
        emptyList()
    }

    /** Home read from the top, a few pages on, until "From the community" turns up. */
    private fun communityPages(): List<YouTubeHomeShelf> {
        val read = ArrayList<YouTubeHomeShelf>()
        var page = parseHomePage(homeRequest("browse", JSONObject().put("browseId", "FEmusic_home")))
        var pages = 0
        while (true) {
            read += page.shelves
            if (MixesDial.shelfPlaylists(read, MixesDial.FROM_THE_COMMUNITY).isNotEmpty()) break
            val token = page.continuation?.takeIf { pages++ < MixesDial.COMMUNITY_PAGES } ?: break
            page = parseHomeContinuationPage(
                homeRequest("browse", JSONObject().put("continuation", token)),
            )
        }
        return read
    }

    /** Every playlist of Explore's "Decades" category; its place on Explore is kept once found. */
    private fun decadesPlaylists(): List<Music> {
        val category = decadesCategory ?: run {
            val sections = mutableYouTubeExplore.value.sections.ifEmpty {
                parseExploreCategories(
                    homeRequest("browse", JSONObject().put("browseId", "FEmusic_moods_and_genres")),
                )
            }
            sections.flatMap { it.categories }
                .firstOrNull { it.title.trim().equals(MixesDial.DECADES, ignoreCase = true) }
                ?.also { decadesCategory = it }
        } ?: return emptyList()
        val body = JSONObject().put("browseId", category.browseId)
        category.params?.let { body.put("params", it) }
        return parseBrowseShelves(homeRequest("browse", body))
            .flatMap { it.items }
            .filter(MixesDial::isYouTubePlaylist)
    }

    /** Loads the selected category's next Home page as the list approaches its end. */
    fun loadMoreYouTubeHomeCategory() {
        val state = mutableYouTubeHome.value
        val chip = state.selected ?: return
        val token = state.continuation ?: return
        if (!isOnline() || state.loading || state.loadingMore || homeCategoryMoreJob?.isActive == true) return
        val identity = prepareHomeCategoryIdentity()
        mutableYouTubeHome.update { it.copy(loadingMore = true) }
        homeCategoryMoreJob = scope.launch {
            try {
                val page = withContext(ioDispatcher) {
                    val response = homeRequest("browse", JSONObject().put("continuation", token))
                    parseHomeContinuationPage(response)
                }
                if (identity != recommendationListenerKey() || mutableYouTubeHome.value.selected?.params != chip.params) return@launch
                val before = mutableYouTubeHome.value.shelves
                val merged = mergeHomeShelves(before + page.shelves)
                val oldItems = before.sumOf { it.items.size }
                val newItems = merged.sumOf { it.items.size }
                mutableYouTubeHome.update {
                    it.copy(
                        shelves = merged,
                        continuation = page.continuation.takeIf { newItems > oldItems },
                        loadingMore = false,
                        error = null,
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (identity == recommendationListenerKey() && mutableYouTubeHome.value.selected?.params == chip.params) {
                    mutableYouTubeHome.update { it.copy(loadingMore = false, error = readableError(failure)) }
                }
            }
        }
    }

    /** Continue the default YouTube Music Home feed as its last shelves approach the viewport. */
    fun loadMoreYouTubeHomeFeed() {
        val state = mutableYouTubeHome.value
        val token = state.personalizedContinuation ?: return
        if (!isOnline() || state.personalizedLoading || state.personalizedLoadingMore || homeFeedMoreJob?.isActive == true) return
        val identity = prepareHomeCategoryIdentity()
        mutableYouTubeHome.update { it.copy(personalizedLoadingMore = true) }
        homeFeedMoreJob = scope.launch {
            try {
                val page = withContext(ioDispatcher) {
                    val response = homeRequest("browse", JSONObject().put("continuation", token))
                    parseHomeContinuationPage(response)
                }
                if (identity != recommendationListenerKey()) return@launch
                val before = mutableYouTubeHome.value.personalizedShelves
                val merged = mergeHomeShelves(before + page.shelves)
                val oldItems = before.sumOf { it.items.size }
                val newItems = merged.sumOf { it.items.size }
                val next = page.continuation.takeIf { newItems > oldItems }
                preferences.edit {
                    putString(KEY_HOME_FEED, encodeYouTubeHomeFeed(YouTubeHomeFeedCache(identity, merged, next)))
                }
                mutableYouTubeHome.update {
                    it.copy(
                        personalizedShelves = merged,
                        personalizedContinuation = next,
                        personalizedLoadingMore = false,
                        personalizedError = null,
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (identity == recommendationListenerKey()) {
                    mutableYouTubeHome.update { it.copy(personalizedLoadingMore = false, personalizedError = readableError(failure)) }
                }
            }
        }
    }

    private fun prepareHomeCategoryIdentity(): String {
        val identity = recommendationListenerKey()
        if (homeCategoryIdentity != identity) {
            homeCategoryIdentity = identity
            homeCategoryJob?.cancel()
            homeCategoryMoreJob?.cancel()
            homeFeedMoreJob?.cancel()
            mutableYouTubeHome.update {
                it.copy(
                    selected = null,
                    shelves = emptyList(),
                    continuation = null,
                    loading = false,
                    loadingMore = false,
                    error = null,
                    personalizedShelves = emptyList(),
                    personalizedContinuation = null,
                    personalizedLoading = false,
                    personalizedLoadingMore = false,
                    personalizedError = null,
                )
            }
        }
        return identity
    }

    internal fun mergeHomeShelves(shelves: List<YouTubeHomeShelf>): List<YouTubeHomeShelf> {
        val positions = LinkedHashMap<String, Int>()
        val merged = ArrayList<YouTubeHomeShelf>()
        shelves.forEach { shelf ->
            val key = shelf.title.trim().lowercase(Locale.ROOT)
            val index = positions[key]
            if (index == null) {
                positions[key] = merged.size
                merged += shelf.copy(items = shelf.items.distinctBy(Music::id))
            } else {
                val existing = merged[index]
                val items = (existing.items + shelf.items).distinctBy(Music::id)
                merged[index] = existing.copy(items = items)
            }
        }
        return merged.filter { it.items.isNotEmpty() }
    }

    private fun syncExploreRegion() {
        val regionNow = currentRegion()
        if (regionNow == exploreRegion) return
        exploreJob?.cancel()
        exploreRegion = regionNow
        val cached = YouTubeExploreCacheCodec.decode(
            preferences.getString(KEY_YOUTUBE_EXPLORE_CACHE, null),
        )?.takeIf { it.region == regionNow }
        exploreLoadedAt = cached?.savedAtMs ?: 0L
        mutableYouTubeExplore.value = cached?.let { YouTubeExploreState(sections = it.sections) }
            ?: YouTubeExploreState()
    }

    /** Loads cached Explore categories immediately, then refreshes them when their six-hour cache expires. */
    fun refreshYouTubeExplore(force: Boolean = false) {
        syncExploreRegion()
        if (!isOnline()) return
        if (exploreJob?.isActive == true && !force) return
        if (!force && mutableYouTubeExplore.value.sections.isNotEmpty() &&
            nowWallMs() - exploreLoadedAt < YOUTUBE_EXPLORE_TTL_MS
        ) return
        exploreJob?.cancel()
        mutableYouTubeExplore.update { it.copy(loading = force || it.sections.isEmpty(), error = null) }
        val requestRegion = exploreRegion
        exploreJob = scope.launch {
            try {
                val sections = withContext(ioDispatcher) {
                    val response = homeRequest("browse", JSONObject().put("browseId", "FEmusic_moods_and_genres"))
                    parseExploreCategories(response)
                }
                if (requestRegion != exploreRegion || requestRegion != currentRegion()) return@launch
                val previousArt = mutableYouTubeExplore.value.sections.flatMap { it.categories }
                    .mapNotNull { category -> category.imageUrl?.let { category.key to it } }.toMap()
                val enriched = sections.map { section ->
                    section.copy(categories = section.categories.map { category ->
                        category.copy(imageUrl = category.imageUrl ?: previousArt[category.key])
                    })
                }
                val savedAt = nowWallMs()
                exploreLoadedAt = savedAt
                preferences.edit {
                    putString(
                        KEY_YOUTUBE_EXPLORE_CACHE,
                        YouTubeExploreCacheCodec.encode(YouTubeExploreCache(requestRegion, savedAt, enriched)),
                    )
                }
                mutableYouTubeExplore.update { it.copy(sections = enriched, loading = false, error = null) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (requestRegion == exploreRegion) {
                    mutableYouTubeExplore.update {
                        it.copy(loading = false, error = if (it.sections.isEmpty()) readableError(failure) else null)
                    }
                }
            }
        }
    }

    /** Queues one quiet-start pass for Explore and the last artist the user opened. */
    fun scheduleNavigationWarmup(
        includeLastArtist: Boolean = true,
        includeExploreArtwork: Boolean = true,
    ) {
        if (navigationWarmupJob?.isActive == true) return
        navigationWarmupJob = scope.launch {
            delay(NAVIGATION_WARMUP_DELAY_MS)
            if (!awaitHomeStartupQuiet()) return@launch
            if (!canWarmNavigation()) return@launch

            refreshYouTubeExplore()
            exploreJob?.join()
            if (includeLastArtist && canWarmNavigation()) preloadLastOpenedArtist()
            if (includeExploreArtwork && canWarmNavigation()) preloadYouTubeExploreArtwork()
        }
    }

    fun cancelNavigationWarmup() {
        navigationWarmupJob?.cancel()
        navigationWarmupJob = null
    }

    private fun canWarmNavigation(): Boolean {
        return isOnline() && isNavigationWarmupAllowed() && !isPlaybackBuffering()
    }

    /** Starts a category's playlist shelves and keeps the category card's artwork for later visits. */
    fun selectYouTubeExploreCategory(category: YouTubeExploreCategory) {
        exploreCategoryJob?.cancel()
        mutableYouTubeExplore.update {
            it.copy(selected = category, shelves = emptyList(), loadingCategory = true, categoryError = null)
        }
        exploreCategoryJob = scope.launch {
            try {
                val shelves = withContext(ioDispatcher) {
                    val body = JSONObject().put("browseId", category.browseId)
                    category.params?.let { body.put("params", it) }
                    val response = homeRequest("browse", body)
                    parseBrowseShelves(response)
                }
                val art = shelves.asSequence().flatMap { it.items.asSequence() }.mapNotNull(Music::imageUrl).firstOrNull()
                mutableYouTubeExplore.update { current ->
                    val selected = current.selected?.takeIf { it.key == category.key } ?: return@update current
                    val updated = selected.copy(imageUrl = selected.imageUrl ?: art)
                    current.copy(
                        selected = updated,
                        sections = current.sections.map { section ->
                            section.copy(categories = section.categories.map { if (it.key == updated.key) updated else it })
                        },
                        shelves = shelves,
                        loadingCategory = false,
                        categoryError = null,
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                mutableYouTubeExplore.update { it.copy(loadingCategory = false, categoryError = readableError(failure)) }
            }
        }
    }

    fun closeYouTubeExploreCategory() {
        exploreCategoryJob?.cancel()
        mutableYouTubeExplore.update { it.copy(selected = null, shelves = emptyList(), loadingCategory = false, categoryError = null) }
    }

    /** Fetches artwork for visible Explore cards without competing with Home's first load. */
    fun loadYouTubeExploreArtwork(category: YouTubeExploreCategory) {
        if (!isOnline() || category.imageUrl != null || !exploreArtRequests.add(category.key)) return
        scope.launch {
            try {
                resolveYouTubeExploreArtwork(category, prefetchImage = false)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // The card keeps its service-provided color and can still open the category.
            } finally {
                exploreArtRequests.remove(category.key)
            }
        }
    }

    private suspend fun awaitHomeStartupQuiet(): Boolean {
        if (homeStartupSettled) return true
        val deadline = nowMonoMs() + STARTUP_REQUEST_WAIT_MS
        while (nowMonoMs() < deadline) {
            if (!isHomeStartupBusy()) {
                delay(NAVIGATION_WARMUP_QUIET_MS)
                if (!isHomeStartupBusy()) {
                    homeStartupSettled = true
                    return true
                }
            }
            delay(NAVIGATION_WARMUP_POLL_MS)
        }
        return false
    }

    private fun isHomeStartupBusy(): Boolean = isExternalStartupBusy() || listOfNotNull(
        podcastFeedJob,
        homeCategoriesJob,
        homeCategoryJob,
        homeRecommendationJob,
    ).any(Job::isActive)

    private suspend fun preloadYouTubeExploreArtwork() {
        mutableYouTubeExplore.value.sections.asSequence()
            .flatMap { it.categories.asSequence() }
            .distinctBy(YouTubeExploreCategory::key)
            .take(MAX_EXPLORE_ART_PREFETCH)
            .forEach { category ->
                if (!canWarmNavigation()) return
                try {
                    resolveYouTubeExploreArtwork(category, prefetchImage = true)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    // One unavailable category should not stop the remaining warm-up.
                }
            }
    }

    private suspend fun resolveYouTubeExploreArtwork(
        category: YouTubeExploreCategory,
        prefetchImage: Boolean,
    ) {
        val latestCategory = mutableYouTubeExplore.value.sections.asSequence()
            .flatMap { it.categories.asSequence() }
            .firstOrNull { it.key == category.key } ?: return
        val art = latestCategory.imageUrl ?: exploreArtworkSemaphore.withPermit {
            val refreshed = mutableYouTubeExplore.value.sections.asSequence()
                .flatMap { it.categories.asSequence() }
                .firstOrNull { it.key == category.key } ?: return@withPermit null
            refreshed.imageUrl ?: withContext(ioDispatcher) {
                val body = JSONObject().put("browseId", refreshed.browseId)
                refreshed.params?.let { body.put("params", it) }
                val response = homeRequest("browse", body)
                parseBrowseShelves(response).asSequence()
                    .flatMap { it.items.asSequence() }.mapNotNull(Music::imageUrl).firstOrNull()
            }?.also { resolved -> updateYouTubeExploreArtwork(category, resolved) }
        } ?: return

        if (prefetchImage) {
            prefetchImage(art)
        }
    }

    private fun updateYouTubeExploreArtwork(category: YouTubeExploreCategory, imageUrl: String) {
        var updatedSections: List<YouTubeExploreSection>? = null
        mutableYouTubeExplore.update { current ->
            if (current.sections.none { section -> section.categories.any { it.key == category.key } }) return@update current
            current.sections.map { section ->
                section.copy(categories = section.categories.map {
                    if (it.key == category.key) it.copy(imageUrl = imageUrl) else it
                })
            }.also { updatedSections = it }.let { current.copy(sections = it) }
        }
        updatedSections?.let { sections ->
            val savedAt = exploreLoadedAt.takeIf { it > 0L } ?: nowWallMs()
            preferences.edit {
                putString(
                    KEY_YOUTUBE_EXPLORE_CACHE,
                    YouTubeExploreCacheCodec.encode(YouTubeExploreCache(exploreRegion, savedAt, sections)),
                )
            }
        }
    }

    internal suspend fun buildHomeRecommendations(request: HomeRecommendationRequest): HomeRecommendationState {
        withContext(ioDispatcher) {
            loadListeningHistory()
            loadTasteFeedback()
        }
        val localEntries = listeningHistoryEntries()
        val localTaste = homeLocalTaste(localEntries)
        var accountHistory = emptyList<HomeHistoryTrack>()
        var mixes = emptyList<Music>()
        if (request.online && request.youtubeAvailable) {
            try {
                val data = coroutineScope {
                    val history = async(ioDispatcher) { fetchRecentHistoryRows(2_000) }
                    val mixedForYou = async(ioDispatcher) { fetchMixedForYou() }
                    history.await() to mixedForYou.await()
                }
                accountHistory = data.first
                mixes = data.second
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (auth: YouTubeAuthRequired) {
                onYouTubeAuthRequired(auth)
            } catch (_: Exception) {
                // LYRA's local Replay chart still supplies useful artist seeds if the account feed is unavailable.
            }
        }
        if (accountHistory.isEmpty()) {
            accountHistory = localEntries.asSequence().mapNotNull { entry ->
                val videoId = entry.track.youTubeVideoId ?: return@mapNotNull null
                HomeHistoryTrack(
                    entry.track,
                    rememberedRelations(videoId)?.artists.orEmpty(),
                )
            }.distinctBy { it.track.id }.toList()
        }
        val likedIds = (savedTrackUris() + youTubeLikedTrackIds()).toSet()
        val picks = HomeRecommendationEngine.build(
            history = accountHistory,
            mixedForYou = mixes,
            local = localTaste,
            localEntries = localEntries,
            feedback = tasteFeedbackSnapshot(),
            likedTrackIds = likedIds,
            pinnedIds = pinnedIds(),
        )
        val artists = accountHistory.asSequence().flatMap { it.artists.asSequence() }
            .filter { it.kind == MusicKind.Artist }
            .distinctBy(Music::id).take(36).toList()
        return HomeRecommendationState(
            picks = picks,
            // As many as the speed dial holds: its Recents, after YouTube's own Speed dial shelf.
            youtubeRecent = accountHistory.map { it.track }.take(HOME_YOUTUBE_RECENT),
            youtubeArtists = artists,
            youtubeMixes = mixes.filter { it.kind == MusicKind.Playlist }.distinctBy(Music::id),
        )
    }

    internal fun homeLocalTaste(entries: List<HistoryEntry>): HomeLocalTaste {
        val calendar = Calendar.getInstance()
        calendar.time = nowDate()
        calendar.set(Calendar.DAY_OF_MONTH, 1)
        calendar.set(Calendar.HOUR_OF_DAY, 0)
        calendar.set(Calendar.MINUTE, 0)
        calendar.set(Calendar.SECOND, 0)
        calendar.set(Calendar.MILLISECOND, 0)
        val monthStart = calendar.timeInMillis
        val month = entries.asSequence().filter { it.playedAt >= monthStart && it.track.kind == MusicKind.Track }.toList()
        val artists = month.mapNotNull { entry ->
            entry.track.subtitle.split(" · ", ",", ";").firstOrNull()?.trim()?.takeIf(String::isNotBlank)
        }.groupingBy { it }.eachCount().entries.sortedByDescending(Map.Entry<String, Int>::value)
            .take(10).map(Map.Entry<String, Int>::key)
        val songs = month.groupBy { it.track.id }.values
            .sortedByDescending { plays -> plays.sumOf { (it.track.durationMs.coerceAtLeast(180_000)).toLong() } }
            .take(5).map { it.first().track }
        val genres = month.map { it.track.genre.trim() }.filter(String::isNotBlank)
            .groupingBy { it }.eachCount().entries.sortedByDescending(Map.Entry<String, Int>::value)
            .take(3).map(Map.Entry<String, Int>::key)
        return HomeLocalTaste(artists, songs, genres)
    }

    private fun recommendationListenerKey(): String {
        val (info, signedIn) = readYouTubeAccount()
        return info?.let { account ->
            account.handle.takeIf(String::isNotBlank) ?: account.name
        }?.lowercase(Locale.ROOT) ?: if (signedIn) "signed-in" else "signed-out"
    }

    private fun recommendationHourKey(): String = SimpleDateFormat("yyyy-MM-dd'T'HH", Locale.ROOT).format(nowDate())

    companion object {
        private const val PODCAST_FEED_TTL_MS = 6L * 60 * 60 * 1000
        private const val YOUTUBE_EXPLORE_TTL_MS = 6L * 60 * 60 * 1000
        private const val KEY_HOME_RECOMMENDATIONS = "home_recommendations"
        private const val KEY_HOME_CATEGORY_CHIPS = "home_category_chips"
        private const val KEY_HOME_FEED = "home_feed"
        private const val KEY_YOUTUBE_EXPLORE_CACHE = "youtube_explore_cache"
        private const val NAVIGATION_WARMUP_DELAY_MS = 1_500L
        private const val NAVIGATION_WARMUP_QUIET_MS = 600L
        private const val NAVIGATION_WARMUP_POLL_MS = 300L
        private const val STARTUP_REQUEST_WAIT_MS = 15_000L
        private const val MAX_EXPLORE_ART_PREFETCH = 8
    }
}
