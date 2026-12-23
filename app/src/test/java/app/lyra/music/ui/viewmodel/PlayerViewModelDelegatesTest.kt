package app.lyra.music.ui.viewmodel

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import app.lyra.music.data.Music
import app.lyra.music.data.MusicKind
import app.lyra.music.data.model.Song
import app.lyra.music.data.model.spotifyLongId
import app.lyra.music.data.preferences.AlbumArtPaletteStyle
import app.lyra.music.data.storage.InMemorySharedPreferences
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class PlayerViewModelDelegatesTest {

    @Test
    fun `metadata delegate tracks quality revisions ignores local tracks and evicts LRU above 4000`() {
        val prefs = InMemorySharedPreferences()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val delegate = createMetadataDelegate(prefs, scope)

            val localSong = Song(id = "local:track:1", title = "Local", artist = "A", quality = "FLAC")
            assertEquals("FLAC", delegate.qualityOf(localSong))

            // Local track IDs are never recorded in measuredQuality.
            delegate.recordMeasuredQuality("local:track:1", "320 kbps")
            assertEquals(0, delegate.qualityRevision.value)

            val ytmSong = Song(id = "ytm:track:t1", title = "T1", artist = "A")
            assertNull(delegate.qualityOf(ytmSong))

            delegate.recordMeasuredQuality(ytmSong.id, "256 kbps")
            assertEquals("256 kbps", delegate.qualityOfObserved(ytmSong))
            assertEquals(1, delegate.qualityRevision.value)

            // Duplicate quality for same track does not bump revision.
            delegate.recordMeasuredQuality(ytmSong.id, "256 kbps")
            assertEquals(1, delegate.qualityRevision.value)

            // Populate > 4000 tracks; access t1 midway so t1 stays hot while oldest entry is evicted.
            for (i in 2..2000) {
                delegate.recordMeasuredQuality("ytm:track:t$i", "128 kbps")
            }
            // Touch t1 via qualityOf(ytmSong) -> access-ordered LinkedHashMap moves t1 to MRU.
            assertEquals("256 kbps", delegate.qualityOf(ytmSong))
            for (i in 2001..4005) {
                delegate.recordMeasuredQuality("ytm:track:t$i", "128 kbps")
            }

            assertNull(delegate.qualityOf(Song(id = "ytm:track:t2", title = "T2", artist = "A")))
            assertEquals("256 kbps", delegate.qualityOf(ytmSong))
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `metadata delegate debounces quality persistence and reloads without overwriting live measurements`() = runBlocking {
        val prefs = InMemorySharedPreferences()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val writer = createMetadataDelegate(prefs, scope, qualitySaveDebounceMs = 40L)
            writer.recordMeasuredQuality("spotify:track:s1", "128 kbps")
            writer.recordMeasuredQuality("spotify:track:s2", "320 kbps")

            // Wait past debounce window.
            delay(180L)
            assertTrue(prefs.contains("measured_quality"))

            val reader = createMetadataDelegate(prefs, scope, qualitySaveDebounceMs = 40L)
            // Simulate a fresher live measurement recorded before persisted quality loads.
            reader.recordMeasuredQuality("spotify:track:s1", "LOSSLESS")
            reader.loadPersistedQuality()

            assertEquals("LOSSLESS", reader.qualityOf(Song(id = "spotify:track:s1", title = "S1", artist = "A")))
            assertEquals("320 kbps", reader.qualityOf(Song(id = "spotify:track:s2", title = "S2", artist = "A")))
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `metadata delegate persists playlist sort and deletes key on default`() {
        val prefs = InMemorySharedPreferences()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val delegate = createMetadataDelegate(prefs, scope)
            assertEquals(PlaylistSort.DEFAULT, delegate.playlistSort("pl_1"))

            delegate.setPlaylistSort("pl_1", PlaylistSort.TITLE)
            assertEquals(PlaylistSort.TITLE, delegate.playlistSort("pl_1"))
            assertTrue(prefs.contains("${PlayerViewModel.KEY_PLAYLIST_SORT}pl_1"))

            delegate.setPlaylistSort("pl_1", PlaylistSort.DEFAULT)
            assertEquals(PlaylistSort.DEFAULT, delegate.playlistSort("pl_1"))
            assertFalse(prefs.contains("${PlayerViewModel.KEY_PLAYLIST_SORT}pl_1"))
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `metadata delegate deduplicates album color scheme flows and drops stale active song results`() = runBlocking {
        val prefs = InMemorySharedPreferences()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val schemeCalls = AtomicInteger(0)
            val staleGate = CompletableDeferred<Unit>()
            val firstPair = ColorSchemePair(lightColorScheme(), darkColorScheme())
            val secondPair = ColorSchemePair(lightColorScheme(), darkColorScheme())

            val delegate = createMetadataDelegate(
                prefs = prefs,
                scope = scope,
                generateColorScheme = { uri, _ ->
                    schemeCalls.incrementAndGet()
                    when (uri) {
                        "art://old" -> {
                            staleGate.await()
                            firstPair
                        }
                        else -> secondPair
                    }
                },
                loadTrackRelations = { music ->
                    if (music.id == "spotify:track:cur") {
                        listOf(
                            Music("spotify:album:alb1", "Album 1", "Artist 1", MusicKind.Album),
                            Music("spotify:artist:art1", "Artist 1", "", MusicKind.Artist),
                        )
                    } else {
                        emptyList()
                    }
                },
            )

            // Same URI shares a single generated StateFlow and invokes generator once.
            val f1 = delegate.getAlbumColorSchemeFlow("art://shared") { AlbumArtPaletteStyle.TONAL_SPOT }
            val f2 = delegate.getAlbumColorSchemeFlow("art://shared") { AlbumArtPaletteStyle.TONAL_SPOT }
            assertSame(f1, f2)
            withTimeout(1_000L) {
                f1.first { it != null }
            }
            assertEquals(1, schemeCalls.get())

            // Blank URI never invokes generator.
            val blankFlow = delegate.getAlbumColorSchemeFlow("") { AlbumArtPaletteStyle.TONAL_SPOT }
            assertNull(blankFlow.value)
            assertEquals(1, schemeCalls.get())

            // Simulate song1 -> song2 transition while song1 artwork generation is delayed.
            var activeId = "spotify:track:old"
            var activeArt = "art://old"
            val oldSong = Song(id = activeId, title = "Old", artist = "A", albumArtUriString = activeArt)
            val curSong = Song(id = "spotify:track:cur", title = "Cur", artist = "Artist 1", albumArtUriString = "art://cur")

            delegate.onCurrentSongChanged(oldSong, { AlbumArtPaletteStyle.VIBRANT }, { activeId }, { activeArt })
            activeId = curSong.id
            activeArt = curSong.albumArtUriString!!
            delegate.onCurrentSongChanged(curSong, { AlbumArtPaletteStyle.VIBRANT }, { activeId }, { activeArt })

            withTimeout(1_000L) {
                delegate.activePlayerColorSchemePair.first { it === secondPair }
                delegate.baseSlice.first { it.currentSongAlbum?.id == "spotify:album:alb1" && it.currentSongArtists.size == 1 }
            }
            assertEquals("art://cur", delegate.currentThemedAlbumArtUri.value)

            // Now release stale artwork generation: active scheme must remain secondPair.
            staleGate.complete(Unit)
            delay(40L)
            assertSame(secondPair, delegate.activePlayerColorSchemePair.value)
            assertEquals("art://cur", delegate.currentThemedAlbumArtUri.value)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `metadata delegate navigates to album and artist or toasts for local tracks`() = runBlocking {
        val prefs = InMemorySharedPreferences()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val toasts = mutableListOf<String>()
        val registered = mutableListOf<String>()
        try {
            val delegate = createMetadataDelegate(
                prefs = prefs,
                scope = scope,
                loadTrackRelations = {
                    listOf(
                        Music("spotify:album:alb99", "Album 99", "Art 99", MusicKind.Album),
                        Music("spotify:artist:art77", "Art 99", "", MusicKind.Artist),
                    )
                },
                onRegisterTrack = { registered += it.id },
                onToast = { toasts += it },
            )

            delegate.openAlbumOf(Song(id = "local:track:10", title = "Local", artist = "A"))
            delegate.openArtistOf(Song(id = "local:track:10", title = "Local", artist = "A"))
            assertEquals(listOf("local_no_album", "local_no_artist"), toasts)

            val receivedAlbum = CompletableDeferred<Long>()
            val receivedArtist = CompletableDeferred<Long>()
            val job1 = launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                receivedAlbum.complete(delegate.albumNavigationRequests.first())
            }
            val job2 = launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                receivedArtist.complete(delegate.artistNavigationRequests.first())
            }

            val remoteSong = Song(id = "spotify:track:r1", title = "Remote", artist = "Art 99")
            delegate.openAlbumOf(remoteSong)
            delegate.openArtistOf(remoteSong)

            assertEquals(spotifyLongId("spotify:album:alb99"), withTimeout(1_000L) { receivedAlbum.await() })
            assertEquals(spotifyLongId("spotify:artist:art77"), withTimeout(1_000L) { receivedArtist.await() })
            assertTrue(registered.contains("spotify:album:alb99"))
            assertTrue(registered.contains("spotify:artist:art77"))
            job1.cancel()
            job2.cancel()
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `queue undo delegate manages search history LRU legacy cleanup and persistence`() = runBlocking {
        val prefs = InMemorySharedPreferences()
        prefs.edit().putString("search_history", "legacy query").commit()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val delegate = PlayerQueueUndoDelegate(prefs, scope, ioDispatcher = Dispatchers.Unconfined)
            delegate.loadInitialHistory()
            assertFalse(prefs.contains("search_history"))

            for (i in 1..35) {
                delegate.rememberSearchResult(Music("ytm:track:$i", "Song $i", "Artist", MusicKind.Track))
            }
            assertEquals(30, delegate.searchHistory.value.size)
            assertEquals("ytm:track:35", delegate.searchHistory.value.first().id)

            // Re-remembering an older item promotes it to the top without duplication.
            delegate.rememberSearchResult(Music("ytm:track:10", "Song 10", "Artist", MusicKind.Track))
            assertEquals(30, delegate.searchHistory.value.size)
            assertEquals("ytm:track:10", delegate.searchHistory.value.first().id)
            assertEquals(1, delegate.searchHistory.value.count { it.id == "ytm:track:10" })

            delegate.forgetSearch(Music("ytm:track:10", "Song 10", "Artist", MusicKind.Track))
            assertFalse(delegate.searchHistory.value.any { it.id == "ytm:track:10" })

            // Reload into a fresh delegate verifies persisted state.
            val reloaded = PlayerQueueUndoDelegate(prefs, scope, ioDispatcher = Dispatchers.Unconfined)
            reloaded.loadInitialHistory()
            assertEquals(delegate.searchHistory.value.map { it.id }, reloaded.searchHistory.value.map { it.id })

            delegate.clearSearchHistory()
            assertTrue(delegate.searchHistory.value.isEmpty())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `queue undo delegate handles queue item undo consume timeout and dismiss undo lifecycle`() = runBlocking {
        val prefs = InMemorySharedPreferences()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val delegate = PlayerQueueUndoDelegate(
                uiPrefs = prefs,
                scope = scope,
                ioDispatcher = Dispatchers.Unconfined,
                queueUndoMs = 60L,
                dismissUndoMs = 60L,
            )

            val song = Song(id = "ytm:track:q1", title = "Queue Song", artist = "Artist")
            delegate.recordQueueRemovalForUndo(song, index = 2)
            assertTrue(delegate.uiState.value.showQueueItemUndoBar)
            assertEquals(song, delegate.uiState.value.lastRemovedQueueSong)
            assertEquals(2, delegate.uiState.value.lastRemovedQueueIndex)

            val consumed = delegate.consumeQueueRemoveUndo()
            assertNotNull(consumed)
            assertEquals(song to 2, consumed)
            assertFalse(delegate.uiState.value.showQueueItemUndoBar)
            assertNull(delegate.consumeQueueRemoveUndo())

            // Verify user-queued flag is preserved across undo consume and reset afterward.
            delegate.recordQueueRemovalForUndo(song, index = 1, wasQueued = true)
            val consumedWithFlag = delegate.consumeQueueRemoveUndoWithFlag()
            assertNotNull(consumedWithFlag)
            assertEquals(Triple(song, 1, true), consumedWithFlag)
            assertNull(delegate.consumeQueueRemoveUndoWithFlag())

            // Verify auto-hide after queueUndoMs.
            delegate.recordQueueRemovalForUndo(song, index = 0)
            assertTrue(delegate.uiState.value.showQueueItemUndoBar)
            withTimeout(1_000L) {
                delegate.uiState.first { !it.showQueueItemUndoBar }
            }

            // Mini-player dismiss undo snapshot + consume + auto-hide.
            val dismissedQueue = listOf(Music("ytm:track:q1", "Queue Song", "Artist", MusicKind.Track))
            delegate.recordDismissedPlaylist(dismissedQueue, index = 0, positionMs = 45_000)
            assertTrue(delegate.uiState.value.showDismissUndoBar)
            val snapshot = delegate.consumeDismissUndo()
            assertEquals(Triple(dismissedQueue, 0, 45_000), snapshot)
            assertFalse(delegate.uiState.value.showDismissUndoBar)
            assertNull(delegate.consumeDismissUndo())

            delegate.recordDismissedPlaylist(dismissedQueue, index = 0, positionMs = 12_000)
            assertTrue(delegate.uiState.value.showDismissUndoBar)
            withTimeout(1_000L) {
                delegate.uiState.first { !it.showDismissUndoBar }
            }
            assertNull(delegate.consumeDismissUndo())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `delegates cancel pending debounce and undo timers safely`() = runBlocking {
        val prefs = InMemorySharedPreferences()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val metadataDelegate = createMetadataDelegate(prefs, scope, qualitySaveDebounceMs = 200L)
            metadataDelegate.recordMeasuredQuality("ytm:track:cancel", "320 kbps")
            metadataDelegate.cancel()

            val undoDelegate = PlayerQueueUndoDelegate(
                uiPrefs = prefs,
                scope = scope,
                ioDispatcher = Dispatchers.Default,
                queueUndoMs = 200L,
                dismissUndoMs = 200L,
            )
            undoDelegate.recordQueueRemovalForUndo(Song("ytm:track:1", "S1", "A"), index = 1)
            undoDelegate.recordDismissedPlaylist(listOf(Music("ytm:track:1", "S1", "A", MusicKind.Track)), 0, 1000)
            undoDelegate.cancel()

            // Wait past timer window: cancelled debounce/timers should not persist quality or clear via timer firing.
            delay(300L)
            assertFalse(prefs.contains("measured_quality"))
            assertTrue(undoDelegate.uiState.value.showQueueItemUndoBar)
            assertTrue(undoDelegate.uiState.value.showDismissUndoBar)

            // Scope itself remains usable after delegate cancellation (no leaked exceptions).
            undoDelegate.hideQueueItemUndoBar()
            undoDelegate.hideDismissUndoBar()
            assertFalse(undoDelegate.uiState.value.showQueueItemUndoBar)
            assertFalse(undoDelegate.uiState.value.showDismissUndoBar)
        } finally {
            scope.cancel()
        }
    }

    private fun createMetadataDelegate(
        prefs: InMemorySharedPreferences,
        scope: CoroutineScope,
        qualitySaveDebounceMs: Long = 100L,
        generateColorScheme: suspend (String, AlbumArtPaletteStyle) -> ColorSchemePair? = { _, _ -> null },
        loadTrackRelations: suspend (Music) -> List<Music> = { emptyList() },
        onRegisterTrack: (Music) -> Unit = {},
        onToast: (String) -> Unit = {},
    ): PlayerMetadataAndPrefsDelegate = PlayerMetadataAndPrefsDelegate(
        uiPrefs = prefs,
        scope = scope,
        generateColorScheme = generateColorScheme,
        loadTrackRelations = loadTrackRelations,
        onRegisterTrack = onRegisterTrack,
        onToast = onToast,
        localNoAlbumMessage = { "local_no_album" },
        albumNotFoundMessage = { "album_not_found" },
        localNoArtistMessage = { "local_no_artist" },
        artistNotFoundMessage = { "artist_not_found" },
        ioDispatcher = Dispatchers.Unconfined,
        mainDispatcher = Dispatchers.Unconfined,
        qualitySaveDebounceMs = qualitySaveDebounceMs,
    )
}
