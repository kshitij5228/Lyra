package app.lyra.music.playback

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import app.lyra.music.data.Music
import de.sciss.jump3r.mp3.BitStream
import de.sciss.jump3r.mp3.GainAnalysis
import de.sciss.jump3r.mp3.ID3Tag
import de.sciss.jump3r.mp3.Lame
import de.sciss.jump3r.mp3.MPEGMode
import de.sciss.jump3r.mp3.Presets
import de.sciss.jump3r.mp3.Quantize
import de.sciss.jump3r.mp3.QuantizePVT
import de.sciss.jump3r.mp3.Reservoir
import de.sciss.jump3r.mp3.Takehiro
import de.sciss.jump3r.mp3.VBRTag
import de.sciss.jump3r.mp3.Version
import de.sciss.jump3r.mpg.Common
import de.sciss.jump3r.mpg.Interface
import de.sciss.jump3r.mpg.MPGLib
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.nio.ByteOrder

/**
 * Decodes downloaded audio containers (M4A/AAC, WebM/Opus/Vorbis, etc.) via Android's
 * platform [MediaExtractor]/[MediaCodec] and encodes real MPEG-1 Layer III (`.mp3`) frames
 * using pure-Java LAME (`jump3r`), so exported songs open as audio rather than blank-screen video.
 */
internal object Mp3AudioTranscoder {

    suspend fun transcodeFileToMp3(
        inputFile: File,
        track: Music,
        output: OutputStream,
    ) {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(inputFile.absolutePath)
            val audioTrackIndex = (0 until extractor.trackCount).firstOrNull { index ->
                extractor.getTrackFormat(index).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: throw IOException("No audio track found in downloaded media.")

            extractor.selectTrack(audioTrackIndex)
            val format = extractor.getTrackFormat(audioTrackIndex)
            val mime = format.getString(MediaFormat.KEY_MIME)
                ?: throw IOException("Audio format MIME type is missing.")
            var sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channelCount = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)

            codec = MediaCodec.createDecoderByType(mime).apply {
                configure(format, null, null, 0)
                start()
            }

            val encoder = PcmToMp3StreamEncoder(
                sampleRate = sampleRate,
                channelCount = channelCount.coerceAtMost(2),
                track = track,
                output = output,
            )
            var encoderInitialized = false
            val bufferInfo = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            var activeEncoder = encoder

            try {
                while (!outputDone) {
                    currentCoroutineContext().ensureActive()
                    if (!inputDone) {
                        val inIndex = codec.dequeueInputBuffer(CODEC_TIMEOUT_US)
                        if (inIndex >= 0) {
                            val inBuffer = codec.getInputBuffer(inIndex)!!
                            val sampleSize = extractor.readSampleData(inBuffer, 0)
                            if (sampleSize < 0) {
                                codec.queueInputBuffer(inIndex, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                codec.queueInputBuffer(inIndex, 0, sampleSize, extractor.sampleTime, 0)
                                extractor.advance()
                            }
                        }
                    }

                    val outIndex = codec.dequeueOutputBuffer(bufferInfo, CODEC_TIMEOUT_US)
                    when {
                        outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            val outFormat = codec.outputFormat
                            val newRate = if (outFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                                outFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                            } else {
                                sampleRate
                            }
                            val newChannels = if (outFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                                outFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
                            } else {
                                channelCount
                            }
                            if (!encoderInitialized && (newRate != sampleRate || newChannels != channelCount)) {
                                sampleRate = newRate
                                channelCount = newChannels
                                activeEncoder.close(flush = false)
                                activeEncoder = PcmToMp3StreamEncoder(
                                    sampleRate = sampleRate,
                                    channelCount = channelCount.coerceAtMost(2),
                                    track = track,
                                    output = output,
                                )
                            }
                        }
                        outIndex >= 0 -> {
                            val outBuffer = codec.getOutputBuffer(outIndex)
                            if (outBuffer != null && bufferInfo.size > 0) {
                                outBuffer.position(bufferInfo.offset)
                                outBuffer.limit(bufferInfo.offset + bufferInfo.size)
                                val pcmBytes = ByteArray(bufferInfo.size)
                                outBuffer.get(pcmBytes)
                                encoderInitialized = true
                                activeEncoder.writePcm16Le(pcmBytes, channelCount)
                            }
                            codec.releaseOutputBuffer(outIndex, false)
                            if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                                outputDone = true
                            }
                        }
                    }
                }
                activeEncoder.finish()
            } finally {
                activeEncoder.close(flush = false)
            }
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }
    }

    internal class PcmToMp3StreamEncoder(
        sampleRate: Int,
        private val channelCount: Int,
        track: Music?,
        private val output: OutputStream,
        bitrateKbps: Int = DEFAULT_MP3_BITRATE_KBPS,
    ) {
        private val lame = Lame()
        private val gfp = run {
            val ga = GainAnalysis()
            val bs = BitStream()
            val p = Presets()
            val qupvt = QuantizePVT()
            val qu = Quantize()
            val vbr = VBRTag()
            val ver = Version()
            val id3 = ID3Tag()
            val rv = Reservoir()
            val tak = Takehiro()
            val mpg = MPGLib()
            val intf = Interface()
            val common = Common()

            lame.setModules(ga, bs, p, qupvt, qu, vbr, ver, id3, mpg)
            bs.setModules(ga, mpg, ver, vbr)
            id3.setModules(bs, ver)
            p.setModules(lame)
            qu.setModules(bs, rv, qupvt, tak)
            qupvt.setModules(tak, rv, lame.enc.psy)
            rv.setModules(bs)
            tak.setModules(qupvt)
            vbr.setModules(lame, bs, ver)
            mpg.setModules(intf, common)
            intf.setModules(vbr, common)

            val flags = lame.lame_init()
            val outChannels = if (channelCount <= 1) 1 else 2
            flags.num_channels = outChannels
            flags.in_samplerate = sampleRate
            flags.mode = if (outChannels == 1) MPEGMode.MONO else MPEGMode.JOINT_STEREO
            flags.brate = bitrateKbps
            flags.quality = 2
            flags.findReplayGain = false
            flags.bWriteVbrTag = false

            id3.id3tag_init(flags)
            id3.id3tag_add_v2(flags)
            track?.title?.takeIf(String::isNotBlank)?.let { id3.id3tag_set_title(flags, it) }
            track?.subtitle?.takeIf(String::isNotBlank)?.let { id3.id3tag_set_artist(flags, it) }
            track?.album?.takeIf(String::isNotBlank)?.let { id3.id3tag_set_album(flags, it) }
            flags.write_id3tag_automatic = true

            val initRc = lame.lame_init_params(flags)
            if (initRc < 0) {
                lame.lame_close(flags)
                throw IOException("Failed to initialize MP3 encoder (code=$initRc).")
            }
            flags
        }

        private var closed = false
        private var mp3Buffer = ByteArray(16 * 1024)

        fun writePcm16Le(pcmBytes: ByteArray, sourceChannels: Int = channelCount) {
            if (closed || pcmBytes.isEmpty()) return
            val srcCh = sourceChannels.coerceAtLeast(1)
            val bytesPerFrame = srcCh * 2
            val frameCount = pcmBytes.size / bytesPerFrame
            if (frameCount <= 0) return

            val left = IntArray(frameCount)
            val right = if (gfp.num_channels == 1) IntArray(frameCount) else IntArray(frameCount)
            val isLittleEndian = ByteOrder.nativeOrder() == ByteOrder.LITTLE_ENDIAN || true
            check(isLittleEndian)

            var byteOffset = 0
            for (frame in 0 until frameCount) {
                val lLow = pcmBytes[byteOffset].toInt() and 0xFF
                val lHigh = pcmBytes[byteOffset + 1].toInt()
                val lSample = ((lHigh shl 8) or lLow) shl 16
                left[frame] = lSample
                if (srcCh >= 2) {
                    val rLow = pcmBytes[byteOffset + 2].toInt() and 0xFF
                    val rHigh = pcmBytes[byteOffset + 3].toInt()
                    right[frame] = ((rHigh shl 8) or rLow) shl 16
                } else {
                    right[frame] = lSample
                }
                byteOffset += bytesPerFrame
            }

            val requiredMp3Size = (frameCount * 1.25 + 7200).toInt()
            if (mp3Buffer.size < requiredMp3Size) {
                mp3Buffer = ByteArray(requiredMp3Size)
            }
            val encoded = lame.lame_encode_buffer_int(gfp, left, right, frameCount, mp3Buffer, 0, mp3Buffer.size)
            if (encoded < 0) {
                throw IOException("MP3 encoding failed (code=$encoded).")
            }
            if (encoded > 0) {
                output.write(mp3Buffer, 0, encoded)
            }
        }

        fun finish() {
            if (closed) return
            val flushed = lame.lame_encode_flush(gfp, mp3Buffer, 0, mp3Buffer.size)
            if (flushed > 0) {
                output.write(mp3Buffer, 0, flushed)
            }
            output.flush()
            close(flush = false)
        }

        fun close(@Suppress("UNUSED_PARAMETER") flush: Boolean = false) {
            if (closed) return
            closed = true
            runCatching { lame.lame_close(gfp) }
        }
    }

    private const val CODEC_TIMEOUT_US = 10_000L
    private const val DEFAULT_MP3_BITRATE_KBPS = 192
}
