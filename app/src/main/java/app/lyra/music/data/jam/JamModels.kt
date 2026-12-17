package app.lyra.music.data.jam

import kotlinx.serialization.Serializable

@Serializable
data class JamTrack(
    val id: String,
    val source: String,
    val title: String,
    val artist: String,
    val album: String? = null,
    val durationMs: Long = 0L,
    val artworkUrl: String? = null,
)

@Serializable
data class JamParticipant(
    val participantId: String,
    val displayName: String,
    val role: String,
    val connected: Boolean = false,
    val joinedAtMs: Long = 0L,
    val lastSeenMs: Long = 0L,
    val playbackStatus: String = "ready",
    val statusTrackId: String? = null,
)

@Serializable
data class JamQueueItem(
    val itemId: String,
    val track: JamTrack,
    val addedById: String,
    val addedByName: String,
    val addedAtMs: Long,
)

@Serializable
data class JamPermissions(
    val allowParticipantQueue: Boolean = true,
    val allowParticipantSkip: Boolean = false,
)

@Serializable
data class JamPlayback(
    val isPlaying: Boolean = false,
    val basePositionMs: Long = 0L,
    val anchorServerTimeMs: Long = 0L,
    val playbackRate: Double = 1.0,
    val scheduledStartAtMs: Long = 0L,
    val barrierActive: Boolean = false,
    val playbackStateVersion: Long = 0L,
    val playbackCommandId: String? = null,
    val skipVotes: List<String> = emptyList(),
    val skipVotesRequired: Int = 0,
)

@Serializable
data class JamLifecycle(
    val status: String = "active",
    val createdAtMs: Long = 0L,
    val updatedAtMs: Long = 0L,
    val hostGraceDeadlineMs: Long? = null,
    val cleanupDeadlineMs: Long? = null,
    val maxParticipants: Int = 10,
)

@Serializable
data class JamRoomSnapshot(
    val protocolVersion: Int = 2,
    val roomCode: String,
    val hostId: String,
    val participants: List<JamParticipant> = emptyList(),
    val currentTrack: JamTrack? = null,
    val playback: JamPlayback = JamPlayback(),
    val queue: List<JamQueueItem> = emptyList(),
    val currentIndex: Int = -1,
    val stateVersion: Long = 0L,
    val playbackStateVersion: Long = 0L,
    val queueVersion: Long = 0L,
    val seq: Long = 0L,
    val serverTimeMs: Long = 0L,
    val permissions: JamPermissions = JamPermissions(),
    val lifecycle: JamLifecycle = JamLifecycle(),
)

@Serializable
data class JamAuthSession(
    val roomCode: String,
    val participantId: String,
    val role: String,
    val participantToken: String,
    val expiresAtMs: Long,
    val wsTicket: String,
    val wsTicketExpiresAtMs: Long,
    val snapshot: JamRoomSnapshot,
    val wsUrl: String? = null,
)

@Serializable
data class JamWsTicket(
    val roomCode: String,
    val wsTicket: String,
    val expiresAtMs: Long,
    val participantId: String,
    val role: String,
    val wsUrl: String? = null,
)

enum class JamConnectionState {
    DISCONNECTED,
    CONNECTING,
    CONNECTED,
    RECONNECTING,
    CLOSED,
}

enum class JamSyncStatus {
    IDLE,
    SCHEDULED_WAIT,
    SYNCED,
    PAUSED_LOCAL,
    ADJUSTING_SPEED,
    SEEKING,
    BUFFERING,
    UNAVAILABLE,
}

enum class JamCorrectionMode {
    IDLE,
    SCHEDULED_WAIT,
    HOLD,
    LOCAL_PAUSE_HOLD,
    SPEED_ADJUST,
    SEEK_COOLDOWN,
    HARD_SEEK,
    PAUSED_ALIGN,
    BUFFERING_HOLD,
    UNAVAILABLE,
}

/**
 * Privacy-safe live telemetry & synchronization quality diagnostics for LYRA Jam.
 * Contains zero auth tokens, cookies, stream URLs, or credentials.
 */
data class JamDiagnosticsSnapshot(
    val estimatedRttMs: Long = 0L,
    val minRttMs: Long = 0L,
    val jitterMs: Long = 0L,
    val clockOffsetMs: Long = 0L,
    val validCalibrationSamples: Int = 0,
    val lastCalibratedAtMs: Long = 0L,
    val currentDriftMs: Long = 0L,
    val maxObservedDriftMs: Long = 0L,
    val correctionMode: JamCorrectionMode = JamCorrectionMode.IDLE,
    val speedCorrectionCount: Int = 0,
    val hardSeekCount: Int = 0,
    val totalBufferingMs: Long = 0L,
    val reconnectCount: Int = 0,
    val lastTrackResolutionMs: Long = 0L,
    val lastRecoveryTimeMs: Long = 0L,
    val scheduledStartLeadRemainingMs: Long = 0L,
)
