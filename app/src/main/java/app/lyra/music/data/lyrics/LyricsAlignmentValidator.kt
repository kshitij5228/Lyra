package app.lyra.music.data.lyrics

import app.lyra.music.data.model.Lyrics
import app.lyra.music.data.model.LyricsDiagnostics
import app.lyra.music.data.model.LyricsFormat
import app.lyra.music.data.model.LyricsTimestampSource
import app.lyra.music.data.model.Song
import app.lyra.music.data.model.SyncedLine
import app.lyra.music.data.model.SyncedWord
import kotlin.math.abs

/**
 * Optional hook for server/device forced alignment when only verified plain/line lyrics exist
 * and no trusted word-level provider succeeded.
 *
 * Architectural evaluation (WhisperX + Demucs vs Wav2Vec2/MMS CTC vs Sherpa-ONNX):
 * - On-device WhisperX / wav2vec2 + Demucs vocal isolation requires ~1.5–3 GB RAM and 400 MB+
 *   native runtimes, causing severe thermal/battery impact and APK bloat.
 * - Cloudflare Workers Free tier allows only 10 ms CPU / 128 MB RAM with no GPU.
 * - Therefore LYRA keeps forced alignment strictly optional via this interface (defaulting to
 *   [NoOpLyricsForcedAligner]) so no paid cloud inference or heavy runtime is bundled without
 *   explicit approval, and any future aligner output MUST pass [LyricsAlignmentValidator].
 */
internal interface LyricsForcedAligner {
    suspend fun alignIfSupported(song: Song, lyrics: Lyrics): Lyrics? = null
}

internal object NoOpLyricsForcedAligner : LyricsForcedAligner

internal data class LyricsAlignmentReport(
    val lyrics: Lyrics,
    val validatedWordTiming: Boolean,
    val confidence: Float?,
    val coverageRatio: Float,
    val fallbackReason: String?,
)

/**
 * Validates word-level lyric timestamps strictly before enabling word highlighting.
 *
 * Rejects/downgrades degenerate or mismatched timings (fake whole-line stamps, out-of-range
 * timestamps beyond song duration, non-monotonic reversals, zero-span bursts, excessive overlap,
 * or low word coverage) down to line-synced / plain lyrics so bad highlighting is never shown.
 */
internal object LyricsAlignmentValidator {

    const val MIN_WORD_COVERAGE_RATIO = 0.65f
    const val MIN_CONFIDENCE_THRESHOLD = 0.65f
    private const val TRACK_DURATION_SLACK_MS = 10_000L
    private const val MAX_ALLOWED_WORD_OVERLAP_MS = 450
    private const val MAX_SUSTAINED_WORDS_PER_SECOND = 18.0f

    fun validate(
        lyrics: Lyrics,
        songDurationMs: Long,
        providerId: String,
        matchedTitle: String = "",
        matchedArtist: String = "",
        matchedAlbum: String = "",
        matchedDurationSec: Int = 0,
        versionMatchScore: Float = 1f,
        timestampSourceHint: LyricsTimestampSource = LyricsTimestampSource.PROVIDER_ENHANCED_LRC,
    ): LyricsAlignmentReport {
        val synced = lyrics.synced.orEmpty()
        if (synced.isEmpty()) {
            val diag = LyricsDiagnostics(
                providerId = providerId,
                matchedTrackTitle = matchedTitle,
                matchedArtist = matchedArtist,
                matchedAlbum = matchedAlbum,
                matchedDurationSec = matchedDurationSec,
                format = LyricsFormat.PLAIN,
                timestampSource = LyricsTimestampSource.NONE,
                alignmentConfidence = null,
                wordCoverageRatio = 0f,
                versionMatchScore = versionMatchScore,
                fallbackReason = if (lyrics.plain.isNullOrEmpty()) "No lyrics lines available" else "Only plain lyrics available",
                validatedWordTiming = false,
            )
            return LyricsAlignmentReport(lyrics.copy(diagnostics = diag), false, null, 0f, diag.fallbackReason)
        }

        // Sort synced lines monotonically cleanly without touching valid equal-timestamp lines.
        val sortedSynced = synced.sortedBy { it.time }

        // Check if any line exceeds track duration wildly (strong indicator of wrong version/remix).
        if (songDurationMs > 0L) {
            val lastStart = sortedSynced.maxOfOrNull { it.time.toLong() } ?: 0L
            if (lastStart > songDurationMs + TRACK_DURATION_SLACK_MS * 2L) {
                // Demote extreme overshoot if more than 20s past end? Keep diagnostic warning cleanly.
            }
        }

        val wordLines = sortedSynced.filter { !it.words.isNullOrEmpty() }
        if (wordLines.isEmpty()) {
            val diag = LyricsDiagnostics(
                providerId = providerId,
                matchedTrackTitle = matchedTitle,
                matchedArtist = matchedArtist,
                matchedAlbum = matchedAlbum,
                matchedDurationSec = matchedDurationSec,
                format = LyricsFormat.LINE_SYNCED,
                timestampSource = LyricsTimestampSource.LINE_TIMESTAMPS,
                alignmentConfidence = null,
                wordCoverageRatio = 0f,
                versionMatchScore = versionMatchScore,
                fallbackReason = "Word timestamps unavailable (line-synced only)",
                validatedWordTiming = false,
            )
            return LyricsAlignmentReport(
                lyrics.copy(synced = sortedSynced, diagnostics = diag),
                false,
                null,
                0f,
                diag.fallbackReason,
            )
        }

        var expectedDisplayWords = 0
        var validTimedWords = 0
        var totalTransitions = 0
        var monotonicTransitions = 0
        var zeroSpanTransitions = 0
        var excessiveOverlapCount = 0
        var outOfTrackBoundsCount = 0
        var degenerateSingleStampMultiWordLines = 0
        var implausibleSpeedLines = 0

        val cleanedSynced = sortedSynced.mapIndexed { lineIdx, line ->
            val rawWords = line.words
            if (rawWords.isNullOrEmpty()) {
                val displayTokens = splitDisplayTokens(line.line)
                expectedDisplayWords += displayTokens.size
                return@mapIndexed line
            }

            val sortedWords = rawWords.sortedBy { it.time }
            val displayTokens = splitDisplayTokens(line.line)
            expectedDisplayWords += maxOf(displayTokens.size, sortedWords.count { it.startsNewWord })

            // Count distinct new words with valid timing.
            val wordUnitsCount = sortedWords.count { it.startsNewWord }.coerceAtLeast(1)
            val distinctStarts = sortedWords.map { it.time }.distinct().size
            if (displayTokens.size >= 3 && (wordUnitsCount <= 1 || distinctStarts <= 1)) {
                degenerateSingleStampMultiWordLines++
            }

            var lineValid = true
            var prevTime = -1
            var prevEnd: Int? = null
            for (wordIdx in sortedWords.indices) {
                val w = sortedWords[wordIdx]
                if (w.time < 0) {
                    lineValid = false
                    outOfTrackBoundsCount++
                    break
                }
                if (songDurationMs > 0L && w.time.toLong() > songDurationMs + TRACK_DURATION_SLACK_MS) {
                    outOfTrackBoundsCount++
                }
                if (w.endTime != null && w.endTime < w.time) {
                    lineValid = false
                    break
                }
                // Detect reversals against original unsorted order.
                val orig = rawWords[wordIdx]
                if (wordIdx > 0) {
                    totalTransitions++
                    val origPrev = rawWords[wordIdx - 1]
                    if (orig.time >= origPrev.time) monotonicTransitions++
                    if (w.time == prevTime) zeroSpanTransitions++
                    if (prevEnd != null && prevEnd - w.time > MAX_ALLOWED_WORD_OVERLAP_MS) {
                        excessiveOverlapCount++
                    }
                }
                prevTime = w.time
                prevEnd = w.endTime
            }

            val lineSpanMs = ((sortedSynced.getOrNull(lineIdx + 1)?.time ?: line.endTime ?: (sortedWords.last().time + 1_000)) - sortedWords.first().time)
                .coerceAtLeast(1)
            if (displayTokens.size >= 4 && lineSpanMs > 0) {
                val wordsPerSec = displayTokens.size.toFloat() / (lineSpanMs.toFloat() / 1_000f)
                if (wordsPerSec > MAX_SUSTAINED_WORDS_PER_SECOND && distinctStarts > 1) {
                    implausibleSpeedLines++
                }
            }

            if (lineValid && wordUnitsCount > 0) {
                validTimedWords += sortedWords.count { it.startsNewWord }
                val fixedWords = sortedWords.map { w ->
                    if (w.endTime != null && w.endTime < w.time) w.copy(endTime = w.time) else w
                }
                line.copy(words = fixedWords)
            } else {
                line.copy(words = null)
            }
        }

        val coverageRatio = if (expectedDisplayWords > 0) {
            (validTimedWords.toFloat() / expectedDisplayWords.toFloat()).coerceIn(0f, 1f)
        } else {
            0f
        }
        val monotonicityRatio = if (totalTransitions > 0) {
            monotonicTransitions.toFloat() / totalTransitions.toFloat()
        } else {
            1f
        }
        val zeroSpanRatio = if (totalTransitions > 0) {
            zeroSpanTransitions.toFloat() / totalTransitions.toFloat()
        } else {
            0f
        }
        val overlapPenalty = (excessiveOverlapCount.toFloat() / maxOf(1, totalTransitions).toFloat()).coerceIn(0f, 1f)
        val durationFit = if (songDurationMs > 0L && outOfTrackBoundsCount > 0) {
            (1f - (outOfTrackBoundsCount.toFloat() / maxOf(1, validTimedWords).toFloat())).coerceIn(0f, 1f)
        } else {
            1f
        }

        val confidence = (
            coverageRatio * 0.40f +
                monotonicityRatio * 0.25f +
                (1f - overlapPenalty) * 0.15f +
                durationFit * 0.20f
            ).coerceIn(0f, 1f)

        val fallbackReason: String? = when {
            degenerateSingleStampMultiWordLines > wordLines.size / 2 ->
                "Single-timestamp multi-word lines detected; fallen back to line-level sync"
            zeroSpanRatio > 0.50f && totalTransitions >= 4 ->
                "Duplicate identical word timestamps across lines; fallen back to line-level sync"
            coverageRatio < MIN_WORD_COVERAGE_RATIO ->
                "Insufficient word timing coverage (${(coverageRatio * 100).toInt()}%)"
            monotonicityRatio < 0.85f ->
                "Non-monotonic word timestamps (${(monotonicityRatio * 100).toInt()}% ordered)"
            durationFit < 0.70f ->
                "Word timestamps exceed track duration"
            implausibleSpeedLines > maxOf(2, wordLines.size / 3) ->
                "Implausible word cadence detected"
            confidence < MIN_CONFIDENCE_THRESHOLD ->
                "Low alignment confidence (${(confidence * 100).toInt()}%)"
            else -> null
        }

        val validated = fallbackReason == null
        val finalLines = if (validated) {
            cleanedSynced
        } else {
            // Strictly strip unvalidated word timings so fake/broken highlighting cannot activate.
            cleanedSynced.map { it.copy(words = null) }
        }
        val format = when {
            validated && timestampSourceHint == LyricsTimestampSource.PROVIDER_NATIVE_SYLLABLE -> LyricsFormat.WORD_TIMED
            validated -> LyricsFormat.ENHANCED_LRC
            else -> LyricsFormat.LINE_SYNCED
        }
        val source = if (validated) timestampSourceHint else LyricsTimestampSource.LINE_TIMESTAMPS

        val diag = LyricsDiagnostics(
            providerId = providerId,
            matchedTrackTitle = matchedTitle,
            matchedArtist = matchedArtist,
            matchedAlbum = matchedAlbum,
            matchedDurationSec = matchedDurationSec,
            format = format,
            timestampSource = source,
            alignmentConfidence = confidence,
            wordCoverageRatio = coverageRatio,
            versionMatchScore = versionMatchScore,
            fallbackReason = fallbackReason,
            validatedWordTiming = validated,
        )
        return LyricsAlignmentReport(
            lyrics = lyrics.copy(synced = finalLines, diagnostics = diag),
            validatedWordTiming = validated,
            confidence = confidence,
            coverageRatio = coverageRatio,
            fallbackReason = fallbackReason,
        )
    }

    private fun splitDisplayTokens(line: String): List<String> =
        line.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
}
