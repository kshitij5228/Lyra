package app.lyra.music.ui.components

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.lyra.music.R
import app.lyra.music.data.model.Album
import app.lyra.music.data.model.Artist
import app.lyra.music.ui.viewmodel.ColorSchemePair
import app.lyra.music.ui.theme.LyraIcons
import app.lyra.music.ui.theme.LyraShapes
import app.lyra.music.ui.theme.LyraTheme
import app.lyra.music.utils.formatSongCount
import kotlinx.coroutines.flow.StateFlow

@Composable
fun ArtistListItem(artist: Artist, onClick: () -> Unit, isLoading: Boolean = false, onLongPress: () -> Unit = {}) {
    LibraryArtworkRow(
        title = artist.name,
        subtitle = if (artist.songCount > 0) formatSongCount(artist.songCount) else stringResource(R.string.common_artist),
        image = artist.effectiveImageUrl,
        shape = CircleShape,
        loading = isLoading,
        selected = false,
        selectionIndex = null,
        onClick = onClick,
        onLongPress = onLongPress,
    )
}

@Composable
fun AlbumListItem(
    album: Album,
    @Suppress("UNUSED_PARAMETER") albumColorSchemePairFlow: StateFlow<ColorSchemePair?>,
    onClick: () -> Unit,
    isLoading: Boolean = false,
    isSelectionMode: Boolean = false,
    isSelected: Boolean = false,
    selectionIndex: Int? = null,
    onLongPress: () -> Unit = {},
    onSelectionToggle: () -> Unit = {},
) {
    LibraryArtworkRow(
        title = album.title,
        subtitle = album.artist,
        image = album.albumArtUriString,
        shape = LyraShapes.ArtworkCard,
        loading = isLoading,
        selected = isSelected,
        selectionIndex = selectionIndex,
        onClick = { if (isSelectionMode) onSelectionToggle() else onClick() },
        onLongPress = onLongPress,
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun LibraryArtworkRow(
    title: String,
    subtitle: String,
    image: String?,
    shape: Shape,
    loading: Boolean,
    selected: Boolean,
    selectionIndex: Int?,
    onClick: () -> Unit,
    onLongPress: () -> Unit,
    badge: (@Composable () -> Unit)? = null,
) {
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    val spacing = LyraTheme.spacing
    val compact = LocalCompactLists.current
    val artSize = if (compact) 40.dp else 56.dp

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(LyraShapes.Control)
            .background(if (selected) colors.tonalAccentContainer else Color.Transparent)
            .combinedClickable(role = Role.Button, onClick = onClick, onLongClick = onLongPress)
            .semantics { this.selected = selected }
            .padding(horizontal = spacing.pageGutter, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (loading) {
            ShimmerBox(Modifier.size(artSize).clip(shape))
        } else {
            SmartImage(
                model = image,
                contentDescription = null,
                modifier = Modifier.size(artSize).border(spacing.hairline, colors.artworkHairline, shape),
                shape = shape,
                targetSize = SmartImageListTargetSize,
            )
        }
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = spacing.space3),
            verticalArrangement = Arrangement.spacedBy(spacing.space1),
        ) {
            if (loading) {
                ShimmerBox(Modifier.fillMaxWidth(0.7f).height(18.dp).clip(LyraShapes.ArtworkSmall))
                ShimmerBox(Modifier.fillMaxWidth(0.45f).height(14.dp).clip(LyraShapes.ArtworkSmall))
            } else {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(spacing.space2),
                ) {
                    Text(
                        text = title,
                        modifier = Modifier.weight(1f, fill = false),
                        style = typography.titleCompact,
                        fontWeight = FontWeight.SemiBold,
                        color = if (selected) colors.onTonalAccentContainer else colors.primaryText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    badge?.invoke()
                }
                if (subtitle.isNotBlank()) {
                    Text(
                        text = subtitle,
                        style = typography.bodySecondary,
                        color = colors.secondaryText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        if (selected) SelectionMark(selectionIndex)
    }
}

@Composable
private fun SelectionMark(index: Int?, modifier: Modifier = Modifier) {
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    Box(
        modifier = modifier
            .size(28.dp)
            .background(colors.interactiveAccent, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        if (index != null) {
            Text(index.toString(), style = typography.studioLabel, color = colors.onInteractiveAccent)
        } else {
            Icon(LyraIcons.Check, null, Modifier.size(18.dp), tint = colors.onInteractiveAccent)
        }
    }
}
