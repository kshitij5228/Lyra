package app.lyra.music.data.jam

import app.lyra.music.data.Music
import app.lyra.music.data.MusicKind
import app.lyra.music.data.addons.AddonUris
import app.lyra.music.data.model.Song
import kotlin.math.abs
import kotlin.math.roundToLong

internal data class JamSyncConfig(
    val deadbandEnterMs: Long = JamSyncEngine.DEADBAND_ENTER_MS,
    val deadbandExitMs: Long = JamSyncEngine.DEADBAND_EXIT_MS,
    val pausedSeekToleranceMs: Long = JamSyncEngine.PAUSED_SEEK_TOLERANCE_MS,
    val seekThresholdMs: Long = JamSyncEngine.SEEK_THRESHOLD_MS,
    val minSeekIntervalMs: Long = JamSyncEngine.MIN_SEEK_INTERVAL_MS,
    val postSeekSettleMs: Long = JamSyncEngine.POST_SEEK_SETTLE_MS,
    val maxSpeedAdjustDelta: Float = JamSyncEngine.MAX_SPEED_ADJUST_DELTA,
    val minSpeedAdjustDelta: Float = 0.012f,
) {
    companion object {
        val HIGH_PRECISION = JamSyncConfig(
            deadbandEnterMs = 75L,
            deadbandExitMs = 28L,
            pausedSeekToleranceMs = 60L,
            seekThresholdMs = 1_100L,
            minSeekIntervalMs = 5_000L,
            postSeekSettleMs = 1_200L,
            maxSpeedAdjustDelta = 0.035f,
            minSpeedAdjustDelta = 0.012f,
        )

        /**
         * Production multi-device Jam tuning:
         * - Tight sub-50ms precision (±40ms enter / ±18ms exit hysteresis after median filtering).
         * - Inaudible pitch-preserved ±0.8%..3.5% slew for 40ms..1.35s drift (no buffer-flushing seek).
         * - Controlled hard seek only above 1.35s with a 4.5s seek cooldown.
         */
        val LIVE_JAM = JamSyncConfig(
            deadbandEnterMs = 40L,
            deadbandExitMs = 18L,
            pausedSeekToleranceMs = 45L,
            seekThresholdMs = 1_350L,
            minSeekIntervalMs = 4_500L,
            postSeekSettleMs = 1_500L,
            maxSpeedAdjustDelta = 0.035f,
            minSpeedAdjustDelta = 0.012f,
        )

        /**
         * Initial playback start / resume convergence window (first ~4.5s after AudioTrack locks):
         * - ±16ms enter / ±10ms exit deadband.
         * - Smooth ±2.2%..6.8% speed pull erases residual hardware wakeup diffs quickly
         *   without seeking or triggering Sonic time-stretcher crackle.
         */
        val STARTUP_CONVERGE = JamSyncConfig(
            deadbandEnterMs = 35L,
            deadbandExitMs = 20L,
            pausedSeekToleranceMs = 35L,
            seekThresholdMs = 500L,
            minSeekIntervalMs = 3_500L,
            postSeekSettleMs = 800L,
            minSpeedAdjustDelta = 0.025f,
            maxSpeedAdjustDelta = 0.055f,
        )

        /**
         * Steady-state low-jitter Jam lock profile after initial alignment:
         * - ±45ms enter / ±25ms exit deadband sits cleanly above normal AudioTrack timestamp
         *   jitter and median-filter lag so participants stay locked at exact 1.0x speed.
         * - Gentle ±1.4%..3.2% pitch-locked correction if gradual drift exceeds ±45ms.
         * - Hard seeks reserved for large disconnects (>= 1.2s), preventing repeating Aligning loops.
         */
        val LOW_LATENCY = JamSyncConfig(
            deadbandEnterMs = 65L,
            deadbandExitMs = 25L,
            pausedSeekToleranceMs = 45L,
            seekThresholdMs = 1_200L,
            minSeekIntervalMs = 4_000L,
            postSeekSettleMs = 900L,
            maxSpeedAdjustDelta = 0.025f,
            minSpeedAdjustDelta = 0.015f,
        )
    }
}

internal sealed interface JamDriftDecision {
    /** Drift within deadband; maintain or restore nominal playback rate with zero seek. */
    data class Hold(val nominalRate: Float) : JamDriftDecision

    /** Moderate drift; apply gentle proportional speed correction to converge without seeking. */
    data class AdjustSpeed(val targetRate: Float) : JamDriftDecision

    /** Large drift; execute controlled seek to authoritative timeline position and reset speed. */
    data class Seek(val targetPositionMs: Long, val nominalRate: Float) : JamDriftDecision
}

/**
 * Maintains jitter-resistant NTP-style clock offset estimation (`serverTime - monotonicClientTime`),
 * rejecting spike RTT samples and damping sudden offset steps while tracking RTT/jitter diagnostics.
 */
internal class JamClockSyncEstimator(
    private val maxSamples: Int = 20,
) {
    private data class Sample(val rttMs: Long, val offsetMs: Long, val recordedAtMs: Long)

    private val samples = ArrayDeque<Sample>()
    private var anchorMinRttSample: Sample? = null
    private var outlierShiftStreak = 0

    @Volatile
    var offsetMs: Long = 0L
        private set

    @Volatile
    var estimatedRttMs: Long = 0L
        private set

    @Volatile
    var minRttMs: Long = 0L
        private set

    @Volatile
    var jitterMs: Long = 0L
        private set

    @Volatile
    var lastCalibratedAtMs: Long = 0L
        private set

    val validSampleCount: Int
        get() = samples.size

    fun recordPong(
        clientSentMs: Long,
        serverTimeMs: Long,
        clientReceivedMs: Long,
        serverReceiveTimeMs: Long? = null,
    ): Long {
        val totalElapsed = (clientReceivedMs - clientSentMs).coerceAtLeast(0L)
        val serverProcessingMs = if (serverReceiveTimeMs != null && serverTimeMs >= serverReceiveTimeMs) {
            (serverTimeMs - serverReceiveTimeMs).coerceAtMost(totalElapsed)
        } else {
            0L
        }
        val rtt = (totalElapsed - serverProcessingMs).coerceAtLeast(0L)
        val rawOffset = if (serverReceiveTimeMs != null) {
            // 4-timestamp symmetric-offset estimator: ((t2 - t1) + (t3 - t4)) / 2
            (((serverReceiveTimeMs - clientSentMs) + (serverTimeMs - clientReceivedMs)) / 2.0).roundToLong()
        } else {
            val estimatedClientMid = clientSentMs + (rtt / 2L)
            serverTimeMs - estimatedClientMid
        }

        if (rtt > MAX_ACCEPTABLE_RTT_MS) {
            return offsetMs
        }
        if (samples.size >= 3) {
            val bestRtt = samples.minOf { it.rttMs }
            if (rtt > (bestRtt * SPIKE_RTT_MULTIPLIER + SPIKE_RTT_SLACK_MS).roundToLong()) {
                // Reject network jitter spikes once a low-RTT baseline exists.
                return offsetMs
            }
        }

        val currentMinRtt = anchorMinRttSample?.rttMs ?: samples.minOfOrNull { it.rttMs } ?: rtt
        var confirmedShift = false
        if (samples.size >= 3 && abs(rawOffset - offsetMs) > MAX_UNCONFIRMED_STEP_MS && rtt > currentMinRtt * 1.35 + 40.0) {
            outlierShiftStreak++
            if (outlierShiftStreak < 3) {
                return offsetMs
            }
            confirmedShift = true
        }
        outlierShiftStreak = 0

        val currentSample = Sample(rttMs = rtt, offsetMs = rawOffset, recordedAtMs = clientReceivedMs)
        if (confirmedShift) {
            samples.clear()
            anchorMinRttSample = currentSample
        } else {
            val existingAnchor = anchorMinRttSample
            if (existingAnchor == null ||
                rtt <= existingAnchor.rttMs + ANCHOR_REFRESH_TOLERANCE_MS ||
                (clientReceivedMs - existingAnchor.recordedAtMs >= ANCHOR_MAX_AGE_MS && rtt <= currentMinRtt + 20L)
            ) {
                anchorMinRttSample = currentSample
            }
        }

        val improvedBaseline = anchorMinRttSample != null && rtt < currentMinRtt - ANCHOR_IMPROVEMENT_MS
        samples.addLast(currentSample)
        while (samples.size > maxSamples) samples.removeFirst()

        val pooledSamples = buildList {
            addAll(samples)
            anchorMinRttSample?.let { anchor ->
                if (none { it.recordedAtMs == anchor.recordedAtMs && it.rttMs == anchor.rttMs }) {
                    add(anchor)
                }
            }
        }
        val sortedByRtt = pooledSamples.sortedBy { it.rttMs }
        val floorRtt = sortedByRtt.first().rttMs
        val tightCutoff = maxOf(floorRtt + 6L, (floorRtt * 1.15).roundToLong())
        val cluster = sortedByRtt.filter { it.rttMs <= tightCutoff }
        val bestSlice = cluster.ifEmpty { listOf(sortedByRtt.first()) }
        val offsets = bestSlice.map { it.offsetMs }.sorted()
        val candidateOffset = offsets[offsets.size / 2]

        offsetMs = if (confirmedShift || improvedBaseline || samples.size <= WARMUP_SAMPLE_COUNT) {
            candidateOffset
        } else {
            val delta = candidateOffset - offsetMs
            val emaStep = (delta * STEADY_EMA_ALPHA)
                .roundToLong()
                .coerceIn(-MAX_STEADY_OFFSET_STEP_MS, MAX_STEADY_OFFSET_STEP_MS)
            offsetMs + emaStep
        }

        val rtts = pooledSamples.map { it.rttMs }.sorted()
        minRttMs = rtts.first()
        estimatedRttMs = rtts[rtts.size / 2]
        val deviations = rtts.map { abs(it - estimatedRttMs) }.sorted()
        jitterMs = deviations[deviations.size / 2]
        lastCalibratedAtMs = clientReceivedMs
        return offsetMs
    }

    fun seedFromSnapshot(serverTimeMs: Long, localMonotonicNowMs: Long) {
        if (samples.isEmpty() && lastCalibratedAtMs == 0L && serverTimeMs > 0L) {
            offsetMs = serverTimeMs - localMonotonicNowMs
        }
    }

    fun estimatedServerNowMs(localMonotonicNowMs: Long): Long = localMonotonicNowMs + offsetMs

    fun hasHealthyClockBaseline(
        maxAcceptableMinRttMs: Long = 80L,
        staleAfterMs: Long = 60_000L,
        nowMs: Long,
    ): Boolean = samples.size >= 3 &&
        minRttMs in 0L..maxAcceptableMinRttMs &&
        lastCalibratedAtMs > 0L &&
        (nowMs - lastCalibratedAtMs) <= staleAfterMs

    /** Clears noisy/old baseline samples before a user-requested Sync calibration burst. */
    fun prepareFreshSyncCalibration() {
        samples.clear()
        anchorMinRttSample = null
        outlierShiftStreak = 0
    }

    fun reset() {
        samples.clear()
        anchorMinRttSample = null
        outlierShiftStreak = 0
        offsetMs = 0L
        estimatedRttMs = 0L
        minRttMs = 0L
        jitterMs = 0L
        lastCalibratedAtMs = 0L
    }

    companion object {
        private const val MAX_ACCEPTABLE_RTT_MS = 3_500L
        private const val SPIKE_RTT_MULTIPLIER = 2.5
        private const val SPIKE_RTT_SLACK_MS = 140.0
        private const val MAX_UNCONFIRMED_STEP_MS = 350L
        private const val WARMUP_SAMPLE_COUNT = 4
        private const val STEADY_EMA_ALPHA = 0.20f
        private const val MAX_STEADY_OFFSET_STEP_MS = 12L
        private const val ANCHOR_REFRESH_TOLERANCE_MS = 4L
        private const val ANCHOR_IMPROVEMENT_MS = 15L
        private const val ANCHOR_MAX_AGE_MS = 45_000L
    }
}

internal object JamSyncEngine {
    const val DEADBAND_ENTER_MS: Long = 220L
    const val DEADBAND_EXIT_MS: Long = 90L
    const val DEADBAND_MS: Long = DEADBAND_ENTER_MS
    const val PAUSED_SEEK_TOLERANCE_MS: Long = 150L
    const val SEEK_THRESHOLD_MS: Long = 1_600L
    const val MIN_SEEK_INTERVAL_MS: Long = 2_500L
    const val POST_SEEK_SETTLE_MS: Long = 1_200L
    internal const val MAX_SPEED_ADJUST_DELTA: Float = 0.04f

    fun scheduledStartRemainingMs(playback: JamPlayback, estimatedServerNowMs: Long): Long {
        if (!playback.isPlaying || playback.scheduledStartAtMs <= 0L) return 0L
        return (playback.scheduledStartAtMs - estimatedServerNowMs).coerceAtLeast(0L)
    }

    fun authoritativePositionMs(
        playback: JamPlayback,
        estimatedServerNowMs: Long,
        trackDurationMs: Long,
    ): Long {
        if (!playback.isPlaying) {
            val raw = playback.basePositionMs.coerceAtLeast(0L)
            return if (trackDurationMs > 0L) raw.coerceAtMost(trackDurationMs) else raw
        }
        val scheduled = playback.scheduledStartAtMs
        if (scheduled > 0L && estimatedServerNowMs < scheduled) {
            val raw = playback.basePositionMs.coerceAtLeast(0L)
            return if (trackDurationMs > 0L) raw.coerceAtMost(trackDurationMs) else raw
        }
        val effectiveAnchor = when {
            scheduled > 0L -> scheduled
            else -> playback.anchorServerTimeMs
        }
        val elapsedMs = if (effectiveAnchor > 0L) {
            ((estimatedServerNowMs - effectiveAnchor) * playback.playbackRate)
                .roundToLong()
                .coerceAtLeast(0L)
        } else {
            0L
        }
        val raw = (playback.basePositionMs + elapsedMs).coerceAtLeast(0L)
        return if (trackDurationMs > 0L) raw.coerceAtMost(trackDurationMs) else raw
    }

    /**
     * Starts a locally resumed stream slightly ahead so its first audible frame lands near the
     * shared room timeline instead of behind it by the device's measured audio wake-up delay.
     */
    fun positionAtAudioStart(
        timelinePositionMs: Long,
        playbackRate: Double,
        estimatedAudioStartLagMs: Long,
        trackDurationMs: Long,
    ): Long {
        val base = timelinePositionMs.coerceAtLeast(0L)
        val safeRate = playbackRate.takeIf { it.isFinite() }?.coerceIn(0.5, 2.0) ?: 1.0
        val lagMs = estimatedAudioStartLagMs.coerceIn(0L, 220L)
        val advanceMs = (lagMs * safeRate).roundToLong().coerceAtLeast(0L)
        val advanced = if (base > Long.MAX_VALUE - advanceMs) Long.MAX_VALUE else base + advanceMs
        return if (trackDurationMs > 0L) advanced.coerceAtMost(trackDurationMs) else advanced
    }

    fun statusForDriftDecision(decision: JamDriftDecision): JamSyncStatus = when (decision) {
        is JamDriftDecision.Hold -> JamSyncStatus.SYNCED
        is JamDriftDecision.AdjustSpeed -> JamSyncStatus.ADJUSTING_SPEED
        is JamDriftDecision.Seek -> JamSyncStatus.SEEKING
    }

    fun evaluateDrift(
        localPositionMs: Long,
        targetPositionMs: Long,
        isPlaying: Boolean,
        isBuffering: Boolean,
        baseRate: Float,
        nowMs: Long,
        lastSeekMs: Long,
        wasAdjustingSpeed: Boolean = false,
        config: JamSyncConfig = JamSyncConfig(),
    ): JamDriftDecision {
        val clampedBase = baseRate.coerceIn(0.5f, 2.0f)
        if (isBuffering) {
            return JamDriftDecision.Hold(clampedBase)
        }
        if (!isPlaying) {
            val pausedDelta = abs(targetPositionMs - localPositionMs)
            return if (pausedDelta > config.pausedSeekToleranceMs && (nowMs - lastSeekMs >= config.minSeekIntervalMs || lastSeekMs == 0L)) {
                JamDriftDecision.Seek(targetPositionMs = targetPositionMs, nominalRate = clampedBase)
            } else {
                JamDriftDecision.Hold(clampedBase)
            }
        }

        // Positive delta means local client is behind server timeline and should speed up or seek forward.
        val deltaMs = targetPositionMs - localPositionMs
        val absDelta = abs(deltaMs)
        val deadband = if (wasAdjustingSpeed) config.deadbandExitMs else config.deadbandEnterMs

        return when {
            absDelta <= deadband -> JamDriftDecision.Hold(clampedBase)
            absDelta >= config.seekThresholdMs && (nowMs - lastSeekMs >= config.minSeekIntervalMs || lastSeekMs == 0L) ->
                JamDriftDecision.Seek(targetPositionMs = targetPositionMs, nominalRate = clampedBase)
            lastSeekMs > 0L && nowMs - lastSeekMs in 0L until config.postSeekSettleMs && absDelta < config.seekThresholdMs ->
                JamDriftDecision.Hold(clampedBase)
            else -> {
                val span = (config.seekThresholdMs - config.deadbandExitMs).coerceAtLeast(1L).toFloat()
                val normalized = ((absDelta - config.deadbandExitMs).toFloat() / span).coerceIn(0f, 1f)
                val deltaRate = config.minSpeedAdjustDelta + (config.maxSpeedAdjustDelta - config.minSpeedAdjustDelta) * normalized
                val adjusted = if (deltaMs > 0L) clampedBase + deltaRate else clampedBase - deltaRate
                val maxSwing = maxOf(0.05f, config.maxSpeedAdjustDelta)
                JamDriftDecision.AdjustSpeed(
                    adjusted.coerceIn((clampedBase - maxSwing).coerceAtLeast(0.93f), (clampedBase + maxSwing).coerceAtMost(1.07f)),
                )
            }
        }
    }

    /** Exponential backoff with bounded ±20% jitter (capped at 15 seconds). */
    fun reconnectDelayMs(attempt: Int, jitterUnit: Double = 0.5): Long {
        val safeAttempt = attempt.coerceIn(0, 6)
        val base = (1_000L shl safeAttempt).coerceAtMost(15_000L)
        val jitterScale = 0.8 + (jitterUnit.coerceIn(0.0, 1.0) * 0.4)
        return (base * jitterScale).roundToLong()
    }
}

internal object JamTrackResolver {
    /**
     * Converts a canonical [JamTrack] into a standalone [Music] item that each device resolves and
     * plays independently via existing LYRA Media3 sources (Spotify->YTM match, YTM, or local library).
     */
    fun toPlayableMusic(track: JamTrack, localLibrary: List<Song>): Music? {
        if (track.source == "spotify" || track.source == "youtube_music" ||
            (track.source == "addon" && AddonUris.isAddonTrack(track.id))
        ) {
            return Music(
                id = track.id,
                title = track.title,
                subtitle = track.artist,
                album = track.album.orEmpty(),
                imageUrl = track.artworkUrl,
                kind = MusicKind.Track,
                durationMs = track.durationMs.coerceIn(0L, Int.MAX_VALUE.toLong()).toInt(),
            )
        }
        val normalizedTitle = normalize(track.title)
        val normalizedArtist = normalize(track.artist)
        val matched = localLibrary.firstOrNull { song ->
            song.id == track.id || (
                normalize(song.title) == normalizedTitle &&
                    normalize(song.displayArtist) == normalizedArtist
                )
        }
        return matched?.let {
            Music(
                id = it.id,
                title = it.title,
                subtitle = it.displayArtist,
                album = it.album,
                imageUrl = it.albumArtUriString ?: track.artworkUrl,
                kind = MusicKind.Track,
                durationMs = it.duration.coerceIn(0L, Int.MAX_VALUE.toLong()).toInt(),
                mediaUri = it.mediaUri,
                quality = it.quality,
            )
        }
    }

    fun normalize(value: String): String = value.trim().lowercase().replace(Regex("\\s+"), " ")
}
