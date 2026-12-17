package app.lyra.music.data.jam

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.SocketException
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Base64
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket

/**
 * Embedded HTTPS + RFC-6455 WSS server hosting [LocalJamRoomEngine] on Android's native
 * `SSLServerSocket` using our ephemeral per-session TLS certificate ([LocalJamTlsIdentity]).
 *
 * Works identically on Android API 26+ (with zero Ktor-CIO TLS limitations or Netty bloat)
 * and JVM integration tests, keeping release `usesCleartextTraffic="false"` completely intact.
 */
internal class LocalJamHttpServer(
    private val roomEngine: LocalJamRoomEngine,
    val tlsIdentity: LocalJamTlsIdentity = LocalJamTls.generateEphemeralIdentity(),
) {
    @OptIn(ExperimentalSerializationApi::class)
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }

    private val lifecycleLock = Any()
    private var scope: CoroutineScope? = null
    private var acceptJob: Job? = null
    private val activeClientSockets = ConcurrentHashMap.newKeySet<SSLSocket>()
    private val joinAttemptLimiter = LocalJamJoinAttemptLimiter()
    @Volatile private var serverSocket: SSLServerSocket? = null
    @Volatile var boundPort: Int = 0
        private set

    fun start(host: String = "0.0.0.0", requestedPort: Int = 0): Int {
        stop()
        val bindAddr = InetAddress.getByName(host)
        val srv = tlsIdentity.sslContext.serverSocketFactory
            .createServerSocket(requestedPort, 64, bindAddr) as SSLServerSocket
        srv.reuseAddress = true

        val srvScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val job = srvScope.launch {
            while (isActive && !srv.isClosed) {
                val client = try {
                    (srv.accept() as SSLSocket).apply {
                        tcpNoDelay = true
                    }
                } catch (_: SocketException) {
                    break
                } catch (_: IOException) {
                    if (srv.isClosed) break
                    continue
                }
                activeClientSockets.add(client)
                srvScope.launch {
                    handleConnection(client)
                }
            }
        }
        synchronized(lifecycleLock) {
            serverSocket = srv
            boundPort = srv.localPort
            scope = srvScope
            acceptJob = job
        }
        return srv.localPort
    }

    fun stop() {
        val oldServer: SSLServerSocket?
        val oldAcceptJob: Job?
        val oldScope: CoroutineScope?
        synchronized(lifecycleLock) {
            oldServer = serverSocket
            oldAcceptJob = acceptJob
            oldScope = scope
            serverSocket = null
            acceptJob = null
            scope = null
            boundPort = 0
        }
        runCatching { oldServer?.close() }
        val socketsToClose = activeClientSockets.toList()
        activeClientSockets.clear()
        socketsToClose.forEach { sock -> runCatching { sock.close() } }
        oldAcceptJob?.cancel()
        oldScope?.let {
            runCatching { it.coroutineContext[Job]?.cancel() }
        }
    }

    suspend fun stopAndJoin() {
        val jobs = synchronized(lifecycleLock) {
            listOfNotNull(acceptJob, scope?.coroutineContext?.get(Job))
        }
        stop()
        jobs.forEach { job -> runCatching { job.cancelAndJoin() } }
    }

    private suspend fun handleConnection(socket: SSLSocket) {
        try {
            socket.soTimeout = 45_000
            socket.startHandshake()
            val input = BufferedInputStream(socket.inputStream, 16 * 1024)
            val output = socket.outputStream

            val req = readHttpRequest(input) ?: run {
                socket.close()
                return
            }

            val upgrade = req.headers["upgrade"]?.lowercase(Locale.ROOT)
            val wsPathMatch = WS_PATH_REGEX.matchEntire(req.path)
            if (req.method == "GET" && upgrade == "websocket" && wsPathMatch != null) {
                handleWebSocketUpgrade(socket, input, output, req, wsPathMatch.groupValues[1])
                return
            }

            handleHttpRequest(output, req, socket.inetAddress?.hostAddress.orEmpty())
            output.flush()
            socket.close()
        } catch (_: Throwable) {
            runCatching { socket.close() }
        } finally {
            activeClientSockets.remove(socket)
        }
    }

    private suspend fun handleHttpRequest(output: OutputStream, req: ParsedHttpRequest, remoteAddress: String) {
        if (req.method == "GET" && req.path == "/healthz") {
            val payload = JSONObject()
                .put("ok", true)
                .put("service", "lyra-local-jam")
                .toString()
            writeHttpResponse(output, 200, "OK", payload)
            return
        }

        JOIN_REGEX.matchEntire(req.path)?.let { match ->
            if (req.method != "POST") return writeHttpError(output, 405, "method_not_allowed", "Method not allowed.")
            if (!joinAttemptLimiter.canAttempt(remoteAddress)) {
                return writeHttpError(output, 429, "rate_limited", "Too many join attempts. Please wait and retry.")
            }
            val code = match.groupValues[1]
            val body = runCatching { JSONObject(req.bodyText) }.getOrNull()
                ?: return writeHttpError(output, 400, "invalid_request", "Expected JSON body.")
            try {
                val bearer = extractBearer(req.headers["authorization"])
                val session = roomEngine.joinRoom(
                    code = code,
                    deviceId = body.optString("deviceId"),
                    displayName = body.optString("displayName"),
                    providedJoinSecret = body.optString("joinSecret").takeIf { it.isNotBlank() },
                    providedBearerToken = bearer,
                )
                joinAttemptLimiter.recordSuccess(remoteAddress)
                writeHttpResponse(output, 200, "OK", json.encodeToString(JamAuthSession.serializer(), session))
            } catch (err: LocalJamHttpException) {
                joinAttemptLimiter.recordFailure(remoteAddress)
                writeHttpError(output, err.status, err.code, "Jam room not found or invite is invalid.")
            }
            return
        }

        TICKET_REGEX.matchEntire(req.path)?.let { match ->
            if (req.method != "POST") return writeHttpError(output, 405, "method_not_allowed", "Method not allowed.")
            val code = match.groupValues[1]
            val bearer = extractBearer(req.headers["authorization"])
                ?: return writeHttpError(output, 401, "unauthorized", "Missing Bearer token.")
            try {
                val ticket = roomEngine.issueWsTicket(code, bearer)
                writeHttpResponse(output, 200, "OK", json.encodeToString(JamWsTicket.serializer(), ticket))
            } catch (err: LocalJamHttpException) {
                writeHttpError(output, err.status, err.code, err.message)
            }
            return
        }

        LEAVE_REGEX.matchEntire(req.path)?.let { match ->
            if (req.method != "POST") return writeHttpError(output, 405, "method_not_allowed", "Method not allowed.")
            val code = match.groupValues[1]
            val bearer = extractBearer(req.headers["authorization"])
                ?: return writeHttpError(output, 401, "unauthorized", "Missing Bearer token.")
            try {
                roomEngine.leaveRoomHttp(code, bearer)
                writeHttpResponse(output, 200, "OK", """{"ok":true}""")
            } catch (err: LocalJamHttpException) {
                writeHttpError(output, err.status, err.code, err.message)
            }
            return
        }

        ROOM_REGEX.matchEntire(req.path)?.let { match ->
            if (req.method != "GET") return writeHttpError(output, 405, "method_not_allowed", "Method not allowed.")
            val code = match.groupValues[1]
            val bearer = extractBearer(req.headers["authorization"])
                ?: return writeHttpError(output, 401, "unauthorized", "Missing Bearer token.")
            try {
                val snapshot = roomEngine.getSnapshot(code, bearer)
                val wrapper = JSONObject()
                    .put("snapshot", JSONObject(json.encodeToString(JamRoomSnapshot.serializer(), snapshot)))
                    .toString()
                writeHttpResponse(output, 200, "OK", wrapper)
            } catch (err: LocalJamHttpException) {
                writeHttpError(output, err.status, err.code, err.message)
            }
            return
        }

        writeHttpError(output, 404, "not_found", "Unknown endpoint.")
    }

    private suspend fun handleWebSocketUpgrade(
        socket: SSLSocket,
        input: BufferedInputStream,
        output: OutputStream,
        req: ParsedHttpRequest,
        code: String,
    ) {
        val wsKey = req.headers["sec-websocket-key"]?.trim().orEmpty()
        val ticket = req.headers["x-lyra-ticket"]?.trim().orEmpty()
        if (wsKey.isBlank() || ticket.isBlank()) {
            writeHttpError(output, 401, "unauthorized", "Missing WebSocket handshake ticket.")
            output.flush()
            socket.close()
            return
        }

        val connId = "ws_${UUID.randomUUID().toString().replace("-", "").take(12)}"
        val writeMutex = Mutex()
        val clientAdapter = object : LocalJamClientSocket {
            override val connectionId: String = connId
            override suspend fun sendText(text: String) {
                writeMutex.withLock {
                    if (!socket.isClosed) {
                        writeWsFrame(output, opcode = 0x1, payload = text.toByteArray(StandardCharsets.UTF_8))
                        output.flush()
                    }
                }
            }

            override suspend fun close(code: Int, reason: String) {
                writeMutex.withLock {
                    if (!socket.isClosed) {
                        val reasonBytes = reason.toByteArray(StandardCharsets.UTF_8).take(120).toByteArray()
                        val body = ByteArray(2 + reasonBytes.size)
                        body[0] = ((code ushr 8) and 0xFF).toByte()
                        body[1] = (code and 0xFF).toByte()
                        reasonBytes.copyInto(body, destinationOffset = 2)
                        runCatching {
                            writeWsFrame(output, opcode = 0x8, payload = body)
                            output.flush()
                        }
                        runCatching { socket.close() }
                    }
                }
            }
        }

        // Send HTTP 101 first ONLY after verifying the single-use ticket? Wait: if ticket is valid, consumeWsTicketAndAttach
        // enqueues ROOM_SNAPSHOT asynchronously via scope; so send 101 first AFTER validating via consumeWsTicketAndAttach,
        // holding writeMutex until 101 is written so ROOM_SNAPSHOT cannot overtake 101!
        var attachedId: String? = null
        writeMutex.withLock {
            attachedId = roomEngine.consumeWsTicketAndAttach(code, ticket, clientAdapter)
            if (attachedId == null) {
                writeHttpError(output, 401, "unauthorized", "Invalid or expired WS ticket.")
                output.flush()
                socket.close()
                return
            }
            val accept = computeWsAccept(wsKey)
            val handshake = buildString {
                append("HTTP/1.1 101 Switching Protocols\r\n")
                append("Upgrade: websocket\r\n")
                append("Connection: Upgrade\r\n")
                append("Sec-WebSocket-Accept: ").append(accept).append("\r\n")
                append("\r\n")
            }
            output.write(handshake.toByteArray(StandardCharsets.US_ASCII))
            output.flush()
        }

        socket.soTimeout = 0
        try {
            val fragmented = ByteArrayOutputStream()
            var fragmentedOpcode = -1
            while (!socket.isClosed) {
                val frame = readWsFrame(input) ?: break
                when (frame.opcode) {
                    0x8 -> { // Close
                        runCatching { clientAdapter.close(1000, "Client closed") }
                        break
                    }
                    0x9 -> { // Ping -> Pong
                        writeMutex.withLock {
                            if (!socket.isClosed) {
                                writeWsFrame(output, opcode = 0xA, payload = frame.payload)
                                output.flush()
                            }
                        }
                    }
                    0xA -> Unit // Pong
                    0x2 -> { // Binary rejected per protocol
                        runCatching { clientAdapter.close(1003, "Binary frames are rejected") }
                        break
                    }
                    0x1 -> { // Text
                        if (frame.fin) {
                            roomEngine.handleClientMessage(connId, String(frame.payload, StandardCharsets.UTF_8))
                        } else {
                            fragmented.reset()
                            fragmentedOpcode = 0x1
                            fragmented.write(frame.payload)
                        }
                    }
                    0x0 -> { // Continuation
                        if (fragmentedOpcode == 0x1) {
                            if (fragmented.size() + frame.payload.size > MAX_WS_FRAME_BYTES) {
                                runCatching { clientAdapter.close(1009, "Frame too large") }
                                break
                            }
                            fragmented.write(frame.payload)
                            if (frame.fin) {
                                val text = String(fragmented.toByteArray(), StandardCharsets.UTF_8)
                                fragmented.reset()
                                fragmentedOpcode = -1
                                roomEngine.handleClientMessage(connId, text)
                            }
                        }
                    }
                }
            }
        } finally {
            roomEngine.onSocketDisconnected(connId)
            runCatching { socket.close() }
        }
    }

    private data class ParsedHttpRequest(
        val method: String,
        val path: String,
        val headers: Map<String, String>,
        val bodyText: String,
    )

    private data class WsFrame(val fin: Boolean, val opcode: Int, val payload: ByteArray)

    private fun readHttpRequest(input: BufferedInputStream): ParsedHttpRequest? {
        val headerBytes = ByteArrayOutputStream()
        var matched = 0
        while (headerBytes.size() < 16 * 1024) {
            val b = input.read()
            if (b == -1) return null
            headerBytes.write(b)
            matched = when {
                (matched == 0 || matched == 2) && b == '\r'.code -> matched + 1
                (matched == 1 || matched == 3) && b == '\n'.code -> matched + 1
                b == '\r'.code -> 1
                else -> 0
            }
            if (matched == 4) break
        }
        val rawHeaders = String(headerBytes.toByteArray(), StandardCharsets.US_ASCII)
        val lines = rawHeaders.split("\r\n").filter { it.isNotEmpty() }
        if (lines.isEmpty()) return null
        val reqParts = lines.first().split(' ')
        if (reqParts.size < 2) return null
        val method = reqParts[0].uppercase(Locale.ROOT)
        val path = reqParts[1].substringBefore('?')

        val headers = HashMap<String, String>()
        for (i in 1 until lines.size) {
            val idx = lines[i].indexOf(':')
            if (idx > 0) {
                headers[lines[i].substring(0, idx).trim().lowercase(Locale.ROOT)] =
                    lines[i].substring(idx + 1).trim()
            }
        }
        val contentLength = headers["content-length"]?.toIntOrNull()?.coerceIn(0, MAX_HTTP_BODY_BYTES) ?: 0
        val bodyBytes = ByteArray(contentLength)
        var readTotal = 0
        while (readTotal < contentLength) {
            val n = input.read(bodyBytes, readTotal, contentLength - readTotal)
            if (n < 0) break
            readTotal += n
        }
        return ParsedHttpRequest(
            method = method,
            path = path,
            headers = headers,
            bodyText = if (readTotal > 0) String(bodyBytes, 0, readTotal, StandardCharsets.UTF_8) else "",
        )
    }

    private fun writeHttpResponse(output: OutputStream, status: Int, reason: String, jsonBody: String) {
        val bodyBytes = jsonBody.toByteArray(StandardCharsets.UTF_8)
        val headers = buildString {
            append("HTTP/1.1 ").append(status).append(' ').append(reason).append("\r\n")
            append("Content-Type: application/json; charset=utf-8\r\n")
            append("Content-Length: ").append(bodyBytes.size).append("\r\n")
            append("Connection: close\r\n")
            append("\r\n")
        }
        output.write(headers.toByteArray(StandardCharsets.US_ASCII))
        output.write(bodyBytes)
    }

    private fun writeHttpError(output: OutputStream, status: Int, code: String, message: String) {
        val reason = when (status) {
            400 -> "Bad Request"
            401 -> "Unauthorized"
            403 -> "Forbidden"
            404 -> "Not Found"
            405 -> "Method Not Allowed"
            409 -> "Conflict"
            else -> "Error"
        }
        val body = JSONObject().put("error", code).put("message", message).toString()
        writeHttpResponse(output, status, reason, body)
    }

    private fun readWsFrame(input: InputStream): WsFrame? {
        val b1 = input.read()
        if (b1 < 0) return null
        val b2 = input.read()
        if (b2 < 0) return null

        val fin = (b1 and 0x80) != 0
        val opcode = b1 and 0x0F
        val masked = (b2 and 0x80) != 0
        var length = (b2 and 0x7F).toLong()
        if (length == 126L) {
            val hi = input.read()
            val lo = input.read()
            if (hi < 0 || lo < 0) return null
            length = ((hi shl 8) or lo).toLong()
        } else if (length == 127L) {
            var acc = 0L
            for (i in 0 until 8) {
                val next = input.read()
                if (next < 0) return null
                acc = (acc shl 8) or next.toLong()
            }
            length = acc
        }
        if (length < 0L || length > MAX_WS_FRAME_BYTES) {
            throw IOException("WS frame too large: $length")
        }
        val maskKey = if (masked) readFully(input, 4) else null
        val payload = readFully(input, length.toInt())
        if (maskKey != null) {
            for (i in payload.indices) {
                payload[i] = (payload[i].toInt() xor maskKey[i % 4].toInt()).toByte()
            }
        }
        return WsFrame(fin, opcode, payload)
    }

    private fun writeWsFrame(output: OutputStream, opcode: Int, payload: ByteArray) {
        output.write(0x80 or (opcode and 0x0F))
        val len = payload.size
        when {
            len <= 125 -> output.write(len)
            len <= 65_535 -> {
                output.write(126)
                output.write((len ushr 8) and 0xFF)
                output.write(len and 0xFF)
            }
            else -> {
                output.write(127)
                val l = len.toLong()
                for (shift in 56 downTo 0 step 8) {
                    output.write(((l ushr shift) and 0xFFL).toInt())
                }
            }
        }
        if (payload.isNotEmpty()) output.write(payload)
    }

    private fun readFully(input: InputStream, count: Int): ByteArray {
        val out = ByteArray(count)
        var off = 0
        while (off < count) {
            val n = input.read(out, off, count - off)
            if (n < 0) throw EOFException("Unexpected EOF on WebSocket stream")
            off += n
        }
        return out
    }

    private fun computeWsAccept(clientKey: String): String {
        val sha1 = MessageDigest.getInstance("SHA-1")
            .digest((clientKey + WS_GUID).toByteArray(StandardCharsets.US_ASCII))
        return Base64.getEncoder().encodeToString(sha1)
    }

    private fun extractBearer(header: String?): String? {
        if (header.isNullOrBlank()) return null
        val clean = header.trim()
        if (!clean.startsWith("Bearer ", ignoreCase = true)) return null
        return clean.substring(7).trim().takeIf { it.isNotEmpty() }
    }

    private companion object {
        const val WS_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"
        const val MAX_HTTP_BODY_BYTES = 128 * 1024
        const val MAX_WS_FRAME_BYTES = 64 * 1024
        val ROOM_REGEX = Regex("^/api/jam/rooms/([A-Za-z0-9_-]{4,16})$")
        val JOIN_REGEX = Regex("^/api/jam/rooms/([A-Za-z0-9_-]{4,16})/join$")
        val TICKET_REGEX = Regex("^/api/jam/rooms/([A-Za-z0-9_-]{4,16})/ws-ticket$")
        val LEAVE_REGEX = Regex("^/api/jam/rooms/([A-Za-z0-9_-]{4,16})/leave$")
        val WS_PATH_REGEX = Regex("^/api/jam/rooms/([A-Za-z0-9_-]{4,16})/ws$")
    }
}

/** Small in-memory per-peer throttle for failed Local Jam invite attempts. */
internal class LocalJamJoinAttemptLimiter(
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val maxFailures: Int = 5,
    private val windowMs: Long = 60_000L,
    private val maxPeers: Int = 512,
) {
    private data class FailureWindow(var startedAt: Long, var failures: Int)
    private val lock = Any()
    private val peers = LinkedHashMap<String, FailureWindow>()

    fun canAttempt(peer: String): Boolean = synchronized(lock) {
        val now = nowMs()
        prune(now)
        val entry = peers[peer] ?: return@synchronized true
        now - entry.startedAt >= windowMs || entry.failures < maxFailures
    }

    fun recordFailure(peer: String) = synchronized(lock) {
        if (peer.isBlank()) return@synchronized
        val now = nowMs()
        prune(now)
        val entry = peers[peer]
        if (entry == null || now - entry.startedAt >= windowMs) {
            if (peers.size >= maxPeers) peers.entries.iterator().run { if (hasNext()) { next(); remove() } }
            peers[peer] = FailureWindow(now, 1)
        } else {
            entry.failures++
        }
    }

    fun recordSuccess(peer: String) = synchronized(lock) { peers.remove(peer); Unit }

    private fun prune(now: Long) {
        peers.entries.removeAll { now - it.value.startedAt >= windowMs }
    }
}
