package app.lyra.music.ui.navigation

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import app.lyra.music.data.Music
import app.lyra.music.data.MusicKind
import app.lyra.music.data.preferences.AppSettings
import app.lyra.music.data.youtube.YTM_PODCAST_PREFIX
import java.net.URLDecoder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LyraNavigationTest {

    @Test
    fun `five primary LYRA tabs map cleanly in editorial order`() {
        assertEquals(
            listOf(LyraTab.LISTEN, LyraTab.DISCOVER, LyraTab.SEARCH, LyraTab.JAM, LyraTab.SHELF),
            LyraTab.entries,
        )
        assertEquals(Screen.Home.route, LyraTab.LISTEN.route)
        assertEquals(Screen.Explore.route, LyraTab.DISCOVER.route)
        assertEquals(Screen.Search.route, LyraTab.SEARCH.route)
        assertEquals(Screen.Jam.route, LyraTab.JAM.route)
        assertEquals(Screen.Library.route, LyraTab.SHELF.route)
    }

    @Test
    fun `forRoute resolves top-level routes and folds podcasts into discover`() {
        assertEquals(LyraTab.LISTEN, LyraTab.forRoute(Screen.Home.route))
        assertEquals(LyraTab.DISCOVER, LyraTab.forRoute(Screen.Explore.route))
        assertEquals(LyraTab.DISCOVER, LyraTab.forRoute(Screen.Podcasts.route))
        assertEquals(LyraTab.SEARCH, LyraTab.forRoute(Screen.Search.route))
        assertEquals(LyraTab.JAM, LyraTab.forRoute(Screen.Jam.route))
        assertEquals(LyraTab.SHELF, LyraTab.forRoute(Screen.Library.route))
        assertNull(LyraTab.forRoute("settings"))
        assertNull(LyraTab.forRoute(null))
    }

    @Test
    fun `isTopLevelRoute treats only five LYRA tabs plus podcasts bridge as top-level`() {
        assertTrue(LyraTab.isTopLevelRoute(LyraTab.LISTEN.route))
        assertTrue(LyraTab.isTopLevelRoute(LyraTab.DISCOVER.route))
        assertTrue(LyraTab.isTopLevelRoute(Screen.Podcasts.route))
        assertTrue(LyraTab.isTopLevelRoute(LyraTab.SEARCH.route))
        assertTrue(LyraTab.isTopLevelRoute(LyraTab.JAM.route))
        assertTrue(LyraTab.isTopLevelRoute(LyraTab.SHELF.route))
        assertFalse(LyraTab.isTopLevelRoute("settings"))
        assertFalse(LyraTab.isTopLevelRoute("album/123"))
        assertFalse(LyraTab.isTopLevelRoute(null))
    }

    @Test
    fun `startRouteForPreference preserves default tab setting including podcasts bridge`() {
        assertEquals(LyraTab.LISTEN.route, LyraTab.startRouteForPreference(AppSettings.TAB_HOME))
        assertEquals(LyraTab.DISCOVER.route, LyraTab.startRouteForPreference(AppSettings.TAB_EXPLORE))
        assertEquals(Screen.Podcasts.route, LyraTab.startRouteForPreference(AppSettings.TAB_PODCASTS))
        assertEquals(LyraTab.SEARCH.route, LyraTab.startRouteForPreference(AppSettings.TAB_SEARCH))
        assertEquals(LyraTab.SHELF.route, LyraTab.startRouteForPreference(AppSettings.TAB_LIBRARY))
        assertEquals(LyraTab.LISTEN.route, LyraTab.startRouteForPreference("unexpected"))
    }

    @Test
    fun `shouldShowNavigationChrome hides chrome when search is focused or on detail routes`() {
        assertTrue(LyraTab.shouldShowNavigationChrome(LyraTab.LISTEN.route, isSearchFocused = false))
        assertTrue(LyraTab.shouldShowNavigationChrome(Screen.Podcasts.route, isSearchFocused = false))
        assertTrue(LyraTab.shouldShowNavigationChrome(LyraTab.SEARCH.route, isSearchFocused = false))
        assertFalse(LyraTab.shouldShowNavigationChrome(LyraTab.SEARCH.route, isSearchFocused = true))
        assertFalse(LyraTab.shouldShowNavigationChrome("settings", isSearchFocused = false))
        assertFalse(LyraTab.shouldShowNavigationChrome(null, isSearchFocused = false))
    }

    @Test
    fun `transitions disable motion when reducedMotion is enabled or targeting web auth screens`() {
        val reduced = LyraNavTransitions(reducedMotion = true, forwardSign = 1, tabLiftPx = 24, detailShiftPx = 48)
        assertEquals(EnterTransition.None, reduced.enter(LyraTab.LISTEN.route, "settings"))
        assertEquals(ExitTransition.None, reduced.exit(LyraTab.LISTEN.route, "settings"))

        val active = LyraNavTransitions(reducedMotion = false, forwardSign = 1, tabLiftPx = 24, detailShiftPx = 48)
        assertEquals(EnterTransition.None, active.enter(LyraTab.LISTEN.route, Screen.GoogleSignIn.route))
        assertEquals(ExitTransition.None, active.exit(Screen.GoogleSignIn.route, LyraTab.LISTEN.route))

        assertNotEquals(EnterTransition.None, active.enter(LyraTab.LISTEN.route, LyraTab.DISCOVER.route))
        assertNotEquals(ExitTransition.None, active.exit(LyraTab.LISTEN.route, LyraTab.DISCOVER.route))
        assertNotEquals(EnterTransition.None, active.enter(LyraTab.LISTEN.route, "settings", isPop = false))
        assertNotEquals(ExitTransition.None, active.exit("settings", LyraTab.LISTEN.route, isPop = true))
    }

    @Test
    fun `detail and convert routes encode arguments for safe round-trip decoding`() {
        val rawPlaylistId = "spotify:playlist:mix/42+test"
        val playlistRoute = Screen.PlaylistDetail.createRoute(rawPlaylistId)
        val encodedPlaylistArg = playlistRoute.removePrefix("playlist_detail/")
        assertEquals(rawPlaylistId, URLDecoder.decode(encodedPlaylistArg, "UTF-8"))

        val rawBrowseId = "MPRE/show+1=2"
        val podcastRoute = Screen.PodcastDetail.createRoute(rawBrowseId)
        val encodedBrowseArg = podcastRoute.removePrefix("podcast_detail/")
        assertEquals(rawBrowseId, URLDecoder.decode(encodedBrowseArg, "UTF-8"))

        val convertRoute = Screen.Convert.createRoute(rawPlaylistId, "youtube")
        val convertParts = convertRoute.removePrefix("convert/").split("/")
        assertEquals(2, convertParts.size)
        assertEquals(rawPlaylistId, URLDecoder.decode(convertParts[0], "UTF-8"))
        assertEquals("youtube", convertParts[1])

        assertEquals("album_detail/77", Screen.AlbumDetail.createRoute(77L))
        assertEquals("artist_detail/88", Screen.ArtistDetail.createRoute(88L))
        assertEquals("settings_category/audio", Screen.SettingsCategory.createRoute("audio"))
    }

    @Test
    fun `resolveMusicNavigationTarget maps every MusicKind cleanly without PlayerViewModel`() {
        val album = Music("spotify:album:10", "Album", "Artist", MusicKind.Album)
        val artist = Music("spotify:artist:20", "Artist", "", MusicKind.Artist)
        val playlist = Music("spotify:playlist:abc/1", "Playlist", "", MusicKind.Playlist)
        val podcast = Music("${YTM_PODCAST_PREFIX}MPRE_pod_9", "Podcast", "", MusicKind.Playlist)
        val radio = Music("spotify:radio:99", "Radio", "", MusicKind.Radio)
        val track = Music("spotify:track:55", "Song", "Artist", MusicKind.Track)

        assertEquals("album_detail/101", resolveMusicNavigationTarget(album, 101L))
        assertEquals("artist_detail/202", resolveMusicNavigationTarget(artist, 202L))
        assertEquals(Screen.PlaylistDetail.createRoute(playlist.id), resolveMusicNavigationTarget(playlist, 303L))
        assertEquals(Screen.PodcastDetail.createRoute("MPRE_pod_9"), resolveMusicNavigationTarget(podcast, 404L))
        assertEquals(Screen.PlaylistDetail.createRoute(radio.id), resolveMusicNavigationTarget(radio, 505L))
        assertNull(resolveMusicNavigationTarget(track, 606L))
    }

    @Test
    fun `jam route remains a registered primary top-level route preserving chrome invariants`() {
        assertEquals("jam", Screen.Jam.route)
        assertEquals(LyraTab.JAM, LyraTab.forRoute(Screen.Jam.route))
        assertTrue(LyraTab.entries.contains(LyraTab.JAM))
        assertTrue(LyraTab.isTopLevelRoute(Screen.Jam.route))
        assertTrue(LyraTab.shouldShowNavigationChrome(Screen.Jam.route, isSearchFocused = false))
    }
}
