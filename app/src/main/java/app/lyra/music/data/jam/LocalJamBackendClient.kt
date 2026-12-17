package app.lyra.music.data.jam

import android.content.Context
import android.net.wifi.WifiManager
import android.os.Build
import android.os.SystemClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.SSLException

/**
 * Local Wi-Fi / Mobile Hotspot implementation of [JamBackendClient] using HTTPS + WSS pinned to
 * the Host device's ephemeral per-session TLS certificate, with zero Cloudflare or internet dependency.
 */
internal class LocalJamBackendClient(
    context: Context,
    private val clockNowMs: () -> Long = SystemClock::elapsedRealtime,
    private val clientFactory: (String) -> OkHttpClient = { pin -> LocalJamTls.createPinnedOkHttpClient(pin) },
    private val clientDisposer: (OkHttpClient) -> Unit = LocalJamTls::disposeOkHttpClient,
) : LocalJamCapableClient {

    /**
     * Reference-counted ownership wrapper for a certificate-pinned [OkHttpClient].
     * Prevents premature dispatcher/pool disposal while HTTP calls or WebSockets are active,
     * and guarantees deterministic cleanup once retired and all active borrows finish.
     */
    private inner class PinnedClientEntry(
        val pinNormalized: String,
        val client: OkHttpClient,
    ) {
        private val lock = Any()
        private var activeBorrows = 0
        private var retired = false
        private var disposed = false

        fun tryAcquire(): OkHttpClient? = synchronized(lock) {
            if (retired || disposed) {
                null
            } else {
                activeBorrows++
                client
            }
        }

        fun release() {
            val shouldDispose = synchronized(lock) {
                if (activeBorrows > 0) activeBorrows--
                retired && activeBorrows == 0 && !disposed
            }
            if (shouldDispose) disposeNow()
        }

        fun retire() {
            val shouldDispose = synchronized(lock) {
                retired = true
                activeBorrows == 0 && !disposed
            }
            if (shouldDispose) disposeNow()
        }

        private fun disposeNow() {
            synchronized(lock) {
                if (disposed) return
                disposed = true
            }
            runCatching { clientDisposer(client) }
        }
    }

    private data class AcquiredEndpoint(
        val entry: PinnedClientEntry,
        val client: OkHttpClient,
        val httpBaseUrl: String,
    )

    private val appContext = context.applicationContext
    private val wifiManager: WifiManager? =
        runCatching { appContext.getSystemService(WifiManager::class.java) }.getOrNull()
    private val discovery = LocalJamDiscovery(appContext, clockNowMs)
    private val endpointLock = Any()

    @OptIn(ExperimentalSerializationApi::class)
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }

    @Volatile private var activeTarget: LocalJamTarget? = null
    @Volatile private var activeHttpBaseUrl: String? = null
    @Volatile private var activeWsBaseUrl: String? = null
    @Volatile private var activeClientEntry: PinnedClientEntry? = null
    @Volatile private var socket: WebSocket? = null

    override val isConfigured: Boolean
        get() = true

    override val activeHostInfo: StateFlow<LocalJamHostInfo?>
        get() = LocalJamHostRuntime.activeHost

    override val discoveredRooms: StateFlow<List<DiscoveredLocalJamRoom>>
        get() = discovery.rooms

    override val isScanning: StateFlow<Boolean>
        get() = discovery.isScanning

    override val currentTarget: LocalJamTarget?
        get() = activeTarget

    override fun startDiscovery() = discovery.startScanning()

    override fun stopDiscovery() = discovery.stopScanning()

    override fun refreshDiscovery() = discovery.triggerQuickScanBurst()

    override suspend fun createRoom(deviceId: String, displayName: String): JamAuthSession {
        return createLocalRoom(deviceId, displayName, openRoom = false)
    }

    override suspend fun createLocalRoom(deviceId: String, displayName: String, openRoom: Boolean): JamAuthSession {
        val hostInfo = LocalJamHostRuntime.startHosting(
            context = appContext,
            deviceId = deviceId,
            displayName = displayName,
            openRoom = openRoom,
        )
        // Host connects to itself over loopback HTTPS/WSS using the exact session TLS certificate pin.
        installEndpoint(hostInfo.target, hostInfo.loopbackUrl, hostInfo.loopbackWsUrl)
        return hostInfo.session
    }

    override suspend fun joinRoom(roomCode: String, deviceId: String, displayName: String): JamAuthSession {
        val target = resolveTargetByCode(roomCode)
            ?: throw JamServiceException(
                message = "No Local Jam room \"$roomCode\" found on this Wi-Fi/Hotspot. Try scanning its QR code or ensure both phones are on the same hotspot.",
                code = "room_not_found",
                status = 404,
            )
        if (!target.openRoom) {
            throw JamServiceException("This Local Jam room requires its host's invite QR code.", "invite_required", 403)
        }
        return joinTarget(target, deviceId, displayName)
    }

    override suspend fun joinTarget(target: LocalJamTarget, deviceId: String, displayName: String): JamAuthSession {
        val resolved = if (target.host.isNotBlank() && target.port in 1..65535 && target.tlsPin.length >= 16) {
            target
        } else {
            resolveTargetByCode(target.roomCode) ?: target
        }
        if (!resolved.openRoom && resolved.joinSecret.isNullOrBlank()) {
            throw JamServiceException("This Local Jam room requires its host's invite QR code.", "invite_required", 403)
        }
        return try {
            joinPreparedTarget(resolved, deviceId, displayName)
        } catch (err: JamServiceException) {
            if (err.code != "network_unreachable") throw err
            val discovered = resolveTargetByCode(resolved.roomCode, timeoutMs = 1_500L)
            if (discovered == null ||
                !discovered.tlsPin.equals(resolved.tlsPin, ignoreCase = true) ||
                (discovered.host == resolved.host && discovered.port == resolved.port)
            ) {
                throw err
            }
            val retargeted = resolved.copy(
                host = discovered.host,
                port = discovered.port,
            )
            joinPreparedTarget(retargeted, deviceId, displayName)
        }
    }

    private suspend fun joinPreparedTarget(
        resolved: LocalJamTarget,
        deviceId: String,
        displayName: String,
    ): JamAuthSession {
        val candidateEntry = PinnedClientEntry(normalizePin(resolved.tlsPin), clientFactory(resolved.tlsPin))
        val url = "${resolved.httpBaseUrl}/api/jam/rooms/${resolved.roomCode}/join"
        val body = JSONObject()
            .put("deviceId", deviceId)
            .put("displayName", displayName)
            .apply {
                resolved.joinSecret?.takeIf { it.isNotBlank() }?.let { put("joinSecret", it) }
            }
        val session = try {
            val client = candidateEntry.tryAcquire()
                ?: throw JamServiceException("Local Jam client is closed.", code = "client_disposed")
            try {
                val raw = executeHttp(client, url, "POST", body, token = null)
                json.decodeFromString(JamAuthSession.serializer(), raw)
            } finally {
                candidateEntry.release()
            }
        } catch (err: Throwable) {
            candidateEntry.retire()
            throw err
        }
        installEndpoint(resolved, resolved.httpBaseUrl, resolved.wsBaseUrl, preparedEntry = candidateEntry)
        return session.copy(wsUrl = "${resolved.wsBaseUrl}/rooms/${session.roomCode}/ws")
    }

    override fun restoreTarget(target: LocalJamTarget) {
        val hostInfo = LocalJamHostRuntime.activeHost.value
        if (hostInfo != null && hostInfo.target.roomCode == target.roomCode) {
            installEndpoint(hostInfo.target, hostInfo.loopbackUrl, hostInfo.loopbackWsUrl)
        } else {
            installEndpoint(target, target.httpBaseUrl, target.wsBaseUrl)
        }
    }

    override suspend fun fetchRoom(roomCode: String, participantToken: String): JamRoomSnapshot {
        val acquired = acquireEndpoint(roomCode)
        try {
            val raw = executeHttp(acquired.client, "${acquired.httpBaseUrl}/api/jam/rooms/$roomCode", "GET", null, participantToken)
            val snapshot = json.parseToJsonElement(raw).jsonObject["snapshot"]
                ?: throw JamServiceException("Local Jam host returned an invalid room snapshot.")
            return json.decodeFromJsonElement(JamRoomSnapshot.serializer(), snapshot)
        } finally {
            acquired.entry.release()
        }
    }

    override suspend fun issueWebSocketTicket(roomCode: String, participantToken: String): JamWsTicket {
        val hostInfo = LocalJamHostRuntime.activeHost.value
        val activeCode = roomCode.trim().uppercase(Locale.ROOT)
        // If host's LAN IP changed and this is a participant reconnecting, check fresh discovery if unreachable.
        val acquired = acquireEndpoint(activeCode)
        try {
            return try {
                val raw = executeHttp(
                    acquired.client,
                    "${acquired.httpBaseUrl}/api/jam/rooms/$activeCode/ws-ticket",
                    "POST",
                    JSONObject(),
                    participantToken,
                )
                json.decodeFromString(JamWsTicket.serializer(), raw)
            } catch (err: JamServiceException) {
                if (hostInfo != null && hostInfo.target.roomCode == activeCode) throw err
                // Try rediscovering host if DHCP reassigned Host IP on LAN
                val refreshedTarget = resolveTargetByCode(activeCode, timeoutMs = 2_000L)
                if (refreshedTarget != null && refreshedTarget.httpBaseUrl != acquired.httpBaseUrl) {
                    val nextEntry = PinnedClientEntry(normalizePin(refreshedTarget.tlsPin), clientFactory(refreshedTarget.tlsPin))
                    val raw = try {
                        val nextClient = nextEntry.tryAcquire()
                            ?: throw JamServiceException("Local Jam client is closed.", code = "client_disposed")
                        try {
                            executeHttp(
                                nextClient,
                                "${refreshedTarget.httpBaseUrl}/api/jam/rooms/$activeCode/ws-ticket",
                                "POST",
                                JSONObject(),
                                participantToken,
                            )
                        } finally {
                            nextEntry.release()
                        }
                    } catch (retryErr: Throwable) {
                        nextEntry.retire()
                        throw retryErr
                    }
                    installEndpoint(refreshedTarget, refreshedTarget.httpBaseUrl, refreshedTarget.wsBaseUrl, preparedEntry = nextEntry)
                    json.decodeFromString(JamWsTicket.serializer(), raw)
                } else {
                    throw err
                }
            }
        } finally {
            acquired.entry.release()
        }
    }

    override suspend fun leaveRoom(roomCode: String, participantToken: String) {
        val targetInfo = LocalJamHostRuntime.activeHost.value
        if (targetInfo != null && targetInfo.target.roomCode == roomCode) {
            LocalJamHostRuntime.stopHostingAndAwait(appContext)
            clearActiveEndpoint()
            return
        }
        val acquired = synchronized(endpointLock) {
            val entry = activeClientEntry
            val httpBase = activeHttpBaseUrl
            val client = entry?.tryAcquire()
            if (entry != null && client != null && !httpBase.isNullOrBlank()) {
                AcquiredEndpoint(entry, client, httpBase)
            } else {
                if (client != null) entry.release()
                null
            }
        }
        if (acquired != null) {
            try {
                runCatching {
                    executeHttp(acquired.client, "${acquired.httpBaseUrl}/api/jam/rooms/$roomCode/leave", "POST", JSONObject(), participantToken)
                }
            } finally {
                acquired.entry.release()
            }
        }
        clearActiveEndpoint()
    }

    override fun stopLocalHosting() {
        LocalJamHostRuntime.stopHosting(appContext)
    }

    override suspend fun stopLocalHostingAndAwait() {
        LocalJamHostRuntime.stopHostingAndAwait(appContext)
    }

    override fun updateAdvertisedMemberCount(count: Int) {
        LocalJamHostRuntime.updateMemberCount(count)
    }

    override fun connect(roomCode: String, ticket: String): Flow<JamSocketEvent> = callbackFlow {
        val acquired = synchronized(endpointLock) {
            val entry = activeClientEntry
            val wsBase = activeWsBaseUrl
            val client = entry?.tryAcquire()
            if (entry != null && client != null && !wsBase.isNullOrBlank()) {
                Triple(entry, client, wsBase)
            } else {
                if (client != null) entry.release()
                null
            }
        }
        if (acquired == null) {
            trySend(JamSocketEvent.Failed("Local Jam host address is unavailable."))
            close()
            return@callbackFlow
        }
        val (entry, client, wsBase) = acquired
        val released = AtomicBoolean(false)
        fun releaseEntryOnce() {
            if (released.compareAndSet(false, true)) {
                entry.release()
            }
        }
        val socketUrl = "$wsBase/rooms/${roomCode.trim().uppercase(Locale.ROOT)}/ws"
        val request = Request.Builder()
            .url(socketUrl)
            .header("X-Lyra-Ticket", ticket)
            .build()
        val lowLatencyWifiLock: WifiManager.WifiLock? = runCatching {
            @Suppress("DEPRECATION")
            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                WifiManager.WIFI_MODE_FULL_LOW_LATENCY
            } else {
                WifiManager.WIFI_MODE_FULL_HIGH_PERF
            }
            wifiManager?.createWifiLock(mode, "LyraLocalJamClientWifiLock")?.apply {
                setReferenceCounted(false)
                acquire()
            }
        }.getOrNull()
        val webSocket = try {
            client.newWebSocket(request, object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    socket = webSocket
                    trySend(JamSocketEvent.Connected)
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    trySend(JamSocketEvent.Message(text, clockNowMs()))
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    if (socket === webSocket) socket = null
                    val msg = friendlyNetworkFailure(t)
                    trySend(JamSocketEvent.Failed(msg))
                    close()
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    if (socket === webSocket) socket = null
                    trySend(JamSocketEvent.Disconnected(code, reason))
                    close()
                }
            })
        } catch (t: Throwable) {
            runCatching { if (lowLatencyWifiLock?.isHeld == true) lowLatencyWifiLock.release() }
            releaseEntryOnce()
            throw t
        }
        awaitClose {
            if (socket === webSocket) socket = null
            webSocket.close(1000, "Jam session detached")
            runCatching { if (lowLatencyWifiLock?.isHeld == true) lowLatencyWifiLock.release() }
            releaseEntryOnce()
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
        val payload = JamRepository.buildAddToQueuePayload(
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

    override fun release() {
        discovery.stopScanning()
        clearActiveEndpoint()
    }

    private fun normalizePin(pin: String): String = pin.trim().lowercase(Locale.ROOT)

    private fun installEndpoint(
        target: LocalJamTarget,
        httpBaseUrl: String,
        wsBaseUrl: String,
        preparedEntry: PinnedClientEntry? = null,
    ) {
        val normalizedPin = normalizePin(target.tlsPin)
        val toRetire: PinnedClientEntry?
        synchronized(endpointLock) {
            val current = activeClientEntry
            val nextEntry = when {
                preparedEntry != null -> preparedEntry
                current != null && current.pinNormalized == normalizedPin -> current
                else -> PinnedClientEntry(normalizedPin, clientFactory(target.tlsPin))
            }
            toRetire = if (current !== nextEntry) current else null
            activeTarget = target
            activeHttpBaseUrl = httpBaseUrl
            activeWsBaseUrl = wsBaseUrl
            activeClientEntry = nextEntry
        }
        toRetire?.retire()
    }

    private fun clearActiveEndpoint() {
        socket?.close(1000, "Leaving Jam")
        socket = null
        val toRetire: PinnedClientEntry?
        synchronized(endpointLock) {
            toRetire = activeClientEntry
            activeTarget = null
            activeHttpBaseUrl = null
            activeWsBaseUrl = null
            activeClientEntry = null
        }
        toRetire?.retire()
    }

    private suspend fun resolveTargetByCode(code: String, timeoutMs: Long = 2_400L): LocalJamTarget? {
        val upper = code.trim().uppercase(Locale.ROOT)
        discovery.rooms.value.firstOrNull { it.target.roomCode == upper }?.let { return it.target }
        val wasScanning = discovery.isScanning.value
        discovery.triggerQuickScanBurst()
        val deadline = clockNowMs() + timeoutMs
        while (clockNowMs() < deadline) {
            discovery.rooms.value.firstOrNull { it.target.roomCode == upper }?.let { return it.target }
            delay(150L)
        }
        if (!wasScanning && activeTarget == null) {
            // Leave discovery running while in lobby; caller can stop it on room activation.
        }
        return discovery.rooms.value.firstOrNull { it.target.roomCode == upper }?.target
    }

    private fun acquireEndpoint(roomCode: String): AcquiredEndpoint {
        val hostInfo = LocalJamHostRuntime.activeHost.value
        val upperCode = roomCode.trim().uppercase(Locale.ROOT)
        if (hostInfo != null && hostInfo.target.roomCode == upperCode) {
            var toRetire: PinnedClientEntry? = null
            val acquired = synchronized(endpointLock) {
                val pin = normalizePin(hostInfo.target.tlsPin)
                val current = activeClientEntry
                val entry = if (current != null && current.pinNormalized == pin) {
                    current
                } else {
                    toRetire = current
                    PinnedClientEntry(pin, clientFactory(hostInfo.target.tlsPin)).also {
                        activeClientEntry = it
                    }
                }
                activeTarget = hostInfo.target
                activeHttpBaseUrl = hostInfo.loopbackUrl
                activeWsBaseUrl = hostInfo.loopbackWsUrl
                val client = entry.tryAcquire()
                    ?: throw JamServiceException("Local Jam host is unreachable.", code = "host_unreachable", status = 503)
                AcquiredEndpoint(entry, client, hostInfo.loopbackUrl)
            }
            toRetire?.retire()
            return acquired
        }
        return synchronized(endpointLock) {
            val entry = activeClientEntry
            val httpBase = activeHttpBaseUrl
            val client = entry?.tryAcquire()
            if (entry == null || client == null || httpBase.isNullOrBlank()) {
                if (client != null) entry.release()
                throw JamServiceException("Local Jam host is unreachable.", code = "host_unreachable", status = 503)
            }
            AcquiredEndpoint(entry, client, httpBase)
        }
    }

    private suspend fun executeHttp(
        client: OkHttpClient,
        url: String,
        method: String,
        body: JSONObject?,
        token: String?,
    ): String = withContext(Dispatchers.IO) {
        val builder = Request.Builder().url(url).header("Accept", "application/json")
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
                        ?: "Local Jam request failed (${response.code})."
                    throw JamServiceException(message = message, code = code, status = response.code)
                }
                text
            }
        } catch (err: SSLException) {
            throw JamServiceException(friendlyNetworkFailure(err), code = "tls_pin_mismatch")
        } catch (err: IOException) {
            throw JamServiceException(friendlyNetworkFailure(err), code = "network_unreachable")
        }
    }

    private fun friendlyNetworkFailure(err: Throwable): String = when (err) {
        is SSLException -> "Local Jam room security check failed. Re-scan the Host's QR code."
        is SocketTimeoutException, is ConnectException ->
            "Could not reach the Host phone. This Wi-Fi network may block device-to-device connections—try using a Mobile Hotspot instead."
        else -> err.message ?: "Could not reach the Local Jam host."
    }

    private companion object {
        val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
