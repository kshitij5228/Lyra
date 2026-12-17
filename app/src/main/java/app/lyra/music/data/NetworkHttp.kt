package app.lyra.music.data

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.ResponseBody

/** Signals that an HTTP response exceeded its caller's permitted maximum byte budget. */
internal class ResponseTooLargeException(maxBytes: Long) :
    IOException("HTTP response exceeded maximum size of $maxBytes bytes")

/**
 * Shared OkHttp pool/dispatcher infrastructure for non-Jam LYRA HTTP clients.
 * Subscribes once to [NetworkMonitor.onConnectionsInvalidated] so idle/stale sockets are evicted
 * cleanly on connectivity changes while preserving each caller's own timeouts/interceptors.
 */
internal object LyraHttpPool {
    val baseClient: OkHttpClient by lazy {
        val dispatcher = okhttp3.Dispatcher().apply {
            maxRequests = 128
            maxRequestsPerHost = 24
        }
        val pool = okhttp3.ConnectionPool(24, 5, TimeUnit.MINUTES)
        OkHttpClient.Builder()
            .dispatcher(dispatcher)
            .connectionPool(pool)
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .callTimeout(30, TimeUnit.SECONDS)
            .build()
            .also { shared ->
                NetworkMonitor.onConnectionsInvalidated {
                    if (!NetworkMonitor.online.value) shared.dispatcher.cancelAll()
                    shared.dispatcher.executorService.execute { shared.connectionPool.evictAll() }
                }
            }
    }
}

/**
 * Reads at most [maxBytes] from this response body without buffering unbounded payloads into memory.
 * Throws [ResponseTooLargeException] when `Content-Length` or streamed bytes exceed [maxBytes].
 */
internal fun ResponseBody.readBoundedBytes(maxBytes: Long): ByteArray {
    require(maxBytes >= 0L)
    val declaredLength = contentLength()
    if (declaredLength > maxBytes) {
        throw ResponseTooLargeException(maxBytes)
    }
    val buffered = source()
    if (buffered.request(maxBytes + 1L)) {
        throw ResponseTooLargeException(maxBytes)
    }
    return buffered.readByteArray()
}

/** Reads at most [maxBytes] from this response body decoded using its charset (default UTF-8). */
internal fun ResponseBody.readBoundedString(maxBytes: Long): String {
    val charset = contentType()?.charset(Charsets.UTF_8) ?: Charsets.UTF_8
    return String(readBoundedBytes(maxBytes), charset)
}

/** Awaits an OkHttp [Call] while propagating coroutine cancellation directly to `call.cancel()`. */
internal suspend fun Call.awaitResponse(): Response = suspendCancellableCoroutine { continuation ->
    continuation.invokeOnCancellation { cancel() }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            if (continuation.isActive) {
                continuation.resumeWithException(e)
            }
        }

        override fun onResponse(call: Call, response: Response) {
            if (continuation.isActive) {
                continuation.resume(response)
            } else {
                response.close()
            }
        }
    })
}
