package app.lyra.music.ui.screens.detail

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.lyra.music.R
import app.lyra.music.data.preferences.DetailAction
import app.lyra.music.data.preferences.DetailPage
import app.lyra.music.ui.components.lyraPressFeedback
import app.lyra.music.ui.state.PlayerViewModelPlaybackFacade
import app.lyra.music.ui.theme.LyraIcons
import app.lyra.music.ui.theme.LyraShapes
import app.lyra.music.ui.theme.LyraTheme

/** One button a page can offer: in the bar when the layout shows it, in the ⋮ menu otherwise. */
internal data class ActionSpec(
    val action: DetailAction,
    val icon: ImageVector,
    val label: String,
    val onClick: () -> Unit,
    val selected: Boolean = false,
    val enabled: Boolean = true,
    val destructive: Boolean = false,
)

/**
 * The page's secondary buttons grouped into a single compact pill toolbar (wrapping cleanly via
 * [FlowRow] without horizontal scrolling), with overflow actions placed in the ⋮ menu.
 */
@Composable
internal fun DetailActionBar(page: DetailPage, actions: List<ActionSpec>, playbackFacade: PlayerViewModelPlaybackFacade) {
    val settings by playbackFacade.settings.collectAsStateWithLifecycle()
    val available = actions.associateBy { it.action }
    val ordered = settings.actions(page).mapNotNull { slot -> available[slot.action]?.let { it to slot.shown } }
    val bar = ordered.filter { it.second }.map { it.first }
    val menu = ordered.filterNot { it.second }.map { it.first }
    if (bar.isEmpty() && menu.isEmpty()) return
    var expanded by remember { mutableStateOf(false) }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            shape = LyraShapes.Pill,
            color = LyraTheme.colors.surfaceLow,
            border = BorderStroke(LyraTheme.spacing.hairline, LyraTheme.colors.hairline),
        ) {
            FlowRow(
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                bar.forEach { spec ->
                    CompactDetailActionChip(
                        icon = spec.icon,
                        contentDescription = spec.label,
                        onClick = spec.onClick,
                        enabled = spec.enabled,
                        selected = spec.selected,
                        destructive = spec.destructive,
                    )
                }
                if (menu.isNotEmpty()) {
                    Box {
                        CompactDetailActionChip(
                            icon = LyraIcons.MoreVert,
                            contentDescription = stringResource(R.string.detail_more_actions),
                            onClick = { expanded = true },
                        )
                        DropdownMenu(
                            expanded = expanded,
                            onDismissRequest = { expanded = false },
                            shape = LyraShapes.Card,
                            containerColor = LyraTheme.colors.surfaceHigh,
                        ) {
                            menu.forEach { spec ->
                                val itemColor = when {
                                    !spec.enabled -> LyraTheme.colors.tertiaryText
                                    spec.destructive -> LyraTheme.colors.error
                                    else -> LyraTheme.colors.primaryText
                                }
                                DropdownMenuItem(
                                    text = { Text(spec.label, style = LyraTheme.typography.titleCompact, color = itemColor) },
                                    leadingIcon = { Icon(spec.icon, contentDescription = null, modifier = Modifier.size(20.dp)) },
                                    enabled = spec.enabled,
                                    colors = MenuDefaults.itemColors(
                                        textColor = itemColor,
                                        leadingIconColor = itemColor,
                                        disabledTextColor = LyraTheme.colors.tertiaryText,
                                        disabledLeadingIconColor = LyraTheme.colors.tertiaryText,
                                    ),
                                    onClick = { expanded = false; spec.onClick() },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CompactDetailActionChip(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    selected: Boolean = false,
    destructive: Boolean = false,
) {
    val colors = LyraTheme.colors
    val interactionSource = remember { MutableInteractionSource() }
    val container = when {
        selected -> colors.interactiveAccent
        destructive -> colors.errorContainer
        else -> Color.Transparent
    }
    val tint = when {
        !enabled -> colors.tertiaryText
        selected -> colors.onInteractiveAccent
        destructive -> colors.error
        else -> colors.primaryText
    }
    Surface(
        shape = CircleShape,
        color = container,
        modifier = Modifier
            .size(36.dp)
            .clip(CircleShape)
            .lyraPressFeedback(interactionSource, enabled)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .semantics { this.contentDescription = contentDescription },
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

/** The download button of a page, reflecting what is already kept on the device. */
@Composable
internal fun downloadAction(playbackFacade: PlayerViewModelPlaybackFacade, item: app.lyra.music.data.Music): ActionSpec {
    val collections by playbackFacade.downloadCollections.collectAsStateWithLifecycle()
    val preparations by playbackFacade.downloadPreparations.collectAsStateWithLifecycle()
    val progress = collections[item.id]
    val complete = progress?.isComplete == true
    val requested = progress != null || item.id in preparations
    return ActionSpec(
        DetailAction.DOWNLOAD,
        if (complete) LyraIcons.Downloaded else LyraIcons.Download,
        stringResource(if (complete) R.string.download_remove else if (requested) R.string.download_cancel else R.string.download_action),
        onClick = { playbackFacade.toggleDownloadItem(item) }, selected = complete,
    )
}

/** Names of the buttons in Settings. */
@Composable
internal fun actionName(action: DetailAction): String = stringResource(when (action) {
    DetailAction.DOWNLOAD -> R.string.download_action
    DetailAction.ADD_TRACKS -> R.string.playlist_add_tracks
    DetailAction.SAVE -> R.string.saved_add
    DetailAction.PIN -> R.string.pin_add
    DetailAction.RADIO -> R.string.radio
    DetailAction.SHARE -> R.string.detail_share
    DetailAction.SORT -> R.string.playlist_sort
    DetailAction.REORDER -> R.string.reorder
    DetailAction.EDIT -> R.string.detail_edit
    DetailAction.EXPORT -> R.string.playlist_export_csv
    DetailAction.CONVERT -> R.string.convert_to
    DetailAction.DELETE -> R.string.playlist_delete
})
