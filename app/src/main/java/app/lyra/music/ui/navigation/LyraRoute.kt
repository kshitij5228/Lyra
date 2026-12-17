package app.lyra.music.ui.navigation

import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.vector.ImageVector
import app.lyra.music.R
import app.lyra.music.data.preferences.AppSettings
import app.lyra.music.ui.theme.LyraIcons

/**
 * Top-level 4-destination LYRA studio navigation tabs.
 *
 * Route strings intentionally alias the existing graph routes during Milestones 3–5 so legacy
 * deep links and unmigrated detail callers continue routing cleanly without double back stacks.
 */
@Immutable
enum class LyraTab(
    val route: String,
    @StringRes val labelResId: Int,
    val outlinedIcon: ImageVector,
    val filledIcon: ImageVector,
) {
    LISTEN(
        route = Screen.Home.route,
        labelResId = R.string.lyra_nav_listen,
        outlinedIcon = LyraIcons.ListenOutline,
        filledIcon = LyraIcons.ListenFilled,
    ),
    DISCOVER(
        route = Screen.Explore.route,
        labelResId = R.string.lyra_nav_discover,
        outlinedIcon = LyraIcons.DiscoverOutline,
        filledIcon = LyraIcons.DiscoverFilled,
    ),
    SEARCH(
        route = Screen.Search.route,
        labelResId = R.string.lyra_nav_search,
        outlinedIcon = LyraIcons.Search,
        filledIcon = LyraIcons.Search,
    ),
    JAM(
        route = Screen.Jam.route,
        labelResId = R.string.lyra_nav_jam,
        outlinedIcon = LyraIcons.JamOutline,
        filledIcon = LyraIcons.JamFilled,
    ),
    SHELF(
        route = Screen.Library.route,
        labelResId = R.string.lyra_nav_shelf,
        outlinedIcon = LyraIcons.ShelfOutline,
        filledIcon = LyraIcons.ShelfFilled,
    );

    companion object {
        fun forRoute(route: String?): LyraTab? = when (route) {
            LISTEN.route -> LISTEN
            DISCOVER.route, Screen.Podcasts.route -> DISCOVER
            SEARCH.route -> SEARCH
            JAM.route -> JAM
            SHELF.route -> SHELF
            else -> null
        }

        fun isTopLevelRoute(route: String?): Boolean = forRoute(route) != null

        fun startRouteForPreference(defaultTab: String): String = when (defaultTab) {
            AppSettings.TAB_EXPLORE -> DISCOVER.route
            AppSettings.TAB_PODCASTS -> Screen.Podcasts.route
            AppSettings.TAB_SEARCH -> SEARCH.route
            AppSettings.TAB_LIBRARY -> SHELF.route
            else -> LISTEN.route
        }

        fun shouldShowNavigationChrome(route: String?, isSearchFocused: Boolean): Boolean {
            if (!isTopLevelRoute(route)) return false
            if (route == SEARCH.route && isSearchFocused) return false
            return true
        }
    }
}

enum class DiscoverMode {
    CATALOG,
    PODCASTS,
}
