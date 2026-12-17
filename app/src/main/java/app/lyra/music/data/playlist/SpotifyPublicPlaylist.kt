package app.lyra.music.data.playlist

import app.lyra.music.data.youtube.YouTubeMusic
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import app.lyra.music.data.Music
import app.lyra.music.data.MusicKind
import app.lyra.music.data.spotify.canonicalMusicUri
import app.lyra.music.data.spotify.spotifyLocalTrack

/** A Spotify playlist id from an open.spotify.com link or a `spotify:playlist:` URI. */
fun spotifyPlaylistId(input: String): String? {
    val text = input.trim()
    canonicalMusicUri(text)?.takeIf { it.startsWith("spotify:playlist:") }?.let { return it.substringAfterLast(':') }
    val url = text.toHttpUrlOrNull() ?: return null
    if (!url.host.endsWith("spotify.com") && url.host != "spotify.link") return null
    val segments = url.pathSegments
    val id = segments.getOrNull(segments.indexOf("playlist") + 1).takeIf { segments.contains("playlist") } ?: return null
    return id.takeIf { canonicalMusicUri("spotify:playlist:$it") != null }
}

/**
 * Reads a public Spotify playlist without an account. Uses Spotify's anonymous embed session token
 * with Pathfinder (`fetchPlaylist`) to paginate through all tracks (>100), full album artwork, and
 * the playlist poster, falling back to the embed `__NEXT_DATA__` payload if needed.
 */
internal object SpotifyPublicPlaylist {
    private const val PATHFINDER_URL = "https://api-partner.spotify.com/pathfinder/v1/query"
    private const val FETCH_PLAYLIST_HASH = "b39f62e9b566aa849b1780927de1450f47e02c54abf1e66e513f96e849591e41"
    private const val PAGE_LIMIT = 100
    private const val MAX_TRACKS = 5_000
    private const val USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"
    private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

    data class Content(val name: String, val imageUrl: String?, val tracks: List<Music>)

    internal data class PageResult(
        val name: String,
        val imageUrl: String?,
        val tracks: List<Music>,
        val total: Int,
        val hasMore: Boolean,
        val rawCount: Int,
    )

    fun read(id: String): Content {
        require(canonicalMusicUri("spotify:playlist:$id") != null)
        val html = fetchEmbedHtml("playlist", id)
        val token = extractEmbedToken(html)
        if (token != null) {
            val pathfinder = runCatching { readAllViaPathfinder(id, token) }.getOrNull()
            if (pathfinder != null && pathfinder.tracks.isNotEmpty()) {
                return pathfinder
            }
        }
        return parse(html) ?: throw IOException("This Spotify playlist could not be read.")
    }

    fun readPage(id: String, offset: Int, limit: Int = PAGE_LIMIT): PageResult {
        require(canonicalMusicUri("spotify:playlist:$id") != null)
        val safeOffset = offset.coerceAtLeast(0)
        val html = fetchEmbedHtml("playlist", id)
        val token = extractEmbedToken(html)
        if (token != null) {
            val page = runCatching { fetchPathfinderPage(id, token, safeOffset, limit.coerceIn(1, PAGE_LIMIT)) }.getOrNull()
            if (page != null && page.tracks.isNotEmpty()) return page
        }
        if (safeOffset == 0) {
            val embed = parse(html) ?: throw IOException("This Spotify playlist could not be read.")
            return PageResult(
                name = embed.name,
                imageUrl = embed.imageUrl,
                tracks = embed.tracks,
                total = embed.tracks.size,
                hasMore = false,
                rawCount = embed.tracks.size,
            )
        }
        throw IOException("This Spotify playlist page could not be read.")
    }

    /** Public oEmbed metadata returns a reliable square thumbnail URL for a Spotify track without auth. */
    fun readTrackThumbnail(trackId: String): String? {
        val cleanId = trackId.substringAfterLast(':').trim()
        if (canonicalMusicUri("spotify:track:$cleanId") == null) return null
        val request = Request.Builder()
            .url("https://open.spotify.com/oembed?url=https://open.spotify.com/track/$cleanId")
            .header("User-Agent", USER_AGENT)
            .build()
        return runCatching {
            YouTubeMusic.http.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@use null
                val body = response.body.string()
                if (body.isBlank()) return@use null
                JSONObject(body).optString("thumbnail_url").takeIf(String::isNotBlank)
            }
        }.getOrNull()
    }

    fun readTrack(id: String): Music? = readEntity("track", id).tracks.firstOrNull()

    fun readEntity(kind: String, id: String): Content {
        require(kind in setOf("track", "album", "artist", "playlist"))
        require(canonicalMusicUri("spotify:$kind:$id") != null)
        if (kind == "playlist") return read(id)
        val html = fetchEmbedHtml(kind, id)
        return parse(html) ?: throw IOException("This Spotify playlist could not be read.")
    }

    private fun fetchEmbedHtml(kind: String, id: String): String {
        val request = Request.Builder()
            .url("https://open.spotify.com/embed/$kind/$id")
            .header("User-Agent", USER_AGENT)
            .build()
        return YouTubeMusic.http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("Spotify answered ${response.code}.")
            response.body.string()
        }
    }

    private fun readAllViaPathfinder(id: String, token: String): Content {
        val tracks = ArrayList<Music>()
        val seenIds = HashSet<String>()
        var playlistName = ""
        var playlistCover: String? = null
        var offset = 0
        while (tracks.size < MAX_TRACKS) {
            val page = fetchPathfinderPage(id, token, offset, PAGE_LIMIT)
            if (playlistName.isBlank() && page.name.isNotBlank()) playlistName = page.name
            if (playlistCover == null && page.imageUrl != null) playlistCover = page.imageUrl
            for (track in page.tracks) {
                if (seenIds.add(track.id)) tracks += track
            }
            if (!page.hasMore || page.rawCount <= 0) break
            offset += page.rawCount
        }
        return Content(playlistName, playlistCover, tracks)
    }

    private fun fetchPathfinderPage(id: String, token: String, offset: Int, limit: Int): PageResult {
        val payload = JSONObject()
            .put(
                "variables",
                JSONObject()
                    .put("uri", "spotify:playlist:$id")
                    .put("offset", offset)
                    .put("limit", limit)
                    .put("enableWatchFeedEntrypoint", false),
            )
            .put("operationName", "fetchPlaylist")
            .put(
                "extensions",
                JSONObject().put(
                    "persistedQuery",
                    JSONObject()
                        .put("version", 1)
                        .put("sha256Hash", FETCH_PLAYLIST_HASH),
                ),
            )
        val request = Request.Builder()
            .url(PATHFINDER_URL)
            .post(payload.toString().toRequestBody(JSON_MEDIA))
            .header("Authorization", "Bearer $token")
            .header("User-Agent", USER_AGENT)
            .build()
        val body = YouTubeMusic.http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("Spotify Pathfinder answered ${response.code}.")
            response.body.string()
        }
        return parsePathfinderPage(body) ?: throw IOException("Spotify Pathfinder returned no playlist data.")
    }

    internal fun extractEmbedToken(html: String): String? {
        val data = Regex("""<script id="__NEXT_DATA__" type="application/json">(.*?)</script>""", RegexOption.DOT_MATCHES_ALL)
            .find(html)?.groupValues?.get(1)
        if (data != null) {
            val token = runCatching {
                JSONObject(data).optJSONObject("props")?.optJSONObject("pageProps")
                    ?.optJSONObject("state")?.optJSONObject("settings")?.optJSONObject("session")
                    ?.optString("accessToken")?.takeIf(String::isNotBlank)
            }.getOrNull()
            if (token != null) return token
        }
        return Regex(""""accessToken"\s*:\s*"([^"]+)"""").find(html)?.groupValues?.get(1)?.takeIf(String::isNotBlank)
    }

    internal fun parsePathfinderPage(json: String): PageResult? {
        val playlist = runCatching { JSONObject(json) }.getOrNull()
            ?.optJSONObject("data")?.optJSONObject("playlistV2") ?: return null
        val name = playlist.optString("name").trim()
        val cover = bestImageUrl(playlist.optJSONObject("images")?.optJSONArray("items")?.optJSONObject(0)?.optJSONArray("sources"))
        val content = playlist.optJSONObject("content") ?: return null
        val totalCount = content.optInt("totalCount", 0)
        val offset = content.optJSONObject("pagingInfo")?.optInt("offset", 0) ?: 0
        val items = content.optJSONArray("items") ?: JSONArray()
        val rawCount = items.length()
        val tracks = ArrayList<Music>(rawCount)
        for (i in 0 until rawCount) {
            val data = items.optJSONObject(i)?.optJSONObject("itemV2")?.optJSONObject("data") ?: continue
            val uri = data.optString("uri")
            val parsed = spotifyLocalTrack(uri)
                ?: canonicalMusicUri(uri)?.takeIf { it.startsWith("spotify:track:") }?.let { canonicalId ->
                    val title = data.optString("name").trim()
                    if (title.isBlank()) return@let null
                    val artistsArray = data.optJSONObject("artists")?.optJSONArray("items")
                    val subtitle = (0 until (artistsArray?.length() ?: 0))
                        .mapNotNull { artistsArray?.optJSONObject(it)?.optJSONObject("profile")?.optString("name")?.trim()?.takeIf(String::isNotBlank) }
                        .joinToString(", ")
                    val albumObj = data.optJSONObject("albumOfTrack")
                    val albumName = albumObj?.optString("name").orEmpty().trim()
                    val trackImage = bestImageUrl(albumObj?.optJSONObject("coverArt")?.optJSONArray("sources"))
                    val durationMs = data.optJSONObject("trackDuration")?.optInt("totalMilliseconds", 0) ?: 0
                    Music(
                        id = canonicalId,
                        title = title,
                        subtitle = subtitle,
                        kind = MusicKind.Track,
                        imageUrl = trackImage,
                        album = albumName,
                        durationMs = durationMs.coerceAtLeast(0),
                    )
                }
            if (parsed != null) tracks += parsed
        }
        val effectiveTotal = totalCount.coerceAtLeast(offset + rawCount)
        val hasMore = rawCount > 0 && offset + rawCount < effectiveTotal
        return PageResult(
            name = name,
            imageUrl = cover,
            tracks = tracks,
            total = effectiveTotal,
            hasMore = hasMore,
            rawCount = rawCount,
        )
    }

    private fun bestImageUrl(sources: JSONArray?): String? {
        if (sources == null || sources.length() == 0) return null
        var bestUrl: String? = null
        var bestWidth = -1
        for (i in 0 until sources.length()) {
            val src = sources.optJSONObject(i) ?: continue
            val url = src.optString("url").takeIf(String::isNotBlank) ?: continue
            val w = src.optInt("width", 0)
            if (bestUrl == null || w > bestWidth) {
                bestUrl = url
                bestWidth = w
            }
        }
        return bestUrl
    }

    internal fun parse(html: String): Content? {
        val data = Regex("""<script id="__NEXT_DATA__" type="application/json">(.*?)</script>""", RegexOption.DOT_MATCHES_ALL)
            .find(html)?.groupValues?.get(1) ?: return null
        val entity = JSONObject(data).optJSONObject("props")?.optJSONObject("pageProps")?.optJSONObject("state")
            ?.optJSONObject("data")?.optJSONObject("entity") ?: return null
        val list = entity.optJSONArray("trackList")
        val tracks = (0 until (list?.length() ?: 0)).mapNotNull { list?.optJSONObject(it) }.mapNotNull { row ->
            val uri = row.optString("uri")
            spotifyLocalTrack(uri) ?: canonicalMusicUri(uri)?.takeIf { it.startsWith("spotify:track:") }?.let { id ->
                val rowImage = row.optString("imageUrl").takeIf(String::isNotBlank)
                    ?: bestImageUrl(row.optJSONObject("coverArt")?.optJSONArray("sources"))
                Music(id = id, title = row.optString("title"), subtitle = row.optString("subtitle"), kind = MusicKind.Track,
                    imageUrl = rowImage, durationMs = row.optInt("duration"))
            }
        }
        val image = bestImageUrl(entity.optJSONObject("coverArt")?.optJSONArray("sources"))
        val name = entity.optString("name").ifBlank { entity.optString("title") }
        val directTrack = entity.optString("uri").takeIf { it.startsWith("spotify:track:") }
            ?.let(::canonicalMusicUri)?.let { id ->
                Music(id = id, title = name, subtitle = entity.optString("subtitle"), kind = MusicKind.Track,
                    imageUrl = image, durationMs = entity.optInt("duration"))
            }
        return Content(name, image, tracks.ifEmpty { listOfNotNull(directTrack) })
    }
}
