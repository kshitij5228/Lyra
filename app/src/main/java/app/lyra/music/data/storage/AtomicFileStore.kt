package app.lyra.music.data.storage

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.atomic.AtomicLong

/**
 * Coordinates non-blocking background commits for [AtomicFileStore] instances so Main-thread state
 * updates never stall on disk I/O while subsequent reads/closes still observe the latest snapshot.
 */
internal object PendingFileWrites {
    private val writer = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "lyra-store-writer").apply { isDaemon = true }
    }
    private val latestSeq = ConcurrentHashMap<String, AtomicLong>()
    private val inFlight = ConcurrentHashMap<String, Future<*>>()

    private fun keyFor(file: File): String =
        runCatching { file.canonicalPath }.getOrElse { file.absolutePath }

    fun invalidateQueued(file: File): Long {
        val key = keyFor(file)
        return latestSeq.computeIfAbsent(key) { AtomicLong() }.incrementAndGet()
    }

    fun enqueueLatest(
        file: File,
        serialize: () -> String,
        commit: (String) -> Unit,
    ) {
        val key = keyFor(file)
        val seqCounter = latestSeq.computeIfAbsent(key) { AtomicLong() }
        val seq = seqCounter.incrementAndGet()
        val future = writer.submit {
            if (seqCounter.get() != seq) return@submit
            val text = runCatching(serialize).getOrNull() ?: return@submit
            if (seqCounter.get() != seq) return@submit
            commit(text)
        }
        inFlight[key] = future
    }

    fun await(file: File) {
        val key = keyFor(file)
        val future = inFlight[key] ?: return
        runCatching { future.get() }
    }
}

/**
 * Crash-safe, locked text-file store backed by staging (`.tmp`) and rolling backup (`.bak`) files.
 *
 * Ensures that an interrupted write never truncates or destroys the previously committed state,
 * and allows self-healing recovery from `.bak` or a non-destructive legacy migration source.
 */
internal class AtomicFileStore(
    val primaryFile: File,
) {
    val backupFile: File = File(primaryFile.path + ".bak")
    private val tempFile: File = File(primaryFile.path + ".tmp")
    private val backupTempFile: File = File(primaryFile.path + ".bak.tmp")
    private val corruptFile: File = File(primaryFile.path + ".corrupt")
    private val ioLock = Any()

    enum class ReadSource {
        PRIMARY,
        BACKUP,
        LEGACY,
        EMPTY,
    }

    data class ReadOutcome<T>(
        val value: T?,
        val source: ReadSource,
        val primaryCorrupt: Boolean = false,
    )

    fun exists(): Boolean {
        PendingFileWrites.await(primaryFile)
        return synchronized(ioLock) { primaryFile.exists() || backupFile.exists() }
    }

    /**
     * Reads and validates persisted state cleanly.
     *
     * Resolution order:
     * 1. [primaryFile] if present and [parser] returns a non-null value.
     * 2. [backupFile] if [primaryFile] was absent/corrupt and [parser] validates the backup
     *    (also heals [primaryFile] from the recovered backup).
     * 3. Optional non-destructive [legacyProvider] when no valid primary/backup file exists yet;
     *    writes to [primaryFile] on success.
     */
    fun <T> readValidated(
        parser: (String) -> T?,
        legacyProvider: (() -> T?)? = null,
        encoder: ((T) -> String)? = null,
    ): ReadOutcome<T> {
        PendingFileWrites.await(primaryFile)
        return synchronized(ioLock) {
            var primaryCorrupt = false
            if (primaryFile.exists()) {
                val raw = runCatching { primaryFile.readText(Charsets.UTF_8) }.getOrNull()
                val parsed = raw?.let { runCatching { parser(it) }.getOrNull() }
                if (parsed != null) {
                    return@synchronized ReadOutcome(parsed, ReadSource.PRIMARY, primaryCorrupt = false)
                }
                primaryCorrupt = true
                quarantineCorruptPrimary()
            }

            if (backupFile.exists()) {
                val bakRaw = runCatching { backupFile.readText(Charsets.UTF_8) }.getOrNull()
                if (bakRaw != null) {
                    val parsedBak = runCatching { parser(bakRaw) }.getOrNull()
                    if (parsedBak != null) {
                        runCatching { writeTextUnlocked(bakRaw, rotateBackup = false) }
                        return@synchronized ReadOutcome(parsedBak, ReadSource.BACKUP, primaryCorrupt = primaryCorrupt)
                    }
                }
            }

            if (legacyProvider != null && !primaryCorrupt) {
                val legacyValue = runCatching { legacyProvider() }.getOrNull()
                if (legacyValue != null) {
                    if (encoder != null) {
                        runCatching { writeTextUnlocked(encoder(legacyValue), rotateBackup = false) }
                    }
                    return@synchronized ReadOutcome(legacyValue, ReadSource.LEGACY, primaryCorrupt = false)
                }
            }

            ReadOutcome(null, ReadSource.EMPTY, primaryCorrupt = primaryCorrupt)
        }
    }

    /** Atomically commits [text] to [primaryFile], preserving the previous valid copy at [backupFile]. */
    fun writeText(text: String): Boolean {
        PendingFileWrites.invalidateQueued(primaryFile)
        PendingFileWrites.await(primaryFile)
        return synchronized(ioLock) {
            writeTextUnlocked(text, rotateBackup = true)
        }
    }

    /** Serializes [serialize] and atomically writes the newest pending snapshot on a background thread. */
    fun enqueueLatestWrite(serialize: () -> String) {
        PendingFileWrites.enqueueLatest(primaryFile, serialize) { text ->
            synchronized(ioLock) {
                writeTextUnlocked(text, rotateBackup = true)
            }
        }
    }

    fun flushPending() {
        PendingFileWrites.await(primaryFile)
    }

    fun deleteAll() {
        PendingFileWrites.invalidateQueued(primaryFile)
        PendingFileWrites.await(primaryFile)
        synchronized(ioLock) {
            tempFile.delete()
            backupTempFile.delete()
            backupFile.delete()
            primaryFile.delete()
        }
    }

    private fun writeTextUnlocked(text: String, rotateBackup: Boolean): Boolean {
        return try {
            primaryFile.parentFile?.mkdirs()
            val bytes = text.toByteArray(Charsets.UTF_8)
            FileOutputStream(tempFile).use { stream ->
                stream.write(bytes)
                stream.flush()
                runCatching { stream.fd.sync() }
            }

            if (rotateBackup && primaryFile.exists() && primaryFile.length() > 0L) {
                runCatching {
                    Files.copy(primaryFile.toPath(), backupTempFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
                    replaceFile(backupTempFile, backupFile)
                }.onFailure {
                    backupTempFile.delete()
                }
            }

            replaceFile(tempFile, primaryFile)
            true
        } catch (_: IOException) {
            tempFile.delete()
            false
        }
    }

    private fun quarantineCorruptPrimary() {
        if (!primaryFile.exists() || primaryFile.length() == 0L || primaryFile.length() > MAX_QUARANTINE_BYTES) return
        runCatching {
            Files.copy(primaryFile.toPath(), corruptFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    private fun replaceFile(source: File, target: File) {
        try {
            Files.move(
                source.toPath(),
                target.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE,
            )
        } catch (_: AtomicMoveNotSupportedException) {
            try {
                Files.move(source.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            } catch (_: IOException) {
                if (target.exists()) target.delete()
                if (!source.renameTo(target)) {
                    throw IOException("Failed to replace ${target.path}")
                }
            }
        } catch (_: IOException) {
            if (target.exists()) target.delete()
            if (!source.renameTo(target)) {
                throw IOException("Failed to move ${source.path} to ${target.path}")
            }
        }
    }

    private companion object {
        const val MAX_QUARANTINE_BYTES = 4L * 1024L * 1024L
    }
}
