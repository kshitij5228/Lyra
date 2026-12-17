package app.lyra.music.data.jam

import app.lyra.music.data.addons.AddonTrack
import app.lyra.music.data.model.Song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class JamDurationAndSerializationTest {

    @Test
    fun `normalizeMillis validates integers, decimals, unset sentinel, negative, NaN, Infinity, and 24h bounds`() {
        assertEquals(DurationNormalizationResult.Valid(0L), JamDurationNormalizer.normalizeMillis(null))
        assertEquals(DurationNormalizationResult.Valid(0L), JamDurationNormalizer.normalizeMillis(0L))
        assertEquals(DurationNormalizationResult.Valid(0L), JamDurationNormalizer.normalizeMillis(Long.MIN_VALUE))
        assertEquals(DurationNormalizationResult.Valid(270_000L), JamDurationNormalizer.normalizeMillis(270_000L))
        assertEquals(DurationNormalizationResult.Valid(86_400_000L), JamDurationNormalizer.normalizeMillis(86_400_000L))
        assertEquals(DurationNormalizationResult.Valid(1_235L), JamDurationNormalizer.normalizeMillis(1_234.6))

        assertTrue(JamDurationNormalizer.normalizeMillis(-1L) is DurationNormalizationResult.Invalid)
        assertTrue(JamDurationNormalizer.normalizeMillis(-0.5) is DurationNormalizationResult.Invalid)
        assertTrue(JamDurationNormalizer.normalizeMillis(Double.NaN) is DurationNormalizationResult.Invalid)
        assertTrue(JamDurationNormalizer.normalizeMillis(Double.POSITIVE_INFINITY) is DurationNormalizationResult.Invalid)
        assertTrue(JamDurationNormalizer.normalizeMillis(Double.NEGATIVE_INFINITY) is DurationNormalizationResult.Invalid)
        assertTrue(JamDurationNormalizer.normalizeMillis(86_400_001L) is DurationNormalizationResult.Invalid)
    }

    @Test
    fun `normalizeSeconds converts addon float seconds safely without truncating decimals`() {
        assertEquals(DurationNormalizationResult.Valid(240_500L), JamDurationNormalizer.normalizeSeconds(240.5))
        assertEquals(DurationNormalizationResult.Valid(86_400_000L), JamDurationNormalizer.normalizeSeconds(86_400.0))

        assertTrue(JamDurationNormalizer.normalizeSeconds(-5.0) is DurationNormalizationResult.Invalid)
        assertTrue(JamDurationNormalizer.normalizeSeconds(Double.NaN) is DurationNormalizationResult.Invalid)
        assertTrue(JamDurationNormalizer.normalizeSeconds(Double.POSITIVE_INFINITY) is DurationNormalizationResult.Invalid)
        assertTrue(JamDurationNormalizer.normalizeSeconds(86_401.0) is DurationNormalizationResult.Invalid)

        val addonTrack = AddonTrack(id = "trk_1", title = "KALYANI", artist = "Artist", duration = 270.0)
        assertEquals(270_000, addonTrack.durationMsResolved)
    }

    @Test
    fun `buildJamTrack falls back to resolved ExoPlayer duration and preserves zero when truly unknown`() {
        val kalyaniWithoutDuration = Song(
            id = "ytm:track:kalyani_remix",
            title = "KALYANI (Remix)",
            artist = "Artist",
            duration = 0L,
        )

        // When player resolved 04:30 (270_000ms), JamTrack uses resolved fallback instead of 0
        val resolved = JamDurationNormalizer.buildJamTrack(kalyaniWithoutDuration, fallbackDurationMs = 270_000L)
        assertTrue(resolved is JamTrackBuildResult.Valid)
        val validTrack = (resolved as JamTrackBuildResult.Valid).track
        assertEquals(270_000L, validTrack.durationMs)
        assertEquals("youtube_music", validTrack.source)

        // When no fallback exists, explicit 0L is encoded explicitly in JSON instead of omitted
        val zeroBuilt = JamDurationNormalizer.buildJamTrack(kalyaniWithoutDuration, fallbackDurationMs = 0L)
        val zeroTrack = (zeroBuilt as JamTrackBuildResult.Valid).track
        assertEquals(0L, zeroTrack.durationMs)

        val payload = JamRepository.buildAddToQueuePayload(
            tracks = listOf(zeroTrack),
            expectedQueueVersion = 3L,
            requestId = "req_1234",
            insertNext = true,
        )
        assertEquals(true, payload.getBoolean("insertNext"))
        val serializedTrack = payload.getJSONArray("tracks").getJSONObject(0)
        assertTrue("durationMs must never be omitted", serializedTrack.has("durationMs"))
        assertEquals(0, serializedTrack.getInt("durationMs"))
    }

    @Test
    fun `buildJamTrack supports Spotify, YouTube Music, Local, and Addon IDs and rejects invalid tracks`() {
        val spotify = JamDurationNormalizer.buildJamTrack(
            Song(id = "spotify:track:abc", title = "Song A", artist = "Artist A", duration = 180_000L),
        ) as JamTrackBuildResult.Valid
        assertEquals("spotify", spotify.track.source)
        assertEquals("spotify:track:abc", spotify.track.id)

        val local = JamDurationNormalizer.buildJamTrack(
            Song(id = "local:track:42", title = "Local Demo", artist = "", duration = 95_000L, mediaUri = "content://media/42"),
        ) as JamTrackBuildResult.Valid
        assertEquals("local", local.track.source)
        assertEquals("local:track:42", local.track.id)
        assertEquals("Unknown artist", local.track.artist)

        val addon = JamDurationNormalizer.buildJamTrack(
            Song(id = "addon:tidal:999", title = "HiRes Track", artist = "Artist H", duration = 200_000L),
        ) as JamTrackBuildResult.Valid
        assertEquals("addon", addon.track.source)
        assertEquals("addon:tidal:999", addon.track.id)

        // Resolved playable Music preserves addon identity and local mediaUri
        val playableAddon = JamTrackResolver.toPlayableMusic(addon.track, localLibrary = emptyList())
        assertNotNull(playableAddon)
        assertEquals("addon:tidal:999", playableAddon?.id)

        val negative = JamDurationNormalizer.buildJamTrack(
            Song(id = "spotify:track:bad", title = "Bad Track", artist = "Artist", duration = -50L),
        )
        assertTrue(negative is JamTrackBuildResult.Invalid)

        val over24h = JamDurationNormalizer.buildJamTrack(
            Song(id = "spotify:track:long", title = "Overlong", artist = "Artist", duration = 86_400_500L),
        )
        assertTrue(over24h is JamTrackBuildResult.Invalid)
        assertFalse(JamDurationNormalizer.validateForSend(JamTrack(id = "https://cdn.example.com/a.mp3", source = "spotify", title = "A", artist = "B", durationMs = 1000L)) is DurationNormalizationResult.Valid)
    }

    @Test
    fun `partitionTracksForWsBudget keeps every ADD_TO_QUEUE frame well under 16384 bytes`() {
        val tracks = (1..35).map { idx ->
            JamTrack(
                id = "spotify:track:longid_${idx}_0123456789abcdef",
                source = "spotify",
                title = "Long Song Title Number $idx With Extra Metadata",
                artist = "Featured Artist One & Featured Artist Two",
                album = "Deluxe Studio Album Edition $idx",
                artworkUrl = "https://i.scdn.co/image/ab67616d0000b273abcdef0123456789abcdef$idx",
                durationMs = 215_000L,
            )
        }
        val batches = JamRepository.partitionTracksForWsBudget(tracks)
        assertTrue("Expected multiple batches for 35 large tracks", batches.size >= 2)
        assertEquals(tracks.map(JamTrack::id), batches.flatten().map(JamTrack::id))
        for (batch in batches) {
            val payloadBytes = JamRepository.buildAddToQueuePayload(
                tracks = batch,
                expectedQueueVersion = 10L,
                requestId = "req_test1234567890",
                insertNext = true,
            ).toString().toByteArray(Charsets.UTF_8).size
            assertTrue("Frame exceeded 16KB limit: $payloadBytes", payloadBytes <= 16_384)
        }
    }
}
