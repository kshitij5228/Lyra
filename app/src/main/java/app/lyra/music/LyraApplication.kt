package app.lyra.music

import android.app.Application
import app.lyra.music.data.NetworkMonitor
import app.lyra.music.data.diagnostics.DiagnosticLog
import app.lyra.music.data.youtube.TrackMatcher
import app.lyra.music.data.youtube.YouTubeAccount
import app.lyra.music.data.youtube.YouTubeMusic
import app.lyra.music.BuildConfig
import app.lyra.music.playback.JamPlaybackHooks
import app.lyra.music.ui.viewmodel.JamViewModel
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import timber.log.Timber
import java.io.File

class LyraApplication : Application(), ImageLoaderFactory {
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val jamSession: JamViewModel by lazy { JamViewModel(this) }

    override fun onCreate() {
        super.onCreate()
        DiagnosticLog.prepare(this)
        DiagnosticLog.catchCrashes()
        Timber.plant(object : Timber.Tree() {
            override fun log(priority: Int, tag: String?, message: String, t: Throwable?) {
                val level = when (priority) {
                    android.util.Log.ERROR, android.util.Log.ASSERT -> DiagnosticLog.Level.ERROR
                    android.util.Log.WARN -> DiagnosticLog.Level.WARNING
                    else -> return
                }
                val detail = if (t == null) message else "$message (${t.javaClass.simpleName})"
                DiagnosticLog.record(tag ?: "app", detail, level)
            }
        })
        DiagnosticLog.record("startup", "version=${BuildConfig.VERSION_NAME} build=${BuildConfig.VERSION_CODE} android=${android.os.Build.VERSION.SDK_INT} device=${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}")
        NetworkMonitor.start(this)
        YouTubeMusic.init(this)
        TrackMatcher.init(this)
        YouTubeAccount.attach(this)
        JamPlaybackHooks.controller = jamSession
        jamSession.restoreSavedSessionIfPresent()
        appScope.launch {
            app.lyra.music.data.preferences.SettingsStore.preload(this@LyraApplication)
            app.lyra.music.data.addons.AddonStore.preload(this@LyraApplication)
            preloadPlaybackCaches()
            DiagnosticLog.init(this@LyraApplication)
            DiagnosticLog.recordPastExits(this@LyraApplication)
            YouTubeAccount.init(this@LyraApplication)
        }
    }

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    private fun preloadPlaybackCaches() {
        app.lyra.music.playback.AudioCache.preload(this)
        app.lyra.music.playback.DownloadCenter.preloadCache(this)
    }

    /** Covers stay on disk whatever the CDN's cache headers say: they never change for a given address. */
    override fun newImageLoader(): ImageLoader = ImageLoader.Builder(this)
        .memoryCache {
            MemoryCache.Builder(this)
                .maxSizePercent(0.20)
                .build()
        }
        .diskCache {
            DiskCache.Builder().directory(File(noBackupFilesDir, "image-cache")).maxSizeBytes(IMAGE_CACHE_BYTES).build()
        }
        .respectCacheHeaders(false)
        .crossfade(false)
        // Dedicated pool/dispatcher so image bursts never starve playback or API requests (and vice versa).
        .okHttpClient {
            val imageDispatcher = okhttp3.Dispatcher().apply {
                maxRequests = 64
                maxRequestsPerHost = 16
            }
            val imagePool = okhttp3.ConnectionPool(16, 5, java.util.concurrent.TimeUnit.MINUTES)
            YouTubeMusic.http.newBuilder()
                .dispatcher(imageDispatcher)
                .connectionPool(imagePool)
                .connectTimeout(8, java.util.concurrent.TimeUnit.SECONDS)
                .readTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
                .callTimeout(20, java.util.concurrent.TimeUnit.SECONDS)
                .build()
        }
        .build()

    private companion object { const val IMAGE_CACHE_BYTES = 1024L * 1024 * 1024 }
}
