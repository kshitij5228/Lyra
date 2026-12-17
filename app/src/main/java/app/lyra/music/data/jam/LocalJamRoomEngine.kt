package app.lyra.music.data.jam

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.security.SecureRandom
import java.util.Locale
import java.util.UUID
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong

internal interface LocalJamClientSocket {
    val connectionId: String
    suspend fun sendText(text: String)
    suspend fun close(code: Int = 1000, reason: String = "")
}

internal class LocalJamHttpException(
    val status: Int,
    val code: String,
    override val message: String,
) : Exception(message)

/**
 * Authoritative Local Jam room state machine enforcing Protocol v2 semantics cleanly on the Host device:
 * - Same HTTP/WS event schemas, monotonic `seq`, `stateVersion`, `playbackStateVersion`, `queueVersion`
 * - Ready Barrier (`PLAYBACK_READY` -> `PLAYBACK_GO`), `HOST_SYNC_BEACON` -> `PLAYBACK_ANCHOR_SYNC`
 * - `TRACK_ENDED_REPORT` validation & coroutine track auto-advance timer
 * - Request deduplication (`requestId`), strict duration bounds, and forbidden-field sanitization
 * - Host Transfer intentionally disabled in Local Jam V1 (`host_transfer_disabled_local`)
 */
internal class LocalJamRoomEngine(
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    private val clockNowMs: () -> Long = System::currentTimeMillis,
    private val monotonicNowMs: () -> Long = clockNowMs,
    private val maxParticipants: Int = 10,
    private val maxQueueItems: Int = 200,
    private val barrierTimeoutMs: Long = 3_800L,
    private val barrierScheduledLeadMs: Long = 220L,
    private val scheduledLeadMinMs: Long = 180L,
    private val scheduledLeadMaxMs: Long = 1_600L,
    private val onOpenRoomChanged: (roomCode: String, openRoom: Boolean, joinSecret: String) -> Unit = { _, _, _ -> },
) {
    private val lock = Mutex()
    private val random = SecureRandom()

    private data class ParticipantRecord(
        val participantId: String,
        val deviceId: String,
        var displayName: String,
        var role: String,
        var token: String,
        val joinedAtMs: Long,
        var lastSeenMs: Long,
        var playbackStatus: String = "ready",
        var statusTrackId: String? = null,
    )

    private data class WsTicketRecord(
        val ticket: String,
        val participantId: String,
        val expiresAtMs: Long,
        val expiresAtMonoMs: Long,
    )

    private data class ActiveSocket(
        val socket: LocalJamClientSocket,
        val participantId: String,
        val outbound: Channel<String>,
        val writerJob: Job,
    )

    private data class ReadyEntry(
        val rttMs: Long,
        val positionMs: Long,
        val skipped: Boolean,
    )

    private var roomActive = false
    private var roomClosed = false
    private var roomCode: String = ""
    private var joinSecret: String = ""
    private var openRoom: Boolean = false
    private var hostId: String = ""
    private var createdAtMs: Long = 0L
    private var updatedAtMs: Long = 0L
    private var isPlaying = false
    private var basePositionMs = 0L
    private var anchorTimeMs = 0L
    private var playbackRate = 1.0
    private var scheduledStartAtMs = 0L
    private var barrierActive = false
    private var playbackCommandId: String? = null
    private var currentIndex = -1
    private var stateVersion = 1L
    private var playbackStateVersion = 1L
    private var queueVersion = 1L
    private var eventSeq = 1L
    private var allowParticipantQueue = true
    private var allowParticipantSkip = true

    private val participants = LinkedHashMap<String, ParticipantRecord>()
    private val tokenToParticipant = HashMap<String, String>()
    private val wsTickets = HashMap<String, WsTicketRecord>()
    private val queue = ArrayList<JamQueueItem>()
    private val skipVotes = HashSet<String>()
    private val readyBarrier = HashMap<String, ReadyEntry>()
    private val seenRequestIds = LinkedHashMap<String, Long>()
    private val activeSockets = LinkedHashMap<String, ActiveSocket>()
    private val wsRateWindows = HashMap<String, Pair<Long, Int>>()

    private var trackAdvanceJob: Job? = null
    private var barrierTimerJob: Job? = null
    private var closeDispatchJob: Job? = null

    val currentRoomCode: String?
        get() = roomCode.takeIf { roomActive && !roomClosed && it.isNotBlank() }

    val currentJoinSecret: String?
        get() = joinSecret.takeIf { roomActive && !roomClosed && it.isNotBlank() }

    suspend fun createRoom(deviceId: String, displayName: String, openRoom: Boolean = false): JamAuthSession = lock.withLock {
        if (roomActive && !roomClosed) {
            throw LocalJamHttpException(409, "room_active", "A Local Jam room is already active.")
        }
        val cleanDevice = sanitizeDeviceId(deviceId)
        val cleanName = sanitizeDisplayName(displayName)
        resetState()

        val now = clockNowMs()
        roomActive = true
        roomClosed = false
        roomCode = generateRoomCode()
        this.openRoom = openRoom
        joinSecret = if (openRoom) "" else randomSecret(12)
        createdAtMs = now
        updatedAtMs = now
        anchorTimeMs = now

        val pid = "p_${UUID.randomUUID().toString().replace("-", "").take(16)}"
        val token = randomSecret(32)
        hostId = pid
        participants[pid] = ParticipantRecord(
            participantId = pid,
            deviceId = cleanDevice,
            displayName = cleanName,
            role = "host",
            token = token,
            joinedAtMs = now,
            lastSeenMs = now,
        )
        tokenToParticipant[token] = pid

        val ticket = issueTicketLocked(pid, now)
        val snapshot = buildSnapshotLocked(now)
        JamAuthSession(
            roomCode = roomCode,
            participantId = pid,
            role = "host",
            participantToken = token,
            expiresAtMs = 0L,
            wsTicket = ticket.ticket,
            wsTicketExpiresAtMs = ticket.expiresAtMs,
            snapshot = snapshot,
        )
    }

    suspend fun joinRoom(
        code: String,
        deviceId: String,
        displayName: String,
        providedJoinSecret: String? = null,
        providedBearerToken: String? = null,
    ): JamAuthSession = lock.withLock {
        val cleanCode = code.trim().uppercase(Locale.ROOT)
        if (!roomActive || roomClosed || cleanCode != roomCode) {
            throw LocalJamHttpException(404, "room_not_found", "Jam room not found on this network.")
        }
        val suppliedSecret = providedJoinSecret?.trim().orEmpty()
        val authorized = if (openRoom) {
            true
        } else {
            suppliedSecret.length == 64 && suppliedSecret.matches(Regex("[0-9a-fA-F]{64}")) &&
                java.security.MessageDigest.isEqual(
                    suppliedSecret.lowercase(Locale.ROOT).toByteArray(Charsets.US_ASCII),
                    joinSecret.toByteArray(Charsets.US_ASCII),
                )
        }
        if (!authorized) {
            // Keep room-not-found and invalid-invite responses indistinguishable to reduce enumeration.
            throw LocalJamHttpException(404, "room_not_found", "Jam room not found on this network.")
        }
        val cleanDevice = sanitizeDeviceId(deviceId)
        val cleanName = sanitizeDisplayName(displayName)
        val now = clockNowMs()

        val existing = participants.values.firstOrNull { it.deviceId == cleanDevice }
        val record = if (existing != null) {
            val bearer = providedBearerToken?.trim().orEmpty()
            val proofValid = bearer.isNotEmpty() && java.security.MessageDigest.isEqual(
                bearer.toByteArray(Charsets.UTF_8),
                existing.token.toByteArray(Charsets.UTF_8),
            )
            if (!proofValid) {
                throw LocalJamHttpException(
                    403,
                    "session_proof_required",
                    "Valid participant bearer token is required to reconnect as this device.",
                )
            }
            existing.displayName = cleanName
            existing.lastSeenMs = now
            existing
        } else {
            if (participants.size >= maxParticipants) {
                throw LocalJamHttpException(409, "room_full", "This Jam room is already full.")
            }
            val pid = "p_${UUID.randomUUID().toString().replace("-", "").take(16)}"
            val token = randomSecret(32)
            val created = ParticipantRecord(
                participantId = pid,
                deviceId = cleanDevice,
                displayName = cleanName,
                role = "participant",
                token = token,
                joinedAtMs = now,
                lastSeenMs = now,
            )
            participants[pid] = created
            tokenToParticipant[token] = pid
            created
        }

        val ticket = issueTicketLocked(record.participantId, now)
        val snapshot = buildSnapshotLocked(now)
        JamAuthSession(
            roomCode = roomCode,
            participantId = record.participantId,
            role = record.role,
            participantToken = record.token,
            expiresAtMs = 0L,
            wsTicket = ticket.ticket,
            wsTicketExpiresAtMs = ticket.expiresAtMs,
            snapshot = snapshot,
        )
    }

    suspend fun getSnapshot(code: String, bearerToken: String): JamRoomSnapshot = lock.withLock {
        val participant = authorizeHttpLocked(code, bearerToken)
        val now = clockNowMs()
        participant.lastSeenMs = now
        buildSnapshotLocked(now)
    }

    suspend fun issueWsTicket(code: String, bearerToken: String): JamWsTicket = lock.withLock {
        val participant = authorizeHttpLocked(code, bearerToken)
        val now = clockNowMs()
        participant.lastSeenMs = now
        val ticket = issueTicketLocked(participant.participantId, now)
        JamWsTicket(
            roomCode = roomCode,
            wsTicket = ticket.ticket,
            expiresAtMs = ticket.expiresAtMs,
            participantId = participant.participantId,
            role = participant.role,
        )
    }

    suspend fun leaveRoomHttp(code: String, bearerToken: String) = lock.withLock {
        val participant = authorizeHttpLocked(code, bearerToken)
        val now = clockNowMs()
        handleParticipantLeavingLocked(participant.participantId, reason = "left", now = now)
    }

    suspend fun consumeWsTicketAndAttach(
        code: String,
        ticketStr: String,
        socket: LocalJamClientSocket,
    ): String? {
        val now = clockNowMs()
        val monoNow = monotonicNowMs()
        val staleToClose = ArrayList<ActiveSocket>()
        val attachedId = lock.withLock {
            if (!roomActive || roomClosed || code.trim().uppercase(Locale.ROOT) != roomCode) return@withLock null
            wsTickets.entries.removeAll { it.value.expiresAtMonoMs <= monoNow }
            val record = wsTickets.remove(ticketStr.trim()) ?: return@withLock null
            val participant = participants[record.participantId] ?: return@withLock null

            // Supersede any stale socket owned by this same participant (protocol close code 4001)
            val existingSockets = activeSockets.filterValues { it.participantId == participant.participantId }.keys.toList()
            for (oldId in existingSockets) {
                activeSockets.remove(oldId)?.let {
                    it.outbound.close()
                    staleToClose.add(it)
                }
            }
            participant.lastSeenMs = now
            val outbound = Channel<String>(Channel.UNLIMITED)
            val writerJob = scope.launch {
                for (text in outbound) {
                    runCatching { socket.sendText(text) }
                }
            }
            activeSockets[socket.connectionId] = ActiveSocket(socket, participant.participantId, outbound, writerJob)

            val snapshotJson = encodeSnapshot(buildSnapshotLocked(now))
            val welcome = JSONObject()
                .put("type", "ROOM_SNAPSHOT")
                .put("seq", nextBroadcastSeqLocked())
                .put("serverTimeMs", now)
                .put("room", snapshotJson)
                .put("selfParticipantId", participant.participantId)
                .toString()
            outbound.trySend(welcome)
            participant.participantId
        }
        for (old in staleToClose) {
            runCatching { old.writerJob.cancel() }
            runCatching { old.socket.close(4001, "Superseded connection") }
        }
        return attachedId
    }

    suspend fun onSocketDisconnected(connectionId: String) = lock.withLock {
        val detached = activeSockets.remove(connectionId) ?: return@withLock
        detached.outbound.close()
        detached.writerJob.cancel()
        if (!roomActive || roomClosed) return@withLock
        val now = clockNowMs()
        if (detached.participantId == hostId) {
            // Host foreground service keeps server alive until explicit CLOSE_ROOM / service destroy.
            // If host's internal client dropped momentarily, keep room active briefly without kicking guests.
            return@withLock
        }
        val participant = participants[detached.participantId] ?: return@withLock
        participant.lastSeenMs = now
        val connectedIds = connectedIdsLocked()
        val msg = JSONObject()
            .put("type", "PARTICIPANT_LEFT")
            .put("participantId", participant.participantId)
            .put("reason", "disconnected")
            .put("participants", encodeParticipantsLocked(connectedIds))
            .put("stateVersion", bumpStateVersionLocked(now))
            .put("serverTimeMs", now)
        broadcastLocked(msg, excludeConnId = connectionId)
        if (barrierActive) {
            tryReleaseBarrierLocked(now)
        }
    }

    suspend fun handleClientMessage(connectionId: String, rawText: String) {
        if (rawText.toByteArray(Charsets.UTF_8).size > MAX_WS_BYTES) {
            sendErrorSingle(connectionId, "payload_too_large", "WebSocket frame exceeds limit.")
            return
        }
        val obj = runCatching { JSONObject(rawText) }.getOrNull()
        if (obj == null) {
            sendErrorSingle(connectionId, "malformed_json", "Invalid JSON payload.")
            return
        }
        if (containsForbiddenField(obj)) {
            sendErrorSingle(connectionId, "forbidden_field", "Forbidden field in message payload.")
            return
        }

        val type = obj.optString("type").trim()
        val requestId = obj.optString("requestId").takeIf { it.isNotBlank() }
        val receiveNow = clockNowMs()
        var pendingAccessUpdate: Triple<String, Boolean, String>? = null

        lock.withLock {
            val active = activeSockets[connectionId] ?: return@withLock
            val sender = participants[active.participantId] ?: return@withLock
            if (!roomActive || roomClosed) return@withLock
            val now = clockNowMs()
            val monoNow = monotonicNowMs()

            if (type == "PING") {
                sender.lastSeenMs = now
                val pong = JSONObject()
                    .put("type", "PONG")
                    .put("clientTimeMs", obj.optLong("clientTimeMs", receiveNow))
                    .put("serverReceiveTimeMs", receiveNow)
                    .put("serverTimeMs", clockNowMs())
                if (requestId != null) pong.put("requestId", requestId)
                sendToConnection(active.socket, pong.toString())
                return@withLock
            }

            if (type == "SYNC_REQUEST") {
                sender.lastSeenMs = now
                val resp = JSONObject()
                    .put("type", "SYNC_RESPONSE")
                    .put("room", encodeSnapshot(buildSnapshotLocked(now)))
                    .put("selfParticipantId", sender.participantId)
                    .put("serverReceiveTimeMs", receiveNow)
                    .put("serverTimeMs", clockNowMs())
                if (obj.has("clientTimeMs")) resp.put("clientTimeMs", obj.optLong("clientTimeMs"))
                if (requestId != null) resp.put("requestId", requestId)
                sendToConnection(active.socket, resp.toString())

                if (obj.optBoolean("askHost", false) && sender.participantId != hostId && isPlaying) {
                    val hostSock = activeSockets.values.firstOrNull { it.participantId == hostId }?.socket
                    if (hostSock != null) {
                        val reqAnchor = JSONObject()
                            .put("type", "HOST_PUBLISH_ANCHOR_REQUEST")
                            .put("requesterId", sender.participantId)
                            .put("serverTimeMs", clockNowMs())
                        if (requestId != null) reqAnchor.put("requestId", requestId)
                        sendToConnection(hostSock, reqAnchor.toString())
                    }
                }
                return@withLock
            }

            // Rate-limit WS mutations per participant (generous 60 msgs / 5s)
            val window = wsRateWindows[sender.participantId]
            val countInWindow = if (window == null || monoNow - window.first > 5_000L) 1 else window.second + 1
            wsRateWindows[sender.participantId] = (if (window == null || monoNow - window.first > 5_000L) monoNow else window.first) to countInWindow
            if (countInWindow > 60) {
                sendErrorLocked(active.socket, "rate_limited", "Too many Jam actions.", now, requestId)
                return@withLock
            }

            if (requestId != null) {
                val dedupeKey = "${sender.participantId}:$requestId"
                seenRequestIds.entries.removeAll { monoNow - it.value > 60_000L }
                if (seenRequestIds.containsKey(dedupeKey)) return@withLock
                seenRequestIds[dedupeKey] = monoNow
            }

            when (type) {
                "JOIN" -> {
                    val newName = obj.optString("displayName").trim()
                    if (newName.isNotEmpty()) sender.displayName = sanitizeDisplayName(newName)
                    sender.lastSeenMs = now
                    val event = JSONObject()
                        .put("type", "PARTICIPANT_JOINED")
                        .put("participant", encodeParticipant(sender, isConnected = true))
                        .put("participants", encodeParticipantsLocked(connectedIdsLocked()))
                        .put("stateVersion", bumpStateVersionLocked(now))
                        .put("serverTimeMs", now)
                    broadcastLocked(event, requestId = requestId)
                }

                "PLAY", "PAUSE" -> {
                    if (sender.participantId != hostId && sender.role != "cohost") {
                        sendErrorLocked(active.socket, "host_only", "Only the host or a co-host can control playback.", now, requestId)
                        return@withLock
                    }
                    if (obj.has("expectedStateVersion") && obj.optLong("expectedStateVersion") != stateVersion) {
                        sendErrorLocked(active.socket, "stale_state_version", "Playback state updated elsewhere.", now, requestId)
                        return@withLock
                    }
                    val targetPlaying = type == "PLAY"
                    val expectedPlaybackVer = obj.optLong("expectedPlaybackStateVersion", -1L).takeIf { it > 0L }
                    if (expectedPlaybackVer != null && expectedPlaybackVer != playbackStateVersion) {
                        sendErrorLocked(active.socket, "stale_state_version", "Playback state updated elsewhere.", now, requestId)
                        return@withLock
                    }
                    if (currentIndex == -1 && queue.isNotEmpty()) {
                        currentIndex = 0
                    }
                    val currentTrack = queue.getOrNull(currentIndex)?.track
                    if (currentTrack == null) {
                        sendErrorLocked(active.socket, "no_track", "Queue is empty.", now, requestId)
                        return@withLock
                    }
                    val reqPos = if (obj.has("positionMs")) clampPosition(obj.optLong("positionMs", 0L), currentTrack)
                    else computeLivePositionLocked(currentTrack, now)

                    val connectedCount = connectedIdsLocked().size
                    val leadMs = if (targetPlaying && connectedCount > 1) {
                        obj.optInt("scheduledStartLeadMs", obj.optInt("leadMs", scheduledLeadMaxMs.toInt())).toLong().coerceIn(scheduledLeadMinMs, scheduledLeadMaxMs)
                    } else 0L

                    isPlaying = targetPlaying
                    basePositionMs = reqPos
                    anchorTimeMs = if (leadMs > 0L) now + leadMs else now
                    scheduledStartAtMs = if (leadMs > 0L) now + leadMs else 0L
                    barrierActive = false
                    readyBarrier.clear()
                    barrierTimerJob?.cancel()
                    playbackCommandId = UUID.randomUUID().toString()
                    playbackStateVersion++
                    stateVersion++
                    updatedAtMs = now
                    sender.lastSeenMs = now

                    syncTrackTimerLocked()
                    broadcastLocked(
                        JSONObject()
                            .put("type", "PLAYBACK_UPDATED")
                            .put("playback", encodePlaybackLocked())
                            .put("currentIndex", currentIndex)
                            .put("stateVersion", stateVersion)
                            .put("playbackStateVersion", playbackStateVersion)
                            .put("actorParticipantId", sender.participantId)
                            .put("serverTimeMs", now),
                        requestId = requestId,
                    )
                }

                "SEEK" -> {
                    if (sender.participantId != hostId && sender.role != "cohost") {
                        sendErrorLocked(active.socket, "host_only", "Only the host or a co-host can seek.", now, requestId)
                        return@withLock
                    }
                    if (obj.has("expectedStateVersion") && obj.optLong("expectedStateVersion") != stateVersion) {
                        sendErrorLocked(active.socket, "stale_state_version", "Playback state updated elsewhere.", now, requestId)
                        return@withLock
                    }
                    val expectedPlaybackVer = obj.optLong("expectedPlaybackStateVersion", -1L).takeIf { it > 0L }
                    if (expectedPlaybackVer != null && expectedPlaybackVer != playbackStateVersion) {
                        sendErrorLocked(active.socket, "stale_state_version", "Playback state updated elsewhere.", now, requestId)
                        return@withLock
                    }
                    if (currentIndex == -1 && queue.isNotEmpty()) {
                        currentIndex = 0
                    }
                    val currentTrack = queue.getOrNull(currentIndex)?.track ?: run {
                        sendErrorLocked(active.socket, "no_track", "Queue is empty.", now, requestId)
                        return@withLock
                    }
                    val reqPos = clampPosition(obj.optLong("positionMs", 0L), currentTrack)
                    val connectedCount = connectedIdsLocked().size
                    val leadMs = if (isPlaying && connectedCount > 1) 800L else 0L
                    basePositionMs = reqPos
                    anchorTimeMs = if (leadMs > 0L) now + leadMs else now
                    scheduledStartAtMs = if (leadMs > 0L) now + leadMs else 0L
                    barrierActive = false
                    readyBarrier.clear()
                    barrierTimerJob?.cancel()
                    playbackCommandId = UUID.randomUUID().toString()
                    playbackStateVersion++
                    stateVersion++
                    updatedAtMs = now
                    sender.lastSeenMs = now

                    syncTrackTimerLocked()
                    broadcastLocked(
                        JSONObject()
                            .put("type", "PLAYBACK_UPDATED")
                            .put("playback", encodePlaybackLocked())
                            .put("currentIndex", currentIndex)
                            .put("stateVersion", stateVersion)
                            .put("playbackStateVersion", playbackStateVersion)
                            .put("actorParticipantId", sender.participantId)
                            .put("serverTimeMs", now),
                        requestId = requestId,
                    )
                }

                "TRACK_CHANGED" -> {
                    if (sender.participantId != hostId && sender.role != "cohost") {
                        sendErrorLocked(active.socket, "host_only", "Only the host or a co-host can select tracks.", now, requestId)
                        return@withLock
                    }
                    if (obj.has("expectedStateVersion") && obj.optLong("expectedStateVersion") != stateVersion) {
                        sendErrorLocked(active.socket, "stale_state_version", "State version conflict.", now, requestId)
                        return@withLock
                    }
                    val expectedPlaybackVer = obj.optLong("expectedPlaybackStateVersion", -1L).takeIf { it > 0L }
                    if (expectedPlaybackVer != null && expectedPlaybackVer != playbackStateVersion) {
                        sendErrorLocked(active.socket, "stale_state_version", "State version conflict.", now, requestId)
                        return@withLock
                    }
                    val targetIndex = obj.optInt("currentIndex", -1)
                    if (targetIndex !in queue.indices) {
                        sendErrorLocked(active.socket, "invalid_index", "Track index out of range.", now, requestId)
                        return@withLock
                    }
                    val targetPlay = if (obj.has("isPlaying")) obj.optBoolean("isPlaying", true) else true
                    val startPos = clampPosition(obj.optLong("positionMs", 0L), queue[targetIndex].track)
                    selectTrackInternalLocked(
                        nextIndex = targetIndex,
                        play = targetPlay,
                        positionMs = startPos,
                        actorId = sender.participantId,
                        reason = "host_select",
                        now = now,
                        requestId = requestId,
                    )
                }

                "PLAYBACK_READY" -> {
                    if (!barrierActive || !isPlaying) return@withLock
                    val trackId = obj.optString("trackId")
                    val currentTrack = queue.getOrNull(currentIndex)?.track ?: return@withLock
                    if (trackId != currentTrack.id) return@withLock
                    val ver = obj.optLong("playbackStateVersion", 0L)
                    if (ver > 0L && ver != playbackStateVersion) return@withLock

                    readyBarrier[sender.participantId] = ReadyEntry(
                        rttMs = obj.optLong("rttMs", 20L).coerceIn(0L, 5_000L),
                        positionMs = clampPosition(obj.optLong("positionMs", basePositionMs), currentTrack),
                        skipped = obj.optBoolean("skipped", false),
                    )
                    sender.playbackStatus = "ready"
                    sender.statusTrackId = currentTrack.id
                    sender.lastSeenMs = now
                    tryReleaseBarrierLocked(now)
                }

                "HOST_SYNC_BEACON" -> {
                    if (sender.participantId != hostId) {
                        sendErrorLocked(active.socket, "host_only", "Only the host can publish playback anchors.", now, requestId)
                        return@withLock
                    }
                    val expectedPlaybackVer = obj.optLong("expectedPlaybackStateVersion", -1L).takeIf { it > 0L }
                    if ((expectedPlaybackVer != null && expectedPlaybackVer != playbackStateVersion) ||
                        !isPlaying ||
                        scheduledStartAtMs > now
                    ) {
                        return@withLock
                    }
                    val currentTrack = queue.getOrNull(currentIndex)?.track ?: return@withLock
                    if (obj.optString("trackId") != currentTrack.id) return@withLock

                    val clamped = clampPosition(obj.optLong("positionMs", 0L), currentTrack)
                    val oneWayLatency = obj.optLong("oneWayLatencyMs", 0L).coerceIn(0L, 2_000L)
                    val hostServerTime = if (obj.has("hostServerTimeMs")) obj.optLong("hostServerTimeMs") else null
                    val nextAnchor = if (hostServerTime != null && kotlin.math.abs(now - hostServerTime) <= 2_500L) {
                        min(now, max(0L, max(now - 2_000L, hostServerTime)))
                    } else {
                        max(0L, now - oneWayLatency)
                    }
                    basePositionMs = clamped
                    anchorTimeMs = nextAnchor
                    scheduledStartAtMs = 0L
                    barrierActive = false
                    updatedAtMs = now
                    sender.lastSeenMs = now

                    syncTrackTimerLocked()
                    broadcastLocked(
                        JSONObject()
                            .put("type", "PLAYBACK_ANCHOR_SYNC")
                            .put("trackId", currentTrack.id)
                            .put("basePositionMs", clamped)
                            .put("anchorServerTimeMs", nextAnchor)
                            .put("playbackRate", playbackRate)
                            .put("playbackStateVersion", playbackStateVersion)
                            .put("serverTimeMs", now),
                        requestId = requestId,
                    )
                }

                "TRACK_ENDED_REPORT" -> {
                    if (!isPlaying) return@withLock
                    val trackIdx = obj.optInt("trackIndex", -1)
                    if (trackIdx != currentIndex || currentIndex !in queue.indices) return@withLock
                    val currentTrack = queue[currentIndex].track
                    if (obj.optString("trackId") != currentTrack.id) return@withLock
                    val livePos = computeLivePositionLocked(currentTrack, now)
                    if (sender.participantId != hostId && currentTrack.durationMs > 0L && livePos < currentTrack.durationMs - 2_000L) {
                        return@withLock
                    }
                    sender.lastSeenMs = now
                    advanceTrackAutomaticallyLocked(now, requestId)
                }

                "BUFFERING_STARTED", "BUFFERING_ENDED", "PLAYBACK_UNAVAILABLE" -> {
                    val trackId = obj.optString("trackId").take(JAM_MAX_TRACK_ID_LENGTH)
                    val nextStatus = when (type) {
                        "BUFFERING_STARTED" -> "buffering"
                        "PLAYBACK_UNAVAILABLE" -> "unavailable"
                        else -> "ready"
                    }
                    sender.playbackStatus = nextStatus
                    sender.statusTrackId = trackId
                    sender.lastSeenMs = now
                    broadcastLocked(
                        JSONObject()
                            .put("type", "PARTICIPANT_STATUS_UPDATED")
                            .put("participantId", sender.participantId)
                            .put("playbackStatus", nextStatus)
                            .put("statusTrackId", trackId)
                            .put("participants", encodeParticipantsLocked(connectedIdsLocked()))
                            .put("serverTimeMs", now),
                        requestId = requestId,
                    )
                    if (type == "PLAYBACK_UNAVAILABLE" && barrierActive) {
                        tryReleaseBarrierLocked(now)
                    }
                }

                "ADD_TO_QUEUE" -> {
                    val isRoomHost = sender.participantId == hostId || sender.role == "cohost"
                    if (!isRoomHost && !allowParticipantQueue) {
                        sendErrorLocked(active.socket, "queue_locked", "Only the host can edit the queue.", now, requestId)
                        return@withLock
                    }
                    if (obj.has("expectedQueueVersion") && obj.optLong("expectedQueueVersion") != queueVersion) {
                        sendErrorLocked(active.socket, "stale_queue_version", "Queue changed elsewhere.", now, requestId)
                        return@withLock
                    }
                    val tracksJson = obj.optJSONArray("tracks") ?: JSONArray()
                    val parsed = ArrayList<JamTrack>(tracksJson.length())
                    for (i in 0 until tracksJson.length()) {
                        val t = parseIncomingTrack(tracksJson.optJSONObject(i)) ?: run {
                            sendErrorLocked(active.socket, "invalid_track", "track.durationMs must be an integer between 0 and 86400000.", now, requestId)
                            return@withLock
                        }
                        parsed += t
                    }
                    if (parsed.isEmpty()) return@withLock
                    if (queue.size + parsed.size > maxQueueItems) {
                        sendErrorLocked(active.socket, "queue_limit_reached", "Shared queue limit ($maxQueueItems) reached.", now, requestId)
                        return@withLock
                    }
                    val insertNext = obj.optBoolean("insertNext", false)
                    val newItems = parsed.map { t ->
                        JamQueueItem(
                            itemId = "qi_${UUID.randomUUID().toString().replace("-", "").take(14)}",
                            track = t,
                            addedById = sender.participantId,
                            addedByName = sender.displayName,
                            addedAtMs = now,
                        )
                    }
                    if (insertNext && currentIndex in queue.indices) {
                        queue.addAll(currentIndex + 1, newItems)
                    } else {
                        queue.addAll(newItems)
                    }
                    if (currentIndex == -1 && queue.isNotEmpty()) {
                        currentIndex = 0
                    }
                    queueVersion++
                    stateVersion++
                    updatedAtMs = now
                    sender.lastSeenMs = now
                    val activeTrack = queue.getOrNull(currentIndex)?.track
                    broadcastLocked(
                        JSONObject()
                            .put("type", "QUEUE_UPDATED")
                            .put("queue", encodeQueueLocked())
                            .put("currentIndex", currentIndex)
                            .apply { if (activeTrack != null) put("currentTrack", encodeTrack(activeTrack)) }
                            .put("queueVersion", queueVersion)
                            .put("stateVersion", stateVersion)
                            .put("actorParticipantId", sender.participantId)
                            .put("serverTimeMs", now),
                        requestId = requestId,
                    )
                }

                "REMOVE_FROM_QUEUE" -> {
                    val isRoomHost = sender.participantId == hostId || sender.role == "cohost"
                    if (!isRoomHost && !allowParticipantQueue) {
                        sendErrorLocked(active.socket, "queue_locked", "Only the host can edit the queue.", now, requestId)
                        return@withLock
                    }
                    if (obj.has("expectedQueueVersion") && obj.optLong("expectedQueueVersion") != queueVersion) {
                        sendErrorLocked(active.socket, "stale_queue_version", "Queue changed elsewhere.", now, requestId)
                        return@withLock
                    }
                    val itemId = obj.optString("itemId")
                    val idx = queue.indexOfFirst { it.itemId == itemId }
                    if (idx < 0) {
                        sendErrorLocked(active.socket, "target_not_found", "Queue item not found.", now, requestId)
                        return@withLock
                    }
                    queue.removeAt(idx)
                    var trackChanged = false
                    if (idx < currentIndex) {
                        currentIndex--
                    } else if (idx == currentIndex) {
                        trackChanged = true
                        skipVotes.clear()
                        readyBarrier.clear()
                        barrierTimerJob?.cancel()
                        barrierTimerJob = null
                        basePositionMs = 0L
                        anchorTimeMs = now
                        scheduledStartAtMs = 0L
                        barrierActive = false
                        playbackCommandId = UUID.randomUUID().toString()
                        playbackStateVersion++
                        if (idx < queue.size) {
                            currentIndex = idx
                        } else {
                            currentIndex = -1
                            isPlaying = false
                        }
                    }
                    queueVersion++
                    stateVersion++
                    updatedAtMs = now
                    sender.lastSeenMs = now
                    syncTrackTimerLocked()
                    val activeTrack = queue.getOrNull(currentIndex)?.track
                    broadcastLocked(
                        JSONObject()
                            .put("type", "QUEUE_UPDATED")
                            .put("queue", encodeQueueLocked())
                            .put("currentIndex", currentIndex)
                            .apply { if (activeTrack != null) put("currentTrack", encodeTrack(activeTrack)) }
                            .put("queueVersion", queueVersion)
                            .put("stateVersion", stateVersion)
                            .put("playback", encodePlaybackLocked())
                            .put("actorParticipantId", sender.participantId)
                            .put("serverTimeMs", now),
                        requestId = requestId,
                    )
                    if (trackChanged) {
                        broadcastLocked(
                            JSONObject()
                                .put("type", "TRACK_CHANGED")
                                .put("currentIndex", currentIndex)
                                .apply { if (activeTrack != null) put("currentTrack", encodeTrack(activeTrack)) }
                                .put("playback", encodePlaybackLocked())
                                .put("stateVersion", stateVersion)
                                .put("playbackStateVersion", playbackStateVersion)
                                .put("reason", "queue_removed")
                                .put("actorParticipantId", sender.participantId)
                                .put("serverTimeMs", now),
                            requestId = requestId,
                        )
                    }
                }

                "REORDER_QUEUE" -> {
                    val isRoomHost = sender.participantId == hostId || sender.role == "cohost"
                    if (!isRoomHost && !allowParticipantQueue) {
                        sendErrorLocked(active.socket, "queue_locked", "Only the host can reorder the queue.", now, requestId)
                        return@withLock
                    }
                    if (obj.has("expectedQueueVersion") && obj.optLong("expectedQueueVersion") != queueVersion) {
                        sendErrorLocked(active.socket, "stale_queue_version", "Queue changed elsewhere.", now, requestId)
                        return@withLock
                    }
                    val from = obj.optInt("fromIndex", -1)
                    val to = obj.optInt("toIndex", -1)
                    if (from !in queue.indices || to !in queue.indices || from == to) return@withLock
                    val currentItemId = queue.getOrNull(currentIndex)?.itemId
                    val moved = queue.removeAt(from)
                    queue.add(to, moved)
                    if (currentItemId != null) {
                        currentIndex = queue.indexOfFirst { it.itemId == currentItemId }
                    }
                    queueVersion++
                    stateVersion++
                    updatedAtMs = now
                    broadcastLocked(
                        JSONObject()
                            .put("type", "QUEUE_UPDATED")
                            .put("queue", encodeQueueLocked())
                            .put("currentIndex", currentIndex)
                            .put("queueVersion", queueVersion)
                            .put("stateVersion", stateVersion)
                            .put("actorParticipantId", sender.participantId)
                            .put("serverTimeMs", now),
                        requestId = requestId,
                    )
                }

                "SET_OPEN_ROOM" -> {
                    if (sender.participantId != hostId) {
                        sendErrorLocked(active.socket, "host_only", "Only the host can change room access.", now, requestId)
                        return@withLock
                    }
                    openRoom = obj.optBoolean("openRoom", openRoom)
                    joinSecret = if (openRoom) "" else if (joinSecret.isBlank()) randomSecret(12) else joinSecret
                    stateVersion++
                    pendingAccessUpdate = Triple(roomCode, openRoom, joinSecret)
                    broadcastLocked(
                        JSONObject()
                            .put("type", "ROOM_SNAPSHOT")
                            .put("seq", nextBroadcastSeqLocked())
                            .put("serverTimeMs", now)
                            .put("room", encodeSnapshot(buildSnapshotLocked(now))),
                    )
                }
                "CLEAR_QUEUE" -> {
                    if (sender.participantId != hostId) {
                        sendErrorLocked(active.socket, "host_only", "Only the host can clear the queue.", now, requestId)
                        return@withLock
                    }
                    if (obj.has("expectedQueueVersion") && obj.optLong("expectedQueueVersion") != queueVersion) {
                        sendErrorLocked(active.socket, "stale_queue_version", "Queue changed elsewhere.", now, requestId)
                        return@withLock
                    }
                    val keepCurrent = obj.optBoolean("keepCurrent", true)
                    val activeItem = queue.getOrNull(currentIndex)
                    if (keepCurrent && activeItem != null) {
                        queue.clear()
                        queue.add(activeItem)
                        currentIndex = 0
                        queueVersion++
                        stateVersion++
                        updatedAtMs = now
                        sender.lastSeenMs = now
                        broadcastLocked(
                            JSONObject()
                                .put("type", "QUEUE_UPDATED")
                                .put("queue", encodeQueueLocked())
                                .put("currentIndex", currentIndex)
                                .put("currentTrack", encodeTrack(activeItem.track))
                                .put("queueVersion", queueVersion)
                                .put("stateVersion", stateVersion)
                                .put("actorParticipantId", sender.participantId)
                                .put("serverTimeMs", now),
                            requestId = requestId,
                        )
                    } else {
                        queue.clear()
                        skipVotes.clear()
                        readyBarrier.clear()
                        barrierTimerJob?.cancel()
                        trackAdvanceJob?.cancel()
                        currentIndex = -1
                        isPlaying = false
                        basePositionMs = 0L
                        anchorTimeMs = now
                        scheduledStartAtMs = 0L
                        barrierActive = false
                        queueVersion++
                        playbackStateVersion++
                        stateVersion++
                        updatedAtMs = now
                        broadcastLocked(
                            JSONObject()
                                .put("type", "QUEUE_CLEARED")
                                .put("queueVersion", queueVersion)
                                .put("stateVersion", stateVersion)
                                .put("actorParticipantId", sender.participantId)
                                .put("serverTimeMs", now),
                            requestId = requestId,
                        )
                    }
                }

                "VOTE_SKIP" -> {
                    if (obj.has("expectedStateVersion") && obj.optLong("expectedStateVersion") != stateVersion) {
                        sendErrorLocked(active.socket, "stale_state_version", "Room state changed elsewhere.", now, requestId)
                        return@withLock
                    }
                    if (currentIndex !in queue.indices) return@withLock
                    if (sender.participantId == hostId || sender.role == "cohost") {
                        advanceTrackAutomaticallyLocked(now, requestId)
                        return@withLock
                    }
                    if (!allowParticipantSkip) {
                        sendErrorLocked(active.socket, "host_only", "Only the host or a co-host can skip the current track.", now, requestId)
                        return@withLock
                    }
                    if (!skipVotes.add(sender.participantId)) {
                        skipVotes.remove(sender.participantId)
                    }
                    val required = ((connectedIdsLocked().size.coerceAtLeast(1) * 4) + 4) / 5
                    if (skipVotes.size >= required) {
                        advanceTrackAutomaticallyLocked(now, requestId)
                    } else {
                        stateVersion++
                        playbackStateVersion++
                        updatedAtMs = now
                        sender.lastSeenMs = now
                        broadcastLocked(
                            JSONObject()
                                .put("type", "PLAYBACK_UPDATED")
                                .put("playback", encodePlaybackLocked())
                                .put("currentIndex", currentIndex)
                                .put("stateVersion", stateVersion)
                                .put("playbackStateVersion", playbackStateVersion)
                                .put("actorParticipantId", sender.participantId)
                                .put("serverTimeMs", now),
                            requestId = requestId,
                        )
                    }
                }

                "UPDATE_PERMISSIONS" -> {
                    if (sender.participantId != hostId) {
                        sendErrorLocked(active.socket, "host_only", "Only the host can update permissions.", now, requestId)
                        return@withLock
                    }
                    if (obj.has("expectedStateVersion") && obj.optLong("expectedStateVersion") != stateVersion) {
                        sendErrorLocked(active.socket, "stale_state_version", "Room state changed elsewhere.", now, requestId)
                        return@withLock
                    }
                    if (obj.has("allowParticipantQueue")) allowParticipantQueue = obj.optBoolean("allowParticipantQueue", true)
                    if (obj.has("allowParticipantSkip")) allowParticipantSkip = obj.optBoolean("allowParticipantSkip", true)
                    stateVersion++
                    updatedAtMs = now
                    broadcastLocked(
                        JSONObject()
                            .put("type", "PERMISSIONS_UPDATED")
                            .put("permissions", encodePermissionsLocked())
                            .put("stateVersion", stateVersion)
                            .put("actorParticipantId", sender.participantId)
                            .put("serverTimeMs", now),
                        requestId = requestId,
                    )
                }

                "KICK_PARTICIPANT" -> {
                    if (sender.participantId != hostId) {
                        sendErrorLocked(active.socket, "host_only", "Only the host can remove participants.", now, requestId)
                        return@withLock
                    }
                    if (obj.has("expectedStateVersion") && obj.optLong("expectedStateVersion") != stateVersion) {
                        sendErrorLocked(active.socket, "stale_state_version", "Room state changed elsewhere.", now, requestId)
                        return@withLock
                    }
                    val targetId = obj.optString("targetParticipantId")
                    if (targetId == hostId || !participants.containsKey(targetId)) return@withLock
                    handleParticipantLeavingLocked(targetId, reason = "kicked", now = now)
                }

                "TRANSFER_HOST" -> {
                    // Explicitly disabled in Local Jam V1: Host phone owns the embedded WebSocket server.
                    sendErrorLocked(
                        active.socket,
                        "host_transfer_disabled_local",
                        "Host transfer is disabled while hosting a Local Jam.",
                        now,
                        requestId,
                    )
                }

                "SET_COHOST" -> {
                    if (sender.participantId != hostId) {
                        sendErrorLocked(active.socket, "host_only", "Only the host can manage co-hosts.", now, requestId)
                        return@withLock
                    }
                    if (obj.has("expectedStateVersion") && obj.optLong("expectedStateVersion") != stateVersion) {
                        sendErrorLocked(active.socket, "stale_state_version", "Room state changed elsewhere.", now, requestId)
                        return@withLock
                    }
                    val targetId = obj.optString("targetParticipantId")
                    if (targetId.isBlank() || targetId == hostId) {
                        sendErrorLocked(active.socket, "invalid_message", "The host cannot change their own role.", now, requestId)
                        return@withLock
                    }
                    val target = participants[targetId]
                    if (target == null) {
                        sendErrorLocked(active.socket, "target_not_found", "Participant not found.", now, requestId)
                        return@withLock
                    }
                    val enabled = obj.optBoolean("enabled", false)
                    val nextRole = if (enabled) "cohost" else "participant"
                    if (target.role == nextRole) return@withLock
                    target.role = nextRole
                    val nextStateVersion = bumpStateVersionLocked(now)
                    broadcastLocked(
                        JSONObject()
                            .put("type", "PARTICIPANT_ROLE_UPDATED")
                            .put("targetParticipantId", targetId)
                            .put("role", nextRole)
                            .put("participants", encodeParticipantsLocked(connectedIdsLocked()))
                            .put("stateVersion", nextStateVersion)
                            .put("serverTimeMs", now),
                        requestId = requestId,
                    )
                }

                "LEAVE_ROOM" -> {
                    handleParticipantLeavingLocked(sender.participantId, reason = "left", now = now)
                }

                "CLOSE_ROOM" -> {
                    if (sender.participantId != hostId) {
                        sendErrorLocked(active.socket, "host_only", "Only the host can close the Jam room.", now, requestId)
                        return@withLock
                    }
                    closeRoomLocked(now)
                }
            }
        }
        pendingAccessUpdate?.let { (code, isOpen, secret) ->
            onOpenRoomChanged(code, isOpen, secret)
        }
    }

    suspend fun shutdown() {
        val pendingClose = lock.withLock {
            if (roomActive && !roomClosed) {
                closeRoomLocked(clockNowMs())
            } else {
                closeDispatchJob
            }
        }
        if (pendingClose != null) {
            withTimeoutOrNull(600L) {
                pendingClose.join()
            }
        }
        lock.withLock {
            resetState()
        }
    }

    private fun closeRoomLocked(now: Long): Job {
        roomClosed = true
        roomActive = false
        isPlaying = false
        barrierActive = false
        trackAdvanceJob?.cancel()
        barrierTimerJob?.cancel()
        val msg = JSONObject()
            .put("type", "ROOM_CLOSED")
            .put("roomCode", roomCode)
            .put("reason", "host_closed")
            .put("stateVersion", ++stateVersion)
            .put("serverTimeMs", now)
            .toString()
        val sockets = activeSockets.values.toList()
        activeSockets.clear()
        sockets.forEach { entry ->
            entry.outbound.trySend(msg)
            entry.outbound.close()
        }
        val job = scope.launch {
            coroutineScope {
                sockets.forEach { entry ->
                    launch {
                        withTimeoutOrNull(500L) { entry.writerJob.join() }
                        runCatching { entry.socket.close(4000, "Room closed") }
                    }
                }
            }
        }
        closeDispatchJob = job
        return job
    }

    private fun handleParticipantLeavingLocked(participantId: String, reason: String, now: Long) {
        if (participantId == hostId) {
            closeRoomLocked(now)
            return
        }
        val removed = participants.remove(participantId) ?: return
        tokenToParticipant.remove(removed.token)
        readyBarrier.remove(participantId)
        skipVotes.remove(participantId)
        val kickedSockets = activeSockets.filterValues { it.participantId == participantId }.keys.toList()
            .mapNotNull { activeSockets.remove(it) }
        kickedSockets.forEach { it.outbound.close() }
        val connectedIds = connectedIdsLocked()
        val event = JSONObject()
            .put("type", "PARTICIPANT_LEFT")
            .put("participantId", participantId)
            .put("reason", reason)
            .put("participants", encodeParticipantsLocked(connectedIds))
            .put("stateVersion", bumpStateVersionLocked(now))
            .put("serverTimeMs", now)
        broadcastLocked(event)
        if (barrierActive) {
            tryReleaseBarrierLocked(now)
        }
        scope.launch {
            val closeCode = if (reason == "kicked") 4003 else 1000
            kickedSockets.forEach { entry ->
                withTimeoutOrNull(300L) { entry.writerJob.join() }
                runCatching { entry.socket.close(closeCode, reason) }
            }
        }
    }

    private fun selectTrackInternalLocked(
        nextIndex: Int,
        play: Boolean,
        positionMs: Long,
        actorId: String?,
        reason: String,
        now: Long,
        requestId: String?,
    ) {
        val track = queue[nextIndex].track
        currentIndex = nextIndex
        isPlaying = play
        basePositionMs = positionMs
        playbackCommandId = UUID.randomUUID().toString()
        playbackStateVersion++
        stateVersion++
        updatedAtMs = now
        skipVotes.clear()
        readyBarrier.clear()
        barrierTimerJob?.cancel()

        val connectedIds = connectedIdsLocked()
        val useBarrier = play && connectedIds.size > 1
        if (useBarrier) {
            barrierActive = true
            scheduledStartAtMs = now + barrierTimeoutMs + 1_200L
            anchorTimeMs = scheduledStartAtMs
            for (pid in connectedIds) {
                participants[pid]?.let {
                    it.playbackStatus = "buffering"
                    it.statusTrackId = track.id
                }
            }
            val capturedVer = playbackStateVersion
            barrierTimerJob = scope.launch {
                delay(barrierTimeoutMs)
                lock.withLock {
                    if (roomActive && !roomClosed && barrierActive && playbackStateVersion == capturedVer) {
                        releaseBarrierNowLocked(clockNowMs())
                    }
                }
            }
        } else {
            barrierActive = false
            scheduledStartAtMs = 0L
            anchorTimeMs = now
        }

        syncTrackTimerLocked()
        broadcastLocked(
            JSONObject()
                .put("type", "TRACK_CHANGED")
                .put("currentIndex", currentIndex)
                .put("currentTrack", encodeTrack(track))
                .put("playback", encodePlaybackLocked())
                .put("stateVersion", stateVersion)
                .put("playbackStateVersion", playbackStateVersion)
                .put("reason", reason)
                .apply { if (actorId != null) put("actorParticipantId", actorId) }
                .put("serverTimeMs", now),
            requestId = requestId,
        )
    }

    private fun tryReleaseBarrierLocked(now: Long) {
        if (!barrierActive || !isPlaying) return
        val connectedIds = connectedIdsLocked()
        if (connectedIds.isEmpty()) return
        val allAccounted = connectedIds.all { pid ->
            readyBarrier.containsKey(pid) || participants[pid]?.playbackStatus == "unavailable"
        }
        if (allAccounted) {
            releaseBarrierNowLocked(now)
        }
    }

    private fun releaseBarrierNowLocked(now: Long) {
        barrierTimerJob?.cancel()
        barrierTimerJob = null
        if (!barrierActive || !isPlaying) return
        val currentTrack = queue.getOrNull(currentIndex)?.track ?: return
        val activeRtts = readyBarrier.values.filter { !it.skipped }.map { it.rttMs }
        val maxHalfRtt = ((activeRtts.maxOrNull() ?: 40L) / 2L).coerceIn(15L, 260L)
        val leadMs = (barrierScheduledLeadMs + maxHalfRtt).coerceIn(scheduledLeadMinMs, scheduledLeadMaxMs)
        val goAt = now + leadMs

        barrierActive = false
        scheduledStartAtMs = goAt
        anchorTimeMs = goAt
        updatedAtMs = now
        syncTrackTimerLocked()

        val readyIds = JSONArray().apply { readyBarrier.keys.forEach { put(it) } }
        broadcastLocked(
            JSONObject()
                .put("type", "PLAYBACK_GO")
                .put("trackId", currentTrack.id)
                .put("basePositionMs", basePositionMs)
                .put("anchorServerTimeMs", goAt)
                .put("playbackRate", playbackRate)
                .put("scheduledStartAtMs", goAt)
                .put("playbackStateVersion", playbackStateVersion)
                .put("readyParticipantIds", readyIds)
                .put("serverTimeMs", now),
        )
    }

    private fun advanceTrackAutomaticallyLocked(now: Long, requestId: String? = null) {
        if (currentIndex + 1 < queue.size) {
            selectTrackInternalLocked(
                nextIndex = currentIndex + 1,
                play = true,
                positionMs = 0L,
                actorId = null,
                reason = "track_ended",
                now = now,
                requestId = requestId,
            )
            return
        }
        val lastTrack = queue.getOrNull(currentIndex)?.track
        isPlaying = false
        basePositionMs = lastTrack?.durationMs ?: basePositionMs
        anchorTimeMs = now
        scheduledStartAtMs = 0L
        barrierActive = false
        barrierTimerJob?.cancel()
        trackAdvanceJob?.cancel()
        playbackCommandId = UUID.randomUUID().toString()
        playbackStateVersion++
        stateVersion++
        updatedAtMs = now
        broadcastLocked(
            JSONObject()
                .put("type", "PLAYBACK_UPDATED")
                .put("playback", encodePlaybackLocked())
                .put("currentIndex", currentIndex)
                .put("stateVersion", stateVersion)
                .put("playbackStateVersion", playbackStateVersion)
                .put("serverTimeMs", now),
            requestId = requestId,
        )
    }

    private fun syncTrackTimerLocked() {
        trackAdvanceJob?.cancel()
        if (!roomActive || roomClosed || !isPlaying || currentIndex !in queue.indices) return
        val currentTrack = queue[currentIndex].track
        if (currentTrack.durationMs <= 0L) return
        val anchor = max(scheduledStartAtMs, anchorTimeMs)
        val remainingMs = max(0L, currentTrack.durationMs - basePositionMs)
        val rate = if (playbackRate > 0.0) playbackRate else 1.0
        val deadlineMs = anchor + ceil(remainingMs / rate).toLong() + 450L
        val delayMs = (deadlineMs - clockNowMs()).coerceAtLeast(50L)
        val expectedIdx = currentIndex
        val expectedPbVer = playbackStateVersion
        trackAdvanceJob = scope.launch {
            delay(delayMs)
            lock.withLock {
                if (roomActive && !roomClosed && isPlaying && currentIndex == expectedIdx && playbackStateVersion == expectedPbVer) {
                    advanceTrackAutomaticallyLocked(clockNowMs())
                }
            }
        }
    }

    private fun computeLivePositionLocked(track: JamTrack?, now: Long): Long {
        if (!isPlaying) return clampPosition(basePositionMs, track)
        if (scheduledStartAtMs > 0L && now < scheduledStartAtMs) return clampPosition(basePositionMs, track)
        val anchor = max(scheduledStartAtMs, anchorTimeMs)
        val elapsed = max(0L, ((now - anchor) * playbackRate).roundToLong())
        return clampPosition(basePositionMs + elapsed, track)
    }

    private fun authorizeHttpLocked(code: String, bearer: String): ParticipantRecord {
        if (!roomActive || roomClosed || code.trim().uppercase(Locale.ROOT) != roomCode) {
            throw LocalJamHttpException(404, "room_not_found", "Jam room not found.")
        }
        val pid = tokenToParticipant[bearer.trim()]
            ?: throw LocalJamHttpException(401, "unauthorized", "Invalid Jam session token.")
        return participants[pid] ?: throw LocalJamHttpException(401, "unauthorized", "Participant is not active.")
    }

    private fun issueTicketLocked(participantId: String, now: Long): WsTicketRecord {
        val monoNow = monotonicNowMs()
        wsTickets.entries.removeAll { it.value.expiresAtMonoMs <= monoNow }
        val ticket = randomSecret(28)
        val record = WsTicketRecord(
            ticket = ticket,
            participantId = participantId,
            expiresAtMs = now + 45_000L,
            expiresAtMonoMs = monoNow + 45_000L,
        )
        wsTickets[ticket] = record
        return record
    }

    private fun connectedIdsLocked(): Set<String> =
        activeSockets.values.mapTo(HashSet()) { it.participantId }

    private fun bumpStateVersionLocked(now: Long): Long {
        stateVersion++
        updatedAtMs = now
        return stateVersion
    }

    private fun nextBroadcastSeqLocked(): Long {
        eventSeq++
        return eventSeq
    }

    private fun buildSnapshotLocked(now: Long): JamRoomSnapshot {
        val connectedIds = connectedIdsLocked()
        return JamRoomSnapshot(
            protocolVersion = 2,
            roomCode = roomCode,
            hostId = hostId,
            participants = participants.values.map { p ->
                JamParticipant(
                    participantId = p.participantId,
                    displayName = p.displayName,
                    role = p.role,
                    connected = p.participantId in connectedIds,
                    joinedAtMs = p.joinedAtMs,
                    lastSeenMs = p.lastSeenMs,
                    playbackStatus = p.playbackStatus,
                    statusTrackId = p.statusTrackId,
                )
            },
            currentTrack = queue.getOrNull(currentIndex)?.track,
            playback = JamPlayback(
                isPlaying = isPlaying,
                basePositionMs = basePositionMs,
                anchorServerTimeMs = anchorTimeMs,
                playbackRate = playbackRate,
                scheduledStartAtMs = scheduledStartAtMs,
                barrierActive = barrierActive,
                playbackStateVersion = playbackStateVersion,
                playbackCommandId = playbackCommandId,
                skipVotes = skipVotes.toList(),
                skipVotesRequired = max(1, (connectedIds.size.coerceAtLeast(1) * 4 + 4) / 5),
            ),
            queue = queue.toList(),
            currentIndex = currentIndex,
            stateVersion = stateVersion,
            playbackStateVersion = playbackStateVersion,
            queueVersion = queueVersion,
            seq = eventSeq,
            serverTimeMs = now,
            permissions = JamPermissions(allowParticipantQueue, allowParticipantSkip),
            lifecycle = JamLifecycle(
                status = if (roomClosed || !roomActive) "closed" else "active",
                createdAtMs = createdAtMs,
                updatedAtMs = updatedAtMs,
                maxParticipants = maxParticipants,
            ),
        )
    }

    private fun broadcastLocked(jsonObj: JSONObject, excludeConnId: String? = null, requestId: String? = null) {
        if (!jsonObj.has("seq")) jsonObj.put("seq", nextBroadcastSeqLocked())
        if (requestId != null && !jsonObj.has("requestId")) jsonObj.put("requestId", requestId)
        val payload = jsonObj.toString()
        activeSockets.values
            .filter { it.socket.connectionId != excludeConnId }
            .forEach { it.outbound.trySend(payload) }
    }

    private fun sendToConnection(socket: LocalJamClientSocket, payload: String) {
        val active = activeSockets[socket.connectionId]
        if (active != null) {
            active.outbound.trySend(payload)
        } else {
            scope.launch { runCatching { socket.sendText(payload) } }
        }
    }

    private fun sendErrorLocked(
        socket: LocalJamClientSocket,
        code: String,
        message: String,
        now: Long,
        requestId: String?,
    ) {
        val err = JSONObject()
            .put("type", "ERROR")
            .put("code", code)
            .put("message", message)
            .put("stateVersion", stateVersion)
            .put("queueVersion", queueVersion)
            .put("serverTimeMs", now)
        if (requestId != null) err.put("requestId", requestId)
        sendToConnection(socket, err.toString())
    }

    private suspend fun sendErrorSingle(connectionId: String, code: String, message: String) {
        val active = lock.withLock { activeSockets[connectionId] } ?: return
        val err = JSONObject()
            .put("type", "ERROR")
            .put("code", code)
            .put("message", message)
            .put("serverTimeMs", clockNowMs())
            .toString()
        active.outbound.trySend(err)
    }

    private fun encodeSnapshot(s: JamRoomSnapshot): JSONObject = JSONObject()
        .put("protocolVersion", s.protocolVersion)
        .put("roomCode", s.roomCode)
        .put("hostId", s.hostId)
        .put("participants", JSONArray().apply { s.participants.forEach { put(encodeParticipantSnapshot(it)) } })
        .apply { if (s.currentTrack != null) put("currentTrack", encodeTrack(s.currentTrack)) }
        .put("playback", encodePlaybackSnapshot(s.playback))
        .put("queue", JSONArray().apply { s.queue.forEach { put(encodeQueueItem(it)) } })
        .put("currentIndex", s.currentIndex)
        .put("stateVersion", s.stateVersion)
        .put("playbackStateVersion", s.playbackStateVersion)
        .put("queueVersion", s.queueVersion)
        .put("seq", s.seq)
        .put("serverTimeMs", s.serverTimeMs)
        .put("permissions", JSONObject()
            .put("allowParticipantQueue", s.permissions.allowParticipantQueue)
            .put("allowParticipantSkip", s.permissions.allowParticipantSkip))
        .put("lifecycle", JSONObject()
            .put("status", s.lifecycle.status)
            .put("createdAtMs", s.lifecycle.createdAtMs)
            .put("updatedAtMs", s.lifecycle.updatedAtMs)
            .put("maxParticipants", s.lifecycle.maxParticipants))

    private fun encodeParticipant(p: ParticipantRecord, isConnected: Boolean): JSONObject = JSONObject()
        .put("participantId", p.participantId)
        .put("displayName", p.displayName)
        .put("role", p.role)
        .put("connected", isConnected)
        .put("joinedAtMs", p.joinedAtMs)
        .put("lastSeenMs", p.lastSeenMs)
        .put("playbackStatus", p.playbackStatus)
        .apply { if (p.statusTrackId != null) put("statusTrackId", p.statusTrackId) }

    private fun encodeParticipantSnapshot(p: JamParticipant): JSONObject = JSONObject()
        .put("participantId", p.participantId)
        .put("displayName", p.displayName)
        .put("role", p.role)
        .put("connected", p.connected)
        .put("joinedAtMs", p.joinedAtMs)
        .put("lastSeenMs", p.lastSeenMs)
        .put("playbackStatus", p.playbackStatus)
        .apply { if (p.statusTrackId != null) put("statusTrackId", p.statusTrackId) }

    private fun encodeParticipantsLocked(connectedIds: Set<String>): JSONArray = JSONArray().apply {
        participants.values.forEach { put(encodeParticipant(it, it.participantId in connectedIds)) }
    }

    private fun encodeTrack(t: JamTrack): JSONObject = JSONObject()
        .put("id", t.id)
        .put("source", t.source)
        .put("title", t.title)
        .put("artist", t.artist)
        .put("durationMs", t.durationMs)
        .apply {
            if (!t.album.isNullOrBlank()) put("album", t.album)
            if (!t.artworkUrl.isNullOrBlank()) put("artworkUrl", t.artworkUrl)
        }

    private fun encodeQueueItem(item: JamQueueItem): JSONObject = JSONObject()
        .put("itemId", item.itemId)
        .put("track", encodeTrack(item.track))
        .put("addedById", item.addedById)
        .put("addedByName", item.addedByName)
        .put("addedAtMs", item.addedAtMs)

    private fun encodeQueueLocked(): JSONArray = JSONArray().apply {
        queue.forEach { put(encodeQueueItem(it)) }
    }

    private fun encodePlaybackLocked(): JSONObject = JSONObject()
        .put("isPlaying", isPlaying)
        .put("basePositionMs", basePositionMs)
        .put("anchorServerTimeMs", anchorTimeMs)
        .put("playbackRate", playbackRate)
        .put("scheduledStartAtMs", scheduledStartAtMs)
        .put("barrierActive", barrierActive)
        .put("playbackStateVersion", playbackStateVersion)
        .apply { if (playbackCommandId != null) put("playbackCommandId", playbackCommandId) }
        .put("skipVotes", JSONArray().apply { skipVotes.forEach { put(it) } })
        .put("skipVotesRequired", max(1, (connectedIdsLocked().size.coerceAtLeast(1) * 4 + 4) / 5))

    private fun encodePlaybackSnapshot(p: JamPlayback): JSONObject = JSONObject()
        .put("isPlaying", p.isPlaying)
        .put("basePositionMs", p.basePositionMs)
        .put("anchorServerTimeMs", p.anchorServerTimeMs)
        .put("playbackRate", p.playbackRate)
        .put("scheduledStartAtMs", p.scheduledStartAtMs)
        .put("barrierActive", p.barrierActive)
        .put("playbackStateVersion", p.playbackStateVersion)
        .apply { if (p.playbackCommandId != null) put("playbackCommandId", p.playbackCommandId) }
        .put("skipVotes", JSONArray().apply { p.skipVotes.forEach { put(it) } })
        .put("skipVotesRequired", p.skipVotesRequired)

    private fun encodePermissionsLocked(): JSONObject = JSONObject()
        .put("allowParticipantQueue", allowParticipantQueue)
        .put("allowParticipantSkip", allowParticipantSkip)

    private fun parseIncomingTrack(obj: JSONObject?): JamTrack? {
        obj ?: return null
        val id = obj.optString("id").trim().takeIf { it.isNotEmpty() && it.length <= JAM_MAX_TRACK_ID_LENGTH } ?: return null
        val title = obj.optString("title").trim().takeIf { it.isNotEmpty() }?.take(JAM_MAX_TRACK_TEXT_LENGTH) ?: return null
        val artist = obj.optString("artist").trim().take(JAM_MAX_TRACK_TEXT_TEXT)
        val source = obj.optString("source").trim().ifBlank { "youtube" }
        val album = obj.optString("album").trim().take(JAM_MAX_TRACK_TEXT_LENGTH).takeIf { it.isNotBlank() }
        val artworkUrl = obj.optString("artworkUrl").trim().takeIf {
            it.isNotBlank() && it.length <= JAM_MAX_ARTWORK_URL_LENGTH && it.startsWith("https://", ignoreCase = true)
        }
        val rawDur = obj.opt("durationMs") as? Number ?: return null
        if (rawDur is Double || rawDur is Float) {
            val d = rawDur.toDouble()
            if (d.isNaN() || d.isInfinite() || d % 1.0 != 0.0) return null
        }
        val durationMs = rawDur.toLong()
        if (durationMs !in 0L..JAM_MAX_TRACK_DURATION_MS) return null
        return JamTrack(
            id = id,
            source = source,
            title = title,
            artist = artist.ifBlank { "Unknown" },
            album = album,
            durationMs = durationMs,
            artworkUrl = artworkUrl,
        )
    }

    private fun clampPosition(posMs: Long, track: JamTrack?): Long {
        val nonNeg = max(0L, posMs)
        val dur = track?.durationMs ?: 0L
        return if (dur > 0L) min(nonNeg, dur) else nonNeg
    }

    private fun containsForbiddenField(value: Any?): Boolean = when (value) {
        is JSONObject -> value.keys().asSequence().any { key ->
            key.lowercase(Locale.ROOT) in FORBIDDEN_KEYS || containsForbiddenField(value.opt(key))
        }
        is JSONArray -> (0 until value.length()).any { idx -> containsForbiddenField(value.opt(idx)) }
        else -> false
    }

    private fun sanitizeDeviceId(raw: String): String =
        raw.trim().take(80).ifBlank { "android_${UUID.randomUUID()}" }

    private fun sanitizeDisplayName(raw: String): String =
        raw.trim().take(40).ifBlank { "Listener" }

    private fun generateRoomCode(): String {
        val sb = StringBuilder(6)
        repeat(6) { sb.append(ROOM_CODE_ALPHABET[random.nextInt(ROOM_CODE_ALPHABET.length)]) }
        return sb.toString()
    }

    private fun randomSecret(bytesLen: Int): String {
        val bytes = ByteArray(bytesLen)
        random.nextBytes(bytes)
        return LocalJamTls.sha256Hex(bytes)
    }

    private fun resetState() {
        trackAdvanceJob?.cancel()
        barrierTimerJob?.cancel()
        trackAdvanceJob = null
        barrierTimerJob = null
        closeDispatchJob = null
        roomActive = false
        roomClosed = false
        roomCode = ""
        joinSecret = ""
        openRoom = false
        hostId = ""
        isPlaying = false
        basePositionMs = 0L
        anchorTimeMs = 0L
        playbackRate = 1.0
        scheduledStartAtMs = 0L
        barrierActive = false
        playbackCommandId = null
        currentIndex = -1
        stateVersion = 1L
        playbackStateVersion = 1L
        queueVersion = 1L
        eventSeq = 1L
        allowParticipantQueue = true
        allowParticipantSkip = true
        participants.clear()
        tokenToParticipant.clear()
        wsTickets.clear()
        queue.clear()
        skipVotes.clear()
        readyBarrier.clear()
        seenRequestIds.clear()
        activeSockets.values.forEach {
            it.outbound.close()
            it.writerJob.cancel()
        }
        activeSockets.clear()
        wsRateWindows.clear()
    }

    private companion object {
        const val MAX_WS_BYTES = 64 * 1024
        const val JAM_MAX_TRACK_TEXT_TEXT = JAM_MAX_TRACK_TEXT_LENGTH
        const val ROOM_CODE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        val FORBIDDEN_KEYS = setOf(
            "streamurl", "audiobytes", "audiouri", "mediaurl", "mediauri",
            "cookie", "cookies", "accesstoken", "refreshtoken", "oauth", "secret",
        )
    }
}
