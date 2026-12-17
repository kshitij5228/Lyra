package app.lyra.music.data.secrets

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FourTapDetectorTest {

    @Test
    fun threeTapsWithinWindowDoNotTrigger() {
        var now = 1_000L
        val detector = FourTapDetector(clockMs = { now })

        repeat(3) {
            assertFalse(detector.onTap())
            now += 200L
        }
        assertEquals(3, detector.currentCount)
    }

    @Test
    fun fourTapsWithin1500msTriggerAndReset() {
        var now = 5_000L
        val detector = FourTapDetector(clockMs = { now })

        repeat(3) {
            assertFalse(detector.onTap())
            now += 300L
        }
        assertTrue(detector.onTap())
        assertEquals(0, detector.currentCount)
    }

    @Test
    fun boundaryAt1500msInclusiveTriggersBut1501msDoesNot() {
        var now = 0L
        val inclusive = FourTapDetector(clockMs = { now })
        assertFalse(inclusive.onTap())
        now = 500L
        assertFalse(inclusive.onTap())
        now = 1000L
        assertFalse(inclusive.onTap())
        now = 1500L
        assertTrue(inclusive.onTap())

        now = 0L
        val expired = FourTapDetector(clockMs = { now })
        assertFalse(expired.onTap())
        now = 500L
        assertFalse(expired.onTap())
        now = 1000L
        assertFalse(expired.onTap())
        now = 1501L // first tap at t=0 pruned (> 1500ms)
        assertFalse(expired.onTap())
        assertEquals(3, expired.currentCount)
    }

    @Test
    fun slowTapsNeverAccumulateIntoTrigger() {
        var now = 0L
        val detector = FourTapDetector(clockMs = { now })

        repeat(20) {
            assertFalse("Slow taps every 550ms must never fit 4 in 1500ms", detector.onTap())
            now += 550L
        }
    }

    @Test
    fun revisitThroughSameFourTapTriggerWorksCleanly() {
        var now = 100L
        val detector = FourTapDetector(clockMs = { now })

        repeat(3) {
            assertFalse(detector.onTap())
            now += 150L
        }
        assertTrue(detector.onTap())

        now += 2_000L
        repeat(3) {
            assertFalse(detector.onTap())
            now += 150L
        }
        assertTrue(detector.onTap())
    }
}
