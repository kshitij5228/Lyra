package app.lyra.music.data.jam

import app.lyra.music.data.Music
import app.lyra.music.data.MusicSource
import app.lyra.music.data.model.Song
import app.lyra.music.data.musicSourceOf
import kotlin.math.roundToLong

internal const val JAM_MAX_TRACK_DURATION_MS: Long = 86_400_000L
internal const val JAM_MAX_TRACK_ID_LENGTH: Int = 256
internal const val JAM_MAX_TRACK_TEXT_LENGTH: Int = 200
internal const val JAM_MAX_ARTWORK_URL_LENGTH: Int = 1024

internal sealed interface DurationNormalizationResult {
    data class Valid(val durationMs: Long) : DurationNormalizationResult
    data class Invalid(val reason: String) : DurationNormalizationResult
}

internal sealed interface JamTrackBuildResult {
    data class Valid(val track: JamTrack) : JamTrackBuildResult
    data class Invalid(val songTitle: String, val reason: String) : JamTrackBuildResult
}

/**
 * Normalizes provider-specific durations into canonical integer milliseconds (`0..86_400_000`)
 * matching the LYRA Jam protocol without inventing synthetic durations.
 */
internal object JamDurationNormalizer {

    fun normalizeMillis(raw: Number?): DurationNormalizationResult {
        if (raw == null) return DurationNormalizationResult.Valid(0L)
        return when (raw) {
            is Long -> when {
                raw == Long.MIN_VALUE -> DurationNormalizationResult.Valid(0L)
                raw < 0L -> DurationNormalizationResult.Invalid("Duration cannot be negative ($raw ms).")
                raw > JAM_MAX_TRACK_DURATION_MS -> DurationNormalizationResult.Invalid("Duration exceeds 24 hours ($raw ms).")
                else -> DurationNormalizationResult.Valid(raw)
            }
            is Int -> when {
                raw == Int.MIN_VALUE -> DurationNormalizationResult.Valid(0L)
                raw < 0 -> DurationNormalizationResult.Invalid("Duration cannot be negative ($raw ms).")
                else -> DurationNormalizationResult.Valid(raw.toLong())
            }
            else -> {
                val value = raw.toDouble()
                if (value.isNaN() || value.isInfinite()) {
                    DurationNormalizationResult.Invalid("Duration must be a finite number.")
                } else if (value < 0.0) {
                    DurationNormalizationResult.Invalid("Duration cannot be negative.")
                } else {
                    val rounded = value.roundToLong()
                    if (rounded > JAM_MAX_TRACK_DURATION_MS) {
                        DurationNormalizationResult.Invalid("Duration exceeds 24 hours ($rounded ms).")
                    } else {
                        DurationNormalizationResult.Valid(rounded)
                    }
                }
            }
        }
    }

    fun normalizeSeconds(raw: Number?): DurationNormalizationResult {
        if (raw == null) return DurationNormalizationResult.Valid(0L)
        val seconds = raw.toDouble()
        if (seconds.isNaN() || seconds.isInfinite()) {
            return DurationNormalizationResult.Invalid("Duration seconds must be a finite number.")
        }
        if (seconds < 0.0) {
            return DurationNormalizationResult.Invalid("Duration seconds cannot be negative.")
        }
        val millisDouble = seconds * 1000.0
        if (millisDouble.isInfinite() || millisDouble > JAM_MAX_TRACK_DURATION_MS.toDouble()) {
            return DurationNormalizationResult.Invalid("Duration exceeds 24 hours.")
        }
        val rounded = millisDouble.roundToLong()
        return if (rounded !in 0L..JAM_MAX_TRACK_DURATION_MS) {
            DurationNormalizationResult.Invalid("Duration out of valid bounds.")
        } else {
            DurationNormalizationResult.Valid(rounded)
        }
    }

    fun resolveDurationMs(primaryMs: Number?, fallbackMs: Number? = null): DurationNormalizationResult {
        val primary = normalizeMillis(primaryMs)
        if (primary is DurationNormalizationResult.Invalid) return primary
        val primaryValue = (primary as DurationNormalizationResult.Valid).durationMs
        if (primaryValue > 0L) return primary

        val fallback = normalizeMillis(fallbackMs)
        if (fallback is DurationNormalizationResult.Valid && fallback.durationMs > 0L) {
            return fallback
        }
        return primary
    }

    fun parseFormattedDurationMs(text: String?): Long {
        val clean = text?.trim()?.takeIf { it.isNotEmpty() } ?: return 0L
        val parts = clean.split(':')
        if (parts.size !in 2..3) return 0L
        val nums = parts.map { it.toLongOrNull() ?: return 0L }
        if (nums.any { it < 0L }) return 0L
        val totalSeconds = when (nums.size) {
            2 -> nums[0] * 60L + nums[1]
            else -> nums[0] * 3600L + nums[1] * 60L + nums[2]
        }
        val ms = totalSeconds * 1000L
        return if (ms in 0L..JAM_MAX_TRACK_DURATION_MS) ms else 0L
    }

    fun buildJamTrack(song: Song, fallbackDurationMs: Long = 0L): JamTrackBuildResult {
        val cleanTitle = song.title.replace(Regex("\\s+"), " ").trim().take(JAM_MAX_TRACK_TEXT_LENGTH)
        if (cleanTitle.isEmpty()) {
            return JamTrackBuildResult.Invalid(song.title, "Track title is missing.")
        }
        val cleanArtist = song.displayArtist
            .replace(Regex("\\s+"), " ")
            .trim()
            .ifEmpty { "Unknown artist" }
            .take(JAM_MAX_TRACK_TEXT_LENGTH)

        val durationResult = resolveDurationMs(song.duration, fallbackDurationMs)
        if (durationResult is DurationNormalizationResult.Invalid) {
            return JamTrackBuildResult.Invalid(cleanTitle, durationResult.reason)
        }
        val validDurationMs = (durationResult as DurationNormalizationResult.Valid).durationMs

        val source = sourceKeyOf(song.id)
        val canonicalId = canonicalTrackId(song.id, source, cleanTitle, cleanArtist)
        val cleanAlbum = song.album.replace(Regex("\\s+"), " ").trim()
            .takeIf { it.isNotEmpty() }
            ?.take(JAM_MAX_TRACK_TEXT_LENGTH)
        val artwork = song.albumArtUriString?.trim()
            ?.takeIf { it.startsWith("https://", ignoreCase = true) && it.length <= JAM_MAX_ARTWORK_URL_LENGTH }

        return JamTrackBuildResult.Valid(
            JamTrack(
                id = canonicalId,
                source = source,
                title = cleanTitle,
                artist = cleanArtist,
                album = cleanAlbum,
                durationMs = validDurationMs,
                artworkUrl = artwork,
            ),
        )
    }

    fun buildJamTrack(track: Music, fallbackDurationMs: Long = 0L): JamTrackBuildResult =
        buildJamTrack(
            song = Song(
                id = track.id,
                title = track.title,
                artist = track.subtitle,
                album = track.album,
                albumArtUriString = track.imageUrl,
                duration = track.durationMs.toLong(),
                mediaUri = track.mediaUri,
                quality = track.quality,
            ),
            fallbackDurationMs = fallbackDurationMs,
        )

    fun validateForSend(track: JamTrack): DurationNormalizationResult {
        val cleanId = track.id.trim()
        if (cleanId.isEmpty() || cleanId.length > JAM_MAX_TRACK_ID_LENGTH ||
            cleanId.startsWith("http://", ignoreCase = true) ||
            cleanId.startsWith("https://", ignoreCase = true)
        ) {
            return DurationNormalizationResult.Invalid("Invalid canonical track ID.")
        }
        if (track.title.trim().isEmpty()) {
            return DurationNormalizationResult.Invalid("Track title is missing.")
        }
        if (track.artist.trim().isEmpty()) {
            return DurationNormalizationResult.Invalid("Track artist is missing.")
        }
        return normalizeMillis(track.durationMs)
    }

    private fun sourceKeyOf(rawId: String): String = when (musicSourceOf(rawId)) {
        MusicSource.Local -> "local"
        MusicSource.Spotify -> "spotify"
        MusicSource.YouTubeMusic -> "youtube_music"
        MusicSource.Addon -> "addon"
    }

    private fun canonicalTrackId(
        rawId: String,
        source: String,
        cleanTitle: String,
        cleanArtist: String,
    ): String {
        val trimmed = rawId.trim()
        val isHttp = trimmed.startsWith("http://", ignoreCase = true) || trimmed.startsWith("https://", ignoreCase = true)
        if (trimmed.isNotEmpty() && !isHttp && trimmed.length <= JAM_MAX_TRACK_ID_LENGTH) {
            return trimmed
        }
        val key = "${JamTrackResolver.normalize(cleanTitle)}|${JamTrackResolver.normalize(cleanArtist)}"
        return "${source}_${key.hashCode().toUInt().toString(16)}"
    }
}
