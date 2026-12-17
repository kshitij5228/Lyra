package app.lyra.music.data.lyrics

import androidx.annotation.StringRes
import app.lyra.music.R
import app.lyra.music.data.awaitResponse
import app.lyra.music.data.model.LyricsTimestampSource
import app.lyra.music.data.readBoundedString
import kotlinx.coroutines.CancellationException
import java.io.ByteArrayInputStream
import java.text.Normalizer
import java.util.Base64
import java.util.Locale
import java.util.zip.InflaterInputStream
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

/**
 * The third-party lyrics services, in their default order. Each one receives the
 * title, artist, album and duration of the track, and nothing else.
 * [wordTimed] says whether it can return a timing for every word.
 */
enum class LyricsProvider(val key: String, val label: String, @StringRes val detail: Int, val wordTimed: Boolean) {
    LRC_RED("lrcred", "lrc.red", R.string.lyrics_provider_lrcred, true),
    BETTER_LYRICS("betterlyrics", "BetterLyrics", R.string.lyrics_provider_betterlyrics, true),
    LYRICS_PLUS("lyricsplus", "LyricsPlus", R.string.lyrics_provider_lyricsplus, true),
    UNISON("unison", "Unison", R.string.lyrics_provider_unison, true),
    LRCLIB("lrclib", "LRCLIB", R.string.lyrics_provider_lrclib, false),
    KUGOU("kugou", "KuGou", R.string.lyrics_provider_kugou, false);

    companion object {
        fun of(key: String): LyricsProvider? = entries.firstOrNull { it.key == key }
    }
}

/** What a provider is asked: names as the catalogue shows them and a length in whole seconds. */
data class LyricsQuery(val title: String, val artist: String, val album: String, val seconds: Int)

internal data class LyricsProviderAnswer(
    val raw: String,
    val matchedTitle: String = "",
    val matchedArtist: String = "",
    val matchedAlbum: String = "",
    val matchedDurationSec: Int = 0,
    val versionMatchScore: Float = 1f,
    val timestampSource: LyricsTimestampSource = LyricsTimestampSource.PROVIDER_ENHANCED_LRC,
)

/**
 * The requests behind [LyricsProvider]. Every answer is validated against track version,
 * artist, and duration before being returned.
 */
internal class LyricsProviders(private val client: OkHttpClient) {
    @Volatile private var lyricsPlusHost: String? = null

    suspend fun fetch(provider: LyricsProvider, query: LyricsQuery): String? =
        fetchDetailed(provider, query)?.raw

    suspend fun fetchDetailed(provider: LyricsProvider, query: LyricsQuery): LyricsProviderAnswer? = when (provider) {
        LyricsProvider.LRC_RED -> lrcRed(query)
        LyricsProvider.BETTER_LYRICS -> betterLyrics(query)
        LyricsProvider.LYRICS_PLUS -> lyricsPlus(query)
        LyricsProvider.UNISON -> unison(query)
        LyricsProvider.LRCLIB -> null // Asked by LyricsRepository directly with search/scoring.
        LyricsProvider.KUGOU -> kuGou(query)
    }

    /** Apple-timed TTML filed by ISRC: a search for the recording, then its document. */
    private suspend fun lrcRed(query: LyricsQuery): LyricsProviderAnswer? {
        val search = "https://lrc.red/search.json".toHttpUrl().newBuilder()
            .addQueryParameter("q", "${query.title} ${query.artist}".trim()).build()
        val hits = get(search.toString())?.let { runCatching { JSONObject(it).optJSONArray("hits") }.getOrNull() } ?: return null
        val candidates = (0 until hits.length()).mapNotNull { idx ->
            val obj = hits.optJSONObject(idx) ?: return@mapNotNull null
            LyricsMatching.Candidate(
                isrc = obj.optString("isrc"),
                title = obj.optString("title"),
                artist = obj.optString("artist"),
                seconds = obj.optDouble("duration", -1.0),
                album = obj.optString("album"),
            )
        }
        val best = LyricsMatching.pickBestCandidate(candidates, query) ?: return null
        val raw = get("https://lrc.red/s/${best.isrc}.ttml")?.takeIf(LyricsMatching::looksLikeTtml) ?: return null
        val score = LyricsMatching.scoreCandidate(best, query) ?: return null
        return LyricsProviderAnswer(
            raw = raw,
            matchedTitle = best.title,
            matchedArtist = best.artist,
            matchedAlbum = best.album,
            matchedDurationSec = if (best.seconds > 0) best.seconds.roundToInt() else query.seconds,
            versionMatchScore = score,
            timestampSource = LyricsTimestampSource.PROVIDER_NATIVE_SYLLABLE,
        )
    }

    private suspend fun betterLyrics(query: LyricsQuery): LyricsProviderAnswer? {
        val url = "https://lyrics-api.boidu.dev/getLyrics".toHttpUrl().newBuilder()
            .addQueryParameter("s", query.title).addQueryParameter("a", query.artist)
            .apply {
                if (query.seconds > 0) addQueryParameter("d", query.seconds.toString())
                if (query.album.isNotBlank()) addQueryParameter("al", query.album)
            }.build()
        val body = get(url.toString()) ?: return null
        val json = runCatching { JSONObject(body) }.getOrNull() ?: return null
        val ttml = json.optNonBlankString("ttml")?.takeIf(LyricsMatching::looksLikeTtml) ?: return null
        val returnedTitle = json.optNonBlankString("title") ?: json.optNonBlankString("song")
        val returnedArtist = json.optNonBlankString("artist")
        val returnedDuration = json.optPositiveDouble("duration")
        val score = LyricsMatching.validateReturnedMetadata(
            query = query,
            returnedTitle = returnedTitle,
            returnedArtist = returnedArtist,
            returnedDurationSec = returnedDuration,
        ) ?: return null
        return LyricsProviderAnswer(
            raw = ttml,
            matchedTitle = returnedTitle ?: query.title,
            matchedArtist = returnedArtist ?: query.artist,
            matchedAlbum = query.album,
            matchedDurationSec = returnedDuration?.roundToInt() ?: query.seconds,
            versionMatchScore = score,
            timestampSource = LyricsTimestampSource.PROVIDER_NATIVE_SYLLABLE,
        )
    }

    private suspend fun lyricsPlus(query: LyricsQuery): LyricsProviderAnswer? {
        suspend fun ask(host: String): LyricsProviderAnswer? {
            val url = "$host/v2/lyrics/get".toHttpUrl().newBuilder()
                .addQueryParameter("title", query.title).addQueryParameter("artist", query.artist)
                .apply {
                    if (query.seconds > 0) addQueryParameter("duration", query.seconds.toString())
                    if (query.album.isNotBlank()) addQueryParameter("album", query.album)
                }.build()
            val rawJson = get(url.toString()) ?: return null
            val obj = runCatching { JSONObject(rawJson) }.getOrNull() ?: return null
            val meta = obj.optJSONObject("metadata")
            val retTitle = meta?.optNonBlankString("title") ?: obj.optNonBlankString("title")
            val retArtist = meta?.optNonBlankString("artist") ?: obj.optNonBlankString("artist")
            val retDuration = (meta?.optPositiveDouble("duration") ?: obj.optPositiveDouble("duration"))
                ?.let { if (it > 1_000.0) it / 1_000.0 else it }
                ?.takeIf { it > 0.0 }
            val score = LyricsMatching.validateReturnedMetadata(
                query = query,
                returnedTitle = retTitle,
                returnedArtist = retArtist,
                returnedDurationSec = retDuration,
            ) ?: return null
            val lrc = LyricsMatching.lyricsPlusToLrc(rawJson) ?: return null
            val lyricsType = obj.optString("type")
            val tsSource = if (lyricsType.equals("Word", ignoreCase = true) || lyricsType.equals("Syllable", ignoreCase = true)) {
                LyricsTimestampSource.PROVIDER_NATIVE_SYLLABLE
            } else {
                LyricsTimestampSource.LINE_TIMESTAMPS
            }
            return LyricsProviderAnswer(
                raw = lrc,
                matchedTitle = retTitle ?: query.title,
                matchedArtist = retArtist ?: query.artist,
                matchedAlbum = query.album,
                matchedDurationSec = retDuration?.roundToInt() ?: query.seconds,
                versionMatchScore = score,
                timestampSource = tsSource,
            )
        }
        lyricsPlusHost?.let { host -> ask(host)?.let { return it } }
        return withTimeoutOrNull(8_000) {
            channelFlow {
                LYRICS_PLUS_MIRRORS.filter { it != lyricsPlusHost }.forEach { host ->
                    launch { ask(host)?.let { send(host to it) } }
                }
            }.firstOrNull()
        }?.let { (host, answer) -> lyricsPlusHost = host; answer }
    }

    private suspend fun unison(query: LyricsQuery): LyricsProviderAnswer? {
        val url = "https://unison.boidu.dev/lyrics".toHttpUrl().newBuilder()
            .addQueryParameter("song", query.title).addQueryParameter("artist", query.artist)
            .apply {
                if (query.album.isNotBlank()) addQueryParameter("album", query.album)
                if (query.seconds > 0) addQueryParameter("duration", query.seconds.toString())
            }.build()
        val json = get(url.toString())?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return null
        if (!json.optBoolean("success")) return null
        val data = json.optJSONObject("data") ?: return null
        val raw = data.optNonBlankString("lyrics") ?: return null
        val retTitle = data.optNonBlankString("title") ?: data.optNonBlankString("song")
        val retArtist = data.optNonBlankString("artist")
        val retDuration = data.optPositiveDouble("duration")
        val score = LyricsMatching.validateReturnedMetadata(
            query = query,
            returnedTitle = retTitle,
            returnedArtist = retArtist,
            returnedDurationSec = retDuration,
        ) ?: return null
        return LyricsProviderAnswer(
            raw = raw,
            matchedTitle = retTitle ?: query.title,
            matchedArtist = retArtist ?: query.artist,
            matchedAlbum = query.album,
            matchedDurationSec = retDuration?.roundToInt() ?: query.seconds,
            versionMatchScore = score,
            timestampSource = LyricsTimestampSource.PROVIDER_ENHANCED_LRC,
        )
    }

    /** Searches KuGou with version context preserved and scores all candidates instead of blindly picking index 0. */
    private suspend fun kuGou(query: LyricsQuery): LyricsProviderAnswer? {
        val searchTitle = if (LyricsMatching.hasVersionQualifiers(query.title)) {
            query.title
        } else {
            LyricsMatching.withoutBrackets(query.title)
        }
        val keyword = "$searchTitle - ${LyricsMatching.withoutBrackets(query.artist)}".trim()
        val search = "https://lyrics.kugou.com/search".toHttpUrl().newBuilder()
            .addQueryParameter("ver", "1").addQueryParameter("man", "yes").addQueryParameter("client", "pc")
            .addQueryParameter("keyword", keyword)
            .apply { if (query.seconds > 0) addQueryParameter("duration", (query.seconds * 1000L).toString()) }
            .build()
        val candidatesArray = get(search.toString())
            ?.let { runCatching { JSONObject(it).optJSONArray("candidates") }.getOrNull() } ?: return null
        if (candidatesArray.length() == 0) return null

        val scored = buildList {
            for (i in 0 until minOf(10, candidatesArray.length())) {
                val obj = candidatesArray.optJSONObject(i) ?: continue
                val songName = obj.optString("song")
                val singer = obj.optString("singer")
                val durMs = obj.optLong("duration", -1L)
                val durSec = if (durMs > 0L) durMs / 1000.0 else -1.0
                val cand = LyricsMatching.Candidate(
                    isrc = obj.optString("id"),
                    title = songName,
                    artist = singer,
                    seconds = durSec,
                )
                val matchScore = LyricsMatching.scoreMetadataRelaxed(cand, query) ?: continue
                add(Triple(matchScore, cand, obj))
            }
        }.sortedByDescending { it.first }

        for ((score, cand, candidateObj) in scored) {
            val id = candidateObj.optString("id")
            val accesskey = candidateObj.optString("accesskey")
            if (id.isBlank() || accesskey.isBlank()) continue
            val krcUrl = "https://lyrics.kugou.com/download".toHttpUrl().newBuilder()
                .addQueryParameter("ver", "1").addQueryParameter("client", "pc").addQueryParameter("fmt", "krc")
                .addQueryParameter("charset", "utf8").addQueryParameter("id", id)
                .addQueryParameter("accesskey", accesskey).build().toString()
            val krcContent = get(krcUrl)
                ?.let { runCatching { JSONObject(it).optNonBlankString("content") }.getOrNull() }
            val krcDecoded = krcContent?.let(::decodeKuGouKrcOrText)
            val cleanedKrc = krcDecoded?.let(LyricsMatching::cleanKuGouContent)
            if (cleanedKrc != null) {
                val hasWordTiming = KRC_LINE.containsMatchIn(cleanedKrc)
                return LyricsProviderAnswer(
                    raw = cleanedKrc,
                    matchedTitle = cand.title,
                    matchedArtist = cand.artist,
                    matchedDurationSec = if (cand.seconds > 0) cand.seconds.roundToInt() else query.seconds,
                    versionMatchScore = score,
                    timestampSource = if (hasWordTiming) {
                        LyricsTimestampSource.PROVIDER_ENHANCED_LRC
                    } else {
                        LyricsTimestampSource.LINE_TIMESTAMPS
                    },
                )
            }

            val lrcUrl = krcUrl.replace("fmt=krc", "fmt=lrc")
            val lrcContent = get(lrcUrl)
                ?.let { runCatching { JSONObject(it).optNonBlankString("content") }.getOrNull() }
                ?: continue
            val lrcDecoded = runCatching { String(Base64.getDecoder().decode(lrcContent), Charsets.UTF_8) }.getOrNull()
                ?: continue
            val cleanedLrc = LyricsMatching.cleanKuGou(lrcDecoded) ?: continue
            return LyricsProviderAnswer(
                raw = cleanedLrc,
                matchedTitle = cand.title,
                matchedArtist = cand.artist,
                matchedDurationSec = if (cand.seconds > 0) cand.seconds.roundToInt() else query.seconds,
                versionMatchScore = score,
                timestampSource = LyricsTimestampSource.LINE_TIMESTAMPS,
            )
        }
        return null
    }

    private suspend fun get(url: String): String? = withContext(Dispatchers.IO) {
        try {
            client.newCall(Request.Builder().url(url).header("User-Agent", "LYRA").header("Accept", "application/json").build())
                .awaitResponse().use { response ->
                    if (response.isSuccessful) response.body.readBoundedString(MAX_LYRICS_RESPONSE_BYTES) else null
                }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            null
        }
    }

    private fun JSONObject.optNonBlankString(key: String): String? =
        if (!has(key) || isNull(key)) null
        else optString(key, "").takeIf { it.isNotBlank() && !it.equals("null", ignoreCase = true) }

    private fun JSONObject.optPositiveDouble(key: String): Double? =
        if (!has(key) || isNull(key)) null
        else optDouble(key, Double.NaN).takeIf { !it.isNaN() && it > 0.0 }

    private fun decodeKuGouKrcOrText(base64Content: String): String? = runCatching {
        val rawBytes = Base64.getDecoder().decode(base64Content)
        if (rawBytes.size > 4 &&
            rawBytes[0] == 'k'.code.toByte() &&
            rawBytes[1] == 'r'.code.toByte() &&
            rawBytes[2] == 'c'.code.toByte() &&
            rawBytes[3] == '1'.code.toByte()
        ) {
            val payload = ByteArray(rawBytes.size - 4)
            for (i in payload.indices) {
                payload[i] = (rawBytes[i + 4].toInt() xor KUGOU_KRC_KEY[i % KUGOU_KRC_KEY.size]).toByte()
            }
            InflaterInputStream(ByteArrayInputStream(payload)).use { inflated ->
                inflated.readBytes().toString(Charsets.UTF_8)
            }
        } else {
            String(rawBytes, Charsets.UTF_8)
        }
    }.getOrNull()

    private companion object {
        const val MAX_LYRICS_RESPONSE_BYTES = 4L * 1024 * 1024
        val KRC_LINE = Regex("""^\[\d+,\d+]""", RegexOption.MULTILINE)
        val KUGOU_KRC_KEY = intArrayOf(
            64, 71, 97, 119, 94, 50, 116, 71,
            81, 54, 49, 45, 206, 210, 110, 105,
        )
        val LYRICS_PLUS_MIRRORS = listOf(
            "https://lyricsplus.prjktla.my.id",
            "https://lyricsplus.atomix.one",
            "https://lyricsplus.binimum.org",
            "https://lyricsplus.prjktla.workers.dev",
            "https://lyricsplus-seven.vercel.app",
            "https://lyrics-plus-backend.vercel.app",
        )
    }
}

/** Version-aware, duration-checked matching shared across lyrics providers and repository fallbacks. */
internal object LyricsMatching {
    data class Candidate(
        val isrc: String,
        val title: String,
        val artist: String,
        val seconds: Double,
        val album: String = "",
    )

    private val ISRC = Regex("[A-Z]{2}[A-Z0-9]{3}\\d{7}")
    private val BRACKETS = Regex("[(\\[（][^)\\]）]*[)\\]）]")
    private val ARTIST_SPLIT = Regex("\\s*(?:,|&|;|/|\\s+and\\s+|\\s+x\\s+|\\s+feat\\.?\\s+|\\s+ft\\.?\\s+|\\s+with\\s+)\\s*", RegexOption.IGNORE_CASE)

    /** Words that distinguish alternate recordings / language editions / edits (excluding reissues like remaster/deluxe). */
    private val VERSION_WORDS = setOf(
        "live", "remix", "mix", "acoustic", "unplugged", "instrumental", "karaoke", "cappella", "acapella",
        "demo", "edit", "version", "cover", "sped", "slowed", "reverb", "nightcore", "extended", "orchestral",
        "lofi", "8d", "clean", "explicit", "radio", "short", "tv", "reprise", "mono", "stereo", "vip", "pt", "part",
        "spanish", "english", "hindi", "marathi", "japanese", "korean", "french", "arabic", "tamil", "telugu", "punjabi",
    )

    fun hasVersionQualifiers(title: String): Boolean = versionWords(title).isNotEmpty()

    fun pickRecording(hits: List<Candidate>, query: LyricsQuery): String? =
        pickBestCandidate(hits, query)?.isrc

    fun pickBestCandidate(hits: List<Candidate>, query: LyricsQuery): Candidate? {
        val isrcHits = hits.filter { ISRC.matches(it.isrc) }
        return isrcHits.mapNotNull { hit ->
            val score = scoreCandidate(hit, query) ?: return@mapNotNull null
            Triple(score, durationGapForRanking(hit, query), hit)
        }.sortedWith(compareByDescending<Triple<Float, Double, Candidate>> { it.first }.thenBy { it.second })
            .firstOrNull()
            ?.third
    }

    fun scoreCandidate(hit: Candidate, query: LyricsQuery): Float? {
        val title = core(query.title)
        val version = versionWords(query.title)
        val artists = artists(query.artist)
        if (title.isBlank() || core(hit.title) != title) return null
        if (versionWords(hit.title) != version) return null
        if (artists.isNotEmpty()) {
            val hitArtists = artists(hit.artist)
            if (hitArtists.none { it in artists }) return null
        }
        if (query.seconds > 0 && hit.seconds > 0) {
            val gap = abs(hit.seconds - query.seconds)
            if (gap > 3.5) return null
            val albumBonus = if (query.album.isNotBlank() && hit.album.isNotBlank() && normalized(hit.album) == normalized(query.album)) 0.08f else 0f
            return (0.92f - (gap.toFloat() * 0.05f) + albumBonus).coerceIn(0.6f, 1.0f)
        }
        if (query.seconds > 0 && hit.seconds <= 0) {
            // Missing hit duration never gets a 0.0s duration bonus.
            return 0.65f
        }
        return 0.80f
    }

    fun scoreMetadataRelaxed(hit: Candidate, query: LyricsQuery, maxDurationGapSec: Double = 5.0): Float? {
        val queryCore = core(query.title)
        val hitCore = core(hit.title)
        if (queryCore.isBlank() || hitCore != queryCore) return null
        if (versionWords(query.title) != versionWords(hit.title)) return null

        val queryArtists = artists(query.artist)
        if (queryArtists.isNotEmpty()) {
            val hitArtists = artists(hit.artist)
            if (hitArtists.none { it in queryArtists }) return null
        }

        if (query.seconds > 0 && hit.seconds > 0) {
            val gap = abs(hit.seconds - query.seconds)
            if (gap > maxDurationGapSec) return null
            val albumBonus = if (query.album.isNotBlank() && hit.album.isNotBlank() && normalized(hit.album) == normalized(query.album)) 0.10f else 0f
            return (0.90f - (gap.toFloat() * 0.04f) + albumBonus).coerceIn(0.55f, 1.0f)
        }
        return if (query.seconds > 0) 0.60f else 0.78f
    }

    fun validateReturnedMetadata(
        query: LyricsQuery,
        returnedTitle: String?,
        returnedArtist: String?,
        returnedDurationSec: Double?,
    ): Float? {
        if (returnedTitle != null) {
            if (core(returnedTitle) != core(query.title)) return null
            if (versionWords(returnedTitle) != versionWords(query.title)) return null
        }
        if (returnedArtist != null) {
            val queryArtists = artists(query.artist)
            val hitArtists = artists(returnedArtist)
            if (queryArtists.isNotEmpty() && hitArtists.isNotEmpty() && hitArtists.none { it in queryArtists }) {
                return null
            }
        }
        if (query.seconds > 0 && returnedDurationSec != null && returnedDurationSec > 0) {
            val gap = abs(returnedDurationSec - query.seconds)
            if (gap > 6.0) return null
            return (0.95f - (gap.toFloat() * 0.03f)).coerceIn(0.6f, 1.0f)
        }
        return 0.85f
    }

    private fun durationGapForRanking(hit: Candidate, query: LyricsQuery): Double =
        if (query.seconds > 0 && hit.seconds > 0) abs(hit.seconds - query.seconds) else 999.0

    fun withoutBrackets(value: String): String = value.replace(BRACKETS, "").trim().ifEmpty { value }

    fun looksLikeTtml(value: String): Boolean = value.contains("<tt", ignoreCase = true) && value.contains("<p", ignoreCase = true)

    fun lyricsPlusToLrc(body: String): String? {
        val lines = runCatching { JSONObject(body).optJSONArray("lyrics") }.getOrNull() ?: return null
        val out = buildString {
            for (index in 0 until lines.length()) {
                val line = lines.optJSONObject(index) ?: continue
                if (!line.has("time")) continue
                val start = line.optLong("time")
                val syllables = line.optJSONArray("syllabus") ?: JSONArray()
                val body = if (syllables.length() > 0) buildString {
                    for (s in 0 until syllables.length()) {
                        val syllable = syllables.optJSONObject(s) ?: continue
                        val text = syllable.optString("text").replace('\n', ' ')
                        if (text.isBlank()) { if (text.isNotEmpty()) append(' '); continue }
                        append('<').append(stamp(syllable.optLong("time", start))).append('>').append(text)
                    }
                } else line.optString("text").replace('\n', ' ')
                if (body.isBlank()) continue
                append('[').append(stamp(start)).append(']').append(body.trimEnd()).append('\n')
            }
        }
        return out.takeIf { it.isNotBlank() }
    }

    private val STAMPED = Regex("^\\[\\d{1,3}:\\d{2}(?:[.:]\\d{1,3})?](.*)$")
    private val KRC_STAMPED = Regex("^\\[\\d+,\\d+](.*)$")
    private val CREDIT = Regex("^[^:：]{1,24}[:：].+")

    fun cleanKuGouContent(raw: String): String? {
        val krcLines = raw.lines().map(String::trim).filter { KRC_STAMPED.matches(it) }
        if (krcLines.isNotEmpty()) {
            val cleanedKrc = krcLines.filterNot { line ->
                val plain = line.replace(Regex("<[^>]*>"), "").substringAfter(']').trim()
                CREDIT.matches(plain) || plain.contains("纯音乐")
            }
            if (cleanedKrc.isNotEmpty()) return cleanedKrc.joinToString("\n")
        }
        return cleanKuGou(raw)
    }

    fun cleanKuGou(lrc: String): String? {
        val lines = lrc.lines().map(String::trim).filter { STAMPED.matches(it) }
        fun text(line: String) = STAMPED.matchEntire(line)!!.groupValues[1].trim()
        var from = 0
        for (index in 0 until minOf(12, lines.size)) {
            if (CREDIT.matches(text(lines[index]))) from = index + 1 else if (index > 0) break
        }
        var until = lines.size
        for (index in lines.indices.reversed().take(6)) { if (index >= from && CREDIT.matches(text(lines[index]))) until = index else break }
        val kept = if (from < until) lines.subList(from, until) else emptyList()
        val sung = kept.map(::text).filter(String::isNotEmpty)
        if (sung.isEmpty() || sung.all { it.contains("纯音乐") }) return null
        return kept.joinToString("\n")
    }

    private fun stamp(ms: Long): String {
        val safe = ms.coerceAtLeast(0)
        return String.format(Locale.ROOT, "%02d:%02d.%03d", safe / 60_000, safe / 1000 % 60, safe % 1000)
    }

    private fun core(title: String): String = normalized(title.replace(BRACKETS, " ").substringBefore(" - ")).ifEmpty { normalized(title) }

    private fun versionWords(title: String): Set<String> {
        val bracketed = BRACKETS.findAll(title).joinToString(" ") { it.value }
        val afterDash = title.substringAfter(" - ", "")
        return normalized("$bracketed $afterDash").split(' ').filter { it in VERSION_WORDS }.toSet()
    }

    private fun artists(value: String): Set<String> = value.split(ARTIST_SPLIT).map(::normalized).filter(String::isNotEmpty).toSet()

    private fun normalized(value: String): String = Normalizer.normalize(value, Normalizer.Form.NFD)
        .replace(Regex("\\p{Mn}+"), "").lowercase(Locale.ROOT)
        .map { if (it.isLetterOrDigit()) it else ' ' }.joinToString("")
        .replace(Regex("\\s+"), " ").trim()
}
