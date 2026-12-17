package app.lyra.music.ui.viewmodel

import android.app.Application
import android.content.Context
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import app.lyra.music.LyraModel
import app.lyra.music.R
import app.lyra.music.config.BrandConfig
import app.lyra.music.data.Music
import app.lyra.music.data.NetworkMonitor
import app.lyra.music.data.jam.DurationNormalizationResult
import app.lyra.music.data.jam.DiscoveredLocalJamRoom
import app.lyra.music.data.jam.JamAuthSession
import app.lyra.music.data.jam.JamBackendClient
import app.lyra.music.data.jam.JamClockSyncEstimator
import app.lyra.music.data.jam.JamConnectionState
import app.lyra.music.data.jam.JamCorrectionMode
import app.lyra.music.data.jam.JamDiagnosticsSnapshot
import app.lyra.music.data.jam.JamDriftDecision
import app.lyra.music.data.jam.JamDurationNormalizer
import app.lyra.music.data.jam.JamParticipant
import app.lyra.music.data.jam.JamPermissions
import app.lyra.music.data.jam.JamPlayback
import app.lyra.music.data.jam.JamQueueItem
import app.lyra.music.data.jam.JamRepository
import app.lyra.music.data.diagnostics.DiagnosticLog
import app.lyra.music.data.jam.JamRoomSnapshot
import app.lyra.music.data.jam.JamServiceException
import app.lyra.music.data.jam.JamSessionStore
import app.lyra.music.data.jam.JamSocketEvent
import app.lyra.music.data.jam.JamSyncConfig
import app.lyra.music.data.jam.JamSyncEngine
import app.lyra.music.data.jam.JamSyncStatus
import app.lyra.music.data.jam.JamTrack
import app.lyra.music.data.jam.JamTrackBuildResult
import app.lyra.music.data.jam.JamTrackResolver
import app.lyra.music.data.jam.LocalJamBackendClient
import app.lyra.music.data.jam.LocalJamCapableClient
import app.lyra.music.data.jam.LocalJamHostRuntime
import app.lyra.music.data.jam.LocalJamQrCodec
import app.lyra.music.data.jam.LocalJamTarget
import app.lyra.music.data.jam.PersistedJamSession
import app.lyra.music.data.model.Song
import app.lyra.music.data.model.toSong
import app.lyra.music.playback.JamPlaybackController
import app.lyra.music.playback.JamPlaybackHooks
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.util.UUID
import kotlin.math.abs
import kotlin.random.Random

data class JamUiState(
    val isConfigured: Boolean = false,
    val isLoading: Boolean = false,
    val isConnected: Boolean = false,
    val connectionState: JamConnectionState = JamConnectionState.DISCONNECTED,
    val syncStatus: JamSyncStatus = JamSyncStatus.IDLE,
    val isLocallyPaused: Boolean = false,
    val localPauseByCallOrFocus: Boolean = false,
    val isClosed: Boolean = false,
    val closedNotice: String? = null,
    val displayName: String = "",
    val session: JamAuthSession? = null,
    val room: JamRoomSnapshot? = null,
    val unavailableTrackId: String? = null,
    val reconnectAttempt: Int = 0,
    val clockOffsetMs: Long = 0L,
    val audioOutputOffsetMs: Long = 0L,
    val diagnostics: JamDiagnosticsSnapshot = JamDiagnosticsSnapshot(),
    val error: String? = null,
    val preJamSongs: List<Song> = emptyList(),
    val isLocalMode: Boolean = false,
    val canTransferHost: Boolean = true,
    val localQrPayload: String? = null,
    val localHostEndpoint: String? = null,
    val isLocalOpenRoom: Boolean = false,
    val discoveredRooms: List<DiscoveredLocalJamRoom> = emptyList(),
    val isDiscoveryScanning: Boolean = false,
)

/**
 * Process-lifetime Jam coordinator owned by `LyraApplication`.
 *
 * Outlives navigation transitions, Activity recreation, configuration changes, and Compose
 * disposal, driving the single [SpotifyPlayer] / Media3 `ExoPlayer` timeline directly.
 */
class JamViewModel internal constructor(
    application: Application,
    backendOverride: JamBackendClient? = null,
    sessionStoreOverride: JamSessionStore? = null,
    scopeOverride: CoroutineScope? = null,
    private val clockNowMs: () -> Long = SystemClock::elapsedRealtime,
    private val wallClockNowMs: () -> Long = System::currentTimeMillis,
) : AndroidViewModel(application), JamPlaybackController {

    constructor(application: Application) : this(
        application = application,
        backendOverride = null,
        sessionStoreOverride = null,
        scopeOverride = null,
    )

    private val app = application
    private val managerScope: CoroutineScope = scopeOverride ?: CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val repository: JamBackendClient = backendOverride ?: LocalJamBackendClient(app)
    private val localClient: LocalJamCapableClient?
        get() = repository as? LocalJamCapableClient
    private val json = Json { ignoreUnknownKeys = true }
    private val sessionStore: JamSessionStore by lazy {
        sessionStoreOverride ?: JamSessionStore(app.getSharedPreferences(JamSessionStore.PREFS_NAME, Context.MODE_PRIVATE))
    }
    private val clockEstimator = JamClockSyncEstimator()

    private val _uiState = MutableStateFlow(
        JamUiState(
            isConfigured = repository.isConfigured,
            isLocalMode = localClient != null,
            canTransferHost = localClient == null,
            displayName = runCatching { sessionStore.getDisplayName() }.getOrDefault(""),
            audioOutputOffsetMs = runCatching { sessionStore.getAudioOutputOffsetMs() }.getOrDefault(0L),
        ),
    )
    val uiState: StateFlow<JamUiState> = _uiState.asStateFlow()

    init {
        localClient?.let { local ->
            managerScope.launch {
                local.discoveredRooms.collect { rooms ->
                    _uiState.update { it.copy(discoveredRooms = rooms) }
                }
            }
            managerScope.launch {
                local.isScanning.collect { scanning ->
                    _uiState.update { it.copy(isDiscoveryScanning = scanning) }
                }
            }
            managerScope.launch {
                local.activeHostInfo.collect { hostInfo ->
                    _uiState.update {
                        it.copy(
                            localQrPayload = hostInfo?.qrUri,
                            localHostEndpoint = hostInfo?.let { info -> "${info.target.host}:${info.target.port}" },
                            isLocalOpenRoom = hostInfo?.target?.openRoom == true,
                        )
                    }
                }
            }
            LocalJamHostRuntime.setOnExternalStopListener {
                intentionallyLeaving = true
                managerScope.launch {
                    local.stopLocalHostingAndAwait()
                    handleClosedRoom(app.getString(R.string.jam_room_closed))
                }
            }
        }
    }

    @Volatile private var playerViewModel: PlayerViewModel? = null
    @Volatile private var appModel: LyraModel? = null

    private var socketJob: Job? = null
    private var reconnectJob: Job? = null
    private var heartbeatJob: Job? = null
    private var calibrationBurstJob: Job? = null
    private var barrierWatchJob: Job? = null
    private var scheduledStartJob: Job? = null
    private var syncLoopJob: Job? = null
    private var alignJob: Job? = null
    private var manualSyncJob: Job? = null
    private var networkWatchJob: Job? = null
    private var restoreJob: Job? = null

    private var intentionallyLeaving = false
    private var lastSentBufferTrackId: String? = null
    private var lastSentUnavailableTrackId: String? = null
    private var lastLoadedJamTrackId: String? = null
    private var lastLoadedJamItemIndex: Int = -1
    private var lastAppliedSeq: Long = 0L
    private var lastAppliedStateVersion: Long = 0L
    private var lastAppliedPlaybackVersion: Long = 0L
    private var lastAppliedQueueVersion: Long = 0L
    private var lastTrackCompletionKey: Pair<Int, Long>? = null
    private var preJamPlaybackSnapshot: Triple<List<Music>, Int, Long>? = null
    private data class PendingSelectTarget(
        val requestId: String,
        val targetTrackId: String,
        val previousItemIds: Set<String>,
    )
    private var pendingSelectTarget: PendingSelectTarget? = null
    private var pendingHostCommandId: String? = null
    private var pendingHostCommandUntilMs: Long = 0L
    private var pendingForceSeekCommandId: String? = null
    private var trackLoadGraceUntilMs = 0L
    private var epochKey: String = ""
    private var epochStartedMonoMs = 0L
    private var epochSynced = false
    private var reportedBarrierKey: String? = null
    private var prerollStartedEpochKey: String? = null
    private var scheduledWakePlayUntilMonoMs: Long = 0L
    private var startedViaScheduledBarrier = false
    @Volatile private var hostAnchorReceivedForEpoch = false
    private var startupBeaconSentForEpoch = false
    private var hostStartupBeaconsSent = 0
    private var lastHostBeaconAtMs = 0L
    private var lastAutoSeekAtMs = 0L
    private var isSpeedAdjusting = false
    private var endCheckDoneForEpoch = false
    private var anchorWaitUntilMs = 0L
    private var anchorSignalSeq = 0L
    private var hostPlayStartedMonoMs = 0L
    private var stallStartedMonoMs = 0L
    private val driftSamples = ArrayDeque<Long>()
    @Volatile private var manualSyncInFlight = false
    private var bufferingStartedMonoMs = 0L
    private var trackPrepareStartedMonoMs = 0L
    private var disconnectedStartedMonoMs = 0L
    private var totalBufferingMs = 0L
    private var speedCorrectionCount = 0
    private var hardSeekCount = 0
    private var reconnectCount = 0
    private var lastTrackResolutionMs = 0L
    private var lastRecoveryTimeMs = 0L
    private var maxObservedDriftMs = 0L
    private data class PendingAddRetry(
        val tracks: List<JamTrack>,
        val insertNext: Boolean,
        val selectTargetTrackId: String? = null,
        val previousItemIds: Set<String> = emptySet(),
        val retriesRemaining: Int = 1,
    )
    private data class PendingFollowUpBatch(
        val tracks: List<JamTrack>,
        val insertNext: Boolean,
    )
    private val pendingAddRequests = LinkedHashMap<String, PendingAddRetry>()
    private val pendingFollowUpBatches = ArrayDeque<PendingFollowUpBatch>()

    override val isJamActive: Boolean
        get() {
            val st = _uiState.value
            return st.session != null && st.room != null && !st.isClosed && st.room.lifecycle.status == "active"
        }

    override val canControlPlayback: Boolean
        get() = isJamActive && isHost(_uiState.value)

    override val canSkip: Boolean
        get() = isJamActive && canControlRoomPlayback(_uiState.value)

    override val isLocallyPaused: Boolean
        get() = _uiState.value.isLocallyPaused

    val canAddSongsNow: Boolean
        get() {
            val st = _uiState.value
            return isJamActive && (canControlRoomPlayback(st) || st.room?.permissions?.allowParticipantQueue == true)
        }

    internal fun attachPlayback(player: PlayerViewModel, model: LyraModel) {
        val reattached = playerViewModel !== player || appModel !== model
        playerViewModel = player
        appModel = model
        JamPlaybackHooks.controller = this
        if (reattached) {
            val activeRoom = _uiState.value.room
            if (isJamActive && activeRoom != null) {
                JamPlaybackHooks.setPauseParticipantAtEnd(!isHost(_uiState.value))
                syncPlayerQueueSnapshot(activeRoom, forceSync = false)
                managerScope.launch { reconcilePlayback(activeRoom) }
            }
        }
    }

    fun restoreSavedSessionIfPresent() {
        if (!_uiState.value.isConfigured || _uiState.value.session != null || restoreJob?.isActive == true) return
        val saved = runCatching { sessionStore.loadValidSession(wallClockNowMs()) }.getOrNull() ?: return
        val local = localClient
        if (local != null) {
            if (saved.role == "host") {
                if (LocalJamHostRuntime.activeHost.value?.target?.roomCode != saved.roomCode) {
                    sessionStore.clearSession()
                    return
                }
            } else {
                val host = saved.localHost
                val port = saved.localPort
                val pin = saved.localTlsPin
                if (host.isNullOrBlank() || port !in 1..65535 || pin.isNullOrBlank()) {
                    sessionStore.clearSession()
                    return
                }
                local.restoreTarget(
                    LocalJamTarget(
                        host = host,
                        port = port,
                        roomCode = saved.roomCode,
                        tlsPin = pin,
                    ),
                )
            }
        }
        restoreJob = managerScope.launch {
            _uiState.update {
                it.copy(
                    isLoading = true,
                    connectionState = JamConnectionState.RECONNECTING,
                    error = null,
                )
            }
            val restored = runCatching {
                val room = repository.fetchRoom(saved.roomCode, saved.participantToken)
                val ticket = repository.issueWebSocketTicket(saved.roomCode, saved.participantToken)
                JamAuthSession(
                    roomCode = saved.roomCode,
                    participantId = ticket.participantId,
                    role = ticket.role,
                    participantToken = saved.participantToken,
                    expiresAtMs = saved.expiresAtMs,
                    wsTicket = ticket.wsTicket,
                    wsTicketExpiresAtMs = ticket.expiresAtMs,
                    snapshot = room,
                    wsUrl = ticket.wsUrl,
                )
            }
            restored.onSuccess { restoredSession ->
                if (restoredSession.snapshot.lifecycle.status != "active") {
                    sessionStore.clearSession()
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            connectionState = JamConnectionState.DISCONNECTED,
                        )
                    }
                    return@launch
                }
                activateSession(restoredSession)
            }.onFailure { err ->
                val serviceErr = err as? JamServiceException
                if (serviceErr?.status in setOf(401, 403, 404, 410)) {
                    sessionStore.clearSession()
                }
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        connectionState = JamConnectionState.DISCONNECTED,
                        error = null,
                    )
                }
            }
        }
    }

    fun onAppForegrounded() {
        val st = _uiState.value
        val activeSession = st.session ?: return
        if (intentionallyLeaving || st.isClosed) return
        if (st.isConnected) {
            sendPingNow()
            requestSyncNow()
        } else if (st.connectionState == JamConnectionState.DISCONNECTED) {
            reconnect()
        } else if (st.connectionState == JamConnectionState.RECONNECTING && reconnectJob?.isActive != true) {
            scheduleAutoReconnect(activeSession)
        }
    }

    fun setDisplayName(value: String) {
        val clean = value.take(40)
        _uiState.update { it.copy(displayName = clean, error = null) }
        sessionStore.setDisplayName(clean)
    }

    fun createRoom(openLocalRoom: Boolean = false) {
        if (_uiState.value.displayName.isBlank()) {
            val msg = app.getString(R.string.jam_enter_display_name)
            _uiState.update { it.copy(error = msg) }
            playerViewModel?.sendToast(msg)
            return
        }
        openRoom(code = null, openLocalRoom = openLocalRoom)
    }

    fun joinRoom(code: String) {
        if (_uiState.value.displayName.isBlank()) {
            val msg = app.getString(R.string.jam_enter_display_name)
            _uiState.update { it.copy(error = msg) }
            playerViewModel?.sendToast(msg)
            return
        }
        openRoom(code = code.trim().uppercase())
    }

    fun setLocalOpenRoom(open: Boolean) {
        if (!_uiState.value.isLocalMode || !isHost(_uiState.value)) return
        repository.send("SET_OPEN_ROOM", mapOf("openRoom" to open, "requestId" to newRequestId()))
    }

    fun startDiscovery() {
        localClient?.startDiscovery()
    }

    fun stopDiscovery() {
        localClient?.stopDiscovery()
    }

    fun refreshDiscovery() {
        localClient?.refreshDiscovery()
    }

    fun joinDiscoveredRoom(target: LocalJamTarget) {
        val local = localClient ?: return
        if (!target.openRoom && target.joinSecret.isNullOrBlank()) {
            _uiState.update { it.copy(error = app.getString(R.string.jam_local_invite_required)) }
            return
        }
        val name = _uiState.value.displayName.trim()
        if (name.isBlank()) {
            val msg = app.getString(R.string.jam_enter_display_name)
            _uiState.update { it.copy(error = msg) }
            playerViewModel?.sendToast(msg)
            return
        }
        launchSessionRequest { deviceId ->
            resumeSavedOrJoin(target.roomCode, target) {
                local.joinTarget(target, deviceId, name)
            }
        }
    }

    fun joinFromQrUri(rawUri: String) {
        val parsed = LocalJamQrCodec.decode(rawUri)
        if (parsed == null) {
            _uiState.update { it.copy(error = app.getString(R.string.jam_scan_qr_invalid)) }
            return
        }
        joinDiscoveredRoom(parsed)
    }

    private fun openRoom(code: String?, openLocalRoom: Boolean = false) {
        if (!_uiState.value.isConfigured) {
            _uiState.update { it.copy(error = app.getString(R.string.jam_not_configured)) }
            return
        }
        val name = _uiState.value.displayName.trim()
        if (name.isBlank()) {
            val msg = app.getString(R.string.jam_enter_display_name)
            _uiState.update { it.copy(error = msg) }
            playerViewModel?.sendToast(msg)
            return
        }
        if (code != null && code.length != BrandConfig.JAM_ROOM_CODE_LENGTH) {
            _uiState.update { it.copy(error = app.getString(R.string.jam_code_required)) }
            return
        }
        val activeLocalClient = localClient
        launchSessionRequest { deviceId ->
            if (code == null && activeLocalClient != null) activeLocalClient.createLocalRoom(deviceId, name, openLocalRoom)
            else if (code == null) repository.createRoom(deviceId, name)
            else resumeSavedOrJoin(code, null) {
                repository.joinRoom(code, deviceId, name)
            }
        }
    }

    /**
     * Reuses a saved encrypted session for the same room via bearer-authenticated endpoints
     * before falling back to a fresh /join request.
     */
    private suspend fun resumeSavedOrJoin(
        roomCode: String,
        localTarget: LocalJamTarget?,
        freshJoin: suspend () -> JamAuthSession,
    ): JamAuthSession {
        val saved = runCatching { sessionStore.loadValidSession(wallClockNowMs()) }.getOrNull()
        if (saved != null && saved.roomCode.equals(roomCode, ignoreCase = true)) {
            val local = localClient
            val targetToRestore = localTarget ?: run {
                val host = saved.localHost
                val port = saved.localPort
                val pin = saved.localTlsPin
                if (!host.isNullOrBlank() && port in 1..65535 && !pin.isNullOrBlank()) {
                    LocalJamTarget(host = host, port = port, roomCode = saved.roomCode, tlsPin = pin)
                } else null
            }
            if (local != null && targetToRestore != null) {
                local.restoreTarget(targetToRestore)
            }
            val resumed = runCatching {
                val room = repository.fetchRoom(saved.roomCode, saved.participantToken)
                val ticket = repository.issueWebSocketTicket(saved.roomCode, saved.participantToken)
                JamAuthSession(
                    roomCode = saved.roomCode,
                    participantId = ticket.participantId,
                    role = ticket.role,
                    participantToken = saved.participantToken,
                    expiresAtMs = saved.expiresAtMs,
                    wsTicket = ticket.wsTicket,
                    wsTicketExpiresAtMs = ticket.expiresAtMs,
                    snapshot = room,
                    wsUrl = ticket.wsUrl,
                )
            }
            val session = resumed.getOrNull()
            if (session != null && session.snapshot.lifecycle.status == "active") {
                return session
            }
            val status = (resumed.exceptionOrNull() as? JamServiceException)?.status
            if (session != null || status in setOf(401, 403, 404, 410)) {
                sessionStore.clearSession()
            }
        }
        return freshJoin()
    }

    private fun launchSessionRequest(connect: suspend (deviceId: String) -> JamAuthSession) {
        intentionallyLeaving = false
        restoreJob?.cancel()
        cancelSessionJobs()
        pendingAddRequests.clear()
        pendingFollowUpBatches.clear()
        repository.disconnect()
        clockEstimator.reset()
        resetLocalSyncTrackers()

        _uiState.update {
            it.copy(
                isLoading = true,
                isConnected = false,
                connectionState = JamConnectionState.CONNECTING,
                syncStatus = JamSyncStatus.IDLE,
                isLocallyPaused = false,
                localPauseByCallOrFocus = false,
                isClosed = false,
                unavailableTrackId = null,
                reconnectAttempt = 0,
                error = null,
            )
        }
        managerScope.launch {
            runCatching {
                val deviceId = sessionStore.getOrCreateDeviceId()
                connect(deviceId)
            }.onSuccess(::activateSession)
                .onFailure { error ->
                    val serviceErr = error as? JamServiceException
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            isConnected = false,
                            connectionState = JamConnectionState.DISCONNECTED,
                            error = friendlyJamError(serviceErr?.code, error.message),
                        )
                    }
                }
        }
    }

    private fun activateSession(session: JamAuthSession) {
        val wasAlreadyActive = isJamActive && _uiState.value.session?.roomCode == session.roomCode
        val pvm = playerViewModel
        if (!wasAlreadyActive && pvm != null && preJamPlaybackSnapshot == null) {
            val captured = pvm.capturePreJamSnapshot()
            if (captured.first.isNotEmpty()) {
                preJamPlaybackSnapshot = captured
            }
        }

        clockEstimator.seedFromSnapshot(session.snapshot.serverTimeMs, clockNowMs())
        lastAppliedSeq = session.snapshot.seq
        lastAppliedStateVersion = session.snapshot.stateVersion
        lastAppliedPlaybackVersion = session.snapshot.playbackStateVersion
            .takeIf { it > 0L } ?: session.snapshot.playback.playbackStateVersion
            .takeIf { it > 0L } ?: session.snapshot.stateVersion
        lastAppliedQueueVersion = session.snapshot.queueVersion
        val preSongs = preJamPlaybackSnapshot?.first?.map { it.toSong() }.orEmpty()
        val effectiveRole = if (session.participantId == session.snapshot.hostId) {
            "host"
        } else {
            session.snapshot.participants.firstOrNull { it.participantId == session.participantId }?.role ?: "participant"
        }
        val normalizedSession = session.copy(role = effectiveRole)

        val target = localClient?.currentTarget
        sessionStore.saveSession(
            PersistedJamSession(
                roomCode = normalizedSession.roomCode,
                participantId = normalizedSession.participantId,
                role = normalizedSession.role,
                participantToken = normalizedSession.participantToken,
                expiresAtMs = normalizedSession.expiresAtMs,
                localHost = target?.host,
                localPort = target?.port ?: 0,
                localTlsPin = target?.tlsPin,
            ),
        )
        localClient?.stopDiscovery()
        localClient?.updateAdvertisedMemberCount(session.snapshot.participants.count { it.connected })
        JamPlaybackHooks.controller = this
        JamPlaybackHooks.setPauseParticipantAtEnd(normalizedSession.participantId != session.snapshot.hostId)

        _uiState.update {
            it.copy(
                isLoading = false,
                isConnected = false,
                connectionState = JamConnectionState.CONNECTING,
                isClosed = false,
                session = normalizedSession,
                room = session.snapshot,
                clockOffsetMs = clockEstimator.offsetMs,
                error = null,
                preJamSongs = preSongs,
            )
        }
        syncPlayerQueueSnapshot(session.snapshot, forceSync = true)
        startSocket(normalizedSession)
        startNetworkObserver()
        startSyncLoop()
    }

    private fun startSocket(session: JamAuthSession) {
        socketJob?.cancel()
        reconnectJob?.cancel()
        socketJob = managerScope.launch {
            repository.connect(session.roomCode, session.wsTicket).collect { event ->
                when (event) {
                    JamSocketEvent.Connected -> {
                        _uiState.update {
                            it.copy(
                                isLoading = false,
                                isConnected = true,
                                connectionState = JamConnectionState.CONNECTED,
                                reconnectAttempt = 0,
                                error = null,
                            )
                        }
                        repository.send(
                            "JOIN",
                            mapOf(
                                "displayName" to _uiState.value.displayName.trim(),
                                "requestId" to newRequestId(),
                            ),
                        )
                        if (disconnectedStartedMonoMs > 0L) {
                            lastRecoveryTimeMs = (clockNowMs() - disconnectedStartedMonoMs).coerceAtLeast(0L)
                            disconnectedStartedMonoMs = 0L
                        }
                        startInitialClockBurst()
                        startHeartbeat()
                    }
                    is JamSocketEvent.Message -> handleSocketMessage(session, event.value, event.receivedAtMs)
                    is JamSocketEvent.Failed -> {
                        heartbeatJob?.cancel()
                        calibrationBurstJob?.cancel()
                        if (disconnectedStartedMonoMs == 0L) disconnectedStartedMonoMs = clockNowMs()
                        _uiState.update {
                            it.copy(
                                isLoading = false,
                                isConnected = false,
                                connectionState = if (intentionallyLeaving || it.isClosed) {
                                    JamConnectionState.DISCONNECTED
                                } else {
                                    JamConnectionState.RECONNECTING
                                },
                                error = friendlyJamError(null, event.message),
                            )
                        }
                        scheduleAutoReconnect(session)
                    }
                    is JamSocketEvent.Disconnected -> {
                        heartbeatJob?.cancel()
                        calibrationBurstJob?.cancel()
                        if (disconnectedStartedMonoMs == 0L) disconnectedStartedMonoMs = clockNowMs()
                        _uiState.update {
                            it.copy(
                                isConnected = false,
                                connectionState = if (event.code == 4000) JamConnectionState.CLOSED else JamConnectionState.DISCONNECTED,
                            )
                        }
                        when (event.code) {
                            4000 -> handleClosedRoom(app.getString(R.string.jam_room_closed))
                            4003 -> handleClosedRoom(app.getString(R.string.jam_kicked_from_room))
                            4001 -> Unit // Superseded by a newer WebSocket owned by this participant.
                            else -> if (!intentionallyLeaving) scheduleAutoReconnect(session)
                        }
                    }
                }
            }
        }
    }

    private fun startInitialClockBurst() {
        calibrationBurstJob?.cancel()
        calibrationBurstJob = managerScope.launch {
            val offsetsMs = longArrayOf(15L, 25L, 35L, 40L, 45L, 50L, 60L, 70L, 80L, 90L, 100L, 120L)
            for (step in offsetsMs) {
                delay(step)
                if (!_uiState.value.isConnected) return@launch
                sendPingNow()
            }
        }
    }

    private fun startHeartbeat() {
        heartbeatJob?.cancel()
        heartbeatJob = managerScope.launch {
            while (isActive && _uiState.value.isConnected) {
                val intervalMs = if (_uiState.value.room?.playback?.isPlaying == true) {
                    PING_INTERVAL_PLAYING_MS
                } else {
                    PING_INTERVAL_IDLE_MS
                }
                delay(intervalMs)
                if (_uiState.value.isConnected) sendPingNow()
            }
        }
    }

    private fun sendPingNow() {
        repository.send("PING", mapOf("clientTimeMs" to clockNowMs()))
    }

    private fun isNetworkReadyForJam(): Boolean =
        if (localClient != null) NetworkMonitor.lanAvailable.value else NetworkMonitor.online.value

    private fun startNetworkObserver() {
        networkWatchJob?.cancel()
        networkWatchJob = managerScope.launch {
            var previousOnline: Boolean? = null
            val signalFlow = if (localClient != null) NetworkMonitor.lanAvailable else NetworkMonitor.online
            signalFlow.collect { online ->
                val prev = previousOnline
                previousOnline = online
                val st = _uiState.value
                // Only reconnect on genuine offline -> online transitions (never while initial handshake is connecting).
                if (online &&
                    prev == false &&
                    st.session != null &&
                    !st.isClosed &&
                    !intentionallyLeaving &&
                    st.connectionState != JamConnectionState.CONNECTED &&
                    st.connectionState != JamConnectionState.CONNECTING
                ) {
                    reconnect()
                }
            }
        }
    }

    private fun scheduleAutoReconnect(session: JamAuthSession) {
        val current = _uiState.value
        if (intentionallyLeaving || current.isClosed || current.session == null) return
        if (reconnectJob?.isActive == true) return
        reconnectJob = managerScope.launch {
            var attempt = current.reconnectAttempt
            while (isActive && !intentionallyLeaving && !_uiState.value.isClosed) {
                if (!isNetworkReadyForJam()) {
                    _uiState.update {
                        it.copy(
                            connectionState = JamConnectionState.RECONNECTING,
                            reconnectAttempt = attempt,
                        )
                    }
                    delay(1_500L)
                    continue
                }
                val delayMs = JamSyncEngine.reconnectDelayMs(attempt, Random.nextDouble())
                attempt++
                _uiState.update {
                    it.copy(
                        connectionState = JamConnectionState.RECONNECTING,
                        reconnectAttempt = attempt,
                    )
                }
                delay(delayMs)
                val ticketResult = runCatching {
                    repository.issueWebSocketTicket(session.roomCode, session.participantToken)
                }
                val ticket = ticketResult.getOrNull()
                if (ticket != null) {
                    val refreshed = session.copy(
                        wsTicket = ticket.wsTicket,
                        wsTicketExpiresAtMs = ticket.expiresAtMs,
                    )
                    _uiState.update { it.copy(session = refreshed) }
                    runCatching {
                        val freshRoom = repository.fetchRoom(refreshed.roomCode, refreshed.participantToken)
                        applyAuthoritativeSnapshot(freshRoom, allowSeqReset = true)
                    }
                    startSocket(refreshed)
                    return@launch
                } else {
                    val failure = ticketResult.exceptionOrNull()
                    val code = (failure as? JamServiceException)?.code
                    val status = (failure as? JamServiceException)?.status
                    if (status in setOf(401, 403, 404, 410) ||
                        code in setOf("room_closed", "room_not_found", "forbidden", "unauthorized", "token_expired") ||
                        failure?.message?.contains("closed", ignoreCase = true) == true
                    ) {
                        handleClosedRoom(app.getString(R.string.jam_room_closed))
                        return@launch
                    }
                }
            }
        }
    }

    private fun startSyncLoop() {
        syncLoopJob?.cancel()
        syncLoopJob = managerScope.launch {
            while (isActive) {
                val playing = _uiState.value.room?.playback?.isPlaying == true && !_uiState.value.isLocallyPaused
                delay(if (playing) SYNC_TICK_MS else SYNC_IDLE_TICK_MS)
                val state = _uiState.value
                val room = state.room ?: continue
                if (room.lifecycle.status != "active" || state.isClosed) continue
                reconcilePlayback(room)
            }
        }
    }

    private fun scheduleScheduledStartWakeup(room: JamRoomSnapshot) {
        val pvm = playerViewModel
        val estimatedNow = clockEstimator.estimatedServerNowMs(clockNowMs())
        val waitMs = JamSyncEngine.scheduledStartRemainingMs(
            playback = room.playback,
            estimatedServerNowMs = estimatedNow,
        )
        if (waitMs <= 0L) return
        val expectedEpoch = currentEpochKey(room)
        val outputOffsetMs = if (isHost(_uiState.value)) 0L else _uiState.value.audioOutputOffsetMs
        val lagCompMs = if (pvm != null && !room.playback.barrierActive && waitMs > 20L) {
            (pvm.estimatedAudioStartLagMs() + outputOffsetMs).coerceIn(-350L, (waitMs - 10L).coerceAtLeast(0L).coerceAtMost(350L))
        } else {
            0L
        }
        val targetLocalMonoMs = clockNowMs() + (waitMs - lagCompMs).coerceAtLeast(0L)
        scheduledStartJob?.cancel()
        scheduledStartJob = managerScope.launch {
            val sleepMs = (targetLocalMonoMs - clockNowMs() - 12L).coerceAtLeast(0L).coerceAtMost(4_800L)
            if (sleepMs > 0L) delay(sleepMs)
            while (isActive && clockNowMs() < targetLocalMonoMs - 1L) {
                delay(1L)
            }
            val latest = _uiState.value.room ?: return@launch
            if (latest.lifecycle.status != "active" || _uiState.value.isClosed) return@launch
            if (currentEpochKey(latest) != expectedEpoch || !latest.playback.isPlaying) return@launch
            if (_uiState.value.isLocallyPaused) return@launch
            val livePvm = playerViewModel ?: return@launch
            val remainingServerMs = JamSyncEngine.scheduledStartRemainingMs(
                latest.playback,
                clockEstimator.estimatedServerNowMs(clockNowMs()),
            )
            if (remainingServerMs <= lagCompMs + 25L && livePvm.isPlayerReadyNow()) {
                val fireMono = clockNowMs()
                prerollStartedEpochKey = expectedEpoch
                scheduledWakePlayUntilMonoMs = fireMono + lagCompMs + 90L
                startedViaScheduledBarrier = true
                epochStartedMonoMs = fireMono + lagCompMs
                livePvm.setJamPlaying(true)
                DiagnosticLog.record(
                    "jam-sync",
                    "scheduled-go role=${if (isHost(_uiState.value)) "host" else "guest"} err=${fireMono - targetLocalMonoMs}ms lagComp=${lagCompMs}ms base=${latest.playback.basePositionMs}",
                )
            }
            reconcilePlayback(latest)
        }
    }

    private fun startBarrierReadyWatcher(room: JamRoomSnapshot) {
        val pbVer = room.playback.playbackStateVersion.takeIf { it > 0L }
            ?: room.playbackStateVersion.takeIf { it > 0L }
            ?: room.stateVersion
        val trackId = room.currentTrack?.id ?: return
        val barrierKey = "$pbVer:$trackId"
        if (reportedBarrierKey == barrierKey) return
        if (barrierWatchJob?.isActive == true) return
        barrierWatchJob = managerScope.launch {
            var waited = 0L
            while (isActive && waited < 4_800L) {
                val latest = _uiState.value.room ?: return@launch
                if (currentEpochKey(latest) != currentEpochKey(room)) return@launch
                if (!latest.playback.isPlaying || !latest.playback.barrierActive || reportedBarrierKey == barrierKey) {
                    return@launch
                }
                val pvm = playerViewModel
                val remMs = JamSyncEngine.scheduledStartRemainingMs(
                    latest.playback,
                    clockEstimator.estimatedServerNowMs(clockNowMs()),
                )
                if (remMs <= 5L) return@launch
                if (pvm != null && pvm.isPlayerReadyNow() && !pvm.isPlayerBufferingNow()) {
                    reconcilePlayback(latest)
                    if (reportedBarrierKey == barrierKey) return@launch
                }
                delay(25L)
                waited += 25L
            }
        }
    }

    private fun sendPlaybackReadyIfNeeded(
        room: JamRoomSnapshot,
        skipped: Boolean,
    ) {
        if (!_uiState.value.isConnected || !room.playback.isPlaying || !room.playback.barrierActive) return
        val track = room.currentTrack ?: return
        val pbVer = room.playback.playbackStateVersion.takeIf { it > 0L }
            ?: room.playbackStateVersion.takeIf { it > 0L }
            ?: room.stateVersion
        val barrierKey = "$pbVer:${track.id}"
        if (reportedBarrierKey == barrierKey) return
        val rtt = clockEstimator.minRttMs.coerceIn(0L, 2_000L)
        val sent = repository.send(
            "PLAYBACK_READY",
            mapOf(
                "trackId" to track.id,
                "playbackStateVersion" to pbVer,
                "positionMs" to room.playback.basePositionMs.coerceAtLeast(0L),
                "skipped" to skipped,
                "rttMs" to rtt,
                "requestId" to newRequestId(),
            ),
        )
        if (sent) {
            reportedBarrierKey = barrierKey
            DiagnosticLog.record(
                "jam-sync",
                "barrier-ready role=${if (isHost(_uiState.value)) "host" else "guest"} pbVer=$pbVer pos=${room.playback.basePositionMs} skipped=$skipped rtt=$rtt",
            )
        }
    }

    private fun publishDiagnostics(
        mode: JamCorrectionMode? = null,
        driftMs: Long? = null,
        scheduledWaitMs: Long = 0L,
    ) {
        val prev = _uiState.value.diagnostics
        val absDrift = driftMs?.let { abs(it) } ?: prev.currentDriftMs
        if (driftMs != null && abs(driftMs) > maxObservedDriftMs) {
            maxObservedDriftMs = abs(driftMs)
        }
        val next = prev.copy(
            estimatedRttMs = clockEstimator.estimatedRttMs,
            minRttMs = clockEstimator.minRttMs,
            jitterMs = clockEstimator.jitterMs,
            clockOffsetMs = clockEstimator.offsetMs,
            validCalibrationSamples = clockEstimator.validSampleCount,
            lastCalibratedAtMs = clockEstimator.lastCalibratedAtMs,
            currentDriftMs = absDrift,
            maxObservedDriftMs = maxObservedDriftMs,
            correctionMode = mode ?: prev.correctionMode,
            speedCorrectionCount = speedCorrectionCount,
            hardSeekCount = hardSeekCount,
            totalBufferingMs = totalBufferingMs,
            reconnectCount = reconnectCount,
            lastTrackResolutionMs = lastTrackResolutionMs,
            lastRecoveryTimeMs = lastRecoveryTimeMs,
            scheduledStartLeadRemainingMs = scheduledWaitMs,
        )
        _uiState.update { it.copy(clockOffsetMs = clockEstimator.offsetMs, diagnostics = next) }
    }

    private fun syncPlayerQueueSnapshot(
        room: JamRoomSnapshot,
        forceSync: Boolean = false,
        forceSeekPositionMs: Long? = null,
    ) {
        val pvm = playerViewModel ?: return
        val localLibrary = combinedLocalSongs(pvm)
        val queueMusic = room.queue.mapNotNull { item ->
            JamTrackResolver.toPlayableMusic(item.track, localLibrary)
        }
        if (room.currentTrack == null || room.currentIndex !in room.queue.indices) {
            if (forceSync) {
                pvm.syncJamPlayback(
                    tracks = emptyList(),
                    index = 0,
                    positionMs = 0L,
                    playWhenReady = false,
                    playbackRate = 1f,
                )
            }
            return
        }
        val activeItem = room.queue[room.currentIndex]
        val playableActive = JamTrackResolver.toPlayableMusic(activeItem.track, localLibrary) ?: return
        val mappedIndex = room.queue.take(room.currentIndex + 1).count {
            JamTrackResolver.toPlayableMusic(it.track, localLibrary) != null
        } - 1
        val safeIndex = if (mappedIndex in queueMusic.indices && queueMusic[mappedIndex].id == playableActive.id) {
            mappedIndex
        } else {
            queueMusic.indexOfFirst { it.id == playableActive.id }
        }
        if (safeIndex < 0) return

        val estimatedNow = clockEstimator.estimatedServerNowMs(clockNowMs())
        val authoritativePos = JamSyncEngine.authoritativePositionMs(
            playback = room.playback,
            estimatedServerNowMs = estimatedNow,
            trackDurationMs = effectiveTrackDurationMs(room.currentTrack, pvm.stablePlayerState.value),
        )
        val waitMs = JamSyncEngine.scheduledStartRemainingMs(room.playback, estimatedNow)
        val effectivePlayWhenReady = room.playback.isPlaying && waitMs <= 5L && !_uiState.value.isLocallyPaused
        val nowMono = clockNowMs()
        val samePlayingTrackUpdate = !forceSync &&
            forceSeekPositionMs == null &&
            pvm.hasLoadedPlayerMedia() &&
            !pvm.isPlayerEndedNow() &&
            pvm.currentLoadedMediaId() == playableActive.id &&
            lastLoadedJamTrackId == activeItem.track.id &&
            lastLoadedJamItemIndex == room.currentIndex
        if (!pvm.hasLoadedPlayerMedia() || lastLoadedJamTrackId != activeItem.track.id || lastLoadedJamItemIndex != room.currentIndex || forceSync) {
            trackPrepareStartedMonoMs = nowMono
            trackLoadGraceUntilMs = nowMono + TRACK_LOAD_GRACE_MS
        }
        lastLoadedJamTrackId = activeItem.track.id
        lastLoadedJamItemIndex = room.currentIndex

        pvm.syncJamPlayback(
            tracks = queueMusic,
            index = safeIndex,
            positionMs = forceSeekPositionMs ?: authoritativePos,
            playWhenReady = if (samePlayingTrackUpdate) pvm.jamPlayWhenReadyNow() else effectivePlayWhenReady,
            playbackRate = if (samePlayingTrackUpdate) pvm.currentPlaybackSpeed() else room.playback.playbackRate.toFloat(),
            forceSeekPositionMs = forceSeekPositionMs,
        )
        if (!samePlayingTrackUpdate && waitMs > 0L) scheduleScheduledStartWakeup(room)
    }

    private fun combinedLocalSongs(pvm: PlayerViewModel): List<Song> =
        appModel?.localTracks?.value.orEmpty().map { it.toSong() } + pvm.playerUiState.value.currentPlaybackQueue

    private fun currentEpochKey(room: JamRoomSnapshot): String {
        val pbVer = room.playback.playbackStateVersion.takeIf { it > 0L } ?: room.stateVersion
        val activeKey = room.queue.getOrNull(room.currentIndex)?.itemId ?: room.currentTrack?.id.orEmpty()
        return "$activeKey@$pbVer:${room.playback.isPlaying}"
    }

    private fun resetEpochState(newKey: String = "") {
        alignJob?.cancel()
        alignJob = null
        barrierWatchJob?.cancel()
        barrierWatchJob = null
        manualSyncJob?.cancel()
        manualSyncJob = null
        manualSyncInFlight = false
        epochKey = newKey
        epochStartedMonoMs = if (newKey.isNotEmpty()) clockNowMs() else 0L
        epochSynced = false
        reportedBarrierKey = null
        prerollStartedEpochKey = null
        scheduledWakePlayUntilMonoMs = 0L
        startedViaScheduledBarrier = false
        hostAnchorReceivedForEpoch = false
        startupBeaconSentForEpoch = false
        hostStartupBeaconsSent = 0
        lastHostBeaconAtMs = 0L
        lastAutoSeekAtMs = 0L
        isSpeedAdjusting = false
        driftSamples.clear()
        hostPlayStartedMonoMs = 0L
        endCheckDoneForEpoch = false
        anchorWaitUntilMs = 0L
        stallStartedMonoMs = 0L
    }

    private fun recordFilteredDriftMs(rawDriftMs: Long): Long {
        driftSamples.addLast(rawDriftMs)
        while (driftSamples.size > 3) driftSamples.removeFirst()
        return medianFilteredDriftMs(driftSamples)
    }

    private fun isCurrentTrackLoaded(
        pvm: PlayerViewModel,
        room: JamRoomSnapshot,
        jamTrack: JamTrack,
        resolvedCurrent: Music,
        playableQueue: List<Music>,
    ): Boolean {
        if (!pvm.hasLoadedPlayerMedia() || pvm.isPlayerEndedNow()) return false
        val directMediaId = pvm.currentLoadedMediaId()
        val fallbackTrack = appModel?.player?.state?.value?.track
        val idMatched = if (directMediaId != null) {
            directMediaId == resolvedCurrent.id || directMediaId == jamTrack.id
        } else {
            fallbackTrack != null && (
                fallbackTrack.id == resolvedCurrent.id ||
                    fallbackTrack.id == jamTrack.id ||
                    (
                        JamTrackResolver.normalize(fallbackTrack.title) == JamTrackResolver.normalize(jamTrack.title) &&
                            JamTrackResolver.normalize(fallbackTrack.subtitle) == JamTrackResolver.normalize(jamTrack.artist)
                        )
                )
        }
        return idMatched && (playableQueue.count { it.id == resolvedCurrent.id } <= 1 || lastLoadedJamItemIndex == room.currentIndex)
    }

    private fun reconcilePlayback(room: JamRoomSnapshot) {
        val pvm = playerViewModel ?: return
        val jamTrack = room.currentTrack
        val stable = pvm.stablePlayerState.value
        val nowMs = clockNowMs()
        val isRoomHost = isHost(_uiState.value)

        if (jamTrack == null || room.currentIndex !in room.queue.indices) {
            lastLoadedJamTrackId = null
            lastLoadedJamItemIndex = -1
            trackLoadGraceUntilMs = 0L
            resetEpochState("")
            if (pvm.isJamModeActive() && pvm.hasLoadedPlayerMedia()) {
                pvm.syncJamPlayback(emptyList(), 0, 0L, playWhenReady = false, playbackRate = 1f)
            }
            _uiState.update { it.copy(syncStatus = JamSyncStatus.IDLE, unavailableTrackId = null) }
            publishDiagnostics(mode = JamCorrectionMode.IDLE, driftMs = 0L)
            return
        }

        val desiredEpoch = currentEpochKey(room)
        if (desiredEpoch != epochKey) {
            resetEpochState(desiredEpoch)
            if (!isRoomHost && room.playback.isPlaying) {
                anchorWaitUntilMs = nowMs + START_HOST_ANCHOR_WAIT_MS
            }
        }

        // Prevent syncLoop from fighting Host's own just-issued command during 1-RTT ack wait.
        if (isRoomHost && pendingHostCommandUntilMs > nowMs) {
            return
        }

        // Local solo pause (Pause Mine / active phone call): hold local player silently paused
        // without altering room state, sending Host beacons, or waking audio during a call.
        if (_uiState.value.isLocallyPaused) {
            if (pvm.jamPlayWhenReadyNow()) pvm.setJamPlaying(false)
            if (room.playback.isPlaying && room.playback.barrierActive) {
                sendPlaybackReadyIfNeeded(room, skipped = true)
            }
            if (_uiState.value.syncStatus != JamSyncStatus.PAUSED_LOCAL) {
                _uiState.update { it.copy(syncStatus = JamSyncStatus.PAUSED_LOCAL, unavailableTrackId = null) }
            }
            val pausedEst = JamSyncEngine.authoritativePositionMs(
                playback = room.playback,
                estimatedServerNowMs = clockEstimator.estimatedServerNowMs(nowMs),
                trackDurationMs = effectiveTrackDurationMs(jamTrack, stable),
            )
            publishDiagnostics(mode = JamCorrectionMode.LOCAL_PAUSE_HOLD, driftMs = pausedEst - pvm.livePlaybackPositionMs())
            return
        }

        val estimatedNow = clockEstimator.estimatedServerNowMs(nowMs)
        val trackDuration = effectiveTrackDurationMs(jamTrack, stable)
        val scheduledWaitMs = JamSyncEngine.scheduledStartRemainingMs(room.playback, estimatedNow)
        val rawAuthoritativePos = JamSyncEngine.authoritativePositionMs(
            playback = room.playback,
            estimatedServerNowMs = estimatedNow,
            trackDurationMs = trackDuration,
        )
        val userOffsetMs = _uiState.value.audioOutputOffsetMs
        val authoritativePos = if (!isRoomHost && userOffsetMs != 0L) {
            val shifted = rawAuthoritativePos + userOffsetMs
            if (trackDuration > 0L) shifted.coerceIn(0L, trackDuration) else shifted.coerceAtLeast(0L)
        } else {
            rawAuthoritativePos
        }

        val localLibrary = combinedLocalSongs(pvm)
        val playableQueue = room.queue.mapNotNull { JamTrackResolver.toPlayableMusic(it.track, localLibrary) }
        val resolvedCurrent = JamTrackResolver.toPlayableMusic(jamTrack, localLibrary)
        if (resolvedCurrent == null) {
            if (abs(pvm.currentPlaybackSpeed() - 1f) > 0.005f) {
                pvm.setJamPlaybackSpeedDirect(1f)
            }
            pvm.setJamPlaying(false)
            reportUnavailableIfNeeded(jamTrack.id)
            _uiState.update { it.copy(syncStatus = JamSyncStatus.UNAVAILABLE, unavailableTrackId = jamTrack.id) }
            publishDiagnostics(mode = JamCorrectionMode.UNAVAILABLE, driftMs = 0L)
            return
        }

        val playerEnded = pvm.isPlayerEndedNow()
        val playerBuffering = if (JamPlaybackHooks.directControl != null) {
            pvm.isPlayerBufferingNow()
        } else {
            pvm.isPlayerBufferingNow() || stable.isBuffering
        }
        val currentMatches = isCurrentTrackLoaded(pvm, room, jamTrack, resolvedCurrent, playableQueue)

        val inTrackLoadGrace = !pvm.hasPlayerErrorNow() &&
            nowMs < trackLoadGraceUntilMs &&
            lastLoadedJamTrackId == jamTrack.id &&
            lastLoadedJamItemIndex == room.currentIndex
        if (inTrackLoadGrace && !currentMatches) {
            _uiState.update { it.copy(syncStatus = JamSyncStatus.BUFFERING, unavailableTrackId = null) }
            publishDiagnostics(mode = JamCorrectionMode.BUFFERING_HOLD, driftMs = 0L, scheduledWaitMs = scheduledWaitMs)
            return
        }

        if (!currentMatches || pvm.hasPlayerErrorNow()) {
            val errorPresent = pvm.hasPlayerErrorNow()
            if (errorPresent && lastLoadedJamTrackId == jamTrack.id) {
                if (abs(pvm.currentPlaybackSpeed() - 1f) > 0.002f) pvm.setJamPlaybackSpeedDirect(1f)
                reportUnavailableIfNeeded(jamTrack.id)
                _uiState.update { it.copy(syncStatus = JamSyncStatus.UNAVAILABLE, unavailableTrackId = jamTrack.id) }
                publishDiagnostics(mode = JamCorrectionMode.UNAVAILABLE, driftMs = 0L)
                return
            }
            if (playerEnded && !room.playback.isPlaying && trackDuration > 0L && authoritativePos >= trackDuration - 500L) {
                _uiState.update { it.copy(syncStatus = JamSyncStatus.SYNCED, unavailableTrackId = null) }
                publishDiagnostics(mode = JamCorrectionMode.HOLD, driftMs = 0L)
                return
            }
            val targetList = if (playableQueue.any { it.id == resolvedCurrent.id }) playableQueue else listOf(resolvedCurrent)
            val mappedIdx = room.queue.take(room.currentIndex + 1).count {
                JamTrackResolver.toPlayableMusic(it.track, localLibrary) != null
            } - 1
            val targetIndex = if (mappedIdx in targetList.indices && targetList[mappedIdx].id == resolvedCurrent.id) {
                mappedIdx
            } else {
                targetList.indexOfFirst { it.id == resolvedCurrent.id }.coerceAtLeast(0)
            }
            trackPrepareStartedMonoMs = nowMs
            trackLoadGraceUntilMs = nowMs + TRACK_LOAD_GRACE_MS
            lastLoadedJamTrackId = jamTrack.id
            lastLoadedJamItemIndex = room.currentIndex
            pvm.syncJamPlayback(
                tracks = targetList,
                index = targetIndex,
                positionMs = authoritativePos,
                playWhenReady = room.playback.isPlaying && scheduledWaitMs <= 5L,
                playbackRate = room.playback.playbackRate.toFloat(),
                forceSeekPositionMs = authoritativePos,
            )
            if (scheduledWaitMs > 5L) scheduleScheduledStartWakeup(room)
            _uiState.update { it.copy(syncStatus = JamSyncStatus.BUFFERING, unavailableTrackId = null) }
            publishDiagnostics(mode = JamCorrectionMode.BUFFERING_HOLD, driftMs = 0L, scheduledWaitMs = scheduledWaitMs)
            return
        }

        // Scheduled future playback start: hold paused cleanly at basePositionMs until scheduledStartAtMs.
        if (scheduledWaitMs > 5L && room.playback.isPlaying) {
            val inPrerollWindow = prerollStartedEpochKey == desiredEpoch && nowMs <= scheduledWakePlayUntilMonoMs
            if (inPrerollWindow) {
                _uiState.update { it.copy(syncStatus = JamSyncStatus.SCHEDULED_WAIT, unavailableTrackId = null) }
                publishDiagnostics(mode = JamCorrectionMode.SCHEDULED_WAIT, driftMs = 0L, scheduledWaitMs = scheduledWaitMs)
                return
            }
            if (pvm.jamPlayWhenReadyNow()) pvm.setJamPlaying(false)
            val localPos = pvm.livePlaybackPositionMs()
            val readyNow = pvm.isPlayerReadyNow() && !playerBuffering
            if (readyNow && abs(localPos - room.playback.basePositionMs) > PAUSED_SEEK_TOLERANCE_MS) {
                pvm.seekJamPlayerDirect(room.playback.basePositionMs)
            } else if (readyNow && room.playback.barrierActive) {
                sendPlaybackReadyIfNeeded(room, skipped = false)
            }
            val nominalRate = room.playback.playbackRate.toFloat().coerceIn(0.5f, 2.0f)
            if (abs(pvm.currentPlaybackSpeed() - nominalRate) > 0.002f) {
                pvm.setJamPlaybackSpeedDirect(nominalRate)
            }
            if (room.playback.barrierActive) {
                startBarrierReadyWatcher(room)
            }
            scheduleScheduledStartWakeup(room)
            _uiState.update { it.copy(syncStatus = JamSyncStatus.SCHEDULED_WAIT, unavailableTrackId = null) }
            publishDiagnostics(mode = JamCorrectionMode.SCHEDULED_WAIT, driftMs = localPos - room.playback.basePositionMs, scheduledWaitMs = scheduledWaitMs)
            return
        }

        val nominalRate = room.playback.playbackRate.toFloat().coerceIn(0.5f, 2.0f)
        if ((isRoomHost || !room.playback.isPlaying || !isSpeedAdjusting) &&
            abs(pvm.currentPlaybackSpeed() - nominalRate) > 0.002f
        ) {
            pvm.setJamPlaybackSpeedDirect(nominalRate)
        }

        // Align play/pause BEFORE buffering check so PAUSE during buffering is never dropped.
        val desiredPlayWhenReady = room.playback.isPlaying
        if (pvm.jamPlayWhenReadyNow() != desiredPlayWhenReady) {
            pvm.setJamPlaying(desiredPlayWhenReady)
        }

        if (playerBuffering) {
            driftSamples.clear()
            if (bufferingStartedMonoMs == 0L) bufferingStartedMonoMs = nowMs
            if (stallStartedMonoMs == 0L) stallStartedMonoMs = nowMs
            if (lastSentBufferTrackId != jamTrack.id) {
                lastSentBufferTrackId = jamTrack.id
                repository.send("BUFFERING_STARTED", mapOf("trackId" to jamTrack.id, "requestId" to newRequestId()))
            }
            if (manualSyncJob?.isActive != true && alignJob?.isActive != true) {
                _uiState.update { it.copy(syncStatus = JamSyncStatus.BUFFERING, unavailableTrackId = null) }
                publishDiagnostics(mode = JamCorrectionMode.BUFFERING_HOLD, driftMs = 0L)
            }
            return
        } else {
            if (bufferingStartedMonoMs > 0L) {
                totalBufferingMs += (nowMs - bufferingStartedMonoMs).coerceAtLeast(0L)
                bufferingStartedMonoMs = 0L
            }
            if (trackPrepareStartedMonoMs > 0L) {
                lastTrackResolutionMs = (nowMs - trackPrepareStartedMonoMs).coerceAtLeast(0L)
                trackPrepareStartedMonoMs = 0L
            }
            if (lastSentBufferTrackId == jamTrack.id) {
                lastSentBufferTrackId = null
                val stallDurationMs = if (stallStartedMonoMs > 0L) (nowMs - stallStartedMonoMs).coerceAtLeast(0L) else 0L
                stallStartedMonoMs = 0L
                driftSamples.clear()
                val currentLivePos = pvm.livePlaybackPositionMs()
                repository.send(
                    "BUFFERING_ENDED",
                    mapOf(
                        "trackId" to jamTrack.id,
                        "positionMs" to currentLivePos,
                        "requestId" to newRequestId(),
                    ),
                )
                if (isRoomHost && room.playback.isPlaying && scheduledWaitMs <= 5L &&
                    pendingHostCommandUntilMs <= nowMs && pvm.isPlayerActuallyPlayingNow() &&
                    pvm.isAudioPlayoutAdvancingNow()
                ) {
                    if (hostStartupBeaconsSent == 0 || stallDurationMs >= HOST_STALL_REANCHOR_MS) {
                        hostStartupBeaconsSent = maxOf(hostStartupBeaconsSent, 1)
                        startupBeaconSentForEpoch = true
                        hostPlayStartedMonoMs = nowMs
                        lastHostBeaconAtMs = nowMs
                        DiagnosticLog.record(
                            "jam-sync",
                            "host-buffer-beacon stall=${stallDurationMs}ms pos=$currentLivePos minRtt=${clockEstimator.minRttMs}",
                        )
                        emitHostSyncBeacon(room, jamTrack.id, currentLivePos)
                    }
                } else if (!isRoomHost && epochSynced && room.playback.isPlaying && stallDurationMs >= MID_SONG_STALL_RESYNC_MS) {
                    if (abs(authoritativePos - currentLivePos) >= LARGE_MIDSONG_DRIFT_MS) {
                        DiagnosticLog.record(
                            "jam-sync",
                            "guest-stall-unlock stall=${stallDurationMs}ms auth=$authoritativePos local=$currentLivePos",
                        )
                        epochSynced = false
                    }
                }
            } else {
                stallStartedMonoMs = 0L
            }
        }

        val localPos = pvm.livePlaybackPositionMs()
        val driftMs = authoritativePos - localPos

        if (!room.playback.isPlaying) {
            hostPlayStartedMonoMs = 0L
            hostStartupBeaconsSent = 0
            lastHostBeaconAtMs = 0L
            isSpeedAdjusting = false
            driftSamples.clear()
            if (!manualSyncInFlight && manualSyncJob?.isActive != true && alignJob?.isActive != true) {
                val seekIssued = abs(driftMs) > PAUSED_SEEK_TOLERANCE_MS
                if (seekIssued) {
                    hardSeekCount++
                    pvm.seekJamPlayerDirect(authoritativePos)
                }
                epochSynced = true
                _uiState.update {
                    it.copy(
                        syncStatus = if (seekIssued) JamSyncStatus.SEEKING else JamSyncStatus.SYNCED,
                        unavailableTrackId = null,
                    )
                }
                publishDiagnostics(mode = JamCorrectionMode.PAUSED_ALIGN, driftMs = driftMs)
            }
            return
        }

        if (isRoomHost) {
            // Only anchor once Host's AudioTrack has physically started advancing AND AudioTimestamp has locked.
            if (scheduledWaitMs <= 5L && pvm.isPlayerActuallyPlayingNow() && pvm.isAudioPlayoutAdvancingNow()) {
                if (hostPlayStartedMonoMs == 0L) {
                    hostPlayStartedMonoMs = nowMs
                }
                val playingAgeMs = nowMs - hostPlayStartedMonoMs
                val audioAdvancing = pvm.isAudioPlayoutAdvancingNow()
                val advancingAgeMs = pvm.audioPlayoutAdvancingAgeMs()
                val settledForBeacon = (audioAdvancing && advancingAgeMs >= HOST_AUDIO_SETTLE_MS) || playingAgeMs >= 1_150L
                val shouldPublishStartup1 = hostStartupBeaconsSent == 0 && settledForBeacon
                val shouldPublishStartup2 = hostStartupBeaconsSent == 1 && audioAdvancing && playingAgeMs >= HOST_STARTUP_BEACON_2_MS
                val shouldPublishPeriodic = hostStartupBeaconsSent >= 1 &&
                    audioAdvancing &&
                    (nowMs - lastHostBeaconAtMs) >= HOST_BEACON_INTERVAL_MS
                val shouldPublishDriftCorrection = hostStartupBeaconsSent >= 1 &&
                    audioAdvancing &&
                    abs(driftMs) >= HOST_DRIFT_REANCHOR_MS &&
                    (nowMs - lastHostBeaconAtMs) >= 1_000L
                if (shouldPublishStartup1 || shouldPublishStartup2 || shouldPublishPeriodic || shouldPublishDriftCorrection) {
                    if (shouldPublishStartup1) hostStartupBeaconsSent = 1
                    else if (shouldPublishStartup2) hostStartupBeaconsSent = 2
                    startupBeaconSentForEpoch = true
                    lastHostBeaconAtMs = nowMs
                    DiagnosticLog.record(
                        "jam-sync",
                        "host-beacon phase=$hostStartupBeaconsSent pos=$localPos advAge=$advancingAgeMs minRtt=${clockEstimator.minRttMs} off=${clockEstimator.offsetMs}",
                    )
                    emitHostSyncBeacon(room, jamTrack.id, localPos)
                }
            }
            if (!hasStableJamAudioOutput(
                    roomIsPlaying = true,
                    buffering = pvm.isPlayerBufferingNow(),
                    playerActuallyPlaying = pvm.isPlayerActuallyPlayingNow(),
                    audioAdvancing = pvm.isAudioPlayoutAdvancingNow(),
                )
            ) {
                _uiState.update { it.copy(syncStatus = JamSyncStatus.BUFFERING, unavailableTrackId = null) }
                publishDiagnostics(mode = JamCorrectionMode.BUFFERING_HOLD, driftMs = driftMs)
                return
            }
            epochSynced = true
            _uiState.update { it.copy(syncStatus = JamSyncStatus.SYNCED, unavailableTrackId = null) }
            publishDiagnostics(mode = JamCorrectionMode.HOLD, driftMs = driftMs)
            return
        }

        // Participant playing path: never interrupt an active align or Sync burst.
        if (manualSyncInFlight || manualSyncJob?.isActive == true || alignJob?.isActive == true) {
            return
        }

        // Wait until AudioTrack actually begins hardware playout so cold wakeup / AudioTimestamp settle
        // doesn't trigger false seeks or backward speed adjustments right on frame 0.
        if (!pvm.isPlayerActuallyPlayingNow() || !pvm.isAudioPlayoutAdvancingNow()) {
            _uiState.update { it.copy(syncStatus = JamSyncStatus.BUFFERING, unavailableTrackId = null) }
            publishDiagnostics(mode = JamCorrectionMode.BUFFERING_HOLD, driftMs = 0L)
            return
        }

        val guestAdvAgeMs = pvm.audioPlayoutAdvancingAgeMs()
        if (!epochSynced) {
            val epochAge = if (epochStartedMonoMs > 0L) nowMs - epochStartedMonoMs else 0L
            if (startedViaScheduledBarrier && !hostAnchorReceivedForEpoch && epochAge < HOST_BEACON_WAIT_FALLBACK_MS) {
                if (abs(pvm.currentPlaybackSpeed() - nominalRate) > 0.002f) {
                    pvm.setJamPlaybackSpeedDirect(nominalRate)
                }
                _uiState.update { it.copy(syncStatus = JamSyncStatus.SCHEDULED_WAIT, unavailableTrackId = null) }
                publishDiagnostics(mode = JamCorrectionMode.SCHEDULED_WAIT, driftMs = driftMs)
                return
            }
            if (startedViaScheduledBarrier && guestAdvAgeMs < GUEST_AUDIO_SETTLE_MS) {
                _uiState.update { it.copy(syncStatus = JamSyncStatus.SCHEDULED_WAIT, unavailableTrackId = null) }
                publishDiagnostics(mode = JamCorrectionMode.HOLD, driftMs = driftMs)
                return
            }
            if (startedViaScheduledBarrier && abs(driftMs) < START_AUTO_SEEK_MIN_MS) {
                epochSynced = true
                driftSamples.clear()
                // Seed initial settled measurement so convergence acts immediately without waiting an extra tick.
                driftSamples.addLast(driftMs)
                DiagnosticLog.record(
                    "jam-sync",
                    "barrier-lock drift=${driftMs}ms advAge=$guestAdvAgeMs anchorRx=$hostAnchorReceivedForEpoch pos=$localPos auth=$authoritativePos",
                )
            } else {
                launchInitialAlign(desiredEpoch)
                return
            }
        }

        val filteredDriftMs = recordFilteredDriftMs(driftMs)
        val inStartupConverge = epochStartedMonoMs > 0L && (nowMs - epochStartedMonoMs) < STARTUP_CONVERGE_WINDOW_MS
        val activeConfig = if (inStartupConverge) JamSyncConfig.STARTUP_CONVERGE else JamSyncConfig.LOW_LATENCY

        if (driftSamples.size < 2 && !isSpeedAdjusting) {
            val status = if (abs(driftMs) <= activeConfig.deadbandEnterMs) JamSyncStatus.SYNCED else JamSyncStatus.ADJUSTING_SPEED
            _uiState.update { it.copy(syncStatus = status, unavailableTrackId = null) }
            publishDiagnostics(mode = JamCorrectionMode.HOLD, driftMs = driftMs)
            return
        }

        val decision = JamSyncEngine.evaluateDrift(
            localPositionMs = localPos,
            targetPositionMs = localPos + filteredDriftMs,
            isPlaying = true,
            isBuffering = false,
            baseRate = nominalRate,
            nowMs = nowMs,
            lastSeekMs = lastAutoSeekAtMs,
            wasAdjustingSpeed = isSpeedAdjusting,
            config = activeConfig,
        )
        when (decision) {
            is JamDriftDecision.Hold -> {
                isSpeedAdjusting = false
                if (abs(pvm.currentPlaybackSpeed() - decision.nominalRate) > 0.002f) {
                    pvm.setJamPlaybackSpeedDirect(decision.nominalRate)
                }
                val honestStatus = if (abs(filteredDriftMs) <= activeConfig.seekThresholdMs) {
                    JamSyncStatus.SYNCED
                } else {
                    JamSyncStatus.ADJUSTING_SPEED
                }
                _uiState.update {
                    it.copy(syncStatus = honestStatus, unavailableTrackId = null)
                }
                publishDiagnostics(mode = JamCorrectionMode.HOLD, driftMs = filteredDriftMs)
            }
            is JamDriftDecision.AdjustSpeed -> {
                if (!isSpeedAdjusting) speedCorrectionCount++
                isSpeedAdjusting = true
                pvm.setJamPlaybackSpeedDirect(decision.targetRate)
                _uiState.update {
                    it.copy(syncStatus = JamSyncEngine.statusForDriftDecision(decision), unavailableTrackId = null)
                }
                publishDiagnostics(mode = JamCorrectionMode.SPEED_ADJUST, driftMs = filteredDriftMs)
            }
            is JamDriftDecision.Seek -> {
                isSpeedAdjusting = false
                driftSamples.clear()
                lastAutoSeekAtMs = nowMs
                pvm.setJamPlaybackSpeedDirect(decision.nominalRate)
                DiagnosticLog.record("jam-sync", "guest-auto-seek filteredDrift=$filteredDriftMs pos=$localPos auth=$authoritativePos")
                launchInitialAlign(desiredEpoch)
            }
        }
    }

    private fun launchInitialAlign(expectedEpoch: String) {
        if (manualSyncInFlight || alignJob?.isActive == true || manualSyncJob?.isActive == true) return
        alignJob = managerScope.launch {
            val anchorWaitSliceEnd = anchorWaitUntilMs
            val baselineSeq = anchorSignalSeq
            while (isActive && clockNowMs() < anchorWaitSliceEnd && anchorSignalSeq == baselineSeq) {
                delay(40L)
                val latest = _uiState.value.room ?: return@launch
                if (currentEpochKey(latest) != expectedEpoch || !latest.playback.isPlaying) return@launch
            }
            val pvm = playerViewModel ?: return@launch
            val currentRoom = _uiState.value.room ?: return@launch
            if (currentEpochKey(currentRoom) != expectedEpoch) return@launch
            executeCleanAlign(pvm = pvm, expectedEpoch = expectedEpoch, isManual = false)
        }
    }

    private suspend fun executeCleanAlign(
        pvm: PlayerViewModel,
        expectedEpoch: String?,
        isManual: Boolean,
        forceDirectSeek: Boolean = isManual,
    ) {
        // Wait until matching media is loaded, scheduled wait expires, and player actively outputs audio (max 5s).
        var waitElapsed = 0L
        while (waitElapsed < 5_000L) {
            val room = _uiState.value.room ?: return
            if (expectedEpoch != null && currentEpochKey(room) != expectedEpoch) return
            val track = room.currentTrack ?: return
            val resolved = JamTrackResolver.toPlayableMusic(track, combinedLocalSongs(pvm)) ?: return
            val playableQueue = room.queue.mapNotNull { JamTrackResolver.toPlayableMusic(it.track, combinedLocalSongs(pvm)) }
            val loaded = isCurrentTrackLoaded(pvm, room, track, resolved, playableQueue)
            val waitScheduled = JamSyncEngine.scheduledStartRemainingMs(
                room.playback,
                clockEstimator.estimatedServerNowMs(clockNowMs()),
            )
            val activeOutputReady = hasStableJamAudioOutput(
                roomIsPlaying = room.playback.isPlaying,
                buffering = pvm.isPlayerBufferingNow(),
                playerActuallyPlaying = pvm.isPlayerActuallyPlayingNow(),
                audioAdvancing = pvm.isAudioPlayoutAdvancingNow(),
            )
            if (loaded && waitScheduled <= 5L && !pvm.isPlayerBufferingNow() && activeOutputReady) break
            delay(50L)
            waitElapsed += 50L
        }

        val readyRoom = _uiState.value.room ?: return
        if (!hasStableJamAudioOutput(
                roomIsPlaying = readyRoom.playback.isPlaying,
                buffering = pvm.isPlayerBufferingNow(),
                playerActuallyPlaying = pvm.isPlayerActuallyPlayingNow(),
                audioAdvancing = pvm.isAudioPlayoutAdvancingNow(),
            )
        ) {
            // Do not claim sync just because the bounded recovery wait expired. The live loop will
            // retry alignment after Media3 reports actual advancing audio output.
            val track = readyRoom.currentTrack
            val readyDuration = effectiveTrackDurationMs(track, pvm.stablePlayerState.value)
            val readyAuth = JamSyncEngine.authoritativePositionMs(
                readyRoom.playback,
                clockEstimator.estimatedServerNowMs(clockNowMs()),
                readyDuration,
            )
            _uiState.update { it.copy(syncStatus = JamSyncStatus.BUFFERING, unavailableTrackId = null) }
            publishDiagnostics(mode = JamCorrectionMode.BUFFERING_HOLD, driftMs = readyAuth - pvm.livePlaybackPositionMs())
            return
        }

        // Give newly opened AudioTrack its priming settle window on auto startup before measuring drift.
        if (!isManual && anchorWaitUntilMs > 0L) {
            val remainingAudioSettle = (anchorWaitUntilMs - clockNowMs()).coerceIn(0L, 650L)
            if (remainingAudioSettle > 0L) delay(remainingAudioSettle)
        }

        val stageRoom = _uiState.value.room ?: return
        if (expectedEpoch != null && currentEpochKey(stageRoom) != expectedEpoch) return
        val track = stageRoom.currentTrack ?: return
        val nominalRate = stageRoom.playback.playbackRate.toFloat().coerceIn(0.5f, 2.0f)
        val duration = effectiveTrackDurationMs(track, pvm.stablePlayerState.value)

        if (pvm.jamPlayWhenReadyNow() != stageRoom.playback.isPlaying) {
            pvm.setJamPlaying(stageRoom.playback.isPlaying)
        }

        if (!stageRoom.playback.isPlaying) {
            pvm.setJamPlaybackSpeedDirect(nominalRate)
            val pausedTarget = stageRoom.playback.basePositionMs.coerceAtLeast(0L)
            val seekIssued = abs(pausedTarget - pvm.livePlaybackPositionMs()) > PAUSED_SEEK_TOLERANCE_MS || isManual
            if (seekIssued) {
                hardSeekCount++
                pvm.seekJamPlayerDirect(pausedTarget)
            }
            driftSamples.clear()
            isSpeedAdjusting = false
            epochSynced = true
            _uiState.update {
                it.copy(
                    syncStatus = if (seekIssued) JamSyncStatus.SEEKING else JamSyncStatus.SYNCED,
                    unavailableTrackId = null,
                )
            }
            publishDiagnostics(mode = JamCorrectionMode.PAUSED_ALIGN, driftMs = pausedTarget - pvm.livePlaybackPositionMs())
            if (isManual) {
                pvm.sendToast(app.getString(if (seekIssued) R.string.jam_status_seeking else R.string.jam_status_synced))
            }
            return
        }

        val rawAuthPos1 = JamSyncEngine.authoritativePositionMs(
            stageRoom.playback,
            clockEstimator.estimatedServerNowMs(clockNowMs()),
            duration,
        )
        val userOffsetMs = if (isHost(_uiState.value)) 0L else _uiState.value.audioOutputOffsetMs
        val authPos1 = if (duration > 0L) (rawAuthPos1 + userOffsetMs).coerceIn(0L, duration) else (rawAuthPos1 + userOffsetMs).coerceAtLeast(0L)
        val localPos1 = pvm.livePlaybackPositionMs()
        val drift1 = abs(authPos1 - localPos1)
        val seekThreshold = if (isManual || forceDirectSeek) MANUAL_MIN_SEEK_MS else AUTO_ALIGN_MIN_SEEK_MS

        DiagnosticLog.record(
            "jam-sync",
            "align-check manual=$isManual auth=$authPos1 local=$localPos1 drift=${authPos1 - localPos1} thresh=$seekThreshold minRtt=${clockEstimator.minRttMs} off=${clockEstimator.offsetMs}",
        )

        if (drift1 >= seekThreshold) {
            _uiState.update { it.copy(syncStatus = JamSyncStatus.SEEKING, unavailableTrackId = null) }
            isSpeedAdjusting = false
            pvm.setJamPlaybackSpeedDirect(nominalRate)
            lastAutoSeekAtMs = clockNowMs()
            hardSeekCount++
            val compensatedSeek1 = JamSyncEngine.positionAtAudioStart(
                timelinePositionMs = authPos1,
                playbackRate = stageRoom.playback.playbackRate,
                estimatedAudioStartLagMs = pvm.estimatedAudioStartLagMs(),
                trackDurationMs = duration,
            )
            pvm.seekJamPlayerDirect(compensatedSeek1)
            delay(120L)

            var bufWait = 0L
            while (bufWait < 4_500L && (pvm.isPlayerBufferingNow() || !pvm.isPlayerActuallyPlayingNow())) {
                val r = _uiState.value.room ?: return
                if (expectedEpoch != null && currentEpochKey(r) != expectedEpoch) return
                if (!r.playback.isPlaying) break
                delay(40L)
                bufWait += 40L
            }
            delay(AUDIO_TRACK_SETTLE_AFTER_SEEK_MS)

            val stage2Room = _uiState.value.room ?: return
            if (expectedEpoch != null && currentEpochKey(stage2Room) != expectedEpoch) return
            val stage2Track = stage2Room.currentTrack ?: return
            if (!stage2Room.playback.isPlaying) {
                pvm.setJamPlaying(false)
                pvm.seekJamPlayerDirect(stage2Room.playback.basePositionMs)
                driftSamples.clear()
                isSpeedAdjusting = false
                epochSynced = true
                _uiState.update { it.copy(syncStatus = JamSyncStatus.SYNCED, unavailableTrackId = null) }
                publishDiagnostics(mode = JamCorrectionMode.PAUSED_ALIGN, driftMs = 0L)
                if (isManual) pvm.sendToast(app.getString(R.string.jam_status_synced))
                return
            }
            val stage2Duration = effectiveTrackDurationMs(stage2Track, pvm.stablePlayerState.value)
            val rawFreshAuthPos = JamSyncEngine.authoritativePositionMs(
                stage2Room.playback,
                clockEstimator.estimatedServerNowMs(clockNowMs()),
                stage2Duration,
            )
            val freshAuthPos = if (stage2Duration > 0L) {
                (rawFreshAuthPos + userOffsetMs).coerceIn(0L, stage2Duration)
            } else {
                (rawFreshAuthPos + userOffsetMs).coerceAtLeast(0L)
            }
            val localPos2 = pvm.livePlaybackPositionMs()
            val residualDrift = freshAuthPos - localPos2
            val postSeekThresh = if (isManual) MANUAL_RECHECK_TOLERANCE_MS else START_RAM_RECHECK_TOLERANCE_MS
            DiagnosticLog.record(
                "jam-sync",
                "align-post-settle manual=$isManual bufWait=${bufWait}ms auth=$freshAuthPos local=$localPos2 residual=$residualDrift thresh=$postSeekThresh",
            )
            if (abs(residualDrift) in (postSeekThresh + 1L)..15_000L) {
                hardSeekCount++
                val compensatedSeek2 = JamSyncEngine.positionAtAudioStart(
                    timelinePositionMs = freshAuthPos,
                    playbackRate = stage2Room.playback.playbackRate,
                    estimatedAudioStartLagMs = pvm.estimatedAudioStartLagMs(),
                    trackDurationMs = stage2Duration,
                )
                pvm.seekJamPlayerDirect(compensatedSeek2)
                delay(100L)
                var bufWait2 = 0L
                while (bufWait2 < 2_000L && pvm.isPlayerBufferingNow()) {
                    val r2 = _uiState.value.room ?: return
                    if (expectedEpoch != null && currentEpochKey(r2) != expectedEpoch) return
                    delay(40L)
                    bufWait2 += 40L
                }
                delay(180L)
            }
            lastAutoSeekAtMs = clockNowMs()
        }

        val latestRoom = _uiState.value.room ?: return
        if (expectedEpoch != null && currentEpochKey(latestRoom) != expectedEpoch) return
        val finalDuration = effectiveTrackDurationMs(latestRoom.currentTrack, pvm.stablePlayerState.value)
        val rawFinalAuth = JamSyncEngine.authoritativePositionMs(
            latestRoom.playback,
            clockEstimator.estimatedServerNowMs(clockNowMs()),
            finalDuration,
        )
        val finalAuth = if (finalDuration > 0L) {
            (rawFinalAuth + userOffsetMs).coerceIn(0L, finalDuration)
        } else {
            (rawFinalAuth + userOffsetMs).coerceAtLeast(0L)
        }
        val finalLocal = pvm.livePlaybackPositionMs()
        val finalDrift = finalAuth - finalLocal
        driftSamples.clear()
        driftSamples.addLast(finalDrift)
        epochSynced = true
        epochStartedMonoMs = clockNowMs()

        // Use STARTUP_CONVERGE curve smoothly to erase residual post-seek offset without a second seek.
        val finalDecision = JamSyncEngine.evaluateDrift(
            localPositionMs = finalLocal,
            targetPositionMs = finalAuth,
            isPlaying = latestRoom.playback.isPlaying,
            isBuffering = pvm.isPlayerBufferingNow(),
            baseRate = latestRoom.playback.playbackRate.toFloat().coerceIn(0.5f, 2.0f),
            nowMs = clockNowMs(),
            lastSeekMs = lastAutoSeekAtMs,
            wasAdjustingSpeed = false,
            config = JamSyncConfig.STARTUP_CONVERGE,
        )
        when (finalDecision) {
            is JamDriftDecision.AdjustSpeed -> {
                if (!isSpeedAdjusting) speedCorrectionCount++
                isSpeedAdjusting = true
                pvm.setJamPlaybackSpeedDirect(finalDecision.targetRate)
                _uiState.update { it.copy(syncStatus = JamSyncStatus.ADJUSTING_SPEED, unavailableTrackId = null) }
                publishDiagnostics(mode = JamCorrectionMode.SPEED_ADJUST, driftMs = finalDrift)
            }
            is JamDriftDecision.Hold -> {
                isSpeedAdjusting = false
                pvm.setJamPlaybackSpeedDirect(latestRoom.playback.playbackRate.toFloat().coerceIn(0.5f, 2.0f))
                val honestStatus = if (abs(finalDrift) <= JamSyncConfig.STARTUP_CONVERGE.deadbandEnterMs) {
                    JamSyncStatus.SYNCED
                } else {
                    JamSyncStatus.ADJUSTING_SPEED
                }
                _uiState.update {
                    it.copy(syncStatus = honestStatus, unavailableTrackId = null)
                }
                publishDiagnostics(mode = JamCorrectionMode.HOLD, driftMs = finalDrift)
            }
            is JamDriftDecision.Seek -> {
                isSpeedAdjusting = false
                pvm.setJamPlaybackSpeedDirect(finalDecision.nominalRate)
                _uiState.update {
                    it.copy(syncStatus = JamSyncEngine.statusForDriftDecision(finalDecision), unavailableTrackId = null)
                }
                publishDiagnostics(mode = JamCorrectionMode.SEEK_COOLDOWN, driftMs = finalDrift)
            }
        }
        if (isManual) {
            val message = if (_uiState.value.syncStatus == JamSyncStatus.SYNCED) {
                R.string.jam_status_synced
            } else {
                R.string.jam_status_adjusting
            }
            pvm.sendToast(app.getString(message))
        }
    }

    private fun emitHostSyncBeacon(
        room: JamRoomSnapshot,
        trackId: String,
        positionMs: Long,
    ) {
        if (!_uiState.value.isConnected) return
        val inProcessLocalHost = localClient != null && isHost(_uiState.value)
        val oneWayLatencyMs = if (inProcessLocalHost) 0L else (clockEstimator.minRttMs / 2L).coerceIn(0L, 500L)
        val playbackVersion = room.playback.playbackStateVersion.takeIf { it > 0L } ?: room.stateVersion
        val hostOutputOffset = _uiState.value.audioOutputOffsetMs
        val effectiveHostPos = (positionMs - hostOutputOffset).coerceAtLeast(0L)
        val calibratedHostServerTime = when {
            inProcessLocalHost -> wallClockNowMs()
            clockEstimator.validSampleCount >= 2 -> clockEstimator.estimatedServerNowMs(clockNowMs())
            else -> null
        }
        repository.send(
            "HOST_SYNC_BEACON",
            buildMap {
                put("trackId", trackId)
                put("positionMs", effectiveHostPos)
                put("oneWayLatencyMs", oneWayLatencyMs)
                if (calibratedHostServerTime != null && calibratedHostServerTime > 0L) {
                    put("hostServerTimeMs", calibratedHostServerTime)
                }
                put("expectedPlaybackStateVersion", playbackVersion)
                put("requestId", newRequestId())
            },
        )
    }

    private fun reportUnavailableIfNeeded(trackId: String) {
        if (lastSentUnavailableTrackId == trackId) return
        lastSentUnavailableTrackId = trackId
        repository.send(
            "PLAYBACK_UNAVAILABLE",
            mapOf(
                "trackId" to trackId,
                "reason" to "Track unavailable on participant device",
                "requestId" to newRequestId(),
            ),
        )
    }

    private suspend fun handleSocketMessage(
        session: JamAuthSession,
        raw: String,
        socketReceivedAtMs: Long = 0L,
    ) {
        val event = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull() ?: return
        val receivedAt = socketReceivedAtMs.takeIf { it > 0L } ?: clockNowMs()
        val msgType = event["type"]?.jsonPrimitive?.contentOrNull ?: return
        val msgSeq = event["seq"]?.jsonPrimitive?.longOrNull
        val requestId = event["requestId"]?.jsonPrimitive?.contentOrNull

        when (msgType) {
            "PONG" -> {
                val clientSent = event["clientTimeMs"]?.jsonPrimitive?.longOrNull ?: return
                val serverTime = event["serverTimeMs"]?.jsonPrimitive?.longOrNull ?: return
                val serverRecv = event["serverReceiveTimeMs"]?.jsonPrimitive?.longOrNull
                clockEstimator.recordPong(clientSent, serverTime, receivedAt, serverRecv)
                publishDiagnostics()
            }
            "ROOM_SNAPSHOT", "SYNC_RESPONSE" -> {
                if (msgType == "SYNC_RESPONSE") {
                    val clientSent = event["clientTimeMs"]?.jsonPrimitive?.longOrNull
                    val serverTime = event["serverTimeMs"]?.jsonPrimitive?.longOrNull
                    val serverRecv = event["serverReceiveTimeMs"]?.jsonPrimitive?.longOrNull
                    if (clientSent != null && serverTime != null) {
                        clockEstimator.recordPong(clientSent, serverTime, receivedAt, serverRecv)
                    }
                    publishDiagnostics()
                }
                val roomJson = event["room"] ?: return
                val room = runCatching { json.decodeFromJsonElement(JamRoomSnapshot.serializer(), roomJson) }.getOrNull() ?: return
                if (applyAuthoritativeSnapshot(room, allowSeqReset = msgType == "ROOM_SNAPSHOT")) {
                    val trackChanged = room.currentTrack?.id != lastLoadedJamTrackId ||
                        room.currentIndex != lastLoadedJamItemIndex
                    if (msgType == "ROOM_SNAPSHOT") {
                        syncPlayerQueueSnapshot(room, forceSync = false)
                        reconcilePlayback(room)
                    } else if (!manualSyncInFlight) {
                        // SYNC_RESPONSE: never disturb loaded ExoPlayer unless active track actually changed.
                        if (trackChanged) {
                            syncPlayerQueueSnapshot(room, forceSync = false)
                            reconcilePlayback(room)
                        } else if (!epochSynced) {
                            reconcilePlayback(room)
                        }
                    }
                }
            }
            "HOST_PUBLISH_ANCHOR_REQUEST" -> {
                val current = _uiState.value.room ?: return
                val track = current.currentTrack ?: return
                val pvm = playerViewModel ?: return
                if (!isHost(_uiState.value) || !current.playback.isPlaying || _uiState.value.isLocallyPaused) return
                emitHostSyncBeacon(current, track.id, pvm.livePlaybackPositionMs())
            }
            "ROOM_CLOSED" -> {
                handleClosedRoom(app.getString(R.string.jam_room_closed))
            }
            "ERROR" -> {
                val code = event["code"]?.jsonPrimitive?.contentOrNull
                val rawMessage = event["message"]?.jsonPrimitive?.contentOrNull
                if (requestId != null && requestId == pendingHostCommandId) {
                    pendingHostCommandId = null
                    pendingHostCommandUntilMs = 0L
                }
                if (code == "stale_queue_version" && requestId != null) {
                    val retry = pendingAddRequests.remove(requestId)
                    if (retry != null && retry.retriesRemaining > 0) {
                        managerScope.launch {
                            refreshRoom(session)
                            val updatedRoom = _uiState.value.room ?: return@launch
                            val retryReq = newRequestId()
                            val prevIds = updatedRoom.queue.mapTo(HashSet()) { it.itemId }
                            if (retry.selectTargetTrackId != null) {
                                pendingSelectTarget = PendingSelectTarget(
                                    requestId = retryReq,
                                    targetTrackId = retry.selectTargetTrackId,
                                    previousItemIds = prevIds,
                                )
                            }
                            pendingAddRequests[retryReq] = retry.copy(
                                previousItemIds = prevIds,
                                retriesRemaining = retry.retriesRemaining - 1,
                            )
                            repository.sendTracks(
                                tracks = retry.tracks,
                                expectedQueueVersion = updatedRoom.queueVersion,
                                requestId = retryReq,
                                insertNext = retry.insertNext,
                            )
                        }
                        return
                    }
                }
                if (requestId != null) pendingAddRequests.remove(requestId)
                if (shouldRefreshOnJamError(code)) {
                    managerScope.launch { refreshRoom(session) }
                }
                val friendly = friendlyJamError(code, rawMessage)
                _uiState.update { it.copy(error = friendly) }
                playerViewModel?.sendToast(friendly)
            }
            "PLAYBACK_UPDATED" -> {
                val current = _uiState.value.room ?: return
                val playbackJson = event["playback"] ?: return
                val playback = runCatching { json.decodeFromJsonElement(JamPlayback.serializer(), playbackJson) }.getOrNull() ?: return
                val stateVersion = event["stateVersion"]?.jsonPrimitive?.longOrNull ?: current.stateVersion
                val playbackVersion = event["playbackStateVersion"]?.jsonPrimitive?.longOrNull
                    ?: playback.playbackStateVersion.takeIf { it > 0L }
                    ?: stateVersion
                val currentIndex = event["currentIndex"]?.jsonPrimitive?.intOrNull ?: current.currentIndex
                val currentTrack = if (event.containsKey("currentTrack")) {
                    event["currentTrack"]?.let { runCatching { json.decodeFromJsonElement(JamTrack.serializer(), it) }.getOrNull() }
                } else {
                    current.currentTrack
                }
                val serverTimeMs = event["serverTimeMs"]?.jsonPrimitive?.longOrNull ?: current.serverTimeMs
                if (isStalePlaybackEvent(msgSeq, playbackVersion, current.playback.playbackStateVersion.takeIf { it > 0L } ?: current.stateVersion)) return
                if (requestId != null && requestId == pendingHostCommandId) {
                    pendingHostCommandId = null
                    pendingHostCommandUntilMs = 0L
                }
                recordProgress(msgSeq, stateVersion = stateVersion, playbackStateVersion = playbackVersion)
                clockEstimator.seedFromSnapshot(serverTimeMs, receivedAt)
                val updated = current.copy(
                    playback = playback,
                    currentIndex = currentIndex,
                    currentTrack = currentTrack,
                    stateVersion = stateVersion,
                    playbackStateVersion = playbackVersion,
                    seq = msgSeq ?: current.seq,
                    serverTimeMs = serverTimeMs,
                )
                resetEpochState(currentEpochKey(updated))
                if (!isHost(_uiState.value) && updated.playback.isPlaying) {
                    anchorWaitUntilMs = clockNowMs() + START_HOST_ANCHOR_WAIT_MS
                }
                _uiState.update { it.copy(room = updated, error = null) }
                val explicitSeekPos = if (requestId != null && requestId == pendingForceSeekCommandId) {
                    pendingForceSeekCommandId = null
                    playback.basePositionMs
                } else if (!isHost(_uiState.value) && !_uiState.value.isLocallyPaused && !updated.playback.isPlaying) {
                    val localNow = playerViewModel?.livePlaybackPositionMs() ?: 0L
                    if (abs(localNow - playback.basePositionMs) > PAUSED_SEEK_TOLERANCE_MS) playback.basePositionMs else null
                } else {
                    null
                }
                syncPlayerQueueSnapshot(updated, forceSync = false, forceSeekPositionMs = explicitSeekPos)
                reconcilePlayback(updated)
            }
            "PLAYBACK_GO" -> {
                val current = _uiState.value.room ?: return
                if (isSeqBehind(msgSeq)) return
                val updated = applyPlaybackGoEvent(current, event) ?: return
                recordProgress(msgSeq)
                clockEstimator.seedFromSnapshot(updated.serverTimeMs, receivedAt)
                barrierWatchJob?.cancel()
                val nextPlayback = updated.playback
                val playbackVersion = nextPlayback.playbackStateVersion.takeIf { it > 0L } ?: updated.stateVersion
                _uiState.update { it.copy(room = updated, error = null) }
                val remMs = JamSyncEngine.scheduledStartRemainingMs(
                    nextPlayback,
                    clockEstimator.estimatedServerNowMs(clockNowMs()),
                )
                DiagnosticLog.record(
                    "jam-sync",
                    "barrier-go role=${if (isHost(_uiState.value)) "host" else "guest"} lead=${remMs}ms pbVer=$playbackVersion",
                )
                if (remMs > 5L && !_uiState.value.isLocallyPaused) {
                    scheduleScheduledStartWakeup(updated)
                } else {
                    reconcilePlayback(updated)
                }
            }
            "PLAYBACK_ANCHOR_SYNC" -> {
                val current = _uiState.value.room ?: return
                if (isHost(_uiState.value)) return
                if (msgSeq != null && current.seq > 0L && msgSeq < current.seq) return
                val trackId = event["trackId"]?.jsonPrimitive?.contentOrNull ?: return
                if (current.currentTrack?.id != trackId) return
                val playbackVersion = event["playbackStateVersion"]?.jsonPrimitive?.longOrNull ?: return
                val currentPlaybackVersion = current.playback.playbackStateVersion.takeIf { it > 0L } ?: current.stateVersion
                if (playbackVersion != currentPlaybackVersion) return
                val basePositionMs = event["basePositionMs"]?.jsonPrimitive?.longOrNull ?: return
                val anchorServerTimeMs = event["anchorServerTimeMs"]?.jsonPrimitive?.longOrNull ?: return
                val playbackRate = event["playbackRate"]?.jsonPrimitive?.doubleOrNull ?: current.playback.playbackRate
                val serverTimeMs = event["serverTimeMs"]?.jsonPrimitive?.longOrNull ?: current.serverTimeMs
                recordProgress(msgSeq)
                clockEstimator.seedFromSnapshot(serverTimeMs, receivedAt)
                anchorSignalSeq++
                val estServerNow = clockEstimator.estimatedServerNowMs(receivedAt)
                val oldAuthPos = JamSyncEngine.authoritativePositionMs(current.playback, estServerNow, 0L)
                val nextPlayback = current.playback.copy(
                    basePositionMs = basePositionMs,
                    anchorServerTimeMs = anchorServerTimeMs,
                    playbackRate = playbackRate,
                    scheduledStartAtMs = 0L,
                )
                val newAuthPos = JamSyncEngine.authoritativePositionMs(nextPlayback, estServerNow, 0L)
                val anchorShiftMs = abs(newAuthPos - oldAuthPos)
                val updated = current.copy(
                    playback = nextPlayback,
                    seq = msgSeq ?: current.seq,
                    serverTimeMs = serverTimeMs,
                )
                DiagnosticLog.record(
                    "jam-sync",
                    "anchor-rx base=$basePositionMs anchor=$anchorServerTimeMs shift=$anchorShiftMs svr=$serverTimeMs myOff=${clockEstimator.offsetMs} manual=$manualSyncInFlight",
                )
                _uiState.update { it.copy(room = updated) }
                val isFirstEpochAnchor = !hostAnchorReceivedForEpoch
                hostAnchorReceivedForEpoch = true
                if (isFirstEpochAnchor || anchorShiftMs >= 140L) {
                    driftSamples.clear()
                }
                if (isFirstEpochAnchor) {
                    epochStartedMonoMs = clockNowMs()
                }
                if (!manualSyncInFlight && manualSyncJob?.isActive != true) {
                    val userAdjustedTarget = (newAuthPos + _uiState.value.audioOutputOffsetMs).coerceAtLeast(0L)
                    val liveDrift = abs(userAdjustedTarget - (playerViewModel?.livePlaybackPositionMs() ?: userAdjustedTarget))
                    if (!epochSynced) {
                        reconcilePlayback(updated)
                    } else if (liveDrift >= JamSyncConfig.LOW_LATENCY.deadbandEnterMs) {
                        reconcilePlayback(updated)
                    }
                }
            }
            "TRACK_CHANGED" -> {
                val current = _uiState.value.room ?: return
                val playbackJson = event["playback"] ?: return
                val playback = runCatching { json.decodeFromJsonElement(JamPlayback.serializer(), playbackJson) }.getOrNull() ?: return
                val stateVersion = event["stateVersion"]?.jsonPrimitive?.longOrNull ?: current.stateVersion
                val playbackVersion = event["playbackStateVersion"]?.jsonPrimitive?.longOrNull
                    ?: playback.playbackStateVersion.takeIf { it > 0L }
                    ?: stateVersion
                val currentIndex = event["currentIndex"]?.jsonPrimitive?.intOrNull ?: current.currentIndex
                val currentTrack = event["currentTrack"]?.let {
                    runCatching { json.decodeFromJsonElement(JamTrack.serializer(), it) }.getOrNull()
                }
                val serverTimeMs = event["serverTimeMs"]?.jsonPrimitive?.longOrNull ?: current.serverTimeMs
                if (isStalePlaybackEvent(msgSeq, playbackVersion, current.playback.playbackStateVersion.takeIf { it > 0L } ?: current.stateVersion)) return
                if (requestId != null && requestId == pendingHostCommandId) {
                    pendingHostCommandId = null
                    pendingHostCommandUntilMs = 0L
                }
                recordProgress(msgSeq, stateVersion = stateVersion, playbackStateVersion = playbackVersion)
                lastSentBufferTrackId = null
                lastSentUnavailableTrackId = null
                clockEstimator.seedFromSnapshot(serverTimeMs, receivedAt)
                val updated = current.copy(
                    currentIndex = currentIndex,
                    currentTrack = currentTrack,
                    playback = playback,
                    stateVersion = stateVersion,
                    playbackStateVersion = playbackVersion,
                    seq = msgSeq ?: current.seq,
                    serverTimeMs = serverTimeMs,
                )
                resetEpochState(currentEpochKey(updated))
                if (!isHost(_uiState.value) && updated.playback.isPlaying) {
                    anchorWaitUntilMs = clockNowMs() + START_HOST_ANCHOR_WAIT_MS
                }
                _uiState.update { it.copy(room = updated, unavailableTrackId = null, error = null) }
                val dupTrackResetPos = if (currentTrack?.id != null &&
                    currentTrack.id == current.currentTrack?.id &&
                    currentIndex != current.currentIndex
                ) {
                    playback.basePositionMs
                } else {
                    null
                }
                syncPlayerQueueSnapshot(updated, forceSync = true, forceSeekPositionMs = dupTrackResetPos)
                reconcilePlayback(updated)
            }
            "QUEUE_UPDATED" -> {
                if (requestId != null) pendingAddRequests.remove(requestId)
                val current = _uiState.value.room ?: return
                val queueJson = event["queue"]?.jsonArray ?: return
                val queue = runCatching {
                    json.decodeFromJsonElement(ListSerializer(JamQueueItem.serializer()), queueJson)
                }.getOrNull() ?: return
                val queueVersion = event["queueVersion"]?.jsonPrimitive?.longOrNull ?: current.queueVersion
                val stateVersion = event["stateVersion"]?.jsonPrimitive?.longOrNull ?: current.stateVersion
                val currentIndex = event["currentIndex"]?.jsonPrimitive?.intOrNull ?: current.currentIndex
                val currentTrack = event["currentTrack"]?.let {
                    runCatching { json.decodeFromJsonElement(JamTrack.serializer(), it) }.getOrNull()
                } ?: queue.getOrNull(currentIndex)?.track
                val serverTimeMs = event["serverTimeMs"]?.jsonPrimitive?.longOrNull ?: current.serverTimeMs
                if (queueVersion < lastAppliedQueueVersion || isSeqBehind(msgSeq)) return
                recordProgress(msgSeq, stateVersion = stateVersion, queueVersion = queueVersion)
                val updated = current.copy(
                    queue = queue,
                    currentIndex = currentIndex,
                    currentTrack = currentTrack,
                    queueVersion = queueVersion,
                    stateVersion = stateVersion,
                    seq = msgSeq ?: current.seq,
                    serverTimeMs = serverTimeMs,
                )
                val sameActiveItem = currentTrack?.id == current.currentTrack?.id &&
                    queue.getOrNull(currentIndex)?.itemId == current.queue.getOrNull(current.currentIndex)?.itemId
                val trackOrIndexChanged = !sameActiveItem &&
                    (currentTrack?.id != current.currentTrack?.id || currentIndex != current.currentIndex)
                if (sameActiveItem) {
                    lastLoadedJamItemIndex = currentIndex
                }
                _uiState.update { it.copy(room = updated, error = null) }
                syncPlayerQueueSnapshot(updated, forceSync = false)
                if (trackOrIndexChanged || !epochSynced) {
                    reconcilePlayback(updated)
                }

                val pendingTarget = pendingSelectTarget?.takeIf { requestId != null && requestId == it.requestId }
                if (pendingTarget != null) {
                    pendingSelectTarget = null
                    val targetIdx = resolveAddedTrackSelectionIndex(
                        queue = queue,
                        targetTrackId = pendingTarget.targetTrackId,
                        previousItemIds = pendingTarget.previousItemIds,
                    )
                    if (canControlRoomPlayback(_uiState.value) && targetIdx in queue.indices && targetIdx != updated.currentIndex) {
                        selectRoomTrack(targetIdx)
                    } else if (canControlRoomPlayback(_uiState.value) && targetIdx == updated.currentIndex) {
                        setRoomPlaying(true)
                    }
                }

                if (pendingFollowUpBatches.isNotEmpty() && _uiState.value.isConnected) {
                    val nextBatch = pendingFollowUpBatches.removeFirst()
                    val nextReqId = newRequestId()
                    pendingAddRequests[nextReqId] = PendingAddRetry(
                        tracks = nextBatch.tracks,
                        insertNext = nextBatch.insertNext,
                        selectTargetTrackId = null,
                    )
                    runCatching {
                        repository.sendTracks(
                            tracks = nextBatch.tracks,
                            expectedQueueVersion = updated.queueVersion,
                            requestId = nextReqId,
                            insertNext = nextBatch.insertNext,
                        )
                    }.onFailure {
                        pendingAddRequests.remove(nextReqId)
                    }
                }
            }
            "QUEUE_CLEARED" -> {
                val current = _uiState.value.room ?: return
                val queueVersion = event["queueVersion"]?.jsonPrimitive?.longOrNull ?: current.queueVersion
                val stateVersion = event["stateVersion"]?.jsonPrimitive?.longOrNull ?: current.stateVersion
                val serverTimeMs = event["serverTimeMs"]?.jsonPrimitive?.longOrNull ?: current.serverTimeMs
                if (queueVersion < lastAppliedQueueVersion || isSeqBehind(msgSeq)) return
                recordProgress(msgSeq, stateVersion = stateVersion, queueVersion = queueVersion)
                val updated = current.copy(
                    queue = emptyList(),
                    currentIndex = -1,
                    currentTrack = null,
                    playback = current.playback.copy(isPlaying = false, basePositionMs = 0L, skipVotes = emptyList()),
                    queueVersion = queueVersion,
                    stateVersion = stateVersion,
                    seq = msgSeq ?: current.seq,
                    serverTimeMs = serverTimeMs,
                )
                resetEpochState("")
                _uiState.update { it.copy(room = updated, error = null) }
                syncPlayerQueueSnapshot(updated, forceSync = true)
                reconcilePlayback(updated)
            }
            "PERMISSIONS_UPDATED" -> {
                val current = _uiState.value.room ?: return
                val permJson = event["permissions"] ?: return
                val permissions = runCatching { json.decodeFromJsonElement(JamPermissions.serializer(), permJson) }.getOrNull() ?: return
                val stateVersion = event["stateVersion"]?.jsonPrimitive?.longOrNull ?: current.stateVersion
                if (isStaleEvent(msgSeq, stateVersion, current.stateVersion)) return
                recordProgress(msgSeq, stateVersion = stateVersion)
                val updated = current.copy(permissions = permissions, stateVersion = stateVersion, seq = msgSeq ?: current.seq)
                _uiState.update { it.copy(room = updated) }
            }
            "PARTICIPANT_JOINED", "PARTICIPANT_RECONNECTED", "PARTICIPANT_LEFT", "PARTICIPANT_STATUS_UPDATED", "PARTICIPANT_ROLE_UPDATED" -> {
                val current = _uiState.value.room ?: return
                val participantsJson = event["participants"]?.jsonArray ?: return
                val participants = runCatching {
                    json.decodeFromJsonElement(ListSerializer(JamParticipant.serializer()), participantsJson)
                }.getOrNull() ?: return
                val stateVersion = event["stateVersion"]?.jsonPrimitive?.longOrNull ?: current.stateVersion
                if (isStaleEvent(msgSeq, stateVersion, current.stateVersion)) return
                recordProgress(msgSeq, stateVersion = stateVersion)
                val updatedLifecycle = if (msgType == "PARTICIPANT_LEFT") {
                    current.lifecycle.copy(
                        hostGraceDeadlineMs = event["hostGraceDeadlineMs"]?.jsonPrimitive?.longOrNull,
                        cleanupDeadlineMs = event["cleanupDeadlineMs"]?.jsonPrimitive?.longOrNull,
                    )
                } else {
                    current.lifecycle
                }
                val updated = current.copy(
                    participants = participants,
                    stateVersion = stateVersion,
                    seq = msgSeq ?: current.seq,
                    lifecycle = updatedLifecycle,
                )
                val currentSession = _uiState.value.session
                val sessionRole = currentSession?.let { activeSession ->
                    if (activeSession.participantId == updated.hostId) "host"
                    else participants.firstOrNull { it.participantId == activeSession.participantId }?.role
                        ?: activeSession.role
                }
                val updatedSession = if (currentSession != null && sessionRole != null && currentSession.role != sessionRole) {
                    sessionStore.updateRole(sessionRole)
                    currentSession.copy(role = sessionRole)
                } else currentSession
                localClient?.updateAdvertisedMemberCount(participants.count { it.connected })
                _uiState.update { it.copy(session = updatedSession, room = updated) }
            }
            "HOST_CHANGED" -> {
                val current = _uiState.value.room ?: return
                val newHostId = event["hostId"]?.jsonPrimitive?.contentOrNull ?: return
                val participantsJson = event["participants"]?.jsonArray
                val participants = participantsJson?.let {
                    runCatching { json.decodeFromJsonElement(ListSerializer(JamParticipant.serializer()), it) }.getOrNull()
                } ?: current.participants
                val stateVersion = event["stateVersion"]?.jsonPrimitive?.longOrNull ?: current.stateVersion
                if (isStaleEvent(msgSeq, stateVersion, current.stateVersion)) return
                recordProgress(msgSeq, stateVersion = stateVersion)
                val currentSession = _uiState.value.session
                val newRole = when {
                    currentSession == null -> "participant"
                    currentSession.participantId == newHostId -> "host"
                    else -> participants.firstOrNull { it.participantId == currentSession.participantId }?.role ?: "participant"
                }
                sessionStore.updateRole(newRole)
                val updatedSession = currentSession?.copy(role = newRole)
                val updatedRoom = current.copy(
                    hostId = newHostId,
                    participants = participants,
                    stateVersion = stateVersion,
                    seq = msgSeq ?: current.seq,
                    lifecycle = current.lifecycle.copy(hostGraceDeadlineMs = null),
                )
                JamPlaybackHooks.setPauseParticipantAtEnd(updatedSession?.participantId != newHostId)
                resetEpochState(currentEpochKey(updatedRoom))
                _uiState.update { it.copy(session = updatedSession, room = updatedRoom) }
                reconcilePlayback(updatedRoom)
            }
        }
        if (msgType !in UNICAST_EVENTS && msgSeq != null && lastAppliedSeq > 0L && msgSeq > lastAppliedSeq + 1L) {
            managerScope.launch { refreshRoom(session) }
        }
    }

    private fun isSeqBehind(incomingSeq: Long?): Boolean =
        incomingSeq != null && lastAppliedSeq > 0L && incomingSeq < lastAppliedSeq

    private fun isStaleEvent(incomingSeq: Long?, incomingStateVersion: Long, currentStateVersion: Long): Boolean {
        if (isSeqBehind(incomingSeq)) return true
        return incomingStateVersion < currentStateVersion
    }

    private fun isStalePlaybackEvent(incomingSeq: Long?, incomingPlaybackVersion: Long, currentPlaybackVersion: Long): Boolean {
        if (isSeqBehind(incomingSeq)) return true
        return incomingPlaybackVersion < currentPlaybackVersion
    }

    private fun recordProgress(
        incomingSeq: Long?,
        stateVersion: Long? = null,
        queueVersion: Long? = null,
        playbackStateVersion: Long? = null,
    ) {
        if (incomingSeq != null && incomingSeq > lastAppliedSeq) lastAppliedSeq = incomingSeq
        if (stateVersion != null && stateVersion > lastAppliedStateVersion) lastAppliedStateVersion = stateVersion
        if (playbackStateVersion != null && playbackStateVersion > lastAppliedPlaybackVersion) {
            lastAppliedPlaybackVersion = playbackStateVersion
        }
        if (queueVersion != null && queueVersion > lastAppliedQueueVersion) lastAppliedQueueVersion = queueVersion
    }

    private fun applyAuthoritativeSnapshot(room: JamRoomSnapshot, allowSeqReset: Boolean = false): Boolean {
        if (!allowSeqReset && room.seq > 0L && lastAppliedSeq > 0L && room.seq < lastAppliedSeq) {
            return false
        }
        val incomingPlaybackVersion = room.playbackStateVersion.takeIf { it > 0L }
            ?: room.playback.playbackStateVersion.takeIf { it > 0L }
            ?: room.stateVersion
        if (!allowSeqReset && (room.stateVersion < lastAppliedStateVersion || room.queueVersion < lastAppliedQueueVersion || incomingPlaybackVersion < lastAppliedPlaybackVersion)) {
            return false
        }
        clockEstimator.seedFromSnapshot(room.serverTimeMs, clockNowMs())
        lastAppliedSeq = room.seq.coerceAtLeast(lastAppliedSeq.takeIf { !allowSeqReset } ?: 0L)
        lastAppliedStateVersion = room.stateVersion.coerceAtLeast(lastAppliedStateVersion.takeIf { !allowSeqReset } ?: 0L)
        lastAppliedPlaybackVersion = incomingPlaybackVersion.coerceAtLeast(lastAppliedPlaybackVersion.takeIf { !allowSeqReset } ?: 0L)
        lastAppliedQueueVersion = room.queueVersion.coerceAtLeast(lastAppliedQueueVersion.takeIf { !allowSeqReset } ?: 0L)

        val currentSession = _uiState.value.session
        val updatedRole = if (currentSession?.participantId == room.hostId) "host" else "participant"
        if (currentSession != null) {
            sessionStore.updateRole(updatedRole)
            JamPlaybackHooks.setPauseParticipantAtEnd(currentSession.participantId != room.hostId)
        }
        _uiState.update {
            it.copy(
                session = currentSession?.copy(role = updatedRole),
                room = room,
                isClosed = room.lifecycle.status == "closed",
                clockOffsetMs = clockEstimator.offsetMs,
                error = null,
            )
        }
        return true
    }

    private fun handleClosedRoom(message: String) {
        if (_uiState.value.isClosed && _uiState.value.session == null) return
        cancelSessionJobs()
        repository.disconnect()
        localClient?.stopLocalHosting()
        sessionStore.clearSession()
        pendingAddRequests.clear()
        pendingFollowUpBatches.clear()
        pendingSelectTarget = null
        JamPlaybackHooks.setPauseParticipantAtEnd(false)
        val restore = preJamPlaybackSnapshot
        preJamPlaybackSnapshot = null
        playerViewModel?.exitJamPlayback(restore?.first.orEmpty(), restore?.second ?: 0, restore?.third ?: 0L)
        resetLocalSyncTrackers()
        lastAppliedSeq = 0L
        lastAppliedStateVersion = 0L
        lastAppliedQueueVersion = 0L

        _uiState.update {
            JamUiState(
                isConfigured = repository.isConfigured,
                isLocalMode = localClient != null,
                canTransferHost = localClient == null,
                connectionState = JamConnectionState.CLOSED,
                syncStatus = JamSyncStatus.IDLE,
                isClosed = true,
                closedNotice = message,
                displayName = it.displayName,
                discoveredRooms = it.discoveredRooms,
                isDiscoveryScanning = it.isDiscoveryScanning,
                error = null,
            )
        }
    }

    fun dismissClosedNotice() {
        _uiState.update { it.copy(isClosed = false, closedNotice = null) }
    }

    private suspend fun refreshRoom(session: JamAuthSession) {
        runCatching { repository.fetchRoom(session.roomCode, session.participantToken) }
            .onSuccess { room ->
                if (room.lifecycle.status == "closed") {
                    handleClosedRoom(app.getString(R.string.jam_room_closed))
                    return@onSuccess
                }
                if (applyAuthoritativeSnapshot(room, allowSeqReset = false)) {
                    syncPlayerQueueSnapshot(room, forceSync = false)
                    reconcilePlayback(room)
                }
            }
            .onFailure { error ->
                val serviceErr = error as? JamServiceException
                if (serviceErr?.status in setOf(401, 403, 404, 410) ||
                    serviceErr?.code in setOf("room_closed", "room_not_found", "forbidden", "unauthorized", "token_expired")
                ) {
                    handleClosedRoom(app.getString(R.string.jam_room_closed))
                } else {
                    _uiState.update { it.copy(error = friendlyJamError(serviceErr?.code, error.message)) }
                }
            }
    }

    fun reconnect() {
        val session = _uiState.value.session ?: return
        if (!_uiState.value.isConfigured) return
        intentionallyLeaving = false
        reconnectCount++
        if (disconnectedStartedMonoMs == 0L) disconnectedStartedMonoMs = clockNowMs()
        reconnectJob?.cancel()
        _uiState.update {
            it.copy(
                isLoading = true,
                connectionState = JamConnectionState.RECONNECTING,
                error = null,
            )
        }
        managerScope.launch {
            runCatching { repository.issueWebSocketTicket(session.roomCode, session.participantToken) }
                .onSuccess { ticket ->
                    val refreshedSession = session.copy(
                        wsTicket = ticket.wsTicket,
                        wsTicketExpiresAtMs = ticket.expiresAtMs,
                    )
                    _uiState.update { it.copy(session = refreshedSession) }
                    runCatching { repository.fetchRoom(refreshedSession.roomCode, refreshedSession.participantToken) }
                        .onSuccess { room -> applyAuthoritativeSnapshot(room, allowSeqReset = true) }
                    startSocket(refreshedSession)
                }
                .onFailure { error ->
                    val serviceErr = error as? JamServiceException
                    if (serviceErr?.status in setOf(401, 403, 404, 410) ||
                        serviceErr?.code in setOf("room_closed", "room_not_found", "forbidden", "unauthorized", "token_expired") ||
                        error.message?.contains("closed", ignoreCase = true) == true
                    ) {
                        handleClosedRoom(app.getString(R.string.jam_room_closed))
                    } else {
                        _uiState.update {
                            it.copy(
                                isLoading = false,
                                connectionState = JamConnectionState.RECONNECTING,
                                error = friendlyJamError(serviceErr?.code, error.message),
                            )
                        }
                        scheduleAutoReconnect(session)
                    }
                }
        }
    }

    fun requestSyncNow(forceHardResync: Boolean = false) {
        if (!_uiState.value.isConnected) {
            if (forceHardResync) reconnect()
            return
        }
        if (!forceHardResync) {
            sendPingNow()
            repository.send("SYNC_REQUEST", mapOf("clientTimeMs" to clockNowMs(), "requestId" to newRequestId()))
            return
        }
        val currentRoom = _uiState.value.room
        val pvm = playerViewModel ?: return
        if (_uiState.value.isLocallyPaused) {
            resumeFromLocalPause(fromAudioFocus = false)
            return
        }
        if (isHost(_uiState.value) && currentRoom != null) {
            managerScope.launch {
                sendPingNow()
                delay(60L)
                if (_uiState.value.isConnected) sendPingNow()
                val track = _uiState.value.room?.currentTrack
                val latestRoom = _uiState.value.room
                if (latestRoom != null && track != null && latestRoom.playback.isPlaying) {
                    emitHostSyncBeacon(latestRoom, track.id, pvm.livePlaybackPositionMs())
                }
                pvm.sendToast(app.getString(R.string.jam_status_synced))
            }
            return
        }

        alignJob?.cancel()
        alignJob = null
        manualSyncJob?.cancel()
        epochSynced = false
        manualSyncInFlight = true
        val syncReqEpoch = currentRoom?.let(::currentEpochKey) ?: epochKey
        _uiState.update { it.copy(syncStatus = JamSyncStatus.SEEKING, error = null) }
        val beforeAnchorSeq = anchorSignalSeq
        manualSyncJob = managerScope.launch {
            try {
                // Keep a proven low-RTT clock baseline intact; only reset if missing, stale, or high-RTT.
                if (!clockEstimator.hasHealthyClockBaseline(nowMs = clockNowMs())) {
                    clockEstimator.prepareFreshSyncCalibration()
                }
                sendPingNow()
                delay(25L)
                if (_uiState.value.isConnected) sendPingNow()
                delay(25L)
                if (_uiState.value.isConnected) sendPingNow()
                val pingWaitDeadline = clockNowMs() + 280L
                while (isActive && clockEstimator.validSampleCount < 2 && clockNowMs() < pingWaitDeadline) {
                    delay(20L)
                }
                if (!_uiState.value.isConnected) return@launch

                repository.send(
                    "SYNC_REQUEST",
                    mapOf(
                        "clientTimeMs" to clockNowMs(),
                        "askHost" to true,
                        "requestId" to newRequestId(),
                    ),
                )
                val waitDeadline = clockNowMs() + MANUAL_SYNC_HOST_WAIT_MS
                while (isActive && clockNowMs() < waitDeadline && anchorSignalSeq == beforeAnchorSeq) {
                    delay(30L)
                }
                driftSamples.clear()
                val latestRoom = _uiState.value.room ?: return@launch
                val activeEpoch = currentEpochKey(latestRoom).takeIf { syncReqEpoch.isNotEmpty() }
                executeCleanAlign(pvm = pvm, expectedEpoch = activeEpoch, isManual = true)
            } finally {
                manualSyncInFlight = false
            }
        }
    }

    fun buildDiagnosticsReport(): String {
        val st = _uiState.value
        val d = st.diagnostics
        val room = st.room
        return buildString {
            appendLine("LYRA Jam Sync Diagnostics")
            appendLine("Room: ${room?.roomCode ?: "none"} | Role: ${if (isHost(st)) "host" else "participant"} | Conn: ${st.connectionState}")
            appendLine("Track: ${room?.currentTrack?.title ?: "none"} (idx=${room?.currentIndex ?: -1}, playing=${room?.playback?.isPlaying == true})")
            appendLine("RTT median=${d.estimatedRttMs}ms, min=${d.minRttMs}ms, jitter=${d.jitterMs}ms, offset=${d.clockOffsetMs}ms (samples=${d.validCalibrationSamples})")
            appendLine("Drift current=${d.currentDriftMs}ms, max=${d.maxObservedDriftMs}ms, mode=${d.correctionMode}, status=${st.syncStatus}")
            appendLine("ScheduledWait=${d.scheduledStartLeadRemainingMs}ms, SpeedAdjusts=${d.speedCorrectionCount}, HardSeeks=${d.hardSeekCount}")
            appendLine("BufferingTotal=${d.totalBufferingMs}ms, TrackResolve=${d.lastTrackResolutionMs}ms, Reconnects=${d.reconnectCount}, Recovery=${d.lastRecoveryTimeMs}ms")
        }.trim()
    }

    fun addSongs(songs: List<Song>) {
        addSongsInternal(songs, insertNext = false, selectFirstAdded = false, showToastFeedback = true)
    }

    fun handleAddSongsFromApp(songs: List<Song>, insertNext: Boolean = false) {
        addSongsInternal(songs, insertNext = insertNext, selectFirstAdded = false, showToastFeedback = true)
    }

    fun handleBrowsePlayRequested(songs: List<Song>, startIndex: Int = 0): Boolean {
        if (!isJamActive) return false
        val st = _uiState.value
        val room = st.room ?: return false
        if (songs.isEmpty()) return true
        val safeStart = startIndex.coerceIn(songs.indices)
        val picked = songs[safeStart]

        if (!canControlRoomPlayback(st)) {
            if (!room.permissions.allowParticipantQueue) {
                playerViewModel?.sendToast(app.getString(R.string.jam_queue_locked))
                return true
            }
            addSongsInternal(listOf(picked), insertNext = false, selectFirstAdded = false, showToastFeedback = true)
            return true
        }

        // Host playing from Browse/Listen/Search/Library: if the exact picked song is already in the
        // shared Jam queue, jump right to it cleanly instead of guessing or replacing unrelated items.
        val existingIdx = room.queue.indexOfFirst {
            it.track.id == picked.id ||
                (JamTrackResolver.normalize(it.track.title) == JamTrackResolver.normalize(picked.title) &&
                    JamTrackResolver.normalize(it.track.artist) == JamTrackResolver.normalize(picked.displayArtist))
        }
        if (existingIdx >= 0) {
            if (existingIdx == room.currentIndex) {
                seekRoom(0L)
                setRoomPlaying(true)
            } else {
                selectRoomTrack(existingIdx)
            }
            playerViewModel?.sendToast(app.getString(R.string.jam_now_playing_browse_toast, picked.title))
            return true
        }

        val ordered = (listOf(picked) + songs.filterNot { it.id == picked.id }).take(15)
        addSongsInternal(ordered, insertNext = true, selectFirstAdded = true, showToastFeedback = false)
        return true
    }

    private fun addSongsInternal(
        songs: List<Song>,
        insertNext: Boolean,
        selectFirstAdded: Boolean,
        showToastFeedback: Boolean,
    ) {
        val st = _uiState.value
        val room = st.room ?: return
        val host = canControlRoomPlayback(st)
        if (!host && !room.permissions.allowParticipantQueue) {
            val msg = app.getString(R.string.jam_queue_locked)
            _uiState.update { it.copy(error = msg) }
            if (showToastFeedback) playerViewModel?.sendToast(msg)
            return
        }
        if (!st.isConnected) {
            val msg = app.getString(R.string.jam_disconnected)
            _uiState.update { it.copy(error = msg) }
            if (showToastFeedback) playerViewModel?.sendToast(msg)
            return
        }

        val pvm = playerViewModel
        val currentSongId = pvm?.stablePlayerState?.value?.currentSong?.id
        val currentTotalDuration = pvm?.stablePlayerState?.value?.totalDuration ?: 0L

        val validTracks = ArrayList<JamTrack>(songs.size)
        var invalidCount = 0
        var firstPickedValidId: String? = null
        for ((idx, song) in songs.withIndex()) {
            val resolvedFallback = pvm?.resolvedDurationMs(song.id)?.takeIf { it > 0L }
                ?: currentTotalDuration.takeIf { song.id == currentSongId && it > 0L }
                ?: 0L
            when (val built = JamDurationNormalizer.buildJamTrack(song, fallbackDurationMs = resolvedFallback)) {
                is JamTrackBuildResult.Valid -> {
                    if (idx == 0) firstPickedValidId = built.track.id
                    validTracks.add(built.track)
                }
                is JamTrackBuildResult.Invalid -> {
                    invalidCount++
                    if (idx == 0 && selectFirstAdded) {
                        // Never silently substitute song #2 when the user's clicked song fails validation.
                        val msg = app.getString(R.string.jam_error_invalid_track)
                        _uiState.update { it.copy(error = msg) }
                        playerViewModel?.sendToast(msg)
                        return
                    }
                }
            }
        }
        val deduplicated = validTracks.distinctBy { it.id }.take(50)
        if (deduplicated.isEmpty()) {
            if (invalidCount > 0) {
                val msg = app.getString(R.string.jam_error_invalid_track)
                _uiState.update { it.copy(error = msg) }
                if (showToastFeedback) playerViewModel?.sendToast(msg)
            }
            return
        }

        val batches = JamRepository.partitionTracksForWsBudget(deduplicated)
        val firstBatch = batches.firstOrNull() ?: return
        pendingFollowUpBatches.clear()
        batches.drop(1).forEach { followUp ->
            pendingFollowUpBatches.addLast(PendingFollowUpBatch(tracks = followUp, insertNext = false))
        }

        val reqId = newRequestId()
        val selectTargetId = if (selectFirstAdded) (firstPickedValidId ?: firstBatch.first().id) else null
        val prevItemIds = room.queue.mapTo(HashSet()) { it.itemId }
        if (selectTargetId != null) {
            pendingSelectTarget = PendingSelectTarget(
                requestId = reqId,
                targetTrackId = selectTargetId,
                previousItemIds = prevItemIds,
            )
        }
        pendingAddRequests[reqId] = PendingAddRetry(
            tracks = firstBatch,
            insertNext = insertNext,
            selectTargetTrackId = selectTargetId,
            previousItemIds = prevItemIds,
        )
        val sent = runCatching {
            repository.sendTracks(
                tracks = firstBatch,
                expectedQueueVersion = room.queueVersion,
                requestId = reqId,
                insertNext = insertNext,
            )
        }.getOrElse { err ->
            pendingAddRequests.remove(reqId)
            pendingFollowUpBatches.clear()
            if (pendingSelectTarget?.requestId == reqId) pendingSelectTarget = null
            val msg = app.getString(R.string.jam_error_invalid_track)
            _uiState.update { it.copy(error = friendlyJamError("invalid_track", err.message)) }
            if (showToastFeedback) playerViewModel?.sendToast(msg)
            return
        }

        if (!sent) {
            pendingAddRequests.remove(reqId)
            pendingFollowUpBatches.clear()
            if (pendingSelectTarget?.requestId == reqId) pendingSelectTarget = null
            _uiState.update { it.copy(error = app.getString(R.string.jam_disconnected)) }
            if (showToastFeedback) playerViewModel?.sendToast(app.getString(R.string.jam_disconnected))
        } else {
            _uiState.update { it.copy(error = null) }
            if (selectFirstAdded) {
                playerViewModel?.sendToast(app.getString(R.string.jam_now_playing_browse_toast, firstBatch.first().title))
            } else if (showToastFeedback) {
                val msgRes = if (insertNext) R.string.jam_added_next else R.string.jam_added_to_queue
                playerViewModel?.sendToast(app.getString(msgRes))
            }
        }
    }

    override fun toggleLocalPause() {
        val st = _uiState.value
        val room = st.room ?: return
        if (!isJamActive || room.lifecycle.status != "active") return
        if (st.isLocallyPaused) {
            resumeFromLocalPause(fromAudioFocus = false)
        } else {
            pauseLocally(fromAudioFocus = false)
        }
    }

    override fun onAudioFocusPaused() {
        managerScope.launch { pauseLocally(fromAudioFocus = true) }
    }

    override fun onAudioFocusRegained() {
        managerScope.launch {
            if (_uiState.value.localPauseByCallOrFocus) {
                resumeFromLocalPause(fromAudioFocus = true)
            }
        }
    }

    private fun pauseLocally(fromAudioFocus: Boolean) {
        val st = _uiState.value
        val room = st.room ?: return
        if (!isJamActive || room.lifecycle.status != "active") return
        if (st.isLocallyPaused) {
            return
        }
        alignJob?.cancel()
        alignJob = null
        manualSyncJob?.cancel()
        manualSyncJob = null
        manualSyncInFlight = false
        epochSynced = false
        if (isHost(st)) {
            // Suppress startup & periodic beacons once resumed until Host finishes catching up cleanly.
            startupBeaconSentForEpoch = true
            lastHostBeaconAtMs = clockNowMs()
        }
        playerViewModel?.setJamPlaying(false)
        _uiState.update {
            it.copy(
                isLocallyPaused = true,
                localPauseByCallOrFocus = fromAudioFocus,
                syncStatus = JamSyncStatus.PAUSED_LOCAL,
                error = null,
            )
        }
        publishDiagnostics(mode = JamCorrectionMode.LOCAL_PAUSE_HOLD)
    }

    private fun resumeFromLocalPause(fromAudioFocus: Boolean) {
        val st = _uiState.value
        val room = st.room ?: return
        if (!isJamActive || !st.isLocallyPaused) return
        val pvm = playerViewModel
        val isRoomHost = isHost(st)

        // Critical for Host returning from a call/solo pause: never emit a stale pre-call beacon
        // or let syncLoop treat pre-call local position as authoritative.
        if (isRoomHost) {
            startupBeaconSentForEpoch = true
            pendingHostCommandUntilMs = clockNowMs() + HOST_COMMAND_GRACE_MS
        }
        epochSynced = false
        endCheckDoneForEpoch = false
        _uiState.update {
            it.copy(
                isLocallyPaused = false,
                localPauseByCallOrFocus = false,
                syncStatus = if (room.playback.isPlaying) JamSyncStatus.SEEKING else JamSyncStatus.SYNCED,
                error = null,
            )
        }
        if (pvm == null) {
            if (isRoomHost) pendingHostCommandUntilMs = 0L
            return
        }
        if (!room.playback.isPlaying) {
            if (isRoomHost) pendingHostCommandUntilMs = 0L
            reconcilePlayback(room)
            return
        }

        // Hold local audio silent during ping + snapshot + seek catch-up so pre-call audio never plays.
        pvm.setJamPlaying(false)
        alignJob?.cancel()
        alignJob = null
        manualSyncJob?.cancel()
        manualSyncInFlight = true
        val beforeVersions = room.stateVersion to room.playback.playbackStateVersion
        manualSyncJob = managerScope.launch {
            try {
                clockEstimator.prepareFreshSyncCalibration()
                sendPingNow()
                delay(35L)
                if (_uiState.value.isConnected) sendPingNow()
                delay(35L)
                if (_uiState.value.isConnected) sendPingNow()
                // The host is the room's timing authority and already has the latest room snapshot.
                // Waiting for a round-trip snapshot here adds visible resume latency without
                // improving the host's estimate; guests still request the host's fresh anchor.
                if (_uiState.value.isConnected && !isRoomHost) {
                    repository.send(
                        "SYNC_REQUEST",
                        mapOf(
                            "clientTimeMs" to clockNowMs(),
                            "askHost" to !isRoomHost,
                            "requestId" to newRequestId(),
                        ),
                    )
                    val waitDeadline = clockNowMs() + 450L
                    while (isActive && clockNowMs() < waitDeadline) {
                        delay(35L)
                        val cur = _uiState.value.room ?: break
                        if ((cur.stateVersion to cur.playback.playbackStateVersion) != beforeVersions) break
                    }
                }
                val latestRoom = _uiState.value.room ?: return@launch
                if (_uiState.value.isLocallyPaused) return@launch
                if (!latestRoom.playback.isPlaying) {
                    reconcilePlayback(latestRoom)
                    return@launch
                }
                val targetTrack = latestRoom.currentTrack ?: return@launch
                val localLibrary = combinedLocalSongs(pvm)
                val playableQueue = latestRoom.queue.mapNotNull { JamTrackResolver.toPlayableMusic(it.track, localLibrary) }
                val resolvedCurrent = JamTrackResolver.toPlayableMusic(targetTrack, localLibrary)
                if (resolvedCurrent == null) {
                    reportUnavailableIfNeeded(targetTrack.id)
                    _uiState.update { it.copy(syncStatus = JamSyncStatus.UNAVAILABLE, unavailableTrackId = targetTrack.id) }
                    return@launch
                }
                val currentMatches = isCurrentTrackLoaded(pvm, latestRoom, targetTrack, resolvedCurrent, playableQueue)
                val estimatedNow = clockEstimator.estimatedServerNowMs(clockNowMs())
                val trackDur = effectiveTrackDurationMs(targetTrack, pvm.stablePlayerState.value)
                val timelinePos = JamSyncEngine.authoritativePositionMs(latestRoom.playback, estimatedNow, trackDur)
                val targetPos = JamSyncEngine.positionAtAudioStart(
                    timelinePositionMs = timelinePos,
                    playbackRate = latestRoom.playback.playbackRate,
                    estimatedAudioStartLagMs = pvm.estimatedAudioStartLagMs(),
                    trackDurationMs = trackDur,
                )
                if (!currentMatches) {
                    val targetList = if (playableQueue.any { it.id == resolvedCurrent.id }) playableQueue else listOf(resolvedCurrent)
                    val mappedIdx = latestRoom.queue.take(latestRoom.currentIndex + 1).count {
                        JamTrackResolver.toPlayableMusic(it.track, localLibrary) != null
                    } - 1
                    val targetIdx = if (mappedIdx in targetList.indices && targetList[mappedIdx].id == resolvedCurrent.id) {
                        mappedIdx
                    } else {
                        targetList.indexOfFirst { it.id == resolvedCurrent.id }.coerceAtLeast(0)
                    }
                    trackPrepareStartedMonoMs = clockNowMs()
                    trackLoadGraceUntilMs = clockNowMs() + TRACK_LOAD_GRACE_MS
                    lastLoadedJamTrackId = targetTrack.id
                    lastLoadedJamItemIndex = latestRoom.currentIndex
                    pvm.syncJamPlayback(
                        tracks = targetList,
                        index = targetIdx,
                        positionMs = targetPos,
                        playWhenReady = true,
                        playbackRate = latestRoom.playback.playbackRate.toFloat(),
                        forceSeekPositionMs = targetPos,
                    )
                } else {
                    // Seek and unpause locally right away so executeCleanAlign does not stall 5s waiting on a paused player.
                    pvm.seekJamPlayerDirect(targetPos)
                    pvm.setJamPlaying(true)
                }
                val activeEpoch = currentEpochKey(latestRoom)
                executeCleanAlign(
                    pvm = pvm,
                    expectedEpoch = activeEpoch,
                    isManual = !fromAudioFocus,
                    forceDirectSeek = true,
                )
                val alignedRoom = _uiState.value.room ?: latestRoom
                if (isRoomHost && currentEpochKey(alignedRoom) == activeEpoch &&
                    alignedRoom.currentTrack?.id == targetTrack.id &&
                    pvm.isPlayerActuallyPlayingNow() && pvm.isAudioPlayoutAdvancingNow()
                ) {
                    hostStartupBeaconsSent = maxOf(hostStartupBeaconsSent, 1)
                    startupBeaconSentForEpoch = true
                    lastHostBeaconAtMs = clockNowMs()
                    emitHostSyncBeacon(alignedRoom, targetTrack.id, pvm.livePlaybackPositionMs())
                }
            } finally {
                manualSyncInFlight = false
                if (isRoomHost) {
                    // Give Host a settle grace window after local catch-up so syncLoop never emits a stale beacon or buffers-hold onto Participants.
                    lastHostBeaconAtMs = clockNowMs()
                    pendingHostCommandUntilMs = clockNowMs() + HOST_COMMAND_GRACE_MS
                }
            }
        }
    }

    fun toggleRoomPlayback() {
        val st = _uiState.value
        val room = st.room ?: return
        setRoomPlaying(!room.playback.isPlaying)
    }

    fun setRoomPlaying(targetPlaying: Boolean) {
        val st = _uiState.value
        val room = st.room ?: return
        if (!canControlRoomPlayback(st)) {
            playerViewModel?.sendToast(app.getString(R.string.jam_error_host_only_playback))
            return
        }
        val pvm = playerViewModel
        val currentTrackDuration = effectiveTrackDurationMs(room.currentTrack, pvm?.stablePlayerState?.value)
        val livePos = pvm?.livePlaybackPositionMs()
        val authoritativeEst = JamSyncEngine.authoritativePositionMs(
            playback = room.playback,
            estimatedServerNowMs = clockEstimator.estimatedServerNowMs(clockNowMs()),
            trackDurationMs = currentTrackDuration,
        )
        val chosenPos = resolveRoomPlaybackPositionMs(
            isLocallyPaused = st.isLocallyPaused,
            wasRoomPlaying = room.playback.isPlaying,
            targetPlaying = targetPlaying,
            basePositionMs = room.playback.basePositionMs,
            livePosMs = livePos,
            authoritativeEstMs = authoritativeEst,
            trackDurationMs = currentTrackDuration,
        )

        val type = if (targetPlaying) "PLAY" else "PAUSE"
        val reqId = newRequestId()
        val expectedPlaybackVer = room.playbackStateVersion.takeIf { it > 0L }
            ?: room.playback.playbackStateVersion.takeIf { it > 0L }
            ?: room.stateVersion
        val connectedCount = room.participants.count { it.connected }
        val leadMs = if (targetPlaying && connectedCount > 1) 1_600 else 0
        val payload = buildMap<String, Any> {
            put("positionMs", chosenPos)
            put("expectedPlaybackStateVersion", expectedPlaybackVer)
            put("requestId", reqId)
            if (targetPlaying) put("scheduledStartLeadMs", leadMs)
        }
        val sent = repository.send(type, payload)
        if (!sent) {
            _uiState.update { it.copy(error = app.getString(R.string.jam_disconnected)) }
            if (_uiState.value.session != null && _uiState.value.connectionState != JamConnectionState.CONNECTING) {
                reconnect()
            }
            return
        }
        val nowMono = clockNowMs()
        pendingHostCommandId = reqId
        pendingHostCommandUntilMs = nowMono + HOST_COMMAND_GRACE_MS
        if (leadMs == 0) {
            pvm?.setJamPlaying(targetPlaying)
        }
        val optimAnchor = clockEstimator.estimatedServerNowMs(nowMono) + leadMs
        _uiState.update { cur ->
            val currentRoom = cur.room ?: return@update cur
            cur.copy(
                isLocallyPaused = false,
                localPauseByCallOrFocus = false,
                room = currentRoom.copy(
                    playback = currentRoom.playback.copy(
                        isPlaying = targetPlaying,
                        basePositionMs = chosenPos,
                        anchorServerTimeMs = optimAnchor,
                        scheduledStartAtMs = if (leadMs > 0) optimAnchor else 0L,
                        barrierActive = leadMs > 0,
                    ),
                ),
            )
        }
    }

    fun seekRoom(positionMs: Long) {
        val state = _uiState.value
        val room = state.room ?: return
        if (!canControlRoomPlayback(state)) {
            playerViewModel?.sendToast(app.getString(R.string.jam_error_host_only_playback))
            return
        }
        val safePos = positionMs.coerceAtLeast(0L)
        val reqId = newRequestId()
        val expectedPlaybackVer = room.playbackStateVersion.takeIf { it > 0L }
            ?: room.playback.playbackStateVersion.takeIf { it > 0L }
            ?: room.stateVersion
        val sent = repository.send(
            "SEEK",
            mapOf(
                "positionMs" to safePos,
                "expectedPlaybackStateVersion" to expectedPlaybackVer,
                "requestId" to reqId,
            ),
        )
        if (!sent) {
            _uiState.update { it.copy(error = app.getString(R.string.jam_disconnected)) }
            if (_uiState.value.session != null && _uiState.value.connectionState != JamConnectionState.CONNECTING) {
                reconnect()
            }
            return
        }
        val nowMono = clockNowMs()
        resetEpochState(currentEpochKey(room))
        pendingHostCommandId = reqId
        pendingHostCommandUntilMs = nowMono + HOST_COMMAND_GRACE_MS
        pendingForceSeekCommandId = reqId
        val multiPlayingSeek = room.playback.isPlaying && room.participants.count { it.connected } > 1
        if (multiPlayingSeek) {
            playerViewModel?.setJamPlaying(false)
        }
        playerViewModel?.seekJamPlayerDirect(safePos)
        val optimAnchor = clockEstimator.estimatedServerNowMs(nowMono) + if (multiPlayingSeek) 1_500L else 0L
        _uiState.update { cur ->
            val currentRoom = cur.room ?: return@update cur
            cur.copy(
                room = currentRoom.copy(
                    playback = currentRoom.playback.copy(
                        basePositionMs = safePos,
                        anchorServerTimeMs = optimAnchor,
                        scheduledStartAtMs = if (multiPlayingSeek) optimAnchor else 0L,
                        barrierActive = multiPlayingSeek,
                    ),
                ),
            )
        }
    }

    fun nextRoomTrack() {
        val state = _uiState.value
        val room = state.room ?: return
        if (!canControlRoomPlayback(state)) {
            playerViewModel?.sendToast(app.getString(R.string.jam_error_host_only_playback))
            return
        }
        if (room.queue.isEmpty()) return
        val nextIndex = room.currentIndex + 1
        if (nextIndex !in room.queue.indices) return
        selectRoomTrack(nextIndex)
    }

    fun previousRoomTrack() {
        val state = _uiState.value
        val room = state.room ?: return
        if (!canControlRoomPlayback(state)) {
            playerViewModel?.sendToast(app.getString(R.string.jam_error_host_only_playback))
            return
        }
        if (room.queue.isEmpty()) return
        val currentPos = playerViewModel?.livePlaybackPositionMs() ?: estimatedRoomPositionMs(room)
        if (currentPos > 3_000L || room.currentIndex <= 0) {
            seekRoom(0L)
        } else {
            selectRoomTrack(room.currentIndex - 1)
        }
    }

    fun selectRoomTrack(index: Int) {
        val state = _uiState.value
        val room = state.room ?: return
        if (!canControlRoomPlayback(state)) {
            playerViewModel?.sendToast(app.getString(R.string.jam_error_host_only_playback))
            return
        }
        if (index !in room.queue.indices) return
        val reqId = newRequestId()
        val expectedPlaybackVer = room.playbackStateVersion.takeIf { it > 0L }
            ?: room.playback.playbackStateVersion.takeIf { it > 0L }
            ?: room.stateVersion
        val leadMs = if (room.participants.count { it.connected } > 1) 4_500 else 0
        val sent = repository.send(
            "TRACK_CHANGED",
            mapOf(
                "currentIndex" to index,
                "positionMs" to 0L,
                "isPlaying" to true,
                "scheduledStartLeadMs" to leadMs,
                "expectedPlaybackStateVersion" to expectedPlaybackVer,
                "requestId" to reqId,
            ),
        )
        if (!sent) {
            _uiState.update { it.copy(error = app.getString(R.string.jam_disconnected)) }
            if (_uiState.value.session != null && _uiState.value.connectionState != JamConnectionState.CONNECTING) {
                reconnect()
            }
        } else {
            pendingHostCommandId = reqId
            pendingHostCommandUntilMs = clockNowMs() + HOST_COMMAND_GRACE_MS
        }
    }

    fun adjustAudioOutputOffsetMs(deltaMs: Long) {
        val next = (_uiState.value.audioOutputOffsetMs + deltaMs).coerceIn(-250L, 250L)
        sessionStore.setAudioOutputOffsetMs(next)
        _uiState.update { it.copy(audioOutputOffsetMs = next) }
        val room = _uiState.value.room ?: return
        driftSamples.clear()
        val pvm = playerViewModel
        if (isHost(_uiState.value) && pvm != null && room.currentTrack != null && room.playback.isPlaying) {
            emitHostSyncBeacon(room, room.currentTrack.id, pvm.livePlaybackPositionMs())
        } else {
            reconcilePlayback(room)
        }
    }

    fun resetAudioOutputOffsetMs() {
        sessionStore.setAudioOutputOffsetMs(0L)
        _uiState.update { it.copy(audioOutputOffsetMs = 0L) }
        val room = _uiState.value.room ?: return
        driftSamples.clear()
        val pvm = playerViewModel
        if (isHost(_uiState.value) && pvm != null && room.currentTrack != null && room.playback.isPlaying) {
            emitHostSyncBeacon(room, room.currentTrack.id, pvm.livePlaybackPositionMs())
        } else {
            reconcilePlayback(room)
        }
    }

    fun clearQueue() {
        val state = _uiState.value
        val room = state.room ?: return
        if (!isHost(state)) {
            playerViewModel?.sendToast(app.getString(R.string.jam_error_host_only_queue))
            return
        }
        val sent = repository.send(
            "CLEAR_QUEUE",
            mapOf(
                "expectedQueueVersion" to room.queueVersion,
                "keepCurrent" to true,
                "requestId" to newRequestId(),
            ),
        )
        if (!sent) _uiState.update { it.copy(error = app.getString(R.string.jam_disconnected)) }
    }

    fun voteToSkip() {
        val st = _uiState.value
        val room = st.room ?: return
        if (canControlRoomPlayback(st)) {
            nextRoomTrack()
            return
        }
        if (!room.permissions.allowParticipantSkip) {
            playerViewModel?.sendToast(app.getString(R.string.jam_error_host_only_playback))
            return
        }
        val sent = repository.send(
            "VOTE_SKIP",
            mapOf(
                "expectedStateVersion" to room.stateVersion,
                "requestId" to newRequestId(),
            ),
        )
        if (!sent) _uiState.update { it.copy(error = app.getString(R.string.jam_disconnected)) }
    }

    fun transferHost(targetParticipantId: String) {
        if (localClient != null) {
            _uiState.update { it.copy(error = app.getString(R.string.jam_error_host_transfer_disabled)) }
            return
        }
        val state = _uiState.value
        val room = state.room ?: return
        if (!isHost(state)) return
        val sent = repository.send(
            "TRANSFER_HOST",
            mapOf(
                "targetParticipantId" to targetParticipantId,
                "expectedStateVersion" to room.stateVersion,
                "requestId" to newRequestId(),
            ),
        )
        if (!sent) _uiState.update { it.copy(error = app.getString(R.string.jam_disconnected)) }
    }

    fun setCoHost(targetParticipantId: String, enabled: Boolean) {
        val state = _uiState.value
        val room = state.room ?: return
        if (!isHost(state)) return
        val sent = repository.send(
            "SET_COHOST",
            mapOf(
                "targetParticipantId" to targetParticipantId,
                "enabled" to enabled,
                "expectedStateVersion" to room.stateVersion,
                "requestId" to newRequestId(),
            ),
        )
        if (!sent) _uiState.update { it.copy(error = app.getString(R.string.jam_disconnected)) }
    }

    fun kickParticipant(targetParticipantId: String) {
        val state = _uiState.value
        val room = state.room ?: return
        if (!isHost(state)) return
        val sent = repository.send(
            "KICK_PARTICIPANT",
            mapOf(
                "targetParticipantId" to targetParticipantId,
                "expectedStateVersion" to room.stateVersion,
                "requestId" to newRequestId(),
            ),
        )
        if (!sent) _uiState.update { it.copy(error = app.getString(R.string.jam_disconnected)) }
    }

    fun updatePermissions(allowParticipantQueue: Boolean, allowParticipantSkip: Boolean) {
        val state = _uiState.value
        val room = state.room ?: return
        if (!isHost(state)) return
        val sent = repository.send(
            "UPDATE_PERMISSIONS",
            mapOf(
                "allowParticipantQueue" to allowParticipantQueue,
                "allowParticipantSkip" to allowParticipantSkip,
                "expectedStateVersion" to room.stateVersion,
                "requestId" to newRequestId(),
            ),
        )
        if (!sent) _uiState.update { it.copy(error = app.getString(R.string.jam_disconnected)) }
    }

    fun closeRoom() {
        val state = _uiState.value
        if (!isHost(state)) return
        intentionallyLeaving = true
        val sent = repository.send("CLOSE_ROOM", mapOf("requestId" to newRequestId()))
        if (!sent) {
            localClient?.stopLocalHosting()
            handleClosedRoom(app.getString(R.string.jam_room_closed))
        }
    }

    fun reorder(fromIndex: Int, toIndex: Int) {
        val st = _uiState.value
        val room = st.room ?: return
        if (!canControlRoomPlayback(st)) {
            playerViewModel?.sendToast(app.getString(R.string.jam_error_host_only_queue))
            return
        }
        if (fromIndex !in room.queue.indices || toIndex !in room.queue.indices) return
        repository.send(
            "REORDER_QUEUE",
            mapOf(
                "fromIndex" to fromIndex,
                "toIndex" to toIndex,
                "expectedQueueVersion" to room.queueVersion,
                "requestId" to newRequestId(),
            ),
        )
    }

    fun removeQueueItem(item: JamQueueItem) {
        val st = _uiState.value
        val room = st.room ?: return
        if (!canControlRoomPlayback(st)) {
            playerViewModel?.sendToast(app.getString(R.string.jam_error_host_only_queue))
            return
        }
        if (item.itemId == room.queue.getOrNull(room.currentIndex)?.itemId) return
        repository.send(
            "REMOVE_FROM_QUEUE",
            mapOf(
                "itemId" to item.itemId,
                "expectedQueueVersion" to room.queueVersion,
                "requestId" to newRequestId(),
            ),
        )
    }

    fun removeQueueItemBySongId(songId: String) {
        val room = _uiState.value.room ?: return
        val item = room.queue.firstOrNullIndexedOrItem(room.currentIndex, songId) ?: return
        removeQueueItem(item)
    }

    private fun List<JamQueueItem>.firstOrNullIndexedOrItem(currentIndex: Int, songId: String): JamQueueItem? {
        forEachIndexed { idx, item ->
            if (idx != currentIndex && item.track.id == songId) return item
        }
        return null
    }

    suspend fun searchTracksForPicker(query: String): List<Song> {
        return playerViewModel?.searchCatalogForJam(query) ?: emptyList()
    }

    fun estimatedRoomPositionMs(room: JamRoomSnapshot): Long {
        val trackDuration = effectiveTrackDurationMs(room.currentTrack, playerViewModel?.stablePlayerState?.value)
        return JamSyncEngine.authoritativePositionMs(
            playback = room.playback,
            estimatedServerNowMs = clockEstimator.estimatedServerNowMs(clockNowMs()),
            trackDurationMs = trackDuration,
        )
    }

    private fun effectiveTrackDurationMs(track: JamTrack?, stable: StablePlayerState?): Long {
        if (track == null) return 0L
        if (track.durationMs > 0L) return track.durationMs
        val current = stable?.currentSong ?: return 0L
        val same = current.id == track.id ||
            (JamTrackResolver.normalize(current.title) == JamTrackResolver.normalize(track.title) &&
                JamTrackResolver.normalize(current.displayArtist) == JamTrackResolver.normalize(track.artist))
        return if (same) stable.totalDuration.coerceAtLeast(0L) else 0L
    }

    fun isHost(state: JamUiState = _uiState.value): Boolean {
        val session = state.session ?: return false
        val room = state.room ?: return false
        return session.participantId == room.hostId
    }

    fun isCoHost(state: JamUiState = _uiState.value): Boolean {
        val participantId = state.session?.participantId ?: return false
        val room = state.room ?: return false
        return participantId != room.hostId &&
            room.participants.any { it.participantId == participantId && it.role == "cohost" }
    }

    fun canControlRoomPlayback(state: JamUiState = _uiState.value): Boolean =
        isHost(state) || isCoHost(state)

    fun isTrackAvailable(track: JamTrack, localQueue: List<Song>): Boolean {
        val localFiles = appModel?.localTracks?.value.orEmpty().map { it.toSong() }
        if (_uiState.value.unavailableTrackId == track.id) return false
        return JamTrackResolver.toPlayableMusic(track, localFiles + localQueue) != null
    }

    fun leaveRoom() {
        val session = _uiState.value.session ?: return
        intentionallyLeaving = true
        cancelSessionJobs()
        sessionStore.clearSession()
        pendingAddRequests.clear()
        pendingFollowUpBatches.clear()
        pendingSelectTarget = null
        JamPlaybackHooks.setPauseParticipantAtEnd(false)
        val restore = preJamPlaybackSnapshot
        preJamPlaybackSnapshot = null
        playerViewModel?.exitJamPlayback(restore?.first.orEmpty(), restore?.second ?: 0, restore?.third ?: 0L)
        _uiState.update { it.copy(isLoading = true, isLocallyPaused = false, localPauseByCallOrFocus = false, error = null) }
        managerScope.launch {
            val result = runCatching { repository.leaveRoom(session.roomCode, session.participantToken) }
            repository.disconnect()
            localClient?.stopLocalHosting()
            resetLocalSyncTrackers()
            lastAppliedSeq = 0L
            lastAppliedStateVersion = 0L
            lastAppliedQueueVersion = 0L
            _uiState.value = JamUiState(
                isConfigured = repository.isConfigured,
                isLocalMode = localClient != null,
                canTransferHost = localClient == null,
                displayName = _uiState.value.displayName,
                discoveredRooms = _uiState.value.discoveredRooms,
                isDiscoveryScanning = _uiState.value.isDiscoveryScanning,
            )
            result.exceptionOrNull()?.let { error ->
                val serviceErr = error as? JamServiceException
                if (serviceErr?.status !in setOf(404, 410)) {
                    _uiState.update { it.copy(error = friendlyJamError(serviceErr?.code, error.message)) }
                }
            }
        }
    }

    // JamPlaybackController callbacks (from Media3 LyraPlaybackService / System notification) ---
    override fun onSystemPlayPause(playWhenReady: Boolean) {
        managerScope.launch {
            val st = _uiState.value
            when (resolveSystemPlayPauseAction(isHost(st), st.isLocallyPaused, playWhenReady)) {
                JamSystemPlayAction.RESUME_LOCAL_SYNC -> resumeFromLocalPause(fromAudioFocus = false)
                JamSystemPlayAction.PAUSE_LOCAL -> pauseLocally(fromAudioFocus = false)
                JamSystemPlayAction.TOGGLE_LOCAL -> toggleLocalPause()
                JamSystemPlayAction.SET_ROOM_PLAY -> setRoomPlaying(true)
                JamSystemPlayAction.SET_ROOM_PAUSE -> setRoomPlaying(false)
            }
        }
    }

    override fun onSystemSeek(positionMs: Long) {
        managerScope.launch { seekRoom(positionMs) }
    }

    override fun onSystemNext() {
        managerScope.launch { nextRoomTrack() }
    }

    override fun onSystemPrevious() {
        managerScope.launch { previousRoomTrack() }
    }

    override fun onSystemSelectTrack(index: Int) {
        managerScope.launch { selectRoomTrack(index) }
    }

    override fun onTrackCompleted(finishedIndex: Int, hasNextInQueue: Boolean, finishedMediaId: String?) {
        managerScope.launch {
            val st = _uiState.value
            val room = st.room ?: return@launch
            if (room.lifecycle.status != "active" || !room.playback.isPlaying || st.isLocallyPaused) return@launch
            val track = room.currentTrack ?: return@launch
            val pvm = playerViewModel
            if (finishedMediaId != null && pvm != null) {
                val resolvedId = JamTrackResolver.toPlayableMusic(track, combinedLocalSongs(pvm))?.id
                if (resolvedId != null && resolvedId != finishedMediaId) return@launch
            }
            val key = room.currentIndex to room.stateVersion
            if (lastTrackCompletionKey == key) return@launch
            lastTrackCompletionKey = key

            if (isHost(st)) {
                val expectedPlaybackVer = room.playbackStateVersion.takeIf { it > 0L }
                    ?: room.playback.playbackStateVersion.takeIf { it > 0L }
                    ?: room.stateVersion
                if (room.currentIndex + 1 < room.queue.size) {
                    pendingHostCommandUntilMs = clockNowMs() + HOST_COMMAND_GRACE_MS
                    selectRoomTrack(room.currentIndex + 1)
                } else {
                    val endPos = effectiveTrackDurationMs(track, pvm?.stablePlayerState?.value)
                    repository.send(
                        "PAUSE",
                        mapOf(
                            "positionMs" to endPos,
                            "expectedPlaybackStateVersion" to expectedPlaybackVer,
                            "requestId" to newRequestId(),
                        ),
                    )
                }
            } else {
                repository.send(
                    "TRACK_ENDED_REPORT",
                    mapOf(
                        "trackIndex" to room.currentIndex,
                        "trackId" to track.id,
                        "requestId" to newRequestId(),
                    ),
                )
            }
        }
    }

    internal fun release() {
        cancelSessionJobs()
        repository.disconnect()
        repository.release()
    }

    override fun onCleared() {
        release()
        super.onCleared()
    }

    private fun friendlyJamError(code: String?, rawMessage: String?): String {
        if (code != null) {
            DiagnosticLog.record("jam", "Jam service returned error code=$code", DiagnosticLog.Level.WARNING)
        }
        val mappedRes = mapJamErrorMessageRes(code, rawMessage)
        if (mappedRes != null) {
            return app.getString(mappedRes)
        }
        val raw = rawMessage?.trim().orEmpty()
        return when {
            raw.contains("durationMs", ignoreCase = true) -> app.getString(R.string.jam_error_invalid_track)
            raw.contains("closed", ignoreCase = true) -> app.getString(R.string.jam_room_closed)
            raw.isNotEmpty() -> raw
            else -> app.getString(R.string.jam_backend_unavailable)
        }
    }

    private fun cancelSessionJobs() {
        socketJob?.cancel()
        reconnectJob?.cancel()
        heartbeatJob?.cancel()
        calibrationBurstJob?.cancel()
        barrierWatchJob?.cancel()
        scheduledStartJob?.cancel()
        syncLoopJob?.cancel()
        alignJob?.cancel()
        manualSyncJob?.cancel()
        networkWatchJob?.cancel()
    }

    private fun resetLocalSyncTrackers() {
        resetEpochState("")
        lastSentBufferTrackId = null
        lastSentUnavailableTrackId = null
        lastLoadedJamTrackId = null
        lastLoadedJamItemIndex = -1
        lastTrackCompletionKey = null
        pendingHostCommandId = null
        pendingHostCommandUntilMs = 0L
        pendingForceSeekCommandId = null
        pendingSelectTarget = null
        trackLoadGraceUntilMs = 0L
        bufferingStartedMonoMs = 0L
        trackPrepareStartedMonoMs = 0L
        disconnectedStartedMonoMs = 0L
    }

    private fun newRequestId(): String = "req_${UUID.randomUUID().toString().replace("-", "").take(16)}"

    companion object {
        private const val PING_INTERVAL_PLAYING_MS = 2_500L
        private const val PING_INTERVAL_IDLE_MS = 12_000L
        private const val SYNC_TICK_MS = 300L
        private const val SYNC_IDLE_TICK_MS = 350L
        private const val HOST_COMMAND_GRACE_MS = 1_500L
        private const val TRACK_LOAD_GRACE_MS = 900L
        private const val PAUSED_SEEK_TOLERANCE_MS = 35L
        private const val HOST_AUDIO_SETTLE_MS = 100L
        private const val GUEST_AUDIO_SETTLE_MS = 120L
        private const val HOST_STARTUP_BEACON_2_MS = 450L
        private const val HOST_BEACON_WAIT_FALLBACK_MS = 750L
        private const val HOST_BEACON_INTERVAL_MS = 4_000L
        private const val HOST_DRIFT_REANCHOR_MS = 45L
        private const val START_AUTO_SEEK_MIN_MS = 220L
        private const val STARTUP_CONVERGE_WINDOW_MS = 4_800L
        private const val AUTO_ALIGN_MIN_SEEK_MS = 220L
        private const val START_RAM_RECHECK_TOLERANCE_MS = 120L
        private const val MANUAL_MIN_SEEK_MS = 35L
        private const val MANUAL_RECHECK_TOLERANCE_MS = 40L
        private const val AUDIO_TRACK_SETTLE_AFTER_SEEK_MS = 200L
        private const val START_HOST_ANCHOR_WAIT_MS = 450L
        private const val MANUAL_SYNC_HOST_WAIT_MS = 1_200L
        private const val HOST_STALL_REANCHOR_MS = 100L
        private const val MID_SONG_STALL_RESYNC_MS = 800L
        private const val LARGE_MIDSONG_DRIFT_MS = 1_200L
        private val UNICAST_EVENTS = setOf("PONG", "SYNC_RESPONSE", "ROOM_SNAPSHOT", "ERROR", "HOST_PUBLISH_ANCHOR_REQUEST")

        internal fun medianFilteredDriftMs(samples: List<Long>): Long {
            if (samples.isEmpty()) return 0L
            if (samples.size == 1) return samples.first()
            val sorted = samples.sorted()
            return sorted[sorted.size / 2]
        }

        internal fun hasStableJamAudioOutput(
            roomIsPlaying: Boolean,
            buffering: Boolean,
            playerActuallyPlaying: Boolean,
            audioAdvancing: Boolean,
        ): Boolean = !roomIsPlaying || (!buffering && playerActuallyPlaying && audioAdvancing)

        internal enum class JamSystemPlayAction {
            SET_ROOM_PLAY,
            SET_ROOM_PAUSE,
            PAUSE_LOCAL,
            RESUME_LOCAL_SYNC,
            TOGGLE_LOCAL,
        }

        internal fun resolveSystemPlayPauseAction(
            @Suppress("UNUSED_PARAMETER") isHost: Boolean,
            isLocallyPaused: Boolean,
            playWhenReady: Boolean,
        ): JamSystemPlayAction = when {
            playWhenReady && isLocallyPaused -> JamSystemPlayAction.RESUME_LOCAL_SYNC
            !playWhenReady && !isLocallyPaused -> JamSystemPlayAction.PAUSE_LOCAL
            else -> JamSystemPlayAction.TOGGLE_LOCAL
        }

        internal fun resolveRoomPlaybackPositionMs(
            isLocallyPaused: Boolean,
            wasRoomPlaying: Boolean,
            targetPlaying: Boolean,
            basePositionMs: Long,
            livePosMs: Long?,
            authoritativeEstMs: Long,
            trackDurationMs: Long,
        ): Long = when {
            isLocallyPaused -> authoritativeEstMs
            !wasRoomPlaying && targetPlaying -> {
                if (livePosMs != null && abs(livePosMs - basePositionMs) <= 400L) {
                    basePositionMs
                } else {
                    livePosMs ?: authoritativeEstMs
                }
            }
            livePosMs != null -> livePosMs
            else -> authoritativeEstMs
        }.coerceAtLeast(0L).let { pos ->
            if (trackDurationMs > 0L) pos.coerceAtMost(trackDurationMs) else pos
        }

        internal fun resolveAddedTrackSelectionIndex(
            queue: List<JamQueueItem>,
            targetTrackId: String,
            previousItemIds: Set<String>,
        ): Int = queue.indexOfFirst {
            it.track.id == targetTrackId && it.itemId !in previousItemIds
        }.takeIf { it >= 0 }
            ?: queue.indexOfFirst { it.track.id == targetTrackId }

        internal fun mapJamErrorMessageRes(code: String?, rawMessage: String?): Int? = when (code) {
            "host_only" -> if (rawMessage?.contains("queue", ignoreCase = true) == true) {
                R.string.jam_error_host_only_queue
            } else {
                R.string.jam_error_host_only_playback
            }
            "queue_locked" -> R.string.jam_queue_locked
            "forbidden" -> if (rawMessage?.contains("queue", ignoreCase = true) == true) {
                R.string.jam_queue_locked
            } else {
                R.string.jam_error_host_only_queue
            }
            "invalid_track", "forbidden_field" -> R.string.jam_error_invalid_track
            "queue_limit_reached", "queue_full" -> R.string.jam_error_queue_full
            "stale_state_version", "stale_state", "stale_queue_version" -> R.string.jam_error_stale_state
            "rate_limited" -> R.string.jam_error_rate_limited
            "room_full" -> R.string.jam_error_room_full
            "room_not_found" -> R.string.jam_error_room_not_found
            "room_closed" -> R.string.jam_room_closed
            "host_transfer_disabled_local" -> R.string.jam_error_host_transfer_disabled
            "invite_required" -> R.string.jam_local_invite_required
            "unauthorized", "token_expired", "session_proof_required" -> R.string.jam_error_unauthorized
            "no_track", "invalid_index" -> R.string.jam_error_no_track
            else -> null
        }

        internal fun shouldRefreshOnJamError(code: String?): Boolean =
            code == "stale_state_version" || code == "stale_state" || code == "stale_queue_version"

        internal fun applyPlaybackGoEvent(
            current: JamRoomSnapshot,
            event: kotlinx.serialization.json.JsonObject,
        ): JamRoomSnapshot? {
            val trackId = event["trackId"]?.jsonPrimitive?.contentOrNull ?: return null
            if (current.currentTrack?.id != trackId) return null
            val playbackVersion = event["playbackStateVersion"]?.jsonPrimitive?.longOrNull ?: return null
            val currentPlaybackVersion = current.playback.playbackStateVersion.takeIf { it > 0L } ?: current.stateVersion
            if (playbackVersion != currentPlaybackVersion) return null
            val basePositionMs = event["basePositionMs"]?.jsonPrimitive?.longOrNull ?: current.playback.basePositionMs
            val anchorServerTimeMs = event["anchorServerTimeMs"]?.jsonPrimitive?.longOrNull ?: return null
            val scheduledStartAtMs = event["scheduledStartAtMs"]?.jsonPrimitive?.longOrNull ?: return null
            val playbackRate = event["playbackRate"]?.jsonPrimitive?.doubleOrNull ?: current.playback.playbackRate
            val serverTimeMs = event["serverTimeMs"]?.jsonPrimitive?.longOrNull ?: current.serverTimeMs
            val msgSeq = event["seq"]?.jsonPrimitive?.longOrNull
            val nextPlayback = current.playback.copy(
                basePositionMs = basePositionMs,
                anchorServerTimeMs = anchorServerTimeMs,
                scheduledStartAtMs = scheduledStartAtMs,
                playbackRate = playbackRate,
                barrierActive = false,
            )
            return current.copy(
                playback = nextPlayback,
                seq = msgSeq ?: current.seq,
                serverTimeMs = serverTimeMs,
            )
        }
    }
}
