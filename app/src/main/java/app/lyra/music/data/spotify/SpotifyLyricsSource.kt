package app.lyra.music.data.spotify

import app.lyra.music.data.model.Lyrics
import app.lyra.music.data.model.LyricsDiagnostics
import app.lyra.music.data.model.LyricsFormat
import app.lyra.music.data.model.LyricsTimestampSource
import app.lyra.music.data.model.SyncedLine
import org.json.JSONException
import org.json.JSONObject

/** The service behind the official client's lyrics screen, called with the account's own session. */
class SpotifyLyricsSource internal constructor(
    private val transport: SpotifyTransport,
    private val session: SpotifySession,
) {
    suspend fun fetch(trackUri: String): Lyrics? {
        val id = canonicalMusicUri(trackUri)?.takeIf { it.startsWith("spotify:track:") }?.substringAfterLast(':') ?: return null
        val url = spotifyUrl("color-lyrics/v2/track/$id").newBuilder()
            .addQueryParameter("format", "json").addQueryParameter("vocalRemoval", "false")
            .addQueryParameter("market", "from_token").build()
        val bytes = try {
            // A 404 is Spotify's answer for a track without lyrics, not a failure to report.
            authenticatedSpotifyRequest(
                transport, session, url, "Spotify lyrics", contentType = "application/json", expected = setOf(404),
            )
        } catch (failure: SpotifyFailure) {
            if (failure.status == 404) return null
            throw failure
        }
        return decodeSpotifyLyrics(bytes.decodeToString())
    }
}

/** Instrumental markers are dropped: an empty line is a pause, not text to display. */
internal fun decodeSpotifyLyrics(body: String): Lyrics? = try {
    val lyrics = JSONObject(body).getJSONObject("lyrics")
    val lines = lyrics.getJSONArray("lines")
    val synced = lyrics.optString("syncType") in setOf("LINE_SYNCED", "SYLLABLE_SYNCED")
    val entries = (0 until lines.length()).map(lines::getJSONObject)
    when {
        entries.isEmpty() -> null
        synced -> Lyrics(
            synced = entries.mapIndexedNotNull { index, line ->
                val time = line.optString("startTimeMs").toIntOrNull() ?: return@mapIndexedNotNull null
                val nextStart = entries.getOrNull(index + 1)?.optString("startTimeMs")?.toIntOrNull()
                val explicitEnd = line.optString("endTimeMs").toIntOrNull()?.takeIf { it > time } ?: nextStart
                SyncedLine(time, line.optString("words").replace("♪", "").trim(), endTime = explicitEnd)
            },
            areFromRemote = true,
            diagnostics = LyricsDiagnostics(
                providerId = "spotify",
                format = LyricsFormat.LINE_SYNCED,
                timestampSource = LyricsTimestampSource.LINE_TIMESTAMPS,
                fallbackReason = "Provider supplied line-level timestamps",
                validatedWordTiming = false,
            ),
        )
        else -> Lyrics(
            plain = entries.map { it.optString("words").trim() },
            areFromRemote = true,
            diagnostics = LyricsDiagnostics(
                providerId = "spotify",
                format = LyricsFormat.PLAIN,
                timestampSource = LyricsTimestampSource.NONE,
                fallbackReason = "Provider supplied plain unsynced lyrics",
                validatedWordTiming = false,
            ),
        )
    }
} catch (_: JSONException) { null }
