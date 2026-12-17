package app.lyra.music.data

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.ui.graphics.Color
import app.lyra.music.R
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Launcher icons LYRA can wear on the home screen. Each is a manifest activity-alias targeting
 * [app.lyra.music.MainActivity] (migrated to `app.lyra.music`); exactly one alias is enabled at a time.
 */
enum class AppIcon(
    private val entry: String,
    @param:DrawableRes @get:DrawableRes val preview: Int,
    @param:StringRes @get:StringRes val label: Int,
    /** Brand mark top and bottom tint colors on a dark surface. */
    val markDark: Pair<Color, Color>,
    /** Brand mark top and bottom tint colors on a light surface. */
    val markLight: Pair<Color, Color>,
    /** Subtle ambient highlight color. */
    val ambient: Color,
) {
    LYRA(
        "LauncherLyra", R.drawable.ic_lyra_preview, R.string.app_icon_lyra,
        markDark = Color(0xFFF5F0E7) to Color(0xFFE5DFD3),
        markLight = Color(0xFF1A1C24) to Color(0xFF08090F),
        ambient = Color(0xFFD0A96E),
    ),
    ICE(
        "LauncherIce", R.drawable.ic_lyra_preview_ice, R.string.app_icon_ice,
        markDark = Color(0xFFD0E3F1) to Color(0xFF80BDEB),
        markLight = Color(0xFF4A86BD) to Color(0xFF1F6DB3),
        ambient = Color(0xFF3B8EEB),
    ),
    AMETHYST(
        "LauncherAmethyst", R.drawable.ic_lyra_preview_amethyst, R.string.app_icon_amethyst,
        markDark = Color(0xFFD6CBE8) to Color(0xFFAA8CE4),
        markLight = Color(0xFF8063C2) to Color(0xFF6542B9),
        ambient = Color(0xFF8B5CF0),
    ),
    EMERALD(
        "LauncherEmerald", R.drawable.ic_lyra_preview_emerald, R.string.app_icon_emerald,
        markDark = Color(0xFF6FD3A2) to Color(0xFF2DB774),
        markLight = Color(0xFF207C52) to Color(0xFF199559),
        ambient = Color(0xFF1F9E62),
    ),
    MONO(
        "LauncherMono", R.drawable.ic_lyra_preview_mono, R.string.app_icon_mono,
        markDark = Color(0xFFFFFFFF) to Color(0xFFE4E4E6),
        markLight = Color(0xFF2A2A2D) to Color(0xFF0B0B0C),
        ambient = Color(0xFF7D8594),
    );

    private fun component(context: Context) = ComponentName(context.packageName, "app.lyra.music.$entry")

    companion object {
        /** The icon in the manifest that's on until another is chosen. */
        val Default = LYRA

        private val live = MutableStateFlow<AppIcon?>(null)

        /** The icon on the home screen, updated the moment another is chosen. */
        fun live(context: Context): StateFlow<AppIcon?> {
            if (live.value == null) live.value = current(context)
            return live.asStateFlow()
        }

        /** The icon the launcher is showing now. */
        fun current(context: Context): AppIcon {
            val pm = context.packageManager
            entries.firstOrNull {
                pm.getComponentEnabledSetting(it.component(context)) == PackageManager.COMPONENT_ENABLED_STATE_ENABLED
            }?.let { return it }
            return Default
        }

        /**
         * Puts [icon] on the home screen. The new entry goes on before the others go off, so there's
         * never a moment with no way into LYRA from the launcher.
         */
        fun apply(context: Context, icon: AppIcon) {
            val pm = context.packageManager
            pm.setComponentEnabledSetting(
                icon.component(context),
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                PackageManager.DONT_KILL_APP,
            )
            entries.filter { it != icon }.forEach {
                pm.setComponentEnabledSetting(
                    it.component(context),
                    PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                    PackageManager.DONT_KILL_APP,
                )
            }
            live.value = icon
        }
    }
}
