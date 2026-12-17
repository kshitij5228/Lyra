package app.lyra.music.playback

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import androidx.core.net.toUri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import app.lyra.music.data.Music
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.io.OutputStream

/**
 * Handles Storage Access Framework (SAF) audio export outside [DownloadCenter], streaming
 * resolved YouTube/Spotify-matched tracks and converting non-MP3 streams to real `.mp3`
 * (`audio/mpeg`) files in the user-selected folder.
 */
@UnstableApi
internal object AudioExportTransfer {
    internal class ExportTrackSource(
        val length: Long,
        val resolvedMimeType: String?,
        val read: (ByteArray, Int, Int) -> Int,
        val close: () -> Unit,
    )

    suspend fun exportToFolder(context: Context, tracks: List<Music>, treeUri: Uri): Int {
        val appContext = context.applicationContext
        val resolver = appContext.contentResolver
        val rootId = DocumentsContract.getTreeDocumentId(treeUri)
        val folderUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, rootId)
        val createdUris = hashMapOf<String, Uri>()

        return exportTracks(
            tracks = tracks,
            tempDir = appContext.cacheDir,
            transcodeToMp3 = { tempFile, track, destination ->
                Mp3AudioTranscoder.transcodeFileToMp3(tempFile, track, destination)
            },
            openSource = { track ->
                val address = YouTubeUris.of(track)
                    ?: throw IOException("This track has no downloadable source.")
                val source = YouTubeDataSource.Factory(context).createDataSource() as YouTubeDataSource
                try {
                    val length = source.open(DataSpec.Builder().setUri(address).build())
                    ExportTrackSource(
                        length = length,
                        resolvedMimeType = source.resolvedMimeType,
                        read = { buffer, offset, size -> source.read(buffer, offset, size) },
                        close = { source.close() },
                    )
                } catch (failure: Throwable) {
                    runCatching { source.close() }
                    throw failure
                }
            },
            createDocument = { mimeType, displayName ->
                val uri = DocumentsContract.createDocument(resolver, folderUri, mimeType, displayName)
                    ?: return@exportTracks null
                val key = uri.toString()
                createdUris[key] = uri
                key
            },
            openOutputStream = { key ->
                val uri = createdUris[key] ?: key.toUri()
                resolver.openOutputStream(uri, "w")
            },
            deleteDocument = { key ->
                val uri = createdUris.remove(key) ?: key.toUri()
                runCatching { DocumentsContract.deleteDocument(resolver, uri) }
            },
        )
    }

    internal suspend fun exportTracks(
        tracks: List<Music>,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
        tempDir: File? = null,
        transcodeToMp3: (suspend (File, Music, OutputStream) -> Unit)? = null,
        openSource: (Music) -> ExportTrackSource,
        createDocument: (mimeType: String, displayName: String) -> String?,
        openOutputStream: (String) -> OutputStream?,
        deleteDocument: (String) -> Unit,
    ): Int = withContext(ioDispatcher) {
        var exported = 0
        tracks.forEachIndexed { index, track ->
            currentCoroutineContext().ensureActive()
            val source = openSource(track)
            var outputHandle: String? = null
            var tempFile: File? = null
            try {
                val sourceMime = source.resolvedMimeType?.substringBefore(';')?.trim()?.lowercase()
                    ?.takeIf { it.startsWith("audio/") } ?: "application/octet-stream"
                val isAlreadyMp3 = sourceMime == "audio/mpeg" || sourceMime == "audio/mp3"
                val shouldConvertToMp3 = !isAlreadyMp3 && transcodeToMp3 != null && tempDir != null
                val targetMime = if (isAlreadyMp3 || shouldConvertToMp3) MP3_MIME_TYPE else sourceMime
                val displayName = exportedFileName(track, index, targetMime)

                if (shouldConvertToMp3) {
                    tempFile = File.createTempFile("lyra_export_", rawTempExtension(sourceMime), tempDir)
                    tempFile.outputStream().use { staged ->
                        copySourceToStream(source, staged)
                    }
                    outputHandle = createDocument(targetMime, displayName)
                        ?: throw IOException("The selected folder could not create an audio file.")
                    val sink = openOutputStream(outputHandle)
                        ?: throw IOException("The selected audio file could not be opened for writing.")
                    sink.use { destination ->
                        transcodeToMp3.invoke(tempFile, track, destination)
                    }
                } else {
                    outputHandle = createDocument(targetMime, displayName)
                        ?: throw IOException("The selected folder could not create an audio file.")
                    val sink = openOutputStream(outputHandle)
                        ?: throw IOException("The selected audio file could not be opened for writing.")
                    sink.use { destination ->
                        copySourceToStream(source, destination)
                    }
                }
                exported++
            } catch (failure: Throwable) {
                outputHandle?.let { handle -> runCatching { deleteDocument(handle) } }
                throw failure
            } finally {
                tempFile?.delete()
                source.close()
            }
        }
        exported
    }

    private suspend fun copySourceToStream(source: ExportTrackSource, destination: OutputStream) {
        var written = 0L
        val buffer = ByteArray(EXPORT_BUFFER_BYTES)
        while (true) {
            currentCoroutineContext().ensureActive()
            val read = source.read(buffer, 0, buffer.size)
            if (read == C.RESULT_END_OF_INPUT) break
            destination.write(buffer, 0, read)
            written += read
        }
        if (source.length >= 0L && written != source.length) {
            throw EOFException("The audio file was not fully written.")
        }
    }

    private fun rawTempExtension(mimeType: String): String = when (mimeType.lowercase()) {
        "audio/mp4", "audio/m4a", "audio/aac" -> ".m4a"
        "audio/webm" -> ".webm"
        "audio/ogg" -> ".ogg"
        "audio/opus" -> ".opus"
        else -> ".tmp"
    }

    internal fun exportedFileName(track: Music, index: Int, mimeType: String): String {
        val extension = when (mimeType.lowercase()) {
            MP3_MIME_TYPE, "audio/mp3" -> ".mp3"
            "audio/mp4", "audio/m4a", "audio/aac" -> ".m4a"
            "audio/webm" -> ".webm"
            "audio/ogg" -> ".ogg"
            "audio/opus" -> ".opus"
            else -> ".audio"
        }
        val label = listOf(track.title, track.subtitle)
            .filter(String::isNotBlank)
            .joinToString(" - ")
            .replace(Regex("[\\u0000-\\u001F<>:\"/\\\\|?*]"), "_")
            .trim(' ', '.')
            .take(120)
            .ifBlank { "LYRA audio ${index + 1}" }
        val ordinal = if (index == 0) "" else "${index + 1}. "
        return "$ordinal$label$extension"
    }

    private const val MP3_MIME_TYPE = "audio/mpeg"
    private const val EXPORT_BUFFER_BYTES = 64 * 1024
}
