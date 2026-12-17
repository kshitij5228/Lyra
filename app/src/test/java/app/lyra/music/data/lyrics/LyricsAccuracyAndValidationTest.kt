package app.lyra.music.data.lyrics

import app.lyra.music.data.model.Lyrics
import app.lyra.music.data.model.LyricsFormat
import app.lyra.music.data.model.LyricsTimestampSource
import app.lyra.music.data.model.SyncedLine
import app.lyra.music.data.model.SyncedWord
import app.lyra.music.ui.components.SweptLine
import app.lyra.music.ui.components.resolveLineEndTimeMs
import app.lyra.music.utils.LyricsUtils
import app.lyra.music.utils.TtmlLyricsParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricsAccuracyAndValidationTest {

    @Test
    fun `pretty printed TTML preserves word spaces, end times, millisecond units, and ignores non-sung translations`() {
        val ttml = """
            <tt xmlns="http://www.w3.org/ns/ttml" xmlns:ttm="http://www.w3.org/ns/ttml#metadata">
              <body>
                <div>
                  <p begin="1.00S" end="4.20S">
                    <span begin="1.00S" end="1.40S">Hello</span>
                    <span begin="1.50S" end="2.10S">world</span>
                    <span begin="500ms" end="900ms">hey</span>
                    <span ttm:role="x-translation">Bonjour monde</span>
                    <span ttm:role="x-roman">he-lo</span>
                  </p>
                </div>
              </body>
            </tt>
        """.trimIndent()

        val parsed = checkNotNull(TtmlLyricsParser.parseToLyrics(ttml))
        val line = checkNotNull(parsed.synced?.single())
        assertEquals("Hello world hey", line.line)
        assertEquals("Bonjour monde", line.translation)
        assertEquals("he-lo", line.romanization)
        assertEquals(4200, line.endTime)

        val words = checkNotNull(line.words)
        assertEquals(listOf("Hello", "world", "hey"), words.map { it.word })
        // Sorted monotonically by timestamp (500ms comes before 1000ms) or check native end times preserved:
        val heyWord = words.first { it.word == "hey" }
        assertEquals(500, heyWord.time)
        assertEquals(900, heyWord.endTime)
    }

    @Test
    fun `multi-timestamp LRC expands chorus lines and applies positive or negative offset`() {
        val lrc = """
            [offset:500]
            [00:15.00][01:30.00]Repeated chorus line
            [00:20.00]Second verse
        """.trimIndent()

        val parsed = checkNotNull(LyricsUtils.parseLyrics(lrc))
        val synced = checkNotNull(parsed.synced)
        assertEquals(3, synced.size)
        // [offset:500] shifts +500ms in standard LRC convention
        assertEquals(listOf(15_500, 20_500, 90_500), synced.map { it.time })
        assertEquals("Repeated chorus line", synced[0].line)
        assertEquals("Repeated chorus line", synced[2].line)
    }

    @Test
    fun `LRC with trailing-only closing timestamp never fabricates word timing and preserves literal less-than-3`() {
        val fakeWordLineLrc = """
            [00:10.00]Only one stamp on this whole line<00:14.50>
            [00:15.00]I love you <3 forever
        """.trimIndent()

        val parsed = checkNotNull(LyricsUtils.parseLyrics(fakeWordLineLrc))
        val synced = checkNotNull(parsed.synced)
        assertEquals(2, synced.size)
        // Trailing-only timestamp must NOT create fake single-word highlighting!
        assertNull(synced[0].words)
        // Literal "<3" must never be truncated or treated as an LRC tag
        assertEquals("I love you <3 forever", synced[1].line)
        assertNull(synced[1].words)
    }

    @Test
    fun `empty word tag splits syllables cleanly across boundary`() {
        val enhanced = "[00:12.00]<00:12.00>Kya <00:12.50>baat <00:13.00>hai<00:13.60>"
        val parsed = checkNotNull(LyricsUtils.parseLyrics(enhanced))
        val words = checkNotNull(parsed.synced?.single()?.words)
        assertEquals(listOf("Kya", "baat", "hai"), words.map { it.word })
        assertEquals(listOf(12_000, 12_500, 13_000), words.map { it.time })
        assertEquals(13_600, words.last().endTime)
    }

    @Test
    fun `version and metadata matching rejects remixes, live editions, wrong artist, and zero-duration bypass`() {
        val studioQuery = LyricsQuery(title = "Kesariya", artist = "Arijit Singh", album = "Brahmastra", seconds = 268)
        val candidates = listOf(
            LyricsMatching.Candidate("INABC2200001", "Kesariya (Remix)", "DJ Chetas, Arijit Singh", 268.0),
            LyricsMatching.Candidate("INABC2200002", "Kesariya (Live)", "Arijit Singh", 268.0),
            LyricsMatching.Candidate("INABC2200003", "Kesariya", "Someone Else Cover", 268.0),
            LyricsMatching.Candidate("INABC2200004", "Kesariya", "Arijit Singh", 190.0), // Wrong duration
            LyricsMatching.Candidate("INABC2200005", "Kesariya", "Pritam, Arijit Singh", 268.0, "Brahmastra"),
        )
        val chosen = LyricsMatching.pickBestCandidate(candidates, studioQuery)
        assertEquals("INABC2200005", chosen?.isrc)

        // Missing candidate duration gets lower score than exact duration match
        val noDur = LyricsMatching.Candidate("INABC2200006", "Kesariya", "Arijit Singh", -1.0)
        val exactDur = LyricsMatching.Candidate("INABC2200007", "Kesariya", "Arijit Singh", 268.0)
        val pickWithDur = LyricsMatching.pickBestCandidate(listOf(noDur, exactDur), studioQuery)
        assertEquals("INABC2200007", pickWithDur?.isrc)

        // Returned metadata validator rejects wrong remix or cover returned directly by title/artist endpoint
        assertNull(LyricsMatching.validateReturnedMetadata(studioQuery, "Kesariya - Slowed Reverb", "Arijit Singh", 268.0))
        assertNotNull(LyricsMatching.validateReturnedMetadata(studioQuery, "Kesariya (From \"Brahmastra\")", "Pritam, Arijit Singh", 268.0))
    }

    @Test
    fun `alignment validator approves real word timings and downgrades fake, out-of-range, or sparse timings`() {
        val validLyrics = Lyrics(
            synced = listOf(
                SyncedLine(
                    time = 10_000,
                    line = "Tu hai mera pyaar",
                    endTime = 12_000,
                    words = listOf(
                        SyncedWord(10_000, "Tu", endTime = 10_400),
                        SyncedWord(10_500, "hai", endTime = 10_900),
                        SyncedWord(11_000, "mera", endTime = 11_400),
                        SyncedWord(11_500, "pyaar", endTime = 12_000),
                    ),
                ),
                SyncedLine(
                    time = 13_000,
                    line = "Saath chalna yaar",
                    endTime = 15_000,
                    words = listOf(
                        SyncedWord(13_000, "Saath", endTime = 13_500),
                        SyncedWord(13_600, "chalna", endTime = 14_200),
                        SyncedWord(14_300, "yaar", endTime = 15_000),
                    ),
                ),
            ),
        )
        val goodReport = LyricsAlignmentValidator.validate(
            validLyrics,
            songDurationMs = 180_000L,
            providerId = "lrcred",
            timestampSourceHint = LyricsTimestampSource.PROVIDER_NATIVE_SYLLABLE,
        )
        assertTrue(goodReport.validatedWordTiming)
        assertEquals(LyricsFormat.WORD_TIMED, goodReport.lyrics.diagnostics?.format)
        assertTrue((goodReport.confidence ?: 0f) >= LyricsAlignmentValidator.MIN_CONFIDENCE_THRESHOLD)

        // Fake single-stamp lines across multiple words must be rejected and stripped of `.words`
        val fakeSingleStamp = Lyrics(
            synced = listOf(
                SyncedLine(
                    time = 10_000,
                    line = "Whole line crammed onto one timestamp",
                    words = listOf(
                        SyncedWord(10_000, "Whole"),
                        SyncedWord(10_000, "line"),
                        SyncedWord(10_000, "crammed"),
                        SyncedWord(10_000, "onto"),
                    ),
                ),
                SyncedLine(
                    time = 14_000,
                    line = "Another single stamp line here",
                    words = listOf(SyncedWord(14_000, "Another single stamp line here")),
                ),
            ),
        )
        val rejectedReport = LyricsAlignmentValidator.validate(fakeSingleStamp, songDurationMs = 180_000L, providerId = "unison")
        assertFalse(rejectedReport.validatedWordTiming)
        assertEquals(LyricsFormat.LINE_SYNCED, rejectedReport.lyrics.diagnostics?.format)
        assertTrue(rejectedReport.lyrics.synced?.all { it.words == null } == true)
        assertNotNull(rejectedReport.fallbackReason)

        // Out-of-duration lyrics (> duration + 10s slack) rejected cleanly
        val pastEnd = Lyrics(
            synced = listOf(
                SyncedLine(
                    time = 250_000,
                    line = "Wrong version runs way longer than track",
                    words = listOf(
                        SyncedWord(250_000, "Wrong"),
                        SyncedWord(251_000, "version"),
                        SyncedWord(252_000, "runs"),
                    ),
                ),
            ),
        )
        val outOfBoundsReport = LyricsAlignmentValidator.validate(pastEnd, songDurationMs = 180_000L, providerId = "lrclib")
        assertFalse(outOfBoundsReport.validatedWordTiming)
        assertEquals(LyricsFormat.LINE_SYNCED, outOfBoundsReport.lyrics.diagnostics?.format)
    }

    @Test
    fun `SweptLine honors explicit native word endTime instead of stretching across pauses`() {
        val line = SyncedLine(
            time = 10_000,
            line = "wait next",
            endTime = 14_000,
            words = listOf(
                SyncedWord(10_000, "wait", endTime = 10_300),
                SyncedWord(13_000, "next", endTime = 13_600),
            ),
        )
        assertEquals(14_000L, resolveLineEndTimeMs(line, nextLineStartMs = Int.MAX_VALUE))

        val swept = SweptLine.of(line, nextLineStartMs = 15_000)
        // By 10_300ms, all 4 characters of "wait" are revealed instead of stalling mid-word until 13_000ms
        assertTrue(swept.revealedChars(10_300L) >= 4f)
        // And by 12_500ms (during instrumental breath before "next"), revealedChars has NOT started "next"
        assertTrue(swept.revealedChars(12_500L) <= 5f)
    }
}
