package app.lyra.music.data.lyrics

import android.content.Context
import app.lyra.music.data.LyraHttpPool
import app.lyra.music.data.awaitResponse
import app.lyra.music.data.readBoundedString
import app.lyra.music.data.spotify.SpotifyLyricsSource
import app.lyra.music.data.model.Lyrics
import app.lyra.music.data.model.LyricsDiagnostics
import app.lyra.music.data.model.LyricsFormat
import app.lyra.music.data.model.LyricsTimestampSource
import app.lyra.music.data.model.Song
import app.lyra.music.data.storage.AtomicFileStore
import app.lyra.music.utils.LyricsUtils
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

/** A candidate from LRCLIB, in the shape the lyrics picker displays. */
data class LrcLibRecord(
    val id: Int,
    val name: String,
    val artistName: String,
    val albumName: String,
    val duration: Double,
    val plainLyrics: String?,
    val syncedLyrics: String?,
)

data class LyricsSearchResult(val record: LrcLibRecord, val lyrics: Lyrics, val rawLyrics: String)

/**
 * Resolves track lyrics with strict version/duration validation, word-level quality gating,
 * and metadata-versioned caching (`*.v2.json`).
 */
class LyricsRepository(context: Context) {
    private val directory = File(context.applicationContext.filesDir, "lyrics").apply { mkdirs() }
    private val client = LyraHttpPool.baseClient.newBuilder()
        .callTimeout(10, TimeUnit.SECONDS)
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .addInterceptor { chain ->
            if (!app.lyra.music.data.NetworkMonitor.online.value) throw IOException("No connection")
            chain.proceed(chain.request())
        }.build()
    private val providers = LyricsProviders(client)
    private val forcedAligner: LyricsForcedAligner = NoOpLyricsForcedAligner

    private fun hashKey(songId: String): String =
        MessageDigest.getInstance("SHA-256").digest(songId.toByteArray()).joinToString("") { "%02x".format(it) }

    private fun cacheFile(songId: String): File = File(directory, "${hashKey(songId)}.lrc")

    private fun metaCacheFile(songId: String): File = File(directory, "${hashKey(songId)}.v2.json")

    suspend fun cached(songId: String): Lyrics? = withContext(Dispatchers.IO) {
        val meta = AtomicFileStore(metaCacheFile(songId)).readValidated(parser = { text ->
            decodeCachedMeta(text)
        }).value
        if (meta != null) {
            val parsed = LyricsUtils.parseLyrics(meta.raw).takeIf(::hasContent) ?: return@withContext null
            val report = LyricsAlignmentValidator.validate(
                lyrics = parsed,
                songDurationMs = meta.durationMs,
                providerId = meta.providerId,
                matchedTitle = meta.matchedTitle,
                matchedArtist = meta.matchedArtist,
                matchedAlbum = meta.matchedAlbum,
                matchedDurationSec = meta.matchedDurationSec,
                versionMatchScore = meta.versionMatchScore,
                timestampSourceHint = meta.timestampSource,
            )
            return@withContext report.lyrics
        }
        // Only honor legacy v1 .lrc cache if explicitly kept after manual import/save; ignore old unvalidated v1 files otherwise.
        null
    }

    suspend fun store(songId: String, raw: String) = storeValidated(
        songId = songId,
        raw = raw,
        songTitle = "",
        songArtist = "",
        durationMs = 0L,
        providerId = "manual",
        matchedTitle = "",
        matchedArtist = "",
        matchedAlbum = "",
        matchedDurationSec = 0,
        versionMatchScore = 1f,
        timestampSource = LyricsTimestampSource.PROVIDER_ENHANCED_LRC,
    )

    internal suspend fun storeValidated(
        songId: String,
        raw: String,
        songTitle: String,
        songArtist: String,
        durationMs: Long,
        providerId: String,
        matchedTitle: String,
        matchedArtist: String,
        matchedAlbum: String,
        matchedDurationSec: Int,
        versionMatchScore: Float,
        timestampSource: LyricsTimestampSource,
    ) = withContext(Dispatchers.IO) {
        val json = JSONObject()
            .put("version", CACHE_FORMAT_VERSION)
            .put("songId", songId)
            .put("songTitle", songTitle)
            .put("songArtist", songArtist)
            .put("durationMs", durationMs)
            .put("providerId", providerId)
            .put("matchedTitle", matchedTitle)
            .put("matchedArtist", matchedArtist)
            .put("matchedAlbum", matchedAlbum)
            .put("matchedDurationSec", matchedDurationSec)
            .put("versionMatchScore", versionMatchScore.toDouble())
            .put("timestampSource", timestampSource.name)
            .put("raw", raw)
        AtomicFileStore(metaCacheFile(songId)).writeText(json.toString())
        Unit
    }

    suspend fun forget(songId: String) = withContext(Dispatchers.IO) {
        AtomicFileStore(metaCacheFile(songId)).deleteAll()
        AtomicFileStore(cacheFile(songId)).deleteAll()
    }

    suspend fun clear() = withContext(Dispatchers.IO) {
        directory.listFiles()?.forEach { file ->
            AtomicFileStore(file).deleteAll()
        }
        Unit
    }

    /**
     * Queries enabled sources concurrently, validating version/duration matches AND word-level alignment
     * quality before accepting/caching. Spotify's exact-URI track lyrics are never overwritten unless an
     * enabled word-timed source passes both version matching and [LyricsAlignmentValidator].
     */
    suspend fun find(
        song: Song,
        spotify: SpotifyLyricsSource?,
        enabled: List<LyricsProvider>,
        show: (Lyrics) -> Unit = {},
    ): Lyrics? = coroutineScope {
        val roundedSeconds = if (song.duration > 0L) ((song.duration + 500L) / 1000L).toInt().coerceAtLeast(1) else 0
        val query = LyricsQuery(song.title, song.artist, song.album, roundedSeconds)

        data class CandidateAnswer(
            val providerId: String,
            val answer: LyricsProviderAnswer,
            val lyrics: Lyrics,
            val isSpotifyExact: Boolean,
        )

        val asks = buildList<suspend () -> CandidateAnswer?> {
            if (!song.isLocal && spotify != null) {
                add {
                    val fetched = runCatching { spotify.fetch(song.id) }.getOrNull() ?: return@add null
                    val raw = fetched.toStoredText().takeIf(String::isNotBlank) ?: return@add null
                    val hasWords = fetched.synced.orEmpty().any { !it.words.isNullOrEmpty() }
                    val tsSource = if (hasWords) LyricsTimestampSource.PROVIDER_NATIVE_SYLLABLE
                    else if (!fetched.synced.isNullOrEmpty()) LyricsTimestampSource.LINE_TIMESTAMPS
                    else LyricsTimestampSource.NONE
                    val report = LyricsAlignmentValidator.validate(
                        lyrics = fetched,
                        songDurationMs = song.duration,
                        providerId = "spotify",
                        matchedTitle = song.title,
                        matchedArtist = song.artist,
                        matchedAlbum = song.album,
                        matchedDurationSec = roundedSeconds,
                        versionMatchScore = 1.0f,
                        timestampSourceHint = tsSource,
                    )
                    if (!hasContent(report.lyrics)) return@add null
                    CandidateAnswer(
                        providerId = "spotify",
                        answer = LyricsProviderAnswer(
                            raw = raw,
                            matchedTitle = song.title,
                            matchedArtist = song.artist,
                            matchedAlbum = song.album,
                            matchedDurationSec = roundedSeconds,
                            versionMatchScore = 1.0f,
                            timestampSource = tsSource,
                        ),
                        lyrics = report.lyrics,
                        isSpotifyExact = true,
                    )
                }
            }
            enabled.distinct().forEach { provider ->
                add {
                    val ans = if (provider == LyricsProvider.LRCLIB) {
                        lrcLibDetailed(song, roundedSeconds, query)
                    } else {
                        providers.fetchDetailed(provider, query)
                    } ?: return@add null
                    if (ans.raw.isBlank()) return@add null
                    val parsed = LyricsUtils.parseLyrics(ans.raw).takeIf(::hasContent) ?: return@add null
                    if (song.duration > 0L && parsed.synced != null) {
                        val maxStampMs = parsed.synced.maxOfOrNull { it.time.toLong() } ?: 0L
                        if (maxStampMs > song.duration + 25_000L) {
                            return@add null
                        }
                    }
                    val report = LyricsAlignmentValidator.validate(
                        lyrics = parsed,
                        songDurationMs = song.duration,
                        providerId = provider.key,
                        matchedTitle = ans.matchedTitle.ifBlank { song.title },
                        matchedArtist = ans.matchedArtist.ifBlank { song.artist },
                        matchedAlbum = ans.matchedAlbum.ifBlank { song.album },
                        matchedDurationSec = ans.matchedDurationSec,
                        versionMatchScore = ans.versionMatchScore,
                        timestampSourceHint = ans.timestampSource,
                    )
                    CandidateAnswer(
                        providerId = provider.key,
                        answer = ans,
                        lyrics = report.lyrics,
                        isSpotifyExact = false,
                    )
                }
            }
        }

        val channel = kotlinx.coroutines.channels.Channel<CandidateAnswer?>(kotlinx.coroutines.channels.Channel.UNLIMITED)
        val jobs = asks.map { ask ->
            async(Dispatchers.Default) {
                val res = runCatching { ask() }.getOrNull()
                channel.trySend(res)
                res
            }
        }
        var validatedWord: CandidateAnswer? = null
        var bestLineSynced: CandidateAnswer? = null
        var bestPlain: CandidateAnswer? = null
        try {
            for (i in jobs.indices) {
                val cand = channel.receive() ?: continue
                val diag = cand.lyrics.diagnostics
                val isValidWord = diag?.validatedWordTiming == true && cand.lyrics.synced.orEmpty().any { !it.words.isNullOrEmpty() }
                if (isValidWord && (cand.isSpotifyExact || cand.answer.versionMatchScore >= 0.70f)) {
                    validatedWord = cand
                    break
                }
                if (!cand.lyrics.synced.isNullOrEmpty()) {
                    if (bestLineSynced == null || cand.isSpotifyExact && !bestLineSynced.isSpotifyExact) {
                        bestLineSynced = cand
                        show(cand.lyrics)
                    }
                } else if (bestPlain == null) {
                    bestPlain = cand
                }
            }
        } finally {
            channel.close()
            jobs.forEach { it.cancel() }
        }

        var chosen = validatedWord ?: bestLineSynced ?: bestPlain ?: return@coroutineScope null
        if (validatedWord == null && !chosen.lyrics.plain.isNullOrEmpty()) {
            val aligned = runCatching { forcedAligner.alignIfSupported(song, chosen.lyrics) }.getOrNull()
            if (aligned != null) {
                val validatedAlign = LyricsAlignmentValidator.validate(
                    lyrics = aligned,
                    songDurationMs = song.duration,
                    providerId = "${chosen.providerId}+align",
                    matchedTitle = chosen.answer.matchedTitle,
                    matchedArtist = chosen.answer.matchedArtist,
                    matchedAlbum = chosen.answer.matchedAlbum,
                    matchedDurationSec = chosen.answer.matchedDurationSec,
                    versionMatchScore = chosen.answer.versionMatchScore,
                    timestampSourceHint = LyricsTimestampSource.FORCED_ALIGNMENT,
                )
                if (validatedAlign.validatedWordTiming) {
                    chosen = chosen.copy(
                        lyrics = validatedAlign.lyrics,
                        answer = chosen.answer.copy(
                            raw = validatedAlign.lyrics.toStoredText(),
                            timestampSource = LyricsTimestampSource.FORCED_ALIGNMENT,
                        ),
                    )
                }
            }
        }

        storeValidated(
            songId = song.id,
            raw = chosen.answer.raw,
            songTitle = song.title,
            songArtist = song.artist,
            durationMs = song.duration,
            providerId = chosen.providerId,
            matchedTitle = chosen.answer.matchedTitle,
            matchedArtist = chosen.answer.matchedArtist,
            matchedAlbum = chosen.answer.matchedAlbum,
            matchedDurationSec = chosen.answer.matchedDurationSec,
            versionMatchScore = chosen.answer.versionMatchScore,
            timestampSource = chosen.lyrics.diagnostics?.timestampSource ?: chosen.answer.timestampSource,
        )
        chosen.lyrics
    }

    /** Exact LRCLIB lookup first (validated against version), then scored LRCLIB search preferring synced hits. */
    private suspend fun lrcLibDetailed(song: Song, seconds: Int, query: LyricsQuery): LyricsProviderAnswer? {
        val exact = runCatching {
            val builder = "https://lrclib.net/api/get".toHttpUrl().newBuilder()
                .addQueryParameter("track_name", song.title)
                .addQueryParameter("artist_name", song.artist)
            if (song.album.isNotBlank()) builder.addQueryParameter("album_name", song.album)
            if (seconds > 0) builder.addQueryParameter("duration", seconds.toString())
            get(builder.build().toString())
        }.getOrNull()?.let { decodeRecord(JSONObject(it)) }

        val validExact = exact?.takeIf { rec ->
            (!rec.syncedLyrics.isNullOrBlank() || !rec.plainLyrics.isNullOrBlank()) &&
                LyricsMatching.scoreMetadataRelaxed(
                    LyricsMatching.Candidate("", rec.name, rec.artistName, rec.duration, rec.albumName),
                    query,
                ) != null
        }

        val chosen = validExact ?: search(song.title, song.artist).mapNotNull { hit ->
            val rec = hit.record
            val score = LyricsMatching.scoreMetadataRelaxed(
                LyricsMatching.Candidate("", rec.name, rec.artistName, rec.duration, rec.albumName),
                query,
                maxDurationGapSec = 5.0,
            ) ?: return@mapNotNull null
            val syncBonus = if (!rec.syncedLyrics.isNullOrBlank()) 0.25f else 0f
            (score + syncBonus) to rec
        }.maxByOrNull { it.first }?.second ?: return null

        val raw = chosen.syncedLyrics?.takeIf(String::isNotBlank)
            ?: chosen.plainLyrics?.takeIf(String::isNotBlank)
            ?: return null
        val score = LyricsMatching.scoreMetadataRelaxed(
            LyricsMatching.Candidate("", chosen.name, chosen.artistName, chosen.duration, chosen.albumName),
            query,
            maxDurationGapSec = 5.0,
        ) ?: 0.80f

        return LyricsProviderAnswer(
            raw = raw,
            matchedTitle = chosen.name,
            matchedArtist = chosen.artistName,
            matchedAlbum = chosen.albumName,
            matchedDurationSec = if (chosen.duration > 0) chosen.duration.roundToInt() else seconds,
            versionMatchScore = score,
            timestampSource = if (!chosen.syncedLyrics.isNullOrBlank()) LyricsTimestampSource.LINE_TIMESTAMPS else LyricsTimestampSource.NONE,
        )
    }

    suspend fun search(title: String, artist: String?): List<LyricsSearchResult> {
        val builder = "https://lrclib.net/api/search".toHttpUrl().newBuilder().addQueryParameter("track_name", title)
        if (!artist.isNullOrBlank()) builder.addQueryParameter("artist_name", artist)
        val body = try { get(builder.build().toString()) } catch (_: IOException) { return emptyList() }
        val array = try { JSONArray(body) } catch (_: org.json.JSONException) { return emptyList() }
        return (0 until array.length()).mapNotNull { index ->
            val record = decodeRecord(array.getJSONObject(index))
            val raw = record.syncedLyrics?.takeIf(String::isNotBlank) ?: record.plainLyrics?.takeIf(String::isNotBlank) ?: return@mapNotNull null
            val parsed = LyricsUtils.parseLyrics(raw)
            val diag = LyricsDiagnostics(
                providerId = LyricsProvider.LRCLIB.key,
                matchedTrackTitle = record.name,
                matchedArtist = record.artistName,
                matchedAlbum = record.albumName,
                matchedDurationSec = if (record.duration > 0) record.duration.roundToInt() else 0,
                format = if (!parsed.synced.isNullOrEmpty()) LyricsFormat.LINE_SYNCED else LyricsFormat.PLAIN,
                timestampSource = if (!parsed.synced.isNullOrEmpty()) LyricsTimestampSource.LINE_TIMESTAMPS else LyricsTimestampSource.NONE,
                validatedWordTiming = parsed.synced.orEmpty().any { !it.words.isNullOrEmpty() },
            )
            LyricsSearchResult(record, parsed.copy(diagnostics = diag), raw)
        }
    }

    private suspend fun get(url: String): String = withContext(Dispatchers.IO) {
        client.newCall(Request.Builder().url(url).header("User-Agent", "LYRA").build()).awaitResponse().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            response.body.readBoundedString(4L * 1024 * 1024).ifEmpty { throw IOException("empty") }
        }
    }

    private fun decodeRecord(json: JSONObject) = LrcLibRecord(
        id = json.optInt("id"), name = json.optString("trackName", json.optString("name")),
        artistName = json.optString("artistName"), albumName = json.optString("albumName"),
        duration = json.optDouble("duration", 0.0),
        plainLyrics = json.optString("plainLyrics").takeUnless { it.isBlank() || it == "null" },
        syncedLyrics = json.optString("syncedLyrics").takeUnless { it.isBlank() || it == "null" },
    )

    private fun hasContent(lyrics: Lyrics) = !lyrics.synced.isNullOrEmpty() || !lyrics.plain.isNullOrEmpty()

    private data class CachedLyricsEnvelope(
        val raw: String,
        val durationMs: Long,
        val providerId: String,
        val matchedTitle: String,
        val matchedArtist: String,
        val matchedAlbum: String,
        val matchedDurationSec: Int,
        val versionMatchScore: Float,
        val timestampSource: LyricsTimestampSource,
    )

    private fun decodeCachedMeta(text: String): CachedLyricsEnvelope? = runCatching {
        val obj = JSONObject(text)
        if (obj.optInt("version") != CACHE_FORMAT_VERSION) return null
        val raw = obj.optString("raw").takeIf { it.isNotBlank() } ?: return null
        val srcName = obj.optString("timestampSource")
        val src = LyricsTimestampSource.entries.firstOrNull { it.name == srcName }
            ?: LyricsTimestampSource.PROVIDER_ENHANCED_LRC
        CachedLyricsEnvelope(
            raw = raw,
            durationMs = obj.optLong("durationMs", 0L),
            providerId = obj.optString("providerId", "cache"),
            matchedTitle = obj.optString("matchedTitle"),
            matchedArtist = obj.optString("matchedArtist"),
            matchedAlbum = obj.optString("matchedAlbum"),
            matchedDurationSec = obj.optInt("matchedDurationSec", 0),
            versionMatchScore = obj.optDouble("versionMatchScore", 1.0).toFloat(),
            timestampSource = src,
        )
    }.getOrNull()

    companion object {
        private const val CACHE_FORMAT_VERSION = 2
    }
}

private fun formatStoredTimestamp(timeMs: Int): String {
    val safeMs = timeMs.coerceAtLeast(0)
    val minutes = safeMs / 60_000
    val seconds = safeMs / 1000 % 60
    val hundredths = safeMs % 1000 / 10
    return String.format(java.util.Locale.ROOT, "%02d:%02d.%02d", minutes, seconds, hundredths)
}

internal fun Lyrics.toStoredText(): String = synced?.joinToString("\n") { line ->
    val lineStamp = "[${formatStoredTimestamp(line.time)}]"
    val words = line.words
    if (words.isNullOrEmpty()) {
        lineStamp + line.line
    } else {
        buildString {
            append(lineStamp)
            words.forEachIndexed { idx, w ->
                if (idx > 0 && w.startsNewWord) append(' ')
                append('<').append(formatStoredTimestamp(w.time)).append('>').append(w.word)
            }
        }
    }
} ?: plain.orEmpty().joinToString("\n")
