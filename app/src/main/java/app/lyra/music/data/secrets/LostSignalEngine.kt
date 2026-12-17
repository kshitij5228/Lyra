package app.lyra.music.data.secrets

import kotlin.math.PI
import kotlin.math.sin

/**
 * Phases of the interactive offline transmission sequence inside **The Lost Signal**.
 */
enum class LostSignalPhase {
    INITIALIZING,
    DETECTED,
    RECOVERED,
}

/**
 * Pure, unit-testable state machine governing **The Lost Signal** transmission stabilization.
 *
 * Designed to stay effortless and forgiving: users can hold/trace smoothly across the waveform
 * or pulse step-by-step via accessible tap actions without losing partial lock progress.
 */
class LostSignalController(
    skipInitialization: Boolean = false,
) {
    var phase: LostSignalPhase = if (skipInitialization) LostSignalPhase.DETECTED else LostSignalPhase.INITIALIZING
        private set

    var stability: Float = 0f
        private set

    fun completeInitialization() {
        if (phase == LostSignalPhase.INITIALIZING) {
            phase = LostSignalPhase.DETECTED
        }
    }

    /**
     * Advances stabilization by [delta] in `0f..1f`. Returns `true` on the exact transition into
     * [LostSignalPhase.RECOVERED].
     */
    fun advanceStabilization(delta: Float): Boolean {
        if (phase == LostSignalPhase.INITIALIZING) {
            phase = LostSignalPhase.DETECTED
        }
        if (phase == LostSignalPhase.RECOVERED) return false
        if (!delta.isFinite() || delta <= 0f) return false

        stability = (stability + delta).coerceIn(0f, 1f)
        if (stability >= LOCK_THRESHOLD) {
            stability = 1f
            phase = LostSignalPhase.RECOVERED
            return true
        }
        return false
    }

    /** Single accessible tap/pulse increment toward carrier lock (completes in 3 crisp taps). */
    fun pulseStabilize(): Boolean = advanceStabilization(TAP_IMPULSE)

    companion object {
        private const val LOCK_THRESHOLD = 0.995f
        private const val TAP_IMPULSE = 0.34f
    }
}

/**
 * Pure waveform and fragmented-transmission synthesis for **The Lost Signal** visuals.
 */
object LostSignalWaveform {
    private const val TWO_PI = (2.0 * PI).toFloat()
    private val STATIC_GLYPHS = charArrayOf('·', '∶', '—', '◌')

    /**
     * Normalized vertical displacement in `[-1f..1f]` at horizontal coordinate [xNorm] (`0f..1f`).
     * Interference diminishes smoothly as [stability] rises from `0f` to `1f`.
     */
    fun sampleDisplacement(
        xNorm: Float,
        phaseRad: Float,
        stability: Float,
    ): Float {
        val x = xNorm.coerceIn(0f, 1f)
        val lock = stability.coerceIn(0f, 1f)
        val edgeFade = sin(x * PI.toFloat()).coerceIn(0f, 1f)

        val carrier = sin(x * TWO_PI * 2.2f + phaseRad) * 0.62f +
            sin(x * TWO_PI * 4.4f - phaseRad * 0.65f) * 0.22f

        val noiseAmount = (1f - lock)
        val interference = (
            sin(x * 41f + phaseRad * 4.7f) * 0.45f +
                sin(x * 73f - phaseRad * 6.3f) * 0.30f +
                sin(x * 113f + phaseRad * 9.1f) * 0.25f
            ) * noiseAmount

        return ((carrier * (0.48f + 0.52f * lock) + interference) * edgeFade).coerceIn(-1f, 1f)
    }

    /**
     * Reveals characters of [target] progressively based on [stability] (`0f..1f`), replacing
     * unresolved characters with restrained static markers instead of generic cipher gibberish.
     */
    fun decodeFragmentedText(
        target: String,
        stability: Float,
        jitterStep: Int,
    ): String {
        val lock = stability.coerceIn(0f, 1f)
        if (lock >= 0.995f) return target

        val builder = StringBuilder(target.length)
        for (i in target.indices) {
            val ch = target[i]
            if (ch == ' ' || ch == '\n') {
                builder.append(ch)
                continue
            }
            // Deterministic threshold per character position so fragments solidify progressively
            val threshold = ((i * 37 + 13) % 100) / 105f
            if (lock >= threshold) {
                builder.append(ch)
            } else {
                val glyphIdx = ((i + jitterStep).coerceAtLeast(0)) % STATIC_GLYPHS.size
                builder.append(STATIC_GLYPHS[glyphIdx])
            }
        }
        return builder.toString()
    }
}
