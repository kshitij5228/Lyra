package app.lyra.music.ui.screens.primary

import app.lyra.music.R
import app.lyra.music.data.HistoryEntry
import app.lyra.music.data.recommendations.HomeRecommendationPick
import app.lyra.music.data.recommendations.HomeRecommendationType
import app.lyra.music.data.Music
import app.lyra.music.data.MusicKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LyraListenStateTest {

    private fun track(id: String, title: String = "Track $id") = Music(
        id = id,
        title = title,
        subtitle = "Artist $id",
        kind = MusicKind.Track,
        durationMs = 185_000,
    )

    private fun playlist(id: String, title: String = "Playlist $id") = Music(
        id = id,
        title = title,
        subtitle = "Curated",
        kind = MusicKind.Playlist,
    )

    @Test
    fun `selectListenHeroHighlight uses real recommendations first and returns null when empty`() {
        assertNull(selectListenHeroHighlight(emptyList(), emptyList(), emptyList()))

        val latestAlbum = Music(id = "alb1", title = "Night Archive", subtitle = "Artist A", kind = MusicKind.Album)
        val station = playlist("ytm:playlist:RDTMAK1", "My Supermix")
        val picks = listOf(
            HomeRecommendationPick(item = station, type = HomeRecommendationType.PERSONAL_STATION),
            HomeRecommendationPick(item = latestAlbum, type = HomeRecommendationType.LATEST_RELEASE),
        )

        val heroFromPick = selectListenHeroHighlight(picks, listOf(track("t1")), listOf(playlist("p1")))
        assertNotNull(heroFromPick)
        assertEquals("ytm:playlist:RDTMAK1", heroFromPick!!.item.id)
        assertEquals(R.string.lyra_listen_featured_station, heroFromPick.eyebrowResId)
        assertTrue(heroFromPick.isPlayableDirect)

        val releaseOnlyHero = selectListenHeroHighlight(
            listOf(HomeRecommendationPick(item = latestAlbum, type = HomeRecommendationType.LATEST_RELEASE)),
            emptyList(),
            emptyList(),
        )
        assertNotNull(releaseOnlyHero)
        assertEquals(R.string.lyra_listen_featured_release, releaseOnlyHero!!.eyebrowResId)
        assertFalse(releaseOnlyHero.isPlayableDirect)

        val recentHero = selectListenHeroHighlight(emptyList(), listOf(track("t9")), listOf(playlist("p1")))
        assertEquals("t9", recentHero!!.item.id)
        assertEquals(R.string.lyra_listen_resume_recent, recentHero.eyebrowResId)
    }

    @Test
    fun `listen hero rotates through real recommendations then recent and pinned items`() {
        val first = playlist("p1", "First station")
        val second = playlist("p2", "Second station")
        val picks = listOf(
            HomeRecommendationPick(item = first, type = HomeRecommendationType.MOOD),
            HomeRecommendationPick(item = second, type = HomeRecommendationType.PERSONAL_STATION),
        )

        val highlights = buildListenHeroHighlights(picks, listOf(track("t1")), listOf(playlist("p3")))

        assertEquals(listOf("p2", "p1", "t1", "p3"), highlights.map { it.item.id })
        assertEquals("p2", selectListenHeroHighlight(picks, emptyList(), emptyList(), rotationIndex = 0)!!.item.id)
        assertEquals("p1", selectListenHeroHighlight(picks, emptyList(), emptyList(), rotationIndex = 1)!!.item.id)
    }

    @Test
    fun `buildRecentListeningFeed filters non-tracks and deduplicates preserving order`() {
        val feed = buildRecentListeningFeed(
            recent = listOf(playlist("p1"), track("t1"), track("t2")),
            spotifyHistory = listOf(track("t2"), track("t3")),
            recordedHistory = listOf(HistoryEntry(track = track("t4"), playedAt = 100L)),
            youtubeRecent = listOf(track("t1"), track("t5")),
            limit = 4,
        )
        assertEquals(listOf("t1", "t2", "t3", "t4"), feed.map(Music::id))
    }

    @Test
    fun `orderItemsByEncodedIds respects custom ordering and appends unseen items`() {
        val items = listOf(track("a"), track("b"), track("c"), track("d"))
        val encoded = encodeIdOrder(listOf("c", "a"))
        assertEquals(listOf("c", "a"), decodeIdOrder(encoded))

        val sorted = orderItemsByEncodedIds(items, encoded)
        assertEquals(listOf("c", "a", "b", "d"), sorted.map(Music::id))
    }

    @Test
    fun `greeting and duration formatting produce expected time brackets`() {
        assertEquals(R.string.lyra_greeting_morning, lyraGreetingResId(8))
        assertEquals(R.string.lyra_greeting_afternoon, lyraGreetingResId(14))
        assertEquals(R.string.lyra_greeting_evening, lyraGreetingResId(19))
        assertEquals(R.string.lyra_greeting_night, lyraGreetingResId(1))
        assertEquals("03:05", lyraFormatDurationCompact(185_000))
        assertEquals("1:01:05", lyraFormatDurationCompact(3_665_000))
        assertNull(lyraFormatDurationCompact(0))
    }

    @Test
    fun `mood scenery rotates through matching bundled landscapes and lists rotate safely`() {
        assertEquals(R.drawable.lyra_discover_forest, lyraSceneryResId("Chill", 0))
        assertEquals(R.drawable.lyra_listen_scenery, lyraSceneryResId("Chill", 1))
        assertEquals(R.drawable.lyra_scenery_coast, lyraSceneryResId("Energy", 0))
        assertEquals(R.drawable.lyra_scenery_moonlight, lyraSceneryResId("Feeling blue", 0))
        assertEquals(listOf("b", "c", "a"), lyraRotateItems(listOf("a", "b", "c"), 1))
        assertEquals(listOf("a"), lyraRotateItems(listOf("a"), 10))
    }
}
