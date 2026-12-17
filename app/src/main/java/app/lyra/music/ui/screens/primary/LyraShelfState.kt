package app.lyra.music.ui.screens.primary

import app.lyra.music.data.Music
import app.lyra.music.data.model.LibraryTabId
import app.lyra.music.data.model.SortOption
import app.lyra.music.playback.CollectionProgress
import app.lyra.music.utils.matchesWords

internal enum class LyraShelfMode {
    COLLECTIONS,
    TRACKS,
    OFFLINE_FILES,
}

internal enum class LyraCollectionFilter {
    ALL,
    PLAYLISTS,
    ALBUMS,
    ARTISTS,
    LOCAL_SHARED,
}

internal enum class LyraTracksScope {
    LIKED,
    LOCAL,
}

internal data class LyraShelfRouteTarget(
    val mode: LyraShelfMode,
    val collectionFilter: LyraCollectionFilter? = null,
    val tracksScope: LyraTracksScope? = null,
)

internal fun mapRequestedTabToShelfTarget(
    storageKey: String?,
    spotifyEnabled: Boolean,
): LyraShelfRouteTarget? = when (storageKey) {
    LibraryTabId.PLAYLISTS.storageKey -> LyraShelfRouteTarget(
        mode = LyraShelfMode.COLLECTIONS,
        collectionFilter = LyraCollectionFilter.PLAYLISTS,
    )
    LibraryTabId.ALBUMS.storageKey -> if (spotifyEnabled) {
        LyraShelfRouteTarget(LyraShelfMode.COLLECTIONS, collectionFilter = LyraCollectionFilter.ALBUMS)
    } else {
        LyraShelfRouteTarget(LyraShelfMode.COLLECTIONS, collectionFilter = LyraCollectionFilter.ALL)
    }
    LibraryTabId.ARTISTS.storageKey -> if (spotifyEnabled) {
        LyraShelfRouteTarget(LyraShelfMode.COLLECTIONS, collectionFilter = LyraCollectionFilter.ARTISTS)
    } else {
        LyraShelfRouteTarget(LyraShelfMode.COLLECTIONS, collectionFilter = LyraCollectionFilter.ALL)
    }
    LibraryTabId.LIKED.storageKey -> LyraShelfRouteTarget(
        mode = LyraShelfMode.TRACKS,
        tracksScope = if (spotifyEnabled) LyraTracksScope.LIKED else LyraTracksScope.LOCAL,
    )
    LibraryTabId.LOCAL.storageKey -> LyraShelfRouteTarget(
        mode = LyraShelfMode.TRACKS,
        tracksScope = LyraTracksScope.LOCAL,
    )
    LibraryTabId.DOWNLOADS.storageKey -> LyraShelfRouteTarget(
        mode = LyraShelfMode.OFFLINE_FILES,
    )
    else -> null
}

internal fun availableCollectionFilters(spotifyEnabled: Boolean): List<LyraCollectionFilter> =
    if (spotifyEnabled) {
        LyraCollectionFilter.entries
    } else {
        listOf(LyraCollectionFilter.ALL, LyraCollectionFilter.PLAYLISTS, LyraCollectionFilter.LOCAL_SHARED)
    }

internal fun sortOptionsForShelfContext(
    mode: LyraShelfMode,
    collectionFilter: LyraCollectionFilter,
    tracksScope: LyraTracksScope,
): List<SortOption> = when (mode) {
    LyraShelfMode.COLLECTIONS -> when (collectionFilter) {
        LyraCollectionFilter.ALBUMS -> listOf(
            SortOption.SongDefaultOrder,
            SortOption.AlbumTitleAZ,
            SortOption.AlbumTitleZA,
            SortOption.AlbumArtist,
            SortOption.AlbumArtistDesc,
            SortOption.AlbumReleaseYear,
            SortOption.AlbumReleaseYearAsc,
        )
        LyraCollectionFilter.ARTISTS -> listOf(
            SortOption.SongDefaultOrder,
            SortOption.ArtistNameAZ,
            SortOption.ArtistNameZA,
        )
        else -> listOf(
            SortOption.SongDefaultOrder,
            SortOption.PlaylistNameAZ,
            SortOption.PlaylistNameZA,
        )
    }
    LyraShelfMode.TRACKS -> when (tracksScope) {
        LyraTracksScope.LOCAL -> listOf(
            SortOption.SongTitleAZ,
            SortOption.SongTitleZA,
            SortOption.SongArtist,
            SortOption.SongArtistDesc,
            SortOption.SongAlbum,
            SortOption.SongAlbumDesc,
            SortOption.SongDuration,
            SortOption.SongDurationAsc,
        )
        // Liked tracks page lazily from Spotify; keeping server order prevents partial reorder confusion.
        LyraTracksScope.LIKED -> emptyList()
    }
    LyraShelfMode.OFFLINE_FILES -> emptyList()
}

internal fun List<Music>.sortedByOption(option: SortOption): List<Music> = when (option) {
    SortOption.PlaylistNameAZ,
    SortOption.AlbumTitleAZ,
    SortOption.ArtistNameAZ,
    SortOption.SongTitleAZ,
    -> sortedBy { it.title.lowercase() }

    SortOption.PlaylistNameZA,
    SortOption.AlbumTitleZA,
    SortOption.ArtistNameZA,
    SortOption.SongTitleZA,
    -> sortedByDescending { it.title.lowercase() }

    SortOption.AlbumArtist,
    SortOption.SongArtist,
    -> sortedBy { it.subtitle.lowercase() }

    SortOption.AlbumArtistDesc,
    SortOption.SongArtistDesc,
    -> sortedByDescending { it.subtitle.lowercase() }

    SortOption.AlbumReleaseYear -> sortedByDescending { it.note.toIntOrNull() ?: 0 }
    SortOption.AlbumReleaseYearAsc -> sortedBy { it.note.toIntOrNull() ?: Int.MAX_VALUE }
    SortOption.SongAlbum -> sortedBy { it.album.lowercase() }
    SortOption.SongAlbumDesc -> sortedByDescending { it.album.lowercase() }
    SortOption.SongDuration -> sortedByDescending { it.durationMs }
    SortOption.SongDurationAsc -> sortedBy { it.durationMs }
    else -> this
}

internal fun Music.matchesShelfFilter(query: String): Boolean =
    query.isBlank() || matchesWords(query, title, subtitle, album)

internal fun List<Music>.filterShelfItems(query: String): List<Music> {
    val trimmed = query.trim()
    return if (trimmed.isBlank()) this else filter { it.matchesShelfFilter(trimmed) }
}

internal fun filterDownloadEntries(
    collections: Collection<CollectionProgress>,
    query: String,
): List<CollectionProgress> {
    val trimmed = query.trim()
    return collections
        .sortedBy { it.collection.item.title.lowercase() }
        .filter { entry ->
            entry.collection.item.matchesShelfFilter(trimmed) ||
                (trimmed.isNotBlank() && entry.collection.tracks.any { it.matchesShelfFilter(trimmed) })
        }
}
