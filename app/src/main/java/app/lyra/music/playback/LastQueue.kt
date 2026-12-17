package app.lyra.music.playback

import android.content.Context
import app.lyra.music.data.Music
import app.lyra.music.data.MusicKind
import app.lyra.music.data.isLocalTrack
import app.lyra.music.data.storage.AtomicFileStore
import app.lyra.music.data.storage.LocalTrackIntegrity
import app.lyra.music.data.storage.decodeJsonArrayElements
import app.lyra.music.data.storage.optNonNullString
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.Future

/**
 * The queue and position LYRA was left at, so the next launch can pick up the same track at the
 * same second. Writes run asynchronously on a dedicated single-threaded IO executor backed by
 * crash-safe atomic `.tmp` + `.bak` storage so the main thread never blocks on disk XML writes.
 */
internal object LastQueue {
    private const val QUEUE_PREFS = "last_queue"
    private const val PROGRESS_PREFS = "last_queue_progress"
    private const val DIR_NAME = "playback"
    private const val QUEUE_FILE_NAME = "last-queue.json"
    private const val PROGRESS_FILE_NAME = "last-queue-progress.json"

    /** Played tracks kept behind the current one, so Previous still works after a restart. */
    private const val KEEP_BEHIND = 25
    private const val KEEP_AHEAD = 100

    /** One saved track; [queued] marks the ones the user added with Add to queue or Play next. */
    data class Entry(val track: Music, val queued: Boolean)

    data class Snapshot(val entries: List<Entry>, val index: Int, val positionMs: Long)

    private data class StoredQueue(val entries: List<Entry>, val index: Int, val currentId: String?)
    private data class StoredProgress(val trackId: String, val positionMs: Long)

    private val lock = Any()
    private val writer = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "lyra-queue-writer").apply { isDaemon = true }
    }
    private val inMemoryQueues = ConcurrentHashMap<String, StoredQueue>()
    private val inMemoryProgress = ConcurrentHashMap<String, StoredProgress>()
    @Volatile private var lastFuture: Future<*>? = null

    fun saveQueue(context: Context, entries: List<Entry>, current: Int) {
        if (current !in entries.indices) return
        val app = context.applicationContext ?: context
        val from = (current - KEEP_BEHIND).coerceAtLeast(0)
        val to = (current + KEEP_AHEAD + 1).coerceAtMost(entries.size)
        val window = entries.subList(from, to).toList()
        val windowIndex = current - from
        val currentId = entries[current].track.id
        val state = StoredQueue(window, windowIndex, currentId)
        val rootKey = rootKey(app)
        inMemoryQueues[rootKey] = state
        enqueueWrite {
            queueStore(app).writeText(encodeQueue(state))
        }
    }

    fun saveProgress(context: Context, trackId: String, positionMs: Long) {
        if (trackId.isBlank()) return
        val app = context.applicationContext ?: context
        val progress = StoredProgress(trackId, positionMs.coerceAtLeast(0L))
        val rootKey = rootKey(app)
        inMemoryProgress[rootKey] = progress
        enqueueWrite {
            progressStore(app).writeText(encodeProgress(progress))
        }
    }

    fun load(context: Context): Snapshot? {
        val app = context.applicationContext ?: context
        val rootKey = rootKey(app)
        val storedQueue = inMemoryQueues[rootKey] ?: queueStore(app).readValidated(
            parser = ::decodeQueue,
            legacyProvider = { readLegacyQueue(app) },
            encoder = ::encodeQueue,
        ).value?.also { inMemoryQueues[rootKey] = it } ?: return null

        if (storedQueue.entries.isEmpty()) return null
        val resolvedIndex = resolveIndex(storedQueue)
        val storedProgress = inMemoryProgress[rootKey] ?: progressStore(app).readValidated(
            parser = ::decodeProgress,
            legacyProvider = { readLegacyProgress(app) },
            encoder = ::encodeProgress,
        ).value?.also { inMemoryProgress[rootKey] = it }

        // The position belongs to the track it was taken on; a newer track starts from the top.
        val position = if (storedProgress != null && storedProgress.trackId == storedQueue.entries[resolvedIndex].track.id) {
            storedProgress.positionMs.coerceAtLeast(0L)
        } else 0L

        return Snapshot(storedQueue.entries, resolvedIndex, position)
    }

    /**
     * Reconciles a restored [snapshot] against live local audio files on the device.
     * Drops local entries whose underlying file no longer exists once [deviceScanReady] is true,
     * preserving the currently playing track index whenever possible.
     */
    fun sanitizeRestoredQueue(
        snapshot: Snapshot,
        indexedLocalFiles: List<Music>,
        deviceScanReady: Boolean,
    ): Snapshot? {
        if (snapshot.entries.isEmpty()) return null
        val reconciledTracks = LocalTrackIntegrity.reconcileLocalTracks(
            tracks = snapshot.entries.map { it.track },
            files = indexedLocalFiles,
            deviceScanReady = deviceScanReady,
        )
        val mergedEntries = snapshot.entries.mapIndexed { idx, entry -> entry.copy(track = reconciledTracks[idx]) }
        if (!deviceScanReady) {
            return snapshot.copy(entries = mergedEntries)
        }

        val currentBefore = mergedEntries.getOrNull(snapshot.index)
        val kept = ArrayList<Entry>(mergedEntries.size)
        var newIndex = -1
        mergedEntries.forEachIndexed { idx, entry ->
            val playable = !entry.track.isLocalTrack || !entry.track.mediaUri.isNullOrBlank()
            if (playable) {
                if (idx == snapshot.index) newIndex = kept.size
                kept.add(entry)
            }
        }
        if (kept.isEmpty()) return null
        val resolvedIndex = if (newIndex >= 0) newIndex else snapshot.index.coerceIn(kept.indices)
        val resolvedPos = if (currentBefore != null && kept[resolvedIndex].track.id == currentBefore.track.id) {
            snapshot.positionMs.coerceAtLeast(0L)
        } else 0L
        return Snapshot(kept, resolvedIndex, resolvedPos)
    }

    fun clear(context: Context) {
        val app = context.applicationContext ?: context
        val key = rootKey(app)
        inMemoryQueues.remove(key)
        inMemoryProgress.remove(key)
        enqueueWrite {
            queueStore(app).deleteAll()
            progressStore(app).deleteAll()
        }
        runCatching { app.getSharedPreferences(QUEUE_PREFS, Context.MODE_PRIVATE).edit().clear().apply() }
        runCatching { app.getSharedPreferences(PROGRESS_PREFS, Context.MODE_PRIVATE).edit().clear().apply() }
    }

    internal fun awaitPendingWritesForTest() {
        lastFuture?.get()
    }

    internal fun resetMemoryCacheForTest() {
        awaitPendingWritesForTest()
        inMemoryQueues.clear()
        inMemoryProgress.clear()
    }

    private fun enqueueWrite(block: () -> Unit) {
        synchronized(lock) {
            lastFuture = writer.submit {
                runCatching { block() }
            }
        }
    }

    private fun rootKey(context: Context): String = (context.noBackupFilesDir ?: context.filesDir).absolutePath

    private fun queueStore(context: Context): AtomicFileStore =
        AtomicFileStore(File(File(context.noBackupFilesDir ?: context.filesDir, DIR_NAME), QUEUE_FILE_NAME))

    private fun progressStore(context: Context): AtomicFileStore =
        AtomicFileStore(File(File(context.noBackupFilesDir ?: context.filesDir, DIR_NAME), PROGRESS_FILE_NAME))

    private fun resolveIndex(stored: StoredQueue): Int {
        val targetId = stored.currentId
        if (!targetId.isNullOrBlank()) {
            val saved = stored.index
            if (saved in stored.entries.indices && stored.entries[saved].track.id == targetId) return saved
            val matched = stored.entries.indices.minByOrNull { idx ->
                if (stored.entries[idx].track.id == targetId) kotlin.math.abs(idx - saved) else Int.MAX_VALUE
            }
            if (matched != null && stored.entries[matched].track.id == targetId) return matched
        }
        return stored.index.coerceIn(stored.entries.indices)
    }

    private fun readLegacyQueue(context: Context): StoredQueue? {
        val queue = runCatching { context.getSharedPreferences(QUEUE_PREFS, Context.MODE_PRIVATE) }.getOrNull() ?: return null
        val raw = queue.getString("tracks", null) ?: return null
        val decoded = decodeJsonArrayElements(raw) { it.toEntry() }
        if (decoded.items.isEmpty()) return null
        return StoredQueue(
            entries = decoded.items,
            index = queue.getInt("index", 0),
            currentId = queue.getString("current", null),
        )
    }

    private fun readLegacyProgress(context: Context): StoredProgress? {
        val progress = runCatching { context.getSharedPreferences(PROGRESS_PREFS, Context.MODE_PRIVATE) }.getOrNull() ?: return null
        val track = progress.getString("track", null)?.takeIf(String::isNotBlank) ?: return null
        return StoredProgress(track, progress.getLong("position", 0L).coerceAtLeast(0L))
    }

    private fun encodeQueue(stored: StoredQueue): String = JSONObject()
        .put("schema", 1)
        .put("index", stored.index)
        .put("current", stored.currentId ?: JSONObject.NULL)
        .put("tracks", JSONArray().apply { stored.entries.forEach { put(it.toJson()) } })
        .toString()

    private fun decodeQueue(raw: String): StoredQueue? = try {
        val obj = JSONObject(raw)
        val array = obj.optJSONArray("tracks") ?: return null
        val decoded = decodeJsonArrayElements(array) { it.toEntry() }
        if (decoded.items.isEmpty()) null else StoredQueue(
            entries = decoded.items,
            index = obj.optInt("index", 0),
            currentId = obj.optNonNullString("current"),
        )
    } catch (_: JSONException) {
        null
    }

    private fun encodeProgress(progress: StoredProgress): String = JSONObject()
        .put("schema", 1)
        .put("track", progress.trackId)
        .put("position", progress.positionMs)
        .toString()

    private fun decodeProgress(raw: String): StoredProgress? = try {
        val obj = JSONObject(raw)
        val track = obj.optNonNullString("track") ?: return null
        StoredProgress(track, obj.optLong("position", 0L).coerceAtLeast(0L))
    } catch (_: JSONException) {
        null
    }

    private fun Entry.toJson() = JSONObject().apply {
        put("id", track.id)
        put("title", track.title)
        put("subtitle", track.subtitle)
        track.imageUrl?.let { put("image", it) }
        put("duration", track.durationMs)
        put("artwork", track.artwork)
        put("album", track.album)
        track.mediaUri?.let { put("mediaUri", it) }
        put("quality", track.quality)
        if (queued) put("queued", true)
    }

    private fun JSONObject.toEntry(): Entry? {
        val id = optNonNullString("id") ?: return null
        return Entry(
            Music(
                id = id,
                title = optString("title"),
                subtitle = optString("subtitle"),
                kind = MusicKind.Track,
                imageUrl = optNonNullString("image"),
                durationMs = optInt("duration", 0).coerceAtLeast(0),
                artwork = optInt("artwork", 0),
                album = optString("album"),
                mediaUri = optNonNullString("mediaUri"),
                quality = optString("quality"),
            ),
            queued = optBoolean("queued"),
        )
    }
}
