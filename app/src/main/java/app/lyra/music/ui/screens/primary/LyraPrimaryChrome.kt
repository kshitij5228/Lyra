package app.lyra.music.ui.screens.primary

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.size.Size
import androidx.compose.ui.graphics.Color
import app.lyra.music.R
import app.lyra.music.data.Music
import app.lyra.music.data.MusicKind
import app.lyra.music.data.model.Song
import app.lyra.music.data.youtube.YTM_PODCAST_PREFIX
import app.lyra.music.ui.navigation.Screen
import app.lyra.music.ui.state.LyraAccountStatusSnapshot
import app.lyra.music.ui.components.LyraBadge
import app.lyra.music.ui.components.LyraBadgeTone
import app.lyra.music.ui.components.LyraCard
import app.lyra.music.ui.components.LyraCoverBox
import app.lyra.music.ui.components.LyraIconButton
import app.lyra.music.ui.theme.LyraIcons
import app.lyra.music.ui.theme.LyraShapes
import app.lyra.music.ui.theme.LyraTheme
import kotlinx.coroutines.flow.StateFlow

/**
 * Navigation and shared modal bridge injected by the navigation host so primary screen
 * composables stay completely decoupled from `LyraModel`, `PlayerViewModel`, and legacy popups.
 */
@Stable
class LyraPrimaryHostActions(
    val openMusic: (Music) -> Unit,
    val openRoute: (String) -> Unit,
    val openTab: (String) -> Unit,
    val openPodcastShow: (String) -> Unit,
    val showTrackOptions: (song: Song, queueContext: List<Song>, queueName: String, onRemoveFromDial: (() -> Unit)?) -> Unit,
    val showMusicOptions: (item: Music, onRemoveFromDial: (() -> Unit)?) -> Unit,
    val openCreatePlaylist: (onCreated: (Music?) -> Unit) -> Unit,
    val openImportPlaylist: (onImported: (Music) -> Unit) -> Unit,
    val openHistory: () -> Unit = { openRoute(Screen.History.route) },
    val openSettings: () -> Unit = { openRoute(Screen.Settings.route) },
    val openAudioCache: () -> Unit = { openRoute(Screen.SettingsCategory.createRoute("audio_cache")) },
) {
    fun openCollection(item: Music) {
        if (item.id.startsWith(YTM_PODCAST_PREFIX)) {
            openPodcastShow(item.id.removePrefix(YTM_PODCAST_PREFIX))
        } else {
            openMusic(item)
        }
    }
}

/**
 * Centered max-width studio viewport keeping tablets balanced (`<= 1160dp`) while spanning
 * edge-to-edge on compact phones without wasted margins.
 */
@Composable
internal fun LyraStudioViewport(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val colors = LyraTheme.colors
    val spacing = LyraTheme.spacing

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(if (LyraTheme.isMidnight) Color.Transparent else colors.canvas),
        contentAlignment = Alignment.TopCenter,
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = spacing.contentMaxWidth),
        ) {
            content()
        }
    }
}

/**
 * Compact LYRA masthead shared across the primary studio screens. Keeps the brand, page title,
 * useful collection metadata, timer, History, and Settings in the same predictable positions.
 */
@Composable
internal fun LyraStudioTopBar(
    title: String,
    statusLabel: String,
    activeTimerFlow: StateFlow<String?>,
    onHistoryClick: () -> Unit,
    onSettingsClick: () -> Unit,
    modifier: Modifier = Modifier,
    topInsetPadding: androidx.compose.ui.unit.Dp? = null,
    applyStatusBarPadding: Boolean = true,
    onTimerClick: (() -> Unit)? = null,
) {
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    val spacing = LyraTheme.spacing

    val safeTopModifier = when {
        topInsetPadding != null && topInsetPadding > 0.dp -> Modifier.padding(top = topInsetPadding)
        applyStatusBarPadding -> Modifier.statusBarsPadding()
        else -> Modifier
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .then(safeTopModifier)
            .padding(horizontal = spacing.pageGutter, vertical = spacing.space2),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = "LYRA",
                style = typography.studioLabel,
                fontWeight = FontWeight.Bold,
                color = colors.primaryText,
                maxLines = 1,
            )
            Text(
                text = title,
                style = typography.headlinePage,
                color = colors.primaryText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { heading() },
            )
            val studioStatus = stringResource(R.string.lyra_status_studio)
            if (statusLabel.isNotBlank() && statusLabel != studioStatus) {
                Text(
                    text = statusLabel.uppercase(),
                    style = typography.studioLabel,
                    color = colors.secondaryText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing.space1),
        ) {
            TimerStatusPillSlot(activeTimerFlow = activeTimerFlow, onClick = onTimerClick)
            LyraIconButton(
                icon = LyraIcons.History,
                contentDescription = stringResource(R.string.lyra_cd_history),
                onClick = onHistoryClick,
            )
            LyraIconButton(
                icon = LyraIcons.SettingsOutline,
                contentDescription = stringResource(R.string.lyra_cd_settings_account),
                onClick = onSettingsClick,
            )
        }
    }
}

/** Leaf-isolated collector so second-level timer ticks never recompose parent screens. */
@Composable
private fun TimerStatusPillSlot(
    activeTimerFlow: StateFlow<String?>,
    onClick: (() -> Unit)?,
) {
    val activeTimer by activeTimerFlow.collectAsStateWithLifecycle()
    val display = activeTimer ?: return
    val colors = LyraTheme.colors
    val spacing = LyraTheme.spacing

    Surface(
        onClick = onClick ?: {},
        enabled = onClick != null,
        shape = LyraShapes.Control,
        color = colors.tonalAccentContainer,
        contentColor = colors.onTonalAccentContainer,
        border = BorderStroke(spacing.hairline, colors.irisAccent.copy(alpha = 0.4f)),
        modifier = if (onClick != null) {
            Modifier
                .minimumInteractiveComponentSize()
                .heightIn(min = 30.dp)
        } else {
            Modifier.heightIn(min = 28.dp)
        },
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(
                imageVector = LyraIcons.Timer,
                contentDescription = null,
                modifier = Modifier.size(14.dp),
            )
            Text(
                text = display,
                style = LyraTheme.typography.studioTimecode,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
        }
    }
}

/** Quiet matte notice bar used for offline mode or scoped info states without modal interruption. */
@Composable
internal fun LyraNoticeStrip(
    message: String,
    modifier: Modifier = Modifier,
    icon: androidx.compose.ui.graphics.vector.ImageVector = LyraIcons.CloudOff,
    tone: LyraBadgeTone = LyraBadgeTone.Warning,
) {
    val colors = LyraTheme.colors
    val spacing = LyraTheme.spacing
    val bg = when (tone) {
        LyraBadgeTone.Warning -> colors.warningContainer
        LyraBadgeTone.IrisTonal -> colors.tonalAccentContainer
        LyraBadgeTone.Success -> colors.successContainer
        LyraBadgeTone.Error -> colors.errorContainer
        LyraBadgeTone.Neutral -> colors.surfaceLow
    }
    val fg = when (tone) {
        LyraBadgeTone.Warning -> colors.warning
        LyraBadgeTone.IrisTonal -> colors.onTonalAccentContainer
        LyraBadgeTone.Success -> colors.success
        LyraBadgeTone.Error -> colors.error
        LyraBadgeTone.Neutral -> colors.secondaryText
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(LyraShapes.Control)
            .background(bg)
            .border(spacing.hairline, colors.hairline, LyraShapes.Control)
            .padding(horizontal = spacing.space3, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(spacing.space2),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = fg,
            modifier = Modifier.size(16.dp),
        )
        Text(
            text = message,
            style = LyraTheme.typography.bodySecondary,
            color = fg,
            modifier = Modifier.weight(1f),
        )
    }
}

/**
 * Architectural album/playlist/artist card used cleanly in Listen, Discover, and Shelf.
 * Zero blurred gradient overlays: frames artwork inside a crisp `1dp` hairline card with calm
 * metadata typography underneath.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun LyraCollectionCard(
    item: Music,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    artworkOverride: Any? = item.imageUrl,
    subtitleOverride: String? = null,
    badgeLabel: String? = null,
    badgeTone: LyraBadgeTone = LyraBadgeTone.Neutral,
    titleLines: Int = 1,
    aspectRatio: Float = 1f,
    onLongClick: (() -> Unit)? = null,
) {
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    val spacing = LyraTheme.spacing
    val isArtist = item.kind == MusicKind.Artist
    val align = if (isArtist) TextAlign.Center else TextAlign.Start
    val subtitle = subtitleOverride ?: item.subtitle.ifBlank { item.kind.label }
    val interactions = remember { MutableInteractionSource() }

    Column(
        modifier = modifier
            .clip(LyraShapes.ArtworkCard)
            .combinedClickable(
                interactionSource = interactions,
                role = Role.Button,
                onClick = onClick,
                onLongClick = onLongClick,
            )
            .padding(2.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        horizontalAlignment = if (isArtist) Alignment.CenterHorizontally else Alignment.Start,
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            LyraCoverBox(
                imageModel = artworkOverride,
                contentDescription = item.title,
                isArtist = isArtist,
                shape = if (isArtist) LyraShapes.ArtistCircle else LyraShapes.ArtworkCard,
                targetSize = Size(256, 256),
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(aspectRatio),
            )
            if (!badgeLabel.isNullOrBlank()) {
                LyraBadge(
                    text = badgeLabel,
                    tone = badgeTone,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(spacing.space2),
                )
            }
        }
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(2.dp),
            horizontalAlignment = if (isArtist) Alignment.CenterHorizontally else Alignment.Start,
        ) {
            Text(
                text = item.title,
                style = typography.titleCompact,
                color = colors.primaryText,
                maxLines = titleLines,
                overflow = TextOverflow.Ellipsis,
                textAlign = align,
            )
            if (subtitle.isNotBlank()) {
                Text(
                    text = subtitle,
                    style = typography.bodySecondary,
                    color = colors.secondaryText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = align,
                )
            }
        }
    }
}

@Composable
internal fun resolveAccountStatusString(accountStatus: LyraAccountStatusSnapshot): String =
    if (!accountStatus.isOnline) stringResource(R.string.lyra_status_offline) else ""
