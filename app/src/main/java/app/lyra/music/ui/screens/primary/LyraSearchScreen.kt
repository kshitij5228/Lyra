package app.lyra.music.ui.screens.primary

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.speech.RecognizerIntent
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.size.Size
import app.lyra.music.R
import app.lyra.music.SearchSource
import app.lyra.music.data.Music
import app.lyra.music.data.MusicKind
import app.lyra.music.data.recommendations.isPodcastSearchContainer
import app.lyra.music.data.model.LibraryTabId
import app.lyra.music.data.model.SearchFilterType
import app.lyra.music.data.model.toSong
import app.lyra.music.data.source
import app.lyra.music.ui.state.LyraStudioFacades
import app.lyra.music.ui.state.buildLyraAccountStatus
import app.lyra.music.ui.components.LyraArtworkFrame
import app.lyra.music.ui.components.LyraBadge
import app.lyra.music.ui.components.LyraBadgeTone
import app.lyra.music.ui.components.LyraButton
import app.lyra.music.ui.components.LyraButtonStyle
import app.lyra.music.ui.components.LyraCard
import app.lyra.music.ui.components.LyraChip
import app.lyra.music.ui.components.LyraDivider
import app.lyra.music.ui.components.LyraEmptyState
import app.lyra.music.ui.components.LyraErrorState
import app.lyra.music.ui.components.LyraIconButton
import app.lyra.music.ui.components.LyraMediaRow
import app.lyra.music.ui.components.LyraRowSkeleton
import app.lyra.music.ui.components.LyraSearchField
import app.lyra.music.ui.components.LyraSectionHeader
import app.lyra.music.ui.components.LyraTrackRow
import app.lyra.music.ui.theme.LyraIcons
import app.lyra.music.ui.navigation.LyraTab
import app.lyra.music.ui.theme.LyraShapes
import app.lyra.music.ui.theme.LyraTheme
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * Primary LYRA **Search** studio designed for speed, provider transparency, and zero clutter:
 * - Outlined matte [LyraSearchField] with clear and Cancel affordances
 * - Always-visible Source Scope strip (`All`, `Spotify`, `YTM`, `Local`, `Add-ons`)
 * - Entity Filter strip (`All`, `Songs`, `Albums`, `Artists`, `Playlists`)
 * - Editorial Top Match Hero Card + flattened virtualized ranked results
 * - Debounced query updates & obsolete-job cancellation delegated to `LyraDiscoveryActions`
 * - Quick studio shortcuts & editable Recent Searches when idle.
 */
@Composable
fun LyraSearchScreen(
    facades: LyraStudioFacades,
    hostActions: LyraPrimaryHostActions,
    contentPadding: PaddingValues,
    onSearchActiveChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val discoveryFacade = facades.discovery
    val libraryFacade = facades.library
    val playbackFacade = facades.playback
    val accountFacade = facades.accountAndSettings

    val discoveryState by discoveryFacade.discovery.collectAsStateWithLifecycle()
    val searchHistory by discoveryFacade.searchHistory.collectAsStateWithLifecycle()
    val online by discoveryFacade.online.collectAsStateWithLifecycle()
    val guestMode by accountFacade.guestMode.collectAsStateWithLifecycle()
    val spotifyProfile by accountFacade.spotifyProfile.collectAsStateWithLifecycle()
    val youtubeAccount by accountFacade.youtubeAccount.collectAsStateWithLifecycle()
    val savedIds by discoveryFacade.favorites.collectAsStateWithLifecycle()

    val activeSongIdFlow = remember(playbackFacade) {
        playbackFacade.stableState.map { it.currentSong?.id }.distinctUntilChanged()
    }
    val activeSongId by activeSongIdFlow.collectAsStateWithLifecycle(initialValue = null)

    var searchQuery by rememberSaveable { mutableStateOf(discoveryState.query) }
    var filter by rememberSaveable { mutableStateOf(SearchFilterType.ALL) }
    var isInputFocused by remember { mutableStateOf(false) }

    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val context = LocalContext.current
    val resultsListState = rememberLazyListState()
    val voicePrompt = stringResource(R.string.search_voice_prompt)
    val voiceUnavailable = stringResource(R.string.search_voice_unavailable)
    val voiceLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val spoken = result.data
                ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                ?.firstOrNull()
                ?.trim()
            if (!spoken.isNullOrBlank()) {
                searchQuery = spoken
                discoveryFacade.search(spoken, debounce = false)
                keyboard?.hide()
                focusManager.clearFocus()
                onSearchActiveChange(false)
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose { onSearchActiveChange(false) }
    }

    val clearAndDismissInput: () -> Unit = {
        searchQuery = ""
        isInputFocused = false
        onSearchActiveChange(false)
        discoveryFacade.search("", debounce = false)
        keyboard?.hide()
        focusManager.clearFocus(force = true)
    }

    BackHandler(enabled = searchQuery.isNotEmpty() || isInputFocused) {
        if (searchQuery.isNotEmpty()) {
            searchQuery = ""
            discoveryFacade.search("", debounce = false)
        } else {
            isInputFocused = false
            onSearchActiveChange(false)
            keyboard?.hide()
            focusManager.clearFocus(force = true)
        }
    }

    val availableSources = remember(discoveryState.spotifyEnabled, discoveryState.addonsEnabled) {
        availableSearchSources(
            spotifyEnabled = discoveryState.spotifyEnabled,
            addonsEnabled = discoveryState.addonsEnabled,
        )
    }

    val visibleHistory = remember(searchHistory) {
        searchHistory.filterNot { it.isPodcastSearchContainer() }
    }

    val filteredResults = remember(discoveryState.results, filter) {
        filterSearchResults(discoveryState.results, filter)
    }
    val partition = remember(filteredResults, filter) {
        partitionSearchResults(filteredResults, filter)
    }

    LaunchedEffect(resultsListState, filteredResults.size, discoveryState.hasMore) {
        snapshotFlow {
            val info = resultsListState.layoutInfo
            val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: 0
            discoveryState.hasMore && info.totalItemsCount > 0 && lastVisible >= info.totalItemsCount - 5
        }.distinctUntilChanged().collect { shouldLoadMore ->
            if (shouldLoadMore) {
                discoveryFacade.loadMoreSearchResults()
            }
        }
    }

    val accountStatus = remember(
        discoveryState.spotifyEnabled,
        spotifyProfile,
        youtubeAccount,
        guestMode,
        online,
    ) {
        buildLyraAccountStatus(
            spotifyConnected = discoveryState.spotifyEnabled,
            spotifyProfile = spotifyProfile,
            youtubeAccount = youtubeAccount,
            guestMode = guestMode,
            isOnline = online,
        )
    }
    val statusLabel = resolveAccountStatusString(accountStatus)

    val colors = LyraTheme.colors
    val spacing = LyraTheme.spacing
    val typography = LyraTheme.typography
    val isQueryActive = searchQuery.trim().length >= 2

    val openOrPlayItem: (Music) -> Unit = { item ->
        discoveryFacade.rememberSearchResult(item)
        keyboard?.hide()
        focusManager.clearFocus()
        onSearchActiveChange(false)
        if (item.kind == MusicKind.Track) {
            playbackFacade.playTrack(item)
        } else {
            hostActions.openCollection(item)
        }
    }

    LyraStudioViewport(modifier = modifier) {
        Column(modifier = Modifier.fillMaxSize()) {
            LyraStudioTopBar(
                title = stringResource(R.string.lyra_nav_search),
                statusLabel = statusLabel,
                activeTimerFlow = playbackFacade.activeTimerDisplay,
                onHistoryClick = hostActions.openHistory,
                onSettingsClick = hostActions.openSettings,
                topInsetPadding = contentPadding.calculateTopPadding(),
            )

            // Sticky search input + Cancel affordance
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = spacing.pageGutter, vertical = spacing.space1),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(spacing.space2),
            ) {
                LyraSearchField(
                    query = searchQuery,
                    onQueryChange = { newText ->
                        searchQuery = newText
                        if (newText != discoveryState.query) {
                            discoveryFacade.search(newText, debounce = true)
                        }
                    },
                    onSearch = { submitted ->
                        discoveryFacade.search(submitted, debounce = false)
                        keyboard?.hide()
                        focusManager.clearFocus()
                        onSearchActiveChange(false)
                    },
                    placeholder = stringResource(R.string.lyra_search_type_hint),
                    clearDescription = stringResource(R.string.search_cd_clear_search_query),
                    searchIconDescription = stringResource(R.string.search_cd_search_icon),
                    voiceDescription = stringResource(R.string.search_voice_cd),
                    onVoiceClick = {
                        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                            putExtra(RecognizerIntent.EXTRA_LANGUAGE, java.util.Locale.getDefault())
                            putExtra(RecognizerIntent.EXTRA_PROMPT, voicePrompt)
                        }
                        try {
                            voiceLauncher.launch(intent)
                        } catch (_: ActivityNotFoundException) {
                            Toast.makeText(context, voiceUnavailable, Toast.LENGTH_SHORT).show()
                        }
                    },
                    modifier = Modifier
                        .weight(1f)
                        .onFocusChanged { state ->
                            isInputFocused = state.isFocused
                            onSearchActiveChange(state.isFocused)
                        },
                )
                if (searchQuery.isNotEmpty() || isInputFocused) {
                    LyraButton(
                        text = stringResource(R.string.lyra_search_cancel),
                        onClick = clearAndDismissInput,
                        style = LyraButtonStyle.Ghost,
                        size = app.lyra.music.ui.components.LyraButtonSize.Compact,
                    )
                }
            }

            // Always-visible entity filter strip (matches studio All / Songs / Albums / Artists / Playlists)
            LaunchedEffect(discoveryState.source) {
                if (discoveryState.source != SearchSource.All) {
                    discoveryFacade.setSearchSource(SearchSource.All)
                }
            }
            LazyRow(
                contentPadding = PaddingValues(horizontal = spacing.pageGutter),
                horizontalArrangement = Arrangement.spacedBy(spacing.space2),
                modifier = Modifier.padding(bottom = spacing.space2),
            ) {
                items(
                    items = SearchFilterType.entries,
                    key = { "filter_${it.name}" },
                    contentType = { "filter_chip" },
                ) { filterType ->
                    LyraChip(
                        label = stringResource(searchFilterLabelRes(filterType)),
                        selected = filter == filterType,
                        onClick = { filter = filterType },
                    )
                }
            }

            if (!online) {
                LyraNoticeStrip(
                    message = stringResource(R.string.lyra_search_offline_notice),
                    modifier = Modifier.padding(
                        horizontal = spacing.pageGutter,
                        vertical = spacing.space1,
                    ),
                )
            }

            if (isQueryActive) {
                LyraDivider()

                when {
                    discoveryState.error != null && filteredResults.isEmpty() -> {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .padding(horizontal = spacing.pageGutter, vertical = spacing.space5),
                        ) {
                            LyraErrorState(
                                title = stringResource(R.string.lyra_search_error_title),
                                message = discoveryState.error.orEmpty(),
                                onRetry = { discoveryFacade.search(searchQuery, debounce = false) },
                                retryLabel = stringResource(R.string.lyra_retry),
                            )
                        }
                    }
                    filteredResults.isEmpty() && discoveryState.loading -> {
                        LazyColumn(
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                            contentPadding = PaddingValues(
                                top = spacing.space2,
                                bottom = contentPadding.calculateBottomPadding() + spacing.space5,
                            ),
                            verticalArrangement = Arrangement.spacedBy(spacing.space1),
                        ) {
                            items(6, key = { "search_skel_$it" }, contentType = { "skeleton" }) {
                                LyraRowSkeleton()
                            }
                        }
                    }
                    filteredResults.isEmpty() -> {
                        Box(
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                            contentAlignment = Alignment.TopCenter,
                        ) {
                            LyraEmptyState(
                                title = stringResource(R.string.search_no_results_for_query, searchQuery.trim()),
                                message = stringResource(R.string.search_try_different_or_filters),
                                icon = LyraIcons.Search,
                            )
                        }
                    }
                    else -> {
                        LazyColumn(
                            state = resultsListState,
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                            contentPadding = PaddingValues(
                                top = spacing.space2,
                                bottom = contentPadding.calculateBottomPadding() + spacing.space5,
                            ),
                            verticalArrangement = Arrangement.spacedBy(spacing.space1),
                        ) {
                            partition.topMatch?.let { heroItem ->
                                item(key = "top_match_${heroItem.kind}_${heroItem.id}", contentType = "top_match") {
                                    SearchTopMatchCard(
                                        item = heroItem,
                                        isPlaying = activeSongId == heroItem.id,
                                        onPrimaryClick = { openOrPlayItem(heroItem) },
                                        onPlayAction = {
                                            discoveryFacade.rememberSearchResult(heroItem)
                                            if (heroItem.kind == MusicKind.Track) {
                                                playbackFacade.playTrack(heroItem)
                                            } else {
                                                playbackFacade.shuffleItem(heroItem)
                                            }
                                        },
                                        onMoreClick = {
                                            if (heroItem.kind == MusicKind.Track) {
                                                hostActions.showTrackOptions(
                                                    heroItem.toSong(heroItem.id in savedIds),
                                                    emptyList(),
                                                    searchQuery,
                                                    null,
                                                )
                                            } else {
                                                hostActions.showMusicOptions(heroItem, null)
                                            }
                                        },
                                        modifier = Modifier.padding(horizontal = spacing.pageGutter),
                                    )
                                }
                            }

                            if (partition.listItems.isNotEmpty()) {
                                item(key = "search_results_heading", contentType = "section_header") {
                                    LyraSectionHeader(
                                        title = stringResource(R.string.lyra_search_results_heading),
                                        itemCountLabel = stringResource(R.string.lyra_count_items, filteredResults.size),
                                    )
                                }
                            }

                            items(
                                items = partition.listItems,
                                key = { item -> "${item.kind}-${item.id}" },
                                contentType = { it.kind },
                            ) { item ->
                                when (item.kind) {
                                    MusicKind.Track -> {
                                        val isSaved = item.id in savedIds
                                        val trackSong = remember(item, isSaved) { item.toSong(isSaved) }
                                        LyraTrackRow(
                                            title = item.title,
                                            subtitle = item.subtitle.ifBlank { item.album },
                                            artworkModel = item.imageUrl,
                                            trailingTimeLabel = lyraFormatDurationCompact(item.durationMs),
                                            badgeText = null,
                                            isPlaying = activeSongId == item.id,
                                            swipeSong = trackSong,
                                            onClick = {
                                                discoveryFacade.rememberSearchResult(item)
                                                playbackFacade.playTrack(item)
                                            },
                                            onLongClick = {
                                                hostActions.showTrackOptions(trackSong, emptyList(), searchQuery, null)
                                            },
                                            onMoreClick = {
                                                hostActions.showTrackOptions(trackSong, emptyList(), searchQuery, null)
                                            },
                                        )
                                    }
                                    else -> {
                                        LyraMediaRow(
                                            title = item.title,
                                            subtitle = item.subtitle.ifBlank { item.kind.label },
                                            artworkModel = item.imageUrl,
                                            isArtist = item.kind == MusicKind.Artist,
                                            badgeText = null,
                                            trailingActionIcon = LyraIcons.Play,
                                            trailingActionDescription = stringResource(R.string.common_play),
                                            onTrailingActionClick = {
                                                discoveryFacade.rememberSearchResult(item)
                                                playbackFacade.shuffleItem(item)
                                            },
                                            onClick = { openOrPlayItem(item) },
                                            onLongClick = { hostActions.showMusicOptions(item, null) },
                                            onMoreClick = { hostActions.showMusicOptions(item, null) },
                                        )
                                    }
                                }
                            }

                            if (discoveryState.hasMore) {
                                item(key = "search_load_more", contentType = "load_more") {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = spacing.pageGutter, vertical = spacing.space3),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        LyraButton(
                                            text = stringResource(
                                                if (discoveryState.loading) R.string.lyra_search_loading_more
                                                else R.string.lyra_search_load_more,
                                            ),
                                            onClick = discoveryFacade::loadMoreSearchResults,
                                            enabled = !discoveryState.loading,
                                            loading = discoveryState.loading,
                                            style = LyraButtonStyle.Outlined,
                                            size = app.lyra.music.ui.components.LyraButtonSize.Compact,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                LyraDivider()
                // Editorial idle state: Recent Searches
                LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(
                        top = spacing.space2,
                        bottom = contentPadding.calculateBottomPadding() + spacing.space5,
                    ),
                    verticalArrangement = Arrangement.spacedBy(spacing.space2),
                ) {
                    if (visibleHistory.isNotEmpty()) {
                        item(key = "search_history_hdr", contentType = "section_header") {
                            LyraSectionHeader(
                                title = stringResource(R.string.search_recent_searches),
                                itemCountLabel = stringResource(R.string.lyra_count_items, visibleHistory.size),
                                seeAllLabel = stringResource(R.string.search_action_clear_all),
                                onSeeAllClick = discoveryFacade::clearSearchHistory,
                            )
                        }
                        items(
                            items = visibleHistory,
                            key = { item -> "search_hist_${item.kind}_${item.id}" },
                            contentType = { "history_row" },
                        ) { item ->
                            LyraMediaRow(
                                title = item.title,
                                subtitle = item.subtitle.ifBlank { item.kind.label },
                                artworkModel = item.imageUrl,
                                isArtist = item.kind == MusicKind.Artist,
                                badgeText = null,
                                trailingActionIcon = LyraIcons.Close,
                                trailingActionDescription = stringResource(R.string.search_cd_delete_search_history_item),
                                onTrailingActionClick = { discoveryFacade.forgetSearchResult(item) },
                                onClick = { openOrPlayItem(item) },
                                onLongClick = { hostActions.showMusicOptions(item, null) },
                            )
                        }
                    } else {
                        item(key = "search_idle_empty", contentType = "empty_state") {
                            LyraEmptyState(
                                title = stringResource(R.string.lyra_search_empty_idle_title),
                                message = stringResource(R.string.lyra_search_empty_idle_body),
                                icon = LyraIcons.Search,
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SearchTopMatchCard(
    item: Music,
    isPlaying: Boolean,
    onPrimaryClick: () -> Unit,
    onPlayAction: () -> Unit,
    onMoreClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    val spacing = LyraTheme.spacing

    LyraCard(
        modifier = modifier
            .fillMaxWidth()
            .combinedClickable(
                role = Role.Button,
                onClick = onPrimaryClick,
                onLongClick = onMoreClick,
            ),
        containerColor = if (isPlaying) colors.tonalAccentContainer else colors.surfaceLow,
        borderColor = colors.hairline,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(spacing.space3),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing.space3),
        ) {
            LyraArtworkFrame(
                imageModel = item.imageUrl,
                contentDescription = item.title,
                size = 68.dp,
                isArtist = item.kind == MusicKind.Artist,
                shape = if (item.kind == MusicKind.Artist) LyraShapes.ArtistCircle else LyraShapes.ArtworkCard,
                targetSize = Size(256, 256),
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                LyraBadge(
                    text = stringResource(R.string.lyra_search_top_match),
                    tone = LyraBadgeTone.IrisTonal,
                )
                Text(
                    text = item.title,
                    style = typography.headlineSection,
                    color = if (isPlaying) colors.interactiveAccent else colors.primaryText,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                val subtitleLine = listOfNotNull(
                    item.subtitle.ifBlank { item.kind.label },
                    lyraFormatDurationCompact(item.durationMs),
                ).joinToString(" · ")
                Text(
                    text = subtitleLine,
                    style = typography.bodySecondary,
                    color = colors.secondaryText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Column(
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                LyraIconButton(
                    icon = if (isPlaying) LyraIcons.Waveform else LyraIcons.Play,
                    contentDescription = stringResource(R.string.common_play),
                    onClick = onPlayAction,
                    containerColor = colors.interactiveAccent,
                    contentColor = colors.onInteractiveAccent,
                )
                LyraIconButton(
                    icon = LyraIcons.MoreVert,
                    contentDescription = stringResource(R.string.common_more_options_for, item.title),
                    onClick = onMoreClick,
                    contentColor = colors.secondaryText,
                )
            }
        }
    }
}
