package app.lyra.music.playback

import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.math.roundToInt

/**
 * The sleep timer. It holds a deadline, or a number of songs still to finish, and the playback
 * service watches both: the timer keeps running when the app's screens are gone, and nothing has
 * to tick for it to stay accurate. elapsedRealtime, so changing the clock can't cut it short.
 */
object SleepTimer {
    /** When to pause, on [SystemClock.elapsedRealtime], or null when no timed pause is set. */
    val deadline = MutableStateFlow<Long?>(null)

    /** The length that was chosen, so the picker can tick it. Null when off. */
    val minutes = MutableStateFlow<Int?>(null)

    /** Songs still to finish before pausing, the playing one included; 0 when off. */
    val songsLeft = MutableStateFlow(0)

    /** Lengths offered as rows; anything else is set on the custom page. */
    val PRESETS = listOf(15, 30, 45, 60)

    const val STEP_MINUTES = 5
    const val MAX_MINUTES = 720
    const val MAX_SONGS = 10

    /** The custom length a slider at [fraction] of its travel stands for. */
    fun minutesAt(fraction: Float): Int {
        val raw = STEP_MINUTES + fraction.coerceIn(0f, 1f) * (MAX_MINUTES - STEP_MINUTES)
        return (raw / STEP_MINUTES).roundToInt() * STEP_MINUTES
    }

    /** Where [minutes] sits along the custom slider, the inverse of [minutesAt]. */
    fun fractionOf(minutes: Int): Float =
        ((minutes - STEP_MINUTES).toFloat() / (MAX_MINUTES - STEP_MINUTES)).coerceIn(0f, 1f)

    /** Clock source, overridable by unit tests without Android [SystemClock]. */
    internal var clockMs: () -> Long = { SystemClock.elapsedRealtime() }

    /** True after the timer itself pauses playback, until playback resumes or another timer starts. */
    @Volatile var pausedByTimer: Boolean = false
        private set

    fun start(minutes: Int) {
        if (minutes <= 0) {
            cancel()
            return
        }
        val clamped = minutes.coerceAtMost(MAX_MINUTES)
        pausedByTimer = false
        songsLeft.value = 0
        this.minutes.value = clamped
        deadline.value = clockMs() + clamped * 60_000L
    }

    /** Pause once [count] songs have finished, the one playing now being the first. */
    fun startAfterSongs(count: Int) {
        pausedByTimer = false
        minutes.value = null
        deadline.value = null
        songsLeft.value = count.coerceIn(1, MAX_SONGS)
    }

    /** Marks that the sleep timer paused playback so headset reconnect does not undo it. */
    fun markPausedByTimer() {
        pausedByTimer = true
    }

    /** Clears the sleep-timer pause marker when playback resumes. */
    fun clearPausedByTimer() {
        pausedByTimer = false
    }

    fun cancel() {
        minutes.value = null
        deadline.value = null
        songsLeft.value = 0
    }

    /** A song played through to its end: one fewer to go. */
    fun songFinished() {
        if (songsLeft.value > 1) songsLeft.value -= 1
    }

    /** How long is left, or null when no timed pause is set. */
    fun remainingMs(): Long? =
        deadline.value?.let { (it - clockMs()).coerceAtLeast(0L) }
}
