package app.lyra.music.ui.viewmodel

import app.lyra.music.data.lyrics.LrcLibRecord
import app.lyra.music.data.lyrics.LyricsAlignmentValidator
import app.lyra.music.data.lyrics.LyricsProvider
import app.lyra.music.data.lyrics.LyricsRepository
import app.lyra.music.data.lyrics.LyricsSearchResult
import app.lyra.music.data.model.Lyrics
import app.lyra.music.data.model.LyricsDiagnostics
import app.lyra.music.data.model.LyricsFormat
import app.lyra.music.data.model.LyricsTimestampSource
import app.lyra.music.data.model.Song
import app.lyra.music.data.model.SyncedLine
import app.lyra.music.data.model.SyncedWord
import app.lyra.music.data.storage.InMemorySharedPreferences
import app.lyra.music.data.storage.TestAppContext
import app.lyra.music.utils.LyricsUtils
import app.lyra.music.utils.ValidatedLyricsImport
import kotlinx.coroutines.CompletableDeferred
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
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.concurrent.atomic.AtomicBoolean

class PlayerLyricsCoordinatorTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `track change cancels previous lyrics request and drops stale emissions`(): Unit = runBlocking {
        val prefs = InMemorySharedPreferences()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val songA = Song(id = "ytm:track:a", title = "Song A", artist = "Artist A")
            val songB = Song(id = "ytm:track:b", title = "Song B", artist = "Artist B")
            var activeSong: Song? = songA
            val songAStarted = CompletableDeferred<Unit>()
            val songACancelled = AtomicBoolean(false)
            val staleEarlyHold = CompletableDeferred<Unit>()
            val songBLyrics = Lyrics(plain = listOf("Lyrics B"))

            val coordinator = createCoordinator(
                prefs = prefs,
                scope = scope,
                currentSong = { activeSong },
                findLyrics = { song, _, onEarly ->
                    if (song.id == songA.id) {
                        songAStarted.complete(Unit)
                        try {
                            staleEarlyHold.await()
                            // Even if a provider emits before realizing cancellation, stale songId must be dropped.
                            onEarly(Lyrics(plain = listOf("Stale A")))
                            Lyrics(plain = listOf("Stale A final"))
                        } catch (e: kotlinx.coroutines.CancellationException) {
                            songACancelled.set(true)
                            throw e
                        }
                    } else {
                        songBLyrics
                    }
                },
            )

            coordinator.loadLyricsForCurrentSong()
            withTimeout(1_000L) { songAStarted.await() }

            // Switch to song B while song A is still loading.
            activeSong = songB
            coordinator.loadLyricsForCurrentSong()

            withTimeout(1_000L) {
                coordinator.state.first { it.songId == songB.id && !it.loading && it.lyrics == songBLyrics }
            }
            staleEarlyHold.complete(Unit)
            delay(40L)

            assertTrue(songACancelled.get())
            assertEquals(songB.id, coordinator.state.value.songId)
            assertEquals(songBLyrics, coordinator.state.value.lyrics)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `progressive early line-synced lyrics transition cleanly to final full lyrics`(): Unit = runBlocking {
        val prefs = InMemorySharedPreferences()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val song = Song(id = "ytm:track:prog", title = "Progressive", artist = "Artist")
            val earlyLyrics = Lyrics(
                synced = listOf(SyncedLine(1_000, "Line 1")),
                diagnostics = LyricsDiagnostics(
                    providerId = "lrclib",
                    format = LyricsFormat.LINE_SYNCED,
                    timestampSource = LyricsTimestampSource.LINE_TIMESTAMPS,
                    validatedWordTiming = false,
                ),
            )
            val fullLyrics = Lyrics(
                synced = listOf(
                    SyncedLine(
                        time = 1_000,
                        line = "Line 1",
                        words = listOf(SyncedWord(1_000, "Line"), SyncedWord(1_400, "1")),
                    ),
                ),
                diagnostics = LyricsDiagnostics(
                    providerId = "apple_music",
                    format = LyricsFormat.WORD_TIMED,
                    timestampSource = LyricsTimestampSource.PROVIDER_NATIVE_SYLLABLE,
                    validatedWordTiming = true,
                ),
            )
            val releaseFinal = CompletableDeferred<Unit>()
            val coordinator = createCoordinator(
                prefs = prefs,
                scope = scope,
                currentSong = { song },
                findLyrics = { _, _, onEarly ->
                    onEarly(earlyLyrics)
                    releaseFinal.await()
                    fullLyrics
                },
            )

            coordinator.loadLyricsForCurrentSong()
            withTimeout(1_000L) {
                coordinator.state.first { it.songId == song.id && it.loading && it.lyrics == earlyLyrics }
            }

            releaseFinal.complete(Unit)
            withTimeout(1_000L) {
                coordinator.state.first { it.songId == song.id && !it.loading && it.lyrics == fullLyrics }
            }
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `provider fallback preserves enabled order and adds LRCLIB on manual fetch`(): Unit = runBlocking {
        val prefs = InMemorySharedPreferences()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val song = Song(id = "spotify:track:fb", title = "Fallback", artist = "Artist")
            val recordedProviders = mutableListOf<List<LyricsProvider>>()
            val fallbackLyrics = Lyrics(plain = listOf("From LRCLIB"))

            val coordinator = createCoordinator(
                prefs = prefs,
                scope = scope,
                currentSong = { song },
                enabledProviders = { listOf(LyricsProvider.KUGOU, LyricsProvider.BETTER_LYRICS) },
                findLyrics = { _, providers, _ ->
                    recordedProviders += providers
                    if (LyricsProvider.LRCLIB in providers) fallbackLyrics else null
                },
                searchLyrics = { _, _ -> emptyList() },
            )

            // Automatic lookup passes only enabled providers -> null when primary providers miss.
            coordinator.loadLyricsForCurrentSong()
            withTimeout(1_000L) {
                coordinator.state.first { it.songId == song.id && !it.loading }
            }
            assertNull(coordinator.state.value.lyrics)
            assertEquals(listOf(LyricsProvider.KUGOU, LyricsProvider.BETTER_LYRICS), recordedProviders.first())

            // Manual fetch appends LRCLIB fallback automatically and succeeds.
            coordinator.fetchLyricsForCurrentSong(forcePick = false)
            withTimeout(1_000L) {
                coordinator.lyricsSearchUiState.first { it is LyricsSearchUiState.Success }
            }
            assertEquals(
                listOf(LyricsProvider.KUGOU, LyricsProvider.BETTER_LYRICS, LyricsProvider.LRCLIB),
                recordedProviders.last(),
            )
            assertEquals(fallbackLyrics, coordinator.state.value.lyrics)
            assertEquals(LyricsSearchUiState.Success(fallbackLyrics), coordinator.lyricsSearchUiState.value)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `lyrics offset survives persistence and reload`(): Unit = runBlocking {
        val prefs = InMemorySharedPreferences()
        val song = Song(id = "spotify:track:offset", title = "Offset", artist = "Artist")

        val scope1 = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val first = createCoordinator(
                prefs = prefs,
                scope = scope1,
                currentSong = { song },
                cachedLyrics = { Lyrics(plain = listOf("Saved")) },
            )
            first.loadLyricsForCurrentSong()
            withTimeout(1_000L) {
                first.state.first { !it.loading && it.lyrics != null }
            }

            first.setLyricsSyncOffset(song.id, -450)
            assertEquals(-450, first.state.value.offset)
            withTimeout(1_000L) {
                first.lyricsSyncOffset.first { it == -450 }
            }
        } finally {
            scope1.cancel()
        }

        val scope2 = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val reloaded = createCoordinator(
                prefs = prefs,
                scope = scope2,
                currentSong = { song },
                cachedLyrics = { Lyrics(plain = listOf("Saved")) },
            )
            reloaded.loadLyricsForCurrentSong()
            withTimeout(1_000L) {
                reloaded.state.first { it.songId == song.id && !it.loading }
            }
            assertEquals(-450, reloaded.state.value.offset)
            withTimeout(1_000L) {
                reloaded.lyricsSyncOffset.first { it == -450 }
            }
        } finally {
            scope2.cancel()
        }
    }

    @Test
    fun `manual search accept import refresh and reset preserve existing semantics`(): Unit = runBlocking {
        val prefs = InMemorySharedPreferences()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val song = Song(id = "ytm:track:manual", title = "Manual", artist = "Artist")
            val stored = linkedMapOf<String, String>()
            val forgotten = mutableListOf<String>()
            val refreshedLyrics = Lyrics(plain = listOf("Refreshed"))
            val searchResultLyrics = Lyrics(synced = listOf(SyncedLine(1_000, "Picked")))
            val searchResult = LyricsSearchResult(
                record = LrcLibRecord(1, "Manual", "Artist", "Album", 120.0, null, "[00:01.00]Picked"),
                lyrics = searchResultLyrics,
                rawLyrics = "[00:01.00]Picked",
            )

            var returnSearchEmpty = true
            val coordinator = createCoordinator(
                prefs = prefs,
                scope = scope,
                currentSong = { song },
                findLyrics = { _, _, _ -> refreshedLyrics },
                searchLyrics = { _, _ -> if (returnSearchEmpty) emptyList() else listOf(searchResult) },
                storeLyrics = { id, raw -> stored[id] = raw },
                forgetLyrics = { id -> forgotten += id; stored.remove(id) },
            )

            // 1. Not found on manual search -> NotFound
            coordinator.searchLyricsManually("Manual", "Artist")
            withTimeout(1_000L) {
                coordinator.lyricsSearchUiState.first { it is LyricsSearchUiState.NotFound }
            }

            // 2. forcePick = true skips direct lookup and shows picker results
            returnSearchEmpty = false
            coordinator.fetchLyricsForCurrentSong(forcePick = true)
            val pickState = withTimeout(1_000L) {
                coordinator.lyricsSearchUiState.first { it is LyricsSearchUiState.PickResult }
            } as LyricsSearchUiState.PickResult
            assertEquals("Manual", pickState.query)
            assertEquals(1, pickState.results.size)

            // 3. Accept result stores raw lyrics and transitions to Success
            coordinator.acceptLyricsSearchResultForCurrentSong(searchResult)
            withTimeout(1_000L) {
                coordinator.lyricsSearchUiState.first { it is LyricsSearchUiState.Success }
            }
            assertEquals("[00:01.00]Picked", stored[song.id])
            assertEquals(searchResultLyrics, coordinator.state.value.lyrics)

            // 4. Import file stores sanitized content and updates lyrics
            val rawImport = "[00:02.00]Imported line"
            val validatedImport = ValidatedLyricsImport(
                sanitizedContent = rawImport,
                parsedLyrics = LyricsUtils.parseLyrics(rawImport),
            )
            coordinator.importLyricsFromFile(validatedImport)
            withTimeout(1_000L) {
                coordinator.state.first { it.lyrics == validatedImport.parsedLyrics }
            }
            assertEquals(validatedImport.sanitizedContent, stored[song.id])

            // 5. Reset clears current lyrics and forgets cache
            coordinator.resetLyricsForCurrentSong()
            assertEquals(LyricsSearchUiState.Idle, coordinator.lyricsSearchUiState.value)
            assertNull(coordinator.state.value.lyrics)
            assertFalse(coordinator.state.value.loading)
            withTimeout(1_000L) {
                while (song.id !in forgotten) delay(10L)
            }

            // 6. Refresh forgets and reloads from provider
            coordinator.setLyricsSyncOffset(song.id, 250)
            coordinator.refreshLyricsForCurrentSong()
            withTimeout(1_000L) {
                coordinator.state.first { it.lyrics == refreshedLyrics && !it.loading }
            }
            assertEquals(250, coordinator.state.value.offset)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `word-level timestamps remain intact and line-level-only providers never claim word sync`(): Unit = runBlocking {
        val context = TestAppContext(tempFolder.newFolder("lyrics-ctx"))
        val repository = LyricsRepository(context)
        val prefs = InMemorySharedPreferences()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            // Enhanced LRC with real word timestamps validated and cached through LyricsRepository.
            val wordSong = Song(id = "spotify:track:word", title = "Words", artist = "Artist", duration = 20_000L)
            val wordRaw = "[00:01.00]<00:01.00>One <00:01.40>two <00:01.80>three\n[00:05.00]<00:05.00>Four <00:05.50>five"
            repository.storeValidated(
                songId = wordSong.id,
                raw = wordRaw,
                songTitle = wordSong.title,
                songArtist = wordSong.artist,
                durationMs = wordSong.duration,
                providerId = "apple_music",
                matchedTitle = wordSong.title,
                matchedArtist = wordSong.artist,
                matchedAlbum = "",
                matchedDurationSec = 20,
                versionMatchScore = 0.95f,
                timestampSource = LyricsTimestampSource.PROVIDER_ENHANCED_LRC,
            )

            // Line-synced only LRC (e.g. LRCLIB line-only timestamps).
            val lineSong = Song(id = "ytm:track:line", title = "Lines", artist = "Artist", duration = 20_000L)
            val lineRaw = "[00:01.00]Just a line\n[00:05.00]Second line"
            repository.storeValidated(
                songId = lineSong.id,
                raw = lineRaw,
                songTitle = lineSong.title,
                songArtist = lineSong.artist,
                durationMs = lineSong.duration,
                providerId = "lrclib",
                matchedTitle = lineSong.title,
                matchedArtist = lineSong.artist,
                matchedAlbum = "",
                matchedDurationSec = 20,
                versionMatchScore = 0.95f,
                timestampSource = LyricsTimestampSource.LINE_TIMESTAMPS,
            )

            var activeSong: Song? = wordSong
            val coordinator = createCoordinator(
                prefs = prefs,
                scope = scope,
                currentSong = { activeSong },
                cachedLyrics = { id -> repository.cached(id) },
            )

            coordinator.loadLyricsForCurrentSong()
            val wordState = withTimeout(1_000L) {
                coordinator.state.first { it.songId == wordSong.id && !it.loading }
            }
            val wordLyrics = checkNotNull(wordState.lyrics)
            assertTrue(wordLyrics.diagnostics?.validatedWordTiming == true)
            assertFalse(wordLyrics.synced?.firstOrNull()?.words.isNullOrEmpty())

            // Switch to line-level-only song.
            activeSong = lineSong
            coordinator.loadLyricsForCurrentSong()
            val lineState = withTimeout(1_000L) {
                coordinator.state.first { it.songId == lineSong.id && !it.loading }
            }
            val lineLyrics = checkNotNull(lineState.lyrics)
            assertNotNull(lineLyrics.synced)
            assertFalse(lineLyrics.diagnostics?.validatedWordTiming == true)
            assertTrue(lineLyrics.synced.orEmpty().all { it.words == null })
            // Verify validator directly rejects word timing on LINE_TIMESTAMPS even if parsed.
            val directReport = LyricsAlignmentValidator.validate(
                lyrics = LyricsUtils.parseLyrics(lineRaw),
                songDurationMs = lineSong.duration,
                providerId = "lrclib",
                matchedTitle = lineSong.title,
                matchedArtist = lineSong.artist,
                matchedAlbum = "",
                matchedDurationSec = 20,
                versionMatchScore = 0.95f,
                timestampSourceHint = LyricsTimestampSource.LINE_TIMESTAMPS,
            )
            assertFalse(directReport.validatedWordTiming)
        } finally {
            scope.cancel()
        }
    }

    private fun createCoordinator(
        prefs: InMemorySharedPreferences,
        scope: CoroutineScope,
        currentSong: () -> Song?,
        enabledProviders: () -> List<LyricsProvider> = { listOf(LyricsProvider.LRCLIB) },
        cachedLyrics: suspend (String) -> Lyrics? = { null },
        findLyrics: suspend (Song, List<LyricsProvider>, (Lyrics) -> Unit) -> Lyrics? = { _, _, _ -> null },
        searchLyrics: suspend (String, String?) -> List<LyricsSearchResult> = { _, _ -> emptyList() },
        storeLyrics: suspend (String, String) -> Unit = { _, _ -> },
        forgetLyrics: suspend (String) -> Unit = {},
        clearLyrics: suspend () -> Unit = {},
    ): PlayerLyricsCoordinator = PlayerLyricsCoordinator(
        uiPrefs = prefs,
        scope = scope,
        currentSong = currentSong,
        enabledProviders = enabledProviders,
        cachedLyrics = cachedLyrics,
        findLyrics = findLyrics,
        searchLyrics = searchLyrics,
        storeLyrics = storeLyrics,
        forgetLyrics = forgetLyrics,
        clearLyrics = clearLyrics,
        notFoundMessage = { "Lyrics not found" },
    )
}
