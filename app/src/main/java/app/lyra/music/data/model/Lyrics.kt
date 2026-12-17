package app.lyra.music.data.model

enum class LyricsFormat {
    PLAIN,
    LINE_SYNCED,
    ENHANCED_LRC,
    WORD_TIMED,
}

enum class LyricsTimestampSource {
    NONE,
    LINE_TIMESTAMPS,
    PROVIDER_ENHANCED_LRC,
    PROVIDER_NATIVE_SYLLABLE,
    FORCED_ALIGNMENT,
}

/**
 * Privacy-safe diagnostics metadata describing how the current [Lyrics] payload was matched,
 * parsed, and validated before enabling word-by-word highlighting.
 */
data class LyricsDiagnostics(
    val providerId: String = "unknown",
    val matchedTrackTitle: String = "",
    val matchedArtist: String = "",
    val matchedAlbum: String = "",
    val matchedDurationSec: Int = 0,
    val format: LyricsFormat = LyricsFormat.PLAIN,
    val timestampSource: LyricsTimestampSource = LyricsTimestampSource.NONE,
    val alignmentConfidence: Float? = null,
    val wordCoverageRatio: Float = 0f,
    val versionMatchScore: Float = 1f,
    val fallbackReason: String? = null,
    val validatedWordTiming: Boolean = false,
    val lyricsVersion: Int = 2,
)

/**
 * Lyrics payload for a track, supporting plain text, line-synced timestamps, and validated
 * word/syllable timestamps along with matching & alignment diagnostics.
 */
data class Lyrics(
    val plain: List<String>? = null,
    val synced: List<SyncedLine>? = null,
    val areFromRemote: Boolean = false,
    val diagnostics: LyricsDiagnostics? = null,
)

data class SyncedLine(
    val time: Int,
    val line: String,
    val words: List<SyncedWord>? = null, // Null if not a verified word-by-word synced lyric
    val translation: String? = null, // Translation text paired by identical timestamp
    val romanization: String? = null, // Romanization text paired by identical timestamp
    val endTime: Int? = null, // Explicit end timestamp in ms when supplied by provider
)

data class SyncedWord(
    val time: Int,
    val word: String,
    val startsNewWord: Boolean = true,
    val endTime: Int? = null, // Explicit end timestamp in ms when supplied by provider/aligner
)
