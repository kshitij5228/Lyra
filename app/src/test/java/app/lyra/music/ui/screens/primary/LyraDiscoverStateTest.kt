package app.lyra.music.ui.screens.primary

import app.lyra.music.data.Music
import app.lyra.music.data.MusicKind
import app.lyra.music.data.recommendations.YouTubeExploreCategory
import app.lyra.music.data.recommendations.YouTubeExploreSection
import app.lyra.music.data.recommendations.YouTubeHomeShelf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LyraDiscoverStateTest {

    @Test
    fun `partitionDiscoverCatalog separates charts from index and keeps only real editorial shelves`() {
        val chartA = YouTubeExploreCategory(title = "Top Songs", browseId = "FEmusic_charts_1", imageUrl = "https://art/1")
        val chartB = YouTubeExploreCategory(title = "Trending Videos", browseId = "FEmusic_charts_2")
        val moodFocus = YouTubeExploreCategory(title = "Focus", browseId = "cat_focus", imageUrl = "https://art/focus")
        val moodChill = YouTubeExploreCategory(title = "Chill", browseId = "cat_chill")

        val sections = listOf(
            YouTubeExploreSection("Charts", listOf(chartA, chartB, chartA)),
            YouTubeExploreSection("Moods & genres", listOf(moodFocus, moodChill)),
        )
        val shelves = listOf(
            YouTubeHomeShelf("New releases", listOf(Music("a1", "Album 1", "Artist 1", MusicKind.Album))),
            YouTubeHomeShelf("Quick picks", listOf(Music("t1", "Song 1", "Artist 1", MusicKind.Track))),
        )

        val layout = partitionDiscoverCatalog(sections, shelves)
        assertEquals(listOf(chartA, chartB), layout.rankedCategories)
        assertEquals(moodFocus, layout.featuredCategory)
        assertEquals(listOf(moodFocus, moodChill), layout.featuredCategories)
        assertEquals(listOf("New releases"), layout.editorialShelves.map(YouTubeHomeShelf::title))
        assertEquals(listOf("Moods & genres"), layout.indexSections.map(YouTubeExploreSection::title))
    }

    @Test
    fun `partitionDiscoverCatalog returns empty structure when backend has no sections`() {
        val empty = partitionDiscoverCatalog(emptyList(), emptyList())
        assertNull(empty.featuredCategory)
        assertTrue(empty.rankedCategories.isEmpty())
        assertTrue(empty.editorialShelves.isEmpty())
        assertTrue(empty.indexSections.isEmpty())
    }

    @Test
    fun `partitionDiscoverCatalog exposes real image categories for featured rotation`() {
        val chill = YouTubeExploreCategory("Chill", "chill", "https://art/chill")
        val focus = YouTubeExploreCategory("Focus", "focus", "https://art/focus")
        val layout = partitionDiscoverCatalog(
            sections = listOf(YouTubeExploreSection("Moods", listOf(chill, focus))),
            personalizedShelves = emptyList(),
        )

        assertEquals(listOf(chill, focus), layout.featuredCategories)
        assertEquals(chill, layout.featuredCategory)
    }

    @Test
    fun `discover rotates real shelves and prefers content matching the active mood`() {
        val chill = YouTubeHomeShelf(
            "Chill mixes",
            listOf(Music("p1", "Quiet evenings", "Chill playlist", MusicKind.Playlist)),
        )
        val energy = YouTubeHomeShelf(
            "Workout picks",
            listOf(Music("p2", "Power run", "Energy playlist", MusicKind.Playlist)),
        )

        assertEquals(listOf(chill), selectDiscoverEditorialShelves(listOf(chill, energy), "Chill", 1, limit = 1))
        assertEquals(listOf(energy), selectDiscoverEditorialShelves(listOf(chill, energy), "Unknown mood", 1, limit = 1))
    }

    @Test
    fun `resolveExploreCategoryByKey and formatRankedIndex behave deterministically`() {
        val cat = YouTubeExploreCategory("Ambient", "b1", "p1")
        assertEquals(cat, resolveExploreCategoryByKey(cat, emptyList(), cat.key))
        assertEquals(cat, resolveExploreCategoryByKey(null, listOf(YouTubeExploreSection("All", listOf(cat))), cat.key))
        assertNull(resolveExploreCategoryByKey(cat, emptyList(), null))
        assertEquals("01", formatRankedIndex(0))
        assertEquals("06", formatRankedIndex(5))
    }
}
