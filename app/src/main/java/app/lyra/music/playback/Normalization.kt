package app.lyra.music.playback

import android.content.Context
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import app.lyra.music.data.AudioIndex
import app.lyra.music.data.youtube.YTM_TRACK_PREFIX
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicIntegerArray
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * Loudness of tracks as their service publishes it. Spotify gives each file's integrated loudness
 * and true peak (AUDIO_FILES extension, kept in [AudioIndex]); YouTube Music gives `loudnessDb`,
 * the difference from its own reference, in the player response.
 */
object TrackLoudness {
    /** Spotify's default normalization level, in LUFS. YouTube's reference is the same. */
    private const val TARGET_LUFS = -14f
    /** Headroom kept under 0 dBFS when a quiet track would be raised. */
    private const val PEAK_CEILING_DB = -1f
    private val youtube = ConcurrentHashMap<String, Float>()

    fun rememberYouTube(videoId: String, loudnessDb: Float) { if (loudnessDb.isFinite()) youtube[videoId] = loudnessDb }

    /** Gain to apply to [mediaId] in dB, or null when its loudness is unknown (local files included). */
    fun gainDb(context: Context, mediaId: String): Float? {
        if (mediaId.startsWith(YTM_TRACK_PREFIX)) return youtube[mediaId.removePrefix(YTM_TRACK_PREFIX)]?.let { -it }
        if (!mediaId.startsWith("spotify:track:")) return null
        val values = AudioIndex.get(context).loudness(mediaId) ?: return null
        return spotifyGainDb(values[0], values[1])
    }

    internal fun spotifyGainDb(loudnessDb: Float, truePeakDb: Float): Float? {
        if (!loudnessDb.isFinite()) return null
        val gain = TARGET_LUFS - loudnessDb
        return if (truePeakDb.isFinite()) min(gain, PEAK_CEILING_DB - truePeakDb) else gain
    }

    /**
     * Linear factor for the output volume. Volume can only lower the signal: louder tracks are brought
     * down to the target, quieter ones keep their level instead of being raised with a limiter.
     */
    fun linear(gainDb: Float?): Float = if (gainDb == null || gainDb >= 0f) 1f else 10f.pow(gainDb / 20f).coerceIn(0.05f, 1f)
}

/**
 * Lock-free, allocation-free live audio spectrum snapshot fed directly from decoded PCM
 * buffers inside [NormalizingAudioSink] (works in both debug and release with no extra permissions).
 */
internal object LiveAudioLevels {
    const val BAR_COUNT = 25
    private const val MAX_WINDOW = 256
    private const val MIN_ANALYSIS_INTERVAL_MS = 28L
    private const val STALE_MS = 450L

    // 25 distinct log-spaced spectrum bands from sub-bass (50 Hz) to treble/hi-hats (11 kHz).
    private val FREQUENCIES_HZ = floatArrayOf(
        50f, 68f, 90f, 120f, 160f, 215f, 285f, 380f, 500f, 660f, 880f, 1150f, 1500f,
        1950f, 2500f, 3200f, 4000f, 4900f, 5900f, 7000f, 8100f, 9200f, 10200f, 11200f, 12200f,
    )
    // Gentle treble boost compensates for natural 1/f music spectral roll-off so highs stay lively.
    private val BAND_GAIN = floatArrayOf(
        0.95f, 1.00f, 1.05f, 1.10f, 1.15f, 1.22f, 1.30f, 1.38f, 1.48f, 1.58f, 1.70f, 1.85f, 2.00f,
        2.15f, 2.30f, 2.50f, 2.70f, 2.95f, 3.20f, 3.45f, 3.70f, 3.95f, 4.20f, 4.45f, 4.70f,
    )
    private val scaledBars = AtomicIntegerArray(BAR_COUNT)
    @Volatile private var lastAnalyzedMs = 0L
    private val smoothedBars = FloatArray(BAR_COUNT)
    private val scratchMono = FloatArray(MAX_WINDOW)

    fun reset() {
        lastAnalyzedMs = 0L
        for (i in 0 until BAR_COUNT) {
            smoothedBars[i] = 0f
            scaledBars.set(i, 0)
        }
    }

    /** Copies the latest normalized bar levels (`0f..1f`) into [out], decaying to zero when stale. */
    fun readInto(out: FloatArray, active: Boolean) {
        val count = min(out.size, BAR_COUNT)
        val now = android.os.SystemClock.elapsedRealtime()
        if (!active || now - lastAnalyzedMs > STALE_MS) {
            for (i in 0 until count) out[i] = 0f
            return
        }
        for (i in 0 until count) {
            out[i] = (scaledBars.get(i) / 1000f).coerceIn(0f, 1f)
        }
    }

    /** Reads a duplicate view of [buffer] without modifying its position or audio contents. */
    fun analyze(buffer: ByteBuffer, encoding: Int, sampleRateHz: Int, channelCount: Int) {
        if (channelCount <= 0 || sampleRateHz <= 0) return
        if (encoding != C.ENCODING_PCM_16BIT && encoding != C.ENCODING_PCM_FLOAT) return
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - lastAnalyzedMs < MIN_ANALYSIS_INTERVAL_MS) return

        val bytesPerSample = if (encoding == C.ENCODING_PCM_FLOAT) 4 else 2
        val frameBytes = bytesPerSample * channelCount
        val totalFrames = buffer.remaining() / frameBytes
        if (totalFrames < 64) return

        lastAnalyzedMs = now
        val windowFrames = min(totalFrames, MAX_WINDOW)
        val view = buffer.duplicate().order(ByteOrder.LITTLE_ENDIAN)
        val startPos = view.position()

        val denom = (windowFrames - 1).coerceAtLeast(1)
        val rate = sampleRateHz.toFloat()
        for (i in 0 until windowFrames) {
            val frameOffset = startPos + i * frameBytes
            val l = readSample(view, frameOffset, encoding)
            val r = if (channelCount >= 2) readSample(view, frameOffset + bytesPerSample, encoding) else l
            // Hann window prevents spectral leakage across neighboring frequency bands.
            val w = 0.5f * (1f - cos((2.0 * PI * i) / denom)).toFloat()
            scratchMono[i] = 0.5f * (l + r) * w
        }

        val nyquist = rate * 0.48f
        for (bar in 0 until BAR_COUNT) {
            val freq = FREQUENCIES_HZ[bar]
            val mag = if (freq < nyquist) {
                goertzelMagnitude(scratchMono, windowFrames, freq, rate)
            } else {
                0f
            }
            val boosted = (mag * BAND_GAIN[bar]).coerceAtLeast(0f)
            // Power compression gives clear dynamic range without washing bands together via wideband RMS.
            val perceptual = if (boosted <= 0.002f) 0f else boosted.pow(0.58f).coerceIn(0f, 1f)
            val prev = smoothedBars[bar]
            val next = prev + (perceptual - prev) * if (perceptual > prev) 0.72f else 0.25f
            smoothedBars[bar] = next
            scaledBars.set(bar, (next * 1000f).toInt().coerceIn(0, 1000))
        }
    }

    private fun readSample(view: ByteBuffer, offset: Int, encoding: Int): Float =
        if (encoding == C.ENCODING_PCM_FLOAT) {
            view.getFloat(offset).coerceIn(-1f, 1f)
        } else {
            view.getShort(offset) / 32768f
        }

    private fun goertzelMagnitude(samples: FloatArray, count: Int, targetHz: Float, sampleRateHz: Float): Float {
        val omega = (2.0 * PI * targetHz) / sampleRateHz
        val coeff = 2.0 * cos(omega)
        var q0: Double
        var q1 = 0.0
        var q2 = 0.0
        for (i in 0 until count) {
            q0 = coeff * q1 - q2 + samples[i]
            q2 = q1
            q1 = q0
        }
        val power = (q1 * q1 + q2 * q2 - q1 * q2 * coeff).coerceAtLeast(0.0)
        return (sqrt(power) / (count * 0.5)).toFloat()
    }
}

/**
 * Multiplies the player's volume by the current track's normalization factor. The factor is set from the
 * main thread and applied on the playback thread, where the sink's own calls arrive.
 */
@UnstableApi
internal class NormalizingAudioSink(sink: AudioSink) : ForwardingAudioSink(sink) {
    @Volatile var factor: Float = 1f
    private var volume = 1f
    private var applied = Float.NaN
    @Volatile private var inputEncoding: Int = androidx.media3.common.Format.NO_VALUE
    @Volatile private var inputSampleRateHz: Int = 0
    @Volatile private var inputChannels: Int = 0

    override fun setVolume(volume: Float) {
        this.volume = volume
        apply()
    }

    /** The PCM the decoder hands over, before LYRA's own stages touch it. */
    override fun configure(config: AudioSink.AudioSinkConfig) {
        val inputFormat = config.format
        inputEncoding = inputFormat.pcmEncoding
        inputSampleRateHz = inputFormat.sampleRate
        inputChannels = inputFormat.channelCount
        AudioPipeline.update {
            it.copy(
                decodedEncoding = inputFormat.pcmEncoding.takeIf { e -> e != androidx.media3.common.Format.NO_VALUE },
                decodedRateHz = inputFormat.sampleRate.takeIf { r -> r > 0 },
                decodedChannels = inputFormat.channelCount.takeIf { c -> c > 0 },
            )
        }
        super.configure(config)
    }

    override fun handleBuffer(buffer: ByteBuffer, presentationTimeUs: Long, encodedAccessUnitCount: Int): Boolean {
        if (factor != applied) apply()
        val enc = inputEncoding
        val rate = inputSampleRateHz
        val ch = inputChannels
        if (enc == C.ENCODING_PCM_16BIT || enc == C.ENCODING_PCM_FLOAT) {
            LiveAudioLevels.analyze(buffer, enc, rate, ch)
        }
        return super.handleBuffer(buffer, presentationTimeUs, encodedAccessUnitCount)
    }

    override fun flush() {
        LiveAudioLevels.reset()
        super.flush()
    }

    private fun apply() {
        val current = factor
        applied = current
        super.setVolume(volume * current)
    }
}
