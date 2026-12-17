package app.lyra.music.ui.screens.primary

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.lyra.music.R
import app.lyra.music.data.recommendations.ArtistDialFill
import app.lyra.music.data.HistoryEntry
import app.lyra.music.data.recommendations.HomeRecommendationPick
import app.lyra.music.data.recommendations.HomeRecommendationType
import app.lyra.music.data.recommendations.MixesDial
import app.lyra.music.data.Music
import app.lyra.music.data.MusicKind
import app.lyra.music.data.MusicSource
import app.lyra.music.data.recommendations.YouTubeHomeShelf
import app.lyra.music.data.preferences.AppSettings
import app.lyra.music.data.source
import org.json.JSONArray

@Immutable
internal data class LyraListenHeroHighlight(
    val item: Music,
    val eyebrowResId: Int,
    val title: String,
    val subtitle: String,
    val artworkUrl: String?,
    val recommendation: HomeRecommendationPick? = null,
    val isPlayableDirect: Boolean = true,
)

internal object LyraListenRounds {
    val initialSessionOffset: Int = ((System.currentTimeMillis() / 17_000L) % 97L).toInt().coerceAtLeast(1)
    var round by mutableIntStateOf(0)
        private set
    var roundStartedAt: Long = 0L
        private set
    var dealtMixesRound by mutableIntStateOf(-1)
    var dealtMixes: List<Music> by mutableStateOf(emptyList())

    fun advanceRound() {
        roundStartedAt = System.currentTimeMillis()
        round++
    }
}

internal fun buildRecentListeningFeed(
    recent: List<Music>,
    spotifyHistory: List<Music>,
    recordedHistory: List<HistoryEntry>,
    youtubeRecent: List<Music>,
    limit: Int = 12,
): List<Music> = (recent + spotifyHistory + recordedHistory.map { it.track } + youtubeRecent)
    .asSequence()
    .filter { it.kind == MusicKind.Track }
    .distinctBy(Music::id)
    .take(limit)
    .toList()

/**
 * Selects the primary featured Listen card strictly from real user/catalog data.
 * Never fabricates placeholders or mock picks: returns `null` when no real data is loaded.
 */
internal fun selectListenHeroHighlight(
    picks: List<HomeRecommendationPick>,
    recentTracks: List<Music>,
    pins: List<Music>,
    rotationIndex: Int = 0,
): LyraListenHeroHighlight? {
    val highlights = buildListenHeroHighlights(picks, recentTracks, pins)
    if (highlights.isEmpty()) return null
    return highlights[Math.floorMod(rotationIndex, highlights.size)]
}

/** Builds the rotating Listen feature from real recommendations and user listening/library data. */
internal fun buildListenHeroHighlights(
    picks: List<HomeRecommendationPick>,
    recentTracks: List<Music>,
    pins: List<Music>,
): List<LyraListenHeroHighlight> {
    val orderedPicks = picks.filter { it.type != HomeRecommendationType.MOOD } +
        picks.filter { it.type == HomeRecommendationType.MOOD }
    val recommendations = orderedPicks.map { pick ->
        val eyebrow = when (pick.type) {
            HomeRecommendationType.LATEST_RELEASE -> R.string.lyra_listen_featured_release
            HomeRecommendationType.PERSONAL_STATION,
            HomeRecommendationType.DISCOVERY_STATION,
            HomeRecommendationType.NEW_RELEASE_MIX,
            -> R.string.lyra_listen_featured_station
            HomeRecommendationType.ARTIST_AND_SIMILAR,
            HomeRecommendationType.FEATURED_ARTIST,
            -> R.string.lyra_listen_artist_spotlight
            HomeRecommendationType.MOOD -> R.string.home_mood_for_you_tag
        }
        LyraListenHeroHighlight(
            item = pick.item,
            eyebrowResId = eyebrow,
            title = pick.title.ifBlank { pick.item.title },
            subtitle = pick.subtitle.ifBlank { pick.item.subtitle },
            artworkUrl = pick.artworkUrls.firstOrNull() ?: pick.item.imageUrl,
            recommendation = pick,
            isPlayableDirect = pick.type != HomeRecommendationType.LATEST_RELEASE,
        )
    }
    val recentHighlights = recentTracks.map { item ->
        LyraListenHeroHighlight(
            item = item,
            eyebrowResId = R.string.lyra_listen_resume_recent,
            title = item.title,
            subtitle = item.subtitle.ifBlank { item.album },
            artworkUrl = item.imageUrl,
            recommendation = null,
            isPlayableDirect = true,
        )
    }
    val pinnedHighlights = pins.map { item ->
        LyraListenHeroHighlight(
            item = item,
            eyebrowResId = R.string.lyra_listen_pinned_deck,
            title = item.title,
            subtitle = item.subtitle.ifBlank { item.kind.label },
            artworkUrl = item.imageUrl,
            recommendation = null,
            isPlayableDirect = item.kind == MusicKind.Track,
        )
    }
    return (recommendations + recentHighlights + pinnedHighlights).distinctBy { it.item.id }
}

internal fun buildListenArtistRotation(
    pins: List<Music>,
    recordedHistory: List<HistoryEntry>,
    youtubeArtists: List<Music>,
    libraryArtists: List<Music>,
    personalizedHome: List<YouTubeHomeShelf>,
    hiddenIds: Set<String>,
    encodedOrder: String,
    includeLocalFiles: Boolean,
): List<Music> {
    val artistPins = pins.filter { it.kind == MusicKind.Artist }
    val feedArtists = personalizedHome.flatMap(YouTubeHomeShelf::items).filter { it.kind == MusicKind.Artist }
    val mostPlayed = ArtistDialFill.mostPlayed(
        history = recordedHistory,
        known = youtubeArtists + libraryArtists + feedArtists,
    )
    val merged = ArtistDialFill.tiles(
        pins = artistPins,
        mostPlayed = mostPlayed,
        account = youtubeArtists,
        library = libraryArtists,
        feed = feedArtists,
        hidden = hiddenIds,
    ).filter { includeLocalFiles || it.source != MusicSource.Local }

    val pinnedIds = artistPins.mapTo(HashSet(), Music::id)
    val orderedTail = orderItemsByEncodedIds(
        items = merged.filterNot { it.id in pinnedIds },
        encodedOrder = encodedOrder,
    )
    return merged.filter { it.id in pinnedIds } + orderedTail
}

internal fun buildInitialListenMixes(
    youtubeMixes: List<Music>,
    personalizedHome: List<YouTubeHomeShelf>,
    picks: List<HomeRecommendationPick>,
    spotifyPlaylists: List<Music>,
    spotifyEnabled: Boolean,
    hiddenIds: Set<String>,
): List<Music> {
    val spotifyMixes = if (spotifyEnabled) spotifyPlaylists.filter(MixesDial::isSpotifyMix) else emptyList()
    val homeMixItems = personalizedHome.flatMap(YouTubeHomeShelf::items).filter(MixesDial::isYouTubeMix)
    val stationItems = picks.filter {
        it.type in setOf(
            HomeRecommendationType.MOOD,
            HomeRecommendationType.PERSONAL_STATION,
            HomeRecommendationType.NEW_RELEASE_MIX,
            HomeRecommendationType.DISCOVERY_STATION,
        ) && it.item.kind == MusicKind.Playlist
    }.map(HomeRecommendationPick::item)

    return (youtubeMixes + homeMixItems + stationItems + spotifyMixes)
        .filter { it.kind == MusicKind.Playlist && it.id !in hiddenIds }
        .distinctBy(Music::id)
        .take(MixesDial.SIZE)
}

internal fun decodeIdOrder(encoded: String): List<String> = runCatching {
    val array = JSONArray(encoded)
    (0 until array.length()).mapNotNull { index ->
        array.optString(index).takeIf(String::isNotBlank)
    }
}.getOrDefault(emptyList())

internal fun encodeIdOrder(ids: List<String>): String = JSONArray(ids.distinct()).toString()

internal fun orderItemsByEncodedIds(items: List<Music>, encodedOrder: String): List<Music> {
    if (encodedOrder.isBlank() || items.size <= 1) return items
    val rank = decodeIdOrder(encodedOrder).withIndex().associate { it.value to it.index }
    if (rank.isEmpty()) return items
    return items.withIndex().sortedWith(
        compareBy<IndexedValue<Music>> { rank[it.value.id] ?: Int.MAX_VALUE }.thenBy { it.index },
    ).map(IndexedValue<Music>::value)
}

internal fun resolveListenDialSource(settings: AppSettings, spotifyEnabled: Boolean): String =
    if (settings.homeDialSource == AppSettings.DIAL_SOURCE_SPOTIFY && !spotifyEnabled) {
        AppSettings.DIAL_SOURCE_YOUTUBE
    } else {
        settings.homeDialSource
    }
