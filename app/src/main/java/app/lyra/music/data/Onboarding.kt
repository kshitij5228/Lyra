package app.lyra.music.data

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/**
 * First-launch onboarding & guided feature tour steps for LYRA.
 *
 * Notice telemetry/analytics consent and legacy App Style (Glass/Frost/Solid) steps are removed;
 * users land directly on an official LYRA Welcome studio screen with live theme switching for
 * Graphite, Auric, and Obsidian Bronze, followed by a concise 5-step guided tour across Listen,
 * Discover, Search, Shelf + LYRA Jam, and Settings.
 */
enum class OnboardingStep(val tabRoute: String? = null) {
    WELCOME,
    LISTEN(tabRoute = "home"),
    DISCOVER(tabRoute = "explore"),
    SEARCH(tabRoute = "search"),
    JAM(tabRoute = "jam"),
    SHELF(tabRoute = "library"),
    FINISH(tabRoute = "home");

    val isTourStep: Boolean
        get() = this != WELCOME

    /** 1-based step number among the tour steps (`1..TOUR_COUNT`). */
    val tourIndex: Int
        get() = ordinal.coerceAtLeast(1)

    fun next(): OnboardingStep? = entries.getOrNull(ordinal + 1)

    fun previous(): OnboardingStep? = entries.getOrNull(ordinal - 1)

    companion object {
        val TOUR_COUNT: Int = entries.size - 1
    }
}

/**
 * Tracks whether the first-run LYRA welcome & tour has completed and exposes a reactive replay
 * stream triggered from Settings -> About LYRA.
 */
object Onboarding {
    private const val PREFS = "lyra_onboarding"
    private const val SEEN_KEY = "seen"

    private val mutableReplayRequests = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val replayRequests: SharedFlow<Unit> = mutableReplayRequests.asSharedFlow()

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun shouldShow(context: Context): Boolean = !prefs(context).getBoolean(SEEN_KEY, false)

    fun markSeen(context: Context) {
        prefs(context).edit { putBoolean(SEEN_KEY, true) }
    }

    fun resetForReplay(context: Context) {
        prefs(context).edit { putBoolean(SEEN_KEY, false) }
    }

    fun requestReplay(context: Context) {
        resetForReplay(context)
        mutableReplayRequests.tryEmit(Unit)
    }
}
