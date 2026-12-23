package app.lyra.music.playback

import app.lyra.music.data.preferences.AppSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VolumeZeroPauseTrackerTest {
    @Test
    fun appSettingsDefaultsMatchExpectedPlaybackAndSwipeBehavior() {
        val defaults = AppSettings()
        assertTrue(defaults.pauseOnVolumeZero)
        assertTrue(defaults.resumeOnHeadphones)
        assertEquals("next", defaults.swipeLeft)
    }

    @Test
    fun pausesAtZeroAndResumesWhenVolumeIncreases() {
        val tracker = VolumeZeroPauseTracker()
        val pause = tracker.onVolumeChange(
            enabled = true,
            jamActive = false,
            sleepTimerPaused = false,
            isPlaying = true,
            playWhenReady = true,
            hasCurrentMedia = true,
            volume = 0,
            muted = false,
        )
        assertEquals(VolumeZeroAction.PAUSE, pause)
        assertTrue(tracker.pausedByVolumeZero)

        val resume = tracker.onVolumeChange(
            enabled = true,
            jamActive = false,
            sleepTimerPaused = false,
            isPlaying = false,
            playWhenReady = false,
            hasCurrentMedia = true,
            volume = 5,
            muted = false,
        )
        assertEquals(VolumeZeroAction.RESUME, resume)
        assertFalse(tracker.pausedByVolumeZero)
    }

    @Test
    fun doesNotResumeAfterNoisyUnplugOrManualResumeOrSleepTimer() {
        val tracker = VolumeZeroPauseTracker()
        tracker.onVolumeChange(
            enabled = true,
            jamActive = false,
            sleepTimerPaused = false,
            isPlaying = true,
            playWhenReady = true,
            hasCurrentMedia = true,
            volume = 0,
            muted = false,
        )
        tracker.onPlayWhenReadyChanged(playWhenReady = false, noisy = true)
        assertEquals(
            VolumeZeroAction.NONE,
            tracker.onVolumeChange(
                enabled = true,
                jamActive = false,
                sleepTimerPaused = false,
                isPlaying = false,
                playWhenReady = false,
                hasCurrentMedia = true,
                volume = 6,
                muted = false,
            ),
        )

        tracker.onVolumeChange(
            enabled = true,
            jamActive = false,
            sleepTimerPaused = false,
            isPlaying = true,
            playWhenReady = true,
            hasCurrentMedia = true,
            volume = 0,
            muted = true,
        )
        assertEquals(
            VolumeZeroAction.NONE,
            tracker.onVolumeChange(
                enabled = true,
                jamActive = false,
                sleepTimerPaused = true,
                isPlaying = false,
                playWhenReady = false,
                hasCurrentMedia = true,
                volume = 6,
                muted = false,
            ),
        )
    }

    @Test
    fun doesNothingWhenDisabledOrJamActive() {
        val tracker = VolumeZeroPauseTracker()
        assertEquals(
            VolumeZeroAction.NONE,
            tracker.onVolumeChange(
                enabled = false,
                jamActive = false,
                sleepTimerPaused = false,
                isPlaying = true,
                playWhenReady = true,
                hasCurrentMedia = true,
                volume = 0,
                muted = false,
            ),
        )
        assertEquals(
            VolumeZeroAction.NONE,
            tracker.onVolumeChange(
                enabled = true,
                jamActive = true,
                sleepTimerPaused = false,
                isPlaying = true,
                playWhenReady = true,
                hasCurrentMedia = true,
                volume = 0,
                muted = false,
            ),
        )
    }
}
