package app.lyra.music.data

import android.content.Context
import app.lyra.music.data.diagnostics.DiagnosticLog
import app.lyra.music.data.storage.AtomicFileStore
import app.lyra.music.data.storage.decodeJsonArrayElements
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import app.lyra.music.data.spotify.SpotifyAccount
import app.lyra.music.data.spotify.SpotifySession
import app.lyra.music.data.spotify.authenticatedSpotifyRequest
import app.lyra.music.data.spotify.spotifyUrl

/** One play: a track and when it started. [fromSpotify] marks plays reported by Spotify for its other apps and devices. */
data class HistoryEntry(val track: Music, val playedAt: Long, val fromSpotify: Boolean = false)

/**
 * What was played in LYRA, whatever the source, most recent first. Stored on the device only,
 * one JSON line per play: recording a play appends one line instead of rewriting the history, and
 * the file is read on the first use, off the main thread.
 */
class ListeningHistoryStore internal constructor(
    private val directory: File,
    private val appendWriter: ((File, String) -> Boolean)? = null,
) {
    constructor(context: Context) : this((context.applicationContext ?: context).filesDir)

    private val file = File(directory, "listening-history.jsonl")
    private val fileStore = AtomicFileStore(file)
    private val legacy = File(directory, "listening-history.json")
    private val mutable = MutableStateFlow<List<HistoryEntry>>(emptyList())
    val entries: StateFlow<List<HistoryEntry>> = mutable.asStateFlow()
    private var loaded = false
    private var lines = 0
    @Volatile var onChanged: (() -> Unit)? = null

    /** Reads the file once. Call it off the main thread; every other method calls it first. */
    @Synchronized fun load() {
        if (loaded) return
        loaded = true
        migrateLegacy()
        val rawPrimary = readJsonLines(file)
        val decodedPrimary = rawPrimary.mapNotNull(::decodeEntry)
        val primaryHadCorruption = decodedPrimary.size < rawPrimary.size

        val recoveredEntries: List<HistoryEntry>
        val recoveredFromBackup: Boolean
        if (decodedPrimary.isEmpty() && fileStore.backupFile.exists()) {
            val rawBak = readJsonLines(fileStore.backupFile)
            recoveredEntries = rawBak.mapNotNull(::decodeEntry)
            recoveredFromBackup = recoveredEntries.isNotEmpty()
        } else {
            recoveredEntries = decodedPrimary
            recoveredFromBackup = false
        }

        lines = recoveredEntries.size
        val latestFirst = recoveredEntries.asReversed().take(LIMIT)
        val deduped = collapseRepeats(latestFirst)
        mutable.value = (mutable.value + deduped).take(LIMIT)
        if (recoveredFromBackup || primaryHadCorruption) {
            runCatching {
                DiagnosticLog.record(
                    "history",
                    "recovered listening history backup=$recoveredFromBackup partial=$primaryHadCorruption kept=${deduped.size}",
                    DiagnosticLog.Level.WARNING,
                )
            }
            compact()
        } else if (lines > LIMIT + COMPACT_SLACK || deduped.size < latestFirst.size) {
            compact()
        }
    }

    @Synchronized fun record(track: Music, at: Long = System.currentTimeMillis()) {
        recordChecked(track, at)
    }

    /** Records [track] if not a repeat of the current play and returns whether persistence succeeded. */
    @Synchronized internal fun recordChecked(track: Music, at: Long = System.currentTimeMillis()): Boolean {
        load()
        // The same listening seen again (queue rebuilt, shuffle, app restarted while playing) is not a new play.
        mutable.value.firstOrNull()?.let { newest -> if (isSameListening(newest, track.id, at)) return true }
        val entry = HistoryEntry(track.copy(mediaUri = if (track.source == MusicSource.Local) track.mediaUri else null), at)
        val previous = mutable.value
        val next = (listOf(entry) + previous).take(LIMIT)
        val serializedLine = encodeEntry(entry) + "\n"

        val appended = writeAppendLine(serializedLine)
        if (appended) {
            mutable.value = next
            lines++
            if (lines > LIMIT + COMPACT_SLACK) compact()
            onChanged?.invoke()
            return true
        }

        // Direct append failed; attempt atomic rewrite before giving up so memory matches disk.
        val snapshot = next.asReversed().joinToString("") { encodeEntry(it) + "\n" }
        if (fileStore.writeText(snapshot)) {
            mutable.value = next
            lines = next.size
            onChanged?.invoke()
            return true
        }

        runCatching {
            DiagnosticLog.record("history", "failed to persist listening history entry", DiagnosticLog.Level.WARNING)
        }
        return false
    }

    private fun writeAppendLine(serializedLine: String): Boolean {
        appendWriter?.let { custom ->
            return runCatching { custom(file, serializedLine) }.getOrDefault(false)
        }
        return runCatching {
            file.parentFile?.mkdirs()
            FileOutputStream(file, true).use { stream ->
                stream.write(serializedLine.toByteArray(Charsets.UTF_8))
                stream.flush()
                stream.fd.sync()
            }
            true
        }.getOrDefault(false)
    }

    /** Replaces entire listening history safely (for backup restoration or rollback). */
    @Synchronized fun replaceAll(items: List<HistoryEntry>) {
        load()
        val normalized = collapseRepeats(
            items.distinctBy { it.track.id to it.playedAt }
                .sortedByDescending(HistoryEntry::playedAt)
        ).take(LIMIT)
        if (normalized == mutable.value && file.exists()) return
        mutable.value = normalized
        lines = normalized.size
        compact()
    }

    /** Merges incoming history entries without creating duplicate entries or losing recent plays. */
    @Synchronized fun merge(items: List<HistoryEntry>): List<HistoryEntry> {
        load()
        val combined = collapseRepeats(
            (mutable.value + items)
                .distinctBy { it.track.id to it.playedAt }
                .sortedByDescending(HistoryEntry::playedAt)
        ).take(LIMIT)
        if (combined != mutable.value) {
            mutable.value = combined
            lines = combined.size
            compact()
        }
        return combined
    }

    /** Serializes current history in chronological JSON-lines order (oldest first). */
    @Synchronized fun exportJsonLines(): String {
        load()
        return mutable.value.asReversed().joinToString("") { encodeEntry(it) + "\n" }
    }

    /**
     * Decodes valid JSON lines from an external backup and merges them without duplicates.
     * Returns the number of newly added entries.
     */
    @Synchronized fun mergeJsonLines(rawLines: List<String>): Int {
        load()
        val decoded = rawLines.mapNotNull(::decodeEntry)
        if (decoded.isEmpty()) return 0
        val beforeKeys = mutable.value.mapTo(HashSet()) { it.track.id to it.playedAt }
        val after = merge(decoded)
        return after.count { (it.track.id to it.playedAt) !in beforeKeys }
    }

    @Synchronized fun clear() {
        loaded = true; lines = 0
        mutable.value = emptyList()
        fileStore.deleteAll()
        legacy.delete()
    }

    /** Keeps the newest [LIMIT] lines using crash-safe atomic replace with `.bak`. */
    private fun compact() {
        val kept = mutable.value.asReversed()
        val serialized = kept.joinToString("") { encodeEntry(it) + "\n" }
        if (fileStore.writeText(serialized)) {
            lines = kept.size
        }
    }

    /** v1.2.0 and v1.2.1 stored one JSON array; migrates without deleting valid data on failure. */
    private fun migrateLegacy() {
        if (!legacy.exists()) return
        val raw = runCatching { legacy.readText() }.getOrNull() ?: return
        val decoded = decodeJsonArrayElements(raw) { obj -> decodeEntry(obj.toString()) }
        if (decoded.malformedJson && decoded.items.isEmpty()) {
            // Quarantine broken legacy artifact instead of deleting unrecoverably.
            val quarantine = File(directory, "listening-history.json.corrupt")
            runCatching { legacy.renameTo(quarantine) }
            return
        }
        if (!file.exists()) {
            val serialized = decoded.items.asReversed().joinToString("") { encodeEntry(it) + "\n" }
            if (!fileStore.writeText(serialized)) {
                // Keep legacy file intact if target write failed.
                return
            }
        }
        if (!decoded.hasPartialOrFullCorruption) {
            legacy.delete()
        } else {
            val quarantine = File(directory, "listening-history.json.partial")
            runCatching { legacy.renameTo(quarantine) }
        }
    }

    private fun readJsonLines(target: File): List<String> =
        runCatching { target.takeIf(File::exists)?.readLines().orEmpty() }
            .getOrDefault(emptyList())
            .filter(String::isNotBlank)

    private fun encodeEntry(entry: HistoryEntry): String =
        JSONArray(encodePins(listOf(entry.track))).getJSONObject(0).put("playedAt", entry.playedAt).toString()

    private fun decodeEntry(line: String): HistoryEntry? = runCatching {
        val json = JSONObject(line)
        val playedAt = json.optLong("playedAt", 0L).takeIf { it > 0L } ?: 0L
        decodePins("[$line]").firstOrNull()?.let { HistoryEntry(it, playedAt) }
    }.getOrNull()

    private companion object {
        const val LIMIT = 2000
        const val COMPACT_SLACK = 500
    }
}

/** A context Spotify remembers as played, with the last track played in it. */
internal data class SpotifyRecentPlay(val context: String, val track: String, val playedAt: Long)

/** `recently-played/v3`: the albums, playlists and artists played lately on the account, from every device. */
internal suspend fun spotifyRecentPlays(session: SpotifySession, limit: Int = 50): List<SpotifyRecentPlay> {
    val url = spotifyUrl("recently-played/v3/user/${session.username()}/recently-played").newBuilder()
        .addQueryParameter("format", "json").addQueryParameter("offset", "0").addQueryParameter("limit", limit.toString())
        .addQueryParameter("filter", "default,collection-new-episodes").build()
    return decodeRecentPlays(authenticatedSpotifyRequest(SpotifyAccount.transport, session, url, "Listening history", contentType = "application/json").decodeToString())
}

internal fun decodeRecentPlays(json: String): List<SpotifyRecentPlay> {
    val contexts = JSONObject(json).optJSONArray("playContexts") ?: return emptyList()
    return (0 until contexts.length()).mapNotNull { index ->
        val entry = contexts.optJSONObject(index) ?: return@mapNotNull null
        val track = entry.optString("lastPlayedTrackUri").takeIf { it.startsWith("spotify:track:") } ?: return@mapNotNull null
        SpotifyRecentPlay(entry.optString("uri"), track, entry.optLong("lastPlayedTime"))
    }
}

/**
 * LYRA's own plays and Spotify's, newest first. Spotify's entry for a track also played in
 * LYRA within [window] ms is dropped, so one listening never appears twice.
 */
internal fun mergeHistory(local: List<HistoryEntry>, spotify: List<HistoryEntry>, window: Long = 15 * 60_000L): List<HistoryEntry> {
    val kept = spotify.filter { remote -> local.none { it.track.id == remote.track.id && kotlin.math.abs(it.playedAt - remote.playedAt) < window } }
    return collapseRepeats((local + kept).sortedByDescending(HistoryEntry::playedAt))
}

/**
 * Whether a play of [trackId] starting at [at] is the [newest] entry seen again: same track, started
 * before the newest one could have finished. A track played again after it ended is a new play.
 */
internal fun isSameListening(newest: HistoryEntry, trackId: String, at: Long): Boolean {
    if (newest.track.id != trackId) return false
    val length = newest.track.durationMs.takeIf { it > 0 }?.toLong() ?: DEFAULT_TRACK_MS
    return at - newest.playedAt in 0 until maxOf(length * 9 / 10, MIN_REPLAY_MS)
}

/** Entries, newest first, without the repeats of one listening that earlier versions stored twice. */
internal fun collapseRepeats(entries: List<HistoryEntry>): List<HistoryEntry> {
    val kept = ArrayList<HistoryEntry>(entries.size)
    // Walk oldest first, so the first time a listening was seen is the one kept.
    for (entry in entries.asReversed()) {
        val previous = kept.lastOrNull()
        if (previous != null && isSameListening(previous, entry.track.id, entry.playedAt)) continue
        kept += entry
    }
    return kept.asReversed()
}

private const val DEFAULT_TRACK_MS = 3 * 60_000L
private const val MIN_REPLAY_MS = 30_000L
