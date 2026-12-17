package app.lyra.music.playback

import androidx.media3.common.MediaItem
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Process-wide bridge allowing the single Media3 [LyraPlaybackService] `MediaSession` to route
 * notification, lock-screen, and Bluetooth transport commands through active Jam session rules
 * without instantiating a second player or leaking Activity/UI state.
 */
interface JamPlaybackController {
    val isJamActive: Boolean
    val canControlPlayback: Boolean
    val canSkip: Boolean
    val isLocallyPaused: Boolean

    fun toggleLocalPause()
    fun onSystemPlayPause(playWhenReady: Boolean)
    fun onSystemSeek(positionMs: Long)
    fun onSystemNext()
    fun onSystemPrevious()
    fun onSystemSelectTrack(index: Int)
    fun onTrackCompleted(finishedIndex: Int, hasNextInQueue: Boolean, finishedMediaId: String? = null)
    fun onAudioFocusPaused()
    fun onAudioFocusRegained()
}

interface JamDirectPlayerControl {
    fun currentPositionMs(): Long
    fun playWhenReadyNow(): Boolean
    fun isActuallyPlayingNow(): Boolean
    fun isPlayerReadyNow(): Boolean
    fun isAudioPlayoutAdvancingNow(): Boolean
    fun audioPlayoutAdvancingAgeMs(): Long
    fun estimatedAudioStartLagMs(): Long
    fun isBufferingNow(): Boolean
    fun isEndedNow(): Boolean
    fun hasLoadedMedia(): Boolean
    fun currentMediaId(): String?
    fun currentPlaybackSpeed(): Float
    fun hasPlayerError(): Boolean
    fun seekToExact(positionMs: Long)
    fun setPlayWhenReadyDirect(playWhenReady: Boolean)
    fun setPlaybackSpeedDirect(speed: Float)
    fun syncMediaQueueDirect(
        mediaItems: List<MediaItem>,
        index: Int,
        positionMs: Long,
        playWhenReady: Boolean,
        playbackRate: Float,
        forceSeekPositionMs: Long?,
    )
}

object JamPlaybackHooks {
    const val EXTRA_INTERNAL_PLAYER = "lyra_internal_player"

    @Volatile
    var controller: JamPlaybackController? = null

    @Volatile
    var directControl: JamDirectPlayerControl? = null

    private val mutablePauseParticipantAtEnd = MutableStateFlow(false)
    val pauseParticipantAtEnd: StateFlow<Boolean> = mutablePauseParticipantAtEnd.asStateFlow()

    fun setPauseParticipantAtEnd(pause: Boolean) {
        mutablePauseParticipantAtEnd.value = pause
    }
}

internal data class QueuePatchPlan(
    val tailAppendCount: Int = 0,
    val removeAfterFrom: Int = -1,
    val addAfterFrom: Int = -1,
    val replaceBefore: Boolean = false,
) {
    val hasChanges: Boolean get() = tailAppendCount > 0 || removeAfterFrom >= 0 || addAfterFrom >= 0 || replaceBefore
}

internal fun computeQueuePatchPlan(
    currentIds: List<String>,
    desiredIds: List<String>,
    currentIndex: Int,
    targetIndex: Int,
): QueuePatchPlan? {
    if (desiredIds.isEmpty()) return null
    val safeTarget = targetIndex.coerceIn(desiredIds.indices)
    if (currentIds == desiredIds && currentIndex == safeTarget) return QueuePatchPlan()
    if (currentIndex !in currentIds.indices || currentIds[currentIndex] != desiredIds[safeTarget]) {
        return null
    }
    if (currentIndex == safeTarget &&
        desiredIds.size > currentIds.size &&
        desiredIds.subList(0, currentIds.size) == currentIds
    ) {
        return QueuePatchPlan(tailAppendCount = desiredIds.size - currentIds.size)
    }
    val curAfter = currentIds.subList(currentIndex + 1, currentIds.size)
    val desiredAfter = desiredIds.subList(safeTarget + 1, desiredIds.size)
    var commonAfter = 0
    val minAfter = minOf(curAfter.size, desiredAfter.size)
    while (commonAfter < minAfter && curAfter[commonAfter] == desiredAfter[commonAfter]) {
        commonAfter++
    }
    val removeAfterFrom = if (commonAfter < curAfter.size) currentIndex + 1 + commonAfter else -1
    val addAfterFrom = if (commonAfter < desiredAfter.size) safeTarget + 1 + commonAfter else -1
    val replaceBefore = currentIds.subList(0, currentIndex) != desiredIds.subList(0, safeTarget)
    return QueuePatchPlan(
        tailAppendCount = 0,
        removeAfterFrom = removeAfterFrom,
        addAfterFrom = addAfterFrom,
        replaceBefore = replaceBefore,
    )
}

/**
 * Updates [player]'s playlist to match [mediaItems] with [targetIndex] active without disrupting
 * the currently playing item or tearing down unchanged upcoming preloaded sources.
 */
internal fun patchMediaItemsAroundCurrent(
    player: androidx.media3.common.Player,
    mediaItems: List<MediaItem>,
    targetIndex: Int,
): Boolean {
    if (mediaItems.isEmpty()) return false
    val safeTarget = targetIndex.coerceIn(mediaItems.indices)
    val cur = player.currentMediaItemIndex
    val count = player.mediaItemCount
    val currentIds = List(count) { player.getMediaItemAt(it).mediaId }
    val desiredIds = mediaItems.map { it.mediaId }
    val plan = computeQueuePatchPlan(currentIds, desiredIds, cur, safeTarget) ?: return false
    if (!plan.hasChanges) return false

    if (plan.tailAppendCount > 0) {
        player.addMediaItems(mediaItems.subList(count, mediaItems.size))
        return true
    }
    if (plan.removeAfterFrom >= 0) {
        player.removeMediaItems(plan.removeAfterFrom, player.mediaItemCount)
    }
    if (plan.addAfterFrom >= 0) {
        player.addMediaItems(mediaItems.subList(plan.addAfterFrom, mediaItems.size))
    }
    if (plan.replaceBefore) {
        if (cur > 0) player.removeMediaItems(0, cur)
        if (safeTarget > 0) player.addMediaItems(0, mediaItems.subList(0, safeTarget))
    }
    return true
}
