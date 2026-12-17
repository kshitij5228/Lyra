package app.lyra.music.playback

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.IBinder
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.NoOpCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.offline.*
import app.lyra.music.MainActivity
import app.lyra.music.R
import app.lyra.music.data.*
import app.lyra.music.data.storage.AtomicFileStore
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import java.io.File
import java.util.concurrent.Executors

data class DownloadedTrack(
    val track: Music, val isComplete: Boolean, val percent: Float,
    val bytes: Long = 0, val totalBytes: Long = 0, val failed: Boolean = false,
    val queued: Boolean = false, val paused: Boolean = false,
)

/** Persistent user requests share track files; a foreground service owns preparation and transfer. */
@UnstableApi
object DownloadCenter {
    private var cache: SimpleCache? = null
    private var manager: DownloadManager? = null
    private var app: Context? = null
    private val recordsLock = Any()
    private var records = linkedMapOf<String, DownloadCollection>()
    private val failed = hashSetOf<String>()
    private val failures = hashMapOf<String, () -> Unit>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mutable = MutableStateFlow<Map<String, DownloadedTrack>>(emptyMap())
    val downloads = mutable.asStateFlow()
    private val mutableCollections = MutableStateFlow<Map<String, CollectionProgress>>(emptyMap())
    val collections = mutableCollections.asStateFlow()
    private val samples = ArrayDeque<Pair<Long, Long>>()
    private var speed = 0.0
    private var loaded = false
    private var migrateLegacy = false
    private var preparation: Pair<String, Job>? = null
    private var sweep: Job? = null
    private val mutableBytes = MutableStateFlow(0L)
    /** Bytes actually held by explicit downloads, refreshed once removals have been swept. */
    val storedBytes = mutableBytes.asStateFlow()

    private fun collectionStore(context: Context): AtomicFileStore =
        AtomicFileStore(File(context.applicationContext.noBackupFilesDir, "download-collections.json"))

    @Synchronized fun cache(context: Context): SimpleCache = cache ?: SimpleCache(
        File(context.applicationContext.noBackupFilesDir, "offline-audio"), NoOpCacheEvictor(), AudioCache.database(context),
    ).also { cache = it }

    /** Warms the offline audio cache and database provider off the main thread. */
    fun preloadCache(context: Context) {
        cache(context.applicationContext)
    }

    @Synchronized fun manager(context: Context): DownloadManager = manager ?: run {
        val application = context.applicationContext
        app = application
        if (!loaded) {
            val loadedState = loadCollectionsWithRecovery(collectionStore(application))
            // Recover existing Media3 downloads both on v1.1.0 upgrades and if metadata was corrupted.
            migrateLegacy = loadedState.preserveExistingDownloads
            synchronized(recordsLock) {
                records = loadedState.collections.associateByTo(linkedMapOf()) { it.item.id }
            }
            loaded = true
        }
        val executor = Executors.newFixedThreadPool(2)
        // Every track is kept as its YouTube Music file. Those have no length before they are opened:
        // the chain writes them whole. Earlier Spotify HLS requests only ever need removing, which a
        // progressive downloader does by key; the sweep then releases their segments.
        val youtubeWriter = CacheDataSource.Factory().setCache(cache(application)).setCacheKeyFactory(AudioCache.keys)
            .setUpstreamDataSourceFactory(CacheDataSource.Factory().setCache(AudioCache.cache(application)).setCacheKeyFactory(AudioCache.keys)
                .setCacheWriteDataSinkFactory(null).setUpstreamDataSourceFactory(YouTubeDataSource.Factory(application)))
        val downloaders = DownloaderFactory { request ->
            ProgressiveDownloader(androidx.media3.common.MediaItem.Builder().setUri(request.uri).setCustomCacheKey(request.customCacheKey).build(), youtubeWriter, executor)
        }
        DownloadManager(application, DefaultDownloadIndex(AudioCache.database(application)), downloaders).also { created ->
            manager = created
            created.maxParallelDownloads = 2
            created.addListener(object : DownloadManager.Listener {
                override fun onInitialized(downloadManager: DownloadManager) {
                    // Existing 1.1.0 downloads or recovered orphaned manifests stay preserved as singles.
                    publish()
                    synchronized(recordsLock) {
                        if (migrateLegacy) {
                            mutable.value.values
                                .filter { entry -> records.values.none { record -> record.tracks.any { it.id == entry.track.id } } }
                                .forEach { records[it.track.id] = DownloadCollection(it.track, listOf(it.track)) }
                        }
                        migrateLegacy = false
                        val kept = records.values.flatMap { it.tracks }.mapTo(hashSetOf()) { it.id }
                        val orphaned = mutableListOf<String>()
                        downloadManager.downloadIndex.getDownloads().use { cursor -> while (cursor.moveToNext()) {
                            val request = cursor.download.request
                            // Spotify HLS files from the native-engine builds can no longer play:
                            // drop them, and their collections queue them again from YouTube Music.
                            if (request.id !in kept || request.uri.scheme != YouTubeUris.SCHEME) orphaned.add(request.id)
                        } }
                        orphaned.forEach(downloadManager::removeDownload)
                    }
                    save(); publish()
                    // Also reclaims audio left behind by removals made before this sweep existed.
                    scheduleSweep()
                }
                override fun onDownloadChanged(downloadManager: DownloadManager, download: Download, finalException: Exception?) {
                    onDownloadStateTransition(download.request.id, download.state)
                    publish()
                    if (download.state == Download.STATE_COMPLETED) scope.launch(Dispatchers.IO) { AudioIndex.get(application).flush() }
                }
                override fun onDownloadRemoved(downloadManager: DownloadManager, download: Download) { publish(); scheduleSweep() }
            })
            scope.launch { NetworkMonitor.online.collect { online ->
                if (online) created.resumeDownloads() else created.pauseDownloads()
                samples.clear(); speed = 0.0; publish()
            } }
        }
    }

    private fun scheduleSweep() {
        val context = app ?: return
        val current = manager ?: return
        sweep?.cancel()
        sweep = scope.launch(Dispatchers.IO) {
            delay(SWEEP_DELAY_MS)
            sweepOrphanedAudio(context, current)
        }
    }

    /** Removed downloads can leave audio behind (the segments of earlier Spotify HLS downloads,
     * which the progressive downloader cannot enumerate). Audio is keyed by file, so every audio
     * key no live download refers to is released. */
    private fun sweepOrphanedAudio(context: Context, current: DownloadManager) {
        val store = cache(context)
        val index = AudioIndex.get(context)
        val live = hashSetOf<String>()
        current.downloadIndex.getDownloads().use { cursor -> while (cursor.moveToNext()) {
            val download = cursor.download
            if (download.state == Download.STATE_REMOVING) continue
            // A live download whose file is unknown could share any key: keep everything.
            val hex = index.record(download.request.id)?.file?.hex ?: run { mutableBytes.value = store.cacheSpace; return }
            live += AudioCache.key(hex)
        } }
        store.keys.filter { AudioCache.isAudioKey(it) && it !in live }.forEach(store::removeResource)
        mutableBytes.value = store.cacheSpace
    }

    private fun save() {
        val context = app ?: return
        val snapshot = synchronized(recordsLock) { records.values.toList() }
        collectionStore(context).writeText(encodeDownloadCollections(snapshot))
    }

    internal fun publish() {
        val current = manager ?: return
        val active = current.currentDownloads.associateBy { it.request.id }
        val found = linkedMapOf<String, DownloadedTrack>()
        val (snapshotRecords, wanted, failedSnapshot) = synchronized(recordsLock) {
            Triple(
                records.toMap(),
                records.values.flatMap { it.tracks }.associateBy { it.id },
                failed.toSet(),
            )
        }
        current.downloadIndex.getDownloads().use { cursor -> while (cursor.moveToNext()) {
            val download = active[cursor.download.request.id] ?: cursor.download
            val track = decodePins(download.request.data.decodeToString()).firstOrNull() ?: continue
            if (!migrateLegacy && track.id !in wanted) continue
            if (download.state == Download.STATE_REMOVING) continue
            val complete = download.state == Download.STATE_COMPLETED
            val expected = download.contentLength.takeIf { it > 0 } ?: app?.let { AudioIndex.get(it).record(track.id)?.file?.expectedBytes } ?: 0
            val percent = if (complete) 100f else maxOf(download.percentDownloaded.coerceAtLeast(0f),
                if (expected > 0) (download.bytesDownloaded * 100f / expected).coerceAtMost(99.9f) else 0f)
            found[track.id] = DownloadedTrack(track, complete,
                percent, download.bytesDownloaded, expected,
                download.state == Download.STATE_FAILED, paused = !NetworkMonitor.online.value)
        } }
        wanted.forEach { (id, track) -> if (id !in found) found[id] = DownloadedTrack(
            track, false, 0f, failed = id in failedSnapshot, queued = true, paused = !NetworkMonitor.online.value,
        ) }
        mutable.value = found
        val now = SystemClock.elapsedRealtime()
        val bytes = found.values.sumOf { it.bytes }
        if (samples.lastOrNull()?.second?.let { bytes < it } == true) samples.clear()
        samples.addLast(now to bytes)
        while (samples.size > 2 && samples.first().first < now - 15_000) samples.removeFirst()
        val first = samples.first()
        speed = if (now - first.first >= 1_000) (bytes - first.second) * 1000.0 / (now - first.first) else 0.0
        mutableCollections.value = snapshotRecords.mapValues { (_, value) ->
            collectionProgress(value, found, failedSnapshot, !NetworkMonitor.online.value, speed)
        }
    }

    fun start(context: Context) {
        manager(context); publish()
        if (context !is LyraDownloadService && hasWork()) ContextCompat.startForegroundService(context, Intent(context, LyraDownloadService::class.java))
    }

    /** Warms download state off the Main thread during UI startup, starting the service only if queued work exists. */
    fun startAsync(context: Context, scope: CoroutineScope) {
        val appContext = context.applicationContext ?: context
        scope.launch(Dispatchers.IO) {
            manager(appContext)
            publish()
            if (hasWork()) {
                withContext(Dispatchers.Main.immediate) {
                    ContextCompat.startForegroundService(appContext, Intent(appContext, LyraDownloadService::class.java))
                }
            }
        }
    }

    fun enqueue(context: Context, item: Music, tracks: List<Music>, onFailure: () -> Unit = {}) {
        manager(context)
        val spotify = tracks.filterNot(Music::isLocalTrack)
        if (spotify.isEmpty()) return
        synchronized(recordsLock) {
            records[item.id] = DownloadCollection(item, spotify)
            spotify.forEach { track ->
                failed.remove(track.id); failures[track.id] = onFailure
                if (mutable.value[track.id]?.failed == true) manager?.removeDownload(track.id)
            }
        }
        save(); publish()
        ContextCompat.startForegroundService(context.applicationContext, Intent(context, LyraDownloadService::class.java))
    }

    /** Streams tracks into a user-selected SAF folder without keeping a second private copy. */
    suspend fun exportToFolder(context: Context, tracks: List<Music>, treeUri: Uri): Int =
        AudioExportTransfer.exportToFolder(context, tracks, treeUri)

    /** Compatibility for callers requesting an individual track. */
    fun add(context: Context, track: Music, onFailure: () -> Unit) = enqueue(context, track, listOf(track), onFailure)

    internal suspend fun prepareNext(): Boolean = coroutineScope {
        if (!NetworkMonitor.online.value) return@coroutineScope false
        val current = manager ?: return@coroutineScope false
        if (!current.isInitialized) return@coroutineScope false
        val track = synchronized(recordsLock) {
            records.values.flatMap { it.tracks }.firstOrNull { mutable.value[it.id]?.queued == true && it.id !in failed }
        } ?: return@coroutineScope false
        val operation = async(start = CoroutineStart.LAZY) { prepareTrack(track, current) }
        preparation = track.id to operation
        try { operation.start(); operation.await() }
        catch (cancelled: CancellationException) { currentCoroutineContext().ensureActive() }
        finally { if (preparation?.second === operation) preparation = null }
        publish()
        true
    }

    private suspend fun prepareTrack(track: Music, current: DownloadManager) {
        val context = checkNotNull(app)
        try {
            withContext(Dispatchers.IO) { AudioIndex.get(context).describe(track, played = false) }
            // YouTube Music tracks and Spotify tracks are both kept as their YouTube Music file.
            val uri = checkNotNull(YouTubeUris.of(track))
            val request = DownloadRequest.Builder(track.id, uri).setCustomCacheKey(YouTubeUris.cacheKey(track.id))
                .setData(encodePins(listOf(track)).toByteArray()).build()
            // A user can cancel a collection while it is being prepared.
            val stillWanted = synchronized(recordsLock) {
                records.values.any { record -> record.tracks.any { it.id == track.id } }
            }
            if (stillWanted) {
                current.addDownload(request)
                // Wait for the persistent index before selecting the next missing track.
                withTimeout(5_000) { while (current.downloadIndex.getDownload(track.id) == null) delay(50) }
            }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) {
            markTrackFailed(track.id)
        }
    }

    internal fun hasWork(): Boolean = synchronized(recordsLock) {
        records.values.any { collection ->
            collection.tracks.any { track ->
                val state = mutable.value[track.id]
                track.id !in failed && state?.failed != true && state?.isComplete != true
            }
        }
    } || manager?.currentDownloads?.any { it.state == Download.STATE_REMOVING } == true

    fun remove(context: Context, itemId: String) {
        manager(context)
        // Removing a group or an explicit single preserves files referenced by other requests.
        val removed = synchronized(recordsLock) { records.remove(itemId) } ?: return
        removeUnreferenced(removed.tracks.map { it.id })
    }

    fun cancel(context: Context, itemId: String) {
        manager(context)
        val completed = mutable.value.filterValues { it.isComplete }.keys
        val removed = synchronized(recordsLock) {
            val target = records[itemId] ?: return
            records = cancelDownloadCollection(records, itemId, completed).toMap(linkedMapOf())
            target
        }
        removeUnreferenced(removed.tracks.map { it.id })
    }

    private fun removeUnreferenced(candidates: List<String>) {
        save()
        val kept = synchronized(recordsLock) { records.values.flatMap { it.tracks }.mapTo(hashSetOf()) { it.id } }
        preparation?.takeIf { it.first !in kept }?.second?.cancel()
        candidates.filterNot { it in kept }.forEach {
            manager?.removeDownload(it)
            synchronized(recordsLock) { failed.remove(it); failures.remove(it) }
        }
        publish()
    }
    fun removeAll(context: Context) {
        manager(context)
        synchronized(recordsLock) { records.clear(); failed.clear(); failures.clear() }
        preparation?.second?.cancel()
        save()
        manager?.removeAllDownloads()
        publish()
    }
    internal fun onDownloadStateTransition(downloadId: String, state: Int) {
        when (state) {
            Download.STATE_COMPLETED -> synchronized(recordsLock) {
                failed.remove(downloadId)
                failures.remove(downloadId)
            }
            Download.STATE_FAILED -> markTrackFailed(downloadId)
        }
    }

    internal fun markTrackFailed(trackId: String) {
        if (!NetworkMonitor.online.value) return
        synchronized(recordsLock) {
            failed.add(trackId)
            failures.remove(trackId)
        }?.invoke()
    }

    internal fun registerFailureCallbackForTest(trackId: String, onFailure: () -> Unit) {
        synchronized(recordsLock) {
            failed.remove(trackId)
            failures[trackId] = onFailure
        }
    }

    internal fun hasFailureCallbackForTest(trackId: String): Boolean =
        synchronized(recordsLock) { trackId in failures }

    internal fun isTrackMarkedFailedForTest(trackId: String): Boolean =
        synchronized(recordsLock) { trackId in failed }

    internal fun clearFailureStateForTest() {
        synchronized(recordsLock) {
            failed.clear()
            failures.clear()
        }
    }

    fun sizeBytes(context: Context): Long = cache(context).cacheSpace
    private const val SWEEP_DELAY_MS = 500L
}

/** Owns even the preparation phase, so leaving the activity never abandons a batch. */
@UnstableApi
class LyraDownloadService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var worker: Job? = null
    private val notificationItems = linkedSetOf<String>()
    override fun onBind(intent: Intent?): IBinder? = null
    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.downloads_channel), NotificationManager.IMPORTANCE_LOW))
        DownloadCenter.start(this)
    }
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(NOTIFICATION, notification())
        if (worker?.isActive != true) worker = scope.launch {
            val updates = launch { while (isActive) {
                DownloadCenter.publish()
                getSystemService(NotificationManager::class.java).notify(NOTIFICATION, notification())
                delay(1_000)
            } }
            try {
                do {
                    if (!DownloadCenter.prepareNext()) delay(500)
                } while (DownloadCenter.hasWork())
            } finally {
                updates.cancel()
                withContext(NonCancellable + Dispatchers.IO) { AudioIndex.get(this@LyraDownloadService).flush() }
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
        return START_STICKY
    }
    private fun notification(): Notification {
        val all = DownloadCenter.collections.value
        notificationItems.addAll(all.filterValues { !it.isComplete }.keys)
        val progress = all.filterKeys { it in notificationItems }.values.toList()
        val done = progress.sumOf { it.completed }
        val total = progress.sumOf { it.total }
        val percent = if (total == 0) 100 else progress.sumOf { it.percent * it.total } / total
        val eta = progress.mapNotNull { it.remainingSeconds }.maxOrNull()
        val text = when {
            progress.any { it.paused } -> getString(R.string.download_waiting_network)
            progress.any { it.failed } -> getString(R.string.download_retry_needed)
            else -> downloadProgressText(this, percent, done, total, eta)
        }
        val title = progress.singleOrNull()?.collection?.item?.title ?: getString(R.string.library_tab_downloads)
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return NotificationCompat.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_stat_lyra)
            .setContentTitle(title).setContentText(text).setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true).setSilent(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setProgress(100, percent, total == 0).setCategory(NotificationCompat.CATEGORY_PROGRESS).build()
    }
    override fun onTimeout(startId: Int, fgsType: Int) { DownloadCenter.manager(this).pauseDownloads(); stopSelf() }
    override fun onDestroy() { scope.cancel(); super.onDestroy() }
    private companion object { val CHANNEL = app.lyra.music.data.LyraStorageIds.downloadNotificationChannel; const val NOTIFICATION = 7301 }
}

fun downloadProgressText(context: Context, percent: Int, completed: Int, total: Int, seconds: Long?): String {
    val eta = seconds?.let { if (it < 60) context.getString(R.string.download_eta_seconds, it)
        else context.getString(R.string.download_eta_minutes, (it + 59) / 60) }
        ?: context.getString(R.string.download_eta_calculating)
    return context.getString(R.string.collection_download_progress, percent, completed, total, eta)
}
