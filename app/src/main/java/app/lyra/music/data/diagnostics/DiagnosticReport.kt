package app.lyra.music.data.diagnostics

import android.content.Context
import android.os.Build
import app.lyra.music.BuildConfig

/**
 * Text a user can share for debugging. It includes app/device metadata and sanitized recent events,
 * but no account details, music-library contents or identifiers.
 */
internal suspend fun buildDiagnosticReport(context: Context): String {
    return buildString {
        appendLine("LYRA diagnostic report")
        appendLine("App: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}), ${BuildConfig.BUILD_TYPE}")
        appendLine("Package: ${context.applicationContext.packageName}")
        appendLine("Android: ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")
        appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL}")
        appendLine("Modules: playback/Media3, YouTube Music, Spotify metadata, lyrics, downloads/cache, Jam, backup/restore")
        appendLine("Error category and timestamp are recorded per event below.")
        appendLine()
        appendLine("Recent events (UTC, oldest first):")
        val lines = DiagnosticLog.lines()
        if (lines.isEmpty()) appendLine("none") else lines.forEach { appendLine(DiagnosticLog.sanitizeForReport(it)) }
    }
}
