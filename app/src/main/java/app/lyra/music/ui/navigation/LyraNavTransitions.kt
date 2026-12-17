package app.lyra.music.ui.navigation

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import app.lyra.music.ui.theme.LyraMotion

/**
 * Editorial transitions built on [LyraMotion].
 *
 * - Top-level tab switches crossfade with a subtle 12dp upward settle (never sideways carousels).
 * - Detail pushes use asymmetric enter/exit directional shift (`exit = 0.65 * enter`).
 * - Embedded WebView login flows bypass alpha/slide animation to prevent surface blinking.
 */
internal class LyraNavTransitions(
    private val reducedMotion: Boolean,
    private val forwardSign: Int,
    private val tabLiftPx: Int,
    private val detailShiftPx: Int,
) {
    private val webRoutes = setOf(Screen.GoogleSignIn.route)

    private fun isWebRoute(from: String?, to: String?): Boolean = from in webRoutes || to in webRoutes

    private fun isTopLevelSwitch(from: String?, to: String?): Boolean =
        LyraTab.isTopLevelRoute(from) && LyraTab.isTopLevelRoute(to)

    fun enter(from: String?, to: String?, isPop: Boolean = false): EnterTransition {
        if (reducedMotion || from == to || isWebRoute(from, to)) return EnterTransition.None
        if (isTopLevelSwitch(from, to)) {
            return fadeIn(LyraMotion.standardSpec()) +
                slideInVertically(LyraMotion.standardSpec()) { tabLiftPx }
        }
        val sign = if (isPop) -forwardSign else forwardSign
        return slideInHorizontally(
            initialOffsetX = { detailShiftPx * sign },
            animationSpec = LyraMotion.emphasisedSpec(),
        ) + fadeIn(
            animationSpec = tween(
                durationMillis = LyraMotion.Standard,
                delayMillis = 20,
                easing = LyraMotion.EnterEasing,
            ),
        )
    }

    fun exit(from: String?, to: String?, isPop: Boolean = false): ExitTransition {
        if (reducedMotion || from == to || isWebRoute(from, to)) return ExitTransition.None
        if (isTopLevelSwitch(from, to)) {
            return fadeOut(LyraMotion.exitStandardSpec())
        }
        val sign = if (isPop) -forwardSign else forwardSign
        val smallShift = (detailShiftPx / 3).coerceAtLeast(1)
        return slideOutHorizontally(
            targetOffsetX = { -smallShift * sign },
            animationSpec = LyraMotion.exitEmphasisedSpec(),
        ) + fadeOut(
            animationSpec = LyraMotion.exitStandardSpec(),
        )
    }
}
