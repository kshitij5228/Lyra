package app.lyra.music.ui.screens.primary

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.lyra.music.R
import app.lyra.music.data.model.SortOption
import app.lyra.music.ui.components.LyraCard
import app.lyra.music.ui.components.LyraChip
import app.lyra.music.ui.components.LyraDivider
import app.lyra.music.ui.components.LyraModalSheet
import app.lyra.music.ui.components.LyraSwitchRow
import app.lyra.music.ui.theme.LyraIcons
import app.lyra.music.ui.theme.LyraShapes
import app.lyra.music.ui.theme.LyraTheme

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun LyraShelfSortAndViewSheet(
    options: List<SortOption>,
    collectionFilters: List<LyraCollectionFilter>,
    selectedCollectionFilter: LyraCollectionFilter,
    onSelectCollectionFilter: (LyraCollectionFilter) -> Unit,
    selectedOption: SortOption,
    showViewToggle: Boolean,
    viewAsList: Boolean,
    onViewAsListChange: (Boolean) -> Unit,
    onSelectOption: (SortOption) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    val spacing = LyraTheme.spacing

    LyraModalSheet(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.library_cd_sort_options),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = spacing.pageGutter, vertical = spacing.space3),
            verticalArrangement = Arrangement.spacedBy(spacing.space4),
        ) {
            if (collectionFilters.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(spacing.space2)) {
                    Text(
                        text = stringResource(R.string.lyra_shelf_filter_collections),
                        style = typography.studioLabel,
                        color = colors.secondaryText,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(spacing.space1),
                        verticalArrangement = Arrangement.spacedBy(0.dp),
                    ) {
                        collectionFilters.forEach { filter ->
                            val label = when (filter) {
                                LyraCollectionFilter.ALL -> R.string.lyra_shelf_filter_all
                                LyraCollectionFilter.PLAYLISTS -> R.string.library_tab_playlists
                                LyraCollectionFilter.ALBUMS -> R.string.library_tab_albums
                                LyraCollectionFilter.ARTISTS -> R.string.library_tab_artists
                                LyraCollectionFilter.LOCAL_SHARED -> R.string.lyra_shelf_filter_local_shared
                            }
                            LyraChip(
                                label = stringResource(label),
                                selected = filter == selectedCollectionFilter,
                                onClick = { onSelectCollectionFilter(filter) },
                            )
                        }
                    }
                }
            }

            if (showViewToggle) {
                LyraCard(containerColor = colors.surface) {
                    LyraSwitchRow(
                        title = stringResource(R.string.view_as_list),
                        leadingIcon = LyraIcons.Sort,
                        checked = viewAsList,
                        onCheckedChange = onViewAsListChange,
                    )
                }
            }

            if (options.isNotEmpty()) {
                LyraCard(containerColor = colors.surface) {
                    Column(modifier = Modifier.fillMaxWidth().selectableGroup()) {
                        options.forEachIndexed { index, option ->
                            val selected = option.storageKey == selectedOption.storageKey
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 52.dp)
                                    .selectable(
                                        selected = selected,
                                        role = Role.RadioButton,
                                        onClick = {
                                            onSelectOption(option)
                                            onDismiss()
                                        },
                                    )
                                    .padding(horizontal = spacing.space4, vertical = spacing.space2),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(spacing.space3),
                            ) {
                                Text(
                                    text = stringResource(option.displayNameRes),
                                    style = typography.titleCompact,
                                    color = if (selected) colors.interactiveAccent else colors.primaryText,
                                    modifier = Modifier.weight(1f),
                                )
                                if (selected) {
                                    Icon(
                                        imageVector = LyraIcons.Check,
                                        contentDescription = null,
                                        tint = colors.interactiveAccent,
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                            }
                            if (index < options.lastIndex) {
                                LyraDivider(insetStart = spacing.space4)
                            }
                        }
                    }
                }
            }
        }
    }
}
