package app.lyra.music.ui.screens.primary

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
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
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import app.lyra.music.data.model.toSong
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.size.Size
import app.lyra.music.R
import app.lyra.music.data.Music
import app.lyra.music.data.MusicKind
import app.lyra.music.data.recommendations.YouTubeExploreCategory
import app.lyra.music.data.recommendations.YouTubeExploreState
import app.lyra.music.data.source
import app.lyra.music.data.youtube.YTM_PODCAST_PREFIX
import app.lyra.music.data.youtube.YouTubePodcastShelf
import app.lyra.music.ui.state.LyraStudioFacades
import app.lyra.music.ui.state.buildLyraAccountStatus
import app.lyra.music.ui.utils.rememberReducedMotion
import app.lyra.music.ui.components.LyraArtworkFrame
import app.lyra.music.ui.components.LyraBadge
import app.lyra.music.ui.components.LyraBadgeTone
import app.lyra.music.ui.components.LyraButton
import app.lyra.music.ui.components.LyraButtonStyle
import app.lyra.music.ui.components.LyraCard
import app.lyra.music.ui.components.LyraCardSkeleton
import app.lyra.music.ui.components.LyraCoverBox
import app.lyra.music.ui.components.LyraDivider
import app.lyra.music.ui.components.LyraEmptyState
import app.lyra.music.ui.components.LyraErrorState
import app.lyra.music.ui.components.LyraIconButton
import app.lyra.music.ui.components.LyraRowSkeleton
import app.lyra.music.ui.components.LyraSearchField
import app.lyra.music.ui.components.LyraSectionHeader
import app.lyra.music.ui.components.LyraTrackRow
import app.lyra.music.ui.theme.LyraIcons
import app.lyra.music.ui.navigation.DiscoverMode
import app.lyra.music.ui.theme.LyraMotion
import app.lyra.music.ui.theme.LyraShapes
import app.lyra.music.ui.theme.LyraTheme
import app.lyra.music.ui.theme.LyraWindowClass
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive

/**
 * Primary LYRA **Discover** studio uniting Music Catalog exploration (charts, curated directions,
 * moods & genres, new releases) and Podcasts & Shows behind an architectural top switcher.
 */
@Composable
fun LyraDiscoverScreen(
    facades: LyraStudioFacades,
    hostActions: LyraPrimaryHostActions,
    contentPadding: PaddingValues,
    initialMode: DiscoverMode = DiscoverMode.CATALOG,
    modifier: Modifier = Modifier,
) {
    val discoveryFacade = facades.discovery
    val libraryFacade = facades.library
    val playbackFacade = facades.playback
    val accountFacade = facades.accountAndSettings

    var mode by rememberSaveable(initialMode) { mutableStateOf(initialMode) }

    val discoveryState by discoveryFacade.discovery.collectAsStateWithLifecycle()
    val online by discoveryFacade.online.collectAsStateWithLifecycle()
    val guestMode by accountFacade.guestMode.collectAsStateWithLifecycle()
    val spotifyProfile by accountFacade.spotifyProfile.collectAsStateWithLifecycle()
    val youtubeAccount by accountFacade.youtubeAccount.collectAsStateWithLifecycle()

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

    val spacing = LyraTheme.spacing
    val catalogListState = rememberSaveable(saver = androidx.compose.foundation.lazy.LazyListState.Saver) {
        androidx.compose.foundation.lazy.LazyListState()
    }
    val podcastsListState = rememberSaveable(saver = androidx.compose.foundation.lazy.LazyListState.Saver) {
        androidx.compose.foundation.lazy.LazyListState()
    }

    LyraStudioViewport(modifier = modifier) {
        Column(modifier = Modifier.fillMaxSize()) {
            LyraStudioTopBar(
                title = stringResource(R.string.lyra_nav_discover),
                statusLabel = statusLabel,
                activeTimerFlow = playbackFacade.activeTimerDisplay,
                onHistoryClick = hostActions.openHistory,
                onSettingsClick = hostActions.openSettings,
                topInsetPadding = contentPadding.calculateTopPadding(),
            )

            DiscoverModeSwitcher(
                mode = mode,
                onModeSelected = { mode = it },
                modifier = Modifier.padding(
                    start = spacing.pageGutter,
                    end = spacing.pageGutter,
                    bottom = spacing.space2,
                ),
            )

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .clipToBounds(),
            ) {
                when (mode) {
                    DiscoverMode.CATALOG -> DiscoverCatalogPane(
                        facades = facades,
                        hostActions = hostActions,
                        online = online,
                        contentPadding = contentPadding,
                        catalogListState = catalogListState,
                    )
                    DiscoverMode.PODCASTS -> DiscoverPodcastsPane(
                        facades = facades,
                        hostActions = hostActions,
                        contentPadding = contentPadding,
                        listState = podcastsListState,
                    )
                }
            }
        }
    }
}

@Composable
private fun DiscoverModeSwitcher(
    mode: DiscoverMode,
    onModeSelected: (DiscoverMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LyraTheme.colors
    val spacing = LyraTheme.spacing

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(LyraShapes.Control)
            .background(colors.surfaceLow)
            .border(spacing.hairline, colors.hairline, LyraShapes.Control)
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        DiscoverModeSegment(
            label = stringResource(R.string.lyra_discover_music),
            selected = mode == DiscoverMode.CATALOG,
            onClick = { onModeSelected(DiscoverMode.CATALOG) },
            modifier = Modifier.weight(1f),
        )
        DiscoverModeSegment(
            label = stringResource(R.string.lyra_discover_podcasts),
            selected = mode == DiscoverMode.PODCASTS,
            onClick = { onModeSelected(DiscoverMode.PODCASTS) },
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun DiscoverModeSegment(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    val selectedBg = if (colors.isDark) colors.irisAccent else colors.interactiveAccent
    val bg = if (selected) selectedBg else androidx.compose.ui.graphics.Color.Transparent
    val fg = if (selected) colors.onInteractiveAccent else colors.secondaryText
    val borderColor = if (selected) selectedBg else androidx.compose.ui.graphics.Color.Transparent

    Box(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .heightIn(min = 38.dp)
            .clip(LyraShapes.Control)
            .background(bg)
            .border(LyraTheme.spacing.hairline, borderColor, LyraShapes.Control)
            .clickable(role = Role.Tab, onClick = onClick)
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = typography.titleCompact,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = fg,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DiscoverCatalogPane(
    facades: LyraStudioFacades,
    hostActions: LyraPrimaryHostActions,
    online: Boolean,
    contentPadding: PaddingValues,
    catalogListState: androidx.compose.foundation.lazy.LazyListState,
) {
    val discoveryFacade = facades.discovery
    val libraryFacade = facades.library
    val playbackFacade = facades.playback
    val accountFacade = facades.accountAndSettings

    val exploreState by discoveryFacade.youTubeExplore.collectAsStateWithLifecycle()
    val youTubeHome by discoveryFacade.youTubeHome.collectAsStateWithLifecycle()
    val settings by accountFacade.settings.collectAsStateWithLifecycle()
    val reducedMotion = rememberReducedMotion()

    val activeSongIdFlow = remember(playbackFacade) {
        playbackFacade.stableState.map { it.currentSong?.id }.distinctUntilChanged()
    }
    val activeSongId by activeSongIdFlow.collectAsStateWithLifecycle(initialValue = null)

    BackHandler(enabled = exploreState.selected != null) {
        discoveryFacade.closeExploreCategory()
    }
    LaunchedEffect(discoveryFacade, online) {
        discoveryFacade.refreshExplore(force = false)
    }

    PullToRefreshBox(
        isRefreshing = if (exploreState.selected == null) {
            exploreState.loading && exploreState.sections.isNotEmpty()
        } else {
            exploreState.loadingCategory && exploreState.shelves.isNotEmpty()
        },
        onRefresh = {
            LyraDiscoverRounds.advanceRound()
            val selected = exploreState.selected
            if (selected == null) {
                discoveryFacade.refreshExplore(force = true)
            } else {
                discoveryFacade.openExploreCategory(selected)
            }
        },
        modifier = Modifier
            .fillMaxSize()
            .clipToBounds(),
    ) {
        AnimatedContent(
            targetState = exploreState.selected?.key,
            transitionSpec = {
                if (reducedMotion) {
                    fadeIn(androidx.compose.animation.core.snap()) togetherWith
                        fadeOut(androidx.compose.animation.core.snap())
                } else {
                    val forward = initialState == null && targetState != null
                    (fadeIn(LyraMotion.standardSpec()) + slideInHorizontally(LyraMotion.standardSpec()) { w ->
                        if (forward) w / 10 else -w / 10
                    }) togetherWith (fadeOut(LyraMotion.exitStandardSpec()) + slideOutHorizontally(LyraMotion.exitStandardSpec()) { w ->
                        if (forward) -w / 10 else w / 10
                    })
                }
            },
            label = "discoverCatalogDrilldown",
        ) { categoryKey ->
            val category = resolveExploreCategoryByKey(
                selected = exploreState.selected,
                sections = exploreState.sections,
                categoryKey = categoryKey,
            )
            if (category == null) {
                DiscoverCatalogRoot(
                    exploreState = exploreState,
                    personalizedShelves = youTubeHome.personalizedShelves,
                    online = online,
                    activeSongId = activeSongId,
                    showSourceBadges = false,
                    contentPadding = contentPadding,
                    listState = catalogListState,
                    onRetry = { discoveryFacade.refreshExplore(force = true) },
                    onCategoryClick = discoveryFacade::openExploreCategory,
                    onCategoryVisible = discoveryFacade::loadExploreCategoryArtwork,
                    onTrackClick = { track -> libraryFacade.loadRadio(track, hostActions::openCollection) },
                    onCollectionClick = hostActions::openCollection,
                    onLongClick = { item -> hostActions.showMusicOptions(item, null) },
                )
            } else {
                val activeSelected = exploreState.selected?.key == category.key
                DiscoverCategoryDetailPane(
                    category = category,
                    shelves = if (activeSelected) exploreState.shelves else emptyList(),
                    loading = if (activeSelected) exploreState.loadingCategory else true,
                    error = if (activeSelected) exploreState.categoryError else null,
                    activeSongId = activeSongId,
                    showSourceBadges = false,
                    contentPadding = contentPadding,
                    onBack = discoveryFacade::closeExploreCategory,
                    onRetry = { discoveryFacade.openExploreCategory(category) },
                    onTrackClick = { track -> libraryFacade.loadRadio(track, hostActions::openCollection) },
                    onCollectionClick = hostActions::openCollection,
                    onLongClick = { item -> hostActions.showMusicOptions(item, null) },
                )
            }
        }
    }
}

@Composable
private fun DiscoverCatalogRoot(
    exploreState: YouTubeExploreState,
    personalizedShelves: List<app.lyra.music.data.recommendations.YouTubeHomeShelf>,
    online: Boolean,
    activeSongId: String?,
    showSourceBadges: Boolean,
    contentPadding: PaddingValues,
    listState: androidx.compose.foundation.lazy.LazyListState,
    onRetry: () -> Unit,
    onCategoryClick: (YouTubeExploreCategory) -> Unit,
    onCategoryVisible: (YouTubeExploreCategory) -> Unit,
    onTrackClick: (Music) -> Unit,
    onCollectionClick: (Music) -> Unit,
    onLongClick: (Music) -> Unit,
) {
    val spacing = LyraTheme.spacing
    val windowClass = LyraTheme.windowClass
    val columns = when (windowClass) {
        LyraWindowClass.COMPACT -> 2
        LyraWindowClass.MEDIUM -> 3
        LyraWindowClass.EXPANDED -> 4
    }

    val catalogLayout = remember(exploreState.sections, personalizedShelves) {
        partitionDiscoverCatalog(exploreState.sections, personalizedShelves)
    }
    val featuredCategoryIds = remember(catalogLayout.featuredCategories) {
        catalogLayout.featuredCategories.map(YouTubeExploreCategory::key)
    }
    val discoverContentIds = remember(personalizedShelves) {
        personalizedShelves.filter { it.items.isNotEmpty() }.flatMap { shelf ->
            listOf(shelf.title) + shelf.items.map(Music::id)
        }
    }
    val hasRotatingDiscoverContent = personalizedShelves.count { it.items.isNotEmpty() } > 1 ||
        personalizedShelves.any { it.items.size > 1 }
    val discoverRotationPeriod = maxOf(
        1,
        featuredCategoryIds.size,
        personalizedShelves.size,
        personalizedShelves.maxOfOrNull { it.items.size } ?: 1,
    )
    val discoverRound = LyraDiscoverRounds.round
    var featuredRotationIndex by rememberSaveable { mutableIntStateOf(LyraDiscoverRounds.initialSessionOffset) }
    LaunchedEffect(featuredCategoryIds, discoverContentIds, discoverRound) {
        featuredRotationIndex = LyraDiscoverRounds.initialSessionOffset + discoverRound
        while (featuredCategoryIds.size > 1 || hasRotatingDiscoverContent) {
            delay(25_000L)
            featuredRotationIndex = (featuredRotationIndex + 1) % discoverRotationPeriod
        }
    }
    val featuredCategory = catalogLayout.featuredCategories.getOrNull(
        if (catalogLayout.featuredCategories.isEmpty()) 0
        else Math.floorMod(featuredRotationIndex, catalogLayout.featuredCategories.size),
    ) ?: catalogLayout.featuredCategory
    val featuredSceneryResId = remember(featuredCategory?.key, featuredRotationIndex) {
        lyraSceneryResId(featuredCategory?.title.orEmpty(), featuredRotationIndex)
    }
    val rotatingEditorialShelves = remember(personalizedShelves, featuredCategory?.title, featuredRotationIndex) {
        selectDiscoverEditorialShelves(
            shelves = personalizedShelves,
            moodTitle = featuredCategory?.title.orEmpty(),
            rotationIndex = featuredRotationIndex,
        )
    }
    val featuredPosterUrl = remember(featuredCategory, rotatingEditorialShelves, featuredRotationIndex) {
        featuredCategory?.imageUrl?.takeIf(String::isNotBlank)
            ?: rotatingEditorialShelves.flatMap { it.items }.mapNotNull(Music::imageUrl).let { posters ->
                posters.getOrNull(if (posters.isEmpty()) 0 else Math.floorMod(featuredRotationIndex, posters.size))
            }
    }
    val reducedMotion = rememberReducedMotion()

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            top = spacing.space2,
            bottom = contentPadding.calculateBottomPadding() + spacing.space5,
        ),
        verticalArrangement = Arrangement.spacedBy(spacing.space2),
    ) {
        if (!online) {
            item(key = "discover_offline_strip", contentType = "notice_strip") {
                LyraNoticeStrip(
                    message = stringResource(R.string.lyra_discover_offline_banner),
                    modifier = Modifier.padding(horizontal = spacing.pageGutter),
                )
            }
        }

        when {
            exploreState.loading && exploreState.sections.isEmpty() -> {
                item(key = "discover_skeleton", contentType = "skeleton") {
                    Column(
                        modifier = Modifier.padding(horizontal = spacing.pageGutter),
                        verticalArrangement = Arrangement.spacedBy(spacing.space3),
                    ) {
                        LyraCardSkeleton(width = 240.dp)
                        LyraRowSkeleton(showIndex = true)
                        LyraRowSkeleton(showIndex = true)
                    }
                }
            }
            exploreState.error != null && exploreState.sections.isEmpty() -> {
                item(key = "discover_error", contentType = "error_card") {
                    LyraErrorState(
                        title = stringResource(R.string.explore_unavailable),
                        message = exploreState.error.orEmpty(),
                        onRetry = onRetry,
                        retryLabel = stringResource(R.string.lyra_retry),
                        modifier = Modifier.padding(horizontal = spacing.pageGutter),
                    )
                }
            }
            exploreState.sections.isEmpty() && personalizedShelves.none { it.items.isNotEmpty() } -> {
                item(key = "discover_empty", contentType = "empty_state") {
                    LyraEmptyState(
                        title = stringResource(R.string.explore_empty_title),
                        message = stringResource(R.string.explore_empty_body),
                        icon = LyraIcons.DiscoverOutline,
                        actionLabel = stringResource(R.string.lyra_retry),
                        onAction = onRetry,
                    )
                }
            }
            else -> {
                featuredCategory?.let { featured ->
                    item(key = "discover_featured_banner", contentType = "featured_banner") {
                        AnimatedContent(
                            targetState = featured to featuredSceneryResId,
                            transitionSpec = {
                                if (reducedMotion) {
                                    fadeIn(androidx.compose.animation.core.snap()) togetherWith
                                        fadeOut(androidx.compose.animation.core.snap())
                                } else {
                                    fadeIn(LyraMotion.standardSpec()) togetherWith
                                        fadeOut(LyraMotion.exitStandardSpec())
                                }
                            },
                            label = "discoverFeaturedBanner",
                        ) { (category, sceneryResId) ->
                            DiscoverFeaturedCategoryBanner(
                                category = category,
                                posterUrl = featuredPosterUrl,
                                sceneryResId = sceneryResId,
                                onClick = { onCategoryClick(category) },
                                modifier = Modifier.padding(horizontal = spacing.pageGutter),
                            )
                        }
                    }
                }

                val orderedEditorialShelves = rotatingEditorialShelves.sortedByDescending { shelf ->
                    shelf.items.any { it.kind == MusicKind.Album }
                }
                orderedEditorialShelves.forEachIndexed { shelfIdx, shelf ->
                    val items = lyraRotateItems(shelf.items, featuredRotationIndex).take(14)
                    val trackShelf = items.all { it.kind == MusicKind.Track }
                    item(key = "discover_shelf_header_$shelfIdx", contentType = "section_header") {
                        LyraSectionHeader(
                            title = shelf.title,
                        )
                    }
                    if (trackShelf) {
                        items(
                            items = items.take(5),
                            key = { item -> "discover_track_${shelfIdx}_${item.id}" },
                            contentType = { "track_row" },
                        ) { track ->
                            val swipeSong = remember(track) { track.toSong() }
                            LyraTrackRow(
                                title = track.title,
                                subtitle = track.subtitle.ifBlank { track.album },
                                artworkModel = track.imageUrl,
                                trailingTimeLabel = lyraFormatDurationCompact(track.durationMs),
                                badgeText = null,
                                isPlaying = activeSongId == track.id,
                                swipeSong = swipeSong,
                                onClick = { onTrackClick(track) },
                                onLongClick = { onLongClick(track) },
                                onMoreClick = { onLongClick(track) },
                            )
                        }
                    } else {
                        item(key = "discover_shelf_carousel_$shelfIdx", contentType = "carousel") {
                            LazyRow(
                                contentPadding = PaddingValues(horizontal = spacing.pageGutter),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                items(
                                    items = items,
                                    key = { item -> "discover_card_${shelfIdx}_${item.id}" },
                                    contentType = { it.kind },
                                ) { item ->
                                    DiscoverShelfCard(
                                        item = item,
                                        onClick = { onCollectionClick(item) },
                                        onLongClick = { onLongClick(item) },
                                        modifier = Modifier.width(80.dp),
                                    )
                                }
                            }
                        }
                    }
                }

                if (catalogLayout.rankedCategories.isNotEmpty()) {
                    item(key = "discover_charts_header", contentType = "section_header") {
                        LyraSectionHeader(title = stringResource(R.string.lyra_discover_charts_title))
                    }
                    itemsIndexed(
                        items = catalogLayout.rankedCategories,
                        key = { _, cat -> "discover_chart_${cat.key}" },
                        contentType = { _, _ -> "chart_row" },
                    ) { index, category ->
                        DiscoverRankedCategoryRow(
                            rankLabel = formatRankedIndex(index),
                            category = category,
                            onVisible = { onCategoryVisible(category) },
                            onClick = { onCategoryClick(category) },
                        )
                    }
                }

                catalogLayout.indexSections.forEachIndexed { sectionIndex, section ->
                    if (section.title.isNotBlank()) {
                        item(
                            key = "discover_index_title_$sectionIndex",
                            contentType = "section_header",
                        ) {
                            LyraSectionHeader(
                                title = section.title,
                            )
                        }
                    }
                    val categoryRows = section.categories.chunked(columns)
                    itemsIndexed(
                        items = categoryRows,
                        key = { rowIndex, row -> "discover_idx_${sectionIndex}_${rowIndex}_${row.first().key}" },
                        contentType = { _, _ -> "category_grid_row" },
                    ) { _, row ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = spacing.pageGutter),
                            horizontalArrangement = Arrangement.spacedBy(spacing.space3),
                        ) {
                            row.forEach { category ->
                                DiscoverCategoryIndexTile(
                                    category = category,
                                    onVisible = { onCategoryVisible(category) },
                                    onClick = { onCategoryClick(category) },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DiscoverFeaturedCategoryBanner(
    category: YouTubeExploreCategory,
    posterUrl: String?,
    sceneryResId: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    val spacing = LyraTheme.spacing

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(116.dp)
            .clip(LyraShapes.Card)
            .border(spacing.hairline, colors.hairline, LyraShapes.Card)
            .clickable(role = Role.Button, onClick = onClick),
    ) {
        LyraCoverBox(
            imageModel = posterUrl ?: painterResource(sceneryResId),
            contentDescription = category.title,
            modifier = Modifier.fillMaxSize(),
            shape = LyraShapes.Card,
            targetSize = Size(960, 360),
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.36f)),
        )
        Column(
            modifier = Modifier
                .align(Alignment.CenterStart)
                .padding(start = spacing.space3, end = 64.dp, top = spacing.space2, bottom = spacing.space2),
            verticalArrangement = Arrangement.spacedBy(spacing.space1),
        ) {
            Text(
                text = stringResource(R.string.lyra_discover_featured_label),
                style = typography.bodySecondary,
                color = androidx.compose.ui.graphics.Color.White.copy(alpha = 0.9f),
            )
            Text(
                text = category.title,
                style = typography.headlineSection,
                fontWeight = FontWeight.Bold,
                color = androidx.compose.ui.graphics.Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Box(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(spacing.space2)
                .size(34.dp)
                .clip(LyraShapes.ArtistCircle)
                .background(colors.surfaceLow),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = LyraIcons.Play,
                contentDescription = null,
                tint = colors.primaryText,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DiscoverShelfCard(
    item: Music,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    Column(
        modifier = modifier.combinedClickable(
            role = Role.Button,
            onClick = onClick,
            onLongClick = onLongClick,
        ),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        LyraCoverBox(
            imageModel = item.imageUrl,
            contentDescription = item.title,
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f),
            shape = LyraShapes.ArtworkCard,
            targetSize = Size(256, 256),
        )
        Text(
            text = item.title,
            style = typography.bodySecondary,
            color = colors.primaryText,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun DiscoverRankedCategoryRow(
    rankLabel: String,
    category: YouTubeExploreCategory,
    onVisible: () -> Unit,
    onClick: () -> Unit,
) {
    LaunchedEffect(category.key, category.imageUrl) {
        if (category.imageUrl == null) onVisible()
    }
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    val spacing = LyraTheme.spacing

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .clickable(role = Role.Button, onClick = onClick)
                .padding(horizontal = spacing.pageGutter, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing.space3),
        ) {
            Text(
                text = rankLabel,
                style = typography.studioTimecode,
                fontWeight = FontWeight.Bold,
                color = colors.highlight,
                modifier = Modifier.width(26.dp),
            )
            LyraArtworkFrame(
                imageModel = category.imageUrl,
                contentDescription = category.title,
                size = 42.dp,
                shape = LyraShapes.ArtworkSmall,
            )
            Text(
                text = category.title,
                style = typography.titleCard,
                color = colors.primaryText,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Icon(
                imageVector = LyraIcons.ChevronRight,
                contentDescription = null,
                tint = colors.secondaryText,
                modifier = Modifier.size(20.dp),
            )
        }
        LyraDivider(insetStart = spacing.pageGutter + 40.dp)
    }
}

@Composable
private fun DiscoverCategoryIndexTile(
    category: YouTubeExploreCategory,
    onVisible: () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    LaunchedEffect(category.key, category.imageUrl) {
        if (category.imageUrl == null) onVisible()
    }
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    val spacing = LyraTheme.spacing

    LyraCard(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 66.dp),
        containerColor = colors.surfaceLow,
        shape = LyraShapes.Card,
        onClick = onClick,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing.space2),
        ) {
            Box(
                modifier = Modifier
                    .width(3.dp)
                    .height(28.dp)
                    .clip(LyraShapes.Pill)
                    .background(colors.irisAccent),
            )
            Text(
                text = category.title,
                style = typography.titleCompact,
                color = colors.primaryText,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (!category.imageUrl.isNullOrBlank()) {
                LyraArtworkFrame(
                    imageModel = category.imageUrl,
                    contentDescription = null,
                    size = 38.dp,
                    shape = LyraShapes.ArtworkSmall,
                )
            }
        }
    }
}

@Composable
private fun DiscoverCategoryDetailPane(
    category: YouTubeExploreCategory,
    shelves: List<app.lyra.music.data.recommendations.YouTubeHomeShelf>,
    loading: Boolean,
    error: String?,
    activeSongId: String?,
    showSourceBadges: Boolean,
    contentPadding: PaddingValues,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onTrackClick: (Music) -> Unit,
    onCollectionClick: (Music) -> Unit,
    onLongClick: (Music) -> Unit,
) {
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    val spacing = LyraTheme.spacing

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            top = spacing.space2,
            bottom = contentPadding.calculateBottomPadding() + spacing.space5,
        ),
        verticalArrangement = Arrangement.spacedBy(spacing.space3),
    ) {
        item(key = "discover_cat_bar", contentType = "category_bar") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = spacing.space2),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(spacing.space1),
            ) {
                LyraIconButton(
                    icon = LyraIcons.Back,
                    contentDescription = stringResource(R.string.explore_back),
                    onClick = onBack,
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = category.title,
                        style = typography.headlineSection,
                        color = colors.primaryText,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.semantics { heading() },
                    )
                    if (shelves.isNotEmpty()) {
                        Text(
                            text = stringResource(R.string.lyra_count_items, shelves.size).uppercase(),
                            style = typography.studioLabel,
                            color = colors.secondaryText,
                        )
                    }
                }
            }
        }

        if (loading && shelves.isEmpty()) {
            item(key = "discover_cat_loading", contentType = "skeleton") {
                Column(verticalArrangement = Arrangement.spacedBy(spacing.space2)) {
                    LyraRowSkeleton()
                    LyraRowSkeleton()
                    LyraRowSkeleton()
                }
            }
        } else if (error != null && shelves.isEmpty()) {
            item(key = "discover_cat_error", contentType = "error_card") {
                LyraErrorState(
                    title = category.title,
                    message = error,
                    onRetry = onRetry,
                    retryLabel = stringResource(R.string.lyra_retry),
                    modifier = Modifier.padding(horizontal = spacing.pageGutter),
                )
            }
        } else if (!loading && shelves.isEmpty()) {
            item(key = "discover_cat_empty", contentType = "empty_state") {
                LyraEmptyState(
                    title = category.title,
                    message = stringResource(R.string.explore_category_empty),
                    icon = LyraIcons.DiscoverOutline,
                    actionLabel = stringResource(R.string.lyra_retry),
                    onAction = onRetry,
                )
            }
        } else {
            shelves.forEachIndexed { shelfIdx, shelf ->
                val trackShelf = shelf.items.isNotEmpty() && shelf.items.all { it.kind == MusicKind.Track }
                item(key = "discover_cat_shelf_hdr_$shelfIdx", contentType = "section_header") {
                    LyraSectionHeader(
                        title = shelf.title,
                        itemCountLabel = stringResource(R.string.lyra_count_items, shelf.items.size),
                    )
                }
                if (trackShelf) {
                    items(
                        items = shelf.items,
                        key = { item -> "discover_cat_row_${shelfIdx}_${item.id}" },
                        contentType = { "track_row" },
                    ) { track ->
                        val swipeSong = remember(track) { track.toSong() }
                        LyraTrackRow(
                            title = track.title,
                            subtitle = track.subtitle.ifBlank { track.album },
                            artworkModel = track.imageUrl,
                            trailingTimeLabel = lyraFormatDurationCompact(track.durationMs),
                            badgeText = null,
                            isPlaying = activeSongId == track.id,
                            swipeSong = swipeSong,
                            onClick = { onTrackClick(track) },
                            onLongClick = { onLongClick(track) },
                            onMoreClick = { onLongClick(track) },
                        )
                    }
                } else {
                    item(key = "discover_cat_carousel_$shelfIdx", contentType = "carousel") {
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = spacing.pageGutter),
                            horizontalArrangement = Arrangement.spacedBy(spacing.space3),
                        ) {
                            items(
                                items = shelf.items,
                                key = { item -> "discover_cat_c_${shelfIdx}_${item.id}" },
                                contentType = { it.kind },
                            ) { item ->
                                LyraCollectionCard(
                                    item = item,
                                    badgeLabel = null,
                                    onClick = {
                                        if (item.kind == MusicKind.Track) onTrackClick(item) else onCollectionClick(item)
                                    },
                                    onLongClick = { onLongClick(item) },
                                    modifier = Modifier.width(156.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DiscoverPodcastsPane(
    facades: LyraStudioFacades,
    hostActions: LyraPrimaryHostActions,
    contentPadding: PaddingValues,
    listState: androidx.compose.foundation.lazy.LazyListState,
) {
    val discoveryFacade = facades.discovery
    val playbackFacade = facades.playback
    val accountFacade = facades.accountAndSettings

    val youtubeAccount by accountFacade.youtubeAccount.collectAsStateWithLifecycle()
    val podcastState by discoveryFacade.podcastFeed.collectAsStateWithLifecycle()

    var query by rememberSaveable { mutableStateOf("") }
    var searchShelves by remember { mutableStateOf<List<YouTubePodcastShelf>>(emptyList()) }
    var searchError by remember { mutableStateOf<String?>(null) }
    var searching by remember { mutableStateOf(false) }
    var searchRetry by rememberSaveable { mutableIntStateOf(0) }

    LaunchedEffect(youtubeAccount) {
        discoveryFacade.loadPodcastFeed(force = false)
    }

    LaunchedEffect(query, searchRetry) {
        val term = query.trim()
        if (term.length < 2) {
            searchShelves = emptyList()
            searchError = null
            searching = false
            return@LaunchedEffect
        }
        searchError = null
        searching = true
        try {
            delay(350L)
            searchShelves = discoveryFacade.searchPodcasts(term)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            searchShelves = emptyList()
            searchError = failure.message ?: "Podcast search failed."
        } finally {
            if (currentCoroutineContext().isActive) {
                searching = false
            }
        }
    }

    val showingSearch = query.trim().length >= 2
    val feed = podcastState.feed
    val visibleShelves = if (showingSearch) searchShelves else feed?.shelves.orEmpty()
    val spacing = LyraTheme.spacing

    PullToRefreshBox(
        isRefreshing = podcastState.refreshing && feed != null,
        onRefresh = discoveryFacade::refreshPodcastFeed,
        modifier = Modifier
            .fillMaxSize()
            .clipToBounds(),
    ) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                top = spacing.space3,
                bottom = contentPadding.calculateBottomPadding() + spacing.space5,
            ),
            verticalArrangement = Arrangement.spacedBy(spacing.space3),
        ) {
            item(key = "podcasts_search_bar", contentType = "search_field") {
                LyraSearchField(
                    query = query,
                    onQueryChange = { query = it },
                    placeholder = stringResource(R.string.lyra_discover_search_podcasts),
                    clearDescription = stringResource(R.string.search_cd_clear_search_query),
                    modifier = Modifier.padding(horizontal = spacing.pageGutter),
                )
            }

            when {
                showingSearch && searching -> {
                    item(key = "pod_search_loading", contentType = "skeleton") {
                        Row(
                            modifier = Modifier.padding(horizontal = spacing.pageGutter),
                            horizontalArrangement = Arrangement.spacedBy(spacing.space3),
                        ) {
                            LyraCardSkeleton(width = 160.dp)
                            LyraCardSkeleton(width = 160.dp)
                        }
                    }
                }
                showingSearch && searchError != null -> {
                    item(key = "pod_search_error", contentType = "error_card") {
                        LyraErrorState(
                            title = stringResource(R.string.podcasts_search_error_title),
                            message = searchError.orEmpty(),
                            onRetry = { searchRetry++ },
                            retryLabel = stringResource(R.string.podcasts_retry),
                            modifier = Modifier.padding(horizontal = spacing.pageGutter),
                        )
                    }
                }
                showingSearch && visibleShelves.isEmpty() -> {
                    item(key = "pod_search_empty", contentType = "empty_state") {
                        LyraEmptyState(
                            title = stringResource(R.string.podcasts_no_results_title),
                            message = stringResource(R.string.podcasts_no_results_body),
                            icon = LyraIcons.Podcasts,
                            actionLabel = stringResource(R.string.action_cancel),
                            onAction = { query = "" },
                        )
                    }
                }
                !showingSearch && podcastState.loading && feed == null -> {
                    item(key = "pod_feed_loading", contentType = "skeleton") {
                        Column(verticalArrangement = Arrangement.spacedBy(spacing.space3)) {
                            Row(
                                modifier = Modifier.padding(horizontal = spacing.pageGutter),
                                horizontalArrangement = Arrangement.spacedBy(spacing.space3),
                            ) {
                                LyraCardSkeleton(width = 160.dp)
                                LyraCardSkeleton(width = 160.dp)
                            }
                            LyraRowSkeleton()
                        }
                    }
                }
                !showingSearch && podcastState.error != null && feed == null -> {
                    item(key = "pod_feed_error", contentType = "error_card") {
                        LyraErrorState(
                            title = stringResource(R.string.podcasts_load_error_title),
                            message = podcastState.error.orEmpty(),
                            onRetry = discoveryFacade::refreshPodcastFeed,
                            retryLabel = stringResource(R.string.podcasts_retry),
                            modifier = Modifier.padding(horizontal = spacing.pageGutter),
                        )
                    }
                }
                !showingSearch && visibleShelves.isEmpty() -> {
                    item(key = "pod_feed_empty", contentType = "empty_state") {
                        LyraEmptyState(
                            title = stringResource(R.string.podcasts_empty_title),
                            message = stringResource(R.string.podcasts_empty_body),
                            icon = LyraIcons.Podcasts,
                            actionLabel = stringResource(R.string.podcasts_retry),
                            onAction = discoveryFacade::refreshPodcastFeed,
                        )
                    }
                }
            }

            visibleShelves.forEachIndexed { shelfIdx, shelf ->
                item(key = "pod_shelf_hdr_$shelfIdx", contentType = "section_header") {
                    LyraSectionHeader(
                        title = shelf.title,
                        itemCountLabel = stringResource(R.string.lyra_count_items, shelf.items.size),
                    )
                }
                item(key = "pod_shelf_row_$shelfIdx", contentType = "podcast_carousel") {
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = spacing.pageGutter),
                        horizontalArrangement = Arrangement.spacedBy(spacing.space3),
                    ) {
                        itemsIndexed(
                            items = shelf.items,
                            key = { itemIdx, item -> "pod_${shelfIdx}_${item.id}_$itemIdx" },
                            contentType = { _, _ -> if (shelf.episodes) "episode" else "show" },
                        ) { _, item ->
                            DiscoverPodcastTile(
                                item = item,
                                isEpisode = shelf.episodes,
                                onClick = {
                                    if (shelf.episodes) {
                                        playbackFacade.playItem(item)
                                    } else {
                                        hostActions.openPodcastShow(item.id.removePrefix(YTM_PODCAST_PREFIX))
                                    }
                                },
                                onLongClick = { hostActions.showMusicOptions(item, null) },
                            )
                        }
                    }
                }
            }

            if (!showingSearch && feed?.continuation != null) {
                item(key = "pod_load_more", contentType = "load_more") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = spacing.pageGutter),
                        contentAlignment = Alignment.Center,
                    ) {
                        LyraButton(
                            text = stringResource(
                                if (podcastState.loadingMore) R.string.podcasts_loading_more
                                else R.string.podcasts_load_more,
                            ),
                            onClick = discoveryFacade::loadMorePodcastFeed,
                            enabled = !podcastState.loadingMore,
                            loading = podcastState.loadingMore,
                            style = LyraButtonStyle.Tonal,
                        )
                    }
                }
            }

            if (!showingSearch && podcastState.error != null && feed != null) {
                item(key = "pod_more_error", contentType = "error_inline") {
                    LyraNoticeStrip(
                        message = podcastState.error.orEmpty(),
                        icon = LyraIcons.Error,
                        tone = LyraBadgeTone.Error,
                        modifier = Modifier.padding(horizontal = spacing.pageGutter),
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DiscoverPodcastTile(
    item: Music,
    isEpisode: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    val spacing = LyraTheme.spacing

    LyraCard(
        modifier = Modifier
            .width(if (isEpisode) 182.dp else 140.dp)
            .combinedClickable(
                role = Role.Button,
                onClick = onClick,
                onLongClick = onLongClick,
            ),
        containerColor = colors.surfaceLow,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Box(modifier = Modifier.fillMaxWidth()) {
                LyraCoverBox(
                    imageModel = item.imageUrl,
                    contentDescription = item.title,
                    shape = LyraShapes.ArtworkCard,
                    targetSize = Size(320, if (isEpisode) 180 else 320),
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(if (isEpisode) 16f / 9f else 1f),
                )
                if (isEpisode) {
                    LyraIconButton(
                        icon = LyraIcons.Play,
                        contentDescription = stringResource(R.string.podcasts_play_episode),
                        onClick = onClick,
                        containerColor = colors.interactiveAccent,
                        contentColor = colors.onInteractiveAccent,
                        visualSize = 34.dp,
                        iconSize = 18.dp,
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(spacing.space1),
                    )
                }
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text(
                    text = item.title,
                    style = typography.titleCompact,
                    color = colors.primaryText,
                    minLines = 2,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                val subtitleText = if (isEpisode && item.note.isNotBlank()) {
                    listOf(item.subtitle, item.note).filter { it.isNotBlank() }.joinToString(" · ")
                } else {
                    item.subtitle
                }
                Text(
                    text = subtitleText.ifBlank {
                        stringResource(if (isEpisode) R.string.lyra_badge_episode else R.string.lyra_badge_show)
                    },
                    style = typography.bodySecondary,
                    color = colors.secondaryText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
