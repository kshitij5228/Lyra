package app.lyra.music.data.secrets

/**
 * Pure, clock-injectable rolling-window tap detector for **Rhythm Protocol**.
 *
 * Unlocks strictly when [targetTaps] (`4`) taps arrive within a total rolling span of [windowMs]
 * (`1500ms`), preventing accidental slow album artwork taps from accumulating into an activation.
 */
class FourTapDetector(
    val targetTaps: Int = DEFAULT_TARGET_TAPS,
    val windowMs: Long = DEFAULT_WINDOW_MS,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
) {
    init {
        require(targetTaps >= 2) { "targetTaps must be at least 2" }
        require(windowMs > 0L) { "windowMs must be positive" }
    }

    private val lock = Any()
    private val tapTimestampsMs = ArrayDeque<Long>(targetTaps)

    val currentCount: Int
        get() = synchronized(lock) { tapTimestampsMs.size }

    fun onTap(nowMs: Long = clockMs()): Boolean = synchronized(lock) {
        if (tapTimestampsMs.isNotEmpty() && nowMs < tapTimestampsMs.last()) {
            tapTimestampsMs.clear()
        } else {
            while (tapTimestampsMs.isNotEmpty() && nowMs - tapTimestampsMs.first() > windowMs) {
                tapTimestampsMs.removeFirst()
            }
        }

        tapTimestampsMs.addLast(nowMs)
        if (tapTimestampsMs.size >= targetTaps) {
            tapTimestampsMs.clear()
            return@synchronized true
        }
        false
    }

    fun reset() = synchronized(lock) {
        tapTimestampsMs.clear()
    }

    companion object {
        const val DEFAULT_TARGET_TAPS = 4
        const val DEFAULT_WINDOW_MS = 1500L
    }
}
