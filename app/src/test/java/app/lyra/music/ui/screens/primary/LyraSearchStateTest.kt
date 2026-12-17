package app.lyra.music.ui.screens.primary

import app.lyra.music.SearchSource
import app.lyra.music.data.Music
import app.lyra.music.data.MusicKind
import app.lyra.music.data.model.SearchFilterType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LyraSearchStateTest {

    private fun track(id: String) = Music(id, "Track $id", "Artist", MusicKind.Track)
    private fun album(id: String) = Music(id, "Album $id", "Artist", MusicKind.Album)
    private fun artist(id: String) = Music(id, "Artist $id", "", MusicKind.Artist)

    @Test
    fun `availableSearchSources only includes spotify and addons when enabled`() {
        val basic = availableSearchSources(spotifyEnabled = false, addonsEnabled = false)
        assertEquals(
            listOf(SearchSource.All, SearchSource.YouTubeMusic, SearchSource.Local),
            basic,
        )
        assertFalse(SearchSource.Spotify in basic)
        assertFalse(SearchSource.Addons in basic)

        val full = availableSearchSources(spotifyEnabled = true, addonsEnabled = true)
        assertTrue(SearchSource.Spotify in full)
        assertTrue(SearchSource.Addons in full)
    }

    @Test
    fun `filterSearchResults narrows items cleanly by SearchFilterType`() {
        val mixed = listOf(track("t1"), album("a1"), artist("ar1"), track("t2"))
        assertEquals(4, filterSearchResults(mixed, SearchFilterType.ALL).size)
        assertEquals(listOf("t1", "t2"), filterSearchResults(mixed, SearchFilterType.SONGS).map(Music::id))
        assertEquals(listOf("a1"), filterSearchResults(mixed, SearchFilterType.ALBUMS).map(Music::id))
        assertEquals(listOf("ar1"), filterSearchResults(mixed, SearchFilterType.ARTISTS).map(Music::id))
        assertTrue(filterSearchResults(mixed, SearchFilterType.PLAYLISTS).isEmpty())
    }

    @Test
    fun `partitionSearchResults extracts top match only when ALL filter is active`() {
        val results = listOf(track("t1"), album("a1"), artist("ar1"))

        val allPartition = partitionSearchResults(results, SearchFilterType.ALL)
        assertEquals("t1", allPartition.topMatch?.id)
        assertEquals(listOf("a1", "ar1"), allPartition.listItems.map(Music::id))

        val tracksOnly = partitionSearchResults(listOf(track("t1"), track("t2")), SearchFilterType.SONGS)
        assertNull(tracksOnly.topMatch)
        assertEquals(2, tracksOnly.listItems.size)
    }
}
