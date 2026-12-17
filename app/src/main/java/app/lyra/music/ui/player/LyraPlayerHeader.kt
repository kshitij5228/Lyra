package app.lyra.music.ui.player

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lyra.music.R
import app.lyra.music.ui.components.LyraArtworkFrame
import app.lyra.music.ui.components.LyraBadge
import app.lyra.music.ui.components.LyraBadgeTone
import app.lyra.music.ui.components.LyraCard
import app.lyra.music.ui.components.LyraIconButton
import app.lyra.music.ui.theme.LyraIcons
import app.lyra.music.ui.theme.LyraShapes
import app.lyra.music.ui.theme.LyraTheme

@Composable
internal fun LyraPlayerDeckHeader(
    sourceTitle: String,
    activeTimerDisplay: String?,
    onCollapse: () -> Unit,
    onDownloadClick: () -> Unit,
    onMoreClick: () -> Unit,
    modifier: Modifier = Modifier,
    showMenuButton: Boolean = true,
    onSourceClick: (() -> Unit)? = null,
    onTimerClick: (() -> Unit)? = null,
) {
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    val spacing = LyraTheme.spacing

    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = spacing.minTouchTarget)
            .padding(horizontal = spacing.space2),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LyraIconButton(
            icon = LyraIcons.ChevronDown,
            contentDescription = stringResource(R.string.player_cd_collapse),
            onClick = onCollapse,
            contentColor = colors.primaryText,
            iconSize = 24.dp,
            visualSize = 44.dp,
        )

        Column(
            modifier = Modifier
                .weight(1f)
                .clip(LyraShapes.Control)
                .then(if (onSourceClick != null) Modifier.clickable(onClick = onSourceClick) else Modifier)
                .padding(horizontal = spacing.space2, vertical = spacing.space1),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = stringResource(R.string.lyra_player_playing_from),
                style = typography.studioLabel.copy(
                    letterSpacing = 1.2.sp,
                ),
                color = colors.secondaryText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )
            Text(
                text = sourceTitle.ifBlank { stringResource(R.string.queue_source_fallback_label) },
                style = typography.titleCompact.copy(
                    fontWeight = FontWeight.SemiBold,
                ),
                color = colors.primaryText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing.space1),
        ) {
            if (!activeTimerDisplay.isNullOrBlank()) {
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .then(if (onTimerClick != null) Modifier.clickable(onClick = onTimerClick) else Modifier),
                ) {
                    LyraBadge(
                        text = activeTimerDisplay,
                        tone = LyraBadgeTone.IrisTonal,
                        icon = LyraIcons.Timer,
                    )
                }
            }
            LyraIconButton(
                icon = LyraIcons.Download,
                contentDescription = stringResource(R.string.download_action),
                onClick = onDownloadClick,
                contentColor = colors.primaryText,
                iconSize = 22.dp,
                visualSize = 44.dp,
            )
            if (showMenuButton) {
                LyraIconButton(
                    icon = LyraIcons.MoreVert,
                    contentDescription = stringResource(R.string.player_cd_more_options),
                    onClick = onMoreClick,
                    contentColor = colors.primaryText,
                    iconSize = 22.dp,
                    visualSize = 44.dp,
                )
            }
        }
    }
}

@Composable
internal fun LyraPlayerSubHeader(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    backContentDescription: String = stringResource(R.string.common_back),
    trailingContent: @Composable RowScope.() -> Unit = {},
) {
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    val spacing = LyraTheme.spacing

    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 54.dp)
            .padding(horizontal = spacing.space2, vertical = spacing.space1),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LyraIconButton(
            icon = LyraIcons.Back,
            contentDescription = backContentDescription,
            onClick = onBack,
            contentColor = colors.primaryText,
            iconSize = 22.dp,
            visualSize = 44.dp,
        )
        Spacer(modifier = Modifier.width(spacing.space1))
        Text(
            text = title,
            style = typography.subHeaderTitle,
            color = colors.primaryText,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing.space1),
            content = trailingContent,
        )
    }
}

@Composable
internal fun LyraPlayerMiniTrackCard(
    title: String,
    artist: String,
    artworkModel: Any?,
    modifier: Modifier = Modifier,
    trailing: @Composable (() -> Unit)? = null,
    onClick: (() -> Unit)? = null,
) {
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    val spacing = LyraTheme.spacing

    LyraCard(
        modifier = modifier.fillMaxWidth(),
        shape = LyraShapes.Card,
        containerColor = colors.surfaceLow,
        borderColor = colors.hairline,
        showHairline = true,
        onClick = onClick,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = spacing.space3, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing.space3),
        ) {
            LyraArtworkFrame(
                imageModel = artworkModel,
                contentDescription = stringResource(R.string.common_album_art_for_title, title),
                size = 44.dp,
                shape = LyraShapes.ArtworkSmall,
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = title.ifBlank { stringResource(R.string.common_unknown_track) },
                    style = typography.titleCompact.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.primaryText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = artist.ifBlank { stringResource(R.string.common_unknown_artist) },
                    style = typography.bodySecondary,
                    color = colors.secondaryText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            trailing?.invoke()
        }
    }
}
