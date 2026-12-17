package app.lyra.music.data.storage

import app.lyra.music.data.LOCAL_TRACK_PREFIX
import app.lyra.music.data.LocalFileIndex
import app.lyra.music.data.Music
import app.lyra.music.data.isLocalTrack
import app.lyra.music.data.withLocalFile
import java.io.File
import java.net.URI

/**
 * Utilities that keep user-owned playlists, queues, and backups safe when local audio files
 * or custom cover JPEGs are moved, re-indexed, or deleted from the device.
 */
internal object LocalTrackIntegrity {

    /**
     * Reconciles [tracks] against the device's live indexed [files].
     *
     * - While [deviceScanReady] is false (initial scan still running or storage permission not
     *   granted), existing `mediaUri` references are preserved and missing `mediaUri` entries are
     *   opportunistically filled when matched.
     * - Once [deviceScanReady] is true, local tracks are refreshed from live `id` or metadata
     *   matches; any local track whose underlying file no longer exists on the device has its stale
     *   `mediaUri` cleared to `null` instead of leaving a dead URI pointing to a deleted file.
     */
    fun reconcileLocalTracks(
        tracks: List<Music>,
        files: List<Music>,
        deviceScanReady: Boolean,
        cachedIndex: LocalFileIndex? = null,
    ): List<Music> {
        if (tracks.isEmpty()) return tracks
        val needsInspection = tracks.any { it.isLocalTrack }
        if (!needsInspection) return tracks

        val byId = files.associateBy(Music::id)
        val index = cachedIndex ?: LocalFileIndex(files)

        return tracks.map { track ->
            if (!track.isLocalTrack) return@map track

            val liveById = byId[track.id]
            if (liveById != null) {
                return@map track.copy(
                    mediaUri = liveById.mediaUri,
                    imageUrl = track.imageUrl ?: liveById.imageUrl,
                    durationMs = liveById.durationMs.takeIf { it > 0 } ?: track.durationMs,
                    quality = liveById.quality.ifBlank { track.quality },
                )
            }

            if (track.id.startsWith(LOCAL_TRACK_PREFIX)) {
                val matched = index.match(track)
                if (matched != null) {
                    return@map track.copy(
                        mediaUri = matched.mediaUri,
                        imageUrl = track.imageUrl ?: matched.imageUrl,
                        durationMs = matched.durationMs.takeIf { it > 0 } ?: track.durationMs,
                        quality = matched.quality.ifBlank { track.quality },
                    )
                }
                return@map if (deviceScanReady) track.copy(mediaUri = null) else track
            }

            // spotify:local:... references
            val matchedSpotifyLocal = index.match(track)
            when {
                matchedSpotifyLocal != null -> withLocalFile(track.copy(mediaUri = null), index)
                deviceScanReady -> track.copy(mediaUri = null)
                else -> track
            }
        }
    }

    /**
     * Clears dangling local `file://` cover URIs when the referenced image file does not exist
     * on disk (for example after restoring a backup on another device), allowing UI/models to
     * fall back to track mosaic artwork seamlessly.
     */
    fun sanitizeLocalCoverUri(cover: String?): String? {
        if (cover.isNullOrBlank()) return null
        if (!cover.startsWith("file:", ignoreCase = true)) return cover
        val exists = runCatching { File(URI(cover)).isFile }.getOrDefault(false)
        return if (exists) cover else null
    }
}
