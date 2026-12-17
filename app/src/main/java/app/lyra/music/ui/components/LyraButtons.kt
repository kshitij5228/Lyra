package app.lyra.music.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.lyra.music.ui.utils.LocalReducedMotion
import app.lyra.music.ui.theme.LyraMotion
import app.lyra.music.ui.theme.LyraShapes
import app.lyra.music.ui.theme.LyraTheme

enum class LyraButtonStyle {
    Primary,
    Tonal,
    Outlined,
    Ghost,
    Destructive,
}

enum class LyraButtonSize(
    val minHeight: Dp,
    val horizontalPadding: Dp,
    val verticalPadding: Dp,
    val iconSize: Dp,
    val iconGap: Dp,
) {
    Compact(36.dp, 11.dp, 6.dp, 15.dp, 5.dp),
    Medium(40.dp, 14.dp, 8.dp, 16.dp, 6.dp),
    Large(44.dp, 18.dp, 10.dp, 18.dp, 8.dp),
}

@Composable
internal fun Modifier.lyraPressFeedback(
    interactionSource: MutableInteractionSource,
    enabled: Boolean = true,
): Modifier {
    val pressed by interactionSource.collectIsPressedAsState()
    val reducedMotion = LocalReducedMotion.current
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled && !reducedMotion) 0.97f else 1f,
        animationSpec = LyraMotion.press(),
        label = "lyraPressScale",
    )
    return graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}

/**
 * Primary action button primitive for LYRA.
 *
 * Uses compact visual proportions (`36dp`–`44dp`) while guaranteeing a `48dp` interactive touch
 * target via [minimumInteractiveComponentSize], with zero layout shift during async `loading`.
 */
@Composable
fun LyraButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    style: LyraButtonStyle = LyraButtonStyle.Primary,
    size: LyraButtonSize = LyraButtonSize.Medium,
    enabled: Boolean = true,
    loading: Boolean = false,
    leadingIcon: ImageVector? = null,
    leadingContent: (@Composable () -> Unit)? = null,
    shape: Shape = LyraShapes.Control,
) {
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    val haptics = LocalHapticFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    val activeEnabled = enabled && !loading

    val containerColor = when (style) {
        LyraButtonStyle.Primary -> if (activeEnabled) colors.interactiveAccent else colors.surfaceHigh
        LyraButtonStyle.Tonal -> if (activeEnabled) colors.tonalAccentContainer else colors.surfaceHigh
        LyraButtonStyle.Outlined -> if (activeEnabled) colors.surfaceLow else colors.surface
        LyraButtonStyle.Ghost -> Color.Transparent
        LyraButtonStyle.Destructive -> if (activeEnabled) colors.errorContainer else colors.surfaceHigh
    }
    val contentColor = when (style) {
        LyraButtonStyle.Primary -> if (activeEnabled) colors.onInteractiveAccent else colors.tertiaryText
        LyraButtonStyle.Tonal -> if (activeEnabled) colors.onTonalAccentContainer else colors.tertiaryText
        LyraButtonStyle.Outlined -> if (activeEnabled) colors.primaryText else colors.tertiaryText
        LyraButtonStyle.Ghost -> if (activeEnabled) colors.highlight else colors.tertiaryText
        LyraButtonStyle.Destructive -> if (activeEnabled) colors.error else colors.tertiaryText
    }
    val border = when (style) {
        LyraButtonStyle.Outlined -> BorderStroke(LyraTheme.spacing.hairline, colors.hairline)
        LyraButtonStyle.Tonal -> if (activeEnabled) BorderStroke(LyraTheme.spacing.hairline, colors.hairline) else null
        else -> null
    }

    Surface(
        onClick = {
            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            onClick()
        },
        enabled = activeEnabled,
        shape = shape,
        color = containerColor,
        contentColor = contentColor,
        border = border,
        interactionSource = interactionSource,
        modifier = modifier
            .minimumInteractiveComponentSize()
            .heightIn(min = size.minHeight)
            .lyraPressFeedback(interactionSource, activeEnabled),
    ) {
        Box(
            modifier = Modifier.padding(
                horizontal = size.horizontalPadding,
                vertical = size.verticalPadding,
            ),
            contentAlignment = Alignment.Center,
        ) {
            Row(
                modifier = Modifier.alpha(if (loading) 0f else 1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                if (leadingContent != null) {
                    leadingContent()
                    Spacer(Modifier.width(size.iconGap))
                } else if (leadingIcon != null) {
                    Icon(
                        imageVector = leadingIcon,
                        contentDescription = null,
                        modifier = Modifier.size(size.iconSize),
                    )
                    Spacer(Modifier.width(size.iconGap))
                }
                Text(
                    text = text,
                    style = typography.actionLabel,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (loading) {
                CircularProgressIndicator(
                    modifier = Modifier.size(size.iconSize),
                    strokeWidth = 2.dp,
                    color = LocalContentColor.current,
                )
            }
        }
    }
}

/**
 * Icon button guaranteeing at least a `48dp` interactive hit box while keeping a sleek
 * compact visual container centered inside.
 */
@Composable
fun LyraIconButton(
    icon: ImageVector,
    contentDescription: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    containerColor: Color = Color.Transparent,
    contentColor: Color = LyraTheme.colors.primaryText,
    iconSize: Dp = LyraTheme.spacing.iconDefault,
    visualSize: Dp = 36.dp,
    shape: Shape = LyraShapes.Control,
) {
    val colors = LyraTheme.colors
    val interactionSource = remember { MutableInteractionSource() }
    val haptics = LocalHapticFeedback.current
    IconButton(
        onClick = {
            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            onClick()
        },
        enabled = enabled,
        interactionSource = interactionSource,
        colors = IconButtonDefaults.iconButtonColors(
            containerColor = Color.Transparent,
            contentColor = contentColor,
            disabledContentColor = colors.tertiaryText,
        ),
        modifier = modifier
            .size(LyraTheme.spacing.minTouchTarget)
            .lyraPressFeedback(interactionSource, enabled),
    ) {
        Box(
            modifier = Modifier
                .size(visualSize)
                .clip(shape)
                .background(if (enabled) containerColor else colors.surfaceHigh.copy(alpha = 0.5f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                modifier = Modifier.size(iconSize),
            )
        }
    }
}

/**
 * Compact editorial choice/filter chip with a `48dp` accessible touch target and crisp `30dp` pill frame.
 */
@Composable
fun LyraChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    leadingIcon: ImageVector? = null,
) {
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    val haptics = LocalHapticFeedback.current
    val interactionSource = remember { MutableInteractionSource() }

    val selectedContainer = colors.interactiveAccent
    val containerColor by animateColorAsState(
        targetValue = when {
            !enabled -> colors.surface
            selected -> selectedContainer
            else -> colors.surfaceLow
        },
        animationSpec = LyraMotion.fast(),
        label = "lyraChipContainer",
    )
    val contentColor by animateColorAsState(
        targetValue = when {
            !enabled -> colors.tertiaryText
            selected -> colors.onInteractiveAccent
            else -> colors.primaryText
        },
        animationSpec = LyraMotion.fast(),
        label = "lyraChipContent",
    )
    val borderColor = if (selected) selectedContainer else colors.hairline

    Box(
        modifier = modifier
            .heightIn(min = LyraTheme.spacing.minTouchTarget)
            .lyraPressFeedback(interactionSource, enabled)
            .selectable(
                selected = selected,
                enabled = enabled,
                role = Role.Tab,
                interactionSource = interactionSource,
                indication = null,
                onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onClick()
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = Modifier
                .height(30.dp)
                .clip(LyraShapes.Control)
                .background(containerColor)
                .border(LyraTheme.spacing.hairline, borderColor, LyraShapes.Control)
                .padding(horizontal = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            CompositionLocalProvider(LocalContentColor provides contentColor) {
                if (leadingIcon != null) {
                    Icon(
                        imageVector = leadingIcon,
                        contentDescription = null,
                        modifier = Modifier.size(14.dp),
                    )
                }
                Text(
                    text = label,
                    style = typography.bodySecondary,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    color = contentColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * Architectural matte segmented selector replacing legacy liquid-glass pills across Settings,
 * Sharing, and Add-Track pickers. Enforces a `48dp` interactive height and crisp `>= 4.5:1` contrast.
 */
@Composable
fun <T> LyraSegmentedRow(
    options: List<T>,
    selected: T,
    onSelect: (T) -> Unit,
    labelOf: @Composable (T) -> String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    optionEnabled: (T) -> Boolean = { true },
) {
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    val spacing = LyraTheme.spacing
    val haptics = LocalHapticFeedback.current

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(LyraShapes.Control)
            .background(colors.surfaceLowest)
            .border(spacing.hairline, colors.hairline, LyraShapes.Control)
            .padding(spacing.space1)
            .selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(spacing.space1),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        options.forEach { option ->
            val isSelected = option == selected
            val itemEnabled = enabled && optionEnabled(option)
            val bg by animateColorAsState(
                targetValue = if (isSelected) colors.interactiveAccent else Color.Transparent,
                animationSpec = LyraMotion.fast(),
                label = "lyraSegBg",
            )
            val fg by animateColorAsState(
                targetValue = when {
                    !itemEnabled -> colors.tertiaryText
                    isSelected -> colors.onInteractiveAccent
                    else -> colors.primaryText
                },
                animationSpec = LyraMotion.fast(),
                label = "lyraSegFg",
            )
            Box(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = spacing.minTouchTarget)
                    .clip(LyraShapes.ArtworkSmall)
                    .background(bg)
                    .selectable(
                        selected = isSelected,
                        enabled = itemEnabled,
                        role = Role.Tab,
                        onClick = {
                            if (!isSelected) {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onSelect(option)
                            }
                        },
                    )
                    .padding(horizontal = spacing.space2, vertical = spacing.space2),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = labelOf(option),
                    style = typography.bodySecondary,
                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                    color = fg,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
