package app.lyra.music.data.spotify

import app.lyra.music.data.diagnostics.DiagnosticLog
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import android.os.SystemClock
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import app.lyra.music.data.LyraHttpPool
import app.lyra.music.data.NetworkMonitor
import app.lyra.music.data.source

internal open class SpotifyFailure(message: String, val status: Int? = null) : IOException(message)

/** The saved account itself was refused. Anything else leaves the session in place. */
internal class SpotifyAuthRequired(message: String) : SpotifyFailure(message, 401)

/** HTTP 429: the service asks this account or address to wait before the next request. */
internal class SpotifyRateLimited(message: String, val waitMs: Long) : SpotifyFailure(message, 429)

/**
 * Marks requests made to keep the library available offline. They wait for a rate limit to end and
 * give way to what the user opened.
 */
internal object BackgroundRequests : AbstractCoroutineContextElement(BackgroundRequestsKey)
internal object BackgroundRequestsKey : CoroutineContext.Key<BackgroundRequests>

/** Whether a failed status goes in the diagnostic report: only when the caller didn't expect it. */
internal fun logsFailure(status: Int, expected: Set<Int>): Boolean = status !in expected

internal class SpotifyTransport {
    private val client = LyraHttpPool.baseClient.newBuilder()
        .dispatcher(okhttp3.Dispatcher().apply {
            maxRequests = 32
            maxRequestsPerHost = 12
        })
        .addInterceptor { chain ->
            chain.proceed(chain.request().newBuilder().header("User-Agent", SpotifyAndroid.userAgent).build())
        }
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(true)
        .connectTimeout(10, TimeUnit.SECONDS)
        .callTimeout(20, TimeUnit.SECONDS)
        .build()
    /** Per host: elapsed-realtime instant before which the service asked not to be called. */
    private val limitedUntil = ConcurrentHashMap<String, Long>()
    private val foreground = AtomicInteger()

    /**
     * [expected] are statuses the caller reads as an answer, such as a 404 for a track
     * with no lyrics: they are still thrown, but not logged as failures.
     */
    suspend fun send(request: Request, operation: String, expected: Set<Int> = emptySet()): ByteArray {
        val background = coroutineContext[BackgroundRequestsKey] != null
        val host = request.url.host
        var limited = 0
        if (!background) foreground.incrementAndGet()
        try {
            while (true) {
                if (background) {
                    // What the user opened goes first; the library sync can wait.
                    var waited = 0
                    while (foreground.get() > 0 && waited < MAX_YIELD_MS) { delay(100); waited += 100 }
                }
                val wait = (limitedUntil[host] ?: 0) - SystemClock.elapsedRealtime()
                if (wait > 0) delay(if (background) wait else minOf(wait, MAX_FOREGROUND_WAIT_MS))
                try { return sendOnce(request, operation, expected) }
                catch (failure: SpotifyRateLimited) {
                    limitedUntil.merge(host, SystemClock.elapsedRealtime() + failure.waitMs, ::maxOf)
                    DiagnosticLog.record("http", "rate-limited operation=\"$operation\" wait=${failure.waitMs / 1000}s background=$background")
                    if (++limited > (if (background) MAX_BACKGROUND_RETRIES else MAX_FOREGROUND_RETRIES)) throw failure
                }
            }
        } finally { if (!background) foreground.decrementAndGet() }
    }

    private suspend fun sendOnce(request: Request, operation: String, expected: Set<Int>): ByteArray = suspendCancellableCoroutine { continuation ->
        if (!NetworkMonitor.online.value) {
            continuation.resumeWithException(SpotifyFailure("$operation: connection unavailable."))
            return@suspendCancellableCoroutine
        }
        val call = client.newCall(request)
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (!call.isCanceled()) DiagnosticLog.record("http", "failed operation=\"$operation\" cause=${e.javaClass.simpleName}")
                continuation.resumeWithException(SpotifyFailure("$operation: connection unavailable."))
            }

            override fun onResponse(call: Call, response: Response) {
                response.use {
                    try {
                        if (response.code == 429) {
                            val seconds = response.header("Retry-After")?.trim()?.toLongOrNull()
                            throw SpotifyRateLimited("$operation: Spotify is limiting requests. Try again in a minute.",
                                (seconds ?: DEFAULT_RETRY_AFTER_SECONDS).coerceIn(1, MAX_RETRY_AFTER_SECONDS) * 1000)
                        }
                        if (!response.isSuccessful) {
                            val errorSnippet = runCatching {
                                sanitizeHttpErrorSnippet(response.body.string())
                            }.getOrDefault("")
                            if (logsFailure(response.code, expected)) {
                                val detail = if (errorSnippet.isNotBlank()) " detail=\"$errorSnippet\"" else ""
                                DiagnosticLog.record("http", "status=${response.code} operation=\"$operation\"$detail")
                            }
                            throw SpotifyFailure("$operation: HTTP response ${response.code}.", response.code)
                        }
                        val source = response.body.source()
                        if (source.request(MAX_RESPONSE_BYTES + 1)) {
                            DiagnosticLog.record("http", "too-large operation=\"$operation\"")
                            throw SpotifyFailure("$operation: response too large.")
                        }
                        continuation.resume(source.readByteArray())
                    } catch (failure: IOException) {
                        continuation.resumeWithException(failure)
                    }
                }
            }
        })
    }

    private companion object {
        const val MAX_RESPONSE_BYTES = 8L * 1024 * 1024
        const val DEFAULT_RETRY_AFTER_SECONDS = 5L
        const val MAX_RETRY_AFTER_SECONDS = 120L
        const val MAX_FOREGROUND_WAIT_MS = 15_000L
        const val MAX_FOREGROUND_RETRIES = 2
        const val MAX_BACKGROUND_RETRIES = 6
        const val MAX_YIELD_MS = 10_000
    }
}

/** Reduces an error body to a short printable summary while stripping whitespace/quotes. */
internal fun sanitizeHttpErrorSnippet(raw: String): String {
    if (raw.isBlank()) return ""
    return raw.trim()
        .take(80)
        .map { ch -> if (ch in ' '..'~' && ch != '"' && ch != '\\') ch else ' ' }
        .joinToString("")
        .replace(Regex("\\s+"), " ")
        .trim()
}
