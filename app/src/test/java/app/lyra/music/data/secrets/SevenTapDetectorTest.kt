package app.lyra.music.data.secrets

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SevenTapDetectorTest {

    @Test
    fun sixTapsWithinWindowDoNotUnlock() {
        var now = 1_000L
        val detector = SevenTapDetector(clockMs = { now })

        repeat(6) { index ->
            now += 150L
            val progress = detector.onTap()
            assertFalse("Tap ${index + 1} must not unlock", progress.unlocked)
            assertEquals(index + 1, progress.count)
        }
        assertEquals(6, detector.currentCount)
    }

    @Test
    fun sevenTapsWithin1500msUnlockAndResetCounter() {
        var now = 10_000L
        val detector = SevenTapDetector(clockMs = { now })

        repeat(6) {
            assertFalse(detector.onTap().unlocked)
            now += 200L
        }
        // Span = 1200ms <= 1500ms
        val seventh = detector.onTap()
        assertTrue(seventh.unlocked)
        assertEquals(7, seventh.targetTaps)
        // Detector resets after unlock so an accidental 8th tap does not re-trigger immediately
        assertEquals(0, detector.currentCount)
    }

    @Test
    fun seventhTapAt1500msIdleUnlocksButAt1501msResets() {
        var now = 0L
        val inclusiveDetector = SevenTapDetector(clockMs = { now })
        // 7 taps each 450ms apart (total 2700ms, each gap <= 1500ms) -> unlocks on 7th!
        repeat(6) {
            assertFalse(inclusiveDetector.onTap().unlocked)
            now += 450L
        }
        assertTrue(inclusiveDetector.onTap().unlocked)

        now = 0L
        val expiredDetector = SevenTapDetector(clockMs = { now })
        repeat(6) {
            assertFalse(expiredDetector.onTap().unlocked)
            now += 200L
        }
        now += 1501L // idle gap > 1500ms resets sequence to 1
        val seventh = expiredDetector.onTap()
        assertFalse(seventh.unlocked)
        assertTrue(seventh.wasReset)
        assertEquals(1, seventh.count)
    }

    @Test
    fun pauseLongerThanWindowResetsTapSequence() {
        var now = 5_000L
        val detector = SevenTapDetector(clockMs = { now })

        repeat(5) {
            assertFalse(detector.onTap().unlocked)
            now += 100L
        }
        assertEquals(5, detector.currentCount)

        // Pause longer than 1500ms
        now += 1_600L
        val afterTimeout = detector.onTap()
        assertFalse(afterTimeout.unlocked)
        assertTrue(afterTimeout.wasReset)
        assertEquals(1, afterTimeout.count)
    }

    @Test
    fun continuousSlowTapsNeverAccumulateIntoUnlock() {
        var now = 0L
        val detector = SevenTapDetector(clockMs = { now })

        repeat(15) {
            val progress = detector.onTap()
            assertFalse("Slow tap every 1600ms must never unlock", progress.unlocked)
            assertEquals(1, progress.count)
            now += 1600L
        }
    }

    @Test
    fun subtleApproachFeedbackTriggersOnlyOnFifthAndSixthTap() {
        var now = 1_000L
        val detector = SevenTapDetector(clockMs = { now })

        val results = (1..7).map {
            now += 100L
            detector.onTap()
        }

        assertFalse(results[0].isFinalApproach)
        assertFalse(results[1].isFinalApproach)
        assertFalse(results[2].isFinalApproach)
        assertFalse(results[3].isFinalApproach)
        assertTrue(results[4].isFinalApproach) // 5th tap
        assertTrue(results[5].isFinalApproach) // 6th tap
        assertTrue(results[6].unlocked) // 7th tap
        assertFalse(results[6].isFinalApproach)
    }

    @Test
    fun canTriggerAgainCleanlyOnSubsequentSequence() {
        var now = 0L
        val detector = SevenTapDetector(clockMs = { now })

        repeat(7) { index ->
            now += 100L
            val progress = detector.onTap()
            assertEquals(index == 6, progress.unlocked)
        }

        // Immediate stray 8th tap starts a fresh sequence at 1
        now += 100L
        val stray = detector.onTap()
        assertFalse(stray.unlocked)
        assertEquals(1, stray.count)

        // Complete the fresh sequence (6 more taps within 1500ms)
        repeat(5) {
            now += 100L
            assertFalse(detector.onTap().unlocked)
        }
        now += 100L
        assertTrue(detector.onTap().unlocked)
    }
}
