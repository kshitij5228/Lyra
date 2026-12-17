package app.lyra.music.data.canvas

import app.lyra.music.data.LyraHttpPool
import app.lyra.music.data.readBoundedString
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

internal const val MAX_CANVAS_RESPONSE_BYTES = 2L * 1024 * 1024

/** One client for every cover lookup, sharing the common pool with bounded call timeouts. */
internal val canvasClient: OkHttpClient by lazy {
    LyraHttpPool.baseClient.newBuilder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .callTimeout(20, TimeUnit.SECONDS)
        .build()
}

/** A GET returning the body (bounded to 2 MiB), or null for failures. A cover is decoration: no failure escapes. */
internal fun canvasGet(url: String, headers: Map<String, String> = emptyMap()): String? {
    val request = Request.Builder().url(url).apply {
        headers.forEach { (name, value) -> header(name, value) }
    }.build()
    return runCatching {
        canvasClient.newCall(request).execute().use { response ->
            if (response.isSuccessful) response.body.readBoundedString(MAX_CANVAS_RESPONSE_BYTES) else null
        }
    }.getOrNull()
}

/** The browser user agent these catalogue endpoints expect; they refuse an unknown one. */
internal const val CANVAS_UA =
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) " +
        "Chrome/122.0.0.0 Safari/537.36"
