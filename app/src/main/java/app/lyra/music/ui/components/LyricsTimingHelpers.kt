package app.lyra.music.ui.components

import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.animateTo
import androidx.compose.foundation.lazy.LazyListState
import app.lyra.music.data.model.SyncedLine
import app.lyra.music.data.model.SyncedWord
import app.lyra.music.ui.components.snapping.ExperimentalSnapperApi
import app.lyra.music.ui.components.snapping.SnapperLayoutInfo
import app.lyra.music.utils.LyricsUtils
import kotlin.math.abs

private val LeadingTagRegex = Regex("^v\\d+:\\s*", RegexOption.IGNORE_CASE)

internal fun sanitizeLyricLineText(raw: String): String =
    LyricsUtils.stripLrcTimestamps(raw).replace(LeadingTagRegex, "").trimStart()

internal fun sanitizeSyncedWords(words: List<SyncedWord>): List<SyncedWord> =
    buildList {
        words.forEachIndexed { index, word ->
            val sanitized = if (index == 0) LeadingTagRegex.replace(word.word, "") else word.word
            val normalized = sanitized.trim()
            if (normalized.isEmpty()) return@forEachIndexed

            add(
                word.copy(
                    word = normalized,
                    startsNewWord = if (isEmpty()) true else word.startsNewWord,
                )
            )
        }
    }

internal fun normalizeWordEndTime(
    currentWordTimeMs: Long,
    nextWordTimeMs: Long,
    lineEndTimeMs: Long,
): Long {
    val minEnd = currentWordTimeMs + 1L
    val boundedLineEnd = lineEndTimeMs.coerceAtLeast(minEnd)
    return nextWordTimeMs.coerceIn(minEnd, boundedLineEnd)
}

internal fun resolveLineEndTimeMs(line: SyncedLine, nextLineStartMs: Int): Long {
    val explicitLineEnd = line.endTime?.toLong()?.takeIf { it > line.time }
    val baseEnd = if (explicitLineEnd != null) {
        minOf(nextLineStartMs.toLong(), explicitLineEnd)
    } else {
        nextLineStartMs.toLong()
    }
    val lastWordEnd = line.words?.maxOfOrNull { word ->
        val explicitWordEnd = word.endTime?.toLong()?.takeIf { it > word.time }
        explicitWordEnd ?: (word.time.toLong() + 1L)
    } ?: line.time.toLong()
    return maxOf(baseEnd, lastWordEnd)
}

internal fun resolveSeekPositionMs(
    lineTimeMs: Long,
    lyricsSyncOffsetMs: Int,
): Long = (lineTimeMs - lyricsSyncOffsetMs.toLong()).coerceAtLeast(0L)

internal fun resolveCurrentLineIndex(
    lines: List<SyncedLine>,
    position: Long,
): Int {
    if (lines.isEmpty()) return -1

    return lines.withIndex().lastOrNull { (index, line) ->
        val nextTime = lines.getOrNull(index + 1)?.time ?: Int.MAX_VALUE
        val lineEndTime = resolveLineEndTimeMs(line, nextTime)
        position in line.time.toLong()..<lineEndTime
    }?.index ?: -1
}

@OptIn(ExperimentalSnapperApi::class)
internal suspend fun animateToSnapIndex(
    listState: LazyListState,
    layoutInfo: SnapperLayoutInfo,
    targetIndex: Int,
    animationSpec: AnimationSpec<Float>,
) {
    val distance = layoutInfo.distanceToIndexSnap(targetIndex)
    if (abs(distance) < 2) return

    listState.scroll {
        var previous = 0f
        AnimationState(initialValue = 0f).animateTo(
            targetValue = distance.toFloat(),
            animationSpec = animationSpec,
        ) {
            val delta = value - previous
            val consumed = scrollBy(delta)
            previous = value
            if (abs(delta) > 0.5f && consumed == 0f) cancelAnimation()
        }
    }
}

@OptIn(ExperimentalSnapperApi::class)
internal suspend fun snapToSnapIndex(
    listState: LazyListState,
    layoutInfo: SnapperLayoutInfo,
    targetIndex: Int,
) {
    val distance = layoutInfo.distanceToIndexSnap(targetIndex)
    if (distance == 0) return

    listState.scroll {
        scrollBy(distance.toFloat())
    }
}
