package app.lyra.music.ui.screens.settings

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import app.lyra.music.R
import app.lyra.music.data.preferences.ActionSlot
import app.lyra.music.data.preferences.AppSettings
import app.lyra.music.data.preferences.DetailActions
import app.lyra.music.data.preferences.DetailPage
import app.lyra.music.ui.components.LyraButton
import app.lyra.music.ui.components.LyraButtonSize
import app.lyra.music.ui.components.LyraButtonStyle
import app.lyra.music.ui.components.LyraCard
import app.lyra.music.ui.components.LyraIconButton
import app.lyra.music.ui.components.LyraSwitch
import app.lyra.music.ui.components.LyraThemeSelectorGroup
import app.lyra.music.ui.screens.detail.actionName
import app.lyra.music.ui.shell.AppIconPicker
import app.lyra.music.ui.state.LyraModelAccountAndSettingsFacade
import app.lyra.music.ui.theme.LyraIcons
import app.lyra.music.ui.theme.LyraShapes
import app.lyra.music.ui.theme.LyraTheme
import app.lyra.music.ui.theme.resolveLyraThemePreset
import app.lyra.music.utils.AppLocales

@Composable
internal fun AppearanceSettings(
    accountFacade: LyraModelAccountAndSettingsFacade,
    navController: NavHostController,
) {
    val s by accountFacade.settings.collectAsStateWithLifecycle()
    val update = accountFacade::updateSettings
    val context = LocalContext.current
    val colors = LyraTheme.colors

    SettingsScaffold(stringResource(R.string.settings_category_appearance_title), navController) {
        SettingsSection(
            title = stringResource(R.string.settings_app_icon_title),
            footer = stringResource(R.string.settings_app_icon_footer),
        ) { AppIconPicker() }

        SettingsSection(title = stringResource(R.string.settings_section_theme)) {
            val activePreset = resolveLyraThemePreset(
                themeMode = s.themeMode,
                isSystemDark = isSystemInDarkTheme(),
            )
            LyraThemeSelectorGroup(
                selectedPreset = activePreset,
                onSelectPreset = { preset -> update { it.copy(themeMode = preset.storageKey) } },
                showCardSurface = false,
            )
            ThemeSelectorItem(
                label = stringResource(R.string.settings_app_language_title),
                description = stringResource(R.string.settings_app_language_subtitle),
                options = linkedMapOf(
                    AppSettings.LANGUAGE_SYSTEM to stringResource(R.string.settings_language_system),
                    "en" to "English",
                    "mr" to "मराठी",
                    "hi" to "हिन्दी",
                ),
                selectedKey = s.language,
                onSelectionChanged = { key ->
                    update { it.copy(language = key) }
                    AppLocales.apply(context, key)
                },
                leadingIcon = { Icon(Icons.Outlined.Language, null, tint = colors.secondaryText) },
            )
        }

        SettingsSection(title = stringResource(R.string.settings_lists_section)) {
            SwitchSettingItem(
                title = stringResource(R.string.settings_compact_lists_title),
                subtitle = stringResource(R.string.settings_compact_lists_subtitle),
                checked = s.compactLists,
                onCheckedChange = { v -> update { it.copy(compactLists = v) } },
                leadingIcon = { Icon(LyraIcons.Sort, null, tint = colors.secondaryText) },
            )
            SwitchSettingItem(
                title = stringResource(R.string.settings_show_scrollbar_title),
                subtitle = stringResource(R.string.settings_show_scrollbar_subtitle),
                checked = s.showScrollbar,
                onCheckedChange = { v -> update { it.copy(showScrollbar = v) } },
                leadingIcon = { Icon(LyraIcons.Tune, null, tint = colors.secondaryText) },
            )
        }
    }
}

@Composable
internal fun HomeSettings(
    accountFacade: LyraModelAccountAndSettingsFacade,
    navController: NavHostController,
) {
    val s by accountFacade.settings.collectAsStateWithLifecycle()
    val colors = LyraTheme.colors

    SettingsScaffold(stringResource(R.string.settings_home_title), navController) {
        SettingsSection(title = stringResource(R.string.settings_section_home_style)) {
            SwitchSettingItem(
                title = stringResource(R.string.home_dial_mixes_dial),
                subtitle = stringResource(R.string.lyra_listen_moods_and_mixes),
                checked = s.homeMixesDialEnabled,
                onCheckedChange = { v -> accountFacade.updateSettings { it.copy(homeMixesDialEnabled = v) } },
                leadingIcon = { Icon(LyraIcons.Radio, null, tint = colors.secondaryText) },
            )
            SwitchSettingItem(
                title = stringResource(R.string.home_dial_artist_dial),
                subtitle = stringResource(R.string.lyra_listen_artist_spotlight),
                checked = s.homeArtistDialEnabled,
                onCheckedChange = { v -> accountFacade.updateSettings { it.copy(homeArtistDialEnabled = v) } },
                leadingIcon = { Icon(LyraIcons.Person, null, tint = colors.secondaryText) },
            )
            SwitchSettingItem(
                title = stringResource(R.string.home_dial_local_files),
                subtitle = stringResource(R.string.home_local_files),
                checked = s.homeDialLocalFiles,
                onCheckedChange = { v -> accountFacade.updateSettings { it.copy(homeDialLocalFiles = v) } },
                leadingIcon = { Icon(LyraIcons.AudioFile, null, tint = colors.secondaryText) },
                enabled = s.homeArtistDialEnabled,
            )
            SwitchSettingItem(
                title = stringResource(R.string.home_dial_feeling_lucky),
                subtitle = stringResource(R.string.lyra_listen_featured_station),
                checked = s.homeLuckyTileEnabled,
                onCheckedChange = { v -> accountFacade.updateSettings { it.copy(homeLuckyTileEnabled = v) } },
                leadingIcon = { Icon(LyraIcons.Shuffle, null, tint = colors.secondaryText) },
            )
        }
    }
}

@Composable
internal fun PageActionsSettings(
    accountFacade: LyraModelAccountAndSettingsFacade,
    navController: NavHostController,
) {
    val s by accountFacade.settings.collectAsStateWithLifecycle()
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    val spacing = LyraTheme.spacing

    SettingsScaffold(stringResource(R.string.settings_pages_title), navController) {
        SettingsSection(title = null) {
            SwitchSettingItem(
                title = stringResource(R.string.settings_full_screen_detail_cover_title),
                subtitle = stringResource(R.string.settings_full_screen_detail_cover_subtitle),
                checked = s.fullScreenDetailCover,
                onCheckedChange = { value -> accountFacade.updateSettings { it.copy(fullScreenDetailCover = value) } },
                leadingIcon = { Icon(LyraIcons.Album, null, tint = colors.secondaryText) },
            )
        }
        Text(
            text = stringResource(R.string.settings_pages_description),
            style = typography.bodySecondary,
            color = colors.secondaryText,
        )
        listOf(
            DetailPage.ALBUM to R.string.settings_pages_album,
            DetailPage.PLAYLIST to R.string.settings_pages_playlist,
        ).forEach { (page, title) ->
            val slots = s.actions(page)
            fun save(list: List<ActionSlot>) = accountFacade.updateSettings {
                val encoded = DetailActions.encode(list)
                if (page == DetailPage.ALBUM) it.copy(albumActions = encoded) else it.copy(playlistActions = encoded)
            }
            fun move(from: Int, to: Int) {
                if (to in slots.indices) save(slots.toMutableList().apply { add(to, removeAt(from)) })
            }
            SettingsSection(title = stringResource(title)) {
                slots.forEachIndexed { index, slot ->
                    LyraCard(
                        containerColor = colors.surfaceLow,
                        shape = LyraShapes.Card,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            Modifier.padding(start = spacing.space3, end = spacing.space2, top = 6.dp, bottom = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(actionName(slot.action), style = typography.bodyPrimary, color = colors.primaryText)
                                Text(
                                    stringResource(if (slot.shown) R.string.settings_pages_in_bar else R.string.settings_pages_in_menu),
                                    style = typography.bodySecondary,
                                    color = colors.secondaryText,
                                )
                            }
                            LyraIconButton(
                                icon = LyraIcons.MoveUp,
                                contentDescription = stringResource(R.string.shelf_move_up),
                                onClick = { move(index, index - 1) },
                                enabled = index > 0,
                            )
                            LyraIconButton(
                                icon = LyraIcons.MoveDown,
                                contentDescription = stringResource(R.string.shelf_move_down),
                                onClick = { move(index, index + 1) },
                                enabled = index < slots.lastIndex,
                            )
                            LyraSwitch(
                                checked = slot.shown,
                                onCheckedChange = { shown ->
                                    save(slots.mapIndexed { i, it -> if (i == index) it.copy(shown = shown) else it })
                                },
                            )
                        }
                    }
                }
            }
        }
        LyraButton(
            text = stringResource(R.string.settings_pages_reset),
            onClick = { accountFacade.updateSettings { it.copy(albumActions = "", playlistActions = "") } },
            modifier = Modifier.fillMaxWidth(),
            size = LyraButtonSize.Compact,
            style = LyraButtonStyle.Outlined,
        )
    }
}
