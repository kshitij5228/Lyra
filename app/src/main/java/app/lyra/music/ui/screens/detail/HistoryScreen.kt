package app.lyra.music.ui.screens.detail

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import app.lyra.music.R
import app.lyra.music.data.HistoryEntry
import app.lyra.music.data.model.Song
import app.lyra.music.data.model.toSong
import app.lyra.music.ui.components.SongOptionsHost
import app.lyra.music.ui.state.LyraModelAccountAndSettingsFacade
import app.lyra.music.ui.state.LyraModelLibraryFacade
import app.lyra.music.ui.state.PlayerViewModelPlaybackFacade
import app.lyra.music.ui.components.LyraArtworkFrame
import app.lyra.music.ui.components.LyraBadge
import app.lyra.music.ui.components.LyraBadgeTone
import app.lyra.music.ui.components.LyraButton
import app.lyra.music.ui.components.LyraButtonSize
import app.lyra.music.ui.components.LyraButtonStyle
import app.lyra.music.ui.components.LyraCard
import app.lyra.music.ui.components.LyraDialog
import app.lyra.music.ui.components.LyraDivider
import app.lyra.music.ui.components.LyraEmptyState
import app.lyra.music.ui.components.LyraIconButton
import app.lyra.music.ui.components.LyraPageScaffold
import app.lyra.music.ui.theme.LyraIcons
import app.lyra.music.ui.theme.LyraShapes
import app.lyra.music.ui.theme.LyraTheme
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

private data class HistoryTimelineEntry(
    val entry: HistoryEntry,
    val song: Song,
    val timeLabel: String,
)

private data class HistoryDayGroup(
    val day: LocalDate,
    val label: String,
    val items: List<HistoryTimelineEntry>,
)

internal fun formatHistoryTime12h(
    playedAtMs: Long,
    zone: ZoneId = ZoneId.systemDefault(),
    locale: Locale = Locale.getDefault(),
): String {
    val formatter = DateTimeFormatter.ofPattern("h:mm a", locale)
    return Instant.ofEpochMilli(playedAtMs).atZone(zone).format(formatter)
}

/**
 * Editorial LYRA Listening History timeline grouped by day with 12-hour AM/PM timestamps.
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
    var entries by remember { mutableStateOf<List<HistoryEntry>?>(null) }
    var revision by remember { mutableIntStateOf(0) }
    var refreshing by remember { mutableStateOf(false) }
    var clearing by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<Song?>(null) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(local, revision) {
        refreshing = entries != null
        try {
            entries = libraryFacade.loadFullHistory()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            entries = local
        } finally {
            refreshing = false
        }
    }

    val list = entries.orEmpty()
    val songs = remember(list, saved) { list.map { it.track.toSong(it.track.id in saved) } }
    val title = stringResource(R.string.history_title)
    val todayLabel = stringResource(R.string.history_today)
    val yesterdayLabel = stringResource(R.string.history_yesterday)
    val zone = ZoneId.systemDefault()
    val locale = LocalLocale.current.platformLocale
    val dayFormat = remember(locale) { DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM) }
    val timeFormat = remember(locale) { DateTimeFormatter.ofPattern("h:mm a", locale) }

    val dayGroups = remember(list, songs, todayLabel, yesterdayLabel) {
        val now = LocalDate.now(zone)
        val grouped = LinkedHashMap<LocalDate, MutableList<HistoryTimelineEntry>>()
        list.forEachIndexed { index, entry ->
            val zoned = Instant.ofEpochMilli(entry.playedAt).atZone(zone)
            val day = zoned.toLocalDate()
            val bucket = grouped.getOrPut(day) { ArrayList() }
            bucket.add(
                HistoryTimelineEntry(
                    entry = entry,
                    song = songs[index],
                    timeLabel = zoned.format(timeFormat),
                ),
            )
        }
        grouped.entries.map { (day, groupItems) ->
            val label = when (day) {
                now -> todayLabel
                now.minusDays(1) -> yesterdayLabel
                else -> day.format(dayFormat).replaceFirstChar { it.titlecase(locale) }
            }
            HistoryDayGroup(day = day, label = label, items = groupItems)
        }
    }

    val colors = LyraTheme.colors
    val spacing = LyraTheme.spacing
    val typography = LyraTheme.typography

    LyraPageScaffold(
        title = title,
        onBack = { navController.popBackStack() },
        actions = {
            if (local.isNotEmpty()) {
                LyraIconButton(
                    icon = LyraIcons.Delete,
                    contentDescription = stringResource(R.string.history_clear),
                    onClick = { clearing = true },
                    contentColor = colors.primaryText,
                )
            }
        },
    ) { inner ->
        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = { revision++ },
            modifier = Modifier
                .fillMaxSize()
                .padding(inner),
        ) {
            when {
                entries == null -> Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    ContainedLoadingIndicator()
                }
                list.isEmpty() -> Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(spacing.space6),
                    contentAlignment = Alignment.Center,
                ) {
                    LyraEmptyState(
                        title = title,
                        message = stringResource(R.string.history_empty),
                        icon = LyraIcons.History,
                    )
                }
                else -> LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        start = spacing.pageGutter,
                        end = spacing.pageGutter,
                        top = spacing.space2,
                        bottom = spacing.dockHeight + spacing.space6,
                    ),
                    verticalArrangement = Arrangement.spacedBy(spacing.space4),
                ) {
                    items(
                        items = dayGroups,
                        key = { group -> "history_day_${group.day}" },
                        contentType = { "history_day_group" },
                    ) { group ->
                        Column(verticalArrangement = Arrangement.spacedBy(spacing.space2)) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = group.label,
                                    style = typography.headlineSection,
                                    color = colors.primaryText,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                LyraBadge(
                                    text = stringResource(R.string.history_day_plays, group.items.size),
                                    tone = LyraBadgeTone.Neutral,
                                )
                            }

                            LyraCard(
                                containerColor = colors.surfaceLow,
                                shape = LyraShapes.Card,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                group.items.forEachIndexed { idx, item ->
                                    val isCurrent = stable.currentSong?.id == item.song.id
                                    HistoryTrackRow(
                                        song = item.song,
                                        timeLabel = item.timeLabel,
                                        isCurrent = isCurrent,
                                        isPlaying = isCurrent && stable.isPlaying,
                                        onPlay = { playbackFacade.playSongs(songs, item.song, title) },
                                        onLongPress = { selected = item.song },
                                        onMoreOptions = { selected = item.song },
                                    )
                                    if (idx < group.items.lastIndex) {
                                        LyraDivider(
                                            modifier = Modifier.padding(horizontal = spacing.space3),
                                        )
                                    }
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
        context = songs,
        queueName = title,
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
private fun HistorySummaryCard(
    totalPlays: Int,
    latestTimeLabel: String,
    onPlayAll: () -> Unit,
    onShuffleAll: () -> Unit,
) {
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    val spacing = LyraTheme.spacing

    LyraCard(
        containerColor = colors.surfaceLow,
        shape = LyraShapes.Card,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(spacing.space4),
            verticalArrangement = Arrangement.spacedBy(spacing.space3),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(spacing.space3),
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(LyraShapes.Control)
                        .background(colors.tonalAccentContainer),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = LyraIcons.History,
                        contentDescription = null,
                        tint = colors.highlight,
                        modifier = Modifier.size(20.dp),
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.history_recent_plays, totalPlays),
                        style = typography.titleCompact,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.primaryText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (latestTimeLabel.isNotBlank()) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = stringResource(R.string.history_last_played_at, latestTimeLabel),
                            style = typography.bodySecondary,
                            color = colors.secondaryText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(spacing.space2),
            ) {
                LyraButton(
                    text = stringResource(R.string.history_play_all),
                    leadingIcon = LyraIcons.Play,
                    style = LyraButtonStyle.Primary,
                    size = LyraButtonSize.Compact,
                    modifier = Modifier.weight(1f),
                    onClick = onPlayAll,
                )
                LyraButton(
                    text = stringResource(R.string.history_shuffle),
                    leadingIcon = LyraIcons.Shuffle,
                    style = LyraButtonStyle.Tonal,
                    size = LyraButtonSize.Compact,
                    modifier = Modifier.weight(1f),
                    onClick = onShuffleAll,
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun HistoryTrackRow(
    song: Song,
    timeLabel: String,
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
                start = spacing.space3,
                end = spacing.space1,
                top = spacing.space2,
                bottom = spacing.space2,
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(spacing.space3),
    ) {
        Box(contentAlignment = Alignment.Center) {
            LyraArtworkFrame(
                imageModel = song.albumArtUriString,
                contentDescription = null,
                size = 48.dp,
                shape = LyraShapes.ArtworkSmall,
            )
            if (isCurrent) {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(LyraShapes.ArtworkSmall)
                        .background(colors.scrim.copy(alpha = 0.45f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = if (isPlaying) LyraIcons.Waveform else LyraIcons.Pause,
                        contentDescription = null,
                        tint = colors.highlight,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = song.title,
                style = typography.titleCompact,
                fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Medium,
                color = if (isCurrent) colors.highlight else colors.primaryText,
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

        Surface(
            shape = LyraShapes.Pill,
            color = if (isCurrent) colors.tonalAccentContainer else colors.surface,
        ) {
            Text(
                text = timeLabel,
                style = typography.studioTimecode,
                color = if (isCurrent) colors.highlight else colors.secondaryText,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }

        LyraIconButton(
            icon = LyraIcons.MoreVert,
            contentDescription = stringResource(R.string.player_cd_more_options),
            onClick = onMoreOptions,
            contentColor = colors.secondaryText,
            visualSize = 36.dp,
            iconSize = 18.dp,
        )
    }
}
