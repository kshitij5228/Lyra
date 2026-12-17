package app.lyra.music.data

import app.lyra.music.data.addons.AddonClient
import app.lyra.music.data.lyrics.LyricsProvider
import app.lyra.music.data.lyrics.LyricsProviders
import app.lyra.music.data.lyrics.LyricsQuery
import app.lyra.music.data.spotify.resolveSpotifyDeepLink
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import okhttp3.Call
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.BufferedSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkHttpTest {
    @Test
    fun readBoundedStringAllowsWithinLimitAndRejectsDeclaredOrStreamedOversize() {
        val exact = "hello".toResponseBody("text/plain".toMediaType())
        assertEquals("hello", exact.readBoundedString(5L))

        val declaredTooLarge = "too-long".toResponseBody("text/plain".toMediaType())
        val declaredFailure = runCatching { declaredTooLarge.readBoundedString(5L) }.exceptionOrNull()
        assertTrue(declaredFailure is ResponseTooLargeException)

        // Unknown content length (-1) streaming more bytes than maxBytes must still fail boundedly.
        val unknownLengthBody = object : okhttp3.ResponseBody() {
            override fun contentType() = "application/json".toMediaType()
            override fun contentLength(): Long = -1L
            override fun source(): BufferedSource = Buffer().writeUtf8("abcdef")
        }
        val streamedFailure = runCatching { unknownLengthBody.readBoundedBytes(5L) }.exceptionOrNull()
        assertTrue(streamedFailure is ResponseTooLargeException)
    }

    @Test
    fun addonClientRejectsOversizedManifestResponse() = runBlocking {
        val oversizedJson = "{\"id\":\"big\",\"name\":\"" + "x".repeat(4 * 1024 * 1024 + 64) + "\"}"
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(oversizedJson.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()
        val addon = AddonClient("https://addon.example", httpClient = client)
        try {
            val result = addon.manifest()
            assertTrue(result.isFailure)
            assertTrue(result.exceptionOrNull() is ResponseTooLargeException)
        } finally {
            addon.close()
        }
    }

    @Test
    fun lyricsProvidersRejectsOversizedPayloadGracefully() = runBlocking {
        val oversized = "<tt>" + "a".repeat(4 * 1024 * 1024 + 64) + "</tt>"
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(oversized.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()
        val providers = LyricsProviders(client)
        val result = providers.fetchDetailed(
            LyricsProvider.LRC_RED,
            LyricsQuery("Song", "Artist", "Album", 180),
        )
        assertNull(result)
    }

    @Test
    fun awaitResponseCancelsUnderlyingCallWhenCoroutineIsCancelled() = runBlocking {
        ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { server ->
            val accepted = CountDownLatch(1)
            val clientRef = AtomicReference<Call?>(null)
            val worker = Thread {
                runCatching { server.accept().use { Thread.sleep(5_000L) } }
            }.apply { isDaemon = true; start() }

            val client = OkHttpClient.Builder()
                .readTimeout(10, TimeUnit.SECONDS)
                .build()
            val call = client.newCall(Request.Builder().url("http://127.0.0.1:${server.localPort}/slow").build())
            clientRef.set(call)

            val job = async(Dispatchers.IO) {
                accepted.countDown()
                call.awaitResponse().use { }
            }
            assertTrue(accepted.await(2, TimeUnit.SECONDS))
            delay(50L)
            job.cancel()
            val outcome = runCatching { job.await() }.exceptionOrNull()
            assertTrue(outcome is CancellationException)
            assertTrue("Expected OkHttp call to be cancelled", call.isCanceled())
            worker.interrupt()
        }
    }

    @Test
    fun spotifyDeepLinkReturnsNullOnIoExceptionAndAcceptsValidShortLinkRedirect() = runBlocking {
        val failingClient = OkHttpClient.Builder()
            .addInterceptor(Interceptor { throw IOException("network unavailable") })
            .build()
        val failed = resolveSpotifyDeepLink("https://spotify.link/testshort", httpClient = failingClient)
        assertNull(failed)

        val redirectClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val resolvedReq = Request.Builder()
                    .url("https://open.spotify.com/track/4uLU6hMCjMI75M1A2tKUQC")
                    .build()
                Response.Builder()
                    .request(resolvedReq)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body("".toResponseBody("text/html".toMediaType()))
                    .build()
            }
            .build()
        val resolved = resolveSpotifyDeepLink("https://spotify.link/testshort", httpClient = redirectClient)
        assertNotNull(resolved)
        assertEquals("spotify:track:4uLU6hMCjMI75M1A2tKUQC", resolved?.id)
    }

    @Test
    fun addonClientCloseCancelsOutstandingWork() = runBlocking {
        ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { server ->
            val started = CountDownLatch(1)
            val serverThread = Thread {
                runCatching {
                    server.accept().use {
                        started.countDown()
                        Thread.sleep(5_000L)
                    }
                }
            }.apply { isDaemon = true; start() }

            val client = OkHttpClient.Builder()
                .readTimeout(10, TimeUnit.SECONDS)
                .build()
            val addon = AddonClient("http://127.0.0.1:${server.localPort}", httpClient = client)
            val deferred = async(Dispatchers.IO) { addon.manifest() }
            assertTrue(started.await(2, TimeUnit.SECONDS))
            addon.close()
            val error = runCatching { deferred.await() }.exceptionOrNull()
            assertTrue(error is CancellationException)
            serverThread.interrupt()
        }
    }
}
