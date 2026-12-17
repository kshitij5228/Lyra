package app.lyra.music.ui.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.lyra.music.BuildConfig
import app.lyra.music.R
import app.lyra.music.data.lyrics.LyricsSearchResult
import app.lyra.music.data.model.LyricsDiagnostics
import app.lyra.music.data.model.Song
import app.lyra.music.ui.components.LyraBadge
import app.lyra.music.ui.components.LyraBadgeTone
import app.lyra.music.ui.components.LyraButton
import app.lyra.music.ui.components.LyraButtonSize
import app.lyra.music.ui.components.LyraButtonStyle
import app.lyra.music.ui.components.LyraCard
import app.lyra.music.ui.components.LyraChip
import app.lyra.music.ui.components.LyraDivider
import app.lyra.music.ui.components.LyraModalSheet
import app.lyra.music.ui.components.LyraSwitchRow
import app.lyra.music.ui.theme.LyraIcons
import app.lyra.music.ui.theme.LyraShapes
import app.lyra.music.ui.theme.LyraTheme
import app.lyra.music.ui.viewmodel.LyricsSearchUiState
import kotlin.math.roundToInt

@Composable
internal fun LyraFetchLyricsDialog(
    uiState: LyricsSearchUiState,
    currentSong: Song?,
    onSearchOnline: () -> Unit,
    onPickResult: (LyricsSearchResult) -> Unit,
    onManualSearch: (title: String, artist: String?) -> Unit,
    onImportFile: () -> Unit,
    onDismiss: () -> Unit,
) {
    if (uiState is LyricsSearchUiState.Success) return

    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    val spacing = LyraTheme.spacing

    var manualTitle by rememberSaveable(currentSong?.id) { mutableStateOf(currentSong?.title.orEmpty()) }
    var manualArtist by rememberSaveable(currentSong?.id) { mutableStateOf(currentSong?.displayArtist.orEmpty()) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        LyraCard(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = spacing.space5),
            shape = LyraShapes.Dialog,
            containerColor = colors.surfaceLow,
            borderColor = colors.hairline,
            showHairline = true,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(spacing.space5),
                verticalArrangement = Arrangement.spacedBy(spacing.space3),
            ) {
                Text(
                    text = stringResource(R.string.lyra_lyrics_search_action),
                    style = typography.headlineSection,
                    color = colors.primaryText,
                )

                when (uiState) {
                    LyricsSearchUiState.Idle -> {
                        Text(
                            text = stringResource(R.string.lyrics_search_online_prompt),
                            style = typography.bodySecondary,
                            color = colors.secondaryText,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(spacing.space2),
                        ) {
                            LyraButton(
                                text = stringResource(R.string.lyra_lyrics_import_action),
                                onClick = {
                                    onDismiss()
                                    onImportFile()
                                },
                                style = LyraButtonStyle.Outlined,
                                modifier = Modifier.weight(1f),
                            )
                            LyraButton(
                                text = stringResource(R.string.common_search),
                                onClick = onSearchOnline,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }

                    LyricsSearchUiState.Loading -> {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = spacing.space4),
                            horizontalArrangement = Arrangement.spacedBy(spacing.space3),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.dp,
                                color = colors.interactiveAccent,
                            )
                            Text(
                                text = stringResource(R.string.lyrics_searching),
                                style = typography.bodyPrimary,
                                color = colors.primaryText,
                            )
                        }
                    }

                    is LyricsSearchUiState.PickResult -> {
                        Text(
                            text = stringResource(R.string.lyrics_found_n_matches_format, uiState.results.size),
                            style = typography.bodySecondary,
                            color = colors.secondaryText,
                        )
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 300.dp),
                            verticalArrangement = Arrangement.spacedBy(spacing.space2),
                        ) {
                            itemsIndexed(
                                items = uiState.results,
                                key = { idx, match -> "${idx}_${match.record.name}_${match.record.artistName}" },
                                contentType = { _, _ -> "lyrics_search_result" },
                            ) { _, match ->
                                LyraCard(
                                    shape = LyraShapes.Control,
                                    containerColor = colors.surface,
                                    borderColor = colors.hairline,
                                    showHairline = true,
                                    onClick = { onPickResult(match) },
                                ) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(spacing.space3),
                                        verticalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Text(
                                                text = match.record.name,
                                                style = typography.titleCompact.copy(fontWeight = FontWeight.SemiBold),
                                                color = colors.primaryText,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f),
                                            )
                                            if (!match.lyrics.synced.isNullOrEmpty()) {
                                                LyraBadge(
                                                    text = stringResource(R.string.lyrics_synced_badge),
                                                    tone = LyraBadgeTone.IrisTonal,
                                                )
                                            }
                                        }
                                        Text(
                                            text = match.record.artistName,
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

                    is LyricsSearchUiState.NotFound, is LyricsSearchUiState.Error -> {
                        val message = when (uiState) {
                            is LyricsSearchUiState.NotFound -> uiState.message
                            is LyricsSearchUiState.Error -> uiState.message
                        }
                        Text(
                            text = message.ifBlank { stringResource(R.string.lyrics_not_found) },
                            style = typography.bodySecondary,
                            color = colors.secondaryText,
                        )
                        OutlinedTextField(
                            value = manualTitle,
                            onValueChange = { manualTitle = it },
                            label = { Text(stringResource(R.string.lyrics_custom_search_field_title)) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                            shape = LyraShapes.Control,
                        )
                        OutlinedTextField(
                            value = manualArtist,
                            onValueChange = { manualArtist = it },
                            label = { Text(stringResource(R.string.lyrics_custom_search_field_artist)) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                            shape = LyraShapes.Control,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(spacing.space2),
                        ) {
                            LyraButton(
                                text = stringResource(R.string.lyra_lyrics_import_action),
                                onClick = {
                                    onDismiss()
                                    onImportFile()
                                },
                                style = LyraButtonStyle.Outlined,
                                modifier = Modifier.weight(1f),
                            )
                            LyraButton(
                                text = stringResource(R.string.common_search),
                                onClick = {
                                    onManualSearch(manualTitle.trim(), manualArtist.trim().ifEmpty { null })
                                },
                                enabled = manualTitle.isNotBlank(),
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }

                    is LyricsSearchUiState.Success -> Unit
                }

                if (uiState !is LyricsSearchUiState.Idle && uiState !is LyricsSearchUiState.NotFound && uiState !is LyricsSearchUiState.Error) {
                    LyraButton(
                        text = stringResource(R.string.common_close),
                        onClick = onDismiss,
                        style = LyraButtonStyle.Ghost,
                        modifier = Modifier.align(Alignment.End),
                    )
                } else if (uiState is LyricsSearchUiState.NotFound || uiState is LyricsSearchUiState.Error) {
                    LyraButton(
                        text = stringResource(R.string.common_close),
                        onClick = onDismiss,
                        style = LyraButtonStyle.Ghost,
                        modifier = Modifier.align(Alignment.End),
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LyraLyricsOptionsSheet(
    hasSyncedLyrics: Boolean,
    hasWordTimings: Boolean,
    showSyncedLyrics: Boolean,
    onToggleSynced: (Boolean) -> Unit,
    wordByWordEnabled: Boolean,
    onToggleWordByWord: (Boolean) -> Unit,
    syncOffsetMs: Int,
    onAdjustSyncOffset: (Int) -> Unit,
    alignment: String,
    onAlignmentChange: (String) -> Unit,
    hasTranslations: Boolean,
    showTranslations: Boolean,
    onToggleTranslations: (Boolean) -> Unit,
    hasRomanization: Boolean,
    showRomanization: Boolean,
    onToggleRomanization: (Boolean) -> Unit,
    keepScreenOn: Boolean,
    onToggleKeepScreenOn: (Boolean) -> Unit,
    onSearchOnline: () -> Unit,
    onImportFile: () -> Unit,
    onExportLyrics: () -> Unit,
    onShareLines: () -> Unit,
    onResetLyrics: () -> Unit,
    onRefreshLyrics: (() -> Unit)? = null,
    diagnostics: LyricsDiagnostics? = null,
    onDismiss: () -> Unit,
) {
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    val spacing = LyraTheme.spacing

    LyraModalSheet(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.lyrics_options),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = spacing.pageGutter)
                .padding(bottom = spacing.space6),
            verticalArrangement = Arrangement.spacedBy(spacing.space3),
        ) {
            if (hasSyncedLyrics) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(spacing.space2),
                ) {
                    LyraChip(
                        label = stringResource(R.string.lyrics_mode_synced),
                        selected = showSyncedLyrics,
                        onClick = { onToggleSynced(true) },
                    )
                    LyraChip(
                        label = stringResource(R.string.lyrics_mode_static),
                        selected = !showSyncedLyrics,
                        onClick = { onToggleSynced(false) },
                    )
                }

                if (showSyncedLyrics) {
                    LyraCard(
                        shape = LyraShapes.Card,
                        containerColor = colors.surfaceLow,
                        borderColor = colors.hairline,
                        showHairline = true,
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(spacing.space3),
                            verticalArrangement = Arrangement.spacedBy(spacing.space2),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = stringResource(R.string.lyrics_controls_adjust_sync),
                                    style = typography.titleCompact,
                                    color = colors.primaryText,
                                )
                                Text(
                                    text = if (syncOffsetMs == 0) {
                                        stringResource(R.string.lyrics_offset_zero)
                                    } else {
                                        stringResource(R.string.lyrics_offset_seconds_fmt, syncOffsetMs / 1000f)
                                    },
                                    style = typography.studioTimecode,
                                    color = colors.interactiveAccent,
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(spacing.space1),
                            ) {
                                LyraButton(
                                    text = stringResource(R.string.lyrics_offset_minus_half),
                                    onClick = { onAdjustSyncOffset(syncOffsetMs - 500) },
                                    style = LyraButtonStyle.Outlined,
                                    size = LyraButtonSize.Compact,
                                    modifier = Modifier.weight(1f),
                                )
                                LyraButton(
                                    text = stringResource(R.string.lyrics_offset_minus_point_one),
                                    onClick = { onAdjustSyncOffset(syncOffsetMs - 100) },
                                    style = LyraButtonStyle.Outlined,
                                    size = LyraButtonSize.Compact,
                                    modifier = Modifier.weight(1f),
                                )
                                LyraButton(
                                    text = "0s",
                                    onClick = { onAdjustSyncOffset(0) },
                                    style = LyraButtonStyle.Ghost,
                                    size = LyraButtonSize.Compact,
                                )
                                LyraButton(
                                    text = stringResource(R.string.lyrics_offset_plus_point_one),
                                    onClick = { onAdjustSyncOffset(syncOffsetMs + 100) },
                                    style = LyraButtonStyle.Outlined,
                                    size = LyraButtonSize.Compact,
                                    modifier = Modifier.weight(1f),
                                )
                                LyraButton(
                                    text = stringResource(R.string.lyrics_offset_plus_half),
                                    onClick = { onAdjustSyncOffset(syncOffsetMs + 500) },
                                    style = LyraButtonStyle.Outlined,
                                    size = LyraButtonSize.Compact,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
                }
            }

            // Alignment selector
            Column(verticalArrangement = Arrangement.spacedBy(spacing.space1)) {
                Text(
                    text = stringResource(R.string.lyrics_appearance_alignment),
                    style = typography.studioLabel,
                    color = colors.secondaryText,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(spacing.space2)) {
                    LyraChip(
                        label = stringResource(R.string.lyrics_appearance_align_left),
                        selected = alignment == "left",
                        onClick = { onAlignmentChange("left") },
                    )
                    LyraChip(
                        label = stringResource(R.string.lyrics_appearance_align_center),
                        selected = alignment == "center",
                        onClick = { onAlignmentChange("center") },
                    )
                    LyraChip(
                        label = stringResource(R.string.lyrics_appearance_align_right),
                        selected = alignment == "right",
                        onClick = { onAlignmentChange("right") },
                    )
                }
            }

            LyraCard(
                shape = LyraShapes.Card,
                containerColor = colors.surfaceLow,
                borderColor = colors.hairline,
                showHairline = true,
            ) {
                LyraSwitchRow(
                    title = stringResource(R.string.lyrics_controls_keep_screen_on),
                    checked = keepScreenOn,
                    onCheckedChange = onToggleKeepScreenOn,
                )
                if (hasSyncedLyrics && showSyncedLyrics) {
                    LyraDivider(insetStart = 16.dp)
                    LyraSwitchRow(
                        title = stringResource(R.string.lyra_settings_word_lyrics_title),
                        subtitle = if (hasWordTimings) {
                            stringResource(R.string.lyra_settings_word_lyrics_subtitle)
                        } else {
                            stringResource(R.string.lyra_lyrics_badge_line_synced_fallback)
                        },
                        checked = wordByWordEnabled,
                        onCheckedChange = onToggleWordByWord,
                    )
                }
                if (hasTranslations) {
                    LyraDivider(insetStart = 16.dp)
                    LyraSwitchRow(
                        title = stringResource(R.string.lyrics_controls_show_translations),
                        checked = showTranslations,
                        onCheckedChange = onToggleTranslations,
                    )
                }
                if (hasRomanization) {
                    LyraDivider(insetStart = 16.dp)
                    LyraSwitchRow(
                        title = stringResource(R.string.lyrics_controls_show_romanization),
                        checked = showRomanization,
                        onCheckedChange = onToggleRomanization,
                    )
                }
            }

            LyraCard(
                shape = LyraShapes.Card,
                containerColor = colors.surfaceLow,
                borderColor = colors.hairline,
                showHairline = true,
            ) {
                SheetActionRow(
                    icon = LyraIcons.Search,
                    title = stringResource(R.string.lyra_lyrics_search_action),
                    onClick = {
                        onDismiss()
                        onSearchOnline()
                    },
                )
                LyraDivider(insetStart = 52.dp)
                SheetActionRow(
                    icon = LyraIcons.AudioFile,
                    title = stringResource(R.string.lyra_lyrics_import_action),
                    onClick = {
                        onDismiss()
                        onImportFile()
                    },
                )
                LyraDivider(insetStart = 52.dp)
                SheetActionRow(
                    icon = LyraIcons.Download,
                    title = stringResource(R.string.lyrics_save_title),
                    onClick = {
                        onDismiss()
                        onExportLyrics()
                    },
                )
                LyraDivider(insetStart = 52.dp)
                SheetActionRow(
                    icon = LyraIcons.Share,
                    title = stringResource(R.string.lyrics_share_title),
                    onClick = {
                        onDismiss()
                        onShareLines()
                    },
                )
                if (onRefreshLyrics != null) {
                    LyraDivider(insetStart = 52.dp)
                    SheetActionRow(
                        icon = LyraIcons.Refresh,
                        title = stringResource(R.string.lyra_lyrics_refresh_action),
                        onClick = {
                            onDismiss()
                            onRefreshLyrics()
                        },
                    )
                }
                LyraDivider(insetStart = 52.dp)
                SheetActionRow(
                    icon = LyraIcons.Delete,
                    title = stringResource(R.string.lyrics_reset_dialog_title),
                    onClick = {
                        onDismiss()
                        onResetLyrics()
                    },
                )
            }

            if (BuildConfig.DEBUG && diagnostics != null) {
                LyraCard(
                    shape = LyraShapes.Card,
                    containerColor = colors.surfaceLow,
                    borderColor = colors.hairline,
                    showHairline = true,
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(spacing.space3),
                        verticalArrangement = Arrangement.spacedBy(spacing.space1),
                    ) {
                        Text(
                            text = stringResource(R.string.lyra_lyrics_diagnostics_title),
                            style = typography.studioLabel,
                            color = colors.interactiveAccent,
                        )
                        DiagnosticsLine(stringResource(R.string.lyra_lyrics_diag_provider), diagnostics.providerId)
                        val matchedLabel = listOfNotNull(
                            diagnostics.matchedTrackTitle.takeIf { it.isNotBlank() },
                            diagnostics.matchedArtist.takeIf { it.isNotBlank() },
                        ).joinToString(" — ")
                        if (matchedLabel.isNotBlank()) {
                            DiagnosticsLine(stringResource(R.string.lyra_lyrics_diag_matched), matchedLabel)
                        }
                        if (diagnostics.matchedDurationSec > 0) {
                            DiagnosticsLine(
                                stringResource(R.string.lyra_lyrics_diag_duration),
                                "${diagnostics.matchedDurationSec} s",
                            )
                        }
                        DiagnosticsLine(stringResource(R.string.lyra_lyrics_diag_format), diagnostics.format.name)
                        DiagnosticsLine(stringResource(R.string.lyra_lyrics_diag_source), diagnostics.timestampSource.name)
                        diagnostics.alignmentConfidence?.let { conf ->
                            DiagnosticsLine(
                                stringResource(R.string.lyra_lyrics_diag_confidence),
                                "${(conf * 100f).roundToInt()}%",
                            )
                        }
                        if (diagnostics.wordCoverageRatio > 0f || diagnostics.validatedWordTiming) {
                            DiagnosticsLine(
                                stringResource(R.string.lyra_lyrics_diag_coverage),
                                "${(diagnostics.wordCoverageRatio * 100f).roundToInt()}%",
                            )
                        }
                        diagnostics.fallbackReason?.takeIf { it.isNotBlank() }?.let { reason ->
                            DiagnosticsLine(stringResource(R.string.lyra_lyrics_diag_fallback), reason)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DiagnosticsLine(label: String, value: String) {
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = label,
            style = typography.bodySecondary,
            color = colors.secondaryText,
        )
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = value,
            style = typography.studioTimecode,
            color = colors.primaryText,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
