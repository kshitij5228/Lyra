package app.lyra.music.ui.components.subcomps

import androidx.compose.ui.graphics.compositeOver
import androidx.compose.foundation.layout.offset
import androidx.compose.material3.IconButton
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp as lerpColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp as lerpDp
import coil.size.Size
import app.lyra.music.data.model.Song
import app.lyra.music.ui.components.AutoScrollingText
import app.lyra.music.ui.components.ShimmerBox
import androidx.compose.ui.res.stringResource
import app.lyra.music.R
import app.lyra.music.ui.components.SmartImage
import app.lyra.music.ui.components.TrackDownloadIndicator
import app.lyra.music.ui.theme.LyraIcons
import app.lyra.music.ui.theme.LyraMotion
import app.lyra.music.ui.theme.LyraShapes
import app.lyra.music.ui.theme.LyraTheme

/** Resolves the audio quality to show on a row; returns null while the setting is off. */
val LocalTrackQuality = androidx.compose.runtime.staticCompositionLocalOf<(Song) -> String?> { { null } }

@Immutable
private data class EnhancedSongAnimationTarget(
    val isHighlighted: Boolean = false,
    val isSelected: Boolean = false
)

private fun lerpFloat(start: Float, stop: Float, fraction: Float): Float {
    return start + (stop - start) * fraction
}

/**
 * Enhanced song list item with multi-selection support.
 * 
 * @param song The song to display
 * @param isPlaying Whether this song is currently playing
 * @param isCurrentSong Whether this is the current song in the queue (may be paused)
 * @param isLoading Whether to show loading shimmer state
 * @param showAlbumArt Whether to show the album art
 * @param albumArtSize Size of the album art thumbnail when shown
 * @param customShape Optional custom shape for the surface
 * @param isSelected Whether this item is selected in multi-selection mode
 * @param isSelectionMode Whether multi-selection mode is active
 * @param onLongPress Callback for long press gesture; without one, a long press opens the ⋮ menu
 * @param onMoreOptionsClick Callback for more options button
 * @param onClick Callback for tap gesture
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EnhancedSongListItem(
    modifier: Modifier = Modifier,
    song: Song,
    isPlaying: Boolean,
    isCurrentSong: Boolean = false,
    isLoading: Boolean = false,
    showAlbumArt: Boolean = true,
    albumArtSize: Dp = 50.dp,
    customShape: androidx.compose.ui.graphics.Shape? = null,
    containerColorOverride: Color? = null,
    isSelected: Boolean = false,
    selectionIndex: Int? = null,
    isSelectionMode: Boolean = false,
    showMoreOptionsButton: Boolean = true,
    /** Shows where the track comes from, when the source badges setting is on. */
    showSourceBadge: Boolean = false,
    /** Allows the swipe action "Remove from playlist" on this row. */
    onSwipeRemove: (() -> Unit)? = null,
    swipeEnabled: Boolean = true,
    /** Replaces the artist line, such as a play count on an artist page. */
    supportingText: String? = null,
    onLongPress: (() -> Unit)? = null,
    onMoreOptionsClick: (Song) -> Unit,
    onClick: () -> Unit
) {
    val longPress: () -> Unit = onLongPress ?: { onMoreOptionsClick(song) }
    val compact = app.lyra.music.ui.components.LocalCompactLists.current
    val albumArtSize = if (compact && albumArtSize == 50.dp) 38.dp else albumArtSize
    val rowPadding = if (compact) 6.dp else 8.dp
    val albumArtTargetSizePx = with(LocalDensity.current) { albumArtSize.roundToPx() }
    val isHighlighted = isCurrentSong && !isLoading
    val transition = updateTransition(
        targetState = EnhancedSongAnimationTarget(
            isHighlighted = isHighlighted,
            isSelected = isSelected
        ),
        label = "EnhancedSongListItemTransition"
    )

    // Share one transition across the item and derive the visual properties from a
    // couple of progress values instead of animating each color/radius independently.
    val highlightProgress by transition.animateFloat(
        transitionSpec = { LyraMotion.emphasisedSpec() },
        label = "highlightProgress"
    ) { state ->
        if (state.isHighlighted) 1f else 0f
    }
    val selectionVisualProgress by transition.animateFloat(
        transitionSpec = { LyraMotion.standardSpec() },
        label = "selectionVisualProgress"
    ) { state ->
        if (state.isSelected) 1f else 0f
    }
    val selectionScaleProgress by transition.animateFloat(
        transitionSpec = { LyraMotion.pressSpec() },
        label = "selectionScaleProgress"
    ) { state ->
        if (state.isSelected) 1f else 0f
    }

    val animatedCornerRadius = if (compact) 10.dp else 12.dp
    // Row artwork is small, so it takes the small artwork corner.
    val animatedAlbumCornerRadius = 6.dp
    val selectionScale = lerpFloat(1f, 0.98f, selectionScaleProgress)
    val selectionBorderWidth = lerpDp(0.dp, 1.5.dp, selectionVisualProgress)

    val surfaceShape = remember(animatedCornerRadius, customShape, isHighlighted) {
        if (customShape != null && !isHighlighted) {
            customShape
        } else {
            RoundedCornerShape(animatedCornerRadius)
        }
    }

    val albumShape = remember(animatedAlbumCornerRadius) {
        RoundedCornerShape(animatedAlbumCornerRadius)
    }

    val colors = MaterialTheme.colorScheme
    val lyraColors = LyraTheme.colors
    val spacing = LyraTheme.spacing
    val baseContainerColor = containerColorOverride ?: Color.Transparent
    val containerColor = lerpColor(
        baseContainerColor,
        lyraColors.primaryText.copy(alpha = 0.08f).compositeOver(colors.surface),
        selectionVisualProgress,
    )
    val contentColor = colors.onSurface
    val secondaryContentColor = colors.onSurfaceVariant

    val selectionBorderColor = lerpColor(colors.primary.copy(alpha = 0f), colors.primary, selectionVisualProgress)
    val selectionOverlayColor = lerpColor(
        Color.Transparent,
        colors.primary.copy(alpha = 0.70f),
        selectionVisualProgress
    )
    val selectionOverlayContentColor = lerpColor(
        Color.Transparent,
        colors.onPrimary,
        selectionVisualProgress
    )
    val showSelectionDecoration = selectionVisualProgress > 0.001f

    if (isLoading) {
        // Shimmer Placeholder Layout
        Surface(
            modifier = modifier
                .fillMaxWidth()
                .clip(surfaceShape),
            shape = surfaceShape,
            color = containerColorOverride ?: colors.surfaceContainerLow,
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = spacing.space4, vertical = rowPadding),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if(showAlbumArt) {
                    ShimmerBox(
                        modifier = Modifier
                            .size(albumArtSize)
                            .clip(CircleShape)
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                }
                
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(start = if(showAlbumArt) 0.dp else 4.dp)
                ) {
                    ShimmerBox(
                        modifier = Modifier
                            .fillMaxWidth(0.7f)
                            .height(20.dp)
                            .clip(LyraShapes.ArtworkSmall)
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    ShimmerBox(
                        modifier = Modifier
                            .fillMaxWidth(0.5f)
                            .height(16.dp)
                            .clip(LyraShapes.ArtworkSmall)
                    )
                    Spacer(modifier = Modifier.height(spacing.space1))
                    ShimmerBox(
                        modifier = Modifier
                            .fillMaxWidth(0.3f)
                            .height(16.dp)
                            .clip(LyraShapes.ArtworkSmall)
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                ShimmerBox(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                )
            }
        }
    } else {
        // Actual Song Item Layout
        app.lyra.music.ui.components.TrackSwipeBox(song, surfaceShape, modifier.fillMaxWidth(),
            enabled = swipeEnabled && !isSelectionMode, onRemove = onSwipeRemove) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .scale(selectionScale)
                .clip(surfaceShape)
                .then(
                    if (showSelectionDecoration) {
                        Modifier.border(
                            width = selectionBorderWidth,
                            color = selectionBorderColor,
                            shape = surfaceShape
                        )
                    } else {
                        Modifier
                    }
                )
                .pointerInput(isSelectionMode) {
                    detectTapGestures(
                        onTap = { 
                            if (isSelectionMode) {
                                // In selection mode, tap toggles selection
                                longPress()
                            } else {
                                onClick() 
                            }
                        },
                        onLongPress = {
                            longPress()
                        }
                    )
                },
            shape = surfaceShape,
            color = containerColor,
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = spacing.space4, vertical = rowPadding),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (showAlbumArt) {
                    Box(
                        modifier = Modifier
                            .size(albumArtSize)
                            .background(MaterialTheme.colorScheme.surfaceVariant, albumShape)
                            .border(spacing.hairline, lyraColors.artworkHairline, albumShape)
                    ) {
                        SmartImage(
                            model = song.albumArtUriString,
                            contentDescription = song.title,
                            shape = albumShape,
                            targetSize = Size(albumArtTargetSizePx, albumArtTargetSizePx),
                            modifier = Modifier.fillMaxSize()
                        )
                        if (isCurrentSong && !isSelectionMode) {
                            Box(
                                Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.45f * highlightProgress), albumShape),
                                contentAlignment = Alignment.Center,
                            ) {
                                PlayingEqIcon(
                                    modifier = Modifier.size(width = 18.dp, height = 16.dp),
                                    color = Color.White.copy(alpha = highlightProgress),
                                    isPlaying = isPlaying,
                                )
                            }
                        }
                        
                        // Selection check overlay on album art
                        if (showSelectionDecoration) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(
                                        color = selectionOverlayColor,
                                        shape = albumShape
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                if (selectionIndex != null && selectionIndex >= 0) {
                                    Text(
                                        text = selectionIndex.toString(),
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = selectionOverlayContentColor
                                    )
                                } else {
                                    Icon(
                                        imageVector = LyraIcons.CheckCircle,
                                        contentDescription = stringResource(R.string.common_selected),
                                        tint = selectionOverlayContentColor,
                                        modifier = Modifier.size(28.dp)
                                    )
                                }
                            }
                        }
                    }
                    Spacer(modifier = Modifier.width(spacing.space3))
                } else {
                    Spacer(modifier = Modifier.width(4.dp))
                }

                Column(
                    modifier = Modifier
                        .weight(1f)
                ) {
                    if (isHighlighted && !isSelectionMode) {
                        AutoScrollingText(
                            text = song.title,
                            style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
                            gradientEdgeColor = containerColorOverride ?: colors.background,
                        )

                    } else {
                        Text(
                            text = song.title,
                            style = if (compact) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodyLarge,
                            fontWeight = if (isHighlighted) FontWeight.SemiBold else FontWeight.Normal,
                            maxLines = 1,
                            color = contentColor,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(modifier = Modifier.height(if (compact) 1.dp else 2.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (showSourceBadge && app.lyra.music.ui.components.LocalSourceBadges.current) {
                            app.lyra.music.ui.components.SourceBadge(song.source, Modifier.padding(end = spacing.space2), secondaryContentColor)
                        }
                        TrackDownloadIndicator(song.id, song.title)
                        Text(
                            text = supportingText ?: LocalTrackQuality.current(song)?.let { "${song.displayArtist} · $it" } ?: song.displayArtist,
                            style = if (compact) MaterialTheme.typography.bodySmall else MaterialTheme.typography.bodyMedium,
                            color = secondaryContentColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                
                // With artwork the bars sit on it; without, they keep their place at the end.
                val showPlayingIndicator = isCurrentSong && !isSelectionMode && !showAlbumArt
                val showTrailingAction = showMoreOptionsButton && !isSelectionMode

                if (showPlayingIndicator) {
                     PlayingEqIcon(
                         modifier = Modifier
                             .padding(start = 8.dp)
                             .size(width = 18.dp, height = 16.dp),
                         color = contentColor,
                         isPlaying = isPlaying
                     )
                }

                if (showPlayingIndicator || showTrailingAction) {
                    Spacer(modifier = Modifier.width(spacing.space2))
                }

                if (showTrailingAction) {
                    IconButton(
                        onClick = { onMoreOptionsClick(song) },
                        modifier = Modifier
                            .size(spacing.minTouchTarget)
                            .offset(x = spacing.space2)
                    ) {
                        Icon(
                            imageVector = LyraIcons.MoreHoriz,
                            contentDescription = stringResource(R.string.common_more_options_for, song.title),
                            tint = contentColor,
                            modifier = Modifier.size(spacing.iconDefault)
                        )
                    }
                }
            }
        }
        }
    }
}
