package app.lyra.music.data.jam

import android.os.SystemClock
import app.lyra.music.config.BrandConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

internal class JamRepository(
    private val endpoints: BrandConfig.BackendEndpoints,
    private val clockNowMs: () -> Long = SystemClock::elapsedRealtime,
) : JamBackendClient {
    @OptIn(ExperimentalSerializationApi::class)
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }
    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .build()
    @Volatile private var socket: WebSocket? = null

    override val isConfigured: Boolean get() = endpoints.isJamConfigured

    override suspend fun createRoom(deviceId: String, displayName: String): JamAuthSession {
        val url = endpoints.createJamRoomUrl() ?: throw JamServiceException("Jam is not configured for this build.")
        val body = JSONObject().put("deviceId", deviceId).put("displayName", displayName)
        return decodeSession(post(url, body))
    }

    override suspend fun joinRoom(roomCode: String, deviceId: String, displayName: String): JamAuthSession {
        val url = endpoints.joinJamRoomUrl(roomCode) ?: throw JamServiceException("Jam is not configured for this build.")
        val body = JSONObject().put("deviceId", deviceId).put("displayName", displayName)
        return decodeSession(post(url, body))
    }

    override suspend fun fetchRoom(roomCode: String, participantToken: String): JamRoomSnapshot {
        val url = endpoints.jamRoomSnapshotUrl(roomCode) ?: throw JamServiceException("Jam is not configured for this build.")
        val response = request(url, "GET", null, participantToken)
        val snapshot = json.parseToJsonElement(response).jsonObject["snapshot"]
            ?: throw JamServiceException("The Jam service returned an invalid room snapshot.")
        return json.decodeFromJsonElement(JamRoomSnapshot.serializer(), snapshot)
    }

    override suspend fun issueWebSocketTicket(roomCode: String, participantToken: String): JamWsTicket {
        val url = endpoints.jamWsTicketUrl(roomCode) ?: throw JamServiceException("Jam is not configured for this build.")
        return json.decodeFromString(post(url, JSONObject(), participantToken))
    }

    override suspend fun leaveRoom(roomCode: String, participantToken: String) {
        val url = endpoints.leaveJamRoomUrl(roomCode) ?: return
        post(url, JSONObject(), participantToken)
    }

    override fun connect(roomCode: String, ticket: String): Flow<JamSocketEvent> = callbackFlow {
        val baseUrl = endpoints.jamRoomWsUrl(roomCode)
            ?: run {
                trySend(JamSocketEvent.Failed("Jam WebSocket is not configured."))
                close()
                return@callbackFlow
            }
        val isSecure = baseUrl.startsWith("wss://", ignoreCase = true)
        val httpUrl = when {
            isSecure -> baseUrl.replaceFirst("wss://", "https://", ignoreCase = true)
            baseUrl.startsWith("ws://", ignoreCase = true) -> baseUrl.replaceFirst("ws://", "http://", ignoreCase = true)
            else -> baseUrl
        }
        val socketUrl = httpUrl.toHttpUrlOrNull()?.newBuilder()
            ?.build()
            ?.toString()
            ?.replaceFirst("https://", if (isSecure) "wss://" else "ws://", ignoreCase = true)
            ?.replaceFirst("http://", if (isSecure) "wss://" else "ws://", ignoreCase = true)
        if (socketUrl == null) {
            trySend(JamSocketEvent.Failed("Invalid Jam WebSocket URL."))
            close()
            return@callbackFlow
        }
        // Pass single-use short-lived WS ticket via request header instead of URL query logs.
        val request = Request.Builder()
            .url(socketUrl)
            .header("X-Lyra-Ticket", ticket)
            .build()
        val webSocket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                socket = webSocket
                trySend(JamSocketEvent.Connected)
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                trySend(JamSocketEvent.Message(text, clockNowMs()))
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (socket === webSocket) socket = null
                trySend(JamSocketEvent.Failed(t.message ?: "Jam connection failed."))
                close()
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (socket === webSocket) socket = null
                trySend(JamSocketEvent.Disconnected(code, reason))
                close()
            }
        })
        awaitClose {
            if (socket === webSocket) socket = null
            webSocket.close(1000, "Jam session detached")
        }
    }

    override fun send(type: String, fields: Map<String, Any?>): Boolean {
        val payload = JSONObject().put("type", type)
        fields.forEach { (key, value) -> if (value != null) payload.put(key, value) }
        if (type == "PING" && !payload.has("clientTimeMs")) {
            payload.put("clientTimeMs", clockNowMs())
        }
        return socket?.send(payload.toString()) == true
    }

    override fun sendTracks(
        tracks: List<JamTrack>,
        expectedQueueVersion: Long,
        requestId: String?,
        insertNext: Boolean,
    ): Boolean {
        val payload = buildAddToQueuePayload(
            tracks = tracks,
            expectedQueueVersion = expectedQueueVersion,
            requestId = requestId,
            insertNext = insertNext,
            json = json,
        )
        return socket?.send(payload.toString()) == true
    }

    override fun disconnect() {
        socket?.close(1000, "Leaving Jam")
        socket = null
    }

    private fun decodeSession(raw: String): JamAuthSession =
        json.decodeFromString(JamAuthSession.serializer(), raw)

    private suspend fun post(url: String, body: JSONObject, token: String? = null): String =
        request(url, "POST", body, token)

    private suspend fun request(url: String, method: String, body: JSONObject?, token: String? = null): String =
        withContext(Dispatchers.IO) {
            val builder = Request.Builder().url(url)
                .header("Accept", "application/json")
            if (token != null) builder.header("Authorization", "Bearer $token")
            if (method == "POST") {
                builder.post((body ?: JSONObject()).toString().toRequestBody(JSON_MEDIA_TYPE))
            } else {
                builder.get()
            }
            try {
                client.newCall(builder.build()).execute().use { response ->
                    val text = response.body.string()
                    if (!response.isSuccessful) {
                        val parsed = runCatching { JSONObject(text) }.getOrNull()
                        val code = parsed?.optString("error")?.takeIf(String::isNotBlank)
                        val message = parsed?.optString("message")?.takeIf(String::isNotBlank)
                            ?: "Jam request failed (${response.code})."
                        throw JamServiceException(message = message, code = code, status = response.code)
                    }
                    text
                }
            } catch (error: IOException) {
                throw JamServiceException(error.message ?: "Could not reach the Jam service.")
            }
        }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        @OptIn(ExperimentalSerializationApi::class)
        internal fun partitionTracksForWsBudget(
            tracks: List<JamTrack>,
            maxFrameBytes: Int = 11_500,
            maxTracksPerBatch: Int = 15,
            json: Json = Json {
                ignoreUnknownKeys = true
                encodeDefaults = true
                explicitNulls = false
            },
        ): List<List<JamTrack>> {
            if (tracks.isEmpty()) return emptyList()
            val batches = ArrayList<List<JamTrack>>()
            var current = ArrayList<JamTrack>()
            val baseOverheadBytes = 160
            var currentBytes = baseOverheadBytes

            for (track in tracks) {
                val trackBytes = runCatching {
                    val item = JSONObject(json.encodeToString(JamTrack.serializer(), track))
                    item.put("durationMs", track.durationMs)
                    item.toString().toByteArray(Charsets.UTF_8).size + 1
                }.getOrDefault(512)

                if (current.isNotEmpty() && (current.size >= maxTracksPerBatch || currentBytes + trackBytes > maxFrameBytes)) {
                    batches.add(current)
                    current = ArrayList()
                    currentBytes = baseOverheadBytes
                }
                current.add(track)
                currentBytes += trackBytes
            }
            if (current.isNotEmpty()) {
                batches.add(current)
            }
            return batches
        }

        @OptIn(ExperimentalSerializationApi::class)
        internal fun buildAddToQueuePayload(
            tracks: List<JamTrack>,
            expectedQueueVersion: Long,
            requestId: String? = null,
            insertNext: Boolean = false,
            json: Json = Json {
                ignoreUnknownKeys = true
                encodeDefaults = true
                explicitNulls = false
            },
        ): JSONObject {
            val payloadTracks = JSONArray().apply {
                tracks.forEach { track ->
                    val check = JamDurationNormalizer.validateForSend(track)
                    if (check !is DurationNormalizationResult.Valid) {
                        throw IllegalArgumentException((check as DurationNormalizationResult.Invalid).reason)
                    }
                    val item = JSONObject(json.encodeToString(JamTrack.serializer(), track))
                    item.put("durationMs", track.durationMs)
                    put(item)
                }
            }
            return JSONObject()
                .put("type", "ADD_TO_QUEUE")
                .put("tracks", payloadTracks)
                .put("expectedQueueVersion", expectedQueueVersion)
                .apply {
                    if (insertNext) put("insertNext", true)
                    if (!requestId.isNullOrBlank()) put("requestId", requestId)
                }
        }
    }
}
