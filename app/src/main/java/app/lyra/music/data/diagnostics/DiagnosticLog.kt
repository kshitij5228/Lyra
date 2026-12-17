package app.lyra.music.data.diagnostics

import android.content.Context
import android.util.AtomicFile
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Recent app events, kept on device for an optional user-exported diagnostic report.
 */
object DiagnosticLog {
    private const val MAX_ENTRIES = 300
    private const val MAX_FILE_BYTES = 256 * 1024
    private val entries = ArrayDeque<String>()
    private val writer = Executors.newSingleThreadScheduledExecutor { Thread(it, "lyra-diagnostics").apply { isDaemon = true } }
    private val writeScheduled = AtomicBoolean()
    private val crashHandlerInstalled = AtomicBoolean()
    @Volatile private var file: File? = null
    @Volatile private var loadedFromDisk = false
    private val format = SimpleDateFormat("yyyy-MM-dd HH:mm:ss'Z'", Locale.ROOT).apply { timeZone = TimeZone.getTimeZone("UTC") }

    /** Stores target path without blocking the caller on disk I/O so crash recording always has a file. */
    fun prepare(context: Context) {
        if (file == null) {
            file = File(context.applicationContext.noBackupFilesDir, "diagnostics.log")
        }
    }

    fun init(context: Context) {
        prepare(context)
        if (loadedFromDisk) return
        val target = file ?: File(context.applicationContext.noBackupFilesDir, "diagnostics.log")
        synchronized(entries) {
            if (loadedFromDisk) return
            val stored = runCatching { target.readLines() }.getOrDefault(emptyList()).map(::scrub)
            val merged = stored.takeLast(MAX_ENTRIES) + entries
            entries.clear()
            merged.takeLast(MAX_ENTRIES).forEach(entries::addLast)
            file = target
            loadedFromDisk = true
        }
        scheduleWrite()
    }

    enum class Level { DEBUG, INFO, WARNING, ERROR }

    fun record(area: String, message: String, level: Level = Level.INFO) {
        val line = makeLine(level, area, message, 300)
        runCatching { logcat(level, line) } // Not available in JVM unit tests.
        synchronized(entries) {
            entries.addLast(line)
            while (entries.size > MAX_ENTRIES) entries.removeFirst()
        }
        scheduleWrite()
    }

    /** Records only stable technical facts from an exception; exception messages are untrusted input. */
    fun recordFailure(area: String, error: Throwable, statusCode: Int? = null, level: Level = Level.WARNING) {
        val chain = generateSequence(error) { it.cause }.take(4).map { it.javaClass.simpleName }.distinct().joinToString("->")
        val status = statusCode?.takeIf { it in 100..599 }?.let { " status=$it" }.orEmpty()
        record(area, "failure=$chain$status", level)
    }

    /** Like [record], written to disk before returning: the process may be about to end. */
    fun recordNow(area: String, message: String, limit: Int = 300, level: Level = Level.ERROR) {
        val line = makeLine(level, area, message, limit)
        runCatching { logcat(level, line) }
        synchronized(entries) {
            entries.addLast(line)
            while (entries.size > MAX_ENTRIES) entries.removeFirst()
        }
        val target = file ?: return
        runCatching { writeBounded(target) }
    }

    /**
     * Uncaught exceptions go to the report with the top of their stack (class and method names only),
     * and the process exits as usual afterwards.
     */
    fun catchCrashes() {
        if (!crashHandlerInstalled.compareAndSet(false, true)) return
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching {
                val chain = generateSequence(error) { it.cause }.take(4).joinToString(" <- ") { cause ->
                    val frames = cause.stackTrace.take(6).joinToString(" ") { "${it.className.substringAfterLast('.')}.${it.methodName}:${it.lineNumber}" }
                    "${cause.javaClass.name} at $frames"
                }
                recordNow("crash", "thread=${thread.name} $chain", limit = 2000)
            }
            previous?.uncaughtException(thread, error)
        }
    }

    /** Native crashes and ANRs of earlier runs, as Android kept them, once each. */
    fun recordPastExits(context: Context) {
        if (android.os.Build.VERSION.SDK_INT < 30) return
        runCatching {
            val manager = context.getSystemService(android.app.ActivityManager::class.java)
            val preferences = context.getSharedPreferences("diagnostics", Context.MODE_PRIVATE)
            val seen = preferences.getLong("last_exit", 0L)
            val exits = manager.getHistoricalProcessExitReasons(context.packageName, 0, 5)
                .filter { it.timestamp > seen && it.reason in setOf(
                    android.app.ApplicationExitInfo.REASON_CRASH_NATIVE, android.app.ApplicationExitInfo.REASON_ANR,
                    android.app.ApplicationExitInfo.REASON_CRASH, android.app.ApplicationExitInfo.REASON_INITIALIZATION_FAILURE,
                ) }
            exits.sortedBy { it.timestamp }.forEach { exit ->
                val kind = when (exit.reason) {
                    android.app.ApplicationExitInfo.REASON_CRASH_NATIVE -> "native-crash"
                    android.app.ApplicationExitInfo.REASON_ANR -> "anr"
                    android.app.ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "init-failure"
                    else -> "crash"
                }
                val at = synchronized(format) { format.format(Date(exit.timestamp)) }
                record("exit", "$kind at=$at status=${exit.status}", Level.WARNING)
            }
            exits.maxOfOrNull { it.timestamp }?.let { latest -> preferences.edit().putLong("last_exit", latest).apply() }
        }
    }

    /** Sanitize at the logging boundary so callers cannot persist credentials or private URLs. */
    private fun makeLine(level: Level, area: String, message: String, limit: Int): String {
        val safeArea = area.replace(Regex("[^A-Za-z0-9_.-]"), "_").take(48)
        val safeMessage = scrub(message).replace(Regex("[\\r\\n\\t]+"), " ").take(limit.coerceIn(0, 2000))
        return "${synchronized(format) { format.format(Date()) }} ${level.name} $safeArea $safeMessage"
    }

    internal fun sanitizeForReport(text: String): String = scrub(text)

    private fun scrub(text: String): String = text
        .replace(URL_REGEX, "<url>")
        .replace(QUERY_SECRET_REGEX, "$1<redacted>")
        .replace(BRACKETED_IPV6_REGEX, "<ip>")
        .replace(FULL_IPV6_REGEX, "<ip>")
        .replace(COMPRESSED_IPV6_REGEX, "<ip>")
        .replace(IPV4_REGEX, "<ip>")
        .replace(JAM_ROOM_PATH_REGEX, "$1<room-code>")
        .replace(JAM_CONTEXT_ROOM_CODE_REGEX, "$1 <room-code>")
        .replace(STANDALONE_JAM_CODE_REGEX, "<room-code>")
        .replace(CODE_ASSIGNMENT_REGEX, "$1<redacted>")
        .replace(BEARER_BASIC_REGEX, "$1 <redacted>")
        .replace(KEY_VALUE_SECRET_REGEX, "$1$2<redacted>")
        .replace(ASSIGNED_SHORT_SECRET_REGEX, "$1$2<redacted>")
        .replace(EMAIL_REGEX, "<email>")
        .replace(CONTENT_ID_REGEX, "<content-id>")
        .replace(VIDEO_ID_REGEX, "<video-id>")
        .replace(WINDOWS_OR_ROOT_PATH_REGEX, "<path>")
        .replace(KNOWN_LINUX_ROOT_PATH_REGEX, "<path>")
        .replace(JWT_REGEX, "<token>")
        .replace(UUID_REGEX, "<identifier>")
        .replace(LONG_HEX_REGEX, "<hex>")

    private val URL_REGEX = Regex("(?i)\\b(?:https?|wss?|lyrajam)://[^\\s\"'<>()]+")
    private val QUERY_SECRET_REGEX = Regex(
        "(?i)([?&](?:token|ticket|secret|ws[_-]?ticket|join[_-]?secret|auth|authorization|access[_-]?token|refresh[_-]?token|participant[_-]?token|pin|tls[_-]?pin|key|api[_-]?key|signature|sig|password|session|c|room[_-]?code|h|host|s|n)=)([^&\\s\"'<>]+)",
    )
    private val BRACKETED_IPV6_REGEX = Regex("\\[[0-9a-fA-F:]*:[0-9a-fA-F:]*:[0-9a-fA-F:.]*(?:%[A-Za-z0-9_.-]+)?](?::\\d{1,5})?")
    private val FULL_IPV6_REGEX = Regex("(?<![0-9a-fA-F:])(?:[0-9a-fA-F]{1,4}:){7}[0-9a-fA-F]{1,4}(?:%[A-Za-z0-9_.-]+)?(?![0-9a-fA-F:])")
    private val COMPRESSED_IPV6_REGEX = Regex(
        "(?<![0-9a-fA-F:])(?:(?:[0-9a-fA-F]{1,4}:){1,7}:|(?:[0-9a-fA-F]{1,4}:){1,6}:[0-9a-fA-F]{1,4}|(?:[0-9a-fA-F]{1,4}:){0,5}:(?:[0-9a-fA-F]{1,4}:){0,5}(?:\\d{1,3}\\.){3}\\d{1,3}|::(?:[0-9a-fA-F]{1,4}:){1,5}[0-9a-fA-F]{1,4}|::[0-9a-fA-F]{1,4}|::1)(?:%[A-Za-z0-9_.-]+)?(?![0-9a-fA-F:])",
    )
    private val IPV4_REGEX = Regex(
        "(?<![\\d.])(?:(?:25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)\\.){3}(?:25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)(?::\\d{1,5})?(?![\\d.])",
    )
    private val JAM_ROOM_PATH_REGEX = Regex("(?i)(/rooms/)([A-Za-z0-9]{4,12})(?=/|\\b|\\s|\\?|$)")
    private val JAM_CONTEXT_ROOM_CODE_REGEX = Regex(
        "(?i)\\b((?:local\\s+)?jam\\s+room|jam|room)\\b(?:\\s+code)?\\s+[\"']?(?-i:(?:[A-HJ-NP-Z2-9]{6}|(?=[a-hj-np-zA-HJ-NP-Z2-9]*\\d)(?=[a-hj-np-zA-HJ-NP-Z2-9]*[a-hj-np-zA-HJ-NP-Z])[a-hj-np-zA-HJ-NP-Z2-9]{6}))[\"']?(?![A-Za-z0-9_-])",
    )
    private val STANDALONE_JAM_CODE_REGEX = Regex(
        "(?<![A-Za-z0-9_-])(?=[A-HJ-NP-Z2-9]*\\d)(?=[A-HJ-NP-Z2-9]*[A-HJ-NP-Z])(?!(?:SHA256|SHA384|SHA512|BASE64|PKCS12)\\b)[A-HJ-NP-Z2-9]{6}(?![A-Za-z0-9_-])",
    )
    private val CODE_ASSIGNMENT_REGEX = Regex(
        "(?i)\\b(code\\s*[:=]\\s*)[\"']?(?=[A-Za-z0-9]*[A-Za-z])[A-Za-z0-9]{4,12}[\"']?(?![A-Za-z0-9_-])",
    )
    private val BEARER_BASIC_REGEX = Regex("(?i)\\b(bearer|basic)\\s+[A-Za-z0-9._~+/=-]+")
    private val KEY_VALUE_SECRET_REGEX = Regex(
        "(?i)\\b(authorization|cookie|set-cookie|(?:access|refresh|id|participant|session|ws)[_-]?(?:token|ticket)|ws[_-]?ticket|password|(?:client|join|api)[_-]?secret|api[_-]?key|tls[_-]?pin|account(?:[_-]?(?:id|name))?|user(?:[_-]?(?:name|id))?|spotify[_-]?user|track(?:[_-]?(?:title|name|id))?|artist(?:[_-]?(?:name|id))?|album(?:[_-]?(?:name|id))?|media[_-]?id|video[_-]?id|playlist(?:[_-]?(?:name|id))?|addon(?:[_-]?(?:name|query))?|credential|participant(?:[_-]?(?:id|name|token))?|device[_-]?id|host[_-]?name|display[_-]?name|room[_-]?code|jam[_-]?code|active[_-]?room[_-]?code|room[_-]?id)([\"']?\\s*[:=]\\s*|[\"']?\\s+)(\"[^\"]*\"|'[^']*'|[^\\s,;}\\]]+)",
    )
    private val ASSIGNED_SHORT_SECRET_REGEX = Regex(
        "(?i)\\b(pin|ticket|secret|token|session|room)([\"']?\\s*[:=]\\s*)(\"[^\"]*\"|'[^']*'|[^\\s,;}\\]]+)",
    )
    private val EMAIL_REGEX = Regex("(?i)[\\w.+-]+@[\\w.-]+\\.[A-Z]{2,}")
    private val CONTENT_ID_REGEX = Regex("(?i)(spotify|ytm):[a-z]+:[^\\s,;]+")
    private val VIDEO_ID_REGEX = Regex("(?i)(?:youtube\\.com/watch\\?[^\\s]*?v=|youtu\\.be/)[A-Za-z0-9_-]{6,}")
    private val WINDOWS_OR_ROOT_PATH_REGEX = Regex("(?i)(?:[A-Z]:\\\\|(?<![A-Za-z0-9._-])/)(?:[^\\s\"']+\\\\)*[^\\s\"']+")
    private val KNOWN_LINUX_ROOT_PATH_REGEX = Regex("(?i)/(?:data/user|storage/emulated|home)/[^\\s,;\"']+")
    private val JWT_REGEX = Regex("(?i)\\beyJ[A-Za-z0-9_-]{8,}\\.[A-Za-z0-9_-]{8,}\\.[A-Za-z0-9_-]{8,}\\b")
    private val UUID_REGEX = Regex("\\b[0-9a-fA-F]{8}-[0-9a-fA-F-]{27,}\\b")
    private val LONG_HEX_REGEX = Regex("[0-9a-fA-F]{32,}")

    private fun logcat(level: Level, line: String) {
        when (level) {
            Level.DEBUG -> Log.d("LyraDiagnostics", line)
            Level.INFO -> Log.i("LyraDiagnostics", line)
            Level.WARNING -> Log.w("LyraDiagnostics", line)
            Level.ERROR -> Log.e("LyraDiagnostics", line)
        }
    }

    fun lines(): List<String> = synchronized(entries) { entries.toList() }

    fun clear() {
        synchronized(entries) { entries.clear() }
        scheduleWrite()
    }

    private fun scheduleWrite() {
        val target = file ?: return
        if (!writeScheduled.compareAndSet(false, true)) return
        writer.schedule({
            writeScheduled.set(false)
            runCatching { writeBounded(target) }
        }, 2, TimeUnit.SECONDS)
    }

    private fun writeBounded(target: File) {
        val bounded = ArrayDeque<String>()
        var bytes = 1
        lines().asReversed().forEach { entry ->
            val size = entry.toByteArray(Charsets.UTF_8).size + 1
            if (bytes + size <= MAX_FILE_BYTES) { bounded.addFirst(entry); bytes += size }
        }
        val atomic = AtomicFile(target)
        val stream = atomic.startWrite()
        try {
            stream.write(bounded.joinToString("\n", postfix = if (bounded.isEmpty()) "" else "\n").toByteArray(Charsets.UTF_8))
            atomic.finishWrite(stream)
        } catch (failure: Throwable) {
            atomic.failWrite(stream)
            throw failure
        }
    }
}
