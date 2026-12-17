package app.lyra.music.ui.screens.detail

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import app.lyra.music.R
import app.lyra.music.data.Music
import app.lyra.music.data.youtube.YouTubePodcastShow
import app.lyra.music.ui.components.MiniPlayerHeight
import app.lyra.music.ui.state.LyraModelAccountAndSettingsFacade
import app.lyra.music.ui.state.LyraModelDiscoveryFacade
import app.lyra.music.ui.state.LyraModelLibraryFacade
import app.lyra.music.ui.state.PlayerViewModelPlaybackFacade
import app.lyra.music.ui.components.MusicOptionsHost
import app.lyra.music.ui.components.LyraArtworkFrame
import app.lyra.music.ui.components.LyraCard
import app.lyra.music.ui.components.LyraCoverBox
import app.lyra.music.ui.components.LyraErrorState
import app.lyra.music.ui.components.LyraIconButton
import app.lyra.music.ui.components.LyraPageScaffold
import app.lyra.music.ui.components.LyraRowSkeleton
import app.lyra.music.ui.components.LyraSearchField
import app.lyra.music.ui.theme.LyraIcons
import app.lyra.music.ui.theme.LyraShapes
import app.lyra.music.ui.theme.LyraTheme
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive

/**
 * Podcast show detail destination showing cover header, show notes, episode search,
 * and playable episodes styled with LYRA tokens.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun PodcastDetailScreen(
    discoveryFacade: LyraModelDiscoveryFacade,
    libraryFacade: LyraModelLibraryFacade,
    playbackFacade: PlayerViewModelPlaybackFacade,
    accountFacade: LyraModelAccountAndSettingsFacade,
    navController: NavHostController,
    browseId: String,
) {
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    val spacing = LyraTheme.spacing

    var podcast by remember(browseId) { mutableStateOf<YouTubePodcastShow?>(null) }
    var episodeQuery by rememberSaveable(browseId) { mutableStateOf("") }
    var error by remember(browseId) { mutableStateOf<String?>(null) }
    var loading by remember(browseId) { mutableStateOf(false) }
    var refreshing by remember { mutableStateOf(false) }
    var retry by rememberSaveable(browseId) { mutableIntStateOf(0) }
    var optionsFor by remember { mutableStateOf<Music?>(null) }

    LaunchedEffect(browseId, retry) {
        if (podcast == null) loading = true else refreshing = true
        error = null
        try {
            podcast = discoveryFacade.loadPodcastShow(browseId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            error = failure.message ?: "This podcast could not be loaded."
        } finally {
            if (currentCoroutineContext().isActive) {
                loading = false
                refreshing = false
            }
        }
    }

    val visibleEpisodes = remember(podcast?.episodes, podcast?.item?.title, podcast?.item?.imageUrl, episodeQuery) {
        val term = episodeQuery.trim().lowercase(Locale.ROOT)
        val show = podcast?.item
        podcast?.episodes.orEmpty().map { episode ->
            val episodeArtist = episode.subtitle.takeUnless {
                it.isBlank() || it.equals("Unknown Artist", ignoreCase = true) ||
                    it.equals("Episode", ignoreCase = true) || it.equals("Podcast", ignoreCase = true)
            } ?: show?.title.orEmpty()
            episode.copy(
                subtitle = episodeArtist,
                album = episode.album.ifBlank { show?.title.orEmpty() },
            )
        }.filter { episode ->
            term.isEmpty() || episode.title.lowercase(Locale.ROOT).contains(term)
        }
    }

    LyraPageScaffold(
        title = podcast?.item?.title ?: stringResource(R.string.podcasts_title),
        onBack = { navController.navigateUp() },
    ) { innerPadding ->
        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = { retry += 1 },
            modifier = Modifier
                .fillMaxSize()
                .padding(top = innerPadding.calculateTopPadding()),
        ) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = spacing.pageGutter,
                    end = spacing.pageGutter,
                    top = spacing.space3,
                    bottom = 38.dp + MiniPlayerHeight,
                ),
                verticalArrangement = Arrangement.spacedBy(spacing.space4),
            ) {
                podcast?.let { show ->
                    item(key = "podcast_info") {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(spacing.space4),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            LyraArtworkFrame(
                                imageModel = show.item.imageUrl,
                                contentDescription = show.item.title,
                                size = 104.dp,
                                shape = LyraShapes.ArtworkCard,
                            )
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(spacing.space1),
                            ) {
                                Text(
                                    text = show.item.title,
                                    style = typography.headlineSection,
                                    fontWeight = FontWeight.Bold,
                                    color = colors.primaryText,
                                )
                                Text(
                                    text = show.item.subtitle,
                                    style = typography.bodySecondary,
                                    color = colors.secondaryText,
                                    maxLines = 3,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                    item(key = "podcast_episodes_title") {
                        Text(
                            text = stringResource(R.string.podcasts_episodes),
                            style = typography.headlineSection,
                            color = colors.primaryText,
                        )
                    }
                    item(key = "podcast_episode_search") {
                        LyraSearchField(
                            query = episodeQuery,
                            onQueryChange = { episodeQuery = it },
                            placeholder = stringResource(R.string.podcasts_search_episode_hint),
                        )
                    }
                    itemsIndexed(
                        items = visibleEpisodes,
                        key = { index, item -> "${item.id}:$index" },
                        contentType = { _, _ -> "podcast_episode" },
                    ) { _, episode ->
                        LyraPodcastEpisodeRow(
                            episode = episode,
                            onClick = { playbackFacade.playItem(episode) },
                            onLongPress = { optionsFor = episode },
                        )
                    }
                    if (show.episodes.isEmpty() && !loading) {
                        item(key = "podcast_no_episodes") {
                            Text(
                                text = stringResource(R.string.podcasts_no_episodes),
                                style = typography.bodySecondary,
                                color = colors.secondaryText,
                            )
                        }
                    } else if (show.episodes.isNotEmpty() && visibleEpisodes.isEmpty()) {
                        item(key = "podcast_no_episode_matches") {
                            Text(
                                text = stringResource(R.string.podcasts_no_episode_matches),
                                style = typography.bodySecondary,
                                color = colors.secondaryText,
                            )
                        }
                    }
                }
                if (loading && podcast == null) {
                    items(4, key = { "podcast_sk_$it" }) {
                        LyraRowSkeleton()
                    }
                }
                if (error != null && podcast == null) {
                    item(key = "podcast_error") {
                        LyraErrorState(
                            title = stringResource(R.string.podcasts_load_error_title),
                            message = error.orEmpty(),
                            retryLabel = stringResource(R.string.podcasts_retry),
                            onRetry = { retry += 1 },
                        )
                    }
                }
            }
        }
    }
    MusicOptionsHost(
        playbackFacade = playbackFacade,
        libraryFacade = libraryFacade,
        accountFacade = accountFacade,
        navController = navController,
        selected = optionsFor,
    ) { optionsFor = null }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun LyraPodcastEpisodeRow(
    episode: Music,
    onClick: () -> Unit,
    onLongPress: () -> Unit,
) {
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    val spacing = LyraTheme.spacing

    LyraCard(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(
                role = Role.Button,
                onClick = onClick,
                onLongClick = onLongPress,
            )
            .semantics {
                contentDescription = "${episode.title}, ${episode.subtitle}"
                role = Role.Button
            },
        shape = LyraShapes.Card,
        containerColor = colors.surfaceLow,
    ) {
        Row(
            modifier = Modifier.padding(spacing.space3),
            horizontalArrangement = Arrangement.spacedBy(spacing.space3),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LyraCoverBox(
                imageModel = episode.imageUrl,
                contentDescription = null,
                shape = LyraShapes.ArtworkSmall,
                modifier = Modifier
                    .width(108.dp)
                    .aspectRatio(16f / 9f),
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = episode.title,
                    style = typography.titleCompact,
                    color = colors.primaryText,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = episode.subtitle,
                    style = typography.bodySecondary,
                    color = colors.secondaryText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (episode.note.isNotBlank()) {
                    Text(
                        text = episode.note,
                        style = typography.studioTimecode,
                        color = colors.tertiaryText,
                    )
                }
            }
            LyraIconButton(
                icon = LyraIcons.Play,
                contentDescription = stringResource(R.string.podcasts_play_episode),
                onClick = onClick,
                containerColor = colors.tonalAccentContainer,
                contentColor = colors.highlight,
            )
        }
    }
}
