package app.lyra.music.ui.components

import androidx.annotation.StringRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.lyra.music.R
import app.lyra.music.ui.theme.LyraIcons
import app.lyra.music.ui.theme.LyraMotion
import app.lyra.music.ui.theme.LyraShapes
import app.lyra.music.ui.theme.LyraTheme
import app.lyra.music.ui.theme.LyraThemePreset
import app.lyra.music.ui.theme.lyraColorsForPreset

@StringRes
internal fun lyraThemeNameRes(preset: LyraThemePreset): Int = when (preset) {
    LyraThemePreset.GRAPHITE -> R.string.lyra_theme_graphite
    LyraThemePreset.AURIC -> R.string.lyra_theme_auric
    LyraThemePreset.OBSIDIAN_BRONZE -> R.string.lyra_theme_obsidian_bronze
}

@StringRes
internal fun lyraThemeTaglineRes(preset: LyraThemePreset): Int = when (preset) {
    LyraThemePreset.GRAPHITE -> R.string.lyra_theme_graphite_desc
    LyraThemePreset.AURIC -> R.string.lyra_theme_auric_desc
    LyraThemePreset.OBSIDIAN_BRONZE -> R.string.lyra_theme_obsidian_bronze_desc
}

/**
 * Compact 3-theme visual selector for Settings / Appearance and Onboarding Welcome, showing
 * true-color miniature studio previews of [LyraThemePreset.GRAPHITE], [LyraThemePreset.AURIC],
 * and [LyraThemePreset.OBSIDIAN_BRONZE].
 */
@Composable
fun LyraThemeSelectorGroup(
    selectedPreset: LyraThemePreset,
    onSelectPreset: (LyraThemePreset) -> Unit,
    modifier: Modifier = Modifier,
    showHeader: Boolean = true,
    showCardSurface: Boolean = true,
) {
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    val spacing = LyraTheme.spacing

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = LyraShapes.Card,
        color = if (showCardSurface) colors.surfaceLow else Color.Transparent,
        contentColor = colors.primaryText,
        border = if (showCardSurface) BorderStroke(spacing.hairline, colors.hairline) else null,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(spacing.space3),
            verticalArrangement = Arrangement.spacedBy(spacing.space2),
        ) {
            if (showHeader) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(spacing.space2),
                ) {
                    Text(
                        text = stringResource(R.string.settings_app_theme_title),
                        style = typography.titleCard,
                        color = colors.primaryText,
                        modifier = Modifier.weight(1f),
                    )
                    LyraBadge(
                        text = stringResource(lyraThemeNameRes(selectedPreset)),
                        tone = LyraBadgeTone.IrisTonal,
                    )
                }
                Text(
                    text = stringResource(R.string.lyra_theme_picker_subtitle),
                    style = typography.bodySecondary,
                    color = colors.secondaryText,
                )
            }

            val compact = LyraTheme.windowClass == app.lyra.music.ui.theme.LyraWindowClass.COMPACT
            if (compact) {
                Column(
                    modifier = Modifier.fillMaxWidth().selectableGroup(),
                    verticalArrangement = Arrangement.spacedBy(spacing.space2),
                ) {
                    LyraThemePreset.entries.forEach { preset ->
                        LyraThemePreviewCard(
                            preset = preset,
                            selected = preset == selectedPreset,
                            onClick = { onSelectPreset(preset) },
                            compact = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth().selectableGroup(),
                    horizontalArrangement = Arrangement.spacedBy(spacing.space2),
                ) {
                    LyraThemePreset.entries.forEach { preset ->
                        LyraThemePreviewCard(
                            preset = preset,
                            selected = preset == selectedPreset,
                            onClick = { onSelectPreset(preset) },
                            compact = false,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LyraThemePreviewCard(
    preset: LyraThemePreset,
    selected: Boolean,
    onClick: () -> Unit,
    compact: Boolean,
    modifier: Modifier = Modifier,
) {
    val activeColors = LyraTheme.colors
    val typography = LyraTheme.typography
    val preview = remember(preset) { lyraColorsForPreset(preset) }
    val borderColor by animateColorAsState(
        targetValue = if (selected) activeColors.interactiveAccent else activeColors.hairline,
        animationSpec = LyraMotion.fast(),
        label = "lyraThemeCardBorder",
    )
    val borderWidth by animateDpAsState(
        targetValue = if (selected) 2.dp else LyraTheme.spacing.hairline,
        animationSpec = LyraMotion.fast(),
        label = "lyraThemeCardBorderW",
    )
    val cardFill by animateColorAsState(
        targetValue = if (selected) activeColors.tonalAccentContainer else activeColors.surfaceLowest,
        animationSpec = LyraMotion.fast(),
        label = "lyraThemeCardFill",
    )
    val titleColor = if (selected) activeColors.onTonalAccentContainer else activeColors.primaryText
    val taglineColor = if (selected) {
        activeColors.onTonalAccentContainer.copy(alpha = 0.80f)
    } else {
        activeColors.secondaryText
    }

    val selectionModifier = modifier
        .clip(LyraShapes.Control)
        .background(cardFill)
        .border(borderWidth, borderColor, LyraShapes.Control)
        .selectable(
            selected = selected,
            role = Role.RadioButton,
            onClick = onClick,
        )
        .padding(10.dp)
    val previewModifier = Modifier
        .then(if (compact) Modifier.width(86.dp) else Modifier.fillMaxWidth())
        .height(42.dp)
        .clip(LyraShapes.ArtworkSmall)
        .background(preview.canvas)
        .border(1.dp, preview.hairline, LyraShapes.ArtworkSmall)
        .padding(5.dp)

    val miniPreview: @Composable () -> Unit = {
        Box(modifier = previewModifier) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Box(
                        modifier = Modifier
                            .width(22.dp)
                            .height(4.dp)
                            .clip(CircleShape)
                            .background(preview.primaryText),
                    )
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(preview.irisAccent),
                    )
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(18.dp)
                        .clip(LyraShapes.MicroCard)
                        .background(preview.surfaceLow)
                        .border(0.75.dp, preview.hairline, LyraShapes.MicroCard)
                        .padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(9.dp)
                            .clip(LyraShapes.MicroIndicator)
                            .background(preview.surface),
                    )
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(4.dp)
                            .clip(CircleShape)
                            .background(preview.secondaryText.copy(alpha = 0.65f)),
                    )
                    Box(
                        modifier = Modifier
                            .width(10.dp)
                            .height(4.dp)
                            .clip(CircleShape)
                            .background(preview.interactiveAccent),
                    )
                }
            }
        }
    }

    if (compact) {
        Row(
            modifier = selectionModifier.heightIn(min = 58.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            miniPreview()
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(lyraThemeNameRes(preset)),
                    style = typography.titleCompact,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
                    color = titleColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = stringResource(lyraThemeTaglineRes(preset)),
                    style = typography.studioTelemetry,
                    color = taglineColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            LyraThemeSelectionBadge(selected = selected)
        }
    } else {
        Column(
            modifier = selectionModifier.heightIn(min = 96.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            miniPreview()
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(lyraThemeNameRes(preset)),
                        style = typography.titleCompact,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
                        color = titleColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = stringResource(lyraThemeTaglineRes(preset)),
                        style = typography.studioTelemetry,
                        color = taglineColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                LyraThemeSelectionBadge(selected = selected)
            }
        }
    }
}

@Composable
private fun LyraThemeSelectionBadge(selected: Boolean) {
    val colors = LyraTheme.colors
    Box(
        modifier = Modifier
            .size(22.dp)
            .clip(CircleShape)
            .background(if (selected) colors.interactiveAccent else Color.Transparent)
            .border(
                width = 1.25.dp,
                color = if (selected) colors.interactiveAccent else colors.outlineStrong,
                shape = CircleShape,
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (selected) {
            Icon(
                imageVector = LyraIcons.Check,
                contentDescription = stringResource(R.string.lyra_theme_selected_cd),
                tint = colors.onInteractiveAccent,
                modifier = Modifier.size(14.dp),
            )
        }
    }
}
