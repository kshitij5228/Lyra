package app.lyra.music.ui.screens.primary

import app.lyra.music.data.jam.JamQueueItem
import app.lyra.music.data.jam.JamTrack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LyraJamLogicTest {

    private fun jamItem(itemId: String, title: String) = JamQueueItem(
        itemId = itemId,
        track = JamTrack(id = "t_$itemId", source = "ytm", title = title, artist = "Artist"),
        addedById = "u1",
        addedByName = "User",
        addedAtMs = 1L,
    )

    @Test
    fun `lyraJamNormalizeCode trims and uppercases room code`() {
        assertEquals("LOFI99", lyraJamNormalizeCode("  lofi99 "))
        assertEquals("", lyraJamNormalizeCode("   "))
    }

    @Test
    fun `lyraJamInitials formats single multi-word and blank names`() {
        assertEquals("KS", lyraJamInitials("Kshitij"))
        assertEquals("AS", lyraJamInitials("Aarav Sharma"))
        assertEquals("?", lyraJamInitials("  "))
    }

    @Test
    fun `lyraJamUpNextItems returns only entries after currentIndex preserving queue indices`() {
        val queue = listOf(
            jamItem("1", "Iktara"),
            jamItem("2", "Kesariya"),
            jamItem("3", "Ilahi"),
        )
        val upNext = lyraJamUpNextItems(queue, currentIndex = 0)
        assertEquals(listOf(1 to queue[1], 2 to queue[2]), upNext)
        assertTrue(lyraJamUpNextItems(queue, currentIndex = 2).isEmpty())
    }
}
