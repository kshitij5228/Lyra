package app.lyra.music.data.secrets

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RhythmProtocolEngineTest {

    @Test
    fun levelLengthsMatch3_4_5_6_8AndPlayThroughAllFiveLevelsToCompletion() {
        val engine = RhythmProtocolEngine(Random(2026))
        assertEquals(5, engine.totalLevels)
        assertEquals(RhythmProtocolEngine.LEVEL_LENGTHS, listOf(3, 4, 5, 6, 8))

        for (levelIdx in 0 until engine.totalLevels) {
            assertEquals(levelIdx + 1, engine.currentLevelNumber)
            val expectedSeq = engine.sequence
            assertEquals(RhythmProtocolEngine.LEVEL_LENGTHS[levelIdx], expectedSeq.size)
            assertEquals(RhythmGamePhase.SHOWING_SEQUENCE, engine.phase)
            assertTrue("Multi-step sequence should not be degenerate", expectedSeq.distinct().size >= 2)

            // Taps while showing sequence are ignored safely
            assertEquals(RhythmStepOutcome.IGNORED, engine.submitTap(RhythmNode.SOL))

            engine.onSequencePlaybackFinished()
            assertEquals(RhythmGamePhase.AWAITING_INPUT, engine.phase)

            expectedSeq.forEachIndexed { stepIdx, node ->
                val outcome = engine.submitTap(node)
                val isLastStep = stepIdx == expectedSeq.lastIndex
                val isLastLevel = levelIdx == engine.totalLevels - 1
                val expectedOutcome = when {
                    !isLastStep -> RhythmStepOutcome.STEP_ACCEPTED
                    isLastLevel -> RhythmStepOutcome.PROTOCOL_COMPLETED
                    else -> RhythmStepOutcome.LEVEL_CLEARED
                }
                assertEquals(expectedOutcome, outcome)
            }

            if (levelIdx < engine.totalLevels - 1) {
                assertEquals(RhythmGamePhase.LEVEL_CLEARED, engine.phase)
                engine.advanceToNextLevel()
            } else {
                assertEquals(RhythmGamePhase.COMPLETED, engine.phase)
            }
        }
    }

    @Test
    fun failureAllowsRetryingCurrentLevelWithoutResettingProgress() {
        val engine = RhythmProtocolEngine(Random(7))
        // Advance past Level 1 onto Level 2
        engine.onSequencePlaybackFinished()
        engine.sequence.forEach { engine.submitTap(it) }
        engine.advanceToNextLevel()
        assertEquals(2, engine.currentLevelNumber)
        val level2Seq = engine.sequence

        engine.onSequencePlaybackFinished()
        val wrongNode = RhythmNode.entries.first { it != level2Seq.first() }
        assertEquals(RhythmStepOutcome.FAILED, engine.submitTap(wrongNode))
        assertEquals(RhythmGamePhase.FAILED_ATTEMPT, engine.phase)

        // Additional taps while failed are ignored until retry
        assertEquals(RhythmStepOutcome.IGNORED, engine.submitTap(level2Seq.first()))

        engine.retryCurrentLevel()
        assertEquals(2, engine.currentLevelNumber)
        assertEquals(level2Seq, engine.sequence)
        assertEquals(RhythmGamePhase.SHOWING_SEQUENCE, engine.phase)

        engine.onSequencePlaybackFinished()
        level2Seq.forEachIndexed { idx, node ->
            val outcome = engine.submitTap(node)
            assertEquals(
                if (idx == level2Seq.lastIndex) RhythmStepOutcome.LEVEL_CLEARED else RhythmStepOutcome.STEP_ACCEPTED,
                outcome,
            )
        }
    }
}
