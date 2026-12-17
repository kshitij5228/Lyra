package app.lyra.music.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test
import app.lyra.music.data.spotify.logsFailure

/** Contracts only: which failed statuses reach the diagnostic report, with no network. */
class DiagnosticNoiseTest {
    @Test fun diagnosticTextRedactsPrivateValuesAtTheBoundary() {
        val sanitized = app.lyra.music.data.diagnostics.DiagnosticLog.sanitizeForReport(
            "Authorization: Bearer abc123 email user@example.com URL https://private.test/audio spotify:track:abc123 access_token=secret " +
                "trackTitle=\"Private Song Name\" artist='Private Artist' albumId=private-album accountId=user-123 videoId=yt-private",
        )
        assertFalse(sanitized.contains("abc123"))
        assertFalse(sanitized.contains("user@example.com"))
        assertFalse(sanitized.contains("private.test"))
        assertFalse(sanitized.contains("spotify:track"))
        assertFalse(sanitized.contains("access_token=secret"))
        assertFalse(sanitized.contains("Private Song Name"))
        assertFalse(sanitized.contains("Private Artist"))
        assertFalse(sanitized.contains("private-album"))
        assertFalse(sanitized.contains("user-123"))
        assertFalse(sanitized.contains("yt-private"))
        assertTrue(sanitized.contains("<redacted>"))
    }

    @Test fun anAnswerTheCallerExpectsIsNotAFailure() {
        // Spotify's 404 for a track without lyrics.
        assertFalse(logsFailure(404, expected = setOf(404)))
    }

    @Test fun everythingElseIsStillReported() {
        assertTrue(logsFailure(500, expected = setOf(404)))
        assertTrue(logsFailure(403, expected = setOf(404)))
        assertTrue(logsFailure(404, expected = emptySet()))
    }
}
