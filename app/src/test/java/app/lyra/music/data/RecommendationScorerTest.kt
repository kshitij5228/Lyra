package app.lyra.music.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import app.lyra.music.data.recommendations.RecommendationScorer
import app.lyra.music.data.recommendations.TasteFeedbackSnapshot
import app.lyra.music.data.recommendations.TasteSignal

class RecommendationScorerTest {

    private fun track(id: String, artist: String, genre: String = "Pop"): Music = Music(
        id = id,
        title = "Song $id",
        subtitle = artist,
        kind = MusicKind.Track,
        genre = genre,
        durationMs = 200_000,
    )

    @Test
    fun recencyDecayWeightsRecentSessionAboveStaleHistory() {
        val now = 1_700_000_000_000L
        val thirtyMinutesAgo = now - 30 * 60_000L
        val threeWeeksAgo = now - 21L * 24 * 3_600_000L
        val recentWeight = RecommendationScorer.recencyDecay(thirtyMinutesAgo, now)
        val staleWeight = RecommendationScorer.recencyDecay(threeWeeksAgo, now)
        assertTrue("Expected recent session weight ($recentWeight) > stale weight ($staleWeight)", recentWeight > staleWeight * 3.0)
    }

    @Test
    fun skipAndCompletionThresholdsDistinguishEarlySkips() {
        assertTrue(RecommendationScorer.shouldRecordSkip(elapsedMs = 8_000L, durationMs = 180_000))
        assertFalse(RecommendationScorer.shouldRecordSkip(elapsedMs = 95_000L, durationMs = 180_000))
        assertTrue(RecommendationScorer.shouldRecordCompletion(elapsedMs = 140_000L, durationMs = 180_000))
        assertFalse(RecommendationScorer.shouldRecordCompletion(elapsedMs = 10_000L, durationMs = 180_000))
    }

    @Test
    fun feedbackMultiplierSuppressesSkippedTracksAndBoostsLikedOnes() {
        val skipped = TasteSignal(completions = 0, skips = 3, lastInteractedMs = 1000L)
        val completed = TasteSignal(completions = 4, skips = 0, lastInteractedMs = 1000L)
        val skipScore = RecommendationScorer.feedbackMultiplier(skipped, isExplicitLikedOrPinned = false)
        val likedScore = RecommendationScorer.feedbackMultiplier(completed, isExplicitLikedOrPinned = true)
        assertTrue("Skipped track multiplier ($skipScore) should be < 1.0", skipScore < 1.0)
        assertTrue("Liked/completed multiplier ($likedScore) should exceed neutral 1.0", likedScore > 1.8)
    }

    @Test
    fun mmrSelectEnforcesArtistDiversityAndDemotesRecentOrSkippedTracks() {
        val candidates = listOf(
            track("1", "Artist A"),
            track("2", "Artist A"),
            track("3", "Artist A"),
            track("4", "Artist A"),
            track("5", "Artist B"),
            track("6", "Artist C"),
        )
        val feedback = TasteFeedbackSnapshot(
            trackSignals = mapOf("1" to TasteSignal(completions = 0, skips = 4, lastInteractedMs = 1000L)),
        )
        val selected = RecommendationScorer.mmrSelect(
            candidates = candidates,
            artistScores = mapOf("artista" to 3.0, "artistb" to 2.2, "artistc" to 2.0),
            likedTrackIds = setOf("5"),
            recentTrackIds = setOf("2"),
            feedback = feedback,
            limit = 4,
            maxPerArtist = 2,
        )
        assertEquals(4, selected.size)
        val artists = selected.map { it.subtitle }
        assertTrue("MMR should include Artist B and Artist C instead of 4x Artist A", "Artist B" in artists && "Artist C" in artists)
        assertTrue(artists.count { it == "Artist A" } <= 2)
    }

    @Test
    fun selectVariedMoodsExploresBeyondCoreSevenAndRotatesAcrossRounds() {
        val round1 = RecommendationScorer.selectVariedMoods(hour = 21, preferredGenres = listOf("chill"), rotationSeed = 1, count = 12)
        val round2 = RecommendationScorer.selectVariedMoods(hour = 21, preferredGenres = listOf("chill"), rotationSeed = 7, count = 12)
        assertEquals(12, round1.size)
        assertEquals(12, round2.size)
        assertTrue("Should include moods beyond the initial 7 coreMoods", round1.any { !it.isCoreMood })
        assertNotEquals("Different rotation seeds should produce varied mood orders", round1, round2)
    }
}
