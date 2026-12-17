package app.lyra.music.ui.player

import app.lyra.music.data.model.Lyrics
import app.lyra.music.data.model.Song
import app.lyra.music.data.model.SyncedLine
import app.lyra.music.data.model.SyncedWord
import app.lyra.music.data.preferences.AppSettings
import app.lyra.music.data.lyrics.toStoredText
import app.lyra.music.ui.components.LyricSyllable
import app.lyra.music.ui.components.LyricWord
import app.lyra.music.ui.components.SweptLine
import app.lyra.music.utils.LyricsUtils
import app.lyra.music.utils.TtmlLyricsParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LyraPlayerM5Test {

    private fun song(id: String, title: String = "Track $id") =
        Song(id = id, title = title, artist = "Artist $id")

    @Test
    fun `lyraFormatPlayerTime handles zero negative minutes and hours`() {
        assertEquals("0:00", lyraFormatPlayerTime(-500L))
        assertEquals("0:00", lyraFormatPlayerTime(0L))
        assertEquals("1:42", lyraFormatPlayerTime(102_000L))
        assertEquals("5:41", lyraFormatPlayerTime(341_000L))
        assertEquals("1:05:12", lyraFormatPlayerTime(3_912_000L))
    }

    @Test
    fun `lyraScrubFractionToPosition clamps bounds and handles zero duration`() {
        assertEquals(0L, lyraScrubFractionToPosition(0.5f, 0L))
        assertEquals(0L, lyraScrubFractionToPosition(-0.2f, 200_000L))
        assertEquals(100_000L, lyraScrubFractionToPosition(0.5f, 200_000L))
        assertEquals(200_000L, lyraScrubFractionToPosition(1.4f, 200_000L))
    }

    @Test
    fun `lyraResolveActiveLyricLineIndex honors line windows and sync offset`() {
        val lines = listOf(
            SyncedLine(time = 1000, line = "Pal bhar thahar jao"),
            SyncedLine(time = 4000, line = "Dil ye sambhal jaaye"),
            SyncedLine(time = 8000, line = "Agar tum saath ho"),
        )
        assertEquals(-1, lyraResolveActiveLyricLineIndex(emptyList(), 5000L, 0))
        assertEquals(-1, lyraResolveActiveLyricLineIndex(lines, 500L, 0))
        assertEquals(0, lyraResolveActiveLyricLineIndex(lines, 1500L, 0))
        assertEquals(1, lyraResolveActiveLyricLineIndex(lines, 4000L, 0))
        // Offset shifts timeline ahead by +500ms -> 3600ms hits 4000ms line
        assertEquals(1, lyraResolveActiveLyricLineIndex(lines, 3600L, 500))
        // Seek position compensates inversely and never drops below 0
        assertEquals(0L, lyraResolveLyricSeekMs(1000L, 1500))
        assertEquals(3500L, lyraResolveLyricSeekMs(4000L, 500))
    }

    @Test
    fun `lyraCleanLyricText strips leading voice tags and inline timestamps`() {
        assertEquals("Agar tum saath ho", lyraCleanLyricText("v1: Agar tum saath ho"))
        assertEquals("Behti rehti hai", lyraCleanLyricText("[01:12.40]Behti rehti hai"))
    }

    @Test
    fun `queue index resolution and upNext keys isolate duplicate tracks`() {
        val q = listOf(song("a"), song("b"), song("c"), song("b"))
        assertEquals(1, lyraResolveCurrentQueueIndex(q, song("b"), mediaItemIndex = 1))
        assertEquals(3, lyraResolveCurrentQueueIndex(q, song("b"), mediaItemIndex = 3))

        val upNext = lyraBuildUpNextEntries(q, currentIndex = 0)
        assertEquals(3, upNext.size)
        assertEquals(listOf(1, 2, 3), upNext.map { it.queueIndex })
        assertEquals(upNext.size, upNext.map { it.uniqueKey }.toSet().size)
        assertTrue(lyraBuildUpNextEntries(q, currentIndex = 3).isEmpty())
    }

    @Test
    fun `wordByWordLyrics preference defaults true and roundtrips cleanly through JSON`() {
        val defaults = AppSettings()
        assertTrue(defaults.wordByWordLyrics)
        val disabled = AppSettings.fromJson(defaults.copy(wordByWordLyrics = false).toJson())
        assertFalse(disabled.wordByWordLyrics)
    }

    @Test
    fun `word timing detection distinguishes word-synced from line-synced lyrics cleanly`() {
        val enhancedLrc = "[00:10.00]<00:10.00>Night <00:10.50>falls <00:11.00>slow\n[00:14.00]<00:14.00>Lights <00:14.40>glow"
        val wordSynced = LyricsUtils.parseLyrics(enhancedLrc)
        assertTrue(lyraHasWordTimings(wordSynced.synced.orEmpty()))

        val lineOnly = LyricsUtils.parseLyrics("[00:10.00]Night falls slow\n[00:14.00]Lights glow")
        assertFalse(lyraHasWordTimings(lineOnly.synced.orEmpty()))
    }

    @Test
    fun `toStoredText preserves inline word timestamps instead of downgrading to line timestamps`() {
        val original = "[00:10.00]<00:10.00>Night <00:10.50>falls <00:11.00>slow"
        val parsed = LyricsUtils.parseLyrics(original)
        val roundTripped = LyricsUtils.parseLyrics(parsed.toStoredText())
        val words = roundTripped.synced?.firstOrNull()?.words.orEmpty()
        assertEquals(listOf("Night", "falls", "slow"), words.map { it.word })
        assertEquals(listOf(10_000, 10_500, 11_000), words.map { it.time })
    }

    @Test
    fun `TTML syllable spans convert into word timings and sweep linearly across pause seek and speed`() {
        val ttml = """
            <tt xmlns="http://www.w3.org/ns/ttml">
              <body><div>
                <p begin="00:05.000" end="00:08.000">
                  <span begin="00:05.000">Hel</span><span begin="00:05.400">lo </span>
                  <span begin="00:06.000">world</span>
                </p>
              </div></body>
            </tt>
        """.trimIndent()
        val enhanced = TtmlLyricsParser.parseToEnhancedLrc(ttml)!!
        val parsed = LyricsUtils.parseLyrics(enhanced)
        val line = parsed.synced!!.single()
        assertTrue(lyraHasWordTimings(listOf(line)))

        val swept = SweptLine.of(line, nextLineStartMs = 9_000)
        assertTrue(swept.hasWords)
        assertEquals(0f, swept.revealedChars(4_900L), 0.01f)
        // Mid-way through first word ("Hello", syllables at 5000..5400 and 5400..6000)
        assertEquals(1.5f, swept.revealedChars(5_200L), 0.05f)
        // Seeking past word boundary advances cleanly into second word
        assertTrue(swept.revealedChars(6_500L) > swept.revealedChars(5_500L))
        // Seeking backward reflects earlier character reveal
        assertEquals(0f, swept.revealedChars(4_500L), 0.01f)

        val syllableWord = LyricWord(
            startMs = 1_000L,
            endMs = 2_000L,
            text = "Hello",
            syllables = listOf(
                LyricSyllable(1_000L, 1_400L, 0, 3),
                LyricSyllable(1_400L, 2_000L, 3, 5),
            ),
        )
        assertEquals(3f, syllableWord.charsSungAt(1_400L), 0.01f)
        assertEquals(4f, syllableWord.charsSungAt(1_700L), 0.01f)
    }

    @Test
    fun `lyraResolveScrollAnchorPx keeps active line comfortably above lower half and clamps small viewports`() {
        assertEquals(0, lyraResolveScrollAnchorPx(0, 80))
        val anchored = lyraResolveScrollAnchorPx(viewportPx = 1000, itemSizePx = 100)
        assertEquals(340, anchored)
        // Very tall item clamps so item bottom never clips past viewport bottom
        assertEquals(200, lyraResolveScrollAnchorPx(viewportPx = 1000, itemSizePx = 800))
    }
}
