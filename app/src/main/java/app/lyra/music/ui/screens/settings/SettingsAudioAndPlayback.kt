package app.lyra.music.ui.screens.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import app.lyra.music.R
import app.lyra.music.data.AudioQuality
import app.lyra.music.data.preferences.AppSettings
import app.lyra.music.playback.EqualizerRuntime
import app.lyra.music.ui.components.LyraBadge
import app.lyra.music.ui.components.LyraBadgeTone
import app.lyra.music.ui.components.TrackSwipeAction
import app.lyra.music.ui.navigation.Screen
import app.lyra.music.ui.navigation.navigateSafely
import app.lyra.music.ui.state.LyraModelAccountAndSettingsFacade
import app.lyra.music.ui.theme.LyraIcons
import app.lyra.music.ui.theme.LyraTheme
import kotlinx.coroutines.flow.combine

@Composable
private fun StreamingQualitySection(
    s: AppSettings,
    update: ((AppSettings) -> AppSettings) -> Unit,
) {
    val colors = LyraTheme.colors
    SettingsSection(
        title = stringResource(R.string.settings_section_quality),
        footer = stringResource(R.string.settings_quality_footer),
    ) {
        val rungs = AudioQuality.entries.associate { rung ->
            rung.key to stringResource(
                when (rung) {
                    AudioQuality.LOW -> R.string.audio_quality_low
                    AudioQuality.NORMAL -> R.string.audio_quality_normal
                    AudioQuality.HIGH -> R.string.audio_quality_high
                    AudioQuality.LOSSLESS -> R.string.audio_quality_lossless
                },
            )
        }
        ThemeSelectorItem(
            label = stringResource(R.string.settings_quality_wifi_title),
            description = stringResource(R.string.settings_quality_description),
            options = rungs,
            selectedKey = AudioQuality.of(s.streamingQualityWifi, AudioQuality.WifiDefault).key,
            onSelectionChanged = { key -> update { it.copy(streamingQualityWifi = key) } },
            leadingIcon = { Icon(LyraIcons.Wifi, null, tint = colors.secondaryText) },
        )
        ThemeSelectorItem(
            label = stringResource(R.string.settings_quality_mobile_title),
            description = stringResource(R.string.settings_quality_description),
            options = rungs,
            selectedKey = AudioQuality.of(s.streamingQualityMobile, AudioQuality.MobileDefault).key,
            onSelectionChanged = { key -> update { it.copy(streamingQualityMobile = key) } },
            leadingIcon = { Icon(LyraIcons.Cellular, null, tint = colors.secondaryText) },
        )
    }
}

@Composable
internal fun AudioSettings(
    accountFacade: LyraModelAccountAndSettingsFacade,
    navController: NavHostController,
) {
    val s by accountFacade.settings.collectAsStateWithLifecycle()
    val update = accountFacade::updateSettings
    val context = LocalContext.current
    val colors = LyraTheme.colors
    val eqStatusFlow = remember(context) {
        val repo = EqualizerRuntime.repository(context)
        combine(repo.equalizerEnabledFlow, repo.equalizerPresetFlow) { enabled, preset ->
            enabled to preset
        }
    }
    val eqStatus by eqStatusFlow.collectAsStateWithLifecycle(initialValue = false to "")
    val addons by accountFacade.addonsFlow().collectAsStateWithLifecycle()
    val anyAddonEnabled = addons.any { it.enabled }
    val eqBadge = if (eqStatus.first) {
        stringResource(R.string.lyra_eq_active_preset, eqStatus.second.ifBlank { stringResource(R.string.lyra_eq_custom_option) })
    } else {
        stringResource(R.string.lyra_eq_standby)
    }

    SettingsScaffold(stringResource(R.string.lyra_settings_cat_audio_title), navController) {
        SettingsSection(title = stringResource(R.string.settings_category_equalizer_title)) {
            SettingsItem(
                title = stringResource(R.string.lyra_settings_audio_open_eq),
                subtitle = eqBadge,
                leadingIcon = { Icon(LyraIcons.Equalizer, null, tint = colors.secondaryText) },
                onClick = { navController.navigateSafely(Screen.Equalizer.route) },
                trailingIcon = {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        LyraBadge(
                            text = if (eqStatus.first) stringResource(R.string.lyra_status_connected) else stringResource(R.string.lyra_eq_standby),
                            tone = if (eqStatus.first) LyraBadgeTone.IrisTonal else LyraBadgeTone.Neutral,
                        )
                        SettingsChevron()
                    }
                },
            )
        }

        StreamingQualitySection(s = s, update = update)

        SettingsSection(title = stringResource(R.string.lyra_settings_audio_signal_section)) {
            SwitchSettingItem(
                title = stringResource(R.string.settings_normalization_title),
                subtitle = stringResource(R.string.settings_normalization_subtitle),
                checked = s.audioNormalization,
                onCheckedChange = { v -> update { it.copy(audioNormalization = v) } },
                leadingIcon = { Icon(LyraIcons.VolumeUp, null, tint = colors.secondaryText) },
            )
            SwitchSettingItem(
                title = stringResource(R.string.addons_lossless_upgrade),
                subtitle = if (anyAddonEnabled) stringResource(R.string.addons_lossless_upgrade_subtitle)
                    else stringResource(R.string.addons_add_one_first),
                checked = s.losslessUpgrade && anyAddonEnabled,
                onCheckedChange = { v -> update { it.copy(losslessUpgrade = v) } },
                leadingIcon = { Icon(LyraIcons.Waveform, null, tint = colors.secondaryText) },
                enabled = anyAddonEnabled,
            )
            SettingsItem(
                title = stringResource(R.string.settings_addons_title),
                subtitle = stringResource(R.string.addons_section),
                leadingIcon = { Icon(LyraIcons.Link, null, tint = colors.secondaryText) },
                onClick = { navController.navigateSafely(Screen.SettingsCategory.createRoute("addons")) },
                trailingIcon = { SettingsChevron() },
            )
        }
    }
}

@Composable
internal fun PlaybackSettings(
    accountFacade: LyraModelAccountAndSettingsFacade,
    navController: NavHostController,
) {
    val s by accountFacade.settings.collectAsStateWithLifecycle()
    val update = accountFacade::updateSettings
    val colors = LyraTheme.colors

    SettingsScaffold(stringResource(R.string.settings_category_playback_title), navController) {
        StreamingQualitySection(s = s, update = update)

        SettingsSection(title = stringResource(R.string.settings_section_audio)) {
            SettingsItem(
                title = stringResource(R.string.lyra_settings_cat_audio_title),
                subtitle = stringResource(R.string.lyra_settings_cat_audio_subtitle),
                leadingIcon = { Icon(LyraIcons.Equalizer, null, tint = colors.secondaryText) },
                onClick = { navController.navigateSafely(Screen.SettingsCategory.createRoute("audio")) },
                trailingIcon = { SettingsChevron() },
            )
            SwitchSettingItem(
                title = stringResource(R.string.settings_normalization_title),
                subtitle = stringResource(R.string.settings_normalization_subtitle),
                checked = s.audioNormalization,
                onCheckedChange = { v -> update { it.copy(audioNormalization = v) } },
                leadingIcon = { Icon(LyraIcons.VolumeUp, null, tint = colors.secondaryText) },
            )
        }

        SettingsSection(title = stringResource(R.string.settings_section_queue)) {
            SwitchSettingItem(
                title = stringResource(R.string.settings_persistent_shuffle_title),
                subtitle = stringResource(R.string.settings_persistent_shuffle_subtitle),
                checked = s.persistentShuffle,
                onCheckedChange = { v -> update { it.copy(persistentShuffle = v) } },
                leadingIcon = { Icon(LyraIcons.Shuffle, null, tint = colors.secondaryText) },
            )
            SwitchSettingItem(
                title = stringResource(R.string.settings_show_queue_history_title),
                subtitle = stringResource(R.string.settings_show_queue_history_subtitle),
                checked = s.showQueueHistory,
                onCheckedChange = { v -> update { it.copy(showQueueHistory = v) } },
                leadingIcon = { Icon(LyraIcons.Queue, null, tint = colors.secondaryText) },
            )
        }

        SettingsSection(title = stringResource(R.string.settings_section_background)) {
            SwitchSettingItem(
                title = stringResource(R.string.settings_keep_playing_title),
                subtitle = stringResource(R.string.settings_keep_playing_subtitle),
                checked = s.keepPlayingInBackground,
                onCheckedChange = { v -> update { it.copy(keepPlayingInBackground = v) } },
                leadingIcon = { Icon(LyraIcons.MusicNote, null, tint = colors.secondaryText) },
            )
            SwitchSettingItem(
                title = stringResource(R.string.settings_pause_on_volume_zero),
                subtitle = stringResource(R.string.settings_pause_on_volume_zero_desc),
                checked = s.pauseOnVolumeZero,
                onCheckedChange = { v -> update { it.copy(pauseOnVolumeZero = v) } },
                leadingIcon = { Icon(LyraIcons.VolumeDown, null, tint = colors.secondaryText) },
            )
            SwitchSettingItem(
                title = stringResource(R.string.settings_headphones_resume_title),
                subtitle = stringResource(R.string.settings_headphones_resume_subtitle),
                checked = s.resumeOnHeadphones,
                onCheckedChange = { v -> update { it.copy(resumeOnHeadphones = v) } },
                leadingIcon = { Icon(LyraIcons.Bluetooth, null, tint = colors.secondaryText) },
            )
        }

        SettingsSection(title = stringResource(R.string.settings_now_playing_section)) {
            SwitchSettingItem(
                title = stringResource(R.string.settings_show_player_file_info_title),
                subtitle = stringResource(R.string.settings_show_player_file_info_subtitle),
                checked = s.showPlayerFileInfo,
                onCheckedChange = { v -> update { it.copy(showPlayerFileInfo = v) } },
                leadingIcon = { Icon(LyraIcons.AudioFile, null, tint = colors.secondaryText) },
            )
            SwitchSettingItem(
                title = stringResource(R.string.settings_quality_lists_title),
                subtitle = stringResource(R.string.settings_quality_lists_subtitle),
                checked = s.showQualityInLists,
                onCheckedChange = { v -> update { it.copy(showQualityInLists = v) } },
                leadingIcon = { Icon(LyraIcons.HighQuality, null, tint = colors.secondaryText) },
            )
            SwitchSettingItem(
                title = stringResource(R.string.settings_player_menu_title),
                subtitle = stringResource(R.string.settings_player_menu_subtitle),
                checked = s.showPlayerMenuButton,
                onCheckedChange = { v -> update { it.copy(showPlayerMenuButton = v) } },
                leadingIcon = { Icon(LyraIcons.MoreVert, null, tint = colors.secondaryText) },
            )
            SwitchSettingItem(
                title = stringResource(R.string.settings_tap_bg_closes_title),
                subtitle = stringResource(R.string.settings_tap_bg_closes_subtitle),
                checked = s.tapBackgroundClosesPlayer,
                onCheckedChange = { v -> update { it.copy(tapBackgroundClosesPlayer = v) } },
                leadingIcon = { Icon(LyraIcons.SwipeLeft, null, tint = colors.secondaryText) },
            )
        }

        SettingsSection(title = stringResource(R.string.settings_section_track_swipes)) {
            val swipeOptions = mapOf(
                TrackSwipeAction.NONE.key to stringResource(R.string.swipe_action_none),
                TrackSwipeAction.ADD_TO_QUEUE.key to stringResource(R.string.swipe_action_queue),
                TrackSwipeAction.PLAY_NEXT.key to stringResource(R.string.swipe_action_next),
                TrackSwipeAction.LIKE.key to stringResource(R.string.swipe_action_like),
                TrackSwipeAction.REMOVE.key to stringResource(R.string.swipe_action_remove),
            )
            ThemeSelectorItem(
                label = stringResource(R.string.settings_mini_swipe_title),
                description = stringResource(R.string.settings_mini_swipe_subtitle),
                options = mapOf(
                    AppSettings.MINI_SWIPE_TRACKS to stringResource(R.string.settings_mini_swipe_tracks),
                    AppSettings.MINI_SWIPE_DISMISS to stringResource(R.string.settings_mini_swipe_dismiss),
                    AppSettings.MINI_SWIPE_OFF to stringResource(R.string.settings_mini_swipe_off),
                ),
                selectedKey = s.miniPlayerSwipe,
                onSelectionChanged = { key -> update { it.copy(miniPlayerSwipe = key) } },
                leadingIcon = { Icon(LyraIcons.SwipeLeft, null, tint = colors.secondaryText) },
            )
            ThemeSelectorItem(
                label = stringResource(R.string.settings_swipe_right_title),
                description = stringResource(R.string.settings_swipe_right_subtitle),
                options = swipeOptions,
                selectedKey = TrackSwipeAction.of(s.swipeRight).key,
                onSelectionChanged = { key -> update { it.copy(swipeRight = key) } },
                leadingIcon = { Icon(LyraIcons.Forward, null, tint = colors.secondaryText) },
            )
            ThemeSelectorItem(
                label = stringResource(R.string.settings_swipe_left_title),
                description = stringResource(R.string.settings_swipe_left_subtitle),
                options = swipeOptions,
                selectedKey = TrackSwipeAction.of(s.swipeLeft).key,
                onSelectionChanged = { key -> update { it.copy(swipeLeft = key) } },
                leadingIcon = { Icon(LyraIcons.Back, null, tint = colors.secondaryText) },
            )
        }

        SettingsSection(title = stringResource(R.string.settings_category_behavior_title)) {
            ThemeSelectorItem(
                label = stringResource(R.string.settings_default_tab_title),
                description = stringResource(R.string.settings_default_tab_subtitle),
                options = linkedMapOf(
                    AppSettings.TAB_HOME to stringResource(R.string.lyra_nav_listen),
                    AppSettings.TAB_EXPLORE to stringResource(R.string.lyra_nav_discover),
                    AppSettings.TAB_SEARCH to stringResource(R.string.lyra_nav_search),
                    AppSettings.TAB_LIBRARY to stringResource(R.string.lyra_nav_shelf),
                    AppSettings.TAB_PODCASTS to stringResource(R.string.lyra_discover_podcasts),
                ),
                selectedKey = s.defaultTab,
                onSelectionChanged = { key -> update { it.copy(defaultTab = key) } },
                leadingIcon = { Icon(LyraIcons.ListenOutline, null, tint = colors.secondaryText) },
            )
            SwitchSettingItem(
                title = stringResource(R.string.settings_haptic_feedback_title),
                subtitle = stringResource(R.string.settings_haptic_feedback_subtitle),
                checked = s.hapticsEnabled,
                onCheckedChange = { v -> update { it.copy(hapticsEnabled = v) } },
                leadingIcon = { Icon(LyraIcons.Vibration, null, tint = colors.secondaryText) },
            )
        }
    }
}
