package app.lyra.music.data.secrets

import java.util.Calendar
import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MidnightTimeWindowTest {

    @Test
    fun crescentVisibleAtMidnightThrough359AmAndHiddenAt4AmAndDaytime() {
        assertTrue(MidnightTimeWindow.isWithinWindow(0, 0))   // 12:00 AM
        assertTrue(MidnightTimeWindow.isWithinWindow(0, 1))   // 12:01 AM
        assertTrue(MidnightTimeWindow.isWithinWindow(1, 30))  // 1:30 AM
        assertTrue(MidnightTimeWindow.isWithinWindow(3, 59))  // 3:59 AM

        assertFalse(MidnightTimeWindow.isWithinWindow(4, 0))  // 4:00 AM
        assertFalse(MidnightTimeWindow.isWithinWindow(12, 0)) // 12:00 PM
        assertFalse(MidnightTimeWindow.isWithinWindow(15, 45))
        assertFalse(MidnightTimeWindow.isWithinWindow(23, 59))
    }

    @Test
    fun crossesMidnightAndDateChangeCleanlyWithLocalCalendar() {
        fun calAt(year: Int, month: Int, day: Int, hour: Int, minute: Int): Calendar =
            Calendar.getInstance(TimeZone.getDefault()).apply {
                set(year, month, day, hour, minute, 0)
            }

        assertFalse(MidnightTimeWindow.isActiveNow { calAt(2026, Calendar.DECEMBER, 13, 23, 59) })
        assertTrue(MidnightTimeWindow.isActiveNow { calAt(2026, Calendar.DECEMBER, 14, 0, 0) })
        assertTrue(MidnightTimeWindow.isActiveNow { calAt(2026, Calendar.DECEMBER, 14, 3, 59) })
        assertFalse(MidnightTimeWindow.isActiveNow { calAt(2026, Calendar.DECEMBER, 14, 4, 0) })
    }

    @Test
    fun clockFormattingMatches12HourMidnightStyle() {
        assertEquals("12:00 AM", MidnightTimeWindow.formatClock(0, 0))
        assertEquals("12:09 AM", MidnightTimeWindow.formatClock(0, 9))
        assertEquals("3:59 AM", MidnightTimeWindow.formatClock(3, 59))
        assertEquals("1:15 PM", MidnightTimeWindow.formatClock(13, 15))
    }
}
