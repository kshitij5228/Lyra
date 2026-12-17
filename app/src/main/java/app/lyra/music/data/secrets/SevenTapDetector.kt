package app.lyra.music.data.secrets

/**
 * Snapshot produced for each tap handled by [SevenTapDetector].
 */
data class SevenTapProgress(
    val count: Int,
    val targetTaps: Int,
    val unlocked: Boolean,
    val isFinalApproach: Boolean,
    val wasReset: Boolean,
)

/**
 * Pure, clock-injectable rolling-window tap detector for The Seven Taps Easter Egg.
 *
 * All [targetTaps] taps must fall within [windowMs]; expired taps outside the rolling window
 * are discarded automatically, preventing accidental slow clicks from accumulating into an unlock.
 */
class SevenTapDetector(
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

    fun onTap(nowMs: Long = clockMs()): SevenTapProgress = synchronized(lock) {
        val hadPending = tapTimestampsMs.isNotEmpty()
        if (hadPending && (nowMs < tapTimestampsMs.last() || nowMs - tapTimestampsMs.last() > windowMs)) {
            tapTimestampsMs.clear()
        }
        val wasReset = hadPending && tapTimestampsMs.isEmpty()

        tapTimestampsMs.addLast(nowMs)
        val count = tapTimestampsMs.size
        if (count >= targetTaps) {
            tapTimestampsMs.clear()
            return@synchronized SevenTapProgress(
                count = targetTaps,
                targetTaps = targetTaps,
                unlocked = true,
                isFinalApproach = false,
                wasReset = wasReset,
            )
        }

        val finalApproachStart = (targetTaps - FINAL_APPROACH_TAPS).coerceAtLeast(1)
        SevenTapProgress(
            count = count,
            targetTaps = targetTaps,
            unlocked = false,
            isFinalApproach = count >= finalApproachStart,
            wasReset = wasReset,
        )
    }

    fun reset() = synchronized(lock) {
        tapTimestampsMs.clear()
    }

    companion object {
        const val DEFAULT_TARGET_TAPS = 7
        const val DEFAULT_WINDOW_MS = 1500L
        private const val FINAL_APPROACH_TAPS = 2
    }
}
