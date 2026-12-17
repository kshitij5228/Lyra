package app.lyra.music.ui.navigation

import androidx.lifecycle.Lifecycle
import androidx.navigation.NavController
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavOptionsBuilder

private fun NavController.isReadyForNavigation(): Boolean {
    return runCatching {
        // We allow navigation if the current entry is at least STARTED.
        // This is safer than strictly RESUMED as transitions can sometimes delay RESUMED state.
        currentBackStackEntry?.lifecycle?.currentState?.isAtLeast(Lifecycle.State.STARTED) == true
    }.getOrDefault(false)
}

fun NavController.navigateSafely(route: String): Boolean {
    if (!isReadyForNavigation()) return false
    if (route == Screen.Jam.route) return navigateToTopLevelSafely(route)
    navigate(route) {
        launchSingleTop = true
    }
    return true
}

fun NavController.navigateSafely(
    route: String,
    builder: NavOptionsBuilder.() -> Unit
): Boolean {
    if (!isReadyForNavigation()) return false
    navigate(route) {
        launchSingleTop = true
        builder()
    }
    return true
}

fun NavController.navigateSafelyReplacing(
    route: String,
    patternToPop: String,
    builder: NavOptionsBuilder.() -> Unit = {}
): Boolean {
    if (!isReadyForNavigation()) return false
    navigate(route) {
        launchSingleTop = false
        popUpTo(patternToPop) {
            inclusive = true
        }
        builder()
    }
    return true
}

fun NavController.navigateToTopLevelSafely(route: String): Boolean {
    val startDestinationId = runCatching { graph.findStartDestination().id }.getOrNull()
        ?: runCatching { graph.startDestinationId }.getOrNull()
        ?: return false
    val currentRoute = currentDestination?.route
    if (currentRoute == route) return true
    val leavingOrEnteringJam = route == Screen.Jam.route || currentRoute == Screen.Jam.route
    navigate(route) {
        popUpTo(startDestinationId) {
            saveState = !leavingOrEnteringJam
        }
        launchSingleTop = true
        restoreState = !leavingOrEnteringJam
    }
    if (currentDestination?.route != route) {
        navigate(route) {
            popUpTo(startDestinationId) {
                inclusive = route == graph.startDestinationRoute
                saveState = false
            }
            launchSingleTop = true
            restoreState = false
        }
    }
    return true
}
