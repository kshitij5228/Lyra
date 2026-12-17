package app.lyra.music.ui.state

import app.lyra.music.Discovery
import app.lyra.music.LibraryUi
import app.lyra.music.SearchSource
import app.lyra.music.config.BrandConfig
import app.lyra.music.data.spotify.HomeLibrary
import app.lyra.music.data.LocalPlaylist
import app.lyra.music.data.Music
import app.lyra.music.data.MusicKind
import app.lyra.music.data.spotify.SpotifyUserProfile
import app.lyra.music.data.youtube.YouTubeAccountInfo
import app.lyra.music.data.youtube.YouTubePodcastShelf
import app.lyra.music.data.youtube.YouTubePodcastShow
import app.lyra.music.playback.DownloadedTrack
import app.lyra.music.ui.screens.settings.formatSize
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class LyraStateFacadesTest {

    @Test
    fun `discovery snapshot maps search state and preserves immutable recent searches`() {
        val track = Music(
            id = "ytm:track:abc",
            title = "Midnight Sketch",
            subtitle = "Artist A",
            kind = MusicKind.Track,
        )
        val recentItem = Music(
            id = "spotify:album:123",
            title = "Paper Editions",
            subtitle = "Artist B",
            kind = MusicKind.Album,
        )
        val discovery = Discovery(
            query = "midnight",
            loading = false,
            results = listOf(track),
            nextPage = "cursor_2",
            spotifyEnabled = false,
            source = SearchSource.Spotify,
            addonsEnabled = true,
        )

        val snapshot = discovery.toLyraDiscoverySnapshot(listOf(recentItem))

        assertEquals("midnight", snapshot.query)
        assertEquals(SearchSource.Spotify, snapshot.selectedSource)
        assertEquals(SearchSource.All, snapshot.activeSource)
        assertTrue(snapshot.searchHasMore)
        assertEquals(1, snapshot.searchResults.size)
        assertEquals("Midnight Sketch", snapshot.searchResults.first().title)
        assertEquals(1, snapshot.recentSearches.size)
        assertEquals("Paper Editions", snapshot.recentSearches.first().title)
    }

    @Test
    fun `library summary combines local youtube and spotify playlists with liked floor`() {
        val homeLib = HomeLibrary(
            playlists = listOf(Music("spotify:playlist:1", "SpotMix", "", MusicKind.Playlist)),
            albums = listOf(Music("spotify:album:1", "Album1", "", MusicKind.Album)),
            artists = listOf(Music("spotify:artist:1", "Artist1", "", MusicKind.Artist)),
            savedTracks = emptyList(),
            savedTrackCount = 12,
        )
        val localPlaylist = LocalPlaylist(
            id = "local:playlist:1",
            name = "Desk",
            tracks = listOf(Music("local:1", "T1", "A1", MusicKind.Track)),
        )
        val ytPlaylists = listOf(Music("ytm:playlist:1", "YTM1", "", MusicKind.Playlist))
        val downloads = mapOf(
            "ytm:track:1" to DownloadedTrack(
                track = Music("ytm:track:1", "T1", "A1", MusicKind.Track, durationMs = 180_000),
                isComplete = true,
                percent = 1f,
                bytes = 1024L,
                totalBytes = 1024L,
            ),
        )

        val summary = buildLyraLibrarySummary(
            libraryUi = LibraryUi(content = homeLib, loading = false, error = null),
            localPlaylists = listOf(localPlaylist),
            youTubePlaylists = ytPlaylists,
            localTracks = listOf(Music("local:2", "L2", "A2", MusicKind.Track)),
            favorites = setOf("spotify:track:x", "spotify:track:y"),
            downloads = downloads,
            pins = listOf(Music("spotify:album:1", "Album1", "", MusicKind.Album)),
        )

        assertEquals(3, summary.playlistCount)
        assertEquals(1, summary.savedAlbumCount)
        assertEquals(1, summary.followedArtistCount)
        assertEquals(12, summary.likedTrackCount)
        assertEquals(1, summary.localTrackCount)
        assertEquals(1, summary.downloadedTrackCount)
        assertEquals(1, summary.pinCount)
        assertFalse(summary.isLoading)
    }

    @Test
    fun `account status snapshot reads BrandConfig endpoints and enforces disabled analytics`() {
        val endpoints = BrandConfig.BackendEndpoints(
            environment = BrandConfig.Environment.PROD,
            apiBaseUrl = "https://lyra.example.com",
            jamWsBaseUrl = "wss://lyra.example.com/api/jam",
        )
        val status = buildLyraAccountStatus(
            spotifyConnected = true,
            spotifyProfile = SpotifyUserProfile(username = "u1", displayName = "Kshitij", imageUrl = null),
            youtubeAccount = YouTubeAccountInfo(name = "YouTube Listener", handle = "@yt", photoUrl = null),
            guestMode = false,
            isOnline = true,
            endpoints = endpoints,
        )

        assertTrue(status.spotifyConnected)
        assertEquals("Kshitij", status.spotifyDisplayName)
        assertTrue(status.youtubeConnected)
        assertEquals("YouTube Listener", status.youtubeDisplayName)
        assertTrue(status.jamConfigured)
        assertEquals("prod", status.environmentKey)
        assertFalse(status.analyticsEnabled)
    }

    @Test
    fun `podcast directory delegate forwards search and show lookups cleanly`() = runBlocking {
        val showItem = Music(
            id = "ytm:podcast:MPRE_show_1",
            title = "Studio Notes",
            subtitle = "LYRA",
            kind = MusicKind.Album,
        )
        val shelf = YouTubePodcastShelf(title = "Top Shows", items = listOf(showItem), episodes = false)
        val expectedShow = YouTubePodcastShow(
            item = showItem,
            episodes = emptyList(),
        )
        var capturedQuery = ""
        var capturedBrowseId = ""
        val delegate = PodcastDirectoryDelegate(
            searchFn = { query ->
                capturedQuery = query
                listOf(shelf)
            },
            showFn = { browseId ->
                capturedBrowseId = browseId
                expectedShow
            },
        )

        val shelves = delegate.search("studio")
        val show = delegate.show("MPRE_show_1")

        assertEquals("studio", capturedQuery)
        assertEquals("MPRE_show_1", capturedBrowseId)
        assertEquals(listOf(shelf), shelves)
        assertEquals(expectedShow, show)
    }

    @Test
    fun `podcast directory delegate propagates CancellationException instead of swallowing it`() = runBlocking {
        val delegate = PodcastDirectoryDelegate(
            searchFn = { throw CancellationException("cancelled query") },
            showFn = { throw CancellationException("cancelled show") },
        )

        try {
            delegate.search("query")
            fail("Expected CancellationException from search")
        } catch (_: CancellationException) {
            // expected
        }

        try {
            delegate.show("browse")
            fail("Expected CancellationException from show")
        } catch (_: CancellationException) {
            // expected
        }
    }

    @Test
    fun `track search delegate forwards source queries and propagates CancellationException`() = runBlocking {
        val sample = Music("ytm:track:t1", "Signal", "Artist", MusicKind.Track)
        var capturedQuery = ""
        var capturedSource = ""
        val delegate = TrackSearchDelegate(
            searchFn = { query, source ->
                capturedQuery = query
                capturedSource = source
                listOf(sample)
            },
        )

        val found = delegate.searchTracks("Signal", LyraDiscoveryActions.SOURCE_YOUTUBE)

        assertEquals("Signal", capturedQuery)
        assertEquals(LyraDiscoveryActions.SOURCE_YOUTUBE, capturedSource)
        assertEquals(listOf(sample), found)

        val cancellingDelegate = TrackSearchDelegate(
            searchFn = { _, _ ->
                throw CancellationException("aborted track search")
            },
        )
        try {
            cancellingDelegate.searchTracks("q", LyraDiscoveryActions.SOURCE_SPOTIFY)
            fail("Expected CancellationException from searchTracks")
        } catch (_: CancellationException) {
            // expected
        }
    }

    @Test
    fun `formatSize formats binary units in English without French octets branch`() {
        val previous = Locale.getDefault()
        try {
            Locale.setDefault(Locale.FRANCE)
            assertEquals("12 KB", formatSize(12L * 1024L))
            assertEquals("4 MB", formatSize(4L shl 20))
            val gbFormatted = formatSize(3L shl 29)
            assertTrue("Expected GB unit, got '$gbFormatted'", gbFormatted.endsWith(" GB"))
            assertFalse("Unexpected French unit in '$gbFormatted'", gbFormatted.endsWith(" Go"))
        } finally {
            Locale.setDefault(previous)
        }
    }

    @Test
    fun `account status snapshot reflects guest and offline states accurately`() {
        val guestOffline = buildLyraAccountStatus(
            spotifyConnected = false,
            spotifyProfile = null,
            youtubeAccount = null,
            guestMode = true,
            isOnline = false,
            endpoints = BrandConfig.BackendEndpoints(
                environment = BrandConfig.Environment.DEV,
                apiBaseUrl = "",
                jamWsBaseUrl = "",
            ),
        )

        assertFalse(guestOffline.spotifyConnected)
        assertFalse(guestOffline.youtubeConnected)
        assertTrue(guestOffline.guestMode)
        assertFalse(guestOffline.isOnline)
        assertEquals("dev", guestOffline.environmentKey)
        assertFalse(guestOffline.analyticsEnabled)
    }

    @Test
    fun `library summary handles loading error and empty collections cleanly`() {
        val summary = buildLyraLibrarySummary(
            libraryUi = LibraryUi(content = null, loading = true, error = "Network timeout"),
            localPlaylists = emptyList(),
            youTubePlaylists = emptyList(),
            localTracks = emptyList(),
            favorites = setOf("track_1", "track_2", "track_3"),
            downloads = emptyMap(),
            pins = emptyList(),
        )

        assertEquals(0, summary.playlistCount)
        assertEquals(3, summary.likedTrackCount)
        assertTrue(summary.isLoading)
        assertEquals("Network timeout", summary.error)
        assertTrue(summary.pins.isEmpty())
    }
}
