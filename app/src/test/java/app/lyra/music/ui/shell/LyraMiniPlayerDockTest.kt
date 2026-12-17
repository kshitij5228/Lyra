package app.lyra.music.ui.shell

import app.lyra.music.data.preferences.AppSettings
import org.junit.Assert.assertEquals
import org.junit.Test

class LyraMiniPlayerDockTest {

    @Test
    fun `resolveMiniPlayerSwipeOutcome returns NONE below threshold`() {
        assertEquals(
            MiniPlayerSwipeOutcome.NONE,
            resolveMiniPlayerSwipeOutcome(deltaPx = 40f, thresholdPx = 100f, swipeMode = AppSettings.MINI_SWIPE_TRACKS),
        )
        assertEquals(
            MiniPlayerSwipeOutcome.NONE,
            resolveMiniPlayerSwipeOutcome(deltaPx = -99f, thresholdPx = 100f, swipeMode = AppSettings.MINI_SWIPE_DISMISS),
        )
    }

    @Test
    fun `resolveMiniPlayerSwipeOutcome returns NONE when swipe is off`() {
        assertEquals(
            MiniPlayerSwipeOutcome.NONE,
            resolveMiniPlayerSwipeOutcome(deltaPx = -250f, thresholdPx = 100f, swipeMode = AppSettings.MINI_SWIPE_OFF),
        )
        assertEquals(
            MiniPlayerSwipeOutcome.NONE,
            resolveMiniPlayerSwipeOutcome(deltaPx = 250f, thresholdPx = 100f, swipeMode = AppSettings.MINI_SWIPE_OFF),
        )
    }

    @Test
    fun `resolveMiniPlayerSwipeOutcome maps tracks mode left swipe to NEXT and right swipe to PREVIOUS`() {
        assertEquals(
            MiniPlayerSwipeOutcome.NEXT,
            resolveMiniPlayerSwipeOutcome(deltaPx = -100f, thresholdPx = 100f, swipeMode = AppSettings.MINI_SWIPE_TRACKS),
        )
        assertEquals(
            MiniPlayerSwipeOutcome.PREVIOUS,
            resolveMiniPlayerSwipeOutcome(deltaPx = 100f, thresholdPx = 100f, swipeMode = AppSettings.MINI_SWIPE_TRACKS),
        )
    }

    @Test
    fun `resolveMiniPlayerSwipeOutcome maps dismiss mode past threshold to DISMISS`() {
        assertEquals(
            MiniPlayerSwipeOutcome.DISMISS,
            resolveMiniPlayerSwipeOutcome(deltaPx = -140f, thresholdPx = 100f, swipeMode = AppSettings.MINI_SWIPE_DISMISS),
        )
        assertEquals(
            MiniPlayerSwipeOutcome.DISMISS,
            resolveMiniPlayerSwipeOutcome(deltaPx = 140f, thresholdPx = 100f, swipeMode = AppSettings.MINI_SWIPE_DISMISS),
        )
    }

    @Test
    fun `computeMiniDockProgressFraction guards zero negative and overflow bounds`() {
        assertEquals(0f, computeMiniDockProgressFraction(positionMs = 0L, durationMs = 0L), 0.0001f)
        assertEquals(0f, computeMiniDockProgressFraction(positionMs = 1_000L, durationMs = -5L), 0.0001f)
        assertEquals(0f, computeMiniDockProgressFraction(positionMs = -500L, durationMs = 1_000L), 0.0001f)
        assertEquals(0.5f, computeMiniDockProgressFraction(positionMs = 500L, durationMs = 1_000L), 0.0001f)
        assertEquals(1f, computeMiniDockProgressFraction(positionMs = 2_000L, durationMs = 1_000L), 0.0001f)
    }
}
