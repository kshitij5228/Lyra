package app.lyra.music.ui.theme

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import app.lyra.music.ui.utils.LocalReducedMotion
import kotlin.math.roundToInt

/**
 * Purposeful, interruptible motion specs for LYRA.
 *
 * Enforces:
 * - Short, responsive micro-feedback (`Fast = 120ms`).
 * - Exit durations ~65% of enter durations (`exitDuration()`).
 * - Non-bouncy springs for dock & list placement so chrome settles cleanly.
 * - Full respect for Android's `LocalReducedMotion` accessibility flag via `orCut()`.
 */
object LyraMotion {
    const val Fast = 120
    const val Standard = 180
    const val Emphasised = 260
    const val ExitFactor = 0.65f

    val EnterEasing: Easing = CubicBezierEasing(0.18f, 0.85f, 0.30f, 1.0f)
    val ExitEasing: Easing = CubicBezierEasing(0.40f, 0.0f, 0.85f, 0.60f)

    fun exitDuration(enterMs: Int): Int = (enterMs * ExitFactor).roundToInt().coerceAtLeast(80)

    fun <T> fastSpec(): FiniteAnimationSpec<T> = tween(Fast, easing = EnterEasing)
    fun <T> standardSpec(): FiniteAnimationSpec<T> = tween(Standard, easing = EnterEasing)
    fun <T> emphasisedSpec(): FiniteAnimationSpec<T> = tween(Emphasised, easing = EnterEasing)
    fun <T> exitStandardSpec(): FiniteAnimationSpec<T> = tween(exitDuration(Standard), easing = ExitEasing)
    fun <T> exitEmphasisedSpec(): FiniteAnimationSpec<T> = tween(exitDuration(Emphasised), easing = ExitEasing)

    fun <T> pressSpec(): FiniteAnimationSpec<T> = spring(dampingRatio = 0.85f, stiffness = 950f)
    fun <T> dockSpec(): FiniteAnimationSpec<T> = spring(dampingRatio = 0.88f, stiffness = 520f)
    fun <T> reorderSpec(): FiniteAnimationSpec<T> = spring(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = 460f,
    )

    @Composable
    @ReadOnlyComposable
    fun <T> orCut(spec: FiniteAnimationSpec<T>): FiniteAnimationSpec<T> =
        if (LocalReducedMotion.current) snap() else spec

    @Composable @ReadOnlyComposable fun <T> fast(): FiniteAnimationSpec<T> = orCut(fastSpec())
    @Composable @ReadOnlyComposable fun <T> standard(): FiniteAnimationSpec<T> = orCut(standardSpec())
    @Composable @ReadOnlyComposable fun <T> emphasised(): FiniteAnimationSpec<T> = orCut(emphasisedSpec())
    @Composable @ReadOnlyComposable fun <T> exitStandard(): FiniteAnimationSpec<T> = orCut(exitStandardSpec())
    @Composable @ReadOnlyComposable fun <T> press(): FiniteAnimationSpec<T> = orCut(pressSpec())
    @Composable @ReadOnlyComposable fun <T> dock(): FiniteAnimationSpec<T> = orCut(dockSpec())
}
