package app.lyra.music.ui.screens.primary

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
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
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.size.Size
import app.lyra.music.R
import app.lyra.music.data.recommendations.HomeMood
import app.lyra.music.data.recommendations.HomeRecommendationPick
import app.lyra.music.data.recommendations.HomeRecommendationType
import app.lyra.music.data.recommendations.MixesDial
import app.lyra.music.data.Music
import app.lyra.music.data.MusicKind
import app.lyra.music.data.recommendations.RecommendationScorer
import app.lyra.music.data.recommendations.YouTubeHomeChip
import app.lyra.music.data.recommendations.YouTubeHomeShelf
import app.lyra.music.data.model.LibraryTabId
import app.lyra.music.data.model.toSong
import app.lyra.music.data.preferences.AppSettings
import app.lyra.music.data.preferences.HomeShelf
import app.lyra.music.data.preferences.ShelfStyle
import app.lyra.music.data.source
import app.lyra.music.ui.state.LyraStudioFacades
import app.lyra.music.ui.state.buildLyraAccountStatus
import app.lyra.music.ui.components.LyraArtworkFrame
import app.lyra.music.ui.components.LyraBadge
import app.lyra.music.ui.components.LyraBadgeTone
import app.lyra.music.ui.components.LyraButton
import app.lyra.music.ui.components.LyraButtonStyle
import app.lyra.music.ui.components.LyraCard
import app.lyra.music.ui.components.LyraCardSkeleton
import app.lyra.music.ui.components.LyraChip
import app.lyra.music.ui.components.LyraCoverBox
import app.lyra.music.ui.components.LyraEmptyState
import app.lyra.music.ui.components.LyraErrorState
import app.lyra.music.ui.components.LyraIconButton
import app.lyra.music.ui.components.LyraMediaRow
import app.lyra.music.ui.components.LyraRowSkeleton
import app.lyra.music.ui.components.LyraSectionHeader
import app.lyra.music.ui.components.LyraTrackRow
import app.lyra.music.ui.theme.LyraIcons
import app.lyra.music.ui.navigation.LyraTab
import app.lyra.music.ui.theme.LyraShapes
import app.lyra.music.ui.theme.LyraTheme
import app.lyra.music.ui.theme.LyraWindowClass
import app.lyra.music.utils.formatSongCount
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.time.LocalTime

/**
 * Primary LYRA **Listen** studio destination replacing LYRA's nested SpeedDial pager.
 *
 * Designed as an Editorial Listening Studio with flat single-axis vertical virtualization:
 * - LYRA masthead with stable title and compact navigation actions
 * - Single-axis category filter strip (All / live YTM home mood chips)
 * - Asymmetric Hero Highlight Card (strictly real picks or latest listening session)
 * - Pinned Studio Deck strip + Reorder modal with accessible steppers
 * - Liked Vault tonal banner, Moods & Dealt Mixes strip, flattened Recently Played rows,
 *   Artists in Rotation strip, and user-configured modular shelves (`HomeLayout`).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LyraListenScreen(
    facades: LyraStudioFacades,
    hostActions: LyraPrimaryHostActions,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
) {
    val libraryFacade = facades.library
    val discoveryFacade = facades.discovery
    val playbackFacade = facades.playback
    val accountFacade = facades.accountAndSettings

    val settings by accountFacade.settings.collectAsStateWithLifecycle()
    val discoveryState by discoveryFacade.discovery.collectAsStateWithLifecycle()
    val online by accountFacade.online.collectAsStateWithLifecycle()
    val guestMode by accountFacade.guestMode.collectAsStateWithLifecycle()
    val spotifyProfile by accountFacade.spotifyProfile.collectAsStateWithLifecycle()
    val youtubeAccount by accountFacade.youtubeAccount.collectAsStateWithLifecycle()

    val library by libraryFacade.library.collectAsStateWithLifecycle()
    val pins by libraryFacade.pins.collectAsStateWithLifecycle()
    val hiddenFromDial by libraryFacade.hiddenFromDial.collectAsStateWithLifecycle()
    val recent by libraryFacade.recent.collectAsStateWithLifecycle()
    val localTracks by libraryFacade.localTracks.collectAsStateWithLifecycle()
    val localPlaylists by libraryFacade.localPlaylists.collectAsStateWithLifecycle()
    val youTubePlaylists by libraryFacade.youTubePlaylists.collectAsStateWithLifecycle()
    val homeRecommendations by libraryFacade.homeRecommendations.collectAsStateWithLifecycle()
    val youTubeHome by libraryFacade.youTubeHome.collectAsStateWithLifecycle()
    val recordedHistory by libraryFacade.listeningHistory.collectAsStateWithLifecycle()
    val downloads by libraryFacade.downloadCollections.collectAsStateWithLifecycle()

    // Leaf-isolated active track id so position ticks or state changes never recompose the feed.
    val activeSongIdFlow = remember(playbackFacade) {
        playbackFacade.stableState.map { it.currentSong?.id }.distinctUntilChanged()
    }
    val activeSongId by activeSongIdFlow.collectAsStateWithLifecycle(initialValue = null)

    var spotifyHistory by remember { mutableStateOf<List<Music>>(emptyList()) }
    LaunchedEffect(libraryFacade) {
        libraryFacade.loadListeningHistoryCache()
    }
    LaunchedEffect(discoveryState.spotifyEnabled, online) {
        spotifyHistory = libraryFacade.loadSpotifyHistory()
    }
    LaunchedEffect(online, youtubeAccount) {
        libraryFacade.refreshHomeRecommendations(force = false)
        libraryFacade.refreshHomeCategories(force = false)
        while (true) {
            delay(60_000L)
            libraryFacade.refreshHomeRecommendations(force = false)
        }
    }

    val content = library.content
    val recentTracks = remember(recent, spotifyHistory, recordedHistory, homeRecommendations.youtubeRecent) {
        buildRecentListeningFeed(
            recent = recent,
            spotifyHistory = spotifyHistory,
            recordedHistory = recordedHistory,
            youtubeRecent = homeRecommendations.youtubeRecent,
            limit = 12,
        )
    }
    val recentConfig = remember(settings.homeLayout) {
        settings.homeLayout.firstOrNull { it.shelf == HomeShelf.RECENT }
    }
    val visibleRecentTracks = remember(recentTracks, recentConfig) {
        if (recentConfig?.visible == true) recentTracks.take(recentConfig.count.coerceAtMost(8)) else emptyList()
    }

    val personalizedHome = youTubeHome.personalizedShelves
    val filteredCategory = youTubeHome.selected
    val stationPickMap = remember(homeRecommendations.picks) {
        homeRecommendations.picks.filter {
            it.type in setOf(
                HomeRecommendationType.MOOD,
                HomeRecommendationType.PERSONAL_STATION,
                HomeRecommendationType.NEW_RELEASE_MIX,
                HomeRecommendationType.DISCOVERY_STATION,
            ) && it.item.kind == MusicKind.Playlist
        }.associateBy { it.item.id }
    }
    val initialMixes = remember(
        homeRecommendations.youtubeMixes,
        personalizedHome,
        homeRecommendations.picks,
        content?.playlists,
        discoveryState.spotifyEnabled,
        hiddenFromDial,
    ) {
        buildInitialListenMixes(
            youtubeMixes = homeRecommendations.youtubeMixes,
            personalizedHome = personalizedHome,
            picks = homeRecommendations.picks,
            spotifyPlaylists = content?.playlists.orEmpty(),
            spotifyEnabled = discoveryState.spotifyEnabled,
            hiddenIds = hiddenFromDial,
        )
    }

    val dialRound = LyraListenRounds.round
    val feedFresh = youTubeHome.personalizedLoadedAt > LyraListenRounds.roundStartedAt
    val servicesBusy = library.loading || homeRecommendations.loading ||
        youTubeHome.personalizedLoading || youTubeHome.loadingCategories || youTubeHome.loading
    LaunchedEffect(dialRound, feedFresh, servicesBusy, settings.homeMixesDialEnabled) {
        if (!feedFresh || servicesBusy || !settings.homeMixesDialEnabled || LyraListenRounds.dealtMixesRound == dialRound) {
            return@LaunchedEffect
        }
        val sources = libraryFacade.mixesSources(personalizedHome)
        val listenedGenres = recordedHistory
            .filter { it.track.genre.isNotBlank() }
            .groupBy { it.track.genre }
            .mapValues { (_, plays) -> plays.sumOf { it.track.durationMs.toLong() } }
        val spotifyMixes = if (discoveryState.spotifyEnabled) {
            content?.playlists.orEmpty().filter(MixesDial::isSpotifyMix)
        } else {
            emptyList()
        }
        val dealt = MixesDial.deal(
            home = personalizedHome + sources.morePages,
            mixedForYou = sources.mixedForYou + homeRecommendations.youtubeMixes,
            stations = stationPickMap.values.map(HomeRecommendationPick::item),
            decades = sources.decades,
            spotify = spotifyMixes,
            listened = listenedGenres,
        )
        if (dealt.isNotEmpty()) {
            LyraListenRounds.dealtMixes = dealt
            LyraListenRounds.dealtMixesRound = dialRound
        }
    }

    val displayedMixes = remember(LyraListenRounds.dealtMixes, initialMixes, hiddenFromDial, settings.homeMixesDialEnabled) {
        if (!settings.homeMixesDialEnabled) emptyList()
        else (LyraListenRounds.dealtMixes + initialMixes)
            .filterNot { it.id in hiddenFromDial }
            .distinctBy(Music::id)
            .take(MixesDial.SIZE)
    }
    val mixCandidateIds = remember(displayedMixes) { displayedMixes.map(Music::id) }
    var mixRotationIndex by rememberSaveable { mutableIntStateOf(LyraListenRounds.initialSessionOffset) }
    LaunchedEffect(mixCandidateIds, dialRound) {
        mixRotationIndex = LyraListenRounds.initialSessionOffset + dialRound
        while (mixCandidateIds.size > 1) {
            delay(25_000L)
            mixRotationIndex = (mixRotationIndex + 1) % mixCandidateIds.size
        }
    }
    val rotatingMixes = remember(displayedMixes, mixRotationIndex) {
        lyraRotateItems(displayedMixes, mixRotationIndex)
    }

    val artistRotation = remember(
        pins,
        recordedHistory,
        homeRecommendations.youtubeArtists,
        content?.artists,
        personalizedHome,
        hiddenFromDial,
        settings.homeArtistDialOrder,
        settings.homeDialLocalFiles,
        settings.homeArtistDialEnabled,
    ) {
        if (!settings.homeArtistDialEnabled) emptyList()
        else buildListenArtistRotation(
            pins = pins,
            recordedHistory = recordedHistory,
            youtubeArtists = homeRecommendations.youtubeArtists,
            libraryArtists = content?.artists.orEmpty(),
            personalizedHome = personalizedHome,
            hiddenIds = hiddenFromDial,
            encodedOrder = settings.homeArtistDialOrder,
            includeLocalFiles = settings.homeDialLocalFiles,
        )
    }

    val heroHighlights = remember(homeRecommendations.picks, recentTracks, pins) {
        buildListenHeroHighlights(
            picks = homeRecommendations.picks,
            recentTracks = recentTracks,
            pins = pins,
        )
    }
    val heroCandidateIds = remember(heroHighlights) { heroHighlights.map { it.item.id } }
    var heroRotationIndex by rememberSaveable { mutableIntStateOf(LyraListenRounds.initialSessionOffset) }
    LaunchedEffect(heroCandidateIds, dialRound) {
        heroRotationIndex = LyraListenRounds.initialSessionOffset + dialRound
        while (heroCandidateIds.size > 1) {
            delay(25_000L)
            heroRotationIndex = (heroRotationIndex + 1) % heroCandidateIds.size
        }
    }
    val heroHighlight = heroHighlights.getOrNull(
        if (heroHighlights.isEmpty()) 0 else Math.floorMod(heroRotationIndex, heroHighlights.size),
    )
    val heroSceneryTheme = filteredCategory?.title
        ?: heroHighlight?.recommendation?.mood?.name?.replace('_', ' ')
        ?: heroHighlight?.title.orEmpty()
    val heroSceneryRotation = if (heroHighlights.size > 1) heroRotationIndex else mixRotationIndex
    val heroSceneryResId = remember(heroSceneryTheme, heroSceneryRotation) {
        lyraSceneryResId(heroSceneryTheme, heroSceneryRotation)
    }
    val heroDynamicPosterUrl = remember(heroHighlight, rotatingMixes, heroSceneryRotation) {
        heroHighlight?.artworkUrl?.takeIf(String::isNotBlank)
            ?: rotatingMixes.mapNotNull(Music::imageUrl).let { imgs ->
                imgs.getOrNull(if (imgs.isEmpty()) 0 else Math.floorMod(heroSceneryRotation, imgs.size))
            }
    }
    val variedMoods = remember(recordedHistory, dialRound, LocalTime.now().hour) {
        val genres = recordedHistory.asSequence().map { it.track.genre }.filter(String::isNotBlank).distinct().toList()
        RecommendationScorer.selectVariedMoods(
            hour = LocalTime.now().hour,
            preferredGenres = genres,
            rotationSeed = LyraListenRounds.initialSessionOffset + dialRound,
            count = 12,
        )
    }

    var isRefreshing by remember { mutableStateOf(false) }
    LaunchedEffect(isRefreshing, servicesBusy) {
        if (isRefreshing && !servicesBusy) {
            delay(180L)
            isRefreshing = false
        }
    }

    var showReorderPins by rememberSaveable { mutableStateOf(false) }
    var showReorderArtists by rememberSaveable { mutableStateOf(false) }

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

    val listState = rememberLazyListState()
    val coroutineScope = rememberCoroutineScope()

    LaunchedEffect(filteredCategory?.params) {
        // Keep vertical scroll crisp on category filter switch
        if (filteredCategory != null) {
            listState.animateScrollToItem(0)
        }
    }

    var lastRequestedToken by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(filteredCategory?.params) { lastRequestedToken = null }
    LaunchedEffect(listState, filteredCategory?.params, youTubeHome.continuation, youTubeHome.personalizedContinuation) {
        snapshotFlow {
            val info = listState.layoutInfo
            val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: -1
            val token = if (filteredCategory != null) youTubeHome.continuation else youTubeHome.personalizedContinuation
            token.takeIf { info.totalItemsCount > 0 && lastVisible >= info.totalItemsCount - 4 }
        }.distinctUntilChanged().collect { token ->
            if (token != null && token != lastRequestedToken) {
                lastRequestedToken = token
                if (filteredCategory != null) {
                    libraryFacade.loadMoreHomeCategory()
                } else {
                    libraryFacade.loadMoreHomeFeed()
                }
            }
        }
    }

    val openTabSection: (LibraryTabId) -> Unit = { targetTab ->
        libraryFacade.requestLibraryTab(targetTab.storageKey)
        hostActions.openTab(LyraTab.SHELF.route)
    }
    val playOrOpenItem: (Music) -> Unit = { item ->
        val pick = stationPickMap[item.id]
        when {
            pick != null && pick.type == HomeRecommendationType.LATEST_RELEASE -> hostActions.openCollection(pick.item)
            pick != null -> libraryFacade.playHomeRecommendation(pick)
            item.kind == MusicKind.Track -> playbackFacade.playTrack(item)
            else -> hostActions.openCollection(item)
        }
    }
    val playSurprisePick: () -> Unit = {
        val playablePick = homeRecommendations.picks.filter { it.type != HomeRecommendationType.LATEST_RELEASE }.randomOrNull()
        if (playablePick != null) {
            libraryFacade.playHomeRecommendation(playablePick)
        } else {
            (recentTracks + pins.filter { it.kind == MusicKind.Track })
                .distinctBy(Music::id)
                .randomOrNull()
                ?.let(playbackFacade::playTrack)
        }
    }

    val colors = LyraTheme.colors
    val spacing = LyraTheme.spacing
    val typography = LyraTheme.typography
    val windowClass = LyraTheme.windowClass
    val recentQueueSongs = remember(recentTracks) { recentTracks.map { it.toSong() } }

    val recentTitle = stringResource(R.string.home_recent_feed_title)
    val showAllLabel = stringResource(R.string.home_show_all_moods)
    val likedTitle = stringResource(R.string.liked_title)
    val downloadsTitle = stringResource(R.string.home_downloads)
    val playlistsTitle = stringResource(R.string.home_playlists)
    val albumsTitle = stringResource(R.string.home_albums)
    val artistsTitle = stringResource(R.string.home_artists)
    val shelfTitles = mapOf(
        HomeShelf.PINS to stringResource(R.string.lyra_listen_pinned_deck),
        HomeShelf.RECENT to stringResource(R.string.home_recent_feed_title),
        HomeShelf.MULTI_SERVICE to stringResource(R.string.home_multi_service),
        HomeShelf.SPOTIFY_PLAYLISTS to playlistsTitle,
        HomeShelf.YOUTUBE_PLAYLISTS to stringResource(R.string.library_tab_playlists),
        HomeShelf.LOCAL_FILES to stringResource(R.string.home_local_files),
    )

    val multiServicePlaylists = remember(localPlaylists) { localPlaylists.map { it.asMusic() } }
    val completedDownloads = remember(downloads) {
        downloads.values.filter { it.isComplete }.map { it.collection.item }
    }
    val likedArtworks = remember(content?.savedTracks) {
        content?.savedTracks.orEmpty().mapNotNull(Music::imageUrl).distinct().take(3)
    }

    val hasAnyRealContent = pins.isNotEmpty() || recentTracks.isNotEmpty() || localTracks.isNotEmpty() ||
        localPlaylists.isNotEmpty() || youTubePlaylists.isNotEmpty() || completedDownloads.isNotEmpty() ||
        homeRecommendations.picks.isNotEmpty() || personalizedHome.isNotEmpty() ||
        content?.let { it.savedTrackCount > 0 || it.playlists.isNotEmpty() || it.albums.isNotEmpty() || it.artists.isNotEmpty() } == true

    val showInitialSkeleton = (isRefreshing || (filteredCategory != null && youTubeHome.loading && youTubeHome.shelves.isEmpty()) ||
        (filteredCategory == null && !hasAnyRealContent && servicesBusy))

    LyraStudioViewport(modifier = modifier) {
        Column(modifier = Modifier.fillMaxSize()) {
            val topInset = contentPadding.calculateTopPadding()
            val isMidnightTheme = LyraTheme.isMidnight
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(if (isMidnightTheme) Color.Transparent else colors.canvas)
                    .then(if (topInset > 0.dp) Modifier.height(topInset) else Modifier.statusBarsPadding()),
            )
            PullToRefreshBox(
                isRefreshing = isRefreshing && hasAnyRealContent,
                onRefresh = {
                    isRefreshing = true
                    LyraListenRounds.advanceRound()
                    libraryFacade.refreshHome()
                },
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .clipToBounds(),
            ) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        top = 0.dp,
                        bottom = contentPadding.calculateBottomPadding() + spacing.space5,
                    ),
                    verticalArrangement = Arrangement.spacedBy(spacing.space3),
                ) {
                    item(key = "listen_header", contentType = "studio_header") {
                        LyraStudioTopBar(
                            title = stringResource(R.string.lyra_nav_listen),
                            statusLabel = statusLabel,
                            applyStatusBarPadding = false,
                            activeTimerFlow = playbackFacade.activeTimerDisplay,
                            onHistoryClick = hostActions.openHistory,
                            onSettingsClick = hostActions.openSettings,
                        )
                    }

                    item(key = "listen_greeting", contentType = "greeting") {
                        Column(
                            modifier = Modifier.padding(horizontal = spacing.pageGutter),
                            verticalArrangement = Arrangement.spacedBy(spacing.space1),
                        ) {
                            Text(
                                text = stringResource(
                                    if (isMidnightTheme) {
                                        R.string.lyra_secret_midnight_home_greeting
                                    } else {
                                        lyraGreetingResId(LocalTime.now().hour)
                                    },
                                ),
                                style = typography.headlineSection,
                                fontWeight = FontWeight.Bold,
                                color = colors.primaryText,
                            )
                            Text(
                                text = stringResource(
                                    if (isMidnightTheme) {
                                        R.string.lyra_secret_midnight_home_subtitle
                                    } else {
                                        R.string.lyra_greeting_subtitle
                                    },
                                ),
                                style = typography.bodySecondary,
                                color = colors.secondaryText,
                            )
                        }
                    }

                if (youTubeHome.chips.isNotEmpty()) {
                    item(key = "listen_category_strip", contentType = "chips_strip") {
                        ListenCategoryStrip(
                            chips = youTubeHome.chips,
                            selected = filteredCategory,
                            onSelectChip = libraryFacade::selectHomeCategory,
                            onClearChip = { filteredCategory?.let(libraryFacade::selectHomeCategory) },
                        )
                    }
                }

                if (filteredCategory != null) {
                    renderCategoryFeed(
                        selectedChip = filteredCategory,
                        shelves = youTubeHome.shelves,
                        loading = youTubeHome.loading,
                        loadingMore = youTubeHome.loadingMore,
                        error = youTubeHome.error,
                        activeSongId = activeSongId,
                        showSourceBadges = false,
                        windowClass = windowClass,
                        onRetry = { libraryFacade.refreshHomeCategories(force = true) },
                        onTrackClick = { track -> libraryFacade.loadRadio(track, hostActions::openCollection) },
                        onTrackMore = { track -> hostActions.showMusicOptions(track, null) },
                        onCollectionClick = hostActions::openCollection,
                        onCollectionLongClick = { item -> hostActions.showMusicOptions(item, null) },
                    )
                } else if (showInitialSkeleton) {
                    item(key = "listen_skeleton_hero", contentType = "skeleton_hero") {
                        Column(
                            modifier = Modifier.padding(horizontal = spacing.pageGutter),
                            verticalArrangement = Arrangement.spacedBy(spacing.space4),
                        ) {
                            Row(horizontalArrangement = Arrangement.spacedBy(spacing.space3)) {
                                LyraCardSkeleton(width = 160.dp)
                                LyraCardSkeleton(width = 160.dp)
                            }
                            LyraRowSkeleton()
                            LyraRowSkeleton()
                        }
                    }
                } else {
                    if (heroHighlight != null) {
                        item(key = "listen_hero_highlight", contentType = "hero_card") {
                            ListenHeroStudioCard(
                                highlight = heroHighlight,
                                posterUrl = heroDynamicPosterUrl,
                                sceneryResId = heroSceneryResId,
                                showSurpriseAction = settings.homeLuckyTileEnabled &&
                                    (homeRecommendations.picks.any { it.type != HomeRecommendationType.LATEST_RELEASE } || recentTracks.isNotEmpty()),
                                onPrimaryClick = {
                                    val rec = heroHighlight.recommendation
                                    when {
                                        rec != null && rec.type == HomeRecommendationType.LATEST_RELEASE -> hostActions.openCollection(rec.item)
                                        rec != null -> libraryFacade.playHomeRecommendation(rec)
                                        heroHighlight.item.kind == MusicKind.Track -> playbackFacade.playTrack(heroHighlight.item)
                                        else -> hostActions.openCollection(heroHighlight.item)
                                    }
                                },
                                onSurpriseClick = playSurprisePick,
                                onLongClick = { hostActions.showMusicOptions(heroHighlight.item, null) },
                                modifier = Modifier.padding(horizontal = spacing.pageGutter),
                            )
                        }
                    }

                    if (pins.isNotEmpty()) {
                        item(key = "listen_pins_header", contentType = "section_header") {
                            LyraSectionHeader(
                                title = stringResource(R.string.lyra_listen_pinned_deck),
                                seeAllLabel = if (pins.size > 1) stringResource(R.string.lyra_listen_reorder_pins) else "",
                                onSeeAllClick = if (pins.size > 1) ({ showReorderPins = true }) else null,
                            )
                        }
                        item(key = "listen_pins_row", contentType = "pins_strip") {
                            LazyRow(
                                contentPadding = PaddingValues(horizontal = spacing.pageGutter),
                                horizontalArrangement = Arrangement.spacedBy(spacing.space3),
                            ) {
                                items(pins, key = { "pin_${it.id}" }, contentType = { "pin_card" }) { item ->
                                    LyraCollectionCard(
                                        item = item,
                                        subtitleOverride = item.subtitle.ifBlank { item.kind.label },
                                        onClick = { playOrOpenItem(item) },
                                        onLongClick = {
                                            hostActions.showMusicOptions(item) { libraryFacade.removeFromDial(item) }
                                        },
                                        modifier = Modifier.width(120.dp),
                                    )
                                }
                            }
                        }
                    }

                    if (variedMoods.isNotEmpty() || displayedMixes.isNotEmpty()) {
                        item(key = "listen_moods_mixes_header", contentType = "section_header") {
                            LyraSectionHeader(
                                title = stringResource(R.string.lyra_listen_moods_and_mixes),
                                seeAllLabel = stringResource(R.string.lyra_listen_all_moods),
                                onSeeAllClick = { hostActions.openTab(LyraTab.DISCOVER.route) },
                            )
                        }
                        item(key = "listen_moods_strip", contentType = "mood_chips") {
                            LazyRow(
                                contentPadding = PaddingValues(horizontal = spacing.pageGutter),
                                horizontalArrangement = Arrangement.spacedBy(spacing.space2),
                            ) {
                                items(variedMoods, key = { "mood_${it.name}" }, contentType = { "mood_chip" }) { mood ->
                                    LyraChip(
                                        label = stringResource(lyraMoodLabelRes(mood)),
                                        selected = false,
                                        onClick = { libraryFacade.playHomeMood(mood) },
                                    )
                                }
                            }
                        }
                        if (displayedMixes.isNotEmpty()) {
                            item(key = "listen_mixes_row", contentType = "mixes_strip") {
                                LazyRow(
                                    contentPadding = PaddingValues(horizontal = spacing.pageGutter),
                                    horizontalArrangement = Arrangement.spacedBy(spacing.space3),
                                ) {
                                    items(rotatingMixes, key = { "mix_${it.id}" }, contentType = { "mix_card" }) { item ->
                                        val rec = stationPickMap[item.id]
                                        LyraCollectionCard(
                                            item = item,
                                            artworkOverride = rec?.artworkUrls?.firstOrNull() ?: item.imageUrl,
                                            subtitleOverride = rec?.subtitle?.ifBlank { item.subtitle } ?: item.subtitle.ifBlank { stringResource(R.string.home_dial_mixes_title) },
                                            badgeLabel = null,
                                            onClick = {
                                                rec?.let(libraryFacade::playHomeRecommendation) ?: hostActions.openCollection(item)
                                            },
                                            onLongClick = {
                                                hostActions.showMusicOptions(item) { libraryFacade.removeFromDial(item) }
                                            },
                                            modifier = Modifier.width(108.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }

                    if (visibleRecentTracks.isNotEmpty()) {
                        item(key = "listen_recent_header", contentType = "section_header") {
                            LyraSectionHeader(
                                title = recentTitle,
                                seeAllLabel = stringResource(R.string.home_show_all_moods),
                                onSeeAllClick = hostActions.openHistory,
                            )
                        }
                        itemsIndexed(
                            items = visibleRecentTracks,
                            key = { _, track -> "listen_recent_${track.id}" },
                            contentType = { _, _ -> "track_row" },
                        ) { _, track ->
                            val trackSong = remember(track) { track.toSong() }
                            LyraTrackRow(
                                title = track.title,
                                subtitle = track.subtitle.ifBlank { track.album },
                                artworkModel = track.imageUrl,
                                trailingTimeLabel = lyraFormatDurationCompact(track.durationMs),
                                badgeText = null,
                                isPlaying = activeSongId == track.id,
                                swipeSong = trackSong,
                                onClick = { playbackFacade.playSongs(recentQueueSongs, trackSong, recentTitle) },
                                onLongClick = {
                                    hostActions.showTrackOptions(trackSong, recentQueueSongs, recentTitle, null)
                                },
                                onMoreClick = {
                                    hostActions.showTrackOptions(trackSong, recentQueueSongs, recentTitle, null)
                                },
                            )
                        }
                    }

                    if (artistRotation.isNotEmpty()) {
                        item(key = "listen_artists_header", contentType = "section_header") {
                            LyraSectionHeader(
                                title = stringResource(R.string.lyra_listen_artist_spotlight),
                                seeAllLabel = if (artistRotation.size > 1) stringResource(R.string.home_dial_reorder) else "",
                                onSeeAllClick = if (artistRotation.size > 1) ({ showReorderArtists = true }) else null,
                            )
                        }
                        item(key = "listen_artists_strip", contentType = "artist_strip") {
                            ListenArtistRotationStrip(
                                artists = artistRotation.take(18),
                                detailsFlow = libraryFacade.details,
                                onArtistMissingArt = { artist -> libraryFacade.loadCollectionDetail(artist) },
                                onArtistClick = hostActions::openCollection,
                                onArtistLongClick = { artist ->
                                    hostActions.showMusicOptions(artist) { libraryFacade.removeFromDial(artist) }
                                },
                            )
                        }
                    }

                    // User-ordered modular shelves from AppSettings.homeLayout
                    val pinOverflow = pins.drop(6)
                    settings.homeLayout
                        .filter { it.visible && it.shelf != HomeShelf.RECENT }
                        .forEach { config ->
                            val openAllAction: (() -> Unit)? = when (config.shelf) {
                                HomeShelf.DOWNLOADS -> { { openTabSection(LibraryTabId.DOWNLOADS) } }
                                HomeShelf.PLAYLISTS, HomeShelf.MULTI_SERVICE, HomeShelf.SPOTIFY_PLAYLISTS, HomeShelf.YOUTUBE_PLAYLISTS -> {
                                    { openTabSection(LibraryTabId.PLAYLISTS) }
                                }
                                HomeShelf.ALBUMS -> { { openTabSection(LibraryTabId.ALBUMS) } }
                                HomeShelf.ARTISTS -> { { openTabSection(LibraryTabId.ARTISTS) } }
                                HomeShelf.LOCAL_FILES -> { { openTabSection(LibraryTabId.LOCAL) } }
                                else -> null
                            }
                            val shelfTitle = when (config.shelf) {
                                HomeShelf.DOWNLOADS -> downloadsTitle
                                HomeShelf.PLAYLISTS -> playlistsTitle
                                HomeShelf.ALBUMS -> albumsTitle
                                HomeShelf.ARTISTS -> artistsTitle
                                else -> shelfTitles[config.shelf].orEmpty()
                            }
                            val shelfItems = when (config.shelf) {
                                HomeShelf.PINS -> pinOverflow
                                HomeShelf.DOWNLOADS -> completedDownloads
                                HomeShelf.PLAYLISTS -> multiServicePlaylists + youTubePlaylists + content?.playlists.orEmpty()
                                HomeShelf.MULTI_SERVICE -> multiServicePlaylists
                                HomeShelf.SPOTIFY_PLAYLISTS -> content?.playlists.orEmpty()
                                HomeShelf.YOUTUBE_PLAYLISTS -> youTubePlaylists
                                HomeShelf.ALBUMS -> content?.albums.orEmpty()
                                HomeShelf.ARTISTS -> content?.artists.orEmpty()
                                HomeShelf.LOCAL_FILES -> localTracks
                                HomeShelf.LIKED, HomeShelf.RECENT -> emptyList()
                            }.take(config.count)

                            if (config.shelf == HomeShelf.LIKED) {
                                val likedCount = content?.savedTrackCount ?: 0
                                if (likedCount > 0) {
                                    item(key = "listen_liked_vault", contentType = "liked_vault") {
                                        ListenLikedVaultCard(
                                            count = likedCount,
                                            previewArtworkUrl = likedArtworks.firstOrNull(),
                                            onOpen = { hostActions.openCollection(libraryFacade.likedSongsItem) },
                                            onPlay = {
                                                val first = content?.savedTracks?.firstOrNull()
                                                if (first == null) {
                                                    hostActions.openCollection(libraryFacade.likedSongsItem)
                                                } else {
                                                    playbackFacade.playSongs(
                                                        content.savedTracks.map { it.toSong() },
                                                        first.toSong(),
                                                        likedTitle,
                                                    )
                                                }
                                            },
                                            onLongClick = { hostActions.showMusicOptions(libraryFacade.likedSongsItem, null) },
                                            modifier = Modifier.padding(horizontal = spacing.pageGutter),
                                        )
                                    }
                                }
                            } else if (shelfItems.isNotEmpty()) {
                                renderModularShelf(
                                    shelfKey = "listen_shelf_${config.shelf.key}",
                                    title = shelfTitle.takeIf { config.showTitle },
                                    items = shelfItems,
                                    style = config.style,
                                    windowClass = windowClass,
                                    activeSongId = activeSongId,
                                    showSourceBadges = false,
                                    openAllLabel = showAllLabel,
                                    onOpenAll = openAllAction,
                                    onTrackClick = { item ->
                                        val shelfTracks = shelfItems.filter { it.kind == MusicKind.Track }
                                        if (shelfTracks.size > 1) {
                                            playbackFacade.playSongs(shelfTracks.map { it.toSong() }, item.toSong(), shelfTitle)
                                        } else {
                                            playbackFacade.playTrack(item)
                                        }
                                    },
                                    onCollectionClick = hostActions::openCollection,
                                    onLongClick = { item -> hostActions.showMusicOptions(item, null) },
                                )
                            }
                        }

                    // Live personalized YouTube Music shelves (rotated per session/refresh so songs and posters stay fresh)
                    val rotatedPersonalizedHome = lyraRotateItems(personalizedHome, dialRound + LyraListenRounds.initialSessionOffset)
                    rotatedPersonalizedHome.forEachIndexed { index, shelf ->
                        val itemsToRender = lyraRotateItems(shelf.items, dialRound + index).take(18)
                        val isTrackShelf = itemsToRender.all { it.kind == MusicKind.Track }
                        renderModularShelf(
                            shelfKey = "listen_yt_shelf_$index",
                            title = shelf.title,
                            items = if (isTrackShelf) itemsToRender.take(6) else itemsToRender,
                            style = if (isTrackShelf) ShelfStyle.LIST else ShelfStyle.CAROUSEL,
                            windowClass = windowClass,
                            activeSongId = activeSongId,
                            showSourceBadges = false,
                            openAllLabel = showAllLabel,
                            onOpenAll = null,
                            onTrackClick = { track -> libraryFacade.loadRadio(track, hostActions::openCollection) },
                            onCollectionClick = hostActions::openCollection,
                            onLongClick = { item -> hostActions.showMusicOptions(item, null) },
                        )
                    }

                    if (youTubeHome.personalizedLoadingMore) {
                        item(key = "listen_personalized_loading_more", contentType = "loading_row") {
                            LyraRowSkeleton()
                        }
                    }

                    if (youTubeHome.personalizedError != null && personalizedHome.isEmpty()) {
                        item(key = "listen_personalized_error", contentType = "error_card") {
                            LyraErrorState(
                                title = stringResource(R.string.home_personalized_feed_title),
                                message = youTubeHome.personalizedError.orEmpty(),
                                onRetry = { libraryFacade.refreshHomeCategories(force = true) },
                                retryLabel = stringResource(R.string.lyra_retry),
                                modifier = Modifier.padding(horizontal = spacing.pageGutter),
                            )
                        }
                    }

                    if (library.error != null && content == null) {
                        item(key = "listen_library_error", contentType = "error_card") {
                            LyraErrorState(
                                title = stringResource(R.string.lyra_library_error_title),
                                message = library.error.orEmpty(),
                                onRetry = libraryFacade::refreshLibrary,
                                retryLabel = stringResource(R.string.lyra_retry),
                                modifier = Modifier.padding(horizontal = spacing.pageGutter),
                            )
                        }
                    }

                    if (!hasAnyRealContent && library.error == null && !servicesBusy) {
                        item(key = "listen_empty", contentType = "empty_state") {
                            LyraEmptyState(
                                title = stringResource(R.string.lyra_empty_home_title),
                                message = stringResource(R.string.lyra_empty_home_body),
                                icon = LyraIcons.Waveform,
                                actionLabel = stringResource(R.string.lyra_listen_empty_action),
                                onAction = { hostActions.openTab(LyraTab.SEARCH.route) },
                            )
                        }
                    }
                }
                }
            }
        }
    }

    if (showReorderPins) {
        LyraPinsReorderSheet(
            pins = pins,
            onMovePin = libraryFacade::movePin,
            onUnpin = libraryFacade::togglePin,
            onDismiss = { showReorderPins = false },
        )
    }
    if (showReorderArtists) {
        LyraArtistsRotationSheet(
            artists = artistRotation,
            pinnedIds = pins.filter { it.kind == MusicKind.Artist }.mapTo(HashSet(), Music::id),
            encodedOrder = settings.homeArtistDialOrder,
            onSaveOrder = { newOrder ->
                accountFacade.updateSettings { it.copy(homeArtistDialOrder = newOrder) }
            },
            onTogglePin = libraryFacade::togglePin,
            onDismiss = { showReorderArtists = false },
        )
    }
}

@Composable
private fun ListenCategoryStrip(
    chips: List<YouTubeHomeChip>,
    selected: YouTubeHomeChip?,
    onSelectChip: (YouTubeHomeChip) -> Unit,
    onClearChip: () -> Unit,
) {
    val spacing = LyraTheme.spacing
    LazyRow(
        contentPadding = PaddingValues(horizontal = spacing.pageGutter),
        horizontalArrangement = Arrangement.spacedBy(spacing.space2),
    ) {
        item(key = "listen_chip_all", contentType = "chip") {
            LyraChip(
                label = stringResource(R.string.lyra_listen_all_filter),
                selected = selected == null,
                onClick = onClearChip,
            )
        }
        items(chips, key = { "listen_chip_${it.params}" }, contentType = { "chip" }) { chip ->
            LyraChip(
                label = chip.title,
                selected = selected?.params == chip.params,
                onClick = { onSelectChip(chip) },
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ListenHeroStudioCard(
    highlight: LyraListenHeroHighlight,
    posterUrl: String?,
    sceneryResId: Int,
    showSurpriseAction: Boolean,
    onPrimaryClick: () -> Unit,
    onSurpriseClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    val spacing = LyraTheme.spacing

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(144.dp)
            .clip(LyraShapes.Card)
            .border(spacing.hairline, colors.hairline, LyraShapes.Card)
            .combinedClickable(
                role = Role.Button,
                onClick = onPrimaryClick,
                onLongClick = onLongClick,
            ),
    ) {
        if (!posterUrl.isNullOrBlank()) {
            LyraCoverBox(
                imageModel = posterUrl,
                contentDescription = highlight.title,
                modifier = Modifier.fillMaxSize(),
                shape = LyraShapes.Card,
                targetSize = Size(960, 420),
            )
        } else {
            Image(
                painter = painterResource(sceneryResId),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0f to Color.Transparent,
                        0.3f to Color.Black.copy(alpha = 0.12f),
                        1f to Color.Black.copy(alpha = 0.78f),
                    ),
                ),
        )
        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth(0.78f)
                .padding(start = spacing.space3, end = spacing.space2, bottom = spacing.space3),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = highlight.title,
                style = typography.titleCard,
                fontWeight = FontWeight.Bold,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (highlight.subtitle.isNotBlank()) {
                Text(
                    text = highlight.subtitle,
                    style = typography.bodySecondary,
                    color = Color.White.copy(alpha = 0.9f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (showSurpriseAction) {
            LyraIconButton(
                icon = LyraIcons.Radio,
                contentDescription = stringResource(R.string.home_speed_dial_lucky),
                onClick = onSurpriseClick,
                containerColor = Color.Black.copy(alpha = 0.34f),
                contentColor = Color.White,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(spacing.space2),
            )
        }
        Box(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(spacing.space3)
                .size(38.dp)
                .clip(CircleShape)
                .background(Color.White),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = LyraIcons.Play,
                contentDescription = null,
                tint = Color(0xFF171717),
                modifier = Modifier.size(19.dp),
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ListenLikedVaultCard(
    count: Int,
    previewArtworkUrl: String?,
    onOpen: () -> Unit,
    onPlay: () -> Unit,
    onLongClick: () -> Unit,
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
                onClick = onOpen,
                onLongClick = onLongClick,
            ),
        containerColor = colors.surfaceLow,
        borderColor = colors.hairline,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = spacing.space3, vertical = spacing.space2),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing.space3),
        ) {
            Box(
                modifier = Modifier
                    .size(46.dp)
                    .clip(LyraShapes.ArtworkSmall)
                    .background(colors.surface)
                    .border(spacing.hairline, colors.hairline, LyraShapes.ArtworkSmall),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = LyraIcons.Favorite,
                    contentDescription = null,
                    tint = colors.highlight,
                    modifier = Modifier.size(22.dp),
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.liked_title),
                    style = typography.titleCard,
                    color = colors.primaryText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = formatSongCount(count).uppercase(),
                    style = typography.studioLabel,
                    color = colors.secondaryText,
                    maxLines = 1,
                )
            }
            LyraIconButton(
                icon = LyraIcons.Play,
                contentDescription = stringResource(R.string.liked_play),
                onClick = onPlay,
                containerColor = colors.interactiveAccent,
                contentColor = colors.onInteractiveAccent,
            )
        }
    }
}

@Composable
private fun ListenArtistRotationStrip(
    artists: List<Music>,
    detailsFlow: kotlinx.coroutines.flow.StateFlow<Map<String, app.lyra.music.DetailUi>>,
    onArtistMissingArt: (Music) -> Unit,
    onArtistClick: (Music) -> Unit,
    onArtistLongClick: (Music) -> Unit,
) {
    val spacing = LyraTheme.spacing
    // Leaf-isolated observer looking up only photos for artists lacking direct URLs.
    val artistIds = remember(artists) { artists.filter { it.imageUrl.isNullOrBlank() }.map { it.id } }
    val resolvedPhotos by remember(artistIds, detailsFlow) {
        detailsFlow.map { detailsMap ->
            buildMap {
                artistIds.forEach { id ->
                    detailsMap[id]?.content?.item?.imageUrl?.takeIf { it.isNotBlank() }?.let { url ->
                        put(id, url)
                    }
                }
            }
        }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = emptyMap())

    LazyRow(
        contentPadding = PaddingValues(horizontal = spacing.pageGutter),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        items(artists, key = { "artist_rot_${it.id}" }, contentType = { "artist_card" }) { artist ->
            val artwork = artist.imageUrl?.takeIf { it.isNotBlank() } ?: resolvedPhotos[artist.id]
            LaunchedEffect(artist.id, artwork) {
                if (artwork == null) onArtistMissingArt(artist)
            }
            LyraCollectionCard(
                item = artist,
                artworkOverride = artwork,
                subtitleOverride = artist.subtitle.ifBlank { stringResource(R.string.common_artist) },
                onClick = { onArtistClick(artist) },
                onLongClick = { onArtistLongClick(artist) },
                modifier = Modifier.width(108.dp),
            )
        }
    }
}

private fun LazyListScope.renderModularShelf(
    shelfKey: String,
    title: String?,
    items: List<Music>,
    style: ShelfStyle,
    windowClass: LyraWindowClass,
    activeSongId: String?,
    showSourceBadges: Boolean,
    openAllLabel: String,
    onOpenAll: (() -> Unit)?,
    onTrackClick: (Music) -> Unit,
    onCollectionClick: (Music) -> Unit,
    onLongClick: (Music) -> Unit,
) {
    if (items.isEmpty()) return
    if (title != null) {
        item(key = "${shelfKey}_header", contentType = "section_header") {
            LyraSectionHeader(
                title = title,
                seeAllLabel = openAllLabel,
                onSeeAllClick = onOpenAll,
            )
        }
    }
    when (style) {
        ShelfStyle.LIST -> {
            items(
                items = items,
                key = { "${shelfKey}_row_${it.id}" },
                contentType = { if (it.kind == MusicKind.Track) "track_row" else "media_row" },
            ) { item ->
                if (item.kind == MusicKind.Track) {
                    val trackSong = remember(item) { item.toSong() }
                    LyraTrackRow(
                        title = item.title,
                        subtitle = item.subtitle.ifBlank { item.album },
                        artworkModel = item.imageUrl,
                        trailingTimeLabel = lyraFormatDurationCompact(item.durationMs),
                        badgeText = null,
                        isPlaying = activeSongId == item.id,
                        swipeSong = trackSong,
                        onClick = { onTrackClick(item) },
                        onLongClick = { onLongClick(item) },
                        onMoreClick = { onLongClick(item) },
                    )
                } else {
                    LyraMediaRow(
                        title = item.title,
                        subtitle = item.subtitle.ifBlank { item.kind.label },
                        artworkModel = item.imageUrl,
                        isArtist = item.kind == MusicKind.Artist,
                        badgeText = null,
                        onClick = { onCollectionClick(item) },
                        onLongClick = { onLongClick(item) },
                        onMoreClick = { onLongClick(item) },
                    )
                }
            }
        }
        ShelfStyle.GRID, ShelfStyle.PILLS -> {
            val cols = when (windowClass) {
                LyraWindowClass.COMPACT -> 2
                LyraWindowClass.MEDIUM -> 3
                LyraWindowClass.EXPANDED -> 4
            }
            val chunkedRows = items.chunked(cols)
            itemsIndexed(
                items = chunkedRows,
                key = { rowIndex, row -> "${shelfKey}_grid_${rowIndex}_${row.first().id}" },
                contentType = { _, _ -> "grid_row" },
            ) { _, row ->
                val spacing = LyraTheme.spacing
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = spacing.pageGutter),
                    horizontalArrangement = Arrangement.spacedBy(spacing.space3),
                ) {
                    row.forEach { item ->
                        LyraCollectionCard(
                            item = item,
                            badgeLabel = null,
                            onClick = { if (item.kind == MusicKind.Track) onTrackClick(item) else onCollectionClick(item) },
                            onLongClick = { onLongClick(item) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    repeat(cols - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
        ShelfStyle.CAROUSEL, ShelfStyle.LARGE, ShelfStyle.COLLAGE, ShelfStyle.CARD -> {
            val cardWidth = if (style == ShelfStyle.LARGE) 140.dp else 108.dp
            item(key = "${shelfKey}_carousel", contentType = "carousel") {
                val spacing = LyraTheme.spacing
                LazyRow(
                    contentPadding = PaddingValues(horizontal = spacing.pageGutter),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(
                        items = items,
                        key = { "${shelfKey}_c_${it.id}" },
                        contentType = { it.kind },
                    ) { item ->
                        LyraCollectionCard(
                            item = item,
                            badgeLabel = null,
                            onClick = { if (item.kind == MusicKind.Track) onTrackClick(item) else onCollectionClick(item) },
                            onLongClick = { onLongClick(item) },
                            modifier = Modifier.width(cardWidth),
                        )
                    }
                }
            }
        }
    }
}

private fun LazyListScope.renderCategoryFeed(
    selectedChip: YouTubeHomeChip,
    shelves: List<YouTubeHomeShelf>,
    loading: Boolean,
    loadingMore: Boolean,
    error: String?,
    activeSongId: String?,
    showSourceBadges: Boolean,
    windowClass: LyraWindowClass,
    onRetry: () -> Unit,
    onTrackClick: (Music) -> Unit,
    onTrackMore: (Music) -> Unit,
    onCollectionClick: (Music) -> Unit,
    onCollectionLongClick: (Music) -> Unit,
) {
    if (loading && shelves.isEmpty()) {
        item(key = "cat_loading", contentType = "skeleton") {
            Column(verticalArrangement = Arrangement.spacedBy(LyraTheme.spacing.space2)) {
                LyraRowSkeleton()
                LyraRowSkeleton()
                LyraRowSkeleton()
            }
        }
        return
    }
    if (error != null && shelves.isEmpty()) {
        item(key = "cat_error", contentType = "error_card") {
            LyraErrorState(
                title = selectedChip.title,
                message = error,
                onRetry = onRetry,
                retryLabel = stringResource(R.string.lyra_retry),
                modifier = Modifier.padding(horizontal = LyraTheme.spacing.pageGutter),
            )
        }
        return
    }
    if (!loading && error == null && shelves.isEmpty()) {
        item(key = "cat_empty", contentType = "empty_state") {
            LyraEmptyState(
                title = selectedChip.title,
                message = stringResource(R.string.home_category_empty),
                icon = LyraIcons.MusicNote,
                actionLabel = stringResource(R.string.lyra_retry),
                onAction = onRetry,
            )
        }
        return
    }
    shelves.forEachIndexed { index, shelf ->
        val items = shelf.items.take(20)
        val tracksOnly = items.all { it.kind == MusicKind.Track }
        renderModularShelf(
            shelfKey = "cat_${selectedChip.params}_$index",
            title = shelf.title,
            items = items,
            style = if (tracksOnly) ShelfStyle.LIST else ShelfStyle.CAROUSEL,
            windowClass = windowClass,
            activeSongId = activeSongId,
            showSourceBadges = showSourceBadges,
            openAllLabel = "",
            onOpenAll = null,
            onTrackClick = onTrackClick,
            onCollectionClick = onCollectionClick,
            onLongClick = { item ->
                if (item.kind == MusicKind.Track) onTrackMore(item) else onCollectionLongClick(item)
            },
        )
    }
    if (loadingMore) {
        item(key = "cat_loading_more", contentType = "loading_row") {
            LyraRowSkeleton()
        }
    }
}
