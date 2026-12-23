package app.lyra.music.data.secrets

import androidx.compose.runtime.Immutable

@Immutable
data class MidnightSessionState(
    val showIntro: Boolean = false,
    val isThemeActive: Boolean = false,
    val welcomeShownThisLaunch: Boolean = false,
    val exitedManuallyThisWindow: Boolean = false,
)

/**
 * Pure, testable controller coordinating Midnight Mode eligibility (`12:00 AM .. 3:59 AM`),
 * one-time-per-launch intro reveal, active Midnight Theme override, and original-theme restoration.
 */
class MidnightSessionController(
    initialMidnightWindowActive: Boolean,
) {
    var state: MidnightSessionState = MidnightSessionState(
        showIntro = initialMidnightWindowActive,
        isThemeActive = false,
        welcomeShownThisLaunch = initialMidnightWindowActive,
    )
        private set

    fun restore(savedState: MidnightSessionState) {
        state = savedState
    }

    fun onContinueFromWelcome() {
        state = state.copy(
            showIntro = false,
            isThemeActive = true,
            welcomeShownThisLaunch = true,
        )
    }

    fun onDismissIntroWithoutEntering() {
        state = state.copy(
            showIntro = false,
            isThemeActive = false,
            exitedManuallyThisWindow = true,
        )
    }

    fun onExitMidnightTheme() {
        state = state.copy(
            showIntro = false,
            isThemeActive = false,
            exitedManuallyThisWindow = true,
        )
    }

    /**
     * Reconciles local time changes while LYRA stays running:
     * - Leaving `12:00 AM .. 3:59 AM` immediately restores the user's saved theme.
     */
    fun onTimeWindowChanged(isMidnightWindowActive: Boolean) {
        if (!isMidnightWindowActive) {
            state = state.copy(
                showIntro = false,
                isThemeActive = false,
                exitedManuallyThisWindow = false,
            )
        } else if (!state.showIntro && !state.isThemeActive && !state.exitedManuallyThisWindow && !state.welcomeShownThisLaunch) {
            state = state.copy(
                showIntro = true,
                welcomeShownThisLaunch = true,
            )
        }
    }
}
