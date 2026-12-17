package app.lyra.music.ui.components

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.lyra.music.ui.utils.LocalReducedMotion
import app.lyra.music.ui.theme.LyraIcons
import app.lyra.music.ui.theme.LyraShapes
import app.lyra.music.ui.theme.LyraTheme

@Composable
fun LyraSkeletonBlock(
    modifier: Modifier = Modifier,
    shape: Shape = LyraShapes.ArtworkSmall,
) {
    val colors = LyraTheme.colors
    val reducedMotion = LocalReducedMotion.current
    val pulseAlpha = if (reducedMotion) {
        0.7f
    } else {
        val transition = rememberInfiniteTransition(label = "lyraSkeletonPulse")
        val animated by transition.animateFloat(
            initialValue = 0.45f,
            targetValue = 0.85f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 850),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "lyraSkeletonAlpha",
        )
        animated
    }
    Box(
        modifier = modifier
            .alpha(pulseAlpha)
            .clip(shape)
            .background(colors.surfaceHigh),
    )
}

/** Structural track-row skeleton matching [LyraTrackRow] dimensions (`CLS = 0`). */
@Composable
fun LyraRowSkeleton(
    modifier: Modifier = Modifier,
    showIndex: Boolean = false,
) {
    val spacing = LyraTheme.spacing
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(spacing.rowMinHeight)
            .padding(horizontal = spacing.pageGutter, vertical = spacing.space2),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (showIndex) {
            LyraSkeletonBlock(modifier = Modifier.width(18.dp).height(12.dp))
            Spacer(Modifier.width(10.dp))
        }
        LyraSkeletonBlock(
            modifier = Modifier.size(spacing.artList),
            shape = LyraShapes.ArtworkSmall,
        )
        Spacer(Modifier.width(spacing.space3))
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            LyraSkeletonBlock(modifier = Modifier.fillMaxWidth(0.68f).height(14.dp))
            LyraSkeletonBlock(modifier = Modifier.fillMaxWidth(0.42f).height(12.dp))
        }
    }
}

/** Structural card skeleton matching shelf/grid album tiles. */
@Composable
fun LyraCardSkeleton(
    modifier: Modifier = Modifier,
    width: Dp = LyraTheme.spacing.artCardMinWidth,
) {
    val spacing = LyraTheme.spacing
    Column(
        modifier = modifier.width(width),
        verticalArrangement = Arrangement.spacedBy(spacing.space2),
    ) {
        LyraSkeletonBlock(
            modifier = Modifier.size(width),
            shape = LyraShapes.ArtworkCard,
        )
        LyraSkeletonBlock(modifier = Modifier.fillMaxWidth(0.8f).height(14.dp))
        LyraSkeletonBlock(modifier = Modifier.fillMaxWidth(0.5f).height(12.dp))
    }
}

/**
 * Editorial empty state with generous breathing room and a single clear CTA.
 */
@Composable
fun LyraEmptyState(
    title: String,
    message: String,
    modifier: Modifier = Modifier,
    icon: ImageVector = LyraIcons.MusicNote,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    val spacing = LyraTheme.spacing

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = spacing.space5, vertical = spacing.space4),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(spacing.space2),
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(LyraShapes.Card)
                .background(colors.tonalAccentContainer)
                .border(spacing.hairline, colors.hairline, LyraShapes.Card),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = colors.onTonalAccentContainer,
                modifier = Modifier.size(22.dp),
            )
        }
        Text(
            text = title,
            style = typography.headlineSection,
            color = colors.primaryText,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(max = 340.dp),
        )
        Text(
            text = message,
            style = typography.bodySecondary,
            color = colors.secondaryText,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(max = 320.dp),
        )
        if (!actionLabel.isNullOrBlank() && onAction != null) {
            Spacer(Modifier.height(2.dp))
            LyraButton(
                text = actionLabel,
                onClick = onAction,
                style = LyraButtonStyle.Tonal,
                size = LyraButtonSize.Compact,
            )
        }
    }
}

/**
 * Editorial error panel presenting the failure cause clearly alongside an immediate Retry path
 * and an optional secondary escape route (e.g., open offline downloads).
 */
@Composable
fun LyraErrorState(
    title: String,
    message: String,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    retryLabel: String = "Retry",
    secondaryLabel: String? = null,
    onSecondaryAction: (() -> Unit)? = null,
    icon: ImageVector = LyraIcons.Error,
) {
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    val spacing = LyraTheme.spacing

    LyraCard(
        modifier = modifier.fillMaxWidth(),
        containerColor = colors.surfaceLow,
        borderColor = colors.hairline,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(spacing.space4),
            verticalArrangement = Arrangement.spacedBy(spacing.space2),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(spacing.space2),
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = colors.error,
                    modifier = Modifier.size(20.dp),
                )
                Text(
                    text = title,
                    style = typography.titleCard,
                    color = colors.primaryText,
                )
            }
            Text(
                text = message,
                style = typography.bodySecondary,
                color = colors.secondaryText,
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(spacing.space2),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LyraButton(
                    text = retryLabel,
                    onClick = onRetry,
                    style = LyraButtonStyle.Primary,
                    size = LyraButtonSize.Compact,
                )
                if (!secondaryLabel.isNullOrBlank() && onSecondaryAction != null) {
                    LyraButton(
                        text = secondaryLabel,
                        onClick = onSecondaryAction,
                        style = LyraButtonStyle.Outlined,
                        size = LyraButtonSize.Compact,
                    )
                }
            }
        }
    }
}
