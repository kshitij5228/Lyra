package app.lyra.music.ui.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LyraPlayerWidgetsTest {

    @Test
    fun `lyraFormatPlayerTime formats minutes and hours cleanly`() {
        assertEquals("0:00", lyraFormatPlayerTime(-100L))
        assertEquals("0:05", lyraFormatPlayerTime(5_200L))
        assertEquals("3:45", lyraFormatPlayerTime(225_000L))
        assertEquals("1:01:02", lyraFormatPlayerTime(3_662_000L))
    }

    @Test
    fun `lyraScrubFractionToPosition clamps bounds and handles zero duration`() {
        assertEquals(0L, lyraScrubFractionToPosition(0.5f, 0L))
        assertEquals(0L, lyraScrubFractionToPosition(-0.25f, 10_000L))
        assertEquals(5_000L, lyraScrubFractionToPosition(0.5f, 10_000L))
        assertEquals(10_000L, lyraScrubFractionToPosition(1.5f, 10_000L))
    }

    @Test
    fun `shouldResetAutoScrollOnSeek triggers only when synced and jump exceeds threshold`() {
        assertFalse(shouldResetAutoScrollOnSeek(1_000L, 1_500L, showSynced = true))
        assertFalse(shouldResetAutoScrollOnSeek(1_000L, 3_500L, showSynced = true))
        assertTrue(shouldResetAutoScrollOnSeek(1_000L, 3_501L, showSynced = true))
        assertTrue(shouldResetAutoScrollOnSeek(10_000L, 2_000L, showSynced = true))
        assertFalse(shouldResetAutoScrollOnSeek(1_000L, 8_000L, showSynced = false))
    }
}
