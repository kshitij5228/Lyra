package app.lyra.music.playback

import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.offline.Download
import app.lyra.music.data.Music
import app.lyra.music.data.MusicKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

@androidx.annotation.OptIn(UnstableApi::class)
class AudioExportAndDownloadCenterTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @After
    fun tearDown() {
        DownloadCenter.clearFailureStateForTest()
    }

    @Test
    fun `exportTracks writes all tracks with sanitized names extensions and closes sources`() = runBlocking {
        val tracks = listOf(
            Music("ytm:track:1", "Track:One/Alpha?", "Artist*1", MusicKind.Track),
            Music("ytm:track:2", "Second Track", "Artist 2", MusicKind.Track),
        )
        val payloads = mapOf(
            "ytm:track:1" to ("audio/mp4; codecs=\"mp4a.40.2\"" to "first-payload".toByteArray()),
            "ytm:track:2" to ("audio/webm" to "second-payload".toByteArray()),
        )
        val outputs = linkedMapOf<String, ByteArrayOutputStream>()
        val createdDocs = mutableListOf<Pair<String, String>>()
        val closedCount = AtomicInteger(0)

        val count = AudioExportTransfer.exportTracks(
            tracks = tracks,
            ioDispatcher = Dispatchers.Unconfined,
            openSource = { track ->
                val (mime, bytes) = payloads.getValue(track.id)
                var offset = 0
                AudioExportTransfer.ExportTrackSource(
                    length = bytes.size.toLong(),
                    resolvedMimeType = mime,
                    read = { buffer, dstOffset, len ->
                        if (offset >= bytes.size) {
                            C.RESULT_END_OF_INPUT
                        } else {
                            val toCopy = minOf(len, bytes.size - offset)
                            System.arraycopy(bytes, offset, buffer, dstOffset, toCopy)
                            offset += toCopy
                            toCopy
                        }
                    },
                    close = { closedCount.incrementAndGet() },
                )
            },
            createDocument = { mimeType, displayName ->
                createdDocs += mimeType to displayName
                displayName
            },
            openOutputStream = { key ->
                ByteArrayOutputStream().also { outputs[key] = it }
            },
            deleteDocument = { key -> outputs.remove(key) },
        )

        assertEquals(2, count)
        assertEquals(2, closedCount.get())
        assertEquals("audio/mp4" to "Track_One_Alpha_ - Artist_1.m4a", createdDocs[0])
        assertEquals("audio/webm" to "2. Second Track - Artist 2.webm", createdDocs[1])
        assertArrayEquals("first-payload".toByteArray(), outputs.getValue("Track_One_Alpha_ - Artist_1.m4a").toByteArray())
        assertArrayEquals("second-payload".toByteArray(), outputs.getValue("2. Second Track - Artist 2.webm").toByteArray())
    }

    @Test
    fun `exportTracks deletes partial output and closes source on truncated write or failure`() = runBlocking {
        val track = Music("ytm:track:trunc", "Broken", "Artist", MusicKind.Track)
        val deleted = mutableListOf<String>()
        val closed = AtomicBoolean(false)

        var error: Throwable? = null
        try {
            AudioExportTransfer.exportTracks(
                tracks = listOf(track),
                ioDispatcher = Dispatchers.Unconfined,
                openSource = {
                    val bytes = "short".toByteArray()
                    var offset = 0
                    AudioExportTransfer.ExportTrackSource(
                        length = 1_000L, // Expected length > actual bytes read -> must fail with EOFException
                        resolvedMimeType = "audio/mpeg",
                        read = { buffer, dstOffset, len ->
                            if (offset >= bytes.size) C.RESULT_END_OF_INPUT
                            else {
                                val toCopy = minOf(len, bytes.size - offset)
                                System.arraycopy(bytes, offset, buffer, dstOffset, toCopy)
                                offset += toCopy
                                toCopy
                            }
                        },
                        close = { closed.set(true) },
                    )
                },
                createDocument = { _, displayName -> displayName },
                openOutputStream = { ByteArrayOutputStream() },
                deleteDocument = { deleted += it },
            )
        } catch (t: Throwable) {
            error = t
        }

        assertTrue(error is EOFException)
        assertEquals(listOf("Broken - Artist.mp3"), deleted)
        assertTrue(closed.get())
    }

    @Test
    fun `exportTracks propagates cancellation and cleans up partial document`() = runBlocking {
        val track = Music("ytm:track:cancel", "Cancelable", "Artist", MusicKind.Track)
        val deleted = mutableListOf<String>()
        val closed = AtomicBoolean(false)
        val started = CompletableDeferred<Unit>()

        val job = async(Dispatchers.Default) {
            AudioExportTransfer.exportTracks(
                tracks = listOf(track),
                ioDispatcher = Dispatchers.Default,
                openSource = {
                    AudioExportTransfer.ExportTrackSource(
                        length = -1L,
                        resolvedMimeType = "audio/ogg",
                        read = { buffer, dstOffset, _ ->
                            started.complete(Unit)
                            Thread.sleep(20)
                            buffer[dstOffset] = 1
                            1
                        },
                        close = { closed.set(true) },
                    )
                },
                createDocument = { _, displayName -> displayName },
                openOutputStream = { ByteArrayOutputStream() },
                deleteDocument = { deleted += it },
            )
        }

        withTimeout(1_000L) { started.await() }
        job.cancel()

        var thrown: Throwable? = null
        try {
            job.await()
        } catch (t: Throwable) {
            thrown = t
        }
        assertTrue(thrown is CancellationException)
        assertEquals(listOf("Cancelable - Artist.ogg"), deleted)
        assertTrue(closed.get())
    }

    @Test
    fun `exportTracks throws IOException if SAF document cannot be created or opened`() = runBlocking {
        val track = Music("ytm:track:io", "IOFail", "Artist", MusicKind.Track)
        val deleted = mutableListOf<String>()
        val closed = AtomicBoolean(false)

        var missingDocError: Throwable? = null
        try {
            AudioExportTransfer.exportTracks(
                tracks = listOf(track),
                ioDispatcher = Dispatchers.Unconfined,
                openSource = {
                    AudioExportTransfer.ExportTrackSource(
                        length = 4L,
                        resolvedMimeType = null,
                        read = { _, _, _ -> C.RESULT_END_OF_INPUT },
                        close = { closed.set(true) },
                    )
                },
                createDocument = { _, _ -> null },
                openOutputStream = { null },
                deleteDocument = { deleted += it },
            )
        } catch (t: Throwable) {
            missingDocError = t
        }
        assertTrue(missingDocError is IOException)
        assertTrue(closed.get())
        assertTrue(deleted.isEmpty())
    }

    @Test
    fun `DownloadCenter completion removes callback for completed track without affecting other downloads`() {
        var failedOne = 0
        var failedTwo = 0
        DownloadCenter.registerFailureCallbackForTest("track-1") { failedOne++ }
        DownloadCenter.registerFailureCallbackForTest("track-2") { failedTwo++ }

        assertTrue(DownloadCenter.hasFailureCallbackForTest("track-1"))
        assertTrue(DownloadCenter.hasFailureCallbackForTest("track-2"))

        // Completing track-1 must evict its callback immediately without invoking it,
        // while keeping track-2's failure callback registered and functional.
        DownloadCenter.onDownloadStateTransition("track-1", Download.STATE_COMPLETED)

        assertFalse(DownloadCenter.hasFailureCallbackForTest("track-1"))
        assertFalse(DownloadCenter.isTrackMarkedFailedForTest("track-1"))
        assertEquals(0, failedOne)
        assertTrue(DownloadCenter.hasFailureCallbackForTest("track-2"))

        // When track-2 subsequently fails, its callback runs once and is then cleared.
        DownloadCenter.onDownloadStateTransition("track-2", Download.STATE_FAILED)

        assertEquals(1, failedTwo)
        assertTrue(DownloadCenter.isTrackMarkedFailedForTest("track-2"))
        assertFalse(DownloadCenter.hasFailureCallbackForTest("track-2"))

        // Duplicate failure transitions must not re-invoke a removed callback.
        DownloadCenter.markTrackFailed("track-2")
        assertEquals(1, failedTwo)
    }

    @Test
    fun `PcmToMp3StreamEncoder produces valid ID3 and MPEG Layer III frames and exportTracks targets audio mpeg mp3`() = runBlocking {
        val pcmOut = ByteArrayOutputStream()
        val track = Music("ytm:track:mp3test", "Barsaat", "Banjaare", MusicKind.Track, album = "Single")
        val encoder = Mp3AudioTranscoder.PcmToMp3StreamEncoder(
            sampleRate = 44_100,
            channelCount = 2,
            track = track,
            output = pcmOut,
        )
        // 44100 * 2 ch * 2 bytes * 0.25s = 44100 bytes of 16-bit LE stereo PCM sine-like audio
        val pcm = ByteArray(44_100) { idx -> (idx % 127).toByte() }
        encoder.writePcm16Le(pcm, sourceChannels = 2)
        encoder.finish()

        val mp3Bytes = pcmOut.toByteArray()
        assertTrue("Encoded MP3 must be non-empty", mp3Bytes.size > 128)
        val hasId3Header = mp3Bytes.size >= 3 && mp3Bytes[0] == 'I'.code.toByte() && mp3Bytes[1] == 'D'.code.toByte() && mp3Bytes[2] == '3'.code.toByte()
        val hasMpegSync = (0 until mp3Bytes.size - 1).any { i ->
            (mp3Bytes[i].toInt() and 0xFF) == 0xFF && (mp3Bytes[i + 1].toInt() and 0xE0) == 0xE0
        }
        assertTrue("Expected ID3 header on exported MP3", hasId3Header)
        assertTrue("Expected MPEG audio frame sync header on exported MP3", hasMpegSync)

        // Verify exportTracks saves with MIME audio/mpeg and .mp3 filename when transcoding is enabled.
        val tempDir = tempFolder.newFolder("export-stage")
        val createdDocs = mutableListOf<Pair<String, String>>()
        val exported = AudioExportTransfer.exportTracks(
            tracks = listOf(track),
            ioDispatcher = Dispatchers.Unconfined,
            tempDir = tempDir,
            transcodeToMp3 = { _, t, dest ->
                val enc = Mp3AudioTranscoder.PcmToMp3StreamEncoder(44_100, 1, t, dest)
                enc.writePcm16Le(ByteArray(8_820), sourceChannels = 1)
                enc.finish()
            },
            openSource = {
                val payload = "fake-webm-opus".toByteArray()
                var offset = 0
                AudioExportTransfer.ExportTrackSource(
                    length = payload.size.toLong(),
                    resolvedMimeType = "audio/webm",
                    read = { buffer, dstOffset, len ->
                        if (offset >= payload.size) C.RESULT_END_OF_INPUT
                        else {
                            val toCopy = minOf(len, payload.size - offset)
                            System.arraycopy(payload, offset, buffer, dstOffset, toCopy)
                            offset += toCopy
                            toCopy
                        }
                    },
                    close = {},
                )
            },
            createDocument = { mime, name ->
                createdDocs += mime to name
                name
            },
            openOutputStream = { ByteArrayOutputStream() },
            deleteDocument = {},
        )
        assertEquals(1, exported)
        assertEquals("audio/mpeg" to "Barsaat - Banjaare.mp3", createdDocs.single())
        assertTrue("Temporary stage file must be deleted after export", tempDir.listFiles().isNullOrEmpty())
    }
}
