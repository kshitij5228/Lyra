package app.lyra.music.data.secrets

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LostSignalEngineTest {

    @Test
    fun controllerTransitionsFromInitializingToDetectedAndRecoversOnStabilization() {
        val controller = LostSignalController()
        assertEquals(LostSignalPhase.INITIALIZING, controller.phase)
        assertEquals(0f, controller.stability, 0.0001f)

        controller.completeInitialization()
        assertEquals(LostSignalPhase.DETECTED, controller.phase)

        assertFalse(controller.pulseStabilize())
        assertEquals(LostSignalPhase.DETECTED, controller.phase)
        assertFalse(controller.pulseStabilize())
        assertTrue(controller.pulseStabilize())

        assertEquals(LostSignalPhase.RECOVERED, controller.phase)
        assertEquals(1f, controller.stability, 0.0001f)

        // Extra pulses after recovery are safely no-ops
        assertFalse(controller.pulseStabilize())
        assertEquals(LostSignalPhase.RECOVERED, controller.phase)
    }

    @Test
    fun continuousTraceAdvancesAndClampsCleanly() {
        val controller = LostSignalController(skipInitialization = true)
        assertEquals(LostSignalPhase.DETECTED, controller.phase)

        // Invalid or non-positive deltas do not corrupt stability
        assertFalse(controller.advanceStabilization(Float.NaN))
        assertFalse(controller.advanceStabilization(-0.5f))
        assertEquals(0f, controller.stability, 0.0001f)

        assertFalse(controller.advanceStabilization(0.50f))
        assertEquals(0.50f, controller.stability, 0.0001f)

        assertTrue(controller.advanceStabilization(0.55f))
        assertEquals(1f, controller.stability, 0.0001f)
        assertEquals(LostSignalPhase.RECOVERED, controller.phase)
    }

    @Test
    fun fragmentedTextResolvesProgressivelyAndMatchesExactMessageAtLock() {
        val original = "Some melodies live in the quiet spaces."

        val zeroLock = LostSignalWaveform.decodeFragmentedText(original, stability = 0f, jitterStep = 1)
        assertEquals(original.length, zeroLock.length)
        assertNotEquals(original, zeroLock)

        val partialLock = LostSignalWaveform.decodeFragmentedText(original, stability = 0.55f, jitterStep = 2)
        assertEquals(original.length, partialLock.length)

        val fullLock = LostSignalWaveform.decodeFragmentedText(original, stability = 1f, jitterStep = 99)
        assertEquals(original, fullLock)
    }

    @Test
    fun signalWaveformProducesBoundedDisplacementsAcrossAllStabilities() {
        for (stability in listOf(0f, 0.25f, 0.75f, 1f)) {
            for (step in 0..20) {
                val x = step / 20f
                val d = LostSignalWaveform.sampleDisplacement(
                    xNorm = x,
                    phaseRad = 1.4f,
                    stability = stability,
                )
                assertTrue("Displacement must be finite and within [-1..1]", d.isFinite() && d in -1f..1f)
            }
        }
    }
}
