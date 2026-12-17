package app.lyra.music.data.jam

import app.lyra.music.R
import app.lyra.music.ui.viewmodel.JamViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

class LocalJamProtocolIntegrationTest {

    private lateinit var serverScope: CoroutineScope
    private lateinit var engine: LocalJamRoomEngine
    private lateinit var httpServer: LocalJamHttpServer
    private var clockMs: Long = 10_000L

    @Before
    fun setUp() {
        serverScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        clockMs = 10_000L
        engine = LocalJamRoomEngine(scope = serverScope, clockNowMs = { clockMs })
        httpServer = LocalJamHttpServer(engine)
    }

    @Test
    fun unauthenticatedRoomCreationCannotTakeOverHostAndConcurrentCreatesAreSerialized(): Unit = runBlocking {
        val port = httpServer.start(host = "127.0.0.1", requestedPort = 0)
        val client = LocalJamTls.createPinnedOkHttpClient(httpServer.tlsIdentity.fingerprintSha256Hex)
        val attempts = coroutineScope {
            (1..8).map { index -> async(Dispatchers.Default) {
                runCatching { engine.createRoom("device_$index", "Host $index") }
            } }.awaitAll()
        }
        val successful = attempts.mapNotNull { it.getOrNull() }
        assertEquals("Only one concurrent host session may be created", 1, successful.size)
        val hostSession = successful.single()
        val activeCode = engine.currentRoomCode
        val activeSecret = engine.currentJoinSecret

        val response = client.newCall(Request.Builder()
            .url("https://127.0.0.1:$port/api/jam/rooms")
            .post("{}".toRequestBody("application/json".toMediaType()))
            .build()).execute().use { it.code to it.body.string() }
        assertEquals(404, response.first)
        assertFalse(response.second.contains(hostSession.participantToken))
        assertFalse(response.second.contains(hostSession.wsTicket))
        assertEquals(activeCode, engine.currentRoomCode)
        assertEquals(activeSecret, engine.currentJoinSecret)
        assertTrue(attempts.count { it.isFailure } == 7)

        val health = pinnedClientCall(client, "https://127.0.0.1:$port/healthz", "GET", null, null)
        assertFalse(health.contains(activeCode.orEmpty()))
        assertFalse(health.contains(hostSession.participantToken))
        assertFalse(health.contains(hostSession.wsTicket))
        assertFalse(health.contains(activeSecret.orEmpty()))
        assertFalse(health.contains(httpServer.tlsIdentity.fingerprintSha256Hex))
        assertEquals(activeCode, engine.currentRoomCode)
    }

    @Test
    fun protectedRoomsRejectMissingAndWrongSecretsWhileExplicitOpenRoomsAllowJoin(): Unit = runBlocking {
        val port = httpServer.start(host = "127.0.0.1", requestedPort = 0)
        val client = LocalJamTls.createPinnedOkHttpClient(httpServer.tlsIdentity.fingerprintSha256Hex)
        val protectedHost = engine.createRoom("protected_host", "Host")
        val code = protectedHost.roomCode
        val joinUrl = "https://127.0.0.1:$port/api/jam/rooms/$code/join"
        for (secret in listOf(null, "wrong")) {
            val body = JSONObject().put("deviceId", "guest_${secret ?: "missing"}").put("displayName", "Guest")
            if (secret != null) body.put("joinSecret", secret)
            val result = client.newCall(Request.Builder().url(joinUrl)
                .post(body.toString().toRequestBody("application/json".toMediaType())).build()).execute().use {
                it.code to it.body.string()
            }
            assertEquals(404, result.first)
            assertFalse(result.second.contains("participantToken"))
        }
        assertEquals(1, engine.getSnapshot(code, protectedHost.participantToken).participants.size)

        engine.shutdown()
        val openHost = engine.createRoom("open_host", "Open host", openRoom = true)
        val openJoin = client.newCall(Request.Builder().url("https://127.0.0.1:$port/api/jam/rooms/${openHost.roomCode}/join")
            .post(JSONObject().put("deviceId", "open_guest").put("displayName", "Guest")
                .toString().toRequestBody("application/json".toMediaType())).build()).execute().use {
            it.code to it.body.string()
        }
        assertEquals(200, openJoin.first)
        assertTrue(JSONObject(openJoin.second).getString("role") == "participant")
    }

    @Test
    fun expiredWebSocketTicketIsRejectedDuringHandshake(): Unit = runBlocking {
        val port = httpServer.start(host = "127.0.0.1", requestedPort = 0)
        val client = LocalJamTls.createPinnedOkHttpClient(httpServer.tlsIdentity.fingerprintSha256Hex)
        val hostSession = engine.createRoom("ticket_host", "Host")
        val ticketResponse = pinnedClientCall(
            client,
            "https://127.0.0.1:$port/api/jam/rooms/${hostSession.roomCode}/ws-ticket",
            "POST",
            null,
            hostSession.participantToken,
        )
        val expiredTicket = JSONObject(ticketResponse).getString("wsTicket")
        clockMs += 45_001L

        val handshakeResult = LinkedBlockingQueue<Int>()
        val socket = client.newWebSocket(
            Request.Builder()
                .url("wss://127.0.0.1:$port/api/jam/rooms/${hostSession.roomCode}/ws")
                .header("X-Lyra-Ticket", expiredTicket)
                .build(),
            object : WebSocketListener() {
                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    handshakeResult.offer(response?.code ?: -1)
                }
            },
        )
        assertEquals("Expired one-time ticket must be rejected", 401, withTimeout(3_000L) {
            handshakeResult.poll(3, TimeUnit.SECONDS)
        })
        socket.cancel()
    }

    @Test
    fun deviceIdOnlyReconnectRequiresBearerProofAndProtectsHostAndParticipantRoles(): Unit = runBlocking {
        val port = httpServer.start(host = "127.0.0.1", requestedPort = 0)
        val client = LocalJamTls.createPinnedOkHttpClient(httpServer.tlsIdentity.fingerprintSha256Hex)
        val hostSession = engine.createRoom("sec01_host_dev", "Host", openRoom = true)
        val code = hostSession.roomCode
        val joinUrl = "https://127.0.0.1:$port/api/jam/rooms/$code/join"

        val guestJoin = client.newCall(
            Request.Builder().url(joinUrl)
                .post(JSONObject().put("deviceId", "sec01_guest_dev").put("displayName", "Guest").toString().toRequestBody("application/json".toMediaType()))
                .build(),
        ).execute().use { it.code to it.body.string() }
        assertEquals(200, guestJoin.first)
        val guestJson = JSONObject(guestJoin.second)
        val guestToken = guestJson.getString("participantToken")

        // Unauthenticated spoof using host deviceId or guest deviceId must be rejected cleanly.
        for ((deviceId, badBearer) in listOf(
            "sec01_host_dev" to null,
            "sec01_host_dev" to guestToken,
            "sec01_guest_dev" to null,
            "sec01_guest_dev" to "forged-token",
        )) {
            val req = Request.Builder().url(joinUrl)
                .post(JSONObject().put("deviceId", deviceId).put("displayName", "Attacker").toString().toRequestBody("application/json".toMediaType()))
            if (badBearer != null) req.header("Authorization", "Bearer $badBearer")
            val attempt = client.newCall(req.build()).execute().use { it.code to it.body.string() }
            assertEquals("Unauthenticated deviceId reconnect for $deviceId must return 403", 403, attempt.first)
            assertFalse(attempt.second.contains(hostSession.participantToken))
            assertFalse(attempt.second.contains(guestToken))
            assertFalse(attempt.second.contains("\"role\":\"host\""))
        }

        // Legitimate reconnect supplying matching Bearer token succeeds without changing identity/role.
        val validRejoin = client.newCall(
            Request.Builder().url(joinUrl)
                .header("Authorization", "Bearer $guestToken")
                .post(JSONObject().put("deviceId", "sec01_guest_dev").put("displayName", "Guest Reconnected").toString().toRequestBody("application/json".toMediaType()))
                .build(),
        ).execute().use { it.code to it.body.string() }
        assertEquals(200, validRejoin.first)
        val rejoinJson = JSONObject(validRejoin.second)
        assertEquals(guestJson.getString("participantId"), rejoinJson.getString("participantId"))
        assertEquals("participant", rejoinJson.getString("role"))
        assertEquals(guestToken, rejoinJson.getString("participantToken"))
    }

    @After
    fun tearDown() {
        runBlocking {
            httpServer.stopAndJoin()
            engine.shutdown()
        }
        serverScope.cancel()
    }

    @Test
    fun pinnedTlsServerSupportsFullHttpAndWssProtocolV2Lifecycle(): Unit = runBlocking {
        val port = httpServer.start(host = "127.0.0.1", requestedPort = 0)
        assertTrue("Expected bound port > 0", port > 0)

        val pin = httpServer.tlsIdentity.fingerprintSha256Hex
        val pinnedClient = LocalJamTls.createPinnedOkHttpClient(pin)
        val wrongPinClient = LocalJamTls.createPinnedOkHttpClient("0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef")

        // Verify wrong cert pin fails TLS handshake
        val wrongPinFailed = runCatching {
            pinnedClientCall(wrongPinClient, "https://127.0.0.1:$port/healthz", "GET", null, null)
        }.isFailure
        assertTrue("Unpinned or mismatched TLS cert must be rejected", wrongPinFailed)

        // Create room directly in engine for host, then verify join + snapshot + ticket over HTTPS
        val hostSession = engine.createRoom(deviceId = "host_dev", displayName = "Host Phone")
        val code = hostSession.roomCode
        val joinSecret = checkNotNull(engine.currentJoinSecret)

        val joinJson = pinnedClientCall(
            pinnedClient,
            "https://127.0.0.1:$port/api/jam/rooms/$code/join",
            "POST",
            JSONObject().put("deviceId", "guest_dev").put("displayName", "Guest Phone").put("joinSecret", joinSecret).toString(),
            null,
        )
        val guestObj = JSONObject(joinJson)
        val guestToken = guestObj.getString("participantToken")
        val guestTicket = guestObj.getString("wsTicket")

        // Wrong join secret rejected with 403
        val badSecretRes = runCatching {
            pinnedClientCall(
                pinnedClient,
                "https://127.0.0.1:$port/api/jam/rooms/$code/join",
                "POST",
                JSONObject().put("deviceId", "intruder").put("displayName", "Bad").put("joinSecret", "wrongsecret").toString(),
                null,
            )
        }.exceptionOrNull()
        assertTrue("Bad join secret should throw", badSecretRes != null)

        // Single-use ticket replay check: connect both Host & Guest over pinned WSS
        val hostMsgs = LinkedBlockingQueue<JSONObject>()
        val guestMsgs = LinkedBlockingQueue<JSONObject>()
        val hostWs = openPinnedWs(pinnedClient, "wss://127.0.0.1:$port/api/jam/rooms/$code/ws", hostSession.wsTicket, hostMsgs)
        val guestWs = openPinnedWs(pinnedClient, "wss://127.0.0.1:$port/api/jam/rooms/$code/ws", guestTicket, guestMsgs)

        assertEquals("ROOM_SNAPSHOT", nextMsg(hostMsgs, "ROOM_SNAPSHOT").getString("type"))
        assertEquals("ROOM_SNAPSHOT", nextMsg(guestMsgs, "ROOM_SNAPSHOT").getString("type"))

        // Verify ticket cannot be replayed
        val replayMsgs = LinkedBlockingQueue<String>()
        val replayWs = pinnedClient.newWebSocket(
            Request.Builder().url("wss://127.0.0.1:$port/api/jam/rooms/$code/ws").header("X-Lyra-Ticket", guestTicket).build(),
            object : WebSocketListener() {
                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    replayMsgs.offer("FAILED")
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    replayMsgs.offer("CLOSED:$code")
                }
            },
        )
        val replayResult = withTimeout(3_000L) { replayMsgs.poll(3, TimeUnit.SECONDS) }
        assertTrue("Ticket replay must be closed or rejected: $replayResult", replayResult != null)
        replayWs.cancel()

        // Host transfer must return explicit disabled error in Local Jam V1
        hostWs.send(JSONObject().put("type", "TRANSFER_HOST").put("targetParticipantId", guestObj.getString("participantId")).toString())
        val transferErr = nextMsg(hostMsgs, "ERROR")
        assertEquals("host_transfer_disabled_local", transferErr.getString("code"))

        // Queue track & run Ready Barrier PLAYBACK_READY -> PLAYBACK_GO
        val track = JSONObject()
            .put("id", "ytm:track:test1")
            .put("source", "youtube")
            .put("title", "Test Track")
            .put("artist", "Artist")
            .put("durationMs", 180_000)
        hostWs.send(
            JSONObject()
                .put("type", "ADD_TO_QUEUE")
                .put("tracks", JSONArray().put(track))
                .put("expectedQueueVersion", 1)
                .put("requestId", "q1")
                .toString(),
        )
        assertEquals("QUEUE_UPDATED", nextMsg(hostMsgs, "QUEUE_UPDATED").getString("type"))
        assertEquals("QUEUE_UPDATED", nextMsg(guestMsgs, "QUEUE_UPDATED").getString("type"))

        hostWs.send(JSONObject().put("type", "TRACK_CHANGED").put("currentIndex", 0).put("isPlaying", true).put("requestId", "tc1").toString())
        val hostTc = nextMsg(hostMsgs, "TRACK_CHANGED")
        val guestTc = nextMsg(guestMsgs, "TRACK_CHANGED")
        assertTrue(hostTc.getJSONObject("playback").getBoolean("barrierActive"))
        val pbVer = guestTc.getLong("playbackStateVersion")

        // Both report ready -> server releases PLAYBACK_GO
        hostWs.send(JSONObject().put("type", "PLAYBACK_READY").put("trackId", "ytm:track:test1").put("playbackStateVersion", pbVer).put("rttMs", 10).toString())
        guestWs.send(JSONObject().put("type", "PLAYBACK_READY").put("trackId", "ytm:track:test1").put("playbackStateVersion", pbVer).put("rttMs", 16).toString())

        val hostGo = nextMsg(hostMsgs, "PLAYBACK_GO")
        val guestGo = nextMsg(guestMsgs, "PLAYBACK_GO")
        assertTrue("PLAYBACK_GO must include anchorServerTimeMs", hostGo.has("anchorServerTimeMs"))
        assertTrue("Guest PLAYBACK_GO must include anchorServerTimeMs", guestGo.has("anchorServerTimeMs"))
        assertEquals(hostGo.getLong("scheduledStartAtMs"), hostGo.getLong("anchorServerTimeMs"))
        assertEquals(guestGo.getLong("scheduledStartAtMs"), guestGo.getLong("anchorServerTimeMs"))
        assertEquals(hostGo.getLong("scheduledStartAtMs"), guestGo.getLong("scheduledStartAtMs"))
        assertTrue(hostGo.getLong("anchorServerTimeMs") > 0L)

        // Advance clock beyond scheduledStartAtMs, send HOST_SYNC_BEACON, confirm scheduledStartAtMs clears to 0
        clockMs = hostGo.getLong("scheduledStartAtMs") + 5_000L
        hostWs.send(
            JSONObject()
                .put("type", "HOST_SYNC_BEACON")
                .put("trackId", "ytm:track:test1")
                .put("positionMs", 5_000)
                .put("expectedPlaybackStateVersion", pbVer)
                .toString(),
        )
        val anchorSync = nextMsg(guestMsgs, "PLAYBACK_ANCHOR_SYNC")
        assertEquals(5_000L, anchorSync.getLong("basePositionMs"))

        guestWs.send(JSONObject().put("type", "SYNC_REQUEST").put("clientTimeMs", clockMs).put("askHost", false).toString())
        val syncResp = nextMsg(guestMsgs, "SYNC_RESPONSE")
        assertEquals(0L, syncResp.getJSONObject("room").getJSONObject("playback").getLong("scheduledStartAtMs"))

        // PING -> PONG roundtrip
        guestWs.send(JSONObject().put("type", "PING").put("clientTimeMs", clockMs).toString())
        val pong = nextMsg(guestMsgs, "PONG")
        assertEquals(clockMs, pong.getLong("clientTimeMs"))

        // Snapshot fetch over HTTPS using participantToken
        val fetchedSnapshot = pinnedClientCall(pinnedClient, "https://127.0.0.1:$port/api/jam/rooms/$code", "GET", null, guestToken)
        assertNotEquals("", JSONObject(fetchedSnapshot).getJSONObject("snapshot").getString("roomCode"))
        assertFalse(JSONObject(fetchedSnapshot).getJSONObject("snapshot").getString("roomCode").isBlank())

        hostWs.close(1000, "done")
        guestWs.close(1000, "done")
        Unit
    }

    @Test
    fun protocolEnforcesForbiddenKeysDurationBoundsQueuePermissionsAndAutoAdvance(): Unit = runBlocking {
        val port = httpServer.start(host = "127.0.0.1", requestedPort = 0)
        val pin = httpServer.tlsIdentity.fingerprintSha256Hex
        val client = LocalJamTls.createPinnedOkHttpClient(pin)

        val hostSession = engine.createRoom(deviceId = "host_d", displayName = "Host")
        val code = hostSession.roomCode
        val secret = checkNotNull(engine.currentJoinSecret)
        val guestJson = pinnedClientCall(
            client,
            "https://127.0.0.1:$port/api/jam/rooms/$code/join",
            "POST",
            JSONObject().put("deviceId", "guest_d").put("displayName", "Guest").put("joinSecret", secret).toString(),
            null,
        )
        val guestObj = JSONObject(guestJson)

        val hostMsgs = LinkedBlockingQueue<JSONObject>()
        val guestMsgs = LinkedBlockingQueue<JSONObject>()
        val guestClosedCodes = LinkedBlockingQueue<Int>()
        val hostWs = openPinnedWs(client, "wss://127.0.0.1:$port/api/jam/rooms/$code/ws", hostSession.wsTicket, hostMsgs)
        val guestWs = openPinnedWs(client, "wss://127.0.0.1:$port/api/jam/rooms/$code/ws", guestObj.getString("wsTicket"), guestMsgs, guestClosedCodes)
        nextMsg(hostMsgs, "ROOM_SNAPSHOT")
        nextMsg(guestMsgs, "ROOM_SNAPSHOT")

        // 1. Forbidden keys inside nested payload rejected
        val badTrack = JSONObject()
            .put("id", "ytm:track:bad")
            .put("source", "youtube")
            .put("title", "Bad")
            .put("artist", "A")
            .put("durationMs", 120_000)
            .put("streamUrl", "https://private.example/audio.mp3")
        hostWs.send(
            JSONObject()
                .put("type", "ADD_TO_QUEUE")
                .put("tracks", JSONArray().put(badTrack))
                .put("expectedQueueVersion", 1)
                .put("requestId", "bad_key")
                .toString(),
        )
        assertEquals("forbidden_field", nextMsg(hostMsgs, "ERROR").getString("code"))

        // 2. Duration out of bounds (> 86400000 or < 0) rejected with invalid_track
        val overMaxTrack = JSONObject()
            .put("id", "ytm:track:huge")
            .put("source", "youtube")
            .put("title", "Huge")
            .put("artist", "A")
            .put("durationMs", 86_400_001L)
        hostWs.send(
            JSONObject()
                .put("type", "ADD_TO_QUEUE")
                .put("tracks", JSONArray().put(overMaxTrack))
                .put("expectedQueueVersion", 1)
                .put("requestId", "bad_dur")
                .toString(),
        )
        assertEquals("invalid_track", nextMsg(hostMsgs, "ERROR").getString("code"))

        // 3. Host disables participant queue additions -> guest add blocked, host add succeeds
        hostWs.send(
            JSONObject()
                .put("type", "UPDATE_PERMISSIONS")
                .put("allowParticipantQueue", false)
                .put("allowParticipantSkip", true)
                .put("expectedStateVersion", 1)
                .put("requestId", "perm1")
                .toString(),
        )
        assertEquals("PERMISSIONS_UPDATED", nextMsg(guestMsgs, "PERMISSIONS_UPDATED").getString("type"))
        nextMsg(hostMsgs, "PERMISSIONS_UPDATED")

        val t1 = JSONObject().put("id", "ytm:track:t1").put("source", "youtube").put("title", "One").put("artist", "A").put("durationMs", 10_000)
        val t2 = JSONObject().put("id", "ytm:track:t2").put("source", "youtube").put("title", "Two").put("artist", "B").put("durationMs", 20_000)
        guestWs.send(
            JSONObject()
                .put("type", "ADD_TO_QUEUE")
                .put("tracks", JSONArray().put(t1))
                .put("expectedQueueVersion", 1)
                .put("requestId", "guest_blocked")
                .toString(),
        )
        assertEquals("queue_locked", nextMsg(guestMsgs, "ERROR").getString("code"))

        hostWs.send(
            JSONObject()
                .put("type", "ADD_TO_QUEUE")
                .put("tracks", JSONArray().put(t1).put(t2))
                .put("expectedQueueVersion", 1)
                .put("requestId", "host_ok")
                .toString(),
        )
        assertEquals("QUEUE_UPDATED", nextMsg(hostMsgs, "QUEUE_UPDATED").getString("type"))
        assertEquals("QUEUE_UPDATED", nextMsg(guestMsgs, "QUEUE_UPDATED").getString("type"))

        // 4. Start track 0 and trigger TRACK_ENDED_REPORT -> room advances to index 1
        hostWs.send(JSONObject().put("type", "TRACK_CHANGED").put("currentIndex", 0).put("isPlaying", true).put("requestId", "tc0").toString())
        nextMsg(hostMsgs, "TRACK_CHANGED")
        nextMsg(guestMsgs, "TRACK_CHANGED")

        hostWs.send(JSONObject().put("type", "TRACK_ENDED_REPORT").put("trackIndex", 0).put("trackId", "ytm:track:t1").put("requestId", "end0").toString())
        val advanced = nextMsg(guestMsgs, "TRACK_CHANGED")
        assertEquals(1, advanced.getInt("currentIndex"))
        assertEquals("ytm:track:t2", advanced.getJSONObject("currentTrack").getString("id"))

        // 5. Host CLOSE_ROOM broadcasts ROOM_CLOSED and closes client sockets with 4000
        hostWs.send(JSONObject().put("type", "CLOSE_ROOM").put("requestId", "close1").toString())
        assertEquals("ROOM_CLOSED", nextMsg(guestMsgs, "ROOM_CLOSED").getString("type"))
        assertEquals("ROOM_CLOSED", nextMsg(hostMsgs, "ROOM_CLOSED").getString("type"))
        val closeCode = withTimeout(3_000L) { guestClosedCodes.poll(3, TimeUnit.SECONDS) }
        assertEquals(4000, closeCode)
        hostWs.cancel()
        guestWs.cancel()
        Unit
    }

    @Test
    fun emptyRoomAddToQueueSetsCurrentIndexZeroAndAllowsImmediatePlay(): Unit = runBlocking {
        val port = httpServer.start(host = "127.0.0.1", requestedPort = 0)
        val client = LocalJamTls.createPinnedOkHttpClient(httpServer.tlsIdentity.fingerprintSha256Hex)
        val hostSession = engine.createRoom(deviceId = "empty_q_host", displayName = "Host")
        assertEquals(-1, hostSession.snapshot.currentIndex)

        val hostMsgs = LinkedBlockingQueue<JSONObject>()
        val hostWs = openPinnedWs(client, "wss://127.0.0.1:$port/api/jam/rooms/${hostSession.roomCode}/ws", hostSession.wsTicket, hostMsgs)
        nextMsg(hostMsgs, "ROOM_SNAPSHOT")

        val t1 = JSONObject()
            .put("id", "ytm:track:first")
            .put("source", "youtube_music")
            .put("title", "First")
            .put("artist", "Artist")
            .put("durationMs", 150_000)
        hostWs.send(
            JSONObject()
                .put("type", "ADD_TO_QUEUE")
                .put("tracks", JSONArray().put(t1))
                .put("expectedQueueVersion", 1)
                .put("requestId", "add_empty_1")
                .toString(),
        )
        val updated = nextMsg(hostMsgs, "QUEUE_UPDATED")
        assertEquals(0, updated.getInt("currentIndex"))
        assertEquals("ytm:track:first", updated.getJSONObject("currentTrack").getString("id"))

        hostWs.send(
            JSONObject()
                .put("type", "PLAY")
                .put("positionMs", 0L)
                .put("requestId", "play_after_add")
                .toString(),
        )
        val playEvent = nextMsg(hostMsgs, "PLAYBACK_UPDATED")
        assertEquals(0, playEvent.getInt("currentIndex"))
        assertTrue(playEvent.getJSONObject("playback").getBoolean("isPlaying"))
        hostWs.cancel()
        LocalJamTls.disposeOkHttpClient(client)
    }

    @Test
    fun removeFromQueueActiveTrackEmitsTrackChangedQueueRemovedAndStopsWhenLastRemoved(): Unit = runBlocking {
        val port = httpServer.start(host = "127.0.0.1", requestedPort = 0)
        val client = LocalJamTls.createPinnedOkHttpClient(httpServer.tlsIdentity.fingerprintSha256Hex)
        val hostSession = engine.createRoom(deviceId = "rm_host", displayName = "Host", openRoom = true)
        val code = hostSession.roomCode
        val guestJson = JSONObject(
            pinnedClientCall(
                client,
                "https://127.0.0.1:$port/api/jam/rooms/$code/join",
                "POST",
                JSONObject().put("deviceId", "rm_guest").put("displayName", "Guest").toString(),
                null,
            ),
        )
        val hostMsgs = LinkedBlockingQueue<JSONObject>()
        val guestMsgs = LinkedBlockingQueue<JSONObject>()
        val hostWs = openPinnedWs(client, "wss://127.0.0.1:$port/api/jam/rooms/$code/ws", hostSession.wsTicket, hostMsgs)
        val guestWs = openPinnedWs(client, "wss://127.0.0.1:$port/api/jam/rooms/$code/ws", guestJson.getString("wsTicket"), guestMsgs)
        nextMsg(hostMsgs, "ROOM_SNAPSHOT")
        nextMsg(guestMsgs, "ROOM_SNAPSHOT")

        val t1 = JSONObject().put("id", "ytm:track:r1").put("source", "youtube_music").put("title", "One").put("artist", "A").put("durationMs", 90_000)
        val t2 = JSONObject().put("id", "ytm:track:r2").put("source", "youtube_music").put("title", "Two").put("artist", "B").put("durationMs", 110_000)
        hostWs.send(
            JSONObject()
                .put("type", "ADD_TO_QUEUE")
                .put("tracks", JSONArray().put(t1).put(t2))
                .put("expectedQueueVersion", 1)
                .put("requestId", "rm_add")
                .toString(),
        )
        val qUpdated = nextMsg(hostMsgs, "QUEUE_UPDATED")
        nextMsg(guestMsgs, "QUEUE_UPDATED")
        val queueArr = qUpdated.getJSONArray("queue")
        val item1Id = queueArr.getJSONObject(0).getString("itemId")
        val item2Id = queueArr.getJSONObject(1).getString("itemId")

        hostWs.send(JSONObject().put("type", "PLAY").put("positionMs", 12_000).put("requestId", "rm_play").toString())
        val playEv = nextMsg(hostMsgs, "PLAYBACK_UPDATED")
        nextMsg(guestMsgs, "PLAYBACK_UPDATED")
        val pbVerBeforeRemove = playEv.getLong("playbackStateVersion")

        // Remove active track at index 0 -> queue shifts t2 to index 0 and emits QUEUE_UPDATED + TRACK_CHANGED(queue_removed)
        hostWs.send(
            JSONObject()
                .put("type", "REMOVE_FROM_QUEUE")
                .put("itemId", item1Id)
                .put("expectedQueueVersion", 2)
                .put("requestId", "rm_active_1")
                .toString(),
        )
        val afterRemoveQ = nextMsg(guestMsgs, "QUEUE_UPDATED")
        val afterRemoveTc = nextMsg(guestMsgs, "TRACK_CHANGED")
        nextMsg(hostMsgs, "QUEUE_UPDATED")
        nextMsg(hostMsgs, "TRACK_CHANGED")
        assertEquals(0, afterRemoveQ.getInt("currentIndex"))
        assertEquals("ytm:track:r2", afterRemoveQ.getJSONObject("currentTrack").getString("id"))
        assertEquals("queue_removed", afterRemoveTc.getString("reason"))
        assertEquals(0, afterRemoveTc.getInt("currentIndex"))
        assertEquals("ytm:track:r2", afterRemoveTc.getJSONObject("currentTrack").getString("id"))
        assertEquals(0L, afterRemoveTc.getJSONObject("playback").getLong("basePositionMs"))
        assertTrue(afterRemoveTc.getLong("playbackStateVersion") > pbVerBeforeRemove)

        // Remove the last remaining active track -> index becomes -1, isPlaying becomes false, TRACK_CHANGED emitted
        hostWs.send(
            JSONObject()
                .put("type", "REMOVE_FROM_QUEUE")
                .put("itemId", item2Id)
                .put("expectedQueueVersion", 3)
                .put("requestId", "rm_active_last")
                .toString(),
        )
        val lastQ = nextMsg(guestMsgs, "QUEUE_UPDATED")
        val lastTc = nextMsg(guestMsgs, "TRACK_CHANGED")
        assertEquals(-1, lastQ.getInt("currentIndex"))
        assertEquals(0, lastQ.getJSONArray("queue").length())
        assertEquals("queue_removed", lastTc.getString("reason"))
        assertEquals(-1, lastTc.getInt("currentIndex"))
        assertFalse(lastTc.has("currentTrack"))
        assertFalse(lastTc.getJSONObject("playback").getBoolean("isPlaying"))
        assertFalse(lastTc.getJSONObject("playback").getBoolean("barrierActive"))

        hostWs.cancel()
        guestWs.cancel()
        LocalJamTls.disposeOkHttpClient(client)
    }

    @Test
    fun staleStateVersionAndQueueLimitErrorsMatchProtocolAndRecoverCleanly(): Unit = runBlocking {
        val smallEngine = LocalJamRoomEngine(scope = serverScope, clockNowMs = { clockMs }, maxQueueItems = 1)
        val smallServer = LocalJamHttpServer(smallEngine)
        val port = smallServer.start(host = "127.0.0.1", requestedPort = 0)
        val client = LocalJamTls.createPinnedOkHttpClient(smallServer.tlsIdentity.fingerprintSha256Hex)
        try {
            val hostSession = smallEngine.createRoom(deviceId = "err_host", displayName = "Host")
            val hostMsgs = LinkedBlockingQueue<JSONObject>()
            val hostWs = openPinnedWs(client, "wss://127.0.0.1:$port/api/jam/rooms/${hostSession.roomCode}/ws", hostSession.wsTicket, hostMsgs)
            nextMsg(hostMsgs, "ROOM_SNAPSHOT")

            val t1 = JSONObject().put("id", "ytm:track:e1").put("source", "youtube_music").put("title", "One").put("artist", "A").put("durationMs", 60_000)
            val t2 = JSONObject().put("id", "ytm:track:e2").put("source", "youtube_music").put("title", "Two").put("artist", "B").put("durationMs", 60_000)
            hostWs.send(JSONObject().put("type", "ADD_TO_QUEUE").put("tracks", JSONArray().put(t1)).put("expectedQueueVersion", 1).put("requestId", "q_ok").toString())
            nextMsg(hostMsgs, "QUEUE_UPDATED")

            // Queue limit exceeded -> queue_limit_reached (aligned with Cloudflare Worker and JamViewModel)
            hostWs.send(JSONObject().put("type", "ADD_TO_QUEUE").put("tracks", JSONArray().put(t2)).put("expectedQueueVersion", 2).put("requestId", "q_limit").toString())
            val limitErr = nextMsg(hostMsgs, "ERROR")
            assertEquals("queue_limit_reached", limitErr.getString("code"))
            assertEquals(R.string.jam_error_queue_full, JamViewModel.mapJamErrorMessageRes("queue_limit_reached", limitErr.getString("message")))

            // Stale playbackStateVersion -> stale_state_version (triggers refreshRoom recovery)
            hostWs.send(
                JSONObject()
                    .put("type", "PLAY")
                    .put("positionMs", 0L)
                    .put("expectedPlaybackStateVersion", 999L)
                    .put("requestId", "stale_play")
                    .toString(),
            )
            val staleErr = nextMsg(hostMsgs, "ERROR")
            assertEquals("stale_state_version", staleErr.getString("code"))
            assertTrue(JamViewModel.shouldRefreshOnJamError(staleErr.getString("code")))
            assertEquals(R.string.jam_error_stale_state, JamViewModel.mapJamErrorMessageRes(staleErr.getString("code"), staleErr.getString("message")))

            // Recovery via authoritative HTTP snapshot allows subsequent PLAY with current version
            val recoveredSnap = smallEngine.getSnapshot(hostSession.roomCode, hostSession.participantToken)
            hostWs.send(
                JSONObject()
                    .put("type", "PLAY")
                    .put("positionMs", 0L)
                    .put("expectedPlaybackStateVersion", recoveredSnap.playbackStateVersion)
                    .put("requestId", "recovered_play")
                    .toString(),
            )
            val okPlay = nextMsg(hostMsgs, "PLAYBACK_UPDATED")
            assertTrue(okPlay.getJSONObject("playback").getBoolean("isPlaying"))
            hostWs.cancel()
        } finally {
            smallServer.stopAndJoin()
            smallEngine.shutdown()
            LocalJamTls.disposeOkHttpClient(client)
        }
    }

    @Test
    fun wallClockServerTimestampsAndMonotonicClientClockBoundaryStayConsistent(): Unit = runBlocking {
        // Default LocalJamRoomEngine uses System.currentTimeMillis() for shared server timestamps,
        // while keeping internal ticket TTL / rate-limit tracking on monotonicNowMs.
        var wallMs = 1_765_000_000_000L
        var monoMs = 250_000L
        val dualClockEngine = LocalJamRoomEngine(
            scope = serverScope,
            clockNowMs = { wallMs },
            monotonicNowMs = { monoMs },
        )
        val dualServer = LocalJamHttpServer(dualClockEngine)
        val port = dualServer.start(host = "127.0.0.1", requestedPort = 0)
        val client = LocalJamTls.createPinnedOkHttpClient(dualServer.tlsIdentity.fingerprintSha256Hex)
        try {
            val defaultEngine = LocalJamRoomEngine(scope = serverScope)
            val defaultSession = defaultEngine.createRoom("def_host", "DefaultHost")
            assertTrue("Shared serverTimeMs must use wall-clock epoch ms", defaultSession.snapshot.serverTimeMs > 1_700_000_000_000L)
            assertTrue("Shared createdAtMs must use wall-clock epoch ms", defaultSession.snapshot.lifecycle.createdAtMs > 1_700_000_000_000L)
            defaultEngine.shutdown()

            val hostSession = dualClockEngine.createRoom("dual_host", "Host", openRoom = true)
            assertEquals(wallMs, hostSession.snapshot.serverTimeMs)
            assertEquals(wallMs + 45_000L, hostSession.wsTicketExpiresAtMs)

            // Wall clock jumps forward +120s (e.g. NTP adjustment), monotonic advances only +5s -> ticket remains valid!
            wallMs += 120_000L
            monoMs += 5_000L

            val guestJoin = JSONObject(
                pinnedClientCall(
                    client,
                    "https://127.0.0.1:$port/api/jam/rooms/${hostSession.roomCode}/join",
                    "POST",
                    JSONObject().put("deviceId", "dual_guest").put("displayName", "Guest").toString(),
                    null,
                ),
            )
            val guestMsgs = LinkedBlockingQueue<JSONObject>()
            val guestWs = openPinnedWs(client, "wss://127.0.0.1:$port/api/jam/rooms/${hostSession.roomCode}/ws", guestJoin.getString("wsTicket"), guestMsgs)
            nextMsg(guestMsgs, "ROOM_SNAPSHOT")

            // Client monotonic clock (10_000ms) calibrates cleanly against server wall clock (~1.765e12 ms)
            val estimator = JamClockSyncEstimator()
            val clientSentMono = 10_000L
            guestWs.send(JSONObject().put("type", "PING").put("clientTimeMs", clientSentMono).toString())
            val pong = nextMsg(guestMsgs, "PONG")
            val clientRecvMono = 10_020L
            estimator.recordPong(
                clientSentMs = pong.getLong("clientTimeMs"),
                serverTimeMs = pong.getLong("serverTimeMs"),
                clientReceivedMs = clientRecvMono,
                serverReceiveTimeMs = pong.getLong("serverReceiveTimeMs"),
            )
            val estimatedServer = estimator.estimatedServerNowMs(clientRecvMono)
            assertTrue(kotlin.math.abs(estimatedServer - wallMs) <= 50L)

            // Now advance monotonic clock past 45s -> ticket expires even if wall clock jumped backward
            wallMs -= 60_000L
            monoMs += 45_001L
            val expiredMsgs = LinkedBlockingQueue<Int>()
            val expiredWs = client.newWebSocket(
                Request.Builder()
                    .url("wss://127.0.0.1:$port/api/jam/rooms/${hostSession.roomCode}/ws")
                    .header("X-Lyra-Ticket", hostSession.wsTicket)
                    .build(),
                object : WebSocketListener() {
                    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                        expiredMsgs.offer(response?.code ?: -1)
                    }
                },
            )
            assertEquals(401, withTimeout(3_000L) { expiredMsgs.poll(3, TimeUnit.SECONDS) })
            expiredWs.cancel()
            guestWs.cancel()
        } finally {
            dualServer.stopAndJoin()
            dualClockEngine.shutdown()
            LocalJamTls.disposeOkHttpClient(client)
        }
    }

    @Test
    fun playbackGoReleaseTransitionsClientFromScheduledWaitToActivePlayback(): Unit = runBlocking {
        val port = httpServer.start(host = "127.0.0.1", requestedPort = 0)
        val client = LocalJamTls.createPinnedOkHttpClient(httpServer.tlsIdentity.fingerprintSha256Hex)
        try {
            val hostSession = engine.createRoom("go_host", "Host", openRoom = true)
            val code = hostSession.roomCode
            val guestJoin = JSONObject(
                pinnedClientCall(
                    client,
                    "https://127.0.0.1:$port/api/jam/rooms/$code/join",
                    "POST",
                    JSONObject().put("deviceId", "go_guest").put("displayName", "Guest").toString(),
                    null,
                ),
            )
            val hostMsgs = LinkedBlockingQueue<JSONObject>()
            val guestMsgs = LinkedBlockingQueue<JSONObject>()
            val hostWs = openPinnedWs(client, "wss://127.0.0.1:$port/api/jam/rooms/$code/ws", hostSession.wsTicket, hostMsgs)
            val guestWs = openPinnedWs(client, "wss://127.0.0.1:$port/api/jam/rooms/$code/ws", guestJoin.getString("wsTicket"), guestMsgs)
            nextMsg(hostMsgs, "ROOM_SNAPSHOT")
            val guestSnap = nextMsg(guestMsgs, "ROOM_SNAPSHOT")
            val json = Json { ignoreUnknownKeys = true }
            val initialRoom = json.decodeFromJsonElement(JamRoomSnapshot.serializer(), json.parseToJsonElement(guestSnap.getJSONObject("room").toString()))

            val track = JSONObject().put("id", "ytm:track:go1").put("source", "youtube_music").put("title", "Go").put("artist", "Artist").put("durationMs", 180_000)
            hostWs.send(JSONObject().put("type", "ADD_TO_QUEUE").put("tracks", JSONArray().put(track)).put("expectedQueueVersion", 1).put("requestId", "go_add").toString())
            val qEv = nextMsg(guestMsgs, "QUEUE_UPDATED")
            nextMsg(hostMsgs, "QUEUE_UPDATED")

            hostWs.send(JSONObject().put("type", "TRACK_CHANGED").put("currentIndex", 0).put("isPlaying", true).put("requestId", "go_tc").toString())
            nextMsg(hostMsgs, "TRACK_CHANGED")
            val guestTc = nextMsg(guestMsgs, "TRACK_CHANGED")
            val tcPlayback = json.decodeFromJsonElement(JamPlayback.serializer(), json.parseToJsonElement(guestTc.getJSONObject("playback").toString()))
            val tcTrack = json.decodeFromJsonElement(JamTrack.serializer(), json.parseToJsonElement(guestTc.getJSONObject("currentTrack").toString()))
            val roomWithBarrier = initialRoom.copy(
                currentIndex = 0,
                currentTrack = tcTrack,
                playback = tcPlayback,
                stateVersion = guestTc.getLong("stateVersion"),
                playbackStateVersion = guestTc.getLong("playbackStateVersion"),
                queueVersion = qEv.getLong("queueVersion"),
            )
            assertTrue(roomWithBarrier.playback.barrierActive)
            assertTrue(JamSyncEngine.scheduledStartRemainingMs(roomWithBarrier.playback, clockMs) > 0L)

            val pbVer = guestTc.getLong("playbackStateVersion")
            hostWs.send(JSONObject().put("type", "PLAYBACK_READY").put("trackId", "ytm:track:go1").put("playbackStateVersion", pbVer).put("rttMs", 12).toString())
            guestWs.send(JSONObject().put("type", "PLAYBACK_READY").put("trackId", "ytm:track:go1").put("playbackStateVersion", pbVer).put("rttMs", 20).toString())

            nextMsg(hostMsgs, "PLAYBACK_GO")
            val guestGo = nextMsg(guestMsgs, "PLAYBACK_GO")
            val goJsonObj = json.parseToJsonElement(guestGo.toString()).jsonObject
            val updatedAfterGo = JamViewModel.applyPlaybackGoEvent(roomWithBarrier, goJsonObj)
            assertNotNull("JamViewModel.applyPlaybackGoEvent must accept LocalJam PLAYBACK_GO", updatedAfterGo)
            assertFalse(updatedAfterGo!!.playback.barrierActive)
            assertEquals(guestGo.getLong("anchorServerTimeMs"), updatedAfterGo.playback.anchorServerTimeMs)
            assertEquals(guestGo.getLong("scheduledStartAtMs"), updatedAfterGo.playback.scheduledStartAtMs)

            // Before scheduledStartAtMs: remains at basePositionMs (0ms) with positive lead remaining
            val leadBeforeGo = JamSyncEngine.scheduledStartRemainingMs(updatedAfterGo.playback, clockMs)
            assertTrue(leadBeforeGo > 0L)
            assertEquals(0L, JamSyncEngine.authoritativePositionMs(updatedAfterGo.playback, clockMs, 180_000L))

            // Once server clock reaches scheduledStartAtMs + 500ms: authoritative position advances into active playback
            val afterGoMs = updatedAfterGo.playback.scheduledStartAtMs + 500L
            assertEquals(0L, JamSyncEngine.scheduledStartRemainingMs(updatedAfterGo.playback, afterGoMs))
            assertEquals(500L, JamSyncEngine.authoritativePositionMs(updatedAfterGo.playback, afterGoMs, 180_000L))

            hostWs.cancel()
            guestWs.cancel()
        } finally {
            LocalJamTls.disposeOkHttpClient(client)
        }
    }

    @Test
    fun clearQueueWithActiveTrackKeepsCurrentlyPlayingSongAndPreservesPlayback(): Unit = runBlocking {
        val port = httpServer.start(host = "127.0.0.1", requestedPort = 0)
        val hostSession = engine.createRoom("device_host", "Host", openRoom = true)
        val client = LocalJamTls.createPinnedOkHttpClient(httpServer.tlsIdentity.fingerprintSha256Hex)
        try {
            val hostQueue = LinkedBlockingQueue<JSONObject>()
            val hostWs = openPinnedWs(client, "wss://127.0.0.1:$port/api/jam/rooms/${hostSession.roomCode}/ws", hostSession.wsTicket, hostQueue)
            val snap = nextMsg(hostQueue, "ROOM_SNAPSHOT").getJSONObject("room")
            var queueVer = snap.getLong("queueVersion")
            val stateVer = snap.getLong("stateVersion")

            val tracks = JSONArray().apply {
                for (i in 0 until 3) {
                    put(JSONObject().put("id", "ytm:track:t$i").put("source", "youtube_music").put("title", "Song $i").put("artist", "Artist").put("durationMs", 180_000L))
                }
            }
            hostWs.send(JSONObject().put("type", "ADD_TO_QUEUE").put("tracks", tracks).put("expectedQueueVersion", queueVer).put("requestId", "q1").toString())
            val qUpdated = nextMsg(hostQueue, "QUEUE_UPDATED")
            queueVer = qUpdated.getLong("queueVersion")
            val updatedStateVer = qUpdated.getLong("stateVersion")

            // Select track at index 1 (playing)
            hostWs.send(JSONObject().put("type", "TRACK_CHANGED").put("currentIndex", 1).put("isPlaying", true).put("positionMs", 15_000L).put("expectedStateVersion", updatedStateVer).put("requestId", "t1").toString())
            nextMsg(hostQueue, "TRACK_CHANGED")

            // Clear queue -> keeps active track at index 0 and preserves playback
            hostWs.send(JSONObject().put("type", "CLEAR_QUEUE").put("expectedQueueVersion", queueVer).put("keepCurrent", true).put("requestId", "clr1").toString())
            val afterClear = nextMsg(hostQueue, "QUEUE_UPDATED")
            val remainingQueue = afterClear.getJSONArray("queue")
            assertEquals(1, remainingQueue.length())
            assertEquals("ytm:track:t1", remainingQueue.getJSONObject(0).getJSONObject("track").getString("id"))
            assertEquals(0, afterClear.getInt("currentIndex"))
            assertEquals("ytm:track:t1", afterClear.getJSONObject("currentTrack").getString("id"))

            val roomRaw = pinnedClientCall(client, "https://127.0.0.1:$port/api/jam/rooms/${hostSession.roomCode}", "GET", null, hostSession.participantToken)
            val liveRoom = JSONObject(roomRaw).getJSONObject("snapshot")
            assertTrue(liveRoom.getJSONObject("playback").getBoolean("isPlaying"))
            assertEquals(0, liveRoom.getInt("currentIndex"))
            assertEquals("ytm:track:t1", liveRoom.getJSONObject("currentTrack").getString("id"))

            hostWs.cancel()
        } finally {
            LocalJamTls.disposeOkHttpClient(client)
        }
    }

    private fun openPinnedWs(
        client: okhttp3.OkHttpClient,
        url: String,
        ticket: String,
        queue: LinkedBlockingQueue<JSONObject>,
        closeCodes: LinkedBlockingQueue<Int>? = null,
    ): WebSocket = client.newWebSocket(
        Request.Builder().url(url).header("X-Lyra-Ticket", ticket).build(),
        object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                queue.offer(JSONObject(text))
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                closeCodes?.offer(code)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                closeCodes?.offer(code)
            }
        },
    )

    @Test
    fun setOpenRoomUpdatesCallbackAndAllowsJoiningWithOrWithoutSecret(): Unit = runBlocking {
        val observedUpdates = mutableListOf<Triple<String, Boolean, String>>()
        val localEngine = LocalJamRoomEngine(
            scope = serverScope,
            clockNowMs = { clockMs },
            onOpenRoomChanged = { code, isOpen, secret ->
                observedUpdates += Triple(code, isOpen, secret)
            },
        )
        val localServer = LocalJamHttpServer(localEngine)
        val port = localServer.start(host = "127.0.0.1", requestedPort = 0)
        val client = LocalJamTls.createPinnedOkHttpClient(localServer.tlsIdentity.fingerprintSha256Hex)
        try {
            val hostSession = localEngine.createRoom("host_dev", "Host", openRoom = false)
            val initialSecret = checkNotNull(localEngine.currentJoinSecret)
            val wsMessages = LinkedBlockingQueue<JSONObject>()
            val hostWs = openPinnedWs(
                client,
                "wss://127.0.0.1:$port/api/jam/rooms/${hostSession.roomCode}/ws",
                hostSession.wsTicket,
                wsMessages,
            )
            nextMsg(wsMessages, "ROOM_SNAPSHOT")

            // Toggle Allow Anyone ON -> callback fires with open=true, empty secret.
            hostWs.send(JSONObject().put("type", "SET_OPEN_ROOM").put("openRoom", true).put("requestId", "open1").toString())
            nextMsg(wsMessages, "ROOM_SNAPSHOT")
            assertEquals(1, observedUpdates.size)
            assertEquals(Triple(hostSession.roomCode, true, ""), observedUpdates[0])

            // Open guest (no secret) AND guest scanning prior QR (old secret) both succeed when open.
            val joinUrl = "https://127.0.0.1:$port/api/jam/rooms/${hostSession.roomCode}/join"
            val openGuestResp = client.newCall(
                Request.Builder().url(joinUrl)
                    .post(JSONObject().put("deviceId", "open_g").put("displayName", "OpenGuest").toString().toRequestBody("application/json".toMediaType()))
                    .build(),
            ).execute().use { it.code }
            assertEquals(200, openGuestResp)

            val staleQrResp = client.newCall(
                Request.Builder().url(joinUrl)
                    .post(
                        JSONObject().put("deviceId", "qr_g").put("displayName", "QrGuest")
                            .put("joinSecret", initialSecret).toString().toRequestBody("application/json".toMediaType()),
                    )
                    .build(),
            ).execute().use { it.code }
            assertEquals(200, staleQrResp)

            // Toggle Allow Anyone OFF -> callback fires with open=false and new non-blank secret; open guests rejected again.
            hostWs.send(JSONObject().put("type", "SET_OPEN_ROOM").put("openRoom", false).put("requestId", "open2").toString())
            nextMsg(wsMessages, "ROOM_SNAPSHOT")
            assertEquals(2, observedUpdates.size)
            assertFalse(observedUpdates[1].second)
            assertEquals(64, observedUpdates[1].third.length)

            val closedGuestResp = client.newCall(
                Request.Builder().url(joinUrl)
                    .post(JSONObject().put("deviceId", "closed_g").put("displayName", "ClosedGuest").toString().toRequestBody("application/json".toMediaType()))
                    .build(),
            ).execute().use { it.code }
            assertEquals(404, closedGuestResp)
            hostWs.close(1000, "done")
        } finally {
            LocalJamTls.disposeOkHttpClient(client)
            localEngine.shutdown()
            localServer.stopAndJoin()
        }
    }

    private fun nextMsg(queue: LinkedBlockingQueue<JSONObject>, expectedType: String): JSONObject {
        val deadline = System.currentTimeMillis() + 4_000L
        while (System.currentTimeMillis() < deadline) {
            val item = queue.poll(500, TimeUnit.MILLISECONDS) ?: continue
            if (item.optString("type") == expectedType) return item
        }
        throw AssertionError("Timed out waiting for WS message $expectedType")
    }

    private fun pinnedClientCall(
        client: okhttp3.OkHttpClient,
        url: String,
        method: String,
        bodyJson: String?,
        bearer: String?,
    ): String {
        val builder = Request.Builder().url(url).header("Accept", "application/json")
        if (bearer != null) builder.header("Authorization", "Bearer $bearer")
        if (method == "POST") {
            builder.post((bodyJson ?: "{}").toRequestBody("application/json; charset=utf-8".toMediaType()))
        } else {
            builder.get()
        }
        client.newCall(builder.build()).execute().use { resp ->
            val body = resp.body.string()
            if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code}: $body")
            return body
        }
    }
}
