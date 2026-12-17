package app.lyra.music.phase2

import app.lyra.music.data.LocalPlaylistStore
import app.lyra.music.data.Music
import app.lyra.music.data.MusicKind
import app.lyra.music.data.PinnedStore
import app.lyra.music.data.model.Song
import app.lyra.music.data.model.SyncedLine
import app.lyra.music.data.preferences.AppSettings
import app.lyra.music.data.preferences.SettingsStore
import app.lyra.music.data.storage.TestAppContext
import app.lyra.music.ui.player.lyraBuildHistoryEntries
import app.lyra.music.ui.player.lyraBuildUpNextEntries
import app.lyra.music.ui.player.lyraResolveActiveLyricLineIndex
import app.lyra.music.ui.player.lyraResolveLineEndTimeMs
import app.lyra.music.ui.theme.AuricColorTokens
import app.lyra.music.ui.theme.GraphiteColorTokens
import app.lyra.music.ui.theme.LyraContrast
import app.lyra.music.ui.theme.ObsidianBronzeColorTokens
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.system.measureNanoTime

class Phase2PerformanceAndSettingsTest {

    @Rule
    @JvmField
    val tempFolder = TemporaryFolder()

    private fun track(id: String) = Music(
        id = "spotify:track:$id",
        title = "Title $id",
        subtitle = "Artist $id",
        kind = MusicKind.Track,
        durationMs = 210_000,
    )

    private fun song(id: String) = Song(
        id = id,
        title = "Song $id",
        artist = "Artist $id",
    )

    @Test
    fun `settingsStore updates non-blockingly resets to defaults and persists final coalesced state`() {
        val context = TestAppContext(tempFolder.root)
        val store = SettingsStore.createForTest(context)

        val updateNanos = measureNanoTime {
            repeat(100) { idx ->
                store.update { current ->
                    current.copy(
                        audioCacheLimitMb = 1024 + idx,
                        immersiveLyricsTimeoutMs = if (idx % 2 == 0) 5000L else 8000L,
                        showQueueHistory = idx % 2 == 0,
                        compactLists = true,
                    )
                }
            }
        }
        // StateFlow reflects final update immediately without blocking for disk syncs
        assertEquals(1123, store.settings.value.audioCacheLimitMb)
        assertTrue(store.settings.value.compactLists)
        assertFalse(store.settings.value.showQueueHistory)
        assertEquals(8000L, store.settings.value.immersiveLyricsTimeoutMs)

        store.flush()
        val reloaded = SettingsStore.createForTest(context)
        assertEquals(store.settings.value, reloaded.settings.value)

        reloaded.resetToDefaults()
        reloaded.flush()
        assertEquals(AppSettings(), SettingsStore.createForTest(context).settings.value)
        println("BENCH settingsStore 100 updates caller timeMs=${updateNanos / 1_000_000.0}")
    }

    @Test
    fun `deferred PinnedStore and LocalPlaylistStore avoid constructor I-O and merge safe early mutations`() {
        val context = TestAppContext(tempFolder.root)
        val seedPins = PinnedStore(context)
        repeat(40) { idx -> seedPins.toggle(track("pin_$idx")) }
        seedPins.flush()

        val seedPlaylists = LocalPlaylistStore(context)
        repeat(15) { idx ->
            seedPlaylists.create("Mix $idx", listOf(track("a_$idx"), track("b_$idx")))
        }
        seedPlaylists.flush()

        val deferredPins = PinnedStore(context, deferLoad = true)
        val deferredPlaylists = LocalPlaylistStore(context, deferLoad = true)
        // Deferred constructor keeps main thread completely free until ensureLoaded runs
        assertTrue(deferredPins.pins.value.isEmpty())
        assertTrue(deferredPlaylists.playlists.value.isEmpty())

        // Early mutation before explicit ensureLoaded must load existing state first rather than wiping it
        deferredPins.toggle(track("early_pin"))
        deferredPlaylists.create("Early List", listOf(track("early_track")))
        assertEquals(41, deferredPins.pins.value.size)
        assertEquals(16, deferredPlaylists.playlists.value.size)

        deferredPins.flush()
        deferredPlaylists.flush()
        assertEquals(41, PinnedStore(context).pins.value.size)
        assertEquals(16, LocalPlaylistStore(context).playlists.value.size)
    }

    @Test
    fun `binary search active lyric lookup matches linear oracle across 500 lines`() {
        val lines = (0 until 500).map { idx ->
            SyncedLine(
                time = idx * 2_000 + 1_000,
                line = "Lyric line $idx",
            )
        }

        fun linearOracle(positionMs: Long, offsetMs: Int): Int {
            val adjusted = (positionMs + offsetMs.toLong()).coerceAtLeast(0L)
            return lines.withIndex().lastOrNull { (idx, line) ->
                val nextTime = lines.getOrNull(idx + 1)?.time ?: Int.MAX_VALUE
                val endMs = lyraResolveLineEndTimeMs(line, nextTime)
                adjusted in line.time.toLong()..<endMs
            }?.index ?: -1
        }

        val probes = listOf(-100L, 0L, 500L, 1_000L, 2_999L, 3_000L, 500_000L, 999_000L, 1_500_000L) +
            (0 until 1000 step 13).map { it * 1_000L + 350L }
        val offsets = listOf(-1000, 0, 500)

        for (offset in offsets) {
            for (pos in probes) {
                assertEquals(
                    "Mismatch at pos=$pos offset=$offset",
                    linearOracle(pos, offset),
                    lyraResolveActiveLyricLineIndex(lines, pos, offset),
                )
            }
        }

        var checksum = 0
        val linearNs = measureNanoTime {
            repeat(500) { r -> checksum += linearOracle((r * 1973L) % 1_000_000L, 0) }
        }
        val binaryNs = measureNanoTime {
            repeat(500) { r -> checksum += lyraResolveActiveLyricLineIndex(lines, (r * 1973L) % 1_000_000L, 0) }
        }
        assertTrue(checksum != Int.MIN_VALUE)
        assertTrue(binaryNs < linearNs)
        println("BENCH lyrics 500x500 linearMs=${linearNs / 1_000_000.0} binaryMs=${binaryNs / 1_000_000.0}")
    }

    @Test
    fun `queue history helper preserves prior track indices without colliding with up next keys`() {
        val queue = listOf(song("a"), song("b"), song("c"), song("b"), song("d"))
        assertTrue(lyraBuildHistoryEntries(queue, currentIndex = 0).isEmpty())

        val history = lyraBuildHistoryEntries(queue, currentIndex = 3)
        val upNext = lyraBuildUpNextEntries(queue, currentIndex = 3)

        assertEquals(listOf(0, 1, 2), history.map { it.queueIndex })
        assertEquals(listOf(4), upNext.map { it.queueIndex })
        val allKeys = (history + upNext).map { it.uniqueKey }
        assertEquals(allKeys.size, allKeys.toSet().size)
    }

    @Test
    fun `legacy backup fields and active settings survive JSON serialization together`() {
        val raw = JSONObject()
            .put("themeMode", AppSettings.THEME_AURIC)
            .put("disableBlur", true)
            .put("surfaceStyle", "glass")
            .put("glassTransparency", 0.42)
            .put("analyticsEnabled", true)
            .put("immersiveLyrics", false)
            .put("immersiveLyricsTimeoutMs", 8000L)
            .put("showQueueHistory", false)
            .put("showPlayerMenuButton", false)
            .put("compactLists", true)

        val decoded = AppSettings.fromJson(raw)
        assertEquals(AppSettings.THEME_AURIC, decoded.themeMode)
        assertTrue(decoded.disableBlur)
        assertFalse(decoded.immersiveLyrics)
        assertEquals(8000L, decoded.immersiveLyricsTimeoutMs)
        assertFalse(decoded.showQueueHistory)
        assertFalse(decoded.showPlayerMenuButton)
        assertTrue(decoded.compactLists)

        val serialized = decoded.toJson()
        assertFalse(serialized.has("surfaceStyle"))
        assertFalse(serialized.has("glassTransparency"))
        val roundTrip = AppSettings.fromJson(serialized)
        assertEquals(decoded, roundTrip)
    }

    @Test
    fun `three LYRA themes preserve accessible contrast without violet dominance`() {
        val presets = listOf(GraphiteColorTokens, AuricColorTokens, ObsidianBronzeColorTokens)
        presets.forEach { tokens ->
            assertTrue(LyraContrast.ratio(tokens.primaryText, tokens.canvas) >= 4.5)
            assertTrue(LyraContrast.ratio(tokens.secondaryText, tokens.canvas) >= 4.5)
            assertTrue(LyraContrast.ratio(tokens.primaryText, tokens.surfaceLow) >= 4.5)
            assertTrue(LyraContrast.ratio(tokens.interactiveAccent, tokens.surfaceLow) >= 4.5)
            assertTrue(LyraContrast.ratio(tokens.onInteractiveAccent, tokens.interactiveAccent) >= 4.5)
        }
    }
}
