package app.lyra.music.playback

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class SleepTimerTest {
    private var fakeNowMs = 1_000_000L

    @Before
    fun setUp() {
        fakeNowMs = 1_000_000L
        SleepTimer.clockMs = { fakeNowMs }
        SleepTimer.cancel()
        SleepTimer.clearPausedByTimer()
    }

    @After
    fun tearDown() {
        SleepTimer.cancel()
        SleepTimer.clearPausedByTimer()
        SleepTimer.clockMs = { android.os.SystemClock.elapsedRealtime() }
    }

    @Test
    fun startTracksCountdownAndClampsAfterExpiry() {
        SleepTimer.start(15)
        assertEquals(15, SleepTimer.minutes.value)
        assertEquals(0, SleepTimer.songsLeft.value)
        assertEquals(fakeNowMs + 15 * 60_000L, SleepTimer.deadline.value)
        assertEquals(15 * 60_000L, SleepTimer.remainingMs())

        fakeNowMs += 5 * 60_000L
        assertEquals(10 * 60_000L, SleepTimer.remainingMs())

        fakeNowMs += 20 * 60_000L
        assertEquals(0L, SleepTimer.remainingMs())
    }

    @Test
    fun startRejectsNonPositiveAndClampsAboveMaxMinutes() {
        SleepTimer.start(30)
        assertEquals(30, SleepTimer.minutes.value)

        SleepTimer.start(0)
        assertNull(SleepTimer.minutes.value)
        assertNull(SleepTimer.deadline.value)
        assertEquals(0, SleepTimer.songsLeft.value)

        SleepTimer.start(-10)
        assertNull(SleepTimer.minutes.value)
        assertNull(SleepTimer.deadline.value)

        SleepTimer.start(SleepTimer.MAX_MINUTES + 120)
        assertEquals(SleepTimer.MAX_MINUTES, SleepTimer.minutes.value)
        assertEquals(SleepTimer.MAX_MINUTES * 60_000L, SleepTimer.remainingMs())
    }

    @Test
    fun replacingTimerResetsPreviousModeWithoutDuplicatingState() {
        SleepTimer.startAfterSongs(4)
        assertEquals(4, SleepTimer.songsLeft.value)
        assertNull(SleepTimer.deadline.value)

        SleepTimer.start(25)
        assertEquals(0, SleepTimer.songsLeft.value)
        assertEquals(25, SleepTimer.minutes.value)
        assertEquals(25 * 60_000L, SleepTimer.remainingMs())

        fakeNowMs += 10_000L
        SleepTimer.start(45)
        assertEquals(45, SleepTimer.minutes.value)
        assertEquals(45 * 60_000L, SleepTimer.remainingMs())

        SleepTimer.startAfterSongs(2)
        assertNull(SleepTimer.deadline.value)
        assertEquals(null, SleepTimer.minutes.value)
        assertEquals(2, SleepTimer.songsLeft.value)
    }

    @Test
    fun songFinishedDecrementsToOneAndStaysUntilCancelled() {
        SleepTimer.startAfterSongs(3)
        assertEquals(3, SleepTimer.songsLeft.value)
        SleepTimer.songFinished()
        assertEquals(2, SleepTimer.songsLeft.value)
        SleepTimer.songFinished()
        assertEquals(1, SleepTimer.songsLeft.value)
        SleepTimer.songFinished()
        assertEquals(1, SleepTimer.songsLeft.value)

        SleepTimer.cancel()
        assertEquals(0, SleepTimer.songsLeft.value)
    }

    @Test
    fun pausedByTimerFlagPreventsHeadphoneAutoResumeUntilCleared() {
        assertFalse(SleepTimer.pausedByTimer)
        SleepTimer.markPausedByTimer()
        assertTrue(SleepTimer.pausedByTimer)

        // Cancelling the timer after pause keeps pausedByTimer true until playback resumes or a new timer starts.
        SleepTimer.cancel()
        assertTrue(SleepTimer.pausedByTimer)

        SleepTimer.start(15)
        assertFalse(SleepTimer.pausedByTimer)

        SleepTimer.markPausedByTimer()
        SleepTimer.clearPausedByTimer()
        assertFalse(SleepTimer.pausedByTimer)
    }

    @Test
    fun sliderConversionRoundTripsEveryFiveMinuteStep() {
        for (m in SleepTimer.STEP_MINUTES..SleepTimer.MAX_MINUTES step SleepTimer.STEP_MINUTES) {
            assertEquals(m, SleepTimer.minutesAt(SleepTimer.fractionOf(m)))
        }
    }
}
