package app.lyra.music.data

internal object Presence {
    const val DEFAULT_INTERVAL_SEC = 300
    private const val MIN_INTERVAL_SEC = 60
    private const val MAX_INTERVAL_SEC = 3600

    /** The server's interval, held to a sane range; a missing one keeps the default. */
    fun clampInterval(seconds: Int): Int =
        if (seconds <= 0) DEFAULT_INTERVAL_SEC else seconds.coerceIn(MIN_INTERVAL_SEC, MAX_INTERVAL_SEC)

    /** The wait before the next ping, within 10% of the interval so installs do not ping in step. */
    fun jittered(intervalSec: Int, random: Double): Long =
        (intervalSec * 1000L * (0.9 + 0.2 * random.coerceIn(0.0, 1.0))).toLong()
}
