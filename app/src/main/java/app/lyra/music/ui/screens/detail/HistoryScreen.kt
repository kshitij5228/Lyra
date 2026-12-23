package app.lyra.music.ui.screens.detail

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import app.lyra.music.R
import app.lyra.music.data.HistoryEntry
import app.lyra.music.data.MusicSource
import app.lyra.music.data.model.Song
import app.lyra.music.data.model.toSong
import app.lyra.music.data.source
import app.lyra.music.ui.components.LyraArtworkFrame
import app.lyra.music.ui.components.LyraChip
import app.lyra.music.ui.components.LyraDialog
import app.lyra.music.ui.components.LyraEmptyState
import app.lyra.music.ui.components.LyraErrorState
import app.lyra.music.ui.components.LyraIconButton
import app.lyra.music.ui.components.LyraSearchField
import app.lyra.music.ui.components.SongOptionsHost
import app.lyra.music.ui.state.LyraModelAccountAndSettingsFacade
import app.lyra.music.ui.state.LyraModelLibraryFacade
import app.lyra.music.ui.state.PlayerViewModelPlaybackFacade
import app.lyra.music.ui.theme.LyraIcons
import app.lyra.music.ui.theme.LyraMotion
import app.lyra.music.ui.theme.LyraShapes
import app.lyra.music.ui.theme.LyraTheme
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Spotify-Recents-inspired LYRA Listening History screen.
 *
 * Uses LYRA's own design tokens, typography, artwork loader, playback facades, and
 * on-device + Spotify recent-plays history without fabricating records or altering source identity.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun HistoryScreen(
    libraryFacade: LyraModelLibraryFacade,
    playbackFacade: PlayerViewModelPlaybackFacade,
    accountFacade: LyraModelAccountAndSettingsFacade,
    navController: NavHostController,
) {
    val local by libraryFacade.listeningHistory.collectAsStateWithLifecycle()
    val saved by libraryFacade.favorites.collectAsStateWithLifecycle()
    val stable by playbackFacade.stableState.collectAsStateWithLifecycle()
    val isOnline by libraryFacade.online.collectAsStateWithLifecycle()

    var entries by remember { mutableStateOf<List<HistoryEntry>?>(null) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var revision by remember { mutableIntStateOf(0) }
    var refreshing by remember { mutableStateOf(false) }
    var clearing by remember { mutableStateOf(false) }
    var overflowOpen by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<Song?>(null) }

    var activeFilterKey by rememberSaveable { mutableStateOf(HistorySourceFilter.ALL.storageKey) }
    var searchOpen by rememberSaveable { mutableStateOf(false) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var visibleLimit by rememberSaveable { mutableIntStateOf(HISTORY_PAGE_SIZE) }
    var expandedDayKeys by rememberSaveable { mutableStateOf(emptyList<String>()) }

    val activeFilter = remember(activeFilterKey) { HistorySourceFilter.fromStorageKey(activeFilterKey) }
    val listState = rememberLazyListState()
    val focusRequester = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val scope = rememberCoroutineScope()

    val headerTitle = stringResource(R.string.history_header_title)
    val queueTitle = stringResource(R.string.history_title)
    val todayLabel = stringResource(R.string.history_today)
    val yesterdayLabel = stringResource(R.string.history_yesterday)
    val errorMessageDefault = stringResource(R.string.history_error_message)

    val zone = ZoneId.systemDefault()
    val locale = LocalLocale.current.platformLocale

    BackHandler(enabled = searchOpen) {
        searchQuery = ""
        searchOpen = false
        focusManager.clearFocus()
    }

    LaunchedEffect(searchOpen) {
        if (searchOpen) {
            runCatching { focusRequester.requestFocus() }
        } else {
            focusManager.clearFocus()
        }
    }

    LaunchedEffect(local, revision) {
        refreshing = entries != null
        loadError = null
        try {
            entries = libraryFacade.loadFullHistory()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            loadError = failure.message?.takeIf { it.isNotBlank() } ?: errorMessageDefault
        } finally {
            refreshing = false
        }
    }

    LaunchedEffect(activeFilterKey, searchQuery) {
        visibleLimit = HISTORY_PAGE_SIZE
    }

    val allEntries = entries.orEmpty()
    val filteredEntries = remember(allEntries, activeFilter, searchQuery) {
        filterHistoryEntries(allEntries, activeFilter, searchQuery)
    }
    val page = remember(filteredEntries, visibleLimit) {
        paginateHistory(filteredEntries, visibleLimit)
    }
    val visibleSongs = remember(page.items, saved) {
        page.items.map { it.track.toSong(it.track.id in saved) }
    }
    val filteredSongs = remember(filteredEntries, saved) {
        filteredEntries.map { it.track.toSong(it.track.id in saved) }
    }
    val today = remember(allEntries, revision, zone) { LocalDate.now(zone) }
    val dayGroups = remember(page.items, today, zone, todayLabel, yesterdayLabel, locale) {
        groupHistoryByLocalDate(
            entries = page.items,
            today = today,
            zone = zone,
            todayLabel = todayLabel,
            yesterdayLabel = yesterdayLabel,
            locale = locale,
        )
    }

    val shouldLoadMore by remember {
        derivedStateOf {
            val total = listState.layoutInfo.totalItemsCount
            val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            total > 0 && lastVisible >= total - 8
        }
    }
    LaunchedEffect(shouldLoadMore, page.hasMore, filteredEntries.size) {
        if (shouldLoadMore && page.hasMore) {
            visibleLimit = (visibleLimit + HISTORY_PAGE_SIZE).coerceAtMost(filteredEntries.size)
        }
    }

    val colors = LyraTheme.colors
    val spacing = LyraTheme.spacing
    val typography = LyraTheme.typography
    val isMidnight = LyraTheme.isMidnight
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()

    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = if (isMidnight) Color.Transparent else colors.canvas,
        contentColor = colors.primaryText,
        topBar = {
            TopAppBar(
                scrollBehavior = scrollBehavior,
                title = {
                    Text(
                        text = headerTitle,
                        style = typography.headlinePage,
                        color = colors.primaryText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = {
                    LyraIconButton(
                        icon = LyraIcons.Back,
                        contentDescription = stringResource(R.string.common_back),
                        onClick = {
                            if (searchOpen) {
                                searchQuery = ""
                                searchOpen = false
                            } else {
                                navController.popBackStack()
                            }
                        },
                        contentColor = colors.primaryText,
                    )
                },
                actions = {
                    LyraIconButton(
                        icon = if (searchOpen) LyraIcons.Close else LyraIcons.Search,
                        contentDescription = stringResource(
                            if (searchOpen) R.string.history_search_clear else R.string.history_search_cd,
                        ),
                        onClick = {
                            if (searchOpen) {
                                searchQuery = ""
                                searchOpen = false
                            } else {
                                searchOpen = true
                            }
                        },
                        contentColor = colors.primaryText,
                    )
                    if (local.isNotEmpty()) {
                        Box {
                            LyraIconButton(
                                icon = LyraIcons.MoreVert,
                                contentDescription = stringResource(R.string.history_more_actions_cd),
                                onClick = { overflowOpen = true },
                                contentColor = colors.primaryText,
                            )
                            DropdownMenu(
                                expanded = overflowOpen,
                                onDismissRequest = { overflowOpen = false },
                                containerColor = colors.surfaceLow,
                                shape = LyraShapes.Card,
                            ) {
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = stringResource(R.string.history_clear),
                                            style = typography.bodyPrimary,
                                            color = colors.error,
                                        )
                                    },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = LyraIcons.Delete,
                                            contentDescription = null,
                                            tint = colors.error,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    },
                                    onClick = {
                                        overflowOpen = false
                                        clearing = true
                                    },
                                )
                            }
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = if (isMidnight) Color.Transparent else colors.canvas,
                    scrolledContainerColor = if (isMidnight) colors.canvas.copy(alpha = 0.90f) else colors.canvas,
                    navigationIconContentColor = colors.primaryText,
                    titleContentColor = colors.primaryText,
                    actionIconContentColor = colors.primaryText,
                ),
            )
        },
    ) { inner ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(inner),
        ) {
            AnimatedVisibility(
                visible = searchOpen,
                enter = expandVertically(animationSpec = LyraMotion.fast()) + fadeIn(animationSpec = LyraMotion.fast()),
                exit = shrinkVertically(animationSpec = LyraMotion.exitStandard()) + fadeOut(animationSpec = LyraMotion.exitStandard()),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = spacing.pageGutter, vertical = spacing.space1),
                ) {
                    LyraSearchField(
                        query = searchQuery,
                        onQueryChange = { searchQuery = it },
                        placeholder = stringResource(R.string.history_search_hint),
                        clearDescription = stringResource(R.string.history_search_clear),
                        onSearch = { focusManager.clearFocus() },
                        modifier = Modifier.focusRequester(focusRequester),
                    )
                }
            }

            HistoryFilterRow(
                activeFilter = activeFilter,
                onSelectFilter = { selectedFilter ->
                    activeFilterKey = selectedFilter.storageKey
                },
            )

            AnimatedVisibility(
                visible = !isOnline,
                enter = expandVertically(animationSpec = LyraMotion.fast()) + fadeIn(animationSpec = LyraMotion.fast()),
                exit = shrinkVertically(animationSpec = LyraMotion.exitStandard()) + fadeOut(animationSpec = LyraMotion.exitStandard()),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.surfaceLow)
                        .padding(horizontal = spacing.pageGutter, vertical = spacing.space2),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(spacing.space2),
                ) {
                    Icon(
                        imageVector = LyraIcons.WifiOff,
                        contentDescription = null,
                        tint = colors.secondaryText,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = stringResource(R.string.history_offline_notice),
                        style = typography.bodySecondary,
                        color = colors.secondaryText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            if (loadError != null && entries != null) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = spacing.pageGutter, vertical = spacing.space2),
                ) {
                    LyraErrorState(
                        title = stringResource(R.string.history_error_title),
                        message = loadError ?: errorMessageDefault,
                        retryLabel = stringResource(R.string.history_retry),
                        onRetry = { revision++ },
                    )
                }
            }

            PullToRefreshBox(
                isRefreshing = refreshing,
                onRefresh = { revision++ },
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
            ) {
                when {
                    entries == null && loadError != null -> Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(spacing.pageGutter),
                        contentAlignment = Alignment.Center,
                    ) {
                        LyraErrorState(
                            title = stringResource(R.string.history_error_title),
                            message = loadError ?: errorMessageDefault,
                            retryLabel = stringResource(R.string.history_retry),
                            onRetry = { revision++ },
                        )
                    }

                    entries == null -> Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center,
                    ) {
                        ContainedLoadingIndicator()
                    }

                    allEntries.isEmpty() -> Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(spacing.space6),
                        contentAlignment = Alignment.Center,
                    ) {
                        LyraEmptyState(
                            title = queueTitle,
                            message = stringResource(R.string.history_empty),
                            icon = LyraIcons.History,
                        )
                    }

                    filteredEntries.isEmpty() && searchQuery.isNotBlank() -> Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(spacing.space6),
                        contentAlignment = Alignment.Center,
                    ) {
                        LyraEmptyState(
                            title = stringResource(R.string.history_search_empty_title),
                            message = stringResource(R.string.history_search_empty_message, searchQuery.trim()),
                            icon = LyraIcons.Search,
                            actionLabel = stringResource(R.string.history_search_clear),
                            onAction = { searchQuery = "" },
                        )
                    }

                    filteredEntries.isEmpty() -> {
                        val filterName = historyFilterLabel(activeFilter)
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(spacing.space6),
                            contentAlignment = Alignment.Center,
                        ) {
                            LyraEmptyState(
                                title = stringResource(R.string.history_filter_empty_title, filterName),
                                message = stringResource(R.string.history_filter_empty_message, filterName),
                                icon = LyraIcons.History,
                                actionLabel = stringResource(R.string.history_show_all),
                                onAction = { activeFilterKey = HistorySourceFilter.ALL.storageKey },
                            )
                        }
                    }

                    else -> LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(
                            top = spacing.space1,
                            bottom = spacing.dockHeight + spacing.space6,
                        ),
                    ) {
                        var flatOffset = 0
                        val isSearching = searchQuery.isNotBlank()
                        dayGroups.forEachIndexed { groupIndex, group ->
                            val groupStartOffset = flatOffset
                            flatOffset += group.entries.size
                            val dayKey = group.day.toString()
                            val isExpanded = isSearching || dayKey in expandedDayKeys
                            val stackArtworks = pickHistoryStackArtworks(group.entries, maxCount = 3)

                            item(
                                key = "history_day_header_${group.day}",
                                contentType = "history_day_header",
                            ) {
                                Text(
                                    text = group.label,
                                    style = typography.headlineSection,
                                    fontWeight = FontWeight.Bold,
                                    color = colors.primaryText,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(
                                            start = spacing.pageGutter,
                                            end = spacing.pageGutter,
                                            top = if (groupIndex == 0) spacing.space3 else spacing.space5,
                                            bottom = spacing.space2,
                                        ),
                                )
                            }

                            if (!isSearching) {
                                item(
                                    key = "history_day_stack_${group.day}",
                                    contentType = "history_day_stack",
                                ) {
                                    HistoryDayStackRow(
                                        artworkUris = stackArtworks,
                                        songCount = group.entries.size,
                                        isExpanded = isExpanded,
                                        onToggle = {
                                            expandedDayKeys = if (dayKey in expandedDayKeys) {
                                                expandedDayKeys - dayKey
                                            } else {
                                                expandedDayKeys + dayKey
                                            }
                                        },
                                    )
                                }
                            }

                            if (isExpanded) {
                                itemsIndexed(
                                    items = group.entries,
                                    key = { index, entry ->
                                        "history_row_${group.day}_${entry.playedAt}_${entry.track.id}_${groupStartOffset + index}"
                                    },
                                    contentType = { _, _ -> "history_track_row" },
                                ) { index, entry ->
                                    val song = visibleSongs[groupStartOffset + index]
                                    val isCurrent = stable.currentSong?.id == song.id
                                    val sourceLabel = historySourceLabel(entry.track.source)
                                    val timeLabel = remember(entry.playedAt, zone, locale) {
                                        formatHistoryTime12h(entry.playedAt, zone, locale)
                                    }
                                    HistoryTrackRow(
                                        song = song,
                                        metaLine = historyTrackSubtitle(song.displayArtist, song.album),
                                        sourceTimeLine = "$sourceLabel · $timeLabel",
                                        isCurrent = isCurrent,
                                        isPlaying = isCurrent && stable.isPlaying,
                                        onPlay = {
                                            playbackFacade.playSongs(
                                                filteredSongs.ifEmpty { visibleSongs },
                                                song,
                                                queueTitle,
                                            )
                                        },
                                        onLongPress = { selected = song },
                                        onMoreOptions = { selected = song },
                                    )
                                }
                            }
                        }

                        if (page.hasMore) {
                            item(
                                key = "history_loading_more",
                                contentType = "history_loading_more",
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = spacing.space4),
                                    horizontalArrangement = Arrangement.Center,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(18.dp),
                                        strokeWidth = 2.dp,
                                        color = colors.secondaryText,
                                    )
                                    Spacer(Modifier.size(spacing.space2))
                                    Text(
                                        text = stringResource(R.string.history_loading_more),
                                        style = typography.bodySecondary,
                                        color = colors.secondaryText,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    SongOptionsHost(
        playbackFacade = playbackFacade,
        libraryFacade = libraryFacade,
        accountFacade = accountFacade,
        navController = navController,
        selected = selected,
        context = filteredSongs.ifEmpty { visibleSongs },
        queueName = queueTitle,
    ) { selected = null }

    if (clearing) {
        LyraDialog(
            title = stringResource(R.string.history_clear),
            body = stringResource(R.string.history_clear_message),
            confirmLabel = stringResource(R.string.history_clear_confirm),
            dismissLabel = stringResource(android.R.string.cancel),
            destructive = true,
            onConfirm = {
                clearing = false
                scope.launch(Dispatchers.IO) { libraryFacade.clearListeningHistory() }
            },
            onDismissRequest = { clearing = false },
        )
    }
}

@Composable
private fun HistoryFilterRow(
    activeFilter: HistorySourceFilter,
    onSelectFilter: (HistorySourceFilter) -> Unit,
) {
    val spacing = LyraTheme.spacing
    val filters = remember { HistorySourceFilter.entries }
    LazyRow(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = spacing.pageGutter),
        horizontalArrangement = Arrangement.spacedBy(spacing.space2),
    ) {
        items(
            items = filters,
            key = { it.storageKey },
        ) { filter ->
            LyraChip(
                label = historyFilterLabel(filter),
                selected = filter == activeFilter,
                onClick = { onSelectFilter(filter) },
            )
        }
    }
}

@Composable
private fun historyFilterLabel(filter: HistorySourceFilter): String = when (filter) {
    HistorySourceFilter.ALL -> stringResource(R.string.history_filter_all)
    HistorySourceFilter.LOCAL -> stringResource(R.string.history_filter_local)
    HistorySourceFilter.YOUTUBE -> stringResource(R.string.history_filter_youtube)
    HistorySourceFilter.SPOTIFY -> stringResource(R.string.history_filter_spotify)
}

@Composable
private fun historySourceLabel(source: MusicSource): String = when (source) {
    MusicSource.Local -> stringResource(R.string.history_source_local)
    MusicSource.YouTubeMusic -> stringResource(R.string.history_source_youtube)
    MusicSource.Spotify -> stringResource(R.string.history_source_spotify)
    MusicSource.Addon -> stringResource(R.string.history_source_addon)
}

@Composable
private fun HistoryDayStackRow(
    artworkUris: List<String?>,
    songCount: Int,
    isExpanded: Boolean,
    onToggle: () -> Unit,
) {
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    val spacing = LyraTheme.spacing
    val rotation by animateFloatAsState(
        targetValue = if (isExpanded) 180f else 0f,
        animationSpec = LyraMotion.fast(),
        label = "history_day_chevron",
    )
    val label = if (songCount == 1) {
        stringResource(R.string.history_song_played_one)
    } else {
        stringResource(R.string.history_songs_played_other, songCount)
    }
    val toggleCd = stringResource(
        if (isExpanded) R.string.history_collapse_day_cd else R.string.history_expand_day_cd,
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onToggle)
            .padding(
                horizontal = spacing.pageGutter,
                vertical = spacing.space2,
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(spacing.space3),
    ) {
        StackedHistoryArtwork(
            artworkUris = artworkUris,
        )

        Text(
            text = label,
            style = typography.titleCard,
            fontWeight = FontWeight.Medium,
            color = colors.primaryText,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )

        Box(
            modifier = Modifier
                .size(28.dp)
                .clip(CircleShape)
                .border(
                    border = BorderStroke(1.dp, colors.secondaryText.copy(alpha = 0.72f)),
                    shape = CircleShape,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = LyraIcons.ChevronDown,
                contentDescription = toggleCd,
                tint = colors.secondaryText,
                modifier = Modifier
                    .size(18.dp)
                    .graphicsLayer { rotationZ = rotation },
            )
        }
    }
}

@Composable
private fun StackedHistoryArtwork(
    artworkUris: List<String?>,
) {
    val colors = LyraTheme.colors
    val backBg = colors.canvas
    val frontSize = 60.dp
    val shape = LyraShapes.ArtworkSmall

    // Fixed width keeps day labels aligned whether a day has 1 song or many.
    Box(
        modifier = Modifier
            .width(74.dp)
            .height(frontSize),
        contentAlignment = Alignment.CenterStart,
    ) {
        if (artworkUris.size >= 3) {
            Box(
                modifier = Modifier
                    .offset(x = 26.dp)
                    .size(46.dp)
                    .alpha(0.75f)
                    .clip(shape)
                    .border(BorderStroke(1.5.dp, backBg), shape),
            ) {
                LyraArtworkFrame(
                    imageModel = artworkUris[2],
                    contentDescription = null,
                    size = 46.dp,
                    shape = shape,
                )
            }
        }
        if (artworkUris.size >= 2) {
            Box(
                modifier = Modifier
                    .offset(x = 14.dp)
                    .size(52.dp)
                    .alpha(0.90f)
                    .clip(shape)
                    .border(BorderStroke(1.5.dp, backBg), shape),
            ) {
                LyraArtworkFrame(
                    imageModel = artworkUris[1],
                    contentDescription = null,
                    size = 52.dp,
                    shape = shape,
                )
            }
        }
        Box(
            modifier = Modifier
                .size(frontSize)
                .clip(shape)
                .border(BorderStroke(1.dp, colors.hairline), shape),
        ) {
            LyraArtworkFrame(
                imageModel = artworkUris.firstOrNull(),
                contentDescription = null,
                size = frontSize,
                shape = shape,
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun HistoryTrackRow(
    song: Song,
    metaLine: String,
    sourceTimeLine: String,
    isCurrent: Boolean,
    isPlaying: Boolean,
    onPlay: () -> Unit,
    onLongPress: () -> Unit,
    onMoreOptions: () -> Unit,
) {
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    val spacing = LyraTheme.spacing

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(
                onClick = onPlay,
                onLongClick = onLongPress,
            )
            .padding(
                start = spacing.pageGutter,
                end = spacing.space1,
                top = spacing.space2,
                bottom = spacing.space2,
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(spacing.space3),
    ) {
        LyraArtworkFrame(
            imageModel = song.albumArtUriString,
            contentDescription = null,
            size = 54.dp,
            shape = LyraShapes.ArtworkSmall,
        )

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = song.title,
                style = typography.titleCompact,
                fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Medium,
                color = if (isCurrent) colors.highlight else colors.primaryText,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (metaLine.isNotEmpty()) {
                Text(
                    text = metaLine,
                    style = typography.bodySecondary,
                    color = colors.secondaryText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = sourceTimeLine,
                style = typography.studioTimecode,
                color = if (isCurrent) colors.highlight else colors.tertiaryText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        if (isCurrent) {
            Icon(
                imageVector = if (isPlaying) LyraIcons.Waveform else LyraIcons.Pause,
                contentDescription = null,
                tint = colors.highlight,
                modifier = Modifier
                    .padding(end = spacing.space1)
                    .size(18.dp),
            )
        }

        LyraIconButton(
            icon = LyraIcons.MoreVert,
            contentDescription = stringResource(R.string.player_cd_more_options),
            onClick = onMoreOptions,
            contentColor = colors.secondaryText,
            visualSize = 36.dp,
            iconSize = 20.dp,
        )
    }
}
