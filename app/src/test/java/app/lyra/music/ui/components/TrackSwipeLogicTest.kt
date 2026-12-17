package app.lyra.music.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TrackSwipeLogicTest {
    @Test
    fun `resolveSwipeReleaseAction ignores drags below threshold`() {
        val action = resolveSwipeReleaseAction(
            offsetPx = 120f,
            thresholdPx = 200f,
            right = TrackSwipeAction.ADD_TO_QUEUE,
            left = TrackSwipeAction.LIKE,
            alreadyTriggered = false,
        )
        assertNull(action)
    }

    @Test
    fun `resolveSwipeReleaseAction returns right action when past threshold and guards duplicates`() {
        val first = resolveSwipeReleaseAction(
            offsetPx = 220f,
            thresholdPx = 200f,
            right = TrackSwipeAction.ADD_TO_QUEUE,
            left = null,
            alreadyTriggered = false,
        )
        val duplicate = resolveSwipeReleaseAction(
            offsetPx = 220f,
            thresholdPx = 200f,
            right = TrackSwipeAction.ADD_TO_QUEUE,
            left = null,
            alreadyTriggered = true,
        )
        assertEquals(TrackSwipeAction.ADD_TO_QUEUE, first)
        assertNull(duplicate)
    }

    @Test
    fun `resolveUsableSwipeAction gates remove behind list capability`() {
        assertNull(resolveUsableSwipeAction(TrackSwipeAction.NONE, enabled = true, canRemove = true))
        assertNull(resolveUsableSwipeAction(TrackSwipeAction.REMOVE, enabled = true, canRemove = false))
        assertEquals(
            TrackSwipeAction.REMOVE,
            resolveUsableSwipeAction(TrackSwipeAction.REMOVE, enabled = true, canRemove = true),
        )
        assertNull(resolveUsableSwipeAction(TrackSwipeAction.ADD_TO_QUEUE, enabled = false, canRemove = true))
    }
}
