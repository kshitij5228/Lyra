package app.lyra.music

import app.lyra.music.data.LOCAL_PLAYLIST_PREFIX
import app.lyra.music.data.LocalPlaylist
import app.lyra.music.data.Music
import app.lyra.music.data.MusicKind
import app.lyra.music.data.playlist.PlaylistKind
import app.lyra.music.data.playlist.SpotifyPublicPlaylist
import app.lyra.music.data.spotify.CatalogDetail
import app.lyra.music.data.spotify.SpotifyFailure
import app.lyra.music.data.youtube.YTM_PLAYLIST_PREFIX
import app.lyra.music.data.youtube.YTM_TRACK_PREFIX
import app.lyra.music.data.youtube.YouTubePlaylist
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.URI

class PlaylistTransferDelegateTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `conversion start end and targets preserve state transitions`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            var spotifySignedIn = false
            var youtubeSignedIn = true
            val srcTrack = Music("${YTM_TRACK_PREFIX}v1", "Song One", "Artist A", MusicKind.Track, durationMs = 180_000)
            val sourcePlaylist = Music("${YTM_PLAYLIST_PREFIX}PL1", "YT Mix", "", MusicKind.Playlist)

            val delegate = createDelegate(
                scope = scope,
                isSpotifySignedIn = { spotifySignedIn },
                isYouTubeSignedIn = { youtubeSignedIn },
                resolveTracks = { listOf(srcTrack) },
            )

            assertEquals(
                mapOf(PlaylistKind.Spotify to false, PlaylistKind.MultiService to true),
                delegate.conversionTargets(sourcePlaylist),
            )
            spotifySignedIn = true
            assertEquals(
                mapOf(PlaylistKind.Spotify to true, PlaylistKind.MultiService to true),
                delegate.conversionTargets(sourcePlaylist),
            )

            delegate.startConversion(sourcePlaylist, PlaylistKind.MultiService)
            val firstConversion = delegate.conversion.value
            assertNotNull(firstConversion)
            withTimeout(2_000L) {
                firstConversion!!.state.first { it.finished }
            }

            // Re-requesting the same uncreated conversion reuses the active instance.
            delegate.startConversion(sourcePlaylist, PlaylistKind.MultiService)
            assertSame(firstConversion, delegate.conversion.value)

            delegate.endConversion()
            assertNull(delegate.conversion.value)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `csv export and import round trip hydrates spotify tracks and formats imported playlist`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val playlist = Music("spotify:playlist:pl1", "Roadtrip", "", MusicKind.Playlist)
            val track1 = Music("spotify:track:t1", "Track One", "Artist One", MusicKind.Track, imageUrl = "https://img/1.jpg", durationMs = 200_000)
            val track2 = Music("spotify:track:t2", "Track Two", "Artist Two", MusicKind.Track, imageUrl = null, durationMs = 210_000)
            val hydrated2 = track2.copy(imageUrl = "https://img/2.jpg")
            val createdStore = LinkedHashMap<String, LocalPlaylist>()
            val registered = mutableListOf<Music>()
            val messages = mutableListOf<String>()

            val delegate = createDelegate(
                scope = scope,
                isCatalogAvailable = { true },
                isOnline = { true },
                resolveTracks = { if (it.id == playlist.id) listOf(track1, track2) else emptyList() },
                hydrateSpotifyTracks = { ids -> if ("spotify:track:t2" in ids) listOf(hydrated2) else emptyList() },
                createLocalPlaylist = { name, tracks, cover ->
                    LocalPlaylist("${LOCAL_PLAYLIST_PREFIX}imp1", name, tracks, cover).also {
                        createdStore[it.id] = it
                    }
                },
                registerUi = { registered += it },
                showMessage = { messages += it },
            )

            val csv = delegate.exportCsv(playlist)
            val imported = delegate.importCsv(csv, "Roadtrip.csv")

            assertEquals("Roadtrip", imported.title)
            assertEquals(listOf(track1, hydrated2), createdStore[imported.id]?.tracks)
            assertEquals(listOf(imported), registered)
            assertEquals(listOf("imported:Roadtrip:2"), messages)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `csv malformed input and empty playlist fail cleanly without creating playlist`(): Unit = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            var createdCount = 0
            val delegate = createDelegate(
                scope = scope,
                createLocalPlaylist = { name, tracks, cover ->
                    createdCount++
                    LocalPlaylist("${LOCAL_PLAYLIST_PREFIX}x", name, tracks, cover)
                },
            )

            try {
                delegate.importCsv("not,valid,header\nfoo,bar,baz", "bad.csv")
                fail("Expected IllegalArgumentException for malformed CSV")
            } catch (expected: IllegalArgumentException) {
                assertTrue(expected.message?.isNotBlank() == true)
            }

            val emptyCsv = delegate.exportCsv(Music("${LOCAL_PLAYLIST_PREFIX}empty", "Empty", "", MusicKind.Playlist))
            try {
                delegate.importCsv(emptyCsv, "empty.csv")
                fail("Expected IllegalArgumentException for empty CSV playlist")
            } catch (expected: IllegalArgumentException) {
                assertEquals("no_tracks", expected.message)
            }
            assertEquals(0, createdCount)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `resolveSpotifySharedLink prefers catalog hydration falls back to public and propagates cancellation`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            var catalogAvailable = true
            val bareTrack = Music("spotify:track:abc123", "Title", "Artist", MusicKind.Track)
            val hydratedTrack = bareTrack.copy(imageUrl = "https://img/hydrated.jpg")
            val publicTrack = bareTrack.copy(imageUrl = "https://img/public.jpg")
            val albumItem = Music("spotify:album:alb1", "Album", "Artist", MusicKind.Album)

            var hydrateAction: suspend (List<String>) -> List<Music> = { listOf(hydratedTrack) }
            var publicAction: suspend (String) -> Music? = { publicTrack }

            val delegate = createDelegate(
                scope = scope,
                isCatalogAvailable = { catalogAvailable },
                resolveDeepLink = { url ->
                    when {
                        url.contains("album") -> albumItem
                        url.contains("track") -> bareTrack
                        else -> null
                    }
                },
                hydrateSpotifyTracks = { ids -> hydrateAction(ids) },
                readPublicSpotifyTrack = { id -> publicAction(id) },
            )

            assertEquals(albumItem, delegate.resolveSpotifySharedLink("https://open.spotify.com/album/alb1"))
            assertEquals(hydratedTrack, delegate.resolveSpotifySharedLink("https://open.spotify.com/track/abc123"))

            // Catalog fails -> falls back to public read
            hydrateAction = { error("boom") }
            assertEquals(publicTrack, delegate.resolveSpotifySharedLink("https://open.spotify.com/track/abc123"))

            // Both fail while catalog is available -> returns bare item
            publicAction = { null }
            assertEquals(bareTrack, delegate.resolveSpotifySharedLink("https://open.spotify.com/track/abc123"))

            // No catalog & public unavailable -> null
            catalogAvailable = false
            assertNull(delegate.resolveSpotifySharedLink("https://open.spotify.com/track/abc123"))

            // Cancellation must propagate
            catalogAvailable = true
            hydrateAction = { throw CancellationException("cancelled") }
            try {
                delegate.resolveSpotifySharedLink("https://open.spotify.com/track/abc123")
                fail("Expected CancellationException")
            } catch (_: CancellationException) {
            }
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `importLink completes spotify tracks imports youtube playlists and rejects unknown links`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val saved = LinkedHashMap<String, LocalPlaylist>()
            val s1 = Music("spotify:track:s1", "S1", "A1", MusicKind.Track, imageUrl = null)
            val s1Full = s1.copy(imageUrl = "https://img/s1.jpg")
            val y1 = Music("${YTM_TRACK_PREFIX}yt1", "Y1", "YA1", MusicKind.Track)

            val delegate = createDelegate(
                scope = scope,
                isCatalogAvailable = { true },
                isOnline = { true },
                readYouTubePlaylist = { id ->
                    YouTubePlaylist(id, "YT Playlist", "https://yt/cover.jpg", listOf(y1))
                },
                readFullSpotifyDetail = { item ->
                    CatalogDetail(item.copy(title = "Spot Mix", imageUrl = "https://sp/cover.jpg"), listOf(s1))
                },
                hydrateSpotifyTracks = { ids -> if ("spotify:track:s1" in ids) listOf(s1Full) else emptyList() },
                createLocalPlaylist = { name, tracks, cover ->
                    LocalPlaylist("${LOCAL_PLAYLIST_PREFIX}${saved.size + 1}", name, tracks, cover).also {
                        saved[it.id] = it
                    }
                },
            )

            val ytImported = delegate.importLink("https://music.youtube.com/playlist?list=PL_TEST_12345")
            assertEquals("YT Playlist", ytImported.title)
            assertEquals(listOf(y1), saved[ytImported.id]?.tracks)

            val spImported = delegate.importLink("https://open.spotify.com/playlist/37i9dQZF1DXcBWIGoYBM5M")
            assertEquals("Spot Mix", spImported.title)
            assertEquals(listOf(s1Full), saved[spImported.id]?.tracks)

            try {
                delegate.importLink("https://example.com/not-a-playlist")
                fail("Expected IllegalArgumentException for unknown link")
            } catch (expected: IllegalArgumentException) {
                assertEquals("unknown_link", expected.message)
            }
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `thumbnail enrichment updates persisted tracks details and avoids duplicate concurrent runs`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val playlistId = "${LOCAL_PLAYLIST_PREFIX}enrich1"
            val trackMissing = Music("spotify:track:missing1", "No Cover", "Artist", MusicKind.Track, imageUrl = null)
            val updatedTracks = mutableListOf<List<Music>>()
            val detailUpdates = mutableListOf<CatalogDetail>()
            val registered = mutableListOf<Music>()
            var stored = LocalPlaylist(playlistId, "Imported", listOf(trackMissing))
            var thumbLookups = 0

            val delegate = createDelegate(
                scope = scope,
                isCatalogAvailable = { false },
                isOnline = { true },
                readPublicSpotifyPlaylist = { SpotifyPublicPlaylist.Content("Imported", null, listOf(trackMissing)) },
                readPublicTrackThumbnail = { id ->
                    thumbLookups++
                    delay(40L)
                    if (id == trackMissing.id) "https://img/found.jpg" else null
                },
                createLocalPlaylist = { name, tracks, cover ->
                    stored = LocalPlaylist(playlistId, name, tracks, cover)
                    stored
                },
                updateLocalPlaylistTracks = { id, tracks ->
                    assertEquals(playlistId, id)
                    updatedTracks += tracks
                    stored = stored.copy(tracks = tracks)
                },
                getLocalPlaylist = { stored },
                registerUi = { registered += it },
                updateLocalDetail = { id, detail ->
                    assertEquals(playlistId, id)
                    detailUpdates += detail
                },
            )

            delegate.importLink("https://open.spotify.com/playlist/37i9dQZF1DX0XUsuxWHRQd")
            // Duplicate trigger while in-flight must be ignored cleanly.
            delegate.enrichImportedPlaylistThumbnails(playlistId, listOf(trackMissing))

            withTimeout(2_000L) {
                while (detailUpdates.isEmpty()) delay(10L)
            }
            assertEquals(1, thumbLookups)
            assertEquals("https://img/found.jpg", updatedTracks.single().single().imageUrl)
            assertEquals("https://img/found.jpg", detailUpdates.single().tracks.single().imageUrl)
            assertTrue(registered.any { it.id == playlistId })
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `setLocalPlaylistCover persists jpeg and cleans up replaced or cleared internal cover files`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val coversDir = tempFolder.newFolder("playlist-covers")
        val outsideFile = tempFolder.newFile("keep-me.jpg").apply { writeBytes(byteArrayOf(9)) }
        try {
            var storedCover: String? = outsideFile.toURI().toString()
            val delegate = createDelegate(
                scope = scope,
                coversDir = coversDir,
                readLocalPlaylistCover = { storedCover },
                writeLocalPlaylistCover = { _, cover -> storedCover = cover },
            )

            delegate.setLocalPlaylistCover("pl1", byteArrayOf(1, 2, 3))
            val firstCoverUri = storedCover
            assertNotNull(firstCoverUri)
            val firstFile = File(URI(firstCoverUri!!))
            assertTrue(firstFile.exists())
            assertEquals(coversDir, firstFile.parentFile)
            // External file outside coversDir must not be deleted.
            assertTrue(outsideFile.exists())

            // Replacing cover writes a new file and deletes old internal cover.
            delegate.setLocalPlaylistCover("pl1", byteArrayOf(4, 5, 6))
            val secondFile = File(URI(storedCover!!))
            assertTrue(secondFile.exists())
            assertFalse(firstFile.exists())

            // Clearing cover deletes the remaining internal cover.
            delegate.setLocalPlaylistCover("pl1", null)
            assertNull(storedCover)
            assertFalse(secondFile.exists())
        } finally {
            scope.cancel()
        }
    }

    private fun createDelegate(
        scope: CoroutineScope,
        coversDir: File = tempFolder.newFolder(),
        readLocalPlaylistCover: (String) -> String? = { null },
        writeLocalPlaylistCover: (String, String?) -> Unit = { _, _ -> },
        createLocalPlaylist: (String, List<Music>, String?) -> LocalPlaylist = { name, tracks, cover ->
            LocalPlaylist("${LOCAL_PLAYLIST_PREFIX}created", name, tracks, cover)
        },
        updateLocalPlaylistTracks: (String, List<Music>) -> Unit = { _, _ -> },
        getLocalPlaylist: (String) -> LocalPlaylist? = { null },
        createSpotifyPlaylist: suspend (String, List<Music>, Boolean) -> Music = { name, _, _ ->
            Music("spotify:playlist:sp_created", name, "", MusicKind.Playlist)
        },
        addSpotifyPlaylistTracks: suspend (Music, List<Music>) -> Unit = { _, _ -> },
        createYouTubePlaylist: suspend (String, List<Music>, Boolean) -> Music = { name, _, _ ->
            Music("${YTM_PLAYLIST_PREFIX}yt_created", name, "", MusicKind.Playlist)
        },
        isSpotifySignedIn: () -> Boolean = { false },
        isYouTubeSignedIn: () -> Boolean = { false },
        isCatalogAvailable: () -> Boolean = { false },
        isOnline: () -> Boolean = { true },
        resolveTracks: suspend (Music) -> List<Music> = { emptyList() },
        withLocalFiles: (List<Music>) -> List<Music> = { it },
        searchSpotifyTracks: suspend (String) -> List<Music> = {
            if (!isSpotifySignedIn()) throw SpotifyFailure("Sign in to Spotify first.") else emptyList()
        },
        searchYouTubeSongs: suspend (String) -> List<Music> = { emptyList() },
        searchYouTubeVideos: suspend (String) -> List<Music> = { emptyList() },
        youtubeCooldownMs: () -> Long = { 0L },
        readYouTubePlaylist: suspend (String) -> YouTubePlaylist = { YouTubePlaylist(it, "YT", null, emptyList()) },
        readFullSpotifyDetail: suspend (Music) -> CatalogDetail? = { null },
        hydrateSpotifyTracks: suspend (List<String>) -> List<Music> = { emptyList() },
        resolveDeepLink: suspend (String) -> Music? = { null },
        readPublicSpotifyPlaylist: suspend (String) -> SpotifyPublicPlaylist.Content = {
            SpotifyPublicPlaylist.Content("Public", null, emptyList())
        },
        readPublicSpotifyTrack: suspend (String) -> Music? = { null },
        readPublicTrackThumbnail: suspend (String) -> String? = { null },
        registerUi: (Music) -> Unit = {},
        updateLocalDetail: (String, CatalogDetail) -> Unit = { _, _ -> },
        showMessage: (String) -> Unit = {},
    ) = PlaylistTransferDelegate(
        scope = scope,
        coversDir = coversDir,
        readLocalPlaylistCover = readLocalPlaylistCover,
        writeLocalPlaylistCover = writeLocalPlaylistCover,
        createLocalPlaylist = createLocalPlaylist,
        updateLocalPlaylistTracks = updateLocalPlaylistTracks,
        getLocalPlaylist = getLocalPlaylist,
        createSpotifyPlaylist = createSpotifyPlaylist,
        addSpotifyPlaylistTracks = addSpotifyPlaylistTracks,
        createYouTubePlaylist = createYouTubePlaylist,
        isSpotifySignedIn = isSpotifySignedIn,
        isYouTubeSignedIn = isYouTubeSignedIn,
        isCatalogAvailable = isCatalogAvailable,
        isOnline = isOnline,
        resolveTracks = resolveTracks,
        withLocalFiles = withLocalFiles,
        searchSpotifyTracks = searchSpotifyTracks,
        searchYouTubeSongs = searchYouTubeSongs,
        searchYouTubeVideos = searchYouTubeVideos,
        youtubeCooldownMs = youtubeCooldownMs,
        readYouTubePlaylist = readYouTubePlaylist,
        readFullSpotifyDetail = readFullSpotifyDetail,
        hydrateSpotifyTracks = hydrateSpotifyTracks,
        resolveDeepLink = resolveDeepLink,
        readPublicSpotifyPlaylist = readPublicSpotifyPlaylist,
        readPublicSpotifyTrack = readPublicSpotifyTrack,
        readPublicTrackThumbnail = readPublicTrackThumbnail,
        registerUi = registerUi,
        updateLocalDetail = updateLocalDetail,
        showMessage = showMessage,
        noTracksMessage = { "no_tracks" },
        unknownLinkMessage = { "unknown_link" },
        defaultImportName = { "Imported Playlist" },
        importDoneMessage = { title, count -> "imported:$title:$count" },
        ioDispatcher = Dispatchers.Default,
        defaultDispatcher = Dispatchers.Default,
    )
}
