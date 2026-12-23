package app.lyra.music.ui.player

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.lyra.music.R
import app.lyra.music.data.model.Song
import app.lyra.music.ui.components.subcomps.PlayingEqIcon
import app.lyra.music.ui.state.PlayerViewModelPlaybackFacade
import app.lyra.music.ui.components.LyraArtworkFrame
import app.lyra.music.ui.components.LyraButton
import app.lyra.music.ui.components.LyraButtonStyle
import app.lyra.music.ui.components.LyraCard
import app.lyra.music.ui.components.LyraDialog
import app.lyra.music.ui.components.LyraEmptyState
import app.lyra.music.ui.components.LyraIconButton
import app.lyra.music.ui.components.LyraSnackbarBar
import app.lyra.music.ui.theme.LyraIcons
import app.lyra.music.ui.theme.LyraShapes
import app.lyra.music.ui.theme.LyraTheme
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState

internal data class LyraQueueEntry(
    val queueIndex: Int,
    val uniqueKey: String,
    val song: Song,
)

internal fun lyraResolveCurrentQueueIndex(
    queue: List<Song>,
    currentSong: Song?,
    mediaItemIndex: Int,
): Int {
    if (queue.isEmpty()) return -1
    if (mediaItemIndex in queue.indices && (currentSong == null || queue[mediaItemIndex].id == currentSong.id)) {
        return mediaItemIndex
    }
    if (currentSong != null) {
        val byId = queue.indexOfFirst { it.id == currentSong.id }
        if (byId >= 0) return byId
    }
    return if (mediaItemIndex in queue.indices) mediaItemIndex else -1
}

internal fun lyraBuildUpNextEntries(
    queue: List<Song>,
    currentIndex: Int,
): List<LyraQueueEntry> {
    if (queue.isEmpty()) return emptyList()
    val startIndex = (currentIndex + 1).coerceAtLeast(0)
    if (startIndex >= queue.size) return emptyList()
    val seenCounts = HashMap<String, Int>()
    return (startIndex until queue.size).map { idx ->
        val track = queue[idx]
        val occ = (seenCounts[track.id] ?: 0) + 1
        seenCounts[track.id] = occ
        LyraQueueEntry(
            queueIndex = idx,
            uniqueKey = "${track.id}#$occ",
            song = track,
        )
    }
}

internal fun lyraBuildHistoryEntries(
    queue: List<Song>,
    currentIndex: Int,
): List<LyraQueueEntry> {
    if (queue.isEmpty() || currentIndex <= 0) return emptyList()
    val endIndex = currentIndex.coerceAtMost(queue.size)
    val seenCounts = HashMap<String, Int>()
    return (0 until endIndex).map { idx ->
        val track = queue[idx]
        val occ = (seenCounts[track.id] ?: 0) + 1
        seenCounts[track.id] = occ
        LyraQueueEntry(
            queueIndex = idx,
            uniqueKey = "hist:${track.id}#$occ",
            song = track,
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun LyraQueuePane(
    playbackFacade: PlayerViewModelPlaybackFacade,
    onBack: () -> Unit,
    onAddSongs: () -> Unit,
    onOpenSongOptions: (Song) -> Unit,
    onOpenSleepTimer: () -> Unit,
    modifier: Modifier = Modifier,
    showBackHeader: Boolean = true,
) {
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    val spacing = LyraTheme.spacing
    val haptics = LocalHapticFeedback.current

    val stableState by playbackFacade.stableState.collectAsStateWithLifecycle()
    val uiState by playbackFacade.playerUiState.collectAsStateWithLifecycle()
    val canRefreshRecommendations by playbackFacade.canRefreshRecommendations.collectAsStateWithLifecycle()
    val settings by playbackFacade.settings.collectAsStateWithLifecycle()
    val jamState by playbackFacade.jamUiState.collectAsStateWithLifecycle()
    val jamRoom = jamState.room?.takeIf {
        jamState.session != null && !jamState.isClosed && it.lifecycle.status == "active"
    }
    val canManageQueue = jamRoom == null || jamState.session?.participantId == jamRoom.hostId
    val canAddSongsToQueue = jamRoom == null || canManageQueue || jamRoom.permissions.allowParticipantQueue

    val queue = uiState.currentPlaybackQueue
    val currentSong = stableState.currentSong
    val currentIndex = remember(queue, currentSong?.id, stableState.currentMediaItemIndex) {
        lyraResolveCurrentQueueIndex(queue, currentSong, stableState.currentMediaItemIndex)
    }

    val historyEntries = remember(queue, currentIndex, settings.showQueueHistory) {
        if (settings.showQueueHistory) lyraBuildHistoryEntries(queue, currentIndex) else emptyList()
    }
    var historyExpanded by rememberSaveable { mutableStateOf(false) }

    val baseEntries = remember(queue, currentIndex) {
        lyraBuildUpNextEntries(queue, currentIndex)
    }

    var localReorderPreview by remember(baseEntries) { mutableStateOf<List<LyraQueueEntry>?>(null) }
    var dragStartQueueIndex by remember { mutableStateOf<Int?>(null) }
    val displayEntries = localReorderPreview ?: baseEntries

    val listState = rememberLazyListState()
    val reorderableState = rememberReorderableLazyListState(
        lazyListState = listState,
        onMove = { from, to ->
            val currentList = (localReorderPreview ?: baseEntries).toMutableList()
            val fromIdx = currentList.indexOfFirst { it.uniqueKey == from.key }
            val toIdx = currentList.indexOfFirst { it.uniqueKey == to.key }
            if (fromIdx < 0 || toIdx < 0 || fromIdx == toIdx) return@rememberReorderableLazyListState
            if (dragStartQueueIndex == null) {
                dragStartQueueIndex = currentList[fromIdx].queueIndex
            }
            val item = currentList.removeAt(fromIdx)
            currentList.add(toIdx, item)
            localReorderPreview = currentList
        },
    )

    var showHeaderMenu by remember { mutableStateOf(false) }
    var showClearDialog by remember { mutableStateOf(false) }
    var showSavePlaylistSheet by remember { mutableStateOf(false) }

    val queueNamedTemplate = stringResource(R.string.queue_save_playlist_named)
    val queueCurrentDefault = stringResource(R.string.queue_save_playlist_current)
    val defaultPlaylistName = remember(uiState.currentQueueSourceName, currentSong?.title) {
        uiState.currentQueueSourceName.takeIf { it.isNotBlank() }?.let {
            String.format(queueNamedTemplate, it)
        } ?: currentSong?.title ?: queueCurrentDefault
    }

    val totalRemainingMs = remember(displayEntries) {
        displayEntries.sumOf { it.song.duration.coerceAtLeast(0L) }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(if (LyraTheme.isMidnight) Color.Transparent else colors.canvas)
            .then(
                if (showBackHeader) {
                    Modifier
                        .windowInsetsPadding(WindowInsets.statusBars)
                        .navigationBarsPadding()
                } else {
                    Modifier
                }
            ),
    ) {
        if (showBackHeader) {
            LyraPlayerSubHeader(
                title = stringResource(R.string.queue_title),
                onBack = onBack,
                trailingContent = {
                    QueueOverflowMenu(
                        expanded = showHeaderMenu,
                        canRefreshRecommendations = canRefreshRecommendations,
                        onOpenMenu = { showHeaderMenu = true },
                        onDismiss = { showHeaderMenu = false },
                        onSavePlaylist = { showSavePlaylistSheet = true },
                        onSleepTimer = onOpenSleepTimer,
                        onRefreshRecommendations = { playbackFacade.refreshRecommendations() },
                    )
                },
            )
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = spacing.pageGutter),
            verticalArrangement = Arrangement.spacedBy(spacing.space3),
        ) {
            // Now Playing Card
            if (currentSong != null) {
                Column(verticalArrangement = Arrangement.spacedBy(spacing.space1)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(R.string.player_now_playing),
                            style = typography.studioLabel.copy(fontWeight = FontWeight.SemiBold),
                            color = colors.secondaryText,
                        )
                        if (!showBackHeader) {
                            QueueOverflowMenu(
                                expanded = showHeaderMenu,
                                canRefreshRecommendations = canRefreshRecommendations,
                                onOpenMenu = { showHeaderMenu = true },
                                onDismiss = { showHeaderMenu = false },
                                onSavePlaylist = { showSavePlaylistSheet = true },
                                onSleepTimer = onOpenSleepTimer,
                                onRefreshRecommendations = { playbackFacade.refreshRecommendations() },
                            )
                        }
                    }

                    LyraCard(
                        shape = LyraShapes.Card,
                        containerColor = colors.surfaceLow,
                        borderColor = colors.hairline,
                        showHairline = true,
                        onClick = { onOpenSongOptions(currentSong) },
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = spacing.space3, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(spacing.space3),
                        ) {
                            LyraArtworkFrame(
                                imageModel = currentSong.albumArtUriString,
                                contentDescription = stringResource(R.string.common_album_art_for_title, currentSong.title),
                                size = 46.dp,
                                shape = LyraShapes.ArtworkSmall,
                            )
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                Text(
                                    text = currentSong.title,
                                    style = typography.titleCompact.copy(fontWeight = FontWeight.SemiBold),
                                    color = colors.primaryText,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = currentSong.displayArtist,
                                    style = typography.bodySecondary,
                                    color = colors.secondaryText,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            PlayingEqIcon(
                                modifier = Modifier.size(width = 22.dp, height = 16.dp),
                                color = colors.interactiveAccent,
                                isPlaying = stableState.isPlaying,
                            )
                        }
                    }
                }
            }

            // Up Next header row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = pluralStringResource(
                        R.plurals.lyra_queue_up_next_count,
                        displayEntries.size,
                        displayEntries.size,
                    ),
                    style = typography.studioLabel.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.secondaryText,
                )
                if (totalRemainingMs > 0L) {
                    Text(
                        text = lyraFormatPlayerTime(totalRemainingMs),
                        style = typography.studioTimecode,
                        color = colors.tertiaryText,
                    )
                }
            }

            // Reorderable Queue list (plus optional Queue History section above)
            if (displayEntries.isEmpty() && historyEntries.isEmpty()) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentAlignment = Alignment.Center,
                ) {
                    LyraEmptyState(
                        title = stringResource(R.string.queue_empty_label),
                        message = stringResource(R.string.queue_tracks_empty),
                        icon = LyraIcons.QueueOutline,
                    )
                }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentPadding = PaddingValues(bottom = spacing.space3),
                    verticalArrangement = Arrangement.spacedBy(spacing.space1),
                ) {
                    if (historyEntries.isNotEmpty()) {
                        item(key = "queue_history_toggle", contentType = "queue_section_header") {
                            LyraCard(
                                shape = LyraShapes.Control,
                                containerColor = colors.surfaceLow,
                                borderColor = colors.hairline,
                                showHairline = true,
                                onClick = { historyExpanded = !historyExpanded },
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = spacing.space3, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(spacing.space2),
                                ) {
                                    Icon(
                                        imageVector = LyraIcons.History,
                                        contentDescription = null,
                                        tint = colors.secondaryText,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Text(
                                        text = stringResource(R.string.lyra_queue_previously_played, historyEntries.size),
                                        style = typography.titleCompact,
                                        color = colors.primaryText,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Icon(
                                        imageVector = if (historyExpanded) LyraIcons.ChevronUp else LyraIcons.ChevronDown,
                                        contentDescription = null,
                                        tint = colors.secondaryText,
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                            }
                        }
                        if (historyExpanded) {
                            items(
                                items = historyEntries,
                                key = { it.uniqueKey },
                                contentType = { "queue_history_track" },
                            ) { entry ->
                                app.lyra.music.ui.components.LyraTrackRow(
                                    title = entry.song.title,
                                    subtitle = entry.song.displayArtist,
                                    artworkModel = entry.song.albumArtUriString,
                                    onClick = {
                                        playbackFacade.showAndPlaySong(
                                            song = entry.song,
                                            contextSongs = queue,
                                            queueName = uiState.currentQueueSourceName,
                                            indexInQueue = entry.queueIndex,
                                        )
                                    },
                                    onMoreClick = { onOpenSongOptions(entry.song) },
                                )
                            }
                        }
                    }
                    if (displayEntries.isEmpty()) {
                        item(key = "queue_up_next_empty", contentType = "queue_empty") {
                            LyraEmptyState(
                                title = stringResource(R.string.queue_empty_label),
                                message = stringResource(R.string.queue_tracks_empty),
                                icon = LyraIcons.QueueOutline,
                            )
                        }
                    } else {
                        itemsIndexed(
                            items = displayEntries,
                            key = { _, item -> item.uniqueKey },
                            contentType = { _, _ -> "queue_track" },
                        ) { localIdx, entry ->
                            ReorderableItem(reorderableState, key = entry.uniqueKey) { _ ->
                                val isNextTarget = entry.queueIndex == currentIndex + 1
                                QueueTrackRow(
                                    song = entry.song,
                                    isFirstUpNext = isNextTarget,
                                    isLastUpNext = entry.queueIndex == queue.lastIndex,
                                    canManageQueue = canManageQueue,
                                    dragModifier = if (canManageQueue) {
                                        Modifier.draggableHandle(
                                            onDragStarted = {
                                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                            },
                                            onDragStopped = {
                                                val startIdx = dragStartQueueIndex
                                                val targetOffset = localReorderPreview
                                                    ?.indexOfFirst { it.uniqueKey == entry.uniqueKey }
                                                    ?.takeIf { it >= 0 }
                                                dragStartQueueIndex = null
                                                localReorderPreview = null
                                                if (startIdx != null && targetOffset != null) {
                                                    val endIdx = (currentIndex + 1) + targetOffset
                                                    if (startIdx != endIdx && endIdx in queue.indices) {
                                                        playbackFacade.reorderQueueItem(startIdx, endIdx)
                                                    }
                                                }
                                            },
                                        )
                                    } else {
                                        Modifier
                                    },
                                    onPlay = {
                                        playbackFacade.showAndPlaySong(
                                            song = entry.song,
                                            contextSongs = queue,
                                            queueName = uiState.currentQueueSourceName,
                                            indexInQueue = entry.queueIndex,
                                        )
                                    },
                                    onPlayNext = {
                                        val target = (currentIndex + 1).coerceIn(0, queue.lastIndex)
                                        if (entry.queueIndex != target) {
                                            playbackFacade.reorderQueueItem(entry.queueIndex, target)
                                        }
                                    },
                                    onMoveUp = {
                                        if (entry.queueIndex > currentIndex + 1) {
                                            playbackFacade.reorderQueueItem(entry.queueIndex, entry.queueIndex - 1)
                                        }
                                    },
                                    onMoveDown = {
                                        if (entry.queueIndex < queue.lastIndex) {
                                            playbackFacade.reorderQueueItem(entry.queueIndex, entry.queueIndex + 1)
                                        }
                                    },
                                    onRemove = { playbackFacade.removeSongFromQueueAt(entry.queueIndex, entry.song.id) },
                                    onSongOptions = { onOpenSongOptions(entry.song) },
                                )
                            }
                        }
                    }
                }
            }
        }

        if (uiState.showQueueItemUndoBar && uiState.lastRemovedQueueSong != null) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = spacing.pageGutter, vertical = spacing.space2),
            ) {
                LyraSnackbarBar(
                    message = stringResource(R.string.queue_song_removed, uiState.lastRemovedQueueSong?.title.orEmpty()),
                    actionLabel = stringResource(R.string.common_undo),
                    onAction = playbackFacade::undoRemoveSongFromQueue,
                    onDismiss = playbackFacade::hideQueueItemUndoBar,
                )
            }
        }

        // Bottom Equal-Width Footer Pair
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = spacing.pageGutter, vertical = spacing.space3),
            horizontalArrangement = Arrangement.spacedBy(spacing.space3),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LyraButton(
                text = stringResource(R.string.queue_action_clear_queue),
                onClick = { showClearDialog = true },
                style = LyraButtonStyle.Outlined,
                leadingIcon = LyraIcons.Delete,
                enabled = displayEntries.isNotEmpty() && canManageQueue,
                modifier = Modifier.weight(1f),
            )
            LyraButton(
                text = stringResource(if (canAddSongsToQueue) R.string.jam_add_songs else R.string.jam_queue_locked),
                onClick = onAddSongs,
                style = LyraButtonStyle.Primary,
                leadingIcon = LyraIcons.Add,
                enabled = canAddSongsToQueue,
                modifier = Modifier.weight(1f),
            )
        }
    }

    if (showClearDialog) {
        LyraDialog(
            title = stringResource(R.string.queue_dialog_clear_queue_title),
            body = stringResource(R.string.queue_dialog_clear_queue_message),
            confirmLabel = stringResource(R.string.common_clear),
            dismissLabel = stringResource(R.string.common_cancel),
            destructive = true,
            onConfirm = {
                playbackFacade.clearQueueExceptCurrent()
                showClearDialog = false
            },
            onDismissRequest = { showClearDialog = false },
        )
    }

    if (showSavePlaylistSheet) {
        LyraSaveQueuePlaylistSheet(
            songs = queue,
            defaultPlaylistName = defaultPlaylistName,
            onSave = { name, selected -> playbackFacade.saveQueueAsPlaylist(name, selected) },
            onDismiss = { showSavePlaylistSheet = false },
        )
    }
}

@Composable
private fun QueueOverflowMenu(
    expanded: Boolean,
    canRefreshRecommendations: Boolean,
    onOpenMenu: () -> Unit,
    onDismiss: () -> Unit,
    onSavePlaylist: () -> Unit,
    onSleepTimer: () -> Unit,
    onRefreshRecommendations: () -> Unit,
) {
    val colors = LyraTheme.colors
    Box {
        LyraIconButton(
            icon = LyraIcons.MoreVert,
            contentDescription = stringResource(R.string.player_cd_more_options),
            onClick = onOpenMenu,
            contentColor = colors.primaryText,
            visualSize = 44.dp,
        )
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = onDismiss,
            containerColor = colors.surfaceLow,
        ) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.lyra_queue_save_playlist)) },
                leadingIcon = { Icon(LyraIcons.PlaylistAdd, contentDescription = null) },
                onClick = {
                    onDismiss()
                    onSavePlaylist()
                },
                colors = MenuDefaults.itemColors(textColor = colors.primaryText, leadingIconColor = colors.secondaryText),
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.sleep_timer_title)) },
                leadingIcon = { Icon(LyraIcons.Timer, contentDescription = null) },
                onClick = {
                    onDismiss()
                    onSleepTimer()
                },
                colors = MenuDefaults.itemColors(textColor = colors.primaryText, leadingIconColor = colors.secondaryText),
            )
            if (canRefreshRecommendations) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.queue_cd_refresh_recommendations)) },
                    leadingIcon = { Icon(LyraIcons.Refresh, contentDescription = null) },
                    onClick = {
                        onDismiss()
                        onRefreshRecommendations()
                    },
                    colors = MenuDefaults.itemColors(textColor = colors.primaryText, leadingIconColor = colors.secondaryText),
                )
            }
        }
    }
}

@Composable
private fun QueueTrackRow(
    song: Song,
    isFirstUpNext: Boolean,
    isLastUpNext: Boolean,
    canManageQueue: Boolean,
    dragModifier: Modifier,
    onPlay: () -> Unit,
    onPlayNext: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onRemove: () -> Unit,
    onSongOptions: () -> Unit,
) {
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    val spacing = LyraTheme.spacing
    var menuExpanded by remember { mutableStateOf(false) }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 58.dp)
            .clip(LyraShapes.Control)
            .background(colors.canvas)
            .clickable(enabled = canManageQueue, onClick = onPlay)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(spacing.space2),
    ) {
        if (canManageQueue) {
            Box(
                modifier = dragModifier
                    .size(width = 36.dp, height = 44.dp),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = LyraIcons.DragHandle,
                    contentDescription = stringResource(R.string.queue_cd_reorder_song),
                    tint = colors.secondaryText,
                    modifier = Modifier.size(20.dp),
                )
            }
        } else {
            Spacer(Modifier.size(width = 12.dp, height = 44.dp))
        }

        LyraArtworkFrame(
            imageModel = song.albumArtUriString,
            contentDescription = stringResource(R.string.common_album_art_for_title, song.title),
            size = 44.dp,
            shape = LyraShapes.ArtworkSmall,
        )

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = song.title,
                style = typography.titleCompact.copy(fontWeight = FontWeight.Medium),
                color = colors.primaryText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = song.displayArtist,
                style = typography.bodySecondary,
                color = colors.secondaryText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        Box {
            LyraIconButton(
                icon = LyraIcons.MoreVert,
                contentDescription = stringResource(R.string.queue_more_options_for_song, song.title),
                onClick = { menuExpanded = true },
                contentColor = colors.secondaryText,
                visualSize = 40.dp,
            )
            DropdownMenu(
                expanded = menuExpanded,
                onDismissRequest = { menuExpanded = false },
                containerColor = colors.surfaceLow,
            ) {
                if (canManageQueue && !isFirstUpNext) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.song_info_action_queue_next)) },
                        leadingIcon = { Icon(LyraIcons.PlaylistPlay, contentDescription = null) },
                        onClick = {
                            menuExpanded = false
                            onPlayNext()
                        },
                        colors = MenuDefaults.itemColors(textColor = colors.primaryText, leadingIconColor = colors.secondaryText),
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.jam_move_up)) },
                        leadingIcon = { Icon(LyraIcons.MoveUp, contentDescription = null) },
                        onClick = {
                            menuExpanded = false
                            onMoveUp()
                        },
                        colors = MenuDefaults.itemColors(textColor = colors.primaryText, leadingIconColor = colors.secondaryText),
                    )
                }
                if (canManageQueue && !isLastUpNext) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.jam_move_down)) },
                        leadingIcon = { Icon(LyraIcons.MoveDown, contentDescription = null) },
                        onClick = {
                            menuExpanded = false
                            onMoveDown()
                        },
                        colors = MenuDefaults.itemColors(textColor = colors.primaryText, leadingIconColor = colors.secondaryText),
                    )
                }
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.playlist_add_to)) },
                    leadingIcon = { Icon(LyraIcons.MoreHoriz, contentDescription = null) },
                    onClick = {
                        menuExpanded = false
                        onSongOptions()
                    },
                    colors = MenuDefaults.itemColors(textColor = colors.primaryText, leadingIconColor = colors.secondaryText),
                )
                if (canManageQueue) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.lyra_queue_remove)) },
                        leadingIcon = { Icon(LyraIcons.Delete, contentDescription = null) },
                        onClick = {
                            menuExpanded = false
                            onRemove()
                        },
                        colors = MenuDefaults.itemColors(textColor = colors.error, leadingIconColor = colors.error),
                    )
                }
            }
        }
    }
}
