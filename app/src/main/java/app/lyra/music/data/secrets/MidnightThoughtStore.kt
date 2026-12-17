package app.lyra.music.data.secrets

import android.content.Context
import androidx.compose.runtime.Immutable
import app.lyra.music.data.storage.AtomicFileStore
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONException
import org.json.JSONObject

@Immutable
data class MidnightThoughtNote(
    val content: String,
    val updatedAtMs: Long,
) {
    fun toJson(): JSONObject = JSONObject()
        .put(KEY_CONTENT, content)
        .put(KEY_UPDATED_AT_MS, updatedAtMs)

    companion object {
        private const val KEY_CONTENT = "content"
        private const val KEY_UPDATED_AT_MS = "updatedAtMs"

        fun fromJson(json: JSONObject): MidnightThoughtNote? {
            if (!json.has(KEY_CONTENT)) return null
            val raw = json.optString(KEY_CONTENT, "")
            val sanitized = clampMidnightThoughtText(raw)
            if (sanitized.isBlank()) return null
            val updatedAtMs = json.optLong(KEY_UPDATED_AT_MS, 0L).coerceAtLeast(0L)
            return MidnightThoughtNote(
                content = sanitized,
                updatedAtMs = updatedAtMs,
            )
        }
    }
}

const val MIDNIGHT_THOUGHT_MAX_CHARS = 280

internal fun clampMidnightThoughtText(input: String): String =
    input.take(MIDNIGHT_THOUGHT_MAX_CHARS)

internal fun remainingMidnightThoughtChars(input: String): Int =
    (MIDNIGHT_THOUGHT_MAX_CHARS - input.length).coerceAtLeast(0)

/**
 * Strictly local, offline storage for **The Midnight Thought** backed by [AtomicFileStore].
 *
 * Notes never leave the device; there is zero network sync, account linkage, or analytics.
 */
class MidnightThoughtStore private constructor(
    storageFile: File,
) {
    private val writeLock = Any()
    private val fileStore = AtomicFileStore(storageFile)
    private val mutable = MutableStateFlow(readInitial())
    val note: StateFlow<MidnightThoughtNote?> = mutable.asStateFlow()

    private constructor(context: Context) : this(
        File(File((context.applicationContext ?: context).filesDir, "storage"), FILE_NAME),
    )

    private fun readInitial(): MidnightThoughtNote? {
        val outcome = fileStore.readValidated(
            parser = ::decodeNote,
            encoder = { it.toJson().toString() },
        )
        return outcome.value
    }

    private fun decodeNote(raw: String): MidnightThoughtNote? = try {
        MidnightThoughtNote.fromJson(JSONObject(raw))
    } catch (_: JSONException) {
        null
    }

    /**
     * Saves or updates the local thought note clamped to [MIDNIGHT_THOUGHT_MAX_CHARS].
     * Blank input removes any stored note cleanly.
     */
    fun saveNote(
        rawText: String,
        nowMs: Long = System.currentTimeMillis(),
    ): MidnightThoughtNote? {
        val sanitized = clampMidnightThoughtText(rawText).trim()
        if (sanitized.isBlank()) {
            deleteNote()
            return null
        }
        val next = MidnightThoughtNote(
            content = sanitized,
            updatedAtMs = nowMs.coerceAtLeast(0L),
        )
        synchronized(writeLock) {
            mutable.value = next
            fileStore.enqueueLatestWrite { next.toJson().toString() }
        }
        return next
    }

    /** Deletes the stored local note permanently from memory and disk. */
    fun deleteNote() {
        synchronized(writeLock) {
            mutable.value = null
            fileStore.deleteAll()
        }
    }

    /** Blocks until any pending asynchronous disk write completes. */
    internal fun flush() = fileStore.flushPending()

    companion object {
        private const val FILE_NAME = "lyra-midnight-thought.json"

        @Volatile
        private var instance: MidnightThoughtStore? = null

        fun get(context: Context): MidnightThoughtStore = instance ?: synchronized(this) {
            instance ?: MidnightThoughtStore(context).also { instance = it }
        }

        internal fun createForTest(context: Context): MidnightThoughtStore = MidnightThoughtStore(context)

        internal fun createForStorageDir(storageDir: File): MidnightThoughtStore =
            MidnightThoughtStore(File(storageDir, FILE_NAME))
    }
}
