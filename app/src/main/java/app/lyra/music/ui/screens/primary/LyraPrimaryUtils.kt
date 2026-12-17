package app.lyra.music.ui.screens.primary

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import app.lyra.music.R
import app.lyra.music.data.recommendations.HomeMood
import app.lyra.music.data.MusicSource
import app.lyra.music.ui.components.LyraBadgeTone
import java.util.Locale

@DrawableRes
internal fun lyraSceneryResId(moodLabel: String, rotationIndex: Int): Int {
    val mood = moodLabel.lowercase(Locale.ROOT)
    val scenes = when {
        listOf("energy", "workout", "fitness", "motivation", "morning", "feel good", "party", "sports", "commute", "outdoors")
            .any { mood.contains(it) } -> listOf(R.drawable.lyra_scenery_coast, R.drawable.lyra_listen_scenery)
        listOf("blue", "sad", "heartbreak", "sleep", "night", "after hours", "alone")
            .any { mood.contains(it) } -> listOf(R.drawable.lyra_scenery_moonlight, R.drawable.lyra_discover_forest)
        listOf("chill", "relax", "focus", "calm", "ambient", "wellbeing", "wellness", "nature")
            .any { mood.contains(it) } -> listOf(R.drawable.lyra_discover_forest, R.drawable.lyra_listen_scenery)
        listOf("love", "romance", "evening", "home", "acoustic")
            .any { mood.contains(it) } -> listOf(R.drawable.lyra_listen_scenery, R.drawable.lyra_scenery_coast)
        else -> listOf(
            R.drawable.lyra_listen_scenery,
            R.drawable.lyra_discover_forest,
            R.drawable.lyra_scenery_coast,
            R.drawable.lyra_scenery_moonlight,
        )
    }
    return scenes[Math.floorMod(rotationIndex, scenes.size)]
}

internal fun <T> lyraRotateItems(items: List<T>, rotationIndex: Int): List<T> {
    if (items.size < 2) return items
    val offset = Math.floorMod(rotationIndex, items.size)
    return items.drop(offset) + items.take(offset)
}

@StringRes
internal fun lyraGreetingResId(hourOfDay: Int): Int = when (hourOfDay) {
    in 5..11 -> R.string.lyra_greeting_morning
    in 12..16 -> R.string.lyra_greeting_afternoon
    in 17..21 -> R.string.lyra_greeting_evening
    else -> R.string.lyra_greeting_night
}

@StringRes
internal fun lyraSourceBadgeLabelRes(source: MusicSource): Int = when (source) {
    MusicSource.Spotify -> R.string.lyra_badge_spotify
    MusicSource.YouTubeMusic -> R.string.lyra_badge_ytm
    MusicSource.Local -> R.string.lyra_badge_local
    MusicSource.Addon -> R.string.lyra_badge_addon
}

internal fun lyraSourceBadgeTone(source: MusicSource): LyraBadgeTone = when (source) {
    MusicSource.Spotify -> LyraBadgeTone.IrisTonal
    MusicSource.YouTubeMusic -> LyraBadgeTone.Neutral
    MusicSource.Local -> LyraBadgeTone.Success
    MusicSource.Addon -> LyraBadgeTone.Warning
}

internal fun lyraFormatDurationCompact(durationMs: Int): String? {
    if (durationMs <= 0) return null
    val totalSeconds = durationMs / 1000
    val hours = totalSeconds / 3600
    val minutes = (totalSeconds % 3600) / 60
    val seconds = totalSeconds % 60
    return if (hours > 0) {
        String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format(Locale.US, "%02d:%02d", minutes, seconds)
    }
}

@StringRes
internal fun lyraStudioStatusRes(
    isOnline: Boolean,
    @Suppress("UNUSED_PARAMETER") spotifyConnected: Boolean,
    @Suppress("UNUSED_PARAMETER") youtubeConnected: Boolean,
    @Suppress("UNUSED_PARAMETER") guestMode: Boolean,
): Int = if (!isOnline) R.string.lyra_status_offline else R.string.lyra_status_studio

internal fun lyraAdaptiveColumnCount(
    availableWidthDp: Int,
    minColumnWidthDp: Int = 158,
    minColumns: Int = 2,
    maxColumns: Int = 5,
): Int {
    if (availableWidthDp <= 0) return minColumns
    return (availableWidthDp / minColumnWidthDp).coerceIn(minColumns, maxColumns)
}

@StringRes
internal fun lyraMoodLabelRes(mood: HomeMood): Int = when (mood) {
    HomeMood.ENERGY -> R.string.home_mood_energy
    HomeMood.RELAX -> R.string.home_mood_relax
    HomeMood.FEELING_BLUE -> R.string.home_mood_feeling_blue
    HomeMood.FEEL_GOOD -> R.string.home_mood_feel_good
    HomeMood.FOCUS -> R.string.home_mood_focus
    HomeMood.HEARTBREAK -> R.string.home_mood_heartbreak
    HomeMood.LOVE -> R.string.home_mood_love
    HomeMood.AFTER_HOURS -> R.string.home_mood_after_hours
    HomeMood.ALONE_TIME -> R.string.home_mood_alone_time
    HomeMood.CHILL -> R.string.home_mood_chill
    HomeMood.COMMUTING -> R.string.home_mood_commuting
    HomeMood.EATING_COOKING -> R.string.home_mood_eating_cooking
    HomeMood.EVENING -> R.string.home_mood_evening
    HomeMood.FITNESS -> R.string.home_mood_fitness
    HomeMood.GAMING -> R.string.home_mood_gaming
    HomeMood.HOME -> R.string.home_mood_home
    HomeMood.MORNING -> R.string.home_mood_morning
    HomeMood.MOTIVATION -> R.string.home_mood_motivation
    HomeMood.OUTDOORS -> R.string.home_mood_outdoors
    HomeMood.PARTY -> R.string.home_mood_party
    HomeMood.SLEEP -> R.string.home_mood_sleep
    HomeMood.SOCIAL -> R.string.home_mood_social
    HomeMood.SPORTS -> R.string.home_mood_sports
    HomeMood.SUMMERTIME -> R.string.home_mood_summertime
    HomeMood.HOLIDAY -> R.string.home_mood_holiday
    HomeMood.WEEKEND -> R.string.home_mood_weekend
    HomeMood.WELLBEING -> R.string.home_mood_wellbeing
    HomeMood.WORK -> R.string.home_mood_work
}
