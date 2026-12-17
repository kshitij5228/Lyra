package app.lyra.music.ui.screens.primary

import app.lyra.music.data.Music
import app.lyra.music.data.MusicKind
import app.lyra.music.data.model.LibraryTabId
import app.lyra.music.data.model.SortOption
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LyraShelfStateTest {

    @Test
    fun `mapRequestedTabToShelfTarget preserves all legacy library tab routes across Spotify and Guest modes`() {
        assertNull(mapRequestedTabToShelfTarget(null, spotifyEnabled = true))

        val playlists = mapRequestedTabToShelfTarget(LibraryTabId.PLAYLISTS.storageKey, spotifyEnabled = false)!!
        assertEquals(LyraShelfMode.COLLECTIONS, playlists.mode)
        assertEquals(LyraCollectionFilter.PLAYLISTS, playlists.collectionFilter)

        val likedSpotify = mapRequestedTabToShelfTarget(LibraryTabId.LIKED.storageKey, spotifyEnabled = true)!!
        assertEquals(LyraShelfMode.TRACKS, likedSpotify.mode)
        assertEquals(LyraTracksScope.LIKED, likedSpotify.tracksScope)

        val likedGuest = mapRequestedTabToShelfTarget(LibraryTabId.LIKED.storageKey, spotifyEnabled = false)!!
        assertEquals(LyraShelfMode.TRACKS, likedGuest.mode)
        assertEquals(LyraTracksScope.LOCAL, likedGuest.tracksScope)

        val downloads = mapRequestedTabToShelfTarget(LibraryTabId.DOWNLOADS.storageKey, spotifyEnabled = true)!!
        assertEquals(LyraShelfMode.OFFLINE_FILES, downloads.mode)
    }

    @Test
    fun `availableCollectionFilters omits Albums and Artists in guest mode`() {
        val guest = availableCollectionFilters(spotifyEnabled = false)
        assertFalse(LyraCollectionFilter.ALBUMS in guest)
        assertFalse(LyraCollectionFilter.ARTISTS in guest)
        assertTrue(LyraCollectionFilter.PLAYLISTS in guest)
        assertTrue(LyraCollectionFilter.LOCAL_SHARED in guest)

        assertEquals(LyraCollectionFilter.entries, availableCollectionFilters(spotifyEnabled = true))
    }

    @Test
    fun `sortedByOption and filterShelfItems preserve deterministic collection ordering and filtering`() {
        val items = listOf(
            Music("1", "Zebra", "Artist Beta", MusicKind.Album, note = "2020"),
            Music("2", "Alpha", "Artist Gamma", MusicKind.Album, note = "2024"),
            Music("3", "Middle", "Artist Alpha", MusicKind.Album, note = "2018"),
        )
        assertEquals(listOf("2", "3", "1"), items.sortedByOption(SortOption.AlbumTitleAZ).map(Music::id))
        assertEquals(listOf("3", "1", "2"), items.sortedByOption(SortOption.AlbumArtist).map(Music::id))
        assertEquals(listOf("2", "1", "3"), items.sortedByOption(SortOption.AlbumReleaseYear).map(Music::id))

        assertEquals(listOf("1"), items.filterShelfItems("zebra").map(Music::id))
        assertEquals(listOf("2", "3"), items.filterShelfItems("alpha artist").map(Music::id))
        assertEquals(listOf("2"), items.filterShelfItems("gamma alpha").map(Music::id))

        assertTrue(
            sortOptionsForShelfContext(LyraShelfMode.TRACKS, LyraCollectionFilter.ALL, LyraTracksScope.LOCAL).isNotEmpty(),
        )
        assertTrue(
            sortOptionsForShelfContext(LyraShelfMode.TRACKS, LyraCollectionFilter.ALL, LyraTracksScope.LIKED).isEmpty(),
        )
    }
}
