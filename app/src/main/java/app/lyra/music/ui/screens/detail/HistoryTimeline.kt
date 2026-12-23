package app.lyra.music.ui.screens.detail

import app.lyra.music.data.HistoryEntry
import app.lyra.music.data.MusicSource
import app.lyra.music.data.source
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

internal const val HISTORY_PAGE_SIZE = 60

internal enum class HistorySourceFilter(val storageKey: String) {
    ALL("all"),
    LOCAL("local"),
    YOUTUBE("youtube"),
    SPOTIFY("spotify");

    fun matches(entry: HistoryEntry): Boolean = when (this) {
        ALL -> true
        LOCAL -> entry.track.source == MusicSource.Local
        YOUTUBE -> entry.track.source == MusicSource.YouTubeMusic
        SPOTIFY -> entry.track.source == MusicSource.Spotify
    }

    companion object {
        fun fromStorageKey(key: String?): HistorySourceFilter =
            entries.firstOrNull { it.storageKey == key } ?: ALL
    }
}

internal data class HistoryDayGroupData(
    val day: LocalDate,
    val label: String,
    val entries: List<HistoryEntry>,
)

internal data class HistoryPage(
    val items: List<HistoryEntry>,
    val hasMore: Boolean,
)

internal fun formatHistoryTime12h(
    playedAtMs: Long,
    zone: ZoneId = ZoneId.systemDefault(),
    locale: Locale = Locale.getDefault(),
): String {
    val formatter = DateTimeFormatter.ofPattern("h:mm a", locale)
    return Instant.ofEpochMilli(playedAtMs).atZone(zone).format(formatter)
}

internal fun formatHistoryDayLabel(
    day: LocalDate,
    today: LocalDate,
    todayLabel: String,
    yesterdayLabel: String,
    locale: Locale = Locale.getDefault(),
): String = when (day) {
    today -> todayLabel
    today.minusDays(1) -> yesterdayLabel
    else -> {
        val pattern = if (day.year == today.year) "EEEE, d MMMM" else "EEEE, d MMMM yyyy"
        day.format(DateTimeFormatter.ofPattern(pattern, locale))
            .replaceFirstChar { ch -> if (ch.isLowerCase()) ch.titlecase(locale) else ch.toString() }
    }
}

internal fun filterHistoryEntries(
    entries: List<HistoryEntry>,
    filter: HistorySourceFilter,
    query: String,
): List<HistoryEntry> {
    val normalizedQuery = query.trim().lowercase(Locale.ROOT)
    return entries
        .sortedByDescending(HistoryEntry::playedAt)
        .filter { entry ->
            if (!filter.matches(entry)) return@filter false
            if (normalizedQuery.isEmpty()) return@filter true
            entry.track.title.lowercase(Locale.ROOT).contains(normalizedQuery) ||
                entry.track.subtitle.lowercase(Locale.ROOT).contains(normalizedQuery) ||
                entry.track.album.lowercase(Locale.ROOT).contains(normalizedQuery)
        }
}

internal fun paginateHistory(entries: List<HistoryEntry>, limit: Int): HistoryPage {
    val safeLimit = limit.coerceAtLeast(0)
    return HistoryPage(
        items = entries.take(safeLimit),
        hasMore = entries.size > safeLimit,
    )
}

internal fun groupHistoryByLocalDate(
    entries: List<HistoryEntry>,
    today: LocalDate,
    zone: ZoneId,
    todayLabel: String,
    yesterdayLabel: String,
    locale: Locale = Locale.getDefault(),
): List<HistoryDayGroupData> {
    if (entries.isEmpty()) return emptyList()
    val grouped = LinkedHashMap<LocalDate, MutableList<HistoryEntry>>()
    entries.forEach { entry ->
        val day = Instant.ofEpochMilli(entry.playedAt).atZone(zone).toLocalDate()
        grouped.getOrPut(day) { ArrayList() }.add(entry)
    }
    return grouped.entries.map { (day, items) ->
        HistoryDayGroupData(
            day = day,
            label = formatHistoryDayLabel(day, today, todayLabel, yesterdayLabel, locale),
            entries = items,
        )
    }
}

internal fun historyTrackSubtitle(artist: String, album: String): String {
    val cleanArtist = artist.trim()
    val cleanAlbum = album.trim()
    return when {
        cleanArtist.isNotEmpty() && cleanAlbum.isNotEmpty() &&
            !cleanAlbum.equals(cleanArtist, ignoreCase = true) -> "$cleanArtist • $cleanAlbum"
        cleanArtist.isNotEmpty() -> cleanArtist
        cleanAlbum.isNotEmpty() -> cleanAlbum
        else -> ""
    }
}

/**
 * Selects up to [maxCount] artwork URIs for a collapsed day-stack card:
 * prefers distinct non-blank covers in recent-first order, then pads with
 * available artwork (or `null` placeholders) so stack depth matches play count.
 */
internal fun pickHistoryStackArtworks(
    entries: List<HistoryEntry>,
    maxCount: Int = 3,
): List<String?> {
    val targetDepth = entries.size.coerceAtMost(maxCount.coerceAtLeast(0))
    if (targetDepth == 0) return emptyList()

    val result = ArrayList<String?>(targetDepth)
    val seen = LinkedHashSet<String>()
    entries.forEach { entry ->
        if (result.size >= targetDepth) return@forEach
        val url = entry.track.imageUrl?.trim()?.takeIf { it.isNotEmpty() } ?: return@forEach
        if (seen.add(url)) {
            result.add(url)
        }
    }
    if (result.size < targetDepth) {
        val fallbackUrls = seen.toList()
        var i = 0
        while (result.size < targetDepth) {
            result.add(if (fallbackUrls.isNotEmpty()) fallbackUrls[i % fallbackUrls.size] else null)
            i++
        }
    }
    return result
}
