package app.lyra.music.ui.screens.primary

import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import app.lyra.music.R
import app.lyra.music.SearchSource
import app.lyra.music.data.Music
import app.lyra.music.data.MusicKind
import app.lyra.music.data.model.SearchFilterType

@Immutable
internal data class LyraSearchPresentationPartition(
    val topMatch: Music? = null,
    val listItems: List<Music> = emptyList(),
)

internal fun availableSearchSources(
    spotifyEnabled: Boolean,
    addonsEnabled: Boolean,
): List<SearchSource> = SearchSource.entries.filter { source ->
    (source != SearchSource.Spotify || spotifyEnabled) &&
        (source != SearchSource.Addons || addonsEnabled)
}

@StringRes
internal fun searchSourceLabelRes(source: SearchSource): Int = when (source) {
    SearchSource.All -> R.string.search_source_all
    SearchSource.Spotify -> R.string.search_source_spotify
    SearchSource.YouTubeMusic -> R.string.search_source_youtube_short
    SearchSource.Local -> R.string.search_source_device
    SearchSource.Addons -> R.string.search_source_addons
}

@StringRes
internal fun searchFilterLabelRes(filterType: SearchFilterType): Int = when (filterType) {
    SearchFilterType.ALL -> R.string.common_all
    SearchFilterType.SONGS -> R.string.library_tab_songs
    SearchFilterType.ALBUMS -> R.string.library_tab_albums
    SearchFilterType.ARTISTS -> R.string.library_tab_artists
    SearchFilterType.PLAYLISTS -> R.string.library_tab_playlists
}

internal fun SearchFilterType.toMusicKind(): MusicKind? = when (this) {
    SearchFilterType.ALL -> null
    SearchFilterType.SONGS -> MusicKind.Track
    SearchFilterType.ALBUMS -> MusicKind.Album
    SearchFilterType.ARTISTS -> MusicKind.Artist
    SearchFilterType.PLAYLISTS -> MusicKind.Playlist
}

internal fun filterSearchResults(
    results: List<Music>,
    filter: SearchFilterType,
): List<Music> {
    val kind = filter.toMusicKind() ?: return results
    return results.filter { it.kind == kind }
}

/**
 * Separates the top-ranked item into a dedicated editorial hero card when showing mixed results (`ALL`),
 * keeping category-specific views unified in the ranked vertical list.
 */
internal fun partitionSearchResults(
    filteredResults: List<Music>,
    filter: SearchFilterType,
): LyraSearchPresentationPartition {
    if (filteredResults.isEmpty()) return LyraSearchPresentationPartition()
    return if (filter == SearchFilterType.ALL) {
        LyraSearchPresentationPartition(
            topMatch = filteredResults.first(),
            listItems = filteredResults.drop(1),
        )
    } else {
        LyraSearchPresentationPartition(
            topMatch = null,
            listItems = filteredResults,
        )
    }
}
