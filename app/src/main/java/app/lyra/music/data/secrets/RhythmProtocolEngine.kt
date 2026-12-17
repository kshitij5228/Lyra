package app.lyra.music.data.secrets

import kotlin.random.Random

/**
 * Four distinct visual nodes used in **Rhythm Protocol**.
 */
enum class RhythmNode(
    val index: Int,
    val code: String,
) {
    SOL(0, "SOL"),
    ARC(1, "ARC"),
    PULSE(2, "PULSE"),
    PHASE(3, "PHASE"),
}

enum class RhythmGamePhase {
    SHOWING_SEQUENCE,
    AWAITING_INPUT,
    LEVEL_CLEARED,
    FAILED_ATTEMPT,
    COMPLETED,
}

enum class RhythmStepOutcome {
    IGNORED,
    STEP_ACCEPTED,
    LEVEL_CLEARED,
    PROTOCOL_COMPLETED,
    FAILED,
}

/**
 * Pure, deterministic five-level sequence-memory engine for **Rhythm Protocol**.
 *
 * Levels advance through sequence lengths `3, 4, 5, 6, 8` with instant retry support and zero
 * side effects on audio playback.
 */
class RhythmProtocolEngine(
    private val random: Random = Random.Default,
) {
    var currentLevelIndex: Int = 0
        private set

    var sequence: List<RhythmNode> = emptyList()
        private set

    var inputIndex: Int = 0
        private set

    var phase: RhythmGamePhase = RhythmGamePhase.SHOWING_SEQUENCE
        private set

    val currentLevelNumber: Int
        get() = currentLevelIndex + 1

    val totalLevels: Int
        get() = LEVEL_LENGTHS.size

    val stepDwellMs: Long
        get() = LEVEL_DWELL_MS[currentLevelIndex.coerceIn(0, LEVEL_DWELL_MS.lastIndex)]

    init {
        startNewGame()
    }

    fun startNewGame() {
        currentLevelIndex = 0
        inputIndex = 0
        sequence = generateSequence(LEVEL_LENGTHS[0])
        phase = RhythmGamePhase.SHOWING_SEQUENCE
    }

    fun onSequencePlaybackFinished() {
        if (phase == RhythmGamePhase.SHOWING_SEQUENCE) {
            inputIndex = 0
            phase = RhythmGamePhase.AWAITING_INPUT
        }
    }

    fun submitTap(node: RhythmNode): RhythmStepOutcome {
        if (phase != RhythmGamePhase.AWAITING_INPUT) {
            return RhythmStepOutcome.IGNORED
        }
        val expected = sequence.getOrNull(inputIndex) ?: return RhythmStepOutcome.IGNORED
        if (node != expected) {
            phase = RhythmGamePhase.FAILED_ATTEMPT
            return RhythmStepOutcome.FAILED
        }

        inputIndex++
        if (inputIndex < sequence.size) {
            return RhythmStepOutcome.STEP_ACCEPTED
        }

        return if (currentLevelIndex + 1 < LEVEL_LENGTHS.size) {
            phase = RhythmGamePhase.LEVEL_CLEARED
            RhythmStepOutcome.LEVEL_CLEARED
        } else {
            phase = RhythmGamePhase.COMPLETED
            RhythmStepOutcome.PROTOCOL_COMPLETED
        }
    }

    fun advanceToNextLevel() {
        if (currentLevelIndex + 1 >= LEVEL_LENGTHS.size) return
        currentLevelIndex++
        inputIndex = 0
        sequence = generateSequence(LEVEL_LENGTHS[currentLevelIndex])
        phase = RhythmGamePhase.SHOWING_SEQUENCE
    }

    fun retryCurrentLevel() {
        if (phase != RhythmGamePhase.FAILED_ATTEMPT) return
        inputIndex = 0
        phase = RhythmGamePhase.SHOWING_SEQUENCE
    }

    private fun generateSequence(length: Int): List<RhythmNode> {
        val nodes = RhythmNode.entries
        val generated = List(length) { nodes[random.nextInt(nodes.size)] }.toMutableList()
        // Avoid monotonous single-node-repeated sequences so patterns stay visually readable.
        if (generated.size >= 2 && generated.distinct().size == 1) {
            val replacement = nodes[(generated[0].index + 1 + random.nextInt(nodes.size - 1)) % nodes.size]
            generated[generated.lastIndex] = replacement
        }
        return generated
    }

    companion object {
        val LEVEL_LENGTHS: List<Int> = listOf(3, 4, 5, 6, 8)
        private val LEVEL_DWELL_MS: List<Long> = listOf(520L, 470L, 420L, 380L, 340L)
    }
}
