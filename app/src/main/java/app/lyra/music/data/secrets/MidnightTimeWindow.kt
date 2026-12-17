package app.lyra.music.data.secrets

import java.util.Calendar
import java.util.Locale

/**
 * Pure local device-time utilities governing **Midnight Mode** visibility (`12:00 AM` to `3:59 AM` inclusive).
 *
 * Uses strictly the device's local [Calendar] with zero network, server, or location access.
 */
object MidnightTimeWindow {
    const val START_HOUR_INCLUSIVE = 0
    const val END_HOUR_INCLUSIVE = 3

    fun isWithinWindow(hour24: Int, minute: Int): Boolean =
        hour24 in START_HOUR_INCLUSIVE..END_HOUR_INCLUSIVE && minute in 0..59

    fun isActiveNow(calendarProvider: () -> Calendar = { Calendar.getInstance() }): Boolean {
        val cal = calendarProvider()
        return isWithinWindow(
            hour24 = cal.get(Calendar.HOUR_OF_DAY),
            minute = cal.get(Calendar.MINUTE),
        )
    }

    /** Formats local device time cleanly in 12-hour nocturnal typography (e.g. `12:04 AM`). */
    fun formatClock(hour24: Int, minute: Int): String {
        val normalizedHour = ((hour24 % 24) + 24) % 24
        val normalizedMinute = minute.coerceIn(0, 59)
        val isPm = normalizedHour >= 12
        val hour12 = when (val h = normalizedHour % 12) {
            0 -> 12
            else -> h
        }
        val suffix = if (isPm) "PM" else "AM"
        return String.format(Locale.US, "%d:%02d %s", hour12, normalizedMinute, suffix)
    }

    fun formatNow(calendarProvider: () -> Calendar = { Calendar.getInstance() }): String {
        val cal = calendarProvider()
        return formatClock(
            hour24 = cal.get(Calendar.HOUR_OF_DAY),
            minute = cal.get(Calendar.MINUTE),
        )
    }

    /** Returns milliseconds until the next local minute boundary to avoid 1s polling battery drain. */
    fun millisUntilNextMinute(calendarProvider: () -> Calendar = { Calendar.getInstance() }): Long {
        val cal = calendarProvider()
        val second = cal.get(Calendar.SECOND).coerceIn(0, 59)
        val ms = cal.get(Calendar.MILLISECOND).coerceIn(0, 999)
        val remaining = ((60 - second) * 1000L) - ms + 60L
        return remaining.coerceIn(500L, 60_500L)
    }
}
