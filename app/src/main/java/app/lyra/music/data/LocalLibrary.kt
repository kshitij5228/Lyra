package app.lyra.music.data

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import app.lyra.music.data.storage.AtomicFileStore
import app.lyra.music.data.storage.DecodedArray
import app.lyra.music.data.storage.LocalTrackIntegrity
import app.lyra.music.data.storage.decodeJsonArrayElements
import app.lyra.music.data.storage.optNonNullString
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.util.UUID
import app.lyra.music.data.spotify.playlistMosaic

const val LOCAL_TRACK_PREFIX = "local:track:"
const val LOCAL_PLAYLIST_PREFIX = "local:playlist:"
/** A local file a Spotify playlist refers to: `spotify:local:artist:album:title:seconds`. */
const val SPOTIFY_LOCAL_PREFIX = "spotify:local:"

/** A file on this device, or a Spotify playlist's reference to one. */
val Music.isLocalTrack: Boolean get() = isLocalTrackId(id)
fun isLocalTrackId(id: String): Boolean = id.startsWith(LOCAL_TRACK_PREFIX) || id.startsWith(SPOTIFY_LOCAL_PREFIX)
/** A multi-service playlist: stored on this device, it holds tracks of every source. */
val Music.isLocalPlaylist: Boolean get() = id.startsWith(LOCAL_PLAYLIST_PREFIX)

/** "FLAC · 44.1 kHz · 1012 kbps", leaving out whatever is unknown. */
fun audioQualityLabel(mimeType: String?, sampleRateHz: Int?, bitrateBps: Int?): String = listOfNotNull(
    mimeType?.substringAfter('/')?.substringBefore(';')?.takeIf { it.isNotBlank() }?.let(::audioFormatName),
    sampleRateHz?.takeIf { it > 0 }?.let { String.format(java.util.Locale.ROOT, "%.1f kHz", it / 1000.0) },
    bitrateBps?.takeIf { it > 0 }?.let { "${it / 1000} kbps" },
).joinToString(" · ")

internal fun audioFormatName(subtype: String): String = when (subtype.lowercase()) {
    "mpeg", "mp3" -> "MP3"
    "mp4a-latm", "aac", "mp4" -> "AAC"
    "x-flac", "flac" -> "FLAC"
    "ogg", "vorbis" -> "OGG"
    "opus" -> "OPUS"
    "x-wav", "wav", "raw" -> "WAV"
    else -> subtype.uppercase()
}

/**
 * The device file a reference points to (a Spotify playlist's local file, or a CSV line): same
 * title, and the same artist or duration.
 */
internal fun matchLocalFile(reference: Music, files: List<Music>): Music? = LocalFileIndex(files).match(reference)

/** The device's files by normalized title, built once per file list: matching a playlist then costs one lookup per entry. */
internal class LocalFileIndex(val files: List<Music>) {
    private class Entry(val file: Music, val artist: String)
    private val normalize = app.lyra.music.data.youtube.TrackMatcher::normalize
    private val byTitle: Map<String, List<Entry>> = files.groupBy({ normalize(it.title) }) { Entry(it, normalize(it.subtitle)) }

    fun match(reference: Music): Music? {
        val title = normalize(reference.title)
        if (title.isEmpty()) return null
        val artist = normalize(reference.subtitle)
        fun sameArtist(entry: Entry) = entry.artist.isNotEmpty() && (entry.artist == artist || entry.artist.contains(artist) || artist.contains(entry.artist))
        fun closeDuration(file: Music) = reference.durationMs > 0 && file.durationMs > 0 && kotlin.math.abs(reference.durationMs - file.durationMs) <= 3_000
        return byTitle[title].orEmpty().maxByOrNull { entry ->
            (if (artist.isNotEmpty() && sameArtist(entry)) 2 else 0) + (if (closeDuration(entry.file)) 1 else 0) + (if (artist.isEmpty()) 1 else 0)
        }?.takeIf { entry -> artist.isEmpty() || sameArtist(entry) || closeDuration(entry.file) }?.file
    }
}

/** A reference with the device file it points to, so it plays; unchanged when there is none. */
internal fun withLocalFile(reference: Music, files: List<Music>): Music = withLocalFile(reference, LocalFileIndex(files))

internal fun withLocalFile(reference: Music, index: LocalFileIndex): Music {
    if (!reference.id.startsWith(SPOTIFY_LOCAL_PREFIX) || reference.mediaUri != null) return reference
    val file = index.match(reference) ?: return reference
    return reference.copy(mediaUri = file.mediaUri, imageUrl = reference.imageUrl ?: file.imageUrl,
        durationMs = file.durationMs.takeIf { it > 0 } ?: reference.durationMs, quality = file.quality)
}

/** Reads the device's music from MediaStore. Nothing is copied. */
class LocalLibrary(context: Context) {
    private val app = context.applicationContext

    fun hasPermission(): Boolean = ContextCompat.checkSelfPermission(app, PERMISSION) == PackageManager.PERMISSION_GRANTED

    suspend fun load(): List<Music> = withContext(Dispatchers.IO) {
        if (!hasPermission()) return@withContext emptyList()
        val collection = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        val columns = buildList {
            add(MediaStore.Audio.Media._ID); add(MediaStore.Audio.Media.TITLE); add(MediaStore.Audio.Media.ARTIST)
            add(MediaStore.Audio.Media.ALBUM); add(MediaStore.Audio.Media.ALBUM_ID); add(MediaStore.Audio.Media.DURATION)
            add(MediaStore.Audio.Media.MIME_TYPE)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) add(MediaStore.Audio.Media.BITRATE)
        }.toTypedArray()
        val out = ArrayList<Music>()
        app.contentResolver.query(
            collection, columns, "${MediaStore.Audio.Media.IS_MUSIC} != 0", null,
            "${MediaStore.Audio.Media.TITLE} COLLATE NOCASE ASC",
        )?.use { cursor ->
            val bitrate = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) cursor.getColumnIndex(MediaStore.Audio.Media.BITRATE) else -1
            while (cursor.moveToNext()) {
                val id = cursor.getLong(0)
                out += Music(
                    id = "$LOCAL_TRACK_PREFIX$id",
                    title = cursor.getString(1).orEmpty().ifBlank { "#$id" },
                    subtitle = cursor.getString(2).orEmpty().takeUnless { it == MediaStore.UNKNOWN_STRING }.orEmpty(),
                    kind = MusicKind.Track,
                    imageUrl = ContentUris.withAppendedId(ALBUM_ART, cursor.getLong(4)).toString(),
                    durationMs = cursor.getInt(5),
                    album = cursor.getString(3).orEmpty(),
                    mediaUri = ContentUris.withAppendedId(collection, id).toString(),
                    quality = audioQualityLabel(cursor.getString(6), null, if (bitrate >= 0) cursor.getInt(bitrate) else null),
                )
            }
        }
        out
    }

    companion object {
        private val ALBUM_ART = "content://media/external/audio/albumart".toUri()
        val PERMISSION: String = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
            Manifest.permission.READ_MEDIA_AUDIO else Manifest.permission.READ_EXTERNAL_STORAGE
    }
}

/** A multi-service playlist: stored on this device, it can hold Spotify, YouTube Music and local tracks. */
data class LocalPlaylist(val id: String, val name: String, val tracks: List<Music>, val cover: String? = null) {
    fun asMusic(): Music = Music(
        id = id, title = name, kind = MusicKind.Playlist,
        subtitle = app.lyra.music.utils.formatSongCount(tracks.size),
        imageUrl = cover ?: playlistMosaic(tracks) ?: tracks.firstNotNullOfOrNull(Music::imageUrl), tracks = tracks.map(Music::id),
    )
}

/** Multi-service playlists. They exist only on this device and mix every source. */
class LocalPlaylistStore(context: Context, deferLoad: Boolean = false) {
    private val appContext = context.applicationContext ?: context
    private val lock = Any()
    private val fileStore = AtomicFileStore(File(File(appContext.filesDir, "storage"), FILE_NAME))
    private val mutable = MutableStateFlow<List<LocalPlaylist>>(emptyList())
    val playlists: StateFlow<List<LocalPlaylist>> = mutable.asStateFlow()
    @Volatile private var loaded = false

    init {
        if (!deferLoad) {
            ensureLoaded()
        }
    }

    fun ensureLoaded() {
        if (loaded) return
        synchronized(lock) {
            if (loaded) return
            mutable.value = loadInitial()
            loaded = true
        }
    }

    fun get(id: String): LocalPlaylist? = synchronized(lock) {
        ensureLoaded()
        mutable.value.firstOrNull { it.id == id }
    }

    fun create(name: String, tracks: List<Music> = emptyList(), cover: String? = null): LocalPlaylist = synchronized(lock) {
        ensureLoaded()
        val cleanName = name.trim().ifBlank { DEFAULT_NAME }
        val dedupedTracks = tracks.distinctBy(Music::id)
        val cleanCover = LocalTrackIntegrity.sanitizeLocalCoverUri(cover)
        val playlist = LocalPlaylist(LOCAL_PLAYLIST_PREFIX + UUID.randomUUID(), cleanName, dedupedTracks, cleanCover)
        writeLocked(listOf(playlist) + mutable.value)
        playlist
    }

    fun rename(id: String, name: String) {
        val cleanName = name.trim()
        if (cleanName.isBlank()) return
        change(id) { it.copy(name = cleanName) }
    }

    /** A picture chosen by the user, copied into the app's files; null goes back to the track covers. */
    fun setCover(id: String, cover: String?) = change(id) { it.copy(cover = cover) }

    /** Updates tracks inside an existing playlist (for example after hydrating missing track thumbnails). */
    fun updateTracks(id: String, tracks: List<Music>) = change(id) { current ->
        val deduped = tracks.distinctBy(Music::id)
        if (deduped == current.tracks) current else current.copy(tracks = deduped)
    }

    fun delete(id: String) = synchronized(lock) {
        ensureLoaded()
        val next = mutable.value.filterNot { it.id == id }
        if (next.size != mutable.value.size) writeLocked(next)
    }

    /** Appends tracks to [id] while avoiding duplicate track IDs inside the playlist. */
    fun add(id: String, tracks: List<Music>) = change(id) { current ->
        if (tracks.isEmpty()) return@change current
        val existingIds = current.tracks.mapTo(HashSet(), Music::id)
        val additions = tracks.filter { existingIds.add(it.id) }
        if (additions.isEmpty()) current else current.copy(tracks = current.tracks + additions)
    }

    fun removeAt(id: String, index: Int) = change(id) { playlist ->
        if (index !in playlist.tracks.indices) playlist
        else playlist.copy(tracks = playlist.tracks.filterIndexed { position, _ -> position != index })
    }

    fun move(id: String, from: Int, to: Int) = change(id) { playlist ->
        if (from !in playlist.tracks.indices || to !in playlist.tracks.indices || from == to) playlist
        else playlist.copy(tracks = playlist.tracks.toMutableList().apply { add(to, removeAt(from)) })
    }

    /** Replaces all local playlists safely, deduplicating duplicate playlist IDs and sanitizing broken covers. */
    fun replaceAll(items: List<LocalPlaylist>) = synchronized(lock) {
        ensureLoaded()
        val sanitized = sanitizePlaylists(items)
        writeLocked(sanitized)
    }

    /** Merges restored playlists without creating duplicate playlists or tracks on repeated imports. */
    fun mergeFromBackup(items: List<LocalPlaylist>): List<LocalPlaylist> = synchronized(lock) {
        ensureLoaded()
        val incoming = sanitizePlaylists(items)
        val mergedById = LinkedHashMap<String, LocalPlaylist>()
        mutable.value.forEach { mergedById[it.id] = it }
        incoming.forEach { restored ->
            val existing = mergedById[restored.id]
            if (existing == null) {
                mergedById[restored.id] = restored
            } else {
                val existingTrackIds = existing.tracks.mapTo(HashSet(), Music::id)
                val newTracks = restored.tracks.filter { existingTrackIds.add(it.id) }
                mergedById[restored.id] = existing.copy(
                    name = restored.name.ifBlank { existing.name },
                    tracks = existing.tracks + newTracks,
                    cover = restored.cover ?: existing.cover,
                )
            }
        }
        val result = mergedById.values.toList()
        writeLocked(result)
        result
    }

    private fun sanitizePlaylists(items: List<LocalPlaylist>): List<LocalPlaylist> =
        items.asSequence()
            .filter { it.id.startsWith(LOCAL_PLAYLIST_PREFIX) && it.name.isNotBlank() }
            .distinctBy(LocalPlaylist::id)
            .map { playlist ->
                playlist.copy(
                    name = playlist.name.trim(),
                    tracks = playlist.tracks.distinctBy(Music::id),
                    cover = LocalTrackIntegrity.sanitizeLocalCoverUri(playlist.cover),
                )
            }
            .toList()

    private fun change(id: String, update: (LocalPlaylist) -> LocalPlaylist) = synchronized(lock) {
        ensureLoaded()
        val current = mutable.value
        val next = current.map { if (it.id == id) update(it) else it }
        if (next != current) writeLocked(next)
    }

    internal fun flush() = fileStore.flushPending()

    private fun writeLocked(items: List<LocalPlaylist>) {
        if (items == mutable.value && fileStore.exists()) return
        mutable.value = items
        fileStore.enqueueLatestWrite { encodeLocalPlaylists(items) }
    }

    private fun loadInitial(): List<LocalPlaylist> {
        val outcome = fileStore.readValidated(
            parser = { raw ->
                val decoded = decodeLocalPlaylistsDetailed(raw)
                if (decoded.malformedJson) null else decoded.items.distinctBy(LocalPlaylist::id)
            },
            legacyProvider = ::readLegacySharedPrefs,
            encoder = ::encodeLocalPlaylists,
        )
        return outcome.value ?: emptyList()
    }

    private fun readLegacySharedPrefs(): List<LocalPlaylist>? {
        val preferences = runCatching { appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) }.getOrNull()
            ?: return null
        val raw = preferences.getString(KEY, null) ?: return null
        val decoded = decodeLocalPlaylistsDetailed(raw)
        return if (decoded.malformedJson && decoded.items.isEmpty()) null else decoded.items.distinctBy(LocalPlaylist::id)
    }

    private companion object {
        const val PREFS_NAME = "local_playlists"
        const val FILE_NAME = "local-playlists.json"
        const val KEY = "items"
        const val DEFAULT_NAME = "Playlist"
    }
}

internal fun encodeLocalPlaylists(items: List<LocalPlaylist>): String = JSONArray().apply {
    items.forEach { playlist ->
        put(JSONObject().put("id", playlist.id).put("name", playlist.name).put("tracks", JSONArray(encodePins(playlist.tracks)))
            .apply { playlist.cover?.let { put("cover", it) } })
    }
}.toString()

internal fun decodeLocalPlaylists(encoded: String?): List<LocalPlaylist> =
    decodeLocalPlaylistsDetailed(encoded).items

internal fun decodeLocalPlaylistsDetailed(encoded: String?): DecodedArray<LocalPlaylist> =
    decodeJsonArrayElements(encoded, ::decodeSinglePlaylist)

internal fun decodeLocalPlaylistsDetailed(array: JSONArray): DecodedArray<LocalPlaylist> =
    decodeJsonArrayElements(array, ::decodeSinglePlaylist)

private fun decodeSinglePlaylist(entry: JSONObject): LocalPlaylist? {
    val id = entry.optNonNullString("id")?.takeIf { it.startsWith(LOCAL_PLAYLIST_PREFIX) } ?: return null
    val name = entry.optNonNullString("name")?.trim() ?: return null
    val tracksArray = entry.optJSONArray("tracks") ?: return null
    val tracks = decodePinsDetailed(tracksArray).items
    val cover = entry.optNonNullString("cover")
    return LocalPlaylist(id = id, name = name, tracks = tracks, cover = cover)
}
