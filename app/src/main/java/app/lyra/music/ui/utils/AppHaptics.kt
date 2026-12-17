package app.lyra.music.ui.utils

import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.core.view.HapticFeedbackConstantsCompat
import androidx.core.view.ViewCompat

@Immutable
data class AppHapticsConfig(
    val enabled: Boolean = true,
    val intensityScale: Float = 1f,
)

val LocalAppHapticsConfig = staticCompositionLocalOf { AppHapticsConfig() }

val NoOpHapticFeedback: HapticFeedback = object : HapticFeedback {
    override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) = Unit
}

@Suppress("DEPRECATION")
fun createAppHapticFeedback(view: View, enabled: Boolean): HapticFeedback {
    if (!enabled) return NoOpHapticFeedback
    return object : HapticFeedback {
        override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
            val constant = when (hapticFeedbackType) {
                HapticFeedbackType.LongPress -> HapticFeedbackConstants.LONG_PRESS
                else -> HapticFeedbackConstants.CLOCK_TICK
            }
            view.performHapticFeedback(constant, HapticFeedbackConstants.FLAG_IGNORE_VIEW_SETTING)
        }
    }
}

@Suppress("DEPRECATION")
fun View.performAppHapticFeedback(
    appHapticsConfig: AppHapticsConfig,
    feedbackConstant: Int,
    flags: Int = HapticFeedbackConstants.FLAG_IGNORE_VIEW_SETTING,
): Boolean {
    if (!appHapticsConfig.enabled) return false
    return performHapticFeedback(feedbackConstant, flags)
}

@Suppress("DEPRECATION")
fun performAppCompatHapticFeedback(
    view: View,
    appHapticsConfig: AppHapticsConfig,
    feedbackConstant: Int,
): Boolean {
    if (!appHapticsConfig.enabled) return false
    return ViewCompat.performHapticFeedback(
        view,
        feedbackConstant,
        HapticFeedbackConstantsCompat.FLAG_IGNORE_VIEW_SETTING,
    )
}
