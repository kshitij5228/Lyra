package app.lyra.music.data

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import androidx.core.content.edit
import androidx.core.net.toUri
import app.lyra.music.data.diagnostics.DiagnosticLog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.ByteArrayOutputStream

/**
 * Keeps a full `lyra-backup.json` copy (from [BackupManager]) inside a user-selected
 * Storage Access Framework (SAF) folder (for example, `Documents/LYRA`).
 *
 * Files in a SAF folder survive app uninstalls and work across debug and release builds
 * without broad storage permissions. Credentials, tokens, and downloaded audio are never included.
 */
class HistoryExternalBackup(context: Context) {
    private val appContext = context.applicationContext ?: context
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val mutableFolderUri = MutableStateFlow(
        prefs.getString(KEY_FOLDER_URI, null)?.takeIf { it.isNotBlank() }?.toUri(),
    )
    val folderUri: StateFlow<Uri?> = mutableFolderUri.asStateFlow()

    fun setFolder(uri: Uri) {
        mutableFolderUri.value = uri
        prefs.edit { putString(KEY_FOLDER_URI, uri.toString()) }
    }

    fun clearFolder() {
        mutableFolderUri.value = null
        prefs.edit { remove(KEY_FOLDER_URI) }
    }

    /** Readable short label for the chosen folder, e.g. `Documents/LYRA`. */
    fun displayFolderName(uri: Uri? = mutableFolderUri.value): String {
        if (uri == null) return ""
        val docId = runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrNull().orEmpty()
        return docId.substringAfter(':', docId).ifBlank { uri.lastPathSegment.orEmpty() }
    }

    /** Writes [jsonContent] to `lyra-backup.json` inside the configured SAF folder. */
    fun saveSnapshot(jsonContent: String, targetTreeUri: Uri? = mutableFolderUri.value): Boolean =
        writeFile(BACKUP_FILE_NAME, JSON_MIME_TYPE, jsonContent, targetTreeUri)

    /** Reads `lyra-backup.json` from the configured SAF folder, or `null` if missing/unreadable. */
    fun readBackupJson(targetTreeUri: Uri? = mutableFolderUri.value): String? =
        readFileText(BACKUP_FILE_NAME, targetTreeUri)

    /** Reads legacy `lyra-listening-history.jsonl` if present (migration fallback). */
    fun readLines(targetTreeUri: Uri? = mutableFolderUri.value): List<String>? =
        readFileText(LEGACY_HISTORY_FILE_NAME, targetTreeUri)
            ?.lineSequence()
            ?.filter(String::isNotBlank)
            ?.toList()

    private fun writeFile(
        fileName: String,
        mimeType: String,
        content: String,
        targetTreeUri: Uri?,
    ): Boolean {
        val treeUri = targetTreeUri ?: return false
        if (content.isBlank()) return false
        return runCatching {
            val resolver = appContext.contentResolver
            val rootId = DocumentsContract.getTreeDocumentId(treeUri)
            val folderDocUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, rootId)
            val existing = findDocumentUri(resolver, treeUri, rootId, fileName)
            val targetDoc = existing ?: DocumentsContract.createDocument(
                resolver,
                folderDocUri,
                mimeType,
                fileName,
            ) ?: return false

            val out = resolver.openOutputStream(targetDoc, "wt")
                ?: resolver.openOutputStream(targetDoc)
                ?: return false
            out.use { stream ->
                stream.write(content.toByteArray(Charsets.UTF_8))
                stream.flush()
            }
            true
        }.onFailure { error ->
            runCatching {
                DiagnosticLog.record(
                    "auto-backup",
                    "failed to write $fileName (${error.javaClass.simpleName})",
                    DiagnosticLog.Level.WARNING,
                )
            }
        }.getOrDefault(false)
    }

    private fun readFileText(fileName: String, targetTreeUri: Uri?): String? {
        val treeUri = targetTreeUri ?: return null
        return runCatching {
            val resolver = appContext.contentResolver
            val rootId = DocumentsContract.getTreeDocumentId(treeUri)
            val docUri = findDocumentUri(resolver, treeUri, rootId, fileName) ?: return null
            val input = resolver.openInputStream(docUri) ?: return null
            input.use { stream ->
                val out = ByteArrayOutputStream()
                val buffer = ByteArray(8 * 1024)
                var total = 0
                while (true) {
                    val read = stream.read(buffer)
                    if (read <= 0) break
                    total += read
                    if (total > MAX_READ_BYTES) return null
                    out.write(buffer, 0, read)
                }
                out.toString(Charsets.UTF_8.name())
            }
        }.onFailure { error ->
            runCatching {
                DiagnosticLog.record(
                    "auto-backup",
                    "failed to read $fileName (${error.javaClass.simpleName})",
                    DiagnosticLog.Level.WARNING,
                )
            }
        }.getOrNull()
    }

    private fun findDocumentUri(
        resolver: ContentResolver,
        treeUri: Uri,
        rootId: String,
        targetName: String,
    ): Uri? {
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, rootId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
        )
        resolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
            val idIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            val nameIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            if (idIdx < 0 || nameIdx < 0) return null
            while (cursor.moveToNext()) {
                val name = cursor.getString(nameIdx) ?: continue
                if (name.equals(targetName, ignoreCase = true)) {
                    val docId = cursor.getString(idIdx) ?: continue
                    return DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                }
            }
        }
        return null
    }

    companion object {
        const val BACKUP_FILE_NAME = "lyra-backup.json"
        const val LEGACY_HISTORY_FILE_NAME = "lyra-listening-history.jsonl"
        private const val JSON_MIME_TYPE = "application/json"
        private const val PREFS_NAME = "history_external_backup"
        private const val KEY_FOLDER_URI = "folder_uri"
        private const val MAX_READ_BYTES = 16 * 1024 * 1024
    }
}
