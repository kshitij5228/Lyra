package app.lyra.music.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.lyra.music.data.model.Song
import app.lyra.music.ui.theme.LyraIcons
import app.lyra.music.ui.theme.LyraMotion
import app.lyra.music.ui.theme.LyraShapes
import app.lyra.music.ui.theme.LyraTheme

/**
 * Outlined matte search field (`52dp` height) adhering to editorial paper/obsidian styling.
 * Clearly highlights active focus without floating pills or blur overlays.
 */
@Composable
fun LyraSearchField(
    query: String,
    onQueryChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    onSearch: (String) -> Unit = {},
    clearDescription: String = "Clear search",
    searchIconDescription: String? = null,
    onVoiceClick: (() -> Unit)? = null,
    voiceDescription: String = "Voice search",
    enabled: Boolean = true,
) {
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    val spacing = LyraTheme.spacing
    var focused by remember { mutableStateOf(false) }

    val borderColor = if (focused) colors.interactiveAccent else colors.hairline
    val borderWidth = if (focused) 1.5.dp else spacing.hairline

    BasicTextField(
        value = query,
        onValueChange = onQueryChange,
        enabled = enabled,
        singleLine = true,
        textStyle = typography.bodySecondary.copy(color = colors.primaryText),
        cursorBrush = SolidColor(colors.interactiveAccent),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { onSearch(query) }),
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = spacing.minTouchTarget)
            .onFocusChanged { focused = it.isFocused },
        decorationBox = { innerField ->
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = spacing.minTouchTarget),
                contentAlignment = Alignment.CenterStart,
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 42.dp)
                        .clip(LyraShapes.Control)
                        .background(colors.surfaceLow)
                        .border(borderWidth, borderColor, LyraShapes.Control)
                        .padding(start = spacing.space3, end = spacing.space1),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(spacing.space2),
                ) {
                    Icon(
                        imageVector = LyraIcons.Search,
                        contentDescription = searchIconDescription,
                        tint = if (focused) colors.interactiveAccent else colors.secondaryText,
                        modifier = Modifier.size(spacing.iconMedium),
                    )
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .padding(vertical = 8.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        if (query.isEmpty()) {
                            Text(
                                text = placeholder,
                                style = typography.bodySecondary,
                                color = colors.secondaryText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        innerField()
                    }
                    if (query.isNotEmpty() && enabled) {
                        LyraIconButton(
                            icon = LyraIcons.ClearInput,
                            contentDescription = clearDescription,
                            onClick = { onQueryChange("") },
                            contentColor = colors.secondaryText,
                            iconSize = spacing.iconMedium,
                        )
                    } else if (onVoiceClick != null && enabled) {
                        LyraIconButton(
                            icon = LyraIcons.Mic,
                            contentDescription = voiceDescription,
                            onClick = onVoiceClick,
                            contentColor = colors.interactiveAccent,
                            iconSize = spacing.iconMedium,
                        )
                    }
                }
            }
        },
    )
}

/**
 * Standardized editorial track row used across Listen, Search, Shelf, Detail, History, and Queue.
 * Enforces `48dp` interactive hit areas, crisp active-track demarcation, and optional studio metadata.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun LyraTrackRow(
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    artworkModel: Any? = null,
    indexLabel: String? = null,
    trailingTimeLabel: String? = null,
    badgeText: String? = null,
    badgeTone: LyraBadgeTone = LyraBadgeTone.Neutral,
    isPlaying: Boolean = false,
    isDownloaded: Boolean = false,
    showArtwork: Boolean = true,
    onLongClick: (() -> Unit)? = null,
    onMoreClick: (() -> Unit)? = null,
    moreContentDescription: String = "Track options",
    swipeSong: Song? = null,
    onSwipeRemove: (() -> Unit)? = null,
    trailingSlot: @Composable RowScope.() -> Unit = {},
) {
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    val spacing = LyraTheme.spacing
    val compact = app.lyra.music.ui.components.LocalCompactLists.current
    val interactionSource = remember { MutableInteractionSource() }

    val rowBackground = when {
        isPlaying && LyraTheme.isMidnight -> colors.tonalAccentContainer.copy(alpha = 0.55f)
        isPlaying -> colors.tonalAccentContainer.copy(alpha = 0.55f).compositeOver(colors.canvas)
        LyraTheme.isMidnight -> Color.Transparent
        else -> colors.canvas
    }
    val minRowHeight = if (compact) 46.dp else 62.dp
    val artworkSize = if (compact) 36.dp else spacing.artList
    val rowVerticalPad = if (compact) 2.dp else 7.dp

    val rowContent: @Composable (Modifier) -> Unit = { rowModifier ->
        Row(
            modifier = rowModifier
                .fillMaxWidth()
                .heightIn(min = minRowHeight)
                .background(rowBackground)
                .semantics { selected = isPlaying }
                .combinedClickable(
                    interactionSource = interactionSource,
                    role = Role.Button,
                    onClick = onClick,
                    onLongClick = onLongClick,
                )
                .padding(
                    start = spacing.pageGutter,
                    end = spacing.space1,
                    top = rowVerticalPad,
                    bottom = rowVerticalPad,
                ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (indexLabel != null) {
                Text(
                    text = indexLabel,
                    style = typography.studioTimecode,
                    fontWeight = if (isPlaying) FontWeight.Bold else FontWeight.Medium,
                    color = if (isPlaying) colors.interactiveAccent else colors.secondaryText,
                    modifier = Modifier.width(28.dp),
                )
            }
            if (showArtwork) {
                LyraArtworkFrame(
                    imageModel = artworkModel,
                    contentDescription = title,
                    size = artworkSize,
                    shape = LyraShapes.ArtworkSmall,
                    targetSize = SmartImageCompactListTargetSize,
                )
                Spacer(Modifier.width(spacing.space3))
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (isPlaying) {
                        Icon(
                            imageVector = LyraIcons.Waveform,
                            contentDescription = null,
                            tint = colors.interactiveAccent,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                    Text(
                        text = title,
                        style = typography.titleCard,
                        color = if (isPlaying) colors.interactiveAccent else colors.primaryText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (isDownloaded) {
                        Icon(
                            imageVector = LyraIcons.Downloaded,
                            contentDescription = null,
                            tint = colors.success,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                    Text(
                        text = subtitle,
                        style = typography.bodySecondary,
                        color = colors.secondaryText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (!badgeText.isNullOrBlank()) {
                        LyraBadge(text = badgeText, tone = badgeTone)
                    }
                }
            }
            if (!trailingTimeLabel.isNullOrBlank()) {
                Spacer(Modifier.width(spacing.space2))
                Text(
                    text = trailingTimeLabel,
                    style = typography.studioTimecode,
                    color = colors.secondaryText,
                )
            }
            trailingSlot()
            if (onMoreClick != null) {
                LyraIconButton(
                    icon = LyraIcons.MoreVert,
                    contentDescription = moreContentDescription,
                    onClick = onMoreClick,
                    contentColor = colors.secondaryText,
                    iconSize = spacing.iconMedium,
                )
            }
        }
    }

    if (swipeSong != null) {
        TrackSwipeBox(
            song = swipeSong,
            shape = LyraShapes.ArtworkSmall,
            modifier = modifier.fillMaxWidth(),
            onRemove = onSwipeRemove,
        ) {
            rowContent(Modifier)
        }
    } else {
        rowContent(modifier)
    }
}

/** Calibration of Material 3 Switch to LYRA Iris/Neutral palette. */
@Composable
fun LyraSwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val colors = LyraTheme.colors
    Switch(
        checked = checked,
        onCheckedChange = onCheckedChange,
        enabled = enabled,
        modifier = modifier,
        colors = SwitchDefaults.colors(
            checkedThumbColor = colors.onInteractiveAccent,
            checkedTrackColor = colors.interactiveAccent,
            checkedBorderColor = colors.interactiveAccent,
            uncheckedThumbColor = colors.secondaryText,
            uncheckedTrackColor = colors.surfaceHigh,
            uncheckedBorderColor = colors.outlineStrong,
            disabledCheckedThumbColor = colors.surfaceLowest,
            disabledCheckedTrackColor = colors.surfaceHighest,
            disabledUncheckedThumbColor = colors.tertiaryText,
            disabledUncheckedTrackColor = colors.surface,
        ),
    )
}

/** Accessible full-width switch row inside [LyraGroupedSection] or settings sheets. */
@Composable
fun LyraSwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    leadingIcon: ImageVector? = null,
    enabled: Boolean = true,
) {
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    val spacing = LyraTheme.spacing

    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .toggleable(
                value = checked,
                enabled = enabled,
                role = Role.Switch,
                onValueChange = onCheckedChange,
            )
            .padding(horizontal = spacing.space3, vertical = spacing.space2),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(spacing.space3),
    ) {
        if (leadingIcon != null) {
            Icon(
                imageVector = leadingIcon,
                contentDescription = null,
                tint = if (enabled) colors.secondaryText else colors.tertiaryText,
                modifier = Modifier.size(spacing.iconDefault),
            )
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                style = typography.titleCompact,
                color = if (enabled) colors.primaryText else colors.tertiaryText,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = typography.bodySecondary,
                    color = if (enabled) colors.secondaryText else colors.tertiaryText,
                )
            }
        }
        LyraSwitch(
            checked = checked,
            onCheckedChange = null,
            enabled = enabled,
        )
    }
}

/**
 * Standardized editorial media row for Albums, Artists, Playlists, Shows, and Recent Searches.
 * Uses bounded artwork frames, optional source/type telemetry badge, and `48dp` action targets.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun LyraMediaRow(
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    artworkModel: Any? = null,
    isArtist: Boolean = false,
    badgeText: String? = null,
    badgeTone: LyraBadgeTone = LyraBadgeTone.Neutral,
    trailingActionIcon: ImageVector? = null,
    trailingActionDescription: String? = null,
    onTrailingActionClick: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    onMoreClick: (() -> Unit)? = null,
    moreContentDescription: String = "More options",
) {
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    val spacing = LyraTheme.spacing
    val compact = app.lyra.music.ui.components.LocalCompactLists.current
    val interactionSource = remember { MutableInteractionSource() }
    val minRowHeight = if (compact) 46.dp else 62.dp
    val artworkSize = if (compact) 36.dp else spacing.artList
    val rowVerticalPad = if (compact) 2.dp else 7.dp

    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = minRowHeight)
            .background(if (LyraTheme.isMidnight) Color.Transparent else colors.canvas)
            .combinedClickable(
                interactionSource = interactionSource,
                role = Role.Button,
                onClick = onClick,
                onLongClick = onLongClick,
            )
            .padding(
                start = spacing.pageGutter,
                end = spacing.space1,
                top = rowVerticalPad,
                bottom = rowVerticalPad,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LyraArtworkFrame(
            imageModel = artworkModel,
            contentDescription = title,
            size = artworkSize,
            isArtist = isArtist,
            shape = if (isArtist) LyraShapes.ArtistCircle else LyraShapes.ArtworkSmall,
        )
        Spacer(Modifier.width(spacing.space3))
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                style = typography.titleCard,
                color = colors.primaryText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (subtitle.isNotBlank()) {
                    Text(
                        text = subtitle,
                        style = typography.bodySecondary,
                        color = colors.secondaryText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                }
                if (!badgeText.isNullOrBlank()) {
                    LyraBadge(text = badgeText, tone = badgeTone)
                }
            }
        }
        if (trailingActionIcon != null && onTrailingActionClick != null) {
            LyraIconButton(
                icon = trailingActionIcon,
                contentDescription = trailingActionDescription,
                onClick = onTrailingActionClick,
                containerColor = colors.surfaceLow,
                contentColor = colors.primaryText,
                iconSize = spacing.iconMedium,
            )
        }
        if (onMoreClick != null) {
            LyraIconButton(
                icon = LyraIcons.MoreVert,
                contentDescription = moreContentDescription,
                onClick = onMoreClick,
                contentColor = colors.secondaryText,
                iconSize = spacing.iconMedium,
            )
        }
    }
}
