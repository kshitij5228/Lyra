package app.lyra.music.data.jam

import kotlinx.coroutines.flow.Flow

internal sealed interface JamSocketEvent {
    data object Connected : JamSocketEvent
    data class Message(val value: String, val receivedAtMs: Long = 0L) : JamSocketEvent
    data class Failed(val message: String) : JamSocketEvent
    data class Disconnected(val code: Int = 1000, val reason: String = "") : JamSocketEvent
}

/**
 * Provider-agnostic Jam transport boundary. Decouples Android synchronization and UI state from
 * Cloudflare Workers / Durable Objects so the backend host can change without rewriting Jam logic.
 */
internal interface JamBackendClient {
    val isConfigured: Boolean
    suspend fun createRoom(deviceId: String, displayName: String): JamAuthSession
    suspend fun joinRoom(roomCode: String, deviceId: String, displayName: String): JamAuthSession
    suspend fun fetchRoom(roomCode: String, participantToken: String): JamRoomSnapshot
    suspend fun issueWebSocketTicket(roomCode: String, participantToken: String): JamWsTicket
    suspend fun leaveRoom(roomCode: String, participantToken: String)
    fun connect(roomCode: String, ticket: String): Flow<JamSocketEvent>
    fun send(type: String, fields: Map<String, Any?> = emptyMap()): Boolean
    fun sendTracks(
        tracks: List<JamTrack>,
        expectedQueueVersion: Long,
        requestId: String? = null,
        insertNext: Boolean = false,
    ): Boolean
    fun disconnect()
    fun release() {}
}

internal interface LocalJamCapableClient : JamBackendClient {
    val activeHostInfo: kotlinx.coroutines.flow.StateFlow<LocalJamHostInfo?>
    val discoveredRooms: kotlinx.coroutines.flow.StateFlow<List<DiscoveredLocalJamRoom>>
    val isScanning: kotlinx.coroutines.flow.StateFlow<Boolean>
    val currentTarget: LocalJamTarget?

    fun startDiscovery()
    fun stopDiscovery()
    fun refreshDiscovery()
    suspend fun createLocalRoom(deviceId: String, displayName: String, openRoom: Boolean): JamAuthSession
    suspend fun joinTarget(target: LocalJamTarget, deviceId: String, displayName: String): JamAuthSession
    fun restoreTarget(target: LocalJamTarget)
    fun stopLocalHosting()
    suspend fun stopLocalHostingAndAwait()
    fun updateAdvertisedMemberCount(count: Int)
}

internal class JamServiceException(
    message: String,
    val code: String? = null,
    val status: Int? = null,
) : Exception(message)
