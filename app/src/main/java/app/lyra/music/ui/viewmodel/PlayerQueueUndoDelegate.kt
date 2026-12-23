package app.lyra.music.ui.viewmodel

import android.content.SharedPreferences
import androidx.core.content.edit
import app.lyra.music.data.Music
import app.lyra.music.data.decodePins
import app.lyra.music.data.encodePins
import app.lyra.music.data.model.Song
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Owns search-history persistence and pure UI undo-bar state/timers (queue-item removal and
 * mini-player dismissal), leaving queue mutations and Jam routing strictly inside [PlayerViewModel].
 */
internal class PlayerQueueUndoDelegate(
    private val uiPrefs: SharedPreferences,
    private val scope: CoroutineScope,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val queueUndoMs: Long = DEFAULT_QUEUE_UNDO_MS,
    private val dismissUndoMs: Long? = null,
) {
    private val mutableUi = MutableStateFlow(PlayerUiState())
    val uiState: StateFlow<PlayerUiState> = mutableUi.asStateFlow()

    private val mutableHistory = MutableStateFlow<List<Music>>(emptyList())
    val searchHistory: StateFlow<List<Music>> = mutableHistory.asStateFlow()

    private var undoJob: Job? = null
    private var lastRemovedWasQueued: Boolean = false
    private var dismissJob: Job? = null
    private var historySaveJob: Job? = null
    private var dismissedSnapshot: Triple<List<Music>, Int, Int>? = null

    fun loadInitialHistory() {
        val loaded = readHistory()
        if (loaded.isNotEmpty() && mutableHistory.value.isEmpty()) {
            mutableHistory.value = loaded
        }
    }

    private fun readHistory(): List<Music> {
        // Typed queries were kept before; they are not results and are dropped.
        if (uiPrefs.contains(KEY_HISTORY)) uiPrefs.edit { remove(KEY_HISTORY) }
        return decodePins(uiPrefs.getString(KEY_HISTORY_ITEMS, null))
    }

    fun writeHistory(items: List<Music>) {
        mutableHistory.value = items
        historySaveJob?.cancel()
        historySaveJob = scope.launch(ioDispatcher) {
            uiPrefs.edit { putString(KEY_HISTORY_ITEMS, encodePins(items)) }
        }
    }

    fun rememberSearchResult(item: Music) =
        writeHistory((listOf(item) + mutableHistory.value.filterNot { it.id == item.id }).take(MAX_HISTORY))

    fun forgetSearch(item: Music) =
        writeHistory(mutableHistory.value.filterNot { it.id == item.id })

    fun clearSearchHistory() = writeHistory(emptyList())

    fun recordQueueRemovalForUndo(removed: Song, index: Int, wasQueued: Boolean = false) {
        undoJob?.cancel()
        lastRemovedWasQueued = wasQueued
        mutableUi.update {
            it.copy(
                showQueueItemUndoBar = true,
                lastRemovedQueueSong = removed,
                lastRemovedQueueIndex = index,
            )
        }
        undoJob = scope.launch {
            delay(queueUndoMs)
            hideQueueItemUndoBar()
        }
    }

    fun consumeQueueRemoveUndo(): Pair<Song, Int>? {
        val ui = mutableUi.value
        val song = ui.lastRemovedQueueSong ?: return null
        val index = ui.lastRemovedQueueIndex
        hideQueueItemUndoBar()
        return song to index
    }

    fun consumeQueueRemoveUndoWithFlag(): Triple<Song, Int, Boolean>? {
        val ui = mutableUi.value
        val song = ui.lastRemovedQueueSong ?: return null
        val index = ui.lastRemovedQueueIndex
        val wasQueued = lastRemovedWasQueued
        hideQueueItemUndoBar()
        return Triple(song, index, wasQueued)
    }

    fun hideQueueItemUndoBar() {
        undoJob?.cancel()
        undoJob = null
        lastRemovedWasQueued = false
        mutableUi.update {
            it.copy(
                showQueueItemUndoBar = false,
                lastRemovedQueueSong = null,
                lastRemovedQueueIndex = -1,
            )
        }
    }

    fun recordDismissedPlaylist(queue: List<Music>, index: Int, positionMs: Int) {
        dismissedSnapshot = Triple(queue, index, positionMs)
        mutableUi.update { it.copy(showDismissUndoBar = true) }
        dismissJob?.cancel()
        dismissJob = scope.launch {
            delay(dismissUndoMs ?: mutableUi.value.undoBarVisibleDuration)
            hideDismissUndoBar()
        }
    }

    fun consumeDismissUndo(): Triple<List<Music>, Int, Int>? {
        val snapshot = dismissedSnapshot
        hideDismissUndoBar()
        return snapshot
    }

    fun hideDismissUndoBar() {
        dismissJob?.cancel()
        dismissJob = null
        dismissedSnapshot = null
        mutableUi.update { it.copy(showDismissUndoBar = false) }
    }

    fun cancel() {
        undoJob?.cancel()
        undoJob = null
        dismissJob?.cancel()
        dismissJob = null
        historySaveJob?.cancel()
        historySaveJob = null
    }

    private companion object {
        const val KEY_HISTORY = "search_history"
        const val KEY_HISTORY_ITEMS = "search_history_items"
        const val MAX_HISTORY = 30
        const val DEFAULT_QUEUE_UNDO_MS = 4_000L
    }
}
