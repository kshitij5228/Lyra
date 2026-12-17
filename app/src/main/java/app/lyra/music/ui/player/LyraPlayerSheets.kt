package app.lyra.music.ui.player

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.lyra.music.R
import app.lyra.music.data.model.Artist
import app.lyra.music.data.model.Song
import app.lyra.music.playback.SleepTimer
import app.lyra.music.ui.components.LyraArtworkFrame
import app.lyra.music.ui.components.LyraButton
import app.lyra.music.ui.components.LyraButtonSize
import app.lyra.music.ui.components.LyraButtonStyle
import app.lyra.music.ui.components.LyraCard
import app.lyra.music.ui.components.LyraChip
import app.lyra.music.ui.components.LyraDivider
import app.lyra.music.ui.components.LyraModalSheet
import app.lyra.music.ui.components.LyraSearchField
import app.lyra.music.ui.theme.LyraIcons
import app.lyra.music.ui.theme.LyraShapes
import app.lyra.music.ui.theme.LyraTheme
import kotlin.math.abs
import kotlin.math.roundToInt

private val SPEED_OPTIONS = listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun LyraDeckOverflowSheet(
    song: Song,
    playbackSpeed: Float,
    activeTimerDisplay: String?,
    audioMetaText: String?,
    onDismiss: () -> Unit,
    onSelectSpeed: (Float) -> Unit,
    onOpenSleepTimer: () -> Unit,
    onOpenAudioPipeline: () -> Unit,
    onOpenSongOptions: () -> Unit,
    onGoToAlbum: () -> Unit,
    onGoToArtist: () -> Unit,
    onOpenEqualizer: () -> Unit,
    onOpenJam: () -> Unit,
    onChooseDownloadFolder: () -> Unit,
) {
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    val spacing = LyraTheme.spacing

    LyraModalSheet(
        onDismissRequest = onDismiss,
        title = song.title,
        subtitle = buildString {
            append(song.displayArtist)
            if (!audioMetaText.isNullOrBlank()) {
                append(" · ")
                append(audioMetaText)
            }
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = spacing.pageGutter)
                .padding(bottom = spacing.space6),
            verticalArrangement = Arrangement.spacedBy(spacing.space3),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(spacing.space2)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.lyra_player_speed),
                        style = typography.titleCompact.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.primaryText,
                    )
                    Text(
                        text = stringResource(R.string.lyra_player_speed_fmt, playbackSpeed),
                        style = typography.studioTimecode,
                        color = colors.interactiveAccent,
                    )
                }
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(spacing.space2),
                    verticalArrangement = Arrangement.spacedBy(spacing.space2),
                ) {
                    SPEED_OPTIONS.forEach { option ->
                        LyraChip(
                            label = stringResource(R.string.lyra_player_speed_fmt, option),
                            selected = abs(playbackSpeed - option) < 0.02f,
                            onClick = { onSelectSpeed(option) },
                        )
                    }
                }
            }

            LyraCard(
                shape = LyraShapes.Card,
                containerColor = colors.surfaceLow,
                borderColor = colors.hairline,
                showHairline = true,
            ) {
                SheetActionRow(
                    icon = LyraIcons.Timer,
                    title = stringResource(R.string.sleep_timer_title),
                    subtitle = activeTimerDisplay ?: stringResource(R.string.sleep_timer_idle),
                    onClick = {
                        onDismiss()
                        onOpenSleepTimer()
                    },
                )
                LyraDivider(insetStart = 52.dp)
                SheetActionRow(
                    icon = LyraIcons.Waveform,
                    title = stringResource(R.string.lyra_player_signal_path),
                    subtitle = stringResource(R.string.audio_pipeline_row_subtitle),
                    onClick = {
                        onDismiss()
                        onOpenAudioPipeline()
                    },
                )
                LyraDivider(insetStart = 52.dp)
                SheetActionRow(
                    icon = LyraIcons.Equalizer,
                    title = stringResource(R.string.lyra_player_action_equalizer),
                    onClick = {
                        onDismiss()
                        onOpenEqualizer()
                    },
                )
                LyraDivider(insetStart = 52.dp)
                SheetActionRow(
                    icon = LyraIcons.JamRoomOutline,
                    title = stringResource(R.string.lyra_player_action_jam),
                    onClick = {
                        onDismiss()
                        onOpenJam()
                    },
                )
                LyraDivider(insetStart = 52.dp)
                SheetActionRow(
                    icon = LyraIcons.Folder,
                    title = stringResource(R.string.download_change_phone_folder),
                    onClick = {
                        onDismiss()
                        onChooseDownloadFolder()
                    },
                )
                if (song.album.isNotBlank() || song.albumId >= 0L) {
                    LyraDivider(insetStart = 52.dp)
                    SheetActionRow(
                        icon = LyraIcons.Album,
                        title = stringResource(R.string.open_album),
                        subtitle = song.album.takeIf { it.isNotBlank() },
                        onClick = {
                            onDismiss()
                            onGoToAlbum()
                        },
                    )
                }
                LyraDivider(insetStart = 52.dp)
                SheetActionRow(
                    icon = LyraIcons.Person,
                    title = stringResource(R.string.open_artist),
                    subtitle = song.displayArtist,
                    onClick = {
                        onDismiss()
                        onGoToArtist()
                    },
                )
                LyraDivider(insetStart = 52.dp)
                SheetActionRow(
                    icon = LyraIcons.MoreHoriz,
                    title = stringResource(R.string.playlist_add_to),
                    onClick = {
                        onDismiss()
                        onOpenSongOptions()
                    },
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LyraSleepTimerSheet(
    activeTimerMinutes: Int?,
    activeTimerDisplay: String?,
    isEndOfTrackActive: Boolean,
    activePlayCount: Float,
    onSelectMinutes: (Int) -> Unit,
    onToggleEndOfTrack: (Boolean) -> Unit,
    onPlayCounted: (Int) -> Unit,
    onCancelTimer: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    val spacing = LyraTheme.spacing

    var customMinutes by rememberSaveable { mutableIntStateOf(activeTimerMinutes ?: 30) }
    var songCount by rememberSaveable {
        mutableIntStateOf(activePlayCount.roundToInt().coerceIn(2, SleepTimer.MAX_SONGS))
    }
    var showCustom by rememberSaveable { mutableStateOf(false) }

    val hasActiveTimer = activeTimerMinutes != null || isEndOfTrackActive || activePlayCount > 0f || !activeTimerDisplay.isNullOrBlank()

    LyraModalSheet(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.sleep_timer_title),
        subtitle = activeTimerDisplay ?: stringResource(R.string.sleep_timer_idle),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = spacing.pageGutter)
                .padding(bottom = spacing.space6),
            verticalArrangement = Arrangement.spacedBy(spacing.space3),
        ) {
            if (showCustom) {
                LyraCard(
                    shape = LyraShapes.Card,
                    containerColor = colors.surfaceLow,
                    borderColor = colors.hairline,
                    showHairline = true,
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(spacing.space4),
                        verticalArrangement = Arrangement.spacedBy(spacing.space3),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            text = formatTimerLength(customMinutes),
                            style = typography.headlinePage,
                            color = colors.primaryText,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(spacing.space2),
                        ) {
                            LyraButton(
                                text = "−",
                                onClick = { customMinutes = (customMinutes - SleepTimer.STEP_MINUTES).coerceAtLeast(SleepTimer.STEP_MINUTES) },
                                style = LyraButtonStyle.Outlined,
                                size = LyraButtonSize.Compact,
                                enabled = customMinutes > SleepTimer.STEP_MINUTES,
                            )
                            Slider(
                                value = SleepTimer.fractionOf(customMinutes),
                                onValueChange = { customMinutes = SleepTimer.minutesAt(it) },
                                modifier = Modifier.weight(1f),
                                colors = SliderDefaults.colors(
                                    thumbColor = colors.interactiveAccent,
                                    activeTrackColor = colors.interactiveAccent,
                                    inactiveTrackColor = colors.dockTrack,
                                ),
                            )
                            LyraButton(
                                text = "+",
                                onClick = { customMinutes = (customMinutes + SleepTimer.STEP_MINUTES).coerceAtMost(SleepTimer.MAX_MINUTES) },
                                style = LyraButtonStyle.Outlined,
                                size = LyraButtonSize.Compact,
                                enabled = customMinutes < SleepTimer.MAX_MINUTES,
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(spacing.space2),
                        ) {
                            LyraButton(
                                text = stringResource(R.string.common_back),
                                onClick = { showCustom = false },
                                style = LyraButtonStyle.Outlined,
                                modifier = Modifier.weight(1f),
                            )
                            LyraButton(
                                text = stringResource(R.string.sleep_timer_start),
                                onClick = {
                                    onSelectMinutes(customMinutes)
                                    onDismiss()
                                },
                                leadingIcon = LyraIcons.Timer,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            } else {
                LyraCard(
                    shape = LyraShapes.Card,
                    containerColor = colors.surfaceLow,
                    borderColor = colors.hairline,
                    showHairline = true,
                ) {
                    SleepTimer.PRESETS.forEachIndexed { idx, minutes ->
                        if (idx > 0) LyraDivider(insetStart = 52.dp)
                        SheetActionRow(
                            icon = LyraIcons.Timer,
                            title = stringResource(R.string.sleep_timer_n_minutes_format, minutes),
                            selected = activeTimerMinutes == minutes && !isEndOfTrackActive,
                            onClick = {
                                onSelectMinutes(minutes)
                                onDismiss()
                            },
                        )
                    }
                    LyraDivider(insetStart = 52.dp)
                    SheetActionRow(
                        icon = LyraIcons.MusicNote,
                        title = stringResource(R.string.timer_end_track),
                        selected = isEndOfTrackActive,
                        onClick = {
                            onToggleEndOfTrack(!isEndOfTrackActive)
                            onDismiss()
                        },
                    )
                    LyraDivider(insetStart = 52.dp)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 52.dp)
                            .clickable {
                                onPlayCounted(songCount)
                                onDismiss()
                            }
                            .padding(horizontal = spacing.space3, vertical = spacing.space2),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = LyraIcons.Queue,
                            contentDescription = null,
                            tint = colors.secondaryText,
                            modifier = Modifier.size(20.dp),
                        )
                        Spacer(Modifier.width(spacing.space3))
                        Text(
                            text = stringResource(R.string.sleep_timer_after_songs, songCount),
                            style = typography.bodyPrimary,
                            color = colors.primaryText,
                            modifier = Modifier.weight(1f),
                        )
                        LyraButton(
                            text = "−",
                            onClick = { songCount = (songCount - 1).coerceAtLeast(2) },
                            style = LyraButtonStyle.Outlined,
                            size = LyraButtonSize.Compact,
                            enabled = songCount > 2,
                        )
                        Spacer(Modifier.width(spacing.space1))
                        LyraButton(
                            text = "+",
                            onClick = { songCount = (songCount + 1).coerceAtMost(SleepTimer.MAX_SONGS) },
                            style = LyraButtonStyle.Outlined,
                            size = LyraButtonSize.Compact,
                            enabled = songCount < SleepTimer.MAX_SONGS,
                        )
                    }
                    LyraDivider(insetStart = 52.dp)
                    SheetActionRow(
                        icon = LyraIcons.Tune,
                        title = stringResource(R.string.sleep_timer_custom),
                        trailingText = formatTimerLength(customMinutes),
                        onClick = { showCustom = true },
                    )
                }

                if (hasActiveTimer) {
                    LyraButton(
                        text = stringResource(R.string.sleep_timer_cancel_timer),
                        onClick = {
                            onCancelTimer()
                            onDismiss()
                        },
                        style = LyraButtonStyle.Destructive,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}

@Composable
private fun formatTimerLength(minutes: Int): String {
    val h = minutes / 60
    val m = minutes % 60
    return when {
        h > 0 && m > 0 -> stringResource(R.string.sleep_timer_hours_minutes_short, h, m)
        h > 0 -> stringResource(R.string.sleep_timer_hours_short, h)
        else -> stringResource(R.string.sleep_timer_minutes_short, m)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LyraArtistPickerSheet(
    artists: List<Artist>,
    onSelectArtist: (Artist) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    val spacing = LyraTheme.spacing

    LyraModalSheet(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.open_artist),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = spacing.pageGutter)
                .padding(bottom = spacing.space6),
            verticalArrangement = Arrangement.spacedBy(spacing.space2),
        ) {
            artists.forEach { artist ->
                LyraCard(
                    shape = LyraShapes.Card,
                    containerColor = colors.surfaceLow,
                    borderColor = colors.hairline,
                    showHairline = true,
                    onClick = { onSelectArtist(artist) },
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(spacing.space3),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(spacing.space3),
                    ) {
                        LyraArtworkFrame(
                            imageModel = artist.effectiveImageUrl,
                            contentDescription = artist.name,
                            size = 44.dp,
                            isArtist = true,
                        )
                        Text(
                            text = artist.name,
                            style = typography.titleCompact.copy(fontWeight = FontWeight.Medium),
                            color = colors.primaryText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Icon(
                            imageVector = LyraIcons.ChevronRight,
                            contentDescription = null,
                            tint = colors.secondaryText,
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LyraSaveQueuePlaylistSheet(
    songs: List<Song>,
    defaultPlaylistName: String,
    onSave: (name: String, selectedSongs: List<Song>) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    val spacing = LyraTheme.spacing

    var playlistName by rememberSaveable(defaultPlaylistName) { mutableStateOf(defaultPlaylistName) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    val selectedState = remember(songs) {
        mutableStateMapOf<String, Boolean>().apply {
            songs.forEach { put(it.id, true) }
        }
    }
    val selectedSongs = remember(songs, selectedState.toMap()) {
        songs.filter { selectedState[it.id] == true }
    }
    val filteredSongs = remember(songs, searchQuery) {
        val q = searchQuery.trim()
        if (q.isEmpty()) songs else songs.filter {
            it.title.contains(q, ignoreCase = true) || it.displayArtist.contains(q, ignoreCase = true)
        }
    }

    LyraModalSheet(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.queue_save_as_playlist_sheet_title),
        subtitle = pluralStringResource(R.plurals.queue_save_as_playlist_n_songs_selected, selectedSongs.size, selectedSongs.size),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 560.dp)
                .padding(horizontal = spacing.pageGutter)
                .padding(bottom = spacing.space5),
            verticalArrangement = Arrangement.spacedBy(spacing.space3),
        ) {
            OutlinedTextField(
                value = playlistName,
                onValueChange = { playlistName = it },
                label = { Text(stringResource(R.string.queue_save_as_playlist_name_label)) },
                placeholder = { Text(stringResource(R.string.queue_save_as_playlist_name_placeholder)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                shape = LyraShapes.Control,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = colors.interactiveAccent,
                    unfocusedBorderColor = colors.hairline,
                    focusedTextColor = colors.primaryText,
                    unfocusedTextColor = colors.primaryText,
                    focusedLabelColor = colors.interactiveAccent,
                    unfocusedLabelColor = colors.secondaryText,
                ),
            )

            LyraSearchField(
                query = searchQuery,
                onQueryChange = { searchQuery = it },
                placeholder = stringResource(R.string.queue_save_as_playlist_search_placeholder),
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                val allSelected = selectedSongs.size == songs.size
                LyraButton(
                    text = stringResource(if (allSelected) R.string.queue_save_as_playlist_deselect_all else R.string.common_select_all),
                    onClick = {
                        val target = !allSelected
                        songs.forEach { selectedState[it.id] = target }
                    },
                    style = LyraButtonStyle.Ghost,
                    size = LyraButtonSize.Compact,
                )
            }

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false),
                verticalArrangement = Arrangement.spacedBy(spacing.space1),
            ) {
                if (filteredSongs.isEmpty()) {
                    item {
                        Text(
                            text = stringResource(R.string.queue_save_as_playlist_search_no_match, searchQuery),
                            style = typography.bodySecondary,
                            color = colors.secondaryText,
                            modifier = Modifier.padding(vertical = spacing.space4),
                        )
                    }
                } else {
                    items(
                        items = filteredSongs,
                        key = { it.id },
                        contentType = { "save_queue_song" },
                    ) { song ->
                        val checked = selectedState[song.id] == true
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(LyraShapes.Control)
                                .clickable { selectedState[song.id] = !checked }
                                .padding(horizontal = spacing.space2, vertical = spacing.space1),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(spacing.space2),
                        ) {
                            Checkbox(
                                checked = checked,
                                onCheckedChange = { selectedState[song.id] = it },
                                colors = CheckboxDefaults.colors(
                                    checkedColor = colors.interactiveAccent,
                                    checkmarkColor = colors.onInteractiveAccent,
                                    uncheckedColor = colors.secondaryText,
                                ),
                            )
                            LyraArtworkFrame(
                                imageModel = song.albumArtUriString,
                                contentDescription = null,
                                size = 40.dp,
                                shape = LyraShapes.ArtworkSmall,
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = song.title,
                                    style = typography.titleCompact,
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
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(spacing.space3),
            ) {
                LyraButton(
                    text = stringResource(R.string.common_cancel),
                    onClick = onDismiss,
                    style = LyraButtonStyle.Outlined,
                    modifier = Modifier.weight(1f),
                )
                LyraButton(
                    text = stringResource(R.string.common_save),
                    onClick = {
                        onSave(playlistName.trim().ifEmpty { defaultPlaylistName }, selectedSongs)
                        onDismiss()
                    },
                    enabled = selectedSongs.isNotEmpty(),
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
internal fun SheetActionRow(
    icon: ImageVector,
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    trailingText: String? = null,
    selected: Boolean = false,
    onClick: () -> Unit,
) {
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    val spacing = LyraTheme.spacing

    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = spacing.space3, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(spacing.space3),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (selected) colors.interactiveAccent else colors.secondaryText,
            modifier = Modifier.size(20.dp),
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                style = typography.bodyPrimary.copy(
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                ),
                color = if (selected) colors.interactiveAccent else colors.primaryText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = typography.bodySecondary,
                    color = colors.secondaryText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (!trailingText.isNullOrBlank()) {
            Text(
                text = trailingText,
                style = typography.bodySecondary,
                color = colors.secondaryText,
            )
        }
        if (selected) {
            Icon(
                imageVector = LyraIcons.Check,
                contentDescription = null,
                tint = colors.interactiveAccent,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}
