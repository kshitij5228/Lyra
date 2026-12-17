package app.lyra.music.ui.screens.primary

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.lyra.music.R
import app.lyra.music.data.Music
import app.lyra.music.ui.components.LyraArtworkFrame
import app.lyra.music.ui.components.LyraCard
import app.lyra.music.ui.components.LyraIconButton
import app.lyra.music.ui.components.LyraModalSheet
import app.lyra.music.ui.theme.LyraIcons
import app.lyra.music.ui.theme.LyraShapes
import app.lyra.music.ui.theme.LyraTheme
import sh.calvin.reorderable.ReorderableColumn

/**
 * Editorial reorder sheet for pinned items providing both drag handles and explicit
 * 48dp Up/Down stepper buttons (WCAG 2.2 AA dragging-alternative compliance).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LyraPinsReorderSheet(
    pins: List<Music>,
    onMovePin: (fromIndex: Int, toIndex: Int) -> Unit,
    onUnpin: (Music) -> Unit,
    onDismiss: () -> Unit,
) {
    val spacing = LyraTheme.spacing
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography

    LyraModalSheet(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.home_dial_reorder_pins),
        subtitle = stringResource(R.string.home_dial_reorder_hint),
    ) {
        if (pins.isEmpty()) {
            Text(
                text = stringResource(R.string.home_dial_no_items),
                style = typography.bodySecondary,
                color = colors.secondaryText,
                modifier = Modifier.padding(horizontal = spacing.pageGutter, vertical = spacing.space4),
            )
            return@LyraModalSheet
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 460.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = spacing.pageGutter, vertical = spacing.space3),
        ) {
            ReorderableColumn(
                list = pins,
                onSettle = onMovePin,
                verticalArrangement = Arrangement.spacedBy(spacing.space2),
            ) { index, item, _ ->
                key(item.id) {
                    ReorderableItem {
                        LyraCard(
                            shape = LyraShapes.Control,
                            containerColor = colors.surface,
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = spacing.space3, vertical = spacing.space2),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(spacing.space2),
                            ) {
                                LyraArtworkFrame(
                                    imageModel = item.imageUrl,
                                    contentDescription = item.title,
                                    size = 44.dp,
                                    shape = LyraShapes.ArtworkSmall,
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = item.title,
                                        style = typography.titleCompact,
                                        color = colors.primaryText,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (item.subtitle.isNotBlank()) {
                                        Text(
                                            text = item.subtitle,
                                            style = typography.bodySecondary,
                                            color = colors.secondaryText,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                                LyraIconButton(
                                    icon = LyraIcons.MoveUp,
                                    contentDescription = stringResource(R.string.lyra_shelf_move_up),
                                    enabled = index > 0,
                                    onClick = { if (index > 0) onMovePin(index, index - 1) },
                                )
                                LyraIconButton(
                                    icon = LyraIcons.MoveDown,
                                    contentDescription = stringResource(R.string.lyra_shelf_move_down),
                                    enabled = index < pins.lastIndex,
                                    onClick = { if (index < pins.lastIndex) onMovePin(index, index + 1) },
                                )
                                LyraIconButton(
                                    icon = LyraIcons.Pin,
                                    contentDescription = stringResource(R.string.pin_remove),
                                    contentColor = colors.interactiveAccent,
                                    onClick = { onUnpin(item) },
                                )
                                LyraIconButton(
                                    icon = LyraIcons.DragHandle,
                                    contentDescription = stringResource(R.string.reorder),
                                    onClick = {},
                                    modifier = Modifier.draggableHandle(),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Editorial reorder + pin sheet for Artists in Rotation with Up/Down + drag handles.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LyraArtistsRotationSheet(
    artists: List<Music>,
    pinnedIds: Set<String>,
    encodedOrder: String,
    onSaveOrder: (String) -> Unit,
    onTogglePin: (Music) -> Unit,
    onDismiss: () -> Unit,
) {
    val spacing = LyraTheme.spacing
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    var ordered by remember(artists, encodedOrder) {
        mutableStateOf(orderItemsByEncodedIds(artists, encodedOrder))
    }
    LaunchedEffect(artists, encodedOrder) {
        ordered = orderItemsByEncodedIds(artists, encodedOrder)
    }

    fun moveAndPersist(from: Int, to: Int) {
        if (from !in ordered.indices || to !in ordered.indices || from == to) return
        val mutable = ordered.toMutableList()
        val moved = mutable.removeAt(from)
        mutable.add(to, moved)
        ordered = mutable
        onSaveOrder(encodeIdOrder(mutable.map(Music::id)))
    }

    LyraModalSheet(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.lyra_listen_artist_spotlight),
        subtitle = stringResource(R.string.home_dial_reorder_hint),
    ) {
        if (ordered.isEmpty()) {
            Text(
                text = stringResource(R.string.home_dial_no_items),
                style = typography.bodySecondary,
                color = colors.secondaryText,
                modifier = Modifier.padding(horizontal = spacing.pageGutter, vertical = spacing.space4),
            )
            return@LyraModalSheet
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 460.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = spacing.pageGutter, vertical = spacing.space3),
        ) {
            ReorderableColumn(
                list = ordered,
                onSettle = ::moveAndPersist,
                verticalArrangement = Arrangement.spacedBy(spacing.space2),
            ) { index, item, _ ->
                key(item.id) {
                    ReorderableItem {
                        val isPinned = item.id in pinnedIds
                        LyraCard(
                            shape = LyraShapes.Control,
                            containerColor = colors.surface,
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = spacing.space3, vertical = spacing.space2),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(spacing.space2),
                            ) {
                                LyraArtworkFrame(
                                    imageModel = item.imageUrl,
                                    contentDescription = item.title,
                                    size = 44.dp,
                                    isArtist = true,
                                )
                                Text(
                                    text = item.title,
                                    style = typography.titleCompact,
                                    color = colors.primaryText,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                LyraIconButton(
                                    icon = LyraIcons.MoveUp,
                                    contentDescription = stringResource(R.string.lyra_shelf_move_up),
                                    enabled = index > 0,
                                    onClick = { moveAndPersist(index, index - 1) },
                                )
                                LyraIconButton(
                                    icon = LyraIcons.MoveDown,
                                    contentDescription = stringResource(R.string.lyra_shelf_move_down),
                                    enabled = index < ordered.lastIndex,
                                    onClick = { moveAndPersist(index, index + 1) },
                                )
                                LyraIconButton(
                                    icon = if (isPinned) LyraIcons.Pin else LyraIcons.PinOutline,
                                    contentDescription = stringResource(if (isPinned) R.string.pin_remove else R.string.pin_add_home),
                                    contentColor = if (isPinned) colors.interactiveAccent else colors.secondaryText,
                                    onClick = { onTogglePin(item) },
                                )
                                LyraIconButton(
                                    icon = LyraIcons.DragHandle,
                                    contentDescription = stringResource(R.string.reorder),
                                    onClick = {},
                                    modifier = Modifier.draggableHandle(),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
