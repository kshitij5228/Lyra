package app.lyra.music.ui.screens.detail

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import app.lyra.music.R
import app.lyra.music.data.playlist.ConversionMatching
import app.lyra.music.data.playlist.ConversionRow
import app.lyra.music.data.playlist.MatchState
import app.lyra.music.data.Music
import app.lyra.music.data.playlist.PlaylistConversion
import app.lyra.music.data.playlist.PlaylistKind
import app.lyra.music.data.youtube.YouTubeFailure
import app.lyra.music.ui.components.SmartImage
import app.lyra.music.ui.components.SmartImageCompactListTargetSize
import app.lyra.music.ui.navigation.openMusic
import app.lyra.music.ui.state.LyraDiscoveryActions
import app.lyra.music.ui.state.LyraModelAccountAndSettingsFacade
import app.lyra.music.ui.state.LyraModelDiscoveryFacade
import app.lyra.music.ui.state.LyraModelLibraryFacade
import app.lyra.music.ui.state.PlayerViewModelPlaybackFacade
import app.lyra.music.ui.components.LyraButton
import app.lyra.music.ui.components.LyraButtonSize
import app.lyra.music.ui.components.LyraButtonStyle
import app.lyra.music.ui.components.LyraCard
import app.lyra.music.ui.components.LyraChip
import app.lyra.music.ui.components.LyraIconButton
import app.lyra.music.ui.components.LyraModalSheet
import app.lyra.music.ui.components.LyraPageScaffold
import app.lyra.music.ui.theme.LyraIcons
import app.lyra.music.ui.theme.LyraShapes
import app.lyra.music.ui.theme.LyraTheme
import app.lyra.music.utils.formatDuration
import app.lyra.music.utils.formatSongCount
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

@Composable
internal fun playlistKindName(kind: PlaylistKind): String = stringResource(
    when (kind) {
        PlaylistKind.Spotify -> R.string.search_source_spotify
        PlaylistKind.YouTubeMusic -> R.string.search_source_youtube
        PlaylistKind.MultiService -> R.string.badge_local
    },
)

@Composable
private fun PlaylistKindIcon(
    @Suppress("UNUSED_PARAMETER") kind: PlaylistKind,
    modifier: Modifier = Modifier,
    tint: Color = LyraTheme.colors.interactiveAccent,
) {
    Icon(LyraIcons.ShelfFilled, null, modifier, tint = tint)
}

/** "Convert to…": the destinations a playlist can go to, with the account each one needs. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ConvertTargetSheet(
    libraryFacade: LyraModelLibraryFacade,
    accountFacade: LyraModelAccountAndSettingsFacade,
    item: Music,
    onDismiss: () -> Unit,
    onPick: (PlaylistKind) -> Unit,
) {
    val google by accountFacade.youtubeAccount.collectAsStateWithLifecycle()
    val discovery by accountFacade.discovery.collectAsStateWithLifecycle()
    val targets = remember(item.id, google, discovery.spotifyEnabled) { libraryFacade.conversionTargets(item) }
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    val spacing = LyraTheme.spacing

    LyraModalSheet(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.convert_to),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = spacing.pageGutter)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(spacing.space2),
        ) {
            targets.forEach { (kind, available) ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(LyraShapes.Control)
                        .clickable(enabled = available) { onPick(kind) }
                        .padding(spacing.space3)
                        .alpha(if (available) 1f else 0.45f),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PlaylistKindIcon(kind, Modifier.size(26.dp))
                    Column(Modifier.weight(1f).padding(start = spacing.space4)) {
                        Text(
                            text = playlistKindName(kind),
                            style = typography.titleCompact,
                            color = colors.primaryText,
                        )
                        Text(
                            text = stringResource(
                                when {
                                    kind == PlaylistKind.MultiService -> R.string.convert_target_multi
                                    !available && kind == PlaylistKind.Spotify -> R.string.convert_needs_spotify
                                    !available -> R.string.convert_needs_google
                                    kind == PlaylistKind.Spotify -> R.string.convert_target_spotify
                                    else -> R.string.convert_target_youtube
                                },
                            ),
                            style = typography.bodySecondary,
                            color = colors.secondaryText,
                        )
                    }
                }
            }
            Spacer(Modifier.size(spacing.space4))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ConvertScreen(
    libraryFacade: LyraModelLibraryFacade,
    discoveryFacade: LyraModelDiscoveryFacade,
    playbackFacade: PlayerViewModelPlaybackFacade,
    navController: NavHostController,
    playlistId: String,
    targetKey: String,
) {
    val source = remember(playlistId) { playbackFacade.resolveEntity(playlistId) }
    val target = remember(targetKey) { PlaylistKind.fromKey(targetKey) }
    if (source == null || target == null) {
        LaunchedEffect(Unit) { navController.popBackStack() }
        return
    }
    LaunchedEffect(playlistId, target) { libraryFacade.startConversion(source, target) }
    val conversion by libraryFacade.conversion.collectAsStateWithLifecycle()
    val session = conversion?.takeIf { it.source.id == playlistId && it.target == target }
    fun leave() {
        libraryFacade.endConversion()
        navController.popBackStack()
    }
    BackHandler { leave() }

    LyraPageScaffold(
        title = stringResource(R.string.convert_title),
        onBack = ::leave,
    ) { inner ->
        if (session == null) {
            Box(Modifier.padding(inner).fillMaxSize(), contentAlignment = Alignment.Center) {
                ContainedLoadingIndicator()
            }
        } else {
            ConversionContent(
                libraryFacade = libraryFacade,
                discoveryFacade = discoveryFacade,
                playbackFacade = playbackFacade,
                navController = navController,
                subtitle = "${source.title} → ${playlistKindName(target)}",
                session = session,
                inner = inner,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ConversionContent(
    libraryFacade: LyraModelLibraryFacade,
    discoveryFacade: LyraModelDiscoveryFacade,
    playbackFacade: PlayerViewModelPlaybackFacade,
    navController: NavHostController,
    subtitle: String,
    session: PlaylistConversion,
    inner: PaddingValues,
) {
    val state by session.state.collectAsStateWithLifecycle()
    val createFailed = stringResource(R.string.convert_failed)
    val youTubeRefused = stringResource(R.string.youtube_refused)
    val createdMessage = stringResource(R.string.convert_done)
    var onlyReview by remember { mutableStateOf(false) }
    var picking by remember { mutableStateOf<Int?>(null) }

    LaunchedEffect(state.created) {
        val created = state.created ?: return@LaunchedEffect
        libraryFacade.showMessage(createdMessage.format(created.title))
        libraryFacade.endConversion()
        navController.popBackStack()
        navController.openMusic(playbackFacade, created)
    }
    LaunchedEffect(state.toReview) {
        if (state.toReview == 0) onlyReview = false
    }

    val rows = if (onlyReview) state.rows.filter { it.needsReview } else state.rows
    val hasSong by playbackFacade.hasActiveSong.collectAsStateWithLifecycle()
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    val spacing = LyraTheme.spacing

    Column(Modifier.padding(inner).fillMaxSize()) {
        Text(
            text = subtitle,
            style = typography.studioLabel,
            color = colors.secondaryText,
            modifier = Modifier.padding(horizontal = spacing.pageGutter, vertical = spacing.space1),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(spacing.pageGutter),
            verticalArrangement = Arrangement.spacedBy(spacing.space2),
        ) {
            item(key = "header") {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(bottom = spacing.space2),
                    verticalArrangement = Arrangement.spacedBy(spacing.space3),
                ) {
                    OutlinedTextField(
                        value = state.name,
                        onValueChange = session::rename,
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        enabled = !state.creating,
                        label = { Text(stringResource(R.string.playlist_name)) },
                    )
                    when {
                        state.reading -> {
                            Text(
                                stringResource(R.string.convert_reading),
                                style = typography.bodySecondary,
                                color = colors.secondaryText,
                            )
                            LinearProgressIndicator(
                                Modifier.fillMaxWidth(),
                                color = colors.interactiveAccent,
                                trackColor = colors.surfaceHighest,
                            )
                        }
                        state.loadError != null -> Text(
                            stringResource(R.string.convert_read_failed),
                            style = typography.bodySecondary,
                            color = colors.error,
                        )
                        !state.finished -> {
                            Text(
                                stringResource(R.string.convert_searching, state.searched, state.rows.size),
                                style = typography.bodySecondary,
                                color = colors.secondaryText,
                            )
                            LinearProgressIndicator(
                                progress = { if (state.rows.isEmpty()) 0f else state.searched.toFloat() / state.rows.size },
                                modifier = Modifier.fillMaxWidth(),
                                color = colors.interactiveAccent,
                                trackColor = colors.surfaceHighest,
                            )
                        }
                        else -> Text(
                            stringResource(R.string.convert_summary, state.tracks.size, state.rows.size),
                            style = typography.bodySecondary,
                            color = colors.secondaryText,
                        )
                    }
                    if (state.toReview > 0) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            LyraChip(
                                label = stringResource(R.string.convert_to_review, state.toReview),
                                selected = onlyReview,
                                onClick = { onlyReview = !onlyReview },
                            )
                        }
                    }
                }
            }
            items(
                items = rows,
                key = { it.position },
                contentType = { "conversion_row" },
            ) { row ->
                ConversionRowItem(
                    row = row,
                    enabled = !state.creating,
                    onOpen = { picking = row.position },
                    onRemove = { session.remove(row.position) },
                    onRestore = { session.restore(row.position) },
                )
            }
        }
        LyraCard(
            modifier = Modifier.fillMaxWidth(),
            shape = LyraShapes.Sheet,
            containerColor = colors.surfaceLow,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(spacing.space4)
                    .navigationBarsPadding()
                    .padding(bottom = if (hasSong) spacing.dockHeight else 0.dp),
                verticalArrangement = Arrangement.spacedBy(spacing.space2),
            ) {
                state.error?.let { message ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = message,
                            modifier = Modifier.weight(1f),
                            color = colors.error,
                            style = typography.bodySecondary,
                        )
                        LyraButton(
                            text = stringResource(R.string.action_ok),
                            onClick = session::dismissError,
                            size = LyraButtonSize.Compact,
                            style = LyraButtonStyle.Ghost,
                        )
                    }
                }
                if (state.creating) {
                    LinearProgressIndicator(
                        Modifier.fillMaxWidth(),
                        color = colors.interactiveAccent,
                        trackColor = colors.surfaceHighest,
                    )
                }
                LyraButton(
                    text = stringResource(R.string.convert_create, formatSongCount(state.tracks.size)),
                    onClick = {
                        session.create(
                            creator = { name, tracks -> libraryFacade.createConvertedPlaylist(session.target, name, tracks) },
                            failed = { failure ->
                                val status = (failure as? YouTubeFailure)?.status
                                if (status == "403" || status == "429") youTubeRefused
                                else failure.message?.takeIf(String::isNotBlank) ?: createFailed
                            },
                        )
                    },
                    enabled = state.finished && state.tracks.isNotEmpty() && !state.creating && state.name.isNotBlank(),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }

    picking?.let { position ->
        state.rows.firstOrNull { it.position == position }?.let { row ->
            MatchPickerSheet(discoveryFacade, libraryFacade, session, row) { picking = null }
        }
    }
}

@Composable
private fun ConversionRowItem(
    row: ConversionRow,
    enabled: Boolean,
    onOpen: () -> Unit,
    onRemove: () -> Unit,
    onRestore: () -> Unit,
) {
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    val spacing = LyraTheme.spacing

    val background = when {
        row.removed -> colors.surfaceLow
        row.needsReview && row.choice == null -> colors.errorContainer
        row.needsReview -> colors.tonalAccentContainer
        else -> colors.surface
    }
    val content = when {
        row.removed -> colors.secondaryText
        row.needsReview && row.choice == null -> colors.error
        row.needsReview -> colors.onTonalAccentContainer
        else -> colors.primaryText
    }
    val strike = if (row.removed) TextDecoration.LineThrough else null

    Surface(
        color = background,
        contentColor = content,
        shape = LyraShapes.Control,
        modifier = Modifier
            .fillMaxWidth()
            .alpha(if (row.removed) 0.6f else 1f),
        onClick = onOpen,
        enabled = enabled && row.state != MatchState.Searching,
    ) {
        Row(
            modifier = Modifier.padding(start = spacing.space3, top = spacing.space3, bottom = spacing.space3, end = spacing.space1),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(spacing.space2)) {
                if (row.state != MatchState.Same) {
                    Text(
                        text = "${row.original.title} · ${row.original.subtitle}",
                        style = typography.bodySecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textDecoration = strike,
                        color = content.copy(alpha = 0.72f),
                    )
                }
                val choice = row.choice
                when {
                    row.state == MatchState.Searching -> Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = colors.interactiveAccent)
                        Text(
                            text = stringResource(R.string.convert_row_searching),
                            modifier = Modifier.padding(start = spacing.space3),
                            style = typography.bodyPrimary,
                        )
                    }
                    choice != null -> Row(verticalAlignment = Alignment.CenterVertically) {
                        SmartImage(
                            model = choice.imageUrl,
                            contentDescription = null,
                            shape = LyraShapes.ArtworkSmall,
                            targetSize = SmartImageCompactListTargetSize,
                            modifier = Modifier.size(42.dp),
                        )
                        Column(Modifier.weight(1f).padding(start = spacing.space3)) {
                            Text(
                                text = choice.title,
                                style = typography.titleCompact,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                textDecoration = strike,
                            )
                            Text(
                                text = choice.subtitle,
                                style = typography.bodySecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (row.reviewed && !row.removed) {
                            Icon(
                                imageVector = LyraIcons.Check,
                                contentDescription = null,
                                modifier = Modifier.padding(start = spacing.space2).size(18.dp),
                            )
                        }
                    }
                    else -> Text(
                        text = stringResource(if (row.failed) R.string.convert_row_failed else R.string.convert_row_missing),
                        style = typography.bodyPrimary,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                if (row.needsReview) {
                    Text(
                        text = stringResource(if (row.choice == null) R.string.convert_row_choose else R.string.convert_row_check),
                        style = typography.studioLabel,
                    )
                }
            }
            if (row.state != MatchState.Searching) {
                if (row.removed) {
                    LyraIconButton(LyraIcons.Undo, stringResource(R.string.convert_restore), onRestore, enabled = enabled)
                } else {
                    LyraIconButton(LyraIcons.Close, stringResource(R.string.convert_remove), onRemove, enabled = enabled)
                }
            }
        }
    }
}

/** The matches found for a track, a search of the destination, and keeping or leaving out the track. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MatchPickerSheet(
    discoveryFacade: LyraModelDiscoveryFacade,
    libraryFacade: LyraModelLibraryFacade,
    session: PlaylistConversion,
    row: ConversionRow,
    onDismiss: () -> Unit,
) {
    val initial = remember(row.position) { ConversionMatching.searchText(row.original) }
    var query by remember(row.position) { mutableStateOf(initial) }
    var results by remember(row.position) { mutableStateOf<List<Music>?>(null) }
    var loading by remember { mutableStateOf(false) }
    val searchSource = when (session.target) {
        PlaylistKind.Spotify -> LyraDiscoveryActions.SOURCE_SPOTIFY
        PlaylistKind.YouTubeMusic -> LyraDiscoveryActions.SOURCE_YOUTUBE
        PlaylistKind.MultiService -> null
    }
    LaunchedEffect(query) {
        if (searchSource == null || query == initial || query.trim().length < 2) {
            results = null
            loading = false
            return@LaunchedEffect
        }
        delay(350)
        loading = true
        try {
            results = discoveryFacade.searchTracks(query, searchSource)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            results = emptyList()
        } finally {
            loading = false
        }
    }

    val shown = (results ?: row.candidates).distinctBy(Music::id)
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    val spacing = LyraTheme.spacing

    LyraModalSheet(
        onDismissRequest = onDismiss,
        title = row.original.title,
        subtitle = listOfNotNull(
            row.original.subtitle.takeIf(String::isNotBlank),
            row.original.album.takeIf(String::isNotBlank),
            row.original.durationMs.takeIf { it > 0 }?.let { formatDuration(it.toLong()) },
        ).joinToString(" · "),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = spacing.pageGutter)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(spacing.space3),
        ) {
            if (searchSource != null) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    leadingIcon = { Icon(LyraIcons.Search, null) },
                    shape = LyraShapes.Pill,
                    label = { Text(stringResource(R.string.convert_search_on, playlistKindName(session.target))) },
                )
            }
            if (loading) {
                LinearProgressIndicator(
                    Modifier.fillMaxWidth(),
                    color = colors.interactiveAccent,
                    trackColor = colors.surfaceHighest,
                )
            }
            LazyColumn(
                modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp),
                verticalArrangement = Arrangement.spacedBy(spacing.space1),
            ) {
                if (shown.isEmpty() && !loading && searchSource != null) {
                    item {
                        Text(
                            text = stringResource(R.string.convert_no_candidates),
                            modifier = Modifier.padding(spacing.space3),
                            style = typography.bodySecondary,
                            color = colors.secondaryText,
                        )
                    }
                }
                items(
                    items = shown,
                    key = { it.id },
                    contentType = { "conversion_candidate" },
                ) { candidate ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(LyraShapes.Control)
                            .clickable {
                                session.choose(row.position, candidate)
                                onDismiss()
                            }
                            .padding(vertical = spacing.space2),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(
                            selected = candidate.id == row.choice?.id,
                            onClick = {
                                session.choose(row.position, candidate)
                                onDismiss()
                            },
                        )
                        SmartImage(
                            model = candidate.imageUrl,
                            contentDescription = null,
                            shape = LyraShapes.ArtworkSmall,
                            targetSize = SmartImageCompactListTargetSize,
                            modifier = Modifier.size(44.dp),
                        )
                        Column(Modifier.weight(1f).padding(horizontal = spacing.space3)) {
                            Text(
                                text = candidate.title,
                                style = typography.bodyPrimary,
                                color = colors.primaryText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = listOfNotNull(
                                    candidate.subtitle.takeIf(String::isNotBlank),
                                    candidate.durationMs.takeIf { it > 0 }?.let { formatDuration(it.toLong()) },
                                ).joinToString(" · "),
                                style = typography.bodySecondary,
                                color = colors.secondaryText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        LyraIconButton(
                            icon = LyraIcons.Play,
                            contentDescription = stringResource(R.string.convert_listen),
                            onClick = { libraryFacade.playTracks(listOf(candidate), 0) },
                        )
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(spacing.space2, Alignment.End),
            ) {
                if (row.removed) {
                    LyraButton(
                        text = stringResource(R.string.convert_restore),
                        onClick = {
                            session.restore(row.position)
                            onDismiss()
                        },
                        size = LyraButtonSize.Compact,
                        style = LyraButtonStyle.Outlined,
                    )
                } else {
                    LyraButton(
                        text = stringResource(R.string.convert_remove),
                        onClick = {
                            session.remove(row.position)
                            onDismiss()
                        },
                        size = LyraButtonSize.Compact,
                        style = LyraButtonStyle.Outlined,
                    )
                }
                if (row.needsReview && row.choice != null) {
                    LyraButton(
                        text = stringResource(R.string.convert_keep_match),
                        onClick = {
                            session.confirm(row.position)
                            onDismiss()
                        },
                        size = LyraButtonSize.Compact,
                    )
                }
            }
            Spacer(Modifier.size(spacing.space3))
        }
    }
}
