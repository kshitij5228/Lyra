package app.lyra.music.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lyra.music.ui.theme.LyraIcons
import app.lyra.music.ui.theme.LyraShapes
import app.lyra.music.ui.theme.LyraTheme

enum class LyraBadgeTone {
    Neutral,
    IrisTonal,
    Success,
    Warning,
    Error,
}

/**
 * Compact architectural telemetry tag (`SPOTIFY`, `YTM`, `LOCAL`, `FLAC`, `LIVE`).
 * Supports an optional icon so status never relies on hue alone.
 */
@Composable
fun LyraBadge(
    text: String,
    modifier: Modifier = Modifier,
    tone: LyraBadgeTone = LyraBadgeTone.Neutral,
    icon: ImageVector? = null,
) {
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography

    val (container, content, border) = when (tone) {
        LyraBadgeTone.Neutral -> Triple(colors.surface, colors.secondaryText, colors.hairline)
        LyraBadgeTone.IrisTonal -> Triple(
            colors.tonalAccentContainer,
            colors.highlight,
            colors.hairline,
        )
        LyraBadgeTone.Success -> Triple(colors.successContainer, colors.success, colors.hairline)
        LyraBadgeTone.Warning -> Triple(colors.warningContainer, colors.warning, colors.hairline)
        LyraBadgeTone.Error -> Triple(colors.errorContainer, colors.error, colors.hairline)
    }

    Row(
        modifier = modifier
            .clip(LyraShapes.ArtworkSmall)
            .background(container)
            .border(LyraTheme.spacing.hairline, border, LyraShapes.ArtworkSmall)
            .padding(horizontal = 6.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = content,
                modifier = Modifier.size(11.dp),
            )
        }
        Text(
            text = text.uppercase(),
            style = typography.studioTelemetry,
            color = content,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** LYRA geometric wordmark paired with official LYRA glyph. */
@Composable
fun LyraWordmark(
    modifier: Modifier = Modifier,
    showMark: Boolean = true,
) {
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(LyraTheme.spacing.space2),
    ) {
        if (showMark) {
            Image(
                painter = painterResource(LyraIcons.BrandMarkRes),
                contentDescription = null,
                colorFilter = ColorFilter.tint(colors.interactiveAccent),
                modifier = Modifier.size(26.dp),
            )
        }
        Text(
            text = "LYRA",
            style = typography.headlineSection.copy(letterSpacing = 2.sp),
            fontWeight = FontWeight.SemiBold,
            color = colors.primaryText,
        )
    }
}

/**
 * Calm top header bar shared across primary studio tabs (`Listen`, `Discover`, `Search`, `Shelf`).
 * Places navigation utilities consistently on the trailing side (timer/jam slot, History, Settings).
 */
@Composable
fun LyraTopHeader(
    title: String,
    modifier: Modifier = Modifier,
    statusLabel: String? = null,
    onHistoryClick: (() -> Unit)? = null,
    historyContentDescription: String = "Listening history",
    onSettingsClick: (() -> Unit)? = null,
    settingsContentDescription: String = "Settings and accounts",
    auxiliarySlot: @Composable RowScope.() -> Unit = {},
) {
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    val spacing = LyraTheme.spacing

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = spacing.pageGutter, vertical = spacing.space2),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = typography.headlinePage,
                color = colors.primaryText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { heading() },
            )
            if (!statusLabel.isNullOrBlank()) {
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
            auxiliarySlot()
            if (onHistoryClick != null) {
                LyraIconButton(
                    icon = LyraIcons.History,
                    contentDescription = historyContentDescription,
                    onClick = onHistoryClick,
                )
            }
            if (onSettingsClick != null) {
                LyraIconButton(
                    icon = LyraIcons.SettingsOutline,
                    contentDescription = settingsContentDescription,
                    onClick = onSettingsClick,
                )
            }
        }
    }
}

/**
 * Section title row with optional studio monospace item count and `48dp` interactive "See all".
 */
@Composable
fun LyraSectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    itemCountLabel: String? = null,
    seeAllLabel: String = "See all",
    onSeeAllClick: (() -> Unit)? = null,
    contentPadding: PaddingValues = PaddingValues(horizontal = LyraTheme.spacing.pageGutter),
) {
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography

    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 38.dp)
            .padding(contentPadding)
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = typography.headlineSection,
                color = colors.primaryText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { heading() },
            )
            if (!itemCountLabel.isNullOrBlank()) {
                Text(
                    text = itemCountLabel.uppercase(),
                    style = typography.studioLabel,
                    color = colors.secondaryText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (onSeeAllClick != null) {
            Row(
                modifier = Modifier
                    .heightIn(min = LyraTheme.spacing.minTouchTarget)
                    .clip(LyraShapes.Control)
                    .clickable(role = Role.Button, onClick = onSeeAllClick)
                    .padding(horizontal = LyraTheme.spacing.space2),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = seeAllLabel,
                    style = typography.actionLabel,
                    color = colors.highlight,
                )
                Spacer(Modifier.width(2.dp))
                Icon(
                    imageVector = LyraIcons.ChevronRight,
                    contentDescription = null,
                    tint = colors.highlight,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}
