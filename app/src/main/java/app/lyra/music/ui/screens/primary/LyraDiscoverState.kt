package app.lyra.music.ui.screens.primary

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import app.lyra.music.data.recommendations.HomeMood
import app.lyra.music.data.recommendations.YouTubeExploreCategory
import app.lyra.music.data.recommendations.YouTubeExploreSection
import app.lyra.music.data.recommendations.YouTubeHomeShelf
import java.util.Locale

internal object LyraDiscoverRounds {
    val initialSessionOffset: Int = ((System.currentTimeMillis() / 19_000L) % 89L).toInt().coerceAtLeast(1)
    var round by mutableIntStateOf(0)
        private set

    fun advanceRound() {
        round++
    }
}

@Immutable
internal data class LyraDiscoverCatalogLayout(
    val featuredCategory: YouTubeExploreCategory? = null,
    val featuredCategories: List<YouTubeExploreCategory> = emptyList(),
    val rankedCategories: List<YouTubeExploreCategory> = emptyList(),
    val editorialShelves: List<YouTubeHomeShelf> = emptyList(),
    val indexSections: List<YouTubeExploreSection> = emptyList(),
)

private val DiscoverShelfHints = listOf(
    "release",
    "new",
    "chart",
    "trending",
    "top ",
    "mood",
    "genre",
)

internal fun isChartOrSpotlightSectionTitle(title: String): Boolean {
    val normalized = title.trim().lowercase()
    return normalized.contains("chart") ||
        normalized.contains("top ") ||
        normalized.contains("trend") ||
        normalized.contains("highlight")
}

/**
 * Organizes real YouTube Explore sections and backend Discovery shelves into LYRA's
 * Editorial Discover hierarchy without fabricating missing categories or releases.
 */
internal fun partitionDiscoverCatalog(
    sections: List<YouTubeExploreSection>,
    personalizedShelves: List<YouTubeHomeShelf>,
): LyraDiscoverCatalogLayout {
    val cleanSections = sections.mapNotNull { section ->
        val distinctCategories = section.categories.distinctBy(YouTubeExploreCategory::key)
        if (distinctCategories.isEmpty()) null else section.copy(categories = distinctCategories)
    }

    val allCategories = cleanSections.flatMap(YouTubeExploreSection::categories).distinctBy(YouTubeExploreCategory::key)
    val chartSection = cleanSections.firstOrNull { isChartOrSpotlightSectionTitle(it.title) }
    val rankedCategories = chartSection?.categories.orEmpty().take(6)

    val nonRankedCategories = allCategories.filterNot { it in rankedCategories }
    val candidateCategories = nonRankedCategories.ifEmpty { allCategories }
    val featuredCategories = candidateCategories.filter { it.imageUrl != null } +
        candidateCategories.filter { it.imageUrl == null }
    val featuredCategory = featuredCategories.firstOrNull()

    val editorialShelves = personalizedShelves.filter { shelf ->
        shelf.items.isNotEmpty() && DiscoverShelfHints.any { hint ->
            shelf.title.contains(hint, ignoreCase = true)
        }
    }

    val indexSections = if (chartSection != null && cleanSections.size > 1) {
        cleanSections.filterNot { it === chartSection }
    } else {
        cleanSections
    }

    return LyraDiscoverCatalogLayout(
        featuredCategory = featuredCategory,
        featuredCategories = featuredCategories,
        rankedCategories = rankedCategories,
        editorialShelves = editorialShelves,
        indexSections = indexSections,
    )
}

/** Chooses real recommendation shelves related to the active mood, then cycles real shelves as fallback. */
internal fun selectDiscoverEditorialShelves(
    shelves: List<YouTubeHomeShelf>,
    moodTitle: String,
    rotationIndex: Int,
    limit: Int = 2,
): List<YouTubeHomeShelf> {
    val candidates = shelves.filter { it.items.isNotEmpty() }.distinctBy(YouTubeHomeShelf::title)
    if (candidates.isEmpty() || limit <= 0) return emptyList()

    val normalizedMood = moodTitle.trim().lowercase(Locale.ROOT)
    val mood = HomeMood.entries.firstOrNull {
        it.name.replace('_', ' ').equals(normalizedMood, ignoreCase = true)
    }
    val searchTerms = (listOf(normalizedMood) + mood?.shelfWords.orEmpty())
        .map(String::trim)
        .filter { it.length >= 3 }
        .distinct()
    val matchingShelves = candidates.filter { shelf ->
        val shelfContent = buildString {
            append(shelf.title.lowercase(Locale.ROOT))
            shelf.items.take(8).forEach { item ->
                append(' ')
                append(item.title.lowercase(Locale.ROOT))
                append(' ')
                append(item.subtitle.lowercase(Locale.ROOT))
            }
        }
        searchTerms.any { term -> shelfContent.contains(term) }
    }
    return lyraRotateItems(matchingShelves.ifEmpty { candidates }, rotationIndex).take(limit)
}

internal fun resolveExploreCategoryByKey(
    selected: YouTubeExploreCategory?,
    sections: List<YouTubeExploreSection>,
    categoryKey: String?,
): YouTubeExploreCategory? {
    if (categoryKey == null) return null
    if (selected?.key == categoryKey) return selected
    return sections.asSequence()
        .flatMap { it.categories.asSequence() }
        .firstOrNull { it.key == categoryKey }
}

internal fun formatRankedIndex(indexZeroBased: Int): String =
    (indexZeroBased + 1).toString().padStart(2, '0')
