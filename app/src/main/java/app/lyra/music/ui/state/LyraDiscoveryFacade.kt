package app.lyra.music.ui.state

import androidx.compose.runtime.Immutable
import app.lyra.music.Discovery
import app.lyra.music.LyraModel
import app.lyra.music.SearchSource
import app.lyra.music.data.Music
import app.lyra.music.data.recommendations.YouTubeExploreCategory
import app.lyra.music.data.recommendations.YouTubeExploreState
import app.lyra.music.data.recommendations.YouTubeHomeChip
import app.lyra.music.data.recommendations.YouTubeHomeState
import app.lyra.music.data.youtube.YouTubePodcastFeedState
import app.lyra.music.data.youtube.YouTubePodcastShelf
import app.lyra.music.data.youtube.YouTubePodcastShow
import app.lyra.music.data.youtube.YouTubePodcasts
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext

/**
 * Immutable Search + Discover + Podcasts presentation snapshot.
 */
@Immutable
data class LyraDiscoverySnapshot(
    val query: String = "",
    val selectedSource: SearchSource = SearchSource.All,
    val activeSource: SearchSource = SearchSource.All,
    val spotifyEnabled: Boolean = false,
    val addonsEnabled: Boolean = false,
    val searchLoading: Boolean = false,
    val searchError: String? = null,
    val searchHasMore: Boolean = false,
    val searchResults: ImmutableList<Music> = persistentListOf(),
    val recentSearches: ImmutableList<Music> = persistentListOf(),
)

fun Discovery.toLyraDiscoverySnapshot(recentHistory: List<Music>): LyraDiscoverySnapshot = LyraDiscoverySnapshot(
    query = query,
    selectedSource = source,
    activeSource = activeSource,
    spotifyEnabled = spotifyEnabled,
    addonsEnabled = addonsEnabled,
    searchLoading = loading,
    searchError = error,
    searchHasMore = hasMore,
    searchResults = results.toImmutableList(),
    recentSearches = recentHistory.toImmutableList(),
)

/**
 * Action contract for Search, Explore catalog browsing, and Podcasts feeds.
 */
interface LyraDiscoveryActions {
    fun search(query: String, debounce: Boolean = true)
    fun setSearchSource(source: SearchSource)
    fun loadMoreSearchResults()
    fun rememberSearchResult(item: Music)
    fun forgetSearchResult(item: Music)
    fun clearSearchHistory()

    fun selectHomeMoodChip(chip: YouTubeHomeChip)
    fun refreshHomeCategories(force: Boolean = true)
    fun loadMoreHomeCategory()
    fun loadMoreHomeFeed()

    fun refreshExplore(force: Boolean = false)
    fun openExploreCategory(category: YouTubeExploreCategory)
    fun closeExploreCategory()
    fun loadExploreCategoryArtwork(category: YouTubeExploreCategory)

    fun loadPodcastFeed(force: Boolean = false)
    fun refreshPodcastFeed()
    fun loadMorePodcastFeed()

    suspend fun searchPodcasts(query: String): List<YouTubePodcastShelf>
    suspend fun loadPodcastShow(browseId: String): YouTubePodcastShow
    suspend fun searchTracks(query: String, source: String): List<Music>

    companion object {
        const val SOURCE_SPOTIFY = LyraModel.TRACKS_SPOTIFY
        const val SOURCE_YOUTUBE = LyraModel.TRACKS_YOUTUBE
        const val SOURCE_FILES = LyraModel.TRACKS_FILES
    }
}

/** Isolates scoped single-source track picker searches for unit testing and Compose isolation. */
internal class TrackSearchDelegate(
    private val searchFn: suspend (query: String, source: String) -> List<Music>,
) {
    suspend fun searchTracks(query: String, source: String): List<Music> = searchFn(query, source)
}

/**
 * Pure podcast directory delegate backing [LyraModelDiscoveryFacade] so UI callers do not invoke
 * [YouTubePodcasts] directly and delegation/cancellation behavior stays unit-testable.
 */
internal class PodcastDirectoryDelegate(
    private val searchFn: suspend (String) -> List<YouTubePodcastShelf> = { term ->
        withContext(Dispatchers.IO) { YouTubePodcasts.search(term) }
    },
    private val showFn: suspend (String) -> YouTubePodcastShow = { browseId ->
        withContext(Dispatchers.IO) { YouTubePodcasts.show(browseId) }
    },
) {
    suspend fun search(query: String): List<YouTubePodcastShelf> = searchFn(query)
    suspend fun show(browseId: String): YouTubePodcastShow = showFn(browseId)
}

/** Reactive bridge wrapping [LyraModel] Search, YouTube Explore, and Podcast capabilities. */
class LyraModelDiscoveryFacade private constructor(
    private val model: LyraModel,
    private val podcastDirectory: PodcastDirectoryDelegate,
    private val trackSearch: TrackSearchDelegate,
) : LyraDiscoveryActions {
    constructor(
        model: LyraModel,
        podcastSearchFn: suspend (String) -> List<YouTubePodcastShelf> = { term ->
            withContext(Dispatchers.IO) { YouTubePodcasts.search(term) }
        },
        podcastShowFn: suspend (String) -> YouTubePodcastShow = { browseId ->
            withContext(Dispatchers.IO) { YouTubePodcasts.show(browseId) }
        },
        trackSearchFn: suspend (String, String) -> List<Music> = { query, source ->
            model.searchTracks(query, source)
        },
    ) : this(
        model = model,
        podcastDirectory = PodcastDirectoryDelegate(podcastSearchFn, podcastShowFn),
        trackSearch = TrackSearchDelegate(trackSearchFn),
    )
    val discovery: StateFlow<Discovery> = model.discovery
    val searchHistory: StateFlow<List<Music>> = model.ui.searchHistory
    val youTubeHome: StateFlow<YouTubeHomeState> = model.youTubeHome
    val youTubeExplore: StateFlow<YouTubeExploreState> = model.youTubeExplore
    val podcastFeed: StateFlow<YouTubePodcastFeedState> = model.podcastFeed
    val favorites: StateFlow<Set<String>> = model.favorites
    val online: StateFlow<Boolean> = model.online

    override fun search(query: String, debounce: Boolean) = model.search(query, debounce)
    override fun setSearchSource(source: SearchSource) = model.setSearchSource(source)
    override fun loadMoreSearchResults() = model.searchNext()
    override fun rememberSearchResult(item: Music) = model.ui.rememberSearchResult(item)
    override fun forgetSearchResult(item: Music) = model.ui.forgetSearch(item)
    override fun clearSearchHistory() = model.ui.clearSearchHistory()

    override fun selectHomeMoodChip(chip: YouTubeHomeChip) = model.selectYouTubeHomeCategory(chip)
    override fun refreshHomeCategories(force: Boolean) = model.refreshYouTubeHomeCategories(force)
    override fun loadMoreHomeCategory() = model.loadMoreYouTubeHomeCategory()
    override fun loadMoreHomeFeed() = model.loadMoreYouTubeHomeFeed()

    override fun refreshExplore(force: Boolean) = model.refreshYouTubeExplore(force)
    override fun openExploreCategory(category: YouTubeExploreCategory) = model.selectYouTubeExploreCategory(category)
    override fun closeExploreCategory() = model.closeYouTubeExploreCategory()
    override fun loadExploreCategoryArtwork(category: YouTubeExploreCategory) = model.loadYouTubeExploreArtwork(category)

    override fun loadPodcastFeed(force: Boolean) = model.loadPodcastFeed(force)
    override fun refreshPodcastFeed() = model.refreshPodcastFeed()
    override fun loadMorePodcastFeed() = model.loadMorePodcastFeed()

    override suspend fun searchPodcasts(query: String): List<YouTubePodcastShelf> =
        podcastDirectory.search(query)

    override suspend fun loadPodcastShow(browseId: String): YouTubePodcastShow =
        podcastDirectory.show(browseId)

    override suspend fun searchTracks(query: String, source: String): List<Music> =
        trackSearch.searchTracks(query, source)
}
