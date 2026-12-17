package app.lyra.music.data.recommendations

import android.content.Context
import app.lyra.music.data.storage.AtomicFileStore
import app.lyra.music.data.youtube.youTubeVideoId
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale
import kotlin.math.exp
import kotlin.math.ln
import app.lyra.music.data.Music

data class TasteSignal(
    val completions: Int = 0,
    val skips: Int = 0,
    val lastInteractedMs: Long = 0L,
)

data class TasteFeedbackSnapshot(
    val trackSignals: Map<String, TasteSignal> = emptyMap(),
    val artistSignals: Map<String, TasteSignal> = emptyMap(),
)

/**
 * Local-only implicit feedback store (track completions, replays, and early skips) used alongside
 * explicit library likes/pins to personalize rankings and suppress skipped tracks/artists.
 */
class TasteFeedbackStore(context: Context) {
    private val file = File((context.applicationContext ?: context).filesDir, "taste-feedback.json")
    private val fileStore = AtomicFileStore(file)
    private val mutable = MutableStateFlow(TasteFeedbackSnapshot())
    val snapshot: StateFlow<TasteFeedbackSnapshot> = mutable.asStateFlow()
    private var loaded = false

    @Synchronized
    fun load() {
        if (loaded) return
        loaded = true
        val outcome = fileStore.readValidated(
            parser = { raw -> decode(raw) },
            legacyProvider = { null },
            encoder = ::encode,
        )
        mutable.value = outcome.value ?: TasteFeedbackSnapshot()
    }

    @Synchronized
    fun recordCompletion(track: Music, atMs: Long = System.currentTimeMillis()) {
        load()
        updateSignal(track, completionDelta = 1, skipDelta = 0, atMs = atMs)
    }

    @Synchronized
    fun recordSkip(track: Music, atMs: Long = System.currentTimeMillis()) {
        load()
        updateSignal(track, completionDelta = 0, skipDelta = 1, atMs = atMs)
    }

    @Synchronized
    fun clear() {
        loaded = true
        mutable.value = TasteFeedbackSnapshot()
        fileStore.deleteAll()
    }

    private fun updateSignal(track: Music, completionDelta: Int, skipDelta: Int, atMs: Long) {
        val current = mutable.value
        val nextTracks = LinkedHashMap(current.trackSignals)
        val prevT = nextTracks[track.id] ?: TasteSignal()
        nextTracks[track.id] = TasteSignal(
            completions = (prevT.completions + completionDelta).coerceAtMost(500),
            skips = (prevT.skips + skipDelta).coerceAtMost(500),
            lastInteractedMs = atMs,
        )
        val trimmedTracks = trimByRecency(nextTracks, MAX_TRACK_SIGNALS)

        val artistKey = RecommendationScorer.normalizeArtistKey(
            track.subtitle.split(" · ", ",", ";", "&").firstOrNull().orEmpty(),
        )
        val trimmedArtists = if (artistKey.isNotBlank()) {
            val nextArtists = LinkedHashMap(current.artistSignals)
            val prevA = nextArtists[artistKey] ?: TasteSignal()
            nextArtists[artistKey] = TasteSignal(
                completions = (prevA.completions + completionDelta).coerceAtMost(1000),
                skips = (prevA.skips + skipDelta).coerceAtMost(1000),
                lastInteractedMs = atMs,
            )
            trimByRecency(nextArtists, MAX_ARTIST_SIGNALS)
        } else {
            current.artistSignals
        }

        val updated = TasteFeedbackSnapshot(trackSignals = trimmedTracks, artistSignals = trimmedArtists)
        mutable.value = updated
        fileStore.enqueueLatestWrite { encode(updated) }
    }

    private fun trimByRecency(map: Map<String, TasteSignal>, limit: Int): Map<String, TasteSignal> {
        if (map.size <= limit) return map
        return map.entries.sortedByDescending { it.value.lastInteractedMs }.take(limit)
            .associateTo(LinkedHashMap()) { it.key to it.value }
    }

    private fun encode(snapshot: TasteFeedbackSnapshot): String {
        fun encodeMap(entries: Map<String, TasteSignal>): JSONArray = JSONArray().apply {
            entries.forEach { (id, sig) ->
                put(
                    JSONObject()
                        .put("k", id)
                        .put("c", sig.completions)
                        .put("s", sig.skips)
                        .put("t", sig.lastInteractedMs),
                )
            }
        }
        return JSONObject()
            .put("tracks", encodeMap(snapshot.trackSignals))
            .put("artists", encodeMap(snapshot.artistSignals))
            .toString()
    }

    private fun decode(raw: String): TasteFeedbackSnapshot? = runCatching {
        val obj = JSONObject(raw)
        fun decodeMap(array: JSONArray?): Map<String, TasteSignal> {
            if (array == null) return emptyMap()
            val out = LinkedHashMap<String, TasteSignal>(array.length())
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                val key = item.optString("k").takeIf(String::isNotBlank) ?: continue
                out[key] = TasteSignal(
                    completions = item.optInt("c", 0).coerceAtLeast(0),
                    skips = item.optInt("s", 0).coerceAtLeast(0),
                    lastInteractedMs = item.optLong("t", 0L).coerceAtLeast(0L),
                )
            }
            return out
        }
        TasteFeedbackSnapshot(
            trackSignals = decodeMap(obj.optJSONArray("tracks")),
            artistSignals = decodeMap(obj.optJSONArray("artists")),
        )
    }.getOrNull()

    private companion object {
        const val MAX_TRACK_SIGNALS = 600
        const val MAX_ARTIST_SIGNALS = 250
    }
}

/**
 * Pure hybrid recommendation math matching modern streaming rankers:
 * - Exponential recency decay (14-day long-term half-life + 6-hour active-session momentum)
 * - Skip suppression & completion/like affinity boosting
 * - Maximal Marginal Relevance (MMR) re-ranking to prevent artist clustering & stale song loops
 * - Time-of-day + taste + novelty-driven rotation across all 28 moods
 */
object RecommendationScorer {
    private val LN2 = ln(2.0)
    private const val LONG_TERM_HALF_LIFE_MS = 14.0 * 24.0 * 3_600_000.0
    private const val SESSION_HALF_LIFE_MS = 6.0 * 3_600_000.0
    private const val PLAYBACK_SKIP_MIN_MS = 22_000L
    private const val PLAYBACK_COMPLETE_MIN_MS = 60_000L

    fun shouldRecordSkip(elapsedMs: Long, durationMs: Int): Boolean {
        if (elapsedMs !in 1_500L until PLAYBACK_SKIP_MIN_MS) return false
        if (durationMs <= 0) return true
        return elapsedMs.toDouble() / durationMs.toDouble() < 0.25
    }

    fun shouldRecordCompletion(elapsedMs: Long, durationMs: Int): Boolean {
        if (durationMs > 0) {
            return elapsedMs.toDouble() / durationMs.toDouble() >= 0.65 || elapsedMs >= PLAYBACK_COMPLETE_MIN_MS
        }
        return elapsedMs >= PLAYBACK_COMPLETE_MIN_MS
    }

    fun recencyDecay(playedAtMs: Long, nowMs: Long): Double {
        if (playedAtMs <= 0L) return 0.55
        val ageMs = (nowMs - playedAtMs).coerceAtLeast(0L).toDouble()
        val longTerm = exp(-LN2 * (ageMs / LONG_TERM_HALF_LIFE_MS))
        val sessionBoost = 1.2 * exp(-LN2 * (ageMs / SESSION_HALF_LIFE_MS))
        return (longTerm + sessionBoost).coerceAtLeast(0.08)
    }

    fun feedbackMultiplier(signal: TasteSignal?, isExplicitLikedOrPinned: Boolean): Double {
        val likeBoost = if (isExplicitLikedOrPinned) 1.65 else 1.0
        if (signal == null) return likeBoost
        val completionBoost = 1.0 + (signal.completions.coerceAtMost(8) * 0.14)
        val netSkips = (signal.skips - signal.completions / 2).coerceAtLeast(0)
        val skipPenalty = Math.pow(0.68, netSkips.coerceAtMost(6).toDouble())
        return (likeBoost * completionBoost * skipPenalty).coerceIn(0.15, 2.8)
    }

    fun normalizeArtistKey(raw: String): String = raw.lowercase(Locale.ROOT)
        .replace(Regex("\\b(official|topic|vevo|feat|ft)\\b"), " ")
        .replace(Regex("[^\\p{L}\\p{N}]+"), "")

    /**
     * Maximal Marginal Relevance (MMR) diversification: picks up to [limit] candidates balancing
     * personal relevance with artist/track novelty so neither one artist nor recent repeats dominate.
     */
    fun mmrSelect(
        candidates: List<Music>,
        artistScores: Map<String, Double>,
        likedTrackIds: Set<String>,
        recentTrackIds: Set<String>,
        feedback: TasteFeedbackSnapshot,
        limit: Int,
        lambda: Double = 0.68,
        maxPerArtist: Int = 2,
    ): List<Music> {
        if (candidates.isEmpty() || limit <= 0) return emptyList()
        val unique = candidates.distinctBy(Music::id)
        val baseScores = unique.associate { track ->
            val artistKey = normalizeArtistKey(track.subtitle.split(" · ", ",", ";", "&").firstOrNull().orEmpty())
            val artistRel = (artistScores[artistKey] ?: 0.25).coerceIn(0.1, 4.0) / 4.0
            val sigMult = feedbackMultiplier(
                signal = feedback.trackSignals[track.id] ?: feedback.artistSignals[artistKey],
                isExplicitLikedOrPinned = track.id in likedTrackIds,
            )
            val recentPenalty = if (track.id in recentTrackIds || track.youTubeVideoId in recentTrackIds) 0.22 else 1.0
            val score = (artistRel * sigMult * recentPenalty).coerceIn(0.01, 4.0)
            track.id to score
        }

        val remaining = unique.toMutableList()
        val selected = ArrayList<Music>(minOf(limit, remaining.size))
        val selectedArtistCounts = HashMap<String, Int>()
        val selectedGenres = HashSet<String>()

        while (selected.size < limit && remaining.isNotEmpty()) {
            var bestIdx = 0
            var bestMmr = Double.NEGATIVE_INFINITY
            for (i in remaining.indices) {
                val cand = remaining[i]
                val rel = baseScores[cand.id] ?: 0.1
                val artistKey = normalizeArtistKey(cand.subtitle.split(" · ", ",", ";", "&").firstOrNull().orEmpty())
                val countForArtist = if (artistKey.isNotBlank()) selectedArtistCounts[artistKey] ?: 0 else 0
                if (countForArtist >= maxPerArtist && remaining.any { other ->
                        val ok = normalizeArtistKey(other.subtitle.split(" · ", ",", ";", "&").firstOrNull().orEmpty())
                        (selectedArtistCounts[ok] ?: 0) < maxPerArtist
                    }
                ) {
                    continue
                }
                val artistSim = when {
                    artistKey.isBlank() -> 0.0
                    countForArtist == 0 -> 0.0
                    countForArtist == 1 -> 0.55
                    else -> 0.95
                }
                val genreSim = if (cand.genre.isNotBlank() && cand.genre.lowercase(Locale.ROOT) in selectedGenres) 0.15 else 0.0
                val maxSim = maxOf(artistSim, genreSim)
                val mmr = lambda * rel - (1.0 - lambda) * maxSim
                if (mmr > bestMmr) {
                    bestMmr = mmr
                    bestIdx = i
                }
            }
            val chosen = remaining.removeAt(bestIdx)
            selected += chosen
            val key = normalizeArtistKey(chosen.subtitle.split(" · ", ",", ";", "&").firstOrNull().orEmpty())
            if (key.isNotBlank()) selectedArtistCounts[key] = (selectedArtistCounts[key] ?: 0) + 1
            if (chosen.genre.isNotBlank()) selectedGenres += chosen.genre.lowercase(Locale.ROOT)
        }
        return selected
    }

    /**
     * Rotates across ALL 28 [HomeMood]s weighted by time of day, user genres, and [rotationSeed]
     * so opening Listen or Discover does not repeat the same 3-4 moods.
     */
    fun selectVariedMoods(
        hour: Int,
        preferredGenres: List<String>,
        rotationSeed: Int,
        count: Int = 12,
    ): List<HomeMood> {
        val timeMatched = when (hour) {
            in 5..8 -> setOf(HomeMood.MORNING, HomeMood.ENERGY, HomeMood.MOTIVATION, HomeMood.OUTDOORS, HomeMood.FEEL_GOOD)
            in 9..11 -> setOf(HomeMood.FOCUS, HomeMood.WORK, HomeMood.COMMUTING, HomeMood.MOTIVATION, HomeMood.WELLBEING)
            in 12..16 -> setOf(HomeMood.FEEL_GOOD, HomeMood.CHILL, HomeMood.SUMMERTIME, HomeMood.EATING_COOKING, HomeMood.WORK, HomeMood.FITNESS)
            in 17..19 -> setOf(HomeMood.COMMUTING, HomeMood.FITNESS, HomeMood.EVENING, HomeMood.ENERGY, HomeMood.SPORTS, HomeMood.SOCIAL)
            in 20..22 -> setOf(HomeMood.EVENING, HomeMood.AFTER_HOURS, HomeMood.LOVE, HomeMood.PARTY, HomeMood.GAMING, HomeMood.HOME)
            else -> setOf(HomeMood.AFTER_HOURS, HomeMood.SLEEP, HomeMood.ALONE_TIME, HomeMood.RELAX, HomeMood.FEELING_BLUE, HomeMood.HEARTBREAK)
        }
        val genreLower = preferredGenres.map { it.lowercase(Locale.ROOT) }
        val scored = HomeMood.entries.mapIndexed { idx, mood ->
            var score = 1.0
            if (mood in timeMatched) score += 1.6
            if (genreLower.any { g -> mood.shelfWords.any { w -> w in g || g in w } }) score += 1.2
            // Deterministic rotating exploration wave so different moods surface on every round/launch.
            val phase = Math.floorMod(idx * 7 + rotationSeed * 5, HomeMood.entries.size)
            val exploration = (phase.toDouble() / HomeMood.entries.size.toDouble()) * 2.1
            mood to (score + exploration)
        }
        val pool = scored.sortedByDescending { it.second }.map { it.first }
        if (pool.size <= count) return pool
        val topMatched = pool.take(count / 2)
        val rotatingDiscovery = pool.drop(count / 2)
        val shifted = if (rotatingDiscovery.size > 1) {
            val off = Math.floorMod(rotationSeed * 3, rotatingDiscovery.size)
            rotatingDiscovery.drop(off) + rotatingDiscovery.take(off)
        } else {
            rotatingDiscovery
        }
        return (topMatched + shifted.take(count - topMatched.size)).distinct()
    }
}
