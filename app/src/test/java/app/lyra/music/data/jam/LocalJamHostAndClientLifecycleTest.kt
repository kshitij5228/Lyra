package app.lyra.music.data.jam

import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.SSLException

class LocalJamHostAndClientLifecycleTest {

    private class HostTestContext : ContextWrapper(null) {
        val startedServices = CopyOnWriteArrayList<Intent>()
        val stoppedServices = CopyOnWriteArrayList<Intent>()

        override fun getApplicationContext(): Context = this

        override fun getSystemService(name: String): Any? = null

        override fun getSystemServiceName(serviceClass: Class<*>): String? = null

        override fun startService(service: Intent?): ComponentName? {
            if (service != null) startedServices.add(service)
            return null
        }

        override fun startForegroundService(service: Intent?): ComponentName? {
            if (service != null) startedServices.add(service)
            return null
        }

        override fun stopService(name: Intent?): Boolean {
            if (name != null) stoppedServices.add(name)
            return true
        }
    }

    @After
    fun tearDown() {
        runBlocking {
            LocalJamHostRuntime.setOnExternalStopListener(null)
            LocalJamHostRuntime.stopHostingAndAwait(HostTestContext())
        }
    }

    @Test
    fun stopHostingFromNotificationDeliversRoomClosedBeforeServerTeardown(): Unit = runBlocking {
        val ctx = HostTestContext()
        var wallMs = 1_765_000_000_000L
        var monoMs = 50_000L
        val hostInfo = LocalJamHostRuntime.startHosting(
            context = ctx,
            deviceId = "host_notif_dev",
            displayName = "Host",
            openRoom = true,
            lanIpResolver = { "127.0.0.1" },
            wallClockNowMs = { wallMs },
            monotonicNowMs = { monoMs },
        )
        val guestClient = LocalJamTls.createPinnedOkHttpClient(hostInfo.target.tlsPin)
        val guestMsgs = LinkedBlockingQueue<JSONObject>()
        val guestCloseCodes = LinkedBlockingQueue<Int>()
        val joinResp = guestClient.newCall(
            Request.Builder()
                .url("${hostInfo.loopbackUrl}/api/jam/rooms/${hostInfo.target.roomCode}/join")
                .post(
                    JSONObject().put("deviceId", "guest_notif_dev").put("displayName", "Guest")
                        .toString()
                        .toRequestBody("application/json; charset=utf-8".toMediaType()),
                )
                .build(),
        ).execute().use { resp ->
            assertEquals(200, resp.code)
            JSONObject(resp.body.string())
        }
        val guestWs = guestClient.newWebSocket(
            Request.Builder()
                .url("${hostInfo.loopbackWsUrl}/rooms/${hostInfo.target.roomCode}/ws")
                .header("X-Lyra-Ticket", joinResp.getString("wsTicket"))
                .build(),
            object : WebSocketListener() {
                override fun onMessage(webSocket: WebSocket, text: String) {
                    guestMsgs.offer(JSONObject(text))
                }

                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    guestCloseCodes.offer(code)
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    guestCloseCodes.offer(code)
                }
            },
        )
        assertEquals("ROOM_SNAPSHOT", withTimeout(3_000L) {
            var snap: JSONObject? = null
            while (snap == null) {
                val msg = guestMsgs.poll(500, TimeUnit.MILLISECONDS) ?: continue
                if (msg.optString("type") == "ROOM_SNAPSHOT") snap = msg
            }
            snap.getString("type")
        })

        val listenerInvoked = AtomicBoolean(false)
        val stopCompleted = AtomicBoolean(false)
        LocalJamHostRuntime.setOnExternalStopListener { listenerInvoked.set(true) }

        val stopJob = LocalJamHostRuntime.stopHostingFromNotification(ctx) {
            stopCompleted.set(true)
        }
        stopJob.join()

        assertTrue(listenerInvoked.get())
        assertTrue(stopCompleted.get())
        assertNull(LocalJamHostRuntime.activeHost.value)

        val closedMsg = withTimeout(3_000L) {
            var found: JSONObject? = null
            while (found == null) {
                val msg = guestMsgs.poll(500, TimeUnit.MILLISECONDS) ?: continue
                if (msg.optString("type") == "ROOM_CLOSED") found = msg
            }
            found
        }
        assertEquals("host_closed", closedMsg.getString("reason"))
        assertEquals(4000, withTimeout(3_000L) { guestCloseCodes.poll(3, TimeUnit.SECONDS) })

        guestWs.cancel()
        LocalJamTls.disposeOkHttpClient(guestClient)
    }

    @Test
    fun concurrentStartAndStopHostingAreSerializedCleanly(): Unit = runBlocking {
        val ctx = HostTestContext()
        val monoMs = 10_000L
        coroutineScope {
            val starts = (1..4).map { idx ->
                async(Dispatchers.Default) {
                    LocalJamHostRuntime.startHosting(
                        context = ctx,
                        deviceId = "conc_host_$idx",
                        displayName = "Host $idx",
                        openRoom = true,
                        lanIpResolver = { "127.0.0.1" },
                        monotonicNowMs = { monoMs },
                    )
                }
            }
            val stops = (1..3).map {
                async(Dispatchers.Default) {
                    LocalJamHostRuntime.stopHostingAndAwait(ctx)
                }
            }
            val infos = starts.awaitAll()
            stops.awaitAll()
            assertTrue(infos.all { it.target.roomCode.isNotBlank() })
        }
        LocalJamHostRuntime.stopHostingAndAwait(ctx)
        assertNull(LocalJamHostRuntime.activeHost.value)

        // Subsequent start after concurrent storm succeeds and binds cleanly
        val cleanRestart = LocalJamHostRuntime.startHosting(
            context = ctx,
            deviceId = "conc_host_final",
            displayName = "Final Host",
            openRoom = true,
            lanIpResolver = { "127.0.0.1" },
            monotonicNowMs = { monoMs },
        )
        assertNotNull(LocalJamHostRuntime.activeHost.value)
        assertEquals(cleanRestart.target.roomCode, LocalJamHostRuntime.activeHost.value?.target?.roomCode)
        LocalJamHostRuntime.stopHostingAndAwait(ctx)
        assertNull(LocalJamHostRuntime.activeHost.value)
    }

    @Test
    fun pinnedOkHttpClientReplacementAndFailureDisposeResourcesSafely(): Unit = runBlocking {
        val ctx = HostTestContext()
        val createdClients = CopyOnWriteArrayList<OkHttpClient>()
        val disposedClients = CopyOnWriteArrayList<OkHttpClient>()
        val monoMs = 20_000L

        val client = LocalJamBackendClient(
            context = ctx,
            clockNowMs = { monoMs },
            clientFactory = { pin ->
                LocalJamTls.createPinnedOkHttpClient(pin).also { createdClients.add(it) }
            },
            clientDisposer = { ok ->
                disposedClients.add(ok)
                LocalJamTls.disposeOkHttpClient(ok)
            },
        )

        // Start a real host so joinTarget / restoreTarget / connect exercise real HTTPS + WSS
        val hostInfo = LocalJamHostRuntime.startHosting(
            context = ctx,
            deviceId = "client_leak_host",
            displayName = "Host",
            openRoom = true,
            lanIpResolver = { "127.0.0.1" },
            monotonicNowMs = { monoMs },
        )

        // 1. Failed joinTarget (wrong TLS pin) must immediately dispose the temporary client
        val badTarget = LocalJamTarget(
            host = "127.0.0.1",
            port = hostInfo.target.port,
            roomCode = hostInfo.target.roomCode,
            tlsPin = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",
            openRoom = true,
        )
        val failedJoin = runCatching { client.joinTarget(badTarget, "g1", "Guest") }
        assertTrue(failedJoin.isFailure)
        assertEquals(1, createdClients.size)
        assertEquals(1, disposedClients.size)
        assertTrue(disposedClients[0].dispatcher.executorService.isShutdown)

        // 2. Valid joinTarget installs client #2, and TLS pinning accepts valid pin
        val goodTarget = LocalJamTarget(
            host = "127.0.0.1",
            port = hostInfo.target.port,
            roomCode = hostInfo.target.roomCode,
            tlsPin = hostInfo.target.tlsPin,
            openRoom = true,
        )
        val session = client.joinTarget(goodTarget, "g2", "Guest 2")
        assertEquals(2, createdClients.size)
        assertEquals(1, disposedClients.size)
        assertFalse(createdClients[1].dispatcher.executorService.isShutdown)

        // 3. Same-pin restoreTarget reuses client #2 without leaking or replacing
        client.restoreTarget(goodTarget)
        assertEquals(2, createdClients.size)
        assertEquals(1, disposedClients.size)

        // 4. Open WebSocket holds a borrow on client #2; retiring client #2 via different-pin restoreTarget
        // must NOT dispose client #2 until the WebSocket closes!
        val wsJob = launch {
            client.connect(session.roomCode, session.wsTicket).collect {}
        }
        // Give connect() a brief moment to open the WebSocket and acquire borrow
        delay(200L)
        val otherPinTarget = badTarget.copy(roomCode = "OTHER1")
        client.restoreTarget(otherPinTarget)
        assertEquals(3, createdClients.size)
        // Client #2 must still NOT be disposed while WebSocket is active
        assertFalse(createdClients[1] in disposedClients)
        assertFalse(createdClients[1].dispatcher.executorService.isShutdown)

        // Cancel WebSocket -> awaitClose releases borrow -> client #2 is disposed immediately!
        wsJob.cancel()
        wsJob.join()
        assertTrue(createdClients[1] in disposedClients)
        assertTrue(createdClients[1].dispatcher.executorService.isShutdown)

        // 5. release() disposes client #3 cleanly
        client.release()
        assertEquals(3, disposedClients.size)
        assertTrue(createdClients[2].dispatcher.executorService.isShutdown)
    }

    @Test
    fun tlsPinningRemainsEnforcedAfterLifecycleChanges(): Unit = runBlocking {
        val ctx = HostTestContext()
        val hostInfo = LocalJamHostRuntime.startHosting(
            context = ctx,
            deviceId = "tls_pin_host",
            displayName = "Host",
            openRoom = true,
            lanIpResolver = { "127.0.0.1" },
            monotonicNowMs = { 30_000L },
        )
        val wrongClient = LocalJamTls.createPinnedOkHttpClient(
            "ffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffff",
        )
        val rightClient = LocalJamTls.createPinnedOkHttpClient(hostInfo.target.tlsPin)
        try {
            val wrongRes = runCatching {
                wrongClient.newCall(Request.Builder().url("${hostInfo.loopbackUrl}/healthz").build()).execute()
            }.exceptionOrNull()
            assertTrue("Wrong pin must fail with SSLException, got $wrongRes", wrongRes is SSLException)

            val rightCode = rightClient.newCall(
                Request.Builder().url("${hostInfo.loopbackUrl}/healthz").build(),
            ).execute().use { it.code }
            assertEquals(200, rightCode)
        } finally {
            LocalJamTls.disposeOkHttpClient(wrongClient)
            LocalJamTls.disposeOkHttpClient(rightClient)
        }
    }
}
