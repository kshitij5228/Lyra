package app.lyra.music.ui.state

import app.lyra.music.data.jam.JamQueueItem
import app.lyra.music.data.jam.JamRoomSnapshot
import app.lyra.music.data.jam.JamTrack
import app.lyra.music.data.jam.LocalJamTarget
import app.lyra.music.data.model.Song
import app.lyra.music.ui.viewmodel.JamUiState
import app.lyra.music.ui.viewmodel.JamViewModel
import kotlinx.coroutines.flow.StateFlow

interface LyraJamActions {
    fun setDisplayName(value: String)
    fun createRoom(openLocalRoom: Boolean = false)
    fun joinRoom(code: String)
    fun startDiscovery()
    fun stopDiscovery()
    fun refreshDiscovery()
    fun joinDiscoveredRoom(target: LocalJamTarget)
    fun joinFromQrUri(rawUri: String)
    fun dismissClosedNotice()
    fun reconnect()
    fun requestSyncNow(forceHardResync: Boolean = false)
    fun adjustAudioOutputOffsetMs(deltaMs: Long) = Unit
    fun resetAudioOutputOffsetMs() = Unit
    fun buildDiagnosticsReport(): String
    fun addSongs(songs: List<Song>)
    fun addSongs(songs: List<Song>, insertNext: Boolean)
    fun toggleRoomPlayback()
    fun toggleLocalPause()
    fun seekRoom(positionMs: Long)
    fun nextRoomTrack()
    fun previousRoomTrack()
    fun selectRoomTrack(index: Int)
    fun clearQueue()
    fun setLocalOpenRoom(open: Boolean)
    fun voteToSkip()
    fun transferHost(targetParticipantId: String)
    fun setCoHost(targetParticipantId: String, enabled: Boolean)
    fun kickParticipant(targetParticipantId: String)
    fun updatePermissions(allowParticipantQueue: Boolean, allowParticipantSkip: Boolean)
    fun closeRoom()
    fun reorder(fromIndex: Int, toIndex: Int)
    fun removeQueueItem(item: JamQueueItem)
    suspend fun searchTracksForPicker(query: String): List<Song>
    fun estimatedRoomPositionMs(room: JamRoomSnapshot): Long
    fun leaveRoom()
    fun isHost(state: JamUiState): Boolean
    fun isCoHost(state: JamUiState): Boolean
    fun canControlRoomPlayback(state: JamUiState): Boolean
    fun isTrackAvailable(track: JamTrack, localQueue: List<Song>): Boolean
}

/** Reactive facade decoupling `LyraJamScreen` from `LyraModel` and direct ViewModel ownership. */
class LyraJamViewModelFacade(
    private val viewModel: JamViewModel,
) : LyraJamActions {
    val uiState: StateFlow<JamUiState> = viewModel.uiState

    override fun setDisplayName(value: String) = viewModel.setDisplayName(value)
    override fun createRoom(openLocalRoom: Boolean) = viewModel.createRoom(openLocalRoom)
    override fun joinRoom(code: String) = viewModel.joinRoom(code)
    override fun startDiscovery() = viewModel.startDiscovery()
    override fun stopDiscovery() = viewModel.stopDiscovery()
    override fun refreshDiscovery() = viewModel.refreshDiscovery()
    override fun joinDiscoveredRoom(target: LocalJamTarget) = viewModel.joinDiscoveredRoom(target)
    override fun joinFromQrUri(rawUri: String) = viewModel.joinFromQrUri(rawUri)
    override fun dismissClosedNotice() = viewModel.dismissClosedNotice()
    override fun reconnect() = viewModel.reconnect()
    override fun requestSyncNow(forceHardResync: Boolean) = viewModel.requestSyncNow(forceHardResync)
    override fun adjustAudioOutputOffsetMs(deltaMs: Long) = viewModel.adjustAudioOutputOffsetMs(deltaMs)
    override fun resetAudioOutputOffsetMs() = viewModel.resetAudioOutputOffsetMs()
    override fun setLocalOpenRoom(open: Boolean) = viewModel.setLocalOpenRoom(open)
    override fun buildDiagnosticsReport(): String = viewModel.buildDiagnosticsReport()
    override fun addSongs(songs: List<Song>) = viewModel.addSongs(songs)
    override fun addSongs(songs: List<Song>, insertNext: Boolean) = viewModel.handleAddSongsFromApp(songs, insertNext)
    override fun toggleRoomPlayback() = viewModel.toggleRoomPlayback()
    override fun toggleLocalPause() = viewModel.toggleLocalPause()
    override fun seekRoom(positionMs: Long) = viewModel.seekRoom(positionMs)
    override fun nextRoomTrack() = viewModel.nextRoomTrack()
    override fun previousRoomTrack() = viewModel.previousRoomTrack()
    override fun selectRoomTrack(index: Int) = viewModel.selectRoomTrack(index)
    override fun clearQueue() = viewModel.clearQueue()
    override fun voteToSkip() = viewModel.voteToSkip()
    override fun transferHost(targetParticipantId: String) = viewModel.transferHost(targetParticipantId)
    override fun setCoHost(targetParticipantId: String, enabled: Boolean) = viewModel.setCoHost(targetParticipantId, enabled)
    override fun kickParticipant(targetParticipantId: String) = viewModel.kickParticipant(targetParticipantId)
    override fun updatePermissions(allowParticipantQueue: Boolean, allowParticipantSkip: Boolean) =
        viewModel.updatePermissions(allowParticipantQueue, allowParticipantSkip)
    override fun closeRoom() = viewModel.closeRoom()
    override fun reorder(fromIndex: Int, toIndex: Int) = viewModel.reorder(fromIndex, toIndex)
    override fun removeQueueItem(item: JamQueueItem) = viewModel.removeQueueItem(item)
    override suspend fun searchTracksForPicker(query: String): List<Song> = viewModel.searchTracksForPicker(query)
    override fun estimatedRoomPositionMs(room: JamRoomSnapshot): Long = viewModel.estimatedRoomPositionMs(room)
    override fun leaveRoom() = viewModel.leaveRoom()
    override fun isHost(state: JamUiState): Boolean = viewModel.isHost(state)
    override fun isCoHost(state: JamUiState): Boolean = viewModel.isCoHost(state)
    override fun canControlRoomPlayback(state: JamUiState): Boolean = viewModel.canControlRoomPlayback(state)
    override fun isTrackAvailable(track: JamTrack, localQueue: List<Song>): Boolean =
        viewModel.isTrackAvailable(track, localQueue)
}
